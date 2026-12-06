package io.github.eltancex.ftsfilemanager.editor

import java.util.Locale

data class SyntaxSpan(
    val start: Int,
    val end: Int,
    val colorArgb: Int,
    val bold: Boolean = false,
)

data class SyntaxColorInts(
    val keyword: Int,
    val string: Int,
    val comment: Int,
    val number: Int,
    val key: Int,
    val matchHighlightBg: Int,
    val activeMatchBg: Int,
) {
    companion object {
        fun forTheme(isDark: Boolean): SyntaxColorInts = if (isDark) {
            SyntaxColorInts(
                keyword = 0xFF569CD6.toInt(),
                string = 0xFFCE9178.toInt(),
                comment = 0xFF6A9955.toInt(),
                number = 0xFFB5CEA8.toInt(),
                key = 0xFF9CDCFE.toInt(),
                matchHighlightBg = 0x66D19A66.toInt(),
                activeMatchBg = 0xAA0078D4.toInt(),
            )
        } else {
            SyntaxColorInts(
                keyword = 0xFF005FB8.toInt(),
                string = 0xFFA31515.toInt(),
                comment = 0xFF008000.toInt(),
                number = 0xFF098658.toInt(),
                key = 0xFF0451A5.toInt(),
                matchHighlightBg = 0x66F5C451.toInt(),
                activeMatchBg = 0x770067C0.toInt(),
            )
        }
    }
}

enum class SyntaxSkipReason(val badgeLabel: String) {
    NONE("语法着色"),
    UNSUPPORTED("纯文本"),
    FILE_TOO_LARGE("纯文本(大文件)"),
    LONG_SINGLE_LINE("纯文本(超长行)"),
}

/**
 * Background-thread safe, zero-Compose-overhead syntax tokenizer with strict safety caps:
 * - Skips files larger than MAX_HIGHLIGHT_CHARS (64 KiB)
 * - Skips minified / ultra-long single-line documents (maxLineLength > MAX_SINGLE_LINE_FOR_SYNTAX = 1600)
 * - Caps emitted spans to MAX_SPANS (900) so Android Layout/TextView shaping stays <4ms even on dense XML/JSON.
 */
object TextSyntaxHighlighter {
    const val MAX_HIGHLIGHT_CHARS = 64 * 1024
    const val MAX_SINGLE_LINE_FOR_SYNTAX = 1_600
    const val MAX_SPANS = 900

    private enum class LangFamily {
        NONE,
        JSON,
        CONFIG,
        SHELL,
        CODE,
        XML,
        MARKDOWN,
    }

    private val codeKeywords: Set<String> = setOf(
        "fun", "val", "var", "class", "object", "interface", "enum", "data", "sealed", "override",
        "private", "public", "protected", "internal", "companion", "return", "if", "else", "when",
        "for", "while", "do", "try", "catch", "finally", "throw", "import", "package", "suspend",
        "true", "false", "null", "void", "int", "long", "float", "double", "boolean", "bool", "char",
        "const", "static", "final", "struct", "namespace", "auto", "let", "function", "async", "await",
        "export", "default", "def", "from", "with", "as", "in", "is", "not", "and", "or", "pass",
        "elif", "lambda", "fn", "pub", "mut", "impl", "match", "use", "mod", "select",
        "where", "insert", "update", "delete", "create", "table", "join", "order", "group",
    )

    private val shellKeywords: Set<String> = setOf(
        "if", "then", "else", "elif", "fi", "for", "while", "do", "done", "case", "esac",
        "function", "return", "exit", "export", "local", "readonly", "echo", "set", "unset",
        "true", "false", "in",
    )

    fun isJsonFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext == "json" || ext == "json5" || ext == "jsonc"
    }

    fun isXmlFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext == "xml" || ext == "html" || ext == "htm" || ext == "xhtml" || ext == "svg" || ext == "plist"
    }

    private fun detectFamily(fileName: String): LangFamily {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "json", "json5", "jsonc" -> LangFamily.JSON
            "ini", "cfg", "conf", "config", "prop", "properties", "toml", "yaml", "yml", "env", "rc" -> LangFamily.CONFIG
            "sh", "bash", "zsh", "fish", "ksh", "mk", "cmake" -> LangFamily.SHELL
            "xml", "html", "htm", "xhtml", "svg", "plist" -> LangFamily.XML
            "md", "markdown" -> LangFamily.MARKDOWN
            "kt", "kts", "java", "c", "cc", "cpp", "cxx", "h", "hpp", "rs", "go", "py", "js", "mjs",
            "cjs", "ts", "jsx", "tsx", "css", "scss", "sql", "gradle", "aidl", "proto", "dart", "swift",
            -> LangFamily.CODE
            else -> {
                val lower = fileName.lowercase(Locale.ROOT)
                when {
                    lower.endsWith("makefile") || lower.endsWith("dockerfile") -> LangFamily.SHELL
                    lower.startsWith(".") -> LangFamily.CONFIG
                    else -> LangFamily.NONE
                }
            }
        }
    }

    fun evaluateSkipReason(fileName: String, textLength: Int, maxLineLength: Int): SyntaxSkipReason {
        if (detectFamily(fileName) == LangFamily.NONE) return SyntaxSkipReason.UNSUPPORTED
        if (textLength > MAX_HIGHLIGHT_CHARS) return SyntaxSkipReason.FILE_TOO_LARGE
        if (maxLineLength > MAX_SINGLE_LINE_FOR_SYNTAX) return SyntaxSkipReason.LONG_SINGLE_LINE
        return SyntaxSkipReason.NONE
    }

    fun computeSpans(
        text: String,
        fileName: String,
        palette: SyntaxColorInts,
        maxLineLength: Int = 0,
        maxSpans: Int = MAX_SPANS,
    ): List<SyntaxSpan> {
        val family = detectFamily(fileName)
        if (family == LangFamily.NONE || text.isEmpty() || text.length > MAX_HIGHLIGHT_CHARS) {
            return emptyList()
        }
        val effectiveMaxLine = if (maxLineLength > 0) maxLineLength else TextDocumentStore.computeMetrics(text).maxLineLength
        if (effectiveMaxLine > MAX_SINGLE_LINE_FOR_SYNTAX) {
            return emptyList()
        }

        val spans = ArrayList<SyntaxSpan>(minOf(maxSpans, 256))
        fun emit(start: Int, end: Int, color: Int, bold: Boolean = false): Boolean {
            if (spans.size >= maxSpans) return false
            if (end > start) {
                spans.add(SyntaxSpan(start, end, color, bold))
            }
            return spans.size < maxSpans
        }

        when (family) {
            LangFamily.CONFIG -> highlightConfig(text, palette, ::emit)
            LangFamily.MARKDOWN -> highlightMarkdown(text, palette, ::emit)
            LangFamily.XML -> highlightXml(text, palette, ::emit)
            LangFamily.JSON -> highlightJson(text, palette, ::emit)
            LangFamily.SHELL -> highlightCode(text, shellKeywords, hashComment = true, slashComment = false, palette, ::emit)
            LangFamily.CODE -> highlightCode(text, codeKeywords, hashComment = false, slashComment = true, palette, ::emit)
            LangFamily.NONE -> Unit
        }
        return spans
    }

    private fun highlightConfig(
        text: String,
        palette: SyntaxColorInts,
        emit: (Int, Int, Int, Boolean) -> Boolean,
    ) {
        var lineStart = 0
        while (lineStart < text.length) {
            val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
            var firstNonWs = lineStart
            while (firstNonWs < lineEnd && (text[firstNonWs] == ' ' || text[firstNonWs] == '\t')) firstNonWs++
            if (firstNonWs < lineEnd) {
                val c = text[firstNonWs]
                if (c == '#' || c == ';') {
                    if (!emit(firstNonWs, lineEnd, palette.comment, false)) return
                } else if (c == '[') {
                    if (!emit(firstNonWs, lineEnd, palette.key, true)) return
                } else {
                    val eq = text.indexOf('=', firstNonWs).takeIf { it in firstNonWs until lineEnd }
                        ?: text.indexOf(':', firstNonWs).takeIf { it in firstNonWs until lineEnd }
                    if (eq != null) {
                        if (!emit(firstNonWs, eq, palette.key, false)) return
                        val valStart = (eq + 1).coerceAtMost(lineEnd)
                        val trimmedVal = text.substring(valStart, lineEnd).trim()
                        if (trimmedVal.startsWith("\"") || trimmedVal.startsWith("'")) {
                            if (!emit(valStart, lineEnd, palette.string, false)) return
                        } else if (trimmedVal.toDoubleOrNull() != null) {
                            if (!emit(valStart, lineEnd, palette.number, false)) return
                        }
                    }
                }
            }
            lineStart = lineEnd + 1
        }
    }

    private fun highlightMarkdown(
        text: String,
        palette: SyntaxColorInts,
        emit: (Int, Int, Int, Boolean) -> Boolean,
    ) {
        var lineStart = 0
        var inFence = false
        while (lineStart < text.length) {
            val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
            var firstNonWs = lineStart
            while (firstNonWs < lineEnd && (text[firstNonWs] == ' ' || text[firstNonWs] == '\t')) firstNonWs++
            when {
                text.startsWith("```", firstNonWs) -> {
                    if (!emit(lineStart, lineEnd, palette.string, false)) return
                    inFence = !inFence
                }
                inFence -> if (!emit(lineStart, lineEnd, palette.string, false)) return
                firstNonWs < lineEnd && text[firstNonWs] == '#' -> if (!emit(lineStart, lineEnd, palette.keyword, true)) return
                firstNonWs < lineEnd && text[firstNonWs] == '>' -> if (!emit(lineStart, lineEnd, palette.comment, false)) return
            }
            lineStart = lineEnd + 1
        }
    }

    private fun highlightXml(
        text: String,
        palette: SyntaxColorInts,
        emit: (Int, Int, Int, Boolean) -> Boolean,
    ) {
        var i = 0
        val n = text.length
        while (i < n) {
            if (text.startsWith("<!--", i)) {
                val end = text.indexOf("-->", i + 4).let { if (it < 0) n else it + 3 }
                if (!emit(i, end, palette.comment, false)) return
                i = end
            } else if (text[i] == '<') {
                val close = text.indexOf('>', i + 1).let { if (it < 0) n else it + 1 }
                var tagEnd = i + 1
                if (tagEnd < close && (text[tagEnd] == '/' || text[tagEnd] == '?' || text[tagEnd] == '!')) tagEnd++
                while (tagEnd < close && (text[tagEnd].isLetterOrDigit() || text[tagEnd] in ":_-")) tagEnd++
                if (!emit(i, tagEnd, palette.keyword, false)) return
                var j = tagEnd
                while (j < close) {
                    if (text[j] == '"' || text[j] == '\'') {
                        val q = text[j]
                        var endQ = j + 1
                        while (endQ < close && text[endQ] != q) endQ++
                        if (endQ < close) endQ++
                        if (!emit(j, endQ, palette.string, false)) return
                        j = endQ
                    } else if (text[j].isLetter()) {
                        val aStart = j
                        while (j < close && (text[j].isLetterOrDigit() || text[j] in ":_-")) j++
                        if (j < close && text[j] == '=') {
                            if (!emit(aStart, j, palette.key, false)) return
                        }
                    } else {
                        j++
                    }
                }
                i = close
            } else {
                i++
            }
        }
    }

    private fun highlightJson(
        text: String,
        palette: SyntaxColorInts,
        emit: (Int, Int, Int, Boolean) -> Boolean,
    ) {
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                c == '"' -> {
                    val start = i
                    i++
                    while (i < n) {
                        if (text[i] == '\\' && i + 1 < n) {
                            i += 2
                        } else if (text[i] == '"') {
                            i++
                            break
                        } else {
                            i++
                        }
                    }
                    var look = i
                    while (look < n && (text[look] == ' ' || text[look] == '\t')) look++
                    val isKey = look < n && text[look] == ':'
                    if (!emit(start, i, if (isKey) palette.key else palette.string, false)) return
                }
                c.isDigit() || (c == '-' && i + 1 < n && text[i + 1].isDigit()) -> {
                    val start = i
                    i++
                    while (i < n && (text[i].isDigit() || text[i] in ".eE+-")) i++
                    if (!emit(start, i, palette.number, false)) return
                }
                c.isLetter() -> {
                    val start = i
                    while (i < n && text[i].isLetter()) i++
                    val word = text.substring(start, i)
                    if (word == "true" || word == "false" || word == "null") {
                        if (!emit(start, i, palette.keyword, false)) return
                    }
                }
                else -> i++
            }
        }
    }

    private fun highlightCode(
        text: String,
        keywords: Set<String>,
        hashComment: Boolean,
        slashComment: Boolean,
        palette: SyntaxColorInts,
        emit: (Int, Int, Int, Boolean) -> Boolean,
    ) {
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                slashComment && c == '/' && i + 1 < n && text[i + 1] == '/' -> {
                    val end = text.indexOf('\n', i + 2).let { if (it < 0) n else it }
                    if (!emit(i, end, palette.comment, false)) return
                    i = end
                }
                slashComment && c == '/' && i + 1 < n && text[i + 1] == '*' -> {
                    val end = text.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                    if (!emit(i, end, palette.comment, false)) return
                    i = end
                }
                hashComment && c == '#' -> {
                    val end = text.indexOf('\n', i + 1).let { if (it < 0) n else it }
                    if (!emit(i, end, palette.comment, false)) return
                    i = end
                }
                c == '"' || c == '\'' -> {
                    val q = c
                    val start = i
                    i++
                    while (i < n && text[i] != '\n') {
                        if (text[i] == '\\' && i + 1 < n) {
                            i += 2
                        } else if (text[i] == q) {
                            i++
                            break
                        } else {
                            i++
                        }
                    }
                    if (!emit(start, i, palette.string, false)) return
                }
                c.isDigit() -> {
                    val start = i
                    while (i < n && (text[i].isLetterOrDigit() || text[i] in "._xX")) i++
                    if (!emit(start, i, palette.number, false)) return
                }
                c.isLetter() || c == '_' -> {
                    val start = i
                    while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                    val word = text.substring(start, i)
                    if (word in keywords) {
                        if (!emit(start, i, palette.keyword, false)) return
                    }
                }
                else -> i++
            }
        }
    }
}
