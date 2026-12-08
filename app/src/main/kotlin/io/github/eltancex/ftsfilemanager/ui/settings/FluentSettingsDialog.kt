package io.github.eltancex.ftsfilemanager.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.DefaultOpenTarget
import io.github.eltancex.ftsfilemanager.settings.StartupTabPolicy
import io.github.eltancex.ftsfilemanager.settings.ThemePreference
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentSwitch
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import androidx.compose.ui.text.style.TextOverflow

private const val ONE_MIB = 1024L * 1024L

private val TEXT_EDIT_LIMIT_OPTIONS: List<Pair<Long, String>> = listOf(
    1L * ONE_MIB to "1 MiB",
    2L * ONE_MIB to "2 MiB",
    4L * ONE_MIB to "4 MiB",
    8L * ONE_MIB to "8 MiB",
)

private val IMAGE_VIEW_LIMIT_OPTIONS: List<Pair<Long, String>> = listOf(
    10L * ONE_MIB to "10 MiB",
    20L * ONE_MIB to "20 MiB",
    50L * ONE_MIB to "50 MiB",
    Long.MAX_VALUE to "不限",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FluentSettingsDialog(
    settings: AppSettings,
    hasSavedSession: Boolean,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onClearSavedSession: () -> Unit,
    onResetDefaults: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    FluentDialog(
        title = "设置",
        onDismissRequest = onDismiss,
        confirmLabel = "完成",
        dismissLabel = null,
        onConfirm = onDismiss,
        minWidth = 520.dp,
        maxWidth = 740.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_dialog_root"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. 启动与标签页
            SettingsSectionCard(title = "启动与标签页") {
                SettingsRowHeader(
                    title = "应用启动时标签页策略",
                    subtitle = "选择重启应用后恢复上次退出前的标签页/双栏状态，还是始终重置为默认标签页。",
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FluentButton(
                        label = "保存并恢复历史标签页",
                        variant = FluentButtonVariant.STANDARD,
                        active = settings.startupTabPolicy == StartupTabPolicy.RESTORE_HISTORY,
                        onClick = {
                            onUpdateSettings { it.copy(startupTabPolicy = StartupTabPolicy.RESTORE_HISTORY) }
                        },
                        modifier = Modifier.testTag("settings_policy_restore"),
                    )
                    FluentButton(
                        label = "每次启动重置标签页",
                        variant = FluentButtonVariant.STANDARD,
                        active = settings.startupTabPolicy == StartupTabPolicy.RESET_DEFAULT,
                        onClick = {
                            onUpdateSettings { it.copy(startupTabPolicy = StartupTabPolicy.RESET_DEFAULT) }
                        },
                        modifier = Modifier.testTag("settings_policy_reset"),
                    )
                }

                FluentHorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        BasicText(
                            text = "已保存的历史标签页会话",
                            style = typography.body.copy(color = colors.textPrimary),
                        )
                        BasicText(
                            text = if (hasSavedSession) {
                                "已记录上次浏览的标签页路径；Root/Shizuku 标签重启后仍遵循显式授权原则，不会自动提权。"
                            } else {
                                "当前尚无已保存的历史标签页快照。"
                            },
                            style = typography.caption.copy(color = colors.textSecondary),
                        )
                    }
                    FluentButton(
                        label = "清除历史会话",
                        variant = FluentButtonVariant.STANDARD,
                        enabled = hasSavedSession,
                        onClick = onClearSavedSession,
                        modifier = Modifier.testTag("settings_clear_session"),
                    )
                }
            }

            // 2. 外观与窗口
            SettingsSectionCard(title = "外观与窗口") {
                SettingsRowHeader(
                    title = "主题模式",
                    subtitle = "切换浅色、深色或跟随系统深浅色主题。",
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemeOptionButton(
                        label = "跟随系统",
                        selected = settings.themePreference == ThemePreference.SYSTEM,
                        tag = "settings_theme_system",
                        onClick = { onUpdateSettings { it.copy(themePreference = ThemePreference.SYSTEM) } },
                    )
                    ThemeOptionButton(
                        label = "浅色模式",
                        selected = settings.themePreference == ThemePreference.LIGHT,
                        tag = "settings_theme_light",
                        onClick = { onUpdateSettings { it.copy(themePreference = ThemePreference.LIGHT) } },
                    )
                    ThemeOptionButton(
                        label = "深色模式",
                        selected = settings.themePreference == ThemePreference.DARK,
                        tag = "settings_theme_dark",
                        onClick = { onUpdateSettings { it.copy(themePreference = ThemePreference.DARK) } },
                    )
                }

                FluentHorizontalDivider()

                SettingsSwitchRow(
                    title = "沉浸式状态栏",
                    subtitle = "隐藏顶部系统状态栏，让 Fluent 2 标签栏与工作区全屏铺满；从顶部边缘下滑可临时呼出系统栏。",
                    checked = settings.immersiveStatusBar,
                    switchTag = "settings_switch_immersive",
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(immersiveStatusBar = enabled) }
                    },
                )
            }

            // 3. 内置默认打开方式（Step 4 默认打开开关与上限配置）
            SettingsSectionCard(title = "内置默认打开方式") {
                SettingsSwitchRow(
                    title = "文本文档默认启动内置文本编辑器",
                    subtitle = "双击或点击打开文本/代码/配置文件时优先使用内置编辑器（超过上限时自动回退只读分页查看器）。",
                    checked = settings.openTextWithBuiltInEditor,
                    switchTag = "settings_switch_text_editor",
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(openTextWithBuiltInEditor = enabled) }
                    },
                )
                if (settings.openTextWithBuiltInEditor) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(
                            text = "直接编辑文件大小上限",
                            style = typography.caption.copy(color = colors.textSecondary),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            TEXT_EDIT_LIMIT_OPTIONS.forEach { (bytes, label) ->
                                FluentButton(
                                    label = label,
                                    variant = FluentButtonVariant.STANDARD,
                                    active = settings.maxInlineTextEditBytes == bytes,
                                    onClick = {
                                        onUpdateSettings { it.copy(maxInlineTextEditBytes = bytes) }
                                    },
                                )
                            }
                        }
                    }
                }

                FluentHorizontalDivider()

                SettingsSwitchRow(
                    title = "图像文件默认启动内置图片查看器",
                    subtitle = "打开设定大小内的 PNG / JPG / WebP / GIF / BMP / HEIF 图像时，直接使用内置查看器缩放预览。",
                    checked = settings.openImagesWithBuiltInViewer,
                    switchTag = "settings_switch_image_viewer",
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(openImagesWithBuiltInViewer = enabled) }
                    },
                )
                if (settings.openImagesWithBuiltInViewer) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(
                            text = "内置图片查看大小上限",
                            style = typography.caption.copy(color = colors.textSecondary),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            IMAGE_VIEW_LIMIT_OPTIONS.forEach { (bytes, label) ->
                                FluentButton(
                                    label = label,
                                    variant = FluentButtonVariant.STANDARD,
                                    active = settings.maxInlineImageBytes == bytes,
                                    onClick = {
                                        onUpdateSettings { it.copy(maxInlineImageBytes = bytes) }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // 4. 按文件类型记忆的默认打开方式
            SettingsSectionCard(title = "文件类型默认打开方式") {
                SettingsRowHeader(
                    title = "按扩展名记住的默认打开规则",
                    subtitle = "在「打开方式…」中勾选「始终使用」后会记录于此，优先级高于上方全局默认开关；特权目录仍禁止向外部应用透传文件。",
                )
                if (settings.defaultOpenRules.isEmpty()) {
                    BasicText(
                        text = "当前尚未设置自定义按类型默认规则。右键任意文件选择「打开方式…」即可配置。",
                        style = typography.caption.copy(color = colors.textSecondary),
                        modifier = Modifier.testTag("settings_open_rules_empty"),
                    )
                } else {
                    val sortedRules = settings.defaultOpenRules.entries.sortedBy { it.key }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_open_rules_list"),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        sortedRules.forEach { (extKey, target) ->
                            val extLabel = BuiltInFileRouter.formatRuleKeyLabel(extKey)
                            val detailText = when (target) {
                                is DefaultOpenTarget.BuiltIn -> "内置工具"
                                is DefaultOpenTarget.ExternalApp ->
                                    if (!target.mimeOverride.isNullOrBlank()) {
                                        "${target.packageName} · ${target.mimeOverride}"
                                    } else {
                                        target.packageName
                                    }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                                    .background(colors.layerContent)
                                    .border(
                                        FluentTokens.StrokeWidth,
                                        colors.strokeDefault,
                                        RoundedCornerShape(FluentTokens.CornerMedium),
                                    )
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                FluentBadge(
                                    text = extLabel,
                                    background = colors.subtleSelected,
                                    foreground = colors.accent,
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(1.dp),
                                ) {
                                    BasicText(
                                        text = target.displayLabel,
                                        style = typography.body.copy(color = colors.textPrimary),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    BasicText(
                                        text = detailText,
                                        style = typography.monoCaption.copy(color = colors.textSecondary),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                FluentIconButton(
                                    icon = FluentIcon.Dismiss,
                                    contentDescription = "移除 $extLabel 默认规则",
                                    onClick = {
                                        onUpdateSettings { cur ->
                                            cur.copy(defaultOpenRules = cur.defaultOpenRules - extKey)
                                        }
                                    },
                                    iconSize = 13.dp,
                                    buttonSize = 26.dp,
                                    modifier = Modifier.testTag("settings_remove_open_rule_$extKey"),
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        FluentButton(
                            label = "清除全部默认打开规则 (${settings.defaultOpenRules.size})",
                            variant = FluentButtonVariant.STANDARD,
                            onClick = {
                                onUpdateSettings { it.copy(defaultOpenRules = emptyMap()) }
                            },
                            modifier = Modifier.testTag("settings_clear_all_open_rules"),
                        )
                    }
                }
            }

            // 5. 关于与重置
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FluentTokens.CornerLarge))
                    .background(colors.layerCard)
                    .border(FluentTokens.StrokeWidth, colors.strokeDefault, RoundedCornerShape(FluentTokens.CornerLarge))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    BasicText(
                        text = "FTS Files · Fluent 2 开发者文件管理器",
                        style = typography.bodyStrong.copy(color = colors.textPrimary),
                    )
                    BasicText(
                        text = "Apache-2.0 开源协议 · 快捷键 Ctrl+, 打开设置",
                        style = typography.caption.copy(color = colors.textSecondary),
                    )
                }
                FluentButton(
                    label = "恢复默认设置",
                    variant = FluentButtonVariant.STANDARD,
                    onClick = onResetDefaults,
                    modifier = Modifier.testTag("settings_reset_defaults"),
                )
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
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
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BasicText(
            text = title,
            style = typography.subtitle.copy(color = colors.textPrimary),
        )
        content()
    }
}

@Composable
private fun SettingsRowHeader(
    title: String,
    subtitle: String,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        BasicText(
            text = title,
            style = typography.body.copy(color = colors.textPrimary),
        )
        BasicText(
            text = subtitle,
            style = typography.caption.copy(color = colors.textSecondary),
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    switchTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BasicText(
                text = title,
                style = typography.body.copy(color = colors.textPrimary),
            )
            BasicText(
                text = subtitle,
                style = typography.caption.copy(color = colors.textSecondary),
            )
        }
        FluentSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            contentDescription = title,
            modifier = Modifier.testTag(switchTag),
        )
    }
}

@Composable
private fun ThemeOptionButton(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    FluentButton(
        label = label,
        variant = FluentButtonVariant.STANDARD,
        active = selected,
        onClick = onClick,
        modifier = Modifier.testTag(tag),
    )
}
