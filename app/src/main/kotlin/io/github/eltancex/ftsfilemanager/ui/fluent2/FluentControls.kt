package io.github.eltancex.ftsfilemanager.ui.fluent2

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

enum class FluentButtonVariant {
    SUBTLE,
    STANDARD,
    ACCENT,
    DANGER,
}

@Composable
fun FluentButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: FluentIcon? = null,
    trailingChevron: Boolean = false,
    variant: FluentButtonVariant = FluentButtonVariant.SUBTLE,
    enabled: Boolean = true,
    active: Boolean = false,
    badgeCount: Int = 0,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()

    val bgColor = when {
        !enabled -> when (variant) {
            FluentButtonVariant.SUBTLE -> Color.Transparent
            else -> colors.subtleHover.copy(alpha = 0.04f)
        }
        variant == FluentButtonVariant.ACCENT -> when {
            pressed -> colors.accentPressed
            hovered -> colors.accentHover
            else -> colors.accent
        }
        variant == FluentButtonVariant.DANGER -> when {
            pressed -> colors.dangerFg.copy(alpha = 0.25f)
            hovered -> colors.dangerBg
            else -> colors.dangerBg
        }
        active -> if (hovered) colors.subtleSelectedHover else colors.subtleSelected
        variant == FluentButtonVariant.STANDARD -> when {
            pressed -> colors.subtlePressed
            hovered -> colors.subtleHover
            else -> colors.layerCard
        }
        else -> when {
            pressed -> colors.subtlePressed
            hovered -> colors.subtleHover
            else -> Color.Transparent
        }
    }

    val borderColor = when {
        !enabled -> if (variant == FluentButtonVariant.STANDARD) colors.strokeDivider else Color.Transparent
        variant == FluentButtonVariant.ACCENT -> colors.accent
        variant == FluentButtonVariant.DANGER -> colors.dangerFg.copy(alpha = 0.4f)
        active -> colors.accent.copy(alpha = 0.45f)
        variant == FluentButtonVariant.STANDARD -> colors.strokeControl
        hovered || pressed -> colors.strokeDefault
        else -> Color.Transparent
    }

    val fgColor = when {
        !enabled -> colors.textDisabled
        variant == FluentButtonVariant.ACCENT -> colors.onAccent
        variant == FluentButtonVariant.DANGER -> colors.dangerFg
        active -> colors.accent
        else -> colors.textPrimary
    }

    val shape = RoundedCornerShape(FluentTokens.CornerMedium)
    Row(
        modifier = modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(bgColor)
            .then(
                if (borderColor != Color.Transparent) {
                    Modifier.border(FluentTokens.StrokeWidth, borderColor, shape)
                } else {
                    Modifier
                },
            )
            .hoverable(interactionSource, enabled = enabled)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (leadingIcon != null) {
            FluentGlyph(icon = leadingIcon, tint = fgColor, size = 15.dp)
        }
        BasicText(
            text = label,
            style = typography.caption.copy(color = fgColor),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (badgeCount > 0) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.accent)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                BasicText(
                    text = badgeCount.toString(),
                    style = typography.micro.copy(color = colors.onAccent),
                )
            }
        }
        if (trailingChevron) {
            FluentGlyph(icon = FluentIcon.ChevronDown, tint = fgColor.copy(alpha = 0.8f), size = 12.dp)
        }
    }
}

@Composable
fun FluentIconButton(
    icon: FluentIcon,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    danger: Boolean = false,
    badgeCount: Int = 0,
    iconSize: Dp = 16.dp,
    buttonSize: Dp = 32.dp,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()

    val bg = when {
        !enabled -> Color.Transparent
        active -> if (hovered) colors.subtleSelectedHover else colors.subtleSelected
        pressed -> colors.subtlePressed
        hovered -> colors.subtleHover
        else -> Color.Transparent
    }
    val fg = when {
        !enabled -> colors.textDisabled
        danger -> colors.dangerFg
        active -> colors.accent
        else -> colors.textPrimary
    }
    val shape = RoundedCornerShape(FluentTokens.CornerMedium)
    Box(
        modifier = modifier
            .size(buttonSize)
            .semantics { this.contentDescription = contentDescription }
            .clip(shape)
            .background(bg)
            .then(
                if (active && enabled) {
                    Modifier.border(FluentTokens.StrokeWidth, colors.accent.copy(alpha = 0.35f), shape)
                } else {
                    Modifier
                },
            )
            .hoverable(interactionSource, enabled = enabled)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        FluentGlyph(icon = icon, tint = fg, size = iconSize)
        if (badgeCount > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(2.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.accent)
                    .padding(horizontal = 3.5.dp),
            ) {
                BasicText(
                    text = badgeCount.toString(),
                    style = typography.micro.copy(color = colors.onAccent),
                )
            }
        }
    }
}

private val CheckboxShape = RoundedCornerShape(FluentTokens.CornerSmall)

@Composable
fun FluentCheckbox(
    checked: Boolean,
    onToggle: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String = "选择",
) {
    val colors = FluentThemeAccessor.colors
    val fillBg = when {
        checked && enabled -> colors.accent
        checked && !enabled -> colors.strokeControl
        else -> colors.layerContent
    }
    val strokeColor = when {
        checked && enabled -> colors.accent
        !enabled -> colors.strokeDivider
        else -> colors.strokeControl
    }
    Box(
        modifier = modifier
            .size(18.dp)
            .semantics { this.contentDescription = contentDescription }
            .clip(CheckboxShape)
            .background(fillBg)
            .border(
                width = FluentTokens.StrokeWidth,
                color = strokeColor,
                shape = CheckboxShape,
            )
            .then(
                if (onToggle != null && enabled) {
                    Modifier.clickable(
                        interactionSource = null,
                        indication = null,
                        onClick = onToggle,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            FluentGlyph(
                icon = FluentIcon.Check,
                tint = if (enabled) colors.onAccent else colors.textDisabled,
                size = 12.dp,
            )
        }
    }
}

@Composable
fun FluentSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String = "切换开关",
) {
    val colors = FluentThemeAccessor.colors
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()

    val trackShape = RoundedCornerShape(10.dp)
    val trackBg = when {
        !enabled -> colors.subtleHover.copy(alpha = 0.08f)
        checked -> when {
            pressed -> colors.accentPressed
            hovered -> colors.accentHover
            else -> colors.accent
        }
        else -> when {
            pressed -> colors.subtlePressed
            hovered -> colors.subtleHover
            else -> colors.layerContent
        }
    }
    val trackBorder = when {
        !enabled -> colors.strokeDivider
        checked -> trackBg
        else -> colors.textSecondary.copy(alpha = 0.72f)
    }
    val thumbColor = when {
        !enabled -> colors.textDisabled
        checked -> colors.onAccent
        else -> colors.textSecondary
    }
    val thumbOffsetX by animateDpAsState(
        targetValue = if (checked) 20.dp else 0.dp,
        label = "fluent_switch_thumb",
    )

    Box(
        modifier = modifier
            .width(40.dp)
            .height(20.dp)
            .semantics {
                this.contentDescription = contentDescription
                this.toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
            }
            .clip(trackShape)
            .background(trackBg)
            .border(FluentTokens.StrokeWidth, trackBorder, trackShape)
            .hoverable(interactionSource, enabled = enabled)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) },
            )
            .padding(horizontal = 3.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffsetX)
                .size(if (pressed) 14.dp else 12.dp)
                .clip(CircleShape)
                .background(thumbColor),
        )
    }
}

@Composable
fun FluentBadge(
    text: String,
    background: Color,
    foreground: Color,
    modifier: Modifier = Modifier,
) {
    val typography = FluentThemeAccessor.typography
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(background)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        BasicText(
            text = text,
            style = typography.monoCaption.copy(color = foreground),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun FluentHorizontalDivider(modifier: Modifier = Modifier) {
    val colors = FluentThemeAccessor.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(colors.strokeDivider),
    )
}

@Composable
fun FluentVerticalDivider(
    modifier: Modifier = Modifier,
    height: Dp? = null,
) {
    val colors = FluentThemeAccessor.colors
    Box(
        modifier = modifier
            .width(1.dp)
            .then(if (height != null) Modifier.height(height) else Modifier.fillMaxHeight())
            .background(colors.strokeDivider),
    )
}

@Composable
fun FluentTextBox(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    inputModifier: Modifier = Modifier,
    leadingIcon: FluentIcon? = null,
    trailingClear: Boolean = false,
    singleLine: Boolean = true,
    monospace: Boolean = false,
    enabled: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val textStyle = (if (monospace) typography.monoBody else typography.body)
        .copy(color = if (enabled) colors.textPrimary else colors.textSecondary)
    val shape = RoundedCornerShape(FluentTokens.CornerMedium)

    Row(
        modifier = modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(if (enabled) colors.layerAddress else colors.layerSubChrome)
            .border(FluentTokens.StrokeWidth, colors.strokeControl, shape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (leadingIcon != null) {
            FluentGlyph(icon = leadingIcon, tint = colors.textSecondary, size = 14.dp)
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                BasicText(
                    text = placeholder,
                    style = typography.caption.copy(color = colors.textSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                textStyle = textStyle,
                singleLine = singleLine,
                cursorBrush = SolidColor(colors.accent),
                visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                modifier = inputModifier.fillMaxWidth(),
            )
        }
        if (trailingClear && enabled && value.isNotEmpty()) {
            FluentIconButton(
                icon = FluentIcon.Dismiss,
                contentDescription = "清除",
                onClick = { onValueChange("") },
                iconSize = 12.dp,
                buttonSize = 22.dp,
            )
        }
    }
}

data class FluentMenuEntry(
    val id: String,
    val label: String,
    val icon: FluentIcon? = null,
    val shortcut: String? = null,
    val enabled: Boolean = true,
    val danger: Boolean = false,
    val checked: Boolean = false,
    val isDivider: Boolean = false,
    val onClick: () -> Unit = {},
) {
    companion object {
        fun divider(id: String): FluentMenuEntry = FluentMenuEntry(id = id, label = "", isDivider = true)
    }
}

@Composable
fun FluentMenuFlyout(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    entries: List<FluentMenuEntry>,
    offset: IntOffset = IntOffset(0, 38),
    minWidth: Dp = 210.dp,
) {
    if (!expanded) return
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerFlyout)

    Popup(
        alignment = Alignment.TopStart,
        offset = offset,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = minWidth, max = 300.dp)
                .shadow(elevation = 12.dp, shape = shape, clip = false)
                .clip(shape)
                .background(colors.flyoutSurface)
                .border(FluentTokens.StrokeWidth, colors.strokeControl, shape)
                .padding(vertical = 4.dp),
        ) {
            entries.forEach { entry ->
                if (entry.isDivider) {
                    FluentHorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                } else {
                    val interaction = remember(entry.id) { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()
                    val fg = when {
                        !entry.enabled -> colors.textDisabled
                        entry.danger -> colors.dangerFg
                        else -> colors.textPrimary
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("menu_entry_${entry.id}")
                            .padding(horizontal = 4.dp)
                            .clip(RoundedCornerShape(FluentTokens.CornerSmall))
                            .background(if (hovered && entry.enabled) colors.subtleHover else Color.Transparent)
                            .hoverable(interaction, enabled = entry.enabled)
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                enabled = entry.enabled,
                                onClick = {
                                    onDismissRequest()
                                    entry.onClick()
                                },
                            )
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(modifier = Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                            when {
                                entry.checked -> FluentGlyph(
                                    FluentIcon.Check,
                                    if (entry.enabled) colors.accent else colors.textDisabled,
                                    size = 14.dp,
                                )
                                entry.icon != null -> FluentGlyph(entry.icon, fg, size = 15.dp)
                            }
                        }
                        BasicText(
                            text = entry.label,
                            style = typography.caption.copy(color = fg),
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (entry.shortcut != null) {
                            BasicText(
                                text = entry.shortcut,
                                style = typography.monoCaption.copy(color = colors.textSecondary),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FluentDialog(
    title: String,
    onDismissRequest: () -> Unit,
    warningBanner: String? = null,
    confirmLabel: String,
    confirmVariant: FluentButtonVariant = FluentButtonVariant.ACCENT,
    confirmEnabled: Boolean = true,
    onConfirm: () -> Unit,
    dismissLabel: String? = "取消",
    minWidth: Dp = 340.dp,
    maxWidth: Dp = 480.dp,
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerDialog)

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            val cappedMaxW = maxWidth.coerceAtMost(this.maxWidth)
            val cappedMinW = minWidth.coerceAtMost(cappedMaxW)
            val cappedMaxH = this.maxHeight
            Column(
                modifier = Modifier
                    .widthIn(min = cappedMinW, max = cappedMaxW)
                    .heightIn(max = cappedMaxH)
                    .shadow(20.dp, shape)
                    .clip(shape)
                    .background(colors.layerElevated)
                    .border(FluentTokens.StrokeWidth, colors.strokeControl, shape),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(scrollState)
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BasicText(
                        text = title,
                        style = typography.title.copy(color = colors.textPrimary),
                    )
                    if (warningBanner != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                                .background(colors.dangerBg)
                                .border(
                                    FluentTokens.StrokeWidth,
                                    colors.dangerFg.copy(alpha = 0.35f),
                                    RoundedCornerShape(FluentTokens.CornerMedium),
                                )
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FluentGlyph(FluentIcon.Shield, colors.dangerFg, size = 16.dp)
                            BasicText(
                                text = warningBanner,
                                style = typography.caption.copy(color = colors.dangerFg),
                            )
                        }
                    }
                    content()
                }
                FluentHorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerChrome)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (dismissLabel != null) {
                        FluentButton(
                            label = dismissLabel,
                            variant = FluentButtonVariant.STANDARD,
                            onClick = onDismissRequest,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    FluentButton(
                        label = confirmLabel,
                        variant = confirmVariant,
                        enabled = confirmEnabled,
                        onClick = onConfirm,
                    )
                }
            }
        }
    }
}

@Composable
fun FluentInfoBar(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerLarge)
    Row(
        modifier = modifier
            .shadow(10.dp, shape)
            .clip(shape)
            .background(colors.flyoutSurface)
            .border(FluentTokens.StrokeWidth, colors.strokeControl, shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FluentGlyph(FluentIcon.Info, colors.accent, size = 15.dp)
        BasicText(
            text = message,
            style = typography.caption.copy(color = colors.textPrimary),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            FluentButton(
                label = actionLabel,
                variant = FluentButtonVariant.STANDARD,
                onClick = onAction,
                modifier = Modifier.testTag("info_bar_action"),
            )
        }
        FluentIconButton(
            icon = FluentIcon.Dismiss,
            contentDescription = "关闭提示",
            onClick = onDismiss,
            iconSize = 12.dp,
            buttonSize = 24.dp,
        )
    }
}
