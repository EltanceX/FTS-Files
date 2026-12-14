package io.github.eltancex.ftsfilemanager

import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerDialogState
import io.github.eltancex.ftsfilemanager.ui.explorer.SelectionSizeState
import io.github.eltancex.ftsfilemanager.ui.explorer.TabState
import io.github.eltancex.ftsfilemanager.ui.explorer.buildSelectionSizeKey
import io.github.eltancex.ftsfilemanager.ui.explorer.formatSelectionStatusSegment
import io.github.eltancex.ftsfilemanager.ui.fluent2.FileIconCategory
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FolderSizeEngine
import io.github.eltancex.ftsfilemanager.vfs.FolderSizeSnapshot
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import io.github.eltancex.ftsfilemanager.vfs.VfsRepository
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class V14IconsAndMultiSelectionStatsTest {

    private fun entry(
        name: String,
        path: String = "/tmp/$name",
        kind: FsEntryKind = FsEntryKind.FILE,
        sizeBytes: Long? = if (kind == FsEntryKind.DIRECTORY) null else 1024L,
    ): FsEntry = FsEntry(
        path = path,
        name = name,
        kind = kind,
        sizeBytes = sizeBytes,
        modifiedLabel = "2026-12-14 12:00",
        modifiedEpochMs = 1_765_000_000_000L,
        typeLabel = if (kind == FsEntryKind.DIRECTORY) "文件夹" else "文件",
        posixMode = if (kind == FsEntryKind.DIRECTORY) "drwxr-xr-x" else "-rw-r--r--",
        owner = "1000:1000",
        selinuxContext = "u:object_r:fuse:s0",
    )

    private class RealFsStubRepo(
        private val delegate: MockVfsRepository = MockVfsRepository(),
    ) : VfsRepository by delegate {
        override val isRealFileSystem: Boolean = true
    }

    @Test
    fun archiveAndPackageExtensionsMapToDistinctCategories() {
        val archives = listOf(
            "bundle.zip", "backup.7z", "src.tar.gz", "pkg.tgz",
            "logs.tar.bz2", "old.tbz2", "kernel.tar.xz", "img.txz",
            "data.lzma", "dump.zst", "legacy.rar", "lib.jar",
            "split.z01", "split.z02", "split.z19",
        )
        archives.forEach { name ->
            assertEquals("$name should map to ARCHIVE", FileIconCategory.ARCHIVE, entry(name).iconCategory)
        }

        val packages = listOf("app-release.apk", "split-bundle.apks", "game.xapk", "mirror.apkm", "play.aab")
        packages.forEach { name ->
            assertEquals("$name should map to APK", FileIconCategory.APK, entry(name).iconCategory)
        }

        // Non-split z-extensions should not falsely match ARCHIVE
        assertEquals(FileIconCategory.BINARY, entry("file.z1a").iconCategory)
        assertEquals(FileIconCategory.BINARY, entry("file.zipx").iconCategory)
    }

    @Test
    fun measureEntriesSumsFilesAndNestedFoldersAccurately() = runBlocking {
        val root = Files.createTempDirectory("fts_multi_stat_test").toFile()
        try {
            val dirA = File(root, "dirA").apply { mkdirs() }
            val subA = File(dirA, "subA").apply { mkdirs() }
            val dirB = File(root, "dirB").apply { mkdirs() }
            val emptyDir = File(root, "emptyDir").apply { mkdirs() }

            File(dirA, "a1.bin").writeBytes(ByteArray(4096))
            File(subA, "a2.bin").writeBytes(ByteArray(2048))
            File(dirB, "b1.bin").writeBytes(ByteArray(8192))
            val topFile1 = File(root, "pack.7z").apply { writeBytes(ByteArray(3072)) }
            val topFile2 = File(root, "installer.apks").apply { writeBytes(ByteArray(1024)) }

            val engine = FolderSizeEngine(RealFsStubRepo())

            // 1. Files only
            val filesOnly = listOf(
                entry(topFile1.name, topFile1.absolutePath, FsEntryKind.FILE, topFile1.length()),
                entry(topFile2.name, topFile2.absolutePath, FsEntryKind.FILE, topFile2.length()),
            )
            val fileSnaps = engine.measureEntries(filesOnly, AccessBackend.ORDINARY).toList()
            assertEquals(1, fileSnaps.size)
            assertTrue(fileSnaps.last().isCompleted)
            assertEquals(4096L, fileSnaps.last().logicalBytes)
            assertEquals(2L, fileSnaps.last().fileCount)
            assertEquals(0L, fileSnaps.last().dirCount)

            // 2. Mixed folders + files
            val mixed = listOf(
                entry(dirA.name, dirA.absolutePath, FsEntryKind.DIRECTORY, null),
                entry(dirB.name, dirB.absolutePath, FsEntryKind.DIRECTORY, null),
                entry(emptyDir.name, emptyDir.absolutePath, FsEntryKind.DIRECTORY, null),
                entry(topFile1.name, topFile1.absolutePath, FsEntryKind.FILE, topFile1.length()),
            )
            val mixedSnaps = engine.measureEntries(mixed, AccessBackend.ORDINARY).toList()
            val finalMixed = mixedSnaps.last()
            assertTrue(finalMixed.isCompleted)
            // 4096 + 2048 + 8192 + 3072 = 17408
            assertEquals(17_408L, finalMixed.logicalBytes)
            // 3 nested files + 1 top file = 4 files
            assertEquals(4L, finalMixed.fileCount)
            // 3 selected folders + 1 subfolder (subA) = 4 folders
            assertEquals(4L, finalMixed.dirCount)

            // 3. Single folder delegates cleanly (dirCount = subfolders only = 1)
            val singleDir = listOf(entry(dirA.name, dirA.absolutePath, FsEntryKind.DIRECTORY, null))
            val singleSnap = engine.measureEntries(singleDir, AccessBackend.ORDINARY).toList().last()
            assertTrue(singleSnap.isCompleted)
            assertEquals(6144L, singleSnap.logicalBytes)
            assertEquals(2L, singleSnap.fileCount)
            assertEquals(1L, singleSnap.dirCount)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun statusBarFormatterHandlesFilesMeasuringCompletedErrorsAndRemote() {
        val f1 = entry("a.zip", "/tmp/a.zip", FsEntryKind.FILE, 2048L)
        val f2 = entry("b.apk", "/tmp/b.apk", FsEntryKind.FILE, 4096L)
        val d1 = entry("docs", "/tmp/docs", FsEntryKind.DIRECTORY, null)
        val tab = TabState(
            id = "tab-1",
            title = "tmp",
            path = "/tmp",
            backend = AccessBackend.ORDINARY,
            isReadOnlyMount = false,
            entries = listOf(f1, f2, d1),
            selectedPaths = setOf(f1.path, d1.path),
        )
        val key = buildSelectionSizeKey(tab)

        // Files only
        assertEquals(
            "  |  已选中 2 项 (6.0 KiB)",
            formatSelectionStatusSegment(listOf(f1, f2), null, ""),
        )

        // Measuring folders
        val measuring = SelectionSizeState(
            selectionKey = key,
            itemCount = 2,
            selectedFileCount = 1,
            selectedDirCount = 1,
            directFileBytes = 2048L,
            snapshot = FolderSizeSnapshot(logicalBytes = 10_240L, isCompleted = false),
            isMeasuring = true,
        )
        assertEquals(
            "  |  已选中 2 项 (统计中 10.0 KiB…)",
            formatSelectionStatusSegment(listOf(f1, d1), measuring, key),
        )

        // Completed with partial permission skip (+)
        val completed = measuring.copy(
            snapshot = FolderSizeSnapshot(logicalBytes = 20_480L, errorCount = 1L, isCompleted = true),
            isMeasuring = false,
        )
        assertEquals(
            "  |  已选中 2 项 (共 20.0 KiB+)",
            formatSelectionStatusSegment(listOf(f1, d1), completed, key),
        )

        // Manual trigger pending (folders never auto-crawled on selection)
        val manualPending = SelectionSizeState(
            selectionKey = key,
            itemCount = 2,
            selectedFileCount = 1,
            selectedDirCount = 1,
            directFileBytes = 2048L,
            isManualPending = true,
        )
        assertEquals(
            "  |  已选中 2 项 (2.0 KiB + 1 个文件夹，点击统计)",
            formatSelectionStatusSegment(listOf(f1, d1), manualPending, key),
        )
    }

    @Test
    fun controllerOpensMultiPropertiesForMultiSelectionAndSingleForSingle() {
        val controller = ExplorerController(repository = MockVfsRepository())
        val entries = controller.state.focusedTab.entries
        assertTrue("Mock repo should provide >= 3 entries", entries.size >= 3)

        // Single selection -> Properties
        controller.selectSingle(entries[0].path)
        controller.openPropertiesDialog()
        val singleDialog = controller.state.activeDialog
        assertTrue(singleDialog is ExplorerDialogState.Properties)
        assertEquals(entries[0].path, (singleDialog as ExplorerDialogState.Properties).targetEntry.path)
        controller.dismissDialog()

        // Multi-selection -> MultiProperties
        controller.selectSingle(entries[0].path)
        controller.toggleSelection(entries[1].path)
        controller.openPropertiesDialog()
        val multiDialog = controller.state.activeDialog
        assertTrue(multiDialog is ExplorerDialogState.MultiProperties)
        assertEquals(2, (multiDialog as ExplorerDialogState.MultiProperties).targets.size)
        controller.dismissDialog()

        // Right-clicking an item inside multi-selection opens MultiProperties
        controller.openPropertiesDialog(entries[1])
        assertTrue(controller.state.activeDialog is ExplorerDialogState.MultiProperties)
        controller.dismissDialog()

        // Right-clicking an unselected item opens single Properties for that item
        controller.openPropertiesDialog(entries[2])
        val otherSingle = controller.state.activeDialog
        assertTrue(otherSingle is ExplorerDialogState.Properties)
        assertEquals(entries[2].path, (otherSingle as ExplorerDialogState.Properties).targetEntry.path)
    }
}
