package io.github.eltancex.ftsfilemanager.ui.explorer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.preview.ImageDecodeHelper
import io.github.eltancex.ftsfilemanager.preview.ImageDecodeOutcome
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.EntryPreviewDetails
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.viewer.FontLoadOutcome
import io.github.eltancex.ftsfilemanager.viewer.FontLoadedSession
import io.github.eltancex.ftsfilemanager.viewer.FontPreviewPresets
import io.github.eltancex.ftsfilemanager.viewer.FontSessionLoader
import io.github.eltancex.ftsfilemanager.viewer.PdfDocumentSession
import io.github.eltancex.ftsfilemanager.viewer.PdfOpenOutcome
import io.github.eltancex.ftsfilemanager.viewer.PdfViewerMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class PreviewContentKind {
    EMPTY,
    MULTI_SELECTION,
    DIRECTORY,
    PDF,
    FONT,
    IMAGE,
    TEXT,
    VIDEO,
    AUDIO,
    UNSUPPORTED,
}

data class TextPreviewPayload(
    val text: String,
    val isTruncated: Boolean,
    val isBinary: Boolean,
    val byteCount: Int,
)

/**
 * Pure, JVM-testable selection classification, zoom clamping, and bounded text decoding logic
 * for the Win11-style right Preview Pane.
 */
object PreviewPaneLogic {
    const val SELECTION_DEBOUNCE_MS = 150L
    const val RESIZE_RENDER_DEBOUNCE_MS = 140L
    const val MAX_TEXT_PREVIEW_BYTES = 64 * 1024 // 64 KiB
    const val MAX_EXTENSIONLESS_TEXT_BYTES = 256L * 1024L
    const val MIN_PREVIEW_PDF_ZOOM = 0.50f
    const val MAX_PREVIEW_PDF_ZOOM = 2.50f
    const val PREVIEW_PDF_ZOOM_STEP = 1.20f
    const val PREVIEW_PDF_DOUBLE_TAP_ZOOM = 1.65f

    fun classifySelection(selectedEntries: List<FsEntry>): PreviewContentKind {
        if (selectedEntries.isEmpty()) return PreviewContentKind.EMPTY
        if (selectedEntries.size > 1) return PreviewContentKind.MULTI_SELECTION
        val entry = selectedEntries.first()
        if (entry.isDirectory || entry.kind == FsEntryKind.DIRECTORY) return PreviewContentKind.DIRECTORY
        return when {
            BuiltInFileRouter.isPdfFileName(entry.name) -> PreviewContentKind.PDF
            BuiltInFileRouter.isFontFileName(entry.name) -> PreviewContentKind.FONT
            BuiltInFileRouter.isImageFileName(entry.name) -> PreviewContentKind.IMAGE
            BuiltInFileRouter.isVideoFileName(entry.name) -> PreviewContentKind.VIDEO
            BuiltInFileRouter.isAudioFileName(entry.name) -> PreviewContentKind.AUDIO
            isTextPreviewable(entry) -> PreviewContentKind.TEXT
            else -> PreviewContentKind.UNSUPPORTED
        }
    }

    fun isTextPreviewable(entry: FsEntry): Boolean {
        if (entry.isDirectory) return false
        if (BuiltInFileRouter.isTextEditableFileName(entry.name)) return true
        val size = entry.sizeBytes ?: return false
        return '.' !in entry.name && size in 1L..MAX_EXTENSIONLESS_TEXT_BYTES
    }

    fun clampPreviewPdfZoom(scale: Float): Float =
        scale.coerceIn(MIN_PREVIEW_PDF_ZOOM, MAX_PREVIEW_PDF_ZOOM)

    fun quantizeRenderWidthPx(rawWidthPx: Int): Int {
        val clamped = rawWidthPx.coerceIn(220, 2048)
        return ((clamped + 16) / 32) * 32
    }

    fun decodeBoundedTextBytes(bytes: ByteArray, totalFileBytes: Long?): TextPreviewPayload {
        if (bytes.isEmpty()) {
            return TextPreviewPayload(
                text = "",
                isTruncated = false,
                isBinary = false,
                byteCount = 0,
            )
        }
        val probeLen = bytes.size.coerceAtMost(4096)
        for (i in 0 until probeLen) {
            if (bytes[i] == 0.toByte()) {
                return TextPreviewPayload(
                    text = "",
                    isTruncated = false,
                    isBinary = true,
                    byteCount = bytes.size,
                )
            }
        }
        val hasUtf8Bom = bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        val offset = if (hasUtf8Bom) 3 else 0
        val decoded = String(bytes, offset, bytes.size - offset, StandardCharsets.UTF_8)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        val truncated = bytes.size >= MAX_TEXT_PREVIEW_BYTES ||
            (totalFileBytes != null && totalFileBytes > bytes.size.toLong())
        return TextPreviewPayload(
            text = decoded,
            isTruncated = truncated,
            isBinary = false,
            byteCount = bytes.size,
        )
    }
}

@Composable
fun FluentPreviewPane(
    tab: TabState,
    isRealFileSystem: Boolean,
    maxInlineImageBytes: Long,
    privilegedManager: PrivilegedBackendManager?,
    remoteManager: RemoteConnectionManager?,
    resolveOps: (AccessBackend) -> PosixOpsAdapter,
    loadEntryDetails: suspend (FsEntry, AccessBackend) -> EntryPreviewDetails,
    loadDetailsThumbnail: (suspend (FsEntry, AccessBackend, Int) -> ImageBitmap?)?,
    onSwitchToDetailsPane: () -> Unit,
    onOpenDirectory: (FsEntry) -> Unit,
    onOpenPdfViewer: (FsEntry) -> Unit,
    onOpenFontViewer: (FsEntry) -> Unit = {},
    onOpenImageViewer: (FsEntry) -> Unit,
    onOpenTextEditor: (FsEntry) -> Unit,
    onOpenAudioPlayer: (FsEntry) -> Unit,
    onOpenVideoPlayer: (FsEntry) -> Unit,
    onOpenArchive: (FsEntry) -> Unit,
    onOpenViewer: (FsEntry) -> Unit,
    onOpenWith: (FsEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val selected = tab.selectedEntries
    val contentKind = PreviewPaneLogic.classifySelection(selected)
    val singleEntry = selected.singleOrNull()

    Column(
        modifier = modifier
            .fillMaxHeight()
            .testTag("preview_pane")
            .background(colors.layerChrome),
    ) {
        // Compact Win11-style Preview Pane top header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.layerSubChrome)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (singleEntry != null) {
                FluentFileBadgeIcon(category = singleEntry.iconCategory, size = 18.dp)
                Column(modifier = Modifier.weight(1f)) {
                    BasicText(
                        text = singleEntry.name,
                        style = typography.captionStrong.copy(color = colors.textPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    BasicText(
                        text = "${singleEntry.typeLabel} · ${PathFormat.formatBytes(singleEntry.sizeBytes)}",
                        style = typography.micro.copy(color = colors.textSecondary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                FluentGlyph(
                    icon = FluentIcon.PanelRightPreview,
                    tint = colors.accent,
                    size = 16.dp,
                )
                BasicText(
                    text = "预览窗格",
                    style = typography.captionStrong.copy(color = colors.textPrimary),
                    modifier = Modifier.weight(1f),
                )
            }
            FluentIconButton(
                icon = FluentIcon.PanelRightDetails,
                contentDescription = "切换到详细信息窗格",
                onClick = onSwitchToDetailsPane,
                modifier = Modifier.testTag("preview_switch_to_details_btn"),
            )
        }

        FluentHorizontalDivider()

        // Main preview body
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when (contentKind) {
                PreviewContentKind.EMPTY -> {
                    PreviewHintCard(
                        icon = FluentIcon.PanelRightPreview,
                        title = "选择要预览的文件。",
                        subtitle = "支持 PDF 多页实时滚动、字体排版瀑布流、图片大图、代码文本以及音视频封面预览。",
                        testTagName = "preview_empty_state",
                    )
                }
                PreviewContentKind.MULTI_SELECTION -> {
                    PreviewHintCard(
                        icon = FluentIcon.Info,
                        title = "已选中 ${selected.size} 个项目",
                        subtitle = "请选择单个文件以在右侧预览内容，或切换到详细信息窗格查看汇总。",
                        actionLabel = "切换到详细信息",
                        onAction = onSwitchToDetailsPane,
                        testTagName = "preview_multi_state",
                    )
                }
                PreviewContentKind.DIRECTORY -> {
                    val dir = singleEntry!!
                    PreviewHintCard(
                        category = FileIconCategory.FOLDER,
                        title = dir.name,
                        subtitle = "文件夹不支持预览窗格展示。",
                        actionLabel = "打开文件夹",
                        onAction = { onOpenDirectory(dir) },
                        secondaryActionLabel = "查看详情",
                        onSecondaryAction = onSwitchToDetailsPane,
                        testTagName = "preview_dir_state",
                    )
                }
                PreviewContentKind.PDF -> {
                    PreviewPdfBody(
                        entry = singleEntry!!,
                        backend = tab.backend,
                        isRealFileSystem = isRealFileSystem,
                        privilegedManager = privilegedManager,
                        remoteManager = remoteManager,
                        onOpenFullViewer = { onOpenPdfViewer(singleEntry) },
                    )
                }
                PreviewContentKind.FONT -> {
                    PreviewFontBody(
                        entry = singleEntry!!,
                        backend = tab.backend,
                        isRealFileSystem = isRealFileSystem,
                        resolveOps = resolveOps,
                        onOpenFontViewer = { onOpenFontViewer(singleEntry) },
                    )
                }
                PreviewContentKind.IMAGE -> {
                    PreviewImageBody(
                        entry = singleEntry!!,
                        backend = tab.backend,
                        isRealFileSystem = isRealFileSystem,
                        maxInlineImageBytes = maxInlineImageBytes,
                        resolveOps = resolveOps,
                        onOpenImageViewer = { onOpenImageViewer(singleEntry) },
                    )
                }
                PreviewContentKind.TEXT -> {
                    PreviewTextBody(
                        entry = singleEntry!!,
                        backend = tab.backend,
                        isRealFileSystem = isRealFileSystem,
                        resolveOps = resolveOps,
                        loadEntryDetails = loadEntryDetails,
                        onOpenTextEditor = { onOpenTextEditor(singleEntry) },
                    )
                }
                PreviewContentKind.VIDEO -> {
                    PreviewMediaBody(
                        entry = singleEntry!!,
                        backend = tab.backend,
                        isVideo = true,
                        loadEntryDetails = loadEntryDetails,
                        loadDetailsThumbnail = loadDetailsThumbnail,
                        onOpenBuiltInPlayer = { onOpenVideoPlayer(singleEntry) },
                        onOpenAudioOnly = { onOpenAudioPlayer(singleEntry) },
                    )
                }
                PreviewContentKind.AUDIO -> {
                    PreviewMediaBody(
                        entry = singleEntry!!,
                        backend = tab.backend,
                        isVideo = false,
                        loadEntryDetails = loadEntryDetails,
                        loadDetailsThumbnail = loadDetailsThumbnail,
                        onOpenBuiltInPlayer = { onOpenAudioPlayer(singleEntry) },
                    )
                }
                PreviewContentKind.UNSUPPORTED -> {
                    val file = singleEntry!!
                    val isArchive = ArchiveFormat.isSupportedArchive(file.name)
                    PreviewHintCard(
                        category = file.iconCategory,
                        title = "无可用预览。",
                        subtitle = "${file.name}\n${file.typeLabel} · ${PathFormat.formatBytes(file.sizeBytes)}",
                        actionLabel = if (isArchive) "浏览归档" else "只读 / Hex 查看",
                        onAction = { if (isArchive) onOpenArchive(file) else onOpenViewer(file) },
                        secondaryActionLabel = "打开方式…",
                        onSecondaryAction = { onOpenWith(file) },
                        testTagName = "preview_unsupported_state",
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewPdfBody(
    entry: FsEntry,
    backend: AccessBackend,
    isRealFileSystem: Boolean,
    privilegedManager: PrivilegedBackendManager?,
    remoteManager: RemoteConnectionManager?,
    onOpenFullViewer: () -> Unit,
) {
    val context = LocalContext.current
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var isLoading by remember(entry.path, entry.modifiedEpochMs, backend) { mutableStateOf(true) }
    var openOutcome by remember(entry.path, entry.modifiedEpochMs, backend) {
        mutableStateOf<PdfOpenOutcome?>(null)
    }
    var submittedPassword by remember(entry.path, entry.modifiedEpochMs, backend) {
        mutableStateOf<String?>(null)
    }
    var passwordInput by remember(entry.path, entry.modifiedEpochMs, backend) { mutableStateOf("") }
    var showPasswordPlain by remember(entry.path, entry.modifiedEpochMs, backend) { mutableStateOf(false) }
    var reloadNonce by remember(entry.path, entry.modifiedEpochMs, backend) { mutableIntStateOf(0) }

    var zoomScale by remember(entry.path, entry.modifiedEpochMs, backend) { mutableFloatStateOf(1f) }
    var committedZoom by remember(entry.path, entry.modifiedEpochMs, backend) { mutableFloatStateOf(1f) }

    val listState = rememberLazyListState()
    val hScrollState = rememberScrollState()

    val activeSession = (openOutcome as? PdfOpenOutcome.Success)?.session

    // Selection-debounced PdfDocumentSession lifecycle with zero-leak teardown on cancel or switch
    LaunchedEffect(entry.path, entry.modifiedEpochMs, backend, submittedPassword, reloadNonce, isRealFileSystem) {
        val prev = (openOutcome as? PdfOpenOutcome.Success)?.session
        if (prev != null) {
            prev.close()
        }
        openOutcome = null
        if (!isRealFileSystem) {
            isLoading = false
            openOutcome = PdfOpenOutcome.Error("Mock 模式不渲染本地 PDF 文件")
            return@LaunchedEffect
        }
        isLoading = true
        // Debounce rapid arrow-key / click selection changes (skip delay on password submit or manual retry)
        if (submittedPassword == null && reloadNonce == 0) {
            delay(PreviewPaneLogic.SELECTION_DEBOUNCE_MS)
        }
        val result = PdfDocumentSession.open(
            context = context.applicationContext,
            path = entry.path,
            backend = backend,
            privilegedManager = privilegedManager,
            remoteManager = remoteManager,
            password = submittedPassword,
        )
        if (!isActive) {
            (result as? PdfOpenOutcome.Success)?.session?.close()
            return@LaunchedEffect
        }
        openOutcome = result
        isLoading = false
    }

    DisposableEffect(activeSession) {
        onDispose {
            activeSession?.close()
        }
    }

    LaunchedEffect(zoomScale) {
        val bucket = PdfViewerMath.quantizeZoomBucket(zoomScale)
        if (abs(bucket - committedZoom) >= 0.01f) {
            delay(150L)
            committedZoom = bucket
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

    fun applyPreviewZoom(nextScale: Float, immediateCommit: Boolean = false) {
        val clamped = PreviewPaneLogic.clampPreviewPdfZoom(nextScale)
        zoomScale = clamped
        if (immediateCommit) {
            committedZoom = PdfViewerMath.quantizeZoomBucket(clamped)
        }
        if (clamped <= 1.02f) {
            scope.launch { hScrollState.scrollTo(0) }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Compact PDF preview toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.layerChrome)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (activeSession != null) {
                FluentBadge(
                    text = "${currentPageIndex + 1} / ${activeSession.pageCount}",
                    background = colors.accentSubtle,
                    foreground = colors.accent,
                    modifier = Modifier.testTag("preview_pdf_page_counter"),
                )
                if (activeSession.isStreamingRemote) {
                    FluentBadge(
                        text = "流式",
                        background = colors.remoteBadgeBg,
                        foreground = colors.remoteBadgeFg,
                    )
                }
                FluentButton(
                    label = "−",
                    variant = FluentButtonVariant.SUBTLE,
                    enabled = zoomScale > PreviewPaneLogic.MIN_PREVIEW_PDF_ZOOM + 0.01f,
                    onClick = { applyPreviewZoom(zoomScale / PreviewPaneLogic.PREVIEW_PDF_ZOOM_STEP, immediateCommit = true) },
                    modifier = Modifier.testTag("preview_pdf_zoom_out"),
                )
                BasicText(
                    text = "${(zoomScale * 100f).roundToInt()}%",
                    style = typography.monoCaption.copy(color = colors.textPrimary),
                    modifier = Modifier.testTag("preview_pdf_zoom_label"),
                )
                FluentButton(
                    label = "+",
                    variant = FluentButtonVariant.SUBTLE,
                    enabled = zoomScale < PreviewPaneLogic.MAX_PREVIEW_PDF_ZOOM - 0.01f,
                    onClick = { applyPreviewZoom(zoomScale * PreviewPaneLogic.PREVIEW_PDF_ZOOM_STEP, immediateCommit = true) },
                    modifier = Modifier.testTag("preview_pdf_zoom_in"),
                )
                FluentButton(
                    label = "适应",
                    variant = FluentButtonVariant.SUBTLE,
                    active = abs(zoomScale - 1f) < 0.04f,
                    onClick = { applyPreviewZoom(1f, immediateCommit = true) },
                    modifier = Modifier.testTag("preview_pdf_zoom_fit"),
                )
            }
            FluentButton(
                label = "全屏打开",
                leadingIcon = FluentIcon.OpenInNew,
                variant = FluentButtonVariant.ACCENT,
                onClick = onOpenFullViewer,
                modifier = Modifier.testTag("preview_open_pdf_btn"),
            )
        }

        FluentHorizontalDivider()

        // Continuous multi-page white-paper PDF preview viewport
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(if (colors.isDark) Color(0xFF1A1C20) else Color(0xFFE6E8EC)),
            contentAlignment = Alignment.Center,
        ) {
            val viewportWidthDp = maxWidth
            val basePageWidthDp = (viewportWidthDp - 20.dp).coerceAtLeast(180.dp)
            val displayPageWidthDp = basePageWidthDp * zoomScale
            val listContainerWidthDp = maxOf(viewportWidthDp, displayPageWidthDp + 20.dp)
            val quantizedTargetWidthPx = PreviewPaneLogic.quantizeRenderWidthPx(
                with(density) { basePageWidthDp.toPx().roundToInt() },
            )
            var settledRenderWidthPx by remember { mutableIntStateOf(quantizedTargetWidthPx) }

            LaunchedEffect(quantizedTargetWidthPx) {
                if (settledRenderWidthPx == quantizedTargetWidthPx) return@LaunchedEffect
                delay(PreviewPaneLogic.RESIZE_RENDER_DEBOUNCE_MS)
                settledRenderWidthPx = quantizedTargetWidthPx
            }

            when (val outcome = openOutcome) {
                null -> if (isLoading) {
                    BasicText(
                        text = if (backend.isRemote) "正在流式加载 PDF 预览…" else "正在加载 PDF 预览…",
                        style = typography.caption.copy(color = if (colors.isDark) Color(0xFFD0D4DC) else colors.textSecondary),
                        modifier = Modifier.testTag("preview_pdf_loading"),
                    )
                }
                is PdfOpenOutcome.PasswordRequired -> {
                    PreviewPdfPasswordCard(
                        supportsUnlock = outcome.supportsInAppUnlock,
                        wrongPassword = outcome.wrongPassword,
                        password = passwordInput,
                        showPlain = showPasswordPlain,
                        onPasswordChange = { passwordInput = it },
                        onTogglePlain = { showPasswordPlain = !showPasswordPlain },
                        onSubmit = {
                            if (passwordInput.isNotEmpty()) {
                                submittedPassword = passwordInput
                                reloadNonce++
                            }
                        },
                        onOpenFullViewer = onOpenFullViewer,
                    )
                }
                is PdfOpenOutcome.Error -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .padding(16.dp)
                            .testTag("preview_pdf_error"),
                    ) {
                        BasicText(
                            text = outcome.message,
                            style = typography.caption.copy(color = colors.dangerFg, textAlign = TextAlign.Center),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FluentButton(
                                label = "重试",
                                onClick = { reloadNonce++ },
                            )
                            FluentButton(
                                label = "全屏打开",
                                variant = FluentButtonVariant.ACCENT,
                                onClick = onOpenFullViewer,
                            )
                        }
                    }
                }
                is PdfOpenOutcome.Success -> {
                    val session = outcome.session

                    // Prefetch adjacent +/-1 pages for smooth 120Hz scrolling
                    LaunchedEffect(session, currentPageIndex, settledRenderWidthPx, committedZoom) {
                        val nextIdx = currentPageIndex + 1
                        val prevIdx = currentPageIndex - 1
                        if (nextIdx in 0 until session.pageCount) {
                            session.renderPage(nextIdx, settledRenderWidthPx, committedZoom)
                        }
                        if (prevIdx in 0 until session.pageCount) {
                            session.renderPage(prevIdx, settledRenderWidthPx, committedZoom)
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(session) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        if (zoomScale > 1.15f) {
                                            applyPreviewZoom(1f, immediateCommit = true)
                                        } else {
                                            applyPreviewZoom(PreviewPaneLogic.PREVIEW_PDF_DOUBLE_TAP_ZOOM, immediateCommit = true)
                                        }
                                    },
                                )
                            }
                            .pointerInput(session) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        if (event.type == PointerEventType.Scroll && event.keyboardModifiers.isCtrlPressed) {
                                            val scrollY = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                            if (scrollY != 0f) {
                                                applyPreviewZoom(
                                                    if (scrollY < 0f) zoomScale * 1.12f else zoomScale / 1.12f,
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
                                .trackpadUnpressedMouseScroll(listState)
                                .testTag("preview_pdf_page_list"),
                            contentPadding = PaddingValues(vertical = 10.dp, horizontal = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            items(
                                count = session.pageCount,
                                key = { pageIdx -> "${entry.path}#$pageIdx" },
                            ) { pageIdx ->
                                PreviewPdfPageCard(
                                    session = session,
                                    pageIndex = pageIdx,
                                    displayWidthDp = displayPageWidthDp,
                                    renderWidthPx = settledRenderWidthPx,
                                    committedZoom = committedZoom,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewPdfPageCard(
    session: PdfDocumentSession,
    pageIndex: Int,
    displayWidthDp: Dp,
    renderWidthPx: Int,
    committedZoom: Float,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    var aspectRatio by remember(session, pageIndex) {
        mutableFloatStateOf(session.getPageAspectRatio(pageIndex))
    }
    var renderedBitmap by remember(session, pageIndex) {
        mutableStateOf<ImageBitmap?>(
            session.getExactCachedPage(pageIndex, renderWidthPx, committedZoom)
                ?: session.getBestCachedPage(pageIndex),
        )
    }

    LaunchedEffect(session, pageIndex, renderWidthPx, committedZoom) {
        val exact = session.getExactCachedPage(pageIndex, renderWidthPx, committedZoom)
        if (exact != null) {
            renderedBitmap = exact
            aspectRatio = session.getPageAspectRatio(pageIndex)
            return@LaunchedEffect
        }
        val bmp = session.renderPage(pageIndex, renderWidthPx, committedZoom)
        if (bmp != null) {
            renderedBitmap = bmp
            aspectRatio = session.getPageAspectRatio(pageIndex)
        }
    }

    val pageShape = RoundedCornerShape(3.dp)
    Box(
        modifier = Modifier
            .width(displayWidthDp)
            .aspectRatio(aspectRatio)
            .testTag("preview_pdf_page_$pageIndex")
            .shadow(3.dp, pageShape)
            .clip(pageShape)
            .background(Color.White)
            .border(FluentTokens.StrokeWidth, colors.strokeDefault, pageShape),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = renderedBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = "PDF 预览第 ${pageIndex + 1} 页",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("preview_pdf_page_bitmap_$pageIndex"),
            )
        } else {
            BasicText(
                text = "第 ${pageIndex + 1} 页…",
                style = typography.caption.copy(color = Color(0xFF666A73)),
            )
        }
    }
}

@Composable
private fun PreviewPdfPasswordCard(
    supportsUnlock: Boolean,
    wrongPassword: Boolean,
    password: String,
    showPlain: Boolean,
    onPasswordChange: (String) -> Unit,
    onTogglePlain: () -> Unit,
    onSubmit: () -> Unit,
    onOpenFullViewer: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val cardShape = RoundedCornerShape(FluentTokens.CornerLarge)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp)
            .clip(cardShape)
            .background(colors.layerCard)
            .border(FluentTokens.StrokeWidth, colors.strokeControl, cardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BasicText(
            text = "受密码保护的 PDF",
            style = typography.captionStrong.copy(color = colors.textPrimary),
        )
        if (supportsUnlock) {
            BasicText(
                text = if (wrongPassword) "密码不正确，请重试。" else "输入密码以在预览窗格中查看此文档。",
                style = typography.micro.copy(color = if (wrongPassword) colors.dangerFg else colors.textSecondary),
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
                keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FluentButton(
                    label = if (showPlain) "隐藏" else "显示",
                    variant = FluentButtonVariant.SUBTLE,
                    onClick = onTogglePlain,
                )
                FluentButton(
                    label = "解锁预览",
                    variant = FluentButtonVariant.ACCENT,
                    enabled = password.isNotEmpty(),
                    onClick = onSubmit,
                )
            }
        } else {
            BasicText(
                text = "当前 Android 版本低于 Android 15，暂不支持内置解密预览。",
                style = typography.micro.copy(color = colors.textSecondary),
            )
            FluentButton(
                label = "全屏打开",
                variant = FluentButtonVariant.ACCENT,
                onClick = onOpenFullViewer,
            )
        }
    }
}

@Composable
private fun PreviewImageBody(
    entry: FsEntry,
    backend: AccessBackend,
    isRealFileSystem: Boolean,
    maxInlineImageBytes: Long,
    resolveOps: (AccessBackend) -> PosixOpsAdapter,
    onOpenImageViewer: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    var isLoading by remember(entry.path, entry.modifiedEpochMs, backend) { mutableStateOf(true) }
    var outcome by remember(entry.path, entry.modifiedEpochMs, backend) {
        mutableStateOf<ImageDecodeOutcome?>(null)
    }

    LaunchedEffect(entry.path, entry.modifiedEpochMs, backend, isRealFileSystem) {
        outcome = null
        if (!isRealFileSystem) {
            isLoading = false
            outcome = ImageDecodeOutcome.Error("Mock 模式不解码本地图片")
            return@LaunchedEffect
        }
        isLoading = true
        delay(PreviewPaneLogic.SELECTION_DEBOUNCE_MS)
        val decoded = withContext(Dispatchers.IO) {
            ImageDecodeHelper.decode(
                path = entry.path,
                maxBytes = maxInlineImageBytes.coerceAtMost(ImageDecodeHelper.HARD_MEMORY_CAP_BYTES),
                maxEdgePx = 1600,
                ops = resolveOps(backend),
            )
        }
        if (!isActive) return@LaunchedEffect
        outcome = decoded
        isLoading = false
    }

    val asset = (outcome as? ImageDecodeOutcome.Success)?.asset

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.layerChrome)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (asset != null) {
                FluentBadge(
                    text = "${asset.originalWidth}×${asset.originalHeight}",
                    background = colors.accentSubtle,
                    foreground = colors.accent,
                )
            }
            FluentButton(
                label = "内置看图",
                leadingIcon = FluentIcon.Eye,
                variant = FluentButtonVariant.ACCENT,
                onClick = onOpenImageViewer,
                modifier = Modifier.testTag("preview_open_image_btn"),
            )
        }
        FluentHorizontalDivider()

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(if (colors.isDark) Color(0xFF1A1C20) else Color(0xFFE6E8EC))
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            when (val res = outcome) {
                null -> if (isLoading) {
                    BasicText(
                        text = "正在解码图片预览…",
                        style = typography.caption.copy(color = colors.textSecondary),
                    )
                }
                is ImageDecodeOutcome.Success -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                bitmap = res.asset.bitmap,
                                contentDescription = entry.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(FluentTokens.CornerSmall))
                                    .testTag("preview_image_bitmap"),
                            )
                        }
                        if (!res.asset.exifSummary.isNullOrBlank()) {
                            BasicText(
                                text = res.asset.exifSummary,
                                style = typography.micro.copy(color = colors.textSecondary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                is ImageDecodeOutcome.TooLarge -> {
                    PreviewHintCard(
                        category = FileIconCategory.IMAGE,
                        title = "图片体积超出预览上限",
                        subtitle = "${PathFormat.formatBytes(res.actualBytes)}（预览上限 ${PathFormat.formatBytes(res.maxBytes)}）",
                        actionLabel = "使用内置看图打开",
                        onAction = onOpenImageViewer,
                    )
                }
                is ImageDecodeOutcome.Error -> {
                    PreviewHintCard(
                        category = FileIconCategory.IMAGE,
                        title = "无法预览此图片",
                        subtitle = res.message,
                        actionLabel = "内置看图",
                        onAction = onOpenImageViewer,
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewTextBody(
    entry: FsEntry,
    backend: AccessBackend,
    isRealFileSystem: Boolean,
    resolveOps: (AccessBackend) -> PosixOpsAdapter,
    loadEntryDetails: suspend (FsEntry, AccessBackend) -> EntryPreviewDetails,
    onOpenTextEditor: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()

    var isLoading by remember(entry.path, entry.modifiedEpochMs, backend) { mutableStateOf(true) }
    var payload by remember(entry.path, entry.modifiedEpochMs, backend) {
        mutableStateOf<TextPreviewPayload?>(null)
    }
    var errorMsg by remember(entry.path, entry.modifiedEpochMs, backend) { mutableStateOf<String?>(null) }

    LaunchedEffect(entry.path, entry.modifiedEpochMs, backend, isRealFileSystem) {
        payload = null
        errorMsg = null
        isLoading = true
        delay(PreviewPaneLogic.SELECTION_DEBOUNCE_MS)
        val result = withContext(Dispatchers.IO) {
            runCatching {
                if (!isRealFileSystem) {
                    val details = loadEntryDetails(entry, backend)
                    val snippet = details.textSnippet ?: entry.previewSnippet.orEmpty()
                    TextPreviewPayload(
                        text = snippet,
                        isTruncated = false,
                        isBinary = false,
                        byteCount = snippet.toByteArray(StandardCharsets.UTF_8).size,
                    )
                } else {
                    val bytes = readBoundedBytes(
                        path = entry.path,
                        maxBytes = PreviewPaneLogic.MAX_TEXT_PREVIEW_BYTES,
                        ops = resolveOps(backend),
                    )
                    PreviewPaneLogic.decodeBoundedTextBytes(bytes, entry.sizeBytes)
                }
            }
        }
        if (!isActive) return@LaunchedEffect
        result.fold(
            onSuccess = { payload = it },
            onFailure = { errorMsg = it.message ?: "读取文本预览失败" },
        )
        isLoading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.layerChrome)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (payload != null && !payload!!.isBinary) {
                FluentBadge(
                    text = if (payload!!.isTruncated) "前 64 KiB" else PathFormat.formatBytes(payload!!.byteCount.toLong()),
                    background = colors.accentSubtle,
                    foreground = colors.accent,
                )
            }
            FluentButton(
                label = "内置编辑",
                leadingIcon = FluentIcon.Edit,
                variant = FluentButtonVariant.ACCENT,
                onClick = onOpenTextEditor,
                modifier = Modifier.testTag("preview_open_text_btn"),
            )
        }
        FluentHorizontalDivider()

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(colors.layerContent),
        ) {
            when {
                isLoading -> {
                    BasicText(
                        text = "正在加载文本预览…",
                        style = typography.caption.copy(color = colors.textSecondary),
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                errorMsg != null -> {
                    PreviewHintCard(
                        category = entry.iconCategory,
                        title = "无法读取文本预览",
                        subtitle = errorMsg!!,
                        actionLabel = "内置编辑",
                        onAction = onOpenTextEditor,
                    )
                }
                payload?.isBinary == true -> {
                    PreviewHintCard(
                        category = FileIconCategory.BINARY,
                        title = "检测到二进制内容",
                        subtitle = "此文件包含空字节，不适合作为纯文本预览。",
                        actionLabel = "内置编辑",
                        onAction = onOpenTextEditor,
                    )
                }
                payload != null -> {
                    val data = payload!!
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .trackpadUnpressedMouseScroll(vScroll)
                                .verticalScroll(vScroll)
                                .horizontalScroll(hScroll)
                                .padding(12.dp)
                                .testTag("preview_text_content"),
                        ) {
                            BasicText(
                                text = data.text.ifEmpty { "（空文件）" },
                                style = typography.monoCaption.copy(
                                    color = if (data.text.isEmpty()) colors.textSecondary else colors.textPrimary,
                                ),
                            )
                        }
                        if (data.isTruncated) {
                            FluentHorizontalDivider()
                            BasicText(
                                text = "仅展示前 64 KiB 内容，点击上方「内置编辑」查看完整文件。",
                                style = typography.micro.copy(color = colors.textSecondary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.layerSubChrome)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewMediaBody(
    entry: FsEntry,
    backend: AccessBackend,
    isVideo: Boolean,
    loadEntryDetails: suspend (FsEntry, AccessBackend) -> EntryPreviewDetails,
    loadDetailsThumbnail: (suspend (FsEntry, AccessBackend, Int) -> ImageBitmap?)?,
    onOpenBuiltInPlayer: () -> Unit,
    onOpenAudioOnly: (() -> Unit)? = null,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val scrollState = rememberScrollState()

    var coverBmp by remember(entry.path, entry.modifiedEpochMs, backend) { mutableStateOf<ImageBitmap?>(null) }
    var details by remember(entry.path, entry.modifiedEpochMs, backend) { mutableStateOf<EntryPreviewDetails?>(null) }

    LaunchedEffect(entry.path, entry.modifiedEpochMs, backend) {
        delay(PreviewPaneLogic.SELECTION_DEBOUNCE_MS)
        details = withContext(Dispatchers.IO) { loadEntryDetails(entry, backend) }
        if (isVideo && loadDetailsThumbnail != null) {
            coverBmp = loadDetailsThumbnail(entry, backend, 640)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .trackpadUnpressedMouseScroll(scrollState)
            .verticalScroll(scrollState)
            .padding(14.dp)
            .testTag(if (isVideo) "preview_video_card" else "preview_audio_card"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val cardShape = RoundedCornerShape(FluentTokens.CornerLarge)
        if (isVideo) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(cardShape)
                    .background(Color(0xFF14161A))
                    .border(FluentTokens.StrokeWidth, colors.strokeControl, cardShape),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = coverBmp
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = entry.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    FluentFileBadgeIcon(category = FileIconCategory.VIDEO, size = 48.dp)
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .size(120.dp)
                    .clip(cardShape)
                    .background(colors.layerCard)
                    .border(FluentTokens.StrokeWidth, colors.strokeDefault, cardShape),
                contentAlignment = Alignment.Center,
            ) {
                FluentFileBadgeIcon(category = FileIconCategory.AUDIO, size = 56.dp)
            }
        }

        BasicText(
            text = entry.name,
            style = typography.subtitle.copy(color = colors.textPrimary, textAlign = TextAlign.Center),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        val metaSummary = details?.videoInfoSummary
            ?: "${entry.typeLabel} · ${PathFormat.formatBytes(entry.sizeBytes)} · ${entry.modifiedLabel}"
        BasicText(
            text = metaSummary,
            style = typography.monoCaption.copy(color = colors.textSecondary, textAlign = TextAlign.Center),
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FluentButton(
                label = if (isVideo) "内置视频播放" else "内置音乐播放",
                leadingIcon = if (isVideo) FluentIcon.VideoFilm else FluentIcon.MusicNote,
                variant = FluentButtonVariant.ACCENT,
                onClick = onOpenBuiltInPlayer,
                modifier = Modifier.testTag(if (isVideo) "preview_open_video_btn" else "preview_open_audio_btn"),
            )
            if (isVideo && onOpenAudioOnly != null) {
                FluentButton(
                    label = "仅播音频",
                    leadingIcon = FluentIcon.MusicNote,
                    variant = FluentButtonVariant.STANDARD,
                    onClick = onOpenAudioOnly,
                    modifier = Modifier.testTag("preview_open_video_audio_only"),
                )
            }
        }

        BasicText(
            text = "预览窗格不会自动播放音视频，点击上方按钮开启内置播放器。",
            style = typography.micro.copy(color = colors.textSecondary, textAlign = TextAlign.Center),
        )
    }
}

@Composable
private fun PreviewFontBody(
    entry: FsEntry,
    backend: AccessBackend,
    isRealFileSystem: Boolean,
    resolveOps: (AccessBackend) -> PosixOpsAdapter,
    onOpenFontViewer: () -> Unit,
) {
    val context = LocalContext.current
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    var isLoading by remember(entry.path, backend) { mutableStateOf(true) }
    var outcome by remember(entry.path, backend) { mutableStateOf<FontLoadOutcome?>(null) }
    val session: FontLoadedSession? = (outcome as? FontLoadOutcome.Ready)?.session

    DisposableEffect(session) {
        onDispose {
            session?.close()
        }
    }

    LaunchedEffect(entry.path, backend, isRealFileSystem) {
        if (!isRealFileSystem) {
            isLoading = false
            outcome = FontLoadOutcome.Failed("Mock 预览模式暂不解码字体字节")
            return@LaunchedEffect
        }
        isLoading = true
        delay(PreviewPaneLogic.SELECTION_DEBOUNCE_MS)
        outcome = withContext(Dispatchers.IO) {
            FontSessionLoader.load(
                context = context,
                path = entry.path,
                fileNameHint = entry.name,
                ops = resolveOps(backend),
            )
        }
        isLoading = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("preview_font_body")
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = "正在加载字体实时预览…",
                        style = typography.caption.copy(color = colors.textSecondary),
                    )
                }
            }
            outcome is FontLoadOutcome.Failed -> {
                PreviewHintCard(
                    category = FileIconCategory.FONT,
                    title = "字体预览失败",
                    subtitle = (outcome as FontLoadOutcome.Failed).message,
                    actionLabel = "打开字体查看器",
                    onAction = onOpenFontViewer,
                )
            }
            session != null -> {
                val info = session.inspectResult
                val face = info.faces.firstOrNull()
                val fontFamily = remember(session) {
                    runCatching { session.fontFamilyForFace(0) }.getOrNull()
                }
                if (face != null && fontFamily != null) {
                    val cardShape = RoundedCornerShape(FluentTokens.CornerLarge)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(colors.layerContent)
                            .border(FluentTokens.StrokeWidth, colors.strokeDefault, cardShape)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FluentBadge(
                                text = info.containerFormat.badge,
                                background = colors.fontIndigo.copy(alpha = 0.16f),
                                foreground = colors.fontIndigo,
                            )
                            BasicText(
                                text = buildString {
                                    append(face.weightLabel)
                                    face.glyphCount?.let { append(" · $it 字形") }
                                    if (info.isCollection) append(" · ${info.faces.size} 款合集")
                                },
                                style = typography.micro.copy(color = colors.textSecondary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        BasicText(
                            text = face.displayTitle,
                            style = TextStyle(
                                fontFamily = fontFamily,
                                fontSize = 28.sp,
                                lineHeight = 34.sp,
                                color = colors.textPrimary,
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("preview_font_family_title"),
                        )

                        FluentHorizontalDivider()

                        val sampleLine = FontPreviewPresets.defaultWaterfallLine(face)
                        FontPreviewPresets.PREVIEW_PANE_WATERFALL_SP.forEach { spVal ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                BasicText(
                                    text = "${spVal}pt",
                                    style = typography.micro.copy(color = colors.accent),
                                    modifier = Modifier.width(30.dp),
                                )
                                BasicText(
                                    text = sampleLine,
                                    style = TextStyle(
                                        fontFamily = fontFamily,
                                        fontSize = spVal.sp,
                                        lineHeight = (spVal * 1.28f).sp,
                                        color = colors.textPrimary,
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FluentButton(
                            label = "打开完整字体查看器",
                            leadingIcon = FluentIcon.FontGlyph,
                            variant = FluentButtonVariant.ACCENT,
                            onClick = onOpenFontViewer,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("preview_open_font_btn"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewHintCard(
    title: String,
    subtitle: String,
    icon: FluentIcon? = null,
    category: FileIconCategory? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    testTagName: String? = null,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (testTagName != null) Modifier.testTag(testTagName) else Modifier)
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            when {
                category != null -> FluentFileBadgeIcon(category = category, size = 44.dp)
                icon != null -> FluentGlyph(icon = icon, tint = colors.textSecondary, size = 34.dp)
            }
            BasicText(
                text = title,
                style = typography.subtitle.copy(color = colors.textPrimary, textAlign = TextAlign.Center),
            )
            BasicText(
                text = subtitle,
                style = typography.caption.copy(color = colors.textSecondary, textAlign = TextAlign.Center),
            )
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FluentButton(
                        label = actionLabel,
                        variant = FluentButtonVariant.ACCENT,
                        onClick = onAction,
                    )
                    if (secondaryActionLabel != null && onSecondaryAction != null) {
                        FluentButton(
                            label = secondaryActionLabel,
                            variant = FluentButtonVariant.STANDARD,
                            onClick = onSecondaryAction,
                        )
                    }
                }
            }
        }
    }
}

private fun readBoundedBytes(
    path: String,
    maxBytes: Int,
    ops: PosixOpsAdapter,
): ByteArray {
    val out = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
    val buf = ByteArray(8 * 1024)
    var remaining = maxBytes
    ops.openInputStream(path).use { input ->
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(buf.size, remaining))
            if (n <= 0) break
            out.write(buf, 0, n)
            remaining -= n
        }
    }
    return out.toByteArray()
}
