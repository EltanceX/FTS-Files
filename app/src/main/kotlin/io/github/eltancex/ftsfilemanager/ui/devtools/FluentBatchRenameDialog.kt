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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.devtools.BatchRenameEngine
import io.github.eltancex.ftsfilemanager.devtools.BatchRenameRule
import io.github.eltancex.ftsfilemanager.devtools.RenameCaseMode
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentCheckbox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.FsEntry

@Composable
fun FluentBatchRenameDialog(
    targets: List<FsEntry>,
    siblingNamesInDir: Set<String>,
    onDismiss: () -> Unit,
    onApply: (List<Pair<String, String>>) -> Unit, // List of (oldPath, newName)
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    var findPattern by remember { mutableStateOf("") }
    var replaceWith by remember { mutableStateOf("") }
    var useRegex by remember { mutableStateOf(false) }
    var ignoreCase by remember { mutableStateOf(true) }
    var prefix by remember { mutableStateOf("") }
    var suffix by remember { mutableStateOf("") }
    var caseMode by remember { mutableStateOf(RenameCaseMode.KEEP) }
    var preserveExtension by remember { mutableStateOf(true) }

    val plan = remember(targets, siblingNamesInDir, findPattern, replaceWith, useRegex, ignoreCase, prefix, suffix, caseMode, preserveExtension) {
        BatchRenameEngine.buildPlan(
            targets = targets,
            siblingNamesInDir = siblingNamesInDir,
            rule = BatchRenameRule(
                findPattern = findPattern,
                replaceWith = replaceWith,
                useRegex = useRegex,
                ignoreCase = ignoreCase,
                prefix = prefix,
                suffix = suffix,
                caseMode = caseMode,
                preserveExtension = preserveExtension,
            ),
        )
    }

    FluentDialog(
        title = "正则批量重命名 (${targets.size} 项)",
        onDismissRequest = onDismiss,
        warningBanner = plan.ruleError ?: if (plan.conflictCount > 0) "存在 ${plan.conflictCount} 项名称冲突或非法字符，请修正规则后再应用。" else null,
        confirmLabel = "应用重命名 (${plan.changedCount})",
        confirmEnabled = plan.canApply,
        onConfirm = {
            val pairs = plan.items
                .filter { it.changed && it.conflictError == null }
                .map { it.entry.path to it.proposedName }
            onApply(pairs)
        },
        minWidth = 540.dp,
        maxWidth = 780.dp,
    ) {
        // Find & Replace row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText("查找内容", style = typography.captionStrong.copy(color = colors.textPrimary))
                FluentTextBox(
                    value = findPattern,
                    onValueChange = { findPattern = it },
                    placeholder = if (useRegex) "正则表达式，如 (\\d+)_(.*)" else "要替换的文本",
                    monospace = true,
                    modifier = Modifier.fillMaxWidth(),
                    inputModifier = Modifier.testTag("batch_rename_find"),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText("替换为（支持 \$1 与 {n:03}）", style = typography.captionStrong.copy(color = colors.textPrimary))
                FluentTextBox(
                    value = replaceWith,
                    onValueChange = { replaceWith = it },
                    placeholder = if (useRegex) "如 \$2_{n:03}" else "新文本或 {n:03}",
                    monospace = true,
                    modifier = Modifier.fillMaxWidth(),
                    inputModifier = Modifier.testTag("batch_rename_replace"),
                )
            }
        }

        // Prefix & Suffix row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText("前缀 (支持 {n:03})", style = typography.captionStrong.copy(color = colors.textPrimary))
                FluentTextBox(
                    value = prefix,
                    onValueChange = { prefix = it },
                    placeholder = "例如 img_{n:03}_",
                    monospace = true,
                    modifier = Modifier.fillMaxWidth(),
                    inputModifier = Modifier.testTag("batch_rename_prefix"),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText("后缀", style = typography.captionStrong.copy(color = colors.textPrimary))
                FluentTextBox(
                    value = suffix,
                    onValueChange = { suffix = it },
                    placeholder = "例如 _v2",
                    monospace = true,
                    modifier = Modifier.fillMaxWidth(),
                    inputModifier = Modifier.testTag("batch_rename_suffix"),
                )
            }
        }

        // Options row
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
                modifier = Modifier.clickable { useRegex = !useRegex },
            ) {
                FluentCheckbox(checked = useRegex, onToggle = { useRegex = !useRegex }, contentDescription = "使用正则")
                BasicText("正则模式", style = typography.caption.copy(color = colors.textPrimary))
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.clickable { ignoreCase = !ignoreCase },
            ) {
                FluentCheckbox(checked = ignoreCase, onToggle = { ignoreCase = !ignoreCase }, contentDescription = "忽略大小写")
                BasicText("忽略大小写", style = typography.caption.copy(color = colors.textPrimary))
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.clickable { preserveExtension = !preserveExtension },
            ) {
                FluentCheckbox(checked = preserveExtension, onToggle = { preserveExtension = !preserveExtension }, contentDescription = "保留扩展名")
                BasicText("保留扩展名", style = typography.caption.copy(color = colors.textPrimary))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                RenameCaseMode.entries.forEach { m ->
                    FluentButton(
                        label = m.label,
                        active = caseMode == m,
                        onClick = { caseMode = m },
                    )
                }
            }
        }

        // Live Preview Table
        BasicText(
            text = "实时变更预览（将修改 ${plan.changedCount} / ${targets.size} 项）",
            style = typography.captionStrong.copy(color = colors.textPrimary),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                .background(colors.layerContent)
                .border(FluentTokens.StrokeWidth, colors.strokeDefault, RoundedCornerShape(FluentTokens.CornerMedium)),
        ) {
            LazyColumn(modifier = Modifier.fillMaxWidth().testTag("batch_rename_preview")) {
                items(plan.items, key = { it.entry.path }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BasicText(
                            text = item.entry.name,
                            style = typography.monoCaption.copy(color = colors.textSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        BasicText("→", style = typography.caption.copy(color = colors.textDisabled))
                        BasicText(
                            text = item.proposedName,
                            style = typography.monoCaption.copy(
                                color = when {
                                    item.conflictError != null -> colors.dangerFg
                                    item.changed -> colors.accent
                                    else -> colors.textSecondary
                                },
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        item.conflictError?.let { err ->
                            FluentBadge(
                                text = err,
                                background = colors.dangerBg,
                                foreground = colors.dangerFg,
                            )
                        }
                    }
                    FluentHorizontalDivider()
                }
            }
        }
    }
}
