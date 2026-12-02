package io.github.eltancex.ftsfilemanager.privileged

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.eltancex.ftsfilemanager.jobs.ConflictAction
import io.github.eltancex.ftsfilemanager.jobs.ConflictDecision
import io.github.eltancex.ftsfilemanager.jobs.FileJobKind
import io.github.eltancex.ftsfilemanager.jobs.FileJobRequest
import io.github.eltancex.ftsfilemanager.jobs.FileJobSnapshot
import io.github.eltancex.ftsfilemanager.jobs.FileJobStatus
import io.github.eltancex.ftsfilemanager.jobs.JobControlHandle
import io.github.eltancex.ftsfilemanager.jobs.LocalFileJobExecutor
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Verifies Phase 4 RootService (libsu 6.0.0) end-to-end on a KSU/Magisk-authorized Android device:
 * - Explicit connectRoot() -> uid=0, mountinfo parsing, pipe FTS1 listing of /data/data
 * - Isolated fixture in /data/local/tmp/fts-phase4-root-test: mkdir, symlink, chmod, chown, SELinux read
 * - Zero-copy FD copy via RemotePosixOpsAdapter + LocalFileJobExecutor (including Root -> Ordinary cacheDir)
 * - Clean recursive teardown & disconnectRoot()
 */
@RunWith(AndroidJUnit4::class)
class RootBackendDeviceTest {
    @Test
    fun rootServicePipeListAttributesAndZeroCopyJobEndToEnd() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = PrivilegedBackendManager.getShared(context)

        // Ensure explicit clean connect
        manager.disconnectRoot()
        delay(200L)
        manager.connectRoot()

        var waitedMs = 0
        while (manager.state.value.root.phase == ConnectionPhase.CONNECTING && waitedMs < 20_000) {
            delay(100L)
            waitedMs += 100
        }
        val rootState = manager.state.value.root
        assertEquals("Root should connect cleanly on KSU-authorized tablet (msg=${rootState.message})", ConnectionPhase.CONNECTED, rootState.phase)
        assertEquals(0, rootState.uid)
        assertTrue("Root PID should be positive", (rootState.pid ?: 0) > 0)
        assertTrue("Mount namespace should be non-empty", !rootState.mountNamespace.isNullOrBlank())
        assertTrue("SELinux context should be non-empty", !rootState.selinuxLabel.isNullOrBlank())
        assertTrue("Parsed /proc/self/mountinfo should include / and /data", rootState.mounts.any { it.mountPoint == "/" } && rootState.mounts.any { it.mountPoint == "/data" })

        val service = manager.serviceFor(AccessBackend.ROOT)
        assertNotNull("IPrivilegedFsService Binder must be live", service)
        requireNotNull(service)

        val tmpRoot = "/data/local/tmp/fts-phase4-root-test"
        val ordinaryOutDir = File(context.cacheDir, "phase4-root-cross-out")
        ordinaryOutDir.deleteRecursively()
        assertTrue(ordinaryOutDir.mkdirs())

        try {
            // 1. Pipe-backed FTS1 listing of /data/data (restricted to uid=0)
            val dataDataList = manager.listDirectoryViaService(service, "/data/data", isReadOnlyMount = false)
            assertEquals("Root listing /data/data should succeed", 0, dataDataList.errnoCode)
            assertTrue(
                "/data/data should contain our own package",
                dataDataList.entries.any { it.name == context.packageName },
            )

            // 2. Clean any leftover test root and create fresh fixture
            val ops = RemotePosixOpsAdapter(manager, service)
            val executor = LocalFileJobExecutor(ops = ops)
            if (ops.existsNoFollow(tmpRoot)) {
                executor.execute(
                    jobId = "pre-clean",
                    initialSnapshot = FileJobSnapshot("pre-clean", FileJobKind.DELETE, "pre-clean", "/data/local/tmp", FileJobStatus.QUEUED),
                    request = FileJobRequest.Delete(listOf(tmpRoot), "/data/local/tmp", AccessBackend.ROOT),
                    control = JobControlHandle(),
                    onUpdate = {},
                    onConflict = { ConflictDecision(ConflictAction.SKIP, false) },
                )
            }
            assertEquals(0, ops.createDirectory(tmpRoot))

            val srcFile = "$tmpRoot/payload.bin"
            val payload = ByteArray(1024 * 1024) { ((it * 31) and 0xFF).toByte() }
            ops.openOutputStream(srcFile).use { it.write(payload) }
            assertEquals(payload.size.toLong(), ops.fileSizeNoFollow(srcFile))

            // 3. Symlink creation & readlink under Root
            val linkPath = "$tmpRoot/payload-link"
            assertEquals(0, ops.createSymlink(srcFile, linkPath))
            assertTrue("Created link should be detected as symlink", ops.isSymlink(linkPath))
            assertEquals(srcFile, ops.readSymlinkTarget(linkPath))

            // 4. POSIX chmod 0640 & chown 2000:2000 (shell:shell) & SELinux read
            assertEquals(0, service.chmodEntry(srcFile, 0b110_100_000)) // 0640
            assertEquals(0, service.chownEntry(srcFile, 2000, 2000))
            val brief = service.statBrief(srcFile)
            assertEquals(0L, brief[0])
            assertEquals(0b110_100_000L, brief[2] and 0xFFFL)
            assertEquals(2000L, brief[3])
            assertEquals(2000L, brief[4])
            val selinux = service.readSelinuxContext(srcFile)
            assertTrue("SELinux context should be readable under Root", !selinux.isNullOrBlank())

            // 5. Zero-copy FD copy via LocalFileJobExecutor (Root -> Ordinary cacheDir)
            val crossCopySnap = executor.execute(
                jobId = "root-cross-copy",
                initialSnapshot = FileJobSnapshot("root-cross-copy", FileJobKind.COPY, "copy", ordinaryOutDir.absolutePath, FileJobStatus.QUEUED),
                request = FileJobRequest.Copy(
                    sourcePaths = listOf(srcFile),
                    targetDirPath = ordinaryOutDir.absolutePath,
                    sourceBackend = AccessBackend.ROOT,
                    targetBackend = AccessBackend.ORDINARY,
                ),
                control = JobControlHandle(),
                onUpdate = {},
                onConflict = { ConflictDecision(ConflictAction.REPLACE, false) },
            )
            assertEquals(FileJobStatus.COMPLETED, crossCopySnap.status)
            // Ensure readable by ordinary app UID before reading from Java File API
            val copiedFile = File(ordinaryOutDir, "payload.bin")
            assertEquals(0, service.chmodEntry(copiedFile.absolutePath, 0b110_100_100))
            assertTrue(copiedFile.exists())
            assertArrayEquals(payload, copiedFile.readBytes())

            // 6. Clean recursive Root delete
            val cleanSnap = executor.execute(
                jobId = "root-clean",
                initialSnapshot = FileJobSnapshot("root-clean", FileJobKind.DELETE, "clean", "/data/local/tmp", FileJobStatus.QUEUED),
                request = FileJobRequest.Delete(listOf(tmpRoot), "/data/local/tmp", AccessBackend.ROOT),
                control = JobControlHandle(),
                onUpdate = {},
                onConflict = { ConflictDecision(ConflictAction.SKIP, false) },
            )
            assertEquals(FileJobStatus.COMPLETED, cleanSnap.status)
            assertFalse("Temporary Root test directory must be removed", ops.existsNoFollow(tmpRoot))
        } finally {
            ordinaryOutDir.deleteRecursively()
            manager.disconnectRoot()
        }
    }
}
