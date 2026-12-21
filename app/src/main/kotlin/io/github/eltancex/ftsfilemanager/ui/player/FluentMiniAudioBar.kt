package io.github.eltancex.ftsfilemanager.ui.player

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.player.AudioPlaybackSpeed
import io.github.eltancex.ftsfilemanager.player.AudioPlayerUiState
import io.github.eltancex.ftsfilemanager.player.AudioTimeFormat
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens

/**
 * Compact collapsible bottom mini audio bar docked above [FluentStatusBar].
 * Allows uninterrupted playback while browsing directories, switching tabs, or opening split panes.
 */
@Composable
fun FluentMiniAudioBar(
    state: AudioPlayerUiState,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onExpand: () -> Unit,
    onStopAndClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("audio_mini_bar")
            .background(colors.layerChrome),
    ) {
        // Slim live progress rail across the top edge
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .background(colors.strokeDivider),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction = state.progressFraction)
                    .fillMaxHeight()
                    .background(colors.accent),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Clickable track info area -> expands full player dialog
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                    .clickable(onClick = onExpand)
                    .padding(vertical = 4.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val artShape = RoundedCornerShape(FluentTokens.CornerSmall)
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(artShape)
                        .background(colors.audioRose.copy(alpha = if (colors.isDark) 0.22f else 0.13f))
                        .border(FluentTokens.StrokeWidth, colors.audioRose.copy(alpha = 0.35f), artShape),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = state.albumArt
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = "封面",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        FluentGlyph(icon = FluentIcon.MusicNote, tint = colors.audioRose, size = 16.dp)
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    BasicText(
                        text = state.displayTitle,
                        style = typography.captionStrong.copy(color = colors.textPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("audio_mini_title"),
                    )
                    val secondary = when {
                        state.errorMessage != null -> state.errorMessage
                        state.statusNote != null -> state.statusNote
                        state.isLoading -> "正在加载…"
                        state.isCurrentTrackMidi -> {
                            val badge = state.activeMidiEngineBadge ?: "MIDI"
                            val detail = state.metadata?.midiTechSummary ?: state.displaySubtitle
                            if (detail.isNotBlank()) "$badge · $detail" else badge
                        }
                        state.isCurrentTrackVideoAudioOnly && state.displaySubtitle.isNotBlank() ->
                            "视频音轨 · ${state.displaySubtitle}"
                        state.isCurrentTrackVideoAudioOnly -> "视频音轨 · 点击展开播放器"
                        state.displaySubtitle.isNotBlank() -> state.displaySubtitle
                        else -> "点击展开播放器"
                    }
                    BasicText(
                        text = secondary,
                        style = typography.micro.copy(
                            color = if (state.errorMessage != null) colors.dangerFg else colors.textSecondary,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Playback time, speed, relative volume & mixing indicator
            val timeSummary = buildString {
                append(AudioTimeFormat.formatDuration(state.positionMs))
                append(" / ")
                append(AudioTimeFormat.formatDuration(state.durationMs))
                if (kotlin.math.abs(state.playbackSpeed - 1.0f) > 0.01f) {
                    append(" · ")
                    append(AudioPlaybackSpeed.formatLabel(state.playbackSpeed))
                }
                if (state.isMuted || state.relativeVolume <= 0.001f) {
                    append(" · 静音")
                } else if (state.displayedVolumePercent < 100) {
                    append(" · 音量 ${state.displayedVolumePercent}%")
                }
                if (state.allowConcurrentPlayback) {
                    append(" · 混音")
                }
            }
            BasicText(
                text = timeSummary,
                style = typography.monoCaption.copy(color = colors.textSecondary),
                maxLines = 1,
            )

            // Compact transport buttons
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FluentIconButton(
                    icon = FluentIcon.SkipPrevious,
                    contentDescription = "上一首",
                    enabled = state.queue.isNotEmpty(),
                    onClick = onPrevious,
                    modifier = Modifier.testTag("audio_mini_prev_btn"),
                )
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(colors.accent)
                        .clickable(enabled = !state.isLoading, onClick = onTogglePlayPause)
                        .testTag("audio_mini_play_pause_btn"),
                    contentAlignment = Alignment.Center,
                ) {
                    FluentGlyph(
                        icon = if (state.isPlaying) FluentIcon.Pause else FluentIcon.Play,
                        tint = colors.onAccent,
                        size = 14.dp,
                    )
                }
                FluentIconButton(
                    icon = FluentIcon.SkipNext,
                    contentDescription = "下一首",
                    enabled = state.queue.size > 1,
                    onClick = onNext,
                    modifier = Modifier.testTag("audio_mini_next_btn"),
                )
                FluentIconButton(
                    icon = FluentIcon.ChevronUp,
                    contentDescription = "展开音乐播放器",
                    onClick = onExpand,
                    modifier = Modifier.testTag("audio_mini_expand_btn"),
                )
                FluentIconButton(
                    icon = FluentIcon.Dismiss,
                    contentDescription = "停止并关闭播放器",
                    onClick = onStopAndClose,
                    modifier = Modifier.testTag("audio_mini_close_btn"),
                )
            }
        }
    }
}
