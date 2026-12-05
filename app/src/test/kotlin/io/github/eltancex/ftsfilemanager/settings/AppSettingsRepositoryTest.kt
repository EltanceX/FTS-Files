package io.github.eltancex.ftsfilemanager.settings

import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerDialogState
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import io.github.eltancex.ftsfilemanager.vfs.SortDirection
import io.github.eltancex.ftsfilemanager.vfs.SortField
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppSettingsRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun simpleJsonCodecRoundTripsEscapesUnicodeAndMaxLong() {
        val payload = mapOf(
            "text" to "中文/路径 \"quoted\" \\ slash\nline2\tTabbed",
            "flagTrue" to true,
            "flagFalse" to false,
            "nil" to null,
            "maxLong" to Long.MAX_VALUE,
            "nested" to listOf(mapOf("a" to 1, "b" to "ok"), 42L),
        )
        val encoded = SimpleJsonCodec.encode(payload)
        val decoded = SimpleJsonCodec.decodeObject(encoded)
        assertNotNull(decoded)
        assertEquals("中文/路径 \"quoted\" \\ slash\nline2\tTabbed", decoded!!["text"])
        assertEquals(true, decoded["flagTrue"])
        assertEquals(false, decoded["flagFalse"])
        assertNull(decoded["nil"])
        assertEquals(Long.MAX_VALUE, (decoded["maxLong"] as Number).toLong())
        val nested = decoded["nested"] as List<*>
        assertEquals(2, nested.size)
        assertEquals("ok", (nested[0] as Map<*, *>)["b"])
    }

    @Test
    fun settingsPersistReloadAndResetDefaults() {
        val dir = tmp.newFolder("settings_store")
        val repo1 = AppSettingsRepository(dir)
        assertEquals(AppSettings(), repo1.current)

        repo1.update {
            it.copy(
                themePreference = ThemePreference.DARK,
                immersiveStatusBar = true,
                startupTabPolicy = StartupTabPolicy.RESET_DEFAULT,
                openTextWithBuiltInEditor = false,
                maxInlineTextEditBytes = 4L * 1024L * 1024L,
                openImagesWithBuiltInViewer = true,
                maxInlineImageBytes = Long.MAX_VALUE,
                pinnedQuickAccess = listOf(
                    PinnedQuickAccessItem("/storage/emulated/0/Work", "工作区", AccessBackend.ORDINARY),
                    PinnedQuickAccessItem("/data/local/tmp", "Tmp Root", AccessBackend.ROOT),
                ),
            )
        }

        // Reload from disk in a fresh repository instance
        val repo2 = AppSettingsRepository(dir)
        val loaded = repo2.current
        assertEquals(ThemePreference.DARK, loaded.themePreference)
        assertTrue(loaded.immersiveStatusBar)
        assertEquals(StartupTabPolicy.RESET_DEFAULT, loaded.startupTabPolicy)
        assertFalse(loaded.openTextWithBuiltInEditor)
        assertEquals(4L * 1024L * 1024L, loaded.maxInlineTextEditBytes)
        assertTrue(loaded.openImagesWithBuiltInViewer)
        assertEquals(Long.MAX_VALUE, loaded.maxInlineImageBytes)
        assertEquals(2, loaded.pinnedQuickAccess?.size)
        assertEquals("/data/local/tmp", loaded.pinnedQuickAccess?.get(1)?.path)
        assertEquals(AccessBackend.ROOT, loaded.pinnedQuickAccess?.get(1)?.backend)

        repo2.resetDefaults()
        val repo3 = AppSettingsRepository(dir)
        assertEquals(AppSettings(), repo3.current)
    }

    @Test
    fun corruptSettingsFileFallsBackCleanly() {
        val dir = tmp.newFolder("corrupt_store")
        File(dir, "fts_settings.json").writeText("{not valid json")
        File(dir, "fts_session.json").writeText("[]")
        val repo = AppSettingsRepository(dir)
        assertEquals(AppSettings(), repo.current)
        assertNull(repo.loadSession())
    }

    @Test
    fun sessionSaveRestoreAndResetInExplorerController() {
        val dir = tmp.newFolder("session_store")
        val repo = AppSettingsRepository(dir)
        assertFalse(repo.sessionExists.value)

        // Mutate first controller state
        val c1 = ExplorerController(repository = MockVfsRepository())
        c1.navigateTo("/storage/emulated/0/Download")
        c1.toggleHidden()
        c1.setSortField(SortField.SIZE)
        c1.addTab("/storage/emulated/0/Android/data", AccessBackend.SHIZUKU)
        c1.toggleSplitView()
        c1.setViewMode(ViewLayoutMode.GRID)
        c1.openSettingsDialog()
        assertEquals(ExplorerDialogState.Settings, c1.state.activeDialog)

        val snapshot = c1.exportSessionSnapshot()
        repo.saveSession(snapshot)
        assertTrue(repo.sessionExists.value)

        // Reload into a brand-new controller (RESTORE_HISTORY policy)
        val reloadedSnapshot = AppSettingsRepository(dir).loadSession()
        assertNotNull(reloadedSnapshot)
        val c2 = ExplorerController(
            repository = MockVfsRepository(),
            initialSession = reloadedSnapshot,
        )
        assertEquals(snapshot.primaryTabs.size, c2.state.primaryTabs.size)
        assertEquals("/storage/emulated/0/Download", c2.state.primaryTabs.first().path)
        assertTrue(c2.state.primaryTabs.first().showHidden)
        assertEquals(SortField.SIZE, c2.state.primaryTabs.first().sortField)
        assertEquals(SortDirection.ASC, c2.state.primaryTabs.first().sortDirection)
        assertEquals("/storage/emulated/0/Android/data", c2.state.activePrimaryTab.path)
        assertEquals(AccessBackend.SHIZUKU, c2.state.activePrimaryTab.backend)
        assertTrue(c2.state.isSplitView)
        assertEquals(ViewLayoutMode.GRID, c2.state.viewMode)

        // Clear session & create default controller (RESET_DEFAULT policy)
        repo.clearSession()
        assertFalse(repo.sessionExists.value)
        assertNull(repo.loadSession())

        val cReset = ExplorerController(repository = MockVfsRepository(), initialSession = null)
        assertFalse(cReset.state.isSplitView)
        assertEquals(ViewLayoutMode.DETAILS, cReset.state.viewMode)
    }
}
