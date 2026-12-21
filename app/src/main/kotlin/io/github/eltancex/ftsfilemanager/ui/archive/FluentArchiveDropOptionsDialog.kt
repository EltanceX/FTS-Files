package io.github.eltancex.ftsfilemanager.ui.archive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.archive.ArchiveCompressionLevel
import io.github.eltancex.ftsfilemanager.archive.ArchiveCreateOptions
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.archive.ZipEncryptionType
import io.github.eltancex.ftsfilemanager.ui.explorer.PaneId
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentCheckbox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentDialog
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat

enum class ArchiveDropAction {
    OPEN_ARCHIVE,
    CREATE_NEW_ARCHIVE,
    ADD_TO_CURRENT_ARCHIVE,
}

data class ArchiveDropRequest(
    val targetArchivePath: String,
    val targetArchiveName: String,
    val targetArchiveBackend: AccessBackend,
    val targetVirtualDir: String,
    val targetPane: PaneId,
    val targetIsMutableZip: Boolean,
    val targetIsReadOnlyMount: Boolean,
    val targetExistingPassword: String? = null,
    val sourcePaths: List<String>,
    val sourceBackend: AccessBackend,
    val droppedFirstSupportedArchivePath: String? = null,
)

data class ArchiveDropDecision(
    val action: ArchiveDropAction,
    val newArchiveName: String,
    val options: ArchiveCreateOptions,
)

object ArchiveDropOptionsLogic {
    fun buildRequest(
        targetArchivePath: String,
        targetArchiveName: String,
        targetArchiveBackend: AccessBackend,
        targetVirtualDir: String,
        targetPane: PaneId,
        targetIsMutableZip: Boolean,
        targetIsReadOnlyMount: Boolean,
        targetExistingPassword: String?,
        rawSourcePaths: List<String>,
        sourceBackend: AccessBackend,
    ): ArchiveDropRequest? {
        val normTarget = PathFormat.normalizePosixPath(targetArchivePath)
        val sameBackend = sourceBackend == targetArchiveBackend
        val cleanedSources = rawSourcePaths
            .map { PathFormat.normalizePosixPath(it) }
            .distinct()
            .filter { src -> !(sameBackend && src == normTarget) }
        if (cleanedSources.isEmpty()) return null
        val firstSupportedArchive = cleanedSources.firstOrNull { src ->
            ArchiveFormat.isSupportedArchive(PathFormat.fileName(src))
        }
        return ArchiveDropRequest(
            targetArchivePath = normTarget,
            targetArchiveName = targetArchiveName,
            targetArchiveBackend = targetArchiveBackend,
            targetVirtualDir = targetVirtualDir.trim('/'),
            targetPane = targetPane,
            targetIsMutableZip = targetIsMutableZip,
            targetIsReadOnlyMount = targetIsReadOnlyMount,
            targetExistingPassword = targetExistingPassword,
            sourcePaths = cleanedSources,
            sourceBackend = sourceBackend,
            droppedFirstSupportedArchivePath = firstSupportedArchive,
        )
    }

    fun resolveDefaultAction(request: ArchiveDropRequest): ArchiveDropAction = when {
        request.targetIsMutableZip -> ArchiveDropAction.ADD_TO_CURRENT_ARCHIVE
        request.droppedFirstSupportedArchivePath != null -> ArchiveDropAction.OPEN_ARCHIVE
        else -> ArchiveDropAction.CREATE_NEW_ARCHIVE
    }

    fun defaultNewArchiveName(sourcePaths: List<String>): String {
        if (sourcePaths.isEmpty()) return "archive.zip"
        val first = PathFormat.fileName(sourcePaths.first())
        val base = if (sourcePaths.size == 1) {
            first.substringBeforeLast('.').ifBlank { first }
        } else {
            val parentName = PathFormat.fileName(PathFormat.parentPath(sourcePaths.first()))
                .takeIf { it.isNotBlank() && it != "/" }
                ?: "archive"
            "${parentName}_${sourcePaths.size}"
        }
        return if (base.endsWith(".zip", ignoreCase = true)) base else "$base.zip"
    }

    fun normalizeZipFileName(rawName: String): String {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.endsWith(".zip", ignoreCase = true)) trimmed else "$trimmed.zip"
    }

    fun validate(
        request: ArchiveDropRequest,
        action: ArchiveDropAction,
        newArchiveName: String,
        usePassword: Boolean,
        password: String,
        confirmPassword: String,
    ): String? {
        when (action) {
            ArchiveDropAction.OPEN_ARCHIVE -> {
                if (request.droppedFirstSupportedArchivePath == null) {
                    return "拖入的文件不是支持的压缩包格式"
                }
                return null
            }
            ArchiveDropAction.CREATE_NEW_ARCHIVE -> {
                if (request.targetIsReadOnlyMount) {
                    return "目标目录为只读挂载，无法新建压缩文件"
                }
                val clean = newArchiveName.trim()
                if (clean.isEmpty() || '/' in clean || '\\' in clean) {
                    return "请输入合法的压缩包文件名"
                }
            }
            ArchiveDropAction.ADD_TO_CURRENT_ARCHIVE -> {
                if (!request.targetIsMutableZip) {
                    return "当前压缩包不支持添加条目（仅支持非分卷 .zip）"
                }
            }
        }
        if (usePassword) {
            if (password.isEmpty()) return "请输入密码"
            if (password != confirmPassword) return "两次输入的密码不一致"
        }
        return null
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FluentArchiveDropOptionsDialog(
    request: ArchiveDropRequest,
    onDismiss: () -> Unit,
    onConfirm: (ArchiveDropDecision) -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    var selectedAction by remember(request) {
        mutableStateOf(ArchiveDropOptionsLogic.resolveDefaultAction(request))
    }
    var newArchiveName by remember(request) {
        mutableStateOf(ArchiveDropOptionsLogic.defaultNewArchiveName(request.sourcePaths))
    }
    var usePassword by remember(request) { mutableStateOf(false) }
    var password by remember(request) { mutableStateOf("") }
    var confirmPassword by remember(request) { mutableStateOf("") }
    var showPassword by remember(request) { mutableStateOf(false) }
    var encryptionType by remember(request) { mutableStateOf(ZipEncryptionType.AES_256) }

    val canOpenDroppedArchive = request.droppedFirstSupportedArchivePath != null
    val canCreateNew = !request.targetIsReadOnlyMount
    val canAddCurrent = request.targetIsMutableZip
    val passwordSectionEnabled = selectedAction != ArchiveDropAction.OPEN_ARCHIVE

    val validationError = ArchiveDropOptionsLogic.validate(
        request = request,
        action = selectedAction,
        newArchiveName = newArchiveName,
        usePassword = passwordSectionEnabled && usePassword,
        password = password,
        confirmPassword = confirmPassword,
    )

    val sourcePreview = remember(request.sourcePaths) {
        val names = request.sourcePaths.take(3).map { PathFormat.fileName(it) }
        val suffix = if (request.sourcePaths.size > 3) " 等 ${request.sourcePaths.size} 项" else ""
        names.joinToString("、") + suffix
    }
    val targetSubPath = if (request.targetVirtualDir.isEmpty()) "/" else "/${request.targetVirtualDir}"

    FluentDialog(
        title = "压缩文件选项",
        confirmLabel = "确定",
        confirmVariant = FluentButtonVariant.ACCENT,
        confirmEnabled = validationError == null,
        onConfirm = {
            val effectiveUsePwd = passwordSectionEnabled && usePassword
            val options = ArchiveCreateOptions(
                compressionLevel = ArchiveCompressionLevel.NORMAL,
                password = if (effectiveUsePwd) password else null,
                zipEncryption = if (effectiveUsePwd) encryptionType else ZipEncryptionType.NONE,
            )
            onConfirm(
                ArchiveDropDecision(
                    action = selectedAction,
                    newArchiveName = ArchiveDropOptionsLogic.normalizeZipFileName(newArchiveName),
                    options = options,
                ),
            )
        },
        dismissLabel = "取消",
        onDismissRequest = onDismiss,
        minWidth = 480.dp,
        maxWidth = 600.dp,
    ) {
        // Context summary card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                .background(colors.layerSubChrome)
                .border(FluentTokens.StrokeWidth, colors.strokeDefault, RoundedCornerShape(FluentTokens.CornerMedium))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            BasicText(
                text = "目标压缩文件：${request.targetArchiveName}（位置 $targetSubPath）",
                style = typography.captionStrong.copy(color = colors.textPrimary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                text = "拖入项目（${request.sourcePaths.size} 项）：$sourcePreview",
                style = typography.caption.copy(color = colors.textSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        BasicText(
            text = "选择以下选项:",
            style = typography.captionStrong.copy(color = colors.textPrimary),
        )
        FluentHorizontalDivider()

        // Bandizip-style 3 Radio Options
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FluentRadioOptionRow(
                label = "打开压缩文件(O)",
                hint = if (canOpenDroppedArchive) {
                    "直接打开 ${PathFormat.fileName(request.droppedFirstSupportedArchivePath.orEmpty())}"
                } else {
                    "拖入项中无支持的压缩文件"
                },
                selected = selectedAction == ArchiveDropAction.OPEN_ARCHIVE,
                enabled = canOpenDroppedArchive,
                onClick = { selectedAction = ArchiveDropAction.OPEN_ARCHIVE },
                modifier = Modifier.testTag("arc_drop_opt_open"),
            )

            FluentRadioOptionRow(
                label = "新建压缩文件(N)",
                hint = if (canCreateNew) {
                    "在 ${PathFormat.fileName(PathFormat.parentPath(request.targetArchivePath))} 中创建新的 .zip 压缩包"
                } else {
                    "当前挂载目录为只读"
                },
                selected = selectedAction == ArchiveDropAction.CREATE_NEW_ARCHIVE,
                enabled = canCreateNew,
                onClick = { selectedAction = ArchiveDropAction.CREATE_NEW_ARCHIVE },
                modifier = Modifier.testTag("arc_drop_opt_new"),
            )

            if (selectedAction == ArchiveDropAction.CREATE_NEW_ARCHIVE) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 26.dp, top = 2.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BasicText(
                        text = "新建文件名",
                        style = typography.caption.copy(color = colors.textSecondary),
                    )
                    FluentTextBox(
                        value = newArchiveName,
                        onValueChange = { newArchiveName = it },
                        placeholder = "archive.zip",
                        monospace = true,
                        modifier = Modifier.weight(1f),
                        inputModifier = Modifier.testTag("arc_drop_new_name"),
                    )
                }
            }

            FluentRadioOptionRow(
                label = "添加文件到当前压缩文件(A)",
                hint = if (canAddCurrent) {
                    "安全原子写入到 ${request.targetArchiveName} ($targetSubPath)"
                } else {
                    "当前压缩包为只读，仅非分卷 .zip 支持添加"
                },
                selected = selectedAction == ArchiveDropAction.ADD_TO_CURRENT_ARCHIVE,
                enabled = canAddCurrent,
                onClick = { selectedAction = ArchiveDropAction.ADD_TO_CURRENT_ARCHIVE },
                modifier = Modifier.testTag("arc_drop_opt_add"),
            )
        }

        // Bandizip-style Password Section
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, top = 4.dp)
                .alpha(if (passwordSectionEnabled) 1f else 0.45f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .width(96.dp)
                        .clickable(enabled = passwordSectionEnabled) { usePassword = !usePassword }
                        .testTag("arc_drop_use_password"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FluentCheckbox(
                        checked = usePassword && passwordSectionEnabled,
                        onToggle = { if (passwordSectionEnabled) usePassword = !usePassword },
                        contentDescription = "使用密码",
                    )
                    BasicText(
                        text = "使用密码",
                        style = typography.caption.copy(color = colors.textPrimary),
                    )
                }

                FluentTextBox(
                    value = password,
                    onValueChange = { if (passwordSectionEnabled && usePassword) password = it },
                    placeholder = if (usePassword) "输入密码" else "",
                    enabled = passwordSectionEnabled && usePassword,
                    monospace = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.weight(1f),
                    inputModifier = Modifier.testTag("arc_drop_password_input"),
                )

                Row(
                    modifier = Modifier
                        .clickable(enabled = passwordSectionEnabled && usePassword) { showPassword = !showPassword }
                        .testTag("arc_drop_show_password"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    FluentCheckbox(
                        checked = showPassword,
                        onToggle = { if (passwordSectionEnabled && usePassword) showPassword = !showPassword },
                        contentDescription = "显示密码",
                    )
                    BasicText(
                        text = "显示密码",
                        style = typography.caption.copy(color = colors.textPrimary),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicText(
                    text = "重新输入密码",
                    style = typography.caption.copy(
                        color = if (passwordSectionEnabled && usePassword) colors.textPrimary else colors.textSecondary,
                    ),
                    modifier = Modifier.width(96.dp),
                )
                FluentTextBox(
                    value = confirmPassword,
                    onValueChange = { if (passwordSectionEnabled && usePassword) confirmPassword = it },
                    placeholder = if (usePassword) "再次输入密码以确认" else "",
                    enabled = passwordSectionEnabled && usePassword,
                    monospace = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.weight(1f),
                    inputModifier = Modifier.testTag("arc_drop_confirm_password_input"),
                )
            }

            if (passwordSectionEnabled && usePassword) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(ZipEncryptionType.AES_256, ZipEncryptionType.ZIP_STANDARD).forEach { enc ->
                        FluentButton(
                            label = enc.label,
                            variant = FluentButtonVariant.STANDARD,
                            active = encryptionType == enc,
                            onClick = { encryptionType = enc },
                        )
                    }
                }
            }
        }

        if (validationError != null && (usePassword || selectedAction == ArchiveDropAction.CREATE_NEW_ARCHIVE)) {
            BasicText(
                text = validationError,
                style = typography.caption.copy(color = colors.dangerFg),
                modifier = Modifier.testTag("arc_drop_validation_error"),
            )
        }
    }
}

@Composable
private fun FluentRadioOptionRow(
    label: String,
    hint: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FluentTokens.CornerSmall))
            .background(if (selected && enabled) colors.accentSubtle else colors.layerContent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp)
            .alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val ringColor = if (selected && enabled) colors.accent else colors.strokeControl
        Canvas(modifier = Modifier.size(16.dp)) {
            val radius = size.minDimension / 2f - 1.5.dp.toPx()
            drawCircle(
                color = ringColor,
                radius = radius,
                style = Stroke(width = 1.6.dp.toPx()),
            )
            if (selected) {
                drawCircle(
                    color = colors.accent,
                    radius = radius * 0.52f,
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            BasicText(
                text = label,
                style = (if (selected) typography.bodyStrong else typography.body).copy(color = colors.textPrimary),
            )
            BasicText(
                text = hint,
                style = typography.micro.copy(color = colors.textSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
