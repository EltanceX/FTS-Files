package io.github.eltancex.ftsfilemanager.vfs

object PathFormat {
    fun normalizePosixPath(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "/"
        val collapsed = trimmed.replace(Regex("/+"), "/")
        return if (collapsed.length > 1 && collapsed.endsWith('/')) {
            collapsed.dropLast(1)
        } else {
            collapsed
        }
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
}
