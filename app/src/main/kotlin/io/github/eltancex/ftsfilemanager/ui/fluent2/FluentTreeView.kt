package io.github.eltancex.ftsfilemanager.ui.fluent2

import android.view.DragEvent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.dnd.SystemDragAndDrop
import io.github.eltancex.ftsfilemanager.settings.QuickAccessManager
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.NavTreeLocation
import io.github.eltancex.ftsfilemanager.vfs.NavTreeSection

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FluentTreeView(
    sections: List<NavTreeSection>,
    currentPath: String,
    onSelectLocation: (NavTreeLocation) -> Unit,
    modifier: Modifier = Modifier,
    isQuickAccessCustomized: Boolean = false,
    onOpenLocationInNewTab: ((NavTreeLocation) -> Unit)? = null,
    onPinQuickAccess: ((NavTreeLocation) -> Unit)? = null,
    onUnpinQuickAccess: ((NavTreeLocation) -> Unit)? = null,
    onMoveQuickAccess: ((index: Int, delta: Int) -> Unit)? = null,
    onResetQuickAccess: (() -> Unit)? = null,
    connectedRemoteIds: Set<String> = emptySet(),
    onAddRemoteProfile: (() -> Unit)? = null,
    onEditRemoteProfile: ((profileId: String) -> Unit)? = null,
    onDisconnectRemoteProfile: ((profileId: String) -> Unit)? = null,
    onDeleteRemoteProfile: ((profileId: String) -> Unit)? = null,
    onDropOnLocation: ((NavTreeLocation, DragEvent) -> Boolean)? = null,
    onDropPinFolder: ((DragEvent) -> Boolean)? = null,
    onOpenAppExtractor: (() -> Unit)? = null,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val expandedState = remember(sections) {
        mutableStateMapOf<String, Boolean>().apply {
            sections.forEach { put(it.id, true) }
        }
    }
    var menuTargetKey by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(colors.layerChrome),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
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
            var quickHeaderDropHovered by remember(section.id) { mutableStateOf(false) }
            val quickHeaderDropTarget = remember(section.id, onDropPinFolder) {
                if (section.id != QuickAccessManager.QUICK_SECTION_ID || onDropPinFolder == null) {
                    null
                } else {
                    object : DragAndDropTarget {
                        override fun onEntered(event: DragAndDropEvent) {
                            quickHeaderDropHovered = SystemDragAndDrop.peekInternalDragPayload(event) != null
                        }

                        override fun onExited(event: DragAndDropEvent) {
                            quickHeaderDropHovered = false
                        }

                        override fun onEnded(event: DragAndDropEvent) {
                            quickHeaderDropHovered = false
                        }

                        override fun onDrop(event: DragAndDropEvent): Boolean {
                            quickHeaderDropHovered = false
                            return onDropPinFolder(event.toAndroidDragEvent())
                        }
                    }
                }
            }
            val headerShape = RoundedCornerShape(FluentTokens.CornerSmall)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (quickHeaderDropTarget != null) {
                            Modifier.dragAndDropTarget(
                                shouldStartDragAndDrop = { SystemDragAndDrop.peekInternalDragPayload(it) != null },
                                target = quickHeaderDropTarget,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .clip(headerShape)
                    .background(
                        when {
                            quickHeaderDropHovered -> colors.accentSubtle
                            headerHovered -> colors.subtleHover
                            else -> Color.Transparent
                        },
                    )
                    .then(
                        if (quickHeaderDropHovered) Modifier.border(1.dp, colors.accent, headerShape) else Modifier,
                    )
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
                    text = if (quickHeaderDropHovered) "松开以固定到快速访问" else section.title,
                    style = typography.captionStrong.copy(
                        color = if (quickHeaderDropHovered) colors.accent else colors.textSecondary,
                    ),
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (section.id == QuickAccessManager.QUICK_SECTION_ID &&
                    isQuickAccessCustomized &&
                    onResetQuickAccess != null
                ) {
                    BasicText(
                        text = "恢复默认",
                        style = typography.micro.copy(color = colors.accent),
                        modifier = Modifier
                            .testTag("quick_access_reset")
                            .clip(RoundedCornerShape(FluentTokens.CornerSmall))
                            .clickable(onClick = onResetQuickAccess)
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
                if (section.id == "remote" && onAddRemoteProfile != null) {
                    FluentIconButton(
                        icon = FluentIcon.Add,
                        contentDescription = "添加网络驱动器",
                        onClick = onAddRemoteProfile,
                        iconSize = 13.dp,
                        buttonSize = 22.dp,
                        modifier = Modifier.testTag("nav_add_remote"),
                    )
                }
            }

            if (expanded) {
                val isQuickSection = section.id == QuickAccessManager.QUICK_SECTION_ID
                val isRemoteSection = section.id == "remote"
                if (isQuickSection && section.items.isEmpty()) {
                    BasicText(
                        text = "暂无固定目录，右键或点击详情栏可固定",
                        style = typography.micro.copy(color = colors.textSecondary),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                if (isRemoteSection && section.items.isEmpty() && onAddRemoteProfile != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                            .clickable(onClick = onAddRemoteProfile)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FluentGlyph(FluentIcon.Add, colors.accent, size = 13.dp)
                        BasicText(
                            text = "添加 SMB / SFTP / FTP 服务器",
                            style = typography.caption.copy(color = colors.accent),
                            modifier = Modifier.testTag("nav_add_remote_empty"),
                        )
                    }
                }
                section.items.forEachIndexed { itemIdx, loc ->
                    val active = currentPath == loc.path
                    val rowKey = "${section.id}:${loc.id}:$itemIdx"
                    val itemInteraction = remember(rowKey) { MutableInteractionSource() }
                    val itemHovered by itemInteraction.collectIsHoveredAsState()
                    var itemDropHovered by remember(rowKey) { mutableStateOf(false) }
                    val itemDropTarget = remember(rowKey, loc.isReadOnly, onDropOnLocation) {
                        if (loc.isReadOnly || onDropOnLocation == null) {
                            null
                        } else {
                            object : DragAndDropTarget {
                                override fun onEntered(event: DragAndDropEvent) {
                                    itemDropHovered = true
                                }

                                override fun onExited(event: DragAndDropEvent) {
                                    itemDropHovered = false
                                }

                                override fun onEnded(event: DragAndDropEvent) {
                                    itemDropHovered = false
                                }

                                override fun onDrop(event: DragAndDropEvent): Boolean {
                                    itemDropHovered = false
                                    return onDropOnLocation(loc, event.toAndroidDragEvent())
                                }
                            }
                        }
                    }
                    val rowBg = when {
                        itemDropHovered -> colors.accentSubtle
                        active && itemHovered -> colors.subtleSelectedHover
                        active -> colors.subtleSelected
                        itemHovered -> colors.subtleHover
                        else -> Color.Transparent
                    }
                    val itemShape = RoundedCornerShape(FluentTokens.CornerMedium)
                    val remoteProfileId = if (isRemoteSection && loc.id.startsWith("remote_")) {
                        loc.id.removePrefix("remote_")
                    } else {
                        null
                    }
                    val isRemoteConnected = remoteProfileId != null && remoteProfileId in connectedRemoteIds
                    val hasQuickActions = isQuickSection &&
                        (onUnpinQuickAccess != null || onMoveQuickAccess != null)
                    val hasRemoteActions = remoteProfileId != null &&
                        (onEditRemoteProfile != null || onDeleteRemoteProfile != null)
                    val hasContextActions = hasQuickActions ||
                        hasRemoteActions ||
                        onOpenLocationInNewTab != null ||
                        (!isQuickSection && !isRemoteSection && onPinQuickAccess != null)

                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("nav_tree_${loc.id}")
                                .then(
                                    if (itemDropTarget != null) {
                                        Modifier.dragAndDropTarget(
                                            shouldStartDragAndDrop = SystemDragAndDrop::acceptsDragEvent,
                                            target = itemDropTarget,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .clip(itemShape)
                                .background(rowBg)
                                .then(
                                    if (itemDropHovered) Modifier.border(1.5.dp, colors.accent, itemShape) else Modifier,
                                )
                                .hoverable(itemInteraction)
                                .pointerInput(rowKey, hasContextActions) {
                                    if (!hasContextActions) return@pointerInput
                                    awaitPointerEventScope {
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                                menuTargetKey = rowKey
                                            }
                                        }
                                    }
                                }
                                .clickable(
                                    interactionSource = itemInteraction,
                                    indication = null,
                                    onClick = { onSelectLocation(loc) },
                                )
                                .padding(start = 6.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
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
                                loc.backend.isRemote -> FluentIcon.Network
                                loc.id == "internal" -> FluentIcon.Drive
                                else -> FluentIcon.Pin
                            }
                            val iconTint = when {
                                loc.backend == AccessBackend.ROOT -> colors.rootBadgeFg
                                loc.backend == AccessBackend.SHIZUKU -> colors.shizukuBadgeFg
                                loc.backend.isRemote -> if (isRemoteConnected) colors.remoteBadgeFg else colors.textSecondary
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
                            if (loc.backend.isRemote) {
                                FluentBadge(
                                    text = loc.backend.badgeLabel,
                                    background = if (isRemoteConnected) colors.remoteBadgeBg else colors.subtleHover,
                                    foreground = if (isRemoteConnected) colors.remoteBadgeFg else colors.textSecondary,
                                )
                            } else if (loc.isReadOnly) {
                                FluentBadge(
                                    text = "RO",
                                    background = colors.readOnlyBadgeBg,
                                    foreground = colors.readOnlyBadgeFg,
                                )
                            }
                            if (hasQuickActions || hasRemoteActions) {
                                FluentIconButton(
                                    icon = FluentIcon.MoreVertical,
                                    contentDescription = "管理 ${loc.title}",
                                    onClick = { menuTargetKey = rowKey },
                                    iconSize = 13.dp,
                                    buttonSize = 22.dp,
                                    modifier = Modifier.testTag("quick_menu_${loc.id}"),
                                )
                            }
                        }

                        if (menuTargetKey == rowKey) {
                            FluentMenuFlyout(
                                expanded = true,
                                onDismissRequest = { menuTargetKey = null },
                                offset = IntOffset(28, 34),
                                minWidth = 188.dp,
                                entries = buildList {
                                    if (onOpenLocationInNewTab != null) {
                                        add(
                                            FluentMenuEntry(
                                                id = "nav_new_tab",
                                                label = "在新标签页中打开",
                                                icon = FluentIcon.Add,
                                                onClick = { onOpenLocationInNewTab(loc) },
                                            ),
                                        )
                                    }
                                    if (isQuickSection) {
                                        if (onMoveQuickAccess != null) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "nav_move_up",
                                                    label = "上移",
                                                    icon = FluentIcon.ArrowUp,
                                                    enabled = itemIdx > 0,
                                                    onClick = { onMoveQuickAccess(itemIdx, -1) },
                                                ),
                                            )
                                            add(
                                                FluentMenuEntry(
                                                    id = "nav_move_down",
                                                    label = "下移",
                                                    icon = FluentIcon.ChevronDown,
                                                    enabled = itemIdx < section.items.lastIndex,
                                                    onClick = { onMoveQuickAccess(itemIdx, +1) },
                                                ),
                                            )
                                        }
                                        if (onUnpinQuickAccess != null) {
                                            add(FluentMenuEntry.divider("nav_div_unpin"))
                                            add(
                                                FluentMenuEntry(
                                                    id = "nav_unpin",
                                                    label = "取消固定",
                                                    icon = FluentIcon.Dismiss,
                                                    danger = true,
                                                    onClick = { onUnpinQuickAccess(loc) },
                                                ),
                                            )
                                        }
                                        if (isQuickAccessCustomized && onResetQuickAccess != null) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "nav_reset_quick",
                                                    label = "恢复默认快速访问",
                                                    icon = FluentIcon.Refresh,
                                                    onClick = onResetQuickAccess,
                                                ),
                                            )
                                        }
                                    } else if (remoteProfileId != null) {
                                        if (onEditRemoteProfile != null) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "nav_remote_edit",
                                                    label = "编辑连接配置",
                                                    icon = FluentIcon.Edit,
                                                    onClick = { onEditRemoteProfile(remoteProfileId) },
                                                ),
                                            )
                                        }
                                        if (isRemoteConnected && onDisconnectRemoteProfile != null) {
                                            add(
                                                FluentMenuEntry(
                                                    id = "nav_remote_disconnect",
                                                    label = "断开连接",
                                                    icon = FluentIcon.Dismiss,
                                                    onClick = { onDisconnectRemoteProfile(remoteProfileId) },
                                                ),
                                            )
                                        }
                                        if (onDeleteRemoteProfile != null) {
                                            add(FluentMenuEntry.divider("nav_div_remote_del"))
                                            add(
                                                FluentMenuEntry(
                                                    id = "nav_remote_delete",
                                                    label = "删除配置",
                                                    icon = FluentIcon.Delete,
                                                    danger = true,
                                                    onClick = { onDeleteRemoteProfile(remoteProfileId) },
                                                ),
                                            )
                                        }
                                    } else if (onPinQuickAccess != null) {
                                        add(
                                            FluentMenuEntry(
                                                id = "nav_pin",
                                                label = "固定到快速访问",
                                                icon = FluentIcon.Pin,
                                                onClick = { onPinQuickAccess(loc) },
                                            ),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        }
        if (onOpenAppExtractor != null) {
            FluentHorizontalDivider()
            val toolInteraction = remember { MutableInteractionSource() }
            val toolHovered by toolInteraction.collectIsHoveredAsState()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tree_open_app_extractor")
                        .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                        .background(if (toolHovered) colors.subtleHover else Color.Transparent)
                        .hoverable(toolInteraction)
                        .clickable(onClick = onOpenAppExtractor)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FluentFileBadgeIcon(category = FileIconCategory.APK, size = 16.dp)
                    BasicText(
                        text = "提取应用安装包 (APK)",
                        style = typography.captionStrong.copy(color = colors.textPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
