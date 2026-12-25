package io.github.eltancex.ftsfilemanager.ui.fluent2

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.diagnostics.DiagnosticErrorSnapshot
import io.github.eltancex.ftsfilemanager.privileged.ConnectionPhase
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedConnectionsState
import io.github.eltancex.ftsfilemanager.vfs.RightPaneMode
import io.github.eltancex.ftsfilemanager.vfs.SortDirection
import io.github.eltancex.ftsfilemanager.vfs.SortField
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode

@Composable
fun FluentCommandBar(
    hasSelection: Boolean,
    singleSelection: Boolean,
    singleFileSelection: Boolean = false,
    clipboardCount: Int,
    isReadOnlyMount: Boolean,
    isArchiveView: Boolean = false,
    sortField: SortField,
    sortDirection: SortDirection,
    viewMode: ViewLayoutMode,
    showHidden: Boolean,
    rightPaneMode: RightPaneMode,
    lastActiveRightPaneMode: RightPaneMode = RightPaneMode.DETAILS,
    canShowDetailsToggle: Boolean,
    privilegedState: PrivilegedConnectionsState,
    onCreateFolder: () -> Unit,
    onCreateFile: () -> Unit,
    onCreateSymlink: () -> Unit,
    onCut: () -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onOpenProperties: () -> Unit,
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    undoDescription: String = "撤销 (Ctrl+Z)",
    redoDescription: String = "重做 (Ctrl+Y)",
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    onOpenRecursiveSearch: () -> Unit = {},
    onOpenBatchRename: () -> Unit = {},
    onOpenCreateArchive: () -> Unit = {},
    onOpenChecksum: () -> Unit = {},
    onOpenFileViewer: () -> Unit = {},
    onOpenHexEditor: () -> Unit = {},
    onOpenAppExtractor: () -> Unit = {},
    onOpenCreateShortcut: () -> Unit = {},
    hasActiveTerminal: Boolean = false,
    runningTerminalCount: Int = 0,
    onOpenTerminalHere: () -> Unit = {},
    onSelectSortField: (SortField) -> Unit,
    onToggleSortDirection: () -> Unit,
    onSelectViewMode: (ViewLayoutMode) -> Unit,
    onToggleHidden: () -> Unit,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onClearSelection: () -> Unit = {},
    onCopyCurrentPath: () -> Unit,
    onOpenNewWindow: () -> Unit = {},
    onToggleDetailsPane: () -> Unit,
    onTogglePreviewPane: () -> Unit = {},
    onToggleRightPane: () -> Unit = onToggleDetailsPane,
    onConnectRoot: () -> Unit,
    onDisconnectRoot: () -> Unit,
    onConnectShizuku: () -> Unit,
    onDisconnectShizuku: () -> Unit,
    onOpenErrorReport: ((DiagnosticErrorSnapshot?) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    var newMenuOpen by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var viewMenuOpen by remember { mutableStateOf(false) }
    var overflowMenuOpen by remember { mutableStateOf(false) }
    var privilegedMenuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.layerSubChrome)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // + 新建 Dropdown
            Box {
                FluentButton(
                    label = "新建",
                    leadingIcon = FluentIcon.Add,
                    trailingChevron = true,
                    variant = FluentButtonVariant.STANDARD,
                    enabled = !isReadOnlyMount && !isArchiveView,
                    onClick = { newMenuOpen = true },
                    modifier = Modifier.testTag("cmd_new"),
                )
                FluentMenuFlyout(
                    expanded = newMenuOpen,
                    onDismissRequest = { newMenuOpen = false },
                    entries = listOf(
                        FluentMenuEntry(
                            id = "new_folder",
                            label = "新建文件夹",
                            icon = FluentIcon.FolderAdd,
                            shortcut = "Ctrl+Shift+N",
                            onClick = onCreateFolder,
                        ),
                        FluentMenuEntry(
                            id = "new_file",
                            label = "新建空文件",
                            icon = FluentIcon.FileAdd,
                            onClick = onCreateFile,
                        ),
                        FluentMenuEntry(
                            id = "new_symlink",
                            label = "新建符号链接",
                            icon = FluentIcon.Terminal,
                            onClick = onCreateSymlink,
                        ),
                    ),
                )
            }

            FluentVerticalDivider(height = 20.dp, modifier = Modifier.padding(horizontal = 4.dp))

            // Selection / Clipboard actions
            FluentIconButton(
                icon = FluentIcon.Cut,
                contentDescription = "剪切",
                enabled = hasSelection && !isReadOnlyMount && !isArchiveView,
                onClick = onCut,
                modifier = Modifier.testTag("cmd_cut"),
            )
            FluentIconButton(
                icon = FluentIcon.Copy,
                contentDescription = "复制",
                enabled = hasSelection,
                onClick = onCopy,
                modifier = Modifier.testTag("cmd_copy"),
            )
            FluentIconButton(
                icon = FluentIcon.Paste,
                contentDescription = "粘贴",
                enabled = clipboardCount > 0 && !isReadOnlyMount,
                badgeCount = clipboardCount,
                onClick = onPaste,
                modifier = Modifier.testTag("cmd_paste"),
            )
            FluentIconButton(
                icon = FluentIcon.Rename,
                contentDescription = "重命名",
                enabled = singleSelection && !isReadOnlyMount && !isArchiveView,
                onClick = onRename,
                modifier = Modifier.testTag("cmd_rename"),
            )
            FluentIconButton(
                icon = FluentIcon.Delete,
                contentDescription = "删除",
                enabled = hasSelection && !isReadOnlyMount && !isArchiveView,
                danger = hasSelection && !isReadOnlyMount && !isArchiveView,
                onClick = onDelete,
                modifier = Modifier.testTag("cmd_delete"),
            )
            FluentIconButton(
                icon = FluentIcon.Info,
                contentDescription = if (singleSelection) "属性与权限" else "属性与总大小",
                enabled = hasSelection && !isArchiveView,
                onClick = onOpenProperties,
                modifier = Modifier.testTag("cmd_properties"),
            )

            FluentVerticalDivider(height = 20.dp, modifier = Modifier.padding(horizontal = 4.dp))

            FluentIconButton(
                icon = FluentIcon.Undo,
                contentDescription = undoDescription,
                enabled = canUndo,
                onClick = onUndo,
                modifier = Modifier.testTag("cmd_undo"),
            )
            FluentIconButton(
                icon = FluentIcon.Redo,
                contentDescription = redoDescription,
                enabled = canRedo,
                onClick = onRedo,
                modifier = Modifier.testTag("cmd_redo"),
            )

            FluentVerticalDivider(height = 20.dp, modifier = Modifier.padding(horizontal = 4.dp))

            // Sort Dropdown
            Box {
                FluentButton(
                    label = "排序: ${sortField.label}",
                    leadingIcon = FluentIcon.Sort,
                    trailingChevron = true,
                    onClick = { sortMenuOpen = true },
                    modifier = Modifier.testTag("cmd_sort"),
                )
                FluentMenuFlyout(
                    expanded = sortMenuOpen,
                    onDismissRequest = { sortMenuOpen = false },
                    entries = SortField.entries.map { field ->
                        FluentMenuEntry(
                            id = "sort_${field.name}",
                            label = field.label,
                            checked = field == sortField,
                            onClick = { onSelectSortField(field) },
                        )
                    } + listOf(
                        FluentMenuEntry.divider("sort_div"),
                        FluentMenuEntry(
                            id = "sort_asc",
                            label = "升序 (A→Z)",
                            checked = sortDirection == SortDirection.ASC,
                            onClick = { if (sortDirection != SortDirection.ASC) onToggleSortDirection() },
                        ),
                        FluentMenuEntry(
                            id = "sort_desc",
                            label = "降序 (Z→A)",
                            checked = sortDirection == SortDirection.DESC,
                            onClick = { if (sortDirection != SortDirection.DESC) onToggleSortDirection() },
                        ),
                    ),
                )
            }

            // View Mode Dropdown
            Box {
                val viewIcon = when (viewMode) {
                    ViewLayoutMode.DETAILS -> FluentIcon.ViewDetails
                    ViewLayoutMode.COMPACT -> FluentIcon.ViewCompact
                    ViewLayoutMode.GRID -> FluentIcon.ViewGrid
                }
                FluentButton(
                    label = "视图",
                    leadingIcon = viewIcon,
                    trailingChevron = true,
                    onClick = { viewMenuOpen = true },
                    modifier = Modifier.testTag("cmd_view"),
                )
                FluentMenuFlyout(
                    expanded = viewMenuOpen,
                    onDismissRequest = { viewMenuOpen = false },
                    minWidth = 228.dp,
                    entries = listOf(
                        FluentMenuEntry(
                            id = "view_details",
                            label = ViewLayoutMode.DETAILS.label,
                            icon = FluentIcon.ViewDetails,
                            checked = viewMode == ViewLayoutMode.DETAILS,
                            onClick = { onSelectViewMode(ViewLayoutMode.DETAILS) },
                        ),
                        FluentMenuEntry(
                            id = "view_compact",
                            label = ViewLayoutMode.COMPACT.label,
                            icon = FluentIcon.ViewCompact,
                            checked = viewMode == ViewLayoutMode.COMPACT,
                            onClick = { onSelectViewMode(ViewLayoutMode.COMPACT) },
                        ),
                        FluentMenuEntry(
                            id = "view_grid",
                            label = ViewLayoutMode.GRID.label,
                            icon = FluentIcon.ViewGrid,
                            checked = viewMode == ViewLayoutMode.GRID,
                            onClick = { onSelectViewMode(ViewLayoutMode.GRID) },
                        ),
                        FluentMenuEntry.divider("view_panes_div"),
                        FluentMenuEntry(
                            id = "view_details_pane",
                            label = "详细信息窗格",
                            icon = FluentIcon.PanelRightDetails,
                            shortcut = "Alt+Shift+P",
                            checked = rightPaneMode == RightPaneMode.DETAILS,
                            enabled = canShowDetailsToggle,
                            onClick = onToggleDetailsPane,
                        ),
                        FluentMenuEntry(
                            id = "view_preview_pane",
                            label = "预览窗格",
                            icon = FluentIcon.PanelRightPreview,
                            shortcut = "Alt+P",
                            checked = rightPaneMode == RightPaneMode.PREVIEW,
                            enabled = canShowDetailsToggle,
                            onClick = onTogglePreviewPane,
                        ),
                        FluentMenuEntry.divider("view_div"),
                        FluentMenuEntry(
                            id = "toggle_hidden_menu",
                            label = "显示隐藏文件 (.*)",
                            shortcut = "Ctrl+H",
                            checked = showHidden,
                            onClick = onToggleHidden,
                        ),
                    ),
                )
            }

            FluentButton(
                label = "隐藏项",
                leadingIcon = if (showHidden) FluentIcon.Eye else FluentIcon.EyeOff,
                active = showHidden,
                onClick = onToggleHidden,
                modifier = Modifier.testTag("cmd_hidden"),
            )

            FluentIconButton(
                icon = FluentIcon.Terminal,
                contentDescription = "在此处打开终端 (Ctrl+`)",
                active = hasActiveTerminal,
                badgeCount = runningTerminalCount,
                onClick = onOpenTerminalHere,
                modifier = Modifier.testTag("cmd_terminal"),
            )

            // Privileged Backends (Root / Shizuku) Explicit Control
            Box {
                val rootConnected = privilegedState.root.isConnected
                val shizukuConnected = privilegedState.shizuku.isConnected
                val label = when {
                    rootConnected -> "Root: uid=0"
                    privilegedState.root.phase == ConnectionPhase.CONNECTING -> "Root 连接中"
                    shizukuConnected -> "Shizuku: 已连"
                    else -> "超级用户"
                }
                FluentButton(
                    label = label,
                    leadingIcon = FluentIcon.Shield,
                    trailingChevron = true,
                    active = rootConnected || shizukuConnected,
                    onClick = { privilegedMenuOpen = true },
                    modifier = Modifier.testTag("cmd_privileged"),
                )
                FluentMenuFlyout(
                    expanded = privilegedMenuOpen,
                    onDismissRequest = { privilegedMenuOpen = false },
                    minWidth = 250.dp,
                    entries = listOf(
                        FluentMenuEntry(
                            id = "priv_root_action",
                            label = if (rootConnected) "断开 Root (pid=${privilegedState.root.pid ?: "-"})" else "连接 Root (libsu)",
                            icon = FluentIcon.Shield,
                            checked = rootConnected,
                            danger = rootConnected,
                            onClick = { if (rootConnected) onDisconnectRoot() else onConnectRoot() },
                        ),
                        FluentMenuEntry(
                            id = "priv_root_status",
                            label = privilegedState.root.message ?: "Root 状态: ${privilegedState.root.phase.label}",
                            enabled = false,
                        ),
                        FluentMenuEntry.divider("priv_div"),
                        FluentMenuEntry(
                            id = "priv_shizuku_action",
                            label = if (shizukuConnected) "断开 Shizuku (uid=${privilegedState.shizuku.uid ?: "-"})" else "连接 Shizuku (UID 2000)",
                            icon = FluentIcon.Terminal,
                            checked = shizukuConnected,
                            danger = shizukuConnected,
                            onClick = { if (shizukuConnected) onDisconnectShizuku() else onConnectShizuku() },
                        ),
                        FluentMenuEntry(
                            id = "priv_shizuku_status",
                            label = privilegedState.shizuku.message ?: "Shizuku 状态: ${privilegedState.shizuku.phase.label}",
                            enabled = false,
                        ),
                        FluentMenuEntry.divider("priv_diag_div"),
                        FluentMenuEntry(
                            id = "priv_error_report",
                            label = if (
                                privilegedState.root.phase == ConnectionPhase.ERROR ||
                                privilegedState.shizuku.phase == ConnectionPhase.ERROR
                            ) {
                                "查看 / 导出错误诊断报告"
                            } else {
                                "导出特权诊断报告"
                            },
                            icon = FluentIcon.Info,
                            danger = privilegedState.root.phase == ConnectionPhase.ERROR ||
                                privilegedState.shizuku.phase == ConnectionPhase.ERROR,
                            enabled = onOpenErrorReport != null,
                            onClick = {
                                val err = privilegedState.root.lastError ?: privilegedState.shizuku.lastError
                                onOpenErrorReport?.invoke(err)
                            },
                        ),
                    ),
                )
            }

            // Overflow Menu
            Box {
                FluentIconButton(
                    icon = FluentIcon.MoreHorizontal,
                    contentDescription = "更多操作",
                    onClick = { overflowMenuOpen = true },
                    modifier = Modifier.testTag("cmd_overflow"),
                )
                FluentMenuFlyout(
                    expanded = overflowMenuOpen,
                    onDismissRequest = { overflowMenuOpen = false },
                    minWidth = 236.dp,
                    entries = listOf(
                        FluentMenuEntry(
                            id = "dev_recursive_search",
                            label = "递归文件搜索",
                            icon = FluentIcon.Search,
                            shortcut = "Ctrl+Shift+F",
                            onClick = onOpenRecursiveSearch,
                        ),
                        FluentMenuEntry(
                            id = "dev_batch_rename",
                            label = "正则批量重命名",
                            icon = FluentIcon.Rename,
                            shortcut = "Ctrl+R",
                            enabled = hasSelection && !isReadOnlyMount,
                            onClick = onOpenBatchRename,
                        ),
                        FluentMenuEntry(
                            id = "dev_create_archive",
                            label = "打包压缩 (.zip / .7z / .tar.*)",
                            icon = FluentIcon.FolderAdd,
                            enabled = hasSelection && !isReadOnlyMount,
                            onClick = onOpenCreateArchive,
                        ),
                        FluentMenuEntry(
                            id = "dev_file_viewer",
                            label = "内置查看器 (文本/JSON/Hex)",
                            icon = FluentIcon.Terminal,
                            enabled = singleFileSelection,
                            onClick = onOpenFileViewer,
                        ),
                        FluentMenuEntry(
                            id = "dev_hex_editor",
                            label = "内置 Hex 编辑器 (原地覆写)",
                            icon = FluentIcon.Edit,
                            enabled = singleFileSelection,
                            onClick = onOpenHexEditor,
                        ),
                        FluentMenuEntry(
                            id = "dev_checksum",
                            label = "计算校验和 (MD5/SHA-256)",
                            icon = FluentIcon.Shield,
                            enabled = singleFileSelection,
                            onClick = onOpenChecksum,
                        ),
                        FluentMenuEntry(
                            id = "dev_app_extractor",
                            label = "应用安装包提取 (APK)",
                            icon = FluentIcon.FileAdd,
                            onClick = onOpenAppExtractor,
                        ),
                        FluentMenuEntry(
                            id = "dev_create_shortcut",
                            label = "创建桌面快捷方式",
                            icon = FluentIcon.OpenInNew,
                            enabled = singleSelection,
                            onClick = onOpenCreateShortcut,
                        ),
                        FluentMenuEntry(
                            id = "dev_open_terminal",
                            label = "在此处打开内置终端",
                            icon = FluentIcon.Terminal,
                            shortcut = "Ctrl+`",
                            onClick = onOpenTerminalHere,
                        ),
                        FluentMenuEntry.divider("dev_tools_div"),
                        FluentMenuEntry(
                            id = "select_all",
                            label = "全选",
                            shortcut = "Ctrl+A",
                            onClick = onSelectAll,
                        ),
                        FluentMenuEntry(
                            id = "invert_selection",
                            label = "反选",
                            onClick = onInvertSelection,
                        ),
                        FluentMenuEntry(
                            id = "deselect_all",
                            label = "全部取消",
                            shortcut = "Esc",
                            enabled = hasSelection,
                            onClick = onClearSelection,
                        ),
                        FluentMenuEntry.divider("more_div"),
                        FluentMenuEntry(
                            id = "copy_dir_path",
                            label = "复制当前目录路径",
                            icon = FluentIcon.Copy,
                            onClick = onCopyCurrentPath,
                        ),
                        FluentMenuEntry(
                            id = "open_new_window",
                            label = "打开新窗口 (多窗口/自由窗)",
                            icon = FluentIcon.SplitPane,
                            onClick = onOpenNewWindow,
                        ),
                    ),
                )
            }
        }

        if (canShowDetailsToggle) {
            FluentVerticalDivider(height = 20.dp)
            val buttonTargetMode = if (rightPaneMode != RightPaneMode.NONE) {
                rightPaneMode
            } else {
                lastActiveRightPaneMode
            }
            val isPreviewButton = buttonTargetMode == RightPaneMode.PREVIEW
            FluentButton(
                label = if (isPreviewButton) "预览" else "详细信息",
                leadingIcon = if (isPreviewButton) FluentIcon.PanelRightPreview else FluentIcon.PanelRightDetails,
                active = rightPaneMode != RightPaneMode.NONE,
                onClick = onToggleRightPane,
                modifier = Modifier.testTag("cmd_details_pane"),
            )
        }
    }
}
