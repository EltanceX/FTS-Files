package io.github.eltancex.ftsfilemanager.ui.explorer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.nativebridge.CapabilitySnapshot
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.PathFormat

private data class SampleTab(
    val title: String,
    val path: String,
    val contextTag: String,
    val isRoot: Boolean = false,
)

private data class SampleEntry(
    val name: String,
    val isDir: Boolean,
    val modified: String,
    val mode: String,
    val owner: String,
    val sizeLabel: String,
    val detailNote: String,
)

@Composable
fun Phase0ShellScreen(
    capabilities: CapabilitySnapshot,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    val tabs = remember {
        listOf(
            SampleTab("Internal Storage", "/storage/emulated/0", "Ordinary"),
            SampleTab("Download", "/storage/emulated/0/Download", "Ordinary"),
            SampleTab("/data/local/tmp", "/data/local/tmp", "Root (Phase 4)", isRoot = true),
        )
    }
    var activeTabIndex by remember { mutableIntStateOf(0) }
    var showDetailsPane by remember { mutableStateOf(true) }
    var selectedEntryName by remember { mutableStateOf("v1-design.md") }

    val activeTab = tabs[activeTabIndex]
    val entries = remember(activeTabIndex) {
        if (activeTab.isRoot) {
            listOf(
                SampleEntry("fts-probe", true, "2026-12-02 00:30", "rwxr-xr-x", "shell:shell", "—", "Root / Shizuku 阶段接入"),
                SampleEntry("mountinfo.txt", false, "2026-12-02 00:28", "rw-r--r--", "root:root", "18.4 KiB", "受控只读挂载视图示例"),
            )
        } else {
            listOf(
                SampleEntry("Android", true, "2026-12-01 22:10", "rwxrwx---", "u0_a120:ext", "—", "系统应用数据目录（Phase 4 支持 Shizuku/Root）"),
                SampleEntry("Download", true, "2026-12-01 23:45", "rwxrwx---", "u0_a120:ext", "—", "共享下载目录"),
                SampleEntry("v1-design.md", false, "2026-12-02 00:35", "rw-r--r--", "u0_a120:ext", "12.8 KiB", "Phase 0 基线占位条目（Phase 2 接入真实 POSIX VFS）"),
                SampleEntry("build.gradle.kts", false, "2026-12-02 00:36", "rw-r--r--", "u0_a120:ext", "2.4 KiB", "开发者列视图示例：权限 / 所有者 / 大小"),
            )
        }
    }
    val selectedEntry = entries.firstOrNull { it.name == selectedEntryName } ?: entries.first()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.layerBase)
            .safeDrawingPadding(),
    ) {
        val isExpanded = maxWidth >= 840.dp
        val isMedium = maxWidth >= 600.dp
        val windowWidthDp = maxWidth.value.toInt()
        val windowHeightDp = maxHeight.value.toInt()

        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Win11-style Tab Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    tabs.forEachIndexed { index, tab ->
                        val active = index == activeTabIndex
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(FluentTokens.CornerTab))
                                .background(if (active) colors.layerChrome else Color.Transparent)
                                .then(
                                    if (active) {
                                        Modifier.border(
                                            FluentTokens.StrokeWidth,
                                            colors.strokeDefault,
                                            RoundedCornerShape(FluentTokens.CornerTab),
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable { activeTabIndex = index }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BasicText(
                                text = tab.title,
                                style = (if (active) typography.bodyStrong else typography.body)
                                    .copy(color = if (active) colors.textPrimary else colors.textSecondary),
                                maxLines = 1,
                            )
                            if (tab.isRoot) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(colors.rootBadgeBg)
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                ) {
                                    BasicText(
                                        text = "ROOT",
                                        style = typography.monoCaption.copy(color = colors.rootBadgeFg),
                                    )
                                }
                            }
                        }
                    }
                }

                FluentChipButton(
                    label = if (isDarkTheme) "浅色" else "深色",
                    onClick = onToggleTheme,
                )
                if (isExpanded) {
                    FluentChipButton(
                        label = if (showDetailsPane) "隐藏详情" else "显示详情",
                        onClick = { showDetailsPane = !showDetailsPane },
                    )
                }
            }

            // 2. Command Bar + Navigation / Breadcrumb Chrome
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.layerChrome)
                    .border(FluentTokens.StrokeWidth, colors.strokeDivider),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FluentChipButton(label = "+ 新建", accent = true, onClick = {})
                    FluentChipButton(label = "剪切", onClick = {})
                    FluentChipButton(label = "复制", onClick = {})
                    FluentChipButton(label = "粘贴", onClick = {})
                    FluentChipButton(label = "重命名", onClick = {})
                    FluentChipButton(label = "排序: 名称", onClick = {})
                    FluentChipButton(label = "视图: 详细信息", onClick = {})
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(colors.strokeDivider),
                )

                // Navigation + Breadcrumb Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FluentChipButton(label = "←", onClick = {})
                    FluentChipButton(label = "→", onClick = {})
                    FluentChipButton(label = "↑", onClick = {})
                    FluentChipButton(label = "↻", onClick = {})

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(FluentTokens.CornerSmall))
                            .background(colors.layerContent)
                            .border(
                                FluentTokens.StrokeWidth,
                                colors.strokeDefault,
                                RoundedCornerShape(FluentTokens.CornerSmall),
                            )
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val segments = PathFormat.breadcrumbSegments(activeTab.path)
                        segments.forEachIndexed { idx, (label, _) ->
                            BasicText(
                                text = label,
                                style = typography.monoBody.copy(color = colors.textPrimary),
                            )
                            if (idx != segments.lastIndex) {
                                BasicText(
                                    text = "▸",
                                    style = typography.caption.copy(color = colors.textSecondary),
                                )
                            }
                        }
                    }
                }
            }

            // 3. Three-Pane Tablet-First Workspace
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(colors.layerContent),
            ) {
                if (isMedium) {
                    Column(
                        modifier = Modifier
                            .width(210.dp)
                            .fillMaxHeight()
                            .background(colors.layerChrome)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BasicText(
                            text = "快速访问",
                            style = typography.caption.copy(color = colors.textSecondary),
                        )
                        NavItem("内部存储", active = activeTabIndex == 0) { activeTabIndex = 0 }
                        NavItem("Download", active = activeTabIndex == 1) { activeTabIndex = 1 }
                        Spacer(modifier = Modifier.height(8.dp))
                        BasicText(
                            text = "特权视图 (Phase 4)",
                            style = typography.caption.copy(color = colors.textSecondary),
                        )
                        NavItem("/data/local/tmp", active = activeTabIndex == 2) { activeTabIndex = 2 }
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(colors.strokeDivider),
                    )
                }

                // Main Details Table
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    // Column Headers
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(
                            text = "名称",
                            style = typography.caption.copy(color = colors.textSecondary),
                            modifier = Modifier.weight(2.2f),
                        )
                        BasicText(
                            text = "修改日期",
                            style = typography.caption.copy(color = colors.textSecondary),
                            modifier = Modifier.weight(1.4f),
                        )
                        if (isMedium) {
                            BasicText(
                                text = "权限",
                                style = typography.caption.copy(color = colors.textSecondary),
                                modifier = Modifier.weight(1.1f),
                            )
                        }
                        BasicText(
                            text = "大小",
                            style = typography.caption.copy(color = colors.textSecondary),
                            modifier = Modifier.weight(0.9f),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(colors.strokeDivider),
                    )

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(entries, key = { it.name }) { item ->
                            val selected = item.name == selectedEntry.name
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(FluentTokens.CornerSmall))
                                    .background(if (selected) colors.subtleSelected else Color.Transparent)
                                    .clickable { selectedEntryName = item.name }
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier.weight(2.2f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(if (item.isDir) colors.folderAmber else colors.accent),
                                    )
                                    BasicText(
                                        text = item.name,
                                        style = typography.body.copy(color = colors.textPrimary),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                BasicText(
                                    text = item.modified,
                                    style = typography.monoCaption.copy(color = colors.textSecondary),
                                    modifier = Modifier.weight(1.4f),
                                    maxLines = 1,
                                )
                                if (isMedium) {
                                    BasicText(
                                        text = item.mode,
                                        style = typography.monoCaption.copy(color = colors.textSecondary),
                                        modifier = Modifier.weight(1.1f),
                                        maxLines = 1,
                                    )
                                }
                                BasicText(
                                    text = item.sizeLabel,
                                    style = typography.monoCaption.copy(color = colors.textSecondary),
                                    modifier = Modifier.weight(0.9f),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                // Right Details & Phase 0 Capability Probe Pane
                if (isExpanded && showDetailsPane) {
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(colors.strokeDivider),
                    )
                    Column(
                        modifier = Modifier
                            .width(300.dp)
                            .fillMaxHeight()
                            .background(colors.layerChrome)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BasicText(
                            text = selectedEntry.name,
                            style = typography.subtitle.copy(color = colors.textPrimary),
                        )
                        BasicText(
                            text = selectedEntry.detailNote,
                            style = typography.caption.copy(color = colors.textSecondary),
                        )
                        DetailRow("权限", selectedEntry.mode)
                        DetailRow("所有者", selectedEntry.owner)
                        DetailRow("大小", selectedEntry.sizeLabel)

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(colors.strokeDivider),
                        )

                        BasicText(
                            text = "Phase 0 设备与原生探针",
                            style = typography.bodyStrong.copy(color = colors.textPrimary),
                        )
                        DetailRow("Android", "${capabilities.release} (API ${capabilities.sdkInt})")
                        DetailRow("主 ABI", capabilities.primaryAbi)
                        DetailRow("窗口尺寸", "${windowWidthDp}×${windowHeightDp} dp")
                        DetailRow(
                            "全部文件权限",
                            if (capabilities.allFilesAccessGranted) "已授权" else "未授权",
                        )
                        DetailRow("C++ JNI", capabilities.nativeProbeSummary)
                    }
                }
            }

            // 4. Status Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .background(colors.layerChrome)
                    .border(FluentTokens.StrokeWidth, colors.strokeDivider)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(
                    text = "${entries.size} 个项目 · 已选中 1 项 (${selectedEntry.name})",
                    style = typography.caption.copy(color = colors.textSecondary),
                )
                BasicText(
                    text = "上下文: ${activeTab.contextTag} · ${capabilities.nativeProbeSummary}",
                    style = typography.monoCaption.copy(color = colors.textSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FluentChipButton(
    label: String,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(FluentTokens.CornerSmall))
            .background(if (accent) colors.accent else colors.layerContent)
            .border(
                FluentTokens.StrokeWidth,
                if (accent) colors.accent else colors.strokeDefault,
                RoundedCornerShape(FluentTokens.CornerSmall),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        BasicText(
            text = label,
            style = typography.caption.copy(
                color = if (accent) colors.onAccent else colors.textPrimary,
            ),
        )
    }
}

@Composable
private fun NavItem(
    title: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FluentTokens.CornerSmall))
            .background(if (active) colors.subtleSelected else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(14.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (active) colors.accent else Color.Transparent),
        )
        BasicText(
            text = title,
            style = (if (active) typography.bodyStrong else typography.body)
                .copy(color = if (active) colors.textPrimary else colors.textSecondary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        BasicText(
            text = label,
            style = typography.caption.copy(color = colors.textSecondary),
        )
        BasicText(
            text = value,
            style = typography.monoCaption.copy(color = colors.textPrimary),
        )
    }
}
