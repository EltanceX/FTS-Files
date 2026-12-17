package io.github.eltancex.ftsfilemanager.ui.explorer

import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.settings.PaneLayoutBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class V16Step1TrackpadAndSidebarResizeTest {

    @Test
    fun unpressedMousePressDoesNotStartPrimaryDragAndTriggersTrackpadBridge() {
        val allowPrimaryDrag = PointerInputGuards.shouldStartMouseOrStylusPrimaryDrag(
            isMouse = true,
            isStylus = false,
            isPressEvent = true,
            primaryPressed = false,
            secondaryPressed = false,
            tertiaryPressed = false,
            motionClassification = PointerInputGuards.CLASSIFICATION_NONE,
        )
        assertFalse("Unpressed mouse press (buttonState=0) must NOT start drag/marquee", allowPrimaryDrag)

        val shouldBridgeScroll = PointerInputGuards.isUnpressedMouseTrackpadScroll(
            isMouse = true,
            isPressEvent = true,
            anyPressed = false,
            motionClassification = PointerInputGuards.CLASSIFICATION_NONE,
        )
        assertTrue("Unpressed mouse press must bridge to scrollableState", shouldBridgeScroll)
    }

    @Test
    fun primaryMouseButtonPressStartsDragAndDoesNotTriggerTrackpadBridge() {
        val allowPrimaryDrag = PointerInputGuards.shouldStartMouseOrStylusPrimaryDrag(
            isMouse = true,
            isStylus = false,
            isPressEvent = true,
            primaryPressed = true,
            secondaryPressed = false,
            tertiaryPressed = false,
            motionClassification = PointerInputGuards.CLASSIFICATION_NONE,
        )
        assertTrue("Real mouse left-button drag must still work", allowPrimaryDrag)

        val shouldBridgeScroll = PointerInputGuards.isUnpressedMouseTrackpadScroll(
            isMouse = true,
            isPressEvent = true,
            anyPressed = true,
            motionClassification = PointerInputGuards.CLASSIFICATION_NONE,
        )
        assertFalse("Real mouse button press must never trigger trackpad scroll bridge", shouldBridgeScroll)
    }

    @Test
    fun twoFingerSwipeClassificationNeverStartsDragOrDoubleScrolls() {
        val allowPrimaryDrag = PointerInputGuards.shouldStartMouseOrStylusPrimaryDrag(
            isMouse = true,
            isStylus = false,
            isPressEvent = true,
            primaryPressed = true,
            secondaryPressed = false,
            tertiaryPressed = false,
            motionClassification = PointerInputGuards.CLASSIFICATION_TWO_FINGER_SWIPE,
        )
        assertFalse("CLASSIFICATION_TWO_FINGER_SWIPE must never start primary drag", allowPrimaryDrag)

        val shouldBridgeScroll = PointerInputGuards.isUnpressedMouseTrackpadScroll(
            isMouse = true,
            isPressEvent = true,
            anyPressed = false,
            motionClassification = PointerInputGuards.CLASSIFICATION_TWO_FINGER_SWIPE,
        )
        assertFalse(
            "CLASSIFICATION_TWO_FINGER_SWIPE is handled natively by Compose TrackpadScrollingLogic",
            shouldBridgeScroll,
        )
    }

    @Test
    fun stylusNibPressStillPermitsPrimaryDrag() {
        val allowStylusDrag = PointerInputGuards.shouldStartMouseOrStylusPrimaryDrag(
            isMouse = false,
            isStylus = true,
            isPressEvent = true,
            primaryPressed = false,
            secondaryPressed = false,
            tertiaryPressed = false,
        )
        assertTrue("Stylus nib press without barrel buttons should still allow drag/marquee", allowStylusDrag)

        val shouldBridge = PointerInputGuards.isUnpressedMouseTrackpadScroll(
            isMouse = false,
            isPressEvent = true,
            anyPressed = false,
        )
        assertFalse(shouldBridge)
    }

    @Test
    fun touchpadFakeFingerPressDoesNotKickDesktopModeToTouch() {
        assertFalse(
            "SOURCE_TOUCHPAD finger press must keep desktop mode active",
            PointerInputGuards.shouldSwitchToTouchInteraction(
                isTouch = true,
                isPressEvent = true,
                motionSource = PointerInputGuards.SOURCE_TOUCHPAD,
                motionClassification = PointerInputGuards.CLASSIFICATION_NONE,
            ),
        )
        assertFalse(
            "SOURCE_MOUSE finger press must keep desktop mode active",
            PointerInputGuards.shouldSwitchToTouchInteraction(
                isTouch = true,
                isPressEvent = true,
                motionSource = PointerInputGuards.SOURCE_MOUSE,
                motionClassification = PointerInputGuards.CLASSIFICATION_NONE,
            ),
        )
        assertFalse(
            "CLASSIFICATION_TWO_FINGER_SWIPE must keep desktop mode active",
            PointerInputGuards.shouldSwitchToTouchInteraction(
                isTouch = true,
                isPressEvent = true,
                motionSource = 0x1002, // SOURCE_TOUCHSCREEN
                motionClassification = PointerInputGuards.CLASSIFICATION_TWO_FINGER_SWIPE,
            ),
        )
        assertTrue(
            "Genuine touchscreen tap switches AUTO mode to Touch",
            PointerInputGuards.shouldSwitchToTouchInteraction(
                isTouch = true,
                isPressEvent = true,
                motionSource = 0x1002, // SOURCE_TOUCHSCREEN
                motionClassification = PointerInputGuards.CLASSIFICATION_NONE,
            ),
        )
    }

    @Test
    fun paneLayoutBoundsClampsAndProtectsCenterViewport() {
        assertEquals(PaneLayoutBounds.MIN_LEFT_SIDEBAR_DP, PaneLayoutBounds.clampLeftSidebarWidth(40f), 0.01f)
        assertEquals(PaneLayoutBounds.MAX_LEFT_SIDEBAR_DP, PaneLayoutBounds.clampLeftSidebarWidth(900f), 0.01f)
        assertEquals(PaneLayoutBounds.MIN_DETAILS_PANE_DP, PaneLayoutBounds.clampDetailsPaneWidth(100f), 0.01f)
        assertEquals(PaneLayoutBounds.MAX_DETAILS_PANE_DP, PaneLayoutBounds.clampDetailsPaneWidth(800f), 0.01f)

        // Wide tablet (1280 dp) honors preferred dragged widths verbatim
        val (wideLeft, wideRight) = PaneLayoutBounds.resolveEffectiveWidths(
            workspaceWidthDp = 1280f,
            showLeft = true,
            showRight = true,
            isPreviewMode = false,
            preferredLeftDp = 300f,
            preferredRightDp = 420f,
        )
        assertEquals(300f, wideLeft, 0.01f)
        assertEquals(420f, wideRight, 0.01f)

        // Narrow window (860 dp) shrinks sidebars to guarantee center >= 320 dp
        val (narrowLeft, narrowRight) = PaneLayoutBounds.resolveEffectiveWidths(
            workspaceWidthDp = 860f,
            showLeft = true,
            showRight = true,
            isPreviewMode = false,
            preferredLeftDp = 360f,
            preferredRightDp = 480f,
        )
        val remainingCenter = 860f - narrowLeft - narrowRight - (2 * PaneLayoutBounds.SPLITTER_HANDLE_DP)
        assertTrue("Center viewport must retain >= 320 dp, got $remainingCenter", remainingCenter >= 319.9f)

        // Preview mode permits wider right pane up to 58% of workspace width
        val (_, previewRight) = PaneLayoutBounds.resolveEffectiveWidths(
            workspaceWidthDp = 1200f,
            showLeft = true,
            showRight = true,
            isPreviewMode = true,
            preferredLeftDp = 216f,
            preferredRightDp = 640f,
        )
        assertTrue("Preview pane should expand wider than Details max (520 dp), got $previewRight", previewRight > 520f)
    }

    @Test
    fun settingsRepositoryPersistsClampsAndResetsSidebarWidths() {
        val dir = Files.createTempDirectory("fts_v16_step1_settings").toFile()
        try {
            val repo1 = AppSettingsRepository(dir)
            assertEquals(PaneLayoutBounds.DEFAULT_LEFT_SIDEBAR_DP, repo1.current.leftSidebarWidthDp, 0.01f)
            assertEquals(PaneLayoutBounds.DEFAULT_DETAILS_PANE_DP, repo1.current.detailsPaneWidthDp, 0.01f)
            assertEquals(PaneLayoutBounds.DEFAULT_PREVIEW_PANE_DP, repo1.current.previewPaneWidthDp, 0.01f)

            repo1.update {
                it.copy(
                    leftSidebarWidthDp = 288f,
                    detailsPaneWidthDp = 376f,
                    previewPaneWidthDp = 512f,
                )
            }

            val repo2 = AppSettingsRepository(dir)
            assertEquals(288f, repo2.current.leftSidebarWidthDp, 0.01f)
            assertEquals(376f, repo2.current.detailsPaneWidthDp, 0.01f)
            assertEquals(512f, repo2.current.previewPaneWidthDp, 0.01f)

            // Out-of-bounds corrupted JSON must be clamped safely on load
            File(dir, "fts_settings.json").writeText(
                """{"leftSidebarWidthDp":9999,"detailsPaneWidthDp":10,"previewPaneWidthDp":9999}""",
            )
            val repo3 = AppSettingsRepository(dir)
            assertEquals(PaneLayoutBounds.MAX_LEFT_SIDEBAR_DP, repo3.current.leftSidebarWidthDp, 0.01f)
            assertEquals(PaneLayoutBounds.MIN_DETAILS_PANE_DP, repo3.current.detailsPaneWidthDp, 0.01f)
            assertEquals(PaneLayoutBounds.MAX_PREVIEW_PANE_DP, repo3.current.previewPaneWidthDp, 0.01f)

            repo3.resetDefaults()
            assertEquals(AppSettings().leftSidebarWidthDp, repo3.current.leftSidebarWidthDp, 0.01f)
            assertEquals(AppSettings().detailsPaneWidthDp, repo3.current.detailsPaneWidthDp, 0.01f)
            assertEquals(AppSettings().previewPaneWidthDp, repo3.current.previewPaneWidthDp, 0.01f)
        } finally {
            dir.deleteRecursively()
        }
    }
}
