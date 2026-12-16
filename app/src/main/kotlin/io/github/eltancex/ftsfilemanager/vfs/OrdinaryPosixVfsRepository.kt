package io.github.eltancex.ftsfilemanager.vfs

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.system.OsConstants
import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import io.github.eltancex.ftsfilemanager.open.BuiltInFileRouter
import io.github.eltancex.ftsfilemanager.player.VideoMetadataProbe
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.viewer.PdfDocumentSession
import java.io.File

class OrdinaryPosixVfsRepository(
    private val context: Context,
    private val privilegedManager: PrivilegedBackendManager? = null,
    private val remoteManager: RemoteConnectionManager? = null,
) : VfsRepository {
    override val isRealFileSystem: Boolean = true
    override val supportsWriteMutations: Boolean = true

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

        val privState = privilegedManager?.state?.value
        val devBackend = PrivilegedPathPolicy.resolvePreferredDevBackend(
            shizukuConnected = privState?.shizuku?.isConnected == true,
            rootConnected = privState?.root?.isConnected == true,
        )
        val devItems = listOf(
            NavTreeLocation("android_data", "/Android/data", PathFormat.childPath(root, "Android/data"), devBackend),
            NavTreeLocation("android_obb", "/Android/obb", PathFormat.childPath(root, "Android/obb"), devBackend),
            NavTreeLocation("local_tmp", "/data/local/tmp", "/data/local/tmp", devBackend),
        )

        val rootState = privState?.root
        val rootItems = if (rootState != null && rootState.isConnected && rootState.mounts.isNotEmpty()) {
            buildList {
                add(NavTreeLocation("root_data_data", "/data/data", "/data/data", AccessBackend.ROOT))
                add(NavTreeLocation("root_local_tmp", "/data/local/tmp", "/data/local/tmp", AccessBackend.ROOT))
                add(NavTreeLocation("root_data_media", "/data/media/0", "/data/media/0", AccessBackend.ROOT))
                rootState.mounts.take(10).forEachIndexed { idx, mnt ->
                    if (mnt.mountPoint !in setOf("/data/data", "/data/local/tmp", "/data/media/0")) {
                        val label = "${mnt.mountPoint} (${mnt.fsType})"
                        add(
                            NavTreeLocation(
                                id = "root_mnt_$idx",
                                title = label,
                                path = mnt.mountPoint,
                                backend = AccessBackend.ROOT,
                                isReadOnly = mnt.isReadOnly,
                            ),
                        )
                    }
                }
            }
        } else {
            listOf(
                NavTreeLocation("rootfs", "/ (rootfs)", "/", AccessBackend.ROOT, isReadOnly = true),
                NavTreeLocation("data_data", "/data/data", "/data/data", AccessBackend.ROOT),
                NavTreeLocation("root_tmp", "/data/local/tmp", "/data/local/tmp", AccessBackend.ROOT),
                NavTreeLocation("system_bin", "/system/bin", "/system/bin", AccessBackend.ROOT, isReadOnly = true),
            )
        }

        val rootTitle = if (rootState?.isConnected == true) {
            "Root 挂载视图 (uid=0)"
        } else {
            "Root 挂载视图 (未连接)"
        }

        val remoteProfiles = remoteManager?.profiles?.value.orEmpty()
        val remoteItems = remoteProfiles.map { profile ->
            NavTreeLocation(
                id = "remote_${profile.id}",
                title = profile.displayName,
                path = profile.rootPath,
                backend = profile.backend,
                isReadOnly = false,
            )
        }

        return listOf(
            NavTreeSection("quick", "快速访问", quickItems),
            NavTreeSection("volumes", "存储卷与本机目录", volumeItems),
            NavTreeSection("remote", "网络驱动器", remoteItems),
            NavTreeSection("dev", "开发者入口 (Shizuku/Root)", devItems),
            NavTreeSection("root", rootTitle, rootItems),
        )
    }

    override fun inferBackendForPath(path: String, fallback: AccessBackend): AccessBackend {
        val privState = privilegedManager?.state?.value
        return PrivilegedPathPolicy.inferBackendForPath(
            path = path,
            fallback = fallback,
            shizukuConnected = privState?.shizuku?.isConnected == true,
            rootConnected = privState?.root?.isConnected == true,
            primaryStorageRoot = primaryStorageRoot,
        )
    }

    private fun resolveConnectedPrivileged(
        norm: String,
        requested: AccessBackend,
    ): Pair<AccessBackend, io.github.eltancex.ftsfilemanager.ipc.IPrivilegedFsService>? {
        val mgr = privilegedManager ?: return null
        val shizukuService = mgr.serviceFor(AccessBackend.SHIZUKU)
        val rootService = mgr.serviceFor(AccessBackend.ROOT)
        val effective = PrivilegedPathPolicy.resolveConnectedPrivilegedBackend(
            requested = requested,
            path = norm,
            shizukuConnected = shizukuService != null,
            rootConnected = rootService != null,
            primaryStorageRoot = primaryStorageRoot,
        ) ?: return null
        val svc = if (effective == AccessBackend.ROOT) rootService else shizukuService
        return if (svc != null) effective to svc else null
    }

    override fun listDirectory(path: String, backend: AccessBackend): VfsListResult {
        val norm = PathFormat.normalizePosixPath(path)

        if (backend.isRemote || PathFormat.isRemotePath(norm)) {
            val effectiveRemoteBackend = when {
                PathFormat.isSmbPath(norm) -> AccessBackend.SMB
                PathFormat.isSftpPath(norm) -> AccessBackend.SFTP
                PathFormat.isFtpsPath(norm) -> AccessBackend.FTPS
                PathFormat.isFtpPath(norm) -> AccessBackend.FTP
                else -> backend
            }
            val rm = remoteManager ?: return VfsListResult(
                entries = emptyList(),
                errorMessage = "网络驱动器模块未初始化",
                effectiveBackend = effectiveRemoteBackend,
            )
            return runCatching {
                rm.getOrConnectDriverForPath(norm).listDirectory(norm)
            }.getOrElse { err ->
                VfsListResult(
                    entries = emptyList(),
                    errorMessage = err.message ?: "无法连接远程服务器",
                    effectiveBackend = effectiveRemoteBackend,
                )
            }
        }

        if (backend != AccessBackend.ORDINARY) {
            val mgr = privilegedManager
            val resolved = resolveConnectedPrivileged(norm, backend)
            if (mgr == null || resolved == null) {
                val allowRootFallback = backend == AccessBackend.SHIZUKU ||
                    PrivilegedPathPolicy.isSharedPrivilegedPath(norm, primaryStorageRoot)
                val hint = if (allowRootFallback) {
                    "尚未连接 Shizuku 或 Root 服务。请选择下方任一方式显式连接（不会自动提权）。"
                } else {
                    "尚未连接 libsu Root 服务。点击下方按钮显式授权并连接 Root 挂载命名空间。"
                }
                return VfsListResult(
                    entries = emptyList(),
                    isReadOnlyMount = isReadOnlyPath(norm, backend),
                    errorMessage = hint,
                    requiresPrivilegedBackend = backend,
                    allowsRootFallback = allowRootFallback,
                )
            }
            val (effectiveBackend, service) = resolved
            val mount = mgr.statMountViaService(service, norm)
            val isRo = if (mount.errnoCode == 0) mount.isReadOnly else isReadOnlyPath(norm, effectiveBackend)
            val listed = mgr.listDirectoryViaService(service, norm, isReadOnlyMount = isRo)
            if (listed.errnoCode != 0) {
                return VfsListResult(
                    entries = emptyList(),
                    isReadOnlyMount = isRo,
                    totalSpaceBytes = mount.totalBytes,
                    availableSpaceBytes = mount.availableBytes,
                    errorMessage = formatErrnoMessage(norm, listed.errnoCode, effectiveBackend, needsAllFiles = false),
                    effectiveBackend = effectiveBackend,
                )
            }
            return VfsListResult(
                entries = listed.entries,
                isReadOnlyMount = isRo,
                totalSpaceBytes = mount.totalBytes,
                availableSpaceBytes = mount.availableBytes,
                effectiveBackend = effectiveBackend,
            )
        }

        val mount = NativePosixFs.statMountAndSpace(norm)
        val isRo = if (mount.errnoCode == 0) mount.isReadOnly else isReadOnlyPath(norm, backend)
        val needsPerm = isSharedStoragePath(norm) && !hasAllFilesAccess()

        val listed = NativePosixFs.listDirectory(norm, isReadOnlyMount = isRo)
        if (listed.errnoCode != 0) {
            if (listed.errnoCode == OsConstants.EACCES || listed.errnoCode == OsConstants.EPERM) {
                // If user has ALREADY explicitly connected Root/Shizuku, use that connected backend directly
                val connectedFallback = resolveConnectedPrivileged(norm, AccessBackend.ORDINARY)
                val mgr = privilegedManager
                if (mgr != null && connectedFallback != null) {
                    val (effectiveBackend, service) = connectedFallback
                    val privMount = mgr.statMountViaService(service, norm)
                    val privRo = if (privMount.errnoCode == 0) privMount.isReadOnly else isRo
                    val privListed = mgr.listDirectoryViaService(service, norm, isReadOnlyMount = privRo)
                    if (privListed.errnoCode == 0) {
                        return VfsListResult(
                            entries = privListed.entries,
                            isReadOnlyMount = privRo,
                            totalSpaceBytes = privMount.totalBytes,
                            availableSpaceBytes = privMount.availableBytes,
                            effectiveBackend = effectiveBackend,
                        )
                    }
                }
            }
            val isSharedPriv = PrivilegedPathPolicy.isSharedPrivilegedPath(norm, primaryStorageRoot)
            val suggestPriv = when {
                (listed.errnoCode == OsConstants.EACCES || listed.errnoCode == OsConstants.EPERM) && isSharedPriv ->
                    AccessBackend.SHIZUKU
                (listed.errnoCode == OsConstants.EACCES || listed.errnoCode == OsConstants.EPERM) &&
                    (norm.startsWith("/data") || norm.startsWith("/system")) -> AccessBackend.ROOT
                else -> null
            }
            return VfsListResult(
                entries = emptyList(),
                isReadOnlyMount = isRo,
                totalSpaceBytes = mount.totalBytes,
                availableSpaceBytes = mount.availableBytes,
                errorMessage = formatErrnoMessage(norm, listed.errnoCode, backend, needsAllFiles = needsPerm),
                requiresAllFilesPermission = needsPerm,
                requiresPrivilegedBackend = suggestPriv,
                allowsRootFallback = suggestPriv == AccessBackend.SHIZUKU && isSharedPriv,
            )
        }

        return VfsListResult(
            entries = listed.entries,
            isReadOnlyMount = isRo,
            totalSpaceBytes = mount.totalBytes,
            availableSpaceBytes = mount.availableBytes,
            requiresAllFilesPermission = needsPerm,
        )
    }

    override fun isDirectory(path: String, backend: AccessBackend): Boolean {
        val norm = PathFormat.normalizePosixPath(path)
        if (backend.isRemote || PathFormat.isRemotePath(norm)) {
            val rm = remoteManager ?: return false
            return runCatching { rm.getOrConnectDriverForPath(norm).stat(norm).isDirectory }.getOrDefault(false)
        }
        if (norm == "/") return true
        if (backend != AccessBackend.ORDINARY) {
            val service = resolveConnectedPrivileged(norm, backend)?.second
            if (service != null) {
                val brief = runCatching { service.statBrief(norm) }.getOrNull()
                if (brief != null && brief.size >= 2 && brief[0] == 0L) {
                    return brief[1] == 0L
                }
            }
        }
        val file = File(norm)
        return file.isDirectory || norm.startsWith("/data") || norm.startsWith("/system") || norm.startsWith("/storage")
    }

    override fun isReadOnlyPath(path: String, backend: AccessBackend): Boolean {
        val norm = PathFormat.normalizePosixPath(path)
        if (backend.isRemote || PathFormat.isRemotePath(norm)) {
            return false
        }
        if (backend != AccessBackend.ORDINARY) {
            val mgr = privilegedManager
            val service = resolveConnectedPrivileged(norm, backend)?.second
            if (mgr != null && service != null) {
                val mount = mgr.statMountViaService(service, norm)
                if (mount.errnoCode == 0) return mount.isReadOnly
            }
        }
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

    override fun loadEntryDetails(entry: FsEntry, backend: AccessBackend): EntryPreviewDetails {
        if (backend.isRemote || PathFormat.isRemotePath(entry.path)) {
            val rm = remoteManager
            val driver = if (rm != null) runCatching { rm.getOrConnectDriverForPath(entry.path) }.getOrNull() else null
            val textSnippet = if (driver != null && entry.kind == FsEntryKind.FILE && isTextPreviewCandidate(entry)) {
                driver.readBoundedPreview(entry.path, 32_768)
            } else {
                null
            }
            val profile = PathFormat.remoteProfileId(entry.path)?.let { rm?.findProfile(it) }
            val endpointDesc = if (profile != null) {
                "${profile.protocol.name} · ${profile.host}:${profile.port}"
            } else {
                entry.selinuxContext
            }
            val pdfMeta = if (entry.kind == FsEntryKind.FILE && entry.extensionLower == "pdf") {
                PdfDocumentSession.probeQuickMetadata(
                    context = context,
                    path = entry.path,
                    backend = backend,
                    privilegedManager = privilegedManager,
                    remoteManager = remoteManager,
                )
            } else {
                null
            }
            val videoMeta = if (entry.kind == FsEntryKind.FILE && BuiltInFileRouter.isVideoFileName(entry.name)) {
                VideoMetadataProbe.probeMetadata(
                    context = context,
                    path = entry.path,
                    backend = backend,
                    privilegedManager = privilegedManager,
                    remoteManager = remoteManager,
                )
            } else {
                null
            }
            return EntryPreviewDetails(
                selinuxContext = endpointDesc,
                textSnippet = textSnippet,
                apkInfoSummary = null,
                pdfInfoSummary = pdfMeta?.formatSummary(),
                pdfCompactBadge = pdfMeta?.formatCompactBadge(),
                videoInfoSummary = videoMeta?.formatSummary(),
                videoCompactBadge = videoMeta?.formatCompactBadge(),
            )
        }
        val service = if (backend != AccessBackend.ORDINARY) resolveConnectedPrivileged(entry.path, backend)?.second else null
        val brief = if (service != null) {
            runCatching { service.statBrief(entry.path) }.getOrNull()
        } else {
            NativePosixFs.statBriefRaw(entry.path)
        }
        val selinux = if (service != null) {
            runCatching { service.readSelinuxContext(entry.path) }.getOrNull()
        } else {
            NativePosixFs.readSelinuxContext(entry.path)
        }
        val textSnippet = if (entry.kind == FsEntryKind.FILE && isTextPreviewCandidate(entry)) {
            if (service != null) {
                runCatching { service.readBoundedPreview(entry.path, 32_768) }.getOrNull()
            } else {
                NativePosixFs.readBoundedTextPreview(entry.path, maxBytes = 32_768)
            }
        } else {
            null
        }
        val apkSummary = if (backend == AccessBackend.ORDINARY && entry.kind == FsEntryKind.FILE && entry.extensionLower == "apk") {
            readApkSummary(entry.path)
        } else {
            null
        }
        val pdfMeta = if (entry.kind == FsEntryKind.FILE && entry.extensionLower == "pdf") {
            PdfDocumentSession.probeQuickMetadata(
                context = context,
                path = entry.path,
                backend = backend,
                privilegedManager = privilegedManager,
                remoteManager = remoteManager,
            )
        } else {
            null
        }
        val videoMeta = if (entry.kind == FsEntryKind.FILE && BuiltInFileRouter.isVideoFileName(entry.name)) {
            VideoMetadataProbe.probeMetadata(
                context = context,
                path = entry.path,
                backend = backend,
                privilegedManager = privilegedManager,
                remoteManager = remoteManager,
            )
        } else {
            null
        }
        val okBrief = brief != null && brief.size >= 5 && brief[0] == 0L
        return EntryPreviewDetails(
            selinuxContext = selinux ?: "无读取权限或文件系统不支持",
            textSnippet = textSnippet,
            apkInfoSummary = apkSummary,
            pdfInfoSummary = pdfMeta?.formatSummary(),
            pdfCompactBadge = pdfMeta?.formatCompactBadge(),
            videoInfoSummary = videoMeta?.formatSummary(),
            videoCompactBadge = videoMeta?.formatCompactBadge(),
            rawModeBits = if (okBrief) (brief[2].toInt() and 0xFFF) else null,
            rawUid = if (okBrief) brief[3].toInt() else null,
            rawGid = if (okBrief) brief[4].toInt() else null,
        )
    }

    override fun createSymlink(
        parentPath: String,
        linkName: String,
        target: String,
        backend: AccessBackend,
    ): Result<Unit> {
        val cleanName = linkName.trim()
        val cleanTarget = target.trim()
        if (cleanName.isEmpty() || '/' in cleanName || cleanTarget.isEmpty()) {
            return Result.failure(IllegalArgumentException("链接名或目标路径无效"))
        }
        val linkPath = PathFormat.childPath(parentPath, cleanName)
        val rc = if (backend != AccessBackend.ORDINARY) {
            val service = resolveConnectedPrivileged(linkPath, backend)?.second
                ?: return Result.failure(IllegalStateException("请先连接 ${backend.displayLabel}"))
            runCatching { service.createSymlink(cleanTarget, linkPath) }.getOrDefault(-1)
        } else {
            NativePosixFs.createSymlink(cleanTarget, linkPath)
        }
        return if (rc == 0) Result.success(Unit) else Result.failure(IllegalStateException("创建符号链接失败 (errno=$rc)"))
    }

    override fun applyAttributes(
        path: String,
        backend: AccessBackend,
        chmodMode: Int?,
        chownUid: Int?,
        chownGid: Int?,
        selinuxContext: String?,
    ): Result<Unit> {
        val norm = PathFormat.normalizePosixPath(path)
        val service = if (backend != AccessBackend.ORDINARY) {
            resolveConnectedPrivileged(norm, backend)?.second
                ?: return Result.failure(IllegalStateException("请先连接 ${backend.displayLabel}"))
        } else {
            null
        }

        val errors = mutableListOf<String>()
        if (chmodMode != null) {
            val rc = if (service != null) {
                runCatching { service.chmodEntry(norm, chmodMode) }.getOrDefault(-1)
            } else {
                NativePosixFs.chmodEntry(norm, chmodMode)
            }
            if (rc != 0) errors += "chmod 失败 (errno=$rc)"
        }
        if (chownUid != null || chownGid != null) {
            val u = chownUid ?: -1
            val g = chownGid ?: -1
            val rc = if (service != null) {
                runCatching { service.chownEntry(norm, u, g) }.getOrDefault(-1)
            } else {
                NativePosixFs.chownEntry(norm, u, g)
            }
            if (rc != 0) errors += "chown 失败 (errno=$rc)"
        }
        if (!selinuxContext.isNullOrBlank()) {
            val ctx = selinuxContext.trim()
            val rc = if (service != null) {
                runCatching { service.setSelinuxContext(norm, ctx) }.getOrDefault(-1)
            } else {
                NativePosixFs.setSelinuxContext(norm, ctx)
            }
            if (rc != 0) errors += "SELinux 上下文设置失败 (errno=$rc)"
        }
        return if (errors.isEmpty()) Result.success(Unit) else Result.failure(IllegalStateException(errors.joinToString("；")))
    }

    private fun formatErrnoMessage(
        norm: String,
        errno: Int,
        backend: AccessBackend,
        needsAllFiles: Boolean,
    ): String = when (errno) {
        OsConstants.EACCES, OsConstants.EPERM -> when {
            needsAllFiles -> "尚未授予「所有文件访问权限」，无法读取共享存储目录：$norm"
            backend == AccessBackend.ORDINARY &&
                (norm.startsWith(PathFormat.childPath(primaryStorageRoot, "Android/data")) ||
                    norm.startsWith(PathFormat.childPath(primaryStorageRoot, "Android/obb"))) ->
                "普通权限无法访问 $norm，请连接 Shizuku 或 Root。"
            backend == AccessBackend.ORDINARY ->
                "普通应用 UID 无权读取 $norm，请连接 Root 后访问。"
            else -> "${backend.displayLabel} 仍受 SELinux 或用户加密状态限制，无法读取 $norm (errno=$errno)"
        }
        OsConstants.ENOENT -> "目录不存在：$norm"
        OsConstants.ENOTDIR -> "目标不是目录：$norm"
        -2 -> "${backend.displayLabel} 连接已中断，请重新连接后刷新。"
        else -> "无法读取目录 $norm (errno=$errno)"
    }

    private fun isSharedStoragePath(norm: String): Boolean {
        val root = primaryStorageRoot
        return norm == root || norm.startsWith("$root/") || norm.startsWith("/storage/")
    }

    private fun isTextPreviewCandidate(entry: FsEntry): Boolean {
        val ext = entry.extensionLower
        if (ext in TEXT_EXTENSIONS) return true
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
