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
import io.github.eltancex.ftsfilemanager.vfs.InputInteractionMode
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode

@Composable
fun FluentStatusBar(
    tab: TabState,
    clipboard: ClipboardState?,
    viewMode: ViewLayoutMode,
    inputMode: InputInteractionMode,
    effectiveDesktop: Boolean,
    onCycleInputMode: () -> Unit,
    onSelectViewMode: (ViewLayoutMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    val selected = tab.selectedEntries
    val selectedSummary = when {
        selected.isEmpty() -> ""
        else -> {
            val totalBytes = selected.mapNotNull { it.sizeBytes }.sum()
            "  |  已选中 ${selected.size} 项 (${PathFormat.formatBytes(totalBytes)})"
        }
    }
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
        BasicText(
            text = "${tab.entries.size} 个项目$selectedSummary$clipSummary$spaceSummary",
            style = typography.caption.copy(color = colors.textSecondary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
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
