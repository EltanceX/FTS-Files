package io.github.eltancex.ftsfilemanager.ui.explorer

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.eltancex.ftsfilemanager.settings.PaneLayoutBounds
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentThemeAccessor
import kotlin.math.abs
import kotlin.math.roundToInt

private class SplitterCoordsRef(var value: LayoutCoordinates? = null)

/**
 * Win11 Fluent 2 vertical pane resize handle.
 *
 * - Provides a generous 8 dp touch/mouse hit target centered over a crisp 1 dp divider hairline.
 * - Tracks drag deltas in **root coordinates** (`positionInRoot().x + change.position.x`) so
 *   re-laying out the adjacent sidebar on every frame never cancels or jitters the drag.
 * - Highlights with an Accent pill on mouse hover or active drag.
 * - Double-tapping resets the adjacent sidebar to its default width.
 */
@Composable
fun FluentPaneResizeSplitter(
    contentDescriptionText: String,
    currentWidthDp: Float,
    onDragDeltaFromStartDp: (startWidthDp: Float, totalDeltaDp: Float) -> Unit,
    onDragFinished: () -> Unit,
    onDoubleTapReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FluentThemeAccessor.colors
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val coordsRef = remember { SplitterCoordsRef() }

    val latestCurrentWidthDp by rememberUpdatedState(currentWidthDp)
    val latestOnDragDelta by rememberUpdatedState(onDragDeltaFromStartDp)
    val latestOnDragFinished by rememberUpdatedState(onDragFinished)
    val latestOnDoubleTapReset by rememberUpdatedState(onDoubleTapReset)

    Box(
        modifier = modifier
            .width(PaneLayoutBounds.SPLITTER_HANDLE_DP.dp)
            .fillMaxHeight()
            .onPlaced { coords -> coordsRef.value = coords }
            .background(colors.layerChrome)
            .hoverable(interaction)
            .semantics {
                contentDescription = contentDescriptionText
                stateDescription = "${currentWidthDp.roundToInt()} dp"
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { latestOnDoubleTapReset() },
                )
            }
            .pointerInput(density) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startOriginX = coordsRef.value?.takeIf { it.isAttached }?.positionInRoot()?.x ?: 0f
                    val startRootX = startOriginX + down.position.x
                    val startWidth = latestCurrentWidthDp
                    val slopPx = (viewConfiguration.touchSlop * 0.4f).coerceAtLeast(4f)
                    var started = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (started) {
                                dragging = false
                                latestOnDragFinished()
                            }
                            break
                        }
                        val curOriginX = coordsRef.value?.takeIf { it.isAttached }?.positionInRoot()?.x ?: startOriginX
                        val curRootX = curOriginX + change.position.x
                        val totalDeltaPx = curRootX - startRootX
                        if (!started && abs(totalDeltaPx) >= slopPx) {
                            started = true
                            dragging = true
                        }
                        if (started) {
                            change.consume()
                            latestOnDragDelta(startWidth, totalDeltaPx / density.density)
                        }
                    }
                    if (dragging) {
                        dragging = false
                        latestOnDragFinished()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Full-height 1 dp hairline divider
        Box(
            modifier = Modifier
                .width(if (dragging) 2.dp else 1.dp)
                .fillMaxHeight()
                .background(if (dragging) colors.accent else colors.strokeDivider),
        )
        // Win11 Fluent hover / drag accent pill indicator
        if (hovered || dragging) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.accent),
            )
        }
    }
}
