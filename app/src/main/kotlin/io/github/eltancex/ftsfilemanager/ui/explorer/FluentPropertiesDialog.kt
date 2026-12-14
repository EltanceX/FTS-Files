package io.github.eltancex.ftsfilemanager.ui.explorer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import io.github.eltancex.ftsfilemanager.privileged.MountInfoParser
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentCheckbox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.EntryPreviewDetails
import io.github.eltancex.ftsfilemanager.vfs.FolderSizeSnapshot
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Locale

@Composable
fun FluentPropertiesDialog(
    entry: FsEntry,
    backend: AccessBackend,
    isReadOnlyMount: Boolean,
    loadDetails: suspend (FsEntry, AccessBackend) -> EntryPreviewDetails,
    measureFolderSize: ((String, AccessBackend) -> Flow<FolderSizeSnapshot>)? = null,
    onDismiss: () -> Unit,
    onApply: (chmodMode: Int?, chownUid: Int?, chownGid: Int?, selinuxContext: String?) -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    var initialBits by remember(entry.path) {
        mutableIntStateOf(MountInfoParser.parsePosixStringToModeBits(entry.posixMode))
    }
    var modeBits by remember(entry.path) { mutableIntStateOf(initialBits) }
    var octalText by remember(entry.path) { mutableStateOf(MountInfoParser.formatOctalMode(initialBits)) }

    var initialUidText by remember(entry.path) { mutableStateOf("") }
    var initialGidText by remember(entry.path) { mutableStateOf("") }
    var uidText by remember(entry.path) { mutableStateOf("") }
    var gidText by remember(entry.path) { mutableStateOf("") }

    var initialSelinux by remember(entry.path) { mutableStateOf("") }
    var selinuxText by remember(entry.path) { mutableStateOf(entry.selinuxContext) }

    var folderStats by remember(entry.path, backend) { mutableStateOf<FolderSizeSnapshot?>(null) }
    var statsRunning by remember(entry.path, backend) {
        mutableStateOf(entry.isDirectory && measureFolderSize != null)
    }
    var statsRunSeq by remember(entry.path, backend) { mutableIntStateOf(0) }

    if (entry.isDirectory && measureFolderSize != null) {
        LaunchedEffect(entry.path, backend, statsRunSeq, statsRunning) {
            if (!statsRunning) return@LaunchedEffect
            measureFolderSize(entry.path, backend).collect { snap ->
                folderStats = snap
                if (snap.isCompleted) {
                    statsRunning = false
                }
            }
            statsRunning = false
        }
    }

    LaunchedEffect(entry.path, backend) {
        val details = withContext(Dispatchers.IO) { loadDetails(entry, backend) }
        details.rawModeBits?.let { bits ->
            initialBits = bits
            modeBits = bits
            octalText = MountInfoParser.formatOctalMode(bits)
        }
        details.rawUid?.let { u ->
            initialUidText = u.toString()
            uidText = u.toString()
        }
        details.rawGid?.let { g ->
            initialGidText = g.toString()
            gidText = g.toString()
        }
        details.selinuxContext?.takeIf { !it.contains("无读取") && !it.contains("按需") }?.let { ctx ->
            initialSelinux = ctx
            selinuxText = ctx
        }
    }

    val isSymlink = entry.kind == FsEntryKind.SYMLINK
    val canChownAndSelinux = backend == AccessBackend.ROOT && !isReadOnlyMount
    val canChmod = !isReadOnlyMount && !isSymlink
    val parsedOctal = MountInfoParser.parseOctalMode(octalText)
    val parsedUid = uidText.trim().toIntOrNull()
    val parsedGid = gidText.trim().toIntOrNull()

    val modeChanged = canChmod && parsedOctal != null && parsedOctal != initialBits
    val ownerChanged = canChownAndSelinux && (
        (parsedUid != null && uidText.trim() != initialUidText) ||
            (parsedGid != null && gidText.trim() != initialGidText)
        )
    val selinuxChanged = canChownAndSelinux && selinuxText.trim().isNotEmpty() && selinuxText.trim() != initialSelinux

    val warning = when {
        isReadOnlyMount -> "当前目录处于只读挂载 (ro)，属性编辑已锁定。"
        backend == AccessBackend.ROOT && (entry.path.startsWith("/system") || entry.path.startsWith("/vendor") || entry.path.startsWith("/data/data")) ->
            "Root 提示：修改系统或应用数据目录的权限 / SELinux 标签可能导致目标应用崩溃，请核对后再应用。"
        else -> null
    }

    fun toggleBit(bit: Int) {
        if (!canChmod) return
        val next = modeBits xor bit
        modeBits = next
        octalText = MountInfoParser.formatOctalMode(next)
    }

    FluentDialog(
        title = "属性与开发者权限 · ${entry.name}",
        onDismissRequest = onDismiss,
        warningBanner = warning,
        confirmLabel = "应用修改",
        confirmEnabled = !isReadOnlyMount && (modeChanged || ownerChanged || selinuxChanged),
        onConfirm = {
            onApply(
                if (modeChanged) parsedOctal else null,
                if (ownerChanged) parsedUid else null,
                if (ownerChanged) parsedGid else null,
                if (selinuxChanged) selinuxText.trim() else null,
            )
        },
    ) {
        BasicText(
            text = "${entry.path}  (${backend.displayLabel})",
            style = typography.monoCaption.copy(color = colors.textSecondary),
        )

        if (entry.isDirectory && measureFolderSize != null) {
            FolderSizeStatsCard(
                stats = folderStats,
                running = statsRunning,
                onCancel = {
                    statsRunning = false
                    folderStats = (folderStats ?: FolderSizeSnapshot()).copy(isCancelled = true, isCompleted = true)
                },
                onRestart = {
                    folderStats = null
                    statsRunSeq++
                    statsRunning = true
                },
            )
        }

        // 1. POSIX Mode Octal + 3x3 Matrix
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText(
                text = "POSIX 权限",
                style = typography.captionStrong.copy(color = colors.textPrimary),
                modifier = Modifier.weight(1f),
            )
            BasicText(
                text = NativePosixFs.formatPosixMode(
                    (if (entry.isDirectory) 0x4000 else 0x8000) or (modeBits and 0xFFF),
                    entry.kind,
                ),
                style = typography.monoCaption.copy(color = colors.accent),
            )
            FluentTextBox(
                value = octalText,
                onValueChange = { raw ->
                    octalText = raw
                    MountInfoParser.parseOctalMode(raw)?.let { modeBits = it }
                },
                placeholder = "0644",
                monospace = true,
                modifier = Modifier.width(84.dp),
                inputModifier = Modifier.testTag("props_octal_input"),
            )
        }

        val matrixShape = RoundedCornerShape(FluentTokens.CornerMedium)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(matrixShape)
                .background(colors.layerCard)
                .border(FluentTokens.StrokeWidth, colors.strokeDefault, matrixShape)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                BasicText("分组", style = typography.micro.copy(color = colors.textSecondary), modifier = Modifier.width(64.dp))
                BasicText("读 (r)", style = typography.micro.copy(color = colors.textSecondary))
                BasicText("写 (w)", style = typography.micro.copy(color = colors.textSecondary))
                BasicText("执行 (x)", style = typography.micro.copy(color = colors.textSecondary))
                BasicText("特殊位", style = typography.micro.copy(color = colors.textSecondary))
            }
            PermissionMatrixRow(
                label = "所有者",
                r = (modeBits and 0x100) != 0,
                w = (modeBits and 0x080) != 0,
                x = (modeBits and 0x040) != 0,
                specialLabel = "SUID",
                special = (modeBits and 0x800) != 0,
                onToggleR = { toggleBit(0x100) },
                onToggleW = { toggleBit(0x080) },
                onToggleX = { toggleBit(0x040) },
                onToggleSpecial = { toggleBit(0x800) },
            )
            PermissionMatrixRow(
                label = "用户组",
                r = (modeBits and 0x020) != 0,
                w = (modeBits and 0x010) != 0,
                x = (modeBits and 0x008) != 0,
                specialLabel = "SGID",
                special = (modeBits and 0x400) != 0,
                onToggleR = { toggleBit(0x020) },
                onToggleW = { toggleBit(0x010) },
                onToggleX = { toggleBit(0x008) },
                onToggleSpecial = { toggleBit(0x400) },
            )
            PermissionMatrixRow(
                label = "其他",
                r = (modeBits and 0x004) != 0,
                w = (modeBits and 0x002) != 0,
                x = (modeBits and 0x001) != 0,
                specialLabel = "Sticky",
                special = (modeBits and 0x200) != 0,
                onToggleR = { toggleBit(0x004) },
                onToggleW = { toggleBit(0x002) },
                onToggleX = { toggleBit(0x001) },
                onToggleSpecial = { toggleBit(0x200) },
            )
        }

        FluentHorizontalDivider()

        // 2. Owner UID:GID (Root only for mutation)
        BasicText(
            text = if (canChownAndSelinux) "所有者 (UID : GID)" else "所有者 (需 Root 连接后可编辑)",
            style = typography.captionStrong.copy(color = colors.textPrimary),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FluentTextBox(
                value = uidText,
                onValueChange = { if (canChownAndSelinux) uidText = it },
                placeholder = "UID (如 0)",
                monospace = true,
                modifier = Modifier.weight(1f),
                inputModifier = Modifier.testTag("props_uid_input"),
            )
            BasicText(":", style = typography.bodyStrong.copy(color = colors.textSecondary))
            FluentTextBox(
                value = gidText,
                onValueChange = { if (canChownAndSelinux) gidText = it },
                placeholder = "GID (如 0)",
                monospace = true,
                modifier = Modifier.weight(1f),
                inputModifier = Modifier.testTag("props_gid_input"),
            )
        }
        if (canChownAndSelinux) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FluentButton(
                    label = "root:root",
                    variant = FluentButtonVariant.STANDARD,
                    onClick = { uidText = "0"; gidText = "0" },
                )
                FluentButton(
                    label = "shell:shell",
                    variant = FluentButtonVariant.STANDARD,
                    onClick = { uidText = "2000"; gidText = "2000" },
                )
                FluentButton(
                    label = "system:system",
                    variant = FluentButtonVariant.STANDARD,
                    onClick = { uidText = "1000"; gidText = "1000" },
                )
            }
        }

        // 3. SELinux Context
        BasicText(
            text = if (canChownAndSelinux) "SELinux Context (lsetxattr)" else "SELinux Context (只读)",
            style = typography.captionStrong.copy(color = colors.textPrimary),
        )
        FluentTextBox(
            value = selinuxText,
            onValueChange = { if (canChownAndSelinux) selinuxText = it },
            placeholder = "u:object_r:...",
            monospace = true,
            modifier = Modifier.fillMaxWidth(),
            inputModifier = Modifier.testTag("props_selinux_input"),
        )
    }
}

@Composable
private fun PermissionMatrixRow(
    label: String,
    r: Boolean,
    w: Boolean,
    x: Boolean,
    specialLabel: String,
    special: Boolean,
    onToggleR: () -> Unit,
    onToggleW: () -> Unit,
    onToggleX: () -> Unit,
    onToggleSpecial: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        BasicText(
            text = label,
            style = typography.caption.copy(color = colors.textPrimary),
            modifier = Modifier.width(64.dp),
        )
        FluentCheckbox(checked = r, onToggle = onToggleR, contentDescription = "$label 读")
        FluentCheckbox(checked = w, onToggle = onToggleW, contentDescription = "$label 写")
        FluentCheckbox(checked = x, onToggle = onToggleX, contentDescription = "$label 执行")
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable(onClick = onToggleSpecial),
        ) {
            FluentCheckbox(checked = special, onToggle = onToggleSpecial, contentDescription = specialLabel)
            Spacer(modifier = Modifier.width(4.dp))
            BasicText(text = specialLabel, style = typography.micro.copy(color = colors.textSecondary))
        }
    }
}

@Composable
fun FluentMultiPropertiesDialog(
    targets: List<FsEntry>,
    parentDir: String,
    backend: AccessBackend,
    measureEntries: (List<FsEntry>, AccessBackend) -> Flow<FolderSizeSnapshot>,
    onCopySummary: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.US) }

    val selectedDirs = remember(targets) { targets.count { it.isDirectory } }
    val selectedFiles = targets.size - selectedDirs
    val targetKey = remember(targets, backend) {
        targets.joinToString("\u0000") { "${it.path}:${it.sizeBytes}:${it.modifiedEpochMs}" } + "|" + backend.name
    }

    var stats by remember(targetKey) { mutableStateOf<FolderSizeSnapshot?>(null) }
    var running by remember(targetKey) { mutableStateOf(true) }
    var runSeq by remember(targetKey) { mutableIntStateOf(0) }

    LaunchedEffect(targetKey, runSeq, running) {
        if (!running) return@LaunchedEffect
        measureEntries(targets, backend).collect { snap ->
            stats = snap
            if (snap.isCompleted) {
                running = false
            }
        }
        running = false
    }

    val typeSummary = remember(targets) {
        val types = targets.map { it.typeLabel }.distinct()
        when (types.size) {
            0 -> "无"
            1 -> "全部为 ${types.first()}"
            2 -> types.joinToString("、")
            else -> "多种类型 (${types.take(2).joinToString("、")} 等)"
        }
    }

    val copyableSummary = remember(targets, parentDir, backend, stats) {
        val s = stats
        if (s != null) {
            buildString {
                append("位置: $parentDir (${backend.displayLabel})\n")
                append("已选: ${targets.size} 项 ($selectedDirs 个文件夹，$selectedFiles 个文件)\n")
                append("总大小: ${PathFormat.formatBytes(s.logicalBytes)} (${numFmt.format(s.logicalBytes)} 字节)\n")
                append("占用空间: ${PathFormat.formatBytes(s.allocatedBytes)} (${numFmt.format(s.allocatedBytes)} 字节)\n")
                append("递归包含: ${numFmt.format(s.fileCount)} 个文件，${numFmt.format(s.dirCount)} 个文件夹")
                if (s.symlinkCount > 0L) append("，${numFmt.format(s.symlinkCount)} 个符号链接")
            }
        } else {
            "位置: $parentDir · 已选 ${targets.size} 项"
        }
    }

    FluentDialog(
        title = "多选属性与总大小 · ${targets.size} 个项目",
        onDismissRequest = onDismiss,
        confirmLabel = "复制统计摘要",
        dismissLabel = "关闭",
        confirmEnabled = stats != null,
        onConfirm = { onCopySummary(copyableSummary) },
    ) {
        BasicText(
            text = "$parentDir  (${backend.displayLabel})",
            style = typography.monoCaption.copy(color = colors.textSecondary),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        StatsKeyValueRow(
            label = "选中项目",
            value = "${targets.size} 项（$selectedDirs 个文件夹，$selectedFiles 个文件）",
        )
        StatsKeyValueRow(
            label = "类型汇总",
            value = typeSummary,
        )

        FolderSizeStatsCard(
            title = "所选项目总大小统计",
            stats = stats,
            running = running,
            onCancel = {
                running = false
                stats = (stats ?: FolderSizeSnapshot()).copy(isCancelled = true, isCompleted = true)
            },
            onRestart = {
                stats = null
                runSeq++
                running = true
            },
        )

        FluentHorizontalDivider()

        BasicText(
            text = "已选清单 (${targets.size})",
            style = typography.captionStrong.copy(color = colors.textPrimary),
        )
        val previewItems = remember(targets) { targets.take(6) }
        val cardShape = RoundedCornerShape(FluentTokens.CornerMedium)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("multi_props_items_list")
                .clip(cardShape)
                .background(colors.layerCard)
                .border(FluentTokens.StrokeWidth, colors.strokeDefault, cardShape)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            previewItems.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FluentFileBadgeIcon(category = item.iconCategory, size = 16.dp)
                    BasicText(
                        text = item.name,
                        style = typography.caption.copy(color = colors.textPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    BasicText(
                        text = if (item.isDirectory) "文件夹" else PathFormat.formatBytes(item.sizeBytes),
                        style = typography.monoCaption.copy(color = colors.textSecondary),
                    )
                }
            }
            if (targets.size > previewItems.size) {
                BasicText(
                    text = "…以及其余 ${targets.size - previewItems.size} 个项目",
                    style = typography.micro.copy(color = colors.textSecondary),
                )
            }
        }
    }
}

@Composable
private fun FolderSizeStatsCard(
    stats: FolderSizeSnapshot?,
    running: Boolean,
    onCancel: () -> Unit,
    onRestart: () -> Unit,
    title: String = "文件夹大小统计",
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerMedium)
    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.US) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("props_folder_stats_card")
            .clip(shape)
            .background(colors.layerCard)
            .border(FluentTokens.StrokeWidth, colors.strokeDefault, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                BasicText(
                    text = title,
                    style = typography.captionStrong.copy(color = colors.textPrimary),
                )
                val statusText = when {
                    running -> "正在递归扫描中…"
                    stats?.errorMessage != null -> "统计受限"
                    stats?.isCancelled == true -> "已取消（显示已扫描部分）"
                    stats != null -> "统计完成 · 耗时 ${stats.elapsedMs} ms"
                    else -> "准备中…"
                }
                BasicText(
                    text = statusText,
                    style = typography.micro.copy(color = if (running) colors.accent else colors.textSecondary),
                )
            }
            if (running) {
                FluentButton(
                    label = "取消",
                    variant = FluentButtonVariant.STANDARD,
                    onClick = onCancel,
                    modifier = Modifier.testTag("props_stats_cancel"),
                )
            } else {
                FluentButton(
                    label = "重新统计",
                    variant = FluentButtonVariant.STANDARD,
                    onClick = onRestart,
                    modifier = Modifier.testTag("props_stats_restart"),
                )
            }
        }

        val s = stats
        if (s?.errorMessage != null) {
            BasicText(
                text = s.errorMessage,
                style = typography.caption.copy(color = colors.dangerFg),
            )
        } else if (s != null) {
            StatsKeyValueRow(
                label = "大小",
                value = "${PathFormat.formatBytes(s.logicalBytes)} (${numFmt.format(s.logicalBytes)} 字节)",
            )
            StatsKeyValueRow(
                label = "占用空间",
                value = "${PathFormat.formatBytes(s.allocatedBytes)} (${numFmt.format(s.allocatedBytes)} 字节)",
            )
            val symlinkPart = if (s.symlinkCount > 0L) "，${numFmt.format(s.symlinkCount)} 个符号链接" else ""
            StatsKeyValueRow(
                label = "包含",
                value = "${numFmt.format(s.fileCount)} 个文件，${numFmt.format(s.dirCount)} 个文件夹$symlinkPart",
            )
            if (s.errorCount > 0L) {
                BasicText(
                    text = "已跳过 ${numFmt.format(s.errorCount)} 个无访问权限项目",
                    style = typography.micro.copy(color = colors.textSecondary),
                )
            }
        } else {
            BasicText(
                text = "正在扫描子目录与磁盘块…",
                style = typography.caption.copy(color = colors.textSecondary),
            )
        }
    }
}

@Composable
private fun StatsKeyValueRow(label: String, value: String) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            text = label,
            style = typography.caption.copy(color = colors.textSecondary),
            modifier = Modifier.width(68.dp),
        )
        BasicText(
            text = value,
            style = typography.monoCaption.copy(color = colors.textPrimary),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
fun FluentCreateSymlinkDialog(
    parentPath: String,
    onDismiss: () -> Unit,
    onConfirm: (linkName: String, targetPath: String) -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    var linkName by remember { mutableStateOf("new-link") }
    var targetPath by remember { mutableStateOf("") }

    FluentDialog(
        title = "新建符号链接 (symlink)",
        onDismissRequest = onDismiss,
        confirmLabel = "创建链接",
        confirmEnabled = linkName.isNotBlank() && targetPath.isNotBlank(),
        onConfirm = { onConfirm(linkName, targetPath) },
    ) {
        BasicText(
            text = "所在目录: $parentPath",
            style = typography.monoCaption.copy(color = colors.textSecondary),
        )
        FluentTextBox(
            value = linkName,
            onValueChange = { linkName = it },
            placeholder = "链接名称",
            monospace = true,
            modifier = Modifier.fillMaxWidth(),
            inputModifier = Modifier.testTag("symlink_name_input"),
        )
        FluentTextBox(
            value = targetPath,
            onValueChange = { targetPath = it },
            placeholder = "指向目标路径（绝对或相对路径）",
            monospace = true,
            modifier = Modifier.fillMaxWidth(),
            inputModifier = Modifier.testTag("symlink_target_input"),
        )
    }
}
