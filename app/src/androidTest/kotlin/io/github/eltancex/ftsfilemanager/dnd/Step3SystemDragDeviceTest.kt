package io.github.eltancex.ftsfilemanager.dnd

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.open.SelectedDocumentsProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class Step3SystemDragDeviceTest {
    private lateinit var workDir: File

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        workDir = File(ctx.cacheDir, "step3_dnd_device_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        workDir.deleteRecursively()
    }

    @Test
    fun crossAppDragOutUriAndExternalDropImportRoundTrip() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val srcFile = File(workDir, "sample-note.txt").apply {
            writeText("FTS Files System Drag & Drop payload ✓")
        }
        val dstDir = File(workDir, "drop_dest").apply { mkdirs() }

        // 1. Issue cross-app content:// URI exactly as startSystemFileDrag does
        val issued = SelectedDocumentsProvider.issueForDrag(ctx, srcFile)
        assertNotNull("Expected scoped content:// URI for drag-out", issued)
        val (uri, mime) = issued!!
        assertEquals("text/plain", mime)
        assertTrue(uri.toString().startsWith("content://${ctx.packageName}.selected-documents/"))

        // 2. Verify an external consumer can read the URI directly via ContentResolver
        val readBack = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        assertEquals("FTS Files System Drag & Drop payload ✓", readBack)

        // 3. Import the URI twice into dstDir via ExternalDropImporter (tests stream copy + auto-dedup!)
        val ops = DefaultPosixOpsAdapter()
        val firstImport = ExternalDropImporter.importExternalUris(
            context = ctx,
            permissions = null,
            uris = listOf(uri),
            targetDirPath = dstDir.absolutePath,
            ops = ops,
        )
        assertEquals(1, firstImport.importedPaths.size)
        assertEquals(0, firstImport.failedCount)
        assertEquals("FTS Files System Drag & Drop payload ✓", File(firstImport.importedPaths.first()).readText())

        val secondImport = ExternalDropImporter.importExternalUris(
            context = ctx,
            permissions = null,
            uris = listOf(uri),
            targetDirPath = dstDir.absolutePath,
            ops = ops,
        )
        assertEquals(1, secondImport.importedPaths.size)
        assertTrue(
            "Second colliding import should auto-suffix (1)",
            secondImport.importedPaths.first().endsWith("sample-note (1).txt"),
        )
    }
}
