package io.github.eltancex.ftsfilemanager.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import java.util.Locale

data class SyntaxPalette(
    val keyword: Color,
    val string: Color,
    val comment: Color,
    val number: Color,
    val key: Color,
    val matchHighlightBg: Color,
    val activeMatchBg: Color,
) {
    companion object {
        fun forTheme(isDark: Boolean): SyntaxPalette = if (isDark) {
            SyntaxPalette(
                keyword = Color(0xFF569CD6),
                string = Color(0xFFCE9178),
                comment = Color(0xFF6A9955),
                number = Color(0xFFB5CEA8),
                key = Color(0xFF9CDCFE),
                matchHighlightBg = Color(0x66D19A66),
                activeMatchBg = Color(0xAA0078D4),
            )
        } else {
            SyntaxPalette(
                keyword = Color(0xFF005FB8),
                string = Color(0xFFA31515),
                comment = Color(0xFF008000),
                number = Color(0xFF098658),
                key = Color(0xFF0451A5),
                matchHighlightBg = Color(0x66F5C451),
                activeMatchBg = Color(0x660067C0),
            )
        }
    }
}

/**
 * Lightweight, allocation-conscious syntax highlighter + search match decorator for the built-in editor.
 * Automatically degrades to plain text above MAX_HIGHLIGHT_CHARS (128 KiB) to preserve 60fps input latency.
 */
object TextSyntaxHighlighter {
    const val MAX_HIGHLIGHT_CHARS = 128 * 1024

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
        "elif", "lambda", "fn", "pub", "mut", "impl", "match", "use", "mod", "struct", "select",
        "where", "insert", "update", "delete", "create", "table", "from", "join", "order", "group",
    )

    private val shellKeywords: Set<String> = setOf(
        "if", "then", "else", "elif", "fi", "for", "while", "do", "done", "case", "esac",
        "function", "return", "exit", "export", "local", "readonly", "echo", "set", "unset",
        "true", "false", "in",
    )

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

    fun visualTransformation(
        fileName: String,
        palette: SyntaxPalette,
        searchMatches: List<IntRange>,
        activeMatchIndex: Int,
        enableSyntax: Boolean = true,
    ): VisualTransformation = VisualTransformation { original ->
        val text = original.text
        val family = if (enableSyntax && text.length <= MAX_HIGHLIGHT_CHARS) detectFamily(fileName) else LangFamily.NONE
        if (family == LangFamily.NONE && searchMatches.isEmpty()) {
            return@VisualTransformation TransformedText(original, OffsetMapping.Identity)
        }
        val styled = buildAnnotatedString {
            append(text)
            if (family != LangFamily.NONE) {
                applySyntaxSpans(this, text, family, palette)
            }
            searchMatches.forEachIndexed { idx, range ->
                val start = range.first.coerceIn(0, text.length)
                val end = (range.last + 1).coerceIn(start, text.length)
                if (end > start) {
                    addStyle(
                        SpanStyle(
                            background = if (idx == activeMatchIndex) palette.activeMatchBg else palette.matchHighlightBg,
                        ),
                        start,
                        end,
                    )
                }
            }
        }
        TransformedText(styled, OffsetMapping.Identity)
    }

    private fun applySyntaxSpans(
        builder: AnnotatedString.Builder,
        text: String,
        family: LangFamily,
        palette: SyntaxPalette,
    ) {
        val commentStyle = SpanStyle(color = palette.comment)
        val stringStyle = SpanStyle(color = palette.string)
        val keywordStyle = SpanStyle(color = palette.keyword, fontWeight = FontWeight.Medium)
        val numberStyle = SpanStyle(color = palette.number)
        val keyStyle = SpanStyle(color = palette.key, fontWeight = FontWeight.Medium)

        when (family) {
            LangFamily.CONFIG -> highlightConfig(builder, text, commentStyle, keyStyle, stringStyle, numberStyle)
            LangFamily.MARKDOWN -> highlightMarkdown(builder, text, keywordStyle, stringStyle, commentStyle)
            LangFamily.XML -> highlightXml(builder, text, keywordStyle, keyStyle, stringStyle, commentStyle)
            LangFamily.JSON -> highlightJson(builder, text, keyStyle, stringStyle, keywordStyle, numberStyle)
            LangFamily.SHELL -> highlightCode(builder, text, shellKeywords, hashComment = true, slashComment = false, commentStyle, stringStyle, keywordStyle, numberStyle)
            LangFamily.CODE -> highlightCode(builder, text, codeKeywords, hashComment = false, slashComment = true, commentStyle, stringStyle, keywordStyle, numberStyle)
            LangFamily.NONE -> Unit
        }
    }

    private fun highlightConfig(
        builder: AnnotatedString.Builder,
        text: String,
        commentStyle: SpanStyle,
        keyStyle: SpanStyle,
        stringStyle: SpanStyle,
        numberStyle: SpanStyle,
    ) {
        var lineStart = 0
        while (lineStart < text.length) {
            val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
            var firstNonWs = lineStart
            while (firstNonWs < lineEnd && (text[firstNonWs] == ' ' || text[firstNonWs] == '\t')) firstNonWs++
            if (firstNonWs < lineEnd) {
                val c = text[firstNonWs]
                if (c == '#' || c == ';') {
                    builder.addStyle(commentStyle, firstNonWs, lineEnd)
                } else if (c == '[') {
                    builder.addStyle(keyStyle, firstNonWs, lineEnd)
                } else {
                    val eq = text.indexOf('=', firstNonWs).takeIf { it in firstNonWs until lineEnd }
                        ?: text.indexOf(':', firstNonWs).takeIf { it in firstNonWs until lineEnd }
                    if (eq != null) {
                        builder.addStyle(keyStyle, firstNonWs, eq)
                        val valStart = (eq + 1).coerceAtMost(lineEnd)
                        val trimmedVal = text.substring(valStart, lineEnd).trim()
                        if (trimmedVal.startsWith("\"") || trimmedVal.startsWith("'")) {
                            builder.addStyle(stringStyle, valStart, lineEnd)
                        } else if (trimmedVal.toDoubleOrNull() != null) {
                            builder.addStyle(numberStyle, valStart, lineEnd)
                        }
                    }
                }
            }
            lineStart = lineEnd + 1
        }
    }

    private fun highlightMarkdown(
        builder: AnnotatedString.Builder,
        text: String,
        headingStyle: SpanStyle,
        codeStyle: SpanStyle,
        quoteStyle: SpanStyle,
    ) {
        var lineStart = 0
        var inFence = false
        while (lineStart < text.length) {
            val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
            val line = text.substring(lineStart, lineEnd)
            val trimmed = line.trimStart()
            when {
                trimmed.startsWith("```") -> {
                    builder.addStyle(codeStyle, lineStart, lineEnd)
                    inFence = !inFence
                }
                inFence -> builder.addStyle(codeStyle, lineStart, lineEnd)
                trimmed.startsWith("#") -> builder.addStyle(headingStyle, lineStart, lineEnd)
                trimmed.startsWith(">") -> builder.addStyle(quoteStyle, lineStart, lineEnd)
            }
            lineStart = lineEnd + 1
        }
    }

    private fun highlightXml(
        builder: AnnotatedString.Builder,
        text: String,
        tagStyle: SpanStyle,
        attrStyle: SpanStyle,
        stringStyle: SpanStyle,
        commentStyle: SpanStyle,
    ) {
        var i = 0
        val n = text.length
        while (i < n) {
            if (text.startsWith("<!--", i)) {
                val end = text.indexOf("-->", i + 4).let { if (it < 0) n else it + 3 }
                builder.addStyle(commentStyle, i, end)
                i = end
            } else if (text[i] == '<') {
                val close = text.indexOf('>', i + 1).let { if (it < 0) n else it + 1 }
                var tagEnd = i + 1
                if (tagEnd < close && (text[tagEnd] == '/' || text[tagEnd] == '?' || text[tagEnd] == '!')) tagEnd++
                while (tagEnd < close && (text[tagEnd].isLetterOrDigit() || text[tagEnd] in ":_-")) tagEnd++
                builder.addStyle(tagStyle, i, tagEnd)
                var j = tagEnd
                while (j < close) {
                    if (text[j] == '"' || text[j] == '\'') {
                        val q = text[j]
                        var endQ = j + 1
                        while (endQ < close && text[endQ] != q) endQ++
                        if (endQ < close) endQ++
                        builder.addStyle(stringStyle, j, endQ)
                        j = endQ
                    } else if (text[j].isLetter()) {
                        val aStart = j
                        while (j < close && (text[j].isLetterOrDigit() || text[j] in ":_-")) j++
                        if (j < close && text[j] == '=') {
                            builder.addStyle(attrStyle, aStart, j)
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
        builder: AnnotatedString.Builder,
        text: String,
        keyStyle: SpanStyle,
        stringStyle: SpanStyle,
        keywordStyle: SpanStyle,
        numberStyle: SpanStyle,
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
                    builder.addStyle(if (isKey) keyStyle else stringStyle, start, i)
                }
                c.isDigit() || (c == '-' && i + 1 < n && text[i + 1].isDigit()) -> {
                    val start = i
                    i++
                    while (i < n && (text[i].isDigit() || text[i] in ".eE+-")) i++
                    builder.addStyle(numberStyle, start, i)
                }
                c.isLetter() -> {
                    val start = i
                    while (i < n && text[i].isLetter()) i++
                    val word = text.substring(start, i)
                    if (word == "true" || word == "false" || word == "null") {
                        builder.addStyle(keywordStyle, start, i)
                    }
                }
                else -> i++
            }
        }
    }

    private fun highlightCode(
        builder: AnnotatedString.Builder,
        text: String,
        keywords: Set<String>,
        hashComment: Boolean,
        slashComment: Boolean,
        commentStyle: SpanStyle,
        stringStyle: SpanStyle,
        keywordStyle: SpanStyle,
        numberStyle: SpanStyle,
    ) {
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                slashComment && c == '/' && i + 1 < n && text[i + 1] == '/' -> {
                    val end = text.indexOf('\n', i + 2).let { if (it < 0) n else it }
                    builder.addStyle(commentStyle, i, end)
                    i = end
                }
                slashComment && c == '/' && i + 1 < n && text[i + 1] == '*' -> {
                    val end = text.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                    builder.addStyle(commentStyle, i, end)
                    i = end
                }
                hashComment && c == '#' -> {
                    val end = text.indexOf('\n', i + 1).let { if (it < 0) n else it }
                    builder.addStyle(commentStyle, i, end)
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
                    builder.addStyle(stringStyle, start, i)
                }
                c.isDigit() -> {
                    val start = i
                    while (i < n && (text[i].isLetterOrDigit() || text[i] in "._xX")) i++
                    builder.addStyle(numberStyle, start, i)
                }
                c.isLetter() || c == '_' -> {
                    val start = i
                    while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                    val word = text.substring(start, i)
                    if (word in keywords) {
                        builder.addStyle(keywordStyle, start, i)
                    }
                }
                else -> i++
            }
        }
    }
}
