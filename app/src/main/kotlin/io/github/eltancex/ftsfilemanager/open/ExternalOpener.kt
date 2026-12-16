package io.github.eltancex.ftsfilemanager.open

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.io.File
import java.io.IOException

enum class OpenWithMimeCategory(
    val key: String,
    val label: String,
    val fixedMime: String?,
) {
    AUTO("auto", "自动识别", null),
    TEXT("text", "文本", "text/plain"),
    IMAGE("image", "图片", "image/*"),
    AUDIO("audio", "音频", "audio/*"),
    VIDEO("video", "视频", "video/*"),
    ALL("all", "全部 */*", "*/*"),
}

data class ExternalAppCandidate(
    val packageName: String,
    val activityName: String,
    val appLabel: String,
    val activityLabel: String,
    val mimeUsed: String,
    val isSystemDefault: Boolean = false,
) {
    val componentKey: String get() = "$packageName/$activityName"
}

sealed interface ExternalOpenResult {
    data object Opened : ExternalOpenResult
    data class TargetMissing(val message: String) : ExternalOpenResult
    data class Failed(val message: String) : ExternalOpenResult
}

object ExternalOpener {
    private val iconCache = object : LruCache<String, ImageBitmap>(64) {}

    private data class SharedPath(val root: File, val volume: String, val relative: String) {
        val file: File get() = if (relative.isEmpty()) root else File(root, relative)
        val restricted: Boolean
            get() = relative.startsWith("Android/") &&
                relative.substringAfter('/').substringBefore('/') in setOf("data", "obb", "sandbox")
    }

    fun detectMimeType(fileName: String): String = SelectedDocumentsProvider.mime(fileName)

    fun openEntry(activity: Activity, entry: FsEntry, mimeOverride: String? = null): Result<Unit> = runCatching {
        val intent = prepare(activity, entry, mimeOverride)
        launch(activity, intent)
    }

    /**
     * Queries installed external apps that can handle [entry] with [category] MIME filtering.
     * Does NOT issue a DocumentsProvider read token during discovery.
     */
    fun queryCandidateApps(
        context: Context,
        entry: FsEntry,
        category: OpenWithMimeCategory = OpenWithMimeCategory.AUTO,
    ): List<ExternalAppCandidate> {
        val pm = context.packageManager
        val detectedMime = if (entry.kind == FsEntryKind.DIRECTORY) {
            DocumentsContract.Document.MIME_TYPE_DIR
        } else {
            SelectedDocumentsProvider.mime(entry.name)
        }
        val primaryMime = category.fixedMime ?: detectedMime
        var effectiveMime = primaryMime
        var resolved = queryForMime(context, pm, effectiveMime)

        // If exact MIME under AUTO has no matches, try broad media/text family (e.g. text/*)
        if (resolved.isEmpty() && category == OpenWithMimeCategory.AUTO && '/' in primaryMime) {
            val major = primaryMime.substringBefore('/')
            if (major in setOf("text", "image", "audio", "video")) {
                val wildcardMime = "$major/*"
                if (wildcardMime != primaryMime) {
                    val broad = queryForMime(context, pm, wildcardMime)
                    if (broad.isNotEmpty()) {
                        effectiveMime = wildcardMime
                        resolved = broad
                    }
                }
            }
        }

        val defaultComponent = resolveDefaultComponent(context, pm, effectiveMime)
        val seen = LinkedHashSet<String>()
        val candidates = ArrayList<ExternalAppCandidate>(resolved.size)
        for (info in resolved) {
            val actInfo = info.activityInfo ?: continue
            if (!actInfo.exported || !actInfo.enabled) continue
            val pkg = actInfo.packageName ?: continue
            val cls = actInfo.name ?: continue
            if (pkg == context.packageName) continue
            if (pkg == "android" && cls.contains("ResolverActivity", ignoreCase = true)) continue
            val key = "$pkg/$cls"
            if (!seen.add(key)) continue

            val appLabel = runCatching {
                pm.getApplicationLabel(actInfo.applicationInfo).toString().trim()
            }.getOrNull().orEmpty().ifEmpty { pkg }
            val activityLabel = runCatching {
                info.loadLabel(pm).toString().trim()
            }.getOrNull().orEmpty().ifEmpty { appLabel }
            val isDefault = defaultComponent != null &&
                defaultComponent.packageName == pkg &&
                defaultComponent.className == cls

            candidates += ExternalAppCandidate(
                packageName = pkg,
                activityName = cls,
                appLabel = appLabel,
                activityLabel = activityLabel,
                mimeUsed = effectiveMime,
                isSystemDefault = isDefault,
            )
        }

        candidates.sortWith(
            compareByDescending<ExternalAppCandidate> { it.isSystemDefault }
                .thenBy { it.appLabel.lowercase() }
                .thenBy { it.activityLabel.lowercase() },
        )
        return candidates
    }

    /**
     * Loads and caches an external activity/app icon into a Compose [ImageBitmap].
     * Intended to be called from [kotlinx.coroutines.Dispatchers.IO].
     */
    fun loadAppIcon(
        context: Context,
        packageName: String,
        activityName: String,
        sizePx: Int = 96,
    ): ImageBitmap? {
        val cacheKey = "$packageName/$activityName@$sizePx"
        iconCache.get(cacheKey)?.let { return it }

        val pm = context.packageManager
        val drawable = runCatching {
            pm.getActivityIcon(ComponentName(packageName, activityName))
        }.recoverCatching {
            pm.getApplicationIcon(packageName)
        }.getOrNull() ?: return null

        val targetPx = sizePx.coerceIn(32, 192)
        val bitmap = runCatching {
            val bmp = Bitmap.createBitmap(targetPx, targetPx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, targetPx, targetPx)
            drawable.draw(canvas)
            bmp.asImageBitmap()
        }.getOrNull() ?: return null

        iconCache.put(cacheKey, bitmap)
        return bitmap
    }

    /**
     * Launches a specific external [packageName]/[activityName] directly (bypassing Android's
     * system chooser) while still issuing a single-file read-only URI through [SelectedDocumentsProvider].
     */
    fun openWithComponent(
        activity: Activity,
        entry: FsEntry,
        packageName: String,
        activityName: String,
        mimeOverride: String? = null,
    ): ExternalOpenResult {
        val component = ComponentName(packageName, activityName)
        val pm = activity.packageManager
        val actInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getActivityInfo(component, PackageManager.ComponentInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getActivityInfo(component, 0)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            return ExternalOpenResult.TargetMissing("目标应用已卸载或组件已移除")
        } catch (_: Exception) {
            return ExternalOpenResult.TargetMissing("无法解析目标应用组件")
        }

        if (!actInfo.exported || !actInfo.enabled) {
            return ExternalOpenResult.TargetMissing("目标应用组件当前不可用")
        }

        val intent = try {
            prepare(activity, entry, mimeOverride).apply {
                setComponent(component)
            }
        } catch (err: Exception) {
            return ExternalOpenResult.Failed(err.message ?: "无法创建外部打开授权")
        }

        return try {
            activity.startActivity(intent)
            ExternalOpenResult.Opened
        } catch (_: ActivityNotFoundException) {
            ExternalOpenResult.TargetMissing("未找到目标应用或该组件已卸载")
        } catch (_: SecurityException) {
            ExternalOpenResult.Failed("系统未允许目标应用访问该位置")
        } catch (err: Exception) {
            ExternalOpenResult.Failed(err.message ?: "启动外部应用失败")
        }
    }

    private fun buildProbeIntent(context: Context, mimeType: String): Intent {
        val probeUri = Uri.parse("content://${context.packageName}.selected-documents/document/probe")
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(probeUri, mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun queryForMime(
        context: Context,
        pm: PackageManager,
        mimeType: String,
    ): List<ResolveInfo> {
        val probe = buildProbeIntent(context, mimeType)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    probe,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)
            }
        }.getOrDefault(emptyList())
    }

    private fun resolveDefaultComponent(
        context: Context,
        pm: PackageManager,
        mimeType: String,
    ): ComponentName? {
        val probe = buildProbeIntent(context, mimeType)
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.resolveActivity(
                    probe,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
            }
        }.getOrNull() ?: return null
        val act = info.activityInfo ?: return null
        if (act.packageName == "android" || act.packageName == context.packageName) return null
        return ComponentName(act.packageName, act.name)
    }

    private fun prepare(
        context: Context,
        entry: FsEntry,
        mimeOverride: String? = null,
    ): Intent {
        val directory = entry.kind == FsEntryKind.DIRECTORY
        require(directory || entry.kind == FsEntryKind.FILE) {
            "符号链接和特殊文件请打开所在目录或复制路径"
        }
        if (PathFormat.isRemotePath(entry.path)) {
            require(!directory) { "远程目录不支持直接外部打开" }
            val (uri, mime) = RemoteStreamProvider.issue(
                context = context,
                remotePath = entry.path,
                displayName = entry.name,
                sizeBytes = entry.sizeBytes ?: -1L,
                mimeOverride = mimeOverride,
            )
            return Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newRawUri("FTS Files", uri)
            }
        }
        val rawFile = File(entry.path)
        require(rawFile.path.toByteArray(Charsets.UTF_8).size < 4096) {
            "路径过长，Android 无法直接外部打开，可复制完整路径"
        }

        val shared = sharedPath(context, rawFile)
        val file = shared?.file ?: rawFile
        val systemDirectory = directory && shared != null && !shared.restricted
        val metadata = try {
            Os.lstat(file.path)
        } catch (error: ErrnoException) {
            when {
                systemDirectory && (error.errno == OsConstants.EACCES || error.errno == OsConstants.EPERM) -> null
                error.errno == OsConstants.ENOENT -> throw IllegalStateException("文件或目录已不存在，请刷新后重试")
                else -> throw IllegalStateException("普通应用权限无法访问该位置，可复制完整路径")
            }
        }

        val mime = when {
            directory -> DocumentsContract.Document.MIME_TYPE_DIR
            !mimeOverride.isNullOrBlank() -> mimeOverride
            else -> SelectedDocumentsProvider.mime(file.name)
        }
        if (metadata != null) {
            val expected = if (directory) OsConstants.S_ISDIR(metadata.st_mode) else OsConstants.S_ISREG(metadata.st_mode)
            check(expected) { "目标类型已变化，请刷新后重试" }
        }

        if (systemDirectory) {
            val uri = DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "${shared.volume}:${shared.relative}",
            )
            return Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
        }

        if (metadata == null || !file.canRead() || (directory && !file.canExecute())) {
            throw IllegalStateException("当前权限无法读取该位置，可复制完整路径")
        }

        val uri = try {
            SelectedDocumentsProvider.issue(context, file, metadata)
        } catch (_: IOException) {
            throw IllegalStateException("无法创建临时读取授权，文件可能已移动")
        }

        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val grant = if (directory) {
                addFlags(Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
                DocumentsContract.buildTreeDocumentUri(uri.authority, DocumentsContract.getTreeDocumentId(uri))
            } else {
                uri
            }
            clipData = ClipData.newRawUri("FTS Files", grant)
        }
    }

    private fun launch(activity: Activity, view: Intent) {
        val handlers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.packageManager.queryIntentActivities(
                view,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            activity.packageManager.queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY)
        }
        if (handlers.isEmpty()) {
            throw IllegalStateException("未找到可打开此类型文件的外部应用")
        }
        val title = if (view.type == DocumentsContract.Document.MIME_TYPE_DIR) "选择文件管理器" else "使用其他应用打开"
        try {
            activity.startActivity(Intent.createChooser(view, title))
        } catch (_: ActivityNotFoundException) {
            throw IllegalStateException("未找到可打开此类型文件的外部应用")
        } catch (_: SecurityException) {
            throw IllegalStateException("系统未允许外部应用打开该位置")
        }
    }

    @Suppress("DEPRECATION")
    private fun sharedPath(context: Context, file: File): SharedPath? {
        val user = Process.myUid() / 100_000
        val primary = Environment.getExternalStorageDirectory()
        val aliases = listOf(
            primary.path,
            "/storage/emulated/$user",
            "/storage/self/primary",
            "/sdcard",
            "/data/media/$user",
        )
        for (alias in aliases) {
            val relative = relativeTo(file.path, alias) ?: continue
            return SharedPath(primary, "primary", relative)
        }
        val sm = context.getSystemService(StorageManager::class.java) ?: return null
        for (volume in sm.storageVolumes) {
            val uuid = volume.uuid ?: continue
            val root = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                volume.directory ?: continue
            } else {
                File("/storage/$uuid")
            }
            val relative = relativeTo(file.path, root.path) ?: continue
            return SharedPath(root, uuid, relative)
        }
        return null
    }

    private fun relativeTo(path: String, root: String): String? = when {
        path == root -> ""
        path.startsWith("$root/") -> path.substring(root.length + 1)
        else -> null
    }
}
