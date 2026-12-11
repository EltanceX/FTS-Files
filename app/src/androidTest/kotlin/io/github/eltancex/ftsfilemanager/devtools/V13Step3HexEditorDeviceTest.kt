package io.github.eltancex.ftsfilemanager.devtools

import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.eltancex.ftsfilemanager.MainActivity
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.privileged.BackendAwareOpsProvider
import io.github.eltancex.ftsfilemanager.privileged.ConnectionPhase
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets

@RunWith(AndroidJUnit4::class)
class V13Step3HexEditorDeviceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun patches52MiBSparseBinaryInPlacePreservingInodeAndMode() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "v13_step3_large_hex_${System.nanoTime()}").apply { mkdirs() }
        val file = File(dir, "sparse_52m.bin")
        try {
            val totalSize = 52L * 1024L * 1024L
            val midOffset = 30L * 1024L * 1024L + 123L
            RandomAccessFile(file, "rw").use { raf ->
                raf.setLength(totalSize)
                raf.seek(0L)
                raf.write(byteArrayOf(0x7F, 0x45, 0x4C, 0x46))
                raf.seek(midOffset)
                raf.write("FTS-MID-52M".toByteArray(StandardCharsets.US_ASCII))
                raf.seek(totalSize - 4L)
                raf.write(byteArrayOf(0x11, 0x22, 0x33, 0x44))
            }
            Os.chmod(file.absolutePath, 0b110_100_000) // 0640
            val beforeStat = Os.lstat(file.absolutePath)
            val beforeMode = beforeStat.st_mode and 0b111_111_111

            val ops = DefaultPosixOpsAdapter()
            // 1. O(1) window open at 30 MiB
            val midSlice = PagedFileReader.readWindow(file.absolutePath, midOffset, 4096, ops)
            assertEquals(totalSize, midSlice.totalBytes)
            assertEquals("FTS-MID-52M", String(midSlice.bytes, 0, 11, StandardCharsets.US_ASCII))

            // 2. Streaming search locates marker at 30 MiB without OOM
            val pattern = "FTS-MID-52M".toByteArray(StandardCharsets.US_ASCII)
            val found = HexPatternSearcher.searchNext(
                path = file.absolutePath,
                totalBytes = totalSize,
                fromOffset = 29L * 1024L * 1024L,
                pattern = pattern,
                ops = ops,
            )
            assertEquals(midOffset, found?.offset)

            // 3. In-place sparse patch at head + 30 MiB + tail
            val session = HexEditSession(file.absolutePath, totalSize)
            session.writeByte(0L, 0xAA.toByte(), 0x7F)
            session.writeByte(midOffset + 4L, 'P'.code.toByte(), 'M'.code.toByte()) // MID -> PID
            session.writeByte(totalSize - 1L, 0x99.toByte(), 0x44)

            val saved = HexFileSaver.saveInPlace(session, isReadOnlyMount = false, ops = ops)
            assertTrue("52MiB in-place save failed: ${saved.exceptionOrNull()}", saved.isSuccess)
            assertEquals(totalSize, file.length())

            val afterStat = Os.lstat(file.absolutePath)
            assertEquals("inode must be preserved", beforeStat.st_ino, afterStat.st_ino)
            assertEquals("POSIX mode 0640 must be preserved", beforeMode, afterStat.st_mode and 0b111_111_111)

            // Verify patched disk bytes
            assertEquals(0xAA.toByte(), PagedFileReader.readWindow(file.absolutePath, 0L, 256, ops).bytes[0])
            val patchedMid = PagedFileReader.readWindow(file.absolutePath, midOffset, 256, ops)
            assertEquals("FTS-PID-52M", String(patchedMid.bytes, 0, 11, StandardCharsets.US_ASCII))
            assertEquals(0x99.toByte(), PagedFileReader.readWindow(file.absolutePath, totalSize - 4L, 256, ops).bytes[3])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rootInPlaceHexSavePreservesInodeModeUidGidAndSelinuxContext() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = PrivilegedBackendManager.getShared(context)
        manager.connectRoot()
        var waited = 0
        while (manager.state.value.root.phase == ConnectionPhase.CONNECTING && waited < 20_000) {
            delay(100L)
            waited += 100
        }
        assertEquals(
            "Root should connect cleanly (${manager.state.value.root.message})",
            ConnectionPhase.CONNECTED,
            manager.state.value.root.phase,
        )
        val service = requireNotNull(manager.serviceFor(AccessBackend.ROOT))
        val opsProvider = BackendAwareOpsProvider(manager)
        val rootOps = opsProvider.resolveSingleAdapter(AccessBackend.ROOT)

        val rootTestFile = "/data/local/tmp/fts_v13_step3_hex_root_${System.nanoTime()}.bin"
        try {
            assertEquals(0, service.createEmptyFile(rootTestFile, 0b110_100_000))
            rootOps.openOutputStream(rootTestFile).use { out ->
                out.write(byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08))
                out.flush()
            }
            assertEquals(0, service.chmodEntry(rootTestFile, 0b110_100_000)) // 0640

            val beforeBrief = service.statBrief(rootTestFile)
            val beforeSelinux = service.readSelinuxContext(rootTestFile)
            val beforeInode = Os.lstat(rootTestFile).st_ino // /data/local/tmp stat readable or compare via brief/size
            assertEquals(0L, beforeBrief[0])
            assertEquals(8L, beforeBrief[5])

            val session = HexEditSession(rootTestFile, 8L)
            session.writeByte(0L, 0x7F.toByte(), 0x01)
            session.writeByte(1L, 0x45.toByte(), 0x02)
            session.writeByte(7L, 0xFF.toByte(), 0x08)

            val saved = HexFileSaver.saveInPlace(session, isReadOnlyMount = false, ops = rootOps)
            assertTrue("Root in-place Hex save failed: ${saved.exceptionOrNull()}", saved.isSuccess)
            assertEquals(3, saved.getOrThrow().patchedBytes)
            assertEquals(2, saved.getOrThrow().patchRuns)

            val afterBrief = service.statBrief(rootTestFile)
            val afterSelinux = service.readSelinuxContext(rootTestFile)
            val afterInode = Os.lstat(rootTestFile).st_ino
            assertEquals("Root inode must be preserved", beforeInode, afterInode)
            assertEquals("Root mode must be preserved", beforeBrief[2], afterBrief[2])
            assertEquals("Root UID must be preserved", beforeBrief[3], afterBrief[3])
            assertEquals("Root GID must be preserved", beforeBrief[4], afterBrief[4])
            assertEquals("Root file length must be preserved", 8L, afterBrief[5])
            assertEquals("Root SELinux context must be preserved", beforeSelinux, afterSelinux)

            val verifySlice = PagedFileReader.readWindow(rootTestFile, 0L, 256, rootOps)
            assertEquals(0x7F.toByte(), verifySlice.bytes[0])
            assertEquals(0x45.toByte(), verifySlice.bytes[1])
            assertEquals(0x03.toByte(), verifySlice.bytes[2])
            assertEquals(0xFF.toByte(), verifySlice.bytes[7])
        } finally {
            runCatching { service.unlinkSingleEntry(rootTestFile) }
        }
    }

    @Test
    fun hexEditorDialogEditsAndSavesRealBinaryFileFromDetailsPane() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val probeFile = File(context.filesDir, "v13_hex_ui_probe.bin")
        probeFile.writeBytes(byteArrayOf(0x10, 0x20, 0x30, 0x40, 0x41, 0x42, 0x43, 0x44))

        try {
            instrumentation.runOnMainSync {
                ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>()
                    .forEach { it.finish() }
            }
            SystemClock.sleep(150)

            val pkg = context.packageName
            val component = "$pkg/${MainActivity::class.java.name}"
            val userId = Process.myUid() / 100_000
            val out = ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand(
                    "am start -W --user $userId --activity-clear-task -n $component",
                ),
            ).bufferedReader().use { it.readText() }
            check(out.lineSequence().any { it.trim() == "Status: ok" }) { "Launch failed: $out" }

            var launched: MainActivity? = null
            val deadline = SystemClock.elapsedRealtime() + 8_000L
            while (SystemClock.elapsedRealtime() < deadline && launched == null) {
                instrumentation.runOnMainSync {
                    launched = ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<MainActivity>()
                        .firstOrNull()
                    launched?.setTurnScreenOn(true)
                    launched?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                if (launched == null) SystemClock.sleep(80)
            }
            assertNotNull("MainActivity must resume", launched)
            composeRule.waitForIdle()

            // Navigate to 应用私有目录 (context.filesDir) where probeFile lives
            composeRule.waitUntil(timeoutMillis = 6_000L) {
                composeRule.onAllNodesWithTag("nav_tree_app_private").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("nav_tree_app_private").performClick()
            composeRule.waitForIdle()

            composeRule.waitUntil(timeoutMillis = 6_000L) {
                runCatching { composeRule.onNodeWithText("v13_hex_ui_probe.bin").assertIsDisplayed(); true }.getOrDefault(false)
            }
            composeRule.onNodeWithText("v13_hex_ui_probe.bin").performClick()
            composeRule.waitForIdle()

            // Ensure Details Pane is open, then open Hex Editor from Details Pane
            if (composeRule.onAllNodesWithTag("details_open_hex_editor").fetchSemanticsNodes().isEmpty()) {
                if (composeRule.onAllNodesWithTag("cmd_details_pane").fetchSemanticsNodes().isNotEmpty()) {
                    composeRule.onNodeWithTag("cmd_details_pane").performClick()
                    composeRule.waitForIdle()
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("details_open_hex_editor").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("details_open_hex_editor").performClick()
            composeRule.waitForIdle()

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("hex_editor_dialog_root").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("hex_inspector_bar").assertIsDisplayed()

            // Ensure keypad is visible and patch byte 0 from 0x10 -> 0xAB
            if (composeRule.onAllNodesWithTag("hex_key_A").fetchSemanticsNodes().isEmpty()) {
                composeRule.onNodeWithTag("hex_keypad_toggle").performClick()
                composeRule.waitForIdle()
            }
            composeRule.onNodeWithTag("hex_cell_0").performClick()
            composeRule.onNodeWithTag("hex_key_A").performClick()
            composeRule.onNodeWithTag("hex_key_B").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("hex_dirty_badge").assertIsDisplayed()

            // Toggle endianness in Data Inspector
            composeRule.onNodeWithTag("hex_endian_toggle").performClick()
            composeRule.waitForIdle()

            // Save in-place
            composeRule.onNodeWithTag("hex_save_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                probeFile.readBytes().firstOrNull() == 0xAB.toByte()
            }

            val updated = probeFile.readBytes()
            assertEquals(8, updated.size)
            assertEquals(0xAB.toByte(), updated[0])
            assertEquals(0x20.toByte(), updated[1])

            composeRule.onNodeWithTag("hex_close_btn").performClick()
            composeRule.waitForIdle()
        } finally {
            probeFile.delete()
        }
    }

    @Test
    fun hexGridFastFlingMaintainsSmoothFrameBudgetOnDevice() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val probeFile = File(context.filesDir, "v13_hex_fling_bench.bin")
        val payload = ByteArray(64 * 1024) { idx -> (idx * 31 + 17).toByte() }
        probeFile.writeBytes(payload)

        try {
            instrumentation.runOnMainSync {
                ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>()
                    .forEach { it.finish() }
            }
            SystemClock.sleep(150)

            val pkg = context.packageName
            val component = "$pkg/${MainActivity::class.java.name}"
            val userId = Process.myUid() / 100_000
            val out = ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand(
                    "am start -W --user $userId --activity-clear-task -n $component",
                ),
            ).bufferedReader().use { it.readText() }
            check(out.lineSequence().any { it.trim() == "Status: ok" }) { "Launch failed: $out" }

            var launched: MainActivity? = null
            val deadline = SystemClock.elapsedRealtime() + 8_000L
            while (SystemClock.elapsedRealtime() < deadline && launched == null) {
                instrumentation.runOnMainSync {
                    launched = ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<MainActivity>()
                        .firstOrNull()
                    launched?.setTurnScreenOn(true)
                    launched?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                if (launched == null) SystemClock.sleep(80)
            }
            assertNotNull("MainActivity must resume", launched)
            composeRule.waitForIdle()

            composeRule.waitUntil(timeoutMillis = 6_000L) {
                composeRule.onAllNodesWithTag("nav_tree_app_private").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("nav_tree_app_private").performClick()
            composeRule.waitForIdle()

            composeRule.waitUntil(timeoutMillis = 6_000L) {
                runCatching { composeRule.onNodeWithText("v13_hex_fling_bench.bin").assertIsDisplayed(); true }.getOrDefault(false)
            }
            composeRule.onNodeWithText("v13_hex_fling_bench.bin").performClick()
            composeRule.waitForIdle()

            if (composeRule.onAllNodesWithTag("details_open_hex_editor").fetchSemanticsNodes().isEmpty()) {
                if (composeRule.onAllNodesWithTag("cmd_details_pane").fetchSemanticsNodes().isNotEmpty()) {
                    composeRule.onNodeWithTag("cmd_details_pane").performClick()
                    composeRule.waitForIdle()
                }
            }
            composeRule.onNodeWithTag("details_open_hex_editor").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("hex_grid_list").fetchSemanticsNodes().isNotEmpty()
            }
            // Switch to 8 KiB page (512 rows) for heavier scrolling stress
            composeRule.onNodeWithTag("hex_page_size_btn").performClick()
            composeRule.waitForIdle()

            // Compute real screen coordinates of the Hex grid viewport for hardware-level input swipe
            val gridSemantics = composeRule.onNodeWithTag("hex_grid_list").fetchSemanticsNode()
            val rect = gridSemantics.boundsInWindow
            val cx = ((rect.left + rect.right) * 0.5f).toInt()
            val topY = (rect.top + rect.height * 0.22f).toInt()
            val bottomY = (rect.top + rect.height * 0.78f).toInt()

            // Reset gfxinfo counters right before fast hardware fling benchmark
            ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("dumpsys gfxinfo $pkg reset"),
            ).bufferedReader().use { it.readText() }

            repeat(4) {
                ParcelFileDescriptor.AutoCloseInputStream(
                    instrumentation.uiAutomation.executeShellCommand("input touchscreen swipe $cx $bottomY $cx $topY 110"),
                ).bufferedReader().use { it.readText() }
                SystemClock.sleep(320)
                ParcelFileDescriptor.AutoCloseInputStream(
                    instrumentation.uiAutomation.executeShellCommand("input touchscreen swipe $cx $topY $cx $bottomY 110"),
                ).bufferedReader().use { it.readText() }
                SystemClock.sleep(320)
            }
            SystemClock.sleep(350)

            val gfxStats = ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("dumpsys gfxinfo $pkg"),
            ).bufferedReader().use { it.readText() }
            val summaryLines = gfxStats.lineSequence()
                .filter { line ->
                    line.contains("Total frames rendered") ||
                        line.contains("Janky frames:") ||
                        line.contains("50th percentile") ||
                        line.contains("90th percentile") ||
                        line.contains("95th percentile") ||
                        line.contains("99th percentile") ||
                        line.contains("Number ") ||
                        line.contains("HISTOGRAM:")
                }
                .joinToString("\n") { it.trim() }
            android.util.Log.i("FtsHexBench", "GFXINFO:\n$summaryLines")

            val totalFrames = Regex("Total frames rendered:\\s*(\\d+)").find(gfxStats)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val jankyPercent = Regex("Janky frames:\\s*\\d+\\s*\\(([\\d.]+)%\\)").find(gfxStats)?.groupValues?.get(1)?.toDoubleOrNull()
            val p90Ms = Regex("90th percentile:\\s*(\\d+)ms").find(gfxStats)?.groupValues?.get(1)?.toIntOrNull()
            assertTrue("Expected >= 60 rendered frames during fast fling, got $totalFrames ($summaryLines)", totalFrames >= 60)
            assertNotNull("gfxinfo should report janky percent ($summaryLines)", jankyPercent)
            assertNotNull("gfxinfo should report 90th percentile ($summaryLines)", p90Ms)
            assertTrue("Debug build janky rate should stay <= 8.0%, got $jankyPercent% ($summaryLines)", (jankyPercent ?: 100.0) <= 8.0)
            assertTrue("Debug build 90th percentile frame time should stay <= 20ms, got ${p90Ms}ms ($summaryLines)", (p90Ms ?: 999) <= 20)

            composeRule.onNodeWithTag("hex_close_btn").performClick()
            composeRule.waitForIdle()
        } finally {
            probeFile.delete()
        }
    }

    @Test
    fun hexLargeFileContinuousScrollRendersAllRowsWithoutBlanking() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val probeFile = File(context.filesDir, "v13_hex_repro_512k.bin")
        val payload = ByteArray(512 * 1024) { idx -> ((idx * 37 + 13) and 0xFF).toByte() }
        probeFile.writeBytes(payload)

        val dumpScreenshots = InstrumentationRegistry.getArguments().getString("dumpScreenshots") == "true"

        fun countHexViewportInkPixels(rect: androidx.compose.ui.geometry.Rect, dumpName: String? = null): Int {
            val bmp = instrumentation.uiAutomation.takeScreenshot()
            assertNotNull("takeScreenshot must return a Bitmap", bmp)
            try {
                if (dumpScreenshots && dumpName != null) {
                    File(context.cacheDir, "$dumpName.png").outputStream().use { out ->
                        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                    }
                }
                val xStart = (rect.left + rect.width * 0.02f).toInt().coerceIn(0, bmp.width - 1)
                val xEnd = (rect.left + rect.width * 0.45f).toInt().coerceIn(xStart + 1, bmp.width)
                val yStart = (rect.top + rect.height * 0.08f).toInt().coerceIn(0, bmp.height - 1)
                val yEnd = (rect.bottom - rect.height * 0.08f).toInt().coerceIn(yStart + 1, bmp.height)
                // Sample background color from the empty right-side area of the same viewport
                val bgX = (rect.right - rect.width * 0.12f).toInt().coerceIn(0, bmp.width - 1)
                val bgY = (rect.top + rect.height * 0.50f).toInt().coerceIn(0, bmp.height - 1)
                val bg = bmp.getPixel(bgX, bgY)
                val bgR = Color.red(bg)
                val bgG = Color.green(bg)
                val bgB = Color.blue(bg)
                var ink = 0
                var y = yStart
                while (y < yEnd) {
                    var x = xStart
                    while (x < xEnd) {
                        val px = bmp.getPixel(x, y)
                        val diff = kotlin.math.abs(Color.red(px) - bgR) +
                            kotlin.math.abs(Color.green(px) - bgG) +
                            kotlin.math.abs(Color.blue(px) - bgB)
                        if (diff > 45) ink++
                        x += 2
                    }
                    y += 2
                }
                return ink
            } finally {
                bmp.recycle()
            }
        }

        fun viewportLabelText(): String {
            val node = composeRule.onNodeWithTag("hex_viewport_range_label").fetchSemanticsNode()
            return node.config[SemanticsProperties.Text].joinToString("") { it.text }
        }

        try {
            instrumentation.runOnMainSync {
                ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>()
                    .forEach { it.finish() }
            }
            SystemClock.sleep(150)

            val pkg = context.packageName
            val component = "$pkg/${MainActivity::class.java.name}"
            val userId = Process.myUid() / 100_000
            val out = ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand(
                    "am start -W --user $userId --activity-clear-task -n $component",
                ),
            ).bufferedReader().use { it.readText() }
            check(out.lineSequence().any { it.trim() == "Status: ok" }) { "Launch failed: $out" }

            var launched: MainActivity? = null
            val deadline = SystemClock.elapsedRealtime() + 8_000L
            while (SystemClock.elapsedRealtime() < deadline && launched == null) {
                instrumentation.runOnMainSync {
                    launched = ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<MainActivity>()
                        .firstOrNull()
                    launched?.setTurnScreenOn(true)
                    launched?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                if (launched == null) SystemClock.sleep(80)
            }
            assertNotNull("MainActivity must resume", launched)
            composeRule.waitForIdle()

            composeRule.waitUntil(timeoutMillis = 6_000L) {
                composeRule.onAllNodesWithTag("nav_tree_app_private").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("nav_tree_app_private").performClick()
            composeRule.waitForIdle()

            composeRule.waitUntil(timeoutMillis = 6_000L) {
                runCatching { composeRule.onNodeWithText("v13_hex_repro_512k.bin").assertIsDisplayed(); true }.getOrDefault(false)
            }
            composeRule.onNodeWithText("v13_hex_repro_512k.bin").performClick()
            composeRule.waitForIdle()

            if (composeRule.onAllNodesWithTag("details_open_hex_editor").fetchSemanticsNodes().isEmpty()) {
                if (composeRule.onAllNodesWithTag("cmd_details_pane").fetchSemanticsNodes().isNotEmpty()) {
                    composeRule.onNodeWithTag("cmd_details_pane").performClick()
                    composeRule.waitForIdle()
                }
            }
            composeRule.onNodeWithTag("details_open_hex_editor").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("hex_grid_list").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("hex_virtual_scrollbar").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            SystemClock.sleep(250)

            val gridRect = composeRule.onNodeWithTag("hex_grid_list").fetchSemanticsNode().boundsInWindow
            val sbRect = composeRule.onNodeWithTag("hex_virtual_scrollbar").fetchSemanticsNode().boundsInWindow
            val cx = ((gridRect.left + gridRect.right) * 0.5f).toInt()
            val topY = (gridRect.top + gridRect.height * 0.15f).toInt()
            val bottomY = (gridRect.top + gridRect.height * 0.85f).toInt()

            // 1. Initial top render must show crisp glyphs
            val inkInitial = countHexViewportInkPixels(gridRect, "hex_fixed_1_init")
            assertTrue("Initial Hex viewport should render glyphs (ink=$inkInitial)", inkInitial >= 800)

            // 2. Scroll down 6 times continuously
            repeat(6) {
                ParcelFileDescriptor.AutoCloseInputStream(
                    instrumentation.uiAutomation.executeShellCommand("input touchscreen swipe $cx $bottomY $cx $topY 80"),
                ).bufferedReader().use { it.readText() }
                SystemClock.sleep(320)
            }
            SystemClock.sleep(350)
            val labelAfterDown = viewportLabelText()
            val inkAfterDown = countHexViewportInkPixels(gridRect)
            assertTrue("Hex viewport after downward scroll must not be blank (ink=$inkAfterDown, label=$labelAfterDown)", inkAfterDown >= 800)

            // 3. Scroll all the way back UP -> must NEVER be blank (regression guard for RenderNode detachment bug)
            repeat(6) {
                ParcelFileDescriptor.AutoCloseInputStream(
                    instrumentation.uiAutomation.executeShellCommand("input touchscreen swipe $cx $topY $cx $bottomY 80"),
                ).bufferedReader().use { it.readText() }
                SystemClock.sleep(320)
            }
            SystemClock.sleep(350)
            val labelAfterUp = viewportLabelText()
            val inkAfterUp = countHexViewportInkPixels(gridRect, "hex_fixed_3_up")
            assertTrue("Hex viewport after scrolling back UP must not be blank (ink=$inkAfterUp, label=$labelAfterUp)", inkAfterUp >= 800)

            // 4. Scroll DOWN again over previously visited rows -> must NEVER be blank
            repeat(4) {
                ParcelFileDescriptor.AutoCloseInputStream(
                    instrumentation.uiAutomation.executeShellCommand("input touchscreen swipe $cx $bottomY $cx $topY 80"),
                ).bufferedReader().use { it.readText() }
                SystemClock.sleep(320)
            }
            SystemClock.sleep(350)
            val labelAfterDownAgain = viewportLabelText()
            val inkAfterDownAgain = countHexViewportInkPixels(gridRect)
            assertTrue(
                "Hex viewport after re-scrolling DOWN over visited rows must not be blank (ink=$inkAfterDownAgain, label=$labelAfterDownAgain)",
                inkAfterDownAgain >= 800,
            )

            // 5. Tap virtual scrollbar near 75% (~384 KiB) to verify continuous scrolling far beyond 4 KiB
            val sbX = ((sbRect.left + sbRect.right) * 0.5f).toInt()
            val sb75Y = (sbRect.top + sbRect.height * 0.75f).toInt()
            ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("input touchscreen tap $sbX $sb75Y"),
            ).bufferedReader().use { it.readText() }
            SystemClock.sleep(500)
            val labelDeep = viewportLabelText()
            val inkDeep = countHexViewportInkPixels(gridRect, "hex_fixed_5_deep")
            android.util.Log.i(
                "FtsHexScrollVerify",
                "ink: init=$inkInitial down=$inkAfterDown up=$inkAfterUp down2=$inkAfterDownAgain deep=$inkDeep | labels: down=$labelAfterDown up=$labelAfterUp deep=$labelDeep",
            )
            assertTrue("Deep scrollbar scrub (~75% of 512 KiB) must render glyphs (ink=$inkDeep, label=$labelDeep)", inkDeep >= 800)
            assertTrue(
                "Deep scrub must move well beyond old 4 KiB page wall (label=$labelDeep)",
                !labelDeep.startsWith("可见 0x0–") && !labelDeep.contains("· 0%"),
            )

            composeRule.onNodeWithTag("hex_close_btn").performClick()
            composeRule.waitForIdle()
        } finally {
            probeFile.delete()
        }
    }
}
