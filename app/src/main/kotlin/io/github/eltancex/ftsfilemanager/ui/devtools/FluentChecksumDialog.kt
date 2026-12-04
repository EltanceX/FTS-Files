package io.github.eltancex.ftsfilemanager.ui.devtools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.devtools.ChecksumEngine
import io.github.eltancex.ftsfilemanager.devtools.ChecksumMatchStatus
import io.github.eltancex.ftsfilemanager.devtools.ChecksumResult
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun FluentChecksumDialog(
    entry: FsEntry,
    backend: AccessBackend,
    resolveOps: (AccessBackend) -> PosixOpsAdapter,
    onCopyText: (label: String, text: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val cancelFlag = remember { AtomicBoolean(false) }

    var bytesRead by remember(entry.path) { mutableLongStateOf(0L) }
    var totalBytes by remember(entry.path) { mutableLongStateOf(entry.sizeBytes ?: -1L) }
    var result by remember(entry.path) { mutableStateOf<ChecksumResult?>(null) }
    var errorMsg by remember(entry.path) { mutableStateOf<String?>(null) }
    var expectedHash by remember(entry.path) { mutableStateOf("") }

    LaunchedEffect(entry.path, backend) {
        cancelFlag.set(false)
        errorMsg = null
        val computed = withContext(Dispatchers.IO) {
            runCatching {
                ChecksumEngine.computeAll(
                    path = entry.path,
                    ops = resolveOps(backend),
                    cancelled = cancelFlag,
                    onProgress = { read, total ->
                        bytesRead = read
                        if (total > 0L) totalBytes = total
                    },
                )
            }
        }
        computed.onSuccess { result = it }.onFailure { errorMsg = it.message ?: "计算校验和失败" }
    }

    DisposableEffect(Unit) {
        onDispose { cancelFlag.set(true) }
    }

    FluentDialog(
        title = "文件校验和与哈希比对 · ${entry.name}",
        onDismissRequest = {
            cancelFlag.set(true)
            onDismiss()
        },
        confirmLabel = "关闭",
        confirmVariant = FluentButtonVariant.STANDARD,
        dismissLabel = null,
        onConfirm = {
            cancelFlag.set(true)
            onDismiss()
        },
        minWidth = 500.dp,
        maxWidth = 680.dp,
    ) {
        BasicText(
            text = "${entry.path}  (${PathFormat.formatBytes(entry.sizeBytes)} · ${backend.displayLabel})",
            style = typography.monoCaption.copy(color = colors.textSecondary),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        val res = result
        if (errorMsg != null) {
            BasicText(text = errorMsg ?: "", style = typography.body.copy(color = colors.dangerFg))
        } else if (res == null) {
            val fraction = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BasicText(
                    text = "单遍流式计算 CRC32 / MD5 / SHA-1 / SHA-256 / SHA-512 (${PathFormat.formatBytes(bytesRead)} / ${PathFormat.formatBytes(totalBytes)})",
                    style = typography.caption.copy(color = colors.accent),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(colors.strokeDefault),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction.coerceAtLeast(0.05f))
                            .height(6.dp)
                            .background(colors.accent),
                    )
                }
            }
        } else {
            BasicText(
                text = "计算完成 · 耗时 ${res.elapsedMs} ms · 读取 ${PathFormat.formatBytes(res.sizeBytes)}",
                style = typography.caption.copy(color = colors.textSecondary),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                    .background(colors.layerContent)
                    .border(FluentTokens.StrokeWidth, colors.strokeDefault, RoundedCornerShape(FluentTokens.CornerMedium))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HashRow("CRC32", res.crc32) { onCopyText("CRC32", res.crc32) }
                HashRow("MD5", res.md5) { onCopyText("MD5", res.md5) }
                HashRow("SHA-1", res.sha1) { onCopyText("SHA-1", res.sha1) }
                HashRow("SHA-256", res.sha256) { onCopyText("SHA-256", res.sha256) }
                HashRow("SHA-512", res.sha512) { onCopyText("SHA-512", res.sha512) }
            }

            // Expected hash verification box
            BasicText(
                text = "预期哈希比对（自动识别 CRC32 / MD5 / SHA-1 / SHA-256 / SHA-512）",
                style = typography.captionStrong.copy(color = colors.textPrimary),
            )
            FluentTextBox(
                value = expectedHash,
                onValueChange = { expectedHash = it },
                placeholder = "粘贴官方或构建产物哈希值进行一键校验...",
                trailingClear = true,
                monospace = true,
                modifier = Modifier.fillMaxWidth(),
                inputModifier = Modifier.testTag("checksum_expected_input"),
            )

            val cmp = remember(expectedHash, res) { ChecksumEngine.compareExpected(expectedHash, res) }
            if (cmp.status != ChecksumMatchStatus.EMPTY) {
                val (bg, fg, prefix) = when (cmp.status) {
                    ChecksumMatchStatus.MATCHED -> Triple(colors.accentSubtle, colors.accent, "✓ ")
                    ChecksumMatchStatus.MISMATCH -> Triple(colors.dangerBg, colors.dangerFg, "✕ ")
                    ChecksumMatchStatus.INVALID_HEX -> Triple(colors.readOnlyBadgeBg, colors.readOnlyBadgeFg, "! ")
                    ChecksumMatchStatus.EMPTY -> Triple(colors.layerCard, colors.textSecondary, "")
                }
                FluentBadge(
                    text = "$prefix${cmp.detail}",
                    background = bg,
                    foreground = fg,
                    modifier = Modifier.testTag("checksum_compare_badge"),
                )
            }
        }
    }
}

@Composable
private fun HashRow(
    algorithm: String,
    value: String,
    onCopy: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BasicText(
            text = algorithm,
            style = typography.captionStrong.copy(color = colors.accent),
            modifier = Modifier.fillMaxWidth(0.14f),
        )
        BasicText(
            text = value,
            style = typography.monoCaption.copy(color = colors.textPrimary),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        FluentIconButton(
            icon = FluentIcon.Copy,
            contentDescription = "复制 $algorithm",
            onClick = onCopy,
            iconSize = 13.dp,
            buttonSize = 26.dp,
        )
    }
}
