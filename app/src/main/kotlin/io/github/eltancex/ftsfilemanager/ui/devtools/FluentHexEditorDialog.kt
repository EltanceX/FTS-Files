package io.github.eltancex.ftsfilemanager.ui.devtools

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.os.Build
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextShaper
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.eltancex.ftsfilemanager.devtools.HexChunkCache
import io.github.eltancex.ftsfilemanager.devtools.HexDataInspector
import io.github.eltancex.ftsfilemanager.devtools.HexEditSession
import io.github.eltancex.ftsfilemanager.devtools.HexEndianness
import io.github.eltancex.ftsfilemanager.devtools.HexFileSaver
import io.github.eltancex.ftsfilemanager.devtools.HexInspectedValues
import io.github.eltancex.ftsfilemanager.devtools.HexPatternSearcher
import io.github.eltancex.ftsfilemanager.devtools.HexSearchMatch
import io.github.eltancex.ftsfilemanager.devtools.HexSearchMode
import io.github.eltancex.ftsfilemanager.devtools.HexVirtualScrollMath
import io.github.eltancex.ftsfilemanager.devtools.PagedFileReader
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentVerticalDivider
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.Locale
import java.util.NavigableMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

private const val BYTES_PER_ROW = 16
private const val PAGE_SIZE_4K = 4 * 1024
private const val PAGE_SIZE_8K = 8 * 1024
private const val PAGE_SIZE_64K = 64 * 1024

private val HEX_BYTE_STRINGS: Array<String> = Array(256) { String.format(Locale.US, "%02X", it) }
private val ASCII_CHAR_STRINGS: Array<String> = Array(256) { if (it in 0x20..0x7E) it.toChar().toString() else "·" }
private val HEX_DIGITS: CharArray = charArrayOf(
    '0', '1', '2', '3', '4', '5', '6', '7',
    '8', '9', 'A', 'B', 'C', 'D', 'E', 'F',
)

private const val HEX_LINE_CHARS = 48 // 16 * 2 digits + 15 single spaces + 1 extra mid-group space

private class HexGridMetrics(
    val addressWidthChars: Int,
    val rowHeightDp: Dp,
    val headerHeightDp: Dp,
    val totalWidthPx: Float,
    val totalWidthDp: Dp,
    val paddingHPx: Float,
    val rowHeightPx: Float,
    val headerHeightPx: Float,
    val hexStartPx: Float,
    val hexCellWidthPx: Float,
    val asciiStartPx: Float,
    val asciiCellWidthPx: Float,
    val cellHeightPx: Float,
    val cellTopPx: Float,
    val cellCornerPx: Float,
    val hexCellLeftPx: FloatArray,
    val hexCellTextLeftPx: FloatArray,
    val hexCellCenterPx: FloatArray,
    val asciiCellLeftPx: FloatArray,
    val asciiCellCenterPx: FloatArray,
    val textSizePx: Float,
    val rowBaselineY: Float,
    val headerBaselineY: Float,
    val singleHexCharWidthPx: Float,
    val strokeWidthPx: Float,
    val hexCell0LeftPx: Float,
    val hexCellWidthDp: Dp,
) {
    fun hitTestColumn(xPx: Float): Int {
        for (c in 0 until BYTES_PER_ROW) {
            val left = hexCellLeftPx[c]
            if (xPx >= left && xPx < left + hexCellWidthPx) return c
        }
        if (xPx >= asciiStartPx && xPx < asciiStartPx + asciiCellWidthPx * BYTES_PER_ROW) {
            return ((xPx - asciiStartPx) / asciiCellWidthPx).toInt().coerceIn(0, BYTES_PER_ROW - 1)
        }
        return -1
    }

    companion object {
        fun hexCharPosForCol(col: Int): Int = if (col < 8) col * 3 else col * 3 + 1

        fun create(density: Density, addressWidthChars: Int, textSizeSp: Float): HexGridMetrics {
            val paddingHDp = 12.dp
            val rowHeightDp = 26.dp
            val headerHeightDp = 26.dp

            return with(density) {
                val paddingHPx = paddingHDp.toPx()
                val rowHeightPx = rowHeightDp.toPx()
                val headerHeightPx = headerHeightDp.toPx()
                val cellHeightPx = 22.dp.toPx()
                val cellTopPx = (rowHeightPx - cellHeightPx) * 0.5f
                val cellCornerPx = FluentTokens.CornerSmall.toPx()
                val strokeWidthPx = FluentTokens.StrokeWidth.toPx()
                val textSizePx = textSizeSp * fontScale * this.density

                val measurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = textSizePx
                }
                val fm = measurePaint.fontMetrics
                val textCenterOffset = -(fm.ascent + fm.descent) * 0.5f
                val rowBaselineY = rowHeightPx * 0.5f + textCenterOffset
                val headerBaselineY = headerHeightPx * 0.5f + textCenterOffset
                val charW = measurePaint.measureText("0").coerceAtLeast(6f)
                val hexPadH = (charW * 0.32f).coerceAtLeast(2f)

                val addrWidthPx = charW * addressWidthChars + 14.dp.toPx()
                val hexStartPx = paddingHPx + addrWidthPx
                val hexCellWidthPx = charW * 2f + hexPadH * 2f
                val hexCellLeftPx = FloatArray(BYTES_PER_ROW)
                val hexCellTextLeftPx = FloatArray(BYTES_PER_ROW)
                val hexCellCenterPx = FloatArray(BYTES_PER_ROW)
                for (c in 0 until BYTES_PER_ROW) {
                    val textLeft = hexStartPx + hexCharPosForCol(c) * charW
                    hexCellTextLeftPx[c] = textLeft
                    hexCellLeftPx[c] = textLeft - hexPadH
                    hexCellCenterPx[c] = textLeft + charW
                }

                val asciiStartPx = hexStartPx + (HEX_LINE_CHARS + 2) * charW
                val asciiCellWidthPx = charW
                val asciiCellLeftPx = FloatArray(BYTES_PER_ROW)
                val asciiCellCenterPx = FloatArray(BYTES_PER_ROW)
                for (c in 0 until BYTES_PER_ROW) {
                    val left = asciiStartPx + c * charW
                    asciiCellLeftPx[c] = left
                    asciiCellCenterPx[c] = left + charW * 0.5f
                }

                // Leave space for the right-edge virtual scrollbar thumb so ASCII never overlaps it
                val totalWidthPx = asciiStartPx + BYTES_PER_ROW * charW + paddingHPx + 24.dp.toPx()
                val totalWidthDp = totalWidthPx.toDp()

                HexGridMetrics(
                    addressWidthChars = addressWidthChars,
                    rowHeightDp = rowHeightDp,
                    headerHeightDp = headerHeightDp,
                    totalWidthPx = totalWidthPx,
                    totalWidthDp = totalWidthDp,
                    paddingHPx = paddingHPx,
                    rowHeightPx = rowHeightPx,
                    headerHeightPx = headerHeightPx,
                    hexStartPx = hexStartPx,
                    hexCellWidthPx = hexCellWidthPx,
                    asciiStartPx = asciiStartPx,
                    asciiCellWidthPx = asciiCellWidthPx,
                    cellHeightPx = cellHeightPx,
                    cellTopPx = cellTopPx,
                    cellCornerPx = cellCornerPx,
                    hexCellLeftPx = hexCellLeftPx,
                    hexCellTextLeftPx = hexCellTextLeftPx,
                    hexCellCenterPx = hexCellCenterPx,
                    asciiCellLeftPx = asciiCellLeftPx,
                    asciiCellCenterPx = asciiCellCenterPx,
                    textSizePx = textSizePx,
                    rowBaselineY = rowBaselineY,
                    headerBaselineY = headerBaselineY,
                    singleHexCharWidthPx = charW,
                    strokeWidthPx = strokeWidthPx,
                    hexCell0LeftPx = hexCellLeftPx[0],
                    hexCellWidthDp = hexCellWidthPx.toDp(),
                )
            }
        }
    }
}

private class HexGridPaints(
    textSizePx: Float,
    strokeWidthPx: Float,
    val rowHoverArgb: Int,
    val accentArgb: Int,
    val onAccentArgb: Int,
    val accentSubtleArgb: Int,
    val strokeFocusArgb: Int,
    val dangerBgArgb: Int,
    val dangerFgArgb: Int,
    val dangerBorderArgb: Int,
    val textPrimaryArgb: Int,
    val textSecondaryArgb: Int,
    val textDisabledArgb: Int,
) {
    val monoLeftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = textSizePx
        textAlign = Paint.Align.LEFT
    }
    val monoLeftBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textSize = textSizePx
        textAlign = Paint.Align.LEFT
    }
    val monoCenterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = textSizePx
        textAlign = Paint.Align.CENTER
    }
    val monoCenterBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textSize = textSizePx
        textAlign = Paint.Align.CENTER
    }
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
    }
    val underlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (strokeWidthPx * 1.4f).coerceAtLeast(1.5f)
    }
    val addrChars = CharArray(12)
    val hexNormalBuf = CharArray(HEX_LINE_CHARS)
    val hexDimBuf = CharArray(HEX_LINE_CHARS)
    val asciiNormalBuf = CharArray(BYTES_PER_ROW)
    val asciiDimBuf = CharArray(BYTES_PER_ROW)
    val secondaryGlyphBatch = HexGlyphBatch(1024)
    val primaryGlyphBatch = HexGlyphBatch(2048)
    val disabledGlyphBatch = HexGlyphBatch(2048)
    val dotFallbackGlyphBatch = HexGlyphBatch(1024)
}

/**
 * Reusable zero-allocation glyph batch buffer for API 31+ `Canvas.drawGlyphs`.
 */
private class HexGlyphBatch(initialCapacity: Int) {
    var glyphIds: IntArray = IntArray(initialCapacity)
        private set
    var positions: FloatArray = FloatArray(initialCapacity * 2)
        private set
    var count: Int = 0
        private set

    fun reset() {
        count = 0
    }

    fun add(glyphId: Int, x: Float, y: Float) {
        val idx = count
        if (idx >= glyphIds.size) {
            val nextCap = glyphIds.size * 2
            glyphIds = glyphIds.copyOf(nextCap)
            positions = positions.copyOf(nextCap * 2)
        }
        glyphIds[idx] = glyphId
        val posIdx = idx shl 1
        positions[posIdx] = x
        positions[posIdx + 1] = y
        count = idx + 1
    }
}

/**
 * Pre-shaped immutable monospace glyph lookup table (API 31+ via `TextShaper.shapeText`).
 *
 * Unlike `RenderNode` row caches—whose detached child DisplayLists are purged by Android HWUI
 * `RenderThread` when scrolled off-screen—`Canvas.drawGlyphs` draws fresh every frame in 3-4 GPU
 * calls with zero per-frame Minikin/HarfBuzz text shaping and zero lifecycle blanking bugs.
 */
@RequiresApi(Build.VERSION_CODES.S)
private class HexGlyphAtlas private constructor(
    val primaryFont: Font,
    val hexDigitGlyphIds: IntArray,     // 0..15 -> '0'..'F'
    val hexDigitOffsetX: FloatArray,    // 0..15
    val asciiGlyphIds: IntArray,        // 0..94 -> 0x20..0x7E
    val asciiOffsetX: FloatArray,       // 0..94
    val dotFont: Font,
    val dotGlyphId: Int,
    val dotOffsetX: Float,
    val sameFontForDot: Boolean,
) {
    companion object {
        fun tryCreate(textSizePx: Float, charW: Float): HexGlyphAtlas? {
            return runCatching {
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = textSizePx
                }
                var resolvedPrimaryFont: Font? = null
                TextShaper.shapeText("0", 0, 1, TextDirectionHeuristics.LTR, tp) { _, _, glyphs, _ ->
                    if (glyphs.glyphCount() == 1) {
                        resolvedPrimaryFont = glyphs.getFont(0)
                    }
                }
                val primaryFont = resolvedPrimaryFont ?: return null

                val asciiGlyphIds = IntArray(95)
                val asciiOffsetX = FloatArray(95)
                for (code in 0x21..0x7E) {
                    val ch = code.toChar().toString()
                    TextShaper.shapeText(ch, 0, 1, TextDirectionHeuristics.LTR, tp) { _, _, glyphs, _ ->
                        if (glyphs.glyphCount() == 1 && glyphs.getFont(0) == primaryFont) {
                            val gid = glyphs.getGlyphId(0)
                            if (gid != 0) {
                                asciiGlyphIds[code - 0x20] = gid
                                asciiOffsetX[code - 0x20] = glyphs.getGlyphX(0)
                            }
                        }
                    }
                }

                val hexDigitGlyphIds = IntArray(16)
                val hexDigitOffsetX = FloatArray(16)
                for (d in 0 until 16) {
                    val idx = HEX_DIGITS[d].code - 0x20
                    val gid = asciiGlyphIds[idx]
                    if (gid == 0) return null
                    hexDigitGlyphIds[d] = gid
                    hexDigitOffsetX[d] = asciiOffsetX[idx]
                }

                var dotFont: Font? = null
                var dotGlyphId = 0
                var dotOffsetX = 0f
                TextShaper.shapeText("·", 0, 1, TextDirectionHeuristics.LTR, tp) { _, _, glyphs, _ ->
                    if (glyphs.glyphCount() == 1) {
                        val gid = glyphs.getGlyphId(0)
                        if (gid != 0) {
                            dotFont = glyphs.getFont(0)
                            dotGlyphId = gid
                            dotOffsetX = glyphs.getGlyphX(0) + (charW - glyphs.advance) * 0.5f
                        }
                    }
                }
                val finalDotFont = dotFont ?: primaryFont
                val finalDotGlyphId = if (dotFont != null) dotGlyphId else asciiGlyphIds['.'.code - 0x20]
                val finalDotOffsetX = if (dotFont != null) dotOffsetX else asciiOffsetX['.'.code - 0x20]

                HexGlyphAtlas(
                    primaryFont = primaryFont,
                    hexDigitGlyphIds = hexDigitGlyphIds,
                    hexDigitOffsetX = hexDigitOffsetX,
                    asciiGlyphIds = asciiGlyphIds,
                    asciiOffsetX = asciiOffsetX,
                    dotFont = finalDotFont,
                    dotGlyphId = finalDotGlyphId,
                    dotOffsetX = finalDotOffsetX,
                    sameFontForDot = (finalDotFont == primaryFont),
                )
            }.getOrNull()
        }
    }
}

private fun formatOffsetChars(offset: Long, width: Int, out: CharArray) {
    var v = offset
    for (i in (width - 1) downTo 0) {
        out[i] = HEX_DIGITS[(v and 0x0FL).toInt()]
        v = v ushr 4
    }
}

@Composable
fun FluentHexEditorDialog(
    entry: FsEntry,
    backend: AccessBackend,
    isReadOnlyMount: Boolean,
    isDesktopInteraction: Boolean,
    initialOffsetBytes: Long = 0L,
    resolveOps: (AccessBackend) -> PosixOpsAdapter,
    onCopyText: (label: String, text: String) -> Unit,
    onSaved: (path: String, patchedBytes: Int, fileSizeBytes: Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val scope = rememberCoroutineScope()
    val gridFocusRequester = remember { FocusRequester() }
    val searchFocusRequester = remember { FocusRequester() }
    val density = LocalDensity.current

    var pageStepBytes by remember(entry.path, backend) { mutableIntStateOf(PAGE_SIZE_4K) }
    var totalBytes by remember(entry.path, backend) {
        mutableLongStateOf((entry.sizeBytes ?: 0L).coerceAtLeast(0L))
    }
    var cursorOffset by remember(entry.path, backend) { mutableLongStateOf(initialOffsetBytes.coerceAtLeast(0L)) }
    var editingHighNibble by remember(entry.path, backend) { mutableStateOf(true) }
    var reloadSeq by remember(entry.path, backend) { mutableIntStateOf(0) }

    val chunkCache = remember(entry.path, backend) { HexChunkCache() }
    val inFlightChunks = remember(entry.path, backend) { Collections.synchronizedSet(HashSet<Long>()) }
    var chunkRevision by remember(entry.path, backend) { mutableIntStateOf(0) }
    var initialLoaded by remember(entry.path, backend) { mutableStateOf(false) }
    var isLoading by remember(entry.path, backend) { mutableStateOf(true) }
    var loadError by remember(entry.path, backend) { mutableStateOf<String?>(null) }

    var scrollYPx by remember(entry.path, backend) { mutableDoubleStateOf(0.0) }
    var scrollXPx by remember(entry.path, backend) { mutableFloatStateOf(0f) }
    var viewportHeightPx by remember(entry.path, backend) { mutableFloatStateOf(0f) }
    var viewportWidthPx by remember(entry.path, backend) { mutableFloatStateOf(0f) }

    var session by remember(entry.path, backend) {
        mutableStateOf(HexEditSession(entry.path, (entry.sizeBytes ?: 0L).coerceAtLeast(0L)))
    }
    var editRevision by remember(entry.path, backend) { mutableIntStateOf(0) }

    var jumpInput by remember(entry.path, backend) {
        mutableStateOf("0x${initialOffsetBytes.coerceAtLeast(0L).toString(16).uppercase(Locale.US)}")
    }
    var endianness by remember(entry.path, backend) { mutableStateOf(HexEndianness.LITTLE_ENDIAN) }
    var showKeypad by remember(entry.path, backend) { mutableStateOf(!isDesktopInteraction) }
    var asciiOverwriteInput by remember(entry.path, backend) { mutableStateOf("") }

    var showSearchBar by remember(entry.path, backend) { mutableStateOf(false) }
    var searchMode by remember(entry.path, backend) { mutableStateOf(HexSearchMode.HEX_BYTES) }
    var searchQuery by remember(entry.path, backend) { mutableStateOf("") }
    var activeMatch by remember(entry.path, backend) { mutableStateOf<HexSearchMatch?>(null) }
    var isSearching by remember(entry.path, backend) { mutableStateOf(false) }
    var searchJob by remember(entry.path, backend) { mutableStateOf<Job?>(null) }
    val searchCancelled = remember(entry.path, backend) { AtomicBoolean(false) }

    var isSaving by remember(entry.path, backend) { mutableStateOf(false) }
    var statusMessage by remember(entry.path, backend) { mutableStateOf<String?>(null) }
    var statusIsError by remember(entry.path, backend) { mutableStateOf(false) }
    var showUnsavedConfirm by remember(entry.path, backend) { mutableStateOf(false) }

    val addressWidthChars = if (totalBytes > 0xFFFF_FFFFL) 10 else 8
    val gridMetrics = remember(density, addressWidthChars, typography.monoCaption.fontSize) {
        HexGridMetrics.create(density, addressWidthChars, typography.monoCaption.fontSize.value)
    }
    val gridPaints = remember(colors, gridMetrics) {
        HexGridPaints(
            textSizePx = gridMetrics.textSizePx,
            strokeWidthPx = gridMetrics.strokeWidthPx,
            rowHoverArgb = colors.subtleHover.toArgb(),
            accentArgb = colors.accent.toArgb(),
            onAccentArgb = colors.onAccent.toArgb(),
            accentSubtleArgb = colors.accentSubtle.toArgb(),
            strokeFocusArgb = colors.strokeFocus.toArgb(),
            dangerBgArgb = colors.dangerBg.toArgb(),
            dangerFgArgb = colors.dangerFg.toArgb(),
            dangerBorderArgb = colors.dangerFg.copy(alpha = 0.45f).toArgb(),
            textPrimaryArgb = colors.textPrimary.toArgb(),
            textSecondaryArgb = colors.textSecondary.toArgb(),
            textDisabledArgb = colors.textDisabled.toArgb(),
        )
    }
    val glyphAtlas = remember(gridMetrics) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            HexGlyphAtlas.tryCreate(gridMetrics.textSizePx, gridMetrics.singleHexCharWidthPx)
        } else {
            null
        }
    }

    val latestRowHeightPx by rememberUpdatedState(gridMetrics.rowHeightPx.toDouble())
    val latestTotalWidthPx by rememberUpdatedState(gridMetrics.totalWidthPx)

    suspend fun loadChunkIfNeeded(chunkIdx: Long, force: Boolean = false): Result<Unit> {
        if (chunkIdx < 0L) return Result.success(Unit)
        val chunkStart = chunkCache.chunkStartOffset(chunkIdx)
        if (initialLoaded && totalBytes > 0L && chunkStart >= totalBytes) return Result.success(Unit)
        if (!force && chunkCache.hasChunk(chunkIdx)) return Result.success(Unit)
        if (!inFlightChunks.add(chunkIdx)) return Result.success(Unit)
        return try {
            val loaded = withContext(Dispatchers.IO) {
                PagedFileReader.readWindow(
                    path = entry.path,
                    offsetBytes = chunkStart,
                    windowSizeBytes = chunkCache.chunkSizeBytes,
                    ops = resolveOps(backend),
                )
            }
            chunkCache.putChunk(chunkIdx, loaded.bytes)
            if (loaded.totalBytes != totalBytes) {
                totalBytes = loaded.totalBytes
                if (session.totalBytes != loaded.totalBytes && !session.isDirty) {
                    session = HexEditSession(entry.path, loaded.totalBytes)
                    editRevision++
                }
            }
            chunkRevision++
            Result.success(Unit)
        } catch (err: Throwable) {
            Result.failure(err)
        } finally {
            inFlightChunks.remove(chunkIdx)
        }
    }

    // Initial load & post-save reload of the initial/visible chunk
    LaunchedEffect(entry.path, backend, reloadSeq) {
        if (!initialLoaded) {
            isLoading = true
        }
        loadError = null
        val anchorOffset = if (initialLoaded) {
            val topRow = (scrollYPx / latestRowHeightPx).toLong().coerceAtLeast(0L)
            topRow * BYTES_PER_ROW.toLong()
        } else {
            cursorOffset
        }
        val anchorChunk = chunkCache.chunkIndexForOffset(anchorOffset)
        val res = loadChunkIfNeeded(anchorChunk, force = true)
        res.onSuccess {
            if (totalBytes > 0L) {
                val maxValid = totalBytes - 1L
                if (cursorOffset > maxValid) {
                    cursorOffset = maxValid
                }
                if (!initialLoaded) {
                    val targetRow = (cursorOffset / BYTES_PER_ROW.toLong()).coerceAtLeast(0L)
                    scrollYPx = targetRow.toDouble() * latestRowHeightPx
                }
            } else {
                cursorOffset = 0L
                scrollYPx = 0.0
            }
            jumpInput = "0x${cursorOffset.toString(16).uppercase(Locale.US)}"
            initialLoaded = true
            isLoading = false
            // Proactively warm the next chunk so initial downward fling hits 100% cache
            if (chunkCache.chunkStartOffset(anchorChunk + 1L) < totalBytes) {
                loadChunkIfNeeded(anchorChunk + 1L)
            }
        }.onFailure { err ->
            loadError = err.message ?: "无法读取文件数据块"
            isLoading = false
        }
    }

    // Only triggers when crossing a 64 KiB boundary (once every 4096 rows) -> zero recomposition during scrolling
    val activeVisibleChunk by remember(gridMetrics, totalBytes) {
        derivedStateOf {
            if (totalBytes <= 0L) 0L
            else {
                val topRow = (scrollYPx / gridMetrics.rowHeightPx.toDouble()).toLong().coerceAtLeast(0L)
                chunkCache.chunkIndexForOffset(topRow * BYTES_PER_ROW.toLong())
            }
        }
    }
    val cursorChunk = chunkCache.chunkIndexForOffset(cursorOffset)

    // Continuous background sliding prefetch for [currentChunk, currentChunk + 1, currentChunk - 1] + cursor chunk
    LaunchedEffect(entry.path, backend, reloadSeq, initialLoaded, activeVisibleChunk, cursorChunk, totalBytes) {
        if (!initialLoaded || totalBytes <= 0L) return@LaunchedEffect
        val maxChunk = chunkCache.chunkIndexForOffset((totalBytes - 1L).coerceAtLeast(0L))
        val priorityChunks = LinkedHashSet<Long>(6).apply {
            add(activeVisibleChunk.coerceIn(0L, maxChunk))
            if (activeVisibleChunk + 1L <= maxChunk) add(activeVisibleChunk + 1L)
            if (activeVisibleChunk - 1L >= 0L) add(activeVisibleChunk - 1L)
            add(cursorChunk.coerceIn(0L, maxChunk))
            if (cursorChunk + 1L <= maxChunk) add(cursorChunk + 1L)
        }
        for (idx in priorityChunks) {
            loadChunkIfNeeded(idx)
        }
    }

    val totalRows = HexVirtualScrollMath.totalRows(totalBytes, BYTES_PER_ROW)
    val maxScrollYPx = HexVirtualScrollMath.maxScrollYPx(
        totalRows = totalRows,
        rowHeightPx = gridMetrics.rowHeightPx.toDouble(),
        viewportHeightPx = viewportHeightPx.toDouble(),
    )
    val maxScrollXPx = (gridMetrics.totalWidthPx - viewportWidthPx).coerceAtLeast(0f)

    LaunchedEffect(maxScrollYPx) {
        if (scrollYPx > maxScrollYPx) {
            scrollYPx = maxScrollYPx
        }
    }
    LaunchedEffect(maxScrollXPx) {
        if (scrollXPx > maxScrollXPx) {
            scrollXPx = maxScrollXPx
        }
    }

    val verticalScrollableState = rememberScrollableState { delta ->
        val maxY = HexVirtualScrollMath.maxScrollYPx(
            totalRows = HexVirtualScrollMath.totalRows(totalBytes, BYTES_PER_ROW),
            rowHeightPx = latestRowHeightPx,
            viewportHeightPx = viewportHeightPx.toDouble(),
        )
        if (maxY <= 0.0) return@rememberScrollableState 0f
        val prev = scrollYPx
        val next = (prev + delta.toDouble()).coerceIn(0.0, maxY)
        scrollYPx = next
        (next - prev).toFloat()
    }
    val horizontalScrollableState = rememberScrollableState { delta ->
        val maxX = (latestTotalWidthPx - viewportWidthPx).coerceAtLeast(0f)
        if (maxX <= 0f) return@rememberScrollableState 0f
        val prev = scrollXPx
        val next = (prev + delta).coerceIn(0f, maxX)
        scrollXPx = next
        next - prev
    }

    val dirtySnapshot: NavigableMap<Long, Byte> = remember(editRevision, session) {
        session.dirtyPatchesSnapshot()
    }
    val dirtyCount = dirtySnapshot.size
    val isDirty = dirtyCount > 0
    val canUndo = remember(editRevision, session) { session.canUndo }
    val canRedo = remember(editRevision, session) { session.canRedo }
    val isCursorDirty = remember(editRevision, session, cursorOffset) { session.isOffsetDirty(cursorOffset) }
    val isReadOnly = isReadOnlyMount || totalBytes <= 0L

    val inspected: HexInspectedValues? = remember(chunkRevision, cursorOffset, endianness, editRevision, totalBytes) {
        if (totalBytes <= 0L) return@remember null
        val bytes = chunkCache.readEffectiveBytes(
            startOffset = cursorOffset,
            maxLength = 8,
            totalBytes = totalBytes,
            session = session,
        )
        if (bytes.isEmpty()) return@remember null
        HexDataInspector.inspect(bytes, 0, cursorOffset, endianness)
    }

    fun showStatus(msg: String, error: Boolean = false) {
        statusMessage = msg
        statusIsError = error
    }

    fun focusOffset(targetOffset: Long, resetNibble: Boolean = true) {
        if (totalBytes <= 0L) return
        val clamped = targetOffset.coerceIn(0L, totalBytes - 1L)
        cursorOffset = clamped
        if (resetNibble) editingHighNibble = true
        jumpInput = "0x${clamped.toString(16).uppercase(Locale.US)}"

        val rowIdx = clamped / BYTES_PER_ROW.toLong()
        val rowH = gridMetrics.rowHeightPx.toDouble()
        val targetTopY = rowIdx.toDouble() * rowH
        val viewH = if (viewportHeightPx > 0f) viewportHeightPx.toDouble() else rowH * 10.0
        val maxY = HexVirtualScrollMath.maxScrollYPx(totalRows, rowH, viewH)
        if (targetTopY < scrollYPx || targetTopY + rowH > scrollYPx + viewH) {
            val dest = ((rowIdx - 2L).coerceAtLeast(0L).toDouble() * rowH).coerceIn(0.0, maxY)
            scrollYPx = dest
        }
    }

    fun applyNibbleAtCursor(nibble: Int) {
        if (isReadOnly) {
            showStatus(
                if (isReadOnlyMount) "当前为只读挂载 (ro)，不可修改字节" else "空文件（0 字节）不支持原地覆写",
                error = true,
            )
            return
        }
        val diskByte = chunkCache.readDiskByte(cursorOffset)
        if (diskByte == null) {
            showStatus("正在加载该偏移数据块，请稍候再试")
            return
        }
        session.writeNibble(
            offset = cursorOffset,
            isHighNibble = editingHighNibble,
            nibble = nibble,
            originalDiskByte = diskByte,
        )
        editRevision++
        statusMessage = null
        if (editingHighNibble) {
            editingHighNibble = false
        } else {
            editingHighNibble = true
            if (cursorOffset + 1L < totalBytes) {
                focusOffset(cursorOffset + 1L, resetNibble = true)
            }
        }
    }

    fun applyAsciiTextAtCursor() {
        if (isReadOnly) {
            showStatus("当前状态不可写入", error = true)
            return
        }
        val payload = asciiOverwriteInput.toByteArray(StandardCharsets.UTF_8)
        if (payload.isEmpty() || totalBytes <= 0L) return
        val maxWritable = minOf(payload.size.toLong(), totalBytes - cursorOffset).toInt()
        if (maxWritable <= 0) return
        var written = 0
        for (i in 0 until maxWritable) {
            val absOff = cursorOffset + i.toLong()
            val diskByte = chunkCache.readDiskByte(absOff) ?: break
            session.writeByte(absOff, payload[i], diskByte)
            written++
        }
        if (written > 0) {
            editRevision++
            val nextOff = (cursorOffset + written.toLong()).coerceAtMost(totalBytes - 1L)
            focusOffset(nextOff, resetNibble = true)
            asciiOverwriteInput = ""
            showStatus("已从光标处原地覆写 $written 字节 (UTF-8)")
        } else {
            showStatus("正在加载该偏移数据块，请稍候再试")
        }
    }

    fun performUndo() {
        val affected = session.undo() ?: return
        editRevision++
        focusOffset(affected, resetNibble = true)
        showStatus("已撤销 0x${affected.toString(16).uppercase(Locale.US)} 处的修改")
    }

    fun performRedo() {
        val affected = session.redo() ?: return
        editRevision++
        focusOffset(affected, resetNibble = true)
        showStatus("已重做 0x${affected.toString(16).uppercase(Locale.US)} 处的修改")
    }

    fun performSave(closeAfterSave: Boolean = false) {
        if (isSaving) return
        if (isReadOnlyMount) {
            showStatus("当前目录为只读挂载 (ro)，禁止保存", error = true)
            return
        }
        if (!session.isDirty) {
            showStatus("没有待保存的修改")
            if (closeAfterSave) onDismiss()
            return
        }
        isSaving = true
        statusMessage = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                HexFileSaver.saveInPlace(
                    session = session,
                    isReadOnlyMount = isReadOnlyMount,
                    ops = resolveOps(backend),
                )
            }
            isSaving = false
            result.onSuccess { saved ->
                // Refresh visible chunk before clearing cache so post-save UI never flickers
                val visChunk = activeVisibleChunk
                val refreshed = withContext(Dispatchers.IO) {
                    runCatching {
                        PagedFileReader.readWindow(
                            path = entry.path,
                            offsetBytes = chunkCache.chunkStartOffset(visChunk),
                            windowSizeBytes = chunkCache.chunkSizeBytes,
                            ops = resolveOps(backend),
                        )
                    }.getOrNull()
                }
                chunkCache.clear()
                if (refreshed != null) {
                    chunkCache.putChunk(visChunk, refreshed.bytes)
                }
                session.commitSaved()
                editRevision++
                chunkRevision++
                reloadSeq++
                onSaved(entry.path, saved.patchedBytes, saved.fileSizeBytes)
                showStatus("已原地覆写 ${saved.patchedBytes} 字节 (${saved.patchRuns} 段)，文件长度与权限保持不变")
                if (closeAfterSave) {
                    onDismiss()
                }
            }.onFailure { err ->
                showStatus(err.message ?: "原地保存失败", error = true)
            }
        }
    }

    fun triggerSearch(forward: Boolean) {
        val pattern = HexPatternSearcher.parseSearchQuery(searchQuery, searchMode)
        if (pattern == null) {
            showStatus(
                if (searchMode == HexSearchMode.HEX_BYTES) {
                    "十六进制格式无效，请输入偶数位十六进制字节（如 7F 45 4C 46）"
                } else {
                    "请输入要查找的 UTF-8 文本"
                },
                error = true,
            )
            return
        }
        searchJob?.cancel()
        searchCancelled.set(false)
        isSearching = true
        val dirtySnapshot = session.dirtyPatchesSnapshot()
        val startPos = if (forward) {
            if (activeMatch != null && activeMatch!!.offset == cursorOffset) cursorOffset + 1L else cursorOffset
        } else {
            cursorOffset
        }
        statusMessage = if (forward) "正在向后扫描文件…" else "正在向前扫描文件…"
        statusIsError = false

        searchJob = scope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    if (forward) {
                        HexPatternSearcher.searchNext(
                            path = entry.path,
                            totalBytes = totalBytes,
                            fromOffset = startPos,
                            pattern = pattern,
                            dirtyPatches = dirtySnapshot,
                            ops = resolveOps(backend),
                            cancelCheck = { searchCancelled.get() },
                        )
                    } else {
                        HexPatternSearcher.searchPrevious(
                            path = entry.path,
                            totalBytes = totalBytes,
                            beforeOffset = startPos,
                            pattern = pattern,
                            dirtyPatches = dirtySnapshot,
                            ops = resolveOps(backend),
                            cancelCheck = { searchCancelled.get() },
                        )
                    }
                }.getOrElse { err ->
                    withContext(Dispatchers.Main) {
                        showStatus("查找出错: ${err.message}", error = true)
                    }
                    null
                }
            }
            isSearching = false
            if (searchCancelled.get()) {
                showStatus("已取消查找")
            } else if (found != null) {
                activeMatch = found
                focusOffset(found.offset, resetNibble = true)
                showStatus(
                    "已定位匹配: 0x${found.offset.toString(16).uppercase(Locale.US)} (${found.length} 字节)",
                )
            } else if (!statusIsError) {
                showStatus(if (forward) "文件后续未找到匹配字节序列" else "文件前方未找到匹配字节序列", error = true)
            }
        }
    }

    fun requestClose() {
        searchCancelled.set(true)
        searchJob?.cancel()
        if (session.isDirty) {
            showUnsavedConfirm = true
        } else {
            onDismiss()
        }
    }

    LaunchedEffect(entry.path) {
        runCatching { gridFocusRequester.requestFocus() }
    }

    val dialogShape = RoundedCornerShape(FluentTokens.CornerDialog)
    Dialog(
        onDismissRequest = ::requestClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
        ),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            val targetWidth = (maxWidth * 0.96f).coerceAtMost(1160.dp)
            val targetHeight = (maxHeight * 0.95f).coerceAtMost(840.dp)

            Column(
                modifier = Modifier
                    .testTag("hex_editor_dialog_root")
                    .width(targetWidth)
                    .height(targetHeight)
                    .shadow(10.dp, dialogShape)
                    .clip(dialogShape)
                    .background(colors.layerElevated)
                    .border(FluentTokens.StrokeWidth, colors.strokeControl, dialogShape)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        if (ev.isCtrlPressed) {
                            when (ev.key) {
                                Key.S -> {
                                    performSave()
                                    return@onPreviewKeyEvent true
                                }
                                Key.Z -> {
                                    if (ev.isShiftPressed) performRedo() else performUndo()
                                    return@onPreviewKeyEvent true
                                }
                                Key.Y -> {
                                    performRedo()
                                    return@onPreviewKeyEvent true
                                }
                                Key.F -> {
                                    showSearchBar = true
                                    scope.launch { runCatching { searchFocusRequester.requestFocus() } }
                                    return@onPreviewKeyEvent true
                                }
                                else -> Unit
                            }
                        }
                        if (ev.key == Key.Escape) {
                            if (showSearchBar) {
                                showSearchBar = false
                                runCatching { gridFocusRequester.requestFocus() }
                            } else {
                                requestClose()
                            }
                            return@onPreviewKeyEvent true
                        }
                        false
                    },
            ) {
                // 1. Header bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerChrome)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FluentGlyph(icon = FluentIcon.Terminal, tint = colors.accent, size = 18.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BasicText(
                                text = "Hex 编辑器 · ${entry.name}",
                                style = typography.subtitle.copy(color = colors.textPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            FluentBadge(
                                text = "原地覆写",
                                background = colors.accentSubtle,
                                foreground = colors.accent,
                            )
                            if (backend != AccessBackend.ORDINARY) {
                                FluentBadge(
                                    text = backend.badgeLabel,
                                    background = if (backend == AccessBackend.ROOT) colors.rootBadgeBg else colors.shizukuBadgeBg,
                                    foreground = if (backend == AccessBackend.ROOT) colors.rootBadgeFg else colors.shizukuBadgeFg,
                                )
                            }
                            if (isReadOnlyMount) {
                                FluentBadge(
                                    text = "只读 (ro)",
                                    background = colors.readOnlyBadgeBg,
                                    foreground = colors.readOnlyBadgeFg,
                                )
                            }
                            if (isDirty) {
                                FluentBadge(
                                    text = "已修改 $dirtyCount 字节",
                                    background = colors.dangerBg,
                                    foreground = colors.dangerFg,
                                    modifier = Modifier.testTag("hex_dirty_badge"),
                                )
                            }
                        }
                        BasicText(
                            text = "${entry.path} · ${PathFormat.formatBytes(totalBytes)} ($totalBytes 字节) · 不改变文件长度，保留 inode/权限/SELinux",
                            style = typography.micro.copy(color = colors.textSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FluentButton(
                            label = "撤销",
                            enabled = canUndo && !isSaving,
                            onClick = ::performUndo,
                            modifier = Modifier.testTag("hex_undo_btn"),
                        )
                        FluentButton(
                            label = "重做",
                            enabled = canRedo && !isSaving,
                            onClick = ::performRedo,
                            modifier = Modifier.testTag("hex_redo_btn"),
                        )
                        FluentButton(
                            label = if (isSaving) "保存中…" else "原地保存",
                            variant = FluentButtonVariant.ACCENT,
                            enabled = isDirty && !isReadOnlyMount && !isSaving,
                            onClick = { performSave(closeAfterSave = false) },
                            modifier = Modifier.testTag("hex_save_btn"),
                        )
                        FluentIconButton(
                            icon = FluentIcon.Dismiss,
                            contentDescription = "关闭 Hex 编辑器",
                            onClick = ::requestClose,
                            modifier = Modifier.testTag("hex_close_btn"),
                        )
                    }
                }

                FluentHorizontalDivider()

                // 2. Navigation & tools bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerSubChrome)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FluentButton(
                        label = "上一页",
                        enabled = totalBytes > 0L && cursorOffset > 0L && !isLoading,
                        onClick = {
                            focusOffset((cursorOffset - pageStepBytes.toLong()).coerceAtLeast(0L))
                        },
                        modifier = Modifier.testTag("hex_prev_page_btn"),
                    )
                    FluentButton(
                        label = "下一页",
                        enabled = totalBytes > 0L && cursorOffset + 1L < totalBytes && !isLoading,
                        onClick = {
                            focusOffset((cursorOffset + pageStepBytes.toLong()).coerceAtMost(totalBytes - 1L))
                        },
                        modifier = Modifier.testTag("hex_next_page_btn"),
                    )
                    FluentButton(
                        label = when (pageStepBytes) {
                            PAGE_SIZE_4K -> "步进: 4 KiB"
                            PAGE_SIZE_8K -> "步进: 8 KiB"
                            else -> "步进: 64 KiB"
                        },
                        onClick = {
                            pageStepBytes = when (pageStepBytes) {
                                PAGE_SIZE_4K -> PAGE_SIZE_8K
                                PAGE_SIZE_8K -> PAGE_SIZE_64K
                                else -> PAGE_SIZE_4K
                            }
                        },
                        modifier = Modifier.testTag("hex_page_size_btn"),
                    )

                    FluentVerticalDivider(height = 20.dp)

                    FluentTextBox(
                        value = jumpInput,
                        onValueChange = { jumpInput = it },
                        placeholder = "0x1000 / 64k",
                        monospace = true,
                        modifier = Modifier.width(136.dp),
                        inputModifier = Modifier.testTag("hex_offset_input"),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(
                            onGo = {
                                val parsed = PagedFileReader.parseOffsetInput(jumpInput)
                                if (parsed != null) {
                                    focusOffset(parsed)
                                    runCatching { gridFocusRequester.requestFocus() }
                                } else {
                                    showStatus("无效偏移格式，请输入如 0x1000、4096 或 64k", error = true)
                                }
                            },
                        ),
                    )
                    FluentButton(
                        label = "跳转",
                        onClick = {
                            val parsed = PagedFileReader.parseOffsetInput(jumpInput)
                            if (parsed != null) {
                                focusOffset(parsed)
                                runCatching { gridFocusRequester.requestFocus() }
                            } else {
                                showStatus("无效偏移格式，请输入如 0x1000、4096 或 64k", error = true)
                            }
                        },
                        modifier = Modifier.testTag("hex_offset_jump_btn"),
                    )

                    FluentVerticalDivider(height = 20.dp)

                    FluentButton(
                        label = "查找",
                        leadingIcon = FluentIcon.Search,
                        active = showSearchBar,
                        onClick = {
                            showSearchBar = !showSearchBar
                            if (showSearchBar) {
                                scope.launch { runCatching { searchFocusRequester.requestFocus() } }
                            }
                        },
                        modifier = Modifier.testTag("hex_search_toggle"),
                    )
                    FluentButton(
                        label = "输入键盘",
                        leadingIcon = FluentIcon.Keyboard,
                        active = showKeypad,
                        onClick = { showKeypad = !showKeypad },
                        modifier = Modifier.testTag("hex_keypad_toggle"),
                    )

                    if (isDirty) {
                        FluentVerticalDivider(height = 20.dp)
                        FluentButton(
                            label = "上个修改",
                            onClick = {
                                session.previousDirtyOffset(cursorOffset)?.let { focusOffset(it) }
                            },
                            modifier = Modifier.testTag("hex_prev_dirty_btn"),
                        )
                        FluentButton(
                            label = "下个修改",
                            onClick = {
                                session.nextDirtyOffset(cursorOffset)?.let { focusOffset(it) }
                            },
                            modifier = Modifier.testTag("hex_next_dirty_btn"),
                        )
                        if (isCursorDirty) {
                            FluentButton(
                                label = "还原此字节",
                                onClick = {
                                    if (session.revertOffset(cursorOffset)) {
                                        editRevision++
                                        showStatus("已还原偏移 0x${cursorOffset.toString(16).uppercase(Locale.US)}")
                                    }
                                },
                                modifier = Modifier.testTag("hex_revert_byte_btn"),
                            )
                        }
                        FluentButton(
                            label = "放弃修改",
                            variant = FluentButtonVariant.DANGER,
                            onClick = {
                                session.discardAllChanges()
                                editRevision++
                                showStatus("已放弃所有未保存的补丁修改")
                            },
                            modifier = Modifier.testTag("hex_discard_all_btn"),
                        )
                    }

                    if (initialLoaded && totalBytes > 0L) {
                        Spacer(modifier = Modifier.width(4.dp))
                        HexViewportRangeLabel(
                            totalBytes = totalBytes,
                            rowHeightPx = gridMetrics.rowHeightPx.toDouble(),
                            textSizePx = gridMetrics.textSizePx,
                            textColorArgb = gridPaints.textSecondaryArgb,
                            scrollYPxProvider = { scrollYPx },
                            viewportHeightPxProvider = { viewportHeightPx },
                            isScrollingProvider = { verticalScrollableState.isScrollInProgress },
                        )
                    }
                }

                // 3. Collapsible streaming search bar
                if (showSearchBar) {
                    FluentHorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.layerChrome)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        HexSearchMode.entries.forEach { m ->
                            FluentButton(
                                label = m.label,
                                active = searchMode == m,
                                onClick = { searchMode = m },
                                modifier = Modifier.testTag("hex_search_mode_${m.name.lowercase(Locale.US)}"),
                            )
                        }
                        FluentTextBox(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = if (searchMode == HexSearchMode.HEX_BYTES) {
                                "输入十六进制序列，如 7F 45 4C 46"
                            } else {
                                "输入 UTF-8 文本，如 ELF / Android"
                            },
                            monospace = true,
                            modifier = Modifier.width(260.dp),
                            inputModifier = Modifier
                                .focusRequester(searchFocusRequester)
                                .testTag("hex_search_input"),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = { triggerSearch(forward = true) },
                            ),
                        )
                        FluentButton(
                            label = "上一处",
                            enabled = !isSearching && searchQuery.isNotBlank(),
                            onClick = { triggerSearch(forward = false) },
                            modifier = Modifier.testTag("hex_search_prev_btn"),
                        )
                        FluentButton(
                            label = "下一处",
                            variant = FluentButtonVariant.ACCENT,
                            enabled = !isSearching && searchQuery.isNotBlank(),
                            onClick = { triggerSearch(forward = true) },
                            modifier = Modifier.testTag("hex_search_next_btn"),
                        )
                        if (isSearching) {
                            FluentButton(
                                label = "取消扫描",
                                variant = FluentButtonVariant.DANGER,
                                onClick = {
                                    searchCancelled.set(true)
                                    searchJob?.cancel()
                                    isSearching = false
                                },
                            )
                        }
                    }
                }

                // Optional inline status strip
                if (statusMessage != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (statusIsError) colors.dangerBg else colors.accentSubtle)
                            .padding(horizontal = 14.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        BasicText(
                            text = statusMessage.orEmpty(),
                            style = typography.caption.copy(
                                color = if (statusIsError) colors.dangerFg else colors.accent,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("hex_status_message"),
                        )
                        FluentIconButton(
                            icon = FluentIcon.Dismiss,
                            contentDescription = "关闭提示",
                            onClick = { statusMessage = null },
                        )
                    }
                }

                FluentHorizontalDivider()

                // 4. Classic 3-column Hex Grid (Offset | 16-byte Hex 8+8 | ASCII)
                // Continuous 64-bit virtual Canvas with API 31+ Canvas.drawGlyphs batching + 64 KiB sliding chunk cache.
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(colors.layerContent)
                        .focusRequester(gridFocusRequester)
                        .focusable()
                        .onPreviewKeyEvent { ev ->
                            if (ev.type != KeyEventType.KeyDown || ev.isCtrlPressed) return@onPreviewKeyEvent false
                            handleHexGridKeyEvent(
                                key = ev.key,
                                cursorOffset = cursorOffset,
                                totalBytes = totalBytes,
                                pageSize = pageStepBytes,
                                onMoveCursor = { target -> focusOffset(target, resetNibble = true) },
                                onInputNibble = ::applyNibbleAtCursor,
                                onToggleNibble = { editingHighNibble = !editingHighNibble },
                            )
                        },
                ) {
                    when {
                        isLoading && !initialLoaded -> {
                            BasicText(
                                text = "正在加载二进制数据块…",
                                style = typography.caption.copy(color = colors.textSecondary),
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                        loadError != null -> {
                            BasicText(
                                text = loadError ?: "读取失败",
                                style = typography.caption.copy(color = colors.dangerFg),
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(16.dp),
                            )
                        }
                        totalBytes <= 0L -> {
                            BasicText(
                                text = "当前文件为空（0 字节）。原地覆写模式不改变文件长度，因此无可编辑字节。",
                                style = typography.caption.copy(color = colors.textSecondary),
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(16.dp),
                            )
                        }
                        else -> {
                            val onSelectByteOffset: (Long) -> Unit = remember(entry.path, backend) {
                                { absOff ->
                                    cursorOffset = absOff
                                    editingHighNibble = true
                                    jumpInput = "0x${absOff.toString(16).uppercase(Locale.US)}"
                                    runCatching { gridFocusRequester.requestFocus() }
                                }
                            }

                            Column(modifier = Modifier.fillMaxSize()) {
                                // Fixed Canvas Column Header synchronized with scrollXPx in Draw phase
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(gridMetrics.headerHeightDp)
                                        .clipToBounds()
                                        .background(colors.layerSubChrome)
                                        .drawBehind {
                                            val nc = drawContext.canvas.nativeCanvas
                                            val scrollX = scrollXPx
                                            val cur = cursorOffset
                                            val activeCol = if (totalBytes > 0L) {
                                                (cur % BYTES_PER_ROW.toLong()).toInt()
                                            } else {
                                                -1
                                            }
                                            nc.save()
                                            nc.translate(-scrollX, 0f)
                                            gridPaints.monoLeftBoldPaint.color = gridPaints.textSecondaryArgb
                                            nc.drawText("OFFSET", gridMetrics.paddingHPx, gridMetrics.headerBaselineY, gridPaints.monoLeftBoldPaint)
                                            for (col in 0 until BYTES_PER_ROW) {
                                                val p = if (col == activeCol) {
                                                    gridPaints.monoCenterBoldPaint.apply { color = gridPaints.accentArgb }
                                                } else {
                                                    gridPaints.monoCenterPaint.apply { color = gridPaints.textSecondaryArgb }
                                                }
                                                nc.drawText(
                                                    HEX_BYTE_STRINGS[col],
                                                    gridMetrics.hexCellCenterPx[col],
                                                    gridMetrics.headerBaselineY,
                                                    p,
                                                )
                                            }
                                            gridPaints.monoLeftBoldPaint.color = gridPaints.textSecondaryArgb
                                            nc.drawText(
                                                "ASCII (0x20–0x7E)",
                                                gridMetrics.asciiStartPx,
                                                gridMetrics.headerBaselineY,
                                                gridPaints.monoLeftBoldPaint,
                                            )
                                            nc.restore()
                                        },
                                )

                                FluentHorizontalDivider()

                                // Continuous virtual viewport + right-edge fast scrollbar
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .clipToBounds()
                                        .onSizeChanged { sz ->
                                            viewportWidthPx = sz.width.toFloat()
                                            viewportHeightPx = sz.height.toFloat()
                                        },
                                ) {
                                    // Layer 1: Hardware-isolated drawGlyphs/Canvas viewport (0 RenderNode caching)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer()
                                            .drawBehind {
                                                // Observe chunkRevision so background chunk completion repaints immediately
                                                val rev = chunkRevision
                                                if (rev >= 0) {
                                                    drawHexViewport(
                                                        nc = drawContext.canvas.nativeCanvas,
                                                        viewportWidth = size.width,
                                                        viewportHeight = size.height,
                                                        scrollX = scrollXPx,
                                                        scrollY = scrollYPx,
                                                        totalBytes = totalBytes,
                                                        chunkCache = chunkCache,
                                                        dirtySnapshot = dirtySnapshot,
                                                        metrics = gridMetrics,
                                                        paints = gridPaints,
                                                        glyphAtlas = glyphAtlas,
                                                        curOffset = cursorOffset,
                                                        editHi = editingHighNibble,
                                                        match = activeMatch,
                                                    )
                                                }
                                            },
                                    )

                                    // Layer 2: Continuous 64-bit native fling & tap-hit gesture layer
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("hex_grid_list")
                                            .scrollable(
                                                state = verticalScrollableState,
                                                orientation = Orientation.Vertical,
                                                enabled = maxScrollYPx > 0.0,
                                                reverseDirection = true,
                                                flingBehavior = ScrollableDefaults.flingBehavior(),
                                            )
                                            .scrollable(
                                                state = horizontalScrollableState,
                                                orientation = Orientation.Horizontal,
                                                enabled = maxScrollXPx > 0f,
                                                reverseDirection = true,
                                                flingBehavior = ScrollableDefaults.flingBehavior(),
                                            )
                                            .pointerInput(totalBytes, gridMetrics) {
                                                detectTapGestures { pos ->
                                                    val contentX = pos.x + scrollXPx
                                                    val contentY = pos.y.toDouble() + scrollYPx
                                                    val row = kotlin.math.floor(contentY / gridMetrics.rowHeightPx.toDouble()).toLong()
                                                    val rowsCount = HexVirtualScrollMath.totalRows(totalBytes, BYTES_PER_ROW)
                                                    if (row in 0L until rowsCount) {
                                                        val col = gridMetrics.hitTestColumn(contentX)
                                                        if (col in 0 until BYTES_PER_ROW) {
                                                            val absOff = row * BYTES_PER_ROW.toLong() + col.toLong()
                                                            if (absOff < totalBytes) {
                                                                onSelectByteOffset(absOff)
                                                            }
                                                        }
                                                    }
                                                }
                                            },
                                    ) {
                                        // Permanent non-intercepting semantic anchor for byte 0 (never mounts/unmounts during scroll,
                                        // avoiding Dialog shadow invalidation; clicks fall through directly to detectTapGestures).
                                        if (totalBytes > 0L) {
                                            Box(
                                                modifier = Modifier
                                                    .offset {
                                                        IntOffset(
                                                            x = gridMetrics.hexCell0LeftPx.roundToInt(),
                                                            y = 0,
                                                        )
                                                    }
                                                    .width(gridMetrics.hexCellWidthDp)
                                                    .height(gridMetrics.rowHeightDp)
                                                    .testTag("hex_cell_0"),
                                            )
                                        }
                                    }

                                    // Layer 3: Interactive right-edge virtual scrollbar for fast large-file scrubbing
                                    if (maxScrollYPx > 0.0) {
                                        HexVirtualScrollbar(
                                            scrollYPxProvider = { scrollYPx },
                                            maxScrollYPxProvider = { maxScrollYPx },
                                            viewportHeightPxProvider = { viewportHeightPx },
                                            contentHeightPxProvider = {
                                                totalRows.toDouble() * gridMetrics.rowHeightPx.toDouble()
                                            },
                                            onScrubToScrollY = { targetY ->
                                                scrollYPx = targetY.coerceIn(0.0, maxScrollYPx)
                                            },
                                            modifier = Modifier
                                                .align(Alignment.CenterEnd)
                                                .fillMaxHeight()
                                                .testTag("hex_virtual_scrollbar"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 5. Optional Touch-friendly Hex Keypad + ASCII Overwrite Strip
                if (showKeypad) {
                    FluentHorizontalDivider()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.layerChrome)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // Row 1: 0..7 + navigation/nibble indicator
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            val row1 = listOf("0", "1", "2", "3", "4", "5", "6", "7")
                            row1.forEachIndexed { idx, label ->
                                HexKeypadButton(
                                    label = label,
                                    enabled = !isReadOnly,
                                    onClick = { applyNibbleAtCursor(idx) },
                                    modifier = Modifier.testTag("hex_key_$label"),
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            FluentButton(
                                label = "← 字节",
                                enabled = cursorOffset > 0L,
                                onClick = { focusOffset(cursorOffset - 1L) },
                            )
                            FluentButton(
                                label = "字节 →",
                                enabled = totalBytes > 0L && cursorOffset + 1L < totalBytes,
                                onClick = { focusOffset(cursorOffset + 1L) },
                            )
                            FluentBadge(
                                text = if (editingHighNibble) "高半字节 (Hi)" else "低半字节 (Lo)",
                                background = colors.accentSubtle,
                                foreground = colors.accent,
                            )
                        }
                        // Row 2: 8..F + quick ASCII overwrite bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            val row2 = listOf("8", "9", "A", "B", "C", "D", "E", "F")
                            row2.forEachIndexed { idx, label ->
                                HexKeypadButton(
                                    label = label,
                                    enabled = !isReadOnly,
                                    onClick = { applyNibbleAtCursor(idx + 8) },
                                    modifier = Modifier.testTag("hex_key_$label"),
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            FluentTextBox(
                                value = asciiOverwriteInput,
                                onValueChange = { asciiOverwriteInput = it },
                                placeholder = "ASCII 原地覆写…",
                                monospace = true,
                                modifier = Modifier.width(156.dp),
                                inputModifier = Modifier.testTag("hex_ascii_input"),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(
                                    onDone = { applyAsciiTextAtCursor() },
                                ),
                            )
                            FluentButton(
                                label = "写入 ASCII",
                                enabled = !isReadOnly && asciiOverwriteInput.isNotEmpty(),
                                onClick = ::applyAsciiTextAtCursor,
                                modifier = Modifier.testTag("hex_ascii_apply_btn"),
                            )
                        }
                    }
                }

                FluentHorizontalDivider()

                // 6. Bottom Data Inspector Bar (LE / BE real-time decoder)
                HexDataInspectorBar(
                    inspected = inspected,
                    endianness = endianness,
                    onToggleEndianness = {
                        endianness = if (endianness == HexEndianness.LITTLE_ENDIAN) {
                            HexEndianness.BIG_ENDIAN
                        } else {
                            HexEndianness.LITTLE_ENDIAN
                        }
                    },
                    onCopyField = { label, value ->
                        onCopyText(label, value)
                        showStatus("已复制 $label: $value")
                    },
                )
            }
        }
    }

    if (showUnsavedConfirm) {
        FluentDialog(
            title = "存在未保存的二进制补丁",
            onDismissRequest = { showUnsavedConfirm = false },
            confirmLabel = if (isReadOnlyMount) "放弃并关闭" else "原地保存并关闭",
            confirmVariant = if (isReadOnlyMount) FluentButtonVariant.DANGER else FluentButtonVariant.ACCENT,
            dismissLabel = "继续编辑",
            onConfirm = {
                showUnsavedConfirm = false
                if (isReadOnlyMount) {
                    onDismiss()
                } else {
                    performSave(closeAfterSave = true)
                }
            },
            minWidth = 380.dp,
            maxWidth = 480.dp,
        ) {
            BasicText(
                text = "当前文件有 $dirtyCount 个字节的未保存原地覆写补丁。是否立即保存？",
                style = typography.body.copy(color = colors.textPrimary),
            )
            if (!isReadOnlyMount) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    FluentButton(
                        label = "不保存，直接放弃",
                        variant = FluentButtonVariant.DANGER,
                        onClick = {
                            showUnsavedConfirm = false
                            onDismiss()
                        },
                        modifier = Modifier.testTag("hex_unsaved_discard_btn"),
                    )
                }
            }
        }
    }
}

@Composable
private fun HexViewportRangeLabel(
    totalBytes: Long,
    rowHeightPx: Double,
    textSizePx: Float,
    textColorArgb: Int,
    scrollYPxProvider: () -> Double,
    viewportHeightPxProvider: () -> Float,
    isScrollingProvider: () -> Boolean,
) {
    val paint = remember(textSizePx, textColorArgb) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = textSizePx
            color = textColorArgb
            textAlign = Paint.Align.LEFT
        }
    }
    val baselineOffset = remember(paint) {
        val fm = paint.fontMetrics
        -(fm.ascent + fm.descent) * 0.5f
    }

    fun formatCurrentSummary(): String {
        val totalRows = HexVirtualScrollMath.totalRows(totalBytes, BYTES_PER_ROW)
        val scrollY = scrollYPxProvider()
        val viewH = viewportHeightPxProvider().toDouble().coerceAtLeast(rowHeightPx)
        val range = HexVirtualScrollMath.visibleRowRange(scrollY, viewH, rowHeightPx, totalRows)
        val startOff = if (range.isEmpty()) 0L else range.first * BYTES_PER_ROW.toLong()
        val endOff = if (range.isEmpty()) 0L else minOf(totalBytes, (range.last + 1L) * BYTES_PER_ROW.toLong())
        val maxY = HexVirtualScrollMath.maxScrollYPx(totalRows, rowHeightPx, viewH)
        val pct = (HexVirtualScrollMath.scrollFraction(scrollY, maxY) * 100f).roundToInt()
        return "可见 0x${startOff.toString(16).uppercase(Locale.US)}–0x${endOff.toString(16).uppercase(Locale.US)} · $pct%"
    }

    var cachedIdleSummary by remember(totalBytes, rowHeightPx) { mutableStateOf("") }
    if (!isScrollingProvider()) {
        cachedIdleSummary = formatCurrentSummary()
    }
    val labelForSemantics = cachedIdleSummary

    // Hardware-isolated fixed-size drawBehind: 0 recompositions, 0 relayouts & 0 semantics churn during 120Hz fling
    Box(
        modifier = Modifier
            .width(230.dp)
            .height(20.dp)
            .testTag("hex_viewport_range_label")
            .semantics { text = AnnotatedString(labelForSemantics) }
            .graphicsLayer()
            .drawBehind {
                val nc = drawContext.canvas.nativeCanvas
                nc.drawText(formatCurrentSummary(), 0f, size.height * 0.5f + baselineOffset, paint)
            },
    )
}

@Composable
private fun HexVirtualScrollbar(
    scrollYPxProvider: () -> Double,
    maxScrollYPxProvider: () -> Double,
    viewportHeightPxProvider: () -> Float,
    contentHeightPxProvider: () -> Double,
    onScrubToScrollY: (Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val latestOnScrub by rememberUpdatedState(onScrubToScrollY)
    val thumbColorArgb = colors.textSecondary.copy(alpha = 0.42f).toArgb()
    val trackColorArgb = colors.strokeDefault.copy(alpha = 0.25f).toArgb()
    val thumbPaint = remember(thumbColorArgb) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = thumbColorArgb
        }
    }
    val trackPaint = remember(trackColorArgb) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = trackColorArgb
        }
    }
    val density = LocalDensity.current
    val thumbWidthPx = remember(density) { with(density) { 5.dp.toPx() } }
    val minThumbHeightPx = remember(density) { with(density) { 36.dp.toPx() } }
    val marginPx = remember(density) { with(density) { 4.dp.toPx() } }

    fun scrubFromPointerY(pointerY: Float, trackHeight: Float) {
        val maxScroll = maxScrollYPxProvider()
        if (maxScroll <= 0.0 || trackHeight <= marginPx * 2f) return
        val contentH = contentHeightPxProvider().coerceAtLeast(trackHeight.toDouble())
        val thumbH = ((trackHeight.toDouble() / contentH) * trackHeight.toDouble())
            .toFloat()
            .coerceIn(minThumbHeightPx, (trackHeight - marginPx * 2f).coerceAtLeast(minThumbHeightPx))
        val usable = (trackHeight - marginPx * 2f - thumbH).coerceAtLeast(1f)
        val frac = ((pointerY - marginPx - thumbH * 0.5f) / usable).coerceIn(0f, 1f)
        latestOnScrub(frac.toDouble() * maxScroll)
    }

    Box(
        modifier = modifier
            .width(18.dp)
            .graphicsLayer()
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    scrubFromPointerY(pos.y, size.height.toFloat())
                }
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, _ ->
                    change.consume()
                    scrubFromPointerY(change.position.y, size.height.toFloat())
                }
            }
            .drawBehind {
                val trackH = size.height
                val maxScroll = maxScrollYPxProvider()
                if (trackH <= marginPx * 2f || maxScroll <= 0.0) return@drawBehind
                val scrollY = scrollYPxProvider()
                val viewH = viewportHeightPxProvider().toDouble().coerceAtLeast(1.0)
                val contentH = contentHeightPxProvider().coerceAtLeast(viewH)
                val thumbH = ((viewH / contentH) * trackH.toDouble())
                    .toFloat()
                    .coerceIn(minThumbHeightPx, (trackH - marginPx * 2f).coerceAtLeast(minThumbHeightPx))
                val usable = (trackH - marginPx * 2f - thumbH).coerceAtLeast(0f)
                val frac = HexVirtualScrollMath.scrollFraction(scrollY, maxScroll)
                val thumbTop = marginPx + usable * frac
                val left = size.width - marginPx - thumbWidthPx
                val right = size.width - marginPx
                val radius = thumbWidthPx * 0.5f

                val nc = drawContext.canvas.nativeCanvas
                nc.drawRoundRect(left, marginPx, right, trackH - marginPx, radius, radius, trackPaint)
                nc.drawRoundRect(left, thumbTop, right, thumbTop + thumbH, radius, radius, thumbPaint)
            },
    )
}

private fun drawHexViewport(
    nc: android.graphics.Canvas,
    viewportWidth: Float,
    viewportHeight: Float,
    scrollX: Float,
    scrollY: Double,
    totalBytes: Long,
    chunkCache: HexChunkCache,
    dirtySnapshot: NavigableMap<Long, Byte>,
    metrics: HexGridMetrics,
    paints: HexGridPaints,
    glyphAtlas: HexGlyphAtlas?,
    curOffset: Long,
    editHi: Boolean,
    match: HexSearchMatch?,
) {
    val totalRows = HexVirtualScrollMath.totalRows(totalBytes, BYTES_PER_ROW)
    if (totalRows <= 0L || viewportHeight <= 0f) return
    val rowH = metrics.rowHeightPx
    val rowHDouble = rowH.toDouble()
    val visibleRows = HexVirtualScrollMath.visibleRowRange(scrollY, viewportHeight.toDouble(), rowHDouble, totalRows)
    if (visibleRows.isEmpty()) return

    val matchStart = match?.offset ?: -1L
    val matchEnd = if (match != null) match.offset + match.length.toLong() else -1L
    val charW = metrics.singleHexCharWidthPx
    val rowBgWidth = maxOf(viewportWidth + scrollX, metrics.asciiStartPx + BYTES_PER_ROW * charW + metrics.paddingHPx)
    val firstAbsOff = visibleRows.first * BYTES_PER_ROW.toLong()
    val lastAbsEnd = minOf(totalBytes, (visibleRows.last + 1L) * BYTES_PER_ROW.toLong())
    val hasDirtyInViewport = dirtySnapshot.isNotEmpty() &&
        dirtySnapshot.subMap(firstAbsOff, true, lastAbsEnd, false).isNotEmpty()

    nc.save()
    nc.translate(-scrollX, 0f)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && glyphAtlas != null) {
        drawHexViewportGlyphBatched(
            nc = nc,
            visibleRows = visibleRows,
            scrollY = scrollY,
            totalBytes = totalBytes,
            chunkCache = chunkCache,
            dirtySnapshot = dirtySnapshot,
            hasDirtyInViewport = hasDirtyInViewport,
            rowBgWidth = rowBgWidth,
            metrics = metrics,
            paints = paints,
            atlas = glyphAtlas,
            curOffset = curOffset,
            editHi = editHi,
            matchStart = matchStart,
            matchEnd = matchEnd,
        )
    } else {
        var cachedChunkIdx = -1L
        var cachedChunkBytes: ByteArray? = null
        val chunkSize = chunkCache.chunkSizeBytes.toLong()

        for (row in visibleRows) {
            val rowAbsOffset = row * BYTES_PER_ROW.toLong()
            val rowByteCount = minOf(BYTES_PER_ROW.toLong(), totalBytes - rowAbsOffset).toInt()
            if (rowByteCount <= 0) break
            val chunkIdx = rowAbsOffset / chunkSize
            if (chunkIdx != cachedChunkIdx) {
                cachedChunkIdx = chunkIdx
                cachedChunkBytes = chunkCache.getChunk(chunkIdx)
            }
            val rowTopPx = HexVirtualScrollMath.rowTopInViewportPx(row, rowHDouble, scrollY)
            nc.save()
            nc.translate(0f, rowTopPx)
            drawHexSingleRowFallback(
                nc = nc,
                rowBgWidth = rowBgWidth,
                rowAbsOffset = rowAbsOffset,
                rowByteCount = rowByteCount,
                chunkBytes = cachedChunkBytes,
                inChunkRowStart = (rowAbsOffset - chunkIdx * chunkSize).toInt(),
                dirtySnapshot = dirtySnapshot,
                hasDirtyInViewport = hasDirtyInViewport,
                metrics = metrics,
                paints = paints,
                curOffset = curOffset,
                editHi = editHi,
                matchStart = matchStart,
                matchEnd = matchEnd,
            )
            nc.restore()
        }
    }

    nc.restore()
}

@RequiresApi(Build.VERSION_CODES.S)
private fun drawHexViewportGlyphBatched(
    nc: android.graphics.Canvas,
    visibleRows: LongRange,
    scrollY: Double,
    totalBytes: Long,
    chunkCache: HexChunkCache,
    dirtySnapshot: NavigableMap<Long, Byte>,
    hasDirtyInViewport: Boolean,
    rowBgWidth: Float,
    metrics: HexGridMetrics,
    paints: HexGridPaints,
    atlas: HexGlyphAtlas,
    curOffset: Long,
    editHi: Boolean,
    matchStart: Long,
    matchEnd: Long,
) {
    val rowH = metrics.rowHeightPx
    val rowHDouble = rowH.toDouble()
    val charW = metrics.singleHexCharWidthPx
    val addrWidth = metrics.addressWidthChars
    val paddingH = metrics.paddingHPx
    val hexTextLeft = metrics.hexCellTextLeftPx
    val asciiLeftArr = metrics.asciiCellLeftPx
    val hexGlyphIds = atlas.hexDigitGlyphIds
    val hexOffsetX = atlas.hexDigitOffsetX
    val asciiGlyphIds = atlas.asciiGlyphIds
    val asciiOffsetX = atlas.asciiOffsetX
    val dotGid = atlas.dotGlyphId
    val dotOffX = atlas.dotOffsetX
    val sameFontForDot = atlas.sameFontForDot

    val secondaryBatch = paints.secondaryGlyphBatch.apply { reset() }
    val primaryBatch = paints.primaryGlyphBatch.apply { reset() }
    val disabledBatch = paints.disabledGlyphBatch.apply { reset() }
    val dotFallbackBatch = paints.dotFallbackGlyphBatch.apply { reset() }

    val chunkSize = chunkCache.chunkSizeBytes.toLong()
    var cachedChunkIdx = -1L
    var cachedChunkBytes: ByteArray? = null

    for (row in visibleRows) {
        val rowAbsOffset = row * BYTES_PER_ROW.toLong()
        val rowByteCount = minOf(BYTES_PER_ROW.toLong(), totalBytes - rowAbsOffset).toInt()
        if (rowByteCount <= 0) break

        val chunkIdx = rowAbsOffset / chunkSize
        if (chunkIdx != cachedChunkIdx) {
            cachedChunkIdx = chunkIdx
            cachedChunkBytes = chunkCache.getChunk(chunkIdx)
        }
        val chunkBytes = cachedChunkBytes
        val inChunkRowStart = (rowAbsOffset - chunkIdx * chunkSize).toInt()
        val rowTopPx = HexVirtualScrollMath.rowTopInViewportPx(row, rowHDouble, scrollY)
        val baselineY = rowTopPx + metrics.rowBaselineY
        val rowContainsCursor = curOffset >= rowAbsOffset && curOffset < rowAbsOffset + rowByteCount.toLong()

        if (rowContainsCursor) {
            paints.fillPaint.color = paints.rowHoverArgb
            nc.drawRect(0f, rowTopPx, rowBgWidth, rowTopPx + rowH, paints.fillPaint)
            formatOffsetChars(rowAbsOffset, addrWidth, paints.addrChars)
            paints.monoLeftBoldPaint.color = paints.accentArgb
            nc.drawText(paints.addrChars, 0, addrWidth, paddingH, baselineY, paints.monoLeftBoldPaint)
        } else {
            var v = rowAbsOffset
            for (i in (addrWidth - 1) downTo 0) {
                val digit = (v and 0x0FL).toInt()
                secondaryBatch.add(hexGlyphIds[digit], paddingH + i * charW + hexOffsetX[digit], baselineY)
                v = v ushr 4
            }
        }

        if (chunkBytes == null) {
            // Chunk still loading asynchronously on Dispatchers.IO (~0.5ms); show subtle placeholder dots
            val dotTarget = if (sameFontForDot) disabledBatch else dotFallbackBatch
            for (col in 0 until rowByteCount) {
                val hx = hexTextLeft[col]
                dotTarget.add(dotGid, hx + dotOffX, baselineY)
                dotTarget.add(dotGid, hx + charW + dotOffX, baselineY)
                dotTarget.add(dotGid, asciiLeftArr[col] + dotOffX, baselineY)
            }
            continue
        }

        var specialMask = 0
        for (col in 0 until rowByteCount) {
            val inChunkIdx = inChunkRowStart + col
            if (inChunkIdx !in chunkBytes.indices) break
            val absOff = rowAbsOffset + col.toLong()
            val patched = if (hasDirtyInViewport) dirtySnapshot[absOff] else null
            val byteVal = (patched ?: chunkBytes[inChunkIdx]).toInt() and 0xFF
            val isSelected = absOff == curOffset
            val isDirty = patched != null
            val isMatch = matchStart >= 0L && absOff >= matchStart && absOff < matchEnd

            if (isSelected || isDirty || isMatch) {
                specialMask = specialMask or (1 shl col)
                continue
            }

            val hi = byteVal ushr 4
            val lo = byteVal and 0x0F
            val hx = hexTextLeft[col]
            val hexTarget = if (byteVal == 0) disabledBatch else primaryBatch
            hexTarget.add(hexGlyphIds[hi], hx + hexOffsetX[hi], baselineY)
            hexTarget.add(hexGlyphIds[lo], hx + charW + hexOffsetX[lo], baselineY)

            val ax = asciiLeftArr[col]
            if (byteVal in 0x21..0x7E) {
                val aIdx = byteVal - 0x20
                val aGid = asciiGlyphIds[aIdx]
                if (aGid != 0) {
                    primaryBatch.add(aGid, ax + asciiOffsetX[aIdx], baselineY)
                } else {
                    paints.monoLeftPaint.color = paints.textPrimaryArgb
                    nc.drawText(ASCII_CHAR_STRINGS[byteVal], ax, baselineY, paints.monoLeftPaint)
                }
            } else if (byteVal != 0x20) {
                val dotTarget = if (sameFontForDot) disabledBatch else dotFallbackBatch
                dotTarget.add(dotGid, ax + dotOffX, baselineY)
            }
        }

        if (specialMask != 0) {
            drawHexSpecialCellsForRow(
                nc = nc,
                rowTopPx = rowTopPx,
                baselineY = baselineY,
                rowAbsOffset = rowAbsOffset,
                rowByteCount = rowByteCount,
                specialMask = specialMask,
                chunkBytes = chunkBytes,
                inChunkRowStart = inChunkRowStart,
                dirtySnapshot = dirtySnapshot,
                hasDirtyInViewport = hasDirtyInViewport,
                metrics = metrics,
                paints = paints,
                curOffset = curOffset,
                editHi = editHi,
                matchStart = matchStart,
                matchEnd = matchEnd,
            )
        }
    }

    val glyphPaint = paints.monoLeftPaint
    if (secondaryBatch.count > 0) {
        glyphPaint.color = paints.textSecondaryArgb
        nc.drawGlyphs(secondaryBatch.glyphIds, 0, secondaryBatch.positions, 0, secondaryBatch.count, atlas.primaryFont, glyphPaint)
    }
    if (primaryBatch.count > 0) {
        glyphPaint.color = paints.textPrimaryArgb
        nc.drawGlyphs(primaryBatch.glyphIds, 0, primaryBatch.positions, 0, primaryBatch.count, atlas.primaryFont, glyphPaint)
    }
    if (disabledBatch.count > 0) {
        glyphPaint.color = paints.textDisabledArgb
        nc.drawGlyphs(disabledBatch.glyphIds, 0, disabledBatch.positions, 0, disabledBatch.count, atlas.primaryFont, glyphPaint)
    }
    if (dotFallbackBatch.count > 0) {
        glyphPaint.color = paints.textDisabledArgb
        nc.drawGlyphs(dotFallbackBatch.glyphIds, 0, dotFallbackBatch.positions, 0, dotFallbackBatch.count, atlas.dotFont, glyphPaint)
    }
}

private fun drawHexSpecialCellsForRow(
    nc: android.graphics.Canvas,
    rowTopPx: Float,
    baselineY: Float,
    rowAbsOffset: Long,
    rowByteCount: Int,
    specialMask: Int,
    chunkBytes: ByteArray,
    inChunkRowStart: Int,
    dirtySnapshot: NavigableMap<Long, Byte>,
    hasDirtyInViewport: Boolean,
    metrics: HexGridMetrics,
    paints: HexGridPaints,
    curOffset: Long,
    editHi: Boolean,
    matchStart: Long,
    matchEnd: Long,
) {
    val corner = metrics.cellCornerPx
    val asciiCorner = corner * 0.5f
    val charW = metrics.singleHexCharWidthPx
    val cellTop = rowTopPx + metrics.cellTopPx
    val cellBottom = cellTop + metrics.cellHeightPx
    val underlineY = baselineY + metrics.strokeWidthPx * 2.2f

    for (col in 0 until rowByteCount) {
        if ((specialMask and (1 shl col)) == 0) continue
        val inChunkIdx = inChunkRowStart + col
        if (inChunkIdx !in chunkBytes.indices) continue
        val absOff = rowAbsOffset + col.toLong()
        val patched = if (hasDirtyInViewport) dirtySnapshot[absOff] else null
        val byteVal = (patched ?: chunkBytes[inChunkIdx]).toInt() and 0xFF
        val isSelected = absOff == curOffset
        val isDirty = patched != null
        val isMatch = matchStart >= 0L && absOff >= matchStart && absOff < matchEnd

        val hexLeft = metrics.hexCellLeftPx[col]
        val hexRight = hexLeft + metrics.hexCellWidthPx
        val hexCenterX = metrics.hexCellCenterPx[col]

        if (isSelected) {
            paints.fillPaint.color = paints.accentArgb
            nc.drawRoundRect(hexLeft, cellTop, hexRight, cellBottom, corner, corner, paints.fillPaint)
            paints.strokePaint.color = paints.strokeFocusArgb
            nc.drawRoundRect(hexLeft, cellTop, hexRight, cellBottom, corner, corner, paints.strokePaint)
        } else if (isMatch) {
            paints.fillPaint.color = paints.accentSubtleArgb
            nc.drawRoundRect(hexLeft, cellTop, hexRight, cellBottom, corner, corner, paints.fillPaint)
        } else if (isDirty) {
            paints.fillPaint.color = paints.dangerBgArgb
            nc.drawRoundRect(hexLeft, cellTop, hexRight, cellBottom, corner, corner, paints.fillPaint)
            paints.strokePaint.color = paints.dangerBorderArgb
            nc.drawRoundRect(hexLeft, cellTop, hexRight, cellBottom, corner, corner, paints.strokePaint)
        }

        val hexBold = paints.monoCenterBoldPaint
        hexBold.color = when {
            isSelected -> paints.onAccentArgb
            isDirty -> paints.dangerFgArgb
            byteVal == 0 -> paints.textDisabledArgb
            else -> paints.textPrimaryArgb
        }
        nc.drawText(HEX_BYTE_STRINGS[byteVal], hexCenterX, baselineY, hexBold)

        if (isSelected) {
            val ulStart = if (editHi) hexCenterX - charW else hexCenterX
            paints.underlinePaint.color = paints.onAccentArgb
            nc.drawLine(ulStart, underlineY, ulStart + charW, underlineY, paints.underlinePaint)
        }

        val asciiLeft = metrics.asciiCellLeftPx[col]
        val asciiRight = asciiLeft + metrics.asciiCellWidthPx
        val asciiCenterX = metrics.asciiCellCenterPx[col]

        if (isSelected) {
            paints.fillPaint.color = paints.accentArgb
            nc.drawRoundRect(asciiLeft, cellTop, asciiRight, cellBottom, asciiCorner, asciiCorner, paints.fillPaint)
        } else if (isMatch) {
            paints.fillPaint.color = paints.accentSubtleArgb
            nc.drawRoundRect(asciiLeft, cellTop, asciiRight, cellBottom, asciiCorner, asciiCorner, paints.fillPaint)
        } else if (isDirty) {
            paints.fillPaint.color = paints.dangerBgArgb
            nc.drawRoundRect(asciiLeft, cellTop, asciiRight, cellBottom, asciiCorner, asciiCorner, paints.fillPaint)
        }

        val asciiBold = paints.monoCenterBoldPaint
        asciiBold.color = when {
            isSelected -> paints.onAccentArgb
            isDirty -> paints.dangerFgArgb
            byteVal in 0x20..0x7E -> paints.textPrimaryArgb
            else -> paints.textDisabledArgb
        }
        nc.drawText(ASCII_CHAR_STRINGS[byteVal], asciiCenterX, baselineY, asciiBold)
    }
}

/**
 * Direct row-batched `drawText` fallback for API 29-30 (no RenderNode caching).
 */
private fun drawHexSingleRowFallback(
    nc: android.graphics.Canvas,
    rowBgWidth: Float,
    rowAbsOffset: Long,
    rowByteCount: Int,
    chunkBytes: ByteArray?,
    inChunkRowStart: Int,
    dirtySnapshot: NavigableMap<Long, Byte>,
    hasDirtyInViewport: Boolean,
    metrics: HexGridMetrics,
    paints: HexGridPaints,
    curOffset: Long,
    editHi: Boolean,
    matchStart: Long,
    matchEnd: Long,
) {
    val rowH = metrics.rowHeightPx
    val baselineY = metrics.rowBaselineY
    val rowContainsCursor = curOffset >= rowAbsOffset && curOffset < rowAbsOffset + rowByteCount.toLong()

    if (rowContainsCursor) {
        paints.fillPaint.color = paints.rowHoverArgb
        nc.drawRect(0f, 0f, rowBgWidth, rowH, paints.fillPaint)
    }

    formatOffsetChars(rowAbsOffset, metrics.addressWidthChars, paints.addrChars)
    val addrPaint = if (rowContainsCursor) {
        paints.monoLeftBoldPaint.apply { color = paints.accentArgb }
    } else {
        paints.monoLeftPaint.apply { color = paints.textSecondaryArgb }
    }
    nc.drawText(paints.addrChars, 0, metrics.addressWidthChars, metrics.paddingHPx, baselineY, addrPaint)

    if (chunkBytes == null) {
        val hexDim = paints.hexDimBuf
        val asciiDim = paints.asciiDimBuf
        hexDim.fill(' ')
        asciiDim.fill(' ')
        for (col in 0 until rowByteCount) {
            val pos = HexGridMetrics.hexCharPosForCol(col)
            hexDim[pos] = '·'
            hexDim[pos + 1] = '·'
            asciiDim[col] = '·'
        }
        paints.monoLeftPaint.color = paints.textDisabledArgb
        nc.drawText(hexDim, 0, HEX_LINE_CHARS, metrics.hexStartPx, baselineY, paints.monoLeftPaint)
        nc.drawText(asciiDim, 0, rowByteCount, metrics.asciiStartPx, baselineY, paints.monoLeftPaint)
        return
    }

    val hexNormal = paints.hexNormalBuf
    val hexDim = paints.hexDimBuf
    val asciiNormal = paints.asciiNormalBuf
    val asciiDim = paints.asciiDimBuf
    hexNormal.fill(' ')
    hexDim.fill(' ')
    asciiNormal.fill(' ')
    asciiDim.fill(' ')
    var hasHexNormal = false
    var hasHexDim = false
    var hasAsciiNormal = false
    var hasAsciiDim = false
    var specialMask = 0

    for (col in 0 until rowByteCount) {
        val inChunkIdx = inChunkRowStart + col
        if (inChunkIdx !in chunkBytes.indices) break
        val absOff = rowAbsOffset + col.toLong()
        val patched = if (hasDirtyInViewport) dirtySnapshot[absOff] else null
        val byteVal = (patched ?: chunkBytes[inChunkIdx]).toInt() and 0xFF
        val isSelected = absOff == curOffset
        val isDirty = patched != null
        val isMatch = matchStart >= 0L && absOff >= matchStart && absOff < matchEnd

        if (isSelected || isDirty || isMatch) {
            specialMask = specialMask or (1 shl col)
            continue
        }

        val pos = HexGridMetrics.hexCharPosForCol(col)
        val hiCh = HEX_DIGITS[byteVal ushr 4]
        val loCh = HEX_DIGITS[byteVal and 0x0F]
        if (byteVal == 0) {
            hexDim[pos] = hiCh
            hexDim[pos + 1] = loCh
            hasHexDim = true
        } else {
            hexNormal[pos] = hiCh
            hexNormal[pos + 1] = loCh
            hasHexNormal = true
        }

        if (byteVal in 0x20..0x7E) {
            asciiNormal[col] = byteVal.toChar()
            hasAsciiNormal = true
        } else {
            asciiDim[col] = '·'
            hasAsciiDim = true
        }
    }

    val leftPaint = paints.monoLeftPaint
    if (hasHexNormal) {
        leftPaint.color = paints.textPrimaryArgb
        nc.drawText(hexNormal, 0, HEX_LINE_CHARS, metrics.hexStartPx, baselineY, leftPaint)
    }
    if (hasHexDim) {
        leftPaint.color = paints.textDisabledArgb
        nc.drawText(hexDim, 0, HEX_LINE_CHARS, metrics.hexStartPx, baselineY, leftPaint)
    }
    if (hasAsciiNormal) {
        leftPaint.color = paints.textPrimaryArgb
        nc.drawText(asciiNormal, 0, rowByteCount, metrics.asciiStartPx, baselineY, leftPaint)
    }
    if (hasAsciiDim) {
        leftPaint.color = paints.textDisabledArgb
        nc.drawText(asciiDim, 0, rowByteCount, metrics.asciiStartPx, baselineY, leftPaint)
    }

    if (specialMask != 0) {
        drawHexSpecialCellsForRow(
            nc = nc,
            rowTopPx = 0f,
            baselineY = baselineY,
            rowAbsOffset = rowAbsOffset,
            rowByteCount = rowByteCount,
            specialMask = specialMask,
            chunkBytes = chunkBytes,
            inChunkRowStart = inChunkRowStart,
            dirtySnapshot = dirtySnapshot,
            hasDirtyInViewport = hasDirtyInViewport,
            metrics = metrics,
            paints = paints,
            curOffset = curOffset,
            editHi = editHi,
            matchStart = matchStart,
            matchEnd = matchEnd,
        )
    }
}

@Composable
private fun HexKeypadButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerMedium)
    Box(
        modifier = modifier
            .size(width = 38.dp, height = 32.dp)
            .clip(shape)
            .background(if (enabled) colors.layerCard else colors.layerSubChrome)
            .border(FluentTokens.StrokeWidth, colors.strokeControl, shape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            style = typography.monoBody.copy(
                color = if (enabled) colors.textPrimary else colors.textDisabled,
                fontWeight = FontWeight.SemiBold,
            ),
        )
    }
}

@Composable
private fun HexDataInspectorBar(
    inspected: HexInspectedValues?,
    endianness: HexEndianness,
    onToggleEndianness: () -> Unit,
    onCopyField: (label: String, value: String) -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hex_inspector_bar")
            .background(colors.layerSubChrome)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FluentButton(
            label = endianness.label,
            variant = FluentButtonVariant.STANDARD,
            active = true,
            onClick = onToggleEndianness,
            modifier = Modifier.testTag("hex_endian_toggle"),
        )

        if (inspected == null) {
            BasicText(
                text = "Data Inspector: 无可用字节",
                style = typography.monoCaption.copy(color = colors.textSecondary),
            )
        } else {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                InspectorChip(
                    label = "Offset",
                    value = "0x${inspected.offset.toString(16).uppercase(Locale.US)} (${inspected.offset})",
                    onClick = { onCopyField("Offset", "0x${inspected.offset.toString(16).uppercase(Locale.US)}") },
                )
                InspectorChip(
                    label = "Bin",
                    value = inspected.binaryBits,
                    onClick = { onCopyField("Bin", inspected.binaryBits) },
                )
                InspectorChip(
                    label = "Int8 / U8",
                    value = "${inspected.int8} / ${inspected.uint8}",
                    onClick = { onCopyField("UInt8", inspected.uint8) },
                )
                InspectorChip(
                    label = "Int16 / U16",
                    value = if (inspected.int16 != null) "${inspected.int16} / ${inspected.uint16}" else "—",
                    onClick = { inspected.uint16?.let { onCopyField("UInt16", it) } },
                )
                InspectorChip(
                    label = "Int32 / U32",
                    value = if (inspected.int32 != null) "${inspected.int32} / ${inspected.uint32}" else "—",
                    onClick = { inspected.int32?.let { onCopyField("Int32", it) } },
                    modifier = Modifier.testTag("hex_inspector_i32"),
                )
                InspectorChip(
                    label = "Int64",
                    value = inspected.int64 ?: "—",
                    onClick = { inspected.int64?.let { onCopyField("Int64", it) } },
                )
                InspectorChip(
                    label = "Float32",
                    value = inspected.float32 ?: "—",
                    onClick = { inspected.float32?.let { onCopyField("Float32", it) } },
                )
                InspectorChip(
                    label = "UTF-8",
                    value = inspected.utf8Char,
                    onClick = { onCopyField("UTF-8", inspected.utf8Snippet) },
                )
            }
        }
    }
}

@Composable
private fun InspectorChip(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerSmall)
    Column(
        modifier = modifier
            .widthIn(min = 64.dp)
            .clip(shape)
            .background(colors.layerCard)
            .border(FluentTokens.StrokeWidth, colors.strokeDefault, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        BasicText(
            text = label,
            style = typography.micro.copy(color = colors.textSecondary),
            maxLines = 1,
        )
        BasicText(
            text = value,
            style = typography.monoCaption.copy(
                color = colors.textPrimary,
                fontWeight = FontWeight.Medium,
            ),
            maxLines = 1,
        )
    }
}

private fun handleHexGridKeyEvent(
    key: Key,
    cursorOffset: Long,
    totalBytes: Long,
    pageSize: Int,
    onMoveCursor: (Long) -> Unit,
    onInputNibble: (Int) -> Unit,
    onToggleNibble: () -> Unit,
): Boolean {
    if (totalBytes <= 0L) return false
    val maxOff = totalBytes - 1L
    when (key) {
        Key.DirectionLeft -> {
            onMoveCursor((cursorOffset - 1L).coerceAtLeast(0L))
            return true
        }
        Key.DirectionRight -> {
            onMoveCursor((cursorOffset + 1L).coerceAtMost(maxOff))
            return true
        }
        Key.DirectionUp -> {
            onMoveCursor((cursorOffset - BYTES_PER_ROW.toLong()).coerceAtLeast(0L))
            return true
        }
        Key.DirectionDown -> {
            onMoveCursor((cursorOffset + BYTES_PER_ROW.toLong()).coerceAtMost(maxOff))
            return true
        }
        Key.PageUp -> {
            onMoveCursor((cursorOffset - pageSize.toLong()).coerceAtLeast(0L))
            return true
        }
        Key.PageDown -> {
            onMoveCursor((cursorOffset + pageSize.toLong()).coerceAtMost(maxOff))
            return true
        }
        Key.MoveHome -> {
            onMoveCursor(0L)
            return true
        }
        Key.MoveEnd -> {
            onMoveCursor(maxOff)
            return true
        }
        Key.Tab -> {
            onToggleNibble()
            return true
        }
        else -> Unit
    }

    val nibble = when (key) {
        Key.Zero, Key.NumPad0 -> 0
        Key.One, Key.NumPad1 -> 1
        Key.Two, Key.NumPad2 -> 2
        Key.Three, Key.NumPad3 -> 3
        Key.Four, Key.NumPad4 -> 4
        Key.Five, Key.NumPad5 -> 5
        Key.Six, Key.NumPad6 -> 6
        Key.Seven, Key.NumPad7 -> 7
        Key.Eight, Key.NumPad8 -> 8
        Key.Nine, Key.NumPad9 -> 9
        Key.A -> 10
        Key.B -> 11
        Key.C -> 12
        Key.D -> 13
        Key.E -> 14
        Key.F -> 15
        else -> -1
    }
    if (nibble >= 0) {
        onInputNibble(nibble)
        return true
    }
    return false
}
