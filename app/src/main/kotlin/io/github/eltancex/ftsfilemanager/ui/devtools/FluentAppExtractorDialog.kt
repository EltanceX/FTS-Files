package io.github.eltancex.ftsfilemanager.ui.devtools

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import io.github.eltancex.ftsfilemanager.devtools.AppExtractionBatchResult
import io.github.eltancex.ftsfilemanager.devtools.AppExtractionProgress
import io.github.eltancex.ftsfilemanager.devtools.AppExtractorEngine
import io.github.eltancex.ftsfilemanager.devtools.AppFilterCategory
import io.github.eltancex.ftsfilemanager.devtools.AppSortField
import io.github.eltancex.ftsfilemanager.devtools.InstalledAppRecord
import io.github.eltancex.ftsfilemanager.devtools.SplitExtractMode
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentCheckbox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FluentAppExtractorDialog(
    currentOrdinaryDir: String?,
    privilegedOpsProvider: (() -> PosixOpsAdapter?)? = null,
    onNavigateToOutputDir: (String) -> Unit,
    onCompletedToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val defaultDownloadDir = remember { AppExtractorEngine.defaultDownloadOutputDir() }
    val usableCurrentDir = remember(currentOrdinaryDir) {
        currentOrdinaryDir?.takeIf { path ->
            !PathFormat.isRemotePath(path) && runCatching {
                val f = File(path)
                f.isDirectory && f.canWrite()
            }.getOrDefault(false)
        }
    }

    var allApps by remember { mutableStateOf<List<InstalledAppRecord>>(emptyList()) }
    var isScanning by remember { mutableStateOf(true) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    val oemPermSupported = remember(context) { AppExtractorEngine.isOemAppListPermissionSupported(context) }
    var oemPermGranted by remember(context) { mutableStateOf(AppExtractorEngine.isOemAppListPermissionGranted(context)) }

    val oemPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        oemPermGranted = granted || AppExtractorEngine.isOemAppListPermissionGranted(context)
        refreshNonce++
    }

    fun openAppDetailsPermissionSettings() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    var category by remember { mutableStateOf(AppFilterCategory.USER) }
    var searchQuery by remember { mutableStateOf("") }
    var sortField by remember { mutableStateOf(AppSortField.NAME) }
    var sortDescending by remember { mutableStateOf(false) }
    var splitMode by remember { mutableStateOf(SplitExtractMode.BUNDLE_APKS) }
    var outputDirPath by remember { mutableStateOf(usableCurrentDir ?: defaultDownloadDir) }
    var selectedPackages by remember { mutableStateOf<Set<String>>(emptySet()) }

    var activeJob by remember { mutableStateOf<Job?>(null) }
    var cancelFlag by remember { mutableStateOf<AtomicBoolean?>(null) }
    var progress by remember { mutableStateOf<AppExtractionProgress?>(null) }
    var batchResult by remember { mutableStateOf<AppExtractionBatchResult?>(null) }

    val isExtracting = activeJob != null

    LaunchedEffect(refreshNonce) {
        isScanning = true
        oemPermGranted = AppExtractorEngine.isOemAppListPermissionGranted(context)
        allApps = withContext(Dispatchers.IO) {
            AppExtractorEngine.queryInstalledApps(context)
        }
        isScanning = false
    }

    DisposableEffect(Unit) {
        onDispose {
            cancelFlag?.set(true)
            activeJob?.cancel()
        }
    }

    val userCount = remember(allApps) { allApps.count { !it.isSystemApp } }
    val systemCount = remember(allApps) { allApps.count { it.isSystemApp } }

    val visibleApps = remember(allApps, category, searchQuery, sortField, sortDescending) {
        AppExtractorEngine.filterAndSort(
            apps = allApps,
            category = category,
            query = searchQuery,
            sortField = sortField,
            descending = sortDescending,
        )
    }

    val selectedRecords = remember(allApps, selectedPackages) {
        if (selectedPackages.isEmpty()) emptyList()
        else allApps.filter { it.packageName in selectedPackages }
    }
    val selectedTotalBytes = remember(selectedRecords) {
        selectedRecords.sumOf { it.totalApkBytes }
    }

    fun startExtraction(targets: List<InstalledAppRecord>) {
        if (targets.isEmpty() || isExtracting) return
        val destPath = outputDirPath.trim().ifBlank { defaultDownloadDir }
        val flag = AtomicBoolean(false)
        cancelFlag = flag
        batchResult = null
        progress = AppExtractionProgress(
            currentIndex = 1,
            totalCount = targets.size,
            currentAppLabel = targets.first().appLabel,
            bytesCopied = 0L,
            bytesTotal = targets.sumOf { it.totalApkBytes },
        )
        activeJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                AppExtractorEngine.extractBatch(
                    apps = targets,
                    targetDir = File(destPath),
                    splitMode = splitMode,
                    privilegedOpsProvider = privilegedOpsProvider,
                    cancelled = flag,
                    onProgress = { p ->
                        progress = p
                    },
                )
            }
            batchResult = result
            progress = null
            activeJob = null
            cancelFlag = null
            if (result.cancelled) {
                onCompletedToast("已取消安装包提取（已完成 ${result.succeededCount} 项）")
            } else if (result.failedCount == 0) {
                onCompletedToast("已提取 ${result.succeededCount} 个安装包至 ${result.targetDirPath}")
            } else {
                onCompletedToast("安装包提取完成：成功 ${result.succeededCount} 项，失败 ${result.failedCount} 项")
            }
        }
    }

    val dialogShape = RoundedCornerShape(FluentTokens.CornerDialog)

    Dialog(
        onDismissRequest = { if (!isExtracting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            val cappedMaxW = 920.dp.coerceAtMost(maxWidth)
            val cappedMinW = 600.dp.coerceAtMost(cappedMaxW)
            val cappedMaxH = (maxHeight * 0.92f).coerceAtMost(760.dp)

            Column(
                modifier = Modifier
                    .widthIn(min = cappedMinW, max = cappedMaxW)
                    .heightIn(min = 420.dp, max = cappedMaxH)
                    .shadow(20.dp, dialogShape)
                    .clip(dialogShape)
                    .background(colors.layerElevated)
                    .border(FluentTokens.StrokeWidth, colors.strokeControl, dialogShape)
                    .testTag("app_extractor_dialog_root"),
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        BasicText(
                            text = "应用安装包提取器 (APK / .apks)",
                            style = typography.title.copy(color = colors.textPrimary),
                        )
                        BasicText(
                            text = "支持用户与系统已安装应用批量提取；多 Split 应用自动打包为标准 .apks 归档。",
                            style = typography.caption.copy(color = colors.textSecondary),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FluentIconButton(
                            icon = FluentIcon.Refresh,
                            contentDescription = "刷新应用列表",
                            enabled = !isScanning && !isExtracting,
                            onClick = { refreshNonce++ },
                            modifier = Modifier.testTag("app_extractor_refresh"),
                        )
                        FluentIconButton(
                            icon = FluentIcon.Dismiss,
                            contentDescription = "关闭",
                            enabled = !isExtracting,
                            onClick = onDismiss,
                        )
                    }
                }

                FluentHorizontalDivider()

                // Filter, Search & Output controls (pinned)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerSubChrome)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FluentButton(
                            label = "${AppFilterCategory.USER.label} ($userCount)",
                            active = category == AppFilterCategory.USER,
                            enabled = !isExtracting,
                            onClick = { category = AppFilterCategory.USER },
                            modifier = Modifier.testTag("app_extractor_tab_user"),
                        )
                        FluentButton(
                            label = "${AppFilterCategory.SYSTEM.label} ($systemCount)",
                            active = category == AppFilterCategory.SYSTEM,
                            enabled = !isExtracting,
                            onClick = { category = AppFilterCategory.SYSTEM },
                            modifier = Modifier.testTag("app_extractor_tab_system"),
                        )
                        FluentButton(
                            label = "${AppFilterCategory.ALL.label} (${allApps.size})",
                            active = category == AppFilterCategory.ALL,
                            enabled = !isExtracting,
                            onClick = { category = AppFilterCategory.ALL },
                            modifier = Modifier.testTag("app_extractor_tab_all"),
                        )

                        Spacer(Modifier.width(4.dp))

                        FluentButton(
                            label = "${sortField.label}${if (sortDescending) " ↓" else " ↑"}",
                            leadingIcon = FluentIcon.Sort,
                            enabled = !isExtracting,
                            onClick = {
                                val entries = AppSortField.entries
                                val nextField = entries[(entries.indexOf(sortField) + 1) % entries.size]
                                sortField = nextField
                                sortDescending = nextField != AppSortField.NAME
                            },
                            modifier = Modifier.testTag("app_extractor_sort"),
                        )

                        FluentButton(
                            label = "Split: ${splitMode.shortLabel}",
                            active = splitMode == SplitExtractMode.BUNDLE_APKS,
                            enabled = !isExtracting,
                            onClick = {
                                splitMode = if (splitMode == SplitExtractMode.BUNDLE_APKS) {
                                    SplitExtractMode.BASE_ONLY
                                } else {
                                    SplitExtractMode.BUNDLE_APKS
                                }
                            },
                            modifier = Modifier.testTag("app_extractor_split_mode"),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FluentTextBox(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = "搜索应用名或包名（如 fts / com.android）",
                            leadingIcon = FluentIcon.Search,
                            modifier = Modifier.weight(1f),
                            inputModifier = Modifier.testTag("app_extractor_search"),
                        )
                        FluentButton(
                            label = if (visibleApps.isNotEmpty() && visibleApps.all { it.packageName in selectedPackages }) {
                                "取消全选"
                            } else {
                                "全选当前"
                            },
                            enabled = visibleApps.isNotEmpty() && !isExtracting,
                            onClick = {
                                val visiblePkgs = visibleApps.mapTo(HashSet()) { it.packageName }
                                selectedPackages = if (visiblePkgs.all { it in selectedPackages }) {
                                    selectedPackages - visiblePkgs
                                } else {
                                    selectedPackages + visiblePkgs
                                }
                            },
                            modifier = Modifier.testTag("app_extractor_select_all"),
                        )
                        if (selectedPackages.isNotEmpty()) {
                            FluentButton(
                                label = "清空 (${selectedPackages.size})",
                                enabled = !isExtracting,
                                onClick = { selectedPackages = emptySet() },
                            )
                        }
                    }

                    // Output directory bar
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BasicText(
                            text = "输出目录:",
                            style = typography.caption.copy(color = colors.textSecondary),
                        )
                        FluentTextBox(
                            value = outputDirPath,
                            onValueChange = { if (!isExtracting) outputDirPath = it },
                            placeholder = defaultDownloadDir,
                            modifier = Modifier.weight(1f),
                            inputModifier = Modifier.testTag("app_extractor_output_dir"),
                        )
                        if (usableCurrentDir != null) {
                            FluentButton(
                                label = "当前目录",
                                active = outputDirPath == usableCurrentDir,
                                enabled = !isExtracting,
                                onClick = { outputDirPath = usableCurrentDir },
                            )
                        }
                        FluentButton(
                            label = "Download/FTS-APKs",
                            active = outputDirPath == defaultDownloadDir,
                            enabled = !isExtracting,
                            onClick = { outputDirPath = defaultDownloadDir },
                        )
                    }
                }

                FluentHorizontalDivider()

                // OEM ROM privacy permission banner (e.g. HyperOS / MIUI OP_GET_INSTALLED_APPS)
                val listLooksRestricted = !isScanning && (!oemPermGranted || allApps.size <= 1)
                if (listLooksRestricted) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.shizukuBadgeBg)
                            .padding(horizontal = 16.dp, vertical = 9.dp)
                            .testTag("app_extractor_oem_perm_banner"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            BasicText(
                                text = "系统限制了「读取应用列表」权限（当前仅可见 ${allApps.size} 个应用）",
                                style = typography.captionStrong.copy(color = colors.shizukuBadgeFg),
                            )
                            BasicText(
                                text = "在 HyperOS / MIUI / 国产 ROM 上需授予「获取应用列表」权限后方可扫描全部用户与系统安装包。",
                                style = typography.micro.copy(color = colors.textPrimary),
                            )
                        }
                        if (oemPermSupported) {
                            FluentButton(
                                label = "申请权限",
                                variant = FluentButtonVariant.ACCENT,
                                onClick = {
                                    oemPermLauncher.launch(AppExtractorEngine.OEM_GET_INSTALLED_APPS_PERMISSION)
                                },
                                modifier = Modifier.testTag("app_extractor_request_oem_perm"),
                            )
                        }
                        FluentButton(
                            label = "前往权限设置",
                            variant = FluentButtonVariant.STANDARD,
                            onClick = ::openAppDetailsPermissionSettings,
                            modifier = Modifier.testTag("app_extractor_open_app_settings"),
                        )
                    }
                    FluentHorizontalDivider()
                }

                // Progress or Result Banner
                val activeProgress = progress
                if (activeProgress != null) {
                    val ratio = if (activeProgress.bytesTotal > 0L) {
                        (activeProgress.bytesCopied.toFloat() / activeProgress.bytesTotal.toFloat()).coerceIn(0f, 1f)
                    } else {
                        (activeProgress.currentIndex.toFloat() / activeProgress.totalCount.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.accentSubtle)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BasicText(
                                text = "正在提取 (${activeProgress.currentIndex}/${activeProgress.totalCount})：${activeProgress.currentAppLabel}",
                                style = typography.captionStrong.copy(color = colors.accent),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            BasicText(
                                text = "${PathFormat.formatBytes(activeProgress.bytesCopied)} / ${PathFormat.formatBytes(activeProgress.bytesTotal)}",
                                style = typography.monoCaption.copy(color = colors.textSecondary),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(colors.strokeDefault),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(ratio)
                                    .fillMaxHeight()
                                    .background(colors.accent),
                            )
                        }
                    }
                    FluentHorizontalDivider()
                } else if (batchResult != null) {
                    val res = batchResult!!
                    val hasFailure = res.failedCount > 0
                    val bannerBg = if (hasFailure) colors.rootBadgeBg else colors.remoteBadgeBg
                    val bannerFg = if (hasFailure) colors.rootBadgeFg else colors.remoteBadgeFg
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(bannerBg)
                            .padding(horizontal = 16.dp, vertical = 9.dp)
                            .testTag("app_extractor_result_banner"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            BasicText(
                                text = buildString {
                                    if (res.cancelled) append("已取消 · ")
                                    append("成功提取 ${res.succeededCount} 项")
                                    if (res.failedCount > 0) append("，失败 ${res.failedCount} 项")
                                    append("（共 ${PathFormat.formatBytes(res.totalBytesWritten)}）")
                                },
                                style = typography.captionStrong.copy(color = bannerFg),
                            )
                            val firstErr = res.items.firstOrNull { !it.success }
                            val subText = if (firstErr != null) {
                                "失败详情：${firstErr.appLabel} - ${firstErr.error}"
                            } else {
                                "保存目录：${res.targetDirPath}"
                            }
                            BasicText(
                                text = subText,
                                style = typography.monoCaption.copy(color = colors.textPrimary),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (res.succeededCount > 0) {
                            FluentButton(
                                label = "前往输出目录",
                                leadingIcon = FluentIcon.OpenInNew,
                                variant = FluentButtonVariant.STANDARD,
                                onClick = {
                                    onDismiss()
                                    onNavigateToOutputDir(res.targetDirPath)
                                },
                                modifier = Modifier.testTag("app_extractor_open_output_dir"),
                            )
                        }
                    }
                    FluentHorizontalDivider()
                }

                // Scrollable App List
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(colors.layerContent),
                ) {
                    when {
                        isScanning -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(32.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                BasicText(
                                    text = "正在扫描已安装的用户与系统应用...",
                                    style = typography.body.copy(color = colors.textSecondary),
                                )
                            }
                        }
                        visibleApps.isEmpty() -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(32.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                BasicText(
                                    text = if (searchQuery.isBlank()) "当前分类下没有可提取的应用" else "没有匹配 \"$searchQuery\" 的应用",
                                    style = typography.body.copy(color = colors.textSecondary),
                                )
                            }
                        }
                        else -> {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("app_extractor_list"),
                            ) {
                                items(
                                    items = visibleApps,
                                    key = { it.packageName },
                                ) { app ->
                                    AppExtractorRow(
                                        app = app,
                                        selected = app.packageName in selectedPackages,
                                        enabled = !isExtracting,
                                        onToggleSelect = {
                                            selectedPackages = if (app.packageName in selectedPackages) {
                                                selectedPackages - app.packageName
                                            } else {
                                                selectedPackages + app.packageName
                                            }
                                        },
                                        onExtractSingle = { startExtraction(listOf(app)) },
                                    )
                                    FluentHorizontalDivider()
                                }
                            }
                        }
                    }
                }

                FluentHorizontalDivider()

                // Footer action bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerChrome)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    BasicText(
                        text = if (selectedRecords.isEmpty()) {
                            "共显示 ${visibleApps.size} 个应用 · 勾选可批量提取，或点击行末快速提取"
                        } else {
                            "已选中 ${selectedRecords.size} 个应用 · 合计 ${PathFormat.formatBytes(selectedTotalBytes)}"
                        },
                        style = typography.caption.copy(color = colors.textSecondary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isExtracting) {
                            FluentButton(
                                label = "取消提取",
                                variant = FluentButtonVariant.DANGER,
                                onClick = { cancelFlag?.set(true) },
                                modifier = Modifier.testTag("app_extractor_cancel"),
                            )
                        } else {
                            FluentButton(
                                label = "关闭",
                                variant = FluentButtonVariant.STANDARD,
                                onClick = onDismiss,
                            )
                            FluentButton(
                                label = if (selectedRecords.isEmpty()) "提取所选" else "提取所选 (${selectedRecords.size})",
                                variant = FluentButtonVariant.ACCENT,
                                enabled = selectedRecords.isNotEmpty(),
                                onClick = { startExtraction(selectedRecords) },
                                modifier = Modifier.testTag("app_extractor_extract_selected"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppExtractorRow(
    app: InstalledAppRecord,
    selected: Boolean,
    enabled: Boolean,
    onToggleSelect: () -> Unit,
    onExtractSingle: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val context = LocalContext.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    var iconBitmap by remember(app.packageName) {
        mutableStateOf<ImageBitmap?>(AppExtractorEngine.getCachedIcon(app.packageName))
    }
    LaunchedEffect(app.packageName) {
        if (iconBitmap == null) {
            iconBitmap = withContext(Dispatchers.IO) {
                AppExtractorEngine.loadAppIcon(context, app.packageName)
            }
        }
    }

    val rowBg = when {
        selected -> colors.subtleSelected
        hovered -> colors.subtleHover
        else -> Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .hoverable(interaction)
            .clickable(enabled = enabled, onClick = onToggleSelect)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("app_extractor_row_${app.packageName}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FluentCheckbox(
            checked = selected,
            onToggle = { if (enabled) onToggleSelect() },
        )

        val bmp = iconBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = app.appLabel,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp)),
            )
        } else {
            FluentFileBadgeIcon(
                category = FileIconCategory.APK,
                size = 34.dp,
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BasicText(
                    text = app.appLabel,
                    style = typography.bodyStrong.copy(color = colors.textPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (app.isSystemApp) {
                    FluentBadge(
                        text = if (app.isUpdatedSystemApp) "系统更新" else "系统",
                        background = colors.shizukuBadgeBg,
                        foreground = colors.shizukuBadgeFg,
                    )
                }
                if (app.isSplitApk) {
                    FluentBadge(
                        text = "Split (${app.apkFileCount})",
                        background = colors.accentSubtle,
                        foreground = colors.accent,
                    )
                }
            }
            BasicText(
                text = "${app.packageName}  ·  v${app.versionName} (${app.versionCode})  ·  API ${app.minSdk}-${app.targetSdk}",
                style = typography.monoCaption.copy(color = colors.textSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        BasicText(
            text = PathFormat.formatBytes(app.totalApkBytes),
            style = typography.monoCaption.copy(color = colors.textSecondary),
        )

        FluentButton(
            label = "提取",
            variant = FluentButtonVariant.STANDARD,
            enabled = enabled,
            onClick = onExtractSingle,
            modifier = Modifier.testTag("app_extractor_single_${app.packageName}"),
        )
    }
}
