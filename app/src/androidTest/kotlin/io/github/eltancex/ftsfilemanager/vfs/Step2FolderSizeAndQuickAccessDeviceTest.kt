package io.github.eltancex.ftsfilemanager.vfs

import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import kotlinx.coroutines.flow.last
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

@RunWith(AndroidJUnit4::class)
class Step2FolderSizeAndQuickAccessDeviceTest {
    private lateinit var testRoot: File

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        testRoot = File(ctx.cacheDir, "step2_folder_stats_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        testRoot.deleteRecursively()
    }

    @Test
    fun nativeCppFolderStatsHandlesSymlinkLoopAndHardLinkDedup(): Unit = runBlocking {
        assertTrue("Native library must be loaded on device", NativePosixFs.isNativeLoaded)

        val subDir = File(testRoot, "nested/level2").apply { mkdirs() }
        val file1 = File(testRoot, "payload.bin").apply { writeBytes(ByteArray(16_384) { 0x41 }) }
        val file2 = File(subDir, "note.txt").apply { writeBytes(ByteArray(4_096) { 0x42 }) }
        val hardLink = File(subDir, "payload_hardlink.bin")
        val hardLinkCreated = runCatching {
            Os.link(file1.absolutePath, hardLink.absolutePath)
            true
        }.getOrDefault(false)

        // Create a symlink loop back to testRoot — must NEVER infinite loop
        val loopLink = File(subDir, "loop_to_root")
        Os.symlink(testRoot.absolutePath, loopLink.absolutePath)

        // 1. Direct C++20 sync call
        val sync = NativePosixFs.measureDirectorySync(testRoot.absolutePath)
        assertNotNull(sync)
        assertTrue(sync!!.isDone)
        assertFalse(sync.isCancelled)
        assertEquals(0, sync.errnoCode)
        val expectedFiles = if (hardLinkCreated) 3L else 2L
        assertEquals(expectedFiles, sync.fileCount)
        assertEquals(2L, sync.dirCount) // nested + level2
        assertEquals(1L, sync.symlinkCount) // loop_to_root
        // Logical bytes = 16384 + 4096 + symlink target length (hardlink deduplicated if created!)
        val expectedLogical = file1.length() + file2.length() + testRoot.absolutePath.toByteArray().size
        assertEquals(expectedLogical, sync.logicalBytes)
        assertTrue("Allocated bytes should reflect disk blocks", sync.allocatedBytes > 0L)

        // 2. Streaming FTS3 pipe via FolderSizeEngine
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = OrdinaryPosixVfsRepository(ctx)
        val engine = FolderSizeEngine(repo)
        val streamed = engine.measureDirectory(testRoot.absolutePath, AccessBackend.ORDINARY).last()
        assertTrue(streamed.isCompleted)
        assertEquals(expectedLogical, streamed.logicalBytes)
        assertEquals(expectedFiles, streamed.fileCount)
        assertEquals(2L, streamed.dirCount)
        assertEquals(1L, streamed.symlinkCount)
    }

    @Test
    fun privilegedRootFolderSizeStreamsOverAidlPipeWhenRootAvailable(): Unit = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val privMgr = PrivilegedBackendManager.getShared(ctx)
        privMgr.connectRoot()
        val deadline = System.currentTimeMillis() + 8_000L
        while (!privMgr.state.value.root.isConnected && System.currentTimeMillis() < deadline) {
            Thread.sleep(150L)
        }
        if (!privMgr.state.value.root.isConnected) {
            // Skip gracefully on unrooted CI devices; executes fully on KSU test tablet
            return@runBlocking
        }
        val repo = OrdinaryPosixVfsRepository(ctx, privMgr)
        val engine = FolderSizeEngine(repo, privMgr)
        val stats = engine.measureDirectory("/data/local/tmp", AccessBackend.ROOT).last()
        assertTrue(stats.isCompleted)
        assertEquals(0, stats.errnoCode)
        assertTrue(stats.logicalBytes >= 0L)
        privMgr.disconnectRoot()
    }
}
