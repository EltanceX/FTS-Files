package io.github.eltancex.ftsfilemanager.ui.terminal

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedConnectionsState
import io.github.eltancex.ftsfilemanager.remote.RemoteProfile
import io.github.eltancex.ftsfilemanager.remote.RemoteProtocol
import io.github.eltancex.ftsfilemanager.terminal.TerminalBackendKind
import io.github.eltancex.ftsfilemanager.terminal.TerminalManagerUiState
import io.github.eltancex.ftsfilemanager.terminal.TerminalSessionManager
import io.github.eltancex.ftsfilemanager.terminal.TerminalSessionPhase
import io.github.eltancex.ftsfilemanager.terminal.TerminalSessionSpec
import io.github.eltancex.ftsfilemanager.terminal.TerminalTabSummary
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentMenuEntry
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentMenuFlyout
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentVerticalDivider
import org.connectbot.terminal.SelectionController
import org.connectbot.terminal.Terminal
import org.connectbot.terminal.VTermKey

@Composable
fun FluentTerminalDialog(
    state: TerminalManagerUiState,
    manager: TerminalSessionManager,
    currentLocalWorkingDir: String,
    privilegedState: PrivilegedConnectionsState,
    remoteProfiles: List<RemoteProfile>,
    connectedRemoteIds: Set<String>,
    onCopyToClipboard: (String) -> Unit,
    onReadClipboardText: () -> String?,
    onMinimize: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val active = state.activeSession ?: return
    val emulator = manager.getEmulator(active.id) ?: return

    var newSessionMenuOpen by remember { mutableStateOf(false) }
    var selectionController by remember(active.id) { mutableStateOf<SelectionController?>(null) }
    val focusRequester = remember(active.id) { FocusRequester() }

    LaunchedEffect(active.id) {
        runCatching { focusRequester.requestFocus() }
    }

    val sftpProfiles = remember(remoteProfiles) {
        remoteProfiles.filter { it.protocol == RemoteProtocol.SFTP }
    }

    Dialog(
        onDismissRequest = onMinimize,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        val dialogShape = RoundedCornerShape(FluentTokens.CornerDialog)
        Column(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.90f)
                .widthIn(max = 1080.dp)
                .heightIn(max = 780.dp)
                .imePadding()
                .testTag("terminal_dialog")
                .clip(dialogShape)
                .background(colors.layerElevated)
                .border(FluentTokens.StrokeWidth, colors.strokeControl, dialogShape),
        ) {
            // 1. Multi-tab Header Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.layerChrome)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    state.sessions.forEach { tab ->
                        TerminalSessionTabChip(
                            tab = tab,
                            selected = tab.id == active.id,
                            onSelect = { manager.selectSession(tab.id) },
                            onClose = { manager.closeSession(tab.id) },
                        )
                    }

                    // + New Session menu (Ordinary / Root / Shizuku / SFTP SSH)
                    Box {
                        FluentIconButton(
                            icon = FluentIcon.Add,
                            contentDescription = "新建终端会话",
                            enabled = state.sessions.size < TerminalSessionManager.MAX_SESSIONS,
                            onClick = { newSessionMenuOpen = true },
                            modifier = Modifier.testTag("term_new_tab_btn"),
                        )
                        FluentMenuFlyout(
                            expanded = newSessionMenuOpen,
                            onDismissRequest = { newSessionMenuOpen = false },
                            minWidth = 248.dp,
                            entries = buildList {
                                add(
                                    FluentMenuEntry(
                                        id = "term_spawn_local",
                                        label = "本地 Shell (/system/bin/sh)",
                                        icon = FluentIcon.Terminal,
                                        onClick = {
                                            manager.openSession(
                                                TerminalSessionSpec(
                                                    backendKind = TerminalBackendKind.LOCAL_ORDINARY,
                                                    workingDirectory = currentLocalWorkingDir,
                                                ),
                                                forceNewTab = true,
                                            )
                                        },
                                    ),
                                )
                                add(
                                    FluentMenuEntry(
                                        id = "term_spawn_root",
                                        label = if (privilegedState.root.isConnected) {
                                            "Root Shell (uid=0)"
                                        } else {
                                            "Root Shell（需先连接 Root）"
                                        },
                                        icon = FluentIcon.Shield,
                                        enabled = privilegedState.root.isConnected,
                                        onClick = {
                                            manager.openSession(
                                                TerminalSessionSpec(
                                                    backendKind = TerminalBackendKind.PRIVILEGED_ROOT,
                                                    workingDirectory = currentLocalWorkingDir,
                                                ),
                                                forceNewTab = true,
                                            )
                                        },
                                    ),
                                )
                                add(
                                    FluentMenuEntry(
                                        id = "term_spawn_shizuku",
                                        label = if (privilegedState.shizuku.isConnected) {
                                            "Shizuku Shell (UID 2000)"
                                        } else {
                                            "Shizuku Shell（需先连接 Shizuku）"
                                        },
                                        icon = FluentIcon.Shield,
                                        enabled = privilegedState.shizuku.isConnected,
                                        onClick = {
                                            manager.openSession(
                                                TerminalSessionSpec(
                                                    backendKind = TerminalBackendKind.PRIVILEGED_SHIZUKU,
                                                    workingDirectory = currentLocalWorkingDir,
                                                ),
                                                forceNewTab = true,
                                            )
                                        },
                                    ),
                                )
                                if (sftpProfiles.isNotEmpty()) {
                                    add(FluentMenuEntry.divider("term_ssh_div"))
                                    sftpProfiles.forEach { profile ->
                                        val connSuffix = if (profile.id in connectedRemoteIds) "（已连接）" else ""
                                        add(
                                            FluentMenuEntry(
                                                id = "term_spawn_ssh_${profile.id}",
                                                label = "SSH · ${profile.displayName}$connSuffix",
                                                icon = FluentIcon.Network,
                                                onClick = {
                                                    manager.openSession(
                                                        TerminalSessionSpec(
                                                            backendKind = TerminalBackendKind.REMOTE_SSH,
                                                            workingDirectory = profile.initialPath.ifBlank { "/" },
                                                            remoteProfileId = profile.id,
                                                            remoteDisplayName = profile.displayName,
                                                        ),
                                                        forceNewTab = true,
                                                    )
                                                },
                                            ),
                                        )
                                    }
                                }
                            },
                        )
                    }
                }

                // Minimize to bottom pill (keeps shell alive) & Close current tab
                FluentButton(
                    label = "收起",
                    leadingIcon = FluentIcon.ChevronDown,
                    variant = FluentButtonVariant.SUBTLE,
                    onClick = onMinimize,
                    modifier = Modifier.testTag("term_minimize_btn"),
                )
                FluentIconButton(
                    icon = FluentIcon.Dismiss,
                    contentDescription = "关闭当前终端会话",
                    danger = true,
                    onClick = { manager.closeSession(active.id) },
                    modifier = Modifier.testTag("term_close_current_btn"),
                )
            }

            FluentHorizontalDivider()

            // 2. Session Toolbar (Backend badge, CWD, Dimensions, Font +/-, Copy, Paste, Clear, IME)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.layerSubChrome)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val (badgeBg, badgeFg) = when (active.spec.backendKind) {
                    TerminalBackendKind.PRIVILEGED_ROOT -> colors.rootBadgeBg to colors.rootBadgeFg
                    TerminalBackendKind.PRIVILEGED_SHIZUKU -> colors.shizukuBadgeBg to colors.shizukuBadgeFg
                    TerminalBackendKind.REMOTE_SSH -> colors.remoteBadgeBg to colors.remoteBadgeFg
                    TerminalBackendKind.LOCAL_ORDINARY -> colors.subtleHover to colors.textPrimary
                }
                FluentBadge(text = active.spec.backendKind.label, background = badgeBg, foreground = badgeFg)

                BasicText(
                    text = "${active.spec.workingDirectory}  ·  ${active.cols}×${active.rows}",
                    style = typography.monoCaption.copy(color = colors.textSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("term_session_meta"),
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TerminalActionPill(
                        label = "A-",
                        onClick = { manager.adjustFontSize(-1.5f) },
                        modifier = Modifier.testTag("term_font_dec"),
                    )
                    TerminalActionPill(
                        label = "${state.fontSizeSp.toInt()}sp",
                        onClick = { manager.adjustFontSize(TerminalManagerUiState.DEFAULT_FONT_SIZE_SP - state.fontSizeSp) },
                    )
                    TerminalActionPill(
                        label = "A+",
                        onClick = { manager.adjustFontSize(1.5f) },
                        modifier = Modifier.testTag("term_font_inc"),
                    )

                    FluentVerticalDivider(height = 16.dp)

                    TerminalActionPill(
                        label = "复制",
                        onClick = {
                            val sel = selectionController
                            val copied = if (sel != null && sel.isSelectionActive) {
                                sel.copySelection().also { sel.clearSelection() }
                            } else {
                                manager.getTranscriptSnapshot(active.id).trimEnd()
                            }
                            if (copied.isNotEmpty()) {
                                onCopyToClipboard(copied)
                            }
                        },
                        modifier = Modifier.testTag("term_copy_btn"),
                    )
                    TerminalActionPill(
                        label = "粘贴",
                        onClick = {
                            val clip = onReadClipboardText()
                            if (!clip.isNullOrEmpty()) {
                                manager.pasteText(active.id, clip)
                            }
                        },
                        modifier = Modifier.testTag("term_paste_btn"),
                    )
                    TerminalActionPill(
                        label = "清屏",
                        onClick = { manager.clearScreen(active.id) },
                        modifier = Modifier.testTag("term_clear_btn"),
                    )
                    FluentIconButton(
                        icon = FluentIcon.Keyboard,
                        contentDescription = "切换软键盘",
                        active = state.softKeyboardVisible,
                        onClick = {
                            manager.toggleSoftKeyboard()
                            runCatching { focusRequester.requestFocus() }
                        },
                        iconSize = 14.dp,
                        buttonSize = 26.dp,
                        modifier = Modifier.testTag("term_ime_toggle"),
                    )
                }
            }

            FluentHorizontalDivider()

            // 3. Native libvterm Compose Canvas Viewport
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(TerminalSessionManager.TERMINAL_BG)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("term_viewport"),
            ) {
                key(active.id, state.fontSizeSp) {
                    Terminal(
                        terminalEmulator = emulator,
                        modifier = Modifier.fillMaxSize(),
                        typeface = Typeface.MONOSPACE,
                        initialFontSize = state.fontSizeSp.sp,
                        minFontSize = TerminalManagerUiState.MIN_FONT_SIZE_SP.sp,
                        maxFontSize = TerminalManagerUiState.MAX_FONT_SIZE_SP.sp,
                        backgroundColor = TerminalSessionManager.TERMINAL_BG,
                        foregroundColor = TerminalSessionManager.TERMINAL_FG,
                        selectionBackgroundColor = Color(0xFF264F78),
                        selectionForegroundColor = Color(0xFFFFFFFF),
                        keyboardEnabled = true,
                        showSoftKeyboard = state.softKeyboardVisible,
                        focusRequester = focusRequester,
                        onTerminalTap = {
                            runCatching { focusRequester.requestFocus() }
                        },
                        onImeVisibilityChanged = { visible ->
                            manager.setSoftKeyboardVisible(visible)
                        },
                        modifierManager = manager.modifierManager,
                        onSelectionControllerAvailable = { ctrl -> selectionController = ctrl },
                        onPasteRequest = {
                            val clip = onReadClipboardText()
                            if (!clip.isNullOrEmpty()) {
                                manager.pasteText(active.id, clip)
                            }
                        },
                    )
                }

                // Exit / Error floating status strip inside bottom of terminal viewport
                if (active.phase == TerminalSessionPhase.EXITED || active.phase == TerminalSessionPhase.ERROR) {
                    val bannerShape = RoundedCornerShape(FluentTokens.CornerMedium)
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(10.dp)
                            .clip(bannerShape)
                            .background(colors.layerElevated.copy(alpha = 0.95f))
                            .border(FluentTokens.StrokeWidth, colors.strokeControl, bannerShape)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("term_status_banner"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val bannerText = if (active.phase == TerminalSessionPhase.ERROR) {
                            active.errorMessage ?: "终端会话启动失败"
                        } else {
                            "会话已结束（退出码: ${active.exitCode ?: 0}）"
                        }
                        BasicText(
                            text = bannerText,
                            style = typography.caption.copy(
                                color = if (active.phase == TerminalSessionPhase.ERROR) colors.dangerFg else colors.textPrimary,
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        FluentButton(
                            label = "重新启动",
                            leadingIcon = FluentIcon.Refresh,
                            variant = FluentButtonVariant.ACCENT,
                            onClick = { manager.restartSession(active.id) },
                            modifier = Modifier.testTag("term_restart_btn"),
                        )
                    }
                }
            }

            FluentHorizontalDivider()

            // 4. Tablet & Touch Extra-Key Bar (ESC / TAB / CTRL / ALT / Ctrl+C / Arrows / Symbols)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.layerChrome)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("term_extra_keys"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                TerminalKeyCap(
                    label = "ESC",
                    onClick = { manager.dispatchKey(active.id, VTermKey.ESCAPE) },
                    modifier = Modifier.testTag("term_key_esc"),
                )
                TerminalKeyCap(
                    label = "TAB",
                    onClick = { manager.dispatchKey(active.id, VTermKey.TAB) },
                    modifier = Modifier.testTag("term_key_tab"),
                )
                TerminalKeyCap(
                    label = "CTRL",
                    active = state.stickyCtrl,
                    onClick = manager::toggleStickyCtrl,
                    modifier = Modifier.testTag("term_key_ctrl"),
                )
                TerminalKeyCap(
                    label = "ALT",
                    active = state.stickyAlt,
                    onClick = manager::toggleStickyAlt,
                    modifier = Modifier.testTag("term_key_alt"),
                )
                TerminalKeyCap(
                    label = "^C",
                    danger = true,
                    onClick = { manager.dispatchCtrlChar(active.id, 'c') },
                    modifier = Modifier.testTag("term_key_ctrl_c"),
                )
                TerminalKeyCap(
                    label = "^D",
                    onClick = { manager.dispatchCtrlChar(active.id, 'd') },
                )
                TerminalKeyCap(
                    label = "^L",
                    onClick = { manager.clearScreen(active.id) },
                )

                FluentVerticalDivider(height = 18.dp)

                TerminalKeyCap(label = "↑", onClick = { manager.dispatchKey(active.id, VTermKey.UP) })
                TerminalKeyCap(label = "↓", onClick = { manager.dispatchKey(active.id, VTermKey.DOWN) })
                TerminalKeyCap(label = "←", onClick = { manager.dispatchKey(active.id, VTermKey.LEFT) })
                TerminalKeyCap(label = "→", onClick = { manager.dispatchKey(active.id, VTermKey.RIGHT) })
                TerminalKeyCap(label = "HOME", onClick = { manager.dispatchKey(active.id, VTermKey.HOME) })
                TerminalKeyCap(label = "END", onClick = { manager.dispatchKey(active.id, VTermKey.END) })

                FluentVerticalDivider(height = 18.dp)

                for (sym in listOf("|", "/", "~", "-", "_", "./")) {
                    TerminalKeyCap(
                        label = sym,
                        onClick = { manager.sendRawText(active.id, sym) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TerminalSessionTabChip(
    tab: TerminalTabSummary,
    selected: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerMedium)
    val bg = if (selected) colors.layerElevated else Color.Transparent
    val borderColor = if (selected) colors.strokeControl else Color.Transparent

    val dotColor = when (tab.phase) {
        TerminalSessionPhase.RUNNING -> Color(0xFF22C55E)
        TerminalSessionPhase.CONNECTING -> Color(0xFFF59E0B)
        TerminalSessionPhase.EXITED -> colors.textDisabled
        TerminalSessionPhase.ERROR -> colors.dangerFg
    }

    Row(
        modifier = Modifier
            .height(30.dp)
            .clip(shape)
            .background(bg)
            .border(FluentTokens.StrokeWidth, borderColor, shape)
            .clickable(onClick = onSelect)
            .padding(start = 8.dp, end = 4.dp)
            .testTag("term_tab_${tab.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        BasicText(
            text = tab.title,
            style = (if (selected) typography.captionStrong else typography.caption).copy(
                color = if (selected) colors.textPrimary else colors.textSecondary,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (tab.hasUnreadOutput && !selected) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(colors.accent),
            )
        }
        Spacer(modifier = Modifier.size(1.dp))
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(4.dp))
                .clickable(onClick = onClose)
                .testTag("term_tab_close_${tab.id}"),
            contentAlignment = Alignment.Center,
        ) {
            FluentGlyph(icon = FluentIcon.Dismiss, tint = colors.textSecondary, size = 10.dp)
        }
    }
}

@Composable
private fun TerminalActionPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerSmall)
    Box(
        modifier = modifier
            .height(26.dp)
            .clip(shape)
            .background(colors.layerCard)
            .border(FluentTokens.StrokeWidth, colors.strokeControl, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            style = typography.micro.copy(color = colors.textPrimary),
            maxLines = 1,
        )
    }
}

@Composable
private fun TerminalKeyCap(
    label: String,
    active: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerSmall)
    val bg = when {
        active -> colors.accent
        danger -> colors.dangerBg
        else -> colors.layerCard
    }
    val fg = when {
        active -> colors.onAccent
        danger -> colors.dangerFg
        else -> colors.textPrimary
    }
    val stroke = if (active) colors.accent else colors.strokeControl
    Box(
        modifier = modifier
            .height(30.dp)
            .widthIn(min = 34.dp)
            .clip(shape)
            .background(bg)
            .border(FluentTokens.StrokeWidth, stroke, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            style = typography.monoCaption.copy(color = fg),
            maxLines = 1,
        )
    }
}
