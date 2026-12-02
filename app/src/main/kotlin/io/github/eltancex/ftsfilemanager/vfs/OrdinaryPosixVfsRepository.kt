package io.github.eltancex.ftsfilemanager.vfs

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.system.OsConstants
import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import java.io.File

class OrdinaryPosixVfsRepository(
    private val context: Context,
) : VfsRepository {
    override val isRealFileSystem: Boolean = true
    override val supportsWriteMutations: Boolean = false

    private val primaryStorageRoot: String
        get() = PathFormat.normalizePosixPath(Environment.getExternalStorageDirectory().absolutePath)

    private val appPrivateDir: String
        get() = PathFormat.normalizePosixPath(context.filesDir.absolutePath)

    fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }

    override fun initialPrimaryTabs(): List<InitialTabSpec> {
        val root = primaryStorageRoot
        val download = PathFormat.childPath(root, "Download")
        val tabs = mutableListOf(
            InitialTabSpec("内部存储", root, AccessBackend.ORDINARY),
        )
        if (File(download).isDirectory) {
            tabs += InitialTabSpec("Download", download, AccessBackend.ORDINARY)
        }
        tabs += InitialTabSpec("应用目录", appPrivateDir, AccessBackend.ORDINARY)
        return tabs
    }

    override fun initialSecondaryTab(): InitialTabSpec {
        val root = primaryStorageRoot
        val documents = PathFormat.childPath(root, "Documents")
        val target = if (File(documents).isDirectory) documents else appPrivateDir
        val label = if (target == documents) "Documents" else "应用目录"
        return InitialTabSpec(label, target, AccessBackend.ORDINARY)
    }

    override fun navigationSections(): List<NavTreeSection> {
        val root = primaryStorageRoot
        val quickItems = mutableListOf(
            NavTreeLocation("internal", "内部存储", root, AccessBackend.ORDINARY),
        )
        listOf("Download", "Documents", "DCIM", "Pictures").forEach { name ->
            val path = PathFormat.childPath(root, name)
            if (File(path).exists()) {
                quickItems += NavTreeLocation("quick_${name.lowercase()}", name, path, AccessBackend.ORDINARY)
            }
        }

        val volumeItems = mutableListOf<NavTreeLocation>()
        val sm = context.getSystemService(StorageManager::class.java)
        sm?.storageVolumes?.forEachIndexed { idx, vol ->
            if (!vol.isPrimary) {
                val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    vol.directory
                } else {
                    vol.uuid?.let { File("/storage/$it") }
                }
                if (dir != null) {
                    val desc = vol.getDescription(context)?.ifBlank { dir.name } ?: dir.name
                    volumeItems += NavTreeLocation(
                        id = "vol_$idx",
                        title = desc,
                        path = PathFormat.normalizePosixPath(dir.absolutePath),
                        backend = AccessBackend.ORDINARY,
                    )
                }
            }
        }
        volumeItems += NavTreeLocation("app_private", "应用私有目录", appPrivateDir, AccessBackend.ORDINARY)
        context.getExternalFilesDir(null)?.let { extAppDir ->
            volumeItems += NavTreeLocation(
                id = "app_external",
                title = "应用外部目录",
                path = PathFormat.normalizePosixPath(extAppDir.absolutePath),
                backend = AccessBackend.ORDINARY,
            )
        }

        val devItems = listOf(
            NavTreeLocation("android_data", "/Android/data", PathFormat.childPath(root, "Android/data"), AccessBackend.SHIZUKU),
            NavTreeLocation("local_tmp", "/data/local/tmp", "/data/local/tmp", AccessBackend.SHIZUKU),
        )

        val rootItems = listOf(
            NavTreeLocation("rootfs", "/ (rootfs)", "/", AccessBackend.ROOT, isReadOnly = true),
            NavTreeLocation("data_data", "/data/data", "/data/data", AccessBackend.ROOT),
            NavTreeLocation("system_bin", "/system/bin", "/system/bin", AccessBackend.ROOT, isReadOnly = true),
        )

        return listOf(
            NavTreeSection("quick", "快速访问", quickItems),
            NavTreeSection("volumes", "存储卷与本机目录", volumeItems),
            NavTreeSection("dev", "开发者入口", devItems),
            NavTreeSection("root", "Root 挂载视图 (Phase 4)", rootItems),
        )
    }

    override fun listDirectory(path: String): VfsListResult {
        val norm = PathFormat.normalizePosixPath(path)
        val mount = NativePosixFs.statMountAndSpace(norm)
        val isRo = if (mount.errnoCode == 0) mount.isReadOnly else isReadOnlyPath(norm)
        val needsPerm = isSharedStoragePath(norm) && !hasAllFilesAccess()

        val listed = NativePosixFs.listDirectory(norm, isReadOnlyMount = isRo)
        if (listed.errnoCode != 0) {
            val message = when (listed.errnoCode) {
                OsConstants.EACCES, OsConstants.EPERM -> when {
                    needsPerm -> "尚未授予「所有文件访问权限」，无法读取共享存储目录：$norm"
                    norm.startsWith(PathFormat.childPath(primaryStorageRoot, "Android/data")) ||
                        norm.startsWith(PathFormat.childPath(primaryStorageRoot, "Android/obb")) ->
                        "Android 11+ 限制普通应用访问此目录，将在 Phase 4 通过 Shizuku / Root 接入。"
                    norm.startsWith("/data") || norm.startsWith("/system") ->
                        "普通应用 UID 无权读取 $norm，将在 Phase 4 通过 libsu RootService 接入。"
                    else -> "无权读取目录：$norm (errno=${listed.errnoCode})"
                }
                OsConstants.ENOENT -> "目录不存在：$norm"
                OsConstants.ENOTDIR -> "目标不是目录：$norm"
                else -> "无法读取目录 $norm (errno=${listed.errnoCode})"
            }
            return VfsListResult(
                entries = emptyList(),
                isReadOnlyMount = isRo,
                totalSpaceBytes = mount.totalBytes,
                availableSpaceBytes = mount.availableBytes,
                errorMessage = message,
                requiresAllFilesPermission = needsPerm,
            )
        }

        return VfsListResult(
            entries = listed.entries,
            isReadOnlyMount = isRo,
            totalSpaceBytes = mount.totalBytes,
            availableSpaceBytes = mount.availableBytes,
            errorMessage = null,
            requiresAllFilesPermission = needsPerm,
        )
    }

    override fun isDirectory(path: String): Boolean {
        val norm = PathFormat.normalizePosixPath(path)
        if (norm == "/") return true
        val file = File(norm)
        return file.isDirectory || norm.startsWith("/data") || norm.startsWith("/system") || norm.startsWith("/storage")
    }

    override fun isReadOnlyPath(path: String): Boolean {
        val norm = PathFormat.normalizePosixPath(path)
        val mount = NativePosixFs.statMountAndSpace(norm)
        if (mount.errnoCode == 0) return mount.isReadOnly
        return norm == "/" || norm == "/system" || norm.startsWith("/system/") || norm.startsWith("/vendor")
    }

    override fun resolveSymlinkTarget(entry: FsEntry): String? {
        val target = entry.symlinkTarget ?: return null
        return if (target.startsWith('/')) {
            PathFormat.normalizePosixPath(target)
        } else {
            PathFormat.childPath(PathFormat.parentPath(entry.path), target)
        }
    }

    override fun loadEntryDetails(entry: FsEntry): EntryPreviewDetails {
        val selinux = NativePosixFs.readSelinuxContext(entry.path)
        val textSnippet = if (entry.kind == FsEntryKind.FILE && isTextPreviewCandidate(entry)) {
            NativePosixFs.readBoundedTextPreview(entry.path, maxBytes = 32_768)
        } else {
            null
        }
        val apkSummary = if (entry.kind == FsEntryKind.FILE && entry.extensionLower == "apk") {
            readApkSummary(entry.path)
        } else {
            null
        }
        return EntryPreviewDetails(
            selinuxContext = selinux ?: "无读取权限或文件系统不支持",
            textSnippet = textSnippet,
            apkInfoSummary = apkSummary,
        )
    }

    private fun isSharedStoragePath(norm: String): Boolean {
        val root = primaryStorageRoot
        return norm == root || norm.startsWith("$root/") || norm.startsWith("/storage/")
    }

    private fun isTextPreviewCandidate(entry: FsEntry): Boolean {
        val ext = entry.extensionLower
        if (ext in TEXT_EXTENSIONS) return true
        // Also allow small extensionless files (e.g., Makefile, README, LICENSE) up to 256 KiB
        val size = entry.sizeBytes ?: return false
        return '.' !in entry.name && size in 1..262_144L
    }

    @Suppress("DEPRECATION")
    private fun readApkSummary(path: String): String? = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(0))
        } else {
            pm.getPackageArchiveInfo(path, 0)
        } ?: return null
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
        "包名: ${info.packageName}\n版本: ${info.versionName ?: "—"} ($versionCode)"
    }.getOrNull()

    companion object {
        private val TEXT_EXTENSIONS = setOf(
            "txt", "md", "log", "json", "xml", "kt", "kts", "java",
            "c", "cc", "cpp", "h", "hpp", "py", "rs", "js", "ts", "tsx",
            "html", "css", "sh", "ps1", "bat", "toml", "yaml", "yml",
            "ini", "cfg", "conf", "prop", "gradle", "csv", "sql", "gitignore",
        )
    }
}
