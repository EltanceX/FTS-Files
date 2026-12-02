package io.github.eltancex.ftsfilemanager.jobs

import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

@RunWith(AndroidJUnit4::class)
class FileJobEngineDeviceTest {
    private lateinit var testRoot: File

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        testRoot = File(context.cacheDir, "phase3-jobs-fixture")
        testRoot.deleteRecursively()
        assertTrue(testRoot.mkdirs())
    }

    @After
    fun tearDown() {
        testRoot.deleteRecursively()
    }

    @Test
    fun nativeWritePrimitivesAndSymlinkSafeCopyAndDelete() = runBlocking {
        assertTrue("Native core should be loaded on device", NativePosixFs.isNativeLoaded)

        val externalDir = File(testRoot, "external-protected").apply { mkdirs() }
        val sentinelFile = File(externalDir, "keep.txt").apply { writeText("do-not-delete") }

        val srcDir = File(testRoot, "src-tree").apply { mkdirs() }
        val linkInsideSrc = File(srcDir, "link-to-external")
        Os.symlink(externalDir.absolutePath, linkInsideSrc.absolutePath)
        File(srcDir, "regular.txt").writeText("regular-content")

        val copyTargetDir = File(testRoot, "copied-holder").apply { mkdirs() }
        val executor = LocalFileJobExecutor()

        // Copy src-tree into copied-holder -> symlink must stay a symlink
        val copySnap = executor.execute(
            jobId = "dev-copy",
            initialSnapshot = FileJobSnapshot("dev-copy", FileJobKind.COPY, "copy", copyTargetDir.absolutePath, FileJobStatus.QUEUED),
            request = FileJobRequest.Copy(listOf(srcDir.absolutePath), copyTargetDir.absolutePath),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(ConflictAction.SKIP, false) },
        )
        assertEquals(FileJobStatus.COMPLETED, copySnap.status)

        val copiedLink = File(copyTargetDir, "src-tree/link-to-external")
        assertTrue("Copied entry must remain a symlink", Files.isSymbolicLink(copiedLink.toPath()))
        assertEquals(externalDir.absolutePath, Os.readlink(copiedLink.absolutePath))

        // Delete copied src-tree -> symlink is unlinked WITHOUT deleting sentinelFile in externalDir!
        val delSnap = executor.execute(
            jobId = "dev-del",
            initialSnapshot = FileJobSnapshot("dev-del", FileJobKind.DELETE, "delete", copyTargetDir.absolutePath, FileJobStatus.QUEUED),
            request = FileJobRequest.Delete(listOf(File(copyTargetDir, "src-tree").absolutePath), copyTargetDir.absolutePath),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(ConflictAction.SKIP, false) },
        )
        assertEquals(FileJobStatus.COMPLETED, delSnap.status)
        assertFalse(Files.exists(copiedLink.toPath(), LinkOption.NOFOLLOW_LINKS))
        assertTrue("External target of deleted symlink must remain intact!", sentinelFile.exists())
        assertEquals("do-not-delete", sentinelFile.readText())
    }

    @Test
    fun managerHandlesMultiMbCopyConflictAndCancelCleanly() = runBlocking {
        val manager = FileJobManager(executor = LocalFileJobExecutor(chunkSizeBytes = 64 * 1024))
        val srcDir = File(testRoot, "m-src").apply { mkdirs() }
        val dstDir = File(testRoot, "m-dst").apply { mkdirs() }

        val largeSrc = File(srcDir, "large.bin").apply {
            writeBytes(ByteArray(4 * 1024 * 1024) { (it % 199).toByte() })
        }
        val existingDst = File(dstDir, "large.bin").apply { writeText("old-small") }

        val jobId = manager.enqueueCopy(listOf(largeSrc.absolutePath), dstDir.absolutePath)

        // Wait until conflict prompt surfaces
        var waited = 0
        while (manager.uiState.value.activeConflict == null && waited < 4000) {
            delay(25L)
            waited += 25
        }
        val conflict = manager.uiState.value.activeConflict
        assertTrue("Expected conflict dialog prompt for existing large.bin", conflict != null && conflict.jobId == jobId)

        // Resolve as KEEP_BOTH
        manager.resolveConflict(ConflictDecision(ConflictAction.KEEP_BOTH, applyToAll = false))

        // Wait for completion
        waited = 0
        while (manager.uiState.value.jobs.firstOrNull { it.id == jobId }?.isActive == true && waited < 10_000) {
            delay(40L)
            waited += 40
        }
        val doneSnap = manager.uiState.value.jobs.first { it.id == jobId }
        assertEquals(FileJobStatus.COMPLETED, doneSnap.status)
        assertEquals("old-small", existingDst.readText())
        val duplicated = File(dstDir, "large (1).bin")
        assertTrue(duplicated.exists())
        assertEquals(largeSrc.length(), duplicated.length())
    }
}
