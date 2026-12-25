package io.github.eltancex.ftsfilemanager.ui.explorer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.nativebridge.CapabilitySnapshot
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedConnectionsState
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.EntryPreviewDetails
import io.github.eltancex.ftsfilemanager.vfs.FolderSizeSnapshot
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Locale

@Composable
fun FluentDetailsPane(
    tab: TabState,
    capabilities: CapabilitySnapshot,
    windowWidthDp: Int,
    windowHeightDp: Int,
    supportsWriteMutations: Boolean,
    onCopyPath: (String) -> Unit,
    onRenameEntry: (FsEntry) -> Unit,
    onOpenExternal: (FsEntry) -> Unit,
    onOpenWith: ((FsEntry) -> Unit)? = null,
    onOpenProperties: (FsEntry) -> Unit = {},
    onOpenMultiProperties: (() -> Unit)? = null,
    onOpenViewer: (FsEntry) -> Unit = {},
    onOpenHexEditor: (FsEntry) -> Unit = {},
    onOpenTextEditor: (FsEntry) -> Unit = {},
    onOpenImageViewer: (FsEntry) -> Unit = {},
    onOpenPdfViewer: (FsEntry) -> Unit = {},
    onOpenFontViewer: (FsEntry) -> Unit = {},
    onOpenAudioPlayer: (FsEntry) -> Unit = {},
    onOpenVideoPlayer: (FsEntry) -> Unit = {},
    onOpenArchive: (FsEntry) -> Unit = {},
    onOpenChecksum: (FsEntry) -> Unit = {},
    privilegedState: PrivilegedConnectionsState = PrivilegedConnectionsState(),
    onInstallApkPrivileged: ((FsEntry, AccessBackend) -> Unit)? = null,
    isPathPinned: (String, AccessBackend) -> Boolean = { _, _ -> false },
    onTogglePinPath: ((path: String, label: String, backend: AccessBackend) -> Unit)? = null,
    measureFolderSize: ((String, AccessBackend) -> Flow<FolderSizeSnapshot>)? = null,
    selectionSize: SelectionSizeState? = null,
    onStartSelectionSizeMeasure: (() -> Unit)? = null,
    onCancelSelectionSizeMeasure: (() -> Unit)? = null,
    loadEntryDetails: suspend (FsEntry, AccessBackend) -> EntryPreviewDetails,
    loadThumbnail: (suspend (FsEntry, Int) -> ImageBitmap?)? = null,
    loadDetailsThumbnail: (suspend (FsEntry, AccessBackend, Int) -> ImageBitmap?)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val selected = tab.selectedEntries
    var probeExpanded by remember { mutableStateOf(false) }
    val detailsScrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxHeight()
            .testTag("details_pane")
            .background(colors.layerChrome)
            .trackpadUnpressedMouseScroll(detailsScrollState)
            .verticalScroll(detailsScrollState)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (selected.size) {
            0 -> {
                PreviewHeaderCard(
                    category = FileIconCategory.FOLDER,
                    thumbnail = null,
                    title = tab.title,
                    subtitle = "${tab.entries.size} 个项目 · ${tab.backend.displayLabel}",
                )
                DetailMetaBlock("当前路径", tab.path, monospace = true)
                DetailMetaBlock("挂载属性", if (tab.isReadOnlyMount) "只读 (ro)" else "可读写 (rw)")
                if (tab.totalSpaceBytes > 0L) {
                    DetailMetaBlock(
                        "卷剩余 / 总容量",
                        "${PathFormat.formatBytes(tab.availableSpaceBytes)} / ${PathFormat.formatBytes(tab.totalSpaceBytes)}",
                        monospace = true,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FluentButton(
                        label = "复制目录路径",
                        leadingIcon = FluentIcon.Copy,
                        variant = FluentButtonVariant.STANDARD,
                        onClick = { onCopyPath(tab.path) },
                    )
                    if (onTogglePinPath != null) {
                        val pinned = isPathPinned(tab.path, tab.backend)
                        FluentButton(
                            label = if (pinned) "取消固定" else "固定到快速访问",
                            leadingIcon = FluentIcon.Pin,
                            variant = FluentButtonVariant.STANDARD,
                            active = pinned,
                            onClick = { onTogglePinPath(tab.path, tab.title, tab.backend) },
                            modifier = Modifier.testTag("details_pin_current_dir"),
                        )
                    }
                }
                if (measureFolderSize != null) {
                    DetailsFolderSizeSection(
                        path = tab.path,
                        backend = tab.backend,
                        measureFolderSize = measureFolderSize,
                    )
                }
            }
            1 -> {
                val entry = selected.first()
                var details by remember(entry.path, entry.modifiedEpochMs) {
                    mutableStateOf<EntryPreviewDetails?>(null)
                }
                var previewBmp by remember(entry.path, entry.modifiedEpochMs) {
                    mutableStateOf<ImageBitmap?>(null)
                }

                LaunchedEffect(entry.path, entry.modifiedEpochMs, tab.backend) {
                    details = withContext(Dispatchers.IO) { loadEntryDetails(entry, tab.backend) }
                }
                if (entry.supportsThumbnail) {
                    val isPdfPreview = entry.extensionLower == "pdf"
                    val isVideoPreview = BuiltInFileRouter.isVideoFileName(entry.name)
                    val targetThumbPx = when {
                        isVideoPreview -> 480
                        isPdfPreview -> 384
                        else -> 256
                    }
                    LaunchedEffect(entry.path, entry.modifiedEpochMs, tab.backend) {
                        previewBmp = when {
                            loadDetailsThumbnail != null -> loadDetailsThumbnail(entry, tab.backend, targetThumbPx)
                            loadThumbnail != null && tab.backend == AccessBackend.ORDINARY -> loadThumbnail(entry, targetThumbPx)
                            else -> null
                        }
                    }
                }

                val pdfBadge = details?.pdfCompactBadge ?: details?.pdfInfoSummary
                val videoBadge = details?.videoCompactBadge ?: details?.videoInfoSummary
                val headerExtraBadge = pdfBadge ?: videoBadge
                val headerExtraBadgeTag = when {
                    pdfBadge != null -> "details_pdf_info"
                    videoBadge != null -> "details_video_info"
                    else -> null
                }
                PreviewHeaderCard(
                    category = entry.iconCategory,
                    thumbnail = previewBmp,
                    title = entry.name,
                    subtitle = "${entry.typeLabel} · ${PathFormat.formatBytes(entry.sizeBytes)}",
                    extraBadge = headerExtraBadge,
                    extraBadgeTag = headerExtraBadgeTag,
                )
                val isImageFile = !entry.isDirectory && BuiltInFileRouter.isImageFileName(entry.name)
                val isPdfFile = !entry.isDirectory && BuiltInFileRouter.isPdfFileName(entry.name)
                val isFontFile = !entry.isDirectory && BuiltInFileRouter.isFontFileName(entry.name)
                val isAudioFile = !entry.isDirectory && BuiltInFileRouter.isAudioFileName(entry.name)
                val isTsExtension = !entry.isDirectory && entry.name.endsWith(".ts", ignoreCase = true)
                val isVideoFile = !entry.isDirectory && BuiltInFileRouter.isVideoFileName(entry.name) &&
                    (!isTsExtension || (entry.sizeBytes ?: 0L) > 256L * 1024L || details?.videoInfoSummary != null)
                val isTextFile = !entry.isDirectory && !isVideoFile && BuiltInFileRouter.isTextEditableFileName(entry.name)
                val isApkFile = !entry.isDirectory && BuiltInFileRouter.isApkFileName(entry.name)
                val quickInstallBackend: AccessBackend? = when {
                    !isApkFile || onInstallApkPrivileged == null -> null
                    tab.backend == AccessBackend.ROOT -> AccessBackend.ROOT
                    tab.backend == AccessBackend.SHIZUKU -> AccessBackend.SHIZUKU
                    privilegedState.root.isConnected -> AccessBackend.ROOT
                    privilegedState.shizuku.isConnected -> AccessBackend.SHIZUKU
                    else -> null
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isTextFile) {
                        FluentButton(
                            label = "内置编辑",
                            leadingIcon = FluentIcon.Edit,
                            variant = FluentButtonVariant.ACCENT,
                            onClick = { onOpenTextEditor(entry) },
                            modifier = Modifier.testTag("details_open_text_editor"),
                        )
                    } else if (isImageFile) {
                        FluentButton(
                            label = "内置看图",
                            leadingIcon = FluentIcon.Eye,
                            variant = FluentButtonVariant.ACCENT,
                            onClick = { onOpenImageViewer(entry) },
                            modifier = Modifier.testTag("details_open_image_viewer"),
                        )
                    } else if (isPdfFile) {
                        FluentButton(
                            label = "内置阅读",
                            leadingIcon = FluentIcon.Eye,
                            variant = FluentButtonVariant.ACCENT,
                            onClick = { onOpenPdfViewer(entry) },
                            modifier = Modifier.testTag("details_open_pdf_viewer"),
                        )
                    } else if (isFontFile) {
                        FluentButton(
                            label = "查看字体",
                            leadingIcon = FluentIcon.FontGlyph,
                            variant = FluentButtonVariant.ACCENT,
                            onClick = { onOpenFontViewer(entry) },
                            modifier = Modifier.testTag("details_open_font_viewer"),
                        )
                    } else if (isAudioFile) {
                        FluentButton(
                            label = "内置播放",
                            leadingIcon = FluentIcon.MusicNote,
                            variant = FluentButtonVariant.ACCENT,
                            onClick = { onOpenAudioPlayer(entry) },
                            modifier = Modifier.testTag("details_open_audio_player"),
                        )
                    } else if (isVideoFile) {
                        FluentButton(
                            label = "内置播放",
                            leadingIcon = FluentIcon.VideoFilm,
                            variant = FluentButtonVariant.ACCENT,
                            onClick = { onOpenVideoPlayer(entry) },
                            modifier = Modifier.testTag("details_open_video_player"),
                        )
                        FluentButton(
                            label = "仅播音频",
                            leadingIcon = FluentIcon.MusicNote,
                            variant = FluentButtonVariant.STANDARD,
                            onClick = { onOpenAudioPlayer(entry) },
                            modifier = Modifier.testTag("details_open_video_audio_only"),
                        )
                    } else if (isApkFile && tab.backend.isPrivileged && quickInstallBackend != null) {
                        FluentButton(
                            label = if (quickInstallBackend == AccessBackend.ROOT) "Root 安装" else "Shizuku 安装",
                            leadingIcon = FluentIcon.Shield,
                            variant = FluentButtonVariant.ACCENT,
                            onClick = { onInstallApkPrivileged?.invoke(entry, quickInstallBackend) },
                            modifier = Modifier.testTag("details_install_apk_priv"),
                        )
                    } else if (!entry.isDirectory && !tab.backend.isPrivileged) {
                        FluentButton(
                            label = if (onOpenWith != null) "打开方式…" else "外部打开",
                            leadingIcon = if (onOpenWith != null) FluentIcon.OpenInNew else null,
                            variant = FluentButtonVariant.ACCENT,
                            onClick = { onOpenWith?.invoke(entry) ?: onOpenExternal(entry) },
                            modifier = Modifier.testTag(if (onOpenWith != null) "details_open_with" else "details_open_external"),
                        )
                    }
                    if (isApkFile && tab.backend == AccessBackend.ORDINARY && quickInstallBackend != null) {
                        FluentButton(
                            label = if (quickInstallBackend == AccessBackend.ROOT) "Root 安装" else "Shizuku 安装",
                            leadingIcon = FluentIcon.Shield,
                            variant = FluentButtonVariant.STANDARD,
                            onClick = { onInstallApkPrivileged?.invoke(entry, quickInstallBackend) },
                            modifier = Modifier.testTag("details_install_apk_priv"),
                        )
                    }
                    if (!entry.isDirectory && (isTextFile || isImageFile || isPdfFile || isAudioFile || isVideoFile || tab.backend.isPrivileged)) {
                        if (onOpenWith != null) {
                            FluentButton(
                                label = "打开方式…",
                                leadingIcon = FluentIcon.OpenInNew,
                                variant = FluentButtonVariant.STANDARD,
                                onClick = { onOpenWith(entry) },
                                modifier = Modifier.testTag("details_open_with"),
                            )
                        } else if (tab.backend == AccessBackend.ORDINARY) {
                            FluentButton(
                                label = "外部打开",
                                variant = FluentButtonVariant.STANDARD,
                                onClick = { onOpenExternal(entry) },
                                modifier = Modifier.testTag("details_open_external"),
                            )
                        }
                    }
                    FluentButton(
                        label = "属性/权限",
                        variant = if (entry.isDirectory || (!isTextFile && !isImageFile && !isPdfFile && !isAudioFile && !isVideoFile && !(isApkFile && tab.backend != AccessBackend.ORDINARY) && tab.backend != AccessBackend.ORDINARY)) {
                            FluentButtonVariant.ACCENT
                        } else {
                            FluentButtonVariant.STANDARD
                        },
                        onClick = { onOpenProperties(entry) },
                        modifier = Modifier.testTag("details_properties"),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FluentButton(
                        label = "复制路径",
                        leadingIcon = FluentIcon.Copy,
                        variant = FluentButtonVariant.STANDARD,
                        onClick = { onCopyPath(entry.path) },
                    )
                    if (!entry.isDirectory) {
                        FluentButton(
                            label = "只读查看",
                            variant = FluentButtonVariant.STANDARD,
                            onClick = { onOpenViewer(entry) },
                            modifier = Modifier.testTag("details_open_viewer"),
                        )
                        FluentButton(
                            label = "Hex 编辑",
                            variant = FluentButtonVariant.STANDARD,
                            onClick = { onOpenHexEditor(entry) },
                            modifier = Modifier.testTag("details_open_hex_editor"),
                        )
                        if (ArchiveFormat.isSupportedArchive(entry.name)) {
                            FluentButton(
                                label = "浏览归档",
                                variant = FluentButtonVariant.STANDARD,
                                onClick = { onOpenArchive(entry) },
                                modifier = Modifier.testTag("details_open_archive"),
                            )
                        }
                        FluentButton(
                            label = "校验和",
                            variant = FluentButtonVariant.STANDARD,
                            onClick = { onOpenChecksum(entry) },
                            modifier = Modifier.testTag("details_open_checksum"),
                        )
                    }
                }
                if (supportsWriteMutations && !tab.isReadOnlyMount) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FluentButton(
                            label = "重命名",
                            leadingIcon = FluentIcon.Rename,
                            variant = FluentButtonVariant.STANDARD,
                            onClick = { onRenameEntry(entry) },
                        )
                        if (entry.isDirectory && onTogglePinPath != null) {
                            val pinned = isPathPinned(entry.path, tab.backend)
                            FluentButton(
                                label = if (pinned) "取消固定" else "固定到快速访问",
                                leadingIcon = FluentIcon.Pin,
                                variant = FluentButtonVariant.STANDARD,
                                active = pinned,
                                onClick = { onTogglePinPath(entry.path, entry.name, tab.backend) },
                                modifier = Modifier.testTag("details_pin_selected_dir"),
                            )
                        }
                    }
                } else if (entry.isDirectory && onTogglePinPath != null) {
                    val pinned = isPathPinned(entry.path, tab.backend)
                    FluentButton(
                        label = if (pinned) "取消固定" else "固定到快速访问",
                        leadingIcon = FluentIcon.Pin,
                        variant = FluentButtonVariant.STANDARD,
                        active = pinned,
                        onClick = { onTogglePinPath(entry.path, entry.name, tab.backend) },
                        modifier = Modifier.testTag("details_pin_selected_dir"),
                    )
                }
                if (entry.isDirectory && measureFolderSize != null) {
                    DetailsFolderSizeSection(
                        path = entry.path,
                        backend = tab.backend,
                        measureFolderSize = measureFolderSize,
                    )
                }

                FluentHorizontalDivider()
                DetailMetaBlock("完整路径", entry.path, monospace = true)
                if (entry.symlinkTarget != null) {
                    DetailMetaBlock("符号链接目标", entry.symlinkTarget, monospace = true)
                }
                DetailMetaBlock("修改时间", entry.modifiedLabel, monospace = true)
                DetailMetaBlock("POSIX 权限", entry.posixMode, monospace = true)
                DetailMetaBlock("所有者 (UID:GID)", entry.owner, monospace = true)
                DetailMetaBlock(
                    "SELinux Context",
                    details?.selinuxContext ?: entry.selinuxContext,
                    monospace = true,
                )

                val apkInfo = details?.apkInfoSummary
                if (apkInfo != null) {
                    FluentHorizontalDivider()
                    DetailMetaBlock("APK 包信息", apkInfo, monospace = true)
                }

                val pdfInfo = details?.pdfInfoSummary
                if (pdfInfo != null) {
                    FluentHorizontalDivider()
                    DetailMetaBlock(
                        label = "PDF 文档信息",
                        value = pdfInfo,
                        monospace = true,
                    )
                }

                val videoInfo = details?.videoInfoSummary
                if (videoInfo != null) {
                    FluentHorizontalDivider()
                    DetailMetaBlock(
                        label = "视频媒体信息",
                        value = videoInfo,
                        monospace = true,
                    )
                }

                val snippet = details?.textSnippet ?: entry.previewSnippet
                if (snippet != null) {
                    FluentHorizontalDivider()
                    BasicText(
                        text = "快速文本预览",
                        style = typography.captionStrong.copy(color = colors.textPrimary),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                            .background(colors.layerContent)
                            .border(
                                FluentTokens.StrokeWidth,
                                colors.strokeDefault,
                                RoundedCornerShape(FluentTokens.CornerMedium),
                            )
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp),
                    ) {
                        BasicText(
                            text = snippet,
                            style = typography.monoCaption.copy(color = colors.textSecondary),
                        )
                    }
                }
            }
            else -> {
                val totalFileBytes = selected.asSequence()
                    .filter { !it.isDirectory }
                    .mapNotNull { it.sizeBytes }
                    .sum()
                val dirCount = selected.count { it.isDirectory }
                val fileCount = selected.size - dirCount
                val headerCategory = when {
                    selected.all { it.isDirectory } -> FileIconCategory.FOLDER
                    selected.all { it.iconCategory == FileIconCategory.ARCHIVE } -> FileIconCategory.ARCHIVE
                    selected.all { it.iconCategory == FileIconCategory.APK } -> FileIconCategory.APK
                    else -> FileIconCategory.DOCUMENT
                }
                PreviewHeaderCard(
                    category = headerCategory,
                    thumbnail = null,
                    title = "已选中 ${selected.size} 个项目",
                    subtitle = "$dirCount 个文件夹 · $fileCount 个文件",
                )
                if (onOpenMultiProperties != null) {
                    FluentButton(
                        label = "属性与总大小",
                        leadingIcon = FluentIcon.Info,
                        variant = FluentButtonVariant.ACCENT,
                        onClick = onOpenMultiProperties,
                        modifier = Modifier.testTag("details_multi_properties"),
                    )
                }
                DetailsMultiSelectionSizeSection(
                    tab = tab,
                    selected = selected,
                    dirCount = dirCount,
                    directFileBytes = totalFileBytes,
                    selectionSize = selectionSize,
                    onStartMeasure = onStartSelectionSizeMeasure,
                    onCancelMeasure = onCancelSelectionSizeMeasure,
                )
                DetailMetaBlock("所在目录", tab.path, monospace = true)
            }
        }

        FluentHorizontalDivider()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(FluentTokens.CornerSmall))
                .clickable { probeExpanded = !probeExpanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FluentGlyph(
                icon = if (probeExpanded) FluentIcon.ChevronDown else FluentIcon.ChevronRight,
                tint = colors.textSecondary,
                size = 12.dp,
            )
            BasicText(
                text = "设备与原生探针",
                style = typography.captionStrong.copy(color = colors.textPrimary),
                modifier = Modifier.weight(1f),
            )
            if (tab.backend != AccessBackend.ORDINARY) {
                FluentBadge(
                    text = tab.backend.badgeLabel,
                    background = if (tab.backend == AccessBackend.ROOT) colors.rootBadgeBg else colors.shizukuBadgeBg,
                    foreground = if (tab.backend == AccessBackend.ROOT) colors.rootBadgeFg else colors.shizukuBadgeFg,
                )
            }
        }

        if (probeExpanded) {
            DetailMetaBlock("Android / ABI", "${capabilities.release} (API ${capabilities.sdkInt}) · ${capabilities.primaryAbi}", monospace = true)
            DetailMetaBlock("窗口尺寸", "${windowWidthDp}×${windowHeightDp} dp", monospace = true)
            DetailMetaBlock("全部文件访问", if (capabilities.allFilesAccessGranted) "已授权" else "未授权")
            DetailMetaBlock("C++ JNI 探针", capabilities.nativeProbeSummary, monospace = true)
        }
    }
}

@Composable
private fun DetailsMultiSelectionSizeSection(
    tab: TabState,
    selected: List<FsEntry>,
    dirCount: Int,
    directFileBytes: Long,
    selectionSize: SelectionSizeState?,
    onStartMeasure: (() -> Unit)?,
    onCancelMeasure: (() -> Unit)?,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerMedium)
    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.US) }
    val currentKey = buildSelectionSizeKey(tab)

    val matchedShared = selectionSize?.takeIf { it.selectionKey == currentKey && currentKey.isNotEmpty() }
    val activeStats = matchedShared?.snapshot
    val isMeasuring = matchedShared?.isMeasuring == true
    val isManualPending = matchedShared?.isManualPending == true

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("details_multi_size_card")
            .clip(shape)
            .background(colors.layerCard)
            .border(FluentTokens.StrokeWidth, colors.strokeDefault, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                text = "所选总大小",
                style = typography.captionStrong.copy(color = colors.textPrimary),
            )
            if (dirCount > 0 && onStartMeasure != null) {
                if (isMeasuring && onCancelMeasure != null) {
                    FluentButton(
                        label = "取消",
                        variant = FluentButtonVariant.STANDARD,
                        onClick = onCancelMeasure,
                        modifier = Modifier.testTag("details_multi_stats_cancel"),
                    )
                } else {
                    FluentButton(
                        label = if (activeStats == null) "统计大小" else "重新统计",
                        variant = FluentButtonVariant.STANDARD,
                        onClick = onStartMeasure,
                        modifier = Modifier.testTag("details_multi_stats_start"),
                    )
                }
            }
        }

        when {
            dirCount == 0 -> {
                BasicText(
                    text = "${PathFormat.formatBytes(directFileBytes)} (${numFmt.format(directFileBytes)} 字节)",
                    style = typography.monoCaption.copy(color = colors.textPrimary),
                )
                BasicText(
                    text = "${numFmt.format(selected.size)} 个文件（实时汇总）",
                    style = typography.micro.copy(color = colors.textSecondary),
                )
            }
            activeStats?.errorMessage != null -> {
                BasicText(
                    text = activeStats.errorMessage,
                    style = typography.micro.copy(color = colors.dangerFg),
                )
            }
            activeStats != null -> {
                val prefix = if (isMeasuring) "统计中… " else if (activeStats.isCancelled) "已取消 · " else ""
                BasicText(
                    text = "$prefix${PathFormat.formatBytes(activeStats.logicalBytes)} (占用 ${PathFormat.formatBytes(activeStats.allocatedBytes)})",
                    style = typography.monoCaption.copy(color = colors.textPrimary),
                )
                BasicText(
                    text = "${numFmt.format(activeStats.fileCount)} 个文件 · ${numFmt.format(activeStats.dirCount)} 个文件夹" +
                        if (activeStats.symlinkCount > 0L) " · ${numFmt.format(activeStats.symlinkCount)} 个链接" else "",
                    style = typography.micro.copy(color = colors.textSecondary),
                )
                if (activeStats.errorCount > 0L) {
                    BasicText(
                        text = "已跳过 ${numFmt.format(activeStats.errorCount)} 个无访问权限项目",
                        style = typography.micro.copy(color = colors.textSecondary),
                    )
                }
            }
            isMeasuring -> {
                val baseText = if (directFileBytes > 0L) "（文件 ${PathFormat.formatBytes(directFileBytes)} + $dirCount 个文件夹）" else ""
                BasicText(
                    text = "正在递归统计文件夹大小…$baseText",
                    style = typography.micro.copy(color = colors.accent),
                )
            }
            isManualPending -> {
                if (directFileBytes > 0L) {
                    BasicText(
                        text = "已选文件 ${PathFormat.formatBytes(directFileBytes)} + $dirCount 个文件夹",
                        style = typography.monoCaption.copy(color = colors.textPrimary),
                    )
                }
                BasicText(
                    text = "点击“统计大小”按需递归统计，不阻塞日常浏览",
                    style = typography.micro.copy(color = colors.textSecondary),
                )
            }
            else -> {
                BasicText(
                    text = "点击“统计大小”按需递归统计，不阻塞日常浏览",
                    style = typography.micro.copy(color = colors.textSecondary),
                )
            }
        }
    }
}

@Composable
private fun DetailsFolderSizeSection(
    path: String,
    backend: AccessBackend,
    measureFolderSize: (String, AccessBackend) -> Flow<FolderSizeSnapshot>,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerMedium)
    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.US) }

    var running by remember(path, backend) { mutableStateOf(false) }
    var runSeq by remember(path, backend) { mutableIntStateOf(0) }
    var stats by remember(path, backend) { mutableStateOf<FolderSizeSnapshot?>(null) }

    LaunchedEffect(path, backend, runSeq, running) {
        if (!running) return@LaunchedEffect
        measureFolderSize(path, backend).collect { snap ->
            stats = snap
            if (snap.isCompleted) {
                running = false
            }
        }
        running = false
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("details_folder_size_card")
            .clip(shape)
            .background(colors.layerCard)
            .border(FluentTokens.StrokeWidth, colors.strokeDefault, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                text = "文件夹大小",
                style = typography.captionStrong.copy(color = colors.textPrimary),
            )
            when {
                running -> FluentButton(
                    label = "取消",
                    variant = FluentButtonVariant.STANDARD,
                    onClick = {
                        running = false
                        stats = (stats ?: FolderSizeSnapshot()).copy(isCancelled = true, isCompleted = true)
                    },
                    modifier = Modifier.testTag("details_stats_cancel"),
                )
                else -> FluentButton(
                    label = if (stats == null) "统计大小" else "重新统计",
                    variant = FluentButtonVariant.STANDARD,
                    onClick = {
                        stats = null
                        runSeq++
                        running = true
                    },
                    modifier = Modifier.testTag("details_stats_start"),
                )
            }
        }
        val s = stats
        when {
            s?.errorMessage != null -> BasicText(
                text = s.errorMessage,
                style = typography.micro.copy(color = colors.dangerFg),
            )
            s != null -> {
                val prefix = if (running) "计算中… " else if (s.isCancelled) "已取消 · " else ""
                BasicText(
                    text = "$prefix${PathFormat.formatBytes(s.logicalBytes)} (占用 ${PathFormat.formatBytes(s.allocatedBytes)})",
                    style = typography.monoCaption.copy(color = colors.textPrimary),
                )
                BasicText(
                    text = "${numFmt.format(s.fileCount)} 个文件 · ${numFmt.format(s.dirCount)} 个文件夹" +
                        if (s.symlinkCount > 0L) " · ${numFmt.format(s.symlinkCount)} 个链接" else "",
                    style = typography.micro.copy(color = colors.textSecondary),
                )
            }
            running -> BasicText(
                text = "正在扫描子目录…",
                style = typography.micro.copy(color = colors.accent),
            )
            else -> BasicText(
                text = "点击“统计大小”按需递归统计，不阻塞日常浏览",
                style = typography.micro.copy(color = colors.textSecondary),
            )
        }
    }
}

@Composable
private fun PreviewHeaderCard(
    category: FileIconCategory,
    thumbnail: ImageBitmap?,
    title: String,
    subtitle: String,
    extraBadge: String? = null,
    extraBadgeTag: String? = null,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerLarge)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.layerCard)
            .border(FluentTokens.StrokeWidth, colors.strokeDefault, shape)
            .padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (thumbnail != null) {
            if (category == FileIconCategory.PDF) {
                val paperShape = RoundedCornerShape(FluentTokens.CornerSmall)
                Box(
                    modifier = Modifier
                        .shadow(4.dp, paperShape)
                        .clip(paperShape)
                        .background(Color.White)
                        .border(FluentTokens.StrokeWidth, colors.strokeControl, paperShape)
                        .testTag("details_pdf_preview_thumbnail"),
                ) {
                    Image(
                        bitmap = thumbnail,
                        contentDescription = "PDF 首页预览",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .widthIn(max = 176.dp)
                            .heightIn(max = 196.dp),
                    )
                }
            } else if (category == FileIconCategory.VIDEO) {
                val frameShape = RoundedCornerShape(FluentTokens.CornerMedium)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(frameShape)
                        .background(Color(0xFF0E1116))
                        .border(FluentTokens.StrokeWidth, colors.strokeControl, frameShape)
                        .testTag("details_video_preview_thumbnail"),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = thumbnail,
                        contentDescription = "视频封面预览",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .size(24.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xB3000000)),
                        contentAlignment = Alignment.Center,
                    ) {
                        FluentGlyph(
                            icon = FluentIcon.Play,
                            tint = Color.White,
                            size = 12.dp,
                        )
                    }
                }
            } else {
                Image(
                    bitmap = thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(96.dp)
                        .clip(RoundedCornerShape(8.dp)),
                )
            }
        } else {
            FluentFileBadgeIcon(category = category, size = 48.dp)
        }
        BasicText(
            text = title,
            style = typography.subtitle.copy(color = colors.textPrimary),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        BasicText(
            text = subtitle,
            style = typography.caption.copy(color = colors.textSecondary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!extraBadge.isNullOrBlank()) {
            FluentBadge(
                text = extraBadge,
                background = colors.accentSubtle,
                foreground = colors.accent,
                modifier = if (extraBadgeTag != null) Modifier.testTag(extraBadgeTag) else Modifier,
            )
        }
    }
}

@Composable
private fun DetailMetaBlock(
    label: String,
    value: String,
    monospace: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        BasicText(
            text = label,
            style = typography.caption.copy(color = colors.textSecondary),
        )
        BasicText(
            text = value,
            style = (if (monospace) typography.monoCaption else typography.caption)
                .copy(color = colors.textPrimary),
        )
    }
}
