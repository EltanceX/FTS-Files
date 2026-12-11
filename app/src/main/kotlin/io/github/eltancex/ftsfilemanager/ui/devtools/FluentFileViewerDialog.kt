package io.github.eltancex.ftsfilemanager.ui.devtools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.devtools.ApkDeepInfo
import io.github.eltancex.ftsfilemanager.devtools.ApkInspector
import io.github.eltancex.ftsfilemanager.devtools.FileWindowSlice
import io.github.eltancex.ftsfilemanager.devtools.PagedFileReader
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import java.util.Locale

enum class ViewerTabMode(val label: String) {
    TEXT("文本 / 日志"),
    JSON("JSON 格式化"),
    HEX("Hex 十六进制"),
    APK("APK 解析"),
}

@Composable
fun FluentFileViewerDialog(
    entry: FsEntry,
    backend: AccessBackend,
    resolveOps: (AccessBackend) -> PosixOpsAdapter,
    onCopyText: (label: String, text: String) -> Unit,
    onSwitchToHexEditor: ((currentOffsetBytes: Long) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val context = LocalContext.current

    val ext = remember(entry.name) { entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT) }
    val isApk = ext == "apk"
    val initialMode = remember(entry.path) {
        when {
            isApk && backend == AccessBackend.ORDINARY -> ViewerTabMode.APK
            ext == "json" -> ViewerTabMode.JSON
            ext in setOf("so", "dex", "bin", "img", "elf", "o", "a", "zip", "gz", "tar", "apk", "png", "jpg", "webp") -> ViewerTabMode.HEX
            else -> ViewerTabMode.TEXT
        }
    }

    var mode by remember(entry.path) { mutableStateOf(initialMode) }
    var wordWrap by remember(entry.path) { mutableStateOf(true) }
    var offsetBytes by remember(entry.path, mode) { mutableLongStateOf(0L) }
    var jumpInput by remember(entry.path, mode) { mutableStateOf("0x0") }
    var slice by remember(entry.path, mode) { mutableStateOf<FileWindowSlice?>(null) }
    var apkInfo by remember(entry.path) { mutableStateOf<ApkDeepInfo?>(null) }
    var loadError by remember(entry.path, mode) { mutableStateOf<String?>(null) }
    var isLoading by remember(entry.path, mode) { mutableStateOf(false) }

    val pageSize = when (mode) {
        ViewerTabMode.HEX -> PagedFileReader.DEFAULT_HEX_PAGE_BYTES
        ViewerTabMode.TEXT, ViewerTabMode.JSON -> PagedFileReader.DEFAULT_TEXT_PAGE_BYTES
        ViewerTabMode.APK -> 0
    }

    LaunchedEffect(entry.path, backend, mode, offsetBytes) {
        loadError = null
        isLoading = true
        if (mode == ViewerTabMode.APK) {
            val info = withContext(Dispatchers.IO) {
                runCatching { ApkInspector.inspect(context, entry.path) }.getOrNull()
            }
            apkInfo = info
            if (info == null) loadError = "无法解析 APK 包信息（Root 受限路径可先复制到可读目录后解析）"
        } else {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    PagedFileReader.readWindow(
                        path = entry.path,
                        offsetBytes = offsetBytes,
                        windowSizeBytes = pageSize,
                        ops = resolveOps(backend),
                    )
                }
            }
            res.onSuccess {
                slice = it
                jumpInput = "0x${it.offsetBytes.toString(16)}"
            }.onFailure { err ->
                loadError = err.message ?: "读取文件窗口失败"
            }
        }
        isLoading = false
    }

    val renderedBody = remember(slice, mode) {
        val s = slice ?: return@remember ""
        when (mode) {
            ViewerTabMode.TEXT -> PagedFileReader.decodeTextWithLineNumbers(s.bytes).first
            ViewerTabMode.HEX -> PagedFileReader.formatHexDump(s.bytes, s.offsetBytes)
            ViewerTabMode.JSON -> {
                val raw = String(s.bytes, StandardCharsets.UTF_8)
                val formatted = PagedFileReader.prettyPrintJson(raw)
                if (formatted.valid) formatted.formatted
                else "// JSON 校验提示: ${formatted.errorDetail ?: "非标准 JSON"}\n\n$raw"
            }
            ViewerTabMode.APK -> ""
        }
    }

    FluentDialog(
        title = "内置开发者查看器 · ${entry.name}",
        onDismissRequest = onDismiss,
        confirmLabel = "关闭",
        confirmVariant = FluentButtonVariant.STANDARD,
        dismissLabel = null,
        onConfirm = onDismiss,
        minWidth = 580.dp,
        maxWidth = 880.dp,
    ) {
        // Mode switcher tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val modes = buildList {
                add(ViewerTabMode.TEXT)
                add(ViewerTabMode.JSON)
                add(ViewerTabMode.HEX)
                if (isApk) add(ViewerTabMode.APK)
            }
            modes.forEach { m ->
                FluentButton(
                    label = m.label,
                    active = mode == m,
                    onClick = {
                        mode = m
                        offsetBytes = 0L
                    },
                    modifier = Modifier.testTag("viewer_tab_${m.name.lowercase()}"),
                )
            }
            if (mode == ViewerTabMode.TEXT || mode == ViewerTabMode.JSON) {
                FluentButton(
                    label = "自动换行",
                    active = wordWrap,
                    onClick = { wordWrap = !wordWrap },
                    modifier = Modifier.testTag("viewer_word_wrap"),
                )
            }
            if (mode == ViewerTabMode.HEX && onSwitchToHexEditor != null) {
                FluentButton(
                    label = "切换到 Hex 编辑器",
                    leadingIcon = FluentIcon.Edit,
                    variant = FluentButtonVariant.ACCENT,
                    onClick = { onSwitchToHexEditor(slice?.offsetBytes ?: offsetBytes) },
                    modifier = Modifier.testTag("viewer_switch_to_hex_editor"),
                )
            }
            if (mode != ViewerTabMode.APK && renderedBody.isNotEmpty()) {
                FluentButton(
                    label = "复制本页",
                    leadingIcon = FluentIcon.Copy,
                    onClick = { onCopyText(entry.name, renderedBody) },
                )
            }
        }

        // Paging + Offset Jump bar for non-APK views
        if (mode != ViewerTabMode.APK) {
            val s = slice
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FluentButton(
                    label = "上一页",
                    enabled = s?.hasPrev == true,
                    onClick = { offsetBytes = (offsetBytes - pageSize).coerceAtLeast(0L) },
                )
                FluentButton(
                    label = "下一页",
                    enabled = s?.hasNext == true,
                    onClick = { offsetBytes += pageSize },
                )
                FluentTextBox(
                    value = jumpInput,
                    onValueChange = { jumpInput = it },
                    placeholder = "0x1000 / 64k",
                    monospace = true,
                    modifier = Modifier.width(148.dp),
                    inputModifier = Modifier.testTag("viewer_offset_input"),
                )
                FluentButton(
                    label = "跳转偏移",
                    onClick = {
                        val parsed = PagedFileReader.parseOffsetInput(jumpInput)
                        if (parsed != null) offsetBytes = parsed
                    },
                )
                if (s != null) {
                    BasicText(
                        text = "${PathFormat.formatBytes(s.offsetBytes)} – ${PathFormat.formatBytes(s.endOffsetBytes)} / ${PathFormat.formatBytes(s.totalBytes)}",
                        style = typography.monoCaption.copy(color = colors.textSecondary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Viewport container
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(360.dp)
                .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                .background(colors.layerContent)
                .border(FluentTokens.StrokeWidth, colors.strokeDefault, RoundedCornerShape(FluentTokens.CornerMedium))
                .padding(12.dp),
        ) {
            when {
                isLoading -> BasicText(
                    text = "正在加载窗口数据...",
                    style = typography.caption.copy(color = colors.textSecondary),
                    modifier = Modifier.align(Alignment.Center),
                )
                loadError != null -> BasicText(
                    text = loadError ?: "读取失败",
                    style = typography.caption.copy(color = colors.dangerFg),
                    modifier = Modifier.align(Alignment.Center),
                )
                mode == ViewerTabMode.APK && apkInfo != null -> {
                    val info = apkInfo!!
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            BasicText(info.appLabel, style = typography.subtitle.copy(color = colors.textPrimary))
                            FluentBadge(
                                text = "v${info.versionName} (${info.versionCode})",
                                background = colors.accentSubtle,
                                foreground = colors.accent,
                            )
                        }
                        BasicText("Package: ${info.packageName}", style = typography.monoCaption.copy(color = colors.textPrimary))
                        BasicText(
                            "SDK: minSdk=${info.minSdk}  targetSdk=${info.targetSdk}  DEX=${info.dexCount}",
                            style = typography.monoCaption.copy(color = colors.textSecondary),
                        )
                        BasicText(
                            "Native ABI: ${if (info.nativeAbis.isEmpty()) "纯字节码 (无 .so)" else info.nativeAbis.joinToString(", ")}",
                            style = typography.monoCaption.copy(color = colors.textSecondary),
                        )
                        info.signingSha256?.let { sig ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                BasicText(
                                    text = "签名 SHA-256: $sig",
                                    style = typography.monoCaption.copy(color = colors.textPrimary),
                                    modifier = Modifier.weight(1f),
                                )
                                FluentButton(
                                    label = "复制签名",
                                    onClick = { onCopyText("APK SHA-256", sig) },
                                )
                            }
                        }
                        FluentHorizontalDivider()
                        BasicText(
                            text = "声明权限 (${info.permissions.size} 项)",
                            style = typography.captionStrong.copy(color = colors.textPrimary),
                        )
                        if (info.permissions.isEmpty()) {
                            BasicText("无额外声明权限", style = typography.caption.copy(color = colors.textSecondary))
                        } else {
                            info.permissions.forEach { perm ->
                                BasicText(
                                    text = "• $perm",
                                    style = typography.monoCaption.copy(color = colors.textSecondary),
                                )
                            }
                        }
                    }
                }
                else -> {
                    val useSoftWrap = wordWrap && (mode == ViewerTabMode.TEXT || mode == ViewerTabMode.JSON)
                    val viewportModifier = if (useSoftWrap) {
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                    }
                    Box(modifier = viewportModifier) {
                        BasicText(
                            text = renderedBody,
                            style = typography.monoCaption.copy(color = colors.textPrimary),
                            softWrap = useSoftWrap,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("viewer_body_text"),
                        )
                    }
                }
            }
        }
    }
}
