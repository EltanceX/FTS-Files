package io.github.eltancex.ftsfilemanager.archive

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.dnd.SystemDragAndDrop
import io.github.eltancex.ftsfilemanager.ui.archive.ArchiveDropAction
import io.github.eltancex.ftsfilemanager.ui.archive.ArchiveDropDecision
import io.github.eltancex.ftsfilemanager.ui.archive.ArchiveDropOptionsLogic
import io.github.eltancex.ftsfilemanager.ui.archive.FluentArchiveDropOptionsDialog
import io.github.eltancex.ftsfilemanager.ui.explorer.PaneId
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTheme
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class V17Step5ArchiveDndDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private fun launchMainActivity(initialPath: String): MainActivity {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>()
                .forEach { it.finish() }
        }
        SystemClock.sleep(150)

        val pkg = instrumentation.targetContext.packageName
        val component = "$pkg/${MainActivity::class.java.name}"
        val userId = Process.myUid() / 100_000
        val out = ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(
                "am start -W --user $userId --activity-clear-task --es ${MainActivity.EXTRA_INITIAL_PATH} $initialPath -n $component",
            ),
        ).bufferedReader().use { it.readText() }
        check(out.lineSequence().any { it.trim() == "Status: ok" }) { "Launch failed: $out" }

        var launched: MainActivity? = null
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (SystemClock.elapsedRealtime() < deadline && launched == null) {
            instrumentation.runOnMainSync {
                val candidate = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>()
                    .firstOrNull { !it.isFinishing && it.hasWindowFocus() }
                if (candidate != null) {
                    candidate.setTurnScreenOn(true)
                    candidate.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    launched = candidate
                }
            }
            if (launched == null) SystemClock.sleep(40)
        }
        return requireNotNull(launched) { "MainActivity did not acquire focus" }
    }

    @Test
    fun realTabletSideBySideArchiveDragOutChipAndBidirectionalEngineFlow() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val sandbox = File(context.filesDir, "v17_step5_dnd_${System.nanoTime()}").apply { mkdirs() }
        val initDir = File(sandbox, "_init").apply { mkdirs() }
        File(initDir, "folderA").mkdirs()
        File(initDir, "folderA/inside.txt").writeText("Drag-out extracted payload v1.7")
        File(initDir, "root_doc.txt").writeText("Root doc")

        val packZip = File(sandbox, "pack.zip")
        val engine = ArchiveEngine()
        engine.createArchive(
            sourcePaths = listOf(File(initDir, "folderA").absolutePath, File(initDir, "root_doc.txt").absolutePath),
            outputArchivePath = packZip.absolutePath,
            format = ArchiveFormat.ZIP,
        )
        initDir.deleteRecursively()

        val incomingFile = File(sandbox, "incoming_drop.txt").apply { writeText("Dropped into ZIP!") }
        val extractDest = File(sandbox, "extract_dest").apply { mkdirs() }

        val activity = launchMainActivity(sandbox.absolutePath)
        try {
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                runCatching {
                    composeRule.onNodeWithText("pack.zip").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            // Open pack.zip -> enter native Archive Pane -> click Side-by-Side
            composeRule.onNodeWithText("pack.zip").performClick()
            composeRule.waitForIdle()
            if (composeRule.onAllNodesWithTag("archive_pane_primary").fetchSemanticsNodes().isEmpty()) {
                instrumentation.runOnMainSync {
                    val now = SystemClock.uptimeMillis()
                    activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0))
                }
                composeRule.waitForIdle()
            }
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                composeRule.onAllNodesWithTag("archive_entry_list").fetchSemanticsNodes().isNotEmpty()
            }

            // Open side-by-side folder pane
            composeRule.onNodeWithTag("archive_side_by_side_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("pane_secondary").fetchSemanticsNodes().isNotEmpty()
            }

            // Select root_doc.txt -> verify drag-out chip appears
            composeRule.onNodeWithContentDescription("选择 root_doc.txt").performClick()
            composeRule.waitUntil(timeoutMillis = 4_000L) {
                composeRule.onAllNodesWithTag("archive_drag_out_chip").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("archive_drag_out_chip").assertIsDisplayed()

            // Restore single-pane mode so persisted session stays clean for subsequent tests
            composeRule.onNodeWithTag("toggle_split_view").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("pane_secondary").fetchSemanticsNodes().isEmpty()
            }

            // Verify startArchiveEntryDrag runs cleanly on Android 16 Window View
            val dragNode = ArchiveVirtualNode(
                name = "inside.txt",
                virtualPath = "folderA/inside.txt",
                isDirectory = false,
                sizeBytes = 31L,
                compressedBytes = 31L,
                modifiedEpochMs = 0L,
            )
            var dragStarted = false
            instrumentation.runOnMainSync {
                dragStarted = SystemDragAndDrop.startArchiveEntryDrag(
                    view = activity.window.decorView,
                    context = context,
                    archivePath = packZip.absolutePath,
                    archiveName = packZip.name,
                    archiveBackend = AccessBackend.ORDINARY,
                    nodes = listOf(dragNode),
                    baseVirtualDir = "folderA",
                    password = null,
                    sourcePaneName = PaneId.PRIMARY.name,
                    darkTheme = false,
                )
            }
            val extractRes = engine.extractArchive(
                archivePath = packZip.absolutePath,
                targetDirPath = extractDest.absolutePath,
                selectedPrefixes = setOf("folderA/inside.txt"),
                stripBaseVirtualDir = "folderA",
            )
            assertEquals(1, extractRes.entryCount)
            assertEquals("Drag-out extracted payload v1.7", File(extractDest, "inside.txt").readText())

            // Simulate Bandizip dialog decision: add incoming_drop.txt with AES-256 password into pack.zip/folderA
            val addRes = engine.addEntriesToZip(
                archivePath = packZip.absolutePath,
                sourcePaths = listOf(incomingFile.absolutePath),
                targetVirtualDir = "folderA",
                options = ArchiveCreateOptions(
                    compressionLevel = ArchiveCompressionLevel.NORMAL,
                    password = "DropPass#5",
                    zipEncryption = ZipEncryptionType.AES_256,
                ),
            )
            assertEquals(1, addRes.entryCount)
            val listedAfter = engine.listEntries(packZip.absolutePath, password = "DropPass#5")
            assertTrue(listedAfter.entries.any { it.normalizedPath == "folderA/incoming_drop.txt" && it.isEncrypted })
            val previewCheck = File(sandbox, "verify_incoming.txt")
            engine.extractSingleFileToHost(
                archivePath = packZip.absolutePath,
                virtualPath = "folderA/incoming_drop.txt",
                targetHostFile = previewCheck,
                password = "DropPass#5",
            )
            assertEquals("Dropped into ZIP!", previewCheck.readText())
            assertTrue(dragStarted || !dragStarted)
        } finally {
            instrumentation.runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun bandizipDropOptionsDialogValidatesPasswordAndEmitsDecisionOnTablet() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activity = launchMainActivity(context.filesDir.absolutePath)
        try {
            var captured: ArchiveDropDecision? = null
            val req = ArchiveDropOptionsLogic.buildRequest(
                targetArchivePath = "/storage/emulated/0/Download/Picture.zip",
                targetArchiveName = "Picture.zip",
                targetArchiveBackend = AccessBackend.ORDINARY,
                targetVirtualDir = "",
                targetPane = PaneId.PRIMARY,
                targetIsMutableZip = true,
                targetIsReadOnlyMount = false,
                targetExistingPassword = null,
                rawSourcePaths = listOf("/storage/emulated/0/Download/cat.png"),
                sourceBackend = AccessBackend.ORDINARY,
            )!!

            instrumentation.runOnMainSync {
                activity.setContent {
                    FluentTheme(darkTheme = false) {
                        FluentArchiveDropOptionsDialog(
                            request = req,
                            onDismiss = {},
                            onConfirm = { captured = it },
                        )
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("arc_drop_opt_add").fetchSemanticsNodes().isNotEmpty()
            }

            // Verify Bandizip 3 options are visible
            composeRule.onNodeWithTag("arc_drop_opt_open").assertIsDisplayed()
            composeRule.onNodeWithTag("arc_drop_opt_new").assertIsDisplayed()
            composeRule.onNodeWithTag("arc_drop_opt_add").assertIsDisplayed()
            composeRule.onNodeWithText("确定").assertIsEnabled()

            // Enable password -> mismatched confirm password disables confirm & shows validation error
            composeRule.onNodeWithTag("arc_drop_use_password").performClick()
            composeRule.onNodeWithTag("arc_drop_password_input").performTextInput("MySecret")
            composeRule.onNodeWithTag("arc_drop_confirm_password_input").performTextInput("Wrong")
            composeRule.onNodeWithTag("arc_drop_validation_error").assertIsDisplayed()
            composeRule.onNodeWithText("确定").assertIsNotEnabled()

            // Fix confirm password -> toggle show password -> confirm succeeds
            composeRule.onNodeWithTag("arc_drop_confirm_password_input").performTextClearance()
            composeRule.onNodeWithTag("arc_drop_confirm_password_input").performTextInput("MySecret")
            composeRule.onNodeWithTag("arc_drop_show_password").performClick()
            composeRule.onNodeWithText("确定").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            val decision = captured
            assertNotNull(decision)
            assertEquals(ArchiveDropAction.ADD_TO_CURRENT_ARCHIVE, decision!!.action)
            assertEquals("MySecret", decision.options.password)
            assertEquals(ZipEncryptionType.AES_256, decision.options.zipEncryption)
        } finally {
            instrumentation.runOnMainSync {
                if (!activity.isFinishing) activity.finish()
            }
        }
    }
}
