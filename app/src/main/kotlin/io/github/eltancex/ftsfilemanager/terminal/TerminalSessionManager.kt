package io.github.eltancex.ftsfilemanager.terminal

import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.Color
import io.github.eltancex.ftsfilemanager.nativebridge.NativePtyBridge
import io.github.eltancex.ftsfilemanager.nativebridge.SpawnedPtyHandle
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.remote.SshShellHandle
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private interface TerminalTransport : Closeable {
    val inputStream: InputStream
    val outputStream: OutputStream
    fun resize(cols: Int, rows: Int)
    fun pollExitCode(): Int?
}

/**
 * Manages multi-tab interactive terminal sessions across local Ordinary POSIX PTY,
 * connected Root / Shizuku privileged AIDL PTY, and connected SFTP SSH shells.
 */
class TerminalSessionManager(
    private val privilegedManager: PrivilegedBackendManager? = null,
    private val remoteManager: RemoteConnectionManager? = null,
    private val onClipboardCopy: ((String) -> Unit)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "fts-term-writer").apply { isDaemon = true }
    }
    private val sessionSeq = AtomicLong(1L)
    private val ptyIdSeq = AtomicLong(1L)
    private val runtimes = ConcurrentHashMap<String, SessionRuntime>()

    private val _state = MutableStateFlow(TerminalManagerUiState())
    val state: StateFlow<TerminalManagerUiState> = _state.asStateFlow()

    private inner class SessionRuntime(
        val id: String,
        val spec: TerminalSessionSpec,
    ) {
        val closed = AtomicBoolean(false)
        @Volatile
        var transport: TerminalTransport? = null
        @Volatile
        var readerJob: Job? = null
        @Volatile
        var resizeTransportJob: Job? = null
        @Volatile
        var lastCols: Int = 80
        @Volatile
        var lastRows: Int = 24

        private val transcriptLock = Any()
        private val transcriptBuilder = StringBuilder()

        val emulator: VtTerminalEmulator = VtTerminalEmulator(
            initialCols = 80,
            initialRows = 24,
            onSendResponse = { bytes -> writeBytesAsync(bytes) },
            onResizeCallback = { cols, rows -> handleResize(cols, rows) },
        )

        fun appendTranscript(chunk: String) {
            val clean = TerminalBackendResolver.stripAnsiForTranscript(chunk)
            if (clean.isEmpty()) return
            synchronized(transcriptLock) {
                transcriptBuilder.append(clean)
                if (transcriptBuilder.length > MAX_TRANSCRIPT_CHARS) {
                    transcriptBuilder.delete(0, transcriptBuilder.length - MAX_TRANSCRIPT_CHARS)
                }
            }
        }

        fun readTranscript(): String = synchronized(transcriptLock) { transcriptBuilder.toString() }

        fun clearTranscript() = synchronized(transcriptLock) { transcriptBuilder.setLength(0) }

        fun writeBytesAsync(bytes: ByteArray) {
            if (bytes.isEmpty() || closed.get()) return
            val activeTransport = transport ?: return
            writeExecutor.execute {
                if (closed.get()) return@execute
                runCatching {
                    activeTransport.outputStream.write(bytes)
                    activeTransport.outputStream.flush()
                }
            }
        }

        fun handleResize(cols: Int, rows: Int) {
            val safeCols = cols.coerceIn(VtTerminalEmulator.MIN_COLS, VtTerminalEmulator.MAX_COLS)
            val safeRows = rows.coerceIn(VtTerminalEmulator.MIN_ROWS, VtTerminalEmulator.MAX_ROWS)
            if (safeCols == lastCols && safeRows == lastRows) return
            lastCols = safeCols
            lastRows = safeRows
            updateSessionSummary(id) { tab ->
                if (tab.cols == safeCols && tab.rows == safeRows) tab else tab.copy(cols = safeCols, rows = safeRows)
            }
            val activeTransport = transport ?: return
            resizeTransportJob?.cancel()
            resizeTransportJob = scope.launch {
                delay(TRANSPORT_RESIZE_DEBOUNCE_MS)
                if (!closed.get()) {
                    writeExecutor.execute {
                        if (!closed.get()) {
                            runCatching { activeTransport.resize(safeCols, safeRows) }
                        }
                    }
                }
            }
        }

        fun startTransport() {
            readerJob?.cancel()
            resizeTransportJob?.cancel()
            runCatching { transport?.close() }
            transport = null
            closed.set(false)
            updateSessionSummary(id) {
                it.copy(phase = TerminalSessionPhase.CONNECTING, exitCode = null, errorMessage = null)
            }

            readerJob = scope.launch {
                val opened = runCatching { openTransport(spec, lastCols, lastRows) }
                val active = opened.getOrElse { err ->
                    val msg = buildFriendlyError(spec, err)
                    writeBannerToEmulator("\r\n\u001B[31m[终端启动失败] $msg\u001B[0m\r\n")
                    updateSessionSummary(id) {
                        it.copy(phase = TerminalSessionPhase.ERROR, errorMessage = msg)
                    }
                    return@launch
                }

                if (closed.get() || !isActive) {
                    runCatching { active.close() }
                    return@launch
                }

                transport = active
                runCatching { active.resize(lastCols, lastRows) }
                updateSessionSummary(id) {
                    it.copy(phase = TerminalSessionPhase.RUNNING, errorMessage = null, exitCode = null)
                }

                val buf = ByteArray(8192)
                try {
                    val input = active.inputStream
                    while (isActive && !closed.get()) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        emulator.feed(buf, 0, n)
                        appendTranscript(String(buf, 0, n, StandardCharsets.UTF_8))
                        val ui = _state.value
                        if (!ui.isDialogExpanded || ui.activeSessionId != id) {
                            val tabAlreadyUnread = ui.sessions.firstOrNull { it.id == id }?.hasUnreadOutput == true
                            if (!tabAlreadyUnread) {
                                updateSessionSummary(id) { it.copy(hasUnreadOutput = true) }
                            }
                        }
                    }
                } catch (_: IOException) {
                    // Normal PTY EIO / stream closed when child shell terminates.
                } finally {
                    val exitCode = runCatching { active.pollExitCode() }.getOrNull()
                    if (!closed.get()) {
                        val codeText = exitCode?.toString() ?: "0"
                        writeBannerToEmulator("\r\n\u001B[90m[进程已退出，代码: $codeText]\u001B[0m\r\n")
                        updateSessionSummary(id) {
                            it.copy(
                                phase = TerminalSessionPhase.EXITED,
                                exitCode = exitCode ?: 0,
                            )
                        }
                    }
                    runCatching { active.close() }
                    if (transport === active) {
                        transport = null
                    }
                }
            }
        }

        private fun writeBannerToEmulator(ansiText: String) {
            val bytes = ansiText.toByteArray(StandardCharsets.UTF_8)
            runCatching { emulator.feed(bytes, 0, bytes.size) }
            appendTranscript(ansiText)
        }

        fun closeRuntime() {
            if (!closed.compareAndSet(false, true)) return
            resizeTransportJob?.cancel()
            resizeTransportJob = null
            readerJob?.cancel()
            readerJob = null
            val active = transport
            transport = null
            if (active != null) {
                scope.launch { runCatching { active.close() } }
            }
        }
    }

    fun openSession(spec: TerminalSessionSpec, forceNewTab: Boolean = true): String {
        val current = _state.value
        if (!forceNewTab && current.sessions.isNotEmpty()) {
            expand()
            return current.activeSessionId ?: current.sessions.first().id
        }
        if (current.sessions.size >= MAX_SESSIONS) {
            expand()
            return current.activeSessionId ?: current.sessions.first().id
        }

        val seq = sessionSeq.getAndIncrement()
        val id = "term-$seq"
        val sameCount = current.sessions.count { it.spec.backendKind == spec.backendKind } + 1
        val title = TerminalBackendResolver.buildSessionTitle(spec, sameCount)
        val summary = TerminalTabSummary(
            id = id,
            title = title,
            spec = spec,
            phase = TerminalSessionPhase.CONNECTING,
        )

        val runtime = SessionRuntime(id, spec)
        runtimes[id] = runtime
        _state.update {
            it.copy(
                sessions = it.sessions + summary,
                activeSessionId = id,
                isDialogExpanded = true,
            )
        }
        runtime.startTransport()
        return id
    }

    fun selectSession(sessionId: String) {
        if (!runtimes.containsKey(sessionId)) return
        _state.update { st ->
            st.copy(
                activeSessionId = sessionId,
                sessions = st.sessions.map { tab ->
                    if (tab.id == sessionId && tab.hasUnreadOutput) tab.copy(hasUnreadOutput = false) else tab
                },
            )
        }
    }

    fun closeSession(sessionId: String) {
        runtimes.remove(sessionId)?.closeRuntime()
        _state.update { st ->
            val remaining = st.sessions.filterNot { it.id == sessionId }
            val nextActive = when {
                remaining.isEmpty() -> null
                st.activeSessionId == sessionId -> remaining.last().id
                else -> st.activeSessionId
            }
            st.copy(
                sessions = remaining,
                activeSessionId = nextActive,
                isDialogExpanded = if (remaining.isEmpty()) false else st.isDialogExpanded,
            )
        }
    }

    fun restartSession(sessionId: String) {
        val runtime = runtimes[sessionId] ?: return
        runtime.clearTranscript()
        runtime.startTransport()
    }

    fun minimize() {
        _state.update { if (it.isDialogExpanded) it.copy(isDialogExpanded = false) else it }
    }

    fun expand() {
        _state.update { st ->
            if (st.sessions.isEmpty()) st
            else {
                val activeId = st.activeSessionId ?: st.sessions.first().id
                st.copy(
                    isDialogExpanded = true,
                    activeSessionId = activeId,
                    sessions = st.sessions.map { tab ->
                        if (tab.id == activeId && tab.hasUnreadOutput) tab.copy(hasUnreadOutput = false) else tab
                    },
                )
            }
        }
    }

    fun closeAllSessions() {
        val all = runtimes.values.toList()
        runtimes.clear()
        all.forEach { it.closeRuntime() }
        _state.update {
            it.copy(
                sessions = emptyList(),
                activeSessionId = null,
                isDialogExpanded = false,
                stickyCtrl = false,
                stickyAlt = false,
            )
        }
    }

    fun getEmulator(sessionId: String): VtTerminalEmulator? = runtimes[sessionId]?.emulator

    fun getTranscriptSnapshot(sessionId: String): String = runtimes[sessionId]?.readTranscript().orEmpty()

    fun sendInputBytes(sessionId: String, bytes: ByteArray) {
        val runtime = runtimes[sessionId] ?: return
        runtime.writeBytesAsync(bytes)
    }

    fun sendRawText(sessionId: String, text: String) {
        val runtime = runtimes[sessionId] ?: return
        val sticky = currentStickyModifierBits()
        val bytes = VtKeyEncoder.encodeCommittedText(text, sticky)
        runtime.writeBytesAsync(bytes)
        if (sticky != 0) clearStickyModifiers()
    }

    fun pasteText(sessionId: String, text: String) {
        if (text.isEmpty()) return
        val runtime = runtimes[sessionId] ?: return
        val bytes = VtKeyEncoder.encodePaste(text, runtime.emulator.bracketedPasteMode)
        runtime.writeBytesAsync(bytes)
    }

    fun dispatchKey(sessionId: String, key: TerminalSpecialKey, extraModifiers: Int = 0) {
        val runtime = runtimes[sessionId] ?: return
        val stickyMods = currentStickyModifierBits()
        val bytes = VtKeyEncoder.encodeSpecialKey(
            key = key,
            modifiers = stickyMods or extraModifiers,
            applicationCursorKeys = runtime.emulator.applicationCursorKeys,
        )
        runtime.writeBytesAsync(bytes)
        if (stickyMods != 0) clearStickyModifiers()
    }

    fun dispatchCtrlChar(sessionId: String, ch: Char) {
        val runtime = runtimes[sessionId] ?: return
        val bytes = VtKeyEncoder.encodeCodePoint(ch.code, VtKeyEncoder.MOD_CTRL)
        runtime.writeBytesAsync(bytes)
        clearStickyModifiers()
    }

    fun clearScreen(sessionId: String) {
        val runtime = runtimes[sessionId] ?: return
        runtime.emulator.clearScreenAndScrollback()
        runtime.writeBytesAsync(byteArrayOf(0x0C)) // Ctrl+L to redraw shell prompt cleanly
    }

    fun adjustFontSize(deltaSp: Float) {
        _state.update {
            val next = (it.fontSizeSp + deltaSp).coerceIn(
                TerminalManagerUiState.MIN_FONT_SIZE_SP,
                TerminalManagerUiState.MAX_FONT_SIZE_SP,
            )
            if (next == it.fontSizeSp) it else it.copy(fontSizeSp = next)
        }
    }

    fun toggleStickyCtrl() {
        _state.update { it.copy(stickyCtrl = !it.stickyCtrl) }
    }

    fun toggleStickyAlt() {
        _state.update { it.copy(stickyAlt = !it.stickyAlt) }
    }

    fun currentStickyModifierBits(): Int {
        var bits = 0
        val st = _state.value
        if (st.stickyCtrl) bits = bits or VtKeyEncoder.MOD_CTRL
        if (st.stickyAlt) bits = bits or VtKeyEncoder.MOD_ALT
        return bits
    }

    fun clearStickyModifiers() {
        if (_state.value.stickyCtrl || _state.value.stickyAlt) {
            _state.update { it.copy(stickyCtrl = false, stickyAlt = false) }
        }
    }

    fun notifyClipboardCopied(text: String) {
        if (text.isNotEmpty()) {
            onClipboardCopy?.invoke(text)
        }
    }

    fun disposeAll() {
        closeAllSessions()
        runCatching { scope.cancel() }
        runCatching { writeExecutor.shutdownNow() }
    }

    private fun updateSessionSummary(
        sessionId: String,
        transform: (TerminalTabSummary) -> TerminalTabSummary,
    ) {
        _state.update { st ->
            var changed = false
            val updated = st.sessions.map { tab ->
                if (tab.id == sessionId) {
                    val next = transform(tab)
                    if (next != tab) changed = true
                    next
                } else {
                    tab
                }
            }
            if (changed) st.copy(sessions = updated) else st
        }
    }

    private fun openTransport(
        spec: TerminalSessionSpec,
        cols: Int,
        rows: Int,
    ): TerminalTransport {
        return when (spec.backendKind) {
            TerminalBackendKind.LOCAL_ORDINARY -> {
                val handle = NativePtyBridge.spawnPty(
                    cwd = spec.workingDirectory,
                    shellPath = "/system/bin/sh",
                    termEnv = "xterm-256color",
                    cols = cols,
                    rows = rows,
                ).getOrThrow()
                LocalPtyTransport(handle)
            }
            TerminalBackendKind.PRIVILEGED_ROOT -> {
                openPrivilegedTransport(AccessBackend.ROOT, spec.workingDirectory, cols, rows)
            }
            TerminalBackendKind.PRIVILEGED_SHIZUKU -> {
                openPrivilegedTransport(AccessBackend.SHIZUKU, spec.workingDirectory, cols, rows)
            }
            TerminalBackendKind.REMOTE_SSH -> {
                val manager = remoteManager ?: throw IOException("远程连接管理器未初始化")
                val profileId = spec.remoteProfileId
                    ?: throw IOException("缺少 SFTP 远程配置 ID")
                val sshHandle = manager.openSshShell(
                    profileId = profileId,
                    initialRemoteDir = spec.workingDirectory,
                    cols = cols,
                    rows = rows,
                )
                SshTerminalTransport(sshHandle)
            }
        }
    }

    private fun openPrivilegedTransport(
        backend: AccessBackend,
        cwd: String,
        cols: Int,
        rows: Int,
    ): TerminalTransport {
        val service = privilegedManager?.serviceFor(backend)
            ?: throw IOException(
                if (backend == AccessBackend.ROOT) {
                    "Root 服务尚未连接，请先在顶栏显式连接 Root 后再启动 Root Shell"
                } else {
                    "Shizuku 服务尚未连接，请先连接 Shizuku 后再启动 Shizuku Shell"
                },
            )
        val ptyId = ptyIdSeq.getAndIncrement()
        val pfd = service.openPtySession(ptyId, cwd, cols, rows)
        return PrivilegedPtyTransport(service, ptyId, pfd)
    }

    private fun buildFriendlyError(spec: TerminalSessionSpec, err: Throwable): String {
        val raw = err.message ?: err.javaClass.simpleName
        return if (spec.backendKind == TerminalBackendKind.LOCAL_ORDINARY && raw.contains("errno=13")) {
            "$raw（当前设备 SELinux 限制了普通应用打开 PTY，可连接 Root 或 Shizuku 后切换特权终端）"
        } else {
            raw
        }
    }

    private class LocalPtyTransport(
        private val handle: SpawnedPtyHandle,
    ) : TerminalTransport {
        private val closed = AtomicBoolean(false)
        override val inputStream: InputStream = FileInputStream(handle.masterPfd.fileDescriptor)
        override val outputStream: OutputStream = FileOutputStream(handle.masterPfd.fileDescriptor)

        override fun resize(cols: Int, rows: Int) {
            if (!closed.get()) {
                NativePtyBridge.resizePty(handle.masterPfd.fd, cols, rows)
            }
        }

        override fun pollExitCode(): Int? {
            val code = NativePtyBridge.waitProcessNoHang(handle.childPid)
            return if (code == NativePtyBridge.PROCESS_STILL_RUNNING || code < 0) null else code
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { outputStream.close() }
            runCatching { inputStream.close() }
            runCatching { handle.masterPfd.close() }
            NativePtyBridge.terminateProcess(handle.childPid)
        }
    }

    private class PrivilegedPtyTransport(
        private val service: io.github.eltancex.ftsfilemanager.ipc.IPrivilegedFsService,
        private val ptySessionId: Long,
        private val clientPfd: ParcelFileDescriptor,
    ) : TerminalTransport {
        private val closed = AtomicBoolean(false)
        override val inputStream: InputStream = FileInputStream(clientPfd.fileDescriptor)
        override val outputStream: OutputStream = FileOutputStream(clientPfd.fileDescriptor)

        override fun resize(cols: Int, rows: Int) {
            if (!closed.get()) {
                runCatching { service.resizePtySession(ptySessionId, cols, rows) }
            }
        }

        override fun pollExitCode(): Int? = 0

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { outputStream.close() }
            runCatching { inputStream.close() }
            runCatching { clientPfd.close() }
            runCatching { service.closePtySession(ptySessionId) }
        }
    }

    private class SshTerminalTransport(
        private val handle: SshShellHandle,
    ) : TerminalTransport {
        override val inputStream: InputStream get() = handle.inputStream
        override val outputStream: OutputStream get() = handle.outputStream

        override fun resize(cols: Int, rows: Int) {
            handle.resize(cols, rows)
        }

        override fun pollExitCode(): Int? = handle.exitStatus.takeIf { it >= 0 }

        override fun close() {
            handle.close()
        }
    }

    companion object {
        const val MAX_SESSIONS = 8
        private const val MAX_TRANSCRIPT_CHARS = 8192
        private const val TRANSPORT_RESIZE_DEBOUNCE_MS = 60L
        val TERMINAL_BG = Color(TerminalColorPalette.DEFAULT_BG_ARGB)
        val TERMINAL_FG = Color(TerminalColorPalette.DEFAULT_FG_ARGB)
    }
}
