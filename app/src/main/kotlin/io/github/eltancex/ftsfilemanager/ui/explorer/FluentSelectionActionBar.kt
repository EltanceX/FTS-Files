package io.github.eltancex.ftsfilemanager.ui.explorer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentVerticalDivider

/**
 * Floating Fluent 2 contextual selection capsule anchored at the bottom-center of a pane whenever
 * one or more entries are selected.
 *
 * Floating overlay placement guarantees:
 * - Zero layout shift during checkbox swipe-to-select (rows never jump mid-drag).
 * - Comfortable thumb reach on large tablets across Details, Compact, and Grid views.
 * - One-tap access to Select All, Invert Selection, Range Multi-Select mode, Fill Span, and Deselect All.
 */
@Composable
fun FluentSelectionActionBar(
    selectedCount: Int,
    totalCount: Int,
    isRangeSelectMode: Boolean,
    canFillSpan: Boolean,
    isDesktopInteraction: Boolean,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onToggleRangeSelectMode: () -> Unit,
    onFillSelectionSpan: () -> Unit,
    onClearSelection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val allSelected = totalCount > 0 && selectedCount >= totalCount
    val capsuleShape = RoundedCornerShape(FluentTokens.CornerLarge)

    Row(
        modifier = modifier
            .shadow(elevation = 8.dp, shape = capsuleShape)
            .clip(capsuleShape)
            .background(colors.flyoutSurface)
            .border(1.dp, colors.accent.copy(alpha = 0.45f), capsuleShape)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .testTag("selection_action_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FluentGlyph(
            icon = FluentIcon.Check,
            tint = colors.accent,
            size = 13.dp,
        )
        BasicText(
            text = "已选 $selectedCount / $totalCount",
            style = typography.captionStrong.copy(color = colors.accent),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("sel_bar_count"),
        )

        FluentVerticalDivider(height = 16.dp, modifier = Modifier.padding(horizontal = 2.dp))

        SelectionChipButton(
            label = "全选",
            enabled = !allSelected,
            active = false,
            accentFill = false,
            onClick = onSelectAll,
            modifier = Modifier.testTag("sel_bar_select_all"),
        )
        SelectionChipButton(
            label = "反选",
            enabled = totalCount > 0,
            active = false,
            accentFill = false,
            onClick = onInvertSelection,
            modifier = Modifier.testTag("sel_bar_invert"),
        )
        SelectionChipButton(
            label = if (isRangeSelectMode) "范围连选: 开" else "范围连选",
            enabled = totalCount > 1,
            active = isRangeSelectMode,
            accentFill = isRangeSelectMode,
            onClick = onToggleRangeSelectMode,
            modifier = Modifier.testTag("sel_bar_range_mode"),
        )
        if (canFillSpan) {
            SelectionChipButton(
                label = "填充区间",
                enabled = true,
                active = true,
                accentFill = true,
                onClick = onFillSelectionSpan,
                modifier = Modifier.testTag("sel_bar_fill_span"),
            )
        }
        SelectionChipButton(
            label = "全部取消",
            leadingIcon = FluentIcon.Dismiss,
            enabled = selectedCount > 0,
            active = false,
            accentFill = false,
            onClick = onClearSelection,
            modifier = Modifier.testTag("sel_bar_deselect_all"),
        )

        val hint = when {
            isRangeSelectMode -> "点选终点即连选"
            !isDesktopInteraction -> "左列滑动可连选"
            else -> null
        }
        if (hint != null) {
            BasicText(
                text = hint,
                style = typography.micro.copy(
                    color = if (isRangeSelectMode) colors.accent else colors.textSecondary,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
    }
}

@Composable
private fun SelectionChipButton(
    label: String,
    enabled: Boolean,
    active: Boolean,
    accentFill: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: FluentIcon? = null,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerSmall)

    val bgColor = when {
        !enabled -> colors.layerSubChrome.copy(alpha = 0.5f)
        accentFill -> colors.accent
        active -> colors.accentSubtle
        else -> colors.layerSubChrome
    }
    val fgColor = when {
        !enabled -> colors.textDisabled
        accentFill -> colors.onAccent
        active -> colors.accent
        else -> colors.textPrimary
    }
    val borderColor = when {
        !enabled -> colors.strokeDivider
        accentFill -> colors.accent
        active -> colors.accent
        else -> colors.strokeControl
    }

    Row(
        modifier = modifier
            .height(28.dp)
            .clip(shape)
            .background(bgColor)
            .border(FluentTokens.StrokeWidth, borderColor, shape)
            .then(
                if (enabled) {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (leadingIcon != null) {
            FluentGlyph(
                icon = leadingIcon,
                tint = fgColor,
                size = 11.dp,
            )
        }
        BasicText(
            text = label,
            style = typography.caption.copy(color = fgColor),
            maxLines = 1,
        )
    }
}
