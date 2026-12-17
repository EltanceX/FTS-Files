package io.github.eltancex.ftsfilemanager.ui.viewer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.ui.explorer.trackpadUnpressedMouseScroll
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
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
import io.github.eltancex.ftsfilemanager.viewer.PdfDocumentSession
import io.github.eltancex.ftsfilemanager.viewer.PdfOpenOutcome
import io.github.eltancex.ftsfilemanager.viewer.PdfPageLayoutMode
import io.github.eltancex.ftsfilemanager.viewer.PdfSpreadRow
import io.github.eltancex.ftsfilemanager.viewer.PdfViewerMath
import io.github.eltancex.ftsfilemanager.viewer.PdfViewportTransformMath
import io.github.eltancex.ftsfilemanager.viewer.PdfVisibleRowSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val SoftNightInvertFilter: ColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -0.88f, 0f, 0f, 0f, 232f,
            0f, -0.88f, 0f, 0f, 232f,
            0f, 0f, -0.88f, 0f, 232f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

private class PdfViewportMetricsHolder {
    var viewportWidthPx: Float = 0f
    var viewportHeightPx: Float = 0f
    var baseSpreadWidthPx: Float = 0f
    var baseCardWidthPx: Float = 0f
    var horizontalPaddingPx: Float = 0f
    var beforeContentPaddingPx: Float = 0f
    var rowSpacingPx: Float = 0f
}

private data class PendingHorizontalScroll(
    val targetPx: Int,
    val expectedMaxPx: Int,
    val nonce: Long,
)

private fun computeRowHeightPx(
    session: PdfDocumentSession,
    rows: List<PdfSpreadRow>,
    rowIndex: Int,
    baseCardWidthPx: Float,
    scale: Float,
): Float {
    val row = rows.getOrNull(rowIndex) ?: return (baseCardWidthPx * scale / PdfViewerMath.DEFAULT_ASPECT_RATIO).coerceAtLeast(1f)
    val cardW = (baseCardWidthPx * scale).coerceAtLeast(1f)
    val leftH = cardW / session.getPageAspectRatio(row.leftPageIndex).coerceAtLeast(0.2f)
    val rightIdx = row.rightPageIndex ?: return leftH.coerceAtLeast(1f)
    val rightH = cardW / session.getPageAspectRatio(rightIdx).coerceAtLeast(0.2f)
    return max(leftH, rightH).coerceAtLeast(1f)
}

@Composable
fun FluentPdfViewerDialog(
    entry: FsEntry,
    backend: AccessBackend,
    privilegedManager: PrivilegedBackendManager?,
    remoteManager: RemoteConnectionManager?,
    onOpenProperties: (FsEntry) -> Unit,
    onOpenExternal: ((FsEntry) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var isLoading by remember(entry.path, backend) { mutableStateOf(true) }
    var openOutcome by remember(entry.path, backend) { mutableStateOf<PdfOpenOutcome?>(null) }
    var submittedPassword by remember(entry.path, backend) { mutableStateOf<String?>(null) }
    var passwordInput by remember(entry.path, backend) { mutableStateOf("") }
    var showPasswordPlain by remember(entry.path, backend) { mutableStateOf(false) }
    var reloadNonce by remember(entry.path, backend) { mutableIntStateOf(0) }

    var zoomScale by remember(entry.path, backend) { mutableFloatStateOf(1f) }
    var committedZoom by remember(entry.path, backend) { mutableFloatStateOf(1f) }
    var layoutMode by remember(entry.path, backend) { mutableStateOf(PdfPageLayoutMode.SINGLE_PAGE) }
    var coverPageSolo by remember(entry.path, backend) { mutableStateOf(true) }
    var nightMode by remember { mutableStateOf(false) }
    var pageInputText by remember(entry.path, backend) { mutableStateOf("1") }
    var isEditingPageInput by remember(entry.path, backend) { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val hScrollState = rememberScrollState()
    val viewportMetrics = remember(entry.path, backend) { PdfViewportMetricsHolder() }
    var pendingHorizontalScroll by remember(entry.path, backend) { mutableStateOf<PendingHorizontalScroll?>(null) }
    var horizontalScrollNonce by remember(entry.path, backend) { mutableLongStateOf(0L) }

    val activeSession = (openOutcome as? PdfOpenOutcome.Success)?.session

    val spreadRows by remember(activeSession, layoutMode, coverPageSolo) {
        derivedStateOf {
            PdfViewerMath.buildSpreadRows(
                pageCount = activeSession?.pageCount ?: 0,
                layoutMode = layoutMode,
                coverPageSolo = coverPageSolo,
            )
        }
    }

    // Open document session cleanly and dispose any previous session
    LaunchedEffect(entry.path, backend, submittedPassword, reloadNonce) {
        isLoading = true
        val prev = (openOutcome as? PdfOpenOutcome.Success)?.session
        if (prev != null) {
            prev.close()
        }
        openOutcome = PdfDocumentSession.open(
            context = context.applicationContext,
            path = entry.path,
            backend = backend,
            privilegedManager = privilegedManager,
            remoteManager = remoteManager,
            password = submittedPassword,
        )
        isLoading = false
    }

    DisposableEffect(activeSession) {
        onDispose {
            activeSession?.close()
        }
    }

    // Debounce continuous zoom updates so hi-res re-renders trigger smoothly after gesture settles
    LaunchedEffect(zoomScale) {
        val targetBucket = PdfViewerMath.quantizeZoomBucket(zoomScale)
        if (abs(targetBucket - committedZoom) >= 0.01f) {
            delay(180L)
            committedZoom = targetBucket
        }
    }

    // Apply anchored horizontal scroll as soon as Compose finishes laying out the new container width
    LaunchedEffect(pendingHorizontalScroll, hScrollState.maxValue) {
        val pending = pendingHorizontalScroll ?: return@LaunchedEffect
        val maxVal = hScrollState.maxValue
        if (pending.targetPx <= 0) {
            if (hScrollState.value != 0) {
                hScrollState.scrollTo(0)
            }
            pendingHorizontalScroll = null
            return@LaunchedEffect
        }
        if (maxVal >= pending.expectedMaxPx - 3 || maxVal >= pending.targetPx) {
            hScrollState.scrollTo(pending.targetPx.coerceIn(0, maxVal))
            pendingHorizontalScroll = null
        } else {
            // Wait one frame for LazyColumn width measurement to propagate to horizontalScroll maxValue
            withFrameNanos { }
            val updatedMax = hScrollState.maxValue
            hScrollState.scrollTo(pending.targetPx.coerceIn(0, updatedMax))
            if (updatedMax >= pending.expectedMaxPx - 3 || updatedMax >= pending.targetPx) {
                pendingHorizontalScroll = null
            } else {
                // Final fallback so we never block user manual scrolling on minor rounding differences
                withFrameNanos { }
                hScrollState.scrollTo(pending.targetPx.coerceIn(0, hScrollState.maxValue))
                pendingHorizontalScroll = null
            }
        }
    }

    val currentRowIndex by remember(spreadRows) {
        derivedStateOf {
            val totalRows = spreadRows.size
            if (totalRows <= 0) return@derivedStateOf 0
            val layoutInfo = listState.layoutInfo
            val visible = layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) return@derivedStateOf listState.firstVisibleItemIndex.coerceIn(0, totalRows - 1)
            val vpStart = layoutInfo.viewportStartOffset
            val vpEnd = layoutInfo.viewportEndOffset
            val dominant = visible.maxByOrNull { item ->
                val top = max(item.offset, vpStart)
                val bottom = min(item.offset + item.size, vpEnd)
                (bottom - top).coerceAtLeast(0)
            }
            (dominant?.index ?: listState.firstVisibleItemIndex).coerceIn(0, totalRows - 1)
        }
    }

    val currentRow = spreadRows.getOrNull(currentRowIndex)
    val currentPageIndex = currentRow?.leftPageIndex ?: 0

    LaunchedEffect(currentPageIndex) {
        if (!isEditingPageInput) {
            pageInputText = (currentPageIndex + 1).toString()
        }
    }

    fun jumpToRow(targetRowIdx: Int) {
        if (spreadRows.isEmpty()) return
        val clampedRow = targetRowIdx.coerceIn(0, spreadRows.lastIndex)
        val firstPage = spreadRows[clampedRow].leftPageIndex
        isEditingPageInput = false
        pageInputText = (firstPage + 1).toString()
        scope.launch {
            listState.scrollToItem(clampedRow)
        }
    }

    fun jumpToPage(targetPageIndex: Int) {
        val session = activeSession ?: return
        val clampedPage = targetPageIndex.coerceIn(0, session.pageCount - 1)
        val targetRow = PdfViewerMath.rowIndexForPage(clampedPage, spreadRows)
        isEditingPageInput = false
        pageInputText = (clampedPage + 1).toString()
        scope.launch {
            listState.scrollToItem(targetRow)
        }
    }

    fun switchLayout(newMode: PdfPageLayoutMode, newCoverSolo: Boolean) {
        val anchorPage = currentPageIndex
        layoutMode = newMode
        coverPageSolo = newCoverSolo
        val session = activeSession ?: return
        val nextRows = PdfViewerMath.buildSpreadRows(session.pageCount, newMode, newCoverSolo)
        val targetRow = PdfViewerMath.rowIndexForPage(anchorPage, nextRows)
        if (zoomScale <= 1.02f) {
            horizontalScrollNonce++
            pendingHorizontalScroll = PendingHorizontalScroll(0, 0, horizontalScrollNonce)
        }
        scope.launch {
            listState.scrollToItem(targetRow)
        }
    }

    fun applyAnchoredZoom(
        newScale: Float,
        anchorXPx: Float = viewportMetrics.viewportWidthPx / 2f,
        anchorYPx: Float = viewportMetrics.viewportHeightPx / 2f,
        panXPx: Float = 0f,
        panYPx: Float = 0f,
        immediateCommit: Boolean = false,
    ) {
        val oldScale = zoomScale
        val clamped = PdfViewerMath.clampZoom(newScale)
        if (abs(clamped - oldScale) < 0.0005f && abs(panXPx) < 0.1f && abs(panYPx) < 0.1f) {
            return
        }

        val session = activeSession
        val vpW = viewportMetrics.viewportWidthPx
        val baseSpreadW = viewportMetrics.baseSpreadWidthPx
        val baseCardW = viewportMetrics.baseCardWidthPx
        val hPad = viewportMetrics.horizontalPaddingPx
        val beforePad = viewportMetrics.beforeContentPaddingPx
        val rowSpacing = viewportMetrics.rowSpacingPx

        val nextScrollX = if (vpW > 0f && baseSpreadW > 0f) {
            PdfViewportTransformMath.computeAnchoredScrollX(
                oldScale = oldScale,
                newScale = clamped,
                oldScrollXPx = hScrollState.value.toFloat(),
                anchorXPx = anchorXPx,
                panXPx = panXPx,
                viewportWidthPx = vpW,
                baseRowWidthPx = baseSpreadW,
                horizontalPaddingPx = hPad,
            )
        } else {
            0f
        }
        val expectedMaxX = if (vpW > 0f && baseSpreadW > 0f) {
            PdfViewportTransformMath.computeMaxScrollXPx(vpW, baseSpreadW, clamped, hPad).roundToInt()
        } else {
            0
        }

        val verticalTarget = if (session != null && spreadRows.isNotEmpty() && baseCardW > 0f) {
            val snapshots = listState.layoutInfo.visibleItemsInfo.map {
                PdfVisibleRowSnapshot(rowIndex = it.index, offsetPx = it.offset, sizePx = it.size)
            }
            val anchorRow = PdfViewportTransformMath.findAnchorRow(snapshots, beforePad, anchorYPx)
            if (anchorRow != null) {
                PdfViewportTransformMath.computeAnchoredVerticalTarget(
                    oldScale = oldScale,
                    newScale = clamped,
                    anchorRowIndex = anchorRow.rowIndex,
                    anchorRowVisualTopPx = anchorRow.offsetPx + beforePad,
                    anchorRowHeightBeforePx = anchorRow.sizePx.toFloat(),
                    anchorYPx = anchorYPx,
                    panYPx = panYPx,
                    beforeContentPaddingPx = beforePad,
                    rowSpacingPx = rowSpacing,
                    rowCount = spreadRows.size,
                    rowHeightPxAtScale = { idx, sc -> computeRowHeightPx(session, spreadRows, idx, baseCardW, sc) },
                )
            } else {
                null
            }
        } else {
            null
        }

        zoomScale = clamped
        if (immediateCommit) {
            committedZoom = PdfViewerMath.quantizeZoomBucket(clamped)
        }
        if (verticalTarget != null) {
            listState.requestScrollToItem(verticalTarget.targetRowIndex, verticalTarget.targetScrollOffsetPx)
        }
        horizontalScrollNonce++
        pendingHorizontalScroll = PendingHorizontalScroll(
            targetPx = nextScrollX.roundToInt(),
            expectedMaxPx = expectedMaxX,
            nonce = horizontalScrollNonce,
        )
    }

    fun submitPageJumpInput() {
        val session = activeSession ?: return
        val parsed = PdfViewerMath.parseJumpPageInput(pageInputText, session.pageCount)
        if (parsed != null) {
            jumpToPage(parsed)
        } else {
            isEditingPageInput = false
            pageInputText = (currentPageIndex + 1).toString()
        }
    }

    val shape = RoundedCornerShape(FluentTokens.CornerDialog)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = true,
        ),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Escape -> {
                            onDismiss()
                            true
                        }
                        Key.PageUp -> {
                            if (activeSession != null && !isEditingPageInput) {
                                jumpToRow(currentRowIndex - 1)
                                true
                            } else {
                                false
                            }
                        }
                        Key.PageDown -> {
                            if (activeSession != null && !isEditingPageInput) {
                                jumpToRow(currentRowIndex + 1)
                                true
                            } else {
                                false
                            }
                        }
                        Key.MoveHome -> {
                            if (activeSession != null && !isEditingPageInput) {
                                jumpToPage(0)
                                true
                            } else {
                                false
                            }
                        }
                        Key.MoveEnd -> {
                            if (activeSession != null && !isEditingPageInput) {
                                jumpToPage(activeSession.pageCount - 1)
                                true
                            } else {
                                false
                            }
                        }
                        Key.Equals, Key.Plus, Key.NumPadAdd -> {
                            if (!isEditingPageInput) {
                                applyAnchoredZoom(zoomScale * PdfViewerMath.ZOOM_STEP_FACTOR, immediateCommit = true)
                                true
                            } else {
                                false
                            }
                        }
                        Key.Minus, Key.NumPadSubtract -> {
                            if (!isEditingPageInput) {
                                applyAnchoredZoom(zoomScale / PdfViewerMath.ZOOM_STEP_FACTOR, immediateCommit = true)
                                true
                            } else {
                                false
                            }
                        }
                        Key.Zero, Key.NumPad0 -> {
                            if (event.isCtrlPressed || !isEditingPageInput) {
                                applyAnchoredZoom(1f, immediateCommit = true)
                                true
                            } else {
                                false
                            }
                        }
                        Key.D -> {
                            if (activeSession != null && !isEditingPageInput) {
                                val nextMode = if (layoutMode == PdfPageLayoutMode.SINGLE_PAGE) {
                                    PdfPageLayoutMode.TWO_PAGE_SPREAD
                                } else {
                                    PdfPageLayoutMode.SINGLE_PAGE
                                }
                                switchLayout(nextMode, coverPageSolo)
                                true
                            } else {
                                false
                            }
                        }
                        Key.I -> {
                            if (!isEditingPageInput) {
                                nightMode = !nightMode
                                true
                            } else {
                                false
                            }
                        }
                        else -> false
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val targetWidth = 1220.dp.coerceAtMost(maxWidth)
            val targetMinWidth = 340.dp.coerceAtMost(targetWidth)

            Column(
                modifier = Modifier
                    .widthIn(min = targetMinWidth, max = targetWidth)
                    .fillMaxWidth()
                    .fillMaxHeight(0.95f)
                    .testTag("pdf_viewer_dialog")
                    .shadow(24.dp, shape)
                    .clip(shape)
                    .background(colors.layerElevated)
                    .border(FluentTokens.StrokeWidth, colors.strokeControl, shape),
            ) {
                // 1. Header strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerChrome)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FluentFileBadgeIcon(category = FileIconCategory.PDF, size = 20.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BasicText(
                                text = entry.name,
                                style = typography.subtitle.copy(color = colors.textPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (activeSession != null) {
                                FluentBadge(
                                    text = PdfViewerMath.formatRowPageRange(currentRow, activeSession.pageCount),
                                    background = colors.accentSubtle,
                                    foreground = colors.accent,
                                    modifier = Modifier.testTag("pdf_page_counter"),
                                )
                            }
                            if (activeSession?.isStreamingRemote == true) {
                                FluentBadge(
                                    text = "流式直读",
                                    background = colors.remoteBadgeBg,
                                    foreground = colors.remoteBadgeFg,
                                )
                            }
                            if (backend != AccessBackend.ORDINARY) {
                                val (bBg, bFg) = when (backend) {
                                    AccessBackend.ROOT -> colors.rootBadgeBg to colors.rootBadgeFg
                                    AccessBackend.SHIZUKU -> colors.shizukuBadgeBg to colors.shizukuBadgeFg
                                    AccessBackend.SMB, AccessBackend.SFTP, AccessBackend.FTP, AccessBackend.FTPS ->
                                        colors.remoteBadgeBg to colors.remoteBadgeFg
                                    AccessBackend.ORDINARY -> colors.subtleHover to colors.textSecondary
                                }
                                FluentBadge(
                                    text = backend.badgeLabel,
                                    background = bBg,
                                    foreground = bFg,
                                )
                            }
                        }
                        BasicText(
                            text = entry.path,
                            style = typography.monoCaption.copy(color = colors.textSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    FluentIconButton(
                        icon = FluentIcon.Dismiss,
                        contentDescription = "关闭 PDF 查看器",
                        onClick = onDismiss,
                        modifier = Modifier.testTag("pdf_viewer_close_btn"),
                    )
                }

                FluentHorizontalDivider()

                // 2. Controls toolbar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerSubChrome)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (activeSession != null) {
                        FluentButton(
                            label = "上一页",
                            leadingIcon = FluentIcon.ArrowLeft,
                            enabled = currentRowIndex > 0,
                            onClick = { jumpToRow(currentRowIndex - 1) },
                            modifier = Modifier.testTag("pdf_prev_page_btn"),
                        )
                        FluentTextBox(
                            value = pageInputText,
                            onValueChange = { raw ->
                                isEditingPageInput = true
                                pageInputText = raw.filter { it.isDigit() }.take(5)
                            },
                            placeholder = "页码",
                            monospace = true,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Go,
                            ),
                            keyboardActions = KeyboardActions(
                                onGo = { submitPageJumpInput() },
                                onDone = { submitPageJumpInput() },
                            ),
                            modifier = Modifier.width(68.dp),
                            inputModifier = Modifier.testTag("pdf_page_input"),
                        )
                        FluentButton(
                            label = "跳转",
                            onClick = ::submitPageJumpInput,
                            modifier = Modifier.testTag("pdf_page_jump_btn"),
                        )
                        FluentButton(
                            label = "下一页",
                            leadingIcon = FluentIcon.ArrowRight,
                            enabled = currentRowIndex < spreadRows.lastIndex,
                            onClick = { jumpToRow(currentRowIndex + 1) },
                            modifier = Modifier.testTag("pdf_next_page_btn"),
                        )

                        FluentVerticalDivider(height = 20.dp)

                        FluentButton(
                            label = "缩小",
                            enabled = zoomScale > PdfViewerMath.MIN_ZOOM + 0.01f,
                            onClick = { applyAnchoredZoom(zoomScale / PdfViewerMath.ZOOM_STEP_FACTOR, immediateCommit = true) },
                            modifier = Modifier.testTag("pdf_zoom_out_btn"),
                        )
                        BasicText(
                            text = "${(zoomScale * 100f).roundToInt()}%",
                            style = typography.monoCaption.copy(color = colors.textPrimary),
                            modifier = Modifier
                                .widthIn(min = 44.dp)
                                .testTag("pdf_zoom_label"),
                        )
                        FluentButton(
                            label = "放大",
                            enabled = zoomScale < PdfViewerMath.MAX_ZOOM - 0.01f,
                            onClick = { applyAnchoredZoom(zoomScale * PdfViewerMath.ZOOM_STEP_FACTOR, immediateCommit = true) },
                            modifier = Modifier.testTag("pdf_zoom_in_btn"),
                        )
                        FluentButton(
                            label = "适应宽度",
                            active = abs(zoomScale - 1f) < 0.04f,
                            onClick = { applyAnchoredZoom(1f, immediateCommit = true) },
                            modifier = Modifier.testTag("pdf_zoom_fit_btn"),
                        )

                        FluentVerticalDivider(height = 20.dp)

                        val isTwoPage = layoutMode == PdfPageLayoutMode.TWO_PAGE_SPREAD
                        FluentButton(
                            label = if (isTwoPage) "双页" else "单页",
                            leadingIcon = if (isTwoPage) FluentIcon.PageTwoSpread else FluentIcon.PageSingle,
                            active = isTwoPage,
                            onClick = {
                                val nextMode = if (isTwoPage) {
                                    PdfPageLayoutMode.SINGLE_PAGE
                                } else {
                                    PdfPageLayoutMode.TWO_PAGE_SPREAD
                                }
                                switchLayout(nextMode, coverPageSolo)
                            },
                            modifier = Modifier.testTag("pdf_layout_mode_btn"),
                        )
                        if (isTwoPage) {
                            FluentButton(
                                label = "封面单独",
                                active = coverPageSolo,
                                onClick = { switchLayout(PdfPageLayoutMode.TWO_PAGE_SPREAD, !coverPageSolo) },
                                modifier = Modifier.testTag("pdf_cover_solo_btn"),
                            )
                        }

                        FluentVerticalDivider(height = 20.dp)

                        FluentButton(
                            label = if (nightMode) "夜间反色: 开" else "夜间反色",
                            leadingIcon = if (nightMode) FluentIcon.Moon else FluentIcon.Sun,
                            active = nightMode,
                            onClick = { nightMode = !nightMode },
                            modifier = Modifier.testTag("pdf_night_mode_btn"),
                        )

                        FluentVerticalDivider(height = 20.dp)
                    }

                    FluentButton(
                        label = "属性",
                        leadingIcon = FluentIcon.Info,
                        onClick = { onOpenProperties(entry) },
                    )
                    if (onOpenExternal != null && !backend.isPrivileged) {
                        FluentButton(
                            label = "外部打开",
                            leadingIcon = FluentIcon.OpenInNew,
                            onClick = { onOpenExternal(entry) },
                            modifier = Modifier.testTag("pdf_open_external_btn"),
                        )
                    }
                }

                FluentHorizontalDivider()

                // 3. Main PDF viewport
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                        .background(if (colors.isDark || nightMode) Color(0xFF181A1E) else Color(0xFFDDE1E7)),
                    contentAlignment = Alignment.Center,
                ) {
                    val viewportWidthDp = maxWidth
                    val viewportHeightDp = maxHeight
                    val horizontalPadDp = 12.dp
                    val verticalPadDp = 14.dp
                    val rowSpacingDp = 12.dp
                    val baseSpreadGutterDp = PdfViewerMath.SPREAD_GUTTER_DP.dp

                    val baseSpreadWidthDp = when (layoutMode) {
                        PdfPageLayoutMode.SINGLE_PAGE -> (viewportWidthDp - 28.dp).coerceIn(220.dp, 960.dp)
                        PdfPageLayoutMode.TWO_PAGE_SPREAD -> (viewportWidthDp - 28.dp).coerceIn(280.dp, 1180.dp)
                    }
                    val baseCardWidthDp = PdfViewerMath.computeBaseCardWidth(
                        baseSpreadWidth = baseSpreadWidthDp.value,
                        layoutMode = layoutMode,
                        spreadGutter = baseSpreadGutterDp.value,
                    ).dp

                    val displaySpreadWidthDp = baseSpreadWidthDp * zoomScale
                    val displayCardWidthDp = baseCardWidthDp * zoomScale
                    val displayGutterDp = baseSpreadGutterDp * zoomScale
                    val listContainerWidthDp = maxOf(viewportWidthDp, displaySpreadWidthDp + horizontalPadDp * 2)
                    val horizontalScrollEnabled = listContainerWidthDp > viewportWidthDp + 0.5.dp

                    val baseCardWidthPx = with(density) { baseCardWidthDp.toPx().roundToInt().coerceAtLeast(160) }

                    // Keep viewport metrics fresh for toolbar buttons, keyboard shortcuts, and gestures
                    with(density) {
                        viewportMetrics.viewportWidthPx = viewportWidthDp.toPx()
                        viewportMetrics.viewportHeightPx = viewportHeightDp.toPx()
                        viewportMetrics.baseSpreadWidthPx = baseSpreadWidthDp.toPx()
                        viewportMetrics.baseCardWidthPx = baseCardWidthDp.toPx()
                        viewportMetrics.horizontalPaddingPx = horizontalPadDp.toPx()
                        viewportMetrics.beforeContentPaddingPx = verticalPadDp.toPx()
                        viewportMetrics.rowSpacingPx = rowSpacingDp.toPx()
                    }

                    when (val outcome = openOutcome) {
                        null -> if (isLoading) {
                            BasicText(
                                text = if (backend.isRemote) "正在建立远程流并解析 PDF 文档…" else "正在解析 PDF 文档…",
                                style = typography.body.copy(color = if (colors.isDark || nightMode) Color(0xFFE0E0E0) else colors.textPrimary),
                                modifier = Modifier.testTag("pdf_loading_label"),
                            )
                        }
                        is PdfOpenOutcome.PasswordRequired -> {
                            PdfPasswordPromptCard(
                                supportsUnlock = outcome.supportsInAppUnlock,
                                wrongPassword = outcome.wrongPassword,
                                password = passwordInput,
                                showPlain = showPasswordPlain,
                                canOpenExternal = onOpenExternal != null && !backend.isPrivileged,
                                onPasswordChange = { passwordInput = it },
                                onTogglePlain = { showPasswordPlain = !showPasswordPlain },
                                onSubmitPassword = {
                                    if (passwordInput.isNotEmpty()) {
                                        submittedPassword = passwordInput
                                        reloadNonce++
                                    }
                                },
                                onOpenExternal = { onOpenExternal?.invoke(entry) },
                            )
                        }
                        is PdfOpenOutcome.Error -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .padding(24.dp)
                                    .testTag("pdf_error_box"),
                            ) {
                                BasicText(
                                    text = outcome.message,
                                    style = typography.body.copy(color = colors.dangerFg),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FluentButton(
                                        label = "重试",
                                        onClick = { reloadNonce++ },
                                    )
                                    if (onOpenExternal != null && !backend.isPrivileged) {
                                        FluentButton(
                                            label = "使用外部应用打开",
                                            variant = FluentButtonVariant.ACCENT,
                                            onClick = { onOpenExternal(entry) },
                                        )
                                    }
                                }
                            }
                        }
                        is PdfOpenOutcome.Success -> {
                            val session = outcome.session
                            val latestZoomScale by rememberUpdatedState(zoomScale)
                            val latestSpreadRows by rememberUpdatedState(spreadRows)

                            // Prefetch +/-2 adjacent rows (covers both single-page and two-page spreads smoothly)
                            LaunchedEffect(session, currentRowIndex, spreadRows, baseCardWidthPx, committedZoom) {
                                val prefetchOffsets = intArrayOf(1, -1, 2, -2)
                                for (delta in prefetchOffsets) {
                                    val row = spreadRows.getOrNull(currentRowIndex + delta) ?: continue
                                    session.renderPage(row.leftPageIndex, baseCardWidthPx, committedZoom)
                                    val rightIdx = row.rightPageIndex
                                    if (rightIdx != null) {
                                        session.renderPage(rightIdx, baseCardWidthPx, committedZoom)
                                    }
                                }
                            }

                            // Outer Box owns viewport-space coordinates (0..viewportW, 0..viewportH) for gestures
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("pdf_viewport_surface")
                                    // Multi-finger pinch zoom anchored at the two-finger centroid + simultaneous two-finger pan.
                                    // Observed in PointerEventPass.Initial so 2-finger gestures preempt child scrollables
                                    // without jitter, while single-finger events are NEVER consumed (preserving 120Hz fling).
                                    .pointerInput(session, layoutMode, coverPageSolo) {
                                        awaitEachGesture {
                                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                            var pinchActive = false
                                            var logicalScale = latestZoomScale
                                            var logicalScrollX = hScrollState.value.toFloat()
                                            var anchorRowIndex = 0
                                            var logicalAnchorVisualTop = viewportMetrics.beforeContentPaddingPx

                                            do {
                                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                                val pressedCount = event.changes.count { it.pressed }
                                                if (pressedCount >= 2) {
                                                    val prevCentroid = event.calculateCentroid(useCurrent = false)
                                                    val curCentroid = event.calculateCentroid(useCurrent = true)
                                                    if (prevCentroid != Offset.Unspecified && curCentroid != Offset.Unspecified) {
                                                        val rows = latestSpreadRows
                                                        val vpW = viewportMetrics.viewportWidthPx
                                                        val baseSpreadW = viewportMetrics.baseSpreadWidthPx
                                                        val baseCardW = viewportMetrics.baseCardWidthPx
                                                        val hPad = viewportMetrics.horizontalPaddingPx
                                                        val beforePad = viewportMetrics.beforeContentPaddingPx
                                                        val rowSpacing = viewportMetrics.rowSpacingPx

                                                        if (!pinchActive) {
                                                            pinchActive = true
                                                            logicalScale = latestZoomScale
                                                            logicalScrollX = hScrollState.value.toFloat()
                                                            val snapshots = listState.layoutInfo.visibleItemsInfo.map {
                                                                PdfVisibleRowSnapshot(it.index, it.offset, it.size)
                                                            }
                                                            val anchorRow = PdfViewportTransformMath.findAnchorRow(
                                                                snapshots,
                                                                beforePad,
                                                                prevCentroid.y,
                                                            )
                                                            anchorRowIndex = anchorRow?.rowIndex ?: 0
                                                            logicalAnchorVisualTop = (anchorRow?.offsetPx ?: 0) + beforePad
                                                        }

                                                        val zoomChange = event.calculateZoom()
                                                        val pan = curCentroid - prevCentroid
                                                        val movedEnough = abs(zoomChange - 1f) > 0.002f ||
                                                            abs(pan.x) > 0.5f ||
                                                            abs(pan.y) > 0.5f
                                                        if (movedEnough && vpW > 0f && baseSpreadW > 0f && baseCardW > 0f) {
                                                            val nextScale = PdfViewerMath.clampZoom(logicalScale * zoomChange)
                                                            val nextScrollX = PdfViewportTransformMath.computeAnchoredScrollX(
                                                                oldScale = logicalScale,
                                                                newScale = nextScale,
                                                                oldScrollXPx = logicalScrollX,
                                                                anchorXPx = prevCentroid.x,
                                                                panXPx = pan.x,
                                                                viewportWidthPx = vpW,
                                                                baseRowWidthPx = baseSpreadW,
                                                                horizontalPaddingPx = hPad,
                                                            )
                                                            val expectedMaxX = PdfViewportTransformMath.computeMaxScrollXPx(
                                                                vpW,
                                                                baseSpreadW,
                                                                nextScale,
                                                                hPad,
                                                            ).roundToInt()

                                                            val anchorHeightBefore = computeRowHeightPx(
                                                                session = session,
                                                                rows = rows,
                                                                rowIndex = anchorRowIndex,
                                                                baseCardWidthPx = baseCardW,
                                                                scale = logicalScale,
                                                            )
                                                            val verticalTarget = if (rows.isNotEmpty()) {
                                                                PdfViewportTransformMath.computeAnchoredVerticalTarget(
                                                                    oldScale = logicalScale,
                                                                    newScale = nextScale,
                                                                    anchorRowIndex = anchorRowIndex,
                                                                    anchorRowVisualTopPx = logicalAnchorVisualTop,
                                                                    anchorRowHeightBeforePx = anchorHeightBefore,
                                                                    anchorYPx = prevCentroid.y,
                                                                    panYPx = pan.y,
                                                                    beforeContentPaddingPx = beforePad,
                                                                    rowSpacingPx = rowSpacing,
                                                                    rowCount = rows.size,
                                                                    rowHeightPxAtScale = { idx, sc ->
                                                                        computeRowHeightPx(session, rows, idx, baseCardW, sc)
                                                                    },
                                                                )
                                                            } else {
                                                                null
                                                            }

                                                            logicalScale = nextScale
                                                            logicalScrollX = nextScrollX
                                                            if (verticalTarget != null) {
                                                                logicalAnchorVisualTop = verticalTarget.newAnchorRowVisualTopPx
                                                                listState.requestScrollToItem(
                                                                    verticalTarget.targetRowIndex,
                                                                    verticalTarget.targetScrollOffsetPx,
                                                                )
                                                            }
                                                            zoomScale = nextScale
                                                            horizontalScrollNonce++
                                                            pendingHorizontalScroll = PendingHorizontalScroll(
                                                                targetPx = nextScrollX.roundToInt(),
                                                                expectedMaxPx = expectedMaxX,
                                                                nonce = horizontalScrollNonce,
                                                            )
                                                        }
                                                        event.changes.forEach { it.consume() }
                                                    }
                                                } else if (pinchActive) {
                                                    // Suppress single-finger residual jump while lifting the second finger
                                                    event.changes.forEach { it.consume() }
                                                }
                                            } while (event.changes.any { it.pressed })
                                        }
                                    }
                                    // Double-tap toggles smoothly between 1.0x and 2.0x anchored at viewport center
                                    .pointerInput(session, layoutMode, coverPageSolo) {
                                        detectTapGestures(
                                            onDoubleTap = {
                                                val targetScale = if (latestZoomScale > 1.15f || latestZoomScale < 0.95f) {
                                                    1f
                                                } else {
                                                    PdfViewerMath.DOUBLE_TAP_ZOOM
                                                }
                                                applyAnchoredZoom(
                                                    newScale = targetScale,
                                                    anchorXPx = viewportMetrics.viewportWidthPx / 2f,
                                                    anchorYPx = viewportMetrics.viewportHeightPx / 2f,
                                                    immediateCommit = true,
                                                )
                                            },
                                        )
                                    }
                                    // Desktop Ctrl+Scroll wheel zoom anchored at cursor position
                                    .pointerInput(session, layoutMode, coverPageSolo) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                val event = awaitPointerEvent()
                                                if (event.type == PointerEventType.Scroll && event.keyboardModifiers.isCtrlPressed) {
                                                    val firstChange = event.changes.firstOrNull()
                                                    val scrollY = firstChange?.scrollDelta?.y ?: 0f
                                                    if (scrollY != 0f) {
                                                        val pos = firstChange?.position
                                                        val ax = pos?.x ?: (viewportMetrics.viewportWidthPx / 2f)
                                                        val ay = pos?.y ?: (viewportMetrics.viewportHeightPx / 2f)
                                                        applyAnchoredZoom(
                                                            newScale = if (scrollY < 0f) latestZoomScale * 1.15f else latestZoomScale / 1.15f,
                                                            anchorXPx = ax,
                                                            anchorYPx = ay,
                                                            immediateCommit = false,
                                                        )
                                                        event.changes.forEach { it.consume() }
                                                    }
                                                }
                                            }
                                        }
                                    },
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .horizontalScroll(hScrollState, enabled = horizontalScrollEnabled),
                                ) {
                                    LazyColumn(
                                        state = listState,
                                        modifier = Modifier
                                            .width(listContainerWidthDp)
                                            .fillMaxHeight()
                                            .trackpadUnpressedMouseScroll(listState)
                                            .testTag("pdf_page_list"),
                                        contentPadding = PaddingValues(vertical = verticalPadDp, horizontal = horizontalPadDp),
                                        verticalArrangement = Arrangement.spacedBy(rowSpacingDp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        items(
                                            count = spreadRows.size,
                                            key = { rowIdx ->
                                                val r = spreadRows[rowIdx]
                                                "${layoutMode.ordinal}_${coverPageSolo}_${r.leftPageIndex}_${r.rightPageIndex ?: -1}"
                                            },
                                        ) { rowIdx ->
                                            val row = spreadRows[rowIdx]
                                            if (layoutMode == PdfPageLayoutMode.SINGLE_PAGE) {
                                                PdfPageCard(
                                                    session = session,
                                                    pageIndex = row.leftPageIndex,
                                                    displayWidthDp = displayCardWidthDp,
                                                    baseViewportWidthPx = baseCardWidthPx,
                                                    committedZoom = committedZoom,
                                                    nightMode = nightMode,
                                                )
                                            } else {
                                                Row(
                                                    modifier = Modifier
                                                        .width(displaySpreadWidthDp)
                                                        .testTag("pdf_spread_row_$rowIdx"),
                                                    horizontalArrangement = Arrangement.spacedBy(
                                                        space = displayGutterDp,
                                                        alignment = Alignment.CenterHorizontally,
                                                    ),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    PdfPageCard(
                                                        session = session,
                                                        pageIndex = row.leftPageIndex,
                                                        displayWidthDp = displayCardWidthDp,
                                                        baseViewportWidthPx = baseCardWidthPx,
                                                        committedZoom = committedZoom,
                                                        nightMode = nightMode,
                                                    )
                                                    val rightIdx = row.rightPageIndex
                                                    if (rightIdx != null) {
                                                        PdfPageCard(
                                                            session = session,
                                                            pageIndex = rightIdx,
                                                            displayWidthDp = displayCardWidthDp,
                                                            baseViewportWidthPx = baseCardWidthPx,
                                                            committedZoom = committedZoom,
                                                            nightMode = nightMode,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                FluentHorizontalDivider()

                // 4. Bottom status strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerChrome)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (activeSession != null) {
                        val metrics = activeSession.getPageMetrics(currentPageIndex) ?: activeSession.firstPageMetrics
                        BasicText(
                            text = PdfViewerMath.formatStatusRowPageRange(currentRow, activeSession.pageCount),
                            style = typography.monoCaption.copy(color = colors.textPrimary),
                            modifier = Modifier.testTag("pdf_status_page"),
                        )
                        if (metrics != null) {
                            BasicText(
                                text = PdfViewerMath.formatPageSizeSummary(metrics.widthPt, metrics.heightPt),
                                style = typography.monoCaption.copy(color = colors.textSecondary),
                            )
                        }
                        BasicText(
                            text = PathFormat.formatBytes(entry.sizeBytes),
                            style = typography.monoCaption.copy(color = colors.textSecondary),
                        )
                    } else {
                        BasicText(
                            text = "${entry.typeLabel} · ${PathFormat.formatBytes(entry.sizeBytes)}",
                            style = typography.monoCaption.copy(color = colors.textSecondary),
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f, fill = false))
                    BasicText(
                        text = "双指中点缩放 · 按钮/双击居中缩放 · 35%–400% · D 切换双页 · PgUp/PgDn 翻页 · I 夜间反色",
                        style = typography.micro.copy(color = colors.textSecondary),
                    )
                }
            }
        }
    }
}

@Composable
private fun PdfPageCard(
    session: PdfDocumentSession,
    pageIndex: Int,
    displayWidthDp: Dp,
    baseViewportWidthPx: Int,
    committedZoom: Float,
    nightMode: Boolean,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    var aspectRatio by remember(session, pageIndex) {
        mutableFloatStateOf(session.getPageAspectRatio(pageIndex))
    }
    var renderedBitmap by remember(session, pageIndex) {
        mutableStateOf<ImageBitmap?>(
            session.getExactCachedPage(pageIndex, baseViewportWidthPx, committedZoom)
                ?: session.getBestCachedPage(pageIndex),
        )
    }

    LaunchedEffect(session, pageIndex, baseViewportWidthPx, committedZoom) {
        val exact = session.getExactCachedPage(pageIndex, baseViewportWidthPx, committedZoom)
        if (exact != null) {
            renderedBitmap = exact
            aspectRatio = session.getPageAspectRatio(pageIndex)
            return@LaunchedEffect
        }
        val bmp = session.renderPage(pageIndex, baseViewportWidthPx, committedZoom)
        if (bmp != null) {
            renderedBitmap = bmp
            aspectRatio = session.getPageAspectRatio(pageIndex)
        }
    }

    val pageShape = RoundedCornerShape(FluentTokens.CornerSmall)
    val paperBg = if (nightMode) Color(0xFF1F2124) else Color.White

    Box(
        modifier = Modifier
            .width(displayWidthDp)
            .aspectRatio(aspectRatio)
            .testTag("pdf_page_$pageIndex")
            .shadow(4.dp, pageShape)
            .clip(pageShape)
            .background(paperBg)
            .border(FluentTokens.StrokeWidth, colors.strokeDefault, pageShape),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = renderedBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = "PDF 第 ${pageIndex + 1} 页",
                contentScale = ContentScale.FillBounds,
                colorFilter = if (nightMode) SoftNightInvertFilter else null,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("pdf_page_bitmap_$pageIndex"),
            )
        } else {
            BasicText(
                text = "正在渲染第 ${pageIndex + 1} 页…",
                style = typography.caption.copy(color = if (nightMode) Color(0xFFB0B4BC) else Color(0xFF666A73)),
            )
        }

        // Subtle corner page badge
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            BasicText(
                text = "${pageIndex + 1}",
                style = typography.micro.copy(color = Color.White),
            )
        }
    }
}

@Composable
private fun PdfPasswordPromptCard(
    supportsUnlock: Boolean,
    wrongPassword: Boolean,
    password: String,
    showPlain: Boolean,
    canOpenExternal: Boolean,
    onPasswordChange: (String) -> Unit,
    onTogglePlain: () -> Unit,
    onSubmitPassword: () -> Unit,
    onOpenExternal: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val cardShape = RoundedCornerShape(FluentTokens.CornerLarge)

    Column(
        modifier = Modifier
            .widthIn(min = 280.dp, max = 440.dp)
            .padding(20.dp)
            .testTag("pdf_password_card")
            .clip(cardShape)
            .background(colors.layerCard)
            .border(FluentTokens.StrokeWidth, colors.strokeControl, cardShape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BasicText(
            text = "受密码保护的 PDF 文档",
            style = typography.subtitle.copy(color = colors.textPrimary),
        )
        if (supportsUnlock) {
            BasicText(
                text = if (wrongPassword) {
                    "密码验证未通过，请检查后重新输入。"
                } else {
                    "请输入该 PDF 的打开密码，系统原生 PdfRenderer 将在本地解密渲染。"
                },
                style = typography.caption.copy(color = if (wrongPassword) colors.dangerFg else colors.textSecondary),
            )
            FluentTextBox(
                value = password,
                onValueChange = onPasswordChange,
                placeholder = "输入 PDF 密码",
                singleLine = true,
                visualTransformation = if (showPlain) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { onSubmitPassword() }),
                modifier = Modifier.fillMaxWidth(),
                inputModifier = Modifier.testTag("pdf_password_input"),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FluentButton(
                    label = if (showPlain) "隐藏密码" else "显示密码",
                    leadingIcon = if (showPlain) FluentIcon.EyeOff else FluentIcon.Eye,
                    variant = FluentButtonVariant.SUBTLE,
                    onClick = onTogglePlain,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canOpenExternal) {
                        FluentButton(
                            label = "外部打开",
                            onClick = onOpenExternal,
                        )
                    }
                    FluentButton(
                        label = "解锁并阅读",
                        variant = FluentButtonVariant.ACCENT,
                        enabled = password.isNotEmpty(),
                        onClick = onSubmitPassword,
                        modifier = Modifier.testTag("pdf_password_submit_btn"),
                    )
                }
            }
        } else {
            BasicText(
                text = "当前设备 Android 版本低于 Android 15 (API 35)，系统原生 PdfRenderer 暂不支持带密码解密 PDF。你可以使用外部 PDF 阅读器打开此文件。",
                style = typography.caption.copy(color = colors.textSecondary),
            )
            Spacer(modifier = Modifier.height(2.dp))
            if (canOpenExternal) {
                FluentButton(
                    label = "使用外部应用打开",
                    variant = FluentButtonVariant.ACCENT,
                    leadingIcon = FluentIcon.OpenInNew,
                    onClick = onOpenExternal,
                )
            }
        }
    }
}
