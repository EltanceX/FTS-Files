package io.github.eltancex.ftsfilemanager.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import io.github.eltancex.ftsfilemanager.player.LocalSoundFontScanner
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Fluent 2 modal dialog for choosing or clearing an optional local `.sf2` SoundFont file
 * used by the NDK TinySoundFont MIDI synthesizer.
 */
@Composable
fun FluentSoundFontPickerDialog(
    currentSoundFontPath: String?,
    extraScanDirectories: List<String> = emptyList(),
    onSelectSoundFont: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    var pathInput by remember(currentSoundFontPath) {
        mutableStateOf(currentSoundFontPath.orEmpty())
    }
    var scanning by remember { mutableStateOf(true) }
    var discovered by remember {
        mutableStateOf<List<LocalSoundFontScanner.DiscoveredSoundFont>>(emptyList())
    }

    LaunchedEffect(extraScanDirectories) {
        scanning = true
        discovered = withContext(Dispatchers.IO) {
            LocalSoundFontScanner.scan(extraDirectories = extraScanDirectories)
        }
        scanning = false
    }

    FluentDialog(
        title = "配置 MIDI 音色库 (.sf2)",
        onDismissRequest = onDismiss,
        confirmLabel = if (pathInput.isBlank()) "使用系统默认" else "应用音色库",
        onConfirm = {
            val cleaned = pathInput.trim().takeIf { it.isNotEmpty() }
            onSelectSoundFont(cleaned)
            onDismiss()
        },
        dismissLabel = "取消",
        minWidth = 420.dp,
        maxWidth = 560.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("midi_sf2_picker_dialog"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText(
                text = "默认使用 Android 内置 Sonivox GM 波表（零体积增长）；配置本地 .sf2 音色库后将自动启用原生 TinySoundFont 合成引擎，支持更高保真音色与 0.5x–2.5x 无变调倍速。也可在文件列表中右键任意 .sf2 文件直接选择「设为 MIDI 音色库」。",
                style = typography.caption.copy(color = colors.textSecondary),
            )

            // Current active summary card
            val cardShape = RoundedCornerShape(FluentTokens.CornerMedium)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(colors.layerCard)
                    .border(FluentTokens.StrokeWidth, colors.strokeDefault, cardShape)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    BasicText(
                        text = if (currentSoundFontPath.isNullOrBlank()) {
                            "当前引擎：系统默认 Sonivox GM"
                        } else {
                            "当前音色库：${File(currentSoundFontPath).name}"
                        },
                        style = typography.captionStrong.copy(color = colors.textPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!currentSoundFontPath.isNullOrBlank()) {
                        BasicText(
                            text = currentSoundFontPath,
                            style = typography.monoCaption.copy(color = colors.textSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!currentSoundFontPath.isNullOrBlank()) {
                    FluentButton(
                        label = "恢复默认",
                        variant = FluentButtonVariant.STANDARD,
                        onClick = {
                            onSelectSoundFont(null)
                            onDismiss()
                        },
                        modifier = Modifier.testTag("midi_sf2_reset_default_btn"),
                    )
                }
            }

            // Manual path input
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(
                    text = "本地 .sf2 路径",
                    style = typography.captionStrong.copy(color = colors.textPrimary),
                )
                FluentTextBox(
                    value = pathInput,
                    onValueChange = { pathInput = it },
                    placeholder = "/storage/emulated/0/SoundFonts/FluidR3_GM.sf2",
                    monospace = true,
                    trailingClear = true,
                    inputModifier = Modifier.testTag("midi_sf2_path_input"),
                )
            }

            FluentHorizontalDivider()

            // Auto-scanned local .sf2 list
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(
                    text = "自动发现的本地 .sf2 文件",
                    style = typography.captionStrong.copy(color = colors.textPrimary),
                )
                FluentBadge(
                    text = if (scanning) "扫描中…" else "${discovered.size} 个",
                    background = colors.accentSubtle,
                    foreground = colors.accent,
                )
            }

            when {
                scanning -> {
                    BasicText(
                        text = "正在扫描 Music / Download / MainFiles / SoundFonts 目录…",
                        style = typography.caption.copy(color = colors.textSecondary),
                    )
                }
                discovered.isEmpty() -> {
                    BasicText(
                        text = "未在常见目录中发现 .sf2 文件。您可以下载任意 GM SoundFont（如 FluidR3_GM.sf2、GeneralUser GS.sf2）到平板，再于文件列表中右键选择「设为 MIDI 音色库」，或在上方直接粘贴路径。",
                        style = typography.caption.copy(color = colors.textSecondary),
                        modifier = Modifier.testTag("midi_sf2_empty_notice"),
                    )
                }
                else -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        discovered.forEach { sf ->
                            val selected = pathInput.trim() == sf.path
                            val itemShape = RoundedCornerShape(FluentTokens.CornerMedium)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(itemShape)
                                    .background(if (selected) colors.subtleSelected else colors.layerCard)
                                    .border(
                                        FluentTokens.StrokeWidth,
                                        if (selected) colors.accent else colors.strokeDefault,
                                        itemShape,
                                    )
                                    .clickable { pathInput = sf.path }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FluentGlyph(
                                    icon = FluentIcon.MusicNote,
                                    tint = if (selected) colors.accent else colors.audioRose,
                                    size = 15.dp,
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(1.dp),
                                ) {
                                    BasicText(
                                        text = sf.name,
                                        style = typography.captionStrong.copy(
                                            color = if (selected) colors.accent else colors.textPrimary,
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    BasicText(
                                        text = sf.path,
                                        style = typography.micro.copy(color = colors.textSecondary),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                BasicText(
                                    text = PathFormat.formatBytes(sf.sizeBytes),
                                    style = typography.monoCaption.copy(color = colors.textSecondary),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
