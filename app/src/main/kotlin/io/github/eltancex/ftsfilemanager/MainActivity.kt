package io.github.eltancex.ftsfilemanager

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import io.github.eltancex.ftsfilemanager.jobs.FileJobForegroundService
import io.github.eltancex.ftsfilemanager.jobs.FileJobManager
import io.github.eltancex.ftsfilemanager.nativebridge.CapabilitySnapshot
import io.github.eltancex.ftsfilemanager.nativebridge.NativeProbe
import io.github.eltancex.ftsfilemanager.open.ExternalOpener
import io.github.eltancex.ftsfilemanager.preview.MediaPreviewLoader
import io.github.eltancex.ftsfilemanager.privileged.BackendAwareOpsProvider
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.AppSettingsRepository
import io.github.eltancex.ftsfilemanager.settings.StartupTabPolicy
import io.github.eltancex.ftsfilemanager.settings.ThemePreference
import io.github.eltancex.ftsfilemanager.shortcut.DesktopShortcutManager
import io.github.eltancex.ftsfilemanager.shortcut.ShortcutLaunchRequest
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerController
import io.github.eltancex.ftsfilemanager.ui.explorer.ExplorerScreen
import io.github.eltancex.ftsfilemanager.ui.fluent2.FluentTheme
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.InputInteractionMode
import io.github.eltancex.ftsfilemanager.vfs.MockVfsRepository
import io.github.eltancex.ftsfilemanager.vfs.OrdinaryPosixVfsRepository
import io.github.eltancex.ftsfilemanager.viewer.FontSessionLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_USE_MOCK_VFS = "fts_use_mock_vfs"
        const val EXTRA_INITIAL_PATH = "fts_initial_path"
    }

    private lateinit var controller: ExplorerController
    private lateinit var previewLoader: MediaPreviewLoader
    private var sharedJobManager: FileJobManager? = null
    private var privilegedManager: PrivilegedBackendManager? = null
    private var remoteManager: RemoteConnectionManager? = null
    private var settingsRepository: AppSettingsRepository? = null
    private var sessionExplicitlyCleared = false
    private var capabilitiesState by mutableStateOf<CapabilitySnapshot?>(null)
    private var lastAllFilesGranted: Boolean? = null
    private var hardwareKeyHandler: ((KeyEvent) -> Boolean)? = null
    private var pendingShortcutLaunch by mutableStateOf<ShortcutLaunchRequest?>(null)
    internal var onGracefulExitTestHook: (() -> Unit)? = null

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val handler = hardwareKeyHandler
            if (handler != null && handler(event)) {
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch(Dispatchers.IO) {
            FontSessionLoader.cleanupStaleCache(applicationContext.cacheDir)
        }

        val useMock = intent?.getBooleanExtra(EXTRA_USE_MOCK_VFS, false) == true
        val initialCaps = NativeProbe.collect(applicationContext)
        capabilitiesState = initialCaps
        lastAllFilesGranted = initialCaps.allFilesAccessGranted

        val settingsRepo = if (useMock) null else AppSettingsRepository.getShared(applicationContext)
        settingsRepository = settingsRepo
        val privMgr = if (useMock) null else PrivilegedBackendManager.getShared(applicationContext)
        privilegedManager = privMgr
        val remMgr = if (useMock) null else RemoteConnectionManager.getShared(applicationContext)
        remoteManager = remMgr

        val repository = if (useMock) {
            MockVfsRepository()
        } else {
            OrdinaryPosixVfsRepository(applicationContext, privMgr, remMgr)
        }
        val jobs = if (useMock) {
            null
        } else {
            val opsProvider = privMgr?.let { BackendAwareOpsProvider(it, remMgr) }
            FileJobManager.getShared(
                opsResolver = opsProvider?.let { provider -> provider::resolveAdapter },
                dualOpsResolver = opsProvider?.let { provider -> provider::resolvePair },
                onForegroundNeeded = { active ->
                    if (active) FileJobForegroundService.ensureStarted(applicationContext)
                },
                isBackendAvailable = { backend ->
                    when {
                        backend == AccessBackend.ORDINARY -> true
                        backend == AccessBackend.ROOT -> privMgr?.state?.value?.root?.isConnected == true
                        backend == AccessBackend.SHIZUKU -> privMgr?.state?.value?.shizuku?.isConnected == true
                        backend.isRemote -> remMgr != null
                        else -> true
                    }
                },
            )
        }
        sharedJobManager = jobs
        val initialPath = intent?.getStringExtra(EXTRA_INITIAL_PATH)
        val initialShortcut = DesktopShortcutManager.extractLaunchRequest(intent)
        pendingShortcutLaunch = initialShortcut
        val restoredSession = if (
            !useMock &&
            initialPath.isNullOrBlank() &&
            initialShortcut == null &&
            settingsRepo != null &&
            settingsRepo.current.startupTabPolicy == StartupTabPolicy.RESTORE_HISTORY
        ) {
            settingsRepo.loadSession()
        } else {
            null
        }
        controller = ExplorerController(
            repository = repository,
            asyncScope = if (useMock) null else lifecycleScope,
            jobManager = jobs,
            initialSession = restoredSession,
            initialInputMode = settingsRepo?.current?.inputInteractionMode ?: InputInteractionMode.AUTO,
        )
        if (!initialPath.isNullOrBlank()) {
            controller.navigateTo(initialPath)
        }
        previewLoader = MediaPreviewLoader(applicationContext)

        setContent {
            val systemDark = isSystemInDarkTheme()
            var mockSettings by remember { mutableStateOf(AppSettings()) }
            val currentSettings = if (settingsRepo != null) {
                settingsRepo.settings.collectAsState().value
            } else {
                mockSettings
            }
            val hasSavedSession = if (settingsRepo != null) {
                settingsRepo.sessionExists.collectAsState().value
            } else {
                false
            }
            // Keep State<ExplorerUiState> unread at root scope so selection/scroll updates
            // never recompose MainActivity/FluentTheme; derivedStateOf only fires on session topology changes.
            val uiStateHolder = controller.uiState.collectAsState()
            val liveSessionSnapshot by remember(controller) {
                derivedStateOf {
                    val s = uiStateHolder.value
                    val activeIdx = s.primaryTabs.indexOfFirst { it.id == s.activePrimaryTabId }.coerceAtLeast(0)
                    io.github.eltancex.ftsfilemanager.settings.ExplorerSessionSnapshot(
                        primaryTabs = s.primaryTabs.map { tab ->
                            io.github.eltancex.ftsfilemanager.settings.SavedTabSnapshot(
                                path = tab.path,
                                title = tab.title,
                                backend = tab.backend,
                                showHidden = tab.showHidden,
                                sortField = tab.sortField,
                                sortDirection = tab.sortDirection,
                            )
                        },
                        activePrimaryIndex = activeIdx,
                        secondaryTab = io.github.eltancex.ftsfilemanager.settings.SavedTabSnapshot(
                            path = s.secondaryTab.path,
                            title = s.secondaryTab.title,
                            backend = s.secondaryTab.backend,
                            showHidden = s.secondaryTab.showHidden,
                            sortField = s.secondaryTab.sortField,
                            sortDirection = s.secondaryTab.sortDirection,
                        ),
                        isSplitView = s.isSplitView,
                        viewMode = s.viewMode,
                        rightPaneMode = s.rightPaneMode,
                    )
                }
            }
            LaunchedEffect(liveSessionSnapshot, currentSettings.startupTabPolicy) {
                if (settingsRepo != null && currentSettings.startupTabPolicy == StartupTabPolicy.RESTORE_HISTORY) {
                    sessionExplicitlyCleared = false
                    delay(400L)
                    withContext(Dispatchers.IO) {
                        settingsRepo.saveSession(liveSessionSnapshot)
                    }
                }
            }
            val isDarkTheme = when (currentSettings.themePreference) {
                ThemePreference.SYSTEM -> systemDark
                ThemePreference.LIGHT -> false
                ThemePreference.DARK -> true
            }
            val currentCaps = capabilitiesState ?: initialCaps

            fun updateSettings(transform: (AppSettings) -> AppSettings) {
                if (settingsRepo != null) {
                    settingsRepo.update(transform)
                } else {
                    mockSettings = transform(mockSettings)
                }
            }

            LaunchedEffect(isDarkTheme, currentSettings.immersiveStatusBar) {
                val barStyle = if (isDarkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
                val insetsController = WindowCompat.getInsetsController(window, window.decorView)
                insetsController.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (currentSettings.immersiveStatusBar) {
                    insetsController.hide(WindowInsetsCompat.Type.statusBars())
                } else {
                    insetsController.show(WindowInsetsCompat.Type.statusBars())
                }
            }

            FluentTheme(darkTheme = isDarkTheme) {
                ExplorerScreen(
                    capabilities = currentCaps,
                    isDarkTheme = isDarkTheme,
                    onToggleTheme = {
                        val nextPref = if (isDarkTheme) ThemePreference.LIGHT else ThemePreference.DARK
                        updateSettings { it.copy(themePreference = nextPref) }
                    },
                    controller = controller,
                    jobManager = sharedJobManager,
                    privilegedManager = privilegedManager,
                    remoteManager = remoteManager,
                    onRequestAllFilesPermission = ::openAllFilesAccessSettings,
                    onOpenNewWindow = ::openNewExplorerWindow,
                    onOpenExternal = { entry ->
                        ExternalOpener.openEntry(this@MainActivity, entry).onFailure { err ->
                            controller.showInfo(err.message ?: "无法外部打开: ${entry.name}")
                        }
                    },
                    loadThumbnail = if (useMock) null else previewLoader::loadThumbnail,
                    loadDetailsThumbnail = if (useMock) {
                        null
                    } else {
                        { entry, backend, targetPx ->
                            previewLoader.loadDetailsPreview(
                                entry = entry,
                                backend = backend,
                                targetPx = targetPx,
                                privilegedManager = privilegedManager,
                                remoteManager = remoteManager,
                            )
                        }
                    },
                    getCachedThumbnail = if (useMock) null else previewLoader::getCachedThumbnail,
                    settings = currentSettings,
                    hasSavedSession = hasSavedSession,
                    onUpdateSettings = ::updateSettings,
                    onClearSavedSession = {
                        sessionExplicitlyCleared = true
                        settingsRepo?.clearSession()
                    },
                    onResetSettings = {
                        if (settingsRepo != null) {
                            settingsRepo.resetDefaults()
                        } else {
                            mockSettings = AppSettings()
                        }
                    },
                    onRequestExitApp = ::performGracefulExit,
                    pendingShortcutLaunch = pendingShortcutLaunch,
                    onConsumeShortcutLaunch = { pendingShortcutLaunch = null },
                    onRegisterHardwareKeyHandler = { handler ->
                        hardwareKeyHandler = handler
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val shortcut = DesktopShortcutManager.extractLaunchRequest(intent)
        if (shortcut != null) {
            pendingShortcutLaunch = shortcut
            return
        }
        val pathExtra = intent.getStringExtra(EXTRA_INITIAL_PATH)
        if (!pathExtra.isNullOrBlank() && ::controller.isInitialized) {
            controller.navigateTo(pathExtra)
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

    override fun onPause() {
        persistSessionIfEnabled()
        super.onPause()
    }

    override fun onStop() {
        persistSessionIfEnabled()
        super.onStop()
    }

    private fun persistSessionIfEnabled() {
        val repo = settingsRepository ?: return
        if (sessionExplicitlyCleared || !::controller.isInitialized) return
        if (repo.current.startupTabPolicy == StartupTabPolicy.RESTORE_HISTORY) {
            repo.saveSession(controller.exportSessionSnapshot())
        }
    }

    override fun onDestroy() {
        if (::controller.isInitialized) {
            controller.dispose()
        }
        super.onDestroy()
    }

    internal fun performGracefulExit(onBeforeFinish: () -> Unit = {}) {
        // 1. Flush active session snapshot immediately if history restore is enabled
        persistSessionIfEnabled()
        // 2. Release Compose-owned resources (e.g., BuiltInAudioController)
        runCatching { onBeforeFinish() }
        // 3. Stop active watchers / listeners
        if (::controller.isInitialized) {
            runCatching { controller.dispose() }
        }
        // 4. Cancel active file jobs & stop foreground service
        runCatching { sharedJobManager?.cancelAllActive() }
        runCatching { FileJobForegroundService.stopIfRunning(applicationContext) }
        // 5. Disconnect remote drives and privileged backends cleanly
        runCatching { remoteManager?.disconnectAll() }
        runCatching { privilegedManager?.disconnectRoot() }
        runCatching { privilegedManager?.disconnectShizuku() }

        val testHook = onGracefulExitTestHook
        if (testHook != null) {
            testHook.invoke()
            return
        }
        finishAndRemoveTask()
        window.decorView.postDelayed(
            { Process.killProcess(Process.myPid()) },
            120L,
        )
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
