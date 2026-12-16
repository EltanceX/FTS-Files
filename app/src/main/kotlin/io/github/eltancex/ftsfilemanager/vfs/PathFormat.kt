package io.github.eltancex.ftsfilemanager.vfs

import java.util.Locale

object PathFormat {
    private const val SMB_PREFIX = "smb://"
    private const val SFTP_PREFIX = "sftp://"
    private const val FTP_PREFIX = "ftp://"
    private const val FTPS_PREFIX = "ftps://"

    fun isSmbPath(path: String): Boolean =
        path.trim().startsWith(SMB_PREFIX, ignoreCase = true)

    fun isSftpPath(path: String): Boolean =
        path.trim().startsWith(SFTP_PREFIX, ignoreCase = true)

    fun isFtpPath(path: String): Boolean =
        path.trim().startsWith(FTP_PREFIX, ignoreCase = true)

    fun isFtpsPath(path: String): Boolean =
        path.trim().startsWith(FTPS_PREFIX, ignoreCase = true)

    fun isRemotePath(path: String): Boolean =
        isSmbPath(path) || isSftpPath(path) || isFtpPath(path) || isFtpsPath(path)

    private fun posixRemotePrefix(path: String): String? = when {
        path.startsWith(SFTP_PREFIX, ignoreCase = true) -> SFTP_PREFIX
        path.startsWith(FTPS_PREFIX, ignoreCase = true) -> FTPS_PREFIX
        path.startsWith(FTP_PREFIX, ignoreCase = true) -> FTP_PREFIX
        else -> null
    }

    fun remoteProfileId(path: String): String? {
        val norm = normalizePosixPath(path)
        val rest = when {
            norm.startsWith(SMB_PREFIX) -> norm.removePrefix(SMB_PREFIX)
            else -> {
                val prefix = posixRemotePrefix(norm) ?: return null
                norm.removePrefix(prefix)
            }
        }
        return rest.substringBefore('/').takeIf { it.isNotEmpty() }
    }

    fun normalizePosixPath(raw: String): String {
        val trimmed = raw.trim().replace('\\', '/')
        if (trimmed.isEmpty()) return "/"
        if (trimmed.startsWith(SMB_PREFIX, ignoreCase = true)) {
            val rest = trimmed.substring(SMB_PREFIX.length).replace(Regex("/+"), "/").trim('/')
            return if (rest.isEmpty()) SMB_PREFIX else "$SMB_PREFIX$rest"
        }
        val posixPrefix = posixRemotePrefix(trimmed)
        if (posixPrefix != null) {
            val rest = trimmed.substring(posixPrefix.length).replace(Regex("/+"), "/").trimStart('/')
            if (rest.isEmpty()) return posixPrefix
            val profileId = rest.substringBefore('/')
            val sub = rest.substringAfter('/', "").trimEnd('/')
            return if (sub.isEmpty()) "$posixPrefix$profileId/" else "$posixPrefix$profileId/$sub"
        }
        val withLeading = if (trimmed.startsWith('/')) trimmed else "/$trimmed"
        val collapsed = withLeading.replace(Regex("/+"), "/")
        return if (collapsed.length > 1 && collapsed.endsWith('/')) {
            collapsed.dropLast(1)
        } else {
            collapsed
        }
    }

    fun canGoUp(path: String): Boolean {
        val norm = normalizePosixPath(path)
        return parentPath(norm) != norm
    }

    fun parentPath(normalizedPath: String): String {
        val norm = normalizePosixPath(normalizedPath)
        if (norm.startsWith(SMB_PREFIX)) {
            val rest = norm.removePrefix(SMB_PREFIX)
            val parts = rest.split('/').filter { it.isNotEmpty() }
            // Server root is smb://<profileId> — navigating up from smb://<profileId>/<shareName> returns smb://<profileId>
            if (parts.size <= 1) return norm
            return SMB_PREFIX + parts.dropLast(1).joinToString("/")
        }
        val posixPrefix = posixRemotePrefix(norm)
        if (posixPrefix != null) {
            val rest = norm.removePrefix(posixPrefix)
            val profileId = rest.substringBefore('/')
            val sub = rest.substringAfter('/', "").trim('/')
            if (sub.isEmpty()) return "$posixPrefix$profileId/"
            val idx = sub.lastIndexOf('/')
            return if (idx < 0) "$posixPrefix$profileId/" else "$posixPrefix$profileId/${sub.substring(0, idx)}"
        }
        if (norm == "/") return "/"
        val idx = norm.lastIndexOf('/')
        return if (idx <= 0) "/" else norm.substring(0, idx)
    }

    fun fileName(normalizedPath: String): String {
        val norm = normalizePosixPath(normalizedPath)
        if (norm.startsWith(SMB_PREFIX)) {
            val rest = norm.removePrefix(SMB_PREFIX)
            val parts = rest.split('/').filter { it.isNotEmpty() }
            return if (parts.size <= 1) "SMB" else parts.last()
        }
        val posixPrefix = posixRemotePrefix(norm)
        if (posixPrefix != null) {
            val rest = norm.removePrefix(posixPrefix)
            val sub = rest.substringAfter('/', "").trim('/')
            return if (sub.isEmpty()) "/" else sub.substringAfterLast('/')
        }
        if (norm == "/") return "/"
        return norm.substringAfterLast('/')
    }

    fun childPath(parentNormalized: String, childName: String): String {
        val parent = normalizePosixPath(parentNormalized)
        val cleanChild = childName.trim().replace('\\', '/').trim('/')
        if (cleanChild.isEmpty()) return parent
        if (parent.startsWith(SMB_PREFIX)) {
            return "${parent.trimEnd('/')}/$cleanChild"
        }
        if (posixRemotePrefix(parent) != null) {
            return if (parent.endsWith('/')) "$parent$cleanChild" else "$parent/$cleanChild"
        }
        return if (parent == "/") "/$cleanChild" else "$parent/$cleanChild"
    }

    fun breadcrumbSegments(
        normalizedPath: String,
        remoteRootLabelResolver: ((profileId: String) -> String?)? = null,
    ): List<Pair<String, String>> {
        val norm = normalizePosixPath(normalizedPath)
        if (norm.startsWith(SMB_PREFIX)) {
            val parts = norm.removePrefix(SMB_PREFIX).split('/').filter { it.isNotEmpty() }
            if (parts.isEmpty()) return listOf("SMB" to norm)
            val profileId = parts[0]
            val serverRootPath = "$SMB_PREFIX$profileId"
            val rootLabel = remoteRootLabelResolver?.invoke(profileId) ?: "SMB"
            val result = ArrayList<Pair<String, String>>(parts.size)
            result += rootLabel to serverRootPath
            val acc = StringBuilder(serverRootPath)
            for (i in 1 until parts.size) {
                acc.append('/').append(parts[i])
                result += parts[i] to acc.toString()
            }
            return result
        }
        val posixPrefix = posixRemotePrefix(norm)
        if (posixPrefix != null) {
            val rest = norm.removePrefix(posixPrefix)
            val profileId = rest.substringBefore('/')
            val rootPath = "$posixPrefix$profileId/"
            val defaultProtoLabel = when (posixPrefix) {
                SFTP_PREFIX -> "SFTP"
                FTPS_PREFIX -> "FTPS"
                else -> "FTP"
            }
            val rootLabel = remoteRootLabelResolver?.invoke(profileId) ?: "$defaultProtoLabel · /"
            val sub = rest.substringAfter('/', "").trim('/')
            if (sub.isEmpty()) return listOf(rootLabel to rootPath)
            val parts = sub.split('/').filter { it.isNotEmpty() }
            val result = ArrayList<Pair<String, String>>(parts.size + 1)
            result += rootLabel to rootPath
            val acc = StringBuilder("$posixPrefix$profileId")
            for (part in parts) {
                acc.append('/').append(part)
                result += part to acc.toString()
            }
            return result
        }
        if (norm == "/") return listOf("/" to "/")
        val parts = norm.removePrefix("/").split('/')
        val result = ArrayList<Pair<String, String>>(parts.size + 1)
        result += "/" to "/"
        val acc = StringBuilder()
        for (part in parts) {
            acc.append('/').append(part)
            result += part to acc.toString()
        }
        return result
    }

    fun formatBytes(bytes: Long?): String {
        if (bytes == null || bytes < 0L) return "—"
        if (bytes < 1024L) return "$bytes B"
        val kib = bytes / 1024.0
        if (kib < 1024.0) return String.format(Locale.US, "%.1f KiB", kib)
        val mib = kib / 1024.0
        if (mib < 1024.0) return String.format(Locale.US, "%.1f MiB", mib)
        val gib = mib / 1024.0
        return String.format(Locale.US, "%.2f GiB", gib)
    }

    /**
     * Natural alphanumeric comparator (e.g., file2 < file10), case-insensitive with tie-break.
     */
    fun naturalCompare(a: String, b: String): Int {
        var ia = 0
        var ib = 0
        while (ia < a.length && ib < b.length) {
            val ca = a[ia]
            val cb = b[ib]
            if (ca.isDigit() && cb.isDigit()) {
                val startA = ia
                while (ia < a.length && a[ia].isDigit()) ia++
                val startB = ib
                while (ib < b.length && b[ib].isDigit()) ib++
                val numA = a.substring(startA, ia).trimStart('0')
                val numB = b.substring(startB, ib).trimStart('0')
                if (numA.length != numB.length) return numA.length.compareTo(numB.length)
                val cmp = numA.compareTo(numB)
                if (cmp != 0) return cmp
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                ia++
                ib++
            }
        }
        if (a.length != b.length) return a.length.compareTo(b.length)
        return a.compareTo(b)
    }
}
