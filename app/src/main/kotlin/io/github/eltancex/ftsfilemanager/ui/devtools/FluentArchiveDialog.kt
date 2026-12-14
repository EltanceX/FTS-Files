package io.github.eltancex.ftsfilemanager.ui.devtools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.archive.ArchiveCompressionLevel
import io.github.eltancex.ftsfilemanager.archive.ArchiveCreateOptions
import io.github.eltancex.ftsfilemanager.archive.ArchiveEngine
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.archive.ArchiveListing
import io.github.eltancex.ftsfilemanager.archive.ArchivePasswordRequiredException
import io.github.eltancex.ftsfilemanager.archive.ArchiveProgress
import io.github.eltancex.ftsfilemanager.archive.ZipEncryptionType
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
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentSwitch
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

    var password by remember(entry.path) { mutableStateOf("") }
    var showPassword by remember(entry.path) { mutableStateOf(false) }
    var passwordPromptRequired by remember(entry.path) { mutableStateOf(false) }
    var listReloadToken by remember(entry.path) { mutableStateOf(0) }

    val defaultExtractDir = remember(entry.path) {
        val parent = PathFormat.parentPath(entry.path)
        val stem = ArchiveFormat.stripArchiveExtension(entry.name)
        PathFormat.childPath(parent, stem)
    }
    var targetDir by remember(entry.path) { mutableStateOf(defaultExtractDir) }

    var isExtracting by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ArchiveProgress?>(null) }
    var extractError by remember { mutableStateOf<String?>(null) }
    val cancelFlag = remember { AtomicBoolean(false) }

    LaunchedEffect(entry.path, backend, listReloadToken) {
        isLoading = true
        loadError = null
        val pwd = password.ifEmpty { null }
        val result = withContext(Dispatchers.IO) {
            runCatching { engine.listEntries(entry.path, resolveOps(backend), password = pwd) }
        }
        result.onSuccess { listed ->
            listing = listed
            if (listed.isEncrypted) {
                passwordPromptRequired = true
            }
        }.onFailure { err ->
            if (err is ArchivePasswordRequiredException) {
                passwordPromptRequired = true
                loadError = err.message ?: "该压缩包已加密，请输入密码解锁"
            } else {
                loadError = err.message ?: "无法解析归档文件"
            }
        }
        isLoading = false
    }

    DisposableEffect(Unit) {
        onDispose { cancelFlag.set(true) }
    }

    fun startExtract(onlySelected: Boolean) {
        if (isExtracting) return
        if (passwordPromptRequired && password.isEmpty()) {
            extractError = "该压缩包已加密，请先输入解压密码"
            return
        }
        cancelFlag.set(false)
        isExtracting = true
        extractError = null
        progress = null
        val filterSet = if (onlySelected) selectedPaths else null
        val pwd = password.ifEmpty { null }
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
                        password = pwd,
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
                if (err is ArchivePasswordRequiredException) {
                    passwordPromptRequired = true
                }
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
        maxWidth = 800.dp,
    ) {
        // Summary + status badges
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
                if (l.isEncrypted) {
                    FluentBadge(
                        text = "已加密",
                        background = colors.shizukuBadgeBg,
                        foreground = colors.shizukuBadgeFg,
                    )
                }
                if (l.isSplitArchive) {
                    FluentBadge(
                        text = "分卷 (${l.splitVolumeCount})",
                        background = colors.rootBadgeBg,
                        foreground = colors.rootBadgeFg,
                    )
                }
                BasicText(
                    text = "${l.entries.size} 项 · 解压后 ${PathFormat.formatBytes(l.totalUncompressedBytes)}",
                    style = typography.caption.copy(color = colors.textSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
                .height(240.dp)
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
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 16.dp),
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
                                if (node.isEncrypted) {
                                    FluentBadge(
                                        text = "加密",
                                        background = colors.shizukuBadgeBg,
                                        foreground = colors.shizukuBadgeFg,
                                    )
                                }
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

        // Password box for encrypted ZIP / 7Z archives
        if (passwordPromptRequired || listing?.isEncrypted == true) {
            BasicText("解压密码", style = typography.captionStrong.copy(color = colors.textPrimary))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FluentTextBox(
                    value = password,
                    onValueChange = {
                        password = it
                        extractError = null
                    },
                    placeholder = "输入压缩包密码",
                    monospace = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.weight(1f),
                    inputModifier = Modifier.testTag("archive_extract_password"),
                )
                FluentButton(
                    label = if (showPassword) "隐藏" else "显示",
                    variant = FluentButtonVariant.STANDARD,
                    onClick = { showPassword = !showPassword },
                )
                if (listing == null) {
                    FluentButton(
                        label = "解锁目录",
                        variant = FluentButtonVariant.ACCENT,
                        enabled = password.isNotEmpty() && !isLoading,
                        onClick = { listReloadToken++ },
                        modifier = Modifier.testTag("archive_unlock_btn"),
                    )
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
            BasicText(
                text = err,
                style = typography.caption.copy(color = colors.dangerFg),
                modifier = Modifier.testTag("archive_extract_error"),
            )
        }
    }
}

private enum class SplitUnit(val label: String, val multiplierBytes: Long) {
    MIB("MiB", 1024L * 1024L),
    KIB("KiB", 1024L),
}

@OptIn(ExperimentalLayoutApi::class)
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
    var compressionLevel by remember { mutableStateOf(ArchiveCompressionLevel.NORMAL) }
    var zipEncryption by remember { mutableStateOf(ZipEncryptionType.NONE) }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    var splitEnabled by remember { mutableStateOf(false) }
    var splitAmountText by remember { mutableStateOf("50") }
    var splitUnit by remember { mutableStateOf(SplitUnit.MIB) }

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

    val parsedSplitBytes: Long? = remember(format, splitEnabled, splitAmountText, splitUnit) {
        if (!format.supportsSplit || !splitEnabled) return@remember null
        val n = splitAmountText.trim().toLongOrNull() ?: return@remember -1L
        if (n <= 0L) -1L else n * splitUnit.multiplierBytes
    }
    val splitValid = parsedSplitBytes == null || parsedSplitBytes >= ArchiveCreateOptions.MIN_ZIP_SPLIT_BYTES
    val passwordValid = !format.supportsCreatePassword || zipEncryption == ZipEncryptionType.NONE || password.isNotEmpty()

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
        confirmEnabled = baseName.isNotBlank() && targets.isNotEmpty() && splitValid && passwordValid,
        onConfirm = {
            if (isPacking) {
                cancelFlag.set(true)
            } else {
                cancelFlag.set(false)
                isPacking = true
                errorMsg = null
                val options = ArchiveCreateOptions(
                    compressionLevel = compressionLevel,
                    password = if (format.supportsCreatePassword && zipEncryption != ZipEncryptionType.NONE) password else null,
                    zipEncryption = if (format.supportsCreatePassword) zipEncryption else ZipEncryptionType.NONE,
                    splitSizeBytes = parsedSplitBytes,
                )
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
                                options = options,
                            )
                        }
                    }
                    isPacking = false
                    res.onSuccess { op ->
                        if (op.cancelled) {
                            errorMsg = "已取消压缩打包"
                        } else {
                            val reportPath = if (op.createdVolumePaths.size > 1) {
                                "${op.outputPath}（共 ${op.createdVolumePaths.size} 个分卷）"
                            } else {
                                op.outputPath
                            }
                            onCreated(reportPath, op.entryCount)
                        }
                    }.onFailure { err ->
                        errorMsg = err.message ?: "打包失败"
                    }
                }
            }
        },
        minWidth = 500.dp,
        maxWidth = 660.dp,
    ) {
        BasicText("归档格式", style = typography.captionStrong.copy(color = colors.textPrimary))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ArchiveFormat.creatableFormats.forEach { fmt ->
                FluentButton(
                    label = fmt.defaultExtension.uppercase(),
                    variant = FluentButtonVariant.STANDARD,
                    active = format == fmt,
                    onClick = {
                        if (!isPacking) {
                            format = fmt
                            if (!fmt.supportsSplit) splitEnabled = false
                            if (!fmt.supportsCreatePassword) zipEncryption = ZipEncryptionType.NONE
                        }
                    },
                    modifier = Modifier.testTag("pack_format_${fmt.name}"),
                )
            }
        }

        if (format.supportsCompressionLevel) {
            BasicText("压缩级别", style = typography.captionStrong.copy(color = colors.textPrimary))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ArchiveCompressionLevel.entries.forEach { lvl ->
                    FluentButton(
                        label = lvl.label,
                        variant = FluentButtonVariant.STANDARD,
                        active = compressionLevel == lvl,
                        onClick = { if (!isPacking) compressionLevel = lvl },
                        modifier = Modifier.testTag("pack_level_${lvl.name}"),
                    )
                }
            }
        }

        if (format.supportsCreatePassword) {
            BasicText("加密与密码（ZIP）", style = typography.captionStrong.copy(color = colors.textPrimary))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ZipEncryptionType.entries.forEach { enc ->
                    FluentButton(
                        label = enc.label,
                        variant = FluentButtonVariant.STANDARD,
                        active = zipEncryption == enc,
                        onClick = { if (!isPacking) zipEncryption = enc },
                        modifier = Modifier.testTag("pack_enc_${enc.name}"),
                    )
                }
            }
            if (zipEncryption != ZipEncryptionType.NONE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FluentTextBox(
                        value = password,
                        onValueChange = { password = it },
                        placeholder = "请输入压缩密码（必填）",
                        monospace = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        modifier = Modifier.weight(1f),
                        inputModifier = Modifier.testTag("pack_password_input"),
                    )
                    FluentButton(
                        label = if (showPassword) "隐藏" else "显示",
                        variant = FluentButtonVariant.STANDARD,
                        onClick = { showPassword = !showPassword },
                    )
                }
            }
        } else if (format == ArchiveFormat.SEVEN_Z) {
            BasicText(
                text = "7Z 打包采用 LZMA2 安全内存预设（浏览与解压同样支持加密的 .7z 压缩包）。",
                style = typography.caption.copy(color = colors.textSecondary),
            )
        }

        if (format.supportsSplit) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    BasicText("分卷压缩（Split ZIP）", style = typography.captionStrong.copy(color = colors.textPrimary))
                    BasicText(
                        text = "按指定单卷大小自动切分为 .z01 / .z02 / ... / .zip（最小 64 KiB）",
                        style = typography.caption.copy(color = colors.textSecondary),
                    )
                }
                FluentSwitch(
                    checked = splitEnabled,
                    onCheckedChange = { if (!isPacking) splitEnabled = it },
                    modifier = Modifier.testTag("pack_split_switch"),
                )
            }
            if (splitEnabled) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("10", "50", "100", "500").forEach { mb ->
                        FluentButton(
                            label = "$mb MiB",
                            variant = FluentButtonVariant.STANDARD,
                            active = splitUnit == SplitUnit.MIB && splitAmountText == mb,
                            onClick = {
                                if (!isPacking) {
                                    splitUnit = SplitUnit.MIB
                                    splitAmountText = mb
                                }
                            },
                        )
                    }
                    FluentButton(
                        label = "1 GiB",
                        variant = FluentButtonVariant.STANDARD,
                        active = splitUnit == SplitUnit.MIB && splitAmountText == "1024",
                        onClick = {
                            if (!isPacking) {
                                splitUnit = SplitUnit.MIB
                                splitAmountText = "1024"
                            }
                        },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BasicText("单卷大小", style = typography.caption.copy(color = colors.textSecondary))
                    FluentTextBox(
                        value = splitAmountText,
                        onValueChange = { raw ->
                            if (!isPacking) splitAmountText = raw.filter { it.isDigit() }.take(7)
                        },
                        placeholder = "50",
                        monospace = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(120.dp),
                        inputModifier = Modifier.testTag("pack_split_size_input"),
                    )
                    SplitUnit.entries.forEach { unit ->
                        FluentButton(
                            label = unit.label,
                            variant = FluentButtonVariant.STANDARD,
                            active = splitUnit == unit,
                            onClick = { if (!isPacking) splitUnit = unit },
                            modifier = Modifier.testTag("pack_split_unit_${unit.name}"),
                        )
                    }
                }
                if (!splitValid) {
                    BasicText(
                        text = "分卷大小必须为正整数且不少于 64 KiB。",
                        style = typography.caption.copy(color = colors.dangerFg),
                    )
                }
            }
        }

        FluentHorizontalDivider()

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
