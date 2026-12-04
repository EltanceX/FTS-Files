package io.github.eltancex.ftsfilemanager

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import io.github.eltancex.ftsfilemanager.jobs.FileJobForegroundService
import io.github.eltancex.ftsfilemanager.jobs.FileJobManager
import io.github.eltancex.ftsfilemanager.nativebridge.CapabilitySnapshot
import io.github.eltancex.ftsfilemanager.nativebridge.NativeProbe
import io.github.eltancex.ftsfilemanager.open.ExternalOpener
import io.github.eltancex.ftsfilemanager.preview.MediaPreviewLoader
import io.github.eltancex.ftsfilemanager.privileged.BackendAwareOpsProvider
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerScreen
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTheme
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import io.github.eltancex.ftsfilemanager.vfs.OrdinaryPosixVfsRepository

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_USE_MOCK_VFS = "fts_use_mock_vfs"
        const val EXTRA_INITIAL_PATH = "fts_initial_path"
    }

    private lateinit var controller: ExplorerController
    private lateinit var previewLoader: MediaPreviewLoader
    private var sharedJobManager: FileJobManager? = null
    private var privilegedManager: PrivilegedBackendManager? = null
    private var capabilitiesState by mutableStateOf<CapabilitySnapshot?>(null)
    private var lastAllFilesGranted: Boolean? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val useMock = intent?.getBooleanExtra(EXTRA_USE_MOCK_VFS, false) == true
        val initialCaps = NativeProbe.collect(applicationContext)
        capabilitiesState = initialCaps
        lastAllFilesGranted = initialCaps.allFilesAccessGranted

        val privMgr = if (useMock) null else PrivilegedBackendManager.getShared(applicationContext)
        privilegedManager = privMgr

        val repository = if (useMock) {
            MockVfsRepository()
        } else {
            OrdinaryPosixVfsRepository(applicationContext, privMgr)
        }
        val jobs = if (useMock) {
            null
        } else {
            val opsProvider = privMgr?.let { BackendAwareOpsProvider(it) }
            FileJobManager.getShared(
                opsResolver = opsProvider?.let { provider -> provider::resolveAdapter },
                onForegroundNeeded = { active ->
                    if (active) FileJobForegroundService.ensureStarted(applicationContext)
                },
            )
        }
        sharedJobManager = jobs
        controller = ExplorerController(
            repository = repository,
            asyncScope = if (useMock) null else lifecycleScope,
            jobManager = jobs,
        )
        val initialPath = intent?.getStringExtra(EXTRA_INITIAL_PATH)
        if (!initialPath.isNullOrBlank()) {
            controller.navigateTo(initialPath)
        }
        previewLoader = MediaPreviewLoader(applicationContext)

        setContent {
            val systemDark = isSystemInDarkTheme()
            var isDarkTheme by remember(systemDark) { mutableStateOf(systemDark) }
            val currentCaps = capabilitiesState ?: initialCaps

            LaunchedEffect(isDarkTheme) {
                val barStyle = if (isDarkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }

            FluentTheme(darkTheme = isDarkTheme) {
                ExplorerScreen(
                    capabilities = currentCaps,
                    isDarkTheme = isDarkTheme,
                    onToggleTheme = { isDarkTheme = !isDarkTheme },
                    controller = controller,
                    jobManager = sharedJobManager,
                    privilegedManager = privilegedManager,
                    onRequestAllFilesPermission = ::openAllFilesAccessSettings,
                    onOpenNewWindow = ::openNewExplorerWindow,
                    onOpenExternal = { entry ->
                        ExternalOpener.openEntry(this@MainActivity, entry).onFailure { err ->
                            controller.showInfo(err.message ?: "无法外部打开: ${entry.name}")
                        }
                    },
                    loadThumbnail = if (useMock) null else previewLoader::loadThumbnail,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        privilegedManager?.refreshShizukuAvailability()
        val updated = NativeProbe.collect(applicationContext)
        capabilitiesState = updated
        if (lastAllFilesGranted != updated.allFilesAccessGranted) {
            lastAllFilesGranted = updated.allFilesAccessGranted
            if (::controller.isInitialized) {
                controller.refreshAllSilent()
            }
        }
    }

    override fun onDestroy() {
        if (::controller.isInitialized) {
            controller.dispose()
        }
        super.onDestroy()
    }

    private fun openNewExplorerWindow(initialPath: String) {
        val next = Intent(this, MainActivity::class.java).apply {
            putExtra(EXTRA_INITIAL_PATH, initialPath)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                    Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT,
            )
        }
        runCatching { startActivity(next) }.onFailure {
            controller.showInfo("当前系统模式不支持并行打开新窗口")
        }
    }

    private fun openAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val pkgUri = Uri.parse("package:$packageName")
        val specific = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkgUri)
        val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        runCatching { startActivity(specific) }
            .recoverCatching { startActivity(fallback) }
            .onFailure {
                controller.showInfo("无法打开系统权限设置页，请在系统设置中授予所有文件访问权限")
            }
    }
}
