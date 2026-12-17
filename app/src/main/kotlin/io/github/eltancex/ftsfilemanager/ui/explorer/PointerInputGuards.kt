package io.github.eltancex.ftsfilemanager.ui.explorer

import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import io.github.eltancex.ftsfilemanager.diagnostics.DiagnosticLevel
import io.github.eltancex.ftsfilemanager.diagnostics.DiagnosticsLogStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Pure, JVM-testable pointer/trackpad classification guards (GitHub Issue #4).
 *
 * Android 14+ `TouchpadInputMapper` and OEM tablet keyboard trackpads (e.g. VIVO Pad OriginOS)
 * deliver two-finger touchpad scroll gestures in several ways:
 * 1. `CLASSIFICATION_TWO_FINGER_SWIPE` (3) -> Compose `PanStart`/`PanMove`/`PanEnd`
 * 2. Synthetic `ACTION_DOWN` -> `ACTION_MOVE` -> `ACTION_UP` with `TOOL_TYPE_MOUSE` and
 *    `buttonState == 0` (`!buttons.areAnyPressed`)
 * 3. Synthetic `ACTION_DOWN` -> `ACTION_MOVE` -> `ACTION_UP` with `TOOL_TYPE_FINGER` on
 *    `SOURCE_TOUCHPAD` / `SOURCE_MOUSE`
 * 4. Standard `ACTION_SCROLL` (`PointerEventType.Scroll`)
 *
 * These guards ensure mouse-primary drag-out and blank-area marquee selection ONLY activate on
 * real primary-button presses, trackpad swipes never flip desktop mode off mid-gesture, and
 * unpressed-mouse synthetic trackpad swipes scroll Compose scrollable containers smoothly.
 */
object PointerInputGuards {
    const val CLASSIFICATION_NONE = 0
    const val CLASSIFICATION_TWO_FINGER_SWIPE = 3
    const val CLASSIFICATION_MULTI_FINGER_SWIPE = 4
    const val CLASSIFICATION_PINCH = 5

    const val SOURCE_MOUSE = 0x00002002
    const val SOURCE_MOUSE_RELATIVE = 0x00020004
    const val SOURCE_TOUCHPAD = 0x00100008

    private const val DIAGNOSTIC_THROTTLE_MS = 10_000L

    @Volatile
    private var lastDiagnosticLogMs: Long = 0L

    fun isTrackpadClassification(classification: Int): Boolean =
        classification == CLASSIFICATION_TWO_FINGER_SWIPE ||
            classification == CLASSIFICATION_MULTI_FINGER_SWIPE ||
            classification == CLASSIFICATION_PINCH

    fun isFromTrackpadOrMouseSource(source: Int): Boolean {
        if (source == 0) return false
        return (source and SOURCE_TOUCHPAD) == SOURCE_TOUCHPAD ||
            (source and SOURCE_MOUSE) == SOURCE_MOUSE ||
            (source and SOURCE_MOUSE_RELATIVE) == SOURCE_MOUSE_RELATIVE
    }

    /**
     * Pure JVM-testable guard deciding whether a pointer press may start a desktop primary-button
     * drag (file row drag-out or blank-area marquee rectangle).
     *
     * - Mouse pointers MUST have the physical primary button pressed (`primaryPressed == true`)
     *   and must NOT be a trackpad swipe/pinch classification.
     * - Stylus pointers do not set `BUTTON_PRIMARY` on nib contact, so they are allowed unless a
     *   secondary/tertiary button or trackpad classification is active.
     */
    fun shouldStartMouseOrStylusPrimaryDrag(
        isMouse: Boolean,
        isStylus: Boolean,
        isPressEvent: Boolean,
        primaryPressed: Boolean,
        secondaryPressed: Boolean,
        tertiaryPressed: Boolean,
        motionClassification: Int = CLASSIFICATION_NONE,
    ): Boolean {
        if (!isPressEvent) return false
        if (isTrackpadClassification(motionClassification)) return false
        if (secondaryPressed || tertiaryPressed) return false
        return when {
            isMouse -> primaryPressed
            isStylus -> true
            else -> false
        }
    }

    /**
     * Pure JVM-testable guard detecting OEM/legacy trackpad two-finger swipe emulation that arrives
     * as a Mouse `Press`/`Move` sequence with ZERO mouse buttons pressed (`anyPressed == false`).
     *
     * Note: When `motionClassification` is already `CLASSIFICATION_TWO_FINGER_SWIPE`, Compose
     * Foundation's built-in `TrackpadScrollingLogic` handles the gesture natively as Pan events,
     * so this returns `false` to prevent double-scrolling.
     */
    fun isUnpressedMouseTrackpadScroll(
        isMouse: Boolean,
        isPressEvent: Boolean,
        anyPressed: Boolean,
        motionClassification: Int = CLASSIFICATION_NONE,
    ): Boolean {
        if (!isMouse || !isPressEvent) return false
        if (anyPressed) return false
        if (isTrackpadClassification(motionClassification)) return false
        return true
    }

    /**
     * Pure JVM-testable guard deciding whether a touch press should switch AUTO interaction mode
     * from Desktop to Touch. Touchpad fake-finger events on `SOURCE_TOUCHPAD`/`SOURCE_MOUSE` or
     * trackpad swipe classifications MUST NOT kick the app out of Desktop mode mid-scroll.
     */
    fun shouldSwitchToTouchInteraction(
        isTouch: Boolean,
        isPressEvent: Boolean,
        motionSource: Int = 0,
        motionClassification: Int = CLASSIFICATION_NONE,
    ): Boolean {
        if (!isTouch || !isPressEvent) return false
        if (isTrackpadClassification(motionClassification)) return false
        if (isFromTrackpadOrMouseSource(motionSource)) return false
        return true
    }

    fun shouldStartMouseOrStylusPrimaryDrag(
        pointerType: PointerType,
        event: PointerEvent,
    ): Boolean = shouldStartMouseOrStylusPrimaryDrag(
        isMouse = pointerType == PointerType.Mouse,
        isStylus = pointerType == PointerType.Stylus,
        isPressEvent = event.type == PointerEventType.Press,
        primaryPressed = event.buttons.isPrimaryPressed,
        secondaryPressed = event.buttons.isSecondaryPressed,
        tertiaryPressed = event.buttons.isTertiaryPressed,
        motionClassification = event.classification,
    )

    fun isUnpressedMouseTrackpadScroll(
        pointerType: PointerType,
        event: PointerEvent,
    ): Boolean = isUnpressedMouseTrackpadScroll(
        isMouse = pointerType == PointerType.Mouse,
        isPressEvent = event.type == PointerEventType.Press,
        anyPressed = event.buttons.areAnyPressed,
        motionClassification = event.classification,
    )

    fun shouldSwitchToTouchInteraction(
        pointerType: PointerType,
        event: PointerEvent,
    ): Boolean = shouldSwitchToTouchInteraction(
        isTouch = pointerType == PointerType.Touch,
        isPressEvent = event.type == PointerEventType.Press,
        motionSource = event.motionEvent?.source ?: 0,
        motionClassification = event.classification,
    )

    /**
     * Records a throttled (at most once per 10s), zero-PII pointer telemetry line to the in-app
     * diagnostic log whenever a touchpad scroll/swipe pattern is observed, aiding field diagnosis
     * across OEM tablet ROMs without impacting scroll framerate.
     */
    fun maybeRecordTrackpadTelemetry(
        pointerType: PointerType,
        event: PointerEvent,
    ) {
        val motion = event.motionEvent ?: return
        val source = motion.source
        val classification = event.classification
        val interesting = isTrackpadClassification(classification) ||
            isUnpressedMouseTrackpadScroll(pointerType, event) ||
            ((source and SOURCE_TOUCHPAD) == SOURCE_TOUCHPAD &&
                (event.type == PointerEventType.Press || event.type == PointerEventType.Scroll))
        if (!interesting) return
        val now = System.currentTimeMillis()
        if (now - lastDiagnosticLogMs < DIAGNOSTIC_THROTTLE_MS) return
        lastDiagnosticLogMs = now
        DiagnosticsLogStore.shared.record(
            category = "INPUT_TRACKPAD",
            stage = "pointer",
            level = DiagnosticLevel.INFO,
            message = "type=$pointerType ev=${event.type} src=0x${source.toString(16)} " +
                "btn=0x${motion.buttonState.toString(16)} cls=$classification",
        )
    }
}

/**
 * Bridges OEM trackpad two-finger swipe gestures that arrive as unpressed `PointerType.Mouse`
 * `Press`/`Move`/`Release` streams (where Compose's `ScrollableNode` skips `PointerType.Mouse`
 * drag handling because `CanDragCalculation` excludes Mouse) directly into [scrollableState]
 * with natural direction and momentum fling.
 *
 * Stationary taps (`|dy| <= touchSlop`) are never consumed so trackpad tap-to-click continues to
 * work normally, and real mouse button presses (`buttons.areAnyPressed`) are completely ignored.
 */
private class ActiveFlingHolder(var job: Job? = null)

@Composable
fun Modifier.trackpadUnpressedMouseScroll(
    scrollableState: ScrollableState,
): Modifier {
    val flingBehavior = ScrollableDefaults.flingBehavior()
    val scope = rememberCoroutineScope()
    val flingHolder = remember(scrollableState) { ActiveFlingHolder() }

    return this.pointerInput(scrollableState) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!PointerInputGuards.isUnpressedMouseTrackpadScroll(down.type, currentEvent)) {
                return@awaitEachGesture
            }
            PointerInputGuards.maybeRecordTrackpadTelemetry(down.type, currentEvent)
            flingHolder.job?.cancel()

            val touchSlop = viewConfiguration.touchSlop
            val velocityTracker = VelocityTracker()
            velocityTracker.addPosition(down.uptimeMillis, down.position)

            var prevY = down.position.y
            var accumDy = 0f
            var scrolling = false

            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    if (scrolling) {
                        change.consume()
                        val velocityY = velocityTracker.calculateVelocity().y
                        if (abs(velocityY) > 60f) {
                            flingHolder.job = scope.launch {
                                scrollableState.scroll {
                                    with(flingBehavior) {
                                        performFling(-velocityY)
                                    }
                                }
                            }
                        }
                    }
                    break
                }
                if (event.buttons.areAnyPressed) {
                    break
                }

                val curY = change.position.y
                val dy = curY - prevY
                prevY = curY
                velocityTracker.addPosition(change.uptimeMillis, change.position)

                if (!scrolling) {
                    accumDy += dy
                    if (abs(accumDy) > touchSlop) {
                        scrolling = true
                        change.consume()
                        scrollableState.dispatchRawDelta(-accumDy)
                    }
                } else if (dy != 0f) {
                    change.consume()
                    scrollableState.dispatchRawDelta(-dy)
                }
            }
        }
    }
}
