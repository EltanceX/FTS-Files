package io.github.eltancex.ftsfilemanager.ui.devtools

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.privileged.ApkInstallOptions
import io.github.eltancex.ftsfilemanager.privileged.ApkInstallProgress
import io.github.eltancex.ftsfilemanager.privileged.ApkInstallResult
import io.github.eltancex.ftsfilemanager.privileged.ApkInstallStage
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedConnectionsState
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentCheckbox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentFileBadgeIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun FluentApkInstallDialog(
    entry: FsEntry,
    sourceBackend: AccessBackend,
    initialInstallBackend: AccessBackend,
    privilegedState: PrivilegedConnectionsState,
    privilegedManager: PrivilegedBackendManager?,
    resolveOps: (AccessBackend) -> PosixOpsAdapter,
    onCompletedToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val rootReady = privilegedState.root.isConnected
    val shizukuReady = privilegedState.shizuku.isConnected

    var selectedInstallBackend by remember(initialInstallBackend, rootReady, shizukuReady) {
        val initial = when {
            initialInstallBackend == AccessBackend.ROOT && rootReady -> AccessBackend.ROOT
            initialInstallBackend == AccessBackend.SHIZUKU && shizukuReady -> AccessBackend.SHIZUKU
            rootReady -> AccessBackend.ROOT
            shizukuReady -> AccessBackend.SHIZUKU
            else -> initialInstallBackend
        }
        mutableStateOf(initial)
    }

    var apkInfo by remember(entry.path) { mutableStateOf<ApkDeepInfo?>(null) }
    var installedVersion by remember(entry.path) { mutableStateOf<String?>(null) }
    var inspecting by remember(entry.path) { mutableStateOf(true) }

    var replaceExisting by remember(entry.path) { mutableStateOf(true) }
    var allowTest by remember(entry.path) { mutableStateOf(true) }
    var allowDowngrade by remember(entry.path) { mutableStateOf(false) }
    var grantPermissions by remember(entry.path) { mutableStateOf(false) }

    var progress by remember(entry.path) { mutableStateOf<ApkInstallProgress?>(null) }
    val isInstalling = progress != null &&
        progress?.stage != ApkInstallStage.SUCCEEDED &&
        progress?.stage != ApkInstallStage.FAILED
    val finalResult: ApkInstallResult? = progress?.result

    LaunchedEffect(entry.path, sourceBackend) {
        inspecting = true
        val (parsed, existingVer) = withContext(Dispatchers.IO) {
            val info = runCatching {
                ApkInspector.inspectViaOps(
                    context = context,
                    apkPath = entry.path,
                    sizeBytes = entry.sizeBytes,
                    backend = sourceBackend,
                    ops = resolveOps(sourceBackend),
                )
            }.getOrNull()
            val curVer = info?.let { ApkInspector.queryInstalledVersionLabel(context, it.packageName) }
            info to curVer
        }
        apkInfo = parsed
        installedVersion = existingVer
        inspecting = false
    }

    val backendConnected = when (selectedInstallBackend) {
        AccessBackend.ROOT -> rootReady
        AccessBackend.SHIZUKU -> shizukuReady
        AccessBackend.ORDINARY -> false
    }

    fun startInstall() {
        val mgr = privilegedManager ?: return
        if (isInstalling || !backendConnected) return
        val options = ApkInstallOptions(
            replaceExisting = replaceExisting,
            allowTest = allowTest,
            allowDowngrade = allowDowngrade,
            grantPermissions = grantPermissions,
        )
        progress = ApkInstallProgress(stage = ApkInstallStage.PREPARING, totalBytes = entry.sizeBytes ?: 0L)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                mgr.installApkViaBackend(
                    backend = selectedInstallBackend,
                    apkPath = entry.path,
                    options = options,
                    onProgress = { snap ->
                        scope.launch(Dispatchers.Main.immediate) {
                            progress = snap
                        }
                    },
                )
            }
            val currentLogs = progress?.logLines.orEmpty()
            progress = ApkInstallProgress(
                stage = if (result.success) ApkInstallStage.SUCCEEDED else ApkInstallStage.FAILED,
                bytesWritten = entry.sizeBytes ?: progress?.bytesWritten ?: 0L,
                totalBytes = entry.sizeBytes ?: progress?.totalBytes ?: 0L,
                logLines = if (currentLogs.isEmpty() && result.rawOutput.isNotBlank()) {
                    result.rawOutput.lines()
                } else {
                    currentLogs
                },
                result = result,
            )
            if (result.success) {
                apkInfo?.packageName?.let { pkg ->
                    installedVersion = withContext(Dispatchers.IO) {
                        ApkInspector.queryInstalledVersionLabel(context, pkg)
                    }
                }
                onCompletedToast("已通过 ${selectedInstallBackend.displayLabel} 安装: ${apkInfo?.appLabel ?: entry.name}")
            }
        }
    }

    val confirmLabel = when {
        isInstalling -> "安装中..."
        finalResult?.success == true -> "完成"
        finalResult != null -> "重试安装"
        else -> "开始安装"
    }

    FluentDialog(
        title = "特权安装 APK",
        onDismissRequest = { if (!isInstalling) onDismiss() },
        confirmLabel = confirmLabel,
        dismissLabel = if (isInstalling || finalResult?.success == true) null else "取消",
        confirmEnabled = !isInstalling && (finalResult?.success == true || (privilegedManager != null && backendConnected)),
        onConfirm = {
            if (finalResult?.success == true) {
                onDismiss()
            } else {
                startInstall()
            }
        },
        maxWidth = 560.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // File header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                    .background(colors.layerContent)
                    .border(FluentTokens.StrokeWidth, colors.strokeDefault, RoundedCornerShape(FluentTokens.CornerMedium))
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FluentFileBadgeIcon(category = FileIconCategory.APK, size = 34.dp)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    BasicText(
                        text = apkInfo?.appLabel ?: entry.name,
                        style = typography.bodyStrong.copy(color = colors.textPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    BasicText(
                        text = "${entry.name} · ${PathFormat.formatBytes(entry.sizeBytes)}",
                        style = typography.caption.copy(color = colors.textSecondary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    BasicText(
                        text = entry.path,
                        style = typography.monoCaption.copy(color = colors.textSecondary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Backend selection pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicText(
                    text = "安装通道",
                    style = typography.captionStrong.copy(color = colors.textSecondary),
                )
                if (rootReady) {
                    FluentButton(
                        label = "Root (uid=0)",
                        leadingIcon = FluentIcon.Shield,
                        variant = if (selectedInstallBackend == AccessBackend.ROOT) {
                            FluentButtonVariant.ACCENT
                        } else {
                            FluentButtonVariant.STANDARD
                        },
                        enabled = !isInstalling,
                        onClick = { selectedInstallBackend = AccessBackend.ROOT },
                        modifier = Modifier.testTag("apk_install_channel_root"),
                    )
                }
                if (shizukuReady) {
                    FluentButton(
                        label = "Shizuku (UID 2000)",
                        leadingIcon = FluentIcon.Terminal,
                        variant = if (selectedInstallBackend == AccessBackend.SHIZUKU) {
                            FluentButtonVariant.ACCENT
                        } else {
                            FluentButtonVariant.STANDARD
                        },
                        enabled = !isInstalling,
                        onClick = { selectedInstallBackend = AccessBackend.SHIZUKU },
                        modifier = Modifier.testTag("apk_install_channel_shizuku"),
                    )
                }
                if (!rootReady && !shizukuReady) {
                    FluentBadge(
                        text = "未连接 Root / Shizuku",
                        background = colors.dangerBg,
                        foreground = colors.dangerFg,
                    )
                }
            }

            // APK Metadata Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                    .background(colors.layerSubChrome)
                    .border(FluentTokens.StrokeWidth, colors.strokeDefault, RoundedCornerShape(FluentTokens.CornerMedium))
                    .padding(10.dp),
            ) {
                val info = apkInfo
                when {
                    inspecting -> BasicText(
                        text = "正在解析 APK 清单、ABI 与签名信息...",
                        style = typography.caption.copy(color = colors.textSecondary),
                    )
                    info == null -> BasicText(
                        text = "未能提前解析 APK 元信息，仍可通过流式安装管道交由系统 PackageInstaller 校验安装。",
                        style = typography.caption.copy(color = colors.textSecondary),
                    )
                    else -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        ApkMetaLine("包名", info.packageName)
                        ApkMetaLine("版本", "v${info.versionName} (${info.versionCode})")
                        if (installedVersion != null) {
                            ApkMetaLine("设备已安装", "$installedVersion（将执行更新/覆盖）")
                        }
                        val sdkLabel = buildString {
                            if (info.minSdk > 0) append("minSdk ${info.minSdk}")
                            if (info.targetSdk > 0) {
                                if (isNotEmpty()) append(" · ")
                                append("targetSdk ${info.targetSdk}")
                            }
                        }.ifBlank { "—" }
                        val abiLabel = if (info.nativeAbis.isEmpty()) "纯 DEX (noarch)" else info.nativeAbis.joinToString(", ")
                        ApkMetaLine("SDK / ABI", "$sdkLabel · $abiLabel")
                        info.signingSha256?.let { sha ->
                            ApkMetaLine("签名 SHA-256", sha.take(35) + "…")
                        }
                    }
                }
            }

            FluentHorizontalDivider()

            // Install flags
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BasicText(
                    text = "安装选项（流式管道 cmd package install -S）",
                    style = typography.captionStrong.copy(color = colors.textSecondary),
                )
                ApkOptionToggleRow(
                    label = "覆盖/替换已安装应用 (-r)",
                    checked = replaceExisting,
                    enabled = !isInstalling,
                    onToggle = { replaceExisting = !replaceExisting },
                )
                ApkOptionToggleRow(
                    label = "允许安装测试包 (-t)",
                    checked = allowTest,
                    enabled = !isInstalling,
                    onToggle = { allowTest = !allowTest },
                )
                ApkOptionToggleRow(
                    label = "允许版本降级 (-d，仅部分调试包支持)",
                    checked = allowDowngrade,
                    enabled = !isInstalling,
                    onToggle = { allowDowngrade = !allowDowngrade },
                )
                ApkOptionToggleRow(
                    label = "安装后自动授予全部运行时权限 (-g)",
                    checked = grantPermissions,
                    enabled = !isInstalling,
                    onToggle = { grantPermissions = !grantPermissions },
                )
            }

            // Live progress & result card
            val snap = progress
            if (snap != null) {
                FluentHorizontalDivider()
                val frac = if (snap.totalBytes > 0L) {
                    (snap.bytesWritten.toFloat() / snap.totalBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val statusText = when (snap.stage) {
                    ApkInstallStage.PREPARING -> "正在准备特权安装会话..."
                    ApkInstallStage.STREAMING ->
                        "正在流式传输 APK: ${PathFormat.formatBytes(snap.bytesWritten)} / ${PathFormat.formatBytes(snap.totalBytes)} (${(frac * 100).toInt()}%)"
                    ApkInstallStage.COMMITTING -> "传输完成，正在提交系统 PackageInstaller 校验与安装..."
                    ApkInstallStage.SUCCEEDED -> "安装成功（${selectedInstallBackend.displayLabel}）"
                    ApkInstallStage.FAILED -> snap.result?.summary ?: "安装失败"
                }
                val bannerBg = when (snap.stage) {
                    ApkInstallStage.SUCCEEDED -> colors.accentSubtle
                    ApkInstallStage.FAILED -> colors.dangerBg
                    else -> colors.layerSubChrome
                }
                val bannerFg = when (snap.stage) {
                    ApkInstallStage.SUCCEEDED -> colors.accent
                    ApkInstallStage.FAILED -> colors.dangerFg
                    else -> colors.textPrimary
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("apk_install_status_card")
                        .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                        .background(bannerBg)
                        .border(FluentTokens.StrokeWidth, bannerFg.copy(alpha = 0.35f), RoundedCornerShape(FluentTokens.CornerMedium))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BasicText(
                        text = statusText,
                        style = typography.bodyStrong.copy(color = bannerFg),
                    )
                    if (snap.stage == ApkInstallStage.STREAMING || snap.stage == ApkInstallStage.COMMITTING) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(colors.strokeDefault),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(if (snap.stage == ApkInstallStage.COMMITTING) 1f else frac.coerceAtLeast(0.05f))
                                    .height(5.dp)
                                    .background(colors.accent),
                            )
                        }
                    }
                    if (snap.logLines.isNotEmpty()) {
                        BasicText(
                            text = snap.logLines.joinToString("\n"),
                            style = typography.monoCaption.copy(color = colors.textSecondary),
                        )
                    }
                    val installedPkg = apkInfo?.packageName
                    if (snap.stage == ApkInstallStage.SUCCEEDED && !installedPkg.isNullOrBlank()) {
                        val launchIntent = remember(installedPkg) {
                            context.packageManager.getLaunchIntentForPackage(installedPkg)
                        }
                        if (launchIntent != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                FluentButton(
                                    label = "启动应用",
                                    variant = FluentButtonVariant.STANDARD,
                                    onClick = {
                                        runCatching {
                                            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            context.startActivity(launchIntent)
                                        }
                                        onDismiss()
                                    },
                                    modifier = Modifier.testTag("apk_install_launch_btn"),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ApkMetaLine(label: String, value: String) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BasicText(
            text = label,
            style = typography.caption.copy(color = colors.textSecondary),
        )
        BasicText(
            text = value,
            style = typography.monoCaption.copy(color = colors.textPrimary),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ApkOptionToggleRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FluentTokens.CornerSmall))
            .clickable(enabled = enabled, onClick = onToggle)
            .padding(vertical = 3.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FluentCheckbox(
            checked = checked,
            onToggle = if (enabled) onToggle else null,
            contentDescription = label,
        )
        BasicText(
            text = label,
            style = typography.caption.copy(color = if (enabled) colors.textPrimary else colors.textDisabled),
        )
    }
}
