package io.github.eltancex.ftsfilemanager.remote

import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.util.UUID

enum class RemoteProtocol(
    val key: String,
    val label: String,
    val defaultPort: Int,
) {
    SMB("smb", "SMB (Windows 共享 / NAS)", 445),
    SFTP("sftp", "SFTP (SSH)", 22),
    ;

    companion object {
        fun fromKey(raw: String?): RemoteProtocol =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: SMB
    }
}

enum class RemoteAuthMode(
    val key: String,
    val label: String,
) {
    GUEST_OR_ANONYMOUS("guest", "访客 / 匿名 (Everyone)"),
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
) {
    val backend: AccessBackend
        get() = if (protocol == RemoteProtocol.SMB) AccessBackend.SMB else AccessBackend.SFTP

    val displayName: String
        get() = name.trim().ifEmpty {
            when (protocol) {
                RemoteProtocol.SMB -> "${host.trim()}/${shareName.trim()}"
                RemoteProtocol.SFTP -> "${username.trim().ifEmpty { "sftp" }}@${host.trim()}"
            }
        }

    val rootPath: String
        get() = when (protocol) {
            RemoteProtocol.SMB -> {
                val cleanShare = shareName.trim().replace('\\', '/').trim('/')
                val base = "smb://$id/$cleanShare"
                val sub = initialPath.trim().replace('\\', '/').trim('/')
                if (sub.isEmpty()) base else "$base/$sub"
            }
            RemoteProtocol.SFTP -> {
                val cleanInit = PathFormat.normalizePosixPath(initialPath.ifBlank { "/" })
                if (cleanInit == "/") "sftp://$id/" else "sftp://$id$cleanInit"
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
        val shareName: String,
        /** Relative path using backslash separators for SMBJ DiskShare API, empty string for share root. */
        val smbRelativePath: String,
    ) : ParsedRemotePath {
        val shareRootVirtualPath: String get() = "smb://$profileId/$shareName"
        fun childVirtualPath(childName: String): String {
            val clean = childName.trim().replace('\\', '/').trim('/')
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

    companion object {
        fun parse(rawPath: String): ParsedRemotePath? {
            val norm = PathFormat.normalizePosixPath(rawPath)
            if (norm.startsWith("smb://")) {
                val parts = norm.removePrefix("smb://").split('/').filter { it.isNotEmpty() }
                if (parts.size < 2) return null
                val profileId = parts[0]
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
            return null
        }
    }
}
