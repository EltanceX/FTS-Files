package io.github.eltancex.ftsfilemanager.ui.jobs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.eltancex.ftsfilemanager.jobs.ConflictAction
import io.github.eltancex.ftsfilemanager.jobs.ConflictDecision
import io.github.eltancex.ftsfilemanager.jobs.ConflictPrompt
import io.github.eltancex.ftsfilemanager.jobs.FileJobSnapshot
import io.github.eltancex.ftsfilemanager.jobs.FileJobStatus
import io.github.eltancex.ftsfilemanager.jobs.JobManagerUiState
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentCheckbox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.PathFormat

@Composable
fun FluentJobProgressCard(
    jobState: JobManagerUiState,
    onToggleExpanded: () -> Unit,
    onTogglePause: (String) -> Unit,
    onCancelJob: (String) -> Unit,
    onDismissJob: (String) -> Unit,
    onClearFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!jobState.hasVisibleJobs) return
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerLarge)
    val activeCount = jobState.activeJobs.size
    val finishedCount = jobState.jobs.size - activeCount

    Column(
        modifier = modifier
            .width(368.dp)
            .testTag("job_progress_card")
            .shadow(14.dp, shape)
            .clip(shape)
            .background(colors.flyoutSurface)
            .border(FluentTokens.StrokeWidth, colors.strokeControl, shape),
    ) {
        // Card Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.layerChrome)
                .clickable(onClick = onToggleExpanded)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FluentGlyph(
                icon = if (jobState.isPanelExpanded) FluentIcon.ChevronDown else FluentIcon.ChevronRight,
                tint = colors.textSecondary,
                size = 12.dp,
            )
            BasicText(
                text = if (activeCount > 0) {
                    "文件任务 · $activeCount 项进行中"
                } else {
                    "文件任务 · 已完成 $finishedCount 项"
                },
                style = typography.captionStrong.copy(color = colors.textPrimary),
                modifier = Modifier.weight(1f),
            )
            if (finishedCount > 0) {
                FluentButton(
                    label = "清除已完成",
                    onClick = onClearFinished,
                    modifier = Modifier.testTag("job_clear_finished"),
                )
            }
        }

        if (jobState.isPanelExpanded) {
            FluentHorizontalDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                jobState.jobs.forEach { job ->
                    JobItemCard(
                        job = job,
                        onTogglePause = { onTogglePause(job.id) },
                        onCancel = { onCancelJob(job.id) },
                        onDismiss = { onDismissJob(job.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun JobItemCard(
    job: FileJobSnapshot,
    onTogglePause: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerMedium)
    var showErrors by remember(job.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.layerCard)
            .border(FluentTokens.StrokeWidth, colors.strokeDefault, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BasicText(
                text = job.title,
                style = typography.captionStrong.copy(color = colors.textPrimary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val (badgeText, badgeBg, badgeFg) = when (job.status) {
                FileJobStatus.QUEUED -> Triple("排队中", colors.subtleHover, colors.textSecondary)
                FileJobStatus.RUNNING -> Triple("${(job.progressFraction * 100).toInt()}%", colors.accentSubtle, colors.accent)
                FileJobStatus.PAUSED -> Triple("已暂停", colors.readOnlyBadgeBg, colors.readOnlyBadgeFg)
                FileJobStatus.WAITING_CONFLICT -> Triple("等待冲突", colors.readOnlyBadgeBg, colors.readOnlyBadgeFg)
                FileJobStatus.COMPLETED -> Triple("已完成", colors.accentSubtle, colors.accent)
                FileJobStatus.CANCELLED -> Triple("已取消", colors.subtleHover, colors.textSecondary)
                FileJobStatus.FAILED -> Triple("有错误", colors.dangerBg, colors.dangerFg)
            }
            FluentBadge(text = badgeText, background = badgeBg, foreground = badgeFg)
            if (!job.isActive) {
                FluentIconButton(
                    icon = FluentIcon.Dismiss,
                    contentDescription = "关闭任务记录",
                    onClick = onDismiss,
                    iconSize = 11.dp,
                    buttonSize = 22.dp,
                )
            }
        }

        // Fluent Linear Progress Bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(colors.strokeDivider),
        ) {
            val barColor = when (job.status) {
                FileJobStatus.FAILED -> colors.dangerFg
                FileJobStatus.PAUSED, FileJobStatus.CANCELLED -> colors.textSecondary
                else -> colors.accent
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth(job.progressFraction.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(2.dp))
                    .background(barColor),
            )
        }

        val statsText = buildString {
            if (job.totalItems > 0) append("${job.completedItems}/${job.totalItems} 项")
            if (job.totalBytes > 0L) {
                if (isNotEmpty()) append(" · ")
                append("${PathFormat.formatBytes(job.completedBytes)} / ${PathFormat.formatBytes(job.totalBytes)}")
            }
            if (job.bytesPerSecond > 0L && job.status == FileJobStatus.RUNNING) {
                if (isNotEmpty()) append(" · ")
                append("${PathFormat.formatBytes(job.bytesPerSecond)}/s")
            }
        }
        if (statsText.isNotEmpty()) {
            BasicText(
                text = statsText,
                style = typography.monoCaption.copy(color = colors.textSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (job.currentItemName.isNotEmpty() && job.isActive) {
            BasicText(
                text = job.currentItemName,
                style = typography.micro.copy(color = colors.textSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (job.errorSummary != null) {
            BasicText(
                text = job.errorSummary,
                style = typography.micro.copy(
                    color = if (job.status == FileJobStatus.FAILED) colors.dangerFg else colors.textSecondary,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (job.isActive) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FluentButton(
                    label = if (job.status == FileJobStatus.PAUSED) "继续" else "暂停",
                    variant = FluentButtonVariant.STANDARD,
                    onClick = onTogglePause,
                    modifier = Modifier.testTag("job_pause_${job.id}"),
                )
                Box(modifier = Modifier.width(6.dp))
                FluentButton(
                    label = "取消",
                    variant = FluentButtonVariant.DANGER,
                    onClick = onCancel,
                    modifier = Modifier.testTag("job_cancel_${job.id}"),
                )
            }
        } else if (job.failedItems.isNotEmpty()) {
            BasicText(
                text = if (showErrors) "收起失败详情 ▴" else "查看 ${job.failedItems.size} 条失败详情 ▾",
                style = typography.micro.copy(color = colors.accent),
                modifier = Modifier.clickable { showErrors = !showErrors },
            )
            if (showErrors) {
                job.failedItems.take(5).forEach { errLine ->
                    BasicText(
                        text = "• $errLine",
                        style = typography.monoCaption.copy(color = colors.dangerFg),
                    )
                }
            }
        }
    }
}

@Composable
fun FluentConflictDialog(
    prompt: ConflictPrompt,
    onResolve: (ConflictDecision) -> Unit,
    onCancelJob: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerDialog)
    var applyToAll by remember(prompt.jobId, prompt.targetPath) { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onCancelJob,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 380.dp, max = 520.dp)
                .testTag("conflict_dialog")
                .shadow(20.dp, shape)
                .clip(shape)
                .background(colors.layerElevated)
                .border(FluentTokens.StrokeWidth, colors.strokeControl, shape),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BasicText(
                    text = "目标位置已存在同名项目",
                    style = typography.title.copy(color = colors.textPrimary),
                )
                BasicText(
                    text = "文件名：${PathFormat.fileName(prompt.targetPath)}",
                    style = typography.bodyStrong.copy(color = colors.textPrimary),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ConflictSideCard(
                        heading = "源文件",
                        path = prompt.sourcePath,
                        sizeText = if (prompt.sourceIsDirectory) "文件夹" else PathFormat.formatBytes(prompt.sourceSizeBytes),
                        modifier = Modifier.weight(1f),
                    )
                    ConflictSideCard(
                        heading = "现有目标",
                        path = prompt.targetPath,
                        sizeText = if (prompt.targetIsDirectory) "文件夹" else PathFormat.formatBytes(prompt.targetSizeBytes),
                        modifier = Modifier.weight(1f),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FluentButton(
                        label = ConflictAction.KEEP_BOTH.label,
                        variant = FluentButtonVariant.ACCENT,
                        onClick = { onResolve(ConflictDecision(ConflictAction.KEEP_BOTH, applyToAll)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("conflict_keep_both"),
                    )
                    FluentButton(
                        label = if (prompt.sourceIsDirectory && prompt.targetIsDirectory) "合并文件夹并按需替换" else ConflictAction.REPLACE.label,
                        variant = FluentButtonVariant.STANDARD,
                        onClick = { onResolve(ConflictDecision(ConflictAction.REPLACE, applyToAll)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("conflict_replace"),
                    )
                    FluentButton(
                        label = ConflictAction.SKIP.label,
                        variant = FluentButtonVariant.STANDARD,
                        onClick = { onResolve(ConflictDecision(ConflictAction.SKIP, applyToAll)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("conflict_skip"),
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { applyToAll = !applyToAll }
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FluentCheckbox(
                        checked = applyToAll,
                        onToggle = { applyToAll = !applyToAll },
                        contentDescription = "应用到全部冲突",
                        modifier = Modifier.testTag("conflict_apply_all"),
                    )
                    BasicText(
                        text = "对本次任务中的所有后续冲突执行此操作",
                        style = typography.caption.copy(color = colors.textSecondary),
                    )
                }
            }

            FluentHorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.layerChrome)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                FluentButton(
                    label = "取消整个任务",
                    variant = FluentButtonVariant.DANGER,
                    onClick = onCancelJob,
                )
            }
        }
    }
}

@Composable
private fun ConflictSideCard(
    heading: String,
    path: String,
    sizeText: String,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerMedium)
    Column(
        modifier = modifier
            .clip(shape)
            .background(colors.layerCard)
            .border(FluentTokens.StrokeWidth, colors.strokeDefault, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        BasicText(text = heading, style = typography.captionStrong.copy(color = colors.accent))
        BasicText(
            text = path,
            style = typography.monoCaption.copy(color = colors.textPrimary),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        BasicText(
            text = sizeText,
            style = typography.monoCaption.copy(color = colors.textSecondary),
        )
    }
}
