package io.github.eltancex.ftsfilemanager.terminal

import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat

enum class TerminalBackendKind(
    val badge: String,
    val label: String,
) {
    LOCAL_ORDINARY("SH", "本地 Shell"),
    PRIVILEGED_ROOT("ROOT", "Root Shell (uid=0)"),
    PRIVILEGED_SHIZUKU("SHIZUKU", "Shizuku Shell (UID 2000)"),
    REMOTE_SSH("SSH", "远程 SSH 终端"),
}

enum class TerminalSessionPhase(val label: String) {
    CONNECTING("连接中…"),
    RUNNING("运行中"),
    EXITED("已退出"),
    ERROR("启动失败"),
}

data class TerminalSessionSpec(
    val backendKind: TerminalBackendKind,
    val workingDirectory: String,
    val remoteProfileId: String? = null,
    val remoteDisplayName: String? = null,
)

data class TerminalTabSummary(
    val id: String,
    val title: String,
    val spec: TerminalSessionSpec,
    val phase: TerminalSessionPhase = TerminalSessionPhase.CONNECTING,
    val exitCode: Int? = null,
    val errorMessage: String? = null,
    val cols: Int = 80,
    val rows: Int = 24,
    val hasUnreadOutput: Boolean = false,
) {
    val isAlive: Boolean
        get() = phase == TerminalSessionPhase.CONNECTING || phase == TerminalSessionPhase.RUNNING
}

data class TerminalManagerUiState(
    val sessions: List<TerminalTabSummary> = emptyList(),
    val activeSessionId: String? = null,
    val isDialogExpanded: Boolean = false,
    val fontSizeSp: Float = DEFAULT_FONT_SIZE_SP,
    val stickyCtrl: Boolean = false,
    val stickyAlt: Boolean = false,
    val softKeyboardVisible: Boolean = true,
) {
    val hasActiveSessions: Boolean get() = sessions.isNotEmpty()
    val runningCount: Int get() = sessions.count { it.isAlive }
    val activeSession: TerminalTabSummary?
        get() = sessions.firstOrNull { it.id == activeSessionId } ?: sessions.firstOrNull()

    companion object {
        const val MIN_FONT_SIZE_SP = 9f
        const val MAX_FONT_SIZE_SP = 24f
        const val DEFAULT_FONT_SIZE_SP = 13f
    }
}

object TerminalBackendResolver {
    private val ANSI_CSI_REGEX = Regex("\u001B\\[[0-?]*[ -/]*[@-~]")
    private val ANSI_OSC_REGEX = Regex("\u001B\\][^\\u0007\\u001B]*(?:\\u0007|\\u001B\\\\)")
    private val ANSI_ESC_REGEX = Regex("\u001B[@-Z\\\\-_]")

    /**
     * Resolves the safest default terminal backend for a given explorer tab while strictly
     * preserving the Ordinary-first invariant (never auto-elevating Root / Shizuku).
     */
    fun resolveDefaultSpec(
        tabPath: String,
        tabBackend: AccessBackend,
        rootConnected: Boolean,
        shizukuConnected: Boolean,
        remoteProfileName: String? = null,
        fallbackLocalDir: String = "/storage/emulated/0",
    ): TerminalSessionSpec {
        return when (tabBackend) {
            AccessBackend.SFTP -> {
                val profileId = PathFormat.remoteProfileId(tabPath)
                if (!profileId.isNullOrBlank()) {
                    TerminalSessionSpec(
                        backendKind = TerminalBackendKind.REMOTE_SSH,
                        workingDirectory = extractSftpRemotePosixPath(tabPath),
                        remoteProfileId = profileId,
                        remoteDisplayName = remoteProfileName?.takeIf { it.isNotBlank() } ?: profileId,
                    )
                } else {
                    TerminalSessionSpec(
                        backendKind = TerminalBackendKind.LOCAL_ORDINARY,
                        workingDirectory = fallbackLocalDir,
                    )
                }
            }
            AccessBackend.ROOT -> {
                if (rootConnected) {
                    TerminalSessionSpec(
                        backendKind = TerminalBackendKind.PRIVILEGED_ROOT,
                        workingDirectory = sanitizeLocalCwd(tabPath, "/"),
                    )
                } else {
                    TerminalSessionSpec(
                        backendKind = TerminalBackendKind.LOCAL_ORDINARY,
                        workingDirectory = fallbackLocalDir,
                    )
                }
            }
            AccessBackend.SHIZUKU -> {
                if (shizukuConnected) {
                    TerminalSessionSpec(
                        backendKind = TerminalBackendKind.PRIVILEGED_SHIZUKU,
                        workingDirectory = sanitizeLocalCwd(tabPath, fallbackLocalDir),
                    )
                } else {
                    TerminalSessionSpec(
                        backendKind = TerminalBackendKind.LOCAL_ORDINARY,
                        workingDirectory = fallbackLocalDir,
                    )
                }
            }
            AccessBackend.SMB, AccessBackend.FTP, AccessBackend.FTPS -> {
                TerminalSessionSpec(
                    backendKind = TerminalBackendKind.LOCAL_ORDINARY,
                    workingDirectory = fallbackLocalDir,
                )
            }
            AccessBackend.ORDINARY -> {
                TerminalSessionSpec(
                    backendKind = TerminalBackendKind.LOCAL_ORDINARY,
                    workingDirectory = sanitizeLocalCwd(tabPath, fallbackLocalDir),
                )
            }
        }
    }

    fun extractSftpRemotePosixPath(sftpUri: String): String {
        val norm = PathFormat.normalizePosixPath(sftpUri)
        if (!norm.startsWith("sftp://", ignoreCase = true)) return "/"
        val rest = norm.substring("sftp://".length).trimStart('/')
        val slashIdx = rest.indexOf('/')
        if (slashIdx < 0) return "/"
        val sub = rest.substring(slashIdx).trimEnd('/')
        return if (sub.isEmpty()) "/" else sub
    }

    fun sanitizeLocalCwd(path: String, fallback: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || PathFormat.isRemotePath(trimmed)) return fallback
        return PathFormat.normalizePosixPath(trimmed)
    }

    fun buildSessionTitle(spec: TerminalSessionSpec, index: Int): String {
        val suffix = when (spec.backendKind) {
            TerminalBackendKind.REMOTE_SSH -> spec.remoteDisplayName ?: spec.remoteProfileId ?: "SSH"
            else -> {
                val leaf = PathFormat.fileName(spec.workingDirectory)
                if (leaf.isBlank() || leaf == "/") "/" else leaf
            }
        }
        return "${spec.backendKind.badge} · $suffix" + if (index > 1) " #$index" else ""
    }

    fun stripAnsiForTranscript(raw: String): String {
        if (raw.isEmpty()) return ""
        val noOsc = ANSI_OSC_REGEX.replace(raw, "")
        val noCsi = ANSI_CSI_REGEX.replace(noOsc, "")
        return ANSI_ESC_REGEX.replace(noCsi, "")
    }
}
