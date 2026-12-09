package io.github.eltancex.ftsfilemanager.ui.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.preview.ImageDecodeHelper
import io.github.eltancex.ftsfilemanager.preview.ImageDecodeOutcome
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentVerticalDivider
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun FluentImageViewerDialog(
    initialEntry: FsEntry,
    siblingImages: List<FsEntry>,
    backend: AccessBackend,
    resolveOps: (AccessBackend) -> PosixOpsAdapter,
    onOpenProperties: (FsEntry) -> Unit,
    onOpenExternal: ((FsEntry) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    val gallery = remember(initialEntry.path, siblingImages) {
        if (siblingImages.any { it.path == initialEntry.path }) siblingImages else listOf(initialEntry)
    }
    val initialIndex = remember(initialEntry.path, gallery) {
        gallery.indexOfFirst { it.path == initialEntry.path }.coerceAtLeast(0)
    }
    var currentIndex by remember(initialEntry.path, gallery) { mutableIntStateOf(initialIndex) }
    val currentEntry = gallery.getOrElse(currentIndex) { initialEntry }

    var isLoading by remember(currentEntry.path, backend) { mutableStateOf(true) }
    var decodeOutcome by remember(currentEntry.path, backend) { mutableStateOf<ImageDecodeOutcome?>(null) }

    var scale by remember(currentEntry.path) { mutableFloatStateOf(1f) }
    var offsetX by remember(currentEntry.path) { mutableFloatStateOf(0f) }
    var offsetY by remember(currentEntry.path) { mutableFloatStateOf(0f) }
    var rotationDegrees by remember(currentEntry.path) { mutableFloatStateOf(0f) }
    var showCheckerboard by remember { mutableStateOf(true) }
    var swipeAccumulatorX by remember(currentEntry.path) { mutableFloatStateOf(0f) }

    LaunchedEffect(currentEntry.path, backend) {
        isLoading = true
        decodeOutcome = withContext(Dispatchers.IO) {
            ImageDecodeHelper.decode(
                path = currentEntry.path,
                maxBytes = ImageDecodeHelper.HARD_MEMORY_CAP_BYTES,
                ops = resolveOps(backend),
            )
        }
        isLoading = false
    }

    fun resetTransform() {
        scale = 1f
        offsetX = 0f
        offsetY = 0f
        swipeAccumulatorX = 0f
    }

    fun zoomBy(factor: Float) {
        val next = (scale * factor).coerceIn(0.5f, 8f)
        scale = next
        if (next <= 1.02f) {
            offsetX = 0f
            offsetY = 0f
        }
    }

    fun goPrev() {
        if (gallery.size <= 1) return
        currentIndex = if (currentIndex > 0) currentIndex - 1 else gallery.lastIndex
    }

    fun goNext() {
        if (gallery.size <= 1) return
        currentIndex = (currentIndex + 1) % gallery.size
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
                .padding(horizontal = 14.dp, vertical = 14.dp)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Escape -> {
                            onDismiss()
                            true
                        }
                        Key.DirectionLeft -> {
                            goPrev()
                            true
                        }
                        Key.DirectionRight -> {
                            goNext()
                            true
                        }
                        Key.Equals, Key.Plus, Key.NumPadAdd -> {
                            zoomBy(1.25f)
                            true
                        }
                        Key.Minus, Key.NumPadSubtract -> {
                            zoomBy(0.8f)
                            true
                        }
                        Key.Zero, Key.NumPad0 -> {
                            resetTransform()
                            true
                        }
                        Key.R -> {
                            rotationDegrees = (rotationDegrees + 90f) % 360f
                            true
                        }
                        else -> false
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val targetWidth = 1160.dp.coerceAtMost(maxWidth)
            val targetMinWidth = 340.dp.coerceAtMost(targetWidth)
            Column(
                modifier = Modifier
                    .widthIn(min = targetMinWidth, max = targetWidth)
                    .fillMaxWidth()
                    .fillMaxHeight(0.94f)
                    .testTag("image_viewer_dialog")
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
                    FluentFileBadgeIcon(category = FileIconCategory.IMAGE, size = 20.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BasicText(
                                text = currentEntry.name,
                                style = typography.subtitle.copy(color = colors.textPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (gallery.size > 1) {
                                FluentBadge(
                                    text = "${currentIndex + 1} / ${gallery.size}",
                                    background = colors.accentSubtle,
                                    foreground = colors.accent,
                                    modifier = Modifier.testTag("image_viewer_counter"),
                                )
                            }
                            if (backend != AccessBackend.ORDINARY) {
                                val (bBg, bFg) = when (backend) {
                                    AccessBackend.ROOT -> colors.rootBadgeBg to colors.rootBadgeFg
                                    AccessBackend.SHIZUKU -> colors.shizukuBadgeBg to colors.shizukuBadgeFg
                                    AccessBackend.SMB, AccessBackend.SFTP, AccessBackend.FTP, AccessBackend.FTPS -> colors.remoteBadgeBg to colors.remoteBadgeFg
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
                            text = currentEntry.path,
                            style = typography.monoCaption.copy(color = colors.textSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    FluentIconButton(
                        icon = FluentIcon.Dismiss,
                        contentDescription = "关闭图片查看器",
                        onClick = onDismiss,
                        modifier = Modifier.testTag("image_viewer_close_btn"),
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
                    FluentButton(
                        label = "缩小 (-)",
                        onClick = { zoomBy(0.8f) },
                        modifier = Modifier.testTag("image_zoom_out"),
                    )
                    BasicText(
                        text = "${(scale * 100f).roundToInt()}%",
                        style = typography.monoCaption.copy(color = colors.textPrimary),
                        modifier = Modifier
                            .widthIn(min = 44.dp)
                            .testTag("image_zoom_label"),
                    )
                    FluentButton(
                        label = "放大 (+)",
                        onClick = { zoomBy(1.25f) },
                        modifier = Modifier.testTag("image_zoom_in"),
                    )
                    FluentButton(
                        label = "适应窗口",
                        active = abs(scale - 1f) < 0.05f && offsetX == 0f && offsetY == 0f,
                        onClick = ::resetTransform,
                        modifier = Modifier.testTag("image_zoom_fit"),
                    )
                    FluentButton(
                        label = "旋转 90°",
                        leadingIcon = FluentIcon.Refresh,
                        onClick = { rotationDegrees = (rotationDegrees + 90f) % 360f },
                        modifier = Modifier.testTag("image_rotate_btn"),
                    )
                    FluentButton(
                        label = "透明网格",
                        active = showCheckerboard,
                        onClick = { showCheckerboard = !showCheckerboard },
                    )
                    if (gallery.size > 1) {
                        FluentVerticalDivider(height = 20.dp)
                        FluentButton(
                            label = "上一张",
                            leadingIcon = FluentIcon.ArrowLeft,
                            onClick = ::goPrev,
                            modifier = Modifier.testTag("image_prev_btn"),
                        )
                        FluentButton(
                            label = "下一张",
                            leadingIcon = FluentIcon.ArrowRight,
                            onClick = ::goNext,
                            modifier = Modifier.testTag("image_next_btn"),
                        )
                    }
                    FluentVerticalDivider(height = 20.dp)
                    FluentButton(
                        label = "属性",
                        leadingIcon = FluentIcon.Info,
                        onClick = { onOpenProperties(currentEntry) },
                    )
                    if (onOpenExternal != null && backend == AccessBackend.ORDINARY) {
                        FluentButton(
                            label = "外部打开",
                            onClick = { onOpenExternal(currentEntry) },
                            modifier = Modifier.testTag("image_open_external"),
                        )
                    }
                }

                FluentHorizontalDivider()

                // 3. Interactive viewport canvas
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                        .background(Color(0xFF1A1B1E))
                        .pointerInput(currentEntry.path) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.type == PointerEventType.Scroll) {
                                        val scrollY = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                        if (scrollY != 0f) {
                                            zoomBy(if (scrollY < 0f) 1.15f else 0.87f)
                                        }
                                    }
                                }
                            }
                        }
                        .pointerInput(currentEntry.path, gallery.size) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                if (abs(zoom - 1f) > 0.005f) {
                                    val nextScale = (scale * zoom).coerceIn(0.5f, 8f)
                                    scale = nextScale
                                    if (nextScale <= 1.02f) {
                                        offsetX = 0f
                                        offsetY = 0f
                                    }
                                    swipeAccumulatorX = 0f
                                } else if (scale > 1.02f) {
                                    offsetX += pan.x
                                    offsetY += pan.y
                                    swipeAccumulatorX = 0f
                                } else if (gallery.size > 1) {
                                    swipeAccumulatorX += pan.x
                                    if (swipeAccumulatorX > 140f) {
                                        swipeAccumulatorX = 0f
                                        goPrev()
                                    } else if (swipeAccumulatorX < -140f) {
                                        swipeAccumulatorX = 0f
                                        goNext()
                                    }
                                }
                            }
                        }
                        .pointerInput(currentEntry.path) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (scale > 1.05f) {
                                        resetTransform()
                                    } else {
                                        scale = 2.5f
                                        offsetX = 0f
                                        offsetY = 0f
                                    }
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (showCheckerboard) {
                        CheckerboardBackdrop(modifier = Modifier.fillMaxSize())
                    }

                    when (val outcome = decodeOutcome) {
                        null -> if (isLoading) {
                            BasicText(
                                text = "正在安全解码图像…",
                                style = typography.body.copy(color = Color(0xFFE0E0E0)),
                            )
                        }
                        is ImageDecodeOutcome.TooLarge -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(24.dp),
                            ) {
                                BasicText(
                                    text = "图像体积 (${PathFormat.formatBytes(outcome.actualBytes)}) 超过内存保护上限 (${PathFormat.formatBytes(outcome.maxBytes)})",
                                    style = typography.subtitle.copy(color = Color.White),
                                )
                                if (onOpenExternal != null && backend == AccessBackend.ORDINARY) {
                                    FluentButton(
                                        label = "使用外部图片应用打开",
                                        variant = FluentButtonVariant.ACCENT,
                                        onClick = { onOpenExternal(currentEntry) },
                                    )
                                }
                            }
                        }
                        is ImageDecodeOutcome.Error -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(24.dp),
                            ) {
                                BasicText(
                                    text = outcome.message,
                                    style = typography.body.copy(color = Color(0xFFFF8A80)),
                                )
                                if (onOpenExternal != null && backend == AccessBackend.ORDINARY) {
                                    FluentButton(
                                        label = "改用外部应用打开",
                                        onClick = { onOpenExternal(currentEntry) },
                                    )
                                }
                            }
                        }
                        is ImageDecodeOutcome.Success -> {
                            Image(
                                bitmap = outcome.asset.bitmap,
                                contentDescription = currentEntry.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp)
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        translationX = offsetX
                                        translationY = offsetY
                                        rotationZ = rotationDegrees
                                    }
                                    .testTag("image_viewer_bitmap"),
                            )
                        }
                    }

                    if (gallery.size > 1) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 12.dp)
                                .size(42.dp)
                                .clip(RoundedCornerShape(FluentTokens.CornerLarge))
                                .background(Color.Black.copy(alpha = 0.52f))
                                .border(
                                    FluentTokens.StrokeWidth,
                                    Color.White.copy(alpha = 0.22f),
                                    RoundedCornerShape(FluentTokens.CornerLarge),
                                )
                                .clickable(onClick = ::goPrev),
                            contentAlignment = Alignment.Center,
                        ) {
                            FluentGlyph(
                                icon = FluentIcon.ArrowLeft,
                                tint = Color.White,
                                size = 18.dp,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 12.dp)
                                .size(42.dp)
                                .clip(RoundedCornerShape(FluentTokens.CornerLarge))
                                .background(Color.Black.copy(alpha = 0.52f))
                                .border(
                                    FluentTokens.StrokeWidth,
                                    Color.White.copy(alpha = 0.22f),
                                    RoundedCornerShape(FluentTokens.CornerLarge),
                                )
                                .clickable(onClick = ::goNext),
                            contentAlignment = Alignment.Center,
                        ) {
                            FluentGlyph(
                                icon = FluentIcon.ArrowRight,
                                tint = Color.White,
                                size = 18.dp,
                            )
                        }
                    }
                }

                FluentHorizontalDivider()

                // 4. Bottom EXIF & resolution info bar
                val successAsset = (decodeOutcome as? ImageDecodeOutcome.Success)?.asset
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerChrome)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (successAsset != null) {
                        BasicText(
                            text = "${successAsset.originalWidth} × ${successAsset.originalHeight} px",
                            style = typography.monoCaption.copy(color = colors.textPrimary),
                            modifier = Modifier.testTag("image_meta_resolution"),
                        )
                        BasicText(
                            text = "${PathFormat.formatBytes(successAsset.fileBytes)} · ${successAsset.mimeType}",
                            style = typography.monoCaption.copy(color = colors.textSecondary),
                        )
                        if (successAsset.sampleSize > 1) {
                            BasicText(
                                text = "1/${successAsset.sampleSize}x 降采样安全渲染 (${successAsset.decodedWidth}×${successAsset.decodedHeight})",
                                style = typography.micro.copy(color = colors.accent),
                            )
                        }
                        successAsset.exifSummary?.let { exif ->
                            BasicText(
                                text = exif,
                                style = typography.monoCaption.copy(color = colors.textSecondary),
                            )
                        }
                    } else {
                        BasicText(
                            text = "${currentEntry.typeLabel} · ${PathFormat.formatBytes(currentEntry.sizeBytes)}",
                            style = typography.monoCaption.copy(color = colors.textSecondary),
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f, fill = false))
                    BasicText(
                        text = "双指/滚轮缩放 · 双击切换 2.5x · ←/→ 切图 · R 旋转",
                        style = typography.micro.copy(color = colors.textSecondary),
                    )
                }
            }
        }
    }
}

@Composable
private fun CheckerboardBackdrop(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val tile = 20.dp.toPx()
        val c1 = Color(0xFF202226)
        val c2 = Color(0xFF282B30)
        val cols = (size.width / tile).toInt() + 1
        val rows = (size.height / tile).toInt() + 1
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                drawRect(
                    color = if ((r + c) % 2 == 0) c1 else c2,
                    topLeft = Offset(c * tile, r * tile),
                    size = Size(tile, tile),
                )
            }
        }
    }
}
