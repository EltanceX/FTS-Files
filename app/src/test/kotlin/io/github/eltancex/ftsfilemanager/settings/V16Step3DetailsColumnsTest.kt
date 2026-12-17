package io.github.eltancex.ftsfilemanager.settings

import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import io.github.eltancex.ftsfilemanager.vfs.SortField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class V16Step3DetailsColumnsTest {

    private fun entry(
        name: String,
        kind: FsEntryKind = FsEntryKind.FILE,
        sizeBytes: Long? = 4096L,
        owner: String = "1000:1000",
        symlinkTarget: String? = null,
        selinux: String = "u:object_r:fuse:s0",
    ): FsEntry = FsEntry(
        path = "/storage/emulated/0/$name",
        name = name,
        kind = kind,
        sizeBytes = sizeBytes,
        modifiedLabel = "2026-12-17 17:45",
        modifiedEpochMs = 1_797_498_000_000L,
        typeLabel = if (kind == FsEntryKind.DIRECTORY) "文件夹" else "文件",
        posixMode = "rw-r--r--",
        owner = owner,
        selinuxContext = selinux,
        symlinkTarget = symlinkTarget,
    )

    @Test
    fun defaultConfig_hasWin11FourVisibleColumnsAndNineTotalZeroIoColumns() {
        val cfg = DetailsColumnConfig.DEFAULT
        assertEquals(9, DetailsColumnId.entries.size)
        assertEquals(
            listOf(DetailsColumnId.NAME, DetailsColumnId.MODIFIED, DetailsColumnId.TYPE, DetailsColumnId.SIZE),
            cfg.orderedVisibleColumns(),
        )
        assertEquals(DetailsColumnId.entries.toList(), cfg.normalized().columnOrder)
    }

    @Test
    fun nameColumn_isLockedAndCannotBeHiddenOrMovedOutOfIndexZero() {
        val cfg = DetailsColumnConfig.DEFAULT
        val afterToggle = cfg.toggleColumn(DetailsColumnId.NAME)
        assertTrue(afterToggle.isVisible(DetailsColumnId.NAME))

        val afterSetFalse = cfg.setColumnVisible(DetailsColumnId.NAME, false)
        assertTrue(afterSetFalse.isVisible(DetailsColumnId.NAME))

        val afterMoveNameDown = cfg.moveColumn(DetailsColumnId.NAME, +2)
        assertEquals(DetailsColumnId.NAME, afterMoveNameDown.columnOrder.first())

        val afterMoveSecondUp = cfg.moveColumn(DetailsColumnId.MODIFIED, -1)
        assertEquals(DetailsColumnId.NAME, afterMoveSecondUp.columnOrder[0])
        assertEquals(DetailsColumnId.MODIFIED, afterMoveSecondUp.columnOrder[1])
    }

    @Test
    fun toggleAndReorderColumns_updatesOrderedVisibleColumnsAccurately() {
        var cfg = DetailsColumnConfig.DEFAULT
            .setColumnVisible(DetailsColumnId.MODE, true)
            .setColumnVisible(DetailsColumnId.EXTENSION, true)
            .setColumnVisible(DetailsColumnId.TYPE, false)

        // Move EXTENSION up 3 slots (above SIZE)
        cfg = cfg.moveColumn(DetailsColumnId.EXTENSION, -3)
        val visible = cfg.orderedVisibleColumns()
        assertEquals(DetailsColumnId.NAME, visible.first())
        assertFalse(DetailsColumnId.TYPE in visible)
        assertTrue(DetailsColumnId.MODE in visible)
        assertTrue(visible.indexOf(DetailsColumnId.EXTENSION) < visible.indexOf(DetailsColumnId.SIZE))
    }

    @Test
    fun autoFitColumnAndAll_expandsToFitLongestEntriesWithinBounds() {
        val entries = listOf(
            entry("a.txt"),
            entry(
                name = "very_long_developer_diagnostic_report_2026_中文测试文件名.json",
                symlinkTarget = "/data/local/tmp/target_symlink_destination",
                selinux = "u:object_r:app_data_file:s0:c512,c768",
            ),
        )
        val fittedName = DetailsColumnConfig.computeAutoFitWidthDp(DetailsColumnId.NAME, entries)
        assertTrue("Long name should auto-fit wider than default 240 dp, got $fittedName", fittedName > 280f)
        assertTrue(fittedName <= DetailsColumnId.NAME.maxWidthDp)

        val fittedAll = DetailsColumnConfig.DEFAULT
            .setColumnVisible(DetailsColumnId.SELINUX, true)
            .autoFitAllVisible(entries)
        val selinuxW = fittedAll.widthDpFor(DetailsColumnId.SELINUX)
        assertTrue("SELinux width should fit context string, got $selinuxW", selinuxW >= 240f)
    }

    @Test
    fun resolveTableLayout_expandsNameWhenSpareSpaceAndEnablesHScrollWhenOverflowing() {
        val wideLayout = DetailsColumnConfig.DEFAULT.resolveTableLayout(viewportWidthDp = 1000f)
        assertFalse(wideLayout.needsHorizontalScroll)
        assertEquals(1000f, wideLayout.tableWidthDp, 0.5f)
        assertTrue(
            "NAME column should expand beyond default 240 dp on 1000 dp viewport",
            (wideLayout.columnWidthsDp[DetailsColumnId.NAME] ?: 0f) > 350f,
        )

        val allEnabled = DetailsColumnConfig(
            visibleColumns = DetailsColumnId.entries.toSet(),
        )
        val narrowLayout = allEnabled.resolveTableLayout(viewportWidthDp = 480f)
        assertTrue("Overflowing columns must enable synchronized horizontal scroll", narrowLayout.needsHorizontalScroll)
        assertEquals("Never silently hide user-selected columns", 9, narrowLayout.visibleColumns.size)
        assertTrue(narrowLayout.tableWidthDp > 480f)
    }

    @Test
    fun settingsRepository_persistsAndRestoresDetailsColumnConfig() {
        val tmpDir = Files.createTempDirectory("fts_v16_step3_cols").toFile()
        try {
            val repo1 = AppSettingsRepository(tmpDir)
            val custom = DetailsColumnConfig.DEFAULT
                .setColumnVisible(DetailsColumnId.MODE, true)
                .setColumnVisible(DetailsColumnId.EXTENSION, true)
                .setColumnVisible(DetailsColumnId.TYPE, false)
                .moveColumn(DetailsColumnId.EXTENSION, -3)
                .resizeColumn(DetailsColumnId.MODIFIED, 196f)
                .resizeColumn(DetailsColumnId.SIZE, 999f) // should clamp to maxWidthDp
            repo1.update { it.copy(detailsColumns = custom) }

            val repo2 = AppSettingsRepository(tmpDir)
            val restored = repo2.current.detailsColumns
            assertEquals(custom.orderedVisibleColumns(), restored.orderedVisibleColumns())
            assertEquals(196f, restored.widthDpFor(DetailsColumnId.MODIFIED), 0.01f)
            assertEquals(DetailsColumnId.SIZE.maxWidthDp, restored.widthDpFor(DetailsColumnId.SIZE), 0.01f)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun explorerController_sortsByNewOwnerAndExtensionFields() {
        val controller = ExplorerController(repository = MockVfsRepository())
        controller.setSortField(SortField.EXTENSION)
        assertEquals(SortField.EXTENSION, controller.state.focusedTab.sortField)
        val files = controller.state.focusedTab.entries.filter { !it.isDirectory }
        if (files.size >= 2) {
            for (i in 0 until files.lastIndex) {
                assertTrue(files[i].extensionLower <= files[i + 1].extensionLower)
            }
        }
        controller.setSortField(SortField.OWNER)
        assertEquals(SortField.OWNER, controller.state.focusedTab.sortField)
    }
}
