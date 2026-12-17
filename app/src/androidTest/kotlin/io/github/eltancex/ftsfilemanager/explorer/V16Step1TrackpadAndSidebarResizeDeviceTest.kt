package io.github.eltancex.ftsfilemanager.explorer

import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.settings.PaneLayoutBounds
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class V16Step1TrackpadAndSidebarResizeDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var launchedActivity: MainActivity? = null
    private var tempScrollDir: File? = null
    private var savedLeftDp: Float? = null
    private var savedDetailsDp: Float? = null

    private fun launchActivity(
        useMock: Boolean = false,
        initialPath: String? = null,
    ): MainActivity {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>()
                .forEach { it.finish() }
        }
        SystemClock.sleep(150)

        val component = "${instrumentation.targetContext.packageName}/${MainActivity::class.java.name}"
        val userId = Process.myUid() / 100_000
        val extras = buildString {
            if (useMock) append(" --ez ${MainActivity.EXTRA_USE_MOCK_VFS} true")
            if (!initialPath.isNullOrBlank()) append(" --es ${MainActivity.EXTRA_INITIAL_PATH} $initialPath")
        }
        val out = ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(
                "am start -W --user $userId --activity-clear-task$extras -n $component",
            ),
        ).bufferedReader().use { it.readText() }
        check(out.lineSequence().any { it.trim() == "Status: ok" }) { "Launch failed: $out" }

        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            var found: MainActivity? = null
            instrumentation.runOnMainSync {
                val candidate = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>()
                    .firstOrNull { !it.isFinishing && it.hasWindowFocus() }
                if (candidate != null) {
                    candidate.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    found = candidate
                }
            }
            if (found != null) {
                launchedActivity = found
                composeRule.waitForIdle()
                return found
            }
            SystemClock.sleep(40)
        }
        error("MainActivity did not acquire foreground focus within timeout")
    }

    @After
    fun tearDown() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        if (savedLeftDp != null || savedDetailsDp != null) {
            val left = savedLeftDp ?: PaneLayoutBounds.DEFAULT_LEFT_SIDEBAR_DP
            val details = savedDetailsDp ?: PaneLayoutBounds.DEFAULT_DETAILS_PANE_DP
            AppSettingsRepository.getShared(ctx).update {
                it.copy(leftSidebarWidthDp = left, detailsPaneWidthDp = details)
            }
        }
        tempScrollDir?.deleteRecursively()
        tempScrollDir = null
        val act = launchedActivity ?: return
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            if (!act.isFinishing) act.finish()
        }
        launchedActivity = null
    }

    private fun obtainTrackpadMouseEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float,
    ): MotionEvent {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_MOUSE
            },
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 1.0f
                size = 1.0f
            },
        )
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            props,
            coords,
            0, // metaState
            0, // buttonState == 0 (unpressed trackpad two-finger swipe emulation)
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_MOUSE or InputDevice.SOURCE_TOUCHPAD,
            0,
        )
    }

    @Test
    fun unpressedMouseTrackpadSwipeScrollsLongDirectoryWithoutHijacking() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val downloadRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(downloadRoot, "fts_v16_step1_trackpad_scroll_test").apply {
            deleteRecursively()
            mkdirs()
        }
        tempScrollDir = dir
        for (i in 0 until 80) {
            File(dir, "trackpad_item_%02d.txt".format(i)).writeText("line $i")
        }

        val activity = launchActivity(useMock = false, initialPath = dir.absolutePath)
        composeRule.waitUntil(timeoutMillis = 6_000L) {
            composeRule.onAllNodesWithTag("entry_row_trackpad_item_00.txt").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("entry_row_trackpad_item_00.txt").assertIsDisplayed()

        // Resolve viewport center coordinates in window pixels
        val viewportRect = composeRule.onNodeWithTag("viewport_marquee_surface")
            .fetchSemanticsNode().boundsInWindow
        val startX = viewportRect.left + viewportRect.width * 0.45f
        val startY = viewportRect.top + viewportRect.height * 0.78f
        val endY = viewportRect.top + viewportRect.height * 0.14f

        val item00Before = composeRule.onNodeWithTag("entry_row_trackpad_item_00.txt")
            .fetchSemanticsNode().boundsInWindow

        fun findComposeRoot(v: android.view.View): android.view.View? {
            if (v.javaClass.name.contains("AndroidComposeView")) return v
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) {
                    findComposeRoot(v.getChildAt(i))?.let { return it }
                }
            }
            return null
        }

        // Convert window coords to AndroidComposeView local coords
        var targetView: android.view.View = activity.window.decorView
        val loc = IntArray(2)
        instrumentation.runOnMainSync {
            targetView = findComposeRoot(activity.window.decorView) ?: activity.window.decorView
            targetView.getLocationInWindow(loc)
        }
        val localX = startX - loc[0]
        val localStartY = startY - loc[1]
        val localEndY = endY - loc[1]

        // 1. Hover mouse cursor over list to put AUTO mode into Desktop interaction (where old bug lived)
        val hoverTime = SystemClock.uptimeMillis()
        instrumentation.runOnMainSync {
            val hover = obtainTrackpadMouseEvent(hoverTime, hoverTime, MotionEvent.ACTION_HOVER_MOVE, localX, localStartY)
            targetView.dispatchGenericMotionEvent(hover)
            hover.recycle()
        }
        composeRule.waitForIdle()

        // 2. Dispatch OEM trackpad two-finger upward swipe (TOOL_TYPE_MOUSE, buttonState == 0)
        val downTime = SystemClock.uptimeMillis()
        val steps = 18
        var dispatchResults = 0
        for (step in 0..steps) {
            val t = step.toFloat() / steps.toFloat()
            val curY = localStartY + (localEndY - localStartY) * t
            val action = when (step) {
                0 -> MotionEvent.ACTION_DOWN
                steps -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val evTime = downTime + step * 12L
            instrumentation.runOnMainSync {
                val ev = obtainTrackpadMouseEvent(downTime, evTime, action, localX, curY)
                if (targetView.dispatchTouchEvent(ev)) dispatchResults++
                ev.recycle()
            }
            SystemClock.sleep(10)
        }
        composeRule.waitForIdle()
        SystemClock.sleep(300)
        composeRule.waitForIdle()

        // Verify the list genuinely scrolled down past trackpad_item_00.txt!
        val afterNodes = composeRule.onAllNodesWithTag("entry_row_trackpad_item_00.txt").fetchSemanticsNodes()
        val diagSummary = io.github.eltancex.ftsfilemanager.diagnostics.DiagnosticsLogStore.shared
            .snapshotEvents().takeLast(5).joinToString(" | ") { "${it.category}:${it.message}" }
        assertTrue(
            "Expected unpressed-mouse trackpad upward swipe to scroll list past trackpad_item_00.txt " +
                "(beforeTop=${item00Before.top}, afterTop=${afterNodes.firstOrNull()?.boundsInWindow?.top}, " +
                "vp=$viewportRect, target=${targetView.javaClass.simpleName}@(${loc[0]},${loc[1]}), " +
                "dispatched=$dispatchResults, diag=$diagSummary)",
            afterNodes.isEmpty() || afterNodes.first().boundsInWindow.top < item00Before.top - 120f,
        )
    }

    @Test
    fun leftAndRightSidebarSplittersResizePersistAndDoubleTapReset() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = AppSettingsRepository.getShared(ctx)
        savedLeftDp = repo.current.leftSidebarWidthDp
        savedDetailsDp = repo.current.detailsPaneWidthDp
        repo.update {
            it.copy(
                leftSidebarWidthDp = PaneLayoutBounds.DEFAULT_LEFT_SIDEBAR_DP,
                detailsPaneWidthDp = PaneLayoutBounds.DEFAULT_DETAILS_PANE_DP,
            )
        }

        launchActivity(useMock = false)
        composeRule.onNodeWithTag("left_sidebar_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("left_sidebar_resize_handle").assertIsDisplayed()
        composeRule.onNodeWithTag("details_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("right_sidebar_resize_handle").assertIsDisplayed()

        val initialLeftW = composeRule.onNodeWithTag("left_sidebar_pane").getUnclippedBoundsInRoot().width.value
        val initialRightW = composeRule.onNodeWithTag("details_pane").getUnclippedBoundsInRoot().width.value

        // Drag left handle rightward to widen left sidebar
        composeRule.onNodeWithTag("left_sidebar_resize_handle").performTouchInput {
            swipeRight(startX = centerX, endX = centerX + 260f, durationMillis = 250)
        }
        composeRule.waitForIdle()

        // Drag right handle leftward to widen right details pane
        composeRule.onNodeWithTag("right_sidebar_resize_handle").performTouchInput {
            swipeLeft(startX = centerX, endX = centerX - 240f, durationMillis = 250)
        }
        composeRule.waitForIdle()

        val resizedLeftW = composeRule.onNodeWithTag("left_sidebar_pane").getUnclippedBoundsInRoot().width.value
        val resizedRightW = composeRule.onNodeWithTag("details_pane").getUnclippedBoundsInRoot().width.value
        assertTrue(
            "Left sidebar width should grow after rightward drag: $initialLeftW -> $resizedLeftW",
            resizedLeftW > initialLeftW + 30f,
        )
        assertTrue(
            "Right details pane width should grow after leftward drag: $initialRightW -> $resizedRightW",
            resizedRightW > initialRightW + 30f,
        )

        // Relaunch activity and confirm persisted sidebar widths survive restart
        launchActivity(useMock = false)
        val restoredLeftW = composeRule.onNodeWithTag("left_sidebar_pane").getUnclippedBoundsInRoot().width.value
        val restoredRightW = composeRule.onNodeWithTag("details_pane").getUnclippedBoundsInRoot().width.value
        assertTrue(
            "Persisted left sidebar width should match after restart ($resizedLeftW vs $restoredLeftW)",
            abs(restoredLeftW - resizedLeftW) < 8f,
        )
        assertTrue(
            "Persisted right sidebar width should match after restart ($resizedRightW vs $restoredRightW)",
            abs(restoredRightW - resizedRightW) < 8f,
        )

        // Double-tap both handles to snap back to defaults
        composeRule.onNodeWithTag("left_sidebar_resize_handle").performTouchInput {
            doubleClick(Offset(centerX, centerY))
        }
        composeRule.onNodeWithTag("right_sidebar_resize_handle").performTouchInput {
            doubleClick(Offset(centerX, centerY))
        }
        composeRule.waitForIdle()

        val resetLeftW = composeRule.onNodeWithTag("left_sidebar_pane").getUnclippedBoundsInRoot().width.value
        val resetRightW = composeRule.onNodeWithTag("details_pane").getUnclippedBoundsInRoot().width.value
        assertTrue(
            "Double-tap should reset left sidebar to default ~${PaneLayoutBounds.DEFAULT_LEFT_SIDEBAR_DP} dp, got $resetLeftW",
            abs(resetLeftW - PaneLayoutBounds.DEFAULT_LEFT_SIDEBAR_DP) < 6f,
        )
        assertTrue(
            "Double-tap should reset right details pane to default ~${PaneLayoutBounds.DEFAULT_DETAILS_PANE_DP} dp, got $resetRightW",
            abs(resetRightW - PaneLayoutBounds.DEFAULT_DETAILS_PANE_DP) < 6f,
        )
    }
}
