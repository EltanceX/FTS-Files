package io.github.eltancex.ftsfilemanager.ui.terminal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedConnectionsState
import io.github.eltancex.ftsfilemanager.remote.RemoteProfile
import io.github.eltancex.ftsfilemanager.remote.RemoteProtocol
import io.github.eltancex.ftsfilemanager.terminal.TerminalBackendKind
import io.github.eltancex.ftsfilemanager.terminal.TerminalManagerUiState
import io.github.eltancex.ftsfilemanager.terminal.TerminalSessionManager
import io.github.eltancex.ftsfilemanager.terminal.TerminalSessionPhase
import io.github.eltancex.ftsfilemanager.terminal.TerminalSessionSpec
import io.github.eltancex.ftsfilemanager.terminal.TerminalSpecialKey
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

/**
 * In-window edge-to-edge modal terminal overlay.
 * Avoids Dialog Window resize races / rebound by sharing the Activity's single WindowInsets pipeline.
 */
@Composable
fun FluentTerminalDialog(
    manager: TerminalSessionManager,
    currentLocalWorkingDir: String,
    privilegedState: PrivilegedConnectionsState,
    remoteProfiles: List<RemoteProfile>,
    connectedRemoteIds: Set<String>,
    onCopyToClipboard: (String) -> Unit,
    onReadClipboardText: () -> String?,
    onMinimize: () -> Unit,
) {
    val state by manager.state.collectAsState()
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val active = state.activeSession ?: return
    val emulator = manager.getEmulator(active.id) ?: return

    var newSessionMenuOpen by remember { mutableStateOf(false) }
    var hasSelection by remember { mutableStateOf(false) }
    var terminalViewRef by remember { mutableStateOf<FluentTerminalView?>(null) }

    val sftpProfiles = remember(remoteProfiles) {
        remoteProfiles.filter { it.protocol == RemoteProtocol.SFTP }
    }

    // System back dismisses IME first natively; subsequent back minimizes terminal cleanly.
    BackHandler(enabled = true) {
        terminalViewRef?.hideSoftKeyboard()
        onMinimize()
    }

    // Request focus and show IME cleanly once when overlay opens (zero double-trigger jitter).
    LaunchedEffect(terminalViewRef != null) {
        val view = terminalViewRef ?: return@LaunchedEffect
        view.showSoftKeyboard(explicitTap = false)
    }

    // Hide IME when minimizing or closing the terminal overlay.
    DisposableEffect(Unit) {
        onDispose {
            terminalViewRef?.hideSoftKeyboard()
        }
    }

    // Fullscreen edge-to-edge scrim blocking background touches inside the single Activity Window
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        // Single monotonic WindowInsets.safeDrawing (= systemBars ∪ displayCutout ∪ ime):
        // Top edge stays 100% locked while bottom edge glides smoothly attached to the IME.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            val dialogShape = RoundedCornerShape(FluentTokens.CornerDialog)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 1120.dp)
                    .fillMaxHeight()
                    .heightIn(max = 820.dp)
                    .testTag("terminal_dialog")
                    .clip(dialogShape)
                    .background(colors.layerElevated)
                    .border(FluentTokens.StrokeWidth, colors.strokeControl, dialogShape),
            ) {
                // 1. Multi-tab Header Bar (cached in its own RenderNode so IME animation never re-records it)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer()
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
                        onClick = {
                            terminalViewRef?.hideSoftKeyboard()
                            onMinimize()
                        },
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

                // 2. Session Toolbar (cached in its own RenderNode)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer()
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
                            onClick = {
                                manager.adjustFontSize(TerminalManagerUiState.DEFAULT_FONT_SIZE_SP - state.fontSizeSp)
                            },
                        )
                        TerminalActionPill(
                            label = "A+",
                            onClick = { manager.adjustFontSize(1.5f) },
                            modifier = Modifier.testTag("term_font_inc"),
                        )

                        FluentVerticalDivider(height = 16.dp)

                        TerminalActionPill(
                            label = if (hasSelection) "复制选区" else "复制",
                            accent = hasSelection,
                            onClick = {
                                val view = terminalViewRef
                                val copied = if (view != null && view.hasActiveSelection()) {
                                    view.copyAndClearSelection()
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
                                    terminalViewRef?.scrollToBottom()
                                    manager.pasteText(active.id, clip)
                                }
                            },
                            modifier = Modifier.testTag("term_paste_btn"),
                        )
                        TerminalActionPill(
                            label = "清屏",
                            onClick = {
                                terminalViewRef?.scrollToBottom()
                                manager.clearScreen(active.id)
                            },
                            modifier = Modifier.testTag("term_clear_btn"),
                        )
                        TerminalImeToggleButton(
                            onToggle = { currentlyVisible ->
                                val view = terminalViewRef ?: return@TerminalImeToggleButton
                                if (currentlyVisible) {
                                    view.hideSoftKeyboard()
                                } else {
                                    view.showSoftKeyboard(explicitTap = true)
                                }
                            },
                        )
                    }
                }

                FluentHorizontalDivider()

                // 3. Hardware-Accelerated Single-Canvas 120 FPS Terminal Viewport
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(TerminalSessionManager.TERMINAL_BG)
                        .testTag("term_viewport"),
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            FluentTerminalView(ctx).also { view ->
                                terminalViewRef = view
                            }
                        },
                        update = { view ->
                            terminalViewRef = view
                            view.setFontSizeSp(state.fontSizeSp)
                            view.bindSession(
                                emulator = emulator,
                                onBytesInput = { bytes -> manager.sendInputBytes(active.id, bytes) },
                                stickyModifiersProvider = manager::currentStickyModifierBits,
                                onClearStickyModifiers = manager::clearStickyModifiers,
                                onSelectionStateChanged = { selected -> hasSelection = selected },
                            )
                        },
                    )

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

                // 4. Tablet & Touch Extra-Key Bar (cached in its own RenderNode so sliding up/down with IME is pure GPU translate!)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer()
                        .background(colors.layerChrome)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .testTag("term_extra_keys"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    fun sendKey(key: TerminalSpecialKey) {
                        terminalViewRef?.scrollToBottom()
                        manager.dispatchKey(active.id, key)
                    }

                    TerminalKeyCap(
                        label = "ESC",
                        onClick = { sendKey(TerminalSpecialKey.ESCAPE) },
                        modifier = Modifier.testTag("term_key_esc"),
                    )
                    TerminalKeyCap(
                        label = "TAB",
                        onClick = { sendKey(TerminalSpecialKey.TAB) },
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
                        onClick = {
                            terminalViewRef?.scrollToBottom()
                            manager.dispatchCtrlChar(active.id, 'c')
                        },
                        modifier = Modifier.testTag("term_key_ctrl_c"),
                    )
                    TerminalKeyCap(
                        label = "^D",
                        onClick = {
                            terminalViewRef?.scrollToBottom()
                            manager.dispatchCtrlChar(active.id, 'd')
                        },
                    )
                    TerminalKeyCap(
                        label = "^L",
                        onClick = {
                            terminalViewRef?.scrollToBottom()
                            manager.clearScreen(active.id)
                        },
                    )

                    FluentVerticalDivider(height = 18.dp)

                    TerminalKeyCap(label = "↑", onClick = { sendKey(TerminalSpecialKey.UP) })
                    TerminalKeyCap(label = "↓", onClick = { sendKey(TerminalSpecialKey.DOWN) })
                    TerminalKeyCap(label = "←", onClick = { sendKey(TerminalSpecialKey.LEFT) })
                    TerminalKeyCap(label = "→", onClick = { sendKey(TerminalSpecialKey.RIGHT) })
                    TerminalKeyCap(label = "HOME", onClick = { sendKey(TerminalSpecialKey.HOME) })
                    TerminalKeyCap(label = "END", onClick = { sendKey(TerminalSpecialKey.END) })

                    FluentVerticalDivider(height = 18.dp)

                    for (sym in listOf("|", "/", "~", "-", "_", "./")) {
                        TerminalKeyCap(
                            label = sym,
                            onClick = {
                                terminalViewRef?.scrollToBottom()
                                manager.sendRawText(active.id, sym)
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TerminalImeToggleButton(
    onToggle: (currentlyVisible: Boolean) -> Unit,
) {
    val isImeVisible = WindowInsets.isImeVisible
    FluentIconButton(
        icon = FluentIcon.Keyboard,
        contentDescription = "切换软键盘",
        active = isImeVisible,
        onClick = { onToggle(isImeVisible) },
        iconSize = 14.dp,
        buttonSize = 26.dp,
        modifier = Modifier.testTag("term_ime_toggle"),
    )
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
    accent: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerSmall)
    val bg = if (accent) colors.accent else colors.layerCard
    val fg = if (accent) colors.onAccent else colors.textPrimary
    val stroke = if (accent) colors.accent else colors.strokeControl
    Box(
        modifier = modifier
            .height(26.dp)
            .clip(shape)
            .background(bg)
            .border(FluentTokens.StrokeWidth, stroke, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            style = typography.micro.copy(color = fg),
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
