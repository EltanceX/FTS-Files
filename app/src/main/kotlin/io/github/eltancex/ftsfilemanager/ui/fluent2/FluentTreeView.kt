package io.github.eltancex.ftsfilemanager.ui.fluent2

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.NavTreeLocation
import io.github.eltancex.ftsfilemanager.vfs.NavTreeSection

@Composable
fun FluentTreeView(
    sections: List<NavTreeSection>,
    currentPath: String,
    onSelectLocation: (NavTreeLocation) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val expandedState = remember(sections) {
        mutableStateMapOf<String, Boolean>().apply {
            sections.forEach { put(it.id, true) }
        }
    }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(colors.layerChrome)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        sections.forEachIndexed { idx, section ->
            if (idx > 0) {
                FluentHorizontalDivider(modifier = Modifier.padding(vertical = 4.dp, horizontal = 4.dp))
            }
            val expanded = expandedState[section.id] ?: true
            val headerInteraction = remember(section.id) { MutableInteractionSource() }
            val headerHovered by headerInteraction.collectIsHoveredAsState()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FluentTokens.CornerSmall))
                    .background(if (headerHovered) colors.subtleHover else Color.Transparent)
                    .hoverable(headerInteraction)
                    .clickable(
                        interactionSource = headerInteraction,
                        indication = null,
                        onClick = { expandedState[section.id] = !expanded },
                    )
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FluentGlyph(
                    icon = if (expanded) FluentIcon.ChevronDown else FluentIcon.ChevronRight,
                    tint = colors.textSecondary,
                    size = 11.dp,
                )
                BasicText(
                    text = section.title,
                    style = typography.captionStrong.copy(color = colors.textSecondary),
                    maxLines = 1,
                )
            }

            if (expanded) {
                section.items.forEach { loc ->
                    val active = currentPath == loc.path
                    val itemInteraction = remember(loc.id) { MutableInteractionSource() }
                    val itemHovered by itemInteraction.collectIsHoveredAsState()
                    val rowBg = when {
                        active && itemHovered -> colors.subtleSelectedHover
                        active -> colors.subtleSelected
                        itemHovered -> colors.subtleHover
                        else -> Color.Transparent
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("nav_tree_${loc.id}")
                            .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                            .background(rowBg)
                            .hoverable(itemInteraction)
                            .clickable(
                                interactionSource = itemInteraction,
                                indication = null,
                                onClick = { onSelectLocation(loc) },
                            )
                            .padding(horizontal = 6.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(16.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (active) colors.accent else Color.Transparent),
                        )
                        val icon = when {
                            loc.backend == AccessBackend.ROOT -> FluentIcon.Shield
                            loc.backend == AccessBackend.SHIZUKU -> FluentIcon.Terminal
                            loc.id == "internal" -> FluentIcon.Drive
                            else -> FluentIcon.Pin
                        }
                        val iconTint = when {
                            loc.backend == AccessBackend.ROOT -> colors.rootBadgeFg
                            loc.backend == AccessBackend.SHIZUKU -> colors.shizukuBadgeFg
                            active -> colors.accent
                            else -> colors.textSecondary
                        }
                        FluentGlyph(icon = icon, tint = iconTint, size = 15.dp)
                        BasicText(
                            text = loc.title,
                            style = (if (active) typography.captionStrong else typography.caption)
                                .copy(color = if (active) colors.textPrimary else colors.textSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (loc.isReadOnly) {
                            FluentBadge(
                                text = "RO",
                                background = colors.readOnlyBadgeBg,
                                foreground = colors.readOnlyBadgeFg,
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}
