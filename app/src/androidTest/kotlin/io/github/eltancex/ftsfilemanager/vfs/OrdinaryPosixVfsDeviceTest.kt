package io.github.eltancex.ftsfilemanager.vfs

import android.os.SystemClock
import android.system.Os
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import io.github.eltancex.ftsfilemanager.open.SelectedDocumentsProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class OrdinaryPosixVfsDeviceTest {
    private lateinit var testRoot: File

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        testRoot = File(context.cacheDir, "phase2-posix-fixture")
        testRoot.deleteRecursively()
        assertTrue(testRoot.mkdirs())
    }

    @After
    fun tearDown() {
        testRoot.deleteRecursively()
    }

    @Test
    fun listsFilesHiddenSymlinkLoopAndReadsBoundedPreview() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val subDir = File(testRoot, "sub").apply { mkdirs() }
        val hiddenFile = File(testRoot, ".env").apply { writeText("MODE=dev\n") }
        val textFile = File(testRoot, "hello.kt").apply {
            writeText("fun main() { println(\"Hello Fluent 2\") }\n")
        }
        val largeTextFile = File(testRoot, "large.log").apply {
            writeText("A".repeat(40_000))
        }
        val binaryFile = File(testRoot, "blob.bin").apply {
            writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46, 0x00, 0x01, 0x02))
        }
        val loopLink = File(testRoot, "self-loop")
        Os.symlink(testRoot.absolutePath, loopLink.absolutePath)

        val repo = OrdinaryPosixVfsRepository(context)
        val listed = repo.listDirectory(testRoot.absolutePath)
        assertNull(listed.errorMessage)
        assertFalse(listed.isReadOnlyMount)
        assertTrue(listed.totalSpaceBytes > 0L)
        assertTrue(listed.availableSpaceBytes >= 0L)

        val byName = listed.entries.associateBy { it.name }
        assertEquals(6, byName.size)
        assertEquals(FsEntryKind.DIRECTORY, byName[subDir.name]?.kind)
        assertTrue(byName[hiddenFile.name]?.isHidden == true)
        assertEquals(FsEntryKind.FILE, byName[textFile.name]?.kind)
        assertEquals(FsEntryKind.SYMLINK, byName[loopLink.name]?.kind)
        assertEquals(testRoot.absolutePath, byName[loopLink.name]?.symlinkTarget)

        // Verify bounded text preview & binary rejection
        val helloPreview = NativePosixFs.readBoundedTextPreview(textFile.absolutePath, 1024)
        assertNotNull(helloPreview)
        assertTrue(helloPreview!!.contains("Hello Fluent 2"))

        val truncatedPreview = NativePosixFs.readBoundedTextPreview(largeTextFile.absolutePath, 4096)
        assertNotNull(truncatedPreview)
        assertTrue(truncatedPreview!!.contains("已截断"))

        val binaryPreview = NativePosixFs.readBoundedTextPreview(binaryFile.absolutePath, 1024)
        assertNull("Binary files with NUL bytes must not return text preview", binaryPreview)

        // Verify SelectedDocumentsProvider read-only URI issuance & stream read
        val stat = Os.lstat(textFile.absolutePath)
        val uri = SelectedDocumentsProvider.issue(context, textFile, stat)
        context.contentResolver.openInputStream(uri)!!.use { input ->
            val content = input.bufferedReader().readText()
            assertTrue(content.contains("Hello Fluent 2"))
        }
    }

    @Test
    fun listsTenThousandEntriesQuicklyViaNativeFts1Packet() {
        val benchDir = File(testRoot, "ten-k").apply { mkdirs() }
        val count = 10_000
        for (i in 0 until count) {
            File(benchDir, "entry-$i.txt").createNewFile()
        }

        val startMs = SystemClock.elapsedRealtime()
        val result = NativePosixFs.listDirectory(benchDir.absolutePath, isReadOnlyMount = false)
        val elapsedMs = SystemClock.elapsedRealtime() - startMs

        Log.i("OrdinaryPosixVfsTest", "Listed ${result.entries.size} entries via FTS1 in ${elapsedMs}ms")
        assertEquals(0, result.errnoCode)
        assertEquals(count, result.entries.size)
        assertTrue("Expected 10,000-entry listing under 5s, got ${elapsedMs}ms", elapsedMs < 5_000L)
    }
}
