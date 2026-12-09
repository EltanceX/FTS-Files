package io.github.eltancex.ftsfilemanager.vfs

/**
 * Pure routing policy for developer/privileged directories (GitHub Issue #2).
 *
 * Ordinary-first invariant:
 * - Never auto-connects Root or Shizuku.
 * - For directories accessible by both Shizuku and Root (/Android/data, /Android/obb, /data/local/tmp),
 *   uses whichever privileged backend is ALREADY connected.
 * - When neither is connected, callers prompt the user with explicit connect buttons for BOTH backends.
 */
object PrivilegedPathPolicy {
    fun isSharedPrivilegedPath(
        path: String,
        primaryStorageRoot: String = "/storage/emulated/0",
    ): Boolean {
        val norm = PathFormat.normalizePosixPath(path)
        if (norm == "/data/local/tmp" || norm.startsWith("/data/local/tmp/")) {
            return true
        }
        val roots = linkedSetOf(
            PathFormat.normalizePosixPath(primaryStorageRoot),
            "/storage/emulated/0",
            "/sdcard",
            "/storage/self/primary",
        )
        for (root in roots) {
            val dataPath = PathFormat.childPath(root, "Android/data")
            val obbPath = PathFormat.childPath(root, "Android/obb")
            if (norm == dataPath || norm.startsWith("$dataPath/") ||
                norm == obbPath || norm.startsWith("$obbPath/")
            ) {
                return true
            }
        }
        return false
    }

    fun isRootOnlyPath(path: String): Boolean {
        val norm = PathFormat.normalizePosixPath(path)
        return norm == "/" ||
            norm == "/system" || norm.startsWith("/system/") ||
            norm == "/vendor" || norm.startsWith("/vendor/") ||
            norm == "/product" || norm.startsWith("/product/") ||
            norm == "/data/data" || norm.startsWith("/data/data/") ||
            norm == "/data/media" || norm.startsWith("/data/media/")
    }

    /**
     * Preferred backend to attach to developer navigation entries (/Android/data, /Android/obb, /data/local/tmp).
     */
    fun resolvePreferredDevBackend(
        shizukuConnected: Boolean,
        rootConnected: Boolean,
    ): AccessBackend = when {
        shizukuConnected -> AccessBackend.SHIZUKU
        rootConnected -> AccessBackend.ROOT
        else -> AccessBackend.SHIZUKU
    }

    /**
     * Resolves an already-connected privileged backend capable of serving [path], or null if none is connected.
     */
    fun resolveConnectedPrivilegedBackend(
        requested: AccessBackend,
        path: String,
        shizukuConnected: Boolean,
        rootConnected: Boolean,
        primaryStorageRoot: String = "/storage/emulated/0",
    ): AccessBackend? {
        val shared = isSharedPrivilegedPath(path, primaryStorageRoot)
        return when (requested) {
            AccessBackend.SHIZUKU -> when {
                shizukuConnected -> AccessBackend.SHIZUKU
                rootConnected -> AccessBackend.ROOT
                else -> null
            }
            AccessBackend.ROOT -> when {
                rootConnected -> AccessBackend.ROOT
                shizukuConnected && shared -> AccessBackend.SHIZUKU
                else -> null
            }
            AccessBackend.ORDINARY -> when {
                shared && shizukuConnected -> AccessBackend.SHIZUKU
                shared && rootConnected -> AccessBackend.ROOT
                isRootOnlyPath(path) && rootConnected -> AccessBackend.ROOT
                else -> null
            }
            AccessBackend.SMB, AccessBackend.SFTP, AccessBackend.FTP, AccessBackend.FTPS -> null
        }
    }

    /**
     * Infers the backend when navigating to a path (e.g. clicking into Android/data or Android/obb,
     * or typing a path into the address bar).
     */
    fun inferBackendForPath(
        path: String,
        fallback: AccessBackend,
        shizukuConnected: Boolean = false,
        rootConnected: Boolean = false,
        primaryStorageRoot: String = "/storage/emulated/0",
    ): AccessBackend {
        val norm = PathFormat.normalizePosixPath(path)
        if (PathFormat.isSmbPath(norm)) return AccessBackend.SMB
        if (PathFormat.isSftpPath(norm)) return AccessBackend.SFTP
        if (PathFormat.isFtpsPath(norm)) return AccessBackend.FTPS
        if (PathFormat.isFtpPath(norm)) return AccessBackend.FTP
        return when {
            isRootOnlyPath(norm) -> AccessBackend.ROOT
            isSharedPrivilegedPath(norm, primaryStorageRoot) -> when {
                fallback == AccessBackend.ROOT && (rootConnected || !shizukuConnected) -> AccessBackend.ROOT
                fallback == AccessBackend.SHIZUKU && shizukuConnected -> AccessBackend.SHIZUKU
                shizukuConnected -> AccessBackend.SHIZUKU
                rootConnected -> AccessBackend.ROOT
                else -> if (fallback == AccessBackend.ROOT) AccessBackend.ROOT else AccessBackend.SHIZUKU
            }
            else -> if (fallback == AccessBackend.ROOT) AccessBackend.ROOT else AccessBackend.ORDINARY
        }
    }
}
