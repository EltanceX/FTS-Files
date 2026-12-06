package io.github.eltancex.ftsfilemanager.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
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
import android.view.InputDevice
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.EditText
import android.widget.OverScroller
import io.github.eltancex.ftsfilemanager.editor.SyntaxSpan
import java.util.Arrays
import kotlin.math.abs

/**
 * High-performance native EditText backed by Android's incremental DynamicLayout:
 * - O(1) single-line incremental relayout on typing (no full-document MultiParagraph rebuild).
 * - BREAK_STRATEGY_SIMPLE + HYPHENATION_FREQUENCY_NONE for ultra-fast layout even on 24K+ char single-line XML/JSON.
 * - Sticky O(visible lines) line-number gutter drawn directly in onDraw(), aligned accurately with both
 *   wrapped and unwrapped lines, without creating extra views or scroll-sync lag.
 * - Smooth OverScroller + VelocityTracker inertial vertical/horizontal fling scrolling + mouse-wheel support.
 * - Always-visible Win11 Fluent 2 right-edge scrollbar with direct thumb-dragging for rapid navigation.
 * - Non-blocking span application for async syntax highlighting and search match highlights.
 */
@SuppressLint("AppCompatCustomView")
class FastCodeEditorView(context: Context) : EditText(context) {
    private val density = context.resources.displayMetrics.density
    private val viewConfig = ViewConfiguration.get(context)
    private val touchSlopPx = viewConfig.scaledTouchSlop.toFloat()
    private val minFlingVelocity = viewConfig.scaledMinimumFlingVelocity
    private val maxFlingVelocity = viewConfig.scaledMaximumFlingVelocity
    private val overScroller = OverScroller(context)
    private var velocityTracker: VelocityTracker? = null

    private val gutterBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gutterDividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = (1f * density).coerceAtLeast(1f)
    }
    private val gutterTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }
    private val scrollbarTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scrollbarThumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scrollbarThumbActivePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackRect = RectF()
    private val thumbRect = RectF()

    private var showLineNumbers: Boolean = true
    private var gutterWidthPx: Int = 0
    private val scrollbarReservePx: Int = (18f * density).toInt()
    private val scrollbarTouchZonePx: Float = 30f * density
    private val scrollbarMarginPx: Float = 4f * density
    private val scrollbarIdleWidthPx: Float = 6f * density
    private val scrollbarActiveWidthPx: Float = 9f * density
    private val scrollbarMinThumbPx: Float = 44f * density
    private val baseVerticalPaddingPx: Int = (12f * density).toInt()
    private val gutterTextGapPx: Int = (10f * density).toInt()

    // Cached offsets of logical line starts (index 0 -> offset 0, index k -> char after k-th '\n')
    private var lineStarts: IntArray = intArrayOf(0)
    private var currentWordWrap: Boolean = true

    // Touch / fling / scrollbar-drag state
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var lastTouchX: Float = 0f
    private var lastTouchY: Float = 0f
    private var isDraggingScrollbar: Boolean = false
    private var isTouchScrolling: Boolean = false
    private var scrollbarGrabOffsetRatio: Float = 0.5f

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
        // We draw our own crisp, directly-draggable Fluent 2 vertical scrollbar on the right edge
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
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
        accentArgb: Int,
        isDarkTheme: Boolean,
    ) {
        val key = (textColorArgb.toLong() * 31L) xor
            (backgroundColorArgb.toLong() * 131L) xor
            (gutterBgArgb.toLong() * 257L) xor
            (selectionHighlightArgb.toLong() * 521L) xor
            (accentArgb.toLong() * 997L) xor
            (if (isDarkTheme) 1L else 0L)
        if (key == lastAppliedThemeKey) return
        lastAppliedThemeKey = key
        setTextColor(textColorArgb)
        setBackgroundColor(backgroundColorArgb)
        highlightColor = selectionHighlightArgb
        gutterBgPaint.color = gutterBgArgb
        gutterTextPaint.color = gutterTextArgb
        gutterDividerPaint.color = gutterDividerArgb
        scrollbarTrackPaint.color = if (isDarkTheme) 0x26FFFFFF else 0x18000000
        scrollbarThumbPaint.color = if (isDarkTheme) 0x78FFFFFF else 0x62000000
        scrollbarThumbActivePaint.color = accentArgb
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
        overScroller.forceFinished(true)
        setHorizontallyScrolling(!enabled)
        if (enabled && scrollX != 0) {
            scrollTo(0, scrollY)
        }
        requestLayout()
        invalidate()
    }

    fun setLineNumbersEnabled(enabled: Boolean) {
        if (showLineNumbers == enabled) return
        showLineNumbers = enabled
        recomputeGutterGeometry()
    }

    fun setDocumentTextProgrammatically(newText: String, selectionStart: Int = 0, selectionEnd: Int = selectionStart) {
        overScroller.forceFinished(true)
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
        overScroller.forceFinished(true)
        val len = length()
        val s = start.coerceIn(0, len)
        val e = end.coerceIn(s, len)
        setSelection(s, e)
        post {
            val l = layout ?: return@post
            val line = l.getLineForOffset(s)
            val lineTop = l.getLineTop(line)
            val targetY = (lineTop - height / 3).coerceIn(0, maxScrollY())
            val targetX = if (currentWordWrap) {
                0
            } else {
                (l.getPrimaryHorizontal(s).toInt() - width / 3).coerceIn(0, maxScrollX())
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

    private fun maxScrollY(): Int {
        val l = layout ?: return 0
        val contentH = l.height + totalPaddingTop + totalPaddingBottom
        return (contentH - height).coerceAtLeast(0)
    }

    private fun maxScrollX(): Int {
        if (currentWordWrap) return 0
        val l = layout ?: return 0
        val contentW = l.width + totalPaddingLeft + totalPaddingRight
        return (contentW - width).coerceAtLeast(0)
    }

    private fun computeThumbGeometry(): Pair<Float, Float>? {
        val maxY = maxScrollY()
        if (maxY <= 0 || height <= 0) return null
        val trackTop = scrollbarMarginPx
        val trackBottom = (height - scrollbarMarginPx).coerceAtLeast(trackTop + 1f)
        val trackHeight = (trackBottom - trackTop).coerceAtLeast(1f)
        val totalContentH = (height + maxY).toFloat()
        val thumbHeight = ((height / totalContentH) * trackHeight)
            .coerceIn(scrollbarMinThumbPx.coerceAtMost(trackHeight), trackHeight)
        val travel = (trackHeight - thumbHeight).coerceAtLeast(0f)
        val progress = (scrollY.toFloat() / maxY.toFloat()).coerceIn(0f, 1f)
        val thumbTop = trackTop + travel * progress
        return thumbTop to thumbHeight
    }

    private fun scrollToScrollbarTouchY(touchY: Float) {
        val maxY = maxScrollY()
        if (maxY <= 0) return
        val geom = computeThumbGeometry() ?: return
        val thumbHeight = geom.second
        val trackTop = scrollbarMarginPx
        val trackBottom = (height - scrollbarMarginPx).coerceAtLeast(trackTop + 1f)
        val travel = (trackBottom - trackTop - thumbHeight).coerceAtLeast(1f)
        val desiredThumbTop = touchY - thumbHeight * scrollbarGrabOffsetRatio
        val fraction = ((desiredThumbTop - trackTop) / travel).coerceIn(0f, 1f)
        val targetY = (fraction * maxY).toInt().coerceIn(0, maxY)
        scrollTo(scrollX, targetY)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val maxY = maxScrollY()
        val maxX = maxScrollX()

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                if (!overScroller.isFinished) {
                    overScroller.forceFinished(true)
                }
                downX = event.x
                downY = event.y
                lastTouchX = event.x
                lastTouchY = event.y
                isTouchScrolling = false

                // Direct drag on right-edge scrollbar track / thumb
                if (maxY > 0 && event.x >= width - scrollbarTouchZonePx) {
                    isDraggingScrollbar = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val geom = computeThumbGeometry()
                    if (geom != null && event.y in geom.first..(geom.first + geom.second)) {
                        scrollbarGrabOffsetRatio = ((event.y - geom.first) / geom.second).coerceIn(0f, 1f)
                    } else {
                        scrollbarGrabOffsetRatio = 0.5f
                        scrollToScrollbarTouchY(event.y)
                    }
                    invalidate()
                    return true
                }

                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
                return super.onTouchEvent(event)
            }

            MotionEvent.ACTION_MOVE -> {
                if (isDraggingScrollbar) {
                    scrollToScrollbarTouchY(event.y)
                    invalidate()
                    return true
                }
                velocityTracker?.addMovement(event)
                val dxTotal = event.x - downX
                val dyTotal = event.y - downY
                val stepDx = lastTouchX - event.x
                val stepDy = lastTouchY - event.y
                lastTouchX = event.x
                lastTouchY = event.y

                if (!isTouchScrolling && (abs(dyTotal) > touchSlopPx || (!currentWordWrap && abs(dxTotal) > touchSlopPx))) {
                    // Only hijack scroll when document can actually scroll in the drag direction
                    val canScrollVert = maxY > 0 && abs(dyTotal) >= abs(dxTotal)
                    val canScrollHoriz = !currentWordWrap && maxX > 0 && abs(dxTotal) > abs(dyTotal)
                    if (canScrollVert || canScrollHoriz) {
                        isTouchScrolling = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        // Cancel EditText's long-press/tap recognition so fast swiping never pops keyboard/selection
                        val cancelEvent = MotionEvent.obtain(event).apply {
                            this.action = MotionEvent.ACTION_CANCEL
                        }
                        super.onTouchEvent(cancelEvent)
                        cancelEvent.recycle()
                    }
                }

                if (isTouchScrolling) {
                    val nextX = if (currentWordWrap) 0 else (scrollX + stepDx.toInt()).coerceIn(0, maxX)
                    val nextY = (scrollY + stepDy.toInt()).coerceIn(0, maxY)
                    if (nextX != scrollX || nextY != scrollY) {
                        scrollTo(nextX, nextY)
                    }
                    return true
                }
                return super.onTouchEvent(event)
            }

            MotionEvent.ACTION_UP -> {
                if (isDraggingScrollbar) {
                    isDraggingScrollbar = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    invalidate()
                    return true
                }
                if (isTouchScrolling) {
                    isTouchScrolling = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    velocityTracker?.let { vt ->
                        vt.addMovement(event)
                        vt.computeCurrentVelocity(1000, maxFlingVelocity.toFloat())
                        val vx = vt.xVelocity.toInt()
                        val vy = vt.yVelocity.toInt()
                        val flingX = if (!currentWordWrap && maxX > 0 && abs(vx) >= minFlingVelocity) -vx else 0
                        val flingY = if (maxY > 0 && abs(vy) >= minFlingVelocity) -vy else 0
                        if (flingX != 0 || flingY != 0) {
                            overScroller.fling(
                                scrollX,
                                scrollY,
                                flingX,
                                flingY,
                                0,
                                maxX,
                                0,
                                maxY,
                            )
                            postInvalidateOnAnimation()
                        }
                    }
                    velocityTracker?.recycle()
                    velocityTracker = null
                    return true
                }
                velocityTracker?.recycle()
                velocityTracker = null
                return super.onTouchEvent(event)
            }

            MotionEvent.ACTION_CANCEL -> {
                val handled = isDraggingScrollbar || isTouchScrolling
                isDraggingScrollbar = false
                isTouchScrolling = false
                parent?.requestDisallowInterceptTouchEvent(false)
                velocityTracker?.recycle()
                velocityTracker = null
                invalidate()
                return if (handled) true else super.onTouchEvent(event)
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if ((event.source and InputDevice.SOURCE_CLASS_POINTER) != 0 &&
            event.action == MotionEvent.ACTION_SCROLL
        ) {
            val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            val hScroll = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
            if (vScroll != 0f || (!currentWordWrap && hScroll != 0f)) {
                overScroller.forceFinished(true)
                val stepPx = (lineHeight * 3).coerceAtLeast((48f * density).toInt())
                val nextY = (scrollY - (vScroll * stepPx).toInt()).coerceIn(0, maxScrollY())
                val nextX = if (currentWordWrap) 0 else (scrollX + (hScroll * stepPx).toInt()).coerceIn(0, maxScrollX())
                scrollTo(nextX, nextY)
                return true
            }
        }
        return super.onGenericMotionEvent(event)
    }

    override fun computeScroll() {
        if (overScroller.computeScrollOffset()) {
            val cx = overScroller.currX.coerceIn(0, maxScrollX())
            val cy = overScroller.currY.coerceIn(0, maxScrollY())
            if (cx != scrollX || cy != scrollY) {
                scrollTo(cx, cy)
            }
            if (!overScroller.isFinished) {
                postInvalidateOnAnimation()
            }
            return
        }
        super.computeScroll()
    }

    override fun onDetachedFromWindow() {
        overScroller.forceFinished(true)
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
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
        val leftPad = if (showLineNumbers) newGutter + gutterTextGapPx else (12f * density).toInt()
        if (paddingLeft != leftPad || paddingTop != baseVerticalPaddingPx || paddingRight != scrollbarReservePx) {
            setPadding(leftPad, baseVerticalPaddingPx, scrollbarReservePx, baseVerticalPaddingPx)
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
        val l = layout ?: return
        val seq = text ?: return

        val sX = scrollX.toFloat()
        val sY = scrollY.toFloat()
        val saveCount = canvas.save()
        canvas.clipRect(sX, sY, sX + width, sY + height)

        // 1. Sticky O(visible lines) line-number gutter on the left edge
        if (showLineNumbers && gutterWidthPx > 0) {
            val gutterRight = sX + gutterWidthPx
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

        // 2. Sticky Win11 Fluent 2 vertical scrollbar on the right edge (directly draggable)
        val thumbGeom = computeThumbGeometry()
        if (thumbGeom != null) {
            val (thumbTopRel, thumbHeight) = thumbGeom
            val barWidth = if (isDraggingScrollbar) scrollbarActiveWidthPx else scrollbarIdleWidthPx
            val barRight = sX + width - scrollbarMarginPx
            val barLeft = barRight - barWidth
            val radius = barWidth * 0.5f

            trackRect.set(
                barLeft,
                sY + scrollbarMarginPx,
                barRight,
                sY + height - scrollbarMarginPx,
            )
            canvas.drawRoundRect(trackRect, radius, radius, scrollbarTrackPaint)

            thumbRect.set(
                barLeft,
                sY + thumbTopRel,
                barRight,
                sY + thumbTopRel + thumbHeight,
            )
            val thumbPaint = if (isDraggingScrollbar) scrollbarThumbActivePaint else scrollbarThumbPaint
            canvas.drawRoundRect(thumbRect, radius, radius, thumbPaint)
        }
        canvas.restoreToCount(saveCount)
    }
}
