package io.github.eltancex.ftsfilemanager.ui.diagnostics

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.diagnostics.DiagnosticErrorSnapshot
import io.github.eltancex.ftsfilemanager.diagnostics.DiagnosticsExporter
import io.github.eltancex.ftsfilemanager.nativebridge.CapabilitySnapshot
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FluentErrorReportDialog(
    capabilities: CapabilitySnapshot,
    privilegedManager: PrivilegedBackendManager?,
    focusError: DiagnosticErrorSnapshot?,
    onCopyReport: (String) -> Unit,
    onSavedReport: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var refreshNonce by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var reportText by remember { mutableStateOf("") }
    var actionNotice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(focusError, refreshNonce) {
        isLoading = true
        reportText = withContext(Dispatchers.IO) {
            DiagnosticsExporter.collectRuntimeReport(
                context = context,
                capabilities = capabilities,
                privilegedManager = privilegedManager,
                focusError = focusError,
            )
        }
        isLoading = false
    }

    FluentDialog(
        title = if (focusError != null) "错误诊断报告 · ${focusError.title}" else "运行环境与错误诊断报告",
        onDismissRequest = onDismiss,
        confirmLabel = "关闭",
        confirmVariant = FluentButtonVariant.STANDARD,
        dismissLabel = null,
        onConfirm = onDismiss,
        minWidth = 560.dp,
        maxWidth = 860.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("error_report_dialog_root"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (focusError != null) {
                val cardShape = RoundedCornerShape(FluentTokens.CornerMedium)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(colors.rootBadgeBg)
                        .border(FluentTokens.StrokeWidth, colors.rootBadgeFg.copy(alpha = 0.35f), cardShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FluentBadge(
                            text = "${focusError.category} · ${focusError.stage}",
                            background = colors.rootBadgeFg.copy(alpha = 0.16f),
                            foreground = colors.rootBadgeFg,
                        )
                        BasicText(
                            text = focusError.title,
                            style = typography.bodyStrong.copy(color = colors.rootBadgeFg),
                        )
                    }
                    BasicText(
                        text = focusError.summary,
                        style = typography.caption.copy(color = colors.textPrimary),
                    )
                    if (focusError.isBinderSmallParcelFailure) {
                        BasicText(
                            text = "排查提示：此类 Binder 异常通常由远端 RootService 进程异常退出、SELinux 策略限制或回包超限触发。请导出下方完整报告反馈给开发者（已自动脱敏，不含密码与用户文件内容）。",
                            style = typography.micro.copy(color = colors.textSecondary),
                        )
                    }
                }
            } else {
                BasicText(
                    text = "以下诊断报告仅在本地按需采集（含设备/API/ABI、Root/Shizuku 阶段状态、脱敏异常栈与本进程近期 logcat），绝不自动上传。",
                    style = typography.caption.copy(color = colors.textSecondary),
                )
            }

            // Action toolbar
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FluentButton(
                    label = "复制报告",
                    leadingIcon = FluentIcon.Copy,
                    variant = FluentButtonVariant.ACCENT,
                    enabled = !isLoading && reportText.isNotEmpty(),
                    onClick = {
                        onCopyReport(reportText)
                        actionNotice = "已复制完整诊断报告到剪贴板"
                    },
                    modifier = Modifier.testTag("error_report_copy"),
                )
                FluentButton(
                    label = "保存为文件 (.txt)",
                    leadingIcon = FluentIcon.FileAdd,
                    variant = FluentButtonVariant.STANDARD,
                    enabled = !isLoading && reportText.isNotEmpty(),
                    onClick = {
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                DiagnosticsExporter.saveReportToFile(context, reportText)
                            }
                            res.fold(
                                onSuccess = { saved ->
                                    val path = saved.file.absolutePath
                                    actionNotice = "已保存诊断报告: $path"
                                    onSavedReport(path)
                                },
                                onFailure = { err ->
                                    actionNotice = "保存失败: ${err.message ?: "无法写入文件"}"
                                },
                            )
                        }
                    },
                    modifier = Modifier.testTag("error_report_save"),
                )
                FluentButton(
                    label = "分享报告",
                    leadingIcon = FluentIcon.OpenInNew,
                    variant = FluentButtonVariant.STANDARD,
                    enabled = !isLoading && reportText.isNotEmpty(),
                    onClick = {
                        DiagnosticsExporter.shareReportText(context, reportText).onFailure { err ->
                            actionNotice = "无法调起分享: ${err.message}"
                        }
                    },
                    modifier = Modifier.testTag("error_report_share"),
                )
                FluentButton(
                    label = "刷新日志",
                    leadingIcon = FluentIcon.Refresh,
                    variant = FluentButtonVariant.STANDARD,
                    enabled = !isLoading,
                    onClick = {
                        actionNotice = null
                        refreshNonce++
                    },
                    modifier = Modifier.testTag("error_report_refresh"),
                )
            }

            if (actionNotice != null) {
                BasicText(
                    text = actionNotice!!,
                    style = typography.caption.copy(color = colors.accent),
                )
            }

            val boxShape = RoundedCornerShape(FluentTokens.CornerMedium)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 420.dp)
                    .clip(boxShape)
                    .background(colors.layerContent)
                    .border(FluentTokens.StrokeWidth, colors.strokeDefault, boxShape)
                    .padding(10.dp),
            ) {
                if (isLoading) {
                    BasicText(
                        text = "正在收集本进程诊断信息与最近日志...",
                        style = typography.caption.copy(color = colors.textSecondary),
                    )
                } else {
                    SelectionContainer {
                        BasicText(
                            text = reportText,
                            style = typography.monoCaption.copy(color = colors.textPrimary),
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .horizontalScroll(rememberScrollState()),
                        )
                    }
                }
            }
        }
    }
}
