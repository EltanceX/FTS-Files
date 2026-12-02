package io.github.eltancex.ftsfilemanager.vfs

class MockVfsRepository : VfsRepository {
    override val isRealFileSystem: Boolean = false
    override val supportsWriteMutations: Boolean = true

    private val entriesByPath = LinkedHashMap<String, FsEntry>()
    private var clockMs: Long = 1_796_140_000_000L

    init {
        seedInitialTree()
    }

    override fun initialPrimaryTabs(): List<InitialTabSpec> = listOf(
        InitialTabSpec("内部存储", "/storage/emulated/0", AccessBackend.ORDINARY),
        InitialTabSpec("Download", "/storage/emulated/0/Download", AccessBackend.ORDINARY),
        InitialTabSpec("tmp", "/data/local/tmp", AccessBackend.ROOT),
    )

    override fun initialSecondaryTab(): InitialTabSpec =
        InitialTabSpec("Projects", "/storage/emulated/0/Documents/Projects", AccessBackend.ORDINARY)

    override fun navigationSections(): List<NavTreeSection> = listOf(
        NavTreeSection(
            id = "quick",
            title = "快速访问",
            items = listOf(
                NavTreeLocation("internal", "内部存储", "/storage/emulated/0", AccessBackend.ORDINARY),
                NavTreeLocation("download", "Download", "/storage/emulated/0/Download", AccessBackend.ORDINARY),
                NavTreeLocation("documents", "Documents", "/storage/emulated/0/Documents", AccessBackend.ORDINARY),
                NavTreeLocation("projects", "Workspace", "/storage/emulated/0/Documents/Projects", AccessBackend.ORDINARY),
            ),
        ),
        NavTreeSection(
            id = "dev",
            title = "开发者入口",
            items = listOf(
                NavTreeLocation("android_data", "/Android/data", "/storage/emulated/0/Android/data", AccessBackend.SHIZUKU),
                NavTreeLocation("local_tmp", "/data/local/tmp", "/data/local/tmp", AccessBackend.SHIZUKU),
            ),
        ),
        NavTreeSection(
            id = "root",
            title = "Root 挂载视图 (Mock)",
            items = listOf(
                NavTreeLocation("rootfs", "/ (rootfs)", "/", AccessBackend.ROOT, isReadOnly = true),
                NavTreeLocation("data_data", "/data/data", "/data/data", AccessBackend.ROOT),
                NavTreeLocation("system_bin", "/system/bin", "/system/bin", AccessBackend.ROOT, isReadOnly = true),
            ),
        ),
    )

    fun exists(path: String): Boolean = entriesByPath.containsKey(PathFormat.normalizePosixPath(path))

    fun stat(path: String): FsEntry? = entriesByPath[PathFormat.normalizePosixPath(path)]

    override fun isDirectory(path: String, backend: AccessBackend): Boolean = stat(path)?.isDirectory == true

    override fun listDirectory(path: String, backend: AccessBackend): VfsListResult {
        val norm = PathFormat.normalizePosixPath(path)
        val entry = entriesByPath[norm]
        if (entry == null || !entry.isDirectory) {
            return VfsListResult(
                entries = emptyList(),
                isReadOnlyMount = isReadOnlyPath(norm, backend),
                errorMessage = "目录不存在: $norm",
            )
        }
        val items = entriesByPath.values.filter { item ->
            item.path != norm && PathFormat.parentPath(item.path) == norm
        }
        return VfsListResult(
            entries = items,
            isReadOnlyMount = isReadOnlyPath(norm, backend),
            totalSpaceBytes = 256L * 1024 * 1024 * 1024,
            availableSpaceBytes = 142L * 1024 * 1024 * 1024,
        )
    }

    override fun isReadOnlyPath(path: String, backend: AccessBackend): Boolean {
        val norm = PathFormat.normalizePosixPath(path)
        return norm == "/" || norm == "/system" || norm.startsWith("/system/")
    }

    override fun resolveSymlinkTarget(entry: FsEntry): String? {
        val target = entry.symlinkTarget ?: return null
        return if (target.startsWith('/')) {
            PathFormat.normalizePosixPath(target)
        } else {
            PathFormat.childPath(PathFormat.parentPath(entry.path), target)
        }
    }

    override fun loadEntryDetails(entry: FsEntry, backend: AccessBackend): EntryPreviewDetails = EntryPreviewDetails(
        selinuxContext = entry.selinuxContext,
        textSnippet = entry.previewSnippet,
        rawModeBits = io.github.eltancex.ftsfilemanager.privileged.MountInfoParser.parsePosixStringToModeBits(entry.posixMode),
        rawUid = 0,
        rawGid = 0,
    )

    override fun createSymlink(
        parentPath: String,
        linkName: String,
        target: String,
        backend: AccessBackend,
    ): Result<Unit> {
        val clean = linkName.trim()
        if (clean.isEmpty() || '/' in clean || target.isBlank()) {
            return Result.failure(IllegalArgumentException("无效符号链接"))
        }
        val linkPath = PathFormat.childPath(parentPath, clean)
        if (exists(linkPath)) return Result.failure(IllegalStateException("目标已存在"))
        addSymlink(linkPath, target.trim(), "2026-12-02 20:00")
        return Result.success(Unit)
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
        val existing = entriesByPath[norm] ?: return Result.failure(IllegalStateException("找不到条目"))
        val updatedMode = if (chmodMode != null) {
            io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs.formatPosixMode(
                (if (existing.isDirectory) 0x4000 else 0x8000) or (chmodMode and 0xFFF),
                existing.kind,
            )
        } else {
            existing.posixMode
        }
        val updatedOwner = if (chownUid != null || chownGid != null) {
            val u = chownUid?.let { io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs.formatAndroidUid(it) } ?: "0"
            val g = chownGid?.let { io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs.formatAndroidUid(it) } ?: "0"
            "$u:$g"
        } else {
            existing.owner
        }
        entriesByPath[norm] = existing.copy(
            posixMode = updatedMode,
            owner = updatedOwner,
            selinuxContext = selinuxContext?.takeIf { it.isNotBlank() } ?: existing.selinuxContext,
        )
        return Result.success(Unit)
    }

    override fun createDirectory(parentPath: String, name: String): Result<FsEntry> {
        val cleanName = name.trim()
        if (cleanName.isEmpty() || cleanName.contains('/')) {
            return Result.failure(IllegalArgumentException("无效文件夹名称"))
        }
        val parent = PathFormat.normalizePosixPath(parentPath)
        if (!exists(parent)) {
            return Result.failure(IllegalStateException("目录不存在: $parent"))
        }
        val target = PathFormat.childPath(parent, cleanName)
        if (exists(target)) {
            return Result.failure(IllegalStateException("目标已存在: $cleanName"))
        }
        clockMs += 1_000L
        val entry = FsEntry(
            path = target,
            name = cleanName,
            kind = FsEntryKind.DIRECTORY,
            sizeBytes = null,
            modifiedLabel = "2026-12-02 18:00",
            modifiedEpochMs = clockMs,
            typeLabel = "文件夹",
            posixMode = "drwxrwx---",
            owner = if (target.startsWith("/data") || target.startsWith("/system")) "root:root" else "u0_a120:ext_data",
            selinuxContext = defaultContextFor(target),
            isReadOnlyMount = isReadOnlyPath(target),
        )
        entriesByPath[target] = entry
        return Result.success(entry)
    }

    override fun createFile(parentPath: String, name: String): Result<FsEntry> {
        val cleanName = name.trim()
        if (cleanName.isEmpty() || cleanName.contains('/')) {
            return Result.failure(IllegalArgumentException("无效文件名称"))
        }
        val parent = PathFormat.normalizePosixPath(parentPath)
        if (!exists(parent)) {
            return Result.failure(IllegalStateException("目录不存在: $parent"))
        }
        val target = PathFormat.childPath(parent, cleanName)
        if (exists(target)) {
            return Result.failure(IllegalStateException("目标已存在: $cleanName"))
        }
        clockMs += 1_000L
        val entry = FsEntry(
            path = target,
            name = cleanName,
            kind = FsEntryKind.FILE,
            sizeBytes = 0L,
            modifiedLabel = "2026-12-02 18:00",
            modifiedEpochMs = clockMs,
            typeLabel = inferTypeLabel(cleanName),
            posixMode = "-rw-r--r--",
            owner = if (target.startsWith("/data") || target.startsWith("/system")) "root:root" else "u0_a120:ext_data",
            selinuxContext = defaultContextFor(target),
            isReadOnlyMount = isReadOnlyPath(target),
            previewSnippet = "// Empty file created in mock VFS",
        )
        entriesByPath[target] = entry
        return Result.success(entry)
    }

    override fun rename(path: String, newName: String): Result<FsEntry> {
        val norm = PathFormat.normalizePosixPath(path)
        val cleanName = newName.trim()
        if (cleanName.isEmpty() || cleanName.contains('/')) {
            return Result.failure(IllegalArgumentException("无效名称"))
        }
        val existing = entriesByPath[norm]
            ?: return Result.failure(IllegalStateException("找不到条目: $norm"))
        val parent = PathFormat.parentPath(norm)
        val newPath = PathFormat.childPath(parent, cleanName)
        if (newPath == norm) return Result.success(existing)
        if (exists(newPath)) {
            return Result.failure(IllegalStateException("目标名称已存在: $cleanName"))
        }

        val toUpdate = entriesByPath.keys.filter { it == norm || it.startsWith("$norm/") }
        val moved = toUpdate.map { oldKey ->
            val oldEntry = entriesByPath.remove(oldKey)!!
            val updatedPath = if (oldKey == norm) newPath else newPath + oldKey.removePrefix(norm)
            val updatedName = if (oldKey == norm) cleanName else oldEntry.name
            val updatedType = if (oldKey == norm && oldEntry.kind == FsEntryKind.FILE) {
                inferTypeLabel(cleanName)
            } else {
                oldEntry.typeLabel
            }
            updatedPath to oldEntry.copy(path = updatedPath, name = updatedName, typeLabel = updatedType)
        }
        moved.forEach { (k, v) -> entriesByPath[k] = v }
        return Result.success(entriesByPath[newPath]!!)
    }

    override fun delete(paths: Collection<String>): Result<Int> {
        var removedCount = 0
        paths.map { PathFormat.normalizePosixPath(it) }.distinct().forEach { norm ->
            val keys = entriesByPath.keys.filter { it == norm || it.startsWith("$norm/") }
            if (keys.isNotEmpty()) {
                keys.forEach { entriesByPath.remove(it) }
                removedCount++
            }
        }
        return Result.success(removedCount)
    }

    override fun paste(sourcePaths: List<String>, targetDirPath: String, move: Boolean): Result<List<String>> {
        val targetDir = PathFormat.normalizePosixPath(targetDirPath)
        if (!exists(targetDir)) {
            return Result.failure(IllegalStateException("目标目录不存在: $targetDir"))
        }
        val createdTargets = mutableListOf<String>()
        for (rawSource in sourcePaths) {
            val source = PathFormat.normalizePosixPath(rawSource)
            val srcEntry = entriesByPath[source] ?: continue
            if (targetDir == source || targetDir.startsWith("$source/")) {
                return Result.failure(IllegalArgumentException("不能将目录粘贴到自身子目录中"))
            }
            val destPath = resolveUniqueTargetPath(targetDir, srcEntry.name)
            val destName = PathFormat.fileName(destPath)
            val subtreeKeys = entriesByPath.keys.filter { it == source || it.startsWith("$source/") }.toList()
            val copies = subtreeKeys.map { oldKey ->
                val item = entriesByPath[oldKey]!!
                val newKey = if (oldKey == source) destPath else destPath + oldKey.removePrefix(source)
                val newName = if (oldKey == source) destName else item.name
                newKey to item.copy(path = newKey, name = newName)
            }
            copies.forEach { (k, v) -> entriesByPath[k] = v }
            if (move && PathFormat.parentPath(source) != targetDir) {
                subtreeKeys.forEach { entriesByPath.remove(it) }
            }
            createdTargets += destPath
        }
        return Result.success(createdTargets)
    }

    private fun resolveUniqueTargetPath(targetDir: String, originalName: String): String {
        val initial = PathFormat.childPath(targetDir, originalName)
        if (!exists(initial)) return initial
        val dot = originalName.lastIndexOf('.')
        val base = if (dot > 0) originalName.substring(0, dot) else originalName
        val ext = if (dot > 0) originalName.substring(dot) else ""
        var index = 1
        while (true) {
            val candidate = PathFormat.childPath(targetDir, "$base ($index)$ext")
            if (!exists(candidate)) return candidate
            index++
        }
    }

    private fun defaultContextFor(path: String): String = when {
        path.startsWith("/storage/emulated") -> "u:object_r:fuse:s0"
        path.startsWith("/data/local/tmp") -> "u:object_r:shell_data_file:s0"
        path.startsWith("/data/data") -> "u:object_r:app_data_file:s0"
        path.startsWith("/system") -> "u:object_r:system_file:s0"
        else -> "u:object_r:rootfs:s0"
    }

    private fun inferTypeLabel(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "kt", "kts" -> "Kotlin 源码"
            "cpp", "h", "hpp" -> "C++ 源码"
            "md" -> "Markdown 文档"
            "json" -> "JSON 配置"
            "toml" -> "TOML 配置"
            "apk" -> "Android 安装包"
            "zip", "tar", "gz", "zst" -> "压缩归档"
            "png", "jpg", "webp" -> "图像文件"
            "log" -> "日志文件"
            "sh", "ps1" -> "脚本文件"
            else -> "文件"
        }
    }

    private fun add(entry: FsEntry) {
        entriesByPath[PathFormat.normalizePosixPath(entry.path)] = entry
    }

    private fun addDir(
        path: String,
        modified: String = "2026-12-01 22:10",
        mode: String = "drwxrwx---",
        owner: String = "u0_a120:ext_data",
        ro: Boolean = false,
    ) {
        clockMs -= 5_000L
        val norm = PathFormat.normalizePosixPath(path)
        add(
            FsEntry(
                path = norm,
                name = PathFormat.fileName(norm),
                kind = FsEntryKind.DIRECTORY,
                sizeBytes = null,
                modifiedLabel = modified,
                modifiedEpochMs = clockMs,
                typeLabel = "文件夹",
                posixMode = mode,
                owner = owner,
                selinuxContext = defaultContextFor(norm),
                isReadOnlyMount = ro,
            ),
        )
    }

    private fun addFile(
        path: String,
        size: Long,
        modified: String,
        mode: String = "-rw-r--r--",
        owner: String = "u0_a120:ext_data",
        ro: Boolean = false,
        snippet: String? = null,
    ) {
        clockMs -= 3_000L
        val norm = PathFormat.normalizePosixPath(path)
        val name = PathFormat.fileName(norm)
        add(
            FsEntry(
                path = norm,
                name = name,
                kind = FsEntryKind.FILE,
                sizeBytes = size,
                modifiedLabel = modified,
                modifiedEpochMs = clockMs,
                typeLabel = inferTypeLabel(name),
                posixMode = mode,
                owner = owner,
                selinuxContext = defaultContextFor(norm),
                isReadOnlyMount = ro,
                previewSnippet = snippet,
            ),
        )
    }

    private fun addSymlink(
        path: String,
        target: String,
        modified: String,
        owner: String = "root:root",
    ) {
        clockMs -= 2_000L
        val norm = PathFormat.normalizePosixPath(path)
        add(
            FsEntry(
                path = norm,
                name = PathFormat.fileName(norm),
                kind = FsEntryKind.SYMLINK,
                sizeBytes = target.length.toLong(),
                modifiedLabel = modified,
                modifiedEpochMs = clockMs,
                typeLabel = "符号链接",
                posixMode = "lrwxrwxrwx",
                owner = owner,
                selinuxContext = defaultContextFor(norm),
                symlinkTarget = target,
                isReadOnlyMount = isReadOnlyPath(norm),
            ),
        )
    }

    private fun seedInitialTree() {
        addDir("/", "2026-11-30 08:00", "drwxr-xr-x", "root:root", ro = true)
        addDir("/storage", "2026-11-30 08:00", "drwxr-xr-x", "root:root")
        addDir("/storage/emulated", "2026-11-30 08:00", "drwx--x---", "root:everybody")
        addDir("/storage/emulated/0", "2026-12-02 00:35", "drwxrwx---", "u0_a120:ext_data")
        addDir("/storage/emulated/0/Android", "2026-12-01 21:00", "drwxrwx---")
        addDir("/storage/emulated/0/Android/data", "2026-12-01 21:00", "drwxrwx--x", "system:ext_data_rw")
        addDir("/storage/emulated/0/Android/data/io.github.eltancex.ftsfilemanager", "2026-12-02 00:40", "drwxrwx--x", "u0_a393:ext_data_rw")
        addDir("/storage/emulated/0/Android/data/io.github.eltancex.rtpath", "2026-12-01 19:20", "drwxrwx--x", "u0_a381:ext_data_rw")
        addDir("/storage/emulated/0/Download", "2026-12-02 00:15", "drwxrwx---")
        addDir("/storage/emulated/0/Documents", "2026-12-01 23:30", "drwxrwx---")
        addDir("/storage/emulated/0/Documents/Projects", "2026-12-02 00:30", "drwxrwx---")
        addDir("/storage/emulated/0/Pictures", "2026-12-01 18:10", "drwxrwx---")

        addFile("/storage/emulated/0/.nomedia", 0L, "2026-11-28 11:00", "-rw-rw----")
        addFile(
            "/storage/emulated/0/v1-design.md",
            14_280L,
            "2026-12-02 00:35",
            snippet = "# FTS File Manager v1\n- Fluent 2 WinUI 3 tablet layout\n- Dual-mode Mouse/Keyboard + Touch\n- Ordinary / Shizuku / libsu Root VFS",
        )
        addFile(
            "/storage/emulated/0/build.gradle.kts",
            2_510L,
            "2026-12-02 00:36",
            snippet = "plugins {\n  alias(libs.plugins.android.application)\n  alias(libs.plugins.kotlin.compose)\n}",
        )
        addFile("/storage/emulated/0/snapshot-2.json", 48_920L, "2026-12-01 20:15", snippet = "{\n  \"nodes\": 100001,\n  \"abi\": \"arm64-v8a\"\n}")
        addFile("/storage/emulated/0/snapshot-10.json", 91_410L, "2026-12-01 20:42", snippet = "{\n  \"nodes\": 1000001,\n  \"medianSec\": 57.82\n}")

        addFile("/storage/emulated/0/Download/fts-filemanager-debug.apk", 12_845_120L, "2026-12-02 00:41")
        addFile("/storage/emulated/0/Download/disksize-arm64-release.apk", 8_942_016L, "2026-12-01 16:40")
        addFile("/storage/emulated/0/Download/ndk-symbols.tar.zst", 64_220_412L, "2026-11-30 14:22")
        addFile("/storage/emulated/0/Download/tablet-layout.png", 278_952L, "2026-12-02 17:51")
        addFile("/storage/emulated/0/Download/.download-cache.log", 4_128L, "2026-12-02 00:10", snippet = "[INFO] cache hit=94% entries=128")

        addFile(
            "/storage/emulated/0/Documents/notes.md",
            3_812L,
            "2026-12-01 23:30",
            snippet = "## Keyboard Shortcuts\nCtrl+L: Edit path\nCtrl+T/W: Tabs\nF2: Rename\nDel: Delete",
        )
        addFile(
            "/storage/emulated/0/Documents/Projects/posix_fs.cpp",
            9_420L,
            "2026-12-02 00:12",
            snippet = "int list_dir_stream(int dirfd, EmitFn emit) {\n  // readdir + fstatat(AT_SYMLINK_NOFOLLOW)\n  return 0;\n}",
        )
        addFile(
            "/storage/emulated/0/Documents/Projects/libs.versions.toml",
            1_480L,
            "2026-12-02 00:37",
            snippet = "[versions]\nagp = \"9.1.0\"\nkotlin = \"2.4.0\"\ncomposeBom = \"2025.08.01\"",
        )
        addFile("/storage/emulated/0/Documents/Projects/.gitignore", 284L, "2026-12-02 00:37", snippet = ".gradle/\nbuild/\nlocal.properties\n.local/")

        addDir("/data", "2026-11-30 08:00", "drwxrwx--x", "system:system")
        addDir("/data/local", "2026-11-30 08:00", "drwxr-x--x", "root:root")
        addDir("/data/local/tmp", "2026-12-02 17:50", "drwxrwx--x", "shell:shell")
        addDir("/data/local/tmp/fts-fixtures", "2026-12-02 17:45", "drwxr-xr-x", "shell:shell")
        addFile(
            "/data/local/tmp/mountinfo.log",
            18_840L,
            "2026-12-02 17:50",
            "-rw-r--r--",
            "shell:shell",
            snippet = "71 29 253:48 / /data rw,nosuid,nodev,noatime - f2fs /dev/block/dm-48",
        )
        addSymlink("/data/local/tmp/current-log", "/data/local/tmp/mountinfo.log", "2026-12-02 17:50", "shell:shell")

        addDir("/data/data", "2026-12-02 00:42", "drwxrwx--x", "system:system")
        addDir("/data/data/io.github.eltancex.ftsfilemanager", "2026-12-02 00:42", "drwx------", "u0_a393:u0_a393")
        addDir("/data/data/io.github.eltancex.rtpath", "2026-12-01 19:20", "drwx------", "u0_a381:u0_a381")

        addDir("/system", "2026-11-30 08:00", "drwxr-xr-x", "root:root", ro = true)
        addDir("/system/bin", "2026-11-30 08:00", "drwxr-xr-x", "root:shell", ro = true)
        addFile("/system/bin/toybox", 612_480L, "2026-11-30 08:00", "-rwxr-xr-x", "root:shell", ro = true)
        addSymlink("/system/bin/ls", "toybox", "2026-11-30 08:00", "root:shell")
        addSymlink("/system/bin/stat", "toybox", "2026-11-30 08:00", "root:shell")
    }
}
