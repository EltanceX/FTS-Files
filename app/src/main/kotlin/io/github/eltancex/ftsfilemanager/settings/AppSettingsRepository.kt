package io.github.eltancex.ftsfilemanager.settings

import android.content.Context
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.InputInteractionMode
import io.github.eltancex.ftsfilemanager.vfs.RightPaneMode
import io.github.eltancex.ftsfilemanager.vfs.SortDirection
import io.github.eltancex.ftsfilemanager.vfs.SortField
import io.github.eltancex.ftsfilemanager.vfs.ViewLayoutMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Lightweight, zero-dependency JSON repository stored strictly inside the app's ordinary-UID
 * private directory (`filesDir/fts_settings.json` & `filesDir/fts_session.json`).
 * Loads synchronously in <2ms on startup so theme, immersive bar, and restored tabs never flicker.
 */
class AppSettingsRepository(
    private val storageDir: File,
) {
    private val lock = Any()
    private val settingsFile = File(storageDir, "fts_settings.json")
    private val sessionFile = File(storageDir, "fts_session.json")

    private val _settings = MutableStateFlow(loadSettingsFromDisk())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _sessionExists = MutableStateFlow(sessionFile.isFile)
    val sessionExists: StateFlow<Boolean> = _sessionExists.asStateFlow()

    val current: AppSettings
        get() = _settings.value

    fun update(transform: (AppSettings) -> AppSettings): AppSettings {
        synchronized(lock) {
            val next = transform(_settings.value)
            _settings.value = next
            writeAtomic(settingsFile, encodeSettings(next))
            return next
        }
    }

    fun resetDefaults(): AppSettings = update { AppSettings() }

    fun loadSession(): ExplorerSessionSnapshot? {
        synchronized(lock) {
            if (!sessionFile.isFile) return null
            val raw = runCatching { sessionFile.readText(StandardCharsets.UTF_8) }.getOrNull() ?: return null
            val map = SimpleJsonCodec.decodeObject(raw) ?: return null
            val primaryList = (map["primaryTabs"] as? List<*>)
                ?.mapNotNull { decodeTabSnapshot(it as? Map<*, *>) }
                .orEmpty()
            if (primaryList.isEmpty()) return null
            val activeIndex = (map["activePrimaryIndex"] as? Number)?.toInt()
                ?.coerceIn(0, primaryList.lastIndex) ?: 0
            val secondary = decodeTabSnapshot(map["secondaryTab"] as? Map<*, *>)
            val isSplit = map["isSplitView"] as? Boolean ?: false
            val viewMode = runCatching {
                ViewLayoutMode.valueOf(map["viewMode"] as? String ?: ViewLayoutMode.DETAILS.name)
            }.getOrDefault(ViewLayoutMode.DETAILS)
            val rightPaneMode = runCatching {
                RightPaneMode.valueOf(map["rightPaneMode"] as? String ?: RightPaneMode.DETAILS.name)
            }.getOrDefault(RightPaneMode.DETAILS)
            return ExplorerSessionSnapshot(
                primaryTabs = primaryList,
                activePrimaryIndex = activeIndex,
                secondaryTab = secondary,
                isSplitView = isSplit,
                viewMode = viewMode,
                rightPaneMode = rightPaneMode,
            )
        }
    }

    fun saveSession(snapshot: ExplorerSessionSnapshot) {
        if (snapshot.primaryTabs.isEmpty()) return
        synchronized(lock) {
            val payload = LinkedHashMap<String, Any?>().apply {
                put("primaryTabs", snapshot.primaryTabs.map(::encodeTabSnapshot))
                put("activePrimaryIndex", snapshot.activePrimaryIndex.coerceIn(0, snapshot.primaryTabs.lastIndex))
                put("secondaryTab", snapshot.secondaryTab?.let(::encodeTabSnapshot))
                put("isSplitView", snapshot.isSplitView)
                put("viewMode", snapshot.viewMode.name)
                put("rightPaneMode", snapshot.rightPaneMode.name)
            }
            writeAtomic(sessionFile, SimpleJsonCodec.encode(payload))
            _sessionExists.value = sessionFile.isFile
        }
    }

    fun clearSession() {
        synchronized(lock) {
            if (sessionFile.exists()) {
                runCatching { sessionFile.delete() }
            }
            _sessionExists.value = false
        }
    }

    private fun loadSettingsFromDisk(): AppSettings {
        if (!settingsFile.isFile) return AppSettings()
        val raw = runCatching { settingsFile.readText(StandardCharsets.UTF_8) }.getOrNull() ?: return AppSettings()
        val map = SimpleJsonCodec.decodeObject(raw) ?: return AppSettings()
        val pinsRaw = map["pinnedQuickAccess"]
        val pinnedList = if (pinsRaw is List<*>) {
            pinsRaw.mapNotNull { item ->
                val obj = item as? Map<*, *> ?: return@mapNotNull null
                val path = obj["path"] as? String ?: return@mapNotNull null
                val label = obj["label"] as? String ?: return@mapNotNull null
                val backend = runCatching {
                    AccessBackend.valueOf(obj["backend"] as? String ?: AccessBackend.ORDINARY.name)
                }.getOrDefault(AccessBackend.ORDINARY)
                PinnedQuickAccessItem(path = path, label = label, backend = backend)
            }
        } else {
            null
        }
        val rulesRaw = map["defaultOpenRules"]
        val defaultOpenRules = LinkedHashMap<String, DefaultOpenTarget>()
        if (rulesRaw is Map<*, *>) {
            for ((rawKey, rawValue) in rulesRaw) {
                val key = (rawKey as? String)?.trim()?.lowercase()?.removePrefix(".")
                    ?.takeIf { it.isNotEmpty() } ?: continue
                val obj = rawValue as? Map<*, *> ?: continue
                val decoded = decodeDefaultOpenTarget(obj) ?: continue
                defaultOpenRules[key] = decoded
            }
        }
        val inputInteractionMode = runCatching {
            val rawMode = map["inputInteractionMode"] as? String
            if (rawMode != null) InputInteractionMode.valueOf(rawMode) else InputInteractionMode.AUTO
        }.getOrDefault(InputInteractionMode.AUTO)
        return AppSettings(
            themePreference = ThemePreference.fromKey(map["themePreference"] as? String),
            immersiveStatusBar = map["immersiveStatusBar"] as? Boolean ?: false,
            inputInteractionMode = inputInteractionMode,
            startupTabPolicy = StartupTabPolicy.fromKey(map["startupTabPolicy"] as? String),
            openTextWithBuiltInEditor = map["openTextWithBuiltInEditor"] as? Boolean ?: true,
            maxInlineTextEditBytes = (map["maxInlineTextEditBytes"] as? Number)?.toLong()
                ?: AppSettings.DEFAULT_MAX_INLINE_TEXT_BYTES,
            openImagesWithBuiltInViewer = map["openImagesWithBuiltInViewer"] as? Boolean ?: true,
            maxInlineImageBytes = (map["maxInlineImageBytes"] as? Number)?.toLong()
                ?: AppSettings.DEFAULT_MAX_INLINE_IMAGE_BYTES,
            openPdfWithBuiltInViewer = map["openPdfWithBuiltInViewer"] as? Boolean ?: true,
            openFontsWithBuiltInViewer = map["openFontsWithBuiltInViewer"] as? Boolean ?: true,
            openAudioWithBuiltInPlayer = map["openAudioWithBuiltInPlayer"] as? Boolean ?: true,
            openVideoWithBuiltInPlayer = map["openVideoWithBuiltInPlayer"] as? Boolean ?: true,
            allowConcurrentAudioPlayback = map["allowConcurrentAudioPlayback"] as? Boolean ?: false,
            audioRelativeVolume = (map["audioRelativeVolume"] as? Number)?.toFloat()
                ?.takeIf { it.isFinite() }
                ?.coerceIn(0f, 1f)
                ?: 1.0f,
            midiSoundFontPath = (map["midiSoundFontPath"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
            leftSidebarWidthDp = (map["leftSidebarWidthDp"] as? Number)?.toFloat()
                ?.let(PaneLayoutBounds::clampLeftSidebarWidth)
                ?: PaneLayoutBounds.DEFAULT_LEFT_SIDEBAR_DP,
            detailsPaneWidthDp = (map["detailsPaneWidthDp"] as? Number)?.toFloat()
                ?.let(PaneLayoutBounds::clampDetailsPaneWidth)
                ?: PaneLayoutBounds.DEFAULT_DETAILS_PANE_DP,
            previewPaneWidthDp = (map["previewPaneWidthDp"] as? Number)?.toFloat()
                ?.coerceIn(PaneLayoutBounds.MIN_PREVIEW_PANE_DP, PaneLayoutBounds.MAX_PREVIEW_PANE_DP)
                ?: PaneLayoutBounds.DEFAULT_PREVIEW_PANE_DP,
            detailsColumns = decodeDetailsColumns(map["detailsColumns"] as? Map<*, *>),
            pinnedQuickAccess = pinnedList,
            defaultOpenRules = defaultOpenRules,
        )
    }

    private fun encodeSettings(s: AppSettings): String {
        val map = LinkedHashMap<String, Any?>().apply {
            put("themePreference", s.themePreference.key)
            put("immersiveStatusBar", s.immersiveStatusBar)
            put("inputInteractionMode", s.inputInteractionMode.name)
            put("startupTabPolicy", s.startupTabPolicy.key)
            put("openTextWithBuiltInEditor", s.openTextWithBuiltInEditor)
            put("maxInlineTextEditBytes", s.maxInlineTextEditBytes)
            put("openImagesWithBuiltInViewer", s.openImagesWithBuiltInViewer)
            put("maxInlineImageBytes", s.maxInlineImageBytes)
            put("openPdfWithBuiltInViewer", s.openPdfWithBuiltInViewer)
            put("openFontsWithBuiltInViewer", s.openFontsWithBuiltInViewer)
            put("openAudioWithBuiltInPlayer", s.openAudioWithBuiltInPlayer)
            put("openVideoWithBuiltInPlayer", s.openVideoWithBuiltInPlayer)
            put("allowConcurrentAudioPlayback", s.allowConcurrentAudioPlayback)
            put("audioRelativeVolume", s.audioRelativeVolume.coerceIn(0f, 1f).toDouble())
            put("midiSoundFontPath", s.midiSoundFontPath?.trim()?.takeIf { it.isNotEmpty() })
            put("leftSidebarWidthDp", PaneLayoutBounds.clampLeftSidebarWidth(s.leftSidebarWidthDp).toDouble())
            put("detailsPaneWidthDp", PaneLayoutBounds.clampDetailsPaneWidth(s.detailsPaneWidthDp).toDouble())
            put(
                "previewPaneWidthDp",
                s.previewPaneWidthDp.coerceIn(
                    PaneLayoutBounds.MIN_PREVIEW_PANE_DP,
                    PaneLayoutBounds.MAX_PREVIEW_PANE_DP,
                ).toDouble(),
            )
            put("detailsColumns", encodeDetailsColumns(s.detailsColumns))
            put(
                "pinnedQuickAccess",
                s.pinnedQuickAccess?.map { pin ->
                    mapOf(
                        "path" to pin.path,
                        "label" to pin.label,
                        "backend" to pin.backend.name,
                    )
                },
            )
            put(
                "defaultOpenRules",
                LinkedHashMap<String, Any?>().apply {
                    s.defaultOpenRules.forEach { (key, target) ->
                        val normKey = key.trim().lowercase().removePrefix(".")
                        if (normKey.isNotEmpty()) {
                            put(normKey, encodeDefaultOpenTarget(target))
                        }
                    }
                },
            )
        }
        return SimpleJsonCodec.encode(map)
    }

    private fun encodeDetailsColumns(config: DetailsColumnConfig): Map<String, Any?> {
        val norm = config.normalized()
        return LinkedHashMap<String, Any?>().apply {
            put("order", norm.columnOrder.map { it.key })
            put("visible", norm.columnOrder.filter { it in norm.visibleColumns }.map { it.key })
            put(
                "widthsDp",
                LinkedHashMap<String, Any?>().apply {
                    norm.widthsDp.forEach { (col, width) ->
                        put(col.key, col.clampWidth(width).toDouble())
                    }
                },
            )
        }
    }

    private fun decodeDetailsColumns(obj: Map<*, *>?): DetailsColumnConfig {
        if (obj == null) return DetailsColumnConfig.DEFAULT
        val orderList = (obj["order"] as? List<*>)
            ?.mapNotNull { DetailsColumnId.fromKey(it as? String) }
            .orEmpty()
            .ifEmpty { DetailsColumnConfig.DEFAULT_ORDER }
        val visibleRaw = obj["visible"] as? List<*>
        val visibleSet = if (visibleRaw != null) {
            visibleRaw.mapNotNullTo(LinkedHashSet()) { DetailsColumnId.fromKey(it as? String) }
        } else {
            DetailsColumnConfig.DEFAULT_VISIBLE
        }
        val widthsMap = LinkedHashMap<DetailsColumnId, Float>()
        val widthsRaw = obj["widthsDp"] as? Map<*, *>
        if (widthsRaw != null) {
            for ((k, v) in widthsRaw) {
                val col = DetailsColumnId.fromKey(k as? String) ?: continue
                val w = (v as? Number)?.toFloat() ?: continue
                if (w.isFinite()) {
                    widthsMap[col] = col.clampWidth(w)
                }
            }
        }
        return DetailsColumnConfig(
            columnOrder = orderList,
            visibleColumns = visibleSet,
            widthsDp = widthsMap,
        ).normalized()
    }

    private fun encodeDefaultOpenTarget(target: DefaultOpenTarget): Map<String, Any?> = when (target) {
        is DefaultOpenTarget.BuiltIn -> mapOf(
            "kind" to "builtin",
            "target" to target.target.key,
        )
        is DefaultOpenTarget.ExternalApp -> LinkedHashMap<String, Any?>().apply {
            put("kind", "external")
            put("packageName", target.packageName)
            put("activityName", target.activityName)
            put("appLabel", target.appLabel)
            if (!target.mimeOverride.isNullOrBlank()) {
                put("mimeOverride", target.mimeOverride)
            }
        }
    }

    private fun decodeDefaultOpenTarget(obj: Map<*, *>): DefaultOpenTarget? {
        return when (obj["kind"] as? String) {
            "builtin" -> {
                val target = BuiltInOpenTarget.fromKey(obj["target"] as? String) ?: return null
                DefaultOpenTarget.BuiltIn(target)
            }
            "external" -> {
                val pkg = (obj["packageName"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                val act = (obj["activityName"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                val label = (obj["appLabel"] as? String)?.trim().orEmpty().ifEmpty { pkg }
                val mimeOverride = (obj["mimeOverride"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                DefaultOpenTarget.ExternalApp(
                    packageName = pkg,
                    activityName = act,
                    appLabel = label,
                    mimeOverride = mimeOverride,
                )
            }
            else -> null
        }
    }

    private fun encodeTabSnapshot(tab: SavedTabSnapshot): Map<String, Any?> = mapOf(
        "path" to tab.path,
        "title" to tab.title,
        "backend" to tab.backend.name,
        "showHidden" to tab.showHidden,
        "sortField" to tab.sortField.name,
        "sortDirection" to tab.sortDirection.name,
    )

    private fun decodeTabSnapshot(obj: Map<*, *>?): SavedTabSnapshot? {
        if (obj == null) return null
        val path = (obj["path"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val title = (obj["title"] as? String)?.takeIf { it.isNotBlank() } ?: path
        val backend = runCatching {
            AccessBackend.valueOf(obj["backend"] as? String ?: AccessBackend.ORDINARY.name)
        }.getOrDefault(AccessBackend.ORDINARY)
        val showHidden = obj["showHidden"] as? Boolean ?: false
        val sortField = runCatching {
            SortField.valueOf(obj["sortField"] as? String ?: SortField.NAME.name)
        }.getOrDefault(SortField.NAME)
        val sortDirection = runCatching {
            SortDirection.valueOf(obj["sortDirection"] as? String ?: SortDirection.ASC.name)
        }.getOrDefault(SortDirection.ASC)
        return SavedTabSnapshot(
            path = path,
            title = title,
            backend = backend,
            showHidden = showHidden,
            sortField = sortField,
            sortDirection = sortDirection,
        )
    }

    private fun writeAtomic(target: File, content: String) {
        runCatching {
            storageDir.mkdirs()
            val tmp = File(storageDir, "${target.name}.tmp")
            tmp.writeText(content, StandardCharsets.UTF_8)
            if (target.exists() && !tmp.renameTo(target)) {
                target.writeText(content, StandardCharsets.UTF_8)
                tmp.delete()
            } else if (!target.exists()) {
                if (!tmp.renameTo(target)) {
                    target.writeText(content, StandardCharsets.UTF_8)
                    tmp.delete()
                }
            }
        }
    }

    companion object {
        @Volatile
        private var sharedInstance: AppSettingsRepository? = null

        fun getShared(context: Context): AppSettingsRepository {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: AppSettingsRepository(context.applicationContext.filesDir).also {
                    sharedInstance = it
                }
            }
        }
    }
}
