package io.github.eltancex.ftsfilemanager.ui.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.eltancex.ftsfilemanager.remote.FtpsMode
import io.github.eltancex.ftsfilemanager.remote.RemoteAuthMode
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.remote.RemoteProfile
import io.github.eltancex.ftsfilemanager.remote.RemoteProtocol
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTextBox
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FluentRemoteProfileDialog(
    existingProfile: RemoteProfile?,
    remoteManager: RemoteConnectionManager?,
    onSaveAndConnect: (RemoteProfile) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val scope = rememberCoroutineScope()

    var protocol by remember(existingProfile) {
        mutableStateOf(existingProfile?.protocol ?: RemoteProtocol.SMB)
    }
    var name by remember(existingProfile) { mutableStateOf(existingProfile?.name.orEmpty()) }
    var host by remember(existingProfile) { mutableStateOf(existingProfile?.host.orEmpty()) }
    var portText by remember(existingProfile) {
        mutableStateOf((existingProfile?.port ?: protocol.defaultPort).toString())
    }
    var shareName by remember(existingProfile) { mutableStateOf(existingProfile?.shareName.orEmpty()) }
    var initialPath by remember(existingProfile) {
        mutableStateOf(
            existingProfile?.initialPath ?: if (protocol == RemoteProtocol.SMB) "" else "/",
        )
    }
    var authMode by remember(existingProfile) {
        mutableStateOf(
            existingProfile?.authMode ?: if (protocol == RemoteProtocol.SMB) {
                RemoteAuthMode.GUEST_OR_ANONYMOUS
            } else {
                RemoteAuthMode.PASSWORD
            },
        )
    }
    var username by remember(existingProfile) { mutableStateOf(existingProfile?.username.orEmpty()) }
    var domain by remember(existingProfile) { mutableStateOf(existingProfile?.domain.orEmpty()) }
    var password by remember(existingProfile) { mutableStateOf(existingProfile?.password.orEmpty()) }
    var showPassword by remember { mutableStateOf(false) }
    var privateKeyPem by remember(existingProfile) { mutableStateOf(existingProfile?.privateKeyPem.orEmpty()) }
    var privateKeyPassphrase by remember(existingProfile) {
        mutableStateOf(existingProfile?.privateKeyPassphrase.orEmpty())
    }
    var trustedFingerprint by remember(existingProfile) {
        mutableStateOf(existingProfile?.trustedHostKeyFingerprint.orEmpty())
    }
    var ftpsMode by remember(existingProfile) {
        mutableStateOf(existingProfile?.ftpsMode ?: FtpsMode.EXPLICIT_TLS)
    }
    var ftpPassiveMode by remember(existingProfile) {
        mutableStateOf(existingProfile?.ftpPassiveMode ?: true)
    }

    var isTesting by remember { mutableStateOf(false) }
    var testSuccessMsg by remember { mutableStateOf<String?>(null) }
    var testErrorMsg by remember { mutableStateOf<String?>(null) }

    fun currentProtocolDefaultPort(proto: RemoteProtocol, tlsMode: FtpsMode): Int =
        if (proto == RemoteProtocol.FTPS) tlsMode.defaultPort else proto.defaultPort

    fun switchProtocol(next: RemoteProtocol) {
        if (protocol == next) return
        val prevProtocol = protocol
        val prevDefaultPort = currentProtocolDefaultPort(prevProtocol, ftpsMode).toString()
        protocol = next
        if (portText == prevDefaultPort || portText.isBlank()) {
            portText = currentProtocolDefaultPort(next, ftpsMode).toString()
        }
        authMode = when (next) {
            RemoteProtocol.SMB -> if (authMode == RemoteAuthMode.SSH_PRIVATE_KEY) RemoteAuthMode.GUEST_OR_ANONYMOUS else authMode
            RemoteProtocol.SFTP -> if (authMode == RemoteAuthMode.GUEST_OR_ANONYMOUS) RemoteAuthMode.PASSWORD else authMode
            RemoteProtocol.FTP, RemoteProtocol.FTPS -> if (authMode == RemoteAuthMode.SSH_PRIVATE_KEY || prevProtocol == RemoteProtocol.SMB) {
                RemoteAuthMode.PASSWORD
            } else {
                authMode
            }
        }
        if (next != RemoteProtocol.SMB && initialPath.isBlank()) {
            initialPath = "/"
        }
        testSuccessMsg = null
        testErrorMsg = null
    }

    fun switchFtpsMode(nextMode: FtpsMode) {
        if (ftpsMode == nextMode) return
        val prevDefaultPort = ftpsMode.defaultPort.toString()
        ftpsMode = nextMode
        if (portText == prevDefaultPort || portText.isBlank()) {
            portText = nextMode.defaultPort.toString()
        }
        testSuccessMsg = null
        testErrorMsg = null
    }

    val parsedPort = portText.trim().toIntOrNull()?.takeIf { it in 1..65535 }
    val requiresUsername = when (protocol) {
        RemoteProtocol.SFTP -> true
        RemoteProtocol.FTP, RemoteProtocol.FTPS -> authMode != RemoteAuthMode.GUEST_OR_ANONYMOUS
        RemoteProtocol.SMB -> authMode == RemoteAuthMode.PASSWORD
    }
    val canSubmit = host.trim().isNotEmpty() &&
        parsedPort != null &&
        (protocol != RemoteProtocol.SMB || shareName.trim().isNotEmpty()) &&
        (!requiresUsername || username.trim().isNotEmpty()) &&
        (authMode != RemoteAuthMode.SSH_PRIVATE_KEY || privateKeyPem.trim().isNotEmpty())

    fun buildDraftProfile(): RemoteProfile = RemoteProfile(
        id = existingProfile?.id ?: RemoteProfile(name = "", protocol = protocol, host = "").id,
        name = name.trim(),
        protocol = protocol,
        host = host.trim(),
        port = parsedPort ?: currentProtocolDefaultPort(protocol, ftpsMode),
        shareName = if (protocol == RemoteProtocol.SMB) shareName.trim() else "",
        initialPath = initialPath.trim().ifEmpty { if (protocol == RemoteProtocol.SMB) "" else "/" },
        authMode = authMode,
        username = if (authMode == RemoteAuthMode.GUEST_OR_ANONYMOUS) "" else username.trim(),
        domain = if (protocol == RemoteProtocol.SMB && authMode == RemoteAuthMode.PASSWORD) domain.trim() else "",
        password = if (authMode == RemoteAuthMode.PASSWORD) password else "",
        privateKeyPem = if (protocol == RemoteProtocol.SFTP && authMode == RemoteAuthMode.SSH_PRIVATE_KEY) privateKeyPem else "",
        privateKeyPassphrase = if (protocol == RemoteProtocol.SFTP && authMode == RemoteAuthMode.SSH_PRIVATE_KEY) privateKeyPassphrase else "",
        trustedHostKeyFingerprint = if (protocol == RemoteProtocol.SFTP || protocol == RemoteProtocol.FTPS) trustedFingerprint else "",
        ftpsMode = ftpsMode,
        ftpPassiveMode = ftpPassiveMode,
    )

    val shape = RoundedCornerShape(FluentTokens.CornerDialog)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            val cappedMaxW = 620.dp.coerceAtMost(maxWidth)
            val cappedMinW = 420.dp.coerceAtMost(cappedMaxW)
            val cappedMaxH = maxHeight

            Column(
                modifier = Modifier
                    .testTag("remote_profile_dialog_root")
                    .widthIn(min = cappedMinW, max = cappedMaxW)
                    .heightIn(max = cappedMaxH)
                    .shadow(20.dp, shape)
                    .clip(shape)
                    .background(colors.layerElevated)
                    .border(FluentTokens.StrokeWidth, colors.strokeControl, shape),
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FluentGlyph(FluentIcon.Network, colors.remoteBadgeFg, size = 20.dp)
                    BasicText(
                        text = if (existingProfile == null) "添加网络驱动器 (SMB / SFTP / FTP)" else "编辑网络驱动器",
                        style = typography.title.copy(color = colors.textPrimary),
                    )
                }

                FluentHorizontalDivider()

                // Scrollable form body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Protocol selection
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        BasicText(
                            text = "协议类型",
                            style = typography.captionStrong.copy(color = colors.textSecondary),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            RemoteProtocol.entries.forEach { proto ->
                                FluentButton(
                                    label = proto.label,
                                    variant = FluentButtonVariant.STANDARD,
                                    active = protocol == proto,
                                    onClick = { switchProtocol(proto) },
                                    modifier = Modifier.testTag("remote_proto_${proto.key}"),
                                )
                            }
                        }
                    }

                    // Name + Host + Port
                    FormField(label = "显示名称（可选）") {
                        FluentTextBox(
                            value = name,
                            onValueChange = { name = it },
                            placeholder = when (protocol) {
                                RemoteProtocol.SMB -> "例如：本机 Shared 共享"
                                RemoteProtocol.SFTP -> "例如：开发机 SFTP"
                                RemoteProtocol.FTP -> "例如：局域网 FTP"
                                RemoteProtocol.FTPS -> "例如：加密 FTPS (SFTPGo)"
                            },
                            modifier = Modifier.fillMaxWidth(),
                            inputModifier = Modifier.testTag("remote_input_name"),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FormField(label = "主机地址 / IP", modifier = Modifier.weight(1f)) {
                            FluentTextBox(
                                value = host,
                                onValueChange = { host = it; testSuccessMsg = null; testErrorMsg = null },
                                placeholder = "例如：192.168.66.110",
                                monospace = true,
                                modifier = Modifier.fillMaxWidth(),
                                inputModifier = Modifier.testTag("remote_input_host"),
                            )
                        }
                        FormField(label = "端口", modifier = Modifier.width(104.dp)) {
                            FluentTextBox(
                                value = portText,
                                onValueChange = { s -> portText = s.filter { it.isDigit() }.take(5) },
                                placeholder = protocol.defaultPort.toString(),
                                monospace = true,
                                modifier = Modifier.fillMaxWidth(),
                                inputModifier = Modifier.testTag("remote_input_port"),
                            )
                        }
                    }

                    if (protocol == RemoteProtocol.SMB) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FormField(label = "共享名称 (Share)", modifier = Modifier.weight(1f)) {
                                FluentTextBox(
                                    value = shareName,
                                    onValueChange = { shareName = it; testSuccessMsg = null; testErrorMsg = null },
                                    placeholder = "例如：Shared",
                                    monospace = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    inputModifier = Modifier.testTag("remote_input_share"),
                                )
                            }
                            FormField(label = "初始子目录（可选）", modifier = Modifier.weight(1f)) {
                                FluentTextBox(
                                    value = initialPath,
                                    onValueChange = { initialPath = it },
                                    placeholder = "留空则从共享根目录进入",
                                    monospace = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    } else {
                        FormField(label = "初始远程目录") {
                            FluentTextBox(
                                value = initialPath,
                                onValueChange = { initialPath = it },
                                placeholder = "/ 或 /home/user",
                                monospace = true,
                                modifier = Modifier.fillMaxWidth(),
                                inputModifier = Modifier.testTag("remote_input_initial_path"),
                            )
                        }
                    }

                    if (protocol == RemoteProtocol.FTPS) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            BasicText(
                                text = "FTPS 加密模式",
                                style = typography.captionStrong.copy(color = colors.textSecondary),
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FtpsMode.entries.forEach { mode ->
                                    FluentButton(
                                        label = mode.label,
                                        variant = FluentButtonVariant.STANDARD,
                                        active = ftpsMode == mode,
                                        onClick = { switchFtpsMode(mode) },
                                        modifier = Modifier.testTag("remote_ftps_mode_${mode.key}"),
                                    )
                                }
                            }
                        }
                    }

                    if (protocol.isFtpFamily) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            BasicText(
                                text = "数据传输模式",
                                style = typography.captionStrong.copy(color = colors.textSecondary),
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FluentButton(
                                    label = "被动模式 PASV（推荐）",
                                    variant = FluentButtonVariant.STANDARD,
                                    active = ftpPassiveMode,
                                    onClick = { ftpPassiveMode = true; testSuccessMsg = null; testErrorMsg = null },
                                    modifier = Modifier.testTag("remote_ftp_passive"),
                                )
                                FluentButton(
                                    label = "主动模式 PORT",
                                    variant = FluentButtonVariant.STANDARD,
                                    active = !ftpPassiveMode,
                                    onClick = { ftpPassiveMode = false; testSuccessMsg = null; testErrorMsg = null },
                                    modifier = Modifier.testTag("remote_ftp_active"),
                                )
                            }
                            if (protocol == RemoteProtocol.FTP) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                                        .background(colors.shizukuBadgeBg)
                                        .border(
                                            FluentTokens.StrokeWidth,
                                            colors.shizukuBadgeFg.copy(alpha = 0.35f),
                                            RoundedCornerShape(FluentTokens.CornerMedium),
                                        )
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FluentGlyph(FluentIcon.Info, colors.shizukuBadgeFg, size = 14.dp)
                                    BasicText(
                                        text = "FTP 使用明文传输账号与文件内容，仅建议在可信局域网内使用；公网环境推荐切换为 FTPS 或 SFTP。",
                                        style = typography.caption.copy(color = colors.shizukuBadgeFg),
                                    )
                                }
                            }
                        }
                    }

                    FluentHorizontalDivider()

                    // Auth mode
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        BasicText(
                            text = "身份验证方式（凭据经 AndroidKeyStore AES-256-GCM 加密存储）",
                            style = typography.captionStrong.copy(color = colors.textSecondary),
                        )
                        val authOptions = when (protocol) {
                            RemoteProtocol.SMB -> listOf(RemoteAuthMode.GUEST_OR_ANONYMOUS, RemoteAuthMode.PASSWORD)
                            RemoteProtocol.SFTP -> listOf(RemoteAuthMode.PASSWORD, RemoteAuthMode.SSH_PRIVATE_KEY)
                            RemoteProtocol.FTP, RemoteProtocol.FTPS -> listOf(RemoteAuthMode.PASSWORD, RemoteAuthMode.GUEST_OR_ANONYMOUS)
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            authOptions.forEach { mode ->
                                FluentButton(
                                    label = mode.label,
                                    variant = FluentButtonVariant.STANDARD,
                                    active = authMode == mode,
                                    onClick = { authMode = mode; testSuccessMsg = null; testErrorMsg = null },
                                    modifier = Modifier.testTag("remote_auth_${mode.key}"),
                                )
                            }
                        }
                    }

                    if (authMode != RemoteAuthMode.GUEST_OR_ANONYMOUS) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FormField(label = "用户名", modifier = Modifier.weight(1f)) {
                                FluentTextBox(
                                    value = username,
                                    onValueChange = { username = it },
                                    placeholder = when (protocol) {
                                        RemoteProtocol.SMB -> "Windows / NAS 用户名"
                                        RemoteProtocol.SFTP -> "SSH 用户名"
                                        RemoteProtocol.FTP, RemoteProtocol.FTPS -> "FTP 用户名"
                                    },
                                    monospace = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    inputModifier = Modifier.testTag("remote_input_username"),
                                )
                            }
                            if (protocol == RemoteProtocol.SMB) {
                                FormField(label = "域 / 工作组（可选）", modifier = Modifier.weight(0.8f)) {
                                    FluentTextBox(
                                        value = domain,
                                        onValueChange = { domain = it },
                                        placeholder = "留空自动协商",
                                        monospace = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }

                    if (authMode == RemoteAuthMode.PASSWORD) {
                        FormField(label = "密码") {
                            PasswordInputBox(
                                value = password,
                                onValueChange = { password = it },
                                placeholder = "输入登录密码",
                                visible = showPassword,
                                onToggleVisible = { showPassword = !showPassword },
                                inputTag = "remote_input_password",
                            )
                        }
                    }

                    if (protocol == RemoteProtocol.SFTP && authMode == RemoteAuthMode.SSH_PRIVATE_KEY) {
                        FormField(label = "SSH 私钥 (OpenSSH / PEM)") {
                            FluentTextBox(
                                value = privateKeyPem,
                                onValueChange = { privateKeyPem = it },
                                placeholder = "粘贴 -----BEGIN OPENSSH PRIVATE KEY----- ...",
                                singleLine = false,
                                monospace = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 84.dp, max = 140.dp),
                                inputModifier = Modifier.testTag("remote_input_private_key"),
                            )
                        }
                        FormField(label = "私钥口令（若无加密可留空）") {
                            PasswordInputBox(
                                value = privateKeyPassphrase,
                                onValueChange = { privateKeyPassphrase = it },
                                placeholder = "Passphrase（可选）",
                                visible = showPassword,
                                onToggleVisible = { showPassword = !showPassword },
                                inputTag = "remote_input_passphrase",
                            )
                        }
                    }

                    if ((protocol == RemoteProtocol.SFTP || protocol == RemoteProtocol.FTPS) && trustedFingerprint.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                                .background(colors.layerCard)
                                .border(FluentTokens.StrokeWidth, colors.strokeDefault, RoundedCornerShape(FluentTokens.CornerMedium))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                BasicText(
                                    text = if (protocol == RemoteProtocol.FTPS) {
                                        "已信任的 FTPS 证书指纹 (TOFU)"
                                    } else {
                                        "已信任的 SSH 主机密钥指纹 (TOFU)"
                                    },
                                    style = typography.captionStrong.copy(color = colors.textPrimary),
                                )
                                BasicText(
                                    text = trustedFingerprint,
                                    style = typography.monoCaption.copy(color = colors.textSecondary),
                                )
                            }
                            FluentButton(
                                label = "重置指纹",
                                variant = FluentButtonVariant.STANDARD,
                                onClick = { trustedFingerprint = "" },
                            )
                        }
                    }

                    // Test connection status banner
                    if (testSuccessMsg != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                                .background(colors.remoteBadgeBg)
                                .border(FluentTokens.StrokeWidth, colors.remoteBadgeFg.copy(alpha = 0.4f), RoundedCornerShape(FluentTokens.CornerMedium))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FluentGlyph(FluentIcon.Check, colors.remoteBadgeFg, size = 15.dp)
                            BasicText(
                                text = testSuccessMsg.orEmpty(),
                                style = typography.caption.copy(color = colors.remoteBadgeFg),
                                modifier = Modifier.testTag("remote_test_result_ok"),
                            )
                        }
                    }
                    if (testErrorMsg != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                                .background(colors.dangerBg)
                                .border(FluentTokens.StrokeWidth, colors.dangerFg.copy(alpha = 0.4f), RoundedCornerShape(FluentTokens.CornerMedium))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FluentGlyph(FluentIcon.Info, colors.dangerFg, size = 15.dp)
                            BasicText(
                                text = testErrorMsg.orEmpty(),
                                style = typography.caption.copy(color = colors.dangerFg),
                                modifier = Modifier.testTag("remote_test_result_err"),
                            )
                        }
                    }
                }

                FluentHorizontalDivider()

                // Footer actions
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerChrome)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (remoteManager != null) {
                        FluentButton(
                            label = if (isTesting) "正在测试…" else "测试连接",
                            leadingIcon = FluentIcon.Refresh,
                            variant = FluentButtonVariant.STANDARD,
                            enabled = canSubmit && !isTesting,
                            onClick = {
                                val draft = buildDraftProfile()
                                isTesting = true
                                testSuccessMsg = null
                                testErrorMsg = null
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        remoteManager.testConnection(draft)
                                    }
                                    isTesting = false
                                    res.fold(
                                        onSuccess = { msg -> testSuccessMsg = msg },
                                        onFailure = { err -> testErrorMsg = err.message ?: "连接失败" },
                                    )
                                }
                            },
                            modifier = Modifier.testTag("remote_test_btn"),
                        )
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FluentButton(
                            label = "取消",
                            variant = FluentButtonVariant.STANDARD,
                            onClick = onDismiss,
                        )
                        FluentButton(
                            label = if (existingProfile == null) "保存并连接" else "保存更改",
                            variant = FluentButtonVariant.ACCENT,
                            enabled = canSubmit && !isTesting,
                            onClick = { onSaveAndConnect(buildDraftProfile()) },
                            modifier = Modifier.testTag("remote_save_btn"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FormField(
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        BasicText(
            text = label,
            style = typography.captionStrong.copy(color = colors.textSecondary),
        )
        content()
    }
}

@Composable
private fun PasswordInputBox(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    inputTag: String,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerMedium)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 34.dp)
            .clip(shape)
            .background(colors.layerAddress)
            .border(FluentTokens.StrokeWidth, colors.strokeControl, shape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                BasicText(
                    text = placeholder,
                    style = typography.caption.copy(color = colors.textSecondary),
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = typography.monoBody.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accent),
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(inputTag),
            )
        }
        FluentIconButton(
            icon = if (visible) FluentIcon.EyeOff else FluentIcon.Eye,
            contentDescription = if (visible) "隐藏密码" else "显示密码",
            onClick = onToggleVisible,
            iconSize = 14.dp,
            buttonSize = 24.dp,
        )
    }
}
