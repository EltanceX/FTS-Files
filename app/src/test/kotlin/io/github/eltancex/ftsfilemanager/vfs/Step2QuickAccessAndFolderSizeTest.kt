package io.github.eltancex.ftsfilemanager.vfs

import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import io.github.eltancex.ftsfilemanager.settings.QuickAccessManager
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Step2QuickAccessAndFolderSizeTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun quickAccessPinUnpinReorderAndBackendSeparation() {
        val mockRepo = MockVfsRepository()
        val base = mockRepo.navigationSections()
        assertTrue(QuickAccessManager.isPinned("/storage/emulated/0/Download", AccessBackend.ORDINARY, base, null))
        assertFalse(QuickAccessManager.isPinned("/data/local/tmp", AccessBackend.ROOT, base, null))

        // Pin a new Root directory
        val pinned1 = QuickAccessManager.pinFolder(
            path = "/data/local/tmp/",
            label = "Root Tmp",
            backend = AccessBackend.ROOT,
            baseSections = base,
            pinnedOverride = null,
        )
        assertTrue(QuickAccessManager.isPinned("/data/local/tmp", AccessBackend.ROOT, base, pinned1))
        assertFalse(QuickAccessManager.isPinned("/data/local/tmp", AccessBackend.SHIZUKU, base, pinned1))

        // Pinning duplicate is a no-op
        val pinnedDup = QuickAccessManager.pinFolder(
            path = "/data/local/tmp",
            label = "Duplicate",
            backend = AccessBackend.ROOT,
            baseSections = base,
            pinnedOverride = pinned1,
        )
        assertEquals(pinned1.size, pinnedDup.size)

        // Move last item up by 1
        val lastIdx = pinned1.lastIndex
        val moved = QuickAccessManager.movePinned(lastIdx, -1, base, pinned1)
        assertEquals("/data/local/tmp", moved[lastIdx - 1].path)

        // Apply to navigation sections
        val applied = QuickAccessManager.applyQuickAccess(base, moved)
        val quickSec = applied.first { it.id == QuickAccessManager.QUICK_SECTION_ID }
        assertEquals("Root Tmp", quickSec.items[lastIdx - 1].title)
        assertEquals(AccessBackend.ROOT, quickSec.items[lastIdx - 1].backend)

        // Unpin Download
        val unpinned = QuickAccessManager.unpinFolder(
            path = "/storage/emulated/0/Download",
            backend = AccessBackend.ORDINARY,
            baseSections = base,
            pinnedOverride = moved,
        )
        assertFalse(QuickAccessManager.isPinned("/storage/emulated/0/Download", AccessBackend.ORDINARY, base, unpinned))
        assertEquals(moved.size - 1, unpinned.size)
    }

    @Test
    fun decodeFts3FrameHandles64BitCountsAndFlags() {
        val buf = ByteBuffer.allocate(NativePosixFs.FTS3_FRAME_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(NativePosixFs.FTS3_MAGIC)
        buf.putInt(1) // DONE
        buf.putInt(0) // errno
        buf.putInt(0) // reserved
        buf.putLong(5_000_000_000L) // > 4 GiB logical
        buf.putLong(5_000_003_584L) // allocated
        buf.putLong(12_345L) // files
        buf.putLong(678L) // dirs
        buf.putLong(9L) // symlinks
        buf.putLong(2L) // errors

        val frame = NativePosixFs.decodeFts3Frame(buf.array())
        assertNotNull(frame)
        assertTrue(frame!!.isDone)
        assertFalse(frame.isCancelled)
        assertEquals(5_000_000_000L, frame.logicalBytes)
        assertEquals(5_000_003_584L, frame.allocatedBytes)
        assertEquals(12_345L, frame.fileCount)
        assertEquals(678L, frame.dirCount)
        assertEquals(9L, frame.symlinkCount)
        assertEquals(2L, frame.errorCount)

        // Invalid magic rejected
        val bad = ByteArray(64)
        assertNull(NativePosixFs.decodeFts3Frame(bad))
    }

    @Test
    fun folderSizeEngineMeasuresMockAndJvmDirectoryTree(): Unit = runBlocking {
        // 1. Mock VFS
        val mockEngine = FolderSizeEngine(MockVfsRepository(), privilegedManager = null)
        val mockStats = mockEngine.measureDirectory("/storage/emulated/0/Documents", AccessBackend.ORDINARY).last()
        assertTrue(mockStats.isCompleted)
        assertTrue(mockStats.fileCount > 0L)
        assertTrue(mockStats.logicalBytes > 0L)

        // 2. Host JVM real temp tree
        val root = tmp.newFolder("measure_tree")
        val sub = File(root, "sub/deep").apply { mkdirs() }
        File(root, "a.bin").writeBytes(ByteArray(1000))
        File(sub, "b.bin").writeBytes(ByteArray(2500))

        val fakeRealRepo = object : VfsRepository by MockVfsRepository() {
            override val isRealFileSystem: Boolean = true
        }
        val jvmEngine = FolderSizeEngine(fakeRealRepo, privilegedManager = null)
        val realStats = jvmEngine.measureDirectory(root.absolutePath, AccessBackend.ORDINARY).last()
        assertTrue(realStats.isCompleted)
        assertEquals(3500L, realStats.logicalBytes)
        assertEquals(2L, realStats.fileCount)
        assertEquals(2L, realStats.dirCount)
    }
}
