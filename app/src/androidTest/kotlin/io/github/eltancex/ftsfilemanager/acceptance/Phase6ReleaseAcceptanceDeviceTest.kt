package io.github.eltancex.ftsfilemanager.acceptance

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.eltancex.ftsfilemanager.devtools.ChecksumEngine
import io.github.eltancex.ftsfilemanager.jobs.ConflictAction
import io.github.eltancex.ftsfilemanager.jobs.ConflictDecision
import io.github.eltancex.ftsfilemanager.jobs.FileJobKind
import io.github.eltancex.ftsfilemanager.jobs.FileJobRequest
import io.github.eltancex.ftsfilemanager.jobs.FileJobSnapshot
import io.github.eltancex.ftsfilemanager.jobs.FileJobStatus
import io.github.eltancex.ftsfilemanager.jobs.JobControlHandle
import io.github.eltancex.ftsfilemanager.jobs.LocalFileJobExecutor
import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import io.github.eltancex.ftsfilemanager.privileged.ConnectionPhase
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.search.SearchMatchMode
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Phase 6 v1.0.0 Hardware Acceptance Matrix on real Android tablet:
 * 1. 10,000-entry C++20 FTS1 listing + 10,000-entry FTS2 recursive glob search benchmark
 * 2. 64 MiB streaming copy throughput + single-pass SHA-256 verification + heap bound check
 * 3. RootService disconnect / clean reconnect resilience cycle
 */
@RunWith(AndroidJUnit4::class)
class Phase6ReleaseAcceptanceDeviceTest {
    private lateinit var benchRoot: File

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        benchRoot = File(context.cacheDir, "phase6-acceptance-bench")
        benchRoot.deleteRecursively()
        assertTrue(benchRoot.mkdirs())
    }

    @After
    fun tearDown() {
        benchRoot.deleteRecursively()
    }

    @Test
    fun benchmark10kDirectoryListAndRecursiveSearch() {
        assertTrue(NativePosixFs.isNativeLoaded)
        val flat10k = File(benchRoot, "flat-10k").apply { mkdirs() }
        for (i in 0 until 10_000) {
            val name = "file_%04d.txt".format(i)
            val err = NativePosixFs.createEmptyFile("${flat10k.absolutePath}/$name")
            assertEquals(0, err)
        }

        // Warmup
        val warmup = NativePosixFs.listDirectory(flat10k.absolutePath, isReadOnlyMount = false)
        assertEquals(0, warmup.errnoCode)
        assertEquals(10_000, warmup.entries.size)

        // 3 measured runs -> median
        val listTimes = LongArray(3) {
            val t0 = System.nanoTime()
            val res = NativePosixFs.listDirectory(flat10k.absolutePath, isReadOnlyMount = false)
            val ms = (System.nanoTime() - t0) / 1_000_000L
            assertEquals(10_000, res.entries.size)
            ms
        }
        listTimes.sort()
        val medianListMs = listTimes[1]

        // 10k recursive glob search matching file_9900.txt .. file_9999.txt (100 hits)
        val searchRes = NativePosixFs.searchDirectory(
            rootPath = flat10k.absolutePath,
            query = "file_99*.txt",
            matchMode = SearchMatchMode.GLOB.code,
        )
        assertEquals(0, searchRes.errnoCode)
        assertEquals(100, searchRes.entries.size)
        assertEquals(10_000, searchRes.scannedCount)

        Log.i(
            TAG,
            "BENCH_10K: listMedianMs=$medianListMs (runs=${listTimes.joinToString()}), searchMs=${searchRes.elapsedMs}, scanned=${searchRes.scannedCount}, hits=${searchRes.entries.size}",
        )
        assertTrue("10k FTS1 directory listing should stay well under 2500ms (actual=${medianListMs}ms)", medianListMs < 2500L)
    }

    @Test
    fun benchmark64MbStreamingCopyAndSha256(): Unit = runBlocking {
        val sizeBytes = 64L * 1024L * 1024L
        val srcFile = File(benchRoot, "blob_64mb.bin")
        val dstDir = File(benchRoot, "copy_dst").apply { mkdirs() }

        val block = ByteArray(1024 * 1024) { ((it * 13 + 7) and 0xFF).toByte() }
        FileOutputStream(srcFile).use { out ->
            repeat(64) { out.write(block) }
        }
        assertEquals(sizeBytes, srcFile.length())

        val executor = LocalFileJobExecutor()
        val copyStartNs = System.nanoTime()
        val snap = executor.execute(
            jobId = "bench-copy-64m",
            initialSnapshot = FileJobSnapshot("bench-copy-64m", FileJobKind.COPY, "copy64m", dstDir.absolutePath, FileJobStatus.QUEUED),
            request = FileJobRequest.Copy(listOf(srcFile.absolutePath), dstDir.absolutePath),
            control = JobControlHandle(),
            onUpdate = {},
            onConflict = { ConflictDecision(ConflictAction.REPLACE, false) },
        )
        val copyMs = ((System.nanoTime() - copyStartNs) / 1_000_000L).coerceAtLeast(1L)
        assertEquals(FileJobStatus.COMPLETED, snap.status)

        val copiedFile = File(dstDir, "blob_64mb.bin")
        assertEquals(sizeBytes, copiedFile.length())

        val srcHash = ChecksumEngine.computeAll(srcFile.absolutePath)
        val dstHash = ChecksumEngine.computeAll(copiedFile.absolutePath)
        assertEquals(srcHash.sha256, dstHash.sha256)

        val rt = Runtime.getRuntime()
        val usedHeapMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
        val throughputMbPerSec = (64.0 * 1000.0) / copyMs.toDouble()
        Log.i(
            TAG,
            "BENCH_64MB: copyMs=$copyMs, throughput=%.1f MiB/s, hashMs=${dstHash.elapsedMs}, usedHeapMb=$usedHeapMb".format(throughputMbPerSec),
        )
        assertTrue("Heap footprint during 64 MiB copy + hash should stay bounded (<192 MiB, actual=$usedHeapMb)", usedHeapMb < 192L)
    }

    @Test
    fun rootServiceDisconnectAndReconnectResilience(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = PrivilegedBackendManager.getShared(context)

        suspend fun waitConnected() {
            var waited = 0
            while (manager.state.value.root.phase == ConnectionPhase.CONNECTING && waited < 15_000) {
                delay(100L)
                waited += 100
            }
        }

        try {
            // Cycle 1: Connect -> verify uid=0 and /data/data listing
            manager.disconnectRoot()
            delay(200L)
            manager.connectRoot()
            waitConnected()
            val state1 = manager.state.value.root
            assertEquals("Cycle 1 Root connect failed: ${state1.message}", ConnectionPhase.CONNECTED, state1.phase)
            assertEquals(0, state1.uid)
            val pid1 = state1.pid ?: -1
            assertTrue(pid1 > 0)

            // Disconnect cleanly -> verify DISCONNECTED
            manager.disconnectRoot()
            delay(300L)
            assertEquals(ConnectionPhase.DISCONNECTED, manager.state.value.root.phase)

            // Cycle 2: Reconnect cleanly -> verify new session works end-to-end
            manager.connectRoot()
            waitConnected()
            val state2 = manager.state.value.root
            assertEquals("Cycle 2 Root reconnect failed: ${state2.message}", ConnectionPhase.CONNECTED, state2.phase)
            assertEquals(0, state2.uid)
            val service2 = manager.serviceFor(AccessBackend.ROOT)
            assertNotNull(service2)
            val listed = manager.listDirectoryViaService(service2!!, "/data/data", isReadOnlyMount = false)
            assertEquals(0, listed.errnoCode)
            assertTrue(listed.entries.any { it.name == context.packageName })

            Log.i(
                TAG,
                "BENCH_ROOT_RESILIENCE: cycle1Pid=$pid1, cycle2Pid=${state2.pid}, mounts=${state2.mounts.size}, dataDataEntries=${listed.entries.size}",
            )
        } finally {
            manager.disconnectRoot()
        }
    }

    companion object {
        private const val TAG = "FtsPhase6Bench"
    }
}
