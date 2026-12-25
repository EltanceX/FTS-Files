package io.github.eltancex.ftsfilemanager.ui.open

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.open.ContentInspectionResult
import io.github.eltancex.ftsfilemanager.open.DetectedContentKind
import io.github.eltancex.ftsfilemanager.open.ExternalAppCandidate
import io.github.eltancex.ftsfilemanager.open.ExternalOpener
import io.github.eltancex.ftsfilemanager.open.OpenWithMimeCategory
import io.github.eltancex.ftsfilemanager.settings.BuiltInOpenTarget
import io.github.eltancex.ftsfilemanager.settings.DefaultOpenTarget
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentCheckbox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class BuiltInOptionUi(
    val target: BuiltInOpenTarget,
    val title: String,
    val subtitle: String,
    val icon: FluentIcon,
    val isRecommended: Boolean = false,
)

private fun buildAllBuiltInOptions(
    fileName: String,
    inspected: ContentInspectionResult?,
): List<BuiltInOptionUi> {
    val isVideoLike = inspected?.kind == DetectedContentKind.VIDEO ||
        (inspected == null && BuiltInFileRouter.isVideoFileName(fileName))
    val recommendedSet: LinkedHashSet<BuiltInOpenTarget> = linkedSetOf()
    if (inspected != null) {
        // Primary match(es) from actual file content
        when (inspected.kind) {
            DetectedContentKind.PDF -> recommendedSet += BuiltInOpenTarget.PDF_VIEWER
            DetectedContentKind.IMAGE -> recommendedSet += BuiltInOpenTarget.IMAGE_VIEWER
            DetectedContentKind.ARCHIVE -> if (inspected.detectedArchiveFormat != null) {
                recommendedSet += BuiltInOpenTarget.ARCHIVE_BROWSER
            } else {
                recommendedSet += BuiltInOpenTarget.HEX_EDITOR
            }
            DetectedContentKind.MIDI, DetectedContentKind.AUDIO -> recommendedSet += BuiltInOpenTarget.AUDIO_PLAYER
            DetectedContentKind.VIDEO -> {
                recommendedSet += BuiltInOpenTarget.VIDEO_PLAYER
                recommendedSet += BuiltInOpenTarget.AUDIO_PLAYER
            }
            DetectedContentKind.TEXT, DetectedContentKind.EMPTY -> {
                recommendedSet += BuiltInOpenTarget.TEXT_EDITOR
                recommendedSet += BuiltInOpenTarget.READ_ONLY_VIEWER
            }
            DetectedContentKind.FONT -> {
                recommendedSet += BuiltInOpenTarget.FONT_VIEWER
            }
            DetectedContentKind.BINARY -> {
                recommendedSet += BuiltInOpenTarget.HEX_EDITOR
                recommendedSet += BuiltInOpenTarget.READ_ONLY_VIEWER
            }
        }
    } else {
        // Filename fallback while probing or in Mock mode
        if (BuiltInFileRouter.isTextEditableFileName(fileName)) recommendedSet += BuiltInOpenTarget.TEXT_EDITOR
        if (BuiltInFileRouter.isImageFileName(fileName)) recommendedSet += BuiltInOpenTarget.IMAGE_VIEWER
        if (BuiltInFileRouter.isPdfFileName(fileName)) recommendedSet += BuiltInOpenTarget.PDF_VIEWER
        if (BuiltInFileRouter.isFontFileName(fileName)) recommendedSet += BuiltInOpenTarget.FONT_VIEWER
        if (BuiltInFileRouter.isAudioFileName(fileName)) recommendedSet += BuiltInOpenTarget.AUDIO_PLAYER
        if (BuiltInFileRouter.isVideoFileName(fileName)) {
            recommendedSet += BuiltInOpenTarget.VIDEO_PLAYER
            recommendedSet += BuiltInOpenTarget.AUDIO_PLAYER
        }
        if (ArchiveFormat.isSupportedArchive(fileName)) recommendedSet += BuiltInOpenTarget.ARCHIVE_BROWSER
    }

    val catalog = listOf(
        BuiltInOptionUi(
            target = BuiltInOpenTarget.TEXT_EDITOR,
            title = "内置文本编辑器",
            subtitle = "语法高亮、查找替换、保留 BOM/换行符原地保存",
            icon = FluentIcon.Edit,
        ),
        BuiltInOptionUi(
            target = BuiltInOpenTarget.IMAGE_VIEWER,
            title = "内置图片查看器",
            subtitle = "双指缩放、90° 旋转、同目录画廊切换与 EXIF 信息",
            icon = FluentIcon.Eye,
        ),
        BuiltInOptionUi(
            target = BuiltInOpenTarget.PDF_VIEWER,
            title = "内置 PDF 查看器",
            subtitle = "连续滚动、锚点缩放、左右双页视图、夜间反色与远程直读",
            icon = FluentIcon.Eye,
        ),
        BuiltInOptionUi(
            target = BuiltInOpenTarget.FONT_VIEWER,
            title = "内置字体查看器",
            subtitle = "支持 TTF / OTF / TTC / OTC / WOFF / WOFF2，Win11 阶梯瀑布流、自定义样张与字符集",
            icon = FluentIcon.FontGlyph,
        ),
        BuiltInOptionUi(
            target = BuiltInOpenTarget.AUDIO_PLAYER,
            title = if (isVideoLike) "内置音乐播放器（仅播音频）" else "内置音乐播放器",
            subtitle = if (isVideoLike) {
                "禁用视频画面、仅解码音轨后台播放，支持收起至迷你条与独立音量"
            } else {
                "支持常规音频、MIDI 音色库与视频纯音轨播放、混音与独立音量"
            },
            icon = FluentIcon.MusicNote,
        ),
        BuiltInOptionUi(
            target = BuiltInOpenTarget.VIDEO_PLAYER,
            title = "内置视频播放器",
            subtitle = "ExoPlayer 硬件解码、一键全屏、倍速、同目录队列与远程流式直连",
            icon = FluentIcon.VideoFilm,
        ),
        BuiltInOptionUi(
            target = BuiltInOpenTarget.ARCHIVE_BROWSER,
            title = "内置归档浏览器",
            subtitle = "免解压浏览多列目录结构、拖放与选择性提取 (ZIP/7Z/TAR/GZ/BZ2/XZ)",
            icon = FluentIcon.FolderAdd,
        ),
        BuiltInOptionUi(
            target = BuiltInOpenTarget.HEX_EDITOR,
            title = "内置 Hex 编辑器",
            subtitle = "原地覆写二进制补丁、字节查找与 Data Inspector",
            icon = FluentIcon.Terminal,
        ),
        BuiltInOptionUi(
            target = BuiltInOpenTarget.READ_ONLY_VIEWER,
            title = "内置只读 / Hex 查看器",
            subtitle = "大文件分页安全预览、JSON 格式化与十六进制查看",
            icon = FluentIcon.Eye,
        ),
    )

    val byTarget = catalog.associateBy { it.target }
    val ordered = ArrayList<BuiltInOptionUi>(catalog.size)
    for (rec in recommendedSet) {
        byTarget[rec]?.let { ordered += it.copy(isRecommended = true) }
    }
    for (item in catalog) {
        if (item.target !in recommendedSet) {
            ordered += item
        }
    }
    return ordered
}

private sealed interface OpenWithSelection {
    data class BuiltIn(val target: BuiltInOpenTarget) : OpenWithSelection
    data class External(val candidate: ExternalAppCandidate) : OpenWithSelection

    fun toDefaultTarget(selectedCategory: OpenWithMimeCategory): DefaultOpenTarget = when (this) {
        is BuiltIn -> DefaultOpenTarget.BuiltIn(target)
        is External -> DefaultOpenTarget.ExternalApp(
            packageName = candidate.packageName,
            activityName = candidate.activityName,
            appLabel = candidate.appLabel,
            mimeOverride = selectedCategory.fixedMime,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FluentOpenWithDialog(
    entry: FsEntry,
    backend: AccessBackend,
    isRealFileSystem: Boolean,
    currentSavedRule: DefaultOpenTarget?,
    inspectFileContent: (suspend () -> ContentInspectionResult?)? = null,
    onConfirmChoice: (target: DefaultOpenTarget, rememberAsDefault: Boolean, ruleKey: String?) -> Unit,
    onClearSavedRule: (ruleKey: String) -> Unit,
    onFallbackSystemChooser: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val context = LocalContext.current
    val canOpenExternal = !backend.isPrivileged && isRealFileSystem
    val ruleKey = remember(entry.name) { BuiltInFileRouter.fileTypeRuleKey(entry.name) }
    val detectedMime = remember(entry.name) { ExternalOpener.detectMimeType(entry.name) }
    var inspectedContent by remember(entry.path, backend) { mutableStateOf<ContentInspectionResult?>(null) }
    var isInspectingContent by remember(entry.path, backend) { mutableStateOf(inspectFileContent != null) }

    LaunchedEffect(entry.path, backend, inspectFileContent) {
        if (inspectFileContent == null) {
            inspectedContent = null
            isInspectingContent = false
            return@LaunchedEffect
        }
        isInspectingContent = true
        inspectedContent = runCatching { inspectFileContent() }.getOrNull()
        isInspectingContent = false
    }

    val builtInOptions = remember(entry.name, inspectedContent) {
        buildAllBuiltInOptions(entry.name, inspectedContent)
    }

    var selectedCategory by remember(entry.path) { mutableStateOf(OpenWithMimeCategory.AUTO) }
    var externalApps by remember(entry.path) { mutableStateOf<List<ExternalAppCandidate>>(emptyList()) }
    var isScanningApps by remember(entry.path) { mutableStateOf(canOpenExternal) }
    var rememberAsDefault by remember(entry.path) { mutableStateOf(false) }

    var selection by remember(entry.path, currentSavedRule) {
        val initial: OpenWithSelection? = when (currentSavedRule) {
            is DefaultOpenTarget.BuiltIn -> OpenWithSelection.BuiltIn(currentSavedRule.target)
            else -> if (!canOpenExternal) {
                builtInOptions.firstOrNull()?.let { OpenWithSelection.BuiltIn(it.target) }
            } else {
                null
            }
        }
        mutableStateOf(initial)
    }

    LaunchedEffect(entry.path, selectedCategory, canOpenExternal) {
        if (!canOpenExternal) {
            externalApps = emptyList()
            isScanningApps = false
            return@LaunchedEffect
        }
        isScanningApps = true
        val found = withContext(Dispatchers.IO) {
            ExternalOpener.queryCandidateApps(context, entry, selectedCategory)
        }
        externalApps = found
        isScanningApps = false

        // Pre-select matching saved external app or first available candidate if nothing selected yet
        val savedExt = currentSavedRule as? DefaultOpenTarget.ExternalApp
        if (selection == null) {
            val matchedSaved = savedExt?.let { rule ->
                found.firstOrNull { it.packageName == rule.packageName && it.activityName == rule.activityName }
            }
            selection = when {
                matchedSaved != null -> OpenWithSelection.External(matchedSaved)
                found.isNotEmpty() -> OpenWithSelection.External(found.first())
                else -> builtInOptions.firstOrNull()?.let { OpenWithSelection.BuiltIn(it.target) }
            }
        }
    }

    fun submit(choice: OpenWithSelection) {
        onConfirmChoice(
            choice.toDefaultTarget(selectedCategory),
            rememberAsDefault && ruleKey != null,
            ruleKey,
        )
    }

    val shape = RoundedCornerShape(FluentTokens.CornerDialog)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            val cappedMaxW = 600.dp.coerceAtMost(maxWidth)
            val cappedMinW = 420.dp.coerceAtMost(cappedMaxW)
            val cappedMaxH = maxHeight

            Column(
                modifier = Modifier
                    .testTag("open_with_dialog_root")
                    .widthIn(min = cappedMinW, max = cappedMaxW)
                    .heightIn(max = cappedMaxH)
                    .shadow(20.dp, shape)
                    .clip(shape)
                    .background(colors.layerElevated)
                    .border(FluentTokens.StrokeWidth, colors.strokeControl, shape),
            ) {
                // Header
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(
                            text = "打开方式",
                            style = typography.title.copy(color = colors.textPrimary),
                        )
                        if (ruleKey != null) {
                            FluentBadge(
                                text = BuiltInFileRouter.formatRuleKeyLabel(ruleKey),
                                background = colors.subtleSelected,
                                foreground = colors.accent,
                            )
                        } else {
                            FluentBadge(
                                text = "无扩展名",
                                background = colors.subtleHover,
                                foreground = colors.textSecondary,
                            )
                        }
                    }

                    // File summary card
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                            .background(colors.layerCard)
                            .border(
                                FluentTokens.StrokeWidth,
                                colors.strokeDefault,
                                RoundedCornerShape(FluentTokens.CornerMedium),
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FluentFileBadgeIcon(category = entry.iconCategory, size = 30.dp)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            BasicText(
                                text = entry.name,
                                style = typography.bodyStrong.copy(color = colors.textPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val metaLine = buildString {
                                append(PathFormat.formatBytes(entry.sizeBytes))
                                when {
                                    inspectedContent != null -> {
                                        append(" · 内容识别: ")
                                        append(inspectedContent!!.formatDetail)
                                        append(" (")
                                        append(inspectedContent!!.mimeType)
                                        append(")")
                                    }
                                    isInspectingContent -> append(" · 正在探测实际文件内容…")
                                    else -> {
                                        append(" · ")
                                        append(detectedMime)
                                    }
                                }
                            }
                            BasicText(
                                text = metaLine,
                                style = typography.monoCaption.copy(color = colors.textSecondary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // Existing saved rule banner
                    if (currentSavedRule != null && ruleKey != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                                .background(colors.subtleSelected.copy(alpha = 0.65f))
                                .border(
                                    FluentTokens.StrokeWidth,
                                    colors.accent.copy(alpha = 0.35f),
                                    RoundedCornerShape(FluentTokens.CornerMedium),
                                )
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            BasicText(
                                text = "当前 ${BuiltInFileRouter.formatRuleKeyLabel(ruleKey)} 默认: ${currentSavedRule.displayLabel}",
                                style = typography.caption.copy(color = colors.textPrimary),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            FluentButton(
                                label = "清除默认",
                                variant = FluentButtonVariant.SUBTLE,
                                onClick = { onClearSavedRule(ruleKey) },
                                modifier = Modifier.testTag("open_with_clear_default_btn"),
                            )
                        }
                    }
                }

                FluentHorizontalDivider()

                // Scrollable middle list
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Section 1: Built-in tools (all tools always available, recommended matches first)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(
                            text = "FTS Files 内置工具 (${builtInOptions.size})",
                            style = typography.bodyStrong.copy(color = colors.textSecondary),
                        )
                        BasicText(
                            text = "打开时按实际文件内容校验",
                            style = typography.micro.copy(color = colors.textSecondary),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        builtInOptions.forEach { opt ->
                            val isSelected = (selection as? OpenWithSelection.BuiltIn)?.target == opt.target
                            val isSaved = (currentSavedRule as? DefaultOpenTarget.BuiltIn)?.target == opt.target
                            val badgeLabel = when {
                                isSaved -> "已设默认"
                                opt.isRecommended -> "推荐"
                                else -> "内置"
                            }
                            OpenWithOptionRow(
                                title = opt.title,
                                subtitle = opt.subtitle,
                                badgeText = badgeLabel,
                                selected = isSelected,
                                onSelect = { selection = OpenWithSelection.BuiltIn(opt.target) },
                                onDoubleActivate = { submit(OpenWithSelection.BuiltIn(opt.target)) },
                                modifier = Modifier.testTag("open_with_builtin_${opt.target.key}"),
                                leadingContent = {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                                            .background(if (isSelected) colors.accent.copy(alpha = 0.14f) else colors.layerChrome),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        FluentGlyph(
                                            icon = opt.icon,
                                            tint = if (isSelected) colors.accent else colors.textPrimary,
                                            size = 18.dp,
                                        )
                                    }
                                },
                            )
                        }
                    }

                    FluentHorizontalDivider()

                    // Section 2: External apps
                    if (!canOpenExternal) {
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
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FluentGlyph(FluentIcon.Shield, colors.dangerFg, size = 16.dp)
                            BasicText(
                                text = if (backend.isPrivileged) {
                                    "当前位于 ${backend.displayLabel} 特权上下文，出于安全隔离原则禁止将特权文件直接透传给外部应用，请使用上方内置工具打开。"
                                } else {
                                    "Mock 预览模式不支持启动外部应用。"
                                },
                                style = typography.caption.copy(color = colors.dangerFg),
                            )
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                BasicText(
                                    text = "外部已安装应用 (${externalApps.size})",
                                    style = typography.bodyStrong.copy(color = colors.textSecondary),
                                )
                                BasicText(
                                    text = selectedCategory.fixedMime ?: detectedMime,
                                    style = typography.monoCaption.copy(color = colors.textSecondary),
                                )
                            }

                            // MIME category filter pills
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                OpenWithMimeCategory.entries.forEach { cat ->
                                    FluentButton(
                                        label = cat.label,
                                        variant = FluentButtonVariant.STANDARD,
                                        active = selectedCategory == cat,
                                        onClick = { selectedCategory = cat },
                                        modifier = Modifier.testTag("open_with_mime_cat_${cat.key}"),
                                    )
                                }
                            }

                            when {
                                isScanningApps -> {
                                    BasicText(
                                        text = "正在扫描可处理此文件类型的应用…",
                                        style = typography.caption.copy(color = colors.textSecondary),
                                        modifier = Modifier.padding(vertical = 8.dp),
                                    )
                                }
                                externalApps.isEmpty() -> {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                                            .background(colors.layerCard)
                                            .border(
                                                FluentTokens.StrokeWidth,
                                                colors.strokeDefault,
                                                RoundedCornerShape(FluentTokens.CornerMedium),
                                            )
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        BasicText(
                                            text = "当前 MIME 类型下未匹配到外部应用，可尝试切换类别或「全部 */*」。",
                                            style = typography.caption.copy(color = colors.textSecondary),
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 8.dp),
                                        )
                                        if (selectedCategory != OpenWithMimeCategory.ALL) {
                                            FluentButton(
                                                label = "显示全部",
                                                variant = FluentButtonVariant.STANDARD,
                                                onClick = { selectedCategory = OpenWithMimeCategory.ALL },
                                            )
                                        }
                                    }
                                }
                                else -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        externalApps.forEach { candidate ->
                                            val isSelected = (selection as? OpenWithSelection.External)
                                                ?.candidate?.componentKey == candidate.componentKey
                                            val isSaved = (currentSavedRule as? DefaultOpenTarget.ExternalApp)?.let {
                                                it.packageName == candidate.packageName && it.activityName == candidate.activityName
                                            } == true
                                            ExternalAppRow(
                                                candidate = candidate,
                                                selected = isSelected,
                                                isSavedDefault = isSaved,
                                                onSelect = { selection = OpenWithSelection.External(candidate) },
                                                onDoubleActivate = { submit(OpenWithSelection.External(candidate)) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                FluentHorizontalDivider()

                // Remember default checkbox strip
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerElevated)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (ruleKey != null) {
                        val extLabel = BuiltInFileRouter.formatRuleKeyLabel(ruleKey)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(FluentTokens.CornerSmall))
                                .clickable { rememberAsDefault = !rememberAsDefault }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FluentCheckbox(
                                checked = rememberAsDefault,
                                onToggle = { rememberAsDefault = !rememberAsDefault },
                                contentDescription = "始终使用此方式打开 $extLabel 文件",
                                modifier = Modifier.testTag("open_with_remember_checkbox"),
                            )
                            Column {
                                BasicText(
                                    text = "始终使用此方式打开 $extLabel 文件",
                                    style = typography.body.copy(color = colors.textPrimary),
                                )
                                BasicText(
                                    text = "下次点击将直接按所选方式打开；随时可在「设置 → 文件类型默认打开方式」中清除。",
                                    style = typography.caption.copy(color = colors.textSecondary),
                                )
                            }
                        }
                    } else {
                        BasicText(
                            text = "当前文件无扩展名，仅支持本次打开（双击选项可立即打开）。",
                            style = typography.caption.copy(color = colors.textSecondary),
                        )
                    }
                }

                FluentHorizontalDivider()

                // Footer action bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerChrome)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (canOpenExternal && onFallbackSystemChooser != null) {
                        FluentButton(
                            label = "系统选择器",
                            leadingIcon = FluentIcon.OpenInNew,
                            variant = FluentButtonVariant.SUBTLE,
                            onClick = onFallbackSystemChooser,
                            modifier = Modifier.testTag("open_with_system_chooser_btn"),
                        )
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FluentButton(
                            label = "取消",
                            variant = FluentButtonVariant.STANDARD,
                            onClick = onDismiss,
                        )
                        FluentButton(
                            label = if (rememberAsDefault && ruleKey != null) "设为默认并打开" else "仅本次打开",
                            variant = FluentButtonVariant.ACCENT,
                            enabled = selection != null,
                            onClick = { selection?.let(::submit) },
                            modifier = Modifier.testTag("open_with_confirm_btn"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExternalAppRow(
    candidate: ExternalAppCandidate,
    selected: Boolean,
    isSavedDefault: Boolean,
    onSelect: () -> Unit,
    onDoubleActivate: () -> Unit,
) {
    val context = LocalContext.current
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    var iconBitmap by remember(candidate.componentKey) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(candidate.componentKey) {
        iconBitmap = withContext(Dispatchers.IO) {
            ExternalOpener.loadAppIcon(context, candidate.packageName, candidate.activityName, sizePx = 96)
        }
    }

    val subtitle = if (candidate.activityLabel != candidate.appLabel && candidate.activityLabel.isNotBlank()) {
        "${candidate.activityLabel} · ${candidate.packageName}"
    } else {
        candidate.packageName
    }
    val badge = when {
        isSavedDefault -> "已设默认"
        candidate.isSystemDefault -> "系统默认"
        else -> null
    }

    OpenWithOptionRow(
        title = candidate.appLabel,
        subtitle = subtitle,
        badgeText = badge,
        selected = selected,
        onSelect = onSelect,
        onDoubleActivate = onDoubleActivate,
        modifier = Modifier.testTag("open_with_ext_${candidate.packageName}"),
        leadingContent = {
            val bmp = iconBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = candidate.appLabel,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(FluentTokens.CornerMedium)),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                        .background(colors.layerChrome)
                        .border(
                            FluentTokens.StrokeWidth,
                            colors.strokeDefault,
                            RoundedCornerShape(FluentTokens.CornerMedium),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = candidate.appLabel.take(1).uppercase(),
                        style = typography.bodyStrong.copy(color = colors.accent),
                    )
                }
            }
        },
    )
}

@Composable
private fun OpenWithOptionRow(
    title: String,
    subtitle: String,
    badgeText: String?,
    selected: Boolean,
    onSelect: () -> Unit,
    onDoubleActivate: () -> Unit,
    modifier: Modifier = Modifier,
    leadingContent: @Composable () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var lastClickAtMs by remember { mutableStateOf(0L) }
    val shape = RoundedCornerShape(FluentTokens.CornerMedium)

    val bg = when {
        selected -> colors.subtleSelected
        hovered -> colors.subtleHover
        else -> colors.layerCard
    }
    val borderColor = if (selected) colors.accent else colors.strokeDefault

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(FluentTokens.StrokeWidth, borderColor, shape)
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    val now = android.os.SystemClock.uptimeMillis()
                    if (selected && now - lastClickAtMs in 1L..420L) {
                        lastClickAtMs = 0L
                        onDoubleActivate()
                    } else {
                        lastClickAtMs = now
                        onSelect()
                    }
                },
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        leadingContent()
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BasicText(
                    text = title,
                    style = typography.bodyStrong.copy(color = colors.textPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badgeText != null) {
                    FluentBadge(
                        text = badgeText,
                        background = if (selected) colors.accent.copy(alpha = 0.18f) else colors.layerChrome,
                        foreground = if (selected) colors.accent else colors.textSecondary,
                    )
                }
            }
            BasicText(
                text = subtitle,
                style = typography.caption.copy(color = colors.textSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier.size(18.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                FluentGlyph(icon = FluentIcon.Check, tint = colors.accent, size = 15.dp)
            }
        }
    }
}
