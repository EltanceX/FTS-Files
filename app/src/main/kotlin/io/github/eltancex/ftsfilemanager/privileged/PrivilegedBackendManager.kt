package io.github.eltancex.ftsfilemanager.privileged

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import io.github.eltancex.ftsfilemanager.BuildConfig
import io.github.eltancex.ftsfilemanager.diagnostics.DiagnosticErrorSnapshot
import io.github.eltancex.ftsfilemanager.diagnostics.DiagnosticLevel
import io.github.eltancex.ftsfilemanager.diagnostics.DiagnosticsLogStore
import io.github.eltancex.ftsfilemanager.ipc.IPrivilegedFsService
import io.github.eltancex.ftsfilemanager.nativebridge.NativeDirListResult
import io.github.eltancex.ftsfilemanager.nativebridge.NativeMountSpace
import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import io.github.eltancex.ftsfilemanager.nativebridge.NativeSearchResult
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class ConnectionPhase(val label: String) {
    DISCONNECTED("未连接"),
    CONNECTING("连接中..."),
    CONNECTED("已连接"),
    UNAVAILABLE("不可用"),
    PERMISSION_REQUIRED("需要授权"),
    ERROR("连接失败"),
}

data class PrivilegedEndpointState(
    val phase: ConnectionPhase = ConnectionPhase.DISCONNECTED,
    val uid: Int? = null,
    val pid: Int? = null,
    val mountNamespace: String? = null,
    val selinuxLabel: String? = null,
    val mounts: List<MountPointEntry> = emptyList(),
    val message: String? = null,
    val nativeLoaded: Boolean? = null,
    val nativeLoadError: String? = null,
    val mountInfoRawBytes: Long? = null,
    val usedMountMasterFallback: Boolean = false,
    val lastError: DiagnosticErrorSnapshot? = null,
) {
    val isConnected: Boolean get() = phase == ConnectionPhase.CONNECTED
}

data class PrivilegedConnectionsState(
    val root: PrivilegedEndpointState = PrivilegedEndpointState(),
    val shizuku: PrivilegedEndpointState = PrivilegedEndpointState(),
)

class PrivilegedBackendManager(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { runnable -> mainHandler.post(runnable) }
    private val executor = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private val diagnostics = DiagnosticsLogStore.shared

    private var rootConnection: ManagedConnection? = null
    private var shizukuConnection: ManagedConnection? = null
    private var shizukuArgs: Shizuku.UserServiceArgs? = null
    private var ownedFallbackRootShell: Shell? = null

    @Volatile
    var lastShellProbeFacts: Map<String, String> = emptyMap()
        private set

    private val _state = MutableStateFlow(PrivilegedConnectionsState())
    val state: StateFlow<PrivilegedConnectionsState> = _state.asStateFlow()

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_PERMISSION_REQ_CODE) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                diagnostics.record("Shizuku", "PERMISSION", DiagnosticLevel.INFO, "Shizuku 授权已通过，准备启动 UserService")
                connectShizuku()
            } else {
                diagnostics.record("Shizuku", "PERMISSION", DiagnosticLevel.WARN, "Shizuku 授权被用户拒绝")
                _state.update {
                    it.copy(
                        shizuku = PrivilegedEndpointState(
                            phase = ConnectionPhase.PERMISSION_REQUIRED,
                            message = "Shizuku 授权被拒绝",
                        ),
                    )
                }
            }
        }
    }

    init {
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermissionListener) }
        refreshShizukuAvailability()
    }

    private inner class ManagedConnection(
        val isRoot: Boolean,
        val attemptLabel: String,
    ) : ServiceConnection {
        val future = CompletableFuture<IPrivilegedFsService>()
        @Volatile var bound = false
        @Volatile var remote: IPrivilegedFsService? = null
        @Volatile var rawBinder: IBinder? = null

        private val deathRecipient = IBinder.DeathRecipient {
            val tag = if (isRoot) "Root" else "Shizuku"
            diagnostics.record(
                category = tag,
                stage = "BINDER_DEATH",
                level = DiagnosticLevel.WARN,
                message = "$tag 远端服务 Binder 意外终止 ($attemptLabel)",
            )
            onConnectionLost(this, if (isRoot) "Root 远端进程已退出 (Binder Died)" else "Shizuku 远端进程已退出 (Binder Died)")
        }

        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val tag = if (isRoot) "Root" else "Shizuku"
            if (service == null) {
                diagnostics.record(tag, "BIND_SERVICE", DiagnosticLevel.ERROR, "$tag onServiceConnected 返回空 Binder ($attemptLabel)")
                onConnectionLost(this, "服务返回空 Binder")
                return
            }
            val iface = IPrivilegedFsService.Stub.asInterface(service)
            synchronized(lock) {
                val active = if (isRoot) rootConnection else shizukuConnection
                if (active !== this) {
                    mainHandler.post { unbindConnection(this) }
                    return
                }
                bound = true
                rawBinder = service
                remote = iface
                runCatching { service.linkToDeath(deathRecipient, 0) }
                diagnostics.record(tag, "BIND_SERVICE", DiagnosticLevel.INFO, "已收到 $tag ServiceConnection Binder ($attemptLabel)")
                future.complete(iface)
            }
        }

        fun unlinkDeathSafely() {
            val b = rawBinder ?: return
            rawBinder = null
            runCatching { b.unlinkToDeath(deathRecipient, 0) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            diagnostics.record(
                category = if (isRoot) "Root" else "Shizuku",
                stage = "DISCONNECTED",
                level = DiagnosticLevel.WARN,
                message = "onServiceDisconnected ($attemptLabel)",
            )
            onConnectionLost(this, if (isRoot) "Root 服务已断开" else "Shizuku 服务已断开")
        }

        override fun onBindingDied(name: ComponentName?) {
            diagnostics.record(
                category = if (isRoot) "Root" else "Shizuku",
                stage = "BINDING_DIED",
                level = DiagnosticLevel.WARN,
                message = "onBindingDied ($attemptLabel)",
            )
            onConnectionLost(this, if (isRoot) "Root 进程已退出" else "Shizuku 进程已退出")
        }

        override fun onNullBinding(name: ComponentName?) {
            diagnostics.record(
                category = if (isRoot) "Root" else "Shizuku",
                stage = "NULL_BINDING",
                level = DiagnosticLevel.ERROR,
                message = "onNullBinding ($attemptLabel)",
            )
            onConnectionLost(this, if (isRoot) "Root 绑定失败" else "Shizuku 绑定失败")
        }
    }

    private data class RootAttemptOutcome(
        val success: Boolean,
        val shellConfirmedRoot: Boolean,
        val failedStage: String = "",
        val error: Throwable? = null,
        val endpointState: PrivilegedEndpointState? = null,
        val shellForProbe: Shell? = null,
    )

    fun refreshShizukuAvailability() {
        val current = _state.value.shizuku
        if (current.isConnected || current.phase == ConnectionPhase.CONNECTING) return
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) {
            _state.update {
                it.copy(shizuku = PrivilegedEndpointState(phase = ConnectionPhase.UNAVAILABLE, message = "未检测到运行中的 Shizuku 服务"))
            }
            return
        }
        val granted = runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        _state.update {
            it.copy(
                shizuku = PrivilegedEndpointState(
                    phase = if (granted) ConnectionPhase.DISCONNECTED else ConnectionPhase.PERMISSION_REQUIRED,
                    message = if (granted) "Shizuku 就绪，可点击连接" else "Shizuku 已运行，需授权后连接",
                ),
            )
        }
    }

    fun connectRoot() {
        val initialConn = synchronized(lock) {
            if (rootConnection != null) return
            ManagedConnection(isRoot = true, attemptLabel = "mount-master").also { rootConnection = it }
        }
        _state.update {
            it.copy(root = PrivilegedEndpointState(phase = ConnectionPhase.CONNECTING, message = "正在请求 Root 授权并启动服务..."))
        }
        diagnostics.record("Root", "START", DiagnosticLevel.INFO, "用户触发显式连接 Root (libsu 6.0.0)")

        executor.execute {
            val primaryOutcome = runRootAttempt(conn = initialConn, useMountMaster = true)
            if (primaryOutcome.success && primaryOutcome.endpointState != null) {
                synchronized(lock) {
                    if (rootConnection === initialConn) {
                        _state.update { it.copy(root = primaryOutcome.endpointState) }
                    }
                }
                return@execute
            }

            // If user manually disconnected mid-flight, stop cleanly
            val stillConnecting = synchronized(lock) { rootConnection === initialConn }
            if (!stillConnecting) {
                mainHandler.post { unbindConnection(initialConn) }
                closeRootShells()
                return@execute
            }

            // Automatic compatibility fallback: if root shell was confirmed (su granted) but
            // FLAG_MOUNT_MASTER RootService binding/inspect failed (common on some Android 11/12 ROMs),
            // retry once with a standard root shell without FLAG_MOUNT_MASTER.
            var finalOutcome = primaryOutcome
            if (primaryOutcome.shellConfirmedRoot) {
                diagnostics.record(
                    category = "Root",
                    stage = "FALLBACK",
                    level = DiagnosticLevel.WARN,
                    message = "mount-master 模式在阶段 ${primaryOutcome.failedStage} 失败，尝试回退标准 Root Shell 重连",
                    detail = primaryOutcome.error?.let { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" },
                )
                mainHandler.post { unbindConnection(initialConn) }
                closeRootShells()

                val fallbackConn = ManagedConnection(isRoot = true, attemptLabel = "standard-su-fallback")
                val replaced = synchronized(lock) {
                    if (rootConnection !== initialConn) {
                        false
                    } else {
                        rootConnection = fallbackConn
                        true
                    }
                }
                if (replaced) {
                    _state.update {
                        it.copy(
                            root = PrivilegedEndpointState(
                                phase = ConnectionPhase.CONNECTING,
                                message = "标准挂载模式失败，正在回退兼容模式重连 Root...",
                            ),
                        )
                    }
                    val fallbackOutcome = runRootAttempt(conn = fallbackConn, useMountMaster = false)
                    if (fallbackOutcome.success && fallbackOutcome.endpointState != null) {
                        synchronized(lock) {
                            if (rootConnection === fallbackConn) {
                                _state.update { it.copy(root = fallbackOutcome.endpointState) }
                            }
                        }
                        return@execute
                    }
                    finalOutcome = fallbackOutcome
                    mainHandler.post { unbindConnection(fallbackConn) }
                }
            } else {
                mainHandler.post { unbindConnection(initialConn) }
            }

            // Capture safe root shell environment probe facts before closing shell if root was granted
            val probeShell = finalOutcome.shellForProbe ?: primaryOutcome.shellForProbe
            val probeFacts = if (probeShell != null && finalOutcome.shellConfirmedRoot) {
                collectRootShellProbeFacts(probeShell)
            } else {
                emptyMap()
            }
            if (probeFacts.isNotEmpty()) {
                lastShellProbeFacts = probeFacts
            }

            val rootErr = finalOutcome.error
            val cause = DiagnosticsLogStore.unwrapMeaningfulCause(rootErr)
            val rawMessage = cause?.message?.takeIf { it.isNotBlank() } ?: rootErr?.message ?: "Root 服务启动失败"
            val extras = LinkedHashMap<String, String>().apply {
                put("failedStage", finalOutcome.failedStage)
                put("shellConfirmedRoot", finalOutcome.shellConfirmedRoot.toString())
                put("primaryAttemptStage", primaryOutcome.failedStage)
                primaryOutcome.error?.let {
                    val primaryCause = DiagnosticsLogStore.unwrapMeaningfulCause(it)
                    put("primaryError", "${primaryCause?.javaClass?.simpleName}: ${primaryCause?.message.orEmpty()}")
                }
                put("fallbackAttempted", primaryOutcome.shellConfirmedRoot.toString())
                probeFacts.forEach { (k, v) -> put("probe.$k", v) }
            }
            val snapshot = diagnostics.recordError(
                category = "Root",
                stage = finalOutcome.failedStage.ifBlank { "CONNECT" },
                title = "Root 服务连接失败",
                summary = rawMessage,
                throwable = rootErr,
                extras = extras,
            )
            Log.w(TAG, "Root connect failed at stage=${finalOutcome.failedStage}", rootErr)
            synchronized(lock) {
                if (rootConnection != null) {
                    rootConnection = null
                    _state.update {
                        it.copy(
                            root = PrivilegedEndpointState(
                                phase = ConnectionPhase.ERROR,
                                message = "$rawMessage（可在超级用户菜单或设置导出诊断报告）",
                                lastError = snapshot,
                            ),
                        )
                    }
                }
            }
            closeRootShells()
        }
    }

    private fun runRootAttempt(
        conn: ManagedConnection,
        useMountMaster: Boolean,
    ): RootAttemptOutcome {
        val modeLabel = if (useMountMaster) "mount-master" else "standard-su"
        var stage = "SHELL_CHECK"
        var shellConfirmedRoot = false
        var activeShell: Shell? = null
        val startMs = System.currentTimeMillis()
        try {
            diagnostics.record("Root", stage, DiagnosticLevel.INFO, "开始获取 Root Shell ($modeLabel)")
            val shell = if (useMountMaster) {
                Shell.getShell()
            } else {
                Shell.Builder.create()
                    .setTimeout(15)
                    .build()
                    .also { ownedFallbackRootShell = it }
            }
            activeShell = shell
            if (!shell.isRoot) {
                throw IllegalStateException("Root 授权被拒绝或未检测到 su（请在 KernelSU/Magisk 中授予本应用权限）")
            }
            shellConfirmedRoot = true
            diagnostics.record(
                "Root",
                stage,
                DiagnosticLevel.INFO,
                "Root Shell 授权通过 ($modeLabel, 耗时 ${System.currentTimeMillis() - startMs} ms)",
            )

            stage = "BIND_SERVICE"
            val intent = Intent(appContext, RootFsService::class.java)
            val taskFuture = CompletableFuture<Shell.Task?>()
            mainHandler.post {
                synchronized(lock) {
                    if (rootConnection !== conn) {
                        taskFuture.completeExceptionally(IllegalStateException("Root 连接已取消"))
                        return@post
                    }
                    try {
                        conn.bound = true
                        val bindTask = RootService.bindOrTask(intent, mainExecutor, conn)
                        taskFuture.complete(bindTask)
                    } catch (err: Throwable) {
                        taskFuture.completeExceptionally(err)
                    }
                }
            }
            val bindTask = taskFuture.get(10, TimeUnit.SECONDS)
            if (bindTask != null) {
                diagnostics.record("Root", stage, DiagnosticLevel.INFO, "通过当前 Shell 启动 RootService 进程 ($modeLabel)")
                shell.execTask(bindTask)
            } else {
                diagnostics.record("Root", stage, DiagnosticLevel.INFO, "复用已运行的 RootService 进程 ($modeLabel)")
            }

            val remote = conn.future.get(18, TimeUnit.SECONDS)

            stage = "INSPECT_HANDSHAKE"
            val info = remote.inspect()
            val uid = info.getInt("uid", -1)
            val pid = info.getInt("pid", -1)
            val namespace = info.getString("namespace")
            val selinux = info.getString("selinux")
            val nativeLoaded = info.getBoolean("nativeLoaded", true)
            val nativeLoadError = info.getString("nativeLoadError")
            val mountInfoRawBytes = info.getLong("mountInfoRawBytes", -1L).takeIf { it >= 0L }
            check(uid == 0) { "Root 服务未运行在 uid=0 (实际 uid=$uid)" }
            diagnostics.record(
                "Root",
                stage,
                DiagnosticLevel.INFO,
                "握手成功 ($modeLabel): uid=$uid pid=$pid nativeLoaded=$nativeLoaded mountInfoRawBytes=${mountInfoRawBytes ?: -1}",
                detail = nativeLoadError,
            )

            stage = "LOAD_MOUNTS"
            val mountsResult = runCatching { readMountInfoViaService(remote) }
            val mounts = mountsResult.getOrElse { mountErr ->
                diagnostics.record(
                    "Root",
                    stage,
                    DiagnosticLevel.WARN,
                    "管道读取挂载表失败，已降级为空列表（不影响 Root 连接）",
                    detail = "${mountErr.javaClass.simpleName}: ${mountErr.message.orEmpty()}",
                )
                emptyList()
            }
            val modeSuffix = if (useMountMaster) "" else " · 兼容模式"
            val nativeWarn = if (!nativeLoaded) " · NDK 未加载" else ""
            diagnostics.record(
                "Root",
                "CONNECTED",
                DiagnosticLevel.INFO,
                "Root 已连接 ($modeLabel): uid=$uid pid=$pid mounts=${mounts.size} 总耗时=${System.currentTimeMillis() - startMs} ms",
            )
            return RootAttemptOutcome(
                success = true,
                shellConfirmedRoot = true,
                endpointState = PrivilegedEndpointState(
                    phase = ConnectionPhase.CONNECTED,
                    uid = uid,
                    pid = pid,
                    mountNamespace = namespace,
                    selinuxLabel = selinux,
                    mounts = mounts,
                    nativeLoaded = nativeLoaded,
                    nativeLoadError = nativeLoadError,
                    mountInfoRawBytes = mountInfoRawBytes,
                    usedMountMasterFallback = !useMountMaster,
                    message = "Root 已连接 (uid=0, ${mounts.size} 个挂载点$modeSuffix$nativeWarn)",
                ),
            )
        } catch (err: Throwable) {
            return RootAttemptOutcome(
                success = false,
                shellConfirmedRoot = shellConfirmedRoot,
                failedStage = stage,
                error = err,
                shellForProbe = activeShell,
            )
        }
    }

    private fun collectRootShellProbeFacts(shell: Shell): Map<String, String> {
        val facts = LinkedHashMap<String, String>()
        runCatching {
            val out = ArrayList<String>()
            val cmd = listOf(
                "echo ID=$(id 2>&1)",
                "echo SUV=$(su -v 2>&1)",
                "echo ENFORCE=$(getenforce 2>&1)",
                "echo KERNEL=$(uname -r 2>&1)",
                "echo MOUNT_BYTES=$(wc -c < /proc/self/mountinfo 2>&1)",
                "echo MOUNT_LINES=$(wc -l < /proc/self/mountinfo 2>&1)",
            )
            shell.newJob().add(*cmd.toTypedArray()).to(out).exec()
            out.forEach { line ->
                val idx = line.indexOf('=')
                if (idx > 0) {
                    val key = line.substring(0, idx).trim()
                    val value = line.substring(idx + 1).trim()
                    if (key.isNotEmpty() && value.isNotEmpty()) {
                        facts[key] = value
                    }
                }
            }
        }
        return facts
    }

    fun disconnectRoot() {
        val previous = synchronized(lock) {
            val cur = rootConnection
            rootConnection = null
            cur?.future?.completeExceptionally(IllegalStateException("Root 已手动断开"))
            cur
        }
        diagnostics.record("Root", "DISCONNECT", DiagnosticLevel.INFO, "用户手动断开 Root")
        _state.update { it.copy(root = PrivilegedEndpointState(phase = ConnectionPhase.DISCONNECTED, message = "Root 已断开")) }
        if (previous != null) {
            mainHandler.post { unbindConnection(previous) }
            executor.execute { closeRootShells() }
        }
    }

    fun connectShizuku() {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) {
            _state.update {
                it.copy(shizuku = PrivilegedEndpointState(phase = ConnectionPhase.UNAVAILABLE, message = "Shizuku 未启动或未安装"))
            }
            return
        }
        if (Shizuku.isPreV11()) {
            _state.update {
                it.copy(shizuku = PrivilegedEndpointState(phase = ConnectionPhase.UNAVAILABLE, message = "需要 Shizuku v11 以上版本"))
            }
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            _state.update {
                it.copy(shizuku = PrivilegedEndpointState(phase = ConnectionPhase.PERMISSION_REQUIRED, message = "正在请求 Shizuku 授权..."))
            }
            runCatching { Shizuku.requestPermission(SHIZUKU_PERMISSION_REQ_CODE) }
            return
        }

        val conn = synchronized(lock) {
            if (shizukuConnection != null) return
            ManagedConnection(isRoot = false, attemptLabel = "shizuku").also { shizukuConnection = it }
        }
        _state.update {
            it.copy(shizuku = PrivilegedEndpointState(phase = ConnectionPhase.CONNECTING, message = "正在启动 Shizuku UserService..."))
        }
        diagnostics.record("Shizuku", "START", DiagnosticLevel.INFO, "用户触发显式连接 Shizuku UserService")

        executor.execute {
            var stage = "BIND_SERVICE"
            try {
                val args = Shizuku.UserServiceArgs(
                    ComponentName(appContext.packageName, ShizukuFsService::class.java.name),
                )
                    .daemon(false)
                    .processNameSuffix("shizuku_fs")
                    .debuggable(BuildConfig.DEBUG)
                    .version(BuildConfig.VERSION_CODE)
                shizukuArgs = args

                mainHandler.post {
                    synchronized(lock) {
                        if (shizukuConnection !== conn) return@post
                        try {
                            conn.bound = true
                            Shizuku.bindUserService(args, conn)
                        } catch (err: Exception) {
                            conn.future.completeExceptionally(err)
                        }
                    }
                }
                val remote = conn.future.get(15, TimeUnit.SECONDS)

                stage = "INSPECT_HANDSHAKE"
                val info = remote.inspect()
                val uid = info.getInt("uid", -1)
                val pid = info.getInt("pid", -1)
                val nativeLoaded = info.getBoolean("nativeLoaded", true)
                val nativeLoadError = info.getString("nativeLoadError")
                val mountInfoRawBytes = info.getLong("mountInfoRawBytes", -1L).takeIf { it >= 0L }

                stage = "LOAD_MOUNTS"
                val mounts = runCatching { readMountInfoViaService(remote) }.getOrElse { mountErr ->
                    diagnostics.record(
                        "Shizuku",
                        stage,
                        DiagnosticLevel.WARN,
                        "Shizuku 管道读取挂载表失败，已降级为空列表",
                        detail = "${mountErr.javaClass.simpleName}: ${mountErr.message.orEmpty()}",
                    )
                    emptyList()
                }
                diagnostics.record(
                    "Shizuku",
                    "CONNECTED",
                    DiagnosticLevel.INFO,
                    "Shizuku 已连接: uid=$uid pid=$pid nativeLoaded=$nativeLoaded mounts=${mounts.size}",
                )
                synchronized(lock) {
                    if (shizukuConnection !== conn) return@execute
                    _state.update {
                        it.copy(
                            shizuku = PrivilegedEndpointState(
                                phase = ConnectionPhase.CONNECTED,
                                uid = uid,
                                pid = pid,
                                mountNamespace = info.getString("namespace"),
                                selinuxLabel = info.getString("selinux"),
                                mounts = mounts,
                                nativeLoaded = nativeLoaded,
                                nativeLoadError = nativeLoadError,
                                mountInfoRawBytes = mountInfoRawBytes,
                                message = "Shizuku 已连接 (uid=$uid)",
                            ),
                        )
                    }
                }
            } catch (err: Exception) {
                Log.w(TAG, "Shizuku connect failed at stage=$stage", err)
                val cause = DiagnosticsLogStore.unwrapMeaningfulCause(err)
                val rawMessage = cause?.message?.takeIf { it.isNotBlank() } ?: err.message ?: "Shizuku UserService 启动失败"
                val snapshot = diagnostics.recordError(
                    category = "Shizuku",
                    stage = stage,
                    title = "Shizuku 服务连接失败",
                    summary = rawMessage,
                    throwable = err,
                )
                synchronized(lock) {
                    if (shizukuConnection === conn) {
                        shizukuConnection = null
                        _state.update {
                            it.copy(
                                shizuku = PrivilegedEndpointState(
                                    phase = ConnectionPhase.ERROR,
                                    message = rawMessage,
                                    lastError = snapshot,
                                ),
                            )
                        }
                    }
                }
                mainHandler.post { unbindConnection(conn) }
            }
        }
    }

    fun disconnectShizuku() {
        val previous = synchronized(lock) {
            val cur = shizukuConnection
            shizukuConnection = null
            cur?.future?.completeExceptionally(IllegalStateException("Shizuku 已断开"))
            cur
        }
        diagnostics.record("Shizuku", "DISCONNECT", DiagnosticLevel.INFO, "用户手动断开 Shizuku")
        _state.update { it.copy(shizuku = PrivilegedEndpointState(phase = ConnectionPhase.DISCONNECTED, message = "Shizuku 已断开")) }
        if (previous != null) {
            mainHandler.post { unbindConnection(previous) }
        }
    }

    fun serviceFor(backend: AccessBackend): IPrivilegedFsService? = synchronized(lock) {
        val conn = when (backend) {
            AccessBackend.ROOT -> rootConnection
            AccessBackend.SHIZUKU -> shizukuConnection
            AccessBackend.ORDINARY, AccessBackend.SMB, AccessBackend.SFTP, AccessBackend.FTP, AccessBackend.FTPS -> return null
        }
        val remote = conn?.remote ?: return null
        if (!remote.asBinder().isBinderAlive) return null
        remote
    }

    private fun readMountInfoViaService(service: IPrivilegedFsService): List<MountPointEntry> {
        val pipe = ParcelFileDescriptor.createPipe()
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        return try {
            writeEnd.use { w ->
                service.readMountInfoToPipe(w)
            }
            val raw = ParcelFileDescriptor.AutoCloseInputStream(readEnd).bufferedReader(Charsets.UTF_8).use { it.readText() }
            MountInfoParser.parseMountInfo(raw)
        } catch (err: Throwable) {
            runCatching { readEnd.close() }
            runCatching { writeEnd.close() }
            throw err
        }
    }

    fun listDirectoryViaService(
        service: IPrivilegedFsService,
        path: String,
        isReadOnlyMount: Boolean,
        maxEntries: Int = 200_000,
    ): NativeDirListResult {
        val pipe = ParcelFileDescriptor.createPipe()
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        return try {
            writeEnd.use { w ->
                service.listDirectoryToPipe(path, maxEntries, w)
            }
            val bytes = ParcelFileDescriptor.AutoCloseInputStream(readEnd).use { input ->
                val baos = ByteArrayOutputStream(8192)
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    baos.write(buf, 0, n)
                }
                baos.toByteArray()
            }
            NativePosixFs.decodeFts1Packet(path, bytes, isReadOnlyMount)
        } catch (err: Exception) {
            Log.w(TAG, "Pipe directory list failed for $path", err)
            diagnostics.recordError(
                category = "PrivilegedIPC",
                stage = "LIST_DIR",
                title = "特权目录读取失败",
                summary = err.message ?: "管道目录读取失败",
                throwable = err,
                extras = mapOf("path" to path),
            )
            runCatching { readEnd.close() }
            runCatching { writeEnd.close() }
            NativeDirListResult(errnoCode = -2, entries = emptyList())
        }
    }

    fun statMountViaService(service: IPrivilegedFsService, path: String): NativeMountSpace {
        val raw = runCatching { service.statMountAndSpace(path) }.getOrNull()
            ?: return NativeMountSpace(-1, false, -1L, -1L)
        if (raw.size < 4) return NativeMountSpace(-1, false, -1L, -1L)
        return NativeMountSpace(
            errnoCode = raw[0].toInt(),
            isReadOnly = raw[1] != 0L,
            totalBytes = raw[2],
            availableBytes = raw[3],
        )
    }

    fun searchDirectoryViaService(
        service: IPrivilegedFsService,
        rootPath: String,
        query: String,
        matchMode: Int,
        caseSensitive: Boolean,
        includeHidden: Boolean,
        kindFilter: Int,
        minSizeBytes: Long,
        maxSizeBytes: Long,
        maxDepth: Int,
        maxResults: Int,
        searchId: Long,
    ): NativeSearchResult {
        val pipe = ParcelFileDescriptor.createPipe()
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        return try {
            writeEnd.use { w ->
                service.searchDirectoryToPipe(
                    rootPath,
                    query,
                    matchMode,
                    caseSensitive,
                    includeHidden,
                    kindFilter,
                    minSizeBytes,
                    maxSizeBytes,
                    maxDepth,
                    maxResults,
                    searchId,
                    w,
                )
            }
            val bytes = ParcelFileDescriptor.AutoCloseInputStream(readEnd).use { input ->
                val baos = ByteArrayOutputStream(8192)
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    baos.write(buf, 0, n)
                }
                baos.toByteArray()
            }
            NativePosixFs.decodeFts2SearchPacket(bytes)
        } catch (err: Exception) {
            Log.w(TAG, "Pipe directory search failed for $rootPath", err)
            runCatching { readEnd.close() }
            runCatching { writeEnd.close() }
            NativeSearchResult(-2, emptyList(), 0, 0L, truncated = false, cancelled = false)
        }
    }

    fun installApkViaBackend(
        backend: AccessBackend,
        apkPath: String,
        options: ApkInstallOptions,
        onProgress: (ApkInstallProgress) -> Unit,
    ): ApkInstallResult {
        val service = serviceFor(backend)
            ?: return ApkInstallResult(
                success = false,
                exitCode = -2,
                summary = "尚未连接 ${backend.displayLabel}，请先显式连接后重试",
                rawOutput = "",
            )
        val pipe = ParcelFileDescriptor.createPipe()
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        var state = ApkInstallProgress(stage = ApkInstallStage.PREPARING)
        onProgress(state)
        return try {
            writeEnd.use { w ->
                service.installApkToPipe(
                    apkPath,
                    options.replaceExisting,
                    options.allowTest,
                    options.allowDowngrade,
                    options.grantPermissions,
                    w,
                )
            }
            ParcelFileDescriptor.AutoCloseInputStream(readEnd).bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    state = PrivilegedApkInstaller.reducePipeLine(state, line)
                    onProgress(state)
                }
            }
            state.result ?: ApkInstallResult(
                success = false,
                exitCode = -2,
                summary = "特权安装管道意外中断，未收到安装结果",
                rawOutput = state.logLines.joinToString("\n"),
            )
        } catch (err: Exception) {
            Log.w(TAG, "Privileged APK install failed for $apkPath via $backend", err)
            runCatching { readEnd.close() }
            runCatching { writeEnd.close() }
            ApkInstallResult(
                success = false,
                exitCode = -2,
                summary = err.message ?: "特权安装通道调用失败",
                rawOutput = state.logLines.joinToString("\n"),
            )
        }
    }

    private fun onConnectionLost(conn: ManagedConnection, reason: String) {
        conn.bound = false
        conn.unlinkDeathSafely()
        synchronized(lock) {
            if (conn.isRoot) {
                if (rootConnection !== conn) return
                rootConnection = null
                _state.update {
                    it.copy(root = PrivilegedEndpointState(phase = ConnectionPhase.DISCONNECTED, message = reason))
                }
            } else {
                if (shizukuConnection !== conn) return
                shizukuConnection = null
                _state.update {
                    it.copy(shizuku = PrivilegedEndpointState(phase = ConnectionPhase.DISCONNECTED, message = reason))
                }
            }
            conn.future.completeExceptionally(IllegalStateException(reason))
        }
    }

    private fun unbindConnection(conn: ManagedConnection) {
        conn.unlinkDeathSafely()
        if (!conn.bound) return
        conn.bound = false
        if (conn.isRoot) {
            runCatching { RootService.unbind(conn) }
        } else {
            val args = shizukuArgs
            if (args != null) {
                runCatching { Shizuku.unbindUserService(args, conn, true) }
            }
        }
    }

    private fun closeRootShells() {
        runCatching { Shell.getCachedShell()?.close() }
        val fallback = ownedFallbackRootShell
        ownedFallbackRootShell = null
        runCatching { fallback?.close() }
    }

    companion object {
        private const val TAG = "FtsPrivileged"
        private const val SHIZUKU_PERMISSION_REQ_CODE = 4001

        @Volatile
        private var sharedInstance: PrivilegedBackendManager? = null

        init {
            Shell.setDefaultBuilder(
                Shell.Builder.create()
                    .setFlags(Shell.FLAG_MOUNT_MASTER)
                    .setTimeout(15),
            )
        }

        fun getShared(context: Context): PrivilegedBackendManager {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: PrivilegedBackendManager(context.applicationContext).also {
                    sharedInstance = it
                }
            }
        }
    }
}
