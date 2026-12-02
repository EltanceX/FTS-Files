package io.github.eltancex.ftsfilemanager.jobs

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LocalFileJobExecutorTest {
    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("fts-job-unit").toFile()
    }

    @After
    fun tearDown() {
        tempRoot.deleteRecursively()
    }

    private fun toPosix(file: File): String = file.absolutePath.replace('\\', '/')

    @Test
    fun createRenameCopyMoveAndDeleteLifecycle() = runBlocking {
        val executor = LocalFileJobExecutor()
        val rootPath = toPosix(tempRoot)

        // Create directory
        val dirSnap = executor.execute(
            jobId = "j1",
            initialSnapshot = FileJobSnapshot("j1", FileJobKind.CREATE_DIR, "mkdir", rootPath, FileJobStatus.QUEUED),
            request = FileJobRequest.CreateDirectory(rootPath, "src-dir"),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(ConflictAction.SKIP, false) },
        )
        assertEquals(FileJobStatus.COMPLETED, dirSnap.status)
        val srcDir = File(tempRoot, "src-dir")
        assertTrue(srcDir.isDirectory)

        // Create file inside src-dir
        val fileSnap = executor.execute(
            jobId = "j2",
            initialSnapshot = FileJobSnapshot("j2", FileJobKind.CREATE_FILE, "mkfile", toPosix(srcDir), FileJobStatus.QUEUED),
            request = FileJobRequest.CreateFile(toPosix(srcDir), "note.txt"),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(ConflictAction.SKIP, false) },
        )
        assertEquals(FileJobStatus.COMPLETED, fileSnap.status)
        val noteFile = File(srcDir, "note.txt")
        noteFile.writeText("hello-phase3")

        // Rename file
        val renSnap = executor.execute(
            jobId = "j3",
            initialSnapshot = FileJobSnapshot("j3", FileJobKind.RENAME, "rename", toPosix(srcDir), FileJobStatus.QUEUED),
            request = FileJobRequest.Rename(toPosix(noteFile), "renamed.txt", toPosix(srcDir)),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(ConflictAction.SKIP, false) },
        )
        assertEquals(FileJobStatus.COMPLETED, renSnap.status)
        val renamedFile = File(srcDir, "renamed.txt")
        assertTrue(renamedFile.isFile)
        assertFalse(noteFile.exists())

        // Copy directory into dest-dir
        val destDir = File(tempRoot, "dest-dir").apply { mkdirs() }
        val copySnap = executor.execute(
            jobId = "j4",
            initialSnapshot = FileJobSnapshot("j4", FileJobKind.COPY, "copy", toPosix(destDir), FileJobStatus.QUEUED),
            request = FileJobRequest.Copy(listOf(toPosix(srcDir)), toPosix(destDir)),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(ConflictAction.SKIP, false) },
        )
        assertEquals(FileJobStatus.COMPLETED, copySnap.status)
        assertEquals("hello-phase3", File(destDir, "src-dir/renamed.txt").readText())

        // Move src-dir into moved-dir
        val movedDir = File(tempRoot, "moved-dir").apply { mkdirs() }
        val moveSnap = executor.execute(
            jobId = "j5",
            initialSnapshot = FileJobSnapshot("j5", FileJobKind.MOVE, "move", toPosix(movedDir), FileJobStatus.QUEUED),
            request = FileJobRequest.Move(listOf(toPosix(srcDir)), toPosix(movedDir)),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(ConflictAction.SKIP, false) },
        )
        assertEquals(FileJobStatus.COMPLETED, moveSnap.status)
        assertFalse(srcDir.exists())
        assertEquals("hello-phase3", File(movedDir, "src-dir/renamed.txt").readText())

        // Delete moved-dir recursively
        val delSnap = executor.execute(
            jobId = "j6",
            initialSnapshot = FileJobSnapshot("j6", FileJobKind.DELETE, "delete", rootPath, FileJobStatus.QUEUED),
            request = FileJobRequest.Delete(listOf(toPosix(movedDir)), rootPath),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(ConflictAction.SKIP, false) },
        )
        assertEquals(FileJobStatus.COMPLETED, delSnap.status)
        assertFalse(movedDir.exists())
    }

    @Test
    fun conflictResolutionSupportsSkipReplaceKeepBothAndApplyToAll() = runBlocking {
        val executor = LocalFileJobExecutor()
        val src = File(tempRoot, "src").apply { mkdirs() }
        val dst = File(tempRoot, "dst").apply { mkdirs() }
        val aSrc = File(src, "a.txt").apply { writeText("new-a") }
        val bSrc = File(src, "b.txt").apply { writeText("new-b") }
        File(dst, "a.txt").apply { writeText("old-a") }
        File(dst, "b.txt").apply { writeText("old-b") }

        // 1. SKIP with applyToAll -> prompt invoked only once
        var promptCount = 0
        val skipSnap = executor.execute(
            jobId = "c1",
            initialSnapshot = FileJobSnapshot("c1", FileJobKind.COPY, "copy", toPosix(dst), FileJobStatus.QUEUED),
            request = FileJobRequest.Copy(listOf(toPosix(aSrc), toPosix(bSrc)), toPosix(dst)),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = {
                promptCount++
                ConflictDecision(ConflictAction.SKIP, applyToAll = true)
            },
        )
        assertEquals(FileJobStatus.COMPLETED, skipSnap.status)
        assertEquals(1, promptCount)
        assertEquals("old-a", File(dst, "a.txt").readText())
        assertEquals("old-b", File(dst, "b.txt").readText())

        // 2. KEEP_BOTH -> creates a (1).txt
        val keepSnap = executor.execute(
            jobId = "c2",
            initialSnapshot = FileJobSnapshot("c2", FileJobKind.COPY, "copy", toPosix(dst), FileJobStatus.QUEUED),
            request = FileJobRequest.Copy(listOf(toPosix(aSrc)), toPosix(dst)),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(ConflictAction.KEEP_BOTH, applyToAll = false) },
        )
        assertEquals(FileJobStatus.COMPLETED, keepSnap.status)
        assertEquals("old-a", File(dst, "a.txt").readText())
        assertEquals("new-a", File(dst, "a (1).txt").readText())

        // 3. REPLACE -> overwrites b.txt
        val replaceSnap = executor.execute(
            jobId = "c3",
            initialSnapshot = FileJobSnapshot("c3", FileJobKind.COPY, "copy", toPosix(dst), FileJobStatus.QUEUED),
            request = FileJobRequest.Copy(listOf(toPosix(bSrc)), toPosix(dst)),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(ConflictAction.REPLACE, applyToAll = false) },
        )
        assertEquals(FileJobStatus.COMPLETED, replaceSnap.status)
        assertEquals("new-b", File(dst, "b.txt").readText())
    }

    @Test
    fun cancellingMidCopyCleansPartialTempFileAndPreservesSource() = runBlocking {
        val executor = LocalFileJobExecutor(chunkSizeBytes = 4096, progressEmitIntervalMs = 0L)
        val srcDir = File(tempRoot, "big-src").apply { mkdirs() }
        val dstDir = File(tempRoot, "big-dst").apply { mkdirs() }
        val bigFile = File(srcDir, "payload.bin").apply {
            writeBytes(ByteArray(2 * 1024 * 1024) { (it % 251).toByte() })
        }

        val control = JobControlHandle()
        val snap = executor.execute(
            jobId = "cancel-1",
            initialSnapshot = FileJobSnapshot("cancel-1", FileJobKind.COPY, "copy", toPosix(dstDir), FileJobStatus.QUEUED),
            request = FileJobRequest.Copy(listOf(toPosix(bigFile)), toPosix(dstDir)),
            control = control,
            onUpdate = { progress ->
                if (progress.completedBytes >= 32 * 1024L) {
                    control.cancelled.set(true)
                }
            },
            onConflict = { ConflictDecision(ConflictAction.SKIP, false) },
        )

        assertEquals(FileJobStatus.CANCELLED, snap.status)
        assertTrue("Source file must remain untouched", bigFile.exists() && bigFile.length() == 2L * 1024 * 1024)
        assertFalse("Destination file must not exist after cancel", File(dstDir, "payload.bin").exists())
        val tempLeftovers = dstDir.listFiles()?.filter { it.name.startsWith(".fts-part-") }.orEmpty()
        assertTrue("Partial temp files must be cleaned up: $tempLeftovers", tempLeftovers.isEmpty())
    }

    @Test
    fun copyIntoSelfOrDescendantIsRejectedSafely() = runBlocking {
        val executor = LocalFileJobExecutor()
        val parent = File(tempRoot, "parent").apply { mkdirs() }
        val child = File(parent, "child").apply { mkdirs() }

        val snap = executor.execute(
            jobId = "self-1",
            initialSnapshot = FileJobSnapshot("self-1", FileJobKind.COPY, "copy", toPosix(child), FileJobStatus.QUEUED),
            request = FileJobRequest.Copy(listOf(toPosix(parent)), toPosix(child)),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(ConflictAction.SKIP, false) },
        )
        assertEquals(FileJobStatus.FAILED, snap.status)
        assertTrue(snap.failedItems.isNotEmpty())
    }
}
