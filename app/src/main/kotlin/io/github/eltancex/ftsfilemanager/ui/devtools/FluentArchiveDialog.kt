package io.github.eltancex.ftsfilemanager.ui.devtools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.archive.ArchiveEngine
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.archive.ArchiveListing
import io.github.eltancex.ftsfilemanager.archive.ArchiveProgress
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentCheckbox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun FluentArchiveBrowserDialog(
    entry: FsEntry,
    backend: AccessBackend,
    isReadOnlyMount: Boolean,
    resolveOps: (AccessBackend) -> PosixOpsAdapter,
    onDismiss: () -> Unit,
    onExtracted: (targetDir: String, count: Int) -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val scope = rememberCoroutineScope()
    val engine = remember { ArchiveEngine() }

    var listing by remember(entry.path) { mutableStateOf<ArchiveListing?>(null) }
    var loadError by remember(entry.path) { mutableStateOf<String?>(null) }
    var isLoading by remember(entry.path) { mutableStateOf(true) }
    var virtualDir by remember(entry.path) { mutableStateOf("") }
    var selectedPaths by remember(entry.path) { mutableStateOf<Set<String>>(emptySet()) }

    val defaultExtractDir = remember(entry.path) {
        val parent = PathFormat.parentPath(entry.path)
        val stem = entry.name
            .removeSuffix(".tar.gz")
            .removeSuffix(".tgz")
            .substringBeforeLast('.')
            .ifBlank { "${entry.name}_extracted" }
        PathFormat.childPath(parent, stem)
    }
    var targetDir by remember(entry.path) { mutableStateOf(defaultExtractDir) }

    var isExtracting by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ArchiveProgress?>(null) }
    var extractError by remember { mutableStateOf<String?>(null) }
    val cancelFlag = remember { AtomicBoolean(false) }

    LaunchedEffect(entry.path, backend) {
        isLoading = true
        loadError = null
        val result = withContext(Dispatchers.IO) {
            runCatching { engine.listEntries(entry.path, resolveOps(backend)) }
        }
        result.onSuccess { listing = it }.onFailure { loadError = it.message ?: "无法解析归档文件" }
        isLoading = false
    }

    DisposableEffect(Unit) {
        onDispose { cancelFlag.set(true) }
    }

    fun startExtract(onlySelected: Boolean) {
        if (isExtracting) return
        cancelFlag.set(false)
        isExtracting = true
        extractError = null
        progress = null
        val filterSet = if (onlySelected) selectedPaths else null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    engine.extractArchive(
                        archivePath = entry.path,
                        targetDirPath = targetDir.trim(),
                        selectedPrefixes = filterSet,
                        ops = resolveOps(backend),
                        cancelled = cancelFlag,
                        onProgress = { p -> progress = p },
                    )
                }
            }
            isExtracting = false
            res.onSuccess { op ->
                if (op.cancelled) {
                    extractError = "解压已取消（已写出 ${op.entryCount} 项）"
                } else {
                    onExtracted(op.outputPath, op.entryCount)
                }
            }.onFailure { err ->
                extractError = err.message ?: "解压失败"
            }
        }
    }

    val nodes = remember(listing, virtualDir) {
        listing?.let { engine.listVirtualDirectory(it.entries, virtualDir) }.orEmpty()
    }

    FluentDialog(
        title = "压缩归档浏览与解压 · ${entry.name}",
        onDismissRequest = {
            cancelFlag.set(true)
            onDismiss()
        },
        warningBanner = if (isReadOnlyMount) "当前目录为只读挂载 (ro)，请将解压目标修改到可写目录（如 /storage/emulated/0/Download）。" else null,
        confirmLabel = if (isExtracting) "取消解压" else "解压全部",
        confirmVariant = if (isExtracting) FluentButtonVariant.DANGER else FluentButtonVariant.ACCENT,
        confirmEnabled = listing != null && targetDir.isNotBlank(),
        onConfirm = {
            if (isExtracting) cancelFlag.set(true) else startExtract(onlySelected = false)
        },
        dismissLabel = "关闭",
        minWidth = 540.dp,
        maxWidth = 780.dp,
    ) {
        // Summary + virtual breadcrumb
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listing?.let { l ->
                FluentBadge(
                    text = l.format.label,
                    background = colors.accentSubtle,
                    foreground = colors.accent,
                )
                BasicText(
                    text = "${l.entries.size} 项 · 解压后 ${PathFormat.formatBytes(l.totalUncompressedBytes)}",
                    style = typography.caption.copy(color = colors.textSecondary),
                    modifier = Modifier.weight(1f),
                )
            }
            if (selectedPaths.isNotEmpty() && !isExtracting) {
                FluentButton(
                    label = "仅解压选中 (${selectedPaths.size})",
                    variant = FluentButtonVariant.STANDARD,
                    onClick = { startExtract(onlySelected = true) },
                )
            }
        }

        // Virtual path bar inside archive
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FluentButton(
                label = "上一级",
                leadingIcon = FluentIcon.ArrowUp,
                enabled = virtualDir.isNotEmpty(),
                onClick = {
                    virtualDir = virtualDir.substringBeforeLast('/', "")
                },
            )
            BasicText(
                text = if (virtualDir.isEmpty()) "归档根目录 /" else "/$virtualDir",
                style = typography.monoCaption.copy(color = colors.textPrimary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        // Virtual entry table
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                .background(colors.layerContent)
                .border(FluentTokens.StrokeWidth, colors.strokeDefault, RoundedCornerShape(FluentTokens.CornerMedium)),
        ) {
            when {
                isLoading -> BasicText(
                    text = "正在读取归档目录结构...",
                    style = typography.caption.copy(color = colors.textSecondary),
                    modifier = Modifier.align(Alignment.Center),
                )
                loadError != null -> BasicText(
                    text = loadError ?: "读取失败",
                    style = typography.caption.copy(color = colors.dangerFg),
                    modifier = Modifier.align(Alignment.Center),
                )
                nodes.isEmpty() -> BasicText(
                    text = "该归档目录为空",
                    style = typography.caption.copy(color = colors.textSecondary),
                    modifier = Modifier.align(Alignment.Center),
                )
                else -> {
                    LazyColumn(modifier = Modifier.fillMaxWidth().testTag("archive_entry_list")) {
                        items(nodes, key = { it.virtualPath }) { node ->
                            val checked = node.virtualPath in selectedPaths
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (node.isDirectory) {
                                            virtualDir = node.virtualPath
                                        } else {
                                            selectedPaths = if (checked) selectedPaths - node.virtualPath else selectedPaths + node.virtualPath
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FluentCheckbox(
                                    checked = checked,
                                    onToggle = {
                                        selectedPaths = if (checked) selectedPaths - node.virtualPath else selectedPaths + node.virtualPath
                                    },
                                    contentDescription = "选择 ${node.name}",
                                )
                                FluentFileBadgeIcon(
                                    category = if (node.isDirectory) FileIconCategory.FOLDER else FileIconCategory.DOCUMENT,
                                    size = 18.dp,
                                )
                                BasicText(
                                    text = node.name,
                                    style = typography.body.copy(color = colors.textPrimary),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                BasicText(
                                    text = if (node.isDirectory) "${node.childCount} 项" else PathFormat.formatBytes(node.sizeBytes),
                                    style = typography.monoCaption.copy(color = colors.textSecondary),
                                )
                            }
                            FluentHorizontalDivider()
                        }
                    }
                }
            }
        }

        // Extraction destination path
        BasicText("解压目标目录", style = typography.captionStrong.copy(color = colors.textPrimary))
        FluentTextBox(
            value = targetDir,
            onValueChange = { targetDir = it },
            placeholder = "/storage/emulated/0/Download/extracted",
            monospace = true,
            modifier = Modifier.fillMaxWidth(),
            inputModifier = Modifier.testTag("archive_extract_target"),
        )

        progress?.let { p ->
            BasicText(
                text = "正在解压 (${p.processedEntries} 项 · ${PathFormat.formatBytes(p.processedBytes)}): ${p.currentEntry}",
                style = typography.monoCaption.copy(color = colors.accent),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        extractError?.let { err ->
            BasicText(text = err, style = typography.caption.copy(color = colors.dangerFg))
        }
    }
}

@Composable
fun FluentCreateArchiveDialog(
    targets: List<FsEntry>,
    parentDir: String,
    backend: AccessBackend,
    resolveOps: (AccessBackend) -> PosixOpsAdapter = { DefaultPosixOpsAdapter() },
    onDismiss: () -> Unit,
    onCreated: (outputPath: String, entryCount: Int) -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val scope = rememberCoroutineScope()
    val engine = remember { ArchiveEngine() }

    val defaultBase = remember(targets) {
        if (targets.size == 1) targets.first().name.substringBeforeLast('.').ifBlank { targets.first().name }
        else "archive_${targets.size}_items"
    }
    var baseName by remember { mutableStateOf(defaultBase) }
    var format by remember { mutableStateOf(ArchiveFormat.ZIP) }
    var isPacking by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ArchiveProgress?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val cancelFlag = remember { AtomicBoolean(false) }

    val outputFileName = remember(baseName, format) {
        val clean = baseName.trim().ifBlank { "archive" }
        if (clean.endsWith(format.defaultExtension, ignoreCase = true)) clean else "$clean${format.defaultExtension}"
    }
    val outputPath = remember(parentDir, outputFileName) {
        PathFormat.childPath(parentDir, outputFileName)
    }

    DisposableEffect(Unit) {
        onDispose { cancelFlag.set(true) }
    }

    FluentDialog(
        title = "打包压缩 (${targets.size} 项)",
        onDismissRequest = {
            cancelFlag.set(true)
            onDismiss()
        },
        confirmLabel = if (isPacking) "取消打包" else "开始压缩",
        confirmVariant = if (isPacking) FluentButtonVariant.DANGER else FluentButtonVariant.ACCENT,
        confirmEnabled = baseName.isNotBlank() && targets.isNotEmpty(),
        onConfirm = {
            if (isPacking) {
                cancelFlag.set(true)
            } else {
                cancelFlag.set(false)
                isPacking = true
                errorMsg = null
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            engine.createArchive(
                                sourcePaths = targets.map { it.path },
                                outputArchivePath = outputPath,
                                format = format,
                                ops = resolveOps(backend),
                                cancelled = cancelFlag,
                                onProgress = { p -> progress = p },
                            )
                        }
                    }
                    isPacking = false
                    res.onSuccess { op ->
                        if (op.cancelled) {
                            errorMsg = "已取消压缩打包"
                        } else {
                            onCreated(op.outputPath, op.entryCount)
                        }
                    }.onFailure { err ->
                        errorMsg = err.message ?: "打包失败"
                    }
                }
            }
        },
        minWidth = 440.dp,
        maxWidth = 560.dp,
    ) {
        BasicText("归档格式", style = typography.captionStrong.copy(color = colors.textPrimary))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(ArchiveFormat.ZIP, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR).forEach { fmt ->
                FluentButton(
                    label = fmt.defaultExtension.uppercase(),
                    active = format == fmt,
                    onClick = { if (!isPacking) format = fmt },
                )
            }
        }
        BasicText("归档文件名", style = typography.captionStrong.copy(color = colors.textPrimary))
        FluentTextBox(
            value = baseName,
            onValueChange = { baseName = it },
            placeholder = "输入归档名",
            monospace = true,
            modifier = Modifier.fillMaxWidth(),
            inputModifier = Modifier.testTag("pack_archive_name"),
        )
        BasicText(
            text = "输出路径: $outputPath",
            style = typography.monoCaption.copy(color = colors.textSecondary),
        )
        progress?.let { p ->
            BasicText(
                text = "已打包 ${p.processedEntries}/${p.totalEntries} 项 (${PathFormat.formatBytes(p.processedBytes)})",
                style = typography.monoCaption.copy(color = colors.accent),
            )
        }
        errorMsg?.let { err ->
            BasicText(text = err, style = typography.caption.copy(color = colors.dangerFg))
        }
    }
}
