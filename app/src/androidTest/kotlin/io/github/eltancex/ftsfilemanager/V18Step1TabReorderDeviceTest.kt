package io.github.eltancex.ftsfilemanager

import android.app.Activity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class V18Step1TabReorderDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private fun launchMainActivity(): Activity {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val pkg = instrumentation.targetContext.packageName
        val userId = android.os.Process.myUserHandle().hashCode()
        instrumentation.uiAutomation
            .executeShellCommand(
                "am start -W --user $userId --activity-clear-task -n $pkg/$pkg.MainActivity",
            )
            .use { pfd ->
                pfd.fileDescriptor
                java.io.BufferedReader(java.io.FileReader(pfd.fileDescriptor)).readText()
            }
        var found: Activity? = null
        val deadline = System.currentTimeMillis() + 12_000L
        while (found == null && System.currentTimeMillis() < deadline) {
            instrumentation.runOnMainSync {
                val resumed = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                found = resumed.firstOrNull { it is MainActivity }
            }
            if (found == null) Thread.sleep(150L)
        }
        return requireNotNull(found) { "MainActivity did not reach RESUMED" }
    }

    @Test
    fun dragTabHorizontallyReordersPrimaryTabsOnTablet() {
        launchMainActivity()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("tab_add").fetchSemanticsNodes().isNotEmpty()
        }

        // Discover existing tabs before adding one so we can clean up the exact tab we added
        val candidateTags = (1..12).map { "tab_tab-$it" }
        val existingBeforeAdd = candidateTags.filter { tag ->
            composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }.toSet()

        // Ensure at least 2 tabs exist by adding a new tab
        composeRule.onNodeWithTag("tab_add").performClick()
        composeRule.waitForIdle()

        val present = candidateTags.mapNotNull { tag ->
            val node = composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()
            if (node != null) tag to node.boundsInRoot else null
        }.sortedBy { it.second.left }
        val addedTabTag = present.map { it.first }.firstOrNull { it !in existingBeforeAdd }

        assertTrue("Expected at least 2 tabs, found ${present.size}", present.size >= 2)
        val leftTag = present[0].first
        val rightTag = present[1].first
        val leftBoundsBefore = present[0].second
        val rightBoundsBefore = present[1].second
        assertTrue(leftBoundsBefore.left < rightBoundsBefore.left)

        try {
            // Activate the leftmost tab first so immediate touch drag works even when 8+ tabs overflow
            composeRule.onNodeWithTag(leftTag).performClick()
            composeRule.waitForIdle()

            // Drag the leftmost tab right past 55% of the second tab to swap their positions
            val singleTabSpanPx = rightBoundsBefore.left - leftBoundsBefore.left
            val dragDistancePx = singleTabSpanPx * 0.78f
            composeRule.onNodeWithTag(leftTag).performTouchInput {
                down(center)
                val steps = 14
                for (step in 1..steps) {
                    val dx = dragDistancePx * (step.toFloat() / steps)
                    moveTo(Offset(center.x + dx, center.y), delayMillis = 16L)
                }
                up()
            }
            composeRule.waitForIdle()

            val leftBoundsAfter = composeRule.onNodeWithTag(leftTag).fetchSemanticsNode().boundsInRoot
            val rightBoundsAfter = composeRule.onNodeWithTag(rightTag).fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected $leftTag (left=${leftBoundsAfter.left}) to move right of $rightTag (left=${rightBoundsAfter.left})",
                leftBoundsAfter.left > rightBoundsAfter.left,
            )

            // Drag it back left into index 0 so we verify both directions including first-slot boundary
            composeRule.onNodeWithTag(leftTag).performTouchInput {
                down(center)
                val steps = 14
                for (step in 1..steps) {
                    val dx = -dragDistancePx * (step.toFloat() / steps)
                    moveTo(Offset(center.x + dx, center.y), delayMillis = 16L)
                }
                up()
            }
            composeRule.waitForIdle()

            val leftRestored = composeRule.onNodeWithTag(leftTag).fetchSemanticsNode().boundsInRoot
            val rightRestored = composeRule.onNodeWithTag(rightTag).fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected $leftTag to return left of $rightTag " +
                    "(before: L=$leftBoundsBefore R=$rightBoundsBefore, " +
                    "after: L=$leftBoundsAfter R=$rightBoundsAfter, " +
                    "restored: L=$leftRestored R=$rightRestored)",
                leftRestored.left < rightRestored.left,
            )
        } finally {
            if (addedTabTag != null) {
                val closeTag = "tab_close_${addedTabTag.removePrefix("tab_")}"
                if (composeRule.onAllNodesWithTag(closeTag).fetchSemanticsNodes().isNotEmpty()) {
                    composeRule.onNodeWithTag(closeTag).performClick()
                    composeRule.waitForIdle()
                }
            }
        }
    }
}
