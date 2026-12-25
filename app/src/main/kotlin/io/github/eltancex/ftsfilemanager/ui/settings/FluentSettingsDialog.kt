package io.github.eltancex.ftsfilemanager.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.settings.AppBuildInfo
import io.github.eltancex.ftsfilemanager.settings.AppReleaseNote
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.AppVersionCatalog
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
import io.github.eltancex.ftsfilemanager.ui.player.FluentSoundFontPickerDialog
import io.github.eltancex.ftsfilemanager.vfs.InputInteractionMode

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

private enum class SettingsSubPage {
    MAIN,
    VERSION_DETAILS,
}

fun openExternalBrowserUrl(context: Context, url: String): Result<Unit> {
    if (!AppVersionCatalog.isSupportedExternalUrl(url)) {
        return Result.failure(IllegalArgumentException("不支持的外部链接协议：$url"))
    }
    return try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        Result.success(Unit)
    } catch (e: ActivityNotFoundException) {
        Result.failure(IllegalStateException("未找到可打开网页的浏览器应用", e))
    } catch (e: SecurityException) {
        Result.failure(IllegalStateException("系统阻止了外部浏览器跳转：${e.message}", e))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FluentSettingsDialog(
    settings: AppSettings,
    hasSavedSession: Boolean,
    buildInfo: AppBuildInfo,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onClearSavedSession: () -> Unit,
    onResetDefaults: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onCopyDiagnostics: (String) -> Unit,
    onOpenErrorReport: () -> Unit = {},
    onExitApp: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    var subPage by remember { mutableStateOf(SettingsSubPage.MAIN) }
    var showSoundFontPicker by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()

    LaunchedEffect(subPage) {
        scrollState.scrollTo(0)
    }

    FluentDialog(
        title = if (subPage == SettingsSubPage.MAIN) "设置" else "版本详情",
        onDismissRequest = onDismiss,
        confirmLabel = if (subPage == SettingsSubPage.MAIN) "完成" else "返回设置",
        dismissLabel = if (subPage == SettingsSubPage.MAIN) null else "关闭",
        onConfirm = {
            if (subPage == SettingsSubPage.MAIN) {
                onDismiss()
            } else {
                subPage = SettingsSubPage.MAIN
            }
        },
        minWidth = 520.dp,
        maxWidth = 740.dp,
        scrollState = scrollState,
    ) {
        if (subPage == SettingsSubPage.VERSION_DETAILS) {
            VersionDetailsSubPage(
                buildInfo = buildInfo,
                onBack = { subPage = SettingsSubPage.MAIN },
                onOpenExternalUrl = onOpenExternalUrl,
                onCopyDiagnostics = onCopyDiagnostics,
                onOpenErrorReport = onOpenErrorReport,
            )
            return@FluentDialog
        }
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

                FluentHorizontalDivider()

                SettingsRowHeader(
                    title = "交互模式（触控 / 键鼠）",
                    subtitle = "状态栏切换与此处双向同步，应用重启后持续生效。",
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemeOptionButton(
                        label = InputInteractionMode.AUTO.label,
                        selected = settings.inputInteractionMode == InputInteractionMode.AUTO,
                        tag = "settings_input_mode_auto",
                        onClick = { onUpdateSettings { it.copy(inputInteractionMode = InputInteractionMode.AUTO) } },
                    )
                    ThemeOptionButton(
                        label = InputInteractionMode.DESKTOP.label,
                        selected = settings.inputInteractionMode == InputInteractionMode.DESKTOP,
                        tag = "settings_input_mode_desktop",
                        onClick = { onUpdateSettings { it.copy(inputInteractionMode = InputInteractionMode.DESKTOP) } },
                    )
                    ThemeOptionButton(
                        label = InputInteractionMode.TOUCH.label,
                        selected = settings.inputInteractionMode == InputInteractionMode.TOUCH,
                        tag = "settings_input_mode_touch",
                        onClick = { onUpdateSettings { it.copy(inputInteractionMode = InputInteractionMode.TOUCH) } },
                    )
                }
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

                FluentHorizontalDivider()

                SettingsSwitchRow(
                    title = "PDF 文档默认启动内置 PDF 查看器",
                    subtitle = "打开本地、Root / Shizuku 或 SMB / SFTP 中的 PDF 文档时直接使用内置查看器，支持高清缩放、跳页与夜间反色。",
                    checked = settings.openPdfWithBuiltInViewer,
                    switchTag = "settings_switch_pdf_viewer",
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(openPdfWithBuiltInViewer = enabled) }
                    },
                )

                FluentHorizontalDivider()

                SettingsSwitchRow(
                    title = "字体文件默认启动内置字体查看器",
                    subtitle = "打开 TTF / OTF / TTC / OTC / WOFF / WOFF2 字体时直接使用内置查看器，支持阶梯字号瀑布流、自定义样张、字符集与 OpenType 元数据。",
                    checked = settings.openFontsWithBuiltInViewer,
                    switchTag = "settings_switch_font_viewer",
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(openFontsWithBuiltInViewer = enabled) }
                    },
                )

                FluentHorizontalDivider()

                SettingsSwitchRow(
                    title = "音频文件默认启动内置音乐播放器",
                    subtitle = "打开 MP3 / FLAC / M4A / AAC / OGG / WAV / OPUS / MIDI (.mid/.midi/.rmi/.smf) 等音频时直接使用内置播放器，支持收起至底部迷你条边浏览边播。",
                    checked = settings.openAudioWithBuiltInPlayer,
                    switchTag = "settings_switch_audio_player",
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(openAudioWithBuiltInPlayer = enabled) }
                    },
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        BasicText(
                            text = "MIDI 合成音色库 (.sf2)",
                            style = typography.captionStrong.copy(color = colors.textPrimary),
                        )
                        BasicText(
                            text = if (settings.midiSoundFontPath.isNullOrBlank()) {
                                "当前：系统默认 Sonivox GM 波表（零体积）；可选指定本地 .sf2 启用 TinySoundFont 高保真与倍速合成"
                            } else {
                                "当前：${java.io.File(settings.midiSoundFontPath).name}（${settings.midiSoundFontPath}）"
                            },
                            style = typography.caption.copy(color = colors.textSecondary),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("settings_midi_sf2_summary"),
                        )
                    }
                    if (!settings.midiSoundFontPath.isNullOrBlank()) {
                        FluentButton(
                            label = "恢复默认",
                            variant = FluentButtonVariant.SUBTLE,
                            onClick = {
                                onUpdateSettings { it.copy(midiSoundFontPath = null) }
                            },
                            modifier = Modifier.testTag("settings_midi_sf2_reset_btn"),
                        )
                    }
                    FluentButton(
                        label = if (settings.midiSoundFontPath.isNullOrBlank()) "配置 .sf2" else "更换 .sf2",
                        variant = FluentButtonVariant.STANDARD,
                        onClick = { showSoundFontPicker = true },
                        modifier = Modifier.testTag("settings_midi_sf2_btn"),
                    )
                }

                FluentHorizontalDivider()

                SettingsSwitchRow(
                    title = "视频文件默认启动内置视频播放器",
                    subtitle = "打开 MP4 / MKV / MOV / WebM 等视频时直接使用内置 ExoPlayer 播放，支持全屏、倍速与 SMB/SFTP 零拷贝流式直连。",
                    checked = settings.openVideoWithBuiltInPlayer,
                    switchTag = "settings_switch_video_player",
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(openVideoWithBuiltInPlayer = enabled) }
                    },
                )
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

            // 5. 关于与版本
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FluentTokens.CornerLarge))
                    .background(colors.layerCard)
                    .border(FluentTokens.StrokeWidth, colors.strokeDefault, RoundedCornerShape(FluentTokens.CornerLarge))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BasicText(
                                text = AppVersionCatalog.APP_NAME,
                                style = typography.bodyStrong.copy(color = colors.textPrimary),
                            )
                            FluentBadge(
                                text = buildInfo.versionDisplay,
                                background = colors.accentSubtle,
                                foreground = colors.accent,
                            )
                        }
                        BasicText(
                            text = "${AppVersionCatalog.APP_SUBTITLE} · ${AppVersionCatalog.LICENSE_NAME} · Ctrl+, 打开设置",
                            style = typography.caption.copy(color = colors.textSecondary),
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FluentButton(
                            label = "版本详情",
                            leadingIcon = FluentIcon.Info,
                            variant = FluentButtonVariant.STANDARD,
                            onClick = { subPage = SettingsSubPage.VERSION_DETAILS },
                            modifier = Modifier.testTag("settings_open_version_details"),
                        )
                        FluentButton(
                            label = "恢复默认设置",
                            variant = FluentButtonVariant.STANDARD,
                            onClick = onResetDefaults,
                            modifier = Modifier.testTag("settings_reset_defaults"),
                        )
                    }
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
                            text = "退出应用程序",
                            style = typography.body.copy(color = colors.textPrimary),
                        )
                        BasicText(
                            text = "安全停止音乐播放、目录监听、远程与特权后端连接，保存标签页会话并完全退出 FTS Files。",
                            style = typography.caption.copy(color = colors.textSecondary),
                        )
                    }
                    FluentButton(
                        label = "退出程序",
                        leadingIcon = FluentIcon.Power,
                        variant = FluentButtonVariant.DANGER,
                        onClick = onExitApp,
                        modifier = Modifier.testTag("settings_exit_app"),
                    )
                }
            }
        }
    }

    if (showSoundFontPicker) {
        FluentSoundFontPickerDialog(
            currentSoundFontPath = settings.midiSoundFontPath,
            onSelectSoundFont = { path ->
                onUpdateSettings { it.copy(midiSoundFontPath = path) }
            },
            onDismiss = { showSoundFontPicker = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VersionDetailsSubPage(
    buildInfo: AppBuildInfo,
    onBack: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onCopyDiagnostics: (String) -> Unit,
    onOpenErrorReport: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("version_details_root"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FluentButton(
                label = "返回设置",
                leadingIcon = FluentIcon.ArrowLeft,
                variant = FluentButtonVariant.SUBTLE,
                onClick = onBack,
                modifier = Modifier.testTag("version_details_back"),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FluentBadge(
                    text = buildInfo.versionDisplay,
                    background = colors.accentSubtle,
                    foreground = colors.accent,
                )
                if (buildInfo.isDebugBuild) {
                    FluentBadge(
                        text = "DEBUG",
                        background = colors.shizukuBadgeBg,
                        foreground = colors.shizukuBadgeFg,
                    )
                }
            }
        }

        // 1. 构建与运行环境
        SettingsSectionCard(title = "应用与运行环境") {
            BasicText(
                text = "${AppVersionCatalog.APP_NAME} · ${AppVersionCatalog.APP_SUBTITLE}",
                style = typography.bodyStrong.copy(color = colors.textPrimary),
            )
            VersionKeyValueRow(
                label = "当前版本",
                value = "v${buildInfo.versionName} (versionCode ${buildInfo.versionCode})",
            )
            VersionKeyValueRow(
                label = "构建类型",
                value = if (buildInfo.isDebugBuild) "Debug 调试构建" else "Release 正式构建",
            )
            VersionKeyValueRow(
                label = "应用包名",
                value = buildInfo.applicationId,
                mono = true,
            )
            VersionKeyValueRow(
                label = "系统与架构",
                value = "Android ${buildInfo.androidRelease} (API ${buildInfo.sdkInt}) · ${buildInfo.primaryAbi}",
                mono = true,
            )
            VersionKeyValueRow(
                label = "存储权限",
                value = if (buildInfo.allFilesAccessGranted) "已授予所有文件访问权限" else "仅受限存储访问",
            )
            VersionKeyValueRow(
                label = "原生引擎",
                value = buildInfo.nativeProbeSummary,
                mono = true,
            )
            VersionKeyValueRow(
                label = "开源协议",
                value = AppVersionCatalog.LICENSE_NAME,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FluentButton(
                    label = "查看 / 导出完整诊断报告",
                    leadingIcon = FluentIcon.Info,
                    variant = FluentButtonVariant.STANDARD,
                    onClick = onOpenErrorReport,
                    modifier = Modifier.testTag("version_details_open_error_report"),
                )
                FluentButton(
                    label = "复制环境信息",
                    leadingIcon = FluentIcon.Copy,
                    variant = FluentButtonVariant.STANDARD,
                    onClick = { onCopyDiagnostics(buildInfo.formatDiagnostics()) },
                    modifier = Modifier.testTag("version_details_copy_diagnostics"),
                )
            }
        }

        // 2. GitHub Releases 与外部跳转
        SettingsSectionCard(title = "GitHub 发布与开源社区") {
            SettingsRowHeader(
                title = "获取最新 Release 与源码",
                subtitle = "本应用严格遵循离线优先与零后台遥测原则，不自动联网检查更新；你可以随时通过下方按钮在外部浏览器查看 GitHub Releases。",
            )
            BasicText(
                text = AppVersionCatalog.GITHUB_RELEASES_URL,
                style = typography.monoCaption.copy(color = colors.accent),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FluentButton(
                    label = "前往 GitHub Releases",
                    leadingIcon = FluentIcon.OpenInNew,
                    variant = FluentButtonVariant.ACCENT,
                    onClick = { onOpenExternalUrl(AppVersionCatalog.GITHUB_RELEASES_URL) },
                    modifier = Modifier.testTag("version_details_open_releases"),
                )
                FluentButton(
                    label = "项目主页",
                    leadingIcon = FluentIcon.OpenInNew,
                    variant = FluentButtonVariant.STANDARD,
                    onClick = { onOpenExternalUrl(AppVersionCatalog.GITHUB_REPO_URL) },
                    modifier = Modifier.testTag("version_details_open_repo"),
                )
                FluentButton(
                    label = "问题反馈 (Issues)",
                    leadingIcon = FluentIcon.OpenInNew,
                    variant = FluentButtonVariant.STANDARD,
                    onClick = { onOpenExternalUrl(AppVersionCatalog.GITHUB_ISSUES_URL) },
                    modifier = Modifier.testTag("version_details_open_issues"),
                )
            }
        }

        // 3. 离线版本更新日志
        SettingsSectionCard(title = "版本更新日志") {
            AppVersionCatalog.releaseHistory.forEachIndexed { index, release ->
                if (index > 0) {
                    FluentHorizontalDivider()
                }
                ReleaseNoteBlock(
                    release = release,
                    isCurrent = release.version.removePrefix("v") == buildInfo.versionName,
                )
            }
        }
    }
}

@Composable
private fun VersionKeyValueRow(
    label: String,
    value: String,
    mono: Boolean = false,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        BasicText(
            text = label,
            style = typography.caption.copy(color = colors.textSecondary),
            modifier = Modifier.fillMaxWidth(0.24f),
        )
        BasicText(
            text = value,
            style = (if (mono) typography.monoCaption else typography.caption).copy(color = colors.textPrimary),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ReleaseNoteBlock(
    release: AppReleaseNote,
    isCurrent: Boolean,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FluentBadge(
                text = release.version,
                background = if (isCurrent) colors.accentSubtle else colors.subtleSelected,
                foreground = if (isCurrent) colors.accent else colors.textPrimary,
            )
            BasicText(
                text = release.title,
                style = typography.bodyStrong.copy(color = colors.textPrimary),
                modifier = Modifier.weight(1f),
            )
            if (isCurrent) {
                FluentBadge(
                    text = "当前版本",
                    background = colors.remoteBadgeBg,
                    foreground = colors.remoteBadgeFg,
                )
            }
        }
        BasicText(
            text = release.summary,
            style = typography.caption.copy(color = colors.textSecondary),
        )
        release.highlights.forEach { bullet ->
            BasicText(
                text = "• $bullet",
                style = typography.caption.copy(color = colors.textPrimary),
            )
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
