package io.github.eltancex.ftsfilemanager.ui.terminal

import android.app.Activity
import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.InputType
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.OverScroller
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import io.github.eltancex.ftsfilemanager.terminal.TerminalColorPalette
import io.github.eltancex.ftsfilemanager.terminal.TerminalLineBuffer
import io.github.eltancex.ftsfilemanager.terminal.TerminalViewportFrame
import io.github.eltancex.ftsfilemanager.terminal.VtKeyEncoder
import io.github.eltancex.ftsfilemanager.terminal.VtTerminalEmulator
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Hardware-accelerated, single-Canvas 120 FPS terminal viewport with:
 * - Run-batched Canvas.drawText (~40 draw calls/frame vs thousands of per-cell calls)
 * - Sub-pixel inertial scrolling via Android OverScroller + VelocityTracker
 * - WindowInsetsAnimationCompat resize freezing + bottom-anchored prompt tracking (0 resize storm / 0 rebound)
 * - Native InputConnection directly on the terminal surface + clean-tap auto-IME popup
 * - Long-press word/range text selection and hardware keyboard / mouse-wheel support
 */
class FluentTerminalView(context: Context) : View(context) {
    private val imm: InputMethodManager =
        context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    private val viewConfig = ViewConfiguration.get(context)
    private val touchSlop = viewConfig.scaledTouchSlop.toFloat()
    private val minFlingVelocity = viewConfig.scaledMinimumFlingVelocity
    private val maxFlingVelocity = viewConfig.scaledMaximumFlingVelocity
    private val overScroller = OverScroller(context)

    private var emulator: VtTerminalEmulator? = null
    private var onBytesInput: ((ByteArray) -> Unit)? = null
    private var stickyModifiersProvider: (() -> Int)? = null
    private var onClearStickyModifiers: (() -> Unit)? = null
    private var onSelectionStateChanged: ((Boolean) -> Unit)? = null

    // Reusable zero-GC render scratch state
    private val viewportFrame = TerminalViewportFrame()
    private var runCharBuf = CharArray(512)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.MONOSPACE
        color = TerminalColorPalette.DEFAULT_FG_ARGB
    }
    private val bgPaint = Paint().apply {
        style = Paint.Style.FILL
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dpToPx(1f)
    }
    private val cursorPaint = Paint().apply {
        style = Paint.Style.FILL
    }
    private val scrollbarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x5594A3B8
    }
    private val composingBgPaint = Paint().apply {
        style = Paint.Style.FILL
        color = 0xEE1E293B.toInt()
    }
    private val composingTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        color = 0xFFFFFFFF.toInt()
    }

    private val padH = dpToPx(8f)
    private val padV = dpToPx(4f)
    private val scrollbarWidth = dpToPx(3f)
    private val scrollbarMargin = dpToPx(2f)

    private var fontSizeSp: Float = 13f
    private var cellWidth: Float = 16f
    private var cellHeight: Float = 32f
    private var cellBaseline: Float = 24f

    // Sub-pixel scroll offset in pixels above the live bottom (0f = pinned to bottom)
    private var scrollFromBottomPx: Float = 0f
    private var lastKnownScrollbackCount: Int = 0
    private var lastDrawnRevision: Long = -1L

    // IME animation resize freeze + bottom anchoring
    private var imeAnimating: Boolean = false
    private var wasAtBottomBeforeImeAnim: Boolean = true
    private var lockedGridHeightPx: Int = 0
    private var lockedGridWidthPx: Int = 0

    // Touch / Scroll / Selection state
    private var velocityTracker: VelocityTracker? = null
    private var touchMode: Int = TOUCH_IDLE
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var lastTouchY: Float = 0f

    // Text selection (absolute row coordinates)
    private var selectionActive: Boolean = false
    private var selAnchorAbsRow: Int = 0
    private var selAnchorCol: Int = 0
    private var selEndAbsRow: Int = 0
    private var selEndCol: Int = 0

    // IME composing preview text (e.g. CJK Pinyin before commit)
    private var composingText: String = ""

    // Coalesced redraw scheduling (max 1 invalidation per VSync from background PTY output)
    @Volatile
    private var redrawScheduled: Boolean = false
    private val redrawRunnable = Runnable {
        redrawScheduled = false
        val em = emulator ?: return@Runnable
        val newSb = em.getScrollbackCount()
        if (scrollFromBottomPx > 0.5f && newSb > lastKnownScrollbackCount) {
            // Keep viewport visually stationary while reading history as new lines arrive
            scrollFromBottomPx = (scrollFromBottomPx + (newSb - lastKnownScrollbackCount) * cellHeight)
                .coerceAtMost(newSb * cellHeight)
        }
        lastKnownScrollbackCount = newSb
        invalidate()
    }

    private val deferredResizeRunnable = Runnable {
        commitGridSizeIfNeeded()
    }

    private val imeAnimWatchdogRunnable = Runnable {
        if (imeAnimating) {
            imeAnimating = false
            commitGridSizeIfNeeded()
            invalidate()
        }
    }

    private val longPressRunnable = Runnable {
        if (touchMode == TOUCH_PENDING) {
            startSelectionAt(downX, downY)
        }
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            defaultFocusHighlightEnabled = false
        }
        updateFontMetrics(fontSizeSp)

        ViewCompat.setWindowInsetsAnimationCallback(
            this,
            object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                override fun onPrepare(animation: WindowInsetsAnimationCompat) {
                    if ((animation.typeMask and WindowInsetsCompat.Type.ime()) != 0) {
                        imeAnimating = true
                        wasAtBottomBeforeImeAnim = scrollFromBottomPx < cellHeight * 0.5f
                        removeCallbacks(deferredResizeRunnable)
                        removeCallbacks(imeAnimWatchdogRunnable)
                        postDelayed(imeAnimWatchdogRunnable, IME_ANIM_WATCHDOG_MS)
                    }
                }

                override fun onProgress(
                    insets: WindowInsetsCompat,
                    runningAnimations: MutableList<WindowInsetsAnimationCompat>,
                ): WindowInsetsCompat = insets

                override fun onEnd(animation: WindowInsetsAnimationCompat) {
                    if ((animation.typeMask and WindowInsetsCompat.Type.ime()) != 0) {
                        removeCallbacks(imeAnimWatchdogRunnable)
                        imeAnimating = false
                        commitGridSizeIfNeeded()
                        invalidate()
                    }
                }
            },
        )
    }

    fun bindSession(
        emulator: VtTerminalEmulator,
        onBytesInput: (ByteArray) -> Unit,
        stickyModifiersProvider: () -> Int,
        onClearStickyModifiers: () -> Unit,
        onSelectionStateChanged: (Boolean) -> Unit,
    ) {
        val changed = this.emulator !== emulator
        this.onBytesInput = onBytesInput
        this.stickyModifiersProvider = stickyModifiersProvider
        this.onClearStickyModifiers = onClearStickyModifiers
        this.onSelectionStateChanged = onSelectionStateChanged

        if (changed) {
            this.emulator?.setOnScreenChangedListener(null)
            this.emulator = emulator
            overScroller.forceFinished(true)
            scrollFromBottomPx = 0f
            lastKnownScrollbackCount = emulator.getScrollbackCount()
            lastDrawnRevision = -1L
            composingText = ""
            clearSelectionInternal(notify = true)
            emulator.setOnScreenChangedListener { scheduleRedrawFromAnyThread() }
            if (width > 0 && height > 0) {
                commitGridSizeIfNeeded()
            }
            invalidate()
        }
    }

    fun setFontSizeSp(sp: Float) {
        if (abs(sp - fontSizeSp) < 0.05f) return
        updateFontMetrics(sp)
        if (width > 0 && height > 0 && !imeAnimating) {
            commitGridSizeIfNeeded()
        }
        invalidate()
    }

    fun showSoftKeyboard(explicitTap: Boolean = true) {
        requestFocus()
        val flags = if (explicitTap) 0 else InputMethodManager.SHOW_IMPLICIT
        post {
            if (!isAttachedToWindow) return@post
            requestFocus()
            if (!imm.showSoftInput(this, flags)) {
                findHostWindow()?.let { win ->
                    WindowCompat.getInsetsController(win, this).show(WindowInsetsCompat.Type.ime())
                }
            }
        }
    }

    fun hideSoftKeyboard() {
        val token = windowToken
        if (token != null) {
            imm.hideSoftInputFromWindow(token, 0)
        }
        findHostWindow()?.let { win ->
            WindowCompat.getInsetsController(win, this).hide(WindowInsetsCompat.Type.ime())
        }
    }

    private fun findHostWindow(): Window? {
        var cur: Context? = context
        while (cur is ContextWrapper) {
            if (cur is Activity) return cur.window
            cur = cur.baseContext
        }
        return null
    }

    fun scrollToBottom() {
        overScroller.forceFinished(true)
        if (scrollFromBottomPx != 0f) {
            scrollFromBottomPx = 0f
            invalidate()
        }
    }

    fun hasActiveSelection(): Boolean = selectionActive

    fun copyAndClearSelection(): String {
        val em = emulator ?: return ""
        if (!selectionActive) return ""
        val text = em.extractSelectedText(selAnchorAbsRow, selAnchorCol, selEndAbsRow, selEndCol)
        clearSelectionInternal(notify = true)
        invalidate()
        return text
    }

    fun clearSelection() {
        if (selectionActive) {
            clearSelectionInternal(notify = true)
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        emulator?.setOnScreenChangedListener { scheduleRedrawFromAnyThread() }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(redrawRunnable)
        removeCallbacks(deferredResizeRunnable)
        removeCallbacks(imeAnimWatchdogRunnable)
        removeCallbacks(longPressRunnable)
        redrawScheduled = false
        emulator?.setOnScreenChangedListener(null)
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        if (lockedGridWidthPx == 0 || lockedGridHeightPx == 0) {
            // Initial layout: commit immediately so PTY gets real tablet cols x rows right away
            commitGridSizeIfNeeded()
            return
        }

        if (imeAnimating) {
            // Freeze grid reflow during IME animation for locked 120 FPS & zero rebound
            postInvalidateOnAnimation()
            return
        }

        // Coalesce rapid non-IME window resizes (e.g. freeform / split-screen drag)
        removeCallbacks(deferredResizeRunnable)
        postDelayed(deferredResizeRunnable, RESIZE_DEBOUNCE_MS)
    }

    private fun commitGridSizeIfNeeded() {
        val em = emulator ?: return
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val usableW = (w - padH * 2f).coerceAtLeast(cellWidth)
        val usableH = (h - padV * 2f).coerceAtLeast(cellHeight)
        val newCols = floor((usableW / cellWidth).toDouble()).toInt()
            .coerceIn(VtTerminalEmulator.MIN_COLS, VtTerminalEmulator.MAX_COLS)
        val newRows = floor((usableH / cellHeight).toDouble()).toInt()
            .coerceIn(VtTerminalEmulator.MIN_ROWS, VtTerminalEmulator.MAX_ROWS)

        lockedGridWidthPx = w
        lockedGridHeightPx = h

        if (newCols != em.currentCols || newRows != em.currentRows) {
            em.resize(newCols, newRows)
            lastKnownScrollbackCount = em.getScrollbackCount()
            clampScrollOffset()
            invalidate()
        }
    }

    private fun updateFontMetrics(sp: Float) {
        fontSizeSp = sp
        val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
        textPaint.textSize = px
        composingTextPaint.textSize = px
        val fm = textPaint.fontMetrics
        cellHeight = ceil((fm.descent - fm.ascent + fm.leading).toDouble()).toFloat().coerceAtLeast(12f)
        cellBaseline = ceil((-fm.ascent).toDouble()).toFloat()
        cellWidth = textPaint.measureText("M").coerceAtLeast(6f)
    }

    private fun scheduleRedrawFromAnyThread() {
        if (redrawScheduled) return
        redrawScheduled = true
        postOnAnimation(redrawRunnable)
    }

    // -------------------------------------------------------------------------
    // 120 FPS Single-Canvas Run-Batched Rendering
    // -------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())

        // 1. Solid terminal background strictly clipped to this View's bounds
        bgPaint.color = TerminalColorPalette.DEFAULT_BG_ARGB
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val em = emulator
        if (em == null) {
            canvas.restore()
            return
        }
        val sbCount = em.getScrollbackCount()
        val maxScrollPx = sbCount * cellHeight
        if (scrollFromBottomPx > maxScrollPx) {
            scrollFromBottomPx = maxScrollPx
        }

        // Smooth history reveal while keyboard slides closed (0 resize calls during IME animation)
        val closingRevealPx = if (
            imeAnimating &&
            wasAtBottomBeforeImeAnim &&
            lockedGridHeightPx > 0 &&
            height > lockedGridHeightPx &&
            sbCount > 0
        ) {
            minOf((height - lockedGridHeightPx).toFloat(), maxScrollPx)
        } else {
            0f
        }

        val effectiveScrollPx = (scrollFromBottomPx + closingRevealPx).coerceIn(0f, maxScrollPx)
        val scrollLines = floor((effectiveScrollPx / cellHeight).toDouble()).toInt().coerceAtLeast(0)
        val subRowOffsetPx = effectiveScrollPx - scrollLines * cellHeight
        val displayRows = ceil(((height - padV * 2f).coerceAtLeast(cellHeight) / cellHeight).toDouble()).toInt() + 1

        // Microsecond-scale lock-brief snapshot into reusable ViewportFrame
        em.copyViewportInto(viewportFrame, scrollLines, displayRows = displayRows)
        lastDrawnRevision = viewportFrame.revision
        lastKnownScrollbackCount = viewportFrame.scrollbackCount

        val cols = viewportFrame.cols
        val rows = viewportFrame.rows
        if (runCharBuf.size < cols * 2 + 8) {
            runCharBuf = CharArray(cols * 2 + 16)
        }

        val topVisibleAbsRow = (viewportFrame.scrollbackCount - scrollLines).coerceAtLeast(0)

        // During IME open animation (shrinking), anchor live bottom prompt smoothly above rising keyboard
        val animAnchorDy = if (
            imeAnimating &&
            wasAtBottomBeforeImeAnim &&
            !viewportFrame.isAlternateScreen &&
            lockedGridHeightPx > 0 &&
            height < lockedGridHeightPx
        ) {
            (height - lockedGridHeightPx).toFloat()
        } else {
            0f
        }

        // Normalize selection bounds once per frame
        val hasSel = selectionActive
        var selR1 = selAnchorAbsRow
        var selC1 = selAnchorCol
        var selR2 = selEndAbsRow
        var selC2 = selEndCol
        if (hasSel && (selR1 > selR2 || (selR1 == selR2 && selC1 > selC2))) {
            val tr = selR1; selR1 = selR2; selR2 = tr
            val tc = selC1; selC1 = selC2; selC2 = tc
        }

        val startX = padH
        val baseTopY = padV + subRowOffsetPx + animAnchorDy

        // 2. Draw all visible + overscan lines (background run batch + foreground run batch)
        for (i in 0 until viewportFrame.lineCount) {
            val absRow = viewportFrame.firstAbsRow + i
            val visualRow = absRow - topVisibleAbsRow
            val rowTop = baseTopY + visualRow * cellHeight
            val rowBottom = rowTop + cellHeight
            if (rowBottom < 0f || rowTop > height) continue

            val line = viewportFrame.lines[i]
            val rowSelStart: Int
            val rowSelEnd: Int
            if (hasSel && absRow in selR1..selR2) {
                rowSelStart = if (absRow == selR1) selC1 else 0
                rowSelEnd = if (absRow == selR2) selC2 else cols - 1
            } else {
                rowSelStart = -1
                rowSelEnd = -1
            }

            drawLineBackgrounds(canvas, line, startX, rowTop, rowBottom, rowSelStart, rowSelEnd)
            drawLineForeground(canvas, line, startX, rowTop, rowTop + cellBaseline, rowSelStart, rowSelEnd)
        }

        // 3. Draw cursor if visible in viewport
        if (viewportFrame.cursorVisible) {
            val cursorVisualRow = viewportFrame.cursorAbsRow - topVisibleAbsRow
            val cursorTop = baseTopY + cursorVisualRow * cellHeight
            val cursorBottom = cursorTop + cellHeight
            if (cursorBottom >= 0f && cursorTop <= height) {
                val cursorLeft = startX + viewportFrame.cursorCol * cellWidth
                val cursorRight = cursorLeft + cellWidth
                if (hasFocus()) {
                    cursorPaint.style = Paint.Style.FILL
                    cursorPaint.color = (TerminalColorPalette.CURSOR_ARGB and 0x00FFFFFF) or 0xAA000000.toInt()
                    canvas.drawRect(cursorLeft, cursorTop, cursorRight, cursorBottom, cursorPaint)
                } else {
                    cursorPaint.style = Paint.Style.STROKE
                    cursorPaint.strokeWidth = dpToPx(1.5f)
                    cursorPaint.color = TerminalColorPalette.CURSOR_ARGB
                    canvas.drawRect(cursorLeft + 1f, cursorTop + 1f, cursorRight - 1f, cursorBottom - 1f, cursorPaint)
                }
            }
        }

        // 4. Draw IME composing preview pill above cursor if user is composing CJK text
        if (composingText.isNotEmpty()) {
            val cursorVisualRow = viewportFrame.cursorAbsRow - topVisibleAbsRow
            val pillTop = (baseTopY + cursorVisualRow * cellHeight).coerceIn(padV, (height - cellHeight - padV).coerceAtLeast(padV))
            val pillLeft = (startX + viewportFrame.cursorCol * cellWidth).coerceAtMost((width - dpToPx(80f)).coerceAtLeast(padH))
            val textW = composingTextPaint.measureText(composingText)
            val padPill = dpToPx(4f)
            val right = (pillLeft + textW + padPill * 2f).coerceAtMost(width - padH)
            canvas.drawRoundRect(
                pillLeft,
                pillTop,
                right,
                pillTop + cellHeight,
                dpToPx(4f),
                dpToPx(4f),
                composingBgPaint,
            )
            canvas.drawText(composingText, pillLeft + padPill, pillTop + cellBaseline, composingTextPaint)
        }

        // 5. Minimal scrollbar thumb when history exists and user is scrolled or scrolling
        if (viewportFrame.scrollbackCount > 0 && (scrollFromBottomPx > 0.5f || touchMode == TOUCH_SCROLL || !overScroller.isFinished)) {
            val totalLines = viewportFrame.totalLines.coerceAtLeast(1)
            val trackTop = padV
            val trackHeight = (height - padV * 2f).coerceAtLeast(cellHeight)
            val thumbHeight = (trackHeight * (rows.toFloat() / totalLines)).coerceIn(dpToPx(24f), trackHeight)
            val scrollRatioFromTop = (1f - (scrollFromBottomPx / (viewportFrame.scrollbackCount * cellHeight).coerceAtLeast(1f)))
                .coerceIn(0f, 1f)
            val thumbTop = trackTop + (trackHeight - thumbHeight) * scrollRatioFromTop
            val thumbRight = width - scrollbarMargin
            val thumbLeft = thumbRight - scrollbarWidth
            canvas.drawRoundRect(
                thumbLeft,
                thumbTop,
                thumbRight,
                thumbTop + thumbHeight,
                scrollbarWidth * 0.5f,
                scrollbarWidth * 0.5f,
                scrollbarPaint,
            )
        }

        canvas.restore()
    }

    private fun drawLineBackgrounds(
        canvas: Canvas,
        line: TerminalLineBuffer,
        startX: Float,
        rowTop: Float,
        rowBottom: Float,
        selStart: Int,
        selEnd: Int,
    ) {
        val cols = line.cols
        val fgArr = line.fgColors
        val bgArr = line.bgColors
        val stArr = line.styles

        var runBg = TerminalLineBuffer.COLOR_DEFAULT
        var runStartCol = -1

        var c = 0
        while (c < cols) {
            val selected = selStart >= 0 && c in selStart..selEnd
            val bg = if (selected) {
                TerminalColorPalette.SELECTION_BG_ARGB
            } else {
                val reverse = (stArr[c].toInt() and TerminalLineBuffer.STYLE_REVERSE.toInt()) != 0
                if (reverse) {
                    val fgRaw = fgArr[c]
                    if (fgRaw == TerminalLineBuffer.COLOR_DEFAULT) TerminalColorPalette.DEFAULT_FG_ARGB else fgRaw
                } else {
                    bgArr[c]
                }
            }

            if (bg != runBg) {
                if (runBg != TerminalLineBuffer.COLOR_DEFAULT && runStartCol >= 0) {
                    bgPaint.color = runBg
                    canvas.drawRect(
                        startX + runStartCol * cellWidth,
                        rowTop,
                        startX + c * cellWidth,
                        rowBottom,
                        bgPaint,
                    )
                }
                runBg = bg
                runStartCol = c
            }
            c++
        }

        if (runBg != TerminalLineBuffer.COLOR_DEFAULT && runStartCol >= 0) {
            bgPaint.color = runBg
            canvas.drawRect(
                startX + runStartCol * cellWidth,
                rowTop,
                startX + cols * cellWidth,
                rowBottom,
                bgPaint,
            )
        }
    }

    private fun drawLineForeground(
        canvas: Canvas,
        line: TerminalLineBuffer,
        startX: Float,
        rowTop: Float,
        baselineY: Float,
        selStart: Int,
        selEnd: Int,
    ) {
        val cols = line.cols
        val cpArr = line.codepoints
        val fgArr = line.fgColors
        val bgArr = line.bgColors
        val stArr = line.styles
        val wArr = line.widths

        var runLen = 0
        var runStartCol = 0
        var runFg = 0
        var runStyleFlags = 0

        var appliedFg = 0
        var appliedBold = false
        var appliedItalic = false
        var paintInitialized = false

        fun applyPaint(fg: Int, flags: Int) {
            val dim = (flags and TerminalLineBuffer.STYLE_DIM.toInt()) != 0
            val effectiveFg = if (dim) dimColor(fg) else fg
            val bold = (flags and TerminalLineBuffer.STYLE_BOLD.toInt()) != 0
            val italic = (flags and TerminalLineBuffer.STYLE_ITALIC.toInt()) != 0
            if (!paintInitialized || effectiveFg != appliedFg) {
                textPaint.color = effectiveFg
                appliedFg = effectiveFg
            }
            if (!paintInitialized || bold != appliedBold) {
                textPaint.isFakeBoldText = bold
                appliedBold = bold
            }
            if (!paintInitialized || italic != appliedItalic) {
                textPaint.textSkewX = if (italic) -0.22f else 0f
                appliedItalic = italic
            }
            paintInitialized = true
        }

        fun flushAsciiRun() {
            if (runLen <= 0) return
            val x = startX + runStartCol * cellWidth
            applyPaint(runFg, runStyleFlags)
            canvas.drawText(runCharBuf, 0, runLen, x, baselineY, textPaint)
            drawTextDecorations(canvas, x, x + runLen * cellWidth, rowTop, baselineY, runFg, runStyleFlags)
            runLen = 0
        }

        var c = 0
        while (c < cols) {
            val w = wArr[c].toInt()
            if (w == 0) {
                c++
                continue
            }
            val cp = cpArr[c]
            val st = stArr[c].toInt()
            val hidden = (st and TerminalLineBuffer.STYLE_HIDDEN.toInt()) != 0
            val decoMask = TerminalLineBuffer.STYLE_UNDERLINE.toInt() or TerminalLineBuffer.STYLE_STRIKE.toInt()
            val hasDeco = (st and decoMask) != 0

            // Skip blank space cells unless they carry underline/strikethrough decoration
            if ((cp == TerminalLineBuffer.SPACE_CP || cp == 0 || hidden) && !hasDeco) {
                // Keep single internal space inside an ASCII run to avoid fragmenting runs unnecessarily!
                if (runLen > 0 && !hidden && (cp == TerminalLineBuffer.SPACE_CP) &&
                    c + 1 < cols && cpArr[c + 1] in 0x21..0x7E
                ) {
                    val nextFg = resolveForeground(c + 1, fgArr, bgArr, stArr, selStart, selEnd)
                    val nextStyle = stArr[c + 1].toInt() and STYLE_FG_MASK
                    if (nextFg == runFg && nextStyle == runStyleFlags) {
                        runCharBuf[runLen++] = ' '
                        c++
                        continue
                    }
                }
                flushAsciiRun()
                c++
                continue
            }

            val fg = resolveForeground(c, fgArr, bgArr, stArr, selStart, selEnd)
            val styleFlags = st and STYLE_FG_MASK

            // Fast path: printable ASCII, width 1 -> batch into a single Canvas.drawText call
            if (w == 1 && cp in 0x20..0x7E && !hidden) {
                if (runLen == 0) {
                    runStartCol = c
                    runFg = fg
                    runStyleFlags = styleFlags
                } else if (fg != runFg || styleFlags != runStyleFlags) {
                    flushAsciiRun()
                    runStartCol = c
                    runFg = fg
                    runStyleFlags = styleFlags
                }
                runCharBuf[runLen++] = cp.toChar()
                c++
                continue
            }

            // Non-ASCII / CJK wide char / Emoji / hidden-with-decoration
            flushAsciiRun()
            val cellX = startX + c * cellWidth
            val targetWidth = w * cellWidth
            if (!hidden && cp > 0x20) {
                applyPaint(fg, styleFlags)
                val charCount = Character.toChars(cp, runCharBuf, 0)
                val measured = textPaint.measureText(runCharBuf, 0, charCount)
                if (measured > targetWidth * 1.04f && measured > 0f) {
                    canvas.save()
                    canvas.translate(cellX, baselineY)
                    canvas.scale(targetWidth / measured, 1f)
                    canvas.drawText(runCharBuf, 0, charCount, 0f, 0f, textPaint)
                    canvas.restore()
                } else {
                    canvas.drawText(runCharBuf, 0, charCount, cellX, baselineY, textPaint)
                }
            }
            if (hasDeco) {
                drawTextDecorations(canvas, cellX, cellX + targetWidth, rowTop, baselineY, fg, styleFlags)
            }
            c += w
        }
        flushAsciiRun()
    }

    private fun resolveForeground(
        col: Int,
        fgArr: IntArray,
        bgArr: IntArray,
        stArr: ByteArray,
        selStart: Int,
        selEnd: Int,
    ): Int {
        if (selStart >= 0 && col in selStart..selEnd) {
            return TerminalColorPalette.SELECTION_FG_ARGB
        }
        val reverse = (stArr[col].toInt() and TerminalLineBuffer.STYLE_REVERSE.toInt()) != 0
        return if (reverse) {
            val bgRaw = bgArr[col]
            if (bgRaw == TerminalLineBuffer.COLOR_DEFAULT) TerminalColorPalette.DEFAULT_BG_ARGB else bgRaw
        } else {
            val fgRaw = fgArr[col]
            if (fgRaw == TerminalLineBuffer.COLOR_DEFAULT) TerminalColorPalette.DEFAULT_FG_ARGB else fgRaw
        }
    }

    private fun drawTextDecorations(
        canvas: Canvas,
        startX: Float,
        endX: Float,
        rowTop: Float,
        baselineY: Float,
        fg: Int,
        flags: Int,
    ) {
        val underline = (flags and TerminalLineBuffer.STYLE_UNDERLINE.toInt()) != 0
        val strike = (flags and TerminalLineBuffer.STYLE_STRIKE.toInt()) != 0
        if (!underline && !strike) return
        linePaint.color = fg
        if (underline) {
            val uy = (baselineY + dpToPx(2f)).coerceAtMost(rowTop + cellHeight - 1f)
            canvas.drawLine(startX, uy, endX, uy, linePaint)
        }
        if (strike) {
            val sy = rowTop + cellHeight * 0.52f
            canvas.drawLine(startX, sy, endX, sy, linePaint)
        }
    }

    // -------------------------------------------------------------------------
    // 120 FPS Touch Scrolling, Inertial Fling, Clean-Tap IME & Long-Press Selection
    // -------------------------------------------------------------------------

    override fun computeScroll() {
        if (overScroller.computeScrollOffset()) {
            val next = overScroller.currY.toFloat()
            val maxScroll = (emulator?.getScrollbackCount() ?: 0) * cellHeight
            scrollFromBottomPx = next.coerceIn(0f, maxScroll)
            postInvalidateOnAnimation()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val vt = velocityTracker ?: VelocityTracker.obtain().also { velocityTracker = it }
        vt.addMovement(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                overScroller.forceFinished(true)
                downX = event.x
                downY = event.y
                lastTouchY = event.y
                touchMode = TOUCH_PENDING
                removeCallbacks(longPressRunnable)
                postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                when (touchMode) {
                    TOUCH_PENDING -> {
                        if (dx * dx + dy * dy > touchSlop * touchSlop) {
                            removeCallbacks(longPressRunnable)
                            touchMode = TOUCH_SCROLL
                            clearSelectionInternal(notify = true)
                            scrollByDeltaY(event.y - lastTouchY)
                        }
                    }
                    TOUCH_SCROLL -> {
                        scrollByDeltaY(event.y - lastTouchY)
                    }
                    TOUCH_SELECT -> {
                        updateSelectionToPoint(event.x, event.y)
                    }
                }
                lastTouchY = event.y
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                when (touchMode) {
                    TOUCH_PENDING -> {
                        // Clean tap on terminal viewport!
                        if (selectionActive) {
                            clearSelectionInternal(notify = true)
                            invalidate()
                        } else {
                            showSoftKeyboard(explicitTap = true)
                        }
                    }
                    TOUCH_SCROLL -> {
                        vt.computeCurrentVelocity(1000, maxFlingVelocity.toFloat())
                        val velY = vt.yVelocity.toInt()
                        val maxScroll = ((emulator?.getScrollbackCount() ?: 0) * cellHeight).toInt()
                        if (abs(velY) >= minFlingVelocity && maxScroll > 0) {
                            overScroller.fling(
                                0,
                                scrollFromBottomPx.toInt(),
                                0,
                                velY,
                                0,
                                0,
                                0,
                                maxScroll,
                            )
                            postInvalidateOnAnimation()
                        }
                    }
                    TOUCH_SELECT -> {
                        updateSelectionToPoint(event.x, event.y)
                    }
                }
                touchMode = TOUCH_IDLE
                recycleVelocityTracker()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                touchMode = TOUCH_IDLE
                recycleVelocityTracker()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if ((event.source and InputDevice.SOURCE_CLASS_POINTER) != 0 &&
            event.action == MotionEvent.ACTION_SCROLL
        ) {
            val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (vScroll != 0f) {
                overScroller.forceFinished(true)
                // Scroll wheel up (+vScroll) moves into older scrollback (+scrollFromBottomPx)
                scrollByDeltaY(vScroll * cellHeight * 3f)
                return true
            }
        }
        return super.onGenericMotionEvent(event)
    }

    private fun scrollByDeltaY(deltaY: Float) {
        val maxScroll = (emulator?.getScrollbackCount() ?: 0) * cellHeight
        if (maxScroll <= 0f) {
            scrollFromBottomPx = 0f
            return
        }
        // Dragging finger DOWN (+deltaY) reveals older history above (+scrollFromBottomPx)
        val next = (scrollFromBottomPx + deltaY).coerceIn(0f, maxScroll)
        if (next != scrollFromBottomPx) {
            scrollFromBottomPx = next
            postInvalidateOnAnimation()
        }
    }

    private fun clampScrollOffset() {
        val maxScroll = (emulator?.getScrollbackCount() ?: 0) * cellHeight
        scrollFromBottomPx = scrollFromBottomPx.coerceIn(0f, maxScroll)
    }

    private fun startSelectionAt(x: Float, y: Float) {
        val (absRow, col) = pointToAbsCell(x, y)
        touchMode = TOUCH_SELECT
        selectionActive = true
        selAnchorAbsRow = absRow
        selAnchorCol = col
        selEndAbsRow = absRow
        selEndCol = col
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onSelectionStateChanged?.invoke(true)
        invalidate()
    }

    private fun updateSelectionToPoint(x: Float, y: Float) {
        val (absRow, col) = pointToAbsCell(x, y)
        if (absRow != selEndAbsRow || col != selEndCol) {
            selEndAbsRow = absRow
            selEndCol = col
            invalidate()
        }
    }

    private fun pointToAbsCell(x: Float, y: Float): Pair<Int, Int> {
        val em = emulator ?: return 0 to 0
        val cols = em.currentCols
        val rows = em.currentRows
        val sbCount = em.getScrollbackCount()
        val scrollLines = floor((scrollFromBottomPx / cellHeight).toDouble()).toInt().coerceAtLeast(0)
        val subRowPx = scrollFromBottomPx - scrollLines * cellHeight
        val topVisibleAbs = (sbCount - scrollLines).coerceAtLeast(0)

        val col = floor(((x - padH) / cellWidth).toDouble()).toInt().coerceIn(0, cols - 1)
        val visualRow = floor(((y - padV - subRowPx) / cellHeight).toDouble()).toInt().coerceIn(0, rows - 1)
        val absRow = (topVisibleAbs + visualRow).coerceIn(0, (sbCount + rows - 1).coerceAtLeast(0))
        return absRow to col
    }

    private fun clearSelectionInternal(notify: Boolean) {
        if (!selectionActive) return
        selectionActive = false
        if (notify) onSelectionStateChanged?.invoke(false)
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    // -------------------------------------------------------------------------
    // Native IME InputConnection & Hardware Keyboard Handling
    // -------------------------------------------------------------------------

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_ACTION_NONE
        return TerminalInputConnection(this)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            return super.onKeyDown(keyCode, event)
        }
        // Shift + PageUp / PageDown scrolls local history
        if (event.isShiftPressed && (keyCode == KeyEvent.KEYCODE_PAGE_UP || keyCode == KeyEvent.KEYCODE_PAGE_DOWN)) {
            val delta = (emulator?.currentRows ?: 24) * cellHeight * 0.8f
            scrollByDeltaY(if (keyCode == KeyEvent.KEYCODE_PAGE_UP) delta else -delta)
            return true
        }
        val sticky = stickyModifiersProvider?.invoke() ?: 0
        val appCursor = emulator?.applicationCursorKeys == true
        val bytes = VtKeyEncoder.encodeAndroidKeyEvent(event, sticky, appCursor)
        if (bytes != null && bytes.isNotEmpty()) {
            emitUserBytes(bytes, consumeSticky = sticky != 0)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun emitUserBytes(bytes: ByteArray, consumeSticky: Boolean) {
        if (bytes.isEmpty()) return
        scrollToBottom()
        clearSelectionInternal(notify = true)
        onBytesInput?.invoke(bytes)
        if (consumeSticky) {
            onClearStickyModifiers?.invoke()
        }
    }

    private inner class TerminalInputConnection(targetView: View) : BaseInputConnection(targetView, false) {
        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
            composingText = text?.toString().orEmpty()
            invalidate()
            return true
        }

        override fun finishComposingText(): Boolean {
            if (composingText.isNotEmpty()) {
                val pending = composingText
                composingText = ""
                val sticky = stickyModifiersProvider?.invoke() ?: 0
                val bytes = VtKeyEncoder.encodeCommittedText(pending, sticky)
                emitUserBytes(bytes, consumeSticky = sticky != 0)
                invalidate()
            }
            return true
        }

        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            composingText = ""
            val str = text?.toString().orEmpty()
            if (str.isNotEmpty()) {
                val sticky = stickyModifiersProvider?.invoke() ?: 0
                val bytes = VtKeyEncoder.encodeCommittedText(str, sticky)
                emitUserBytes(bytes, consumeSticky = sticky != 0)
            }
            invalidate()
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            if (composingText.isNotEmpty()) {
                val remove = beforeLength.coerceIn(0, composingText.length)
                composingText = composingText.dropLast(remove)
                invalidate()
                return true
            }
            val count = beforeLength.coerceIn(1, 32)
            val bytes = ByteArray(count) { 0x7F }
            emitUserBytes(bytes, consumeSticky = false)
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (composingText.isNotEmpty() && event.keyCode == KeyEvent.KEYCODE_DEL) {
                    composingText = composingText.dropLast(1)
                    invalidate()
                    return true
                }
                if (onKeyDown(event.keyCode, event)) return true
            }
            return super.sendKeyEvent(event)
        }
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density

    private fun dimColor(argb: Int): Int {
        val a = (argb ushr 24) and 0xFF
        val r = (((argb ushr 16) and 0xFF) * 2) / 3
        val g = (((argb ushr 8) and 0xFF) * 2) / 3
        val b = ((argb and 0xFF) * 2) / 3
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    companion object {
        private const val TOUCH_IDLE = 0
        private const val TOUCH_PENDING = 1
        private const val TOUCH_SCROLL = 2
        private const val TOUCH_SELECT = 3

        private const val RESIZE_DEBOUNCE_MS = 48L
        private const val IME_ANIM_WATCHDOG_MS = 600L

        private val STYLE_FG_MASK: Int =
            TerminalLineBuffer.STYLE_BOLD.toInt() or
                TerminalLineBuffer.STYLE_DIM.toInt() or
                TerminalLineBuffer.STYLE_ITALIC.toInt() or
                TerminalLineBuffer.STYLE_UNDERLINE.toInt() or
                TerminalLineBuffer.STYLE_STRIKE.toInt()
    }
}
