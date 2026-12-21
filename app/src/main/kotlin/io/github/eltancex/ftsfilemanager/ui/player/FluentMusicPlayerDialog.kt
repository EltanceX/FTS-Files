package io.github.eltancex.ftsfilemanager.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.player.AudioPlaybackSpeed
import io.github.eltancex.ftsfilemanager.player.AudioPlayerUiState
import io.github.eltancex.ftsfilemanager.player.AudioQueueLogic
import io.github.eltancex.ftsfilemanager.player.AudioRepeatMode
import io.github.eltancex.ftsfilemanager.player.AudioTimeFormat
import io.github.eltancex.ftsfilemanager.player.AudioVolumeAndFocusMath
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentButtonVariant
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentHorizontalDivider
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIconButton
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentSwitch
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentVerticalDivider
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat

@Composable
fun FluentMusicPlayerDialog(
    state: AudioPlayerUiState,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekRelative: (Long) -> Unit,
    onCycleRepeat: () -> Unit,
    onCycleSpeed: () -> Unit,
    onSetRelativeVolume: (Float) -> Unit,
    onCommitRelativeVolume: () -> Unit,
    onToggleMute: () -> Unit,
    onAdjustRelativeVolume: (Float) -> Unit,
    onSetAllowConcurrentPlayback: (Boolean) -> Unit,
    onSelectMidiSoundFont: (String?) -> Unit = {},
    onSelectQueueIndex: (Int) -> Unit,
    onClearStatusNote: () -> Unit,
    onMinimize: () -> Unit,
    onStopAndClose: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val focusRequester = remember { FocusRequester() }
    var showQueue by remember { mutableStateOf(state.queue.size > 1) }
    var showSoundFontPicker by remember { mutableStateOf(false) }
    val queueListState = rememberLazyListState()

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    LaunchedEffect(state.currentIndex, showQueue) {
        if (showQueue && state.currentIndex in state.queue.indices) {
            runCatching {
                queueListState.animateScrollToItem((state.currentIndex - 2).coerceAtLeast(0))
            }
        }
    }

    val dialogShape = RoundedCornerShape(FluentTokens.CornerDialog)
    Dialog(
        onDismissRequest = onMinimize,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = true,
        ),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            val isWide = maxWidth >= 760.dp && showQueue && state.queue.size > 1
            val targetWidth = if (isWide) {
                (maxWidth * 0.88f).coerceAtMost(900.dp)
            } else {
                (maxWidth * 0.92f).coerceAtMost(600.dp)
            }
            val maxDialogHeight = (maxHeight * 0.92f).coerceAtMost(700.dp)

            Column(
                modifier = Modifier
                    .testTag("audio_player_dialog_root")
                    .width(targetWidth)
                    .heightIn(max = maxDialogHeight)
                    .shadow(16.dp, dialogShape)
                    .clip(dialogShape)
                    .background(colors.layerElevated)
                    .border(FluentTokens.StrokeWidth, colors.strokeControl, dialogShape)
                    .focusRequester(focusRequester)
                    .focusable()
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (ev.key) {
                            Key.Spacebar -> {
                                onTogglePlayPause()
                                true
                            }
                            Key.DirectionLeft -> {
                                onSeekRelative(-5_000L)
                                true
                            }
                            Key.DirectionRight -> {
                                onSeekRelative(5_000L)
                                true
                            }
                            Key.DirectionUp -> {
                                onAdjustRelativeVolume(AudioVolumeAndFocusMath.VOLUME_STEP)
                                true
                            }
                            Key.DirectionDown -> {
                                onAdjustRelativeVolume(-AudioVolumeAndFocusMath.VOLUME_STEP)
                                true
                            }
                            Key.M -> {
                                onToggleMute()
                                true
                            }
                            Key.PageUp -> {
                                onPrevious()
                                true
                            }
                            Key.PageDown -> {
                                onNext()
                                true
                            }
                            Key.Escape -> {
                                onMinimize()
                                true
                            }
                            else -> false
                        }
                    },
            ) {
                // 1. Header bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.layerChrome)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                            .background(colors.audioRose.copy(alpha = if (colors.isDark) 0.22f else 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        FluentGlyph(icon = FluentIcon.MusicNote, tint = colors.audioRose, size = 16.dp)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BasicText(
                                text = "内置音乐播放器",
                                style = typography.subtitle.copy(color = colors.textPrimary),
                                maxLines = 1,
                            )
                            if (state.isStreamingRemote) {
                                FluentBadge(
                                    text = "流式直读",
                                    background = colors.remoteBadgeBg,
                                    foreground = colors.remoteBadgeFg,
                                )
                            }
                            if (state.backend != AccessBackend.ORDINARY) {
                                FluentBadge(
                                    text = state.backend.badgeLabel,
                                    background = when {
                                        state.backend == AccessBackend.ROOT -> colors.rootBadgeBg
                                        state.backend == AccessBackend.SHIZUKU -> colors.shizukuBadgeBg
                                        else -> colors.remoteBadgeBg
                                    },
                                    foreground = when {
                                        state.backend == AccessBackend.ROOT -> colors.rootBadgeFg
                                        state.backend == AccessBackend.SHIZUKU -> colors.shizukuBadgeFg
                                        else -> colors.remoteBadgeFg
                                    },
                                )
                            }
                        }
                        if (state.sourceDirectoryPath.isNotBlank()) {
                            BasicText(
                                text = state.sourceDirectoryPath,
                                style = typography.micro.copy(color = colors.textSecondary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    FluentButton(
                        label = "收起至迷你条",
                        leadingIcon = FluentIcon.ChevronDown,
                        variant = FluentButtonVariant.STANDARD,
                        onClick = onMinimize,
                        modifier = Modifier.testTag("audio_minimize_btn"),
                    )
                    FluentIconButton(
                        icon = FluentIcon.Dismiss,
                        contentDescription = "停止播放并关闭",
                        onClick = onStopAndClose,
                        modifier = Modifier.testTag("audio_stop_btn"),
                    )
                }

                FluentHorizontalDivider()

                // 2. Body: Now Playing + Optional Queue side-by-side (wide) or stacked (narrow)
                if (isWide) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 380.dp, max = 580.dp),
                    ) {
                        NowPlayingSection(
                            state = state,
                            showQueue = showQueue,
                            onToggleQueue = { showQueue = !showQueue },
                            onTogglePlayPause = onTogglePlayPause,
                            onPrevious = onPrevious,
                            onNext = onNext,
                            onSeekTo = onSeekTo,
                            onCycleRepeat = onCycleRepeat,
                            onCycleSpeed = onCycleSpeed,
                            onSetRelativeVolume = onSetRelativeVolume,
                            onCommitRelativeVolume = onCommitRelativeVolume,
                            onToggleMute = onToggleMute,
                            onSetAllowConcurrentPlayback = onSetAllowConcurrentPlayback,
                            onOpenSoundFontPicker = { showSoundFontPicker = true },
                            onResetSoundFont = { onSelectMidiSoundFont(null) },
                            onClearStatusNote = onClearStatusNote,
                            modifier = Modifier
                                .weight(1.25f)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                        )
                        FluentVerticalDivider()
                        AudioQueuePanel(
                            state = state,
                            listState = queueListState,
                            onSelectQueueIndex = onSelectQueueIndex,
                            modifier = Modifier
                                .weight(0.85f)
                                .fillMaxHeight()
                                .background(colors.layerSubChrome),
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        NowPlayingSection(
                            state = state,
                            showQueue = showQueue,
                            onToggleQueue = { showQueue = !showQueue },
                            onTogglePlayPause = onTogglePlayPause,
                            onPrevious = onPrevious,
                            onNext = onNext,
                            onSeekTo = onSeekTo,
                            onCycleRepeat = onCycleRepeat,
                            onCycleSpeed = onCycleSpeed,
                            onSetRelativeVolume = onSetRelativeVolume,
                            onCommitRelativeVolume = onCommitRelativeVolume,
                            onToggleMute = onToggleMute,
                            onSetAllowConcurrentPlayback = onSetAllowConcurrentPlayback,
                            onOpenSoundFontPicker = { showSoundFontPicker = true },
                            onResetSoundFont = { onSelectMidiSoundFont(null) },
                            onClearStatusNote = onClearStatusNote,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                        )
                        if (showQueue && state.queue.size > 1) {
                            FluentHorizontalDivider()
                            AudioQueuePanel(
                                state = state,
                                listState = queueListState,
                                onSelectQueueIndex = onSelectQueueIndex,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 200.dp)
                                    .background(colors.layerSubChrome),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSoundFontPicker) {
        FluentSoundFontPickerDialog(
            currentSoundFontPath = state.midiSoundFontPath,
            extraScanDirectories = listOfNotNull(state.sourceDirectoryPath.takeIf { it.isNotBlank() }),
            onSelectSoundFont = onSelectMidiSoundFont,
            onDismiss = { showSoundFontPicker = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NowPlayingSection(
    state: AudioPlayerUiState,
    showQueue: Boolean,
    onToggleQueue: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onCycleRepeat: () -> Unit,
    onCycleSpeed: () -> Unit,
    onSetRelativeVolume: (Float) -> Unit,
    onCommitRelativeVolume: () -> Unit,
    onToggleMute: () -> Unit,
    onSetAllowConcurrentPlayback: (Boolean) -> Unit,
    onOpenSoundFontPicker: () -> Unit,
    onResetSoundFont: () -> Unit,
    onClearStatusNote: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    val curEntry = state.currentEntry
    val techSummary = remember(curEntry?.extensionLower, state.metadata) {
        state.metadata?.midiTechSummary?.takeIf { it.isNotBlank() }
            ?: AudioQueueLogic.formatTechSummary(
                extension = curEntry?.extensionLower.orEmpty(),
                mimeType = state.metadata?.mimeType,
                bitrateBps = state.metadata?.bitrateBps,
                sampleRateHz = state.metadata?.sampleRateHz,
            )
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Track artwork & metadata header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Album artwork or video frame or vibrant Fluent 2 audio card
            val artShape = RoundedCornerShape(FluentTokens.CornerLarge)
            Box(
                modifier = Modifier
                    .size(116.dp)
                    .clip(artShape)
                    .background(colors.audioRose.copy(alpha = if (colors.isDark) 0.18f else 0.11f))
                    .border(FluentTokens.StrokeWidth, colors.audioRose.copy(alpha = 0.35f), artShape),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = state.albumArt
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = if (state.isCurrentTrackVideoAudioOnly) "视频封面" else "专辑封面",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    FluentGlyph(icon = FluentIcon.MusicNote, tint = colors.audioRose, size = 46.dp)
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BasicText(
                    text = state.displayTitle,
                    style = typography.title.copy(color = colors.textPrimary),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("audio_track_title"),
                )
                if (state.displaySubtitle.isNotBlank()) {
                    BasicText(
                        text = state.displaySubtitle,
                        style = typography.body.copy(color = colors.textSecondary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (state.isCurrentTrackVideoAudioOnly) {
                        FluentBadge(
                            text = "视频音轨",
                            background = colors.audioRose.copy(alpha = if (colors.isDark) 0.28f else 0.16f),
                            foreground = colors.audioRose,
                            modifier = Modifier.testTag("audio_video_only_badge"),
                        )
                    }
                    if (state.isCurrentTrackMidi) {
                        FluentBadge(
                            text = state.activeMidiEngineBadge ?: "MIDI · 系统音色",
                            background = colors.audioRose.copy(alpha = if (colors.isDark) 0.28f else 0.16f),
                            foreground = colors.audioRose,
                            modifier = Modifier.testTag("audio_midi_engine_badge"),
                        )
                    }
                    FluentBadge(
                        text = techSummary,
                        background = colors.accentSubtle,
                        foreground = colors.accent,
                    )
                    if (curEntry?.sizeBytes != null) {
                        FluentBadge(
                            text = PathFormat.formatBytes(curEntry.sizeBytes),
                            background = colors.layerCard,
                            foreground = colors.textSecondary,
                        )
                    }
                }
                if (state.queue.size > 1 && state.currentIndex >= 0) {
                    BasicText(
                        text = "同目录队列 · 第 ${state.currentIndex + 1} / ${state.queue.size} 首",
                        style = typography.caption.copy(color = colors.textSecondary),
                        maxLines = 1,
                    )
                }
            }
        }

        // Error or status note banner (e.g., headset unplug / AudioFocus loss / loading)
        when {
            state.errorMessage != null -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                        .background(colors.dangerBg)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        text = state.errorMessage,
                        style = typography.caption.copy(color = colors.dangerFg),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            state.statusNote != null -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                        .background(colors.accentSubtle)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    BasicText(
                        text = state.statusNote,
                        style = typography.caption.copy(color = colors.accent),
                        modifier = Modifier.weight(1f),
                    )
                    FluentIconButton(
                        icon = FluentIcon.Dismiss,
                        contentDescription = "关闭提示",
                        onClick = onClearStatusNote,
                    )
                }
            }
            state.isLoading -> {
                BasicText(
                    text = if (state.isStreamingRemote) "正在建立远程流并缓冲音轨…" else "正在加载音轨…",
                    style = typography.caption.copy(color = colors.textSecondary),
                )
            }
        }

        // Interactive Seek Progress Bar
        AudioSeekBar(
            positionMs = state.positionMs,
            durationMs = state.durationMs,
            enabled = state.isPrepared && state.durationMs > 0L,
            onSeekTo = onSeekTo,
        )

        // Primary Transport Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val repeatIcon = when (state.repeatMode) {
                AudioRepeatMode.LIST_LOOP -> FluentIcon.Repeat
                AudioRepeatMode.SINGLE_LOOP -> FluentIcon.RepeatOne
                AudioRepeatMode.SHUFFLE -> FluentIcon.Shuffle
            }
            FluentButton(
                label = state.repeatMode.label,
                leadingIcon = repeatIcon,
                variant = FluentButtonVariant.SUBTLE,
                onClick = onCycleRepeat,
                modifier = Modifier.testTag("audio_repeat_btn"),
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(colors.layerCard)
                        .border(FluentTokens.StrokeWidth, colors.strokeControl, CircleShape)
                        .clickable(enabled = state.queue.isNotEmpty(), onClick = onPrevious)
                        .testTag("audio_prev_btn"),
                    contentAlignment = Alignment.Center,
                ) {
                    FluentGlyph(icon = FluentIcon.SkipPrevious, tint = colors.textPrimary, size = 18.dp)
                }

                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(if (state.isLoading) colors.accent.copy(alpha = 0.6f) else colors.accent)
                        .clickable(enabled = !state.isLoading, onClick = onTogglePlayPause)
                        .testTag("audio_play_pause_btn"),
                    contentAlignment = Alignment.Center,
                ) {
                    FluentGlyph(
                        icon = if (state.isPlaying) FluentIcon.Pause else FluentIcon.Play,
                        tint = colors.onAccent,
                        size = 22.dp,
                    )
                }

                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(colors.layerCard)
                        .border(FluentTokens.StrokeWidth, colors.strokeControl, CircleShape)
                        .clickable(enabled = state.queue.size > 1, onClick = onNext)
                        .testTag("audio_next_btn"),
                    contentAlignment = Alignment.Center,
                ) {
                    FluentGlyph(
                        icon = FluentIcon.SkipNext,
                        tint = if (state.queue.size > 1) colors.textPrimary else colors.textDisabled,
                        size = 18.dp,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FluentButton(
                    label = AudioPlaybackSpeed.formatLabel(state.playbackSpeed),
                    variant = FluentButtonVariant.STANDARD,
                    active = kotlin.math.abs(state.playbackSpeed - 1.0f) > 0.01f,
                    onClick = onCycleSpeed,
                    modifier = Modifier.testTag("audio_speed_btn"),
                )
                if (state.queue.size > 1) {
                    FluentButton(
                        label = "队列 (${state.queue.size})",
                        leadingIcon = FluentIcon.QueueList,
                        variant = FluentButtonVariant.SUBTLE,
                        active = showQueue,
                        onClick = onToggleQueue,
                        modifier = Modifier.testTag("audio_queue_toggle_btn"),
                    )
                }
            }
        }

        // Independent Relative Volume (0-100%) + Concurrent Playback Mixing Card
        val optionsCardShape = RoundedCornerShape(FluentTokens.CornerMedium)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(optionsCardShape)
                .background(colors.layerCard)
                .border(FluentTokens.StrokeWidth, colors.strokeDefault, optionsCardShape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AudioVolumeControlRow(
                relativeVolume = state.relativeVolume,
                isMuted = state.isMuted,
                onSetVolume = onSetRelativeVolume,
                onCommitVolume = onCommitRelativeVolume,
                onToggleMute = onToggleMute,
            )

            FluentHorizontalDivider()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSetAllowConcurrentPlayback(!state.allowConcurrentPlayback) }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    BasicText(
                        text = "允许与其他应用同时播放",
                        style = typography.captionStrong.copy(color = colors.textPrimary),
                    )
                    BasicText(
                        text = if (state.allowConcurrentPlayback) {
                            "已开启混音：不抢占系统音频焦点，可与其他应用并行发声"
                        } else {
                            "关闭时遵循系统音频焦点互斥，其他应用播放时自动暂停"
                        },
                        style = typography.micro.copy(color = colors.textSecondary),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FluentSwitch(
                    checked = state.allowConcurrentPlayback,
                    onCheckedChange = onSetAllowConcurrentPlayback,
                    contentDescription = "允许与其他应用同时播放",
                    modifier = Modifier.testTag("audio_concurrent_switch"),
                )
            }

            if (state.isCurrentTrackMidi) {
                FluentHorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        BasicText(
                            text = "MIDI 合成音色库 (.sf2)",
                            style = typography.captionStrong.copy(color = colors.textPrimary),
                        )
                        BasicText(
                            text = state.activeMidiEngineDetail ?: "内置 Sonivox GM 波表",
                            style = typography.micro.copy(color = colors.textSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("audio_midi_engine_detail"),
                        )
                    }
                    if (!state.midiSoundFontPath.isNullOrBlank()) {
                        FluentButton(
                            label = "恢复默认",
                            variant = FluentButtonVariant.SUBTLE,
                            onClick = onResetSoundFont,
                            modifier = Modifier.testTag("audio_midi_sf2_reset_btn"),
                        )
                    }
                    FluentButton(
                        label = if (state.midiSoundFontPath.isNullOrBlank()) "配置 .sf2" else "更换 .sf2",
                        variant = FluentButtonVariant.STANDARD,
                        onClick = onOpenSoundFontPicker,
                        modifier = Modifier.testTag("audio_midi_sf2_btn"),
                    )
                }
            }
        }

        // Shortcut footer hint
        BasicText(
            text = "快捷键: Space 播放/暂停 · ←/→ 快退/快进 5 秒 · ↑/↓ 调节音量 · M 静音 · PageUp/PageDown 切歌 · Esc 收起",
            style = typography.micro.copy(color = colors.textDisabled),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AudioVolumeControlRow(
    relativeVolume: Float,
    isMuted: Boolean,
    onSetVolume: (Float) -> Unit,
    onCommitVolume: () -> Unit,
    onToggleMute: () -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    var isDragging by remember { mutableStateOf(false) }
    var dragVolume by remember { mutableFloatStateOf(relativeVolume) }

    val displayedVolume = if (isDragging) {
        dragVolume
    } else if (isMuted) {
        0f
    } else {
        AudioVolumeAndFocusMath.clampRelativeVolume(relativeVolume)
    }
    val isVisuallyMuted = isMuted || displayedVolume <= 0.001f

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FluentIconButton(
            icon = if (isVisuallyMuted) FluentIcon.VolumeOff else FluentIcon.VolumeUp,
            contentDescription = if (isVisuallyMuted) "取消静音" else "静音",
            onClick = onToggleMute,
            modifier = Modifier.testTag("audio_volume_mute_btn"),
        )
        BasicText(
            text = "相对音量",
            style = typography.caption.copy(color = colors.textSecondary),
        )

        val trackColor = colors.strokeControl
        val activeColor = if (isVisuallyMuted) colors.textDisabled else colors.accent
        val thumbInnerColor = colors.layerElevated

        Box(
            modifier = Modifier
                .weight(1f)
                .height(26.dp)
                .testTag("audio_volume_slider")
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val padX = 7.dp.toPx()
                        val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                        val frac = ((offset.x - padX) / usableW).coerceIn(0f, 1f)
                        onSetVolume(frac)
                        onCommitVolume()
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { start ->
                            val padX = 7.dp.toPx()
                            val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                            isDragging = true
                            val frac = ((start.x - padX) / usableW).coerceIn(0f, 1f)
                            dragVolume = frac
                            onSetVolume(frac)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val padX = 7.dp.toPx()
                            val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                            val frac = ((change.position.x - padX) / usableW).coerceIn(0f, 1f)
                            dragVolume = frac
                            onSetVolume(frac)
                        },
                        onDragEnd = {
                            isDragging = false
                            onSetVolume(dragVolume)
                            onCommitVolume()
                        },
                        onDragCancel = {
                            isDragging = false
                            onCommitVolume()
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val trackH = 4.dp.toPx()
                val cy = size.height * 0.5f
                val corner = CornerRadius(trackH * 0.5f, trackH * 0.5f)
                val padX = 7.dp.toPx()
                val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(padX, cy - trackH * 0.5f),
                    size = Size(usableW, trackH),
                    cornerRadius = corner,
                )
                val activeW = usableW * displayedVolume
                if (activeW > 0f) {
                    drawRoundRect(
                        color = activeColor,
                        topLeft = Offset(padX, cy - trackH * 0.5f),
                        size = Size(activeW, trackH),
                        cornerRadius = corner,
                    )
                }
                val thumbX = padX + activeW
                val outerR = if (isDragging) 7.5.dp.toPx() else 6.dp.toPx()
                drawCircle(color = activeColor, radius = outerR, center = Offset(thumbX, cy))
                drawCircle(color = thumbInnerColor, radius = outerR * 0.48f, center = Offset(thumbX, cy))
            }
        }

        BasicText(
            text = AudioVolumeAndFocusMath.formatVolumePercent(displayedVolume, isMuted && !isDragging),
            style = typography.monoCaption.copy(
                color = if (isVisuallyMuted) colors.textDisabled else colors.textPrimary,
            ),
            modifier = Modifier
                .widthIn(min = 38.dp)
                .testTag("audio_volume_percent"),
        )
    }
}

@Composable
private fun AudioSeekBar(
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    onSeekTo: (Long) -> Unit,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val displayedFraction = if (isDragging) {
        dragFraction
    } else if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val displayedPositionMs = if (isDragging) {
        (dragFraction * durationMs.toFloat()).toLong()
    } else {
        positionMs
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val trackColor = colors.strokeControl
        val activeColor = colors.accent
        val thumbInnerColor = colors.layerElevated
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .testTag("audio_seek_bar")
                .pointerInput(enabled, durationMs) {
                    if (!enabled || durationMs <= 0L) return@pointerInput
                    detectTapGestures { offset ->
                        val frac = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        onSeekTo((frac * durationMs.toFloat()).toLong())
                    }
                }
                .pointerInput(enabled, durationMs) {
                    if (!enabled || durationMs <= 0L) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { start ->
                            isDragging = true
                            dragFraction = (start.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragFraction = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            val target = (dragFraction * durationMs.toFloat()).toLong()
                            isDragging = false
                            onSeekTo(target)
                        },
                        onDragCancel = {
                            isDragging = false
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val trackH = 4.dp.toPx()
                val cy = size.height * 0.5f
                val corner = CornerRadius(trackH * 0.5f, trackH * 0.5f)
                val padX = 7.dp.toPx()
                val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(padX, cy - trackH * 0.5f),
                    size = Size(usableW, trackH),
                    cornerRadius = corner,
                )
                val activeW = usableW * displayedFraction
                if (activeW > 0f) {
                    drawRoundRect(
                        color = activeColor,
                        topLeft = Offset(padX, cy - trackH * 0.5f),
                        size = Size(activeW, trackH),
                        cornerRadius = corner,
                    )
                }
                val thumbX = padX + activeW
                val outerR = if (isDragging) 8.dp.toPx() else 6.5.dp.toPx()
                drawCircle(color = activeColor, radius = outerR, center = Offset(thumbX, cy))
                drawCircle(color = thumbInnerColor, radius = outerR * 0.48f, center = Offset(thumbX, cy))
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            BasicText(
                text = AudioTimeFormat.formatDuration(displayedPositionMs),
                style = typography.monoCaption.copy(color = colors.textSecondary),
                modifier = Modifier.testTag("audio_time_elapsed"),
            )
            BasicText(
                text = AudioTimeFormat.formatDuration(durationMs),
                style = typography.monoCaption.copy(color = colors.textSecondary),
                modifier = Modifier.testTag("audio_time_total"),
            )
        }
    }
}

@Composable
private fun AudioQueuePanel(
    state: AudioPlayerUiState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onSelectQueueIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val typography = FluentThemeAccessor.typography
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            BasicText(
                text = "同目录播放队列 (${state.queue.size})",
                style = typography.captionStrong.copy(color = colors.textPrimary),
            )
        }
        FluentHorizontalDivider()
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag("audio_queue_list")
                .padding(vertical = 4.dp),
        ) {
            itemsIndexed(
                items = state.queue,
                key = { _, item -> item.path },
            ) { idx, item ->
                val isCurrent = idx == state.currentIndex
                val isVideoItem = BuiltInFileRouter.isVideoFileName(item.name)
                val rowBg = if (isCurrent) colors.subtleSelected else colors.layerSubChrome
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .clip(RoundedCornerShape(FluentTokens.CornerMedium))
                        .background(rowBg)
                        .clickable { onSelectQueueIndex(idx) }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isCurrent) {
                        FluentGlyph(
                            icon = if (state.isPlaying) FluentIcon.MusicNote else FluentIcon.Pause,
                            tint = colors.accent,
                            size = 14.dp,
                        )
                    } else {
                        BasicText(
                            text = "${idx + 1}",
                            style = typography.monoCaption.copy(color = colors.textDisabled),
                            modifier = Modifier.width(22.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        BasicText(
                            text = AudioQueueLogic.displayTitleFallback(item.name),
                            style = typography.caption.copy(
                                color = if (isCurrent) colors.accent else colors.textPrimary,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (isVideoItem) {
                        FluentBadge(
                            text = "视频",
                            background = colors.audioRose.copy(alpha = if (colors.isDark) 0.24f else 0.14f),
                            foreground = colors.audioRose,
                        )
                    }
                    BasicText(
                        text = PathFormat.formatBytes(item.sizeBytes),
                        style = typography.micro.copy(color = colors.textSecondary),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
