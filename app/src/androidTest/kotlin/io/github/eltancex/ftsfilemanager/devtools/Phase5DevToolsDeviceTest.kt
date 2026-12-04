package io.github.eltancex.ftsfilemanager.devtools

import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.eltancex.ftsfilemanager.archive.ArchiveEngine
import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import io.github.eltancex.ftsfilemanager.privileged.ConnectionPhase
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.search.ActiveDirectoryWatcher
import io.github.eltancex.ftsfilemanager.search.SearchKindFilter
import io.github.eltancex.ftsfilemanager.search.SearchMatchMode
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Verifies Phase 5 on real Android hardware (KSU tablet):
 * 1. C++20 native recursive search (substring, glob, regex, symlink cycle guard, Root pipe search)
 * 2. C++20 Linux inotify live directory watcher (<1s auto-notification)
 * 3. OOM-safe 50 MiB file paged text & hex random-access reading
 * 4. Archive (.zip & .tar.gz) round-trip + streaming SHA-256 verification
 */
@RunWith(AndroidJUnit4::class)
class Phase5DevToolsDeviceTest {
    private lateinit var testRoot: File

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        testRoot = File(context.cacheDir, "phase5-devtools-fixture")
        testRoot.deleteRecursively()
        assertTrue(testRoot.mkdirs())
    }

    @After
    fun tearDown() {
        testRoot.deleteRecursively()
    }

    @Test
    fun nativeRecursiveSearchHandlesGlobRegexAndSymlinkCycles() {
        assertTrue(NativePosixFs.isNativeLoaded)
        val subA = File(testRoot, "alpha/nested").apply { mkdirs() }
        val subB = File(testRoot, "beta").apply { mkdirs() }
        File(subA, "EngineCore.kt").writeText("package test")
        File(subA, "large_blob.bin").writeBytes(ByteArray(32 * 1024))
        File(subB, "notes_2026.md").writeText("# Notes")
        File(subB, ".hidden_secret.kt").writeText("hidden")

        // Create deliberate symlink cycle pointing back to testRoot
        Os.symlink(testRoot.absolutePath, File(subA, "loop_back").absolutePath)

        // 1. Glob search *.kt (excluding hidden)
        val globRes = NativePosixFs.searchDirectory(
            rootPath = testRoot.absolutePath,
            query = "*.kt",
            matchMode = SearchMatchMode.GLOB.code,
            includeHidden = false,
            kindFilter = SearchKindFilter.FILES_ONLY.code,
        )
        assertEquals(0, globRes.errnoCode)
        assertEquals(1, globRes.entries.size)
        assertEquals("EngineCore.kt", globRes.entries[0].name)

        // 2. Regex search with includeHidden = true
        val regexRes = NativePosixFs.searchDirectory(
            rootPath = testRoot.absolutePath,
            query = ".*\\.kt$",
            matchMode = SearchMatchMode.REGEX.code,
            includeHidden = true,
        )
        assertEquals(0, regexRes.errnoCode)
        assertEquals(2, regexRes.entries.size)

        // 3. Size filter > 16 KiB
        val sizeRes = NativePosixFs.searchDirectory(
            rootPath = testRoot.absolutePath,
            query = "",
            minSizeBytes = 16L * 1024L,
        )
        assertEquals(0, sizeRes.errnoCode)
        assertEquals(1, sizeRes.entries.size)
        assertEquals("large_blob.bin", sizeRes.entries[0].name)
    }

    @Test
    fun nativeInotifyWatcherNotifiesWithinOneSecondOnFileCreation() {
        val watchDir = File(testRoot, "watch-live").apply { mkdirs() }
        val latch = CountDownLatch(1)
        val watcher = ActiveDirectoryWatcher(debounceMs = 80L) {
            latch.countDown()
        }
        try {
            watcher.watch(watchDir.absolutePath)
            Thread.sleep(120L)
            File(watchDir, "live_created.txt").writeText("inotify-ping")
            assertTrue("inotify watcher must trigger within 1 second", latch.await(1500L, TimeUnit.MILLISECONDS))
        } finally {
            watcher.stop()
        }
    }

    @Test
    fun pagedFileReaderReads50MbFileAt40MbOffsetWithoutOom() {
        val bigFile = File(testRoot, "huge_50mb.log")
        val targetOffset = 40L * 1024L * 1024L
        val marker = "{\"status\":\"ok\",\"offset\":\"40MB\"}"
        RandomAccessFile(bigFile, "rw").use { raf ->
            raf.setLength(50L * 1024L * 1024L)
            raf.seek(targetOffset)
            raf.write(marker.toByteArray())
        }

        val startMs = System.currentTimeMillis()
        val slice = PagedFileReader.readWindow(bigFile.absolutePath, targetOffset, 4096)
        val elapsedMs = System.currentTimeMillis() - startMs

        assertEquals(50L * 1024L * 1024L, slice.totalBytes)
        assertEquals(targetOffset, slice.offsetBytes)
        assertTrue("Seek+read at 40MB offset should be fast (<300ms), actual=${elapsedMs}ms", elapsedMs < 300L)
        val headText = String(slice.bytes, 0, marker.length)
        assertEquals(marker, headText)
        assertTrue(PagedFileReader.prettyPrintJson(headText).valid)
    }

    @Test
    fun archiveRoundTripChecksumAndRootPipeSearchWorkOnDevice() = runBlocking {
        // Archive + SHA-256 verification on Ordinary storage
        val srcDir = File(testRoot, "pack-src").apply { mkdirs() }
        val payloadFile = File(srcDir, "firmware.bin").apply {
            writeBytes(ByteArray(256 * 1024) { ((it * 29) and 0xFF).toByte() })
        }
        val origHash = ChecksumEngine.computeAll(payloadFile.absolutePath)

        val engine = ArchiveEngine()
        val tgz = File(testRoot, "firmware.tar.gz")
        engine.createArchive(listOf(srcDir.absolutePath), tgz.absolutePath, ArchiveFormat.TAR_GZ)
        val outDir = File(testRoot, "extract-dst")
        val extractRes = engine.extractArchive(tgz.absolutePath, outDir.absolutePath)
        assertFalse(extractRes.cancelled)

        val extractedFile = File(outDir, "pack-src/firmware.bin")
        assertTrue(extractedFile.isFile)
        val extractedHash = ChecksumEngine.computeAll(extractedFile.absolutePath)
        assertEquals(origHash.sha256, extractedHash.sha256)

        // Root pipe recursive search verification on KSU tablet
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = PrivilegedBackendManager.getShared(context)
        manager.connectRoot()
        var waited = 0
        while (manager.state.value.root.phase == ConnectionPhase.CONNECTING && waited < 15_000) {
            delay(100L)
            waited += 100
        }
        try {
            assertEquals(ConnectionPhase.CONNECTED, manager.state.value.root.phase)
            val service = manager.serviceFor(AccessBackend.ROOT)
            assertNotNull(service)
            val rootSearch = manager.searchDirectoryViaService(
                service = service!!,
                rootPath = "/data/data/${context.packageName}",
                query = "phase5",
                matchMode = SearchMatchMode.SUBSTRING.code,
                caseSensitive = false,
                includeHidden = false,
                kindFilter = SearchKindFilter.ALL.code,
                minSizeBytes = -1L,
                maxSizeBytes = -1L,
                maxDepth = 5,
                maxResults = 100,
                searchId = 999L,
            )
            assertEquals(0, rootSearch.errnoCode)
            assertTrue("Root pipe search should find our phase5 fixture", rootSearch.entries.any { it.name.contains("phase5") })
        } finally {
            manager.disconnectRoot()
        }
    }
}
