package io.github.eltancex.ftsfilemanager.ui.archive

import android.os.SystemClock
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.archive.ArchiveCompressionLevel
import io.github.eltancex.ftsfilemanager.archive.ArchiveCreateOptions
import io.github.eltancex.ftsfilemanager.archive.ArchiveEngine
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.archive.ArchiveIntegrityReport
import io.github.eltancex.ftsfilemanager.archive.ArchiveMetadataFormatter
import io.github.eltancex.ftsfilemanager.archive.ArchivePasswordRequiredException
import io.github.eltancex.ftsfilemanager.archive.ArchiveProgress
import io.github.eltancex.ftsfilemanager.archive.ArchiveSortField
import io.github.eltancex.ftsfilemanager.archive.ArchiveVirtualNode
import io.github.eltancex.ftsfilemanager.archive.ZipEncryptionType
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.ui.explorer.ArchivePaneSession
import io.github.eltancex.ftsfilemanager.ui.explorer.PaneId
import io.github.eltancex.ftsfilemanager.ui.explorer.PointerInputGuards
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentCheckbox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.vfs.SortDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

private data class ArchiveColumnWidths(
    val nameDp: Float = 240f,
    val compressedDp: Float = 104f,
    val originalDp: Float = 104f,
    val typeDp: Float = 112f,
    val modifiedDp: Float = 142f,
    val ratioDp: Float = 76f,
)

private enum class ActiveArchiveOp {
    EXTRACT,
    ADD,
    DELETE,
    TEST,
}

private data class PickerFileItem(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FluentArchivePane(
    paneId: PaneId,
    session: ArchivePaneSession,
    isDesktopInteraction: Boolean,
    resolveOps: (AccessBackend) -> PosixOpsAdapter,
    onFocusPane: () -> Unit,
    onUpdateSession: ((ArchivePaneSession) -> ArchivePaneSession) -> Unit,
    onCloseArchive: () -> Unit,
    onOpenSideBySide: () -> Unit,
    onArchiveMutated: (message: String) -> Unit,
    onExtracted: (targetDir: String, count: Int) -> Unit,
    onPreviewFile: (node: ArchiveVirtualNode, password: String?) -> Unit,
    onStartArchiveDrag: ((nodes: List<ArchiveVirtualNode>, password: String?) -> Boolean)? = null,
    clipboardCount: Int = 0,
    onCopySelected: ((virtualPaths: List<String>, password: String?) -> Unit)? = null,
    onPasteIntoArchive: (() -> Unit)? = null,
    onInfoMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val scope = rememberCoroutineScope()
    val engine = remember { ArchiveEngine() }
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val mouseDragSlopPx = with(density) { 8.dp.toPx() }
    val latestStartArchiveDrag by rememberUpdatedState(onStartArchiveDrag)

    var passwordInput by remember(session.archivePath) { mutableStateOf(session.password.orEmpty()) }
    var showPassword by remember(session.archivePath) { mutableStateOf(false) }

    var activeOp by remember(session.archivePath) { mutableStateOf<ActiveArchiveOp?>(null) }
    var opProgress by remember(session.archivePath) { mutableStateOf<ArchiveProgress?>(null) }
    var opError by remember(session.archivePath) { mutableStateOf<String?>(null) }
    var testReport by remember(session.archivePath) { mutableStateOf<ArchiveIntegrityReport?>(null) }
    val cancelFlag = remember(session.archivePath) { AtomicBoolean(false) }

    var showExtractDialog by remember(session.archivePath) { mutableStateOf(false) }
    var extractDialogOnlySelected by remember(session.archivePath) { mutableStateOf(false) }
    var showAddPickerDialog by remember(session.archivePath) { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember(session.archivePath) { mutableStateOf(false) }

    var colWidths by remember { mutableStateOf(ArchiveColumnWidths()) }
    val hScrollState = rememberScrollState()

    var lastClickPath by remember { mutableStateOf<String?>(null) }
    var lastClickMs by remember { mutableLongStateOf(0L) }

    val defaultExtractDir = remember(session.archivePath) {
        val parent = PathFormat.parentPath(session.archivePath)
        val stem = ArchiveFormat.stripArchiveExtension(session.archiveName)
        PathFormat.childPath(parent, stem)
    }

    // Load archive listing whenever archivePath or reloadToken changes
    LaunchedEffect(session.archivePath, session.archiveBackend, session.reloadToken) {
        onUpdateSession { it.copy(isLoading = true, loadError = null) }
        val pwd = passwordInput.ifEmpty { session.password }
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val ops = resolveOps(session.archiveBackend)
                val listed = engine.listEntries(session.archivePath, ops, password = pwd)
                val actualSize = ops.fileSizeNoFollow(session.archivePath) ?: session.archiveFileSizeBytes
                listed to actualSize
            }
        }
        result.onSuccess { (listed, actualSize) ->
            onUpdateSession { cur ->
                val validVirtualDir = if (cur.virtualDir.isEmpty()) {
                    ""
                } else {
                    val hasDir = listed.entries.any { e ->
                        val clean = e.normalizedPath.trim('/')
                        clean == cur.virtualDir || clean.startsWith("${cur.virtualDir}/")
                    }
                    if (hasDir) cur.virtualDir else ""
                }
                cur.copy(
                    listing = listed,
                    archiveFileSizeBytes = actualSize,
                    virtualDir = validVirtualDir,
                    isLoading = false,
                    loadError = null,
                    password = pwd,
                    passwordPromptRequired = cur.passwordPromptRequired || listed.isEncrypted,
                )
            }
        }.onFailure { err ->
            onUpdateSession { cur ->
                if (err is ArchivePasswordRequiredException) {
                    cur.copy(
                        isLoading = false,
                        passwordPromptRequired = true,
                        loadError = err.message ?: "该压缩包已加密，请输入密码解锁",
                    )
                } else {
                    cur.copy(
                        isLoading = false,
                        loadError = err.message ?: "无法读取归档内容",
                    )
                }
            }
        }
    }

    DisposableEffect(session.archivePath) {
        onDispose { cancelFlag.set(true) }
    }

    val visibleNodes = remember(
        session.listing,
        session.virtualDir,
        session.sortField,
        session.sortDirection,
        session.filterQuery,
    ) {
        val listed = session.listing ?: return@remember emptyList()
        val rawNodes = engine.listVirtualDirectory(listed.entries, session.virtualDir)
        engine.sortVirtualNodes(
            nodes = rawNodes,
            sortField = session.sortField,
            sortDirection = session.sortDirection,
            filterQuery = session.filterQuery,
        )
    }

    val totalFileCount = remember(session.listing) {
        session.listing?.entries?.count { !it.isDirectory } ?: 0
    }
    val totalDirCount = remember(session.listing) {
        val listing = session.listing ?: return@remember 0
        val dirSet = HashSet<String>()
        for (e in listing.entries) {
            val clean = e.normalizedPath.trim('/')
            if (clean.isEmpty()) continue
            if (e.isDirectory) {
                dirSet += clean
            }
            var idx = clean.indexOf('/')
            while (idx > 0) {
                dirSet += clean.substring(0, idx)
                idx = clean.indexOf('/', idx + 1)
            }
        }
        dirSet.size
    }

    fun runExtract(
        targetDir: String,
        onlySelected: Boolean,
        stripCurrentDir: Boolean,
        pwdOverride: String? = null,
    ) {
        if (activeOp != null) return
        val effectivePwd = (pwdOverride ?: passwordInput).ifEmpty { null }
        if ((session.passwordPromptRequired || session.listing?.isEncrypted == true) && effectivePwd.isNullOrEmpty()) {
            opError = "该压缩包已加密，请先输入解压密码"
            return
        }
        cancelFlag.set(false)
        activeOp = ActiveArchiveOp.EXTRACT
        opProgress = null
        opError = null
        val selectedPrefixes = if (onlySelected) session.selectedVirtualPaths else null
        val stripDir = if (onlySelected && stripCurrentDir && session.virtualDir.isNotEmpty()) {
            session.virtualDir
        } else {
            null
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    engine.extractArchive(
                        archivePath = session.archivePath,
                        targetDirPath = targetDir.trim(),
                        selectedPrefixes = selectedPrefixes,
                        ops = resolveOps(session.archiveBackend),
                        cancelled = cancelFlag,
                        onProgress = { p -> opProgress = p },
                        password = effectivePwd,
                        stripBaseVirtualDir = stripDir,
                    )
                }
            }
            activeOp = null
            res.onSuccess { op ->
                if (op.cancelled) {
                    opError = "解压已取消（已写出 ${op.entryCount} 项）"
                } else {
                    onUpdateSession { it.copy(password = effectivePwd) }
                    onExtracted(op.outputPath, op.entryCount)
                }
            }.onFailure { err ->
                if (err is ArchivePasswordRequiredException) {
                    onUpdateSession { it.copy(passwordPromptRequired = true) }
                }
                opError = err.message ?: "解压失败"
            }
        }
    }

    fun runIntegrityTest() {
        if (activeOp != null) return
        val effectivePwd = passwordInput.ifEmpty { session.password }
        if ((session.passwordPromptRequired || session.listing?.isEncrypted == true) && effectivePwd.isNullOrEmpty()) {
            opError = "该压缩包已加密，请先输入密码再进行完整性测试"
            return
        }
        cancelFlag.set(false)
        activeOp = ActiveArchiveOp.TEST
        opProgress = null
        opError = null
        testReport = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    engine.testArchiveIntegrity(
                        archivePath = session.archivePath,
                        ops = resolveOps(session.archiveBackend),
                        cancelled = cancelFlag,
                        onProgress = { p -> opProgress = p },
                        password = effectivePwd,
                    )
                }
            }
            activeOp = null
            res.onSuccess { report ->
                testReport = report
                onInfoMessage(report.summary)
            }.onFailure { err ->
                if (err is ArchivePasswordRequiredException) {
                    onUpdateSession { it.copy(passwordPromptRequired = true) }
                }
                opError = err.message ?: "完整性测试失败"
            }
        }
    }

    fun runDeleteSelected() {
        if (activeOp != null || !session.isMutableZip || session.selectedVirtualPaths.isEmpty()) return
        val targets = session.selectedVirtualPaths
        val effectivePwd = passwordInput.ifEmpty { session.password }
        cancelFlag.set(false)
        activeOp = ActiveArchiveOp.DELETE
        opProgress = null
        opError = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    engine.deleteEntriesFromZip(
                        archivePath = session.archivePath,
                        virtualPaths = targets,
                        ops = resolveOps(session.archiveBackend),
                        cancelled = cancelFlag,
                        onProgress = { p -> opProgress = p },
                        password = effectivePwd,
                    )
                }
            }
            activeOp = null
            res.onSuccess { op ->
                if (op.cancelled) {
                    opError = "删除操作已取消"
                } else {
                    onUpdateSession {
                        it.copy(
                            selectedVirtualPaths = emptySet(),
                            reloadToken = it.reloadToken + 1,
                        )
                    }
                    onArchiveMutated("已从 ${session.archiveName} 安全删除 ${op.entryCount} 个条目")
                }
            }.onFailure { err ->
                opError = err.message ?: "删除压缩包条目失败"
            }
        }
    }

    fun runAddEntries(sourcePaths: List<String>, options: ArchiveCreateOptions) {
        if (activeOp != null || !session.isMutableZip || sourcePaths.isEmpty()) return
        val effectiveExistingPwd = passwordInput.ifEmpty { session.password }
        cancelFlag.set(false)
        activeOp = ActiveArchiveOp.ADD
        opProgress = null
        opError = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val ops = resolveOps(session.archiveBackend)
                    engine.addEntriesToZip(
                        archivePath = session.archivePath,
                        sourcePaths = sourcePaths,
                        targetVirtualDir = session.virtualDir,
                        archiveOps = ops,
                        sourceOps = ops,
                        cancelled = cancelFlag,
                        onProgress = { p -> opProgress = p },
                        options = options,
                        existingPassword = effectiveExistingPwd,
                    )
                }
            }
            activeOp = null
            res.onSuccess { op ->
                if (op.cancelled) {
                    opError = "添加操作已取消（原压缩包未被修改）"
                } else {
                    if (!options.password.isNullOrEmpty() && options.effectiveZipEncryption != ZipEncryptionType.NONE) {
                        passwordInput = options.password
                    }
                    onUpdateSession {
                        it.copy(
                            password = if (!options.password.isNullOrEmpty()) options.password else it.password,
                            reloadToken = it.reloadToken + 1,
                        )
                    }
                    val locLabel = if (session.virtualDir.isEmpty()) "根目录" else "/${session.virtualDir}"
                    onArchiveMutated("已向 ${session.archiveName} ($locLabel) 添加 ${op.entryCount} 个条目")
                }
            }.onFailure { err ->
                opError = err.message ?: "添加到压缩包失败"
            }
        }
    }

    fun toggleSort(field: ArchiveSortField) {
        onUpdateSession { cur ->
            val nextDir = if (cur.sortField == field) {
                if (cur.sortDirection == SortDirection.ASC) SortDirection.DESC else SortDirection.ASC
            } else {
                SortDirection.ASC
            }
            cur.copy(sortField = field, sortDirection = nextDir)
        }
    }

    fun openVirtualNode(node: ArchiveVirtualNode) {
        if (node.isDirectory) {
            onUpdateSession {
                it.copy(
                    virtualDir = node.virtualPath,
                    selectedVirtualPaths = emptySet(),
                )
            }
        } else {
            onPreviewFile(node, passwordInput.ifEmpty { session.password })
        }
    }

    fun startDragForNodes(anchorNode: ArchiveVirtualNode?): Boolean {
        val handler = latestStartArchiveDrag ?: return false
        val targets = when {
            anchorNode == null -> visibleNodes.filter { it.virtualPath in session.selectedVirtualPaths }
            anchorNode.virtualPath in session.selectedVirtualPaths ->
                visibleNodes.filter { it.virtualPath in session.selectedVirtualPaths }.ifEmpty { listOf(anchorNode) }
            else -> listOf(anchorNode)
        }
        if (targets.isEmpty()) return false
        return handler(targets, passwordInput.ifEmpty { session.password })
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.layerContent)
            .testTag("archive_pane_${paneId.name.lowercase()}"),
    ) {
        // 1. Bandizip-style Fluent 2 Archive Action Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.layerSubChrome)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FluentButton(
                label = "返回目录",
                leadingIcon = FluentIcon.ArrowLeft,
                variant = FluentButtonVariant.SUBTLE,
                onClick = {
                    onFocusPane()
                    onCloseArchive()
                },
                modifier = Modifier.testTag("archive_back_to_folder"),
            )

            FluentButton(
                label = "解压全部",
                leadingIcon = FluentIcon.FolderAdd,
                variant = FluentButtonVariant.ACCENT,
                enabled = session.listing != null && activeOp == null,
                onClick = {
                    onFocusPane()
                    runExtract(
                        targetDir = defaultExtractDir,
                        onlySelected = false,
                        stripCurrentDir = false,
                    )
                },
                modifier = Modifier.testTag("archive_extract_all_btn"),
            )

            if (session.selectedVirtualPaths.isNotEmpty()) {
                FluentButton(
                    label = "解压所选 (${session.selectedVirtualPaths.size})",
                    variant = FluentButtonVariant.STANDARD,
                    enabled = activeOp == null,
                    onClick = {
                        onFocusPane()
                        extractDialogOnlySelected = true
                        showExtractDialog = true
                    },
                    modifier = Modifier.testTag("archive_extract_selected_btn"),
                )
                if (onStartArchiveDrag != null) {
                    FluentButton(
                        label = "拖出解压 (${session.selectedVirtualPaths.size})",
                        variant = FluentButtonVariant.STANDARD,
                        enabled = activeOp == null,
                        onClick = {
                            onFocusPane()
                            startDragForNodes(null)
                        },
                        modifier = Modifier.testTag("archive_drag_out_chip"),
                    )
                }
            }

            if (onCopySelected != null) {
                FluentButton(
                    label = if (session.selectedVirtualPaths.isNotEmpty()) {
                        "复制 (${session.selectedVirtualPaths.size})"
                    } else {
                        "复制"
                    },
                    leadingIcon = FluentIcon.Copy,
                    variant = FluentButtonVariant.STANDARD,
                    enabled = session.selectedVirtualPaths.isNotEmpty() && activeOp == null,
                    onClick = {
                        onFocusPane()
                        val orderedTargets = visibleNodes
                            .filter { it.virtualPath in session.selectedVirtualPaths }
                            .map { it.virtualPath }
                            .ifEmpty { session.selectedVirtualPaths.toList() }
                        onCopySelected(orderedTargets, passwordInput.ifEmpty { session.password })
                    },
                    modifier = Modifier.testTag("archive_copy_btn"),
                )
            }

            if (onPasteIntoArchive != null && clipboardCount > 0 && session.isMutableZip) {
                FluentButton(
                    label = "粘贴 ($clipboardCount)",
                    leadingIcon = FluentIcon.Paste,
                    variant = FluentButtonVariant.STANDARD,
                    enabled = activeOp == null,
                    onClick = {
                        onFocusPane()
                        onPasteIntoArchive()
                    },
                    modifier = Modifier.testTag("archive_paste_btn"),
                )
            }

            FluentButton(
                label = "解压到...",
                variant = FluentButtonVariant.STANDARD,
                enabled = session.listing != null && activeOp == null,
                onClick = {
                    onFocusPane()
                    extractDialogOnlySelected = false
                    showExtractDialog = true
                },
                modifier = Modifier.testTag("archive_extract_custom_btn"),
            )

            FluentButton(
                label = "添加",
                leadingIcon = FluentIcon.Add,
                variant = FluentButtonVariant.STANDARD,
                enabled = session.isMutableZip && activeOp == null,
                onClick = {
                    onFocusPane()
                    showAddPickerDialog = true
                },
                modifier = Modifier.testTag("archive_add_btn"),
            )

            FluentButton(
                label = "删除",
                leadingIcon = FluentIcon.Delete,
                variant = if (session.isMutableZip && session.selectedVirtualPaths.isNotEmpty()) {
                    FluentButtonVariant.DANGER
                } else {
                    FluentButtonVariant.STANDARD
                },
                enabled = session.isMutableZip && session.selectedVirtualPaths.isNotEmpty() && activeOp == null,
                onClick = {
                    onFocusPane()
                    showDeleteConfirmDialog = true
                },
                modifier = Modifier.testTag("archive_delete_btn"),
            )

            FluentButton(
                label = "测试",
                leadingIcon = FluentIcon.Shield,
                variant = FluentButtonVariant.STANDARD,
                enabled = session.listing != null && activeOp == null,
                onClick = {
                    onFocusPane()
                    runIntegrityTest()
                },
                modifier = Modifier.testTag("archive_test_btn"),
            )

            FluentButton(
                label = "双栏对照",
                leadingIcon = FluentIcon.SplitPane,
                variant = FluentButtonVariant.STANDARD,
                onClick = {
                    onFocusPane()
                    onOpenSideBySide()
                },
                modifier = Modifier.testTag("archive_side_by_side_btn"),
            )

            FluentIconButton(
                icon = FluentIcon.Refresh,
                contentDescription = "刷新归档内容",
                onClick = {
                    onFocusPane()
                    onUpdateSession { it.copy(reloadToken = it.reloadToken + 1) }
                },
                modifier = Modifier.testTag("archive_refresh_btn"),
            )
        }

        FluentHorizontalDivider()

        // 2. Virtual Breadcrumb & Format Status Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.layerChrome)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FluentIconButton(
                icon = FluentIcon.ArrowUp,
                contentDescription = "压缩包内上一级",
                enabled = session.virtualDir.isNotEmpty(),
                buttonSize = 26.dp,
                iconSize = 14.dp,
                onClick = {
                    onFocusPane()
                    val parentVirtual = session.virtualDir.substringBeforeLast('/', "")
                    onUpdateSession { it.copy(virtualDir = parentVirtual, selectedVirtualPaths = emptySet()) }
                },
                modifier = Modifier.testTag("archive_up_btn"),
            )

            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FluentFileBadgeIcon(category = FileIconCategory.ARCHIVE, size = 16.dp)
                BasicText(
                    text = session.archiveName,
                    style = typography.captionStrong.copy(
                        color = if (session.virtualDir.isEmpty()) colors.textPrimary else colors.accent,
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(FluentTokens.CornerSmall))
                        .clickable {
                            onFocusPane()
                            onUpdateSession { it.copy(virtualDir = "", selectedVirtualPaths = emptySet()) }
                        }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
                if (session.virtualDir.isNotEmpty()) {
                    val segs = session.virtualDir.split('/').filter { it.isNotEmpty() }
                    var acc = ""
                    segs.forEachIndexed { idx, seg ->
                        acc = if (acc.isEmpty()) seg else "$acc/$seg"
                        val targetAcc = acc
                        FluentGlyph(FluentIcon.ChevronRight, colors.textSecondary, size = 12.dp)
                        BasicText(
                            text = seg,
                            style = (if (idx == segs.lastIndex) typography.captionStrong else typography.caption).copy(
                                color = if (idx == segs.lastIndex) colors.textPrimary else colors.accent,
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(FluentTokens.CornerSmall))
                                .clickable {
                                    onFocusPane()
                                    onUpdateSession { it.copy(virtualDir = targetAcc, selectedVirtualPaths = emptySet()) }
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            FluentBadge(
                text = session.format.label,
                background = colors.accentSubtle,
                foreground = colors.accent,
            )
            if (session.isMutableZip) {
                FluentBadge(
                    text = "可编辑",
                    background = colors.accentSubtle,
                    foreground = colors.accent,
                )
            } else {
                FluentBadge(
                    text = "只读浏览",
                    background = colors.subtleHover,
                    foreground = colors.textSecondary,
                )
            }
            if (session.listing?.isEncrypted == true || session.passwordPromptRequired) {
                FluentBadge(
                    text = "已加密",
                    background = colors.shizukuBadgeBg,
                    foreground = colors.shizukuBadgeFg,
                )
            }
            if (session.listing?.isSplitArchive == true) {
                FluentBadge(
                    text = "分卷 (${session.listing.splitVolumeCount})",
                    background = colors.rootBadgeBg,
                    foreground = colors.rootBadgeFg,
                )
            }
        }

        // 3. Inline Password Unlock Bar (shown whenever encrypted archive detected or password requested)
        if (session.passwordPromptRequired || session.listing?.isEncrypted == true) {
            FluentHorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.layerSubChrome)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FluentGlyph(FluentIcon.Shield, colors.shizukuBadgeFg, size = 15.dp)
                BasicText(
                    text = "密码",
                    style = typography.captionStrong.copy(color = colors.textPrimary),
                )
                FluentTextBox(
                    value = passwordInput,
                    onValueChange = {
                        passwordInput = it
                        opError = null
                    },
                    placeholder = "输入压缩包密码以解锁 / 解压 / 测试",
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
                FluentButton(
                    label = "解锁目录",
                    variant = FluentButtonVariant.ACCENT,
                    enabled = passwordInput.isNotEmpty() && !session.isLoading,
                    onClick = {
                        onUpdateSession {
                            it.copy(
                                password = passwordInput,
                                reloadToken = it.reloadToken + 1,
                            )
                        }
                    },
                    modifier = Modifier.testTag("archive_unlock_btn"),
                )
            }
        }

        // 4. Inline Active Progress / Error / Test Report Banners
        if (activeOp != null) {
            val opLabel = when (activeOp) {
                ActiveArchiveOp.EXTRACT -> "正在解压"
                ActiveArchiveOp.ADD -> "正在添加到 ZIP"
                ActiveArchiveOp.DELETE -> "正在从 ZIP 删除"
                ActiveArchiveOp.TEST -> "正在校验完整性"
                null -> ""
            }
            val p = opProgress
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.accentSubtle)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicText(
                    text = if (p != null) {
                        val totalText = if (p.totalEntries > 0) "/${p.totalEntries}" else ""
                        "$opLabel (${p.processedEntries}$totalText 项 · ${PathFormat.formatBytes(p.processedBytes)}): ${p.currentEntry}"
                    } else {
                        "$opLabel..."
                    },
                    style = typography.monoCaption.copy(color = colors.accent),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                FluentButton(
                    label = "取消",
                    variant = FluentButtonVariant.DANGER,
                    onClick = { cancelFlag.set(true) },
                )
            }
        }

        opError?.let { err ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.dangerBg)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicText(
                    text = err,
                    style = typography.caption.copy(color = colors.dangerFg),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("archive_extract_error"),
                )
                FluentIconButton(
                    icon = FluentIcon.Dismiss,
                    contentDescription = "关闭提示",
                    buttonSize = 24.dp,
                    iconSize = 12.dp,
                    onClick = { opError = null },
                )
            }
        }

        testReport?.let { rep ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (rep.ok) colors.accentSubtle else colors.dangerBg)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FluentGlyph(
                    icon = if (rep.ok) FluentIcon.Check else FluentIcon.Info,
                    tint = if (rep.ok) colors.accent else colors.dangerFg,
                    size = 15.dp,
                )
                BasicText(
                    text = rep.summary,
                    style = typography.caption.copy(color = if (rep.ok) colors.textPrimary else colors.dangerFg),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("archive_test_result"),
                )
                FluentIconButton(
                    icon = FluentIcon.Dismiss,
                    contentDescription = "关闭测试结果",
                    buttonSize = 24.dp,
                    iconSize = 12.dp,
                    onClick = { testReport = null },
                )
            }
        }

        FluentHorizontalDivider()

        // 5. Bandizip-Style Multi-Column Sortable & Resizable Table
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            val viewportWidthDp = maxWidth.value
            val fixedColsSum = 44f + colWidths.compressedDp + colWidths.originalDp +
                colWidths.typeDp + colWidths.modifiedDp + colWidths.ratioDp + 24f
            val effectiveNameDp = maxOf(colWidths.nameDp, viewportWidthDp - fixedColsSum).coerceAtLeast(180f)
            val totalTableWidthDp = fixedColsSum + effectiveNameDp

            val allSelected = visibleNodes.isNotEmpty() &&
                visibleNodes.all { it.virtualPath in session.selectedVirtualPaths }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(hScrollState),
            ) {
                // Table Header Row
                Row(
                    modifier = Modifier
                        .width(totalTableWidthDp.dp)
                        .height(34.dp)
                        .background(colors.layerSubChrome)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.width(36.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        FluentCheckbox(
                            checked = allSelected,
                            onToggle = {
                                onFocusPane()
                                onUpdateSession { cur ->
                                    val next = if (allSelected) {
                                        emptySet()
                                    } else {
                                        visibleNodes.mapTo(LinkedHashSet()) { it.virtualPath }
                                    }
                                    cur.copy(selectedVirtualPaths = next)
                                }
                            },
                            contentDescription = if (allSelected) "取消全选归档条目" else "全选归档条目",
                        )
                    }

                    ArchiveSortableHeaderCell(
                        title = "名称",
                        field = ArchiveSortField.NAME,
                        activeField = session.sortField,
                        direction = session.sortDirection,
                        widthDp = effectiveNameDp,
                        alignEnd = false,
                        onClick = { toggleSort(ArchiveSortField.NAME) },
                        onResizeDeltaDp = { delta ->
                            colWidths = colWidths.copy(nameDp = (colWidths.nameDp + delta).coerceIn(180f, 560f))
                        },
                        densityPxPerDp = density.density,
                    )
                    ArchiveSortableHeaderCell(
                        title = "压缩后大小",
                        field = ArchiveSortField.COMPRESSED_SIZE,
                        activeField = session.sortField,
                        direction = session.sortDirection,
                        widthDp = colWidths.compressedDp,
                        alignEnd = true,
                        onClick = { toggleSort(ArchiveSortField.COMPRESSED_SIZE) },
                        onResizeDeltaDp = { delta ->
                            colWidths = colWidths.copy(compressedDp = (colWidths.compressedDp + delta).coerceIn(80f, 180f))
                        },
                        densityPxPerDp = density.density,
                    )
                    ArchiveSortableHeaderCell(
                        title = "原始大小",
                        field = ArchiveSortField.UNCOMPRESSED_SIZE,
                        activeField = session.sortField,
                        direction = session.sortDirection,
                        widthDp = colWidths.originalDp,
                        alignEnd = true,
                        onClick = { toggleSort(ArchiveSortField.UNCOMPRESSED_SIZE) },
                        onResizeDeltaDp = { delta ->
                            colWidths = colWidths.copy(originalDp = (colWidths.originalDp + delta).coerceIn(80f, 180f))
                        },
                        densityPxPerDp = density.density,
                    )
                    ArchiveSortableHeaderCell(
                        title = "类型",
                        field = ArchiveSortField.TYPE,
                        activeField = session.sortField,
                        direction = session.sortDirection,
                        widthDp = colWidths.typeDp,
                        alignEnd = false,
                        onClick = { toggleSort(ArchiveSortField.TYPE) },
                        onResizeDeltaDp = { delta ->
                            colWidths = colWidths.copy(typeDp = (colWidths.typeDp + delta).coerceIn(84f, 200f))
                        },
                        densityPxPerDp = density.density,
                    )
                    ArchiveSortableHeaderCell(
                        title = "修改日期",
                        field = ArchiveSortField.MODIFIED,
                        activeField = session.sortField,
                        direction = session.sortDirection,
                        widthDp = colWidths.modifiedDp,
                        alignEnd = false,
                        onClick = { toggleSort(ArchiveSortField.MODIFIED) },
                        onResizeDeltaDp = { delta ->
                            colWidths = colWidths.copy(modifiedDp = (colWidths.modifiedDp + delta).coerceIn(112f, 220f))
                        },
                        densityPxPerDp = density.density,
                    )
                    ArchiveSortableHeaderCell(
                        title = "压缩率",
                        field = ArchiveSortField.RATIO,
                        activeField = session.sortField,
                        direction = session.sortDirection,
                        widthDp = colWidths.ratioDp,
                        alignEnd = true,
                        onClick = { toggleSort(ArchiveSortField.RATIO) },
                        onResizeDeltaDp = { delta ->
                            colWidths = colWidths.copy(ratioDp = (colWidths.ratioDp + delta).coerceIn(64f, 130f))
                        },
                        densityPxPerDp = density.density,
                        showTrailingHandle = false,
                    )
                }

                FluentHorizontalDivider()

                // Body Area
                Box(
                    modifier = Modifier
                        .width(totalTableWidthDp.dp)
                        .weight(1f),
                ) {
                    when {
                        session.isLoading -> {
                            BasicText(
                                text = "正在解析归档目录结构...",
                                style = typography.body.copy(color = colors.textSecondary),
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                        session.loadError != null -> {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                BasicText(
                                    text = session.loadError,
                                    style = typography.body.copy(color = colors.dangerFg),
                                )
                                FluentButton(
                                    label = "重试读取",
                                    variant = FluentButtonVariant.STANDARD,
                                    onClick = {
                                        onUpdateSession { it.copy(reloadToken = it.reloadToken + 1) }
                                    },
                                )
                            }
                        }
                        visibleNodes.isEmpty() -> {
                            BasicText(
                                text = if (session.filterQuery.isNotBlank()) {
                                    "当前筛选条件下没有匹配的归档条目"
                                } else {
                                    "该压缩包目录为空"
                                },
                                style = typography.body.copy(color = colors.textSecondary),
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                        else -> {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("archive_entry_list"),
                            ) {
                                items(visibleNodes, key = { it.virtualPath }) { node ->
                                    val selected = node.virtualPath in session.selectedVirtualPaths
                                    val rowBg = if (selected) colors.subtleSelected else Color.Transparent

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(38.dp)
                                            .testTag("archive_row_${node.name}")
                                            .background(rowBg)
                                            .then(
                                                if (isDesktopInteraction && onStartArchiveDrag != null) {
                                                    Modifier.pointerInput(node.virtualPath, mouseDragSlopPx) {
                                                        awaitEachGesture {
                                                            val down = awaitFirstDown(requireUnconsumed = false)
                                                            if (!PointerInputGuards.shouldStartMouseOrStylusPrimaryDrag(down.type, currentEvent)) {
                                                                return@awaitEachGesture
                                                            }
                                                            val start = down.position
                                                            while (true) {
                                                                val event = awaitPointerEvent()
                                                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                                                if (!change.pressed) break
                                                                val dx = change.position.x - start.x
                                                                val dy = change.position.y - start.y
                                                                if (dx * dx + dy * dy >= mouseDragSlopPx * mouseDragSlopPx) {
                                                                    change.consume()
                                                                    startDragForNodes(node)
                                                                    break
                                                                }
                                                            }
                                                        }
                                                    }
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .combinedClickable(
                                                onClick = {
                                                    onFocusPane()
                                                    if (isDesktopInteraction) {
                                                        val now = SystemClock.uptimeMillis()
                                                        if (lastClickPath == node.virtualPath && (now - lastClickMs) <= 380L) {
                                                            lastClickPath = null
                                                            openVirtualNode(node)
                                                        } else {
                                                            lastClickPath = node.virtualPath
                                                            lastClickMs = now
                                                            onUpdateSession { it.copy(selectedVirtualPaths = setOf(node.virtualPath)) }
                                                        }
                                                    } else {
                                                        openVirtualNode(node)
                                                    }
                                                },
                                                onLongClick = {
                                                    onFocusPane()
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    if (!startDragForNodes(node)) {
                                                        onUpdateSession { cur ->
                                                            cur.copy(selectedVirtualPaths = cur.selectedVirtualPaths + node.virtualPath)
                                                        }
                                                    }
                                                },
                                            )
                                            .padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier.width(36.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            FluentCheckbox(
                                                checked = selected,
                                                onToggle = {
                                                    onFocusPane()
                                                    onUpdateSession { cur ->
                                                        val next = if (selected) {
                                                            cur.selectedVirtualPaths - node.virtualPath
                                                        } else {
                                                            cur.selectedVirtualPaths + node.virtualPath
                                                        }
                                                        cur.copy(selectedVirtualPaths = next)
                                                    }
                                                },
                                                contentDescription = "选择 ${node.name}",
                                            )
                                        }

                                        // 名称列
                                        Row(
                                            modifier = Modifier
                                                .width(effectiveNameDp.dp)
                                                .padding(end = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            FluentFileBadgeIcon(
                                                category = node.iconCategory,
                                                size = 18.dp,
                                            )
                                            BasicText(
                                                text = node.name,
                                                style = typography.body.copy(color = colors.textPrimary),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            if (node.isEncrypted) {
                                                FluentBadge(
                                                    text = "加密",
                                                    background = colors.shizukuBadgeBg,
                                                    foreground = colors.shizukuBadgeFg,
                                                )
                                            }
                                        }

                                        // 压缩后大小列
                                        BasicText(
                                            text = ArchiveMetadataFormatter.formatSize(node.compressedBytes),
                                            style = typography.monoCaption.copy(
                                                color = colors.textSecondary,
                                                textAlign = TextAlign.End,
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .width(colWidths.compressedDp.dp)
                                                .padding(horizontal = 6.dp),
                                        )

                                        // 原始大小列
                                        BasicText(
                                            text = if (node.isDirectory && node.sizeBytes == 0L && node.childCount == 0) {
                                                "—"
                                            } else {
                                                ArchiveMetadataFormatter.formatSize(node.sizeBytes)
                                            },
                                            style = typography.monoCaption.copy(
                                                color = colors.textSecondary,
                                                textAlign = TextAlign.End,
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .width(colWidths.originalDp.dp)
                                                .padding(horizontal = 6.dp),
                                        )

                                        // 类型列
                                        BasicText(
                                            text = node.typeLabel,
                                            style = typography.caption.copy(color = colors.textSecondary),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .width(colWidths.typeDp.dp)
                                                .padding(horizontal = 6.dp),
                                        )

                                        // 修改日期列
                                        BasicText(
                                            text = node.modifiedLabel,
                                            style = typography.monoCaption.copy(color = colors.textSecondary),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .width(colWidths.modifiedDp.dp)
                                                .padding(horizontal = 6.dp),
                                        )

                                        // 压缩率列
                                        BasicText(
                                            text = node.compressionRatioLabel,
                                            style = typography.monoCaption.copy(
                                                color = colors.textSecondary,
                                                textAlign = TextAlign.End,
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .width(colWidths.ratioDp.dp)
                                                .padding(horizontal = 6.dp),
                                        )
                                    }
                                    FluentHorizontalDivider()
                                }
                            }
                        }
                    }
                }
            }
        }

        FluentHorizontalDivider()

        // 6. Bandizip-Style Bottom Summary Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.layerChrome)
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag("archive_status_footer"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val origTotal = session.listing?.totalUncompressedBytes ?: -1L
            val summaryText = buildString {
                append("文件: $totalFileCount, 文件夹: $totalDirCount")
                append(", 压缩包大小: ${ArchiveMetadataFormatter.formatSize(session.archiveFileSizeBytes)}")
                if (origTotal >= 0L) {
                    append(", 原始总大小: ${ArchiveMetadataFormatter.formatSize(origTotal)}")
                }
                if (session.selectedVirtualPaths.isNotEmpty()) {
                    append(" · 已选 ${session.selectedVirtualPaths.size} 项")
                }
            }
            BasicText(
                text = summaryText,
                style = typography.caption.copy(color = colors.textSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!session.isMutableZip) {
                val roReason = when {
                    session.isReadOnlyMount -> "只读挂载"
                    session.listing?.isSplitArchive == true -> "分卷压缩包为只读"
                    else -> "仅 .zip 支持增删，当前格式为只读浏览"
                }
                BasicText(
                    text = roReason,
                    style = typography.micro.copy(color = colors.textSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    // ---- Modal Sub-Dialogs ----

    if (showExtractDialog) {
        ArchiveExtractOptionsDialog(
            archiveName = session.archiveName,
            defaultTargetDir = defaultExtractDir,
            selectedCount = session.selectedVirtualPaths.size,
            initialOnlySelected = extractDialogOnlySelected && session.selectedVirtualPaths.isNotEmpty(),
            currentVirtualDir = session.virtualDir,
            isEncrypted = session.passwordPromptRequired || session.listing?.isEncrypted == true,
            initialPassword = passwordInput,
            onDismiss = { showExtractDialog = false },
            onConfirm = { targetDir, onlySelected, stripDir, pwd ->
                showExtractDialog = false
                if (pwd != null) passwordInput = pwd
                runExtract(
                    targetDir = targetDir,
                    onlySelected = onlySelected,
                    stripCurrentDir = stripDir,
                    pwdOverride = pwd,
                )
            },
        )
    }

    if (showAddPickerDialog) {
        ArchiveAddFilesDialog(
            archivePath = session.archivePath,
            archiveName = session.archiveName,
            archiveBackend = session.archiveBackend,
            targetVirtualDir = session.virtualDir,
            resolveOps = resolveOps,
            onDismiss = { showAddPickerDialog = false },
            onConfirmAdd = { selectedSources, options ->
                showAddPickerDialog = false
                runAddEntries(selectedSources, options)
            },
        )
    }

    if (showDeleteConfirmDialog) {
        val count = session.selectedVirtualPaths.size
        val preview = session.selectedVirtualPaths.take(6).joinToString("\n") { "• /$it" } +
            if (count > 6) "\n... 等共 $count 项" else ""
        FluentDialog(
            title = "从压缩包删除条目 ($count 项)",
            warningBanner = "将原子重写 ${session.archiveName} 并永久移除以下条目（操作失败时自动保留原压缩包）：",
            confirmLabel = "确认删除",
            confirmVariant = FluentButtonVariant.DANGER,
            onConfirm = {
                showDeleteConfirmDialog = false
                runDeleteSelected()
            },
            dismissLabel = "取消",
            onDismissRequest = { showDeleteConfirmDialog = false },
            minWidth = 420.dp,
            maxWidth = 560.dp,
        ) {
            BasicText(
                text = preview,
                style = typography.monoCaption.copy(color = colors.textPrimary),
            )
        }
    }
}

@Composable
private fun ArchiveSortableHeaderCell(
    title: String,
    field: ArchiveSortField,
    activeField: ArchiveSortField,
    direction: SortDirection,
    widthDp: Float,
    alignEnd: Boolean,
    onClick: () -> Unit,
    onResizeDeltaDp: (Float) -> Unit,
    densityPxPerDp: Float,
    showTrailingHandle: Boolean = true,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val isActive = activeField == field
    val arrow = if (!isActive) "" else if (direction == SortDirection.ASC) " ▲" else " ▼"

    Row(
        modifier = Modifier
            .width(widthDp.dp)
            .fillMaxHeight()
            .testTag("archive_col_${field.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clickable(onClick = onClick)
                .padding(horizontal = 6.dp),
            contentAlignment = if (alignEnd) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            BasicText(
                text = "$title$arrow",
                style = (if (isActive) typography.captionStrong else typography.caption).copy(
                    color = if (isActive) colors.accent else colors.textSecondary,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showTrailingHandle) {
            Box(
                modifier = Modifier
                    .width(8.dp)
                    .fillMaxHeight()
                    .pointerInput(field, densityPxPerDp) {
                        detectHorizontalDragGestures { change, dragAmountPx ->
                            change.consume()
                            onResizeDeltaDp(dragAmountPx / densityPxPerDp.coerceAtLeast(1f))
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(16.dp)
                        .background(colors.strokeDefault),
                )
            }
        }
    }
}

@Composable
private fun ArchiveExtractOptionsDialog(
    archiveName: String,
    defaultTargetDir: String,
    selectedCount: Int,
    initialOnlySelected: Boolean,
    currentVirtualDir: String,
    isEncrypted: Boolean,
    initialPassword: String,
    onDismiss: () -> Unit,
    onConfirm: (targetDir: String, onlySelected: Boolean, stripCurrentDir: Boolean, password: String?) -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    var targetDir by remember { mutableStateOf(defaultTargetDir) }
    var onlySelected by remember { mutableStateOf(initialOnlySelected) }
    var stripCurrentDir by remember { mutableStateOf(true) }
    var pwd by remember { mutableStateOf(initialPassword) }
    var showPwd by remember { mutableStateOf(false) }

    FluentDialog(
        title = "解压选项 · $archiveName",
        confirmLabel = if (onlySelected) "解压所选 ($selectedCount)" else "开始解压",
        confirmVariant = FluentButtonVariant.ACCENT,
        confirmEnabled = targetDir.isNotBlank() && (!onlySelected || selectedCount > 0),
        onConfirm = {
            onConfirm(targetDir.trim(), onlySelected, stripCurrentDir, pwd.ifEmpty { null })
        },
        dismissLabel = "取消",
        onDismissRequest = onDismiss,
        minWidth = 460.dp,
        maxWidth = 620.dp,
    ) {
        BasicText("解压目标路径", style = typography.captionStrong.copy(color = colors.textPrimary))
        FluentTextBox(
            value = targetDir,
            onValueChange = { targetDir = it },
            placeholder = "/storage/emulated/0/Download/extracted",
            monospace = true,
            modifier = Modifier.fillMaxWidth(),
            inputModifier = Modifier.testTag("archive_extract_dialog_target"),
        )

        if (selectedCount > 0) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FluentButton(
                    label = "全部条目",
                    active = !onlySelected,
                    onClick = { onlySelected = false },
                )
                FluentButton(
                    label = "仅选中条目 ($selectedCount)",
                    active = onlySelected,
                    onClick = { onlySelected = true },
                )
            }
        }

        if (onlySelected && currentVirtualDir.isNotEmpty()) {
            Row(
                modifier = Modifier.clickable { stripCurrentDir = !stripCurrentDir },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FluentCheckbox(
                    checked = stripCurrentDir,
                    onToggle = { stripCurrentDir = !stripCurrentDir },
                    contentDescription = "剥离当前虚拟目录前缀",
                )
                BasicText(
                    text = "剥离当前子目录前缀 (/$currentVirtualDir/) 直接解压到目标目录",
                    style = typography.caption.copy(color = colors.textSecondary),
                )
            }
        }

        if (isEncrypted) {
            BasicText("解压密码", style = typography.captionStrong.copy(color = colors.textPrimary))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FluentTextBox(
                    value = pwd,
                    onValueChange = { pwd = it },
                    placeholder = "输入解压密码",
                    monospace = true,
                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.weight(1f),
                )
                FluentButton(
                    label = if (showPwd) "隐藏" else "显示",
                    onClick = { showPwd = !showPwd },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArchiveAddFilesDialog(
    archivePath: String,
    archiveName: String,
    archiveBackend: AccessBackend,
    targetVirtualDir: String,
    resolveOps: (AccessBackend) -> PosixOpsAdapter,
    onDismiss: () -> Unit,
    onConfirmAdd: (sourcePaths: List<String>, options: ArchiveCreateOptions) -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val normArchive = remember(archivePath) { PathFormat.normalizePosixPath(archivePath) }

    var browseDir by remember(archivePath) { mutableStateOf(PathFormat.parentPath(normArchive)) }
    var items by remember { mutableStateOf<List<PickerFileItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }

    var compressionLevel by remember { mutableStateOf(ArchiveCompressionLevel.NORMAL) }
    var usePassword by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var encryption by remember { mutableStateOf(ZipEncryptionType.AES_256) }

    LaunchedEffect(browseDir, archiveBackend) {
        isLoading = true
        loadError = null
        val res = withContext(Dispatchers.IO) {
            runCatching {
                val ops = resolveOps(archiveBackend)
                val children = ops.listChildren(browseDir)
                children.mapNotNull { childPath ->
                    val normChild = PathFormat.normalizePosixPath(childPath)
                    if (normChild == normArchive) return@mapNotNull null
                    val name = PathFormat.fileName(normChild)
                    if (name.startsWith(".fts-")) return@mapNotNull null
                    val isDir = ops.isDirectoryNoFollow(normChild)
                    val sz = if (isDir) 0L else (ops.fileSizeNoFollow(normChild) ?: 0L)
                    PickerFileItem(path = normChild, name = name, isDirectory = isDir, sizeBytes = sz)
                }.sortedWith(
                    compareBy<PickerFileItem> { !it.isDirectory }
                        .thenComparator { a, b -> PathFormat.naturalCompare(a.name, b.name) },
                )
            }
        }
        res.onSuccess { list ->
            items = list
        }.onFailure { err ->
            loadError = err.message ?: "无法读取目录"
            items = emptyList()
        }
        isLoading = false
    }

    val passwordValid = !usePassword || (password.isNotEmpty() && password == confirmPassword)
    val targetLocLabel = if (targetVirtualDir.isEmpty()) "压缩包根目录 /" else "/$targetVirtualDir"

    FluentDialog(
        title = "添加文件到 $archiveName",
        confirmLabel = "添加 (${selectedPaths.size} 项)",
        confirmVariant = FluentButtonVariant.ACCENT,
        confirmEnabled = selectedPaths.isNotEmpty() && passwordValid,
        onConfirm = {
            val opts = ArchiveCreateOptions(
                compressionLevel = compressionLevel,
                password = if (usePassword) password else null,
                zipEncryption = if (usePassword) encryption else ZipEncryptionType.NONE,
            )
            onConfirmAdd(selectedPaths.toList(), opts)
        },
        dismissLabel = "取消",
        onDismissRequest = onDismiss,
        minWidth = 520.dp,
        maxWidth = 720.dp,
    ) {
        BasicText(
            text = "写入位置: $targetLocLabel",
            style = typography.caption.copy(color = colors.accent),
        )

        // Browser navigation row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FluentButton(
                label = "上一级",
                leadingIcon = FluentIcon.ArrowUp,
                enabled = PathFormat.canGoUp(browseDir),
                onClick = { browseDir = PathFormat.parentPath(browseDir) },
            )
            BasicText(
                text = browseDir,
                style = typography.monoCaption.copy(color = colors.textPrimary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        // File list box
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                .background(colors.layerContent)
                .border(FluentTokens.StrokeWidth, colors.strokeDefault, RoundedCornerShape(FluentTokens.CornerMedium)),
        ) {
            when {
                isLoading -> BasicText(
                    text = "正在加载目录...",
                    style = typography.caption.copy(color = colors.textSecondary),
                    modifier = Modifier.align(Alignment.Center),
                )
                loadError != null -> BasicText(
                    text = loadError.orEmpty(),
                    style = typography.caption.copy(color = colors.dangerFg),
                    modifier = Modifier.align(Alignment.Center),
                )
                items.isEmpty() -> BasicText(
                    text = "当前目录没有可添加的文件",
                    style = typography.caption.copy(color = colors.textSecondary),
                    modifier = Modifier.align(Alignment.Center),
                )
                else -> {
                    LazyColumn(modifier = Modifier.fillMaxSize().testTag("archive_add_picker_list")) {
                        items(items, key = { it.path }) { item ->
                            val checked = item.path in selectedPaths
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (item.isDirectory) {
                                            browseDir = item.path
                                        } else {
                                            selectedPaths = if (checked) selectedPaths - item.path else selectedPaths + item.path
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FluentCheckbox(
                                    checked = checked,
                                    onToggle = {
                                        selectedPaths = if (checked) selectedPaths - item.path else selectedPaths + item.path
                                    },
                                    contentDescription = "选择 ${item.name}",
                                )
                                FluentFileBadgeIcon(
                                    category = ArchiveMetadataFormatter.inferIconCategory(item.name, item.isDirectory),
                                    size = 17.dp,
                                )
                                BasicText(
                                    text = item.name,
                                    style = typography.body.copy(color = colors.textPrimary),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                BasicText(
                                    text = if (item.isDirectory) "文件夹" else PathFormat.formatBytes(item.sizeBytes),
                                    style = typography.monoCaption.copy(color = colors.textSecondary),
                                )
                            }
                            FluentHorizontalDivider()
                        }
                    }
                }
            }
        }

        // Compression level
        BasicText("压缩级别", style = typography.captionStrong.copy(color = colors.textPrimary))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ArchiveCompressionLevel.entries.forEach { lvl ->
                FluentButton(
                    label = lvl.label,
                    active = compressionLevel == lvl,
                    onClick = { compressionLevel = lvl },
                )
            }
        }

        // Optional password for newly added entries
        Row(
            modifier = Modifier.clickable { usePassword = !usePassword },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FluentCheckbox(
                checked = usePassword,
                onToggle = { usePassword = !usePassword },
                contentDescription = "使用密码加密新增条目",
            )
            BasicText("对新增条目使用密码加密", style = typography.captionStrong.copy(color = colors.textPrimary))
        }

        if (usePassword) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(ZipEncryptionType.AES_256, ZipEncryptionType.ZIP_STANDARD).forEach { enc ->
                    FluentButton(
                        label = enc.label,
                        active = encryption == enc,
                        onClick = { encryption = enc },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FluentTextBox(
                    value = password,
                    onValueChange = { password = it },
                    placeholder = "输入密码",
                    monospace = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.weight(1f),
                )
                FluentButton(
                    label = if (showPassword) "隐藏" else "显示",
                    onClick = { showPassword = !showPassword },
                )
            }
            FluentTextBox(
                value = confirmPassword,
                onValueChange = { confirmPassword = it },
                placeholder = "重新输入密码",
                monospace = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            if (password.isNotEmpty() && confirmPassword.isNotEmpty() && password != confirmPassword) {
                BasicText(
                    text = "两次输入的密码不一致",
                    style = typography.caption.copy(color = colors.dangerFg),
                )
            }
        }
    }
}
