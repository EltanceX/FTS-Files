package io.github.eltancex.ftsfilemanager.ui.player

import android.app.Activity
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.eltancex.ftsfilemanager.player.HorizontalSeekPreview
import io.github.eltancex.ftsfilemanager.player.VideoGestureMath
import io.github.eltancex.ftsfilemanager.player.VideoPlaybackSpeed
import io.github.eltancex.ftsfilemanager.player.VideoPlayerUiState
import io.github.eltancex.ftsfilemanager.player.VideoScaleMode
import io.github.eltancex.ftsfilemanager.player.VideoTimeFormat
import io.github.eltancex.ftsfilemanager.player.VideoViewportTransform
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentBadge
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentGlyph
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentIcon
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTokens
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

private val CinemaBackdrop = Color(0xCC0A0C10)
private val CinemaSurface = Color(0xFF121418)
private val CinemaBarBg = Color(0xE6181B21)
private val CinemaCardBorder = Color(0x33FFFFFF)
private val CinemaTextPrimary = Color(0xFFF5F7FA)
private val CinemaTextSecondary = Color(0xFFB5BDC9)
private val CinemaChipBg = Color(0x29FFFFFF)
private val CinemaChipActiveBg = Color(0xFF0078D4)
private val CinemaAccent = Color(0xFF4CC2FF)

private enum class GestureStageMode {
    UNDECIDED,
    LONG_PRESS_BOOST,
    HORIZONTAL_SEEK,
    ZOOMED_PAN,
    PINCH_ZOOM,
    IGNORED_DRAG,
}

/**
 * 100% custom Fluent 2 in-window full-width video player overlay with one-click fullscreen toggle.
 *
 * Uses `androidx.media3:media3-exoplayer` pure core via [TextureView] (strictly zero `media3-ui`
 * or third-party UI widget dependencies) for artifact-free arbitrary pinch-to-zoom (`0.5x–4.0x`),
 * pan, rounded clips, and Bilibili-style touch gestures. Stops and releases completely on close.
 */
@Composable
fun FluentVideoPlayerOverlay(
    state: VideoPlayerUiState,
    hostActivity: Activity?,
    restoreImmersiveStatusBar: Boolean,
    onAttachTexture: (TextureView) -> Unit,
    onDetachTexture: (TextureView) -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekRelative: (Long) -> Unit,
    onCycleSpeed: () -> Unit,
    onTemporarySpeedBoost: (Boolean) -> Unit,
    onCycleScaleMode: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onClearStatusNote: () -> Unit,
    onOpenProperties: ((FsEntry) -> Unit)?,
    onOpenExternal: ((FsEntry) -> Unit)?,
    onClose: () -> Unit,
) {
    val typography = FluentThemeAccessor.typography

    var showControls by remember { mutableStateOf(true) }
    var showQueueDrawer by remember { mutableStateOf(false) }
    var hudInteractionSeq by remember { mutableIntStateOf(0) }
    var isScrubbing by remember { mutableStateOf(false) }
    var gestureFeedback by remember { mutableStateOf<String?>(null) }
    var viewportTransform by remember(state.currentEntry?.path, state.scaleMode) {
        mutableStateOf(VideoViewportTransform())
    }
    var zoomPillVisible by remember { mutableStateOf(false) }
    var zoomPillSeq by remember { mutableIntStateOf(0) }
    var horizontalSeekPreview by remember { mutableStateOf<HorizontalSeekPreview?>(null) }

    // Hardware Back / gesture back: exit fullscreen first, otherwise close & release player
    BackHandler(enabled = state.isActive) {
        if (state.isFullscreen) {
            onToggleFullscreen()
        } else {
            onClose()
        }
    }

    // Keep screen on strictly while video is actively playing; always clear on pause/dispose
    DisposableEffect(state.isPlaying, hostActivity) {
        val window = hostActivity?.window
        if (window != null && state.isPlaying) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Immersive fullscreen system bar management; strictly restores user preference on exit/dispose
    DisposableEffect(state.isFullscreen, restoreImmersiveStatusBar, hostActivity) {
        val window = hostActivity?.window
        val insets = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (insets != null) {
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (state.isFullscreen) {
                insets.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                insets.show(WindowInsetsCompat.Type.navigationBars())
                if (restoreImmersiveStatusBar) {
                    insets.hide(WindowInsetsCompat.Type.statusBars())
                } else {
                    insets.show(WindowInsetsCompat.Type.statusBars())
                }
            }
        }
        onDispose {
            val restoreInsets = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
            if (restoreInsets != null) {
                restoreInsets.show(WindowInsetsCompat.Type.navigationBars())
                if (restoreImmersiveStatusBar) {
                    restoreInsets.hide(WindowInsetsCompat.Type.statusBars())
                } else {
                    restoreInsets.show(WindowInsetsCompat.Type.statusBars())
                }
            }
        }
    }

    // Auto-hide HUD in fullscreen mode after 3.2s of inactivity while playing
    LaunchedEffect(state.isFullscreen, state.isPlaying, showControls, isScrubbing, showQueueDrawer, hudInteractionSeq) {
        if (!state.isFullscreen) {
            showControls = true
            return@LaunchedEffect
        }
        if (showControls && state.isPlaying && !isScrubbing && !showQueueDrawer && state.errorMessage == null) {
            delay(3_200L)
            showControls = false
        }
    }

    // Auto-dismiss transient gesture feedback pill
    LaunchedEffect(gestureFeedback) {
        if (gestureFeedback != null) {
            delay(900L)
            gestureFeedback = null
        }
    }

    // Auto-dismiss transient zoom percentage pill after pinch stops
    LaunchedEffect(zoomPillSeq) {
        if (zoomPillSeq > 0) {
            zoomPillVisible = true
            delay(1_150L)
            zoomPillVisible = false
        }
    }

    // Auto-dismiss transient controller status note
    LaunchedEffect(state.statusNote) {
        if (state.statusNote != null) {
            delay(2_200L)
            onClearStatusNote()
        }
    }

    fun pokeHud() {
        showControls = true
        hudInteractionSeq++
    }

    val containerModifier = if (state.isFullscreen) {
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    } else {
        Modifier
            .fillMaxSize()
            .background(CinemaBackdrop)
            .pointerInput(Unit) {
                // Consume background taps so clicks never bleed through to Explorer underneath,
                // without using clickable() which merges descendant semantics.
                detectTapGestures { }
            }
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp)
    }

    Box(
        modifier = containerModifier.testTag("video_player_overlay_root"),
        contentAlignment = Alignment.Center,
    ) {
        val cardShape = RoundedCornerShape(if (state.isFullscreen) 0.dp else FluentTokens.CornerDialog)
        val playerShellModifier = if (state.isFullscreen) {
            Modifier.fillMaxSize()
        } else {
            Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.92f)
                .widthIn(max = 1200.dp)
                .shadow(24.dp, cardShape)
                .clip(cardShape)
                .background(CinemaSurface)
                .border(FluentTokens.StrokeWidth, CinemaCardBorder, cardShape)
        }

        if (state.isFullscreen) {
            // Fullscreen mode: Edge-to-edge video canvas with auto-hiding floating HUD
            Box(modifier = playerShellModifier) {
                VideoSurfaceStage(
                    state = state,
                    viewportTransform = viewportTransform,
                    showZoomPill = zoomPillVisible,
                    horizontalSeekPreview = horizontalSeekPreview,
                    gestureFeedback = gestureFeedback,
                    onAttachTexture = onAttachTexture,
                    onDetachTexture = onDetachTexture,
                    onViewportTransformChange = { next, showPill ->
                        viewportTransform = next
                        if (showPill) zoomPillSeq++
                    },
                    onResetZoom = {
                        viewportTransform = VideoViewportTransform()
                        gestureFeedback = "已还原 100%"
                        pokeHud()
                    },
                    onHorizontalSeekPreviewChange = { preview ->
                        horizontalSeekPreview = preview
                        isScrubbing = preview != null
                    },
                    onCommitHorizontalSeek = { targetMs ->
                        horizontalSeekPreview = null
                        isScrubbing = false
                        onSeekTo(targetMs)
                        pokeHud()
                    },
                    onTemporarySpeedBoost = { active ->
                        onTemporarySpeedBoost(active)
                    },
                    onSingleTap = {
                        showControls = !showControls
                        if (showControls) hudInteractionSeq++
                    },
                    onDoubleTap = {
                        onTogglePlayPause()
                        gestureFeedback = if (state.isPlaying) "已暂停" else "继续播放"
                        pokeHud()
                    },
                    onRetry = onTogglePlayPause,
                    modifier = Modifier.fillMaxSize(),
                )

                AnimatedVisibility(
                    visible = showControls || !state.isPlaying || state.errorMessage != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.TopCenter),
                ) {
                    VideoTopHeaderBar(
                        state = state,
                        showQueueDrawer = showQueueDrawer,
                        isFloating = true,
                        onToggleQueue = {
                            showQueueDrawer = !showQueueDrawer
                            pokeHud()
                        },
                        onToggleFullscreen = {
                            onToggleFullscreen()
                            pokeHud()
                        },
                        onOpenProperties = onOpenProperties,
                        onOpenExternal = onOpenExternal,
                        onClose = onClose,
                    )
                }

                AnimatedVisibility(
                    visible = showControls || !state.isPlaying || state.errorMessage != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    VideoBottomControlBar(
                        state = state,
                        isFloating = true,
                        onScrubbingChanged = { scrubbing ->
                            isScrubbing = scrubbing
                            if (!scrubbing) pokeHud()
                        },
                        onTogglePlayPause = {
                            onTogglePlayPause()
                            pokeHud()
                        },
                        onPrevious = {
                            onPrevious()
                            pokeHud()
                        },
                        onNext = {
                            onNext()
                            pokeHud()
                        },
                        onSeekTo = { ms ->
                            onSeekTo(ms)
                            pokeHud()
                        },
                        onSeekRelative = { delta ->
                            onSeekRelative(delta)
                            gestureFeedback = if (delta < 0) "-10 秒" else "+10 秒"
                            pokeHud()
                        },
                        onCycleSpeed = {
                            onCycleSpeed()
                            pokeHud()
                        },
                        onCycleScaleMode = {
                            onCycleScaleMode()
                            pokeHud()
                        },
                        onToggleMute = {
                            onToggleMute()
                            pokeHud()
                        },
                    )
                }

                if (showQueueDrawer && state.queue.isNotEmpty()) {
                    VideoQueueSidePanel(
                        state = state,
                        onSelectIndex = { idx ->
                            onSelectQueueIndex(idx)
                            pokeHud()
                        },
                        onDismiss = { showQueueDrawer = false },
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(top = 60.dp, bottom = 104.dp, end = 12.dp),
                    )
                }
            }
        } else {
            // In-window cinema overlay: dedicated Fluent 2 header + video stage + bottom transport bar
            Column(modifier = playerShellModifier) {
                VideoTopHeaderBar(
                    state = state,
                    showQueueDrawer = showQueueDrawer,
                    isFloating = false,
                    onToggleQueue = { showQueueDrawer = !showQueueDrawer },
                    onToggleFullscreen = onToggleFullscreen,
                    onOpenProperties = onOpenProperties,
                    onOpenExternal = onOpenExternal,
                    onClose = onClose,
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.Black),
                ) {
                    VideoSurfaceStage(
                        state = state,
                        viewportTransform = viewportTransform,
                        showZoomPill = zoomPillVisible,
                        horizontalSeekPreview = horizontalSeekPreview,
                        gestureFeedback = gestureFeedback,
                        onAttachTexture = onAttachTexture,
                        onDetachTexture = onDetachTexture,
                        onViewportTransformChange = { next, showPill ->
                            viewportTransform = next
                            if (showPill) zoomPillSeq++
                        },
                        onResetZoom = {
                            viewportTransform = VideoViewportTransform()
                            gestureFeedback = "已还原 100%"
                        },
                        onHorizontalSeekPreviewChange = { preview ->
                            horizontalSeekPreview = preview
                            isScrubbing = preview != null
                        },
                        onCommitHorizontalSeek = { targetMs ->
                            horizontalSeekPreview = null
                            isScrubbing = false
                            onSeekTo(targetMs)
                        },
                        onTemporarySpeedBoost = onTemporarySpeedBoost,
                        onSingleTap = {
                            // Bilibili-style: double-tap toggles play/pause; single tap keeps playback running
                            hudInteractionSeq++
                        },
                        onDoubleTap = {
                            onTogglePlayPause()
                            gestureFeedback = if (state.isPlaying) "已暂停" else "继续播放"
                        },
                        onRetry = onTogglePlayPause,
                        modifier = Modifier.fillMaxSize(),
                    )

                    if (showQueueDrawer && state.queue.isNotEmpty()) {
                        VideoQueueSidePanel(
                            state = state,
                            onSelectIndex = onSelectQueueIndex,
                            onDismiss = { showQueueDrawer = false },
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(10.dp),
                        )
                    }
                }

                VideoBottomControlBar(
                    state = state,
                    isFloating = false,
                    onScrubbingChanged = { isScrubbing = it },
                    onTogglePlayPause = onTogglePlayPause,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onSeekTo = onSeekTo,
                    onSeekRelative = { delta ->
                        onSeekRelative(delta)
                        gestureFeedback = if (delta < 0) "-10 秒" else "+10 秒"
                    },
                    onCycleSpeed = onCycleSpeed,
                    onCycleScaleMode = onCycleScaleMode,
                    onToggleMute = onToggleMute,
                )
            }
        }
    }
}

@Composable
private fun VideoSurfaceStage(
    state: VideoPlayerUiState,
    viewportTransform: VideoViewportTransform,
    showZoomPill: Boolean,
    horizontalSeekPreview: HorizontalSeekPreview?,
    gestureFeedback: String?,
    onAttachTexture: (TextureView) -> Unit,
    onDetachTexture: (TextureView) -> Unit,
    onViewportTransformChange: (VideoViewportTransform, showZoomPill: Boolean) -> Unit,
    onResetZoom: () -> Unit,
    onHorizontalSeekPreviewChange: (HorizontalSeekPreview?) -> Unit,
    onCommitHorizontalSeek: (Long) -> Unit,
    onTemporarySpeedBoost: (Boolean) -> Unit,
    onSingleTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val typography = FluentThemeAccessor.typography
    val density = LocalDensity.current
    var textureRef by remember { mutableStateOf<TextureView?>(null) }

    val latestState by rememberUpdatedState(state)
    val latestTransform by rememberUpdatedState(viewportTransform)
    val latestOnTransform by rememberUpdatedState(onViewportTransformChange)
    val latestOnSeekPreview by rememberUpdatedState(onHorizontalSeekPreviewChange)
    val latestOnCommitSeek by rememberUpdatedState(onCommitHorizontalSeek)
    val latestOnSpeedBoost by rememberUpdatedState(onTemporarySpeedBoost)
    val latestOnSingleTap by rememberUpdatedState(onSingleTap)
    val latestOnDoubleTap by rememberUpdatedState(onDoubleTap)

    DisposableEffect(Unit) {
        onDispose {
            latestOnSpeedBoost(false)
            textureRef?.let { onDetachTexture(it) }
            textureRef = null
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .clipToBounds()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        val stageW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val stageH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val videoW = state.videoWidth
        val videoH = state.videoHeight

        val (targetWpx, targetHpx) = if (videoW > 0 && videoH > 0) {
            val videoAspect = videoW.toFloat() / videoH.toFloat()
            val stageAspect = stageW / stageH
            when (state.scaleMode) {
                VideoScaleMode.FIT -> {
                    if (videoAspect > stageAspect) {
                        stageW to (stageW / videoAspect)
                    } else {
                        (stageH * videoAspect) to stageH
                    }
                }
                VideoScaleMode.FILL -> {
                    if (videoAspect > stageAspect) {
                        (stageH * videoAspect) to stageH
                    } else {
                        stageW to (stageW / videoAspect)
                    }
                }
                VideoScaleMode.ORIGINAL -> {
                    videoW.toFloat() to videoH.toFloat()
                }
            }
        } else {
            stageW to stageH
        }

        val latestBaseW by rememberUpdatedState(targetWpx)
        val latestBaseH by rememberUpdatedState(targetHpx)

        val targetWdp = with(density) { targetWpx.toDp() }
        val targetHdp = with(density) { targetHpx.toDp() }

        val touchSlopPx = with(density) { VideoGestureMath.TOUCH_SLOP_DP.dp.toPx() }
        val edgeGuardPx = with(density) { VideoGestureMath.EDGE_GUARD_DP.dp.toPx() }
        val doubleTapMaxDistPx = with(density) { VideoGestureMath.DOUBLE_TAP_MAX_DIST_DP.dp.toPx() }

        // Unified Bilibili-style gesture detector layer
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("video_player_gesture_layer")
                .pointerInput(stageW, stageH) {
                    var lastTapTimeMs = 0L
                    var lastTapPos = Offset.Zero
                    var pendingSingleTapJob: Job? = null

                    coroutineScope {
                        awaitEachGesture {
                            val firstDown = awaitFirstDown(requireUnconsumed = false)
                            val downPos = firstDown.position
                            var mode = GestureStageMode.UNDECIDED
                            var speedBoostActivated = false
                            var seekStartPosMs = latestState.positionMs
                            var latestSeekPreview: HorizontalSeekPreview? = null
                            var totalDx = 0f
                            var totalDy = 0f
                            var lastSinglePos = downPos
                            var hadMultiTouch = false
                            var pinchPastSlop = false
                            var prevCentroid = downPos

                            val longPressJob = launch {
                                delay(VideoGestureMath.LONG_PRESS_DELAY_MS)
                                if (mode == GestureStageMode.UNDECIDED &&
                                    !hadMultiTouch &&
                                    latestState.isPlaying &&
                                    latestState.errorMessage == null
                                ) {
                                    mode = GestureStageMode.LONG_PRESS_BOOST
                                    speedBoostActivated = true
                                    pendingSingleTapJob?.cancel()
                                    pendingSingleTapJob = null
                                    latestOnSpeedBoost(true)
                                }
                            }

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break

                                    if (pressed.size >= 2) {
                                        hadMultiTouch = true
                                        longPressJob.cancel()
                                        if (speedBoostActivated) {
                                            speedBoostActivated = false
                                            latestOnSpeedBoost(false)
                                        }
                                        if (mode == GestureStageMode.HORIZONTAL_SEEK) {
                                            latestSeekPreview = null
                                            latestOnSeekPreview(null)
                                        }
                                        mode = GestureStageMode.PINCH_ZOOM

                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        val centroid = event.calculateCentroid(useCurrent = true)
                                        val centroidSize = event.calculateCentroidSize(useCurrent = true)
                                        if (!pinchPastSlop &&
                                            (abs(1f - zoomChange) * centroidSize > touchSlopPx * 0.4f ||
                                                panChange.getDistance() > touchSlopPx * 0.4f)
                                        ) {
                                            pinchPastSlop = true
                                            prevCentroid = centroid
                                        }
                                        if (pinchPastSlop && (abs(zoomChange - 1f) > 0.001f || panChange != Offset.Zero)) {
                                            val validCentroid = centroid != Offset.Unspecified &&
                                                centroid.x.isFinite() &&
                                                centroid.y.isFinite()
                                            val next = VideoGestureMath.applyPinchTransform(
                                                current = latestTransform,
                                                zoomChange = zoomChange,
                                                panChangeX = panChange.x,
                                                panChangeY = panChange.y,
                                                centroidX = if (validCentroid) centroid.x else prevCentroid.x,
                                                centroidY = if (validCentroid) centroid.y else prevCentroid.y,
                                                baseWidthPx = latestBaseW,
                                                baseHeightPx = latestBaseH,
                                                stageWidthPx = stageW,
                                                stageHeightPx = stageH,
                                            )
                                            latestOnTransform(next, true)
                                            if (validCentroid) prevCentroid = centroid
                                        }
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                        continue
                                    }

                                    // Single pointer active
                                    val p = pressed.first()
                                    if (mode == GestureStageMode.PINCH_ZOOM) {
                                        // Wait for all fingers to lift after a pinch to avoid jumping into pan/seek
                                        if (p.positionChanged()) p.consume()
                                        continue
                                    }

                                    val stepDelta = p.position - lastSinglePos
                                    lastSinglePos = p.position
                                    totalDx += stepDelta.x
                                    totalDy += stepDelta.y

                                    when (mode) {
                                        GestureStageMode.UNDECIDED -> {
                                            if (hypot(totalDx, totalDy) > touchSlopPx) {
                                                longPressJob.cancel()
                                                if (latestTransform.isZoomedIn) {
                                                    mode = GestureStageMode.ZOOMED_PAN
                                                    val next = VideoGestureMath.applySingleFingerPan(
                                                        current = latestTransform,
                                                        dx = totalDx,
                                                        dy = totalDy,
                                                        baseWidthPx = latestBaseW,
                                                        baseHeightPx = latestBaseH,
                                                        stageWidthPx = stageW,
                                                        stageHeightPx = stageH,
                                                    )
                                                    latestOnTransform(next, false)
                                                    if (p.positionChanged()) p.consume()
                                                } else if (!VideoGestureMath.isInsideSystemEdgeGuard(downPos.x, stageW, edgeGuardPx) &&
                                                    VideoGestureMath.isHorizontalDragDominant(totalDx, totalDy) &&
                                                    latestState.durationMs > 0L
                                                ) {
                                                    mode = GestureStageMode.HORIZONTAL_SEEK
                                                    seekStartPosMs = latestState.positionMs
                                                    val preview = VideoGestureMath.computeHorizontalSeek(
                                                        startPositionMs = seekStartPosMs,
                                                        durationMs = latestState.durationMs,
                                                        totalDxPx = totalDx,
                                                        stageWidthPx = stageW,
                                                    )
                                                    latestSeekPreview = preview
                                                    latestOnSeekPreview(preview)
                                                    if (p.positionChanged()) p.consume()
                                                } else {
                                                    mode = GestureStageMode.IGNORED_DRAG
                                                }
                                            }
                                        }
                                        GestureStageMode.ZOOMED_PAN -> {
                                            if (stepDelta != Offset.Zero) {
                                                val next = VideoGestureMath.applySingleFingerPan(
                                                    current = latestTransform,
                                                    dx = stepDelta.x,
                                                    dy = stepDelta.y,
                                                    baseWidthPx = latestBaseW,
                                                    baseHeightPx = latestBaseH,
                                                    stageWidthPx = stageW,
                                                    stageHeightPx = stageH,
                                                )
                                                latestOnTransform(next, false)
                                            }
                                            if (p.positionChanged()) p.consume()
                                        }
                                        GestureStageMode.HORIZONTAL_SEEK -> {
                                            val preview = VideoGestureMath.computeHorizontalSeek(
                                                startPositionMs = seekStartPosMs,
                                                durationMs = latestState.durationMs,
                                                totalDxPx = totalDx,
                                                stageWidthPx = stageW,
                                            )
                                            latestSeekPreview = preview
                                            latestOnSeekPreview(preview)
                                            if (p.positionChanged()) p.consume()
                                        }
                                        GestureStageMode.LONG_PRESS_BOOST -> {
                                            if (p.positionChanged()) p.consume()
                                        }
                                        else -> Unit
                                    }
                                }
                            } finally {
                                longPressJob.cancel()
                                if (speedBoostActivated) {
                                    latestOnSpeedBoost(false)
                                }
                            }

                            // Pointer up finalization
                            if (mode == GestureStageMode.HORIZONTAL_SEEK) {
                                val finalPreview = latestSeekPreview
                                if (finalPreview != null) {
                                    latestOnCommitSeek(finalPreview.targetPositionMs)
                                } else {
                                    latestOnSeekPreview(null)
                                }
                            } else if (mode == GestureStageMode.UNDECIDED && !hadMultiTouch) {
                                val now = System.currentTimeMillis()
                                val distFromLast = hypot(downPos.x - lastTapPos.x, downPos.y - lastTapPos.y)
                                if (now - lastTapTimeMs <= VideoGestureMath.DOUBLE_TAP_TIMEOUT_MS &&
                                    distFromLast <= doubleTapMaxDistPx
                                ) {
                                    pendingSingleTapJob?.cancel()
                                    pendingSingleTapJob = null
                                    lastTapTimeMs = 0L
                                    latestOnDoubleTap()
                                } else {
                                    lastTapTimeMs = now
                                    lastTapPos = downPos
                                    pendingSingleTapJob?.cancel()
                                    pendingSingleTapJob = launch {
                                        delay(VideoGestureMath.DOUBLE_TAP_TIMEOUT_MS)
                                        latestOnSingleTap()
                                    }
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).also { tv ->
                        tv.isOpaque = false
                        textureRef = tv
                        onAttachTexture(tv)
                    }
                },
                update = { tv ->
                    if (textureRef !== tv) {
                        textureRef = tv
                        onAttachTexture(tv)
                    }
                },
                modifier = Modifier
                    .size(width = targetWdp, height = targetHdp)
                    .graphicsLayer {
                        scaleX = viewportTransform.zoom
                        scaleY = viewportTransform.zoom
                        translationX = viewportTransform.panX
                        translationY = viewportTransform.panY
                    }
                    .testTag("video_player_surface"),
            )
        }

        // Bilibili-style top-center 2.0x long-press speed boost pill
        if (state.isSpeedBoostActive) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (state.isFullscreen) 68.dp else 16.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xE60067C0))
                    .border(FluentTokens.StrokeWidth, Color(0x88FFFFFF), RoundedCornerShape(999.dp))
                    .padding(horizontal = 16.dp, vertical = 7.dp)
                    .testTag("video_player_speed_boost_pill"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BasicText(
                    text = "▶▶ ${VideoPlaybackSpeed.formatLabel(maxOf(VideoGestureMath.LONG_PRESS_BOOST_SPEED, state.playbackSpeed))} 倍速播放中",
                    style = typography.captionStrong.copy(color = Color.White),
                )
            }
        }

        // Bilibili-style center horizontal seek scrub HUD (time + signed delta + mini progress bar)
        if (horizontalSeekPreview != null) {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(FluentTokens.CornerLarge))
                    .background(Color(0xE011141B))
                    .border(FluentTokens.StrokeWidth, CinemaCardBorder, RoundedCornerShape(FluentTokens.CornerLarge))
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .widthIn(min = 210.dp)
                    .testTag("video_player_scrub_hud"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BasicText(
                        text = "${VideoTimeFormat.formatDuration(horizontalSeekPreview.targetPositionMs)} / ${VideoTimeFormat.formatDuration(horizontalSeekPreview.durationMs)}",
                        style = typography.subtitle.copy(color = CinemaTextPrimary),
                    )
                    BasicText(
                        text = VideoGestureMath.formatSignedDelta(horizontalSeekPreview.deltaMs),
                        style = typography.captionStrong.copy(color = CinemaAccent),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x40FFFFFF)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(horizontalSeekPreview.fraction)
                            .background(CinemaAccent),
                    )
                }
            }
        }

        // Pinch zoom live percentage pill
        if (showZoomPill && horizontalSeekPreview == null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xCC141820))
                    .border(FluentTokens.StrokeWidth, CinemaCardBorder, RoundedCornerShape(999.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("video_player_zoom_pill"),
            ) {
                BasicText(
                    text = "缩放 ${viewportTransform.zoomPercent}%",
                    style = typography.bodyStrong.copy(color = CinemaTextPrimary),
                )
            }
        }

        // Floating "还原 100%" button whenever user zoom/pan is non-default
        if (viewportTransform.isModified) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (state.isFullscreen) 108.dp else 14.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xD9181B21))
                    .border(FluentTokens.StrokeWidth, CinemaAccent.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
                    .clickable(onClick = onResetZoom)
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .testTag("video_player_reset_zoom_btn"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FluentGlyph(icon = FluentIcon.Refresh, tint = CinemaAccent, size = 13.dp)
                BasicText(
                    text = "还原 100% (${viewportTransform.zoomPercent}%)",
                    style = typography.captionStrong.copy(color = CinemaTextPrimary),
                )
            }
        }

        // Buffering / loading pill
        if ((state.isLoading || state.isBuffering) && state.errorMessage == null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xB3101319))
                    .border(FluentTokens.StrokeWidth, CinemaCardBorder, RoundedCornerShape(999.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("video_player_buffering"),
            ) {
                val label = when {
                    state.isStreamingRemote && state.bytesStreamed > 0L ->
                        "远程流式缓冲中… (${PathFormat.formatBytes(state.bytesStreamed)})"
                    state.isStreamingRemote -> "正在建立远程流式通道…"
                    else -> "正在加载视频…"
                }
                BasicText(
                    text = label,
                    style = typography.caption.copy(color = CinemaTextPrimary),
                )
            }
        }

        // Ended replay prompt
        if (state.isEnded && state.errorMessage == null) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(FluentTokens.CornerLarge))
                    .background(Color(0xD9181B21))
                    .border(FluentTokens.StrokeWidth, CinemaCardBorder, RoundedCornerShape(FluentTokens.CornerLarge))
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FluentGlyph(icon = FluentIcon.Play, tint = CinemaAccent, size = 18.dp)
                BasicText(
                    text = "播放结束 · 点击重播",
                    style = typography.bodyStrong.copy(color = CinemaTextPrimary),
                )
            }
        }

        // Error state overlay
        val err = state.errorMessage
        if (err != null) {
            Column(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .clip(RoundedCornerShape(FluentTokens.CornerLarge))
                    .background(Color(0xE6221619))
                    .border(FluentTokens.StrokeWidth, Color(0x66FF6B6B), RoundedCornerShape(FluentTokens.CornerLarge))
                    .padding(18.dp)
                    .testTag("video_player_error"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BasicText(
                    text = "无法播放此视频",
                    style = typography.subtitle.copy(color = Color(0xFFFFB4B4)),
                )
                BasicText(
                    text = err,
                    style = typography.caption.copy(color = CinemaTextPrimary),
                )
                CinemaPillButton(
                    label = "重试加载",
                    icon = FluentIcon.Refresh,
                    accent = true,
                    onClick = onRetry,
                    modifier = Modifier.testTag("video_player_retry"),
                )
            }
        }

        // Gesture feedback / transient status note pill
        val toastText = gestureFeedback ?: state.statusNote
        if (!toastText.isNullOrBlank() && !state.isSpeedBoostActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (state.isFullscreen) 72.dp else 16.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xCC141820))
                    .border(FluentTokens.StrokeWidth, CinemaCardBorder, RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .testTag("video_player_status_pill"),
            ) {
                BasicText(
                    text = toastText,
                    style = typography.caption.copy(color = CinemaTextPrimary),
                )
            }
        }
    }
}

@Composable
private fun VideoTopHeaderBar(
    state: VideoPlayerUiState,
    showQueueDrawer: Boolean,
    isFloating: Boolean,
    onToggleQueue: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onOpenProperties: ((FsEntry) -> Unit)?,
    onOpenExternal: ((FsEntry) -> Unit)?,
    onClose: () -> Unit,
) {
    val typography = FluentThemeAccessor.typography
    val bgModifier = if (isFloating) {
        Modifier.background(
            Brush.verticalGradient(
                colors = listOf(Color(0xDD0B0D12), Color(0x880B0D12), Color.Transparent),
            ),
        )
    } else {
        Modifier.background(CinemaBarBg)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(bgModifier)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FluentGlyph(icon = FluentIcon.VideoFilm, tint = CinemaAccent, size = 18.dp)

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BasicText(
                text = state.displayTitle,
                style = typography.bodyStrong.copy(color = CinemaTextPrimary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("video_player_title"),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
                if (state.queue.size > 1 && state.currentIndex >= 0) {
                    FluentBadge(
                        text = "${state.currentIndex + 1} / ${state.queue.size}",
                        background = CinemaChipBg,
                        foreground = CinemaTextPrimary,
                        modifier = Modifier.testTag("video_player_queue_badge"),
                    )
                }
                state.resolutionLabel?.let { res ->
                    FluentBadge(
                        text = res,
                        background = CinemaChipBg,
                        foreground = CinemaTextSecondary,
                        modifier = Modifier.testTag("video_player_resolution"),
                    )
                }
                if (state.isStreamingRemote) {
                    FluentBadge(
                        text = "${state.backend.badgeLabel} 流式直连",
                        background = Color(0x380078D4),
                        foreground = CinemaAccent,
                        modifier = Modifier.testTag("video_player_streaming_badge"),
                    )
                } else if (state.backend != AccessBackend.ORDINARY) {
                    FluentBadge(
                        text = state.backend.badgeLabel,
                        background = Color(0x38FF9F43),
                        foreground = Color(0xFFFFD18A),
                    )
                }
                state.currentEntry?.sizeBytes?.let { bytes ->
                    BasicText(
                        text = PathFormat.formatBytes(bytes),
                        style = typography.micro.copy(color = CinemaTextSecondary),
                        maxLines = 1,
                    )
                }
            }
        }

        if (state.queue.size > 1) {
            CinemaIconButton(
                icon = FluentIcon.QueueList,
                active = showQueueDrawer,
                onClick = onToggleQueue,
                modifier = Modifier.testTag("video_player_queue_toggle"),
            )
        }

        val current = state.currentEntry
        if (current != null && onOpenProperties != null && !state.isFullscreen) {
            CinemaIconButton(
                icon = FluentIcon.Info,
                onClick = { onOpenProperties(current) },
                modifier = Modifier.testTag("video_player_properties"),
            )
        }
        if (current != null && onOpenExternal != null && !state.backend.isPrivileged && !state.isFullscreen) {
            CinemaIconButton(
                icon = FluentIcon.OpenInNew,
                onClick = { onOpenExternal(current) },
                modifier = Modifier.testTag("video_player_open_external"),
            )
        }

        CinemaIconButton(
            icon = if (state.isFullscreen) FluentIcon.FullscreenExit else FluentIcon.Fullscreen,
            active = state.isFullscreen,
            onClick = onToggleFullscreen,
            modifier = Modifier.testTag("video_player_fullscreen_toggle"),
        )

        CinemaIconButton(
            icon = FluentIcon.Dismiss,
            onClick = onClose,
            modifier = Modifier.testTag("video_player_close"),
        )
    }
}

@Composable
private fun VideoBottomControlBar(
    state: VideoPlayerUiState,
    isFloating: Boolean,
    onScrubbingChanged: (Boolean) -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekRelative: (Long) -> Unit,
    onCycleSpeed: () -> Unit,
    onCycleScaleMode: () -> Unit,
    onToggleMute: () -> Unit,
) {
    val typography = FluentThemeAccessor.typography
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val displayFraction = if (isDragging) dragFraction else state.progressFraction
    val displayPosMs = if (isDragging && state.durationMs > 0L) {
        (dragFraction * state.durationMs.toFloat()).toLong()
    } else {
        state.positionMs
    }

    val bgModifier = if (isFloating) {
        Modifier.background(
            Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color(0x990B0D12), Color(0xE60B0D12)),
            ),
        )
    } else {
        Modifier.background(CinemaBarBg)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(bgModifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Timeline scrubber row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText(
                text = VideoTimeFormat.formatDuration(displayPosMs),
                style = typography.monoCaption.copy(color = CinemaTextPrimary),
                modifier = Modifier.testTag("video_player_position"),
            )

            FluentVideoSeekBar(
                progressFraction = displayFraction,
                bufferedFraction = state.bufferedFraction,
                enabled = state.durationMs > 0L,
                onScrubStart = { frac ->
                    isDragging = true
                    dragFraction = frac
                    onScrubbingChanged(true)
                },
                onScrubMove = { frac ->
                    dragFraction = frac
                },
                onScrubEnd = { frac ->
                    isDragging = false
                    onScrubbingChanged(false)
                    if (state.durationMs > 0L) {
                        onSeekTo((frac * state.durationMs.toFloat()).toLong())
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .height(26.dp)
                    .testTag("video_player_seekbar"),
            )

            BasicText(
                text = VideoTimeFormat.formatDuration(state.durationMs),
                style = typography.monoCaption.copy(color = CinemaTextSecondary),
                modifier = Modifier.testTag("video_player_duration"),
            )
        }

        // Transport + speed / scale / mute controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.queue.size > 1) {
                    CinemaIconButton(
                        icon = FluentIcon.SkipPrevious,
                        onClick = onPrevious,
                        modifier = Modifier.testTag("video_player_prev"),
                    )
                }
                CinemaPillButton(
                    label = "-10s",
                    onClick = { onSeekRelative(-10_000L) },
                    modifier = Modifier.testTag("video_player_back_10s"),
                )
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(CinemaChipActiveBg)
                        .clickable(onClick = onTogglePlayPause)
                        .testTag("video_player_play_pause"),
                    contentAlignment = Alignment.Center,
                ) {
                    FluentGlyph(
                        icon = if (state.isPlaying) FluentIcon.Pause else FluentIcon.Play,
                        tint = Color.White,
                        size = 18.dp,
                    )
                }
                CinemaPillButton(
                    label = "+10s",
                    onClick = { onSeekRelative(10_000L) },
                    modifier = Modifier.testTag("video_player_fwd_10s"),
                )
                if (state.queue.size > 1) {
                    CinemaIconButton(
                        icon = FluentIcon.SkipNext,
                        onClick = onNext,
                        modifier = Modifier.testTag("video_player_next"),
                    )
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CinemaPillButton(
                    label = VideoPlaybackSpeed.formatLabel(state.playbackSpeed),
                    accent = kotlin.math.abs(state.playbackSpeed - 1.0f) > 0.01f,
                    onClick = onCycleSpeed,
                    modifier = Modifier.testTag("video_player_speed"),
                )
                CinemaPillButton(
                    label = state.scaleMode.label,
                    accent = state.scaleMode != VideoScaleMode.FIT,
                    onClick = onCycleScaleMode,
                    modifier = Modifier.testTag("video_player_scale_mode"),
                )
                CinemaIconButton(
                    icon = if (state.isMuted || state.volume <= 0.001f) FluentIcon.VolumeOff else FluentIcon.VolumeUp,
                    active = state.isMuted,
                    onClick = onToggleMute,
                    modifier = Modifier.testTag("video_player_mute"),
                )
            }
        }
    }
}

@Composable
private fun FluentVideoSeekBar(
    progressFraction: Float,
    bufferedFraction: Float,
    enabled: Boolean,
    onScrubStart: (Float) -> Unit,
    onScrubMove: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var widthPx by remember { mutableFloatStateOf(1f) }
    var activeFrac by remember { mutableFloatStateOf(progressFraction) }

    Box(
        modifier = modifier
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val frac = (offset.x / widthPx).coerceIn(0f, 1f)
                    onScrubStart(frac)
                    onScrubEnd(frac)
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val frac = (offset.x / widthPx).coerceIn(0f, 1f)
                        activeFrac = frac
                        onScrubStart(frac)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val frac = (change.position.x / widthPx).coerceIn(0f, 1f)
                        activeFrac = frac
                        onScrubMove(frac)
                    },
                    onDragEnd = {
                        onScrubEnd(activeFrac)
                    },
                    onDragCancel = {
                        onScrubEnd(activeFrac)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val trackH = 4.dp.toPx()
            val cy = size.height / 2f
            val r = CornerRadius(trackH / 2f)

            // Base track
            drawRoundRect(
                color = Color(0x40FFFFFF),
                topLeft = Offset(0f, cy - trackH / 2f),
                size = Size(size.width, trackH),
                cornerRadius = r,
            )
            // Buffered track
            val bufW = (size.width * bufferedFraction.coerceIn(0f, 1f)).coerceAtLeast(0f)
            if (bufW > 0f) {
                drawRoundRect(
                    color = Color(0x70FFFFFF),
                    topLeft = Offset(0f, cy - trackH / 2f),
                    size = Size(bufW, trackH),
                    cornerRadius = r,
                )
            }
            // Active played track
            val progW = (size.width * progressFraction.coerceIn(0f, 1f)).coerceAtLeast(0f)
            if (progW > 0f) {
                drawRoundRect(
                    color = CinemaAccent,
                    topLeft = Offset(0f, cy - trackH / 2f),
                    size = Size(progW, trackH),
                    cornerRadius = r,
                )
            }
            // Thumb
            val thumbRadius = 7.dp.toPx()
            val thumbX = progW.coerceIn(thumbRadius, (size.width - thumbRadius).coerceAtLeast(thumbRadius))
            drawCircle(
                color = Color.White,
                radius = thumbRadius,
                center = Offset(thumbX, cy),
            )
            drawCircle(
                color = CinemaAccent,
                radius = thumbRadius * 0.52f,
                center = Offset(thumbX, cy),
            )
        }
    }
}

@Composable
private fun VideoQueueSidePanel(
    state: VideoPlayerUiState,
    onSelectIndex: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerLarge)
    Column(
        modifier = modifier
            .width(300.dp)
            .fillMaxHeight(0.85f)
            .clip(shape)
            .background(Color(0xEE181B21))
            .border(FluentTokens.StrokeWidth, CinemaCardBorder, shape)
            .padding(12.dp)
            .testTag("video_player_queue_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            BasicText(
                text = "同目录视频队列 (${state.queue.size})",
                style = typography.captionStrong.copy(color = CinemaTextPrimary),
            )
            CinemaIconButton(
                icon = FluentIcon.Dismiss,
                onClick = onDismiss,
            )
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(state.queue, key = { idx, item -> "${idx}_${item.path}" }) { idx, entry ->
                val isCurrent = idx == state.currentIndex
                val rowShape = RoundedCornerShape(FluentTokens.CornerSmall)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(rowShape)
                        .background(if (isCurrent) Color(0x440078D4) else Color.Transparent)
                        .border(
                            width = if (isCurrent) FluentTokens.StrokeWidth else 0.dp,
                            color = if (isCurrent) CinemaAccent else Color.Transparent,
                            shape = rowShape,
                        )
                        .clickable { onSelectIndex(idx) }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("video_queue_item_$idx"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BasicText(
                        text = "${idx + 1}.",
                        style = typography.monoCaption.copy(
                            color = if (isCurrent) CinemaAccent else CinemaTextSecondary,
                        ),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        BasicText(
                            text = entry.name,
                            style = typography.caption.copy(
                                color = CinemaTextPrimary,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        entry.sizeBytes?.let { sz ->
                            BasicText(
                                text = PathFormat.formatBytes(sz),
                                style = typography.micro.copy(color = CinemaTextSecondary),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CinemaIconButton(
    icon: FluentIcon,
    active: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(FluentTokens.CornerSmall)
    Box(
        modifier = modifier
            .size(34.dp)
            .clip(shape)
            .background(if (active) CinemaChipActiveBg else CinemaChipBg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        FluentGlyph(
            icon = icon,
            tint = if (active) Color.White else CinemaTextPrimary,
            size = 16.dp,
        )
    }
}

@Composable
private fun CinemaPillButton(
    label: String,
    icon: FluentIcon? = null,
    accent: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val typography = FluentThemeAccessor.typography
    val shape = RoundedCornerShape(FluentTokens.CornerSmall)
    Row(
        modifier = modifier
            .height(34.dp)
            .clip(shape)
            .background(if (accent) CinemaChipActiveBg else CinemaChipBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) {
            FluentGlyph(icon = icon, tint = Color.White, size = 14.dp)
        }
        BasicText(
            text = label,
            style = typography.caption.copy(
                color = Color.White,
                fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
            ),
            maxLines = 1,
        )
    }
}
