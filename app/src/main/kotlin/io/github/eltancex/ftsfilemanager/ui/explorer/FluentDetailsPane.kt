package io.github.eltancex.ftsfilemanager.ui.explorer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.nativebridge.CapabilitySnapshot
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
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    onOpenProperties: (FsEntry) -> Unit = {},
    onOpenViewer: (FsEntry) -> Unit = {},
    onOpenArchive: (FsEntry) -> Unit = {},
    onOpenChecksum: (FsEntry) -> Unit = {},
    loadEntryDetails: suspend (FsEntry, AccessBackend) -> EntryPreviewDetails,
    loadThumbnail: (suspend (FsEntry, Int) -> ImageBitmap?)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val selected = tab.selectedEntries
    var probeExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .testTag("details_pane")
            .background(colors.layerChrome)
            .verticalScroll(rememberScrollState())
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
                FluentButton(
                    label = "复制目录路径",
                    leadingIcon = FluentIcon.Copy,
                    variant = FluentButtonVariant.STANDARD,
                    onClick = { onCopyPath(tab.path) },
                )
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
                if (loadThumbnail != null && tab.backend == AccessBackend.ORDINARY && entry.supportsThumbnail) {
                    LaunchedEffect(entry.path, entry.modifiedEpochMs) {
                        previewBmp = loadThumbnail(entry, 256)
                    }
                }

                PreviewHeaderCard(
                    category = entry.iconCategory,
                    thumbnail = previewBmp,
                    title = entry.name,
                    subtitle = "${entry.typeLabel} · ${PathFormat.formatBytes(entry.sizeBytes)}",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!entry.isDirectory && tab.backend == AccessBackend.ORDINARY) {
                        FluentButton(
                            label = "外部打开",
                            variant = FluentButtonVariant.ACCENT,
                            onClick = { onOpenExternal(entry) },
                            modifier = Modifier.testTag("details_open_external"),
                        )
                    }
                    FluentButton(
                        label = "属性/权限",
                        variant = if (entry.isDirectory || tab.backend != AccessBackend.ORDINARY) {
                            FluentButtonVariant.ACCENT
                        } else {
                            FluentButtonVariant.STANDARD
                        },
                        onClick = { onOpenProperties(entry) },
                        modifier = Modifier.testTag("details_properties"),
                    )
                    FluentButton(
                        label = "复制路径",
                        leadingIcon = FluentIcon.Copy,
                        variant = FluentButtonVariant.STANDARD,
                        onClick = { onCopyPath(entry.path) },
                    )
                }
                if (!entry.isDirectory) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FluentButton(
                            label = "内置查看",
                            variant = FluentButtonVariant.STANDARD,
                            onClick = { onOpenViewer(entry) },
                            modifier = Modifier.testTag("details_open_viewer"),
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
                    FluentButton(
                        label = "重命名",
                        leadingIcon = FluentIcon.Rename,
                        variant = FluentButtonVariant.STANDARD,
                        onClick = { onRenameEntry(entry) },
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
                val totalBytes = selected.mapNotNull { it.sizeBytes }.sum()
                val dirCount = selected.count { it.isDirectory }
                val fileCount = selected.size - dirCount
                PreviewHeaderCard(
                    category = FileIconCategory.DOCUMENT,
                    thumbnail = null,
                    title = "已选中 ${selected.size} 个项目",
                    subtitle = "$dirCount 个文件夹 · $fileCount 个文件",
                )
                DetailMetaBlock("文件大小合计", PathFormat.formatBytes(totalBytes), monospace = true)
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
private fun PreviewHeaderCard(
    category: FileIconCategory,
    thumbnail: ImageBitmap?,
    title: String,
    subtitle: String,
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
            Image(
                bitmap = thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(96.dp)
                    .clip(RoundedCornerShape(8.dp)),
            )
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
    }
}

@Composable
private fun DetailMetaBlock(
    label: String,
    value: String,
    monospace: Boolean = false,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
