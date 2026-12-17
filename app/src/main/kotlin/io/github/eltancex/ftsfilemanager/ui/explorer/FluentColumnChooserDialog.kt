package io.github.eltancex.ftsfilemanager.ui.explorer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.settings.DetailsColumnConfig
import io.github.eltancex.ftsfilemanager.settings.DetailsColumnId
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentCheckbox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import kotlin.math.roundToInt

/**
 * Win11 "选择详细信息 (Choose Details)" dialog triggered from the Details table header's "其他(M)..." item.
 * Allows toggling visible columns (keeping 名称 locked), reordering columns with Up/Down,
 * editing column widths (or auto-fitting against the current folder), and resetting defaults.
 */
@Composable
fun FluentColumnChooserDialog(
    initialConfig: DetailsColumnConfig,
    currentEntries: List<FsEntry>,
    onApply: (DetailsColumnConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    var draft by remember(initialConfig) { mutableStateOf(initialConfig.normalized()) }
    var selectedColumn by remember { mutableStateOf(DetailsColumnId.MODIFIED) }
    var widthInputText by remember { mutableStateOf(draft.widthDpFor(selectedColumn).roundToInt().toString()) }

    val selectedIndex = draft.columnOrder.indexOf(selectedColumn)
    val canMoveUp = !selectedColumn.isLocked && selectedIndex > 1
    val canMoveDown = !selectedColumn.isLocked && selectedIndex in 1 until draft.columnOrder.lastIndex

    LaunchedEffect(selectedColumn, draft.widthsDp[selectedColumn]) {
        widthInputText = draft.widthDpFor(selectedColumn).roundToInt().toString()
    }

    FluentDialog(
        title = "选择详细信息",
        onDismissRequest = onDismiss,
        confirmLabel = "确定",
        dismissLabel = "取消",
        onConfirm = { onApply(draft.normalized()) },
        maxWidth = 600.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("column_chooser_dialog"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BasicText(
                text = "选择要在详细信息视图中显示的列，并可调整列顺序与列宽（所有列均为零额外 I/O 字段）。",
                style = typography.caption.copy(color = colors.textSecondary),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                // Left: scrollable ordered column checklist
                val listShape = RoundedCornerShape(FluentTokens.CornerMedium)
                val scrollState = rememberScrollState()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 240.dp, max = 330.dp)
                        .clip(listShape)
                        .background(colors.layerContent)
                        .border(FluentTokens.StrokeWidth, colors.strokeDefault, listShape)
                        .verticalScroll(scrollState)
                        .padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    draft.columnOrder.forEach { col ->
                        val isSelected = col == selectedColumn
                        val isChecked = draft.isVisible(col)
                        val rowShape = RoundedCornerShape(FluentTokens.CornerSmall)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("col_chooser_row_${col.key}")
                                .clip(rowShape)
                                .background(if (isSelected) colors.subtleSelected else Color.Transparent)
                                .then(
                                    if (isSelected) {
                                        Modifier.border(FluentTokens.StrokeWidth, colors.accent.copy(alpha = 0.45f), rowShape)
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable { selectedColumn = col }
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FluentCheckbox(
                                checked = isChecked,
                                enabled = !col.isLocked,
                                onToggle = if (col.isLocked) {
                                    null
                                } else {
                                    {
                                        selectedColumn = col
                                        draft = draft.toggleColumn(col)
                                    }
                                },
                                contentDescription = "显示列 ${col.label}",
                                modifier = Modifier.testTag("col_chooser_check_${col.key}"),
                            )
                            BasicText(
                                text = col.label,
                                style = typography.body.copy(
                                    color = if (col.isLocked) colors.textSecondary else colors.textPrimary,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (col.isLocked) {
                                FluentBadge(
                                    text = "必选",
                                    background = colors.subtleHover,
                                    foreground = colors.textSecondary,
                                )
                            } else {
                                BasicText(
                                    text = "${draft.widthDpFor(col).roundToInt()} dp",
                                    style = typography.monoCaption.copy(color = colors.textSecondary),
                                )
                            }
                        }
                    }
                }

                // Right: Win11 action buttons for selected column
                Column(
                    modifier = Modifier.width(164.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BasicText(
                        text = "当前列：${selectedColumn.label}",
                        style = typography.captionStrong.copy(color = colors.textPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FluentButton(
                        label = "上移",
                        leadingIcon = FluentIcon.ChevronUp,
                        enabled = canMoveUp,
                        onClick = { draft = draft.moveColumn(selectedColumn, -1) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("col_chooser_move_up"),
                    )
                    FluentButton(
                        label = "下移",
                        leadingIcon = FluentIcon.ChevronDown,
                        enabled = canMoveDown,
                        onClick = { draft = draft.moveColumn(selectedColumn, +1) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("col_chooser_move_down"),
                    )

                    FluentHorizontalDivider()

                    val checkedNow = draft.isVisible(selectedColumn)
                    FluentButton(
                        label = if (checkedNow) "隐藏此列" else "显示此列",
                        leadingIcon = if (checkedNow) FluentIcon.EyeOff else FluentIcon.Eye,
                        enabled = !selectedColumn.isLocked,
                        onClick = { draft = draft.toggleColumn(selectedColumn) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("col_chooser_toggle_vis"),
                    )

                    FluentHorizontalDivider()

                    FluentButton(
                        label = "自适应此列",
                        onClick = { draft = draft.autoFitColumn(selectedColumn, currentEntries) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("col_chooser_autofit_one"),
                    )
                    FluentButton(
                        label = "全部自适应",
                        onClick = { draft = draft.autoFitAllVisible(currentEntries) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("col_chooser_autofit_all"),
                    )
                    FluentButton(
                        label = "恢复默认",
                        variant = FluentButtonVariant.SUBTLE,
                        onClick = {
                            draft = DetailsColumnConfig.DEFAULT
                            selectedColumn = DetailsColumnId.MODIFIED
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("col_chooser_reset_btn"),
                    )
                }
            }

            // Bottom width control row for selected column
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicText(
                    text = "选定列宽度 (${selectedColumn.minWidthDp.roundToInt()}–${selectedColumn.maxWidthDp.roundToInt()} dp):",
                    style = typography.caption.copy(color = colors.textSecondary),
                    modifier = Modifier.weight(1f),
                )
                FluentButton(
                    label = "−16",
                    variant = FluentButtonVariant.STANDARD,
                    onClick = { draft = draft.resizeColumnByDelta(selectedColumn, -16f) },
                    modifier = Modifier.testTag("col_chooser_width_dec"),
                )
                FluentTextBox(
                    value = widthInputText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(4)
                        widthInputText = digits
                        val parsed = digits.toFloatOrNull()
                        if (parsed != null && parsed >= selectedColumn.minWidthDp) {
                            draft = draft.resizeColumn(selectedColumn, parsed)
                        }
                    },
                    placeholder = "dp",
                    monospace = true,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(72.dp),
                    inputModifier = Modifier.testTag("col_chooser_width_input"),
                )
                FluentButton(
                    label = "+16",
                    variant = FluentButtonVariant.STANDARD,
                    onClick = { draft = draft.resizeColumnByDelta(selectedColumn, +16f) },
                    modifier = Modifier.testTag("col_chooser_width_inc"),
                )
            }
        }
    }
}
