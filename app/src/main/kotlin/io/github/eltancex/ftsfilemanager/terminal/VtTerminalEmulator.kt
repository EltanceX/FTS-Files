package io.github.eltancex.ftsfilemanager.terminal

import java.nio.charset.StandardCharsets
import java.util.Arrays
import java.util.concurrent.atomic.AtomicLong

/**
 * Primitive-array-backed terminal row for zero per-cell object allocations and O(1) arraycopy snapshotting.
 */
class TerminalLineBuffer(
    initialCols: Int,
) {
    var cols: Int = initialCols
        private set
    var codepoints: IntArray = IntArray(initialCols) { SPACE_CP }
    var fgColors: IntArray = IntArray(initialCols)
    var bgColors: IntArray = IntArray(initialCols)
    var styles: ByteArray = ByteArray(initialCols)
    var widths: ByteArray = ByteArray(initialCols) { 1 } // 1 = normal, 2 = wide lead, 0 = wide continuation
    var softWrapped: Boolean = false

    fun clearAll(fg: Int = COLOR_DEFAULT, bg: Int = COLOR_DEFAULT, style: Byte = 0) {
        Arrays.fill(codepoints, SPACE_CP)
        Arrays.fill(fgColors, fg)
        Arrays.fill(bgColors, bg)
        Arrays.fill(styles, style)
        Arrays.fill(widths, 1.toByte())
        softWrapped = false
    }

    fun clearRange(startCol: Int, endColExclusive: Int, fg: Int = COLOR_DEFAULT, bg: Int = COLOR_DEFAULT, style: Byte = 0) {
        val from = startCol.coerceIn(0, cols)
        val to = endColExclusive.coerceIn(from, cols)
        if (from >= to) return
        Arrays.fill(codepoints, from, to, SPACE_CP)
        Arrays.fill(fgColors, from, to, fg)
        Arrays.fill(bgColors, from, to, bg)
        Arrays.fill(styles, from, to, style)
        Arrays.fill(widths, from, to, 1.toByte())
    }

    fun ensureWidth(newCols: Int) {
        if (newCols == cols) return
        val copyLen = minOf(cols, newCols)
        val newCp = IntArray(newCols) { SPACE_CP }
        val newFg = IntArray(newCols)
        val newBg = IntArray(newCols)
        val newSt = ByteArray(newCols)
        val newW = ByteArray(newCols) { 1 }
        System.arraycopy(codepoints, 0, newCp, 0, copyLen)
        System.arraycopy(fgColors, 0, newFg, 0, copyLen)
        System.arraycopy(bgColors, 0, newBg, 0, copyLen)
        System.arraycopy(styles, 0, newSt, 0, copyLen)
        System.arraycopy(widths, 0, newW, 0, copyLen)
        // If truncation split a wide character right at the edge, clear the dangling lead cell
        if (newCols > 0 && newW[newCols - 1].toInt() == 2) {
            newCp[newCols - 1] = SPACE_CP
            newW[newCols - 1] = 1
        }
        codepoints = newCp
        fgColors = newFg
        bgColors = newBg
        styles = newSt
        widths = newW
        cols = newCols
    }

    fun copyFrom(src: TerminalLineBuffer) {
        ensureWidth(src.cols)
        System.arraycopy(src.codepoints, 0, codepoints, 0, cols)
        System.arraycopy(src.fgColors, 0, fgColors, 0, cols)
        System.arraycopy(src.bgColors, 0, bgColors, 0, cols)
        System.arraycopy(src.styles, 0, styles, 0, cols)
        System.arraycopy(src.widths, 0, widths, 0, cols)
        softWrapped = src.softWrapped
    }

    fun duplicate(): TerminalLineBuffer = TerminalLineBuffer(cols).also { it.copyFrom(this) }

    fun toPlainStringTrimmed(): String {
        var lastNonSpace = -1
        for (i in 0 until cols) {
            val w = widths[i].toInt()
            if (w != 0 && codepoints[i] != SPACE_CP && codepoints[i] != 0) {
                lastNonSpace = i
            }
        }
        if (lastNonSpace < 0) return ""
        val sb = StringBuilder(lastNonSpace + 1)
        for (i in 0..lastNonSpace) {
            if (widths[i].toInt() == 0) continue
            val cp = codepoints[i]
            if (cp in 0x20..0xFFFF && !Character.isSurrogate(cp.toChar())) {
                sb.append(cp.toChar())
            } else if (cp > 0xFFFF) {
                sb.append(Character.toChars(cp))
            } else {
                sb.append(' ')
            }
        }
        return sb.toString()
    }

    companion object {
        const val SPACE_CP = ' '.code
        const val COLOR_DEFAULT = 0
        const val STYLE_BOLD: Byte = 1
        const val STYLE_DIM: Byte = 2
        const val STYLE_ITALIC: Byte = 4
        const val STYLE_UNDERLINE: Byte = 8
        const val STYLE_REVERSE: Byte = 16
        const val STYLE_HIDDEN: Byte = 32
        const val STYLE_STRIKE: Byte = 64
    }
}

/**
 * Reusable lock-free viewport frame populated under a brief (<20us) lock for 120fps drawing.
 */
class TerminalViewportFrame {
    var cols: Int = 80
    var rows: Int = 24
    var scrollbackCount: Int = 0
    var totalLines: Int = 24
    var firstAbsRow: Int = 0
    var lineCount: Int = 0
    var cursorAbsRow: Int = 0
    var cursorCol: Int = 0
    var cursorVisible: Boolean = true
    var isAlternateScreen: Boolean = false
    var revision: Long = -1L
    var lines: Array<TerminalLineBuffer> = Array(64) { TerminalLineBuffer(80) }

    fun ensureCapacity(neededLines: Int, neededCols: Int) {
        if (lines.size < neededLines) {
            lines = Array(maxOf(neededLines + 8, lines.size * 2)) { TerminalLineBuffer(neededCols) }
        }
    }
}

/**
 * Precomputed xterm-256color palette tuned for crisp Fluent 2 dark terminal legibility.
 */
object TerminalColorPalette {
    const val DEFAULT_BG_ARGB: Int = 0xFF0C0F14.toInt()
    const val DEFAULT_FG_ARGB: Int = 0xFFE6EDF3.toInt()
    const val SELECTION_BG_ARGB: Int = 0xFF264F78.toInt()
    const val SELECTION_FG_ARGB: Int = 0xFFFFFFFF.toInt()
    const val CURSOR_ARGB: Int = 0xFF60A5FA.toInt()

    val ANSI_256: IntArray = IntArray(256).also { table ->
        // Standard 16 ANSI colors (VS Code / Fluent Dark inspired)
        val base16 = intArrayOf(
            0xFF1F242D.toInt(), // 0 Black
            0xFFF87171.toInt(), // 1 Red
            0xFF4ADE80.toInt(), // 2 Green
            0xFFFACC15.toInt(), // 3 Yellow
            0xFF60A5FA.toInt(), // 4 Blue
            0xFFC084FC.toInt(), // 5 Magenta
            0xFF22D3EE.toInt(), // 6 Cyan
            0xFFD0D7DE.toInt(), // 7 White
            0xFF6E7681.toInt(), // 8 Bright Black
            0xFFFCA5A5.toInt(), // 9 Bright Red
            0xFF86EFAC.toInt(), // 10 Bright Green
            0xFFFDE047.toInt(), // 11 Bright Yellow
            0xFF93C5FD.toInt(), // 12 Bright Blue
            0xFFD8B4FE.toInt(), // 13 Bright Magenta
            0xFF67E8F9.toInt(), // 14 Bright Cyan
            0xFFFFFFFF.toInt(), // 15 Bright White
        )
        System.arraycopy(base16, 0, table, 0, 16)

        // 216-color 6x6x6 cube (indices 16..231)
        val levels = intArrayOf(0, 95, 135, 175, 215, 255)
        var idx = 16
        for (r in 0..5) {
            for (g in 0..5) {
                for (b in 0..5) {
                    table[idx++] = (0xFF shl 24) or (levels[r] shl 16) or (levels[g] shl 8) or levels[b]
                }
            }
        }

        // 24-step grayscale ramp (indices 232..255)
        for (i in 0..23) {
            val v = 8 + i * 10
            table[232 + i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
    }
}

/**
 * High-performance, pure-Kotlin VT100 / VT220 / xterm-256color / TrueColor terminal emulator.
 * Thread-safe across background PTY reader and 120fps UI renderer with zero per-frame allocations.
 */
class VtTerminalEmulator(
    initialCols: Int = 80,
    initialRows: Int = 24,
    private val maxScrollback: Int = MAX_SCROLLBACK_LINES,
    private val onSendResponse: (ByteArray) -> Unit = {},
    private val onResizeCallback: (cols: Int, rows: Int) -> Unit = { _, _ -> },
) {
    private val lock = Any()
    private val revisionCounter = AtomicLong(1L)

    @Volatile
    private var changeListener: (() -> Unit)? = null

    @Volatile
    var applicationCursorKeys: Boolean = false
        private set

    @Volatile
    var bracketedPasteMode: Boolean = false
        private set

    private var cols: Int = initialCols.coerceIn(MIN_COLS, MAX_COLS)
    private var rows: Int = initialRows.coerceIn(MIN_ROWS, MAX_ROWS)

    private var screen: Array<TerminalLineBuffer> = Array(rows) { TerminalLineBuffer(cols) }
    private val scrollback = ArrayDeque<TerminalLineBuffer>()

    // Alternate screen buffer state (?47 / ?1047 / ?1049)
    private var isAltScreen: Boolean = false
    private var savedPrimaryScreen: Array<TerminalLineBuffer>? = null
    private var savedPrimaryCursorRow: Int = 0
    private var savedPrimaryCursorCol: Int = 0
    private var savedPrimaryWrapNext: Boolean = false

    // Cursor & scroll margins
    private var cursorRow: Int = 0
    private var cursorCol: Int = 0
    private var wrapNext: Boolean = false
    private var cursorVisible: Boolean = true
    private var autoWrap: Boolean = true
    private var scrollTop: Int = 0
    private var scrollBottom: Int = rows - 1

    // Saved cursor (DECSC / CSI s)
    private var savedCursorRow: Int = 0
    private var savedCursorCol: Int = 0
    private var savedWrapNext: Boolean = false
    private var savedFg: Int = TerminalLineBuffer.COLOR_DEFAULT
    private var savedBg: Int = TerminalLineBuffer.COLOR_DEFAULT
    private var savedFgAnsiIndex: Int = -1
    private var savedStyle: Byte = 0

    // Current SGR pen attributes
    private var curFg: Int = TerminalLineBuffer.COLOR_DEFAULT
    private var curBg: Int = TerminalLineBuffer.COLOR_DEFAULT
    private var curFgAnsiIndex: Int = -1 // 0..7 if standard ANSI FG, for bold-as-bright
    private var curStyle: Byte = 0

    // G0/G1 character sets (for DEC Special Graphics line drawing)
    private var g0LineDrawing: Boolean = false
    private var g1LineDrawing: Boolean = false
    private var useG1: Boolean = false

    // Parser state machine
    private var state: Int = STATE_GROUND
    private var escIntermediate: Char = '\u0000'
    private var csiPrefix: Char = '\u0000'
    private var csiIntermediate: Char = '\u0000'
    private val csiParams = IntArray(MAX_CSI_PARAMS)
    private val csiParamPresent = BooleanArray(MAX_CSI_PARAMS)
    private var csiParamCount: Int = 0
    private var csiCurrentValue: Int = 0
    private var csiHasDigits: Boolean = false

    // Streaming UTF-8 decoder
    private var utf8Cp: Int = 0
    private var utf8Need: Int = 0
    private var utf8Min: Int = 0

    val currentRevision: Long get() = revisionCounter.get()
    val currentCols: Int get() = synchronized(lock) { cols }
    val currentRows: Int get() = synchronized(lock) { rows }

    fun setOnScreenChangedListener(listener: (() -> Unit)?) {
        changeListener = listener
    }

    fun feed(data: ByteArray, offset: Int = 0, length: Int = data.size - offset) {
        if (length <= 0) return
        val end = minOf(data.size, offset + length)
        synchronized(lock) {
            var i = offset
            while (i < end) {
                val b = data[i].toInt() and 0xFF
                processByteLocked(b)
                i++
            }
            revisionCounter.incrementAndGet()
        }
        changeListener?.invoke()
    }

    fun resize(newColsRaw: Int, newRowsRaw: Int) {
        val targetCols = newColsRaw.coerceIn(MIN_COLS, MAX_COLS)
        val targetRows = newRowsRaw.coerceIn(MIN_ROWS, MAX_ROWS)
        var changed = false
        synchronized(lock) {
            if (targetCols == cols && targetRows == rows) return
            changed = true
            resizeLocked(targetCols, targetRows)
            revisionCounter.incrementAndGet()
        }
        if (changed) {
            onResizeCallback(targetCols, targetRows)
            changeListener?.invoke()
        }
    }

    fun clearScreenAndScrollback() {
        synchronized(lock) {
            scrollback.clear()
            for (r in 0 until rows) {
                screen[r].clearAll()
            }
            cursorRow = 0
            cursorCol = 0
            wrapNext = false
            revisionCounter.incrementAndGet()
        }
        changeListener?.invoke()
    }

    /**
     * Copies visible lines plus optional overscan around [scrollOffsetLines] (lines above bottom)
     * into reusable [out] frame under a microsecond-scale lock.
     */
    fun copyViewportInto(
        out: TerminalViewportFrame,
        scrollOffsetLines: Int,
        displayRows: Int = 0,
    ) {
        synchronized(lock) {
            val sbCount = if (isAltScreen) 0 else scrollback.size
            val total = sbCount + rows
            val clampedScroll = scrollOffsetLines.coerceIn(0, sbCount)
            val topAbsRow = (sbCount - clampedScroll).coerceIn(0, maxOf(0, total - 1))
            val spanRows = maxOf(rows, displayRows)
            // Include 1 extra row above and 1 extra row below for silky sub-pixel scrolling
            val firstAbs = (topAbsRow - 1).coerceAtLeast(0)
            val lastAbs = (topAbsRow + spanRows).coerceAtMost(total - 1)
            val count = (lastAbs - firstAbs + 1).coerceAtLeast(0)

            out.ensureCapacity(count, cols)
            out.cols = cols
            out.rows = rows
            out.scrollbackCount = sbCount
            out.totalLines = total
            out.firstAbsRow = firstAbs
            out.lineCount = count
            out.cursorAbsRow = sbCount + cursorRow
            out.cursorCol = cursorCol
            out.cursorVisible = cursorVisible
            out.isAlternateScreen = isAltScreen
            out.revision = revisionCounter.get()

            for (i in 0 until count) {
                val absRow = firstAbs + i
                val src = if (absRow < sbCount) {
                    scrollback[absRow]
                } else {
                    screen[(absRow - sbCount).coerceIn(0, rows - 1)]
                }
                out.lines[i].copyFrom(src)
            }
        }
    }

    fun getScrollbackCount(): Int = synchronized(lock) {
        if (isAltScreen) 0 else scrollback.size
    }

    /**
     * Extracts plain text across absolute row coordinates `[startAbsRow..endAbsRow]` (inclusive).
     */
    fun extractSelectedText(
        startAbsRow: Int,
        startCol: Int,
        endAbsRow: Int,
        endCol: Int,
    ): String = synchronized(lock) {
        val sbCount = if (isAltScreen) 0 else scrollback.size
        val total = sbCount + rows
        if (total <= 0) return ""

        var r1 = startAbsRow.coerceIn(0, total - 1)
        var c1 = startCol.coerceIn(0, cols - 1)
        var r2 = endAbsRow.coerceIn(0, total - 1)
        var c2 = endCol.coerceIn(0, cols - 1)
        if (r1 > r2 || (r1 == r2 && c1 > c2)) {
            val tr = r1; r1 = r2; r2 = tr
            val tc = c1; c1 = c2; c2 = tc
        }

        val out = StringBuilder()
        for (absRow in r1..r2) {
            val line = if (absRow < sbCount) scrollback[absRow] else screen[absRow - sbCount]
            val fromCol = if (absRow == r1) c1 else 0
            val toCol = if (absRow == r2) minOf(c2, line.cols - 1) else line.cols - 1
            val rowText = StringBuilder()
            for (c in fromCol..toCol) {
                if (c >= line.cols || line.widths[c].toInt() == 0) continue
                val cp = line.codepoints[c]
                if (cp in 0x20..0xFFFF && !Character.isSurrogate(cp.toChar())) {
                    rowText.append(cp.toChar())
                } else if (cp > 0xFFFF) {
                    rowText.append(Character.toChars(cp))
                } else {
                    rowText.append(' ')
                }
            }
            if (absRow == r2 || !line.softWrapped) {
                out.append(rowText.toString().trimEnd(' '))
                if (absRow < r2) out.append('\n')
            } else {
                out.append(rowText)
            }
        }
        out.toString()
    }

    /**
     * Returns visible screen plain lines for testing and diagnostics.
     */
    fun dumpVisibleScreenText(): String = synchronized(lock) {
        buildString {
            for (r in 0 until rows) {
                append(screen[r].toPlainStringTrimmed())
                if (r < rows - 1) append('\n')
            }
        }
    }

    // -------------------------------------------------------------------------
    // Resize
    // -------------------------------------------------------------------------

    private fun resizeLocked(newCols: Int, newRows: Int) {
        val oldRows = rows
        // 1. Adjust column widths of active screen (keep scrollback widths lazy or match on copy)
        if (newCols != cols) {
            for (line in screen) {
                line.ensureWidth(newCols)
            }
            savedPrimaryScreen?.forEach { it.ensureWidth(newCols) }
        }

        // 2. Adjust row count while preserving bottom content / scrollback on primary screen
        if (newRows != oldRows) {
            if (isAltScreen) {
                val next = Array(newRows) { r ->
                    if (r < oldRows) screen[r] else TerminalLineBuffer(newCols)
                }
                screen = next
                cursorRow = cursorRow.coerceIn(0, newRows - 1)
            } else if (newRows < oldRows) {
                // Shrink vertically: push top lines above cursor into scrollback so live prompt stays visible
                val excess = oldRows - newRows
                val maxPushable = cursorRow.coerceAtMost(excess)
                for (i in 0 until maxPushable) {
                    pushScrollbackLocked(screen[i])
                }
                val next = Array(newRows) { r ->
                    screen[maxPushable + r]
                }
                screen = next
                cursorRow = (cursorRow - maxPushable).coerceIn(0, newRows - 1)
            } else {
                // Grow vertically: pull lines back from scrollback into the top of the screen
                val grow = newRows - oldRows
                val pullCount = minOf(grow, scrollback.size)
                val next = Array(newRows) { TerminalLineBuffer(newCols) }
                for (i in pullCount - 1 downTo 0) {
                    val pulled = scrollback.removeLast()
                    pulled.ensureWidth(newCols)
                    next[i] = pulled
                }
                for (r in 0 until oldRows) {
                    next[pullCount + r] = screen[r]
                }
                screen = next
                cursorRow = (cursorRow + pullCount).coerceIn(0, newRows - 1)
            }
        }

        cols = newCols
        rows = newRows
        scrollTop = 0
        scrollBottom = newRows - 1
        cursorCol = cursorCol.coerceIn(0, newCols - 1)
        wrapNext = false
    }

    // -------------------------------------------------------------------------
    // Byte / UTF-8 / VT Parser
    // -------------------------------------------------------------------------

    private fun processByteLocked(b: Int) {
        // Immediate escape / cancel handling from most states
        if (b == 0x18 || b == 0x1A) { // CAN / SUB
            state = STATE_GROUND
            utf8Need = 0
            return
        }

        when (state) {
            STATE_GROUND -> processGroundByteLocked(b)
            STATE_ESC -> processEscByteLocked(b)
            STATE_ESC_INTERMEDIATE -> processEscIntermediateLocked(b)
            STATE_CSI_ENTRY, STATE_CSI_PARAM -> processCsiByteLocked(b)
            STATE_OSC_STRING -> processOscByteLocked(b)
            STATE_OSC_ESC -> {
                if (b == '\\'.code) {
                    state = STATE_GROUND
                } else {
                    state = STATE_GROUND
                    processByteLocked(b)
                }
            }
            STATE_DCS_STRING -> {
                if (b == 0x1B) state = STATE_DCS_ESC
            }
            STATE_DCS_ESC -> {
                if (b == '\\'.code) {
                    state = STATE_GROUND
                } else if (b != 0x1B) {
                    state = STATE_DCS_STRING
                }
            }
        }
    }

    private fun processGroundByteLocked(b: Int) {
        // Handle ongoing UTF-8 multibyte sequence
        if (utf8Need > 0) {
            if ((b and 0xC0) == 0x80) {
                utf8Cp = (utf8Cp shl 6) or (b and 0x3F)
                utf8Need--
                if (utf8Need == 0) {
                    val cp = if (utf8Cp < utf8Min || utf8Cp > 0x10FFFF || utf8Cp in 0xD800..0xDFFF) {
                        0xFFFD
                    } else {
                        utf8Cp
                    }
                    emitCodePointLocked(cp)
                }
                return
            } else {
                // Invalid continuation: emit replacement and fall through to process current byte
                utf8Need = 0
                emitCodePointLocked(0xFFFD)
            }
        }

        when {
            b < 0x20 -> processC0Locked(b)
            b == 0x7F -> { /* DEL ignored in ground state */ }
            b < 0x80 -> emitCodePointLocked(b)
            (b and 0xE0) == 0xC0 -> {
                utf8Cp = b and 0x1F
                utf8Need = 1
                utf8Min = 0x80
            }
            (b and 0xF0) == 0xE0 -> {
                utf8Cp = b and 0x0F
                utf8Need = 2
                utf8Min = 0x800
            }
            (b and 0xF8) == 0xF0 -> {
                utf8Cp = b and 0x07
                utf8Need = 3
                utf8Min = 0x10000
            }
            else -> emitCodePointLocked(0xFFFD)
        }
    }

    private fun processC0Locked(b: Int) {
        when (b) {
            0x07 -> { /* BEL */ }
            0x08 -> { // BS
                wrapNext = false
                if (cursorCol > 0) cursorCol--
            }
            0x09 -> { // HT
                wrapNext = false
                val nextTab = ((cursorCol / 8) + 1) * 8
                cursorCol = nextTab.coerceAtMost(cols - 1)
            }
            0x0A, 0x0B, 0x0C -> { // LF / VT / FF
                lineFeedLocked()
            }
            0x0D -> { // CR
                wrapNext = false
                cursorCol = 0
            }
            0x0E -> useG1 = true
            0x0F -> useG1 = false
            0x1B -> { // ESC
                state = STATE_ESC
                escIntermediate = '\u0000'
            }
        }
    }

    private fun processEscByteLocked(b: Int) {
        when (b) {
            '['.code -> {
                state = STATE_CSI_ENTRY
                csiPrefix = '\u0000'
                csiIntermediate = '\u0000'
                csiParamCount = 0
                csiCurrentValue = 0
                csiHasDigits = false
                Arrays.fill(csiParams, 0)
                Arrays.fill(csiParamPresent, false)
            }
            ']'.code -> {
                state = STATE_OSC_STRING
            }
            'P'.code, '^'.code, '_'.code -> {
                state = STATE_DCS_STRING
            }
            '('.code, ')'.code, '*'.code, '+'.code, '#'.code -> {
                escIntermediate = b.toChar()
                state = STATE_ESC_INTERMEDIATE
            }
            '7'.code -> { // DECSC
                saveCursorLocked()
                state = STATE_GROUND
            }
            '8'.code -> { // DECRC
                restoreCursorLocked()
                state = STATE_GROUND
            }
            'D'.code -> { // IND
                lineFeedLocked()
                state = STATE_GROUND
            }
            'E'.code -> { // NEL
                wrapNext = false
                cursorCol = 0
                lineFeedLocked()
                state = STATE_GROUND
            }
            'M'.code -> { // RI (Reverse Index)
                reverseIndexLocked()
                state = STATE_GROUND
            }
            'c'.code -> { // RIS (Full Reset)
                fullResetLocked()
                state = STATE_GROUND
            }
            '='.code, '>'.code -> { // DECKPAM / DECKPNM
                state = STATE_GROUND
            }
            else -> {
                state = STATE_GROUND
            }
        }
    }

    private fun processEscIntermediateLocked(b: Int) {
        when (escIntermediate) {
            '(' -> g0LineDrawing = (b == '0'.code)
            ')' -> g1LineDrawing = (b == '0'.code)
        }
        state = STATE_GROUND
    }

    private fun processOscByteLocked(b: Int) {
        when (b) {
            0x07 -> state = STATE_GROUND
            0x1B -> state = STATE_OSC_ESC
        }
    }

    private fun processCsiByteLocked(b: Int) {
        // C0 controls can be embedded inside CSI sequences
        if (b < 0x20) {
            if (b == 0x1B) {
                state = STATE_ESC
                escIntermediate = '\u0000'
            } else {
                processC0Locked(b)
            }
            return
        }

        when {
            b in '0'.code..'9'.code -> {
                state = STATE_CSI_PARAM
                csiCurrentValue = (csiCurrentValue * 10 + (b - '0'.code)).coerceAtMost(99999)
                csiHasDigits = true
            }
            b == ';'.code || b == ':'.code -> {
                state = STATE_CSI_PARAM
                if (csiParamCount < MAX_CSI_PARAMS) {
                    csiParams[csiParamCount] = csiCurrentValue
                    csiParamPresent[csiParamCount] = csiHasDigits
                    csiParamCount++
                }
                csiCurrentValue = 0
                csiHasDigits = false
            }
            b in 0x3C..0x3F -> { // '<' '=' '>' '?'
                if (state == STATE_CSI_ENTRY && csiPrefix == '\u0000') {
                    csiPrefix = b.toChar()
                    state = STATE_CSI_PARAM
                }
            }
            b in 0x20..0x2F -> { // intermediate bytes like space, !, ", $
                csiIntermediate = b.toChar()
            }
            b in 0x40..0x7E -> { // final byte
                if ((csiHasDigits || csiParamCount > 0) && csiParamCount < MAX_CSI_PARAMS) {
                    csiParams[csiParamCount] = csiCurrentValue
                    csiParamPresent[csiParamCount] = csiHasDigits
                    csiParamCount++
                }
                dispatchCsiLocked(b.toChar())
                state = STATE_GROUND
            }
            else -> {
                state = STATE_GROUND
            }
        }
    }

    private fun csiParam(index: Int, defaultVal: Int): Int {
        if (index >= csiParamCount || !csiParamPresent[index]) return defaultVal
        val v = csiParams[index]
        return if (v == 0 && defaultVal > 0) defaultVal else v
    }

    private fun csiParamAllowZero(index: Int, defaultVal: Int = 0): Int {
        if (index >= csiParamCount || !csiParamPresent[index]) return defaultVal
        return csiParams[index]
    }

    private fun dispatchCsiLocked(finalChar: Char) {
        if (csiPrefix == '?') {
            dispatchDecPrivateModeLocked(finalChar)
            return
        }
        if (csiPrefix != '\u0000' && csiPrefix != '>') {
            return
        }
        if (csiPrefix == '>') {
            if (finalChar == 'c') {
                onSendResponse("\u001B[>0;276;0c".toByteArray(StandardCharsets.US_ASCII))
            }
            return
        }

        when (finalChar) {
            'A' -> { // CUU
                wrapNext = false
                cursorRow = (cursorRow - csiParam(0, 1)).coerceAtLeast(scrollTop)
            }
            'B' -> { // CUD
                wrapNext = false
                cursorRow = (cursorRow + csiParam(0, 1)).coerceAtMost(scrollBottom)
            }
            'C' -> { // CUF
                wrapNext = false
                cursorCol = (cursorCol + csiParam(0, 1)).coerceAtMost(cols - 1)
            }
            'D' -> { // CUB
                wrapNext = false
                cursorCol = (cursorCol - csiParam(0, 1)).coerceAtLeast(0)
            }
            'E' -> { // CNL
                wrapNext = false
                cursorRow = (cursorRow + csiParam(0, 1)).coerceAtMost(scrollBottom)
                cursorCol = 0
            }
            'F' -> { // CPL
                wrapNext = false
                cursorRow = (cursorRow - csiParam(0, 1)).coerceAtLeast(scrollTop)
                cursorCol = 0
            }
            'G', '`' -> { // CHA
                wrapNext = false
                cursorCol = (csiParam(0, 1) - 1).coerceIn(0, cols - 1)
            }
            'H', 'f' -> { // CUP / HVP
                wrapNext = false
                cursorRow = (csiParam(0, 1) - 1).coerceIn(0, rows - 1)
                cursorCol = (csiParam(1, 1) - 1).coerceIn(0, cols - 1)
            }
            'd' -> { // VPA
                wrapNext = false
                cursorRow = (csiParam(0, 1) - 1).coerceIn(0, rows - 1)
            }
            'J' -> { // ED (Erase in Display)
                val mode = csiParamAllowZero(0, 0)
                when (mode) {
                    0 -> { // cursor to end of screen
                        screen[cursorRow].clearRange(cursorCol, cols, TerminalLineBuffer.COLOR_DEFAULT, curBg)
                        for (r in (cursorRow + 1) until rows) {
                            screen[r].clearAll(TerminalLineBuffer.COLOR_DEFAULT, curBg)
                        }
                    }
                    1 -> { // start of screen to cursor
                        for (r in 0 until cursorRow) {
                            screen[r].clearAll(TerminalLineBuffer.COLOR_DEFAULT, curBg)
                        }
                        screen[cursorRow].clearRange(0, cursorCol + 1, TerminalLineBuffer.COLOR_DEFAULT, curBg)
                    }
                    2 -> { // entire screen
                        for (r in 0 until rows) {
                            screen[r].clearAll(TerminalLineBuffer.COLOR_DEFAULT, curBg)
                        }
                    }
                    3 -> { // erase scrollback
                        scrollback.clear()
                    }
                }
            }
            'K' -> { // EL (Erase in Line)
                val mode = csiParamAllowZero(0, 0)
                val line = screen[cursorRow]
                when (mode) {
                    0 -> line.clearRange(cursorCol, cols, TerminalLineBuffer.COLOR_DEFAULT, curBg)
                    1 -> line.clearRange(0, cursorCol + 1, TerminalLineBuffer.COLOR_DEFAULT, curBg)
                    2 -> line.clearAll(TerminalLineBuffer.COLOR_DEFAULT, curBg)
                }
            }
            'X' -> { // ECH (Erase Characters)
                val n = csiParam(0, 1)
                screen[cursorRow].clearRange(cursorCol, (cursorCol + n).coerceAtMost(cols), TerminalLineBuffer.COLOR_DEFAULT, curBg)
            }
            '@' -> { // ICH (Insert Characters)
                val n = csiParam(0, 1).coerceAtMost(cols - cursorCol)
                val line = screen[cursorRow]
                val moveCount = cols - cursorCol - n
                if (moveCount > 0) {
                    System.arraycopy(line.codepoints, cursorCol, line.codepoints, cursorCol + n, moveCount)
                    System.arraycopy(line.fgColors, cursorCol, line.fgColors, cursorCol + n, moveCount)
                    System.arraycopy(line.bgColors, cursorCol, line.bgColors, cursorCol + n, moveCount)
                    System.arraycopy(line.styles, cursorCol, line.styles, cursorCol + n, moveCount)
                    System.arraycopy(line.widths, cursorCol, line.widths, cursorCol + n, moveCount)
                }
                line.clearRange(cursorCol, cursorCol + n, TerminalLineBuffer.COLOR_DEFAULT, curBg)
            }
            'P' -> { // DCH (Delete Characters)
                val n = csiParam(0, 1).coerceAtMost(cols - cursorCol)
                val line = screen[cursorRow]
                val moveCount = cols - cursorCol - n
                if (moveCount > 0) {
                    System.arraycopy(line.codepoints, cursorCol + n, line.codepoints, cursorCol, moveCount)
                    System.arraycopy(line.fgColors, cursorCol + n, line.fgColors, cursorCol, moveCount)
                    System.arraycopy(line.bgColors, cursorCol + n, line.bgColors, cursorCol, moveCount)
                    System.arraycopy(line.styles, cursorCol + n, line.styles, cursorCol, moveCount)
                    System.arraycopy(line.widths, cursorCol + n, line.widths, cursorCol, moveCount)
                }
                line.clearRange(cols - n, cols, TerminalLineBuffer.COLOR_DEFAULT, curBg)
            }
            'L' -> { // IL (Insert Lines)
                if (cursorRow in scrollTop..scrollBottom) {
                    scrollDownRegionLocked(cursorRow, scrollBottom, csiParam(0, 1))
                }
            }
            'M' -> { // DL (Delete Lines)
                if (cursorRow in scrollTop..scrollBottom) {
                    scrollUpRegionLocked(cursorRow, scrollBottom, csiParam(0, 1), pushToScrollback = false)
                }
            }
            'S' -> { // SU (Scroll Up)
                scrollUpRegionLocked(scrollTop, scrollBottom, csiParam(0, 1), pushToScrollback = (scrollTop == 0 && scrollBottom == rows - 1))
            }
            'T' -> { // SD (Scroll Down)
                scrollDownRegionLocked(scrollTop, scrollBottom, csiParam(0, 1))
            }
            'r' -> { // DECSTBM (Set Scrolling Region)
                val top = (csiParam(0, 1) - 1).coerceIn(0, rows - 1)
                val bottom = (csiParam(1, rows) - 1).coerceIn(0, rows - 1)
                if (top < bottom) {
                    scrollTop = top
                    scrollBottom = bottom
                } else {
                    scrollTop = 0
                    scrollBottom = rows - 1
                }
                cursorRow = 0
                cursorCol = 0
                wrapNext = false
            }
            'm' -> { // SGR
                applySgrLocked()
            }
            's' -> { // SCOSC
                saveCursorLocked()
            }
            'u' -> { // SCORC
                restoreCursorLocked()
            }
            'n' -> { // DSR
                when (csiParamAllowZero(0, 0)) {
                    5 -> onSendResponse("\u001B[0n".toByteArray(StandardCharsets.US_ASCII))
                    6 -> {
                        val reply = "\u001B[${cursorRow + 1};${cursorCol + 1}R"
                        onSendResponse(reply.toByteArray(StandardCharsets.US_ASCII))
                    }
                }
            }
            'c' -> { // DA1
                if (csiParamAllowZero(0, 0) == 0) {
                    onSendResponse("\u001B[?1;2c".toByteArray(StandardCharsets.US_ASCII))
                }
            }
        }
    }

    private fun dispatchDecPrivateModeLocked(finalChar: Char) {
        val enable = when (finalChar) {
            'h' -> true
            'l' -> false
            else -> return
        }
        val count = maxOf(1, csiParamCount)
        for (i in 0 until count) {
            when (csiParamAllowZero(i, 0)) {
                1 -> applicationCursorKeys = enable
                7 -> autoWrap = enable
                25 -> cursorVisible = enable
                47, 1047 -> setAlternateScreenLocked(enable, saveCursor = false)
                1049 -> setAlternateScreenLocked(enable, saveCursor = true)
                2004 -> bracketedPasteMode = enable
            }
        }
    }

    private fun setAlternateScreenLocked(enable: Boolean, saveCursor: Boolean) {
        if (enable == isAltScreen) return
        if (enable) {
            if (saveCursor) saveCursorLocked()
            savedPrimaryScreen = screen
            savedPrimaryCursorRow = cursorRow
            savedPrimaryCursorCol = cursorCol
            savedPrimaryWrapNext = wrapNext
            screen = Array(rows) { TerminalLineBuffer(cols) }
            isAltScreen = true
            cursorRow = 0
            cursorCol = 0
            wrapNext = false
            scrollTop = 0
            scrollBottom = rows - 1
        } else {
            val primary = savedPrimaryScreen
            if (primary != null) {
                if (primary.size == rows) {
                    for (line in primary) line.ensureWidth(cols)
                    screen = primary
                } else {
                    screen = Array(rows) { r ->
                        if (r < primary.size) primary[r].also { it.ensureWidth(cols) } else TerminalLineBuffer(cols)
                    }
                }
            } else {
                screen = Array(rows) { TerminalLineBuffer(cols) }
            }
            savedPrimaryScreen = null
            isAltScreen = false
            scrollTop = 0
            scrollBottom = rows - 1
            if (saveCursor) {
                restoreCursorLocked()
            } else {
                cursorRow = savedPrimaryCursorRow.coerceIn(0, rows - 1)
                cursorCol = savedPrimaryCursorCol.coerceIn(0, cols - 1)
                wrapNext = savedPrimaryWrapNext
            }
        }
    }

    private fun applySgrLocked() {
        if (csiParamCount == 0) {
            resetSgrLocked()
            return
        }
        var i = 0
        while (i < csiParamCount) {
            val p = csiParamAllowZero(i, 0)
            when (p) {
                0 -> resetSgrLocked()
                1 -> {
                    curStyle = (curStyle.toInt() or TerminalLineBuffer.STYLE_BOLD.toInt()).toByte()
                    if (curFgAnsiIndex in 0..7) {
                        curFg = TerminalColorPalette.ANSI_256[curFgAnsiIndex + 8]
                    }
                }
                2 -> curStyle = (curStyle.toInt() or TerminalLineBuffer.STYLE_DIM.toInt()).toByte()
                3 -> curStyle = (curStyle.toInt() or TerminalLineBuffer.STYLE_ITALIC.toInt()).toByte()
                4 -> curStyle = (curStyle.toInt() or TerminalLineBuffer.STYLE_UNDERLINE.toInt()).toByte()
                7 -> curStyle = (curStyle.toInt() or TerminalLineBuffer.STYLE_REVERSE.toInt()).toByte()
                8 -> curStyle = (curStyle.toInt() or TerminalLineBuffer.STYLE_HIDDEN.toInt()).toByte()
                9 -> curStyle = (curStyle.toInt() or TerminalLineBuffer.STYLE_STRIKE.toInt()).toByte()
                21, 22 -> {
                    curStyle = (curStyle.toInt() and
                        (TerminalLineBuffer.STYLE_BOLD.toInt() or TerminalLineBuffer.STYLE_DIM.toInt()).inv()).toByte()
                    if (curFgAnsiIndex in 0..7) {
                        curFg = TerminalColorPalette.ANSI_256[curFgAnsiIndex]
                    }
                }
                23 -> curStyle = (curStyle.toInt() and TerminalLineBuffer.STYLE_ITALIC.toInt().inv()).toByte()
                24 -> curStyle = (curStyle.toInt() and TerminalLineBuffer.STYLE_UNDERLINE.toInt().inv()).toByte()
                27 -> curStyle = (curStyle.toInt() and TerminalLineBuffer.STYLE_REVERSE.toInt().inv()).toByte()
                28 -> curStyle = (curStyle.toInt() and TerminalLineBuffer.STYLE_HIDDEN.toInt().inv()).toByte()
                29 -> curStyle = (curStyle.toInt() and TerminalLineBuffer.STYLE_STRIKE.toInt().inv()).toByte()
                in 30..37 -> {
                    val idx = p - 30
                    curFgAnsiIndex = idx
                    val bold = (curStyle.toInt() and TerminalLineBuffer.STYLE_BOLD.toInt()) != 0
                    curFg = TerminalColorPalette.ANSI_256[if (bold) idx + 8 else idx]
                }
                38 -> {
                    val consumed = parseExtendedColorLocked(i + 1) { argb ->
                        curFg = argb
                        curFgAnsiIndex = -1
                    }
                    i += consumed
                }
                39 -> {
                    curFg = TerminalLineBuffer.COLOR_DEFAULT
                    curFgAnsiIndex = -1
                }
                in 40..47 -> {
                    curBg = TerminalColorPalette.ANSI_256[p - 40]
                }
                48 -> {
                    val consumed = parseExtendedColorLocked(i + 1) { argb ->
                        curBg = argb
                    }
                    i += consumed
                }
                49 -> {
                    curBg = TerminalLineBuffer.COLOR_DEFAULT
                }
                in 90..97 -> {
                    curFgAnsiIndex = -1
                    curFg = TerminalColorPalette.ANSI_256[p - 90 + 8]
                }
                in 100..107 -> {
                    curBg = TerminalColorPalette.ANSI_256[p - 100 + 8]
                }
            }
            i++
        }
    }

    private inline fun parseExtendedColorLocked(startIdx: Int, onColor: (Int) -> Unit): Int {
        if (startIdx >= csiParamCount) return 0
        return when (csiParamAllowZero(startIdx, 0)) {
            5 -> { // 256-color: 38;5;n
                if (startIdx + 1 < csiParamCount) {
                    val n = csiParamAllowZero(startIdx + 1, 0).coerceIn(0, 255)
                    onColor(TerminalColorPalette.ANSI_256[n])
                    2
                } else {
                    1
                }
            }
            2 -> { // TrueColor: 38;2;r;g;b  (or ISO 38:2::r:g:b where 2nd param is blank colorspace)
                val hasColorSpaceSlot = (startIdx + 4 < csiParamCount) && !csiParamPresent[startIdx + 1]
                val rIdx = if (hasColorSpaceSlot) startIdx + 2 else startIdx + 1
                if (rIdx + 2 < csiParamCount) {
                    val r = csiParamAllowZero(rIdx, 0).coerceIn(0, 255)
                    val g = csiParamAllowZero(rIdx + 1, 0).coerceIn(0, 255)
                    val b = csiParamAllowZero(rIdx + 2, 0).coerceIn(0, 255)
                    onColor((0xFF shl 24) or (r shl 16) or (g shl 8) or b)
                    if (hasColorSpaceSlot) 5 else 4
                } else {
                    1
                }
            }
            else -> 0
        }
    }

    private fun resetSgrLocked() {
        curFg = TerminalLineBuffer.COLOR_DEFAULT
        curBg = TerminalLineBuffer.COLOR_DEFAULT
        curFgAnsiIndex = -1
        curStyle = 0
    }

    private fun saveCursorLocked() {
        savedCursorRow = cursorRow
        savedCursorCol = cursorCol
        savedWrapNext = wrapNext
        savedFg = curFg
        savedBg = curBg
        savedFgAnsiIndex = curFgAnsiIndex
        savedStyle = curStyle
    }

    private fun restoreCursorLocked() {
        cursorRow = savedCursorRow.coerceIn(0, rows - 1)
        cursorCol = savedCursorCol.coerceIn(0, cols - 1)
        wrapNext = savedWrapNext
        curFg = savedFg
        curBg = savedBg
        curFgAnsiIndex = savedFgAnsiIndex
        curStyle = savedStyle
    }

    private fun fullResetLocked() {
        isAltScreen = false
        savedPrimaryScreen = null
        scrollback.clear()
        for (r in 0 until rows) screen[r].clearAll()
        cursorRow = 0
        cursorCol = 0
        wrapNext = false
        cursorVisible = true
        autoWrap = true
        applicationCursorKeys = false
        bracketedPasteMode = false
        scrollTop = 0
        scrollBottom = rows - 1
        g0LineDrawing = false
        g1LineDrawing = false
        useG1 = false
        resetSgrLocked()
    }

    // -------------------------------------------------------------------------
    // Character Emission & Scrolling
    // -------------------------------------------------------------------------

    private fun emitCodePointLocked(rawCp: Int) {
        val cp = if ((if (useG1) g1LineDrawing else g0LineDrawing) && rawCp in 0x5F..0x7E) {
            mapDecSpecialGraphics(rawCp)
        } else {
            rawCp
        }

        val w = charDisplayWidth(cp)
        if (w == 0) {
            // Combining / zero-width marks are ignored gracefully to preserve grid alignment
            return
        }

        if (wrapNext) {
            if (autoWrap) {
                screen[cursorRow].softWrapped = true
                cursorCol = 0
                lineFeedLocked()
            } else {
                cursorCol = cols - 1
            }
            wrapNext = false
        }

        // If a wide (2-cell) character won't fit in the last column, wrap early
        if (w == 2 && cursorCol == cols - 1) {
            if (autoWrap) {
                clearWidePartnerLocked(screen[cursorRow], cursorCol)
                screen[cursorRow].clearRange(cursorCol, cols, TerminalLineBuffer.COLOR_DEFAULT, curBg)
                screen[cursorRow].softWrapped = true
                cursorCol = 0
                lineFeedLocked()
            } else {
                return
            }
        }

        val line = screen[cursorRow]
        val c = cursorCol
        clearWidePartnerLocked(line, c)
        line.codepoints[c] = cp
        line.fgColors[c] = curFg
        line.bgColors[c] = curBg
        line.styles[c] = curStyle
        line.widths[c] = w.toByte()

        if (w == 2 && c + 1 < cols) {
            clearWidePartnerLocked(line, c + 1)
            line.codepoints[c + 1] = TerminalLineBuffer.SPACE_CP
            line.fgColors[c + 1] = curFg
            line.bgColors[c + 1] = curBg
            line.styles[c + 1] = curStyle
            line.widths[c + 1] = 0
        }

        val nextCol = c + w
        if (nextCol >= cols) {
            cursorCol = cols - 1
            wrapNext = true
        } else {
            cursorCol = nextCol
        }
    }

    private fun clearWidePartnerLocked(line: TerminalLineBuffer, col: Int) {
        if (col !in 0 until line.cols) return
        when (line.widths[col].toInt()) {
            2 -> if (col + 1 < line.cols && line.widths[col + 1].toInt() == 0) {
                line.codepoints[col + 1] = TerminalLineBuffer.SPACE_CP
                line.widths[col + 1] = 1
            }
            0 -> if (col - 1 >= 0 && line.widths[col - 1].toInt() == 2) {
                line.codepoints[col - 1] = TerminalLineBuffer.SPACE_CP
                line.widths[col - 1] = 1
            }
        }
    }

    private fun lineFeedLocked() {
        wrapNext = false
        if (cursorRow == scrollBottom) {
            scrollUpRegionLocked(
                top = scrollTop,
                bottom = scrollBottom,
                count = 1,
                pushToScrollback = (!isAltScreen && scrollTop == 0 && scrollBottom == rows - 1),
            )
        } else if (cursorRow < rows - 1) {
            cursorRow++
        }
    }

    private fun reverseIndexLocked() {
        wrapNext = false
        if (cursorRow == scrollTop) {
            scrollDownRegionLocked(scrollTop, scrollBottom, 1)
        } else if (cursorRow > 0) {
            cursorRow--
        }
    }

    private fun scrollUpRegionLocked(top: Int, bottom: Int, count: Int, pushToScrollback: Boolean) {
        val regionHeight = bottom - top + 1
        if (regionHeight <= 0) return
        val n = count.coerceIn(1, regionHeight)

        if (pushToScrollback && !isAltScreen) {
            for (i in 0 until n) {
                pushScrollbackLocked(screen[top + i].duplicate())
            }
        }

        val recycled = Array(n) { i -> screen[top + i] }
        for (r in top..(bottom - n)) {
            screen[r] = screen[r + n]
        }
        for (i in 0 until n) {
            val fresh = recycled[i]
            fresh.clearAll(TerminalLineBuffer.COLOR_DEFAULT, curBg)
            screen[bottom - n + 1 + i] = fresh
        }
    }

    private fun scrollDownRegionLocked(top: Int, bottom: Int, count: Int) {
        val regionHeight = bottom - top + 1
        if (regionHeight <= 0) return
        val n = count.coerceIn(1, regionHeight)

        val recycled = Array(n) { i -> screen[bottom - n + 1 + i] }
        for (r in bottom downTo (top + n)) {
            screen[r] = screen[r - n]
        }
        for (i in 0 until n) {
            val fresh = recycled[i]
            fresh.clearAll(TerminalLineBuffer.COLOR_DEFAULT, curBg)
            screen[top + i] = fresh
        }
    }

    private fun pushScrollbackLocked(line: TerminalLineBuffer) {
        if (maxScrollback <= 0) return
        if (scrollback.size >= maxScrollback) {
            scrollback.removeFirst()
        }
        scrollback.addLast(line)
    }

    companion object {
        const val MIN_COLS = 16
        const val MAX_COLS = 400
        const val MIN_ROWS = 4
        const val MAX_ROWS = 200
        const val MAX_SCROLLBACK_LINES = 3000

        private const val MAX_CSI_PARAMS = 16

        private const val STATE_GROUND = 0
        private const val STATE_ESC = 1
        private const val STATE_ESC_INTERMEDIATE = 2
        private const val STATE_CSI_ENTRY = 3
        private const val STATE_CSI_PARAM = 4
        private const val STATE_OSC_STRING = 5
        private const val STATE_OSC_ESC = 6
        private const val STATE_DCS_STRING = 7
        private const val STATE_DCS_ESC = 8

        private fun mapDecSpecialGraphics(cp: Int): Int = when (cp) {
            0x5F -> ' '.code
            0x60 -> 0x25C6 // ◆
            0x61 -> 0x2592 // ▒
            0x6A -> 0x2518 // ┘
            0x6B -> 0x2510 // ┐
            0x6C -> 0x250C // ┌
            0x6D -> 0x2514 // └
            0x6E -> 0x253C // ┼
            0x71 -> 0x2500 // ─
            0x74 -> 0x251C // ├
            0x75 -> 0x2524 // ┤
            0x76 -> 0x2534 // ┴
            0x77 -> 0x252C // ┬
            0x78 -> 0x2502 // │
            0x79 -> 0x2264 // ≤
            0x7A -> 0x2265 // ≥
            0x7B -> 0x03C0 // π
            0x7C -> 0x2260 // ≠
            0x7D -> 0x00A3 // £
            0x7E -> 0x00B7 // ·
            else -> cp
        }

        fun charDisplayWidth(cp: Int): Int {
            // Fast path for printable ASCII
            if (cp in 0x20..0x7E) return 1
            // Zero-width combining marks & format controls
            if (cp in 0x0300..0x036F ||
                cp in 0x1AB0..0x1AFF ||
                cp in 0x1DC0..0x1DFF ||
                cp in 0x200B..0x200F ||
                cp in 0x20D0..0x20FF ||
                cp in 0xFE00..0xFE0F ||
                cp in 0xFE20..0xFE2F ||
                cp == 0xFEFF
            ) {
                return 0
            }
            // East Asian Wide / Fullwidth & common Emoji ranges
            if (cp >= 0x1100 && (
                    cp <= 0x115F ||
                        cp == 0x2329 || cp == 0x232A ||
                        cp in 0x2E80..0x303E ||
                        cp in 0x3040..0xA4CF ||
                        cp in 0xAC00..0xD7A3 ||
                        cp in 0xF900..0xFAFF ||
                        cp in 0xFE10..0xFE19 ||
                        cp in 0xFE30..0xFE6F ||
                        cp in 0xFF00..0xFF60 ||
                        cp in 0xFFE0..0xFFE6 ||
                        cp in 0x1F300..0x1FAFF ||
                        cp in 0x20000..0x3FFFD
                    )
            ) {
                return 2
            }
            return 1
        }
    }
}
