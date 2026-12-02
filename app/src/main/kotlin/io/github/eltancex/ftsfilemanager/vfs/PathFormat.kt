package io.github.eltancex.ftsfilemanager.vfs

import java.util.Locale

object PathFormat {
    fun normalizePosixPath(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "/"
        val withLeading = if (trimmed.startsWith('/')) trimmed else "/$trimmed"
        val collapsed = withLeading.replace(Regex("/+"), "/")
        return if (collapsed.length > 1 && collapsed.endsWith('/')) {
            collapsed.dropLast(1)
        } else {
            collapsed
        }
    }

    fun parentPath(normalizedPath: String): String {
        val norm = normalizePosixPath(normalizedPath)
        if (norm == "/") return "/"
        val idx = norm.lastIndexOf('/')
        return if (idx <= 0) "/" else norm.substring(0, idx)
    }

    fun fileName(normalizedPath: String): String {
        val norm = normalizePosixPath(normalizedPath)
        if (norm == "/") return "/"
        return norm.substringAfterLast('/')
    }

    fun childPath(parentNormalized: String, childName: String): String {
        val parent = normalizePosixPath(parentNormalized)
        val cleanChild = childName.trim().trim('/')
        if (cleanChild.isEmpty()) return parent
        return if (parent == "/") "/$cleanChild" else "$parent/$cleanChild"
    }

    fun breadcrumbSegments(normalizedPath: String): List<Pair<String, String>> {
        val norm = normalizePosixPath(normalizedPath)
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
