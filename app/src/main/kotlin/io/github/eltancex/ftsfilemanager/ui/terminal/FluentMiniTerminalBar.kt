package io.github.eltancex.ftsfilemanager.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.terminal.TerminalBackendKind
import io.github.eltancex.ftsfilemanager.terminal.TerminalManagerUiState
import io.github.eltancex.ftsfilemanager.terminal.TerminalSessionPhase
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens

/**
 * Compact collapsible bottom terminal bar docked above [FluentStatusBar].
 * Keeps local PTY / Root / Shizuku / SSH shell sessions alive while browsing directories.
 */
@Composable
fun FluentMiniTerminalBar(
    state: TerminalManagerUiState,
    onExpand: () -> Unit,
    onCloseAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val active = state.activeSession ?: return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp)
            .testTag("terminal_mini_bar")
            .background(colors.layerChrome)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                .clickable(onClick = onExpand)
                .padding(vertical = 4.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val iconShape = RoundedCornerShape(FluentTokens.CornerSmall)
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(iconShape)
                    .background(Color(0xFF0C0F14))
                    .border(FluentTokens.StrokeWidth, colors.strokeControl, iconShape),
                contentAlignment = Alignment.Center,
            ) {
                FluentGlyph(icon = FluentIcon.Terminal, tint = Color(0xFF4ADE80), size = 14.dp)
            }

            val (badgeBg, badgeFg) = when (active.spec.backendKind) {
                TerminalBackendKind.PRIVILEGED_ROOT -> colors.rootBadgeBg to colors.rootBadgeFg
                TerminalBackendKind.PRIVILEGED_SHIZUKU -> colors.shizukuBadgeBg to colors.shizukuBadgeFg
                TerminalBackendKind.REMOTE_SSH -> colors.remoteBadgeBg to colors.remoteBadgeFg
                TerminalBackendKind.LOCAL_ORDINARY -> colors.subtleHover to colors.textPrimary
            }
            FluentBadge(text = active.spec.backendKind.badge, background = badgeBg, foreground = badgeFg)

            val dotColor = when (active.phase) {
                TerminalSessionPhase.RUNNING -> Color(0xFF22C55E)
                TerminalSessionPhase.CONNECTING -> Color(0xFFF59E0B)
                TerminalSessionPhase.EXITED -> colors.textDisabled
                TerminalSessionPhase.ERROR -> colors.dangerFg
            }
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                BasicText(
                    text = active.title,
                    style = typography.captionStrong.copy(color = colors.textPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("terminal_mini_title"),
                )
                val sub = buildString {
                    append(active.spec.workingDirectory)
                    append(" · ")
                    append(active.phase.label)
                    if (state.sessions.size > 1) {
                        append(" · 共 ${state.sessions.size} 个会话 (${state.runningCount} 运行中)")
                    }
                }
                BasicText(
                    text = sub,
                    style = typography.micro.copy(color = colors.textSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        FluentIconButton(
            icon = FluentIcon.ChevronUp,
            contentDescription = "展开内置终端",
            onClick = onExpand,
            modifier = Modifier.testTag("terminal_mini_expand_btn"),
        )
        FluentIconButton(
            icon = FluentIcon.Dismiss,
            contentDescription = "关闭全部终端会话",
            onClick = onCloseAll,
            modifier = Modifier.testTag("terminal_mini_close_btn"),
        )
    }
}
