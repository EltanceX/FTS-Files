package io.github.eltancex.ftsfilemanager.ui.devtools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.search.FileSearchEngine
import io.github.eltancex.ftsfilemanager.search.RecursiveSearchQuery
import io.github.eltancex.ftsfilemanager.search.RecursiveSearchResponse
import io.github.eltancex.ftsfilemanager.search.SearchKindFilter
import io.github.eltancex.ftsfilemanager.search.SearchMatchMode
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun FluentSearchDialog(
    initialRootPath: String,
    backend: AccessBackend,
    initialIncludeHidden: Boolean,
    searchEngine: FileSearchEngine,
    onDismiss: () -> Unit,
    onNavigateToResult: (FsEntry) -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val scope = rememberCoroutineScope()

    var query by remember { mutableStateOf("") }
    var matchMode by remember { mutableStateOf(SearchMatchMode.SUBSTRING) }
    var kindFilter by remember { mutableStateOf(SearchKindFilter.ALL) }
    var includeHidden by remember { mutableStateOf(initialIncludeHidden) }
    var caseSensitive by remember { mutableStateOf(false) }
    var minSizeBytes by remember { mutableLongStateOf(-1L) }

    var isSearching by remember { mutableStateOf(false) }
    var activeSearchId by remember { mutableLongStateOf(0L) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var response by remember { mutableStateOf<RecursiveSearchResponse?>(null) }

    fun stopSearch() {
        val id = activeSearchId
        if (id > 0L) searchEngine.cancel(id, backend)
        activeJob?.cancel()
        activeJob = null
        isSearching = false
    }

    fun startSearch() {
        stopSearch()
        val id = searchEngine.nextSearchId()
        activeSearchId = id
        isSearching = true
        activeJob = scope.launch {
            val res = searchEngine.search(
                request = RecursiveSearchQuery(
                    rootPath = initialRootPath,
                    backend = backend,
                    query = query.trim(),
                    matchMode = matchMode,
                    caseSensitive = caseSensitive,
                    includeHidden = includeHidden,
                    kindFilter = kindFilter,
                    minSizeBytes = minSizeBytes,
                ),
                searchId = id,
            )
            response = res
            isSearching = false
        }
    }

    DisposableEffect(Unit) {
        onDispose { stopSearch() }
    }

    FluentDialog(
        title = "C++ 原生高速递归搜索",
        onDismissRequest = {
            stopSearch()
            onDismiss()
        },
        confirmLabel = "关闭",
        confirmVariant = FluentButtonVariant.STANDARD,
        dismissLabel = null,
        onConfirm = {
            stopSearch()
            onDismiss()
        },
        minWidth = 520.dp,
        maxWidth = 780.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicText(
                text = "搜索范围: $initialRootPath",
                style = typography.monoCaption.copy(color = colors.textSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (backend != AccessBackend.ORDINARY) {
                val (bBg, bFg) = when (backend) {
                    AccessBackend.ROOT -> colors.rootBadgeBg to colors.rootBadgeFg
                    AccessBackend.SHIZUKU -> colors.shizukuBadgeBg to colors.shizukuBadgeFg
                    AccessBackend.SMB, AccessBackend.SFTP, AccessBackend.FTP, AccessBackend.FTPS -> colors.remoteBadgeBg to colors.remoteBadgeFg
                    AccessBackend.ORDINARY -> colors.subtleHover to colors.textSecondary
                }
                FluentBadge(
                    text = backend.badgeLabel,
                    background = bBg,
                    foreground = bFg,
                )
            }
        }

        // Query input + Execute/Stop button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FluentTextBox(
                value = query,
                onValueChange = { query = it },
                placeholder = when (matchMode) {
                    SearchMatchMode.SUBSTRING -> "输入文件名关键词（留空可按条件枚举）"
                    SearchMatchMode.GLOB -> "输入通配符，例如 *.apk 或 log_2026*"
                    SearchMatchMode.REGEX -> "输入正则，例如 ^lib.*\\.so$"
                },
                leadingIcon = FluentIcon.Search,
                trailingClear = true,
                monospace = matchMode != SearchMatchMode.SUBSTRING,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { startSearch() }),
                modifier = Modifier.weight(1f),
                inputModifier = Modifier.testTag("recursive_search_input"),
            )
            if (isSearching) {
                FluentButton(
                    label = "停止",
                    variant = FluentButtonVariant.DANGER,
                    onClick = ::stopSearch,
                    modifier = Modifier.testTag("recursive_search_stop"),
                )
            } else {
                FluentButton(
                    label = "开始搜索",
                    leadingIcon = FluentIcon.Search,
                    variant = FluentButtonVariant.ACCENT,
                    onClick = ::startSearch,
                    modifier = Modifier.testTag("recursive_search_go"),
                )
            }
        }

        // Filter option pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SearchMatchMode.entries.forEach { mode ->
                FluentButton(
                    label = mode.label,
                    active = matchMode == mode,
                    variant = FluentButtonVariant.STANDARD,
                    onClick = { matchMode = mode },
                )
            }
            SpacerOrDot()
            SearchKindFilter.entries.forEach { k ->
                FluentButton(
                    label = k.label,
                    active = kindFilter == k,
                    variant = FluentButtonVariant.STANDARD,
                    onClick = { kindFilter = k },
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.clickable { includeHidden = !includeHidden },
            ) {
                FluentCheckbox(checked = includeHidden, onToggle = { includeHidden = !includeHidden }, contentDescription = "包含隐藏项")
                BasicText("包含隐藏项", style = typography.caption.copy(color = colors.textPrimary))
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.clickable { caseSensitive = !caseSensitive },
            ) {
                FluentCheckbox(checked = caseSensitive, onToggle = { caseSensitive = !caseSensitive }, contentDescription = "区分大小写")
                BasicText("区分大小写", style = typography.caption.copy(color = colors.textPrimary))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val sizePresets = listOf(-1L to "不限大小", 1024L * 1024L to ">1 MB", 10L * 1024L * 1024L to ">10 MB")
                sizePresets.forEach { (bytes, label) ->
                    FluentButton(
                        label = label,
                        active = minSizeBytes == bytes,
                        variant = FluentButtonVariant.STANDARD,
                        onClick = { minSizeBytes = bytes },
                    )
                }
            }
        }

        // Status strip
        val res = response
        val statusText = when {
            isSearching -> "正在 C++ 原生引擎中扫描 $initialRootPath ..."
            res == null -> "提示：按 Enter 或点击「开始搜索」进行全子树快速检索（自动防符号链接死循环）"
            res.errorMessage != null -> res.errorMessage
            else -> buildString {
                append("命中 ${res.entries.size} 项")
                if (res.truncated) append(" (已达上限)")
                if (res.cancelled) append(" (已中止)")
                append(" · 共扫描 ${res.scannedCount} 项 · 耗时 ${res.elapsedMs} ms")
            }
        }
        BasicText(
            text = statusText,
            style = typography.caption.copy(
                color = if (res?.errorMessage != null) colors.dangerFg else colors.textSecondary,
            ),
            modifier = Modifier.testTag("recursive_search_status"),
        )

        // Results list
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(300.dp)
                .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                .background(colors.layerContent)
                .border(FluentTokens.StrokeWidth, colors.strokeDefault, RoundedCornerShape(FluentTokens.CornerMedium)),
        ) {
            when {
                res == null && !isSearching -> {
                    BasicText(
                        text = "尚未执行搜索",
                        style = typography.caption.copy(color = colors.textDisabled),
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                res != null && res.entries.isEmpty() && !isSearching -> {
                    BasicText(
                        text = res.errorMessage ?: "未找到匹配的文件或文件夹",
                        style = typography.caption.copy(color = colors.textSecondary),
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                res != null -> {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(res.entries, key = { it.path }) { entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        stopSearch()
                                        onNavigateToResult(entry)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FluentFileBadgeIcon(category = entry.iconCategory, size = 20.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    BasicText(
                                        text = entry.name,
                                        style = typography.bodyStrong.copy(color = colors.textPrimary),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    BasicText(
                                        text = PathFormat.parentPath(entry.path),
                                        style = typography.monoCaption.copy(color = colors.textSecondary),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                BasicText(
                                    text = if (entry.isDirectory) "文件夹" else PathFormat.formatBytes(entry.sizeBytes),
                                    style = typography.monoCaption.copy(color = colors.textSecondary),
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

@Composable
private fun SpacerOrDot() {
    val colors = FluentThemeAccessor.colors
    BasicText("·", style = FluentThemeAccessor.typography.caption.copy(color = colors.textDisabled))
}
