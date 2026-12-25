package io.github.eltancex.ftsfilemanager.ui.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentVerticalDivider
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.viewer.FontFaceMetadata
import io.github.eltancex.ftsfilemanager.viewer.FontInspectResult
import io.github.eltancex.ftsfilemanager.viewer.FontLoadOutcome
import io.github.eltancex.ftsfilemanager.viewer.FontLoadedSession
import io.github.eltancex.ftsfilemanager.viewer.FontPreviewPresets
import io.github.eltancex.ftsfilemanager.viewer.FontSessionLoader
import io.github.eltancex.ftsfilemanager.viewer.FontSpecimenPreset
import io.github.eltancex.ftsfilemanager.viewer.GlyphSampleCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.roundToInt

private enum class FontViewerTab(val key: String, val label: String) {
    WATERFALL("waterfall", "瀑布流"),
    SPECIMEN("specimen", "样张预览"),
    GLYPHS("glyphs", "字符集"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FluentFontViewerDialog(
    initialEntry: FsEntry,
    siblingFonts: List<FsEntry>,
    backend: AccessBackend,
    resolveOps: (AccessBackend) -> PosixOpsAdapter,
    onOpenProperties: (FsEntry) -> Unit,
    onOpenExternal: ((FsEntry) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    val gallery = remember(initialEntry.path, siblingFonts) {
        if (siblingFonts.any { it.path == initialEntry.path }) siblingFonts else listOf(initialEntry)
    }
    val initialIndex = remember(initialEntry.path, gallery) {
        gallery.indexOfFirst { it.path == initialEntry.path }.coerceAtLeast(0)
    }
    var currentIndex by remember(initialEntry.path, gallery) { mutableIntStateOf(initialIndex) }
    val currentEntry = gallery.getOrElse(currentIndex) { initialEntry }

    var isLoading by remember(currentEntry.path, backend) { mutableStateOf(true) }
    var loadOutcome by remember(currentEntry.path, backend) { mutableStateOf<FontLoadOutcome?>(null) }
    var activeFaceIndex by remember(currentEntry.path, backend) { mutableIntStateOf(0) }
    var activeTab by remember { mutableStateOf(FontViewerTab.WATERFALL) }
    var showMetaSidebar by remember { mutableStateOf(true) }
    var invertedCanvas by remember { mutableStateOf(false) }

    var waterfallInput by remember { mutableStateOf("") }
    var userEditedWaterfall by remember { mutableStateOf(false) }

    var activePreset by remember { mutableStateOf(FontSpecimenPreset.CHINESE) }
    var specimenText by remember { mutableStateOf(FontSpecimenPreset.CHINESE.text) }
    var specimenSizeSp by remember { mutableFloatStateOf(28f) }

    var glyphCategory by remember { mutableStateOf(GlyphSampleCategory.ALL) }
    var selectedCodePoint by remember(currentEntry.path, activeFaceIndex) { mutableStateOf<Int?>(null) }

    val loadedSession: FontLoadedSession? = (loadOutcome as? FontLoadOutcome.Ready)?.session

    // Clean up temporary sfnt preview file whenever font changes or dialog closes
    DisposableEffect(loadedSession) {
        onDispose {
            loadedSession?.close()
        }
    }

    LaunchedEffect(currentEntry.path, backend) {
        isLoading = true
        activeFaceIndex = 0
        val outcome = withContext(Dispatchers.IO) {
            FontSessionLoader.load(
                context = context,
                path = currentEntry.path,
                fileNameHint = currentEntry.name,
                ops = resolveOps(backend),
            )
        }
        loadOutcome = outcome
        isLoading = false
        val firstFace = (outcome as? FontLoadOutcome.Ready)?.session?.inspectResult?.faces?.firstOrNull()
        if (firstFace != null) {
            if (!userEditedWaterfall) {
                waterfallInput = FontPreviewPresets.defaultWaterfallLine(firstFace)
            }
            if (activePreset != FontSpecimenPreset.CUSTOM) {
                val suggested = FontPreviewPresets.defaultSpecimenPreset(firstFace)
                activePreset = suggested
                specimenText = suggested.text
            }
        }
    }

    val inspectResult: FontInspectResult? = loadedSession?.inspectResult
    val activeFace: FontFaceMetadata? = inspectResult?.faces?.getOrNull(activeFaceIndex)
        ?: inspectResult?.faces?.firstOrNull()
    val activeFontFamily: FontFamily? = remember(loadedSession, activeFaceIndex) {
        if (loadedSession == null) null else runCatching { loadedSession.fontFamilyForFace(activeFaceIndex) }.getOrNull()
    }

    fun goPrev() {
        if (gallery.size <= 1) return
        currentIndex = if (currentIndex > 0) currentIndex - 1 else gallery.lastIndex
    }

    fun goNext() {
        if (gallery.size <= 1) return
        currentIndex = (currentIndex + 1) % gallery.size
    }

    val shape = RoundedCornerShape(FluentTokens.CornerDialog)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = true,
        ),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (ev.key) {
                        Key.Escape -> {
                            onDismiss()
                            true
                        }
                        else -> false
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val isWide = maxWidth >= 860.dp
            val dialogW = maxWidth.coerceAtMost(1220.dp)
            val dialogH = maxHeight.coerceAtMost(860.dp)

            Column(
                modifier = Modifier
                    .testTag("font_viewer_dialog_root")
                    .width(dialogW)
                    .height(dialogH)
                    .shadow(22.dp, shape)
                    .clip(shape)
                    .background(colors.layerElevated)
                    .border(FluentTokens.StrokeWidth, colors.strokeControl, shape),
            ) {
                // 1. Top title bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerChrome)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FluentFileBadgeIcon(category = FileIconCategory.FONT, size = 24.dp)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BasicText(
                                text = activeFace?.displayTitle ?: currentEntry.name,
                                style = typography.subtitle.copy(color = colors.textPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .testTag("font_viewer_title"),
                            )
                            inspectResult?.let { info ->
                                FluentBadge(
                                    text = info.containerFormat.badge,
                                    background = colors.fontIndigo.copy(alpha = 0.16f),
                                    foreground = colors.fontIndigo,
                                )
                                if (info.isWoffTranscoded) {
                                    FluentBadge(
                                        text = "实时转码",
                                        background = colors.subtleSelected,
                                        foreground = colors.accent,
                                    )
                                }
                            }
                            if (backend != AccessBackend.ORDINARY) {
                                FluentBadge(
                                    text = backend.badgeLabel,
                                    background = colors.subtleSelected,
                                    foreground = colors.accent,
                                )
                            }
                        }
                        val subLine = buildString {
                            append(currentEntry.name)
                            append(" · ")
                            append(PathFormat.formatBytes(currentEntry.sizeBytes))
                            activeFace?.let { f ->
                                append(" · ")
                                append(f.outlineType)
                                f.glyphCount?.let { append(" · $it 字形") }
                            }
                        }
                        BasicText(
                            text = subLine,
                            style = typography.monoCaption.copy(color = colors.textSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Sibling font prev/next controls
                    if (gallery.size > 1) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FluentIconButton(
                                icon = FluentIcon.ArrowLeft,
                                contentDescription = "上一款字体",
                                onClick = ::goPrev,
                                modifier = Modifier.testTag("font_viewer_prev_btn"),
                            )
                            BasicText(
                                text = "${currentIndex + 1} / ${gallery.size}",
                                style = typography.monoCaption.copy(color = colors.textSecondary),
                                modifier = Modifier.testTag("font_viewer_gallery_counter"),
                            )
                            FluentIconButton(
                                icon = FluentIcon.ArrowRight,
                                contentDescription = "下一款字体",
                                onClick = ::goNext,
                                modifier = Modifier.testTag("font_viewer_next_btn"),
                            )
                        }
                        FluentVerticalDivider(modifier = Modifier.height(20.dp))
                    }

                    FluentIconButton(
                        icon = if (invertedCanvas) FluentIcon.Sun else FluentIcon.Moon,
                        contentDescription = "切换预览画布明暗背景",
                        active = invertedCanvas,
                        onClick = { invertedCanvas = !invertedCanvas },
                        modifier = Modifier.testTag("font_viewer_invert_btn"),
                    )
                    FluentIconButton(
                        icon = FluentIcon.PanelRightDetails,
                        contentDescription = if (showMetaSidebar) "隐藏字体信息栏" else "显示字体信息栏",
                        active = showMetaSidebar,
                        onClick = { showMetaSidebar = !showMetaSidebar },
                        modifier = Modifier.testTag("font_viewer_toggle_meta_btn"),
                    )
                    FluentIconButton(
                        icon = FluentIcon.Info,
                        contentDescription = "文件属性",
                        onClick = { onOpenProperties(currentEntry) },
                    )
                    if (onOpenExternal != null) {
                        FluentIconButton(
                            icon = FluentIcon.OpenInNew,
                            contentDescription = "打开方式",
                            onClick = { onOpenExternal(currentEntry) },
                        )
                    }
                    FluentIconButton(
                        icon = FluentIcon.Dismiss,
                        contentDescription = "关闭",
                        onClick = onDismiss,
                        modifier = Modifier.testTag("font_viewer_close_btn"),
                    )
                }

                FluentHorizontalDivider()

                // 2. Mode tabs & TTC face selector bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerSubChrome)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FontViewerTab.entries.forEach { tab ->
                        FluentButton(
                            label = tab.label,
                            variant = FluentButtonVariant.STANDARD,
                            active = activeTab == tab,
                            onClick = { activeTab = tab },
                            modifier = Modifier.testTag("font_viewer_tab_${tab.key}"),
                        )
                    }

                    // TTC / OTC multi-face switcher
                    val faces = inspectResult?.faces.orEmpty()
                    if (faces.size > 1) {
                        FluentVerticalDivider(modifier = Modifier.height(20.dp))
                        BasicText(
                            text = "合集子字体 (${faces.size}):",
                            style = typography.captionStrong.copy(color = colors.textSecondary),
                        )
                        faces.forEach { face ->
                            val label = if (face.subfamilyName.equals("Regular", ignoreCase = true)) {
                                face.displayTitle
                            } else {
                                "${face.displayTitle} (${face.subfamilyName})"
                            }
                            FluentButton(
                                label = label,
                                variant = FluentButtonVariant.STANDARD,
                                active = activeFaceIndex == face.faceIndex,
                                onClick = { activeFaceIndex = face.faceIndex },
                                modifier = Modifier.testTag("font_viewer_face_${face.faceIndex}"),
                            )
                        }
                    }

                    // Mode-specific inline controls
                    when (activeTab) {
                        FontViewerTab.SPECIMEN -> {
                            FluentVerticalDivider(modifier = Modifier.height(20.dp))
                            FontSpecimenPreset.entries.forEach { preset ->
                                FluentButton(
                                    label = preset.label,
                                    variant = FluentButtonVariant.STANDARD,
                                    active = activePreset == preset,
                                    onClick = {
                                        activePreset = preset
                                        if (preset != FontSpecimenPreset.CUSTOM) {
                                            specimenText = preset.text
                                        }
                                    },
                                    modifier = Modifier.testTag("font_viewer_preset_${preset.key}"),
                                )
                            }
                        }
                        FontViewerTab.GLYPHS -> {
                            FluentVerticalDivider(modifier = Modifier.height(20.dp))
                            GlyphSampleCategory.entries.forEach { cat ->
                                FluentButton(
                                    label = cat.label,
                                    variant = FluentButtonVariant.STANDARD,
                                    active = glyphCategory == cat,
                                    onClick = { glyphCategory = cat },
                                    modifier = Modifier.testTag("font_viewer_glyph_cat_${cat.name.lowercase(Locale.ROOT)}"),
                                )
                            }
                        }
                        FontViewerTab.WATERFALL -> Unit
                    }
                }

                FluentHorizontalDivider()

                // 3. Body: Preview canvas + optional right OpenType metadata sidebar
                val canvasBg = if (invertedCanvas) {
                    if (colors.isDark) Color(0xFFFFFFFF) else Color(0xFF141518)
                } else {
                    colors.layerContent
                }
                val canvasFg = if (invertedCanvas) {
                    if (colors.isDark) Color(0xFF111318) else Color(0xFFF5F7FA)
                } else {
                    colors.textPrimary
                }
                val canvasSubtleFg = canvasFg.copy(alpha = 0.58f)

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(canvasBg),
                    ) {
                        when {
                            isLoading -> {
                                Column(
                                    modifier = Modifier.align(Alignment.Center),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FluentFileBadgeIcon(category = FileIconCategory.FONT, size = 40.dp)
                                    BasicText(
                                        text = "正在解析 OpenType 表并加载字体引擎…",
                                        style = typography.body.copy(color = canvasSubtleFg),
                                    )
                                }
                            }
                            loadOutcome is FontLoadOutcome.Failed -> {
                                val err = (loadOutcome as FontLoadOutcome.Failed).message
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .padding(24.dp)
                                        .widthIn(max = 460.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    FluentGlyph(FluentIcon.Info, colors.dangerFg, size = 36.dp)
                                    BasicText(
                                        text = "无法打开此字体文件",
                                        style = typography.subtitle.copy(color = canvasFg),
                                    )
                                    BasicText(
                                        text = err,
                                        style = typography.caption.copy(
                                            color = colors.dangerFg,
                                            textAlign = TextAlign.Center,
                                        ),
                                        modifier = Modifier.testTag("font_viewer_error_msg"),
                                    )
                                }
                            }
                            activeFontFamily != null && activeFace != null -> {
                                when (activeTab) {
                                    FontViewerTab.WATERFALL -> WaterfallCanvas(
                                        face = activeFace,
                                        fontFamily = activeFontFamily,
                                        sampleText = waterfallInput,
                                        onSampleTextChange = {
                                            userEditedWaterfall = true
                                            waterfallInput = it
                                        },
                                        onResetDefault = {
                                            userEditedWaterfall = false
                                            waterfallInput = FontPreviewPresets.defaultWaterfallLine(activeFace)
                                        },
                                        canvasBg = canvasBg,
                                        canvasFg = canvasFg,
                                        canvasSubtleFg = canvasSubtleFg,
                                    )
                                    FontViewerTab.SPECIMEN -> SpecimenCanvas(
                                        fontFamily = activeFontFamily,
                                        text = specimenText,
                                        onTextChange = {
                                            activePreset = FontSpecimenPreset.CUSTOM
                                            specimenText = it
                                        },
                                        fontSizeSp = specimenSizeSp,
                                        onFontSizeChange = { specimenSizeSp = it.coerceIn(12f, 96f) },
                                        canvasBg = canvasBg,
                                        canvasFg = canvasFg,
                                        canvasSubtleFg = canvasSubtleFg,
                                    )
                                    FontViewerTab.GLYPHS -> GlyphGridCanvas(
                                        face = activeFace,
                                        fontFamily = activeFontFamily,
                                        category = glyphCategory,
                                        selectedCodePoint = selectedCodePoint,
                                        onSelectCodePoint = { selectedCodePoint = it },
                                        canvasBg = canvasBg,
                                        canvasFg = canvasFg,
                                        canvasSubtleFg = canvasSubtleFg,
                                    )
                                }
                            }
                        }
                    }

                    if (showMetaSidebar && isWide && inspectResult != null && activeFace != null) {
                        FluentVerticalDivider()
                        FontMetadataSidebar(
                            result = inspectResult,
                            face = activeFace,
                            modifier = Modifier
                                .width(288.dp)
                                .fillMaxHeight()
                                .testTag("font_viewer_meta_panel"),
                        )
                    }
                }

                // Compact narrow-screen bottom metadata drawer if toggled
                if (showMetaSidebar && !isWide && inspectResult != null && activeFace != null) {
                    FluentHorizontalDivider()
                    FontMetadataSidebar(
                        result = inspectResult,
                        face = activeFace,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .testTag("font_viewer_meta_panel"),
                    )
                }
            }
        }
    }
}

@Composable
private fun WaterfallCanvas(
    face: FontFaceMetadata,
    fontFamily: FontFamily,
    sampleText: String,
    onSampleTextChange: (String) -> Unit,
    onResetDefault: () -> Unit,
    canvasBg: Color,
    canvasFg: Color,
    canvasSubtleFg: Color,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val effectiveLine = sampleText.ifBlank { FontPreviewPresets.defaultWaterfallLine(face) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("font_viewer_waterfall_body")
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Custom live waterfall line editor
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FluentTextBox(
                value = sampleText,
                onValueChange = onSampleTextChange,
                placeholder = "输入任意预览文本，下方全部字号即时联动渲染…",
                trailingClear = true,
                modifier = Modifier.weight(1f),
                inputModifier = Modifier.testTag("font_viewer_waterfall_input"),
            )
            FluentButton(
                label = "默认样句",
                variant = FluentButtonVariant.STANDARD,
                onClick = onResetDefault,
            )
        }

        // Hero header rendered with the actual font
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(FluentTokens.CornerLarge))
                .background(canvasFg.copy(alpha = 0.04f))
                .border(
                    FluentTokens.StrokeWidth,
                    canvasFg.copy(alpha = 0.10f),
                    RoundedCornerShape(FluentTokens.CornerLarge),
                )
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BasicText(
                text = face.displayTitle,
                style = TextStyle(
                    fontFamily = fontFamily,
                    fontSize = 36.sp,
                    lineHeight = 44.sp,
                    color = canvasFg,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                text = "ABCDEFGHIJKLMNOPQRSTUVWXYZ  abcdefghijklmnopqrstuvwxyz  0123456789",
                style = TextStyle(
                    fontFamily = fontFamily,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    color = canvasSubtleFg,
                ),
            )
        }

        // Win11 Waterfall size ladder: 12 / 18 / 24 / 36 / 48 / 60 / 72 pt
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FontPreviewPresets.WATERFALL_SIZES_SP.forEach { sizeSp ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                        .background(canvasBg)
                        .border(
                            FluentTokens.StrokeWidth,
                            canvasFg.copy(alpha = 0.08f),
                            RoundedCornerShape(FluentTokens.CornerMedium),
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BasicText(
                        text = "${sizeSp}pt",
                        style = typography.monoCaption.copy(color = colors.accent),
                        modifier = Modifier.width(38.dp),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        BasicText(
                            text = effectiveLine,
                            style = TextStyle(
                                fontFamily = fontFamily,
                                fontSize = sizeSp.sp,
                                lineHeight = (sizeSp * 1.32f).sp,
                                color = canvasFg,
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpecimenCanvas(
    fontFamily: FontFamily,
    text: String,
    onTextChange: (String) -> Unit,
    fontSizeSp: Float,
    onFontSizeChange: (Float) -> Unit,
    canvasBg: Color,
    canvasFg: Color,
    canvasSubtleFg: Color,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("font_viewer_specimen_body")
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Fluent 2 font size slider bar (12-96 sp)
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
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText(
                text = "字号",
                style = typography.captionStrong.copy(color = colors.textSecondary),
            )
            FluentButton(
                label = "A-",
                variant = FluentButtonVariant.STANDARD,
                onClick = { onFontSizeChange(fontSizeSp - 4f) },
                modifier = Modifier.testTag("font_viewer_size_minus"),
            )
            FluentFontSizeSlider(
                valueSp = fontSizeSp,
                minSp = 12f,
                maxSp = 96f,
                onValueChange = onFontSizeChange,
                modifier = Modifier
                    .weight(1f)
                    .height(28.dp)
                    .testTag("font_viewer_size_slider"),
            )
            FluentButton(
                label = "A+",
                variant = FluentButtonVariant.STANDARD,
                onClick = { onFontSizeChange(fontSizeSp + 4f) },
                modifier = Modifier.testTag("font_viewer_size_plus"),
            )
            BasicText(
                text = "${fontSizeSp.roundToInt()} sp",
                style = typography.monoCaption.copy(color = colors.accent),
                modifier = Modifier
                    .width(46.dp)
                    .testTag("font_viewer_size_label"),
            )
        }

        // Editable live specimen text surface rendered directly in the loaded FontFamily!
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(FluentTokens.CornerLarge))
                .background(canvasBg)
                .border(
                    FluentTokens.StrokeWidth,
                    canvasFg.copy(alpha = 0.14f),
                    RoundedCornerShape(FluentTokens.CornerLarge),
                )
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
        ) {
            BasicTextField(
                value = text,
                onValueChange = onTextChange,
                textStyle = TextStyle(
                    fontFamily = fontFamily,
                    fontSize = fontSizeSp.sp,
                    lineHeight = (fontSizeSp * 1.45f).sp,
                    color = canvasFg,
                ),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp)
                    .testTag("font_viewer_specimen_editor"),
                decorationBox = { inner ->
                    if (text.isEmpty()) {
                        BasicText(
                            text = "在此直接输入或粘贴文字，实时体验当前字体排版效果…",
                            style = typography.body.copy(color = canvasSubtleFg),
                        )
                    }
                    inner()
                },
            )
        }
    }
}

@Composable
private fun FluentFontSizeSlider(
    valueSp: Float,
    minSp: Float,
    maxSp: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val fraction = ((valueSp - minSp) / (maxSp - minSp)).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .pointerInput(minSp, maxSp) {
                detectTapGestures { pos ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val next = minSp + (pos.x / w).coerceIn(0f, 1f) * (maxSp - minSp)
                    onValueChange(next)
                }
            }
            .pointerInput(minSp, maxSp) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val next = minSp + (change.position.x / w).coerceIn(0f, 1f) * (maxSp - minSp)
                    onValueChange(next)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val trackH = 4.dp.toPx()
            val y = size.height / 2f
            val pad = 8.dp.toPx()
            val usableW = (size.width - pad * 2f).coerceAtLeast(1f)
            val thumbX = pad + usableW * fraction

            drawRoundRect(
                color = colors.strokeControl,
                topLeft = Offset(pad, y - trackH / 2f),
                size = Size(usableW, trackH),
                cornerRadius = CornerRadius(trackH / 2f),
            )
            drawRoundRect(
                color = colors.accent,
                topLeft = Offset(pad, y - trackH / 2f),
                size = Size((thumbX - pad).coerceAtLeast(0f), trackH),
                cornerRadius = CornerRadius(trackH / 2f),
            )
            drawCircle(
                color = colors.layerElevated,
                radius = 8.dp.toPx(),
                center = Offset(thumbX, y),
            )
            drawCircle(
                color = colors.accent,
                radius = 5.5.dp.toPx(),
                center = Offset(thumbX, y),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GlyphGridCanvas(
    face: FontFaceMetadata,
    fontFamily: FontFamily,
    category: GlyphSampleCategory,
    selectedCodePoint: Int?,
    onSelectCodePoint: (Int?) -> Unit,
    canvasBg: Color,
    canvasFg: Color,
    canvasSubtleFg: Color,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val glyphs = remember(face.sampleCodePoints, category) {
        FontPreviewPresets.filterSampleGlyphs(face.sampleCodePoints, category)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("font_viewer_glyphs_body")
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Enlarged selected glyph inspection card
        if (selectedCodePoint != null) {
            val ch = String(Character.toChars(selectedCodePoint))
            val hexCode = String.format(Locale.ROOT, "U+%04X", selectedCodePoint)
            val utf8Hex = ch.toByteArray(StandardCharsets.UTF_8)
                .joinToString(" ") { b -> String.format(Locale.ROOT, "%02X", b.toInt() and 0xFF) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FluentTokens.CornerLarge))
                    .background(canvasFg.copy(alpha = 0.05f))
                    .border(
                        FluentTokens.StrokeWidth,
                        colors.accent.copy(alpha = 0.45f),
                        RoundedCornerShape(FluentTokens.CornerLarge),
                    )
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                        .background(canvasBg)
                        .border(
                            FluentTokens.StrokeWidth,
                            canvasFg.copy(alpha = 0.12f),
                            RoundedCornerShape(FluentTokens.CornerMedium),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = ch,
                        style = TextStyle(
                            fontFamily = fontFamily,
                            fontSize = 52.sp,
                            color = canvasFg,
                        ),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    BasicText(
                        text = "字形详查 · $hexCode",
                        style = typography.subtitle.copy(color = canvasFg),
                    )
                    BasicText(
                        text = "十进制码点: $selectedCodePoint · UTF-8: $utf8Hex",
                        style = typography.monoCaption.copy(color = canvasSubtleFg),
                    )
                    BasicText(
                        text = "所属字体: ${face.fullName}",
                        style = typography.caption.copy(color = canvasSubtleFg),
                    )
                }
                FluentIconButton(
                    icon = FluentIcon.Dismiss,
                    contentDescription = "收起字形详查",
                    onClick = { onSelectCodePoint(null) },
                )
            }
        }

        BasicText(
            text = "从字体 cmap 表中提取了 ${glyphs.size} 个真实收录样本字符（点击任意字形放大查看 Unicode 码点）",
            style = typography.caption.copy(color = canvasSubtleFg),
        )

        if (glyphs.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 36.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    text = "该分类下未检测到已映射字符，可切换至「全部」查看该字体包含的所有样本字形。",
                    style = typography.body.copy(color = canvasSubtleFg),
                )
            }
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                glyphs.forEach { cp ->
                    val ch = String(Character.toChars(cp))
                    val hex = String.format(Locale.ROOT, "%04X", cp)
                    val isSelected = selectedCodePoint == cp
                    val tileShape = RoundedCornerShape(FluentTokens.CornerMedium)
                    Column(
                        modifier = Modifier
                            .size(width = 62.dp, height = 66.dp)
                            .clip(tileShape)
                            .background(
                                if (isSelected) colors.accent.copy(alpha = 0.16f) else canvasFg.copy(alpha = 0.04f),
                            )
                            .border(
                                FluentTokens.StrokeWidth,
                                if (isSelected) colors.accent else canvasFg.copy(alpha = 0.10f),
                                tileShape,
                            )
                            .clickable { onSelectCodePoint(if (isSelected) null else cp) }
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            BasicText(
                                text = ch,
                                style = TextStyle(
                                    fontFamily = fontFamily,
                                    fontSize = 24.sp,
                                    color = canvasFg,
                                ),
                                maxLines = 1,
                            )
                        }
                        BasicText(
                            text = hex,
                            style = typography.micro.copy(color = canvasSubtleFg),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FontMetadataSidebar(
    result: FontInspectResult,
    face: FontFaceMetadata,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    Column(
        modifier = modifier
            .background(colors.layerChrome)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BasicText(
            text = "OpenType 元数据",
            style = typography.bodyStrong.copy(color = colors.textPrimary),
        )

        MetaKvCard(
            rows = buildList {
                add("字体家族" to face.familyName)
                face.englishFamilyName?.let { add("英文名" to it) }
                add("样式 / 字重" to "${face.subfamilyName} (${face.weightLabel})")
                add("完整名称" to face.fullName)
                face.postScriptName?.let { add("PostScript" to it) }
                face.versionString?.let { add("版本" to it) }
            },
        )

        MetaKvCard(
            rows = buildList {
                add("容器格式" to result.containerFormat.label)
                add("轮廓类型" to face.outlineType)
                face.glyphCount?.let { add("总字形数" to "$it") }
                face.unitsPerEm?.let { add("Units / Em" to "$it") }
                add("等宽字体" to if (face.isMonospace) "是 (Monospace)" else "否 (比例字体)")
                if (face.isItalic) add("倾斜样式" to "斜体 / Italic")
                add("文件大小" to PathFormat.formatBytes(result.fileSizeBytes))
                if (result.isCollection) {
                    add("合集索引" to "#${face.faceIndex + 1} / 共 ${result.faces.size} 款")
                }
                if (result.isWoffTranscoded) {
                    add("渲染管线" to "已通过内置转码器还原为 OpenType 渲染")
                }
            },
        )

        if (face.supportedScripts.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BasicText(
                    text = "字符集 / 语言覆盖",
                    style = typography.captionStrong.copy(color = colors.textSecondary),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    face.supportedScripts.forEach { script ->
                        FluentBadge(
                            text = script.label,
                            background = colors.subtleSelected,
                            foreground = colors.accent,
                        )
                    }
                }
            }
        }

        if (face.tableTags.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BasicText(
                    text = "OpenType 表 (${face.tableTags.size})",
                    style = typography.captionStrong.copy(color = colors.textSecondary),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    face.tableTags.forEach { tag ->
                        FluentBadge(
                            text = tag.trim(),
                            background = colors.layerCard,
                            foreground = colors.textSecondary,
                        )
                    }
                }
            }
        }

        val legalRows = buildList {
            face.designer?.let { add("设计师" to it) }
            face.manufacturer?.let { add("厂商" to it) }
            face.copyright?.let { add("版权" to it) }
            face.license?.let { add("许可证" to it) }
        }
        if (legalRows.isNotEmpty()) {
            MetaKvCard(rows = legalRows)
        }
    }
}

@Composable
private fun MetaKvCard(
    rows: List<Pair<String, String>>,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerMedium)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.layerCard)
            .border(FluentTokens.StrokeWidth, colors.strokeDefault, shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        rows.forEach { (k, v) ->
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                BasicText(
                    text = k,
                    style = typography.micro.copy(color = colors.textSecondary),
                )
                BasicText(
                    text = v,
                    style = typography.caption.copy(color = colors.textPrimary),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
