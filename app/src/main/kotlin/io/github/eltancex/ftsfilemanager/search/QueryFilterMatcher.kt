package io.github.eltancex.ftsfilemanager.search

import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import java.util.Locale

/**
 * High-speed compiled matcher for in-directory filtering.
 * Supports:
 * - Multi-token AND substring matching: `android apk`
 * - Glob wildcards: `*.kt`, `log_2026*`, `a?.bin`
 * - Regex literals: `/^lib.*\.so$/`
 * - Shorthand predicates: `ext:kt,java`, `type:dir|file|link`, `>10m`, `<512k`, `>=1g`
 */
class CompiledQueryFilter private constructor(
    private val predicates: List<(FsEntry) -> Boolean>,
) {
    fun matches(entry: FsEntry): Boolean {
        for (i in predicates.indices) {
            if (!predicates[i](entry)) return false
        }
        return true
    }

    companion object {
        val MATCH_ALL = CompiledQueryFilter(emptyList())

        fun compile(rawQuery: String): CompiledQueryFilter {
            val trimmed = rawQuery.trim()
            if (trimmed.isEmpty()) return MATCH_ALL

            // Full regex literal: /pattern/
            if (trimmed.length >= 2 && trimmed.startsWith("/") && trimmed.endsWith("/")) {
                val pattern = trimmed.substring(1, trimmed.length - 1)
                val rx = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
                if (rx != null) {
                    return CompiledQueryFilter(listOf { e -> rx.containsMatchIn(e.name) })
                }
            }

            val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val preds = ArrayList<(FsEntry) -> Boolean>(tokens.size)
            for (token in tokens) {
                val lower = token.lowercase(Locale.ROOT)
                when {
                    lower.startsWith("ext:") && lower.length > 4 -> {
                        val exts = lower.substring(4).split(',').map { it.trim().trimStart('.') }.filter { it.isNotEmpty() }.toSet()
                        if (exts.isNotEmpty()) {
                            preds += { e ->
                                val dot = e.name.lastIndexOf('.')
                                dot > 0 && e.name.substring(dot + 1).lowercase(Locale.ROOT) in exts
                            }
                        }
                    }
                    lower == "type:dir" || lower == "type:folder" -> {
                        preds += { e -> e.kind == FsEntryKind.DIRECTORY }
                    }
                    lower == "type:file" -> {
                        preds += { e -> e.kind == FsEntryKind.FILE }
                    }
                    lower == "type:link" || lower == "type:symlink" -> {
                        preds += { e -> e.kind == FsEntryKind.SYMLINK }
                    }
                    lower.startsWith(">=") -> {
                        val threshold = parseSizeToken(lower.substring(2))
                        if (threshold != null) {
                            preds += { e -> (e.sizeBytes ?: -1L) >= threshold }
                        } else {
                            preds += substringPredicate(lower)
                        }
                    }
                    lower.startsWith(">") -> {
                        val threshold = parseSizeToken(lower.substring(1))
                        if (threshold != null) {
                            preds += { e -> (e.sizeBytes ?: -1L) > threshold }
                        } else {
                            preds += substringPredicate(lower)
                        }
                    }
                    lower.startsWith("<=") -> {
                        val threshold = parseSizeToken(lower.substring(2))
                        if (threshold != null) {
                            preds += { e -> e.sizeBytes != null && e.sizeBytes <= threshold }
                        } else {
                            preds += substringPredicate(lower)
                        }
                    }
                    lower.startsWith("<") -> {
                        val threshold = parseSizeToken(lower.substring(1))
                        if (threshold != null) {
                            preds += { e -> e.sizeBytes != null && e.sizeBytes < threshold }
                        } else {
                            preds += substringPredicate(lower)
                        }
                    }
                    '*' in lower || '?' in lower -> {
                        val rx = globToRegex(lower)
                        preds += { e -> rx.matches(e.name.lowercase(Locale.ROOT)) }
                    }
                    else -> {
                        preds += substringPredicate(lower)
                    }
                }
            }
            return CompiledQueryFilter(preds)
        }

        private fun substringPredicate(lowerToken: String): (FsEntry) -> Boolean = { entry ->
            entry.name.contains(lowerToken, ignoreCase = true) ||
                entry.typeLabel.contains(lowerToken, ignoreCase = true)
        }

        internal fun parseSizeToken(raw: String): Long? {
            val s = raw.trim().lowercase(Locale.ROOT)
            if (s.isEmpty()) return null
            val mult = when {
                s.endsWith("gb") -> 1024L * 1024L * 1024L
                s.endsWith("g") -> 1024L * 1024L * 1024L
                s.endsWith("mb") -> 1024L * 1024L
                s.endsWith("m") -> 1024L * 1024L
                s.endsWith("kb") -> 1024L
                s.endsWith("k") -> 1024L
                s.endsWith("b") -> 1L
                else -> 1L
            }
            val numStr = s.trimEnd('b', 'k', 'm', 'g')
            val value = numStr.toDoubleOrNull() ?: return null
            if (value < 0.0) return null
            return (value * mult).toLong()
        }

        internal fun globToRegex(glob: String): Regex {
            val sb = StringBuilder(glob.length * 2 + 4)
            sb.append('^')
            for (ch in glob) {
                when (ch) {
                    '*' -> sb.append(".*")
                    '?' -> sb.append('.')
                    '.', '+', '(', ')', '[', ']', '{', '}', '^', '$', '|', '\\' -> {
                        sb.append('\\').append(ch)
                    }
                    else -> sb.append(ch)
                }
            }
            sb.append('$')
            return Regex(sb.toString())
        }
    }
}
