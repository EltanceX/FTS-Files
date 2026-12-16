package io.github.eltancex.ftsfilemanager.remote

import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.util.UUID

enum class RemoteProtocol(
    val key: String,
    val label: String,
    val defaultPort: Int,
) {
    SMB("smb", "SMB (Windows / NAS)", 445),
    SFTP("sftp", "SFTP (SSH)", 22),
    FTP("ftp", "FTP", 21),
    FTPS("ftps", "FTPS (TLS)", 21),
    ;

    val isFtpFamily: Boolean
        get() = this == FTP || this == FTPS

    companion object {
        fun fromKey(raw: String?): RemoteProtocol =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: SMB
    }
}

enum class FtpsMode(
    val key: String,
    val label: String,
    val defaultPort: Int,
) {
    EXPLICIT_TLS("explicit", "显式 TLS (AUTH TLS · 21)", 21),
    IMPLICIT_TLS("implicit", "隐式 TLS (直连 · 990)", 990),
    ;

    companion object {
        fun fromKey(raw: String?): FtpsMode =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: EXPLICIT_TLS
    }
}

enum class RemoteAuthMode(
    val key: String,
    val label: String,
) {
    GUEST_OR_ANONYMOUS("guest", "访客 / 匿名"),
    PASSWORD("password", "用户名与密码"),
    SSH_PRIVATE_KEY("ssh_key", "SSH 私钥"),
    ;

    companion object {
        fun fromKey(raw: String?): RemoteAuthMode =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: PASSWORD
    }
}

data class RemoteProfile(
    val id: String = "net-${UUID.randomUUID().toString().take(8)}",
    val name: String,
    val protocol: RemoteProtocol,
    val host: String,
    val port: Int = protocol.defaultPort,
    val shareName: String = "",
    val initialPath: String = "/",
    val authMode: RemoteAuthMode = if (protocol == RemoteProtocol.SMB) {
        RemoteAuthMode.GUEST_OR_ANONYMOUS
    } else {
        RemoteAuthMode.PASSWORD
    },
    val username: String = "",
    val domain: String = "",
    val password: String = "",
    val privateKeyPem: String = "",
    val privateKeyPassphrase: String = "",
    val trustedHostKeyFingerprint: String = "",
    val ftpsMode: FtpsMode = FtpsMode.EXPLICIT_TLS,
    val ftpPassiveMode: Boolean = true,
) {
    val backend: AccessBackend
        get() = when (protocol) {
            RemoteProtocol.SMB -> AccessBackend.SMB
            RemoteProtocol.SFTP -> AccessBackend.SFTP
            RemoteProtocol.FTP -> AccessBackend.FTP
            RemoteProtocol.FTPS -> AccessBackend.FTPS
        }

    val displayName: String
        get() = name.trim().ifEmpty {
            when (protocol) {
                RemoteProtocol.SMB -> {
                    val cleanShare = shareName.trim().replace('\\', '/').trim('/')
                    if (cleanShare.isEmpty()) host.trim() else "${host.trim()}/$cleanShare"
                }
                RemoteProtocol.SFTP -> "${username.trim().ifEmpty { "sftp" }}@${host.trim()}"
                RemoteProtocol.FTP, RemoteProtocol.FTPS -> {
                    val user = if (authMode == RemoteAuthMode.GUEST_OR_ANONYMOUS) {
                        "anonymous"
                    } else {
                        username.trim().ifEmpty { protocol.key }
                    }
                    "$user@${host.trim()}"
                }
            }
        }

    val rootPath: String
        get() = when (protocol) {
            RemoteProtocol.SMB -> {
                val cleanShare = shareName.trim().replace('\\', '/').trim('/')
                if (cleanShare.isEmpty()) {
                    "smb://$id"
                } else {
                    val base = "smb://$id/$cleanShare"
                    val sub = initialPath.trim().replace('\\', '/').trim('/')
                    if (sub.isEmpty()) base else "$base/$sub"
                }
            }
            RemoteProtocol.SFTP -> {
                val cleanInit = PathFormat.normalizePosixPath(initialPath.ifBlank { "/" })
                if (cleanInit == "/") "sftp://$id/" else "sftp://$id$cleanInit"
            }
            RemoteProtocol.FTP -> {
                val cleanInit = PathFormat.normalizePosixPath(initialPath.ifBlank { "/" })
                if (cleanInit == "/") "ftp://$id/" else "ftp://$id$cleanInit"
            }
            RemoteProtocol.FTPS -> {
                val cleanInit = PathFormat.normalizePosixPath(initialPath.ifBlank { "/" })
                if (cleanInit == "/") "ftps://$id/" else "ftps://$id$cleanInit"
            }
        }
}

enum class RemoteConnectionPhase {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR,
}

data class RemoteConnectionState(
    val profileId: String,
    val phase: RemoteConnectionPhase = RemoteConnectionPhase.DISCONNECTED,
    val message: String? = null,
) {
    val isConnected: Boolean get() = phase == RemoteConnectionPhase.CONNECTED
}

sealed interface ParsedRemotePath {
    val profileId: String

    data class Smb(
        override val profileId: String,
        /** Share name on the SMB server, or empty string for the SMB server root (`smb://<profileId>`). */
        val shareName: String,
        /** Relative path using backslash separators for SMBJ DiskShare API, empty string for share/server root. */
        val smbRelativePath: String,
    ) : ParsedRemotePath {
        val isServerRoot: Boolean get() = shareName.isEmpty()
        val serverRootVirtualPath: String get() = "smb://$profileId"
        val shareRootVirtualPath: String
            get() = if (shareName.isEmpty()) serverRootVirtualPath else "smb://$profileId/$shareName"

        fun childVirtualPath(childName: String): String {
            val clean = childName.trim().replace('\\', '/').trim('/')
            if (shareName.isEmpty()) {
                return "$serverRootVirtualPath/$clean"
            }
            val relPosix = smbRelativePath.replace('\\', '/').trim('/')
            return if (relPosix.isEmpty()) {
                "$shareRootVirtualPath/$clean"
            } else {
                "$shareRootVirtualPath/$relPosix/$clean"
            }
        }
    }

    data class Sftp(
        override val profileId: String,
        /** Absolute POSIX path on the remote SSH server (always starts with '/'). */
        val remotePosixPath: String,
    ) : ParsedRemotePath {
        fun childVirtualPath(childName: String): String {
            val clean = childName.trim().trim('/')
            val nextRemote = if (remotePosixPath == "/") "/$clean" else "$remotePosixPath/$clean"
            return "sftp://$profileId$nextRemote"
        }
    }

    data class Ftp(
        override val profileId: String,
        val isFtps: Boolean,
        /** Absolute POSIX path on the remote FTP/FTPS server (always starts with '/'). */
        val remotePosixPath: String,
    ) : ParsedRemotePath {
        val scheme: String get() = if (isFtps) "ftps" else "ftp"

        fun childVirtualPath(childName: String): String {
            val clean = childName.trim().trim('/')
            val nextRemote = if (remotePosixPath == "/") "/$clean" else "$remotePosixPath/$clean"
            return "$scheme://$profileId$nextRemote"
        }
    }

    companion object {
        fun parse(rawPath: String): ParsedRemotePath? {
            val norm = PathFormat.normalizePosixPath(rawPath)
            if (norm.startsWith("smb://")) {
                val parts = norm.removePrefix("smb://").split('/').filter { it.isNotEmpty() }
                if (parts.isEmpty()) return null
                val profileId = parts[0]
                if (parts.size == 1) {
                    return Smb(profileId = profileId, shareName = "", smbRelativePath = "")
                }
                val shareName = parts[1]
                val rel = if (parts.size == 2) "" else parts.drop(2).joinToString("\\")
                return Smb(profileId = profileId, shareName = shareName, smbRelativePath = rel)
            }
            if (norm.startsWith("sftp://")) {
                val rest = norm.removePrefix("sftp://")
                val profileId = rest.substringBefore('/').takeIf { it.isNotEmpty() } ?: return null
                val sub = rest.substringAfter('/', "").trim('/')
                val remotePosix = if (sub.isEmpty()) "/" else "/$sub"
                return Sftp(profileId = profileId, remotePosixPath = remotePosix)
            }
            if (norm.startsWith("ftps://")) {
                val rest = norm.removePrefix("ftps://")
                val profileId = rest.substringBefore('/').takeIf { it.isNotEmpty() } ?: return null
                val sub = rest.substringAfter('/', "").trim('/')
                val remotePosix = if (sub.isEmpty()) "/" else "/$sub"
                return Ftp(profileId = profileId, isFtps = true, remotePosixPath = remotePosix)
            }
            if (norm.startsWith("ftp://")) {
                val rest = norm.removePrefix("ftp://")
                val profileId = rest.substringBefore('/').takeIf { it.isNotEmpty() } ?: return null
                val sub = rest.substringAfter('/', "").trim('/')
                val remotePosix = if (sub.isEmpty()) "/" else "/$sub"
                return Ftp(profileId = profileId, isFtps = false, remotePosixPath = remotePosix)
            }
            return null
        }
    }
}
