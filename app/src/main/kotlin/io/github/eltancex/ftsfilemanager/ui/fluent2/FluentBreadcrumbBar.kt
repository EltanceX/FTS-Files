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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.dnd.SystemDragAndDrop
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FluentBreadcrumbBar(
    path: String,
    backend: AccessBackend,
    isReadOnlyMount: Boolean,
    canGoBack: Boolean,
    canGoForward: Boolean,
    canGoUp: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onUp: () -> Unit,
    onRefresh: () -> Unit,
    onNavigatePath: (String) -> Unit,
    isEditingPath: Boolean,
    onEditingPathChange: (Boolean) -> Unit,
    filterQuery: String,
    onFilterQueryChange: (String) -> Unit,
    onOpenRecursiveSearch: () -> Unit = {},
    onDropOnSegment: ((targetPath: String, DragEvent) -> Boolean)? = null,
    remoteRootLabelResolver: ((profileId: String) -> String?)? = null,
    showSearchBox: Boolean,
    filterFocusRequester: FocusRequester,
    onFilterFocusChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    var draftPath by remember(path, isEditingPath) { mutableStateOf(path) }
    val pathFocusRequester = remember { FocusRequester() }

    LaunchedEffect(isEditingPath) {
        if (isEditingPath) {
            draftPath = path
            pathFocusRequester.requestFocus()
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.layerChrome)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FluentIconButton(
                icon = FluentIcon.ArrowLeft,
                contentDescription = "后退",
                enabled = canGoBack,
                onClick = onBack,
                modifier = Modifier.testTag("nav_back"),
            )
            FluentIconButton(
                icon = FluentIcon.ArrowRight,
                contentDescription = "前进",
                enabled = canGoForward,
                onClick = onForward,
                modifier = Modifier.testTag("nav_forward"),
            )
            FluentIconButton(
                icon = FluentIcon.ArrowUp,
                contentDescription = "上一级",
                enabled = canGoUp,
                onClick = onUp,
                modifier = Modifier.testTag("nav_up"),
            )
            FluentIconButton(
                icon = FluentIcon.Refresh,
                contentDescription = "刷新",
                onClick = onRefresh,
                modifier = Modifier.testTag("nav_refresh"),
            )
        }

        // Address Bar (Breadcrumb or Editable Path TextBox)
        val addressShape = RoundedCornerShape(FluentTokens.CornerMedium)
        Row(
            modifier = Modifier
                .weight(1f)
                .height(34.dp)
                .clip(addressShape)
                .background(colors.layerAddress)
                .border(
                    width = FluentTokens.StrokeWidth,
                    color = if (isEditingPath) colors.strokeFocus else colors.strokeControl,
                    shape = addressShape,
                )
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (backend != AccessBackend.ORDINARY) {
                val (badgeBg, badgeFg) = when (backend) {
                    AccessBackend.ROOT -> colors.rootBadgeBg to colors.rootBadgeFg
                    AccessBackend.SHIZUKU -> colors.shizukuBadgeBg to colors.shizukuBadgeFg
                    AccessBackend.SMB, AccessBackend.SFTP, AccessBackend.FTP, AccessBackend.FTPS -> colors.remoteBadgeBg to colors.remoteBadgeFg
                    AccessBackend.ORDINARY -> colors.subtleHover to colors.textSecondary
                }
                FluentBadge(
                    text = backend.badgeLabel,
                    background = badgeBg,
                    foreground = badgeFg,
                )
            }
            if (isReadOnlyMount) {
                FluentBadge(
                    text = "RO",
                    background = colors.readOnlyBadgeBg,
                    foreground = colors.readOnlyBadgeFg,
                )
            }

            if (isEditingPath) {
                BasicTextField(
                    value = draftPath,
                    onValueChange = { draftPath = it },
                    textStyle = typography.monoBody.copy(color = colors.textPrimary),
                    singleLine = true,
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            onEditingPathChange(false)
                            onNavigatePath(draftPath)
                        },
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("address_input")
                        .focusRequester(pathFocusRequester)
                        .onPreviewKeyEvent { keyEvent ->
                            if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Escape) {
                                onEditingPathChange(false)
                                true
                            } else if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Enter) {
                                onEditingPathChange(false)
                                onNavigatePath(draftPath)
                                true
                            } else {
                                false
                            }
                        },
                )
                FluentIconButton(
                    icon = FluentIcon.Check,
                    contentDescription = "跳转到路径",
                    onClick = {
                        onEditingPathChange(false)
                        onNavigatePath(draftPath)
                    },
                    iconSize = 13.dp,
                    buttonSize = 24.dp,
                    modifier = Modifier.testTag("address_commit"),
                )
                FluentIconButton(
                    icon = FluentIcon.Dismiss,
                    contentDescription = "取消编辑路径",
                    onClick = { onEditingPathChange(false) },
                    iconSize = 12.dp,
                    buttonSize = 24.dp,
                )
            } else {
                val segments = remember(path, remoteRootLabelResolver) {
                    PathFormat.breadcrumbSegments(path, remoteRootLabelResolver)
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("breadcrumb_container")
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onEditingPathChange(true) },
                        )
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    segments.forEachIndexed { idx, (label, targetPath) ->
                        val interaction = remember(targetPath) { MutableInteractionSource() }
                        val hovered by interaction.collectIsHoveredAsState()
                        val isLast = idx == segments.lastIndex
                        var dropHovered by remember(targetPath) { mutableStateOf(false) }
                        val segmentDropTarget = remember(targetPath, onDropOnSegment) {
                            if (onDropOnSegment == null) {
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
                                        return onDropOnSegment(targetPath, event.toAndroidDragEvent())
                                    }
                                }
                            }
                        }
                        val segShape = RoundedCornerShape(FluentTokens.CornerSmall)
                        Box(
                            modifier = Modifier
                                .testTag("crumb_$targetPath")
                                .then(
                                    if (segmentDropTarget != null) {
                                        Modifier.dragAndDropTarget(
                                            shouldStartDragAndDrop = SystemDragAndDrop::acceptsDragEvent,
                                            target = segmentDropTarget,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .clip(segShape)
                                .background(
                                    when {
                                        dropHovered -> colors.accentSubtle
                                        hovered -> colors.subtleHover
                                        else -> Color.Transparent
                                    },
                                )
                                .then(
                                    if (dropHovered) Modifier.border(1.dp, colors.accent, segShape) else Modifier,
                                )
                                .hoverable(interaction)
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                    onClick = { onNavigatePath(targetPath) },
                                )
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        ) {
                            BasicText(
                                text = label,
                                style = (if (isLast || dropHovered) typography.captionStrong else typography.caption)
                                    .copy(
                                        color = when {
                                            dropHovered -> colors.accent
                                            isLast -> colors.textPrimary
                                            else -> colors.textSecondary
                                        },
                                    ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!isLast) {
                            FluentGlyph(
                                icon = FluentIcon.ChevronRight,
                                tint = colors.textSecondary.copy(alpha = 0.7f),
                                size = 11.dp,
                            )
                        }
                    }
                }
                FluentIconButton(
                    icon = FluentIcon.Edit,
                    contentDescription = "编辑路径",
                    onClick = { onEditingPathChange(true) },
                    iconSize = 13.dp,
                    buttonSize = 24.dp,
                    modifier = Modifier.testTag("address_edit_button"),
                )
            }
        }

        if (showSearchBox) {
            FluentTextBox(
                value = filterQuery,
                onValueChange = onFilterQueryChange,
                placeholder = "过滤 (*.kt, ext:, >10m)",
                leadingIcon = FluentIcon.Search,
                trailingClear = true,
                modifier = Modifier
                    .width(210.dp)
                    .height(34.dp),
                inputModifier = Modifier
                    .testTag("filter_input")
                    .focusRequester(filterFocusRequester)
                    .onFocusChanged { onFilterFocusChanged(it.isFocused) },
            )
            FluentButton(
                label = "全局搜",
                leadingIcon = FluentIcon.Search,
                variant = FluentButtonVariant.STANDARD,
                onClick = onOpenRecursiveSearch,
                modifier = Modifier.testTag("nav_recursive_search"),
            )
        }
    }
}
