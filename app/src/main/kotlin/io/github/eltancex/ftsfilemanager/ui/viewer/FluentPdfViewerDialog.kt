package io.github.eltancex.ftsfilemanager.ui.viewer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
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
import io.github.eltancex.ftsfilemanager.viewer.PdfViewerMath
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
    var nightMode by remember { mutableStateOf(false) }
    var pageInputText by remember(entry.path, backend) { mutableStateOf("1") }
    var isEditingPageInput by remember(entry.path, backend) { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val hScrollState = rememberScrollState()

    val activeSession = (openOutcome as? PdfOpenOutcome.Success)?.session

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

    // Debounce pinch zoom updates so hi-res re-renders trigger smoothly after gesture settles
    LaunchedEffect(zoomScale) {
        val targetBucket = PdfViewerMath.quantizeZoomBucket(zoomScale)
        if (abs(targetBucket - committedZoom) >= 0.01f) {
            delay(180L)
            committedZoom = targetBucket
        }
    }

    val currentPageIndex by remember(activeSession) {
        derivedStateOf {
            val total = activeSession?.pageCount ?: 0
            if (total <= 0) return@derivedStateOf 0
            val layoutInfo = listState.layoutInfo
            val visible = layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) return@derivedStateOf listState.firstVisibleItemIndex.coerceIn(0, total - 1)
            val vpStart = layoutInfo.viewportStartOffset
            val vpEnd = layoutInfo.viewportEndOffset
            val dominant = visible.maxByOrNull { item ->
                val top = max(item.offset, vpStart)
                val bottom = min(item.offset + item.size, vpEnd)
                (bottom - top).coerceAtLeast(0)
            }
            (dominant?.index ?: listState.firstVisibleItemIndex).coerceIn(0, total - 1)
        }
    }

    LaunchedEffect(currentPageIndex) {
        if (!isEditingPageInput) {
            pageInputText = (currentPageIndex + 1).toString()
        }
    }

    fun jumpToPage(targetIndex: Int) {
        val session = activeSession ?: return
        val clamped = targetIndex.coerceIn(0, session.pageCount - 1)
        isEditingPageInput = false
        pageInputText = (clamped + 1).toString()
        scope.launch {
            listState.scrollToItem(clamped)
        }
    }

    fun applyZoom(newScale: Float, immediateCommit: Boolean = false) {
        val clamped = PdfViewerMath.clampZoom(newScale)
        zoomScale = clamped
        if (immediateCommit) {
            committedZoom = PdfViewerMath.quantizeZoomBucket(clamped)
        }
        if (clamped <= 1.02f) {
            scope.launch { hScrollState.scrollTo(0) }
        }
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
                                jumpToPage(currentPageIndex - 1)
                                true
                            } else {
                                false
                            }
                        }
                        Key.PageDown -> {
                            if (activeSession != null && !isEditingPageInput) {
                                jumpToPage(currentPageIndex + 1)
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
                                applyZoom(zoomScale * PdfViewerMath.ZOOM_STEP_FACTOR, immediateCommit = true)
                                true
                            } else {
                                false
                            }
                        }
                        Key.Minus, Key.NumPadSubtract -> {
                            if (!isEditingPageInput) {
                                applyZoom(zoomScale / PdfViewerMath.ZOOM_STEP_FACTOR, immediateCommit = true)
                                true
                            } else {
                                false
                            }
                        }
                        Key.Zero, Key.NumPad0 -> {
                            if (event.isCtrlPressed || !isEditingPageInput) {
                                applyZoom(1f, immediateCommit = true)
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
                                    text = "${currentPageIndex + 1} / ${activeSession.pageCount}",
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
                            enabled = currentPageIndex > 0,
                            onClick = { jumpToPage(currentPageIndex - 1) },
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
                            enabled = currentPageIndex < activeSession.pageCount - 1,
                            onClick = { jumpToPage(currentPageIndex + 1) },
                            modifier = Modifier.testTag("pdf_next_page_btn"),
                        )

                        FluentVerticalDivider(height = 20.dp)

                        FluentButton(
                            label = "缩小",
                            enabled = zoomScale > PdfViewerMath.MIN_ZOOM + 0.01f,
                            onClick = { applyZoom(zoomScale / PdfViewerMath.ZOOM_STEP_FACTOR, immediateCommit = true) },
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
                            onClick = { applyZoom(zoomScale * PdfViewerMath.ZOOM_STEP_FACTOR, immediateCommit = true) },
                            modifier = Modifier.testTag("pdf_zoom_in_btn"),
                        )
                        FluentButton(
                            label = "适应宽度",
                            active = abs(zoomScale - 1f) < 0.04f,
                            onClick = { applyZoom(1f, immediateCommit = true) },
                            modifier = Modifier.testTag("pdf_zoom_fit_btn"),
                        )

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
                    val basePageWidthDp = (viewportWidthDp - 28.dp).coerceIn(220.dp, 960.dp)
                    val displayPageWidthDp = basePageWidthDp * zoomScale
                    val listContainerWidthDp = maxOf(viewportWidthDp, displayPageWidthDp + 24.dp)
                    val basePageWidthPx = with(density) { basePageWidthDp.toPx().roundToInt().coerceAtLeast(240) }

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

                            // Prefetch adjacent +/-1 pages whenever visible range changes
                            LaunchedEffect(session, currentPageIndex, basePageWidthPx, committedZoom) {
                                val nextIdx = currentPageIndex + 1
                                val prevIdx = currentPageIndex - 1
                                if (nextIdx in 0 until session.pageCount) {
                                    session.renderPage(nextIdx, basePageWidthPx, committedZoom)
                                }
                                if (prevIdx in 0 until session.pageCount) {
                                    session.renderPage(prevIdx, basePageWidthPx, committedZoom)
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    // Multi-finger pinch zoom only — single finger never consumed, keeping 120Hz LazyColumn fling intact
                                    .pointerInput(session) {
                                        awaitEachGesture {
                                            awaitFirstDown(requireUnconsumed = false)
                                            do {
                                                val event = awaitPointerEvent()
                                                val pressedCount = event.changes.count { it.pressed }
                                                if (pressedCount >= 2) {
                                                    val zoomChange = event.calculateZoom()
                                                    if (abs(zoomChange - 1f) > 0.005f) {
                                                        val nextScale = PdfViewerMath.clampZoom(zoomScale * zoomChange)
                                                        zoomScale = nextScale
                                                        event.changes.forEach { it.consume() }
                                                    }
                                                }
                                            } while (event.changes.any { it.pressed })
                                        }
                                    }
                                    // Double-tap toggles between 1.0x and 2.0x smoothly
                                    .pointerInput(session) {
                                        detectTapGestures(
                                            onDoubleTap = {
                                                if (zoomScale > 1.15f) {
                                                    applyZoom(1f, immediateCommit = true)
                                                } else {
                                                    applyZoom(PdfViewerMath.DOUBLE_TAP_ZOOM, immediateCommit = true)
                                                }
                                            },
                                        )
                                    }
                                    // Desktop Ctrl+Scroll wheel zoom
                                    .pointerInput(session) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                val event = awaitPointerEvent()
                                                if (event.type == PointerEventType.Scroll && event.keyboardModifiers.isCtrlPressed) {
                                                    val scrollY = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                                    if (scrollY != 0f) {
                                                        applyZoom(
                                                            if (scrollY < 0f) zoomScale * 1.15f else zoomScale / 1.15f,
                                                            immediateCommit = false,
                                                        )
                                                        event.changes.forEach { it.consume() }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    .horizontalScroll(hScrollState, enabled = zoomScale > 1.02f),
                            ) {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier
                                        .width(listContainerWidthDp)
                                        .fillMaxHeight()
                                        .testTag("pdf_page_list"),
                                    contentPadding = PaddingValues(vertical = 14.dp, horizontal = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    items(
                                        count = session.pageCount,
                                        key = { pageIdx -> pageIdx },
                                    ) { pageIdx ->
                                        PdfPageCard(
                                            session = session,
                                            pageIndex = pageIdx,
                                            displayWidthDp = displayPageWidthDp,
                                            baseViewportWidthPx = basePageWidthPx,
                                            committedZoom = committedZoom,
                                            nightMode = nightMode,
                                        )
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
                            text = "第 ${currentPageIndex + 1} / ${activeSession.pageCount} 页",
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
                        text = "双指/Ctrl+滚轮缩放 · 双击切换 200% · PgUp/PgDn 翻页 · I 夜间反色",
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
