package io.github.eltancex.ftsfilemanager.devtools

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Environment
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class AppFilterCategory(val label: String) {
    USER("用户应用"),
    SYSTEM("系统应用"),
    ALL("全部应用"),
}

enum class AppSortField(val label: String) {
    NAME("按名称"),
    SIZE("按体积"),
    UPDATED("按更新时间"),
}

enum class SplitExtractMode(val label: String, val shortLabel: String) {
    BUNDLE_APKS("多包打包为 .apks（推荐）", "完整 .apks"),
    BASE_ONLY("仅提取 base.apk", "仅 base.apk"),
}

data class InstalledAppRecord(
    val packageName: String,
    val appLabel: String,
    val versionName: String,
    val versionCode: Long,
    val isSystemApp: Boolean,
    val isUpdatedSystemApp: Boolean,
    val baseApkPath: String,
    val splitApkPaths: List<String>,
    val totalApkBytes: Long,
    val lastUpdateTimeMs: Long,
    val minSdk: Int,
    val targetSdk: Int,
) {
    val isSplitApk: Boolean get() = splitApkPaths.isNotEmpty()
    val apkFileCount: Int get() = 1 + splitApkPaths.size
    val allSourcePaths: List<String> get() = buildList(apkFileCount) {
        add(baseApkPath)
        addAll(splitApkPaths)
    }
}

data class AppExtractionProgress(
    val currentIndex: Int,
    val totalCount: Int,
    val currentAppLabel: String,
    val bytesCopied: Long,
    val bytesTotal: Long,
)

data class AppExtractionItemResult(
    val packageName: String,
    val appLabel: String,
    val outputPath: String?,
    val bytesWritten: Long,
    val isSplitBundle: Boolean,
    val usedPrivilegedFallback: Boolean,
    val error: String?,
) {
    val success: Boolean get() = error == null && outputPath != null
}

data class AppExtractionBatchResult(
    val targetDirPath: String,
    val items: List<AppExtractionItemResult>,
    val cancelled: Boolean,
) {
    val succeededCount: Int get() = items.count { it.success }
    val failedCount: Int get() = items.count { !it.success }
    val totalBytesWritten: Long get() = items.sumOf { it.bytesWritten }
}

/**
 * Local user & system APK / Split-APK (.apks) extractor engine.
 *
 * Security & correctness invariants:
 * - Strictly Ordinary-first: reads readable APKs directly via normal UID; only uses an already
 *   connected Root/Shizuku PosixOpsAdapter if a restricted system package cannot be opened normally.
 * - Never overwrites existing files silently (appends " (2)", " (3)" suffix).
 * - Atomic temporary file commit (cleans partial output on failure or user cancellation).
 * - Split APK bundles use single-pass standard ZIP (Deflater.NO_COMPRESSION) for max throughput
 *   and full compatibility with SAI / ArchiveEngine / ADB install-multiple unpackers.
 */
object AppExtractorEngine {
    const val OEM_GET_INSTALLED_APPS_PERMISSION = "com.android.permission.GET_INSTALLED_APPS"
    private const val STREAM_BUFFER_BYTES = 64 * 1024
    private const val MAX_NAME_PART_LEN = 56
    private val INVALID_FILENAME_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F]""")
    private val WHITESPACE_RUN = Regex("""\s+""")

    private val iconCache = object : LruCache<String, ImageBitmap>(120) {}

    fun isOemAppListPermissionSupported(context: Context): Boolean = runCatching {
        context.packageManager.getPermissionInfo(OEM_GET_INSTALLED_APPS_PERMISSION, 0) != null
    }.getOrDefault(false)

    fun isOemAppListPermissionGranted(context: Context): Boolean {
        if (!isOemAppListPermissionSupported(context)) return true
        return ContextCompat.checkSelfPermission(
            context,
            OEM_GET_INSTALLED_APPS_PERMISSION,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun defaultDownloadOutputDir(): String {
        val dl = runCatching {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        }.getOrNull()
        val base = dl?.absolutePath ?: "/storage/emulated/0/Download"
        return "$base/FTS-APKs"
    }

    fun sanitizeFileNameComponent(raw: String, fallback: String = "app"): String {
        val cleaned = INVALID_FILENAME_CHARS.replace(raw, "_")
            .let { WHITESPACE_RUN.replace(it, " ") }
            .trim(' ', '.', '_')
            .take(MAX_NAME_PART_LEN)
            .trim(' ', '.', '_')
        return cleaned.ifEmpty { fallback }
    }

    fun buildOutputFileName(
        app: InstalledAppRecord,
        splitMode: SplitExtractMode,
    ): String {
        val safeLabel = sanitizeFileNameComponent(app.appLabel, fallback = "app")
        val safePkg = sanitizeFileNameComponent(app.packageName, fallback = "pkg")
        val safeVer = sanitizeFileNameComponent(
            app.versionName.ifBlank { app.versionCode.toString() },
            fallback = app.versionCode.toString(),
        )
        val ext = if (app.isSplitApk && splitMode == SplitExtractMode.BUNDLE_APKS) "apks" else "apk"
        return "${safeLabel}_${safePkg}_v${safeVer}.$ext"
    }

    fun resolveUniqueTargetFile(targetDir: File, desiredName: String): File {
        val initial = File(targetDir, desiredName)
        if (!initial.exists()) return initial
        val dot = desiredName.lastIndexOf('.')
        val stem = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val ext = if (dot > 0) desiredName.substring(dot) else ""
        var index = 2
        while (index < 10_000) {
            val candidate = File(targetDir, "$stem ($index)$ext")
            if (!candidate.exists()) return candidate
            index++
        }
        return File(targetDir, "${stem}_${System.currentTimeMillis()}$ext")
    }

    fun filterAndSort(
        apps: List<InstalledAppRecord>,
        category: AppFilterCategory,
        query: String,
        sortField: AppSortField,
        descending: Boolean = false,
    ): List<InstalledAppRecord> {
        val needle = query.trim().lowercase(Locale.ROOT)
        val filtered = apps.filter { app ->
            val categoryMatch = when (category) {
                AppFilterCategory.USER -> !app.isSystemApp
                AppFilterCategory.SYSTEM -> app.isSystemApp
                AppFilterCategory.ALL -> true
            }
            if (!categoryMatch) return@filter false
            if (needle.isEmpty()) return@filter true
            app.appLabel.lowercase(Locale.ROOT).contains(needle) ||
                app.packageName.lowercase(Locale.ROOT).contains(needle)
        }
        val comparator = when (sortField) {
            AppSortField.NAME -> compareBy<InstalledAppRecord> { it.appLabel.lowercase(Locale.ROOT) }
                .thenBy { it.packageName }
            AppSortField.SIZE -> compareBy<InstalledAppRecord> { it.totalApkBytes }
                .thenBy { it.appLabel.lowercase(Locale.ROOT) }
            AppSortField.UPDATED -> compareBy<InstalledAppRecord> { it.lastUpdateTimeMs }
                .thenBy { it.appLabel.lowercase(Locale.ROOT) }
        }
        return if (descending) filtered.sortedWith(comparator.reversed()) else filtered.sortedWith(comparator)
    }

    fun queryInstalledApps(context: Context): List<InstalledAppRecord> {
        val pm = context.packageManager
        val flags = PackageManager.MATCH_DISABLED_COMPONENTS
        val packages: List<PackageInfo> = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(flags)
            }
        }.getOrDefault(emptyList())

        val records = ArrayList<InstalledAppRecord>(packages.size)
        for (pkg in packages) {
            val appInfo = pkg.applicationInfo ?: continue
            val basePath = appInfo.publicSourceDir?.takeIf { it.isNotBlank() }
                ?: appInfo.sourceDir?.takeIf { it.isNotBlank() }
                ?: continue
            val splits = (appInfo.splitPublicSourceDirs ?: appInfo.splitSourceDirs)
                ?.filter { !it.isNullOrBlank() }
                ?.distinct()
                .orEmpty()
            val label = runCatching { appInfo.loadLabel(pm).toString() }
                .getOrNull()
                ?.trim()
                .orEmpty()
                .ifEmpty { pkg.packageName }
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkg.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkg.versionCode.toLong()
            }
            val appFlags = appInfo.flags
            val isSystem = (appFlags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isUpdatedSystem = (appFlags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

            var totalBytes = runCatching { File(basePath).length().coerceAtLeast(0L) }.getOrDefault(0L)
            for (sp in splits) {
                totalBytes += runCatching { File(sp).length().coerceAtLeast(0L) }.getOrDefault(0L)
            }

            records += InstalledAppRecord(
                packageName = pkg.packageName,
                appLabel = label,
                versionName = pkg.versionName?.trim().orEmpty().ifEmpty { versionCode.toString() },
                versionCode = versionCode,
                isSystemApp = isSystem,
                isUpdatedSystemApp = isUpdatedSystem,
                baseApkPath = basePath,
                splitApkPaths = splits,
                totalApkBytes = totalBytes,
                lastUpdateTimeMs = pkg.lastUpdateTime,
                minSdk = appInfo.minSdkVersion,
                targetSdk = appInfo.targetSdkVersion,
            )
        }
        return records.sortedWith(
            compareBy<InstalledAppRecord> { it.appLabel.lowercase(Locale.ROOT) }.thenBy { it.packageName },
        )
    }

    fun getCachedIcon(packageName: String): ImageBitmap? = iconCache.get(packageName)

    fun loadAppIcon(context: Context, packageName: String, sizePx: Int = 96): ImageBitmap? {
        iconCache.get(packageName)?.let { return it }
        val loaded = runCatching {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            val safeSize = sizePx.coerceIn(48, 192)
            val bitmap = Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, safeSize, safeSize)
            drawable.draw(canvas)
            bitmap.asImageBitmap()
        }.getOrNull()
        if (loaded != null) {
            iconCache.put(packageName, loaded)
        }
        return loaded
    }

    fun extractBatch(
        apps: List<InstalledAppRecord>,
        targetDir: File,
        splitMode: SplitExtractMode,
        privilegedOpsProvider: (() -> PosixOpsAdapter?)? = null,
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onProgress: (AppExtractionProgress) -> Unit = {},
    ): AppExtractionBatchResult {
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            val errItems = apps.map { app ->
                AppExtractionItemResult(
                    packageName = app.packageName,
                    appLabel = app.appLabel,
                    outputPath = null,
                    bytesWritten = 0L,
                    isSplitBundle = app.isSplitApk && splitMode == SplitExtractMode.BUNDLE_APKS,
                    usedPrivilegedFallback = false,
                    error = "无法创建输出目录: ${targetDir.absolutePath}",
                )
            }
            return AppExtractionBatchResult(targetDir.absolutePath, errItems, cancelled = false)
        }

        val totalBytesExpected = apps.sumOf { app ->
            if (app.isSplitApk && splitMode == SplitExtractMode.BASE_ONLY) {
                runCatching { File(app.baseApkPath).length().coerceAtLeast(0L) }.getOrDefault(app.totalApkBytes)
            } else {
                app.totalApkBytes.coerceAtLeast(0L)
            }
        }
        var copiedSoFar = 0L
        val results = ArrayList<AppExtractionItemResult>(apps.size)

        for ((index, app) in apps.withIndex()) {
            if (cancelled.get()) {
                return AppExtractionBatchResult(
                    targetDirPath = targetDir.absolutePath,
                    items = results,
                    cancelled = true,
                )
            }
            onProgress(
                AppExtractionProgress(
                    currentIndex = index + 1,
                    totalCount = apps.size,
                    currentAppLabel = app.appLabel,
                    bytesCopied = copiedSoFar,
                    bytesTotal = totalBytesExpected,
                ),
            )
            val itemRes = extractSingleApp(
                app = app,
                targetDir = targetDir,
                splitMode = splitMode,
                privilegedOpsProvider = privilegedOpsProvider,
                cancelled = cancelled,
                onBytesDelta = { delta ->
                    copiedSoFar += delta
                    onProgress(
                        AppExtractionProgress(
                            currentIndex = index + 1,
                            totalCount = apps.size,
                            currentAppLabel = app.appLabel,
                            bytesCopied = copiedSoFar,
                            bytesTotal = totalBytesExpected,
                        ),
                    )
                },
            )
            if (cancelled.get()) {
                return AppExtractionBatchResult(
                    targetDirPath = targetDir.absolutePath,
                    items = results,
                    cancelled = true,
                )
            }
            results += itemRes
        }

        return AppExtractionBatchResult(
            targetDirPath = targetDir.absolutePath,
            items = results,
            cancelled = false,
        )
    }

    fun extractSingleApp(
        app: InstalledAppRecord,
        targetDir: File,
        splitMode: SplitExtractMode,
        privilegedOpsProvider: (() -> PosixOpsAdapter?)? = null,
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onBytesDelta: (Long) -> Unit = {},
    ): AppExtractionItemResult {
        val packSplitBundle = app.isSplitApk && splitMode == SplitExtractMode.BUNDLE_APKS
        val desiredName = buildOutputFileName(app, splitMode)
        val finalTarget = resolveUniqueTargetFile(targetDir, desiredName)
        val tmpFile = File(targetDir, ".${finalTarget.name}.tmp.${System.nanoTime()}")
        var usedPrivileged = false

        return try {
            val bytesWritten = if (packSplitBundle) {
                val sources = app.allSourcePaths
                writeSplitApksArchive(
                    sources = sources,
                    tmpOutFile = tmpFile,
                    privilegedOpsProvider = privilegedOpsProvider,
                    cancelled = cancelled,
                    onPrivilegedUsed = { usedPrivileged = true },
                    onBytesDelta = onBytesDelta,
                )
            } else {
                copySingleApkFile(
                    sourcePath = app.baseApkPath,
                    tmpOutFile = tmpFile,
                    privilegedOpsProvider = privilegedOpsProvider,
                    cancelled = cancelled,
                    onPrivilegedUsed = { usedPrivileged = true },
                    onBytesDelta = onBytesDelta,
                )
            }

            if (cancelled.get()) {
                runCatching { tmpFile.delete() }
                return AppExtractionItemResult(
                    packageName = app.packageName,
                    appLabel = app.appLabel,
                    outputPath = null,
                    bytesWritten = 0L,
                    isSplitBundle = packSplitBundle,
                    usedPrivilegedFallback = usedPrivileged,
                    error = "已取消",
                )
            }

            if (!tmpFile.renameTo(finalTarget)) {
                tmpFile.copyTo(finalTarget, overwrite = false)
                runCatching { tmpFile.delete() }
            }

            AppExtractionItemResult(
                packageName = app.packageName,
                appLabel = app.appLabel,
                outputPath = finalTarget.absolutePath,
                bytesWritten = bytesWritten,
                isSplitBundle = packSplitBundle,
                usedPrivilegedFallback = usedPrivileged,
                error = null,
            )
        } catch (err: Throwable) {
            runCatching { tmpFile.delete() }
            AppExtractionItemResult(
                packageName = app.packageName,
                appLabel = app.appLabel,
                outputPath = null,
                bytesWritten = 0L,
                isSplitBundle = packSplitBundle,
                usedPrivilegedFallback = usedPrivileged,
                error = err.message ?: "提取失败",
            )
        }
    }

    private fun copySingleApkFile(
        sourcePath: String,
        tmpOutFile: File,
        privilegedOpsProvider: (() -> PosixOpsAdapter?)?,
        cancelled: AtomicBoolean,
        onPrivilegedUsed: () -> Unit,
        onBytesDelta: (Long) -> Unit,
    ): Long {
        val (input, usedPriv) = openSourceStream(sourcePath, privilegedOpsProvider)
        if (usedPriv) onPrivilegedUsed()
        var total = 0L
        input.use { src ->
            FileOutputStream(tmpOutFile).use { dst ->
                val buf = ByteArray(STREAM_BUFFER_BYTES)
                while (true) {
                    if (cancelled.get()) break
                    val n = src.read(buf)
                    if (n <= 0) break
                    dst.write(buf, 0, n)
                    total += n
                    onBytesDelta(n.toLong())
                }
                dst.flush()
            }
        }
        return total
    }

    private fun writeSplitApksArchive(
        sources: List<String>,
        tmpOutFile: File,
        privilegedOpsProvider: (() -> PosixOpsAdapter?)?,
        cancelled: AtomicBoolean,
        onPrivilegedUsed: () -> Unit,
        onBytesDelta: (Long) -> Unit,
    ): Long {
        var total = 0L
        val usedEntryNames = HashSet<String>(sources.size)
        ZipOutputStream(BufferedOutputStream(FileOutputStream(tmpOutFile), STREAM_BUFFER_BYTES)).use { zos ->
            zos.setLevel(Deflater.NO_COMPRESSION)
            val buf = ByteArray(STREAM_BUFFER_BYTES)
            for ((idx, srcPath) in sources.withIndex()) {
                if (cancelled.get()) break
                val rawName = File(srcPath).name.ifBlank { if (idx == 0) "base.apk" else "split_$idx.apk" }
                var entryName = rawName
                var seq = 2
                while (!usedEntryNames.add(entryName)) {
                    val stem = rawName.removeSuffix(".apk")
                    entryName = "${stem}_$seq.apk"
                    seq++
                }
                val (input, usedPriv) = openSourceStream(srcPath, privilegedOpsProvider)
                if (usedPriv) onPrivilegedUsed()
                zos.putNextEntry(ZipEntry(entryName))
                input.use { src ->
                    while (true) {
                        if (cancelled.get()) break
                        val n = src.read(buf)
                        if (n <= 0) break
                        zos.write(buf, 0, n)
                        total += n
                        onBytesDelta(n.toLong())
                    }
                }
                zos.closeEntry()
            }
            zos.finish()
        }
        return total
    }

    private fun openSourceStream(
        sourcePath: String,
        privilegedOpsProvider: (() -> PosixOpsAdapter?)?,
    ): Pair<InputStream, Boolean> {
        val file = File(sourcePath)
        if (file.isFile && file.canRead()) {
            try {
                return FileInputStream(file) to false
            } catch (_: SecurityException) {
                // Fall through to connected privileged backend if available
            }
        }
        val privOps = privilegedOpsProvider?.invoke()
            ?: throw IOException("无权限读取安装包 $sourcePath（受限系统包可先显式连接 Root / Shizuku 后重试）")
        return privOps.openInputStream(sourcePath) to true
    }
}
