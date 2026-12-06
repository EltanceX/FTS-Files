package io.github.eltancex.ftsfilemanager.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.Layout
import android.text.Spannable
import android.text.TextWatcher
import android.text.method.ArrowKeyMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import io.github.eltancex.ftsfilemanager.editor.SyntaxSpan
import java.util.Arrays

/**
 * High-performance native EditText backed by Android's incremental DynamicLayout:
 * - O(1) single-line incremental relayout on typing (no full-document MultiParagraph rebuild).
 * - BREAK_STRATEGY_SIMPLE + HYPHENATION_FREQUENCY_NONE for ultra-fast layout even on 24K+ char single-line XML/JSON.
 * - Sticky O(visible lines) line-number gutter drawn directly in onDraw(), aligned accurately with both
 *   wrapped and unwrapped lines, without creating extra views or scroll-sync lag.
 * - Non-blocking span application for async syntax highlighting and search match highlights.
 */
@SuppressLint("AppCompatCustomView")
class FastCodeEditorView(context: Context) : EditText(context) {
    private val density = context.resources.displayMetrics.density
    private val gutterBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gutterDividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = (1f * density).coerceAtLeast(1f)
    }
    private val gutterTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }

    private var showLineNumbers: Boolean = true
    private var gutterWidthPx: Int = 0
    private var baseRightPaddingPx: Int = (12f * density).toInt()
    private var baseVerticalPaddingPx: Int = (12f * density).toInt()
    private var gutterTextGapPx: Int = (10f * density).toInt()

    // Cached offsets of logical line starts (index 0 -> offset 0, index k -> char after k-th '\n')
    private var lineStarts: IntArray = intArrayOf(0)
    private var currentWordWrap: Boolean = true

    private var suppressCallbacks: Boolean = false
    private val activeSyntaxSpans = ArrayList<Any>(256)
    private val activeSearchSpans = ArrayList<Any>(64)

    var onUserTextEdited: ((textLength: Int, lineCount: Int) -> Unit)? = null
    var onCursorMoved: ((line: Int, col: Int) -> Unit)? = null

    init {
        background = null
        gravity = Gravity.TOP or Gravity.START
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setLineSpacing(4f * density, 1.0f)
        inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        isSingleLine = false
        setHorizontallyScrolling(false)
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = true
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
        movementMethod = ArrowKeyMovementMethod.getInstance()
        includeFontPadding = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        breakStrategy = LineBreaker.BREAK_STRATEGY_SIMPLE
        hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE

        gutterTextPaint.textSize = textSize * 0.92f
        recomputeGutterGeometry()

        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val seq = s ?: return
                rebuildLineIndex(seq)
                if (!suppressCallbacks) {
                    onUserTextEdited?.invoke(seq.length, lineStarts.size)
                    notifyCursorPosition()
                }
            }
        })
    }

    private var lastAppliedThemeKey: Long = Long.MIN_VALUE

    fun applyThemeColors(
        textColorArgb: Int,
        backgroundColorArgb: Int,
        gutterBgArgb: Int,
        gutterTextArgb: Int,
        gutterDividerArgb: Int,
        selectionHighlightArgb: Int,
    ) {
        val key = (textColorArgb.toLong() * 31L) xor
            (backgroundColorArgb.toLong() * 131L) xor
            (gutterBgArgb.toLong() * 257L) xor
            (selectionHighlightArgb.toLong() * 521L)
        if (key == lastAppliedThemeKey) return
        lastAppliedThemeKey = key
        setTextColor(textColorArgb)
        setBackgroundColor(backgroundColorArgb)
        highlightColor = selectionHighlightArgb
        gutterBgPaint.color = gutterBgArgb
        gutterTextPaint.color = gutterTextArgb
        gutterDividerPaint.color = gutterDividerArgb
        invalidate()
    }

    private var lastReadOnly: Boolean? = null

    fun setEditorReadOnly(readOnly: Boolean) {
        if (lastReadOnly == readOnly) return
        lastReadOnly = readOnly
        isFocusable = true
        isFocusableInTouchMode = true
        isCursorVisible = !readOnly
        setTextIsSelectable(true)
        if (readOnly) {
            keyListener = null
        } else if (keyListener == null) {
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
    }

    fun setWordWrapEnabled(enabled: Boolean) {
        if (currentWordWrap == enabled) return
        currentWordWrap = enabled
        setHorizontallyScrolling(!enabled)
        isHorizontalScrollBarEnabled = !enabled
        requestLayout()
        invalidate()
    }

    fun setLineNumbersEnabled(enabled: Boolean) {
        if (showLineNumbers == enabled) return
        showLineNumbers = enabled
        recomputeGutterGeometry()
    }

    fun setDocumentTextProgrammatically(newText: String, selectionStart: Int = 0, selectionEnd: Int = selectionStart) {
        suppressCallbacks = true
        try {
            clearSyntaxSpansInternal(editableText)
            clearSearchSpansInternal(editableText)
            setText(newText, BufferType.EDITABLE)
            rebuildLineIndex(editableText)
            val clampedStart = selectionStart.coerceIn(0, newText.length)
            val clampedEnd = selectionEnd.coerceIn(clampedStart, newText.length)
            setSelection(clampedStart, clampedEnd)
        } finally {
            suppressCallbacks = false
        }
        notifyCursorPosition()
    }

    fun replaceRangeProgrammatically(start: Int, end: Int, replacement: String) {
        val editable = editableText ?: return
        val s = start.coerceIn(0, editable.length)
        val e = end.coerceIn(s, editable.length)
        suppressCallbacks = true
        try {
            editable.replace(s, e, replacement)
            val nextPos = (s + replacement.length).coerceIn(0, editable.length)
            setSelection(nextPos)
            rebuildLineIndex(editable)
        } finally {
            suppressCallbacks = false
        }
        notifyCursorPosition()
    }

    fun currentTextString(): String = text?.toString().orEmpty()

    fun currentLineCount(): Int = lineStarts.size

    fun selectAndScrollToRange(start: Int, end: Int) {
        val len = length()
        val s = start.coerceIn(0, len)
        val e = end.coerceIn(s, len)
        setSelection(s, e)
        post {
            val l = layout ?: return@post
            val line = l.getLineForOffset(s)
            val lineTop = l.getLineTop(line)
            val targetY = (lineTop - height / 3).coerceAtLeast(0)
            val targetX = if (currentWordWrap) {
                0
            } else {
                (l.getPrimaryHorizontal(s).toInt() - width / 3).coerceAtLeast(0)
            }
            scrollTo(targetX, targetY)
        }
    }

    fun applySyntaxSpans(spans: List<SyntaxSpan>, expectedLength: Int) {
        val editable = editableText ?: return
        if (editable.length != expectedLength) return
        clearSyntaxSpansInternal(editable)
        for (i in spans.indices) {
            val sp = spans[i]
            val s = sp.start.coerceIn(0, editable.length)
            val e = sp.end.coerceIn(s, editable.length)
            if (e > s) {
                val fg = ForegroundColorSpan(sp.colorArgb)
                editable.setSpan(fg, s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                activeSyntaxSpans.add(fg)
                if (sp.bold) {
                    val boldSpan = StyleSpan(Typeface.BOLD)
                    editable.setSpan(boldSpan, s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    activeSyntaxSpans.add(boldSpan)
                }
            }
        }
    }

    fun clearSyntaxSpans() {
        editableText?.let(::clearSyntaxSpansInternal)
    }

    fun applySearchHighlights(
        matches: List<IntRange>,
        activeIndex: Int,
        matchBgArgb: Int,
        activeBgArgb: Int,
    ) {
        val editable = editableText ?: return
        clearSearchSpansInternal(editable)
        // Limit visual search highlight spans to 400 to keep rendering fast even for 1-char queries
        val maxRender = minOf(matches.size, 400)
        for (i in 0 until maxRender) {
            val r = matches[i]
            val s = r.first.coerceIn(0, editable.length)
            val e = (r.last + 1).coerceIn(s, editable.length)
            if (e > s) {
                val bg = BackgroundColorSpan(if (i == activeIndex) activeBgArgb else matchBgArgb)
                editable.setSpan(bg, s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                activeSearchSpans.add(bg)
            }
        }
        // Always ensure active match is highlighted even if beyond 400
        if (activeIndex >= maxRender && activeIndex < matches.size) {
            val r = matches[activeIndex]
            val s = r.first.coerceIn(0, editable.length)
            val e = (r.last + 1).coerceIn(s, editable.length)
            if (e > s) {
                val bg = BackgroundColorSpan(activeBgArgb)
                editable.setSpan(bg, s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                activeSearchSpans.add(bg)
            }
        }
    }

    private fun clearSyntaxSpansInternal(editable: Editable) {
        for (i in activeSyntaxSpans.indices) {
            editable.removeSpan(activeSyntaxSpans[i])
        }
        activeSyntaxSpans.clear()
    }

    private fun clearSearchSpansInternal(editable: Editable) {
        for (i in activeSearchSpans.indices) {
            editable.removeSpan(activeSearchSpans[i])
        }
        activeSearchSpans.clear()
    }

    private fun rebuildLineIndex(seq: CharSequence) {
        val n = seq.length
        var cap = maxOf(16, lineStarts.size)
        var arr = IntArray(cap)
        var count = 1
        arr[0] = 0
        for (i in 0 until n) {
            if (seq[i] == '\n') {
                if (count == arr.size) {
                    cap = arr.size * 2
                    arr = arr.copyOf(cap)
                }
                arr[count++] = i + 1
            }
        }
        val oldDigits = digitCount(lineStarts.size)
        lineStarts = if (count == arr.size) arr else arr.copyOf(count)
        if (digitCount(count) != oldDigits) {
            recomputeGutterGeometry()
        }
    }

    private fun digitCount(n: Int): Int = when {
        n < 100 -> 2
        n < 1_000 -> 3
        n < 10_000 -> 4
        n < 100_000 -> 5
        else -> 6
    }

    private fun recomputeGutterGeometry() {
        val newGutter = if (showLineNumbers) {
            val digits = digitCount(lineStarts.size).coerceAtLeast(3)
            val charW = gutterTextPaint.measureText("8")
            (charW * digits + 18f * density).toInt()
        } else {
            0
        }
        gutterWidthPx = newGutter
        val leftPad = if (showLineNumbers) newGutter + gutterTextGapPx else baseRightPaddingPx
        if (paddingLeft != leftPad || paddingTop != baseVerticalPaddingPx) {
            setPadding(leftPad, baseVerticalPaddingPx, baseRightPaddingPx, baseVerticalPaddingPx)
        }
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (!suppressCallbacks) {
            notifyCursorPosition()
        }
    }

    private fun notifyCursorPosition() {
        val cb = onCursorMoved ?: return
        val starts = lineStarts
        if (starts.isEmpty()) {
            cb(1, 1)
            return
        }
        val pos = selectionStart.coerceIn(0, length())
        val idx = Arrays.binarySearch(starts, pos)
        val lineIdx = if (idx >= 0) idx else (-idx - 2).coerceAtLeast(0)
        val col = (pos - starts[lineIdx] + 1).coerceAtLeast(1)
        cb(lineIdx + 1, col)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!showLineNumbers || gutterWidthPx <= 0) return
        val l = layout ?: return
        val seq = text ?: return

        val sX = scrollX.toFloat()
        val sY = scrollY.toFloat()
        val gutterRight = sX + gutterWidthPx

        // Sticky gutter background covering any horizontally scrolled text cleanly
        canvas.drawRect(sX, sY, gutterRight, sY + height, gutterBgPaint)
        canvas.drawLine(gutterRight, sY, gutterRight, sY + height, gutterDividerPaint)

        val padTop = totalPaddingTop
        val firstVis = l.getLineForVertical((scrollY - padTop).coerceAtLeast(0))
        val lastVis = l.getLineForVertical((scrollY + height - padTop).coerceAtLeast(0))
            .coerceAtMost(l.lineCount - 1)

        val textRightX = gutterRight - 8f * density
        val starts = lineStarts

        for (visLine in firstVis..lastVis) {
            val lineStartOffset = l.getLineStart(visLine)
            val isLogicalStart = lineStartOffset == 0 ||
                (lineStartOffset - 1 < seq.length && seq[lineStartOffset - 1] == '\n')
            if (isLogicalStart) {
                val found = Arrays.binarySearch(starts, lineStartOffset)
                if (found >= 0) {
                    val baseline = (l.getLineBaseline(visLine) + padTop).toFloat()
                    canvas.drawText((found + 1).toString(), textRightX, baseline, gutterTextPaint)
                }
            }
        }
    }
}
