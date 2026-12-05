package io.github.eltancex.ftsfilemanager.settings

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode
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
class Step1SettingsSessionDeviceTest {
    private lateinit var testDir: File

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        testDir = File(ctx.cacheDir, "step1_settings_device_test_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        testDir.deleteRecursively()
    }

    @Test
    fun settingsAndSessionRoundTripOnDeviceStorage() {
        val repo1 = AppSettingsRepository(testDir)
        repo1.update {
            it.copy(
                themePreference = ThemePreference.LIGHT,
                immersiveStatusBar = true,
                startupTabPolicy = StartupTabPolicy.RESTORE_HISTORY,
                openTextWithBuiltInEditor = true,
                openImagesWithBuiltInViewer = false,
            )
        }

        val controller1 = ExplorerController(repository = MockVfsRepository())
        controller1.navigateTo("/storage/emulated/0/Documents")
        controller1.addTab("/data/local/tmp", AccessBackend.ROOT)
        controller1.setViewMode(ViewLayoutMode.COMPACT)
        repo1.saveSession(controller1.exportSessionSnapshot())

        val repo2 = AppSettingsRepository(testDir)
        assertEquals(ThemePreference.LIGHT, repo2.current.themePreference)
        assertTrue(repo2.current.immersiveStatusBar)
        assertEquals(StartupTabPolicy.RESTORE_HISTORY, repo2.current.startupTabPolicy)
        assertFalse(repo2.current.openImagesWithBuiltInViewer)
        assertTrue(repo2.sessionExists.value)

        val restored = repo2.loadSession()
        assertNotNull(restored)
        val controller2 = ExplorerController(repository = MockVfsRepository(), initialSession = restored)
        assertEquals("/data/local/tmp", controller2.state.activePrimaryTab.path)
        assertEquals(AccessBackend.ROOT, controller2.state.activePrimaryTab.backend)
        assertEquals(ViewLayoutMode.COMPACT, controller2.state.viewMode)

        repo2.clearSession()
        assertFalse(repo2.sessionExists.value)
        assertNull(repo2.loadSession())
    }
}
