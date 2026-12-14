package io.github.eltancex.ftsfilemanager.ui.explorer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentVerticalDivider
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.ClipboardState
import io.github.eltancex.ftsfilemanager.vfs.FolderSizeSnapshot
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.InputInteractionMode
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode

data class SelectionSizeState(
    val selectionKey: String = "",
    val itemCount: Int = 0,
    val selectedFileCount: Int = 0,
    val selectedDirCount: Int = 0,
    val directFileBytes: Long = 0L,
    val snapshot: FolderSizeSnapshot? = null,
    val isMeasuring: Boolean = false,
    val isManualPending: Boolean = false,
)

fun buildSelectionSizeKey(tab: TabState): String {
    val selected = tab.selectedEntries
    if (selected.isEmpty()) return ""
    return buildString {
        append(tab.id)
        append('|')
        append(tab.backend.name)
        append('|')
        for (entry in selected) {
            append(entry.path)
            append('#')
            append(entry.kind.ordinal)
            append('#')
            append(entry.sizeBytes ?: -1L)
            append('#')
            append(entry.modifiedEpochMs)
            append('\u0000')
        }
    }
}

fun formatSelectionStatusSegment(
    selected: List<FsEntry>,
    selectionSize: SelectionSizeState?,
    currentKey: String,
): String {
    if (selected.isEmpty()) return ""
    val dirCount = selected.count { it.isDirectory }
    val directFileBytes = selected.asSequence()
        .filter { !it.isDirectory }
        .mapNotNull { it.sizeBytes }
        .sum()
    if (dirCount == 0) {
        return "  |  已选中 ${selected.size} 项 (${PathFormat.formatBytes(directFileBytes)})"
    }
    val matched = selectionSize?.takeIf { it.selectionKey == currentKey && currentKey.isNotEmpty() }
    if (matched == null) {
        return if (directFileBytes > 0L) {
            "  |  已选中 ${selected.size} 项 (${PathFormat.formatBytes(directFileBytes)} + $dirCount 个文件夹)"
        } else {
            "  |  已选中 ${selected.size} 项 ($dirCount 个文件夹)"
        }
    }
    if (matched.isManualPending) {
        return if (directFileBytes > 0L) {
            "  |  已选中 ${selected.size} 项 (${PathFormat.formatBytes(directFileBytes)} + $dirCount 个文件夹，点击统计)"
        } else {
            "  |  已选中 ${selected.size} 项 ($dirCount 个文件夹，点击统计)"
        }
    }
    if (matched.isMeasuring) {
        val currentBytes = matched.snapshot?.logicalBytes ?: directFileBytes
        return if (currentBytes > 0L) {
            "  |  已选中 ${selected.size} 项 (统计中 ${PathFormat.formatBytes(currentBytes)}…)"
        } else {
            "  |  已选中 ${selected.size} 项 (正在统计大小…)"
        }
    }
    val snap = matched.snapshot
    if (snap == null || snap.errorMessage != null) {
        return if (directFileBytes > 0L) {
            "  |  已选中 ${selected.size} 项 (${PathFormat.formatBytes(directFileBytes)} + $dirCount 个文件夹，点击统计)"
        } else {
            "  |  已选中 ${selected.size} 项 ($dirCount 个文件夹，点击统计)"
        }
    }
    val prefix = if (snap.isCancelled) "已取消 " else "共 "
    val plus = if (snap.errorCount > 0L) "+" else ""
    return "  |  已选中 ${selected.size} 项 ($prefix${PathFormat.formatBytes(snap.logicalBytes)}$plus)"
}

@Composable
fun FluentStatusBar(
    tab: TabState,
    clipboard: ClipboardState?,
    viewMode: ViewLayoutMode,
    inputMode: InputInteractionMode,
    effectiveDesktop: Boolean,
    onCycleInputMode: () -> Unit,
    onSelectViewMode: (ViewLayoutMode) -> Unit,
    selectionSize: SelectionSizeState? = null,
    onClickSelectionStats: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    val selected = tab.selectedEntries
    val selectionKey = buildSelectionSizeKey(tab)
    val selectedSummary = formatSelectionStatusSegment(selected, selectionSize, selectionKey)
    val clipSummary = clipboard?.let { "  |  剪贴板(${it.mode.label}): ${it.sourcePaths.size} 项" }.orEmpty()
    val spaceSummary = if (tab.totalSpaceBytes > 0L) {
        "  |  可用 ${PathFormat.formatBytes(tab.availableSpaceBytes)} / ${PathFormat.formatBytes(tab.totalSpaceBytes)}"
    } else {
        ""
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(colors.layerChrome)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val summaryClick = onClickSelectionStats
        val summaryClickable = selected.isNotEmpty() && summaryClick != null
        BasicText(
            text = "${tab.entries.size} 个项目$selectedSummary$clipSummary$spaceSummary",
            style = typography.caption.copy(color = colors.textSecondary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(FluentTokens.CornerSmall))
                .then(
                    if (summaryClickable) {
                        Modifier.clickable(onClick = summaryClick)
                    } else {
                        Modifier
                    },
                )
                .padding(vertical = 2.dp)
                .testTag("status_summary"),
        )

        Row(
            modifier = Modifier
                .testTag("status_input_mode")
                .clip(RoundedCornerShape(FluentTokens.CornerSmall))
                .clickable(onClick = onCycleInputMode)
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FluentGlyph(
                icon = if (effectiveDesktop) FluentIcon.MousePointer else FluentIcon.TouchPointer,
                tint = colors.textSecondary,
                size = 12.dp,
            )
            BasicText(
                text = "${inputMode.label}(${if (effectiveDesktop) "键鼠" else "触控"})",
                style = typography.micro.copy(color = colors.textSecondary),
            )
        }

        FluentVerticalDivider(height = 14.dp)

        val (bg, fg) = when (tab.backend) {
            AccessBackend.ROOT -> colors.rootBadgeBg to colors.rootBadgeFg
            AccessBackend.SHIZUKU -> colors.shizukuBadgeBg to colors.shizukuBadgeFg
            AccessBackend.SMB, AccessBackend.SFTP, AccessBackend.FTP, AccessBackend.FTPS -> colors.remoteBadgeBg to colors.remoteBadgeFg
            AccessBackend.ORDINARY -> colors.subtleHover to colors.textSecondary
        }
        FluentBadge(
            text = "${tab.backend.badgeLabel} · ${if (tab.isReadOnlyMount) "ro" else "rw"}",
            background = bg,
            foreground = fg,
        )

        FluentVerticalDivider(height = 14.dp)

        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FluentIconButton(
                icon = FluentIcon.ViewDetails,
                contentDescription = "详细信息视图",
                active = viewMode == ViewLayoutMode.DETAILS,
                onClick = { onSelectViewMode(ViewLayoutMode.DETAILS) },
                iconSize = 13.dp,
                buttonSize = 24.dp,
                modifier = Modifier.testTag("status_view_details"),
            )
            FluentIconButton(
                icon = FluentIcon.ViewCompact,
                contentDescription = "紧凑视图",
                active = viewMode == ViewLayoutMode.COMPACT,
                onClick = { onSelectViewMode(ViewLayoutMode.COMPACT) },
                iconSize = 13.dp,
                buttonSize = 24.dp,
                modifier = Modifier.testTag("status_view_compact"),
            )
            FluentIconButton(
                icon = FluentIcon.ViewGrid,
                contentDescription = "大图标网格视图",
                active = viewMode == ViewLayoutMode.GRID,
                onClick = { onSelectViewMode(ViewLayoutMode.GRID) },
                iconSize = 13.dp,
                buttonSize = 24.dp,
                modifier = Modifier.testTag("status_view_grid"),
            )
        }
    }
}
