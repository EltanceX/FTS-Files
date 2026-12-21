package io.github.eltancex.ftsfilemanager.ui.explorer

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.shortcut.DesktopShortcutIconRenderer
import io.github.eltancex.ftsfilemanager.shortcut.DesktopShortcutManager
import io.github.eltancex.ftsfilemanager.shortcut.ShortcutPinOutcome
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentSwitch
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun FluentCreateShortcutDialog(
    entry: FsEntry,
    backend: AccessBackend,
    loadThumbnail: (suspend (FsEntry, Int) -> ImageBitmap?)? = null,
    onDismiss: () -> Unit,
    onShortcutRequested: (ShortcutPinOutcome) -> Unit,
) {
    val context = LocalContext.current
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    val defaultLabel = remember(entry.path) {
        DesktopShortcutManager.sanitizeLabel(entry.name, entry.name)
    }
    var labelText by remember(entry.path) { mutableStateOf(defaultLabel) }
    var autoOpenFile by remember(entry.path) { mutableStateOf(!entry.isDirectory) }
    var useImageThumbnail by remember(entry.path) { mutableStateOf(entry.iconCategory == FileIconCategory.IMAGE) }
    var loadedThumbBitmap by remember(entry.path) { mutableStateOf<Bitmap?>(null) }
    var errorMessage by remember(entry.path) { mutableStateOf<String?>(null) }

    val pinSupported = remember(context) { DesktopShortcutManager.isPinShortcutSupported(context) }
    val isXiaomi = remember { DesktopShortcutManager.isXiaomiOrHyperOs() }

    LaunchedEffect(entry.path, loadThumbnail) {
        if (entry.iconCategory == FileIconCategory.IMAGE && loadThumbnail != null) {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { loadThumbnail(entry, 192)?.asAndroidBitmap() }.getOrNull()
            }
            loadedThumbBitmap = loaded
        }
    }

    val effectiveThumb = if (useImageThumbnail) loadedThumbBitmap else null
    val iconBitmap = remember(entry.path, backend, effectiveThumb) {
        DesktopShortcutIconRenderer.renderAdaptiveShortcutIcon(
            entry = entry,
            backend = backend,
            thumbnailBitmap = effectiveThumb,
        )
    }
    val previewImageBitmap = remember(iconBitmap) { iconBitmap.asImageBitmap() }

    DisposableEffect(iconBitmap) {
        onDispose {
            if (!iconBitmap.isRecycled) {
                iconBitmap.recycle()
            }
        }
    }

    val previewLabel = remember(labelText, entry.name) {
        DesktopShortcutManager.sanitizeLabel(labelText, entry.name)
    }

    val warningText = when {
        !pinSupported -> "当前系统桌面暂不支持固定应用快捷方式，请检查系统桌面设置。"
        backend.isPrivileged -> "安全提示：快捷方式仅记录路径，点击后仍需在应用内显式连接 ${backend.badgeLabel}，绝不向桌面暴露特权文件。"
        else -> null
    }

    FluentDialog(
        title = if (entry.isDirectory) "创建文件夹桌面快捷方式" else "创建文件桌面快捷方式",
        onDismissRequest = onDismiss,
        warningBanner = warningText,
        confirmLabel = "创建到桌面",
        confirmVariant = FluentButtonVariant.ACCENT,
        confirmEnabled = pinSupported && labelText.trim().isNotEmpty(),
        onConfirm = {
            // Render a fresh copy handed to ShortcutManagerCompat so dialog disposal never recycles it in-flight
            val exportBitmap = DesktopShortcutIconRenderer.renderAdaptiveShortcutIcon(
                entry = entry,
                backend = backend,
                thumbnailBitmap = effectiveThumb,
            )
            val outcome = DesktopShortcutManager.requestPinShortcut(
                context = context,
                entry = entry,
                backend = backend,
                customLabel = labelText,
                autoOpenFile = autoOpenFile,
                iconBitmap = exportBitmap,
            )
            when (outcome) {
                is ShortcutPinOutcome.Requested -> onShortcutRequested(outcome)
                is ShortcutPinOutcome.Unsupported -> errorMessage = outcome.reason
                is ShortcutPinOutcome.Failed -> errorMessage = outcome.reason
            }
        },
        dismissLabel = "取消",
        minWidth = 440.dp,
        maxWidth = 540.dp,
    ) {
        // Live Launcher icon + label preview card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                .background(colors.layerSubChrome)
                .border(FluentTokens.StrokeWidth, colors.strokeDivider, RoundedCornerShape(FluentTokens.CornerMedium))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .border(FluentTokens.StrokeWidth, colors.strokeControl, RoundedCornerShape(16.dp))
                        .testTag("shortcut_icon_preview"),
                ) {
                    Image(
                        bitmap = previewImageBitmap,
                        contentDescription = "桌面图标预览",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(62.dp),
                    )
                }
                BasicText(
                    text = previewLabel,
                    style = typography.micro.copy(color = colors.textPrimary, textAlign = TextAlign.Center),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(horizontal = 2.dp)
                        .testTag("shortcut_preview_label"),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FluentBadge(
                        text = if (entry.isDirectory) "文件夹" else entry.typeLabel,
                        background = colors.accentSubtle,
                        foreground = colors.accent,
                    )
                    if (backend != AccessBackend.ORDINARY) {
                        val (bg, fg) = when (backend) {
                            AccessBackend.ROOT -> colors.rootBadgeBg to colors.rootBadgeFg
                            AccessBackend.SHIZUKU -> colors.shizukuBadgeBg to colors.shizukuBadgeFg
                            else -> colors.remoteBadgeBg to colors.remoteBadgeFg
                        }
                        FluentBadge(text = backend.badgeLabel, background = bg, foreground = fg)
                    }
                }
                BasicText(
                    text = entry.path,
                    style = typography.monoCaption.copy(color = colors.textSecondary),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Custom shortcut label input
        BasicText(
            text = "桌面显示名称",
            style = typography.captionStrong.copy(color = colors.textPrimary),
        )
        FluentTextBox(
            value = labelText,
            onValueChange = { next ->
                labelText = next.take(DesktopShortcutManager.MAX_LABEL_LENGTH)
                errorMessage = null
            },
            placeholder = entry.name,
            modifier = Modifier.fillMaxWidth(),
            inputModifier = Modifier.testTag("shortcut_label_input"),
        )

        // Optional thumbnail icon toggle for image files
        if (entry.iconCategory == FileIconCategory.IMAGE && loadedThumbBitmap != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    BasicText(
                        text = "使用图片缩略图作为桌面图标",
                        style = typography.captionStrong.copy(color = colors.textPrimary),
                    )
                    BasicText(
                        text = "关闭后将使用 Fluent 2 矢量分类图标",
                        style = typography.micro.copy(color = colors.textSecondary),
                    )
                }
                FluentSwitch(
                    checked = useImageThumbnail,
                    onCheckedChange = { useImageThumbnail = it },
                    modifier = Modifier.testTag("shortcut_thumb_switch"),
                )
            }
        }

        // Click behavior for file shortcuts
        if (!entry.isDirectory) {
            BasicText(
                text = "点击桌面快捷方式时",
                style = typography.captionStrong.copy(color = colors.textPrimary),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FluentButton(
                    label = "直接打开文件",
                    variant = FluentButtonVariant.STANDARD,
                    active = autoOpenFile,
                    onClick = { autoOpenFile = true },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("shortcut_mode_open_file"),
                )
                FluentButton(
                    label = "仅定位所在文件夹",
                    variant = FluentButtonVariant.STANDARD,
                    active = !autoOpenFile,
                    onClick = { autoOpenFile = false },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("shortcut_mode_locate_dir"),
                )
            }
        }

        if (isXiaomi) {
            FluentHorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(
                    text = "HyperOS / MIUI 如未在桌面看到图标，请在系统权限中允许「桌面快捷方式」",
                    style = typography.micro.copy(color = colors.textSecondary),
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                )
                FluentButton(
                    label = "权限设置",
                    leadingIcon = FluentIcon.Settings,
                    variant = FluentButtonVariant.SUBTLE,
                    onClick = { DesktopShortcutManager.openShortcutPermissionSettings(context) },
                    modifier = Modifier.testTag("shortcut_perm_settings_btn"),
                )
            }
        }

        errorMessage?.let { err ->
            BasicText(
                text = err,
                style = typography.caption.copy(color = colors.dangerFg),
                modifier = Modifier.testTag("shortcut_error_text"),
            )
        }
    }
}
