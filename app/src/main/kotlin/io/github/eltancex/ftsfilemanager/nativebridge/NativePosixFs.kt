package io.github.eltancex.ftsfilemanager.nativebridge

import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class NativeDirListResult(
    val errnoCode: Int,
    val entries: List<FsEntry>,
)

data class NativeMountSpace(
    val errnoCode: Int,
    val isReadOnly: Boolean,
    val totalBytes: Long,
    val availableBytes: Long,
)

data class NativeSearchResult(
    val errnoCode: Int,
    val entries: List<FsEntry>,
    val scannedCount: Int,
    val elapsedMs: Long,
    val truncated: Boolean,
    val cancelled: Boolean,
)

data class NativeFolderSizeFrame(
    val errnoCode: Int,
    val isDone: Boolean,
    val isCancelled: Boolean,
    val hasError: Boolean,
    val logicalBytes: Long,
    val allocatedBytes: Long,
    val fileCount: Long,
    val dirCount: Long,
    val symlinkCount: Long,
    val errorCount: Long,
)

object NativePosixFs {
    private const val FTS1_MAGIC = 0x31535446
    private const val FTS2_MAGIC = 0x32535446
    internal const val FTS3_MAGIC = 0x33535446
    internal const val FTS3_FRAME_BYTES = 64
    private const val FTS3_FLAG_DONE = 1
    private const val FTS3_FLAG_CANCELLED = 2
    private const val FTS3_FLAG_ERROR = 4
    private val dateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US).withZone(ZoneId.systemDefault())

    private val loadOutcome: Pair<Boolean, String?> = try {
        System.loadLibrary("fts_native_core")
        true to null
    } catch (err: Throwable) {
        false to "${err.javaClass.name}: ${err.message.orEmpty()}"
    }

    private val loaded: Boolean get() = loadOutcome.first
    val nativeLoadError: String? get() = loadOutcome.second

    private external fun listDirectoryPackedNative(path: String, maxEntries: Int): ByteArray?
    private external fun statMountAndSpaceNative(path: String): LongArray?
    private external fun statBriefNative(path: String): LongArray?
    private external fun readSymlinkTargetNative(path: String): String?
    private external fun readSelinuxContextNative(path: String): String?
    private external fun readBoundedPreviewNative(path: String, maxBytes: Int): String?
    private external fun readMountInfoRawNative(): String?
    private external fun createDirectoryNative(path: String, mode: Int): Int
    private external fun createEmptyFileNative(path: String, mode: Int): Int
    private external fun renameEntryNative(srcPath: String, dstPath: String, replaceExisting: Boolean): Int
    private external fun unlinkSingleEntryNative(path: String): Int
    private external fun createSymlinkNative(target: String, linkPath: String): Int
    private external fun copyTimestampsNative(srcPath: String, dstPath: String): Int
    private external fun statDeviceIdNative(path: String): Long
    private external fun chmodEntryNative(path: String, mode: Int): Int
    private external fun chownEntryNative(path: String, uid: Int, gid: Int): Int
    private external fun setSelinuxContextNative(path: String, context: String): Int
    private external fun searchDirectoryPackedNative(
        rootPath: String,
        query: String,
        matchMode: Int,
        caseSensitive: Boolean,
        includeHidden: Boolean,
        kindFilter: Int,
        minSizeBytes: Long,
        maxSizeBytes: Long,
        maxDepth: Int,
        maxResults: Int,
        searchId: Long,
    ): ByteArray?
    private external fun cancelNativeSearchNative(searchId: Long)
    private external fun createDirWatcherNative(dirPath: String): Long
    private external fun pollDirWatcherNative(handleId: Long, timeoutMs: Int): Int
    private external fun closeDirWatcherNative(handleId: Long)
    private external fun measureDirectoryToFdNative(path: String, measureId: Long, outFd: Int): Int
    private external fun measureDirectorySyncNative(path: String, measureId: Long): LongArray?
    private external fun cancelMeasureDirectoryNative(measureId: Long)

    val isNativeLoaded: Boolean get() = loaded

    fun listDirectoryPackedRaw(dirPath: String, maxEntries: Int = 200_000): ByteArray? =
        if (loaded) listDirectoryPackedNative(dirPath, maxEntries) else null

    fun statBriefRaw(path: String): LongArray? =
        if (loaded) statBriefNative(path) else null

    fun readSymlinkTarget(path: String): String? =
        if (loaded) runCatching { readSymlinkTargetNative(path) }.getOrNull() else null

    fun readMountInfoRaw(): String =
        if (loaded) runCatching { readMountInfoRawNative().orEmpty() }.getOrDefault("") else ""

    fun createDirectory(path: String, mode: Int = 0b111_111_101): Int =
        if (loaded) createDirectoryNative(path, mode) else -1

    fun createEmptyFile(path: String, mode: Int = 0b110_110_100): Int =
        if (loaded) createEmptyFileNative(path, mode) else -1

    fun renameEntry(srcPath: String, dstPath: String, replaceExisting: Boolean): Int =
        if (loaded) renameEntryNative(srcPath, dstPath, replaceExisting) else -1

    fun unlinkSingleEntry(path: String): Int =
        if (loaded) unlinkSingleEntryNative(path) else -1

    fun createSymlink(target: String, linkPath: String): Int =
        if (loaded) createSymlinkNative(target, linkPath) else -1

    fun copyTimestamps(srcPath: String, dstPath: String): Int =
        if (loaded) copyTimestampsNative(srcPath, dstPath) else -1

    fun statDeviceId(path: String): Long =
        if (loaded) statDeviceIdNative(path) else -1L

    fun chmodEntry(path: String, mode: Int): Int =
        if (loaded) chmodEntryNative(path, mode) else -1

    fun chownEntry(path: String, uid: Int, gid: Int): Int =
        if (loaded) chownEntryNative(path, uid, gid) else -1

    fun setSelinuxContext(path: String, context: String): Int =
        if (loaded) setSelinuxContextNative(path, context) else -1

    fun searchDirectoryPackedRaw(
        rootPath: String,
        query: String,
        matchMode: Int = 0,
        caseSensitive: Boolean = false,
        includeHidden: Boolean = false,
        kindFilter: Int = 0,
        minSizeBytes: Long = -1L,
        maxSizeBytes: Long = -1L,
        maxDepth: Int = 24,
        maxResults: Int = 2000,
        searchId: Long = 0L,
    ): ByteArray? = if (loaded) {
        searchDirectoryPackedNative(
            rootPath = rootPath,
            query = query,
            matchMode = matchMode,
            caseSensitive = caseSensitive,
            includeHidden = includeHidden,
            kindFilter = kindFilter,
            minSizeBytes = minSizeBytes,
            maxSizeBytes = maxSizeBytes,
            maxDepth = maxDepth,
            maxResults = maxResults,
            searchId = searchId,
        )
    } else {
        null
    }

    fun searchDirectory(
        rootPath: String,
        query: String,
        matchMode: Int = 0,
        caseSensitive: Boolean = false,
        includeHidden: Boolean = false,
        kindFilter: Int = 0,
        minSizeBytes: Long = -1L,
        maxSizeBytes: Long = -1L,
        maxDepth: Int = 24,
        maxResults: Int = 2000,
        searchId: Long = 0L,
        isReadOnlyMount: Boolean = false,
    ): NativeSearchResult {
        val raw = searchDirectoryPackedRaw(
            rootPath = rootPath,
            query = query,
            matchMode = matchMode,
            caseSensitive = caseSensitive,
            includeHidden = includeHidden,
            kindFilter = kindFilter,
            minSizeBytes = minSizeBytes,
            maxSizeBytes = maxSizeBytes,
            maxDepth = maxDepth,
            maxResults = maxResults,
            searchId = searchId,
        ) ?: return NativeSearchResult(-1, emptyList(), 0, 0L, truncated = false, cancelled = false)
        return decodeFts2SearchPacket(raw, isReadOnlyMount)
    }

    fun cancelNativeSearch(searchId: Long) {
        if (loaded && searchId != 0L) {
            cancelNativeSearchNative(searchId)
        }
    }

    fun createDirWatcher(dirPath: String): Long =
        if (loaded) createDirWatcherNative(dirPath) else 0L

    fun pollDirWatcher(handleId: Long, timeoutMs: Int): Int =
        if (loaded && handleId > 0L) pollDirWatcherNative(handleId, timeoutMs) else -1

    fun closeDirWatcher(handleId: Long) {
        if (loaded && handleId > 0L) closeDirWatcherNative(handleId)
    }

    fun measureDirectoryToFd(path: String, measureId: Long, outFd: Int): Int =
        if (loaded) measureDirectoryToFdNative(path, measureId, outFd) else -1

    fun measureDirectorySync(path: String, measureId: Long = 0L): NativeFolderSizeFrame? {
        if (!loaded) return null
        val arr = measureDirectorySyncNative(path, measureId) ?: return null
        if (arr.size < 8) return null
        val flags = arr[1].toInt()
        return NativeFolderSizeFrame(
            errnoCode = arr[0].toInt(),
            isDone = (flags and FTS3_FLAG_DONE) != 0,
            isCancelled = (flags and FTS3_FLAG_CANCELLED) != 0,
            hasError = (flags and FTS3_FLAG_ERROR) != 0,
            logicalBytes = arr[2],
            allocatedBytes = arr[3],
            fileCount = arr[4],
            dirCount = arr[5],
            symlinkCount = arr[6],
            errorCount = arr[7],
        )
    }

    fun cancelMeasureDirectory(measureId: Long) {
        if (loaded && measureId != 0L) {
            cancelMeasureDirectoryNative(measureId)
        }
    }

    internal fun decodeFts3Frame(bytes: ByteArray, offset: Int = 0): NativeFolderSizeFrame? {
        if (bytes.size - offset < FTS3_FRAME_BYTES) return null
        val buf = ByteBuffer.wrap(bytes, offset, FTS3_FRAME_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        if (magic != FTS3_MAGIC) return null
        val flags = buf.int
        val errnoCode = buf.int
        buf.int // reserved
        val logicalBytes = buf.long
        val allocatedBytes = buf.long
        val fileCount = buf.long
        val dirCount = buf.long
        val symlinkCount = buf.long
        val errorCount = buf.long
        return NativeFolderSizeFrame(
            errnoCode = errnoCode,
            isDone = (flags and FTS3_FLAG_DONE) != 0,
            isCancelled = (flags and FTS3_FLAG_CANCELLED) != 0,
            hasError = (flags and FTS3_FLAG_ERROR) != 0,
            logicalBytes = logicalBytes,
            allocatedBytes = allocatedBytes,
            fileCount = fileCount,
            dirCount = dirCount,
            symlinkCount = symlinkCount,
            errorCount = errorCount,
        )
    }

    internal fun decodeFts2SearchPacket(
        packet: ByteArray,
        isReadOnlyMount: Boolean = false,
    ): NativeSearchResult {
        if (packet.size < 24) {
            return NativeSearchResult(-1, emptyList(), 0, 0L, truncated = false, cancelled = false)
        }
        val buf = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        if (magic != FTS2_MAGIC) {
            return NativeSearchResult(-1, emptyList(), 0, 0L, truncated = false, cancelled = false)
        }
        val err = buf.int
        val count = buf.int
        val scanned = buf.int
        val elapsedMs = buf.int.toLong() and 0xFFFFFFFFL
        val flags = buf.int
        val truncated = (flags and 1) != 0
        val cancelled = (flags and 2) != 0
        if (count <= 0) {
            return NativeSearchResult(err, emptyList(), scanned, elapsedMs, truncated, cancelled)
        }

        val entries = ArrayList<FsEntry>(count)
        repeat(count) {
            if (buf.remaining() < 31) return@repeat
            val kindByte = buf.get().toInt() and 0xFF
            val mode = buf.int
            val uid = buf.int
            val gid = buf.int
            val sizeRaw = buf.long
            val mtimeMs = buf.long
            val pathLen = buf.short.toInt() and 0xFFFF
            if (buf.remaining() < pathLen + 2) return@repeat
            val pathBytes = ByteArray(pathLen)
            buf.get(pathBytes)
            val fullPath = String(pathBytes, Charsets.UTF_8)

            val linkLen = buf.short.toInt() and 0xFFFF
            val symlinkTarget = if (linkLen > 0 && buf.remaining() >= linkLen) {
                val linkBytes = ByteArray(linkLen)
                buf.get(linkBytes)
                String(linkBytes, Charsets.UTF_8)
            } else {
                null
            }

            val kind = when (kindByte) {
                0 -> FsEntryKind.DIRECTORY
                1 -> FsEntryKind.FILE
                2 -> FsEntryKind.SYMLINK
                else -> FsEntryKind.OTHER
            }
            val name = PathFormat.fileName(fullPath)
            val modifiedLabel = if (mtimeMs > 0L) {
                dateFormatter.format(Instant.ofEpochMilli(mtimeMs))
            } else {
                "—"
            }

            entries += FsEntry(
                path = fullPath,
                name = name,
                kind = kind,
                sizeBytes = if (sizeRaw >= 0L) sizeRaw else null,
                modifiedLabel = modifiedLabel,
                modifiedEpochMs = mtimeMs,
                typeLabel = inferTypeLabel(kind, name),
                posixMode = formatPosixMode(mode, kind),
                owner = "${formatAndroidUid(uid)}:${formatAndroidUid(gid)}",
                selinuxContext = "按需读取",
                symlinkTarget = symlinkTarget,
                isReadOnlyMount = isReadOnlyMount,
                previewSnippet = null,
            )
        }
        return NativeSearchResult(err, entries, scanned, elapsedMs, truncated, cancelled)
    }

    fun listDirectory(dirPath: String, isReadOnlyMount: Boolean, maxEntries: Int = 200_000): NativeDirListResult {
        if (!loaded) return NativeDirListResult(errnoCode = -1, entries = emptyList())
        val bytes = listDirectoryPackedNative(dirPath, maxEntries)
            ?: return NativeDirListResult(errnoCode = -1, entries = emptyList())
        return decodeFts1Packet(dirPath, bytes, isReadOnlyMount)
    }

    fun statMountAndSpace(path: String): NativeMountSpace {
        if (!loaded) return NativeMountSpace(errnoCode = -1, isReadOnly = false, totalBytes = -1L, availableBytes = -1L)
        val raw = statMountAndSpaceNative(path)
            ?: return NativeMountSpace(errnoCode = -1, isReadOnly = false, totalBytes = -1L, availableBytes = -1L)
        return NativeMountSpace(
            errnoCode = raw[0].toInt(),
            isReadOnly = raw[1] != 0L,
            totalBytes = raw[2],
            availableBytes = raw[3],
        )
    }

    fun readSelinuxContext(path: String): String? {
        if (!loaded) return null
        return runCatching { readSelinuxContextNative(path) }.getOrNull()
    }

    fun readBoundedTextPreview(path: String, maxBytes: Int = 32_768): String? {
        if (!loaded) return null
        return runCatching { readBoundedPreviewNative(path, maxBytes) }.getOrNull()
    }

    internal fun decodeFts1Packet(
        parentDir: String,
        packet: ByteArray,
        isReadOnlyMount: Boolean,
    ): NativeDirListResult {
        if (packet.size < 12) return NativeDirListResult(errnoCode = -1, entries = emptyList())
        val buf = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        if (magic != FTS1_MAGIC) return NativeDirListResult(errnoCode = -1, entries = emptyList())
        val err = buf.int
        val count = buf.int
        if (count <= 0) return NativeDirListResult(errnoCode = err, entries = emptyList())

        val parentNorm = PathFormat.normalizePosixPath(parentDir)
        val result = ArrayList<FsEntry>(count)
        repeat(count) {
            if (buf.remaining() < 51) return@repeat
            val kindByte = buf.get().toInt() and 0xFF
            val mode = buf.int
            val uid = buf.int
            val gid = buf.int
            val sizeRaw = buf.long
            val mtimeMs = buf.long
            @Suppress("UNUSED_VARIABLE")
            val dev = buf.long
            @Suppress("UNUSED_VARIABLE")
            val ino = buf.long
            @Suppress("UNUSED_VARIABLE")
            val nlink = buf.int
            val nameLen = buf.short.toInt() and 0xFFFF
            if (buf.remaining() < nameLen + 2) return@repeat
            val nameBytes = ByteArray(nameLen)
            buf.get(nameBytes)
            val name = String(nameBytes, Charsets.UTF_8)

            val linkLen = buf.short.toInt() and 0xFFFF
            val symlinkTarget = if (linkLen > 0 && buf.remaining() >= linkLen) {
                val linkBytes = ByteArray(linkLen)
                buf.get(linkBytes)
                String(linkBytes, Charsets.UTF_8)
            } else {
                null
            }

            val kind = when (kindByte) {
                0 -> FsEntryKind.DIRECTORY
                1 -> FsEntryKind.FILE
                2 -> FsEntryKind.SYMLINK
                else -> FsEntryKind.OTHER
            }
            val fullPath = PathFormat.childPath(parentNorm, name)
            val modifiedLabel = if (mtimeMs > 0L) {
                dateFormatter.format(Instant.ofEpochMilli(mtimeMs))
            } else {
                "—"
            }

            result += FsEntry(
                path = fullPath,
                name = name,
                kind = kind,
                sizeBytes = if (sizeRaw >= 0L) sizeRaw else null,
                modifiedLabel = modifiedLabel,
                modifiedEpochMs = mtimeMs,
                typeLabel = inferTypeLabel(kind, name),
                posixMode = formatPosixMode(mode, kind),
                owner = "${formatAndroidUid(uid)}:${formatAndroidUid(gid)}",
                selinuxContext = "按需读取",
                symlinkTarget = symlinkTarget,
                isReadOnlyMount = isReadOnlyMount,
                previewSnippet = null,
            )
        }
        return NativeDirListResult(errnoCode = err, entries = result)
    }

    internal fun formatPosixMode(mode: Int, fallbackKind: FsEntryKind): String {
        val typeChar = if (mode != 0) {
            when (mode and 0xF000) {
                0x4000 -> 'd'
                0xA000 -> 'l'
                0x8000 -> '-'
                0x2000 -> 'c'
                0x6000 -> 'b'
                0x1000 -> 'p'
                0xC000 -> 's'
                else -> '?'
            }
        } else {
            when (fallbackKind) {
                FsEntryKind.DIRECTORY -> 'd'
                FsEntryKind.SYMLINK -> 'l'
                FsEntryKind.FILE -> '-'
                FsEntryKind.OTHER -> '?'
            }
        }
        if (mode == 0) return "${typeChar}---------"
        val chars = CharArray(10)
        chars[0] = typeChar
        chars[1] = if ((mode and 0x0100) != 0) 'r' else '-'
        chars[2] = if ((mode and 0x0080) != 0) 'w' else '-'
        chars[3] = when {
            (mode and 0x0800) != 0 && (mode and 0x0040) != 0 -> 's'
            (mode and 0x0800) != 0 -> 'S'
            (mode and 0x0040) != 0 -> 'x'
            else -> '-'
        }
        chars[4] = if ((mode and 0x0020) != 0) 'r' else '-'
        chars[5] = if ((mode and 0x0010) != 0) 'w' else '-'
        chars[6] = when {
            (mode and 0x0400) != 0 && (mode and 0x0008) != 0 -> 's'
            (mode and 0x0400) != 0 -> 'S'
            (mode and 0x0008) != 0 -> 'x'
            else -> '-'
        }
        chars[7] = if ((mode and 0x0004) != 0) 'r' else '-'
        chars[8] = if ((mode and 0x0002) != 0) 'w' else '-'
        chars[9] = when {
            (mode and 0x0200) != 0 && (mode and 0x0001) != 0 -> 't'
            (mode and 0x0200) != 0 -> 'T'
            (mode and 0x0001) != 0 -> 'x'
            else -> '-'
        }
        return String(chars)
    }

    internal fun formatAndroidUid(id: Int): String = when {
        id == 0 -> "root"
        id == 1000 -> "system"
        id == 1015 -> "sdcard_rw"
        id == 1023 -> "media_rw"
        id == 1028 -> "sdcard_r"
        id == 1077 -> "ext_data"
        id == 1078 -> "ext_obb"
        id == 2000 -> "shell"
        id == 9997 -> "everybody"
        id in 10000..19999 -> "u0_a${id - 10000}"
        id >= 100000 -> {
            val user = id / 100000
            val app = id % 100000
            if (app in 10000..19999) "u${user}_a${app - 10000}" else id.toString()
        }
        else -> id.toString()
    }

    internal fun inferTypeLabel(kind: FsEntryKind, name: String): String = when (kind) {
        FsEntryKind.DIRECTORY -> "文件夹"
        FsEntryKind.SYMLINK -> "符号链接"
        FsEntryKind.OTHER -> "特殊文件"
        FsEntryKind.FILE -> {
            val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            when (ext) {
                "kt", "kts" -> "Kotlin 源码"
                "java" -> "Java 源码"
                "cpp", "cc", "c", "h", "hpp" -> "C/C++ 源码"
                "py" -> "Python 脚本"
                "rs" -> "Rust 源码"
                "md" -> "Markdown 文档"
                "txt" -> "文本文件"
                "log" -> "日志文件"
                "json" -> "JSON 文件"
                "xml" -> "XML 文件"
                "toml", "yaml", "yml" -> "配置文件"
                "apk", "apks", "xapk", "apkm", "aab" -> "Android 安装包"
                "zip", "tar", "gz", "tgz", "bz2", "tbz2", "xz", "txz", "lzma", "zst", "7z", "rar", "jar" -> "压缩归档"
                "png", "jpg", "jpeg", "webp", "gif", "svg" -> "图像文件"
                "mp4", "mkv", "mov", "webm" -> "视频文件"
                "mp3", "flac", "ogg", "wav", "m4a" -> "音频文件"
                "pdf" -> "PDF 文档"
                "sh", "ps1" -> "脚本文件"
                "so", "bin", "dex" -> "二进制文件"
                else -> when {
                    ext.length == 3 && ext[0] == 'z' && ext[1].isDigit() && ext[2].isDigit() -> "分卷压缩归档"
                    '.' in name && ext.isNotEmpty() && ext.length <= 8 -> "${ext.uppercase(Locale.ROOT)} 文件"
                    else -> "文件"
                }
            }
        }
    }
}
