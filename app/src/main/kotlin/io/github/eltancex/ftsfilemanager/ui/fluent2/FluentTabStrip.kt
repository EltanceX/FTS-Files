package io.github.eltancex.ftsfilemanager.ui.fluent2

import android.view.DragEvent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.dnd.SystemDragAndDrop
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import kotlinx.coroutines.delay

data class FluentTabItem(
    val id: String,
    val title: String,
    val backend: AccessBackend,
    val isArchive: Boolean = false,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FluentTabStrip(
    tabs: List<FluentTabItem>,
    activeTabId: String,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onAddTab: () -> Unit,
    isSplitView: Boolean,
    onToggleSplitView: () -> Unit,
    showNavDrawerButton: Boolean,
    onToggleNavDrawer: () -> Unit,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onShowShortcuts: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onDropOnTab: ((tabId: String, DragEvent) -> Boolean)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(colors.layerBase)
            .padding(start = 8.dp, end = 8.dp, top = 4.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showNavDrawerButton) {
            Box(modifier = Modifier.padding(bottom = 4.dp)) {
                FluentIconButton(
                    icon = FluentIcon.Menu,
                    contentDescription = "切换导航栏",
                    onClick = onToggleNavDrawer,
                    modifier = Modifier.testTag("nav_drawer_toggle"),
                )
            }
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            tabs.forEachIndexed { index, tab ->
                val active = tab.id == activeTabId
                val nextActive = tabs.getOrNull(index + 1)?.id == activeTabId
                val interaction = remember(tab.id) { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                var dropHovered by remember(tab.id) { mutableStateOf(false) }

                // Hovering a drag over an inactive tab for 600ms switches to it (Win11 / Chrome UX)
                LaunchedEffect(dropHovered, active, tab.id) {
                    if (dropHovered && !active) {
                        delay(600L)
                        onSelectTab(tab.id)
                    }
                }

                val tabDropTarget = remember(tab.id, onDropOnTab) {
                    if (onDropOnTab == null) {
                        null
                    } else {
                        object : DragAndDropTarget {
                            override fun onEntered(event: DragAndDropEvent) {
                                dropHovered = true
                            }

                            override fun onExited(event: DragAndDropEvent) {
                                dropHovered = false
                            }

                            override fun onEnded(event: DragAndDropEvent) {
                                dropHovered = false
                            }

                            override fun onDrop(event: DragAndDropEvent): Boolean {
                                dropHovered = false
                                return onDropOnTab(tab.id, event.toAndroidDragEvent())
                            }
                        }
                    }
                }

                val tabShape = RoundedCornerShape(
                    topStart = FluentTokens.CornerTab,
                    topEnd = FluentTokens.CornerTab,
                    bottomStart = 0.dp,
                    bottomEnd = 0.dp,
                )
                val bg = when {
                    dropHovered -> colors.accentSubtle
                    active -> colors.layerChrome
                    hovered -> colors.subtleHover
                    else -> Color.Transparent
                }

                Row(
                    modifier = Modifier
                        .testTag("tab_${tab.id}")
                        .fillMaxHeight()
                        .widthIn(min = 128.dp, max = 230.dp)
                        .then(
                            if (tabDropTarget != null) {
                                Modifier.dragAndDropTarget(
                                    shouldStartDragAndDrop = SystemDragAndDrop::acceptsDragEvent,
                                    target = tabDropTarget,
                                )
                            } else {
                                Modifier
                            },
                        )
                        .clip(tabShape)
                        .background(bg)
                        .then(
                            when {
                                dropHovered -> Modifier.border(1.5.dp, colors.accent, tabShape)
                                active -> Modifier.drawBehind {
                                    val strokePx = FluentTokens.StrokeWidth.toPx()
                                    val r = FluentTokens.CornerTab.toPx()
                                    val c = colors.strokeDefault
                                    // Top edge
                                    drawLine(c, Offset(r, strokePx / 2f), Offset(size.width - r, strokePx / 2f), strokePx)
                                    // Left edge
                                    drawLine(c, Offset(strokePx / 2f, r), Offset(strokePx / 2f, size.height), strokePx)
                                    // Right edge
                                    drawLine(c, Offset(size.width - strokePx / 2f, r), Offset(size.width - strokePx / 2f, size.height), strokePx)
                                }
                                else -> Modifier
                            },
                        )
                        .hoverable(interaction)
                        .pointerInput(tab.id, tabs.size) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.type == PointerEventType.Press && event.buttons.isTertiaryPressed) {
                                        if (tabs.size > 1) onCloseTab(tab.id)
                                    }
                                }
                            }
                        }
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = { onSelectTab(tab.id) },
                        )
                        .padding(start = 10.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    when {
                        tab.isArchive ->
                            FluentFileBadgeIcon(FileIconCategory.ARCHIVE, size = 15.dp)
                        tab.backend == AccessBackend.ROOT ->
                            FluentGlyph(FluentIcon.Shield, colors.rootBadgeFg, size = 14.dp)
                        tab.backend.isRemote ->
                            FluentGlyph(FluentIcon.Network, colors.remoteBadgeFg, size = 14.dp)
                        else ->
                            FluentFileBadgeIcon(FileIconCategory.FOLDER, size = 15.dp)
                    }
                    BasicText(
                        text = tab.title,
                        style = (if (active) typography.captionStrong else typography.caption)
                            .copy(color = if (active) colors.textPrimary else colors.textSecondary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (tab.backend != AccessBackend.ORDINARY) {
                        val (badgeBg, badgeFg) = when (tab.backend) {
                            AccessBackend.ROOT -> colors.rootBadgeBg to colors.rootBadgeFg
                            AccessBackend.SHIZUKU -> colors.shizukuBadgeBg to colors.shizukuBadgeFg
                            AccessBackend.SMB, AccessBackend.SFTP, AccessBackend.FTP, AccessBackend.FTPS -> colors.remoteBadgeBg to colors.remoteBadgeFg
                            AccessBackend.ORDINARY -> colors.subtleHover to colors.textSecondary
                        }
                        FluentBadge(
                            text = tab.backend.badgeLabel,
                            background = badgeBg,
                            foreground = badgeFg,
                        )
                    }
                    if (tabs.size > 1) {
                        FluentIconButton(
                            icon = FluentIcon.Dismiss,
                            contentDescription = "关闭标签 ${tab.title}",
                            onClick = { onCloseTab(tab.id) },
                            iconSize = 11.dp,
                            buttonSize = 22.dp,
                            modifier = Modifier.testTag("tab_close_${tab.id}"),
                        )
                    }
                }

                if (!active && !nextActive && index != tabs.lastIndex) {
                    Box(
                        modifier = Modifier
                            .padding(vertical = 10.dp)
                            .fillMaxHeight(),
                    ) {
                        FluentVerticalDivider()
                    }
                }
            }

            Box(modifier = Modifier.padding(start = 4.dp, bottom = 3.dp)) {
                FluentIconButton(
                    icon = FluentIcon.Add,
                    contentDescription = "新建标签页",
                    onClick = onAddTab,
                    iconSize = 14.dp,
                    buttonSize = 30.dp,
                    modifier = Modifier.testTag("tab_add"),
                )
            }
        }

        Row(
            modifier = Modifier.padding(bottom = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FluentIconButton(
                icon = FluentIcon.SplitPane,
                contentDescription = if (isSplitView) "关闭双栏" else "开启双栏",
                active = isSplitView,
                onClick = onToggleSplitView,
                modifier = Modifier.testTag("toggle_split_view"),
            )
            FluentIconButton(
                icon = FluentIcon.Keyboard,
                contentDescription = "快捷键说明",
                onClick = onShowShortcuts,
                modifier = Modifier.testTag("show_shortcuts"),
            )
            FluentIconButton(
                icon = if (isDarkTheme) FluentIcon.Sun else FluentIcon.Moon,
                contentDescription = if (isDarkTheme) "切换浅色主题" else "切换深色主题",
                onClick = onToggleTheme,
                modifier = Modifier.testTag("toggle_theme"),
            )
            FluentIconButton(
                icon = FluentIcon.Settings,
                contentDescription = "设置",
                onClick = onOpenSettings,
                modifier = Modifier.testTag("open_settings"),
            )
        }
    }
}
