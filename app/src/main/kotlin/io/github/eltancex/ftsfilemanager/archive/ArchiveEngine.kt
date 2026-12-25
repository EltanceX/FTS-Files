package io.github.eltancex.ftsfilemanager.archive

import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.open.FileContentInspector
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.vfs.SortDirection
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.io.outputstream.SplitOutputStream
import net.lingala.zip4j.io.outputstream.ZipOutputStream as Zip4jOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.tukaani.xz.LZMA2Options
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Multi-format archive engine supporting:
 * - ZIP / APK / Split ZIP (.z01..zip): compression levels, AES-256 / AES-128 / ZipCrypto encryption,
 *   split archive creation & merged extraction via Zip4j (Apache-2.0)
 * - 7Z (.7z): listing, extraction (incl. encrypted), and creation (COPY / LZMA2 safe presets)
 * - TAR, TAR.GZ (.tgz), TAR.BZ2 (.tbz2), TAR.XZ (.txz), plus single .gz / .bz2 / .xz streams
 * - Strict Zip-Slip / Tar-Slip canonical path validation on every format
 * - Cooperative cancellation, streaming progress updates, and PosixOpsAdapter multi-backend support
 */
class ArchiveEngine(
    private val chunkSize: Int = 128 * 1024,
) {
    private val isWindowsHost: Boolean =
        System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")

    fun resolveArchiveFormat(
        archivePath: String,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        explicitFormat: ArchiveFormat? = null,
    ): ArchiveFormat? {
        if (explicitFormat != null) return explicitFormat
        val normArchive = normInputPath(archivePath)
        val fileName = PathFormat.fileName(normArchive)
        ArchiveFormat.detect(fileName)?.let { return it }
        return runCatching {
            FileContentInspector.inspectFile(archivePath, ops, fileName).detectedArchiveFormat
        }.getOrNull()
    }

    fun listEntries(
        archivePath: String,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        password: String? = null,
    ): ArchiveListing {
        val normArchive = normInputPath(archivePath)
        val fileName = PathFormat.fileName(normArchive)
        val format = resolveArchiveFormat(archivePath, ops)
            ?: throw IOException("不支持的压缩格式: $fileName")

        val entries = ArrayList<ArchiveEntryInfo>()
        var totalUncompressed = 0L
        var totalCompressed = 0L
        var anyEncrypted = false
        var isSplitArchive = false
        var splitVolumeCount = 1

        when (format) {
            ArchiveFormat.ZIP -> {
                withRandomAccessArchiveFile(archivePath, ops, includeSplitZipSiblings = true) { hostFile ->
                    val zf = ZipFile(hostFile)
                    if (!password.isNullOrEmpty()) {
                        zf.setPassword(password.toCharArray())
                    }
                    zf.use { zipFile ->
                        isSplitArchive = zipFile.isSplitArchive
                        if (isSplitArchive) {
                            splitVolumeCount = runCatching { zipFile.splitZipFiles.size }.getOrDefault(1).coerceAtLeast(1)
                        }
                        val headers = try {
                            zipFile.fileHeaders
                        } catch (e: ZipException) {
                            throw mapZipException(e, password)
                        }
                        for (fh in headers) {
                            val norm = normalizeEntryPath(fh.fileName)
                            if (norm.isNotEmpty()) {
                                val size = fh.uncompressedSize.coerceAtLeast(0L)
                                val comp = fh.compressedSize.takeIf { it >= 0L } ?: -1L
                                if (fh.isEncrypted) anyEncrypted = true
                                entries += ArchiveEntryInfo(
                                    normalizedPath = norm,
                                    isDirectory = fh.isDirectory || fh.fileName.endsWith("/"),
                                    uncompressedSize = size,
                                    compressedSize = comp,
                                    modifiedEpochMs = fh.lastModifiedTimeEpoch.coerceAtLeast(0L),
                                    isEncrypted = fh.isEncrypted,
                                )
                                totalUncompressed += size
                                if (comp > 0L) totalCompressed += comp
                            }
                        }
                    }
                }
            }
            ArchiveFormat.SEVEN_Z -> {
                withRandomAccessArchiveFile(archivePath, ops, includeSplitZipSiblings = false) { hostFile ->
                    try {
                        openSevenZFile(hostFile, password).use { sevenZ ->
                            for (se in sevenZ.entries) {
                                val rawName = se.name ?: continue
                                val norm = normalizeEntryPath(rawName)
                                if (norm.isEmpty()) continue
                                val size = if (se.isDirectory) 0L else se.size.coerceAtLeast(0L)
                                val mtime = if (se.hasLastModifiedDate) se.lastModifiedDate.time.coerceAtLeast(0L) else 0L
                                val encryptedEntry = isSevenZEntryEncrypted(se)
                                if (encryptedEntry) anyEncrypted = true
                                entries += ArchiveEntryInfo(
                                    normalizedPath = norm,
                                    isDirectory = se.isDirectory || rawName.endsWith("/"),
                                    uncompressedSize = size,
                                    compressedSize = -1L,
                                    modifiedEpochMs = mtime,
                                    isEncrypted = encryptedEntry,
                                )
                                totalUncompressed += size
                            }
                            val fileLen = hostFile.length()
                            if (fileLen > 0L) totalCompressed = fileLen
                        }
                    } catch (e: PasswordRequiredException) {
                        throw ArchivePasswordRequiredException(
                            message = if (password.isNullOrEmpty()) "该 7Z 压缩包已加密，请输入密码" else "7Z 密码错误，请重试",
                            wrongPassword = !password.isNullOrEmpty(),
                        )
                    } catch (e: IOException) {
                        if (isSevenZPasswordError(e, password)) {
                            throw ArchivePasswordRequiredException(
                                message = if (password.isNullOrEmpty()) "该 7Z 压缩包已加密，请输入密码" else "7Z 密码错误，请重试",
                                wrongPassword = !password.isNullOrEmpty(),
                            )
                        }
                        throw e
                    }
                }
            }
            ArchiveFormat.TAR -> {
                ops.openInputStream(archivePath).use { raw ->
                    readTarStream(BufferedInputStream(raw, chunkSize)) { entry, _ ->
                        entries += entry
                        totalUncompressed += entry.uncompressedSize
                    }
                }
            }
            ArchiveFormat.TAR_GZ -> {
                ops.openInputStream(archivePath).use { raw ->
                    GZIPInputStream(BufferedInputStream(raw, chunkSize), chunkSize).use { gzis ->
                        readTarStream(gzis) { entry, _ ->
                            entries += entry
                            totalUncompressed += entry.uncompressedSize
                        }
                    }
                }
            }
            ArchiveFormat.TAR_BZ2 -> {
                ops.openInputStream(archivePath).use { raw ->
                    BZip2CompressorInputStream(BufferedInputStream(raw, chunkSize), true).use { bzis ->
                        readTarStream(bzis) { entry, _ ->
                            entries += entry
                            totalUncompressed += entry.uncompressedSize
                        }
                    }
                }
            }
            ArchiveFormat.TAR_XZ -> {
                ops.openInputStream(archivePath).use { raw ->
                    XZCompressorInputStream(BufferedInputStream(raw, chunkSize), true).use { xzis ->
                        readTarStream(xzis) { entry, _ ->
                            entries += entry
                            totalUncompressed += entry.uncompressedSize
                        }
                    }
                }
            }
            ArchiveFormat.GZIP_SINGLE -> {
                val innerName = stripSingleSuffix(fileName, ".gz")
                val compressed = ops.fileSizeNoFollow(archivePath) ?: -1L
                entries += ArchiveEntryInfo(
                    normalizedPath = innerName,
                    isDirectory = false,
                    uncompressedSize = -1L,
                    compressedSize = compressed,
                    modifiedEpochMs = 0L,
                )
                if (compressed > 0L) totalCompressed = compressed
            }
            ArchiveFormat.BZIP2_SINGLE -> {
                val innerName = stripSingleSuffix(fileName, ".bz2")
                val compressed = ops.fileSizeNoFollow(archivePath) ?: -1L
                entries += ArchiveEntryInfo(
                    normalizedPath = innerName,
                    isDirectory = false,
                    uncompressedSize = -1L,
                    compressedSize = compressed,
                    modifiedEpochMs = 0L,
                )
                if (compressed > 0L) totalCompressed = compressed
            }
            ArchiveFormat.XZ_SINGLE -> {
                val innerName = stripSingleSuffix(fileName, ".xz")
                val compressed = ops.fileSizeNoFollow(archivePath) ?: -1L
                entries += ArchiveEntryInfo(
                    normalizedPath = innerName,
                    isDirectory = false,
                    uncompressedSize = -1L,
                    compressedSize = compressed,
                    modifiedEpochMs = 0L,
                )
                if (compressed > 0L) totalCompressed = compressed
            }
        }

        return ArchiveListing(
            archivePath = archivePath,
            format = format,
            entries = entries,
            totalUncompressedBytes = totalUncompressed,
            totalCompressedBytes = totalCompressed,
            isEncrypted = anyEncrypted,
            isSplitArchive = isSplitArchive,
            splitVolumeCount = splitVolumeCount,
        )
    }

    /**
     * Computes direct virtual children for a directory prefix inside an archive ("" = archive root).
     */
    fun listVirtualDirectory(entries: List<ArchiveEntryInfo>, virtualDir: String): List<ArchiveVirtualNode> {
        val prefix = virtualDir.trim('/').let { if (it.isEmpty()) "" else "$it/" }
        val dirs = LinkedHashMap<String, MutableList<ArchiveEntryInfo>>()
        val files = ArrayList<ArchiveVirtualNode>()

        for (entry in entries) {
            val cleanPath = entry.normalizedPath.trim('/')
            if (cleanPath.isEmpty()) continue
            if (prefix.isNotEmpty() && !cleanPath.startsWith(prefix)) continue
            val remainder = cleanPath.removePrefix(prefix)
            if (remainder.isEmpty()) continue
            val slashIdx = remainder.indexOf('/')
            if (slashIdx >= 0) {
                val dirName = remainder.substring(0, slashIdx)
                dirs.getOrPut(dirName) { ArrayList() }.add(entry)
            } else if (entry.isDirectory) {
                dirs.getOrPut(remainder) { ArrayList() }
            } else {
                files += ArchiveVirtualNode(
                    name = remainder,
                    virtualPath = cleanPath,
                    isDirectory = false,
                    sizeBytes = entry.uncompressedSize,
                    compressedBytes = entry.compressedSize,
                    modifiedEpochMs = entry.modifiedEpochMs,
                    isEncrypted = entry.isEncrypted,
                )
            }
        }

        val dirNodes = dirs.entries.map { (name, children) ->
            val vPath = if (prefix.isEmpty()) name else "$prefix$name"
            val hasKnownCompressed = children.any { !it.isDirectory && it.compressedSize >= 0L }
            ArchiveVirtualNode(
                name = name,
                virtualPath = vPath,
                isDirectory = true,
                sizeBytes = children.sumOf { it.uncompressedSize.coerceAtLeast(0L) },
                compressedBytes = if (hasKnownCompressed) {
                    children.sumOf { if (!it.isDirectory) it.compressedSize.coerceAtLeast(0L) else 0L }
                } else {
                    -1L
                },
                modifiedEpochMs = children.maxOfOrNull { it.modifiedEpochMs } ?: 0L,
                childCount = children.count { !it.isDirectory },
                isEncrypted = children.any { it.isEncrypted },
            )
        }.sortedBy { it.name.lowercase(Locale.ROOT) }

        return dirNodes + files.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    /**
     * Filters and sorts virtual archive nodes (directories always stay above files).
     */
    fun sortVirtualNodes(
        nodes: List<ArchiveVirtualNode>,
        sortField: ArchiveSortField = ArchiveSortField.NAME,
        sortDirection: SortDirection = SortDirection.ASC,
        filterQuery: String = "",
    ): List<ArchiveVirtualNode> {
        val needle = filterQuery.trim().lowercase(Locale.ROOT)
        val filtered = if (needle.isEmpty()) {
            nodes
        } else {
            nodes.filter { node ->
                node.name.lowercase(Locale.ROOT).contains(needle) ||
                    node.typeLabel.lowercase(Locale.ROOT).contains(needle)
            }
        }
        val comparator = Comparator<ArchiveVirtualNode> { a, b ->
            if (a.isDirectory != b.isDirectory) {
                return@Comparator if (a.isDirectory) -1 else 1
            }
            val primary = when (sortField) {
                ArchiveSortField.NAME -> PathFormat.naturalCompare(a.name, b.name)
                ArchiveSortField.COMPRESSED_SIZE -> a.compressedBytes.compareTo(b.compressedBytes)
                ArchiveSortField.UNCOMPRESSED_SIZE -> a.sizeBytes.compareTo(b.sizeBytes)
                ArchiveSortField.TYPE -> PathFormat.naturalCompare(a.typeLabel, b.typeLabel)
                ArchiveSortField.MODIFIED -> a.modifiedEpochMs.compareTo(b.modifiedEpochMs)
                ArchiveSortField.RATIO -> (a.compressionRatioPercent ?: Int.MIN_VALUE)
                    .compareTo(b.compressionRatioPercent ?: Int.MIN_VALUE)
            }
            val directed = if (sortDirection == SortDirection.ASC) primary else -primary
            if (directed != 0) directed else PathFormat.naturalCompare(a.name, b.name)
        }
        return filtered.sortedWith(comparator)
    }

    /**
     * Safely extracts all entries or only entries matching selectedPrefixes to targetDirPath.
     * Guards against Zip-Slip / Tar-Slip traversal attacks and prompts cleanly on encrypted archives.
     * When [stripBaseVirtualDir] is provided (e.g. "docs/sub"), that leading prefix is cleanly stripped
     * from extracted output paths so dragging from a subfolder drops directly without redundant nesting.
     */
    fun extractArchive(
        archivePath: String,
        targetDirPath: String,
        selectedPrefixes: Set<String>? = null,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onProgress: (ArchiveProgress) -> Unit = {},
        password: String? = null,
        stripBaseVirtualDir: String? = null,
        targetOps: PosixOpsAdapter = ops,
    ): ArchiveOperationResult {
        val normArchive = normInputPath(archivePath)
        val fileName = PathFormat.fileName(normArchive)
        val format = resolveArchiveFormat(archivePath, ops)
            ?: throw IOException("不支持的压缩格式: $fileName")

        val normTargetRoot = normInputPath(targetDirPath)
        ensureDirectoryExists(normTargetRoot, targetOps)
        val normalizedFilters = selectedPrefixes?.map { it.trim('/') }?.filter { it.isNotEmpty() }?.toSet()
        val normalizedStripPrefix = stripBaseVirtualDir?.let { normalizeEntryPath(it) }
            ?.takeIf { it.isNotEmpty() }
            ?.let { "$it/" }

        fun shouldExtract(entryNormPath: String): Boolean {
            val clean = entryNormPath.trim('/')
            if (clean.isEmpty()) return false
            if (normalizedFilters.isNullOrEmpty()) return true
            return normalizedFilters.any { sel -> clean == sel || clean.startsWith("$sel/") }
        }

        fun resolveOutputRelPath(safeRel: String): String? {
            if (normalizedStripPrefix == null) return safeRel
            val stripped = if (safeRel.startsWith(normalizedStripPrefix)) {
                safeRel.removePrefix(normalizedStripPrefix)
            } else {
                safeRel
            }
            if (stripped.isEmpty()) return null
            return validateSafeRelativePath(stripped)
        }

        var count = 0
        var totalBytes = 0L
        val buffer = ByteArray(chunkSize)

        when (format) {
            ArchiveFormat.ZIP -> {
                withRandomAccessArchiveFile(archivePath, ops, includeSplitZipSiblings = true) { hostFile ->
                    val zf = ZipFile(hostFile)
                    if (!password.isNullOrEmpty()) {
                        zf.setPassword(password.toCharArray())
                    }
                    zf.use { zipFile ->
                        val headers = try {
                            zipFile.fileHeaders
                        } catch (e: ZipException) {
                            throw mapZipException(e, password)
                        }
                        val totalMatching = headers.count { h ->
                            val rel = runCatching { validateSafeRelativePath(h.fileName) }.getOrNull()
                            rel != null && shouldExtract(rel)
                        }
                        for (fh in headers) {
                            if (cancelled.get()) {
                                return@withRandomAccessArchiveFile
                            }
                            val safeRel = validateSafeRelativePath(fh.fileName)
                            if (safeRel != null && shouldExtract(safeRel)) {
                                val targetRel = resolveOutputRelPath(safeRel) ?: continue
                                val outPath = PathFormat.childPath(normTargetRoot, targetRel)
                                if (fh.isDirectory || fh.fileName.endsWith("/")) {
                                    ensureDirectoryExists(outPath, targetOps)
                                } else {
                                    if (fh.isEncrypted && password.isNullOrEmpty()) {
                                        throw ArchivePasswordRequiredException("该 ZIP 压缩包已加密，请输入密码", wrongPassword = false)
                                    }
                                    ensureDirectoryExists(PathFormat.parentPath(outPath), targetOps)
                                    try {
                                        if (zipFile.isSplitArchive) {
                                            totalBytes += extractSplitZipEntry(zipFile, fh, outPath, targetOps, buffer, cancelled)
                                        } else {
                                            zipFile.getInputStream(fh).use { entryIn ->
                                                totalBytes += copyBoundedStream(entryIn, outPath, targetOps, buffer, cancelled)
                                            }
                                        }
                                    } catch (e: ZipException) {
                                        runCatching { targetOps.unlinkSingle(outPath) }
                                        throw mapZipException(e, password)
                                    } catch (e: IOException) {
                                        runCatching { targetOps.unlinkSingle(outPath) }
                                        if (fh.isEncrypted && isZipPasswordIoError(e)) {
                                            throw ArchivePasswordRequiredException("ZIP 密码错误或数据校验失败，请检查密码", wrongPassword = true)
                                        }
                                        throw e
                                    }
                                }
                                count++
                                onProgress(ArchiveProgress(targetRel, count, totalMatching, totalBytes))
                            }
                        }
                    }
                }
            }
            ArchiveFormat.SEVEN_Z -> {
                withRandomAccessArchiveFile(archivePath, ops, includeSplitZipSiblings = false) { hostFile ->
                    try {
                        openSevenZFile(hostFile, password).use { sevenZ ->
                            while (true) {
                                if (cancelled.get()) break
                                val se = sevenZ.nextEntry ?: break
                                val rawName = se.name ?: continue
                                val safeRel = validateSafeRelativePath(rawName)
                                if (safeRel != null && shouldExtract(safeRel)) {
                                    val targetRel = resolveOutputRelPath(safeRel) ?: continue
                                    val outPath = PathFormat.childPath(normTargetRoot, targetRel)
                                    if (se.isDirectory || rawName.endsWith("/")) {
                                        ensureDirectoryExists(outPath, targetOps)
                                    } else {
                                        ensureDirectoryExists(PathFormat.parentPath(outPath), targetOps)
                                        sevenZ.getInputStream(se).use { entryIn ->
                                            totalBytes += copyBoundedStream(entryIn, outPath, targetOps, buffer, cancelled)
                                        }
                                    }
                                    count++
                                    onProgress(ArchiveProgress(targetRel, count, -1, totalBytes))
                                }
                            }
                        }
                    } catch (e: PasswordRequiredException) {
                        throw ArchivePasswordRequiredException(
                            message = if (password.isNullOrEmpty()) "该 7Z 压缩包已加密，请输入密码" else "7Z 密码错误，请重试",
                            wrongPassword = !password.isNullOrEmpty(),
                        )
                    } catch (e: IOException) {
                        if (isSevenZPasswordError(e, password)) {
                            throw ArchivePasswordRequiredException(
                                message = if (password.isNullOrEmpty()) "该 7Z 压缩包已加密，请输入密码" else "7Z 密码错误，请重试",
                                wrongPassword = !password.isNullOrEmpty(),
                            )
                        }
                        throw e
                    }
                }
            }
            ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_BZ2, ArchiveFormat.TAR_XZ -> {
                ops.openInputStream(archivePath).use { raw ->
                    val buffered = BufferedInputStream(raw, chunkSize)
                    val tarIn: InputStream = when (format) {
                        ArchiveFormat.TAR_GZ -> GZIPInputStream(buffered, chunkSize)
                        ArchiveFormat.TAR_BZ2 -> BZip2CompressorInputStream(buffered, true)
                        ArchiveFormat.TAR_XZ -> XZCompressorInputStream(buffered, true)
                        else -> buffered
                    }
                    tarIn.use { stream ->
                        readTarStream(stream) { entry, payloadStream ->
                            if (cancelled.get()) return@readTarStream
                            val safeRel = validateSafeRelativePath(entry.normalizedPath)
                            if (safeRel != null && shouldExtract(safeRel)) {
                                val targetRel = resolveOutputRelPath(safeRel) ?: return@readTarStream
                                val outPath = PathFormat.childPath(normTargetRoot, targetRel)
                                when {
                                    entry.isDirectory -> ensureDirectoryExists(outPath, targetOps)
                                    entry.isSymlink -> {
                                        // Do not blindly materialize dangerous symlinks escaping extraction root
                                        val linkTarget = entry.symlinkTarget
                                        if (!linkTarget.isNullOrBlank() && !linkTarget.startsWith("/") && ".." !in linkTarget.split('/')) {
                                            ensureDirectoryExists(PathFormat.parentPath(outPath), targetOps)
                                            if (targetOps.existsNoFollow(outPath)) targetOps.unlinkSingle(outPath)
                                            targetOps.createSymlink(linkTarget, outPath)
                                        }
                                    }
                                    payloadStream != null -> {
                                        ensureDirectoryExists(PathFormat.parentPath(outPath), targetOps)
                                        totalBytes += copyBoundedStream(payloadStream, outPath, targetOps, buffer, cancelled)
                                    }
                                }
                                count++
                                onProgress(ArchiveProgress(targetRel, count, -1, totalBytes))
                            }
                        }
                    }
                }
            }
            ArchiveFormat.GZIP_SINGLE, ArchiveFormat.BZIP2_SINGLE, ArchiveFormat.XZ_SINGLE -> {
                val suffix = when (format) {
                    ArchiveFormat.GZIP_SINGLE -> ".gz"
                    ArchiveFormat.BZIP2_SINGLE -> ".bz2"
                    else -> ".xz"
                }
                val innerName = validateSafeRelativePath(stripSingleSuffix(fileName, suffix)) ?: "decompressed.bin"
                val outPath = PathFormat.childPath(normTargetRoot, innerName)
                ops.openInputStream(archivePath).use { raw ->
                    val buffered = BufferedInputStream(raw, chunkSize)
                    val decompressed: InputStream = when (format) {
                        ArchiveFormat.GZIP_SINGLE -> GZIPInputStream(buffered, chunkSize)
                        ArchiveFormat.BZIP2_SINGLE -> BZip2CompressorInputStream(buffered, true)
                        else -> XZCompressorInputStream(buffered, true)
                    }
                    decompressed.use { stream ->
                        totalBytes += copyBoundedStream(stream, outPath, targetOps, buffer, cancelled)
                    }
                }
                count = 1
                onProgress(ArchiveProgress(innerName, 1, 1, totalBytes))
            }
        }

        return ArchiveOperationResult(
            outputPath = normTargetRoot,
            entryCount = count,
            totalBytes = totalBytes,
            cancelled = cancelled.get(),
        )
    }

    /**
     * Extracts a single file entry from an archive into a specific local [targetHostFile] for in-app preview.
     */
    fun extractSingleFileToHost(
        archivePath: String,
        virtualPath: String,
        targetHostFile: File,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        cancelled: AtomicBoolean = AtomicBoolean(false),
        password: String? = null,
    ): Long {
        val cleanTarget = validateSafeRelativePath(virtualPath)
            ?: throw IOException("无效的压缩包条目路径: $virtualPath")
        val normArchive = normInputPath(archivePath)
        val fileName = PathFormat.fileName(normArchive)
        val format = resolveArchiveFormat(archivePath, ops)
            ?: throw IOException("不支持的压缩格式: $fileName")

        targetHostFile.parentFile?.mkdirs()
        val hostOps = DefaultPosixOpsAdapter()
        val outPosix = toPosixPath(targetHostFile)
        val buffer = ByteArray(chunkSize)
        var written = -1L

        when (format) {
            ArchiveFormat.ZIP -> {
                withRandomAccessArchiveFile(archivePath, ops, includeSplitZipSiblings = true) { hostFile ->
                    val zf = ZipFile(hostFile)
                    if (!password.isNullOrEmpty()) zf.setPassword(password.toCharArray())
                    zf.use { zipFile ->
                        val headers = try {
                            zipFile.fileHeaders
                        } catch (e: ZipException) {
                            throw mapZipException(e, password)
                        }
                        val matched = headers.firstOrNull { fh ->
                            !fh.isDirectory && normalizeEntryPath(fh.fileName) == cleanTarget
                        } ?: throw IOException("在压缩包中未找到条目: $cleanTarget")
                        if (matched.isEncrypted && password.isNullOrEmpty()) {
                            throw ArchivePasswordRequiredException("该 ZIP 压缩包已加密，请输入密码", wrongPassword = false)
                        }
                        try {
                            written = if (zipFile.isSplitArchive) {
                                extractSplitZipEntry(zipFile, matched, outPosix, hostOps, buffer, cancelled)
                            } else {
                                zipFile.getInputStream(matched).use { entryIn ->
                                    copyBoundedStream(entryIn, outPosix, hostOps, buffer, cancelled)
                                }
                            }
                        } catch (e: ZipException) {
                            runCatching { targetHostFile.delete() }
                            throw mapZipException(e, password)
                        } catch (e: IOException) {
                            runCatching { targetHostFile.delete() }
                            if (matched.isEncrypted && isZipPasswordIoError(e)) {
                                throw ArchivePasswordRequiredException("ZIP 密码错误或数据校验失败，请检查密码", wrongPassword = true)
                            }
                            throw e
                        }
                    }
                }
            }
            ArchiveFormat.SEVEN_Z -> {
                withRandomAccessArchiveFile(archivePath, ops, includeSplitZipSiblings = false) { hostFile ->
                    try {
                        openSevenZFile(hostFile, password).use { sevenZ ->
                            while (true) {
                                if (cancelled.get()) break
                                val se = sevenZ.nextEntry ?: break
                                val rawName = se.name ?: continue
                                if (!se.isDirectory && normalizeEntryPath(rawName) == cleanTarget) {
                                    sevenZ.getInputStream(se).use { entryIn ->
                                        written = copyBoundedStream(entryIn, outPosix, hostOps, buffer, cancelled)
                                    }
                                    break
                                }
                            }
                        }
                    } catch (e: PasswordRequiredException) {
                        throw ArchivePasswordRequiredException(
                            message = if (password.isNullOrEmpty()) "该 7Z 压缩包已加密，请输入密码" else "7Z 密码错误，请重试",
                            wrongPassword = !password.isNullOrEmpty(),
                        )
                    } catch (e: IOException) {
                        if (isSevenZPasswordError(e, password)) {
                            throw ArchivePasswordRequiredException(
                                message = if (password.isNullOrEmpty()) "该 7Z 压缩包已加密，请输入密码" else "7Z 密码错误，请重试",
                                wrongPassword = !password.isNullOrEmpty(),
                            )
                        }
                        throw e
                    }
                }
            }
            ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_BZ2, ArchiveFormat.TAR_XZ -> {
                ops.openInputStream(archivePath).use { raw ->
                    val buffered = BufferedInputStream(raw, chunkSize)
                    val tarIn: InputStream = when (format) {
                        ArchiveFormat.TAR_GZ -> GZIPInputStream(buffered, chunkSize)
                        ArchiveFormat.TAR_BZ2 -> BZip2CompressorInputStream(buffered, true)
                        ArchiveFormat.TAR_XZ -> XZCompressorInputStream(buffered, true)
                        else -> buffered
                    }
                    tarIn.use { stream ->
                        readTarStream(stream) { entry, payloadStream ->
                            if (written >= 0L || cancelled.get()) return@readTarStream
                            if (!entry.isDirectory && payloadStream != null && entry.normalizedPath == cleanTarget) {
                                written = copyBoundedStream(payloadStream, outPosix, hostOps, buffer, cancelled)
                            }
                        }
                    }
                }
            }
            ArchiveFormat.GZIP_SINGLE, ArchiveFormat.BZIP2_SINGLE, ArchiveFormat.XZ_SINGLE -> {
                ops.openInputStream(archivePath).use { raw ->
                    val buffered = BufferedInputStream(raw, chunkSize)
                    val decompressed: InputStream = when (format) {
                        ArchiveFormat.GZIP_SINGLE -> GZIPInputStream(buffered, chunkSize)
                        ArchiveFormat.BZIP2_SINGLE -> BZip2CompressorInputStream(buffered, true)
                        else -> XZCompressorInputStream(buffered, true)
                    }
                    decompressed.use { stream ->
                        written = copyBoundedStream(stream, outPosix, hostOps, buffer, cancelled)
                    }
                }
            }
        }

        if (written < 0L) {
            throw IOException("在压缩包中未找到可预览的文件: $cleanTarget")
        }
        return written
    }

    /**
     * Atomically adds files and/or directories into an existing non-split `.zip` archive at [targetVirtualDir].
     * All mutations are performed on a staged copy first; on error or cancellation, the original `.zip` is never modified.
     */
    fun addEntriesToZip(
        archivePath: String,
        sourcePaths: List<String>,
        targetVirtualDir: String = "",
        archiveOps: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        sourceOps: PosixOpsAdapter = archiveOps,
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onProgress: (ArchiveProgress) -> Unit = {},
        options: ArchiveCreateOptions = ArchiveCreateOptions(),
        existingPassword: String? = null,
    ): ArchiveOperationResult {
        val normArchive = normInputPath(archivePath)
        if (!normArchive.lowercase(Locale.ROOT).endsWith(".zip")) {
            throw IOException("当前仅支持向 .zip 格式压缩包添加文件")
        }
        val cleanVirtualDir = targetVirtualDir.trim('/').let { raw ->
            if (raw.isEmpty()) "" else validateSafeRelativePath(raw) ?: ""
        }
        val sameBackend = archiveOps === sourceOps ||
            (archiveOps is DefaultPosixOpsAdapter && sourceOps is DefaultPosixOpsAdapter)
        val filteredSources = sourcePaths
            .map { normInputPath(it) }
            .distinct()
            .filter { src -> !(sameBackend && src == normArchive) }
        if (filteredSources.isEmpty()) {
            throw IOException("没有可添加到压缩包的有效文件或文件夹")
        }

        val itemsToPack = ArrayList<Pair<String, String>>() // (sourcePath, archiveRelPath)
        for (src in filteredSources) {
            if (cancelled.get()) break
            val baseName = PathFormat.fileName(src)
            val rootRel = if (cleanVirtualDir.isEmpty()) baseName else "$cleanVirtualDir/$baseName"
            collectPackItems(src, rootRel, sourceOps, itemsToPack, cancelled)
        }
        if (cancelled.get()) {
            return ArchiveOperationResult(normArchive, 0, 0L, cancelled = true)
        }
        if (itemsToPack.isEmpty()) {
            throw IOException("未收集到可添加的条目")
        }

        val parentDir = PathFormat.parentPath(normArchive)
        val stageFile = if (archiveOps is DefaultPosixOpsAdapter) {
            File(toHostFile(parentDir), ".fts-zip-add-${UUID.randomUUID().toString().take(8)}.zip")
        } else {
            File.createTempFile("fts-zip-add-", ".zip")
        }

        var count = 0
        var totalBytes = 0L
        try {
            copyOpsFileToHostFile(archiveOps, normArchive, stageFile)
            val encType = options.effectiveZipEncryption
            val activePassword = when {
                encType != ZipEncryptionType.NONE && !options.password.isNullOrEmpty() -> options.password
                !existingPassword.isNullOrEmpty() -> existingPassword
                else -> null
            }

            val zipFile = if (activePassword != null) {
                ZipFile(stageFile, activePassword.toCharArray())
            } else {
                ZipFile(stageFile)
            }
            zipFile.use { zf ->
                if (zf.isSplitArchive) {
                    throw IOException("分卷 ZIP 压缩包为只读模式，不支持增量添加")
                }
                val existingByNorm = zf.fileHeaders.associateBy { normalizeEntryPath(it.fileName) }
                val duplicatesToRemove = itemsToPack.mapNotNull { (_, relPath) ->
                    val normRel = normalizeEntryPath(relPath)
                    existingByNorm[normRel]?.fileName
                }.distinct()
                if (duplicatesToRemove.isNotEmpty()) {
                    zf.removeFiles(duplicatesToRemove)
                }

                for ((srcPath, relPath) in itemsToPack) {
                    if (cancelled.get()) break
                    val isDir = sourceOps.isDirectoryNoFollow(srcPath)
                    val entryName = if (isDir) "${relPath.trimEnd('/')}/" else relPath.trimEnd('/')
                    val params = buildZip4jParameters(srcPath, entryName, isDir, sourceOps, options)
                    params.isOverrideExistingFilesInZip = true
                    if (isDir) {
                        zf.addStream(ByteArrayInputStream(ByteArray(0)), params)
                    } else {
                        val sizeEstimate = sourceOps.fileSizeNoFollow(srcPath) ?: 0L
                        sourceOps.openInputStream(srcPath).use { input ->
                            zf.addStream(BufferedInputStream(input, chunkSize), params)
                        }
                        totalBytes += sizeEstimate
                    }
                    count++
                    onProgress(ArchiveProgress(entryName, count, itemsToPack.size, totalBytes))
                }
            }

            if (cancelled.get()) {
                return ArchiveOperationResult(normArchive, count, totalBytes, cancelled = true)
            }
            val verified = ZipFile(stageFile).use { it.isValidZipFile }
            if (!verified) {
                throw IOException("修改后的 ZIP 校验失败，已保留原始压缩包")
            }

            commitStagedArchiveFile(stageFile, normArchive, archiveOps)
            return ArchiveOperationResult(
                outputPath = normArchive,
                entryCount = count,
                totalBytes = totalBytes,
                cancelled = false,
                createdVolumePaths = listOf(normArchive),
            )
        } finally {
            runCatching { if (stageFile.exists()) stageFile.delete() }
        }
    }

    /**
     * Atomically deletes selected file or directory virtual paths from an existing non-split `.zip` archive.
     * Directory selections remove the entire matching subtree.
     */
    fun deleteEntriesFromZip(
        archivePath: String,
        virtualPaths: Set<String>,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onProgress: (ArchiveProgress) -> Unit = {},
        password: String? = null,
    ): ArchiveOperationResult {
        val normArchive = normInputPath(archivePath)
        if (!normArchive.lowercase(Locale.ROOT).endsWith(".zip")) {
            throw IOException("当前仅支持从 .zip 格式压缩包删除条目")
        }
        val normalizedTargets = virtualPaths
            .map { normalizeEntryPath(it) }
            .filter { it.isNotEmpty() }
            .toSet()
        if (normalizedTargets.isEmpty()) {
            throw IOException("请先选择要删除的压缩包条目")
        }

        val parentDir = PathFormat.parentPath(normArchive)
        val stageFile = if (ops is DefaultPosixOpsAdapter) {
            File(toHostFile(parentDir), ".fts-zip-del-${UUID.randomUUID().toString().take(8)}.zip")
        } else {
            File.createTempFile("fts-zip-del-", ".zip")
        }

        try {
            copyOpsFileToHostFile(ops, normArchive, stageFile)
            val matchedHeaders = ArrayList<String>()
            var removedBytes = 0L

            val zipFile = if (!password.isNullOrEmpty()) {
                ZipFile(stageFile, password.toCharArray())
            } else {
                ZipFile(stageFile)
            }
            zipFile.use { zf ->
                if (zf.isSplitArchive) {
                    throw IOException("分卷 ZIP 压缩包为只读模式，不支持删除条目")
                }
                for (fh in zf.fileHeaders) {
                    if (cancelled.get()) break
                    val normEntry = normalizeEntryPath(fh.fileName)
                    val matches = normalizedTargets.any { t -> normEntry == t || normEntry.startsWith("$t/") }
                    if (matches) {
                        matchedHeaders += fh.fileName
                        removedBytes += fh.uncompressedSize.coerceAtLeast(0L)
                    }
                }
                if (cancelled.get()) {
                    return ArchiveOperationResult(normArchive, 0, 0L, cancelled = true)
                }
                if (matchedHeaders.isEmpty()) {
                    throw IOException("未在压缩包中找到待删除的条目")
                }
                onProgress(ArchiveProgress(matchedHeaders.first(), 0, matchedHeaders.size, 0L))
                zf.removeFiles(matchedHeaders)
                onProgress(ArchiveProgress(matchedHeaders.last(), matchedHeaders.size, matchedHeaders.size, removedBytes))
            }

            if (cancelled.get()) {
                return ArchiveOperationResult(normArchive, 0, 0L, cancelled = true)
            }
            // Verify resulting archive structure (ZipFile.isValidZipFile is true even for empty ZIP)
            val verified = ZipFile(stageFile).use { it.isValidZipFile }
            if (!verified) {
                throw IOException("删除条目后 ZIP 结构校验失败，已保留原始压缩包")
            }

            commitStagedArchiveFile(stageFile, normArchive, ops)
            return ArchiveOperationResult(
                outputPath = normArchive,
                entryCount = matchedHeaders.size,
                totalBytes = removedBytes,
                cancelled = false,
                createdVolumePaths = listOf(normArchive),
            )
        } finally {
            runCatching { if (stageFile.exists()) stageFile.delete() }
        }
    }

    /**
     * Verifies archive integrity across all supported formats by streaming and decompressing every entry
     * without writing extracted files to disk.
     */
    fun testArchiveIntegrity(
        archivePath: String,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onProgress: (ArchiveProgress) -> Unit = {},
        password: String? = null,
    ): ArchiveIntegrityReport {
        val normArchive = normInputPath(archivePath)
        val fileName = PathFormat.fileName(normArchive)
        val format = resolveArchiveFormat(archivePath, ops)
            ?: throw IOException("不支持的压缩格式: $fileName")

        var testedEntries = 0
        var totalBytes = 0L
        val failedEntries = ArrayList<String>()
        val buffer = ByteArray(chunkSize)

        fun drainStream(input: InputStream): Long {
            var readTotal = 0L
            while (true) {
                if (cancelled.get()) break
                val n = input.read(buffer)
                if (n <= 0) break
                readTotal += n
            }
            return readTotal
        }

        when (format) {
            ArchiveFormat.ZIP -> {
                withRandomAccessArchiveFile(archivePath, ops, includeSplitZipSiblings = true) { hostFile ->
                    val zf = ZipFile(hostFile)
                    if (!password.isNullOrEmpty()) zf.setPassword(password.toCharArray())
                    zf.use { zipFile ->
                        if (!zipFile.isValidZipFile) {
                            failedEntries += "$fileName（ZIP 头部结构损坏）"
                            return@withRandomAccessArchiveFile
                        }
                        val headers = try {
                            zipFile.fileHeaders
                        } catch (e: ZipException) {
                            throw mapZipException(e, password)
                        }
                        val totalCount = headers.size
                        for (fh in headers) {
                            if (cancelled.get()) return@withRandomAccessArchiveFile
                            val safeName = normalizeEntryPath(fh.fileName).ifEmpty { fh.fileName }
                            if (fh.isDirectory || fh.fileName.endsWith("/")) {
                                testedEntries++
                                onProgress(ArchiveProgress(safeName, testedEntries, totalCount, totalBytes))
                                continue
                            }
                            if (fh.isEncrypted && password.isNullOrEmpty()) {
                                throw ArchivePasswordRequiredException("该 ZIP 压缩包已加密，请输入密码后再测试", wrongPassword = false)
                            }
                            try {
                                if (zipFile.isSplitArchive) {
                                    val tempDir = File.createTempFile("fts-split-test-", "").apply {
                                        delete()
                                        mkdirs()
                                    }
                                    try {
                                        zipFile.extractFile(fh, tempDir.absolutePath, "verify.bin")
                                        totalBytes += File(tempDir, "verify.bin").length().coerceAtLeast(0L)
                                    } finally {
                                        runCatching { tempDir.deleteRecursively() }
                                    }
                                } else {
                                    zipFile.getInputStream(fh).use { entryIn ->
                                        totalBytes += drainStream(entryIn)
                                    }
                                }
                            } catch (e: ZipException) {
                                val mapped = mapZipException(e, password)
                                if (mapped is ArchivePasswordRequiredException) throw mapped
                                failedEntries += "$safeName (${mapped.message ?: "校验失败"})"
                            } catch (e: IOException) {
                                if (fh.isEncrypted && isZipPasswordIoError(e)) {
                                    throw ArchivePasswordRequiredException("ZIP 密码错误或数据校验失败，请检查密码", wrongPassword = true)
                                }
                                failedEntries += "$safeName (${e.message ?: "读取失败"})"
                            }
                            testedEntries++
                            onProgress(ArchiveProgress(safeName, testedEntries, totalCount, totalBytes))
                        }
                    }
                }
            }
            ArchiveFormat.SEVEN_Z -> {
                withRandomAccessArchiveFile(archivePath, ops, includeSplitZipSiblings = false) { hostFile ->
                    try {
                        openSevenZFile(hostFile, password).use { sevenZ ->
                            while (true) {
                                if (cancelled.get()) break
                                val se = sevenZ.nextEntry ?: break
                                val safeName = normalizeEntryPath(se.name.orEmpty()).ifEmpty { "entry" }
                                if (!se.isDirectory) {
                                    sevenZ.getInputStream(se).use { entryIn ->
                                        totalBytes += drainStream(entryIn)
                                    }
                                }
                                testedEntries++
                                onProgress(ArchiveProgress(safeName, testedEntries, -1, totalBytes))
                            }
                        }
                    } catch (e: PasswordRequiredException) {
                        throw ArchivePasswordRequiredException(
                            message = if (password.isNullOrEmpty()) "该 7Z 压缩包已加密，请输入密码" else "7Z 密码错误，请重试",
                            wrongPassword = !password.isNullOrEmpty(),
                        )
                    } catch (e: IOException) {
                        if (isSevenZPasswordError(e, password)) {
                            throw ArchivePasswordRequiredException(
                                message = if (password.isNullOrEmpty()) "该 7Z 压缩包已加密，请输入密码" else "7Z 密码错误，请重试",
                                wrongPassword = !password.isNullOrEmpty(),
                            )
                        }
                        failedEntries += "$fileName (${e.message ?: "7Z 校验失败"})"
                    }
                }
            }
            ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_BZ2, ArchiveFormat.TAR_XZ -> {
                try {
                    ops.openInputStream(archivePath).use { raw ->
                        val buffered = BufferedInputStream(raw, chunkSize)
                        val tarIn: InputStream = when (format) {
                            ArchiveFormat.TAR_GZ -> GZIPInputStream(buffered, chunkSize)
                            ArchiveFormat.TAR_BZ2 -> BZip2CompressorInputStream(buffered, true)
                            ArchiveFormat.TAR_XZ -> XZCompressorInputStream(buffered, true)
                            else -> buffered
                        }
                        tarIn.use { stream ->
                            readTarStream(stream) { entry, payloadStream ->
                                if (cancelled.get()) return@readTarStream
                                if (!entry.isDirectory && payloadStream != null) {
                                    totalBytes += drainStream(payloadStream)
                                }
                                testedEntries++
                                onProgress(ArchiveProgress(entry.normalizedPath, testedEntries, -1, totalBytes))
                            }
                        }
                    }
                } catch (e: IOException) {
                    failedEntries += "$fileName (${e.message ?: "流校验失败"})"
                }
            }
            ArchiveFormat.GZIP_SINGLE, ArchiveFormat.BZIP2_SINGLE, ArchiveFormat.XZ_SINGLE -> {
                try {
                    ops.openInputStream(archivePath).use { raw ->
                        val buffered = BufferedInputStream(raw, chunkSize)
                        val decompressed: InputStream = when (format) {
                            ArchiveFormat.GZIP_SINGLE -> GZIPInputStream(buffered, chunkSize)
                            ArchiveFormat.BZIP2_SINGLE -> BZip2CompressorInputStream(buffered, true)
                            else -> XZCompressorInputStream(buffered, true)
                        }
                        decompressed.use { stream ->
                            totalBytes += drainStream(stream)
                        }
                    }
                    testedEntries = 1
                    onProgress(ArchiveProgress(fileName, 1, 1, totalBytes))
                } catch (e: IOException) {
                    failedEntries += "$fileName (${e.message ?: "压缩流损坏"})"
                }
            }
        }

        if (cancelled.get()) {
            return ArchiveIntegrityReport(
                ok = false,
                testedEntries = testedEntries,
                totalBytesVerified = totalBytes,
                failedEntries = failedEntries,
                summary = "完整性测试已取消（已校验 $testedEntries 项）",
                cancelled = true,
            )
        }
        val ok = failedEntries.isEmpty()
        val summary = if (ok) {
            "完整性测试通过：共校验 $testedEntries 项（${PathFormat.formatBytes(totalBytes)}），未发现损坏"
        } else {
            "发现 ${failedEntries.size} 处校验异常：${failedEntries.take(3).joinToString("；")}"
        }
        return ArchiveIntegrityReport(
            ok = ok,
            testedEntries = testedEntries,
            totalBytesVerified = totalBytes,
            failedEntries = failedEntries,
            summary = summary,
            cancelled = false,
        )
    }

    private fun commitStagedArchiveFile(stageFile: File, normArchive: String, ops: PosixOpsAdapter) {
        if (ops is DefaultPosixOpsAdapter) {
            val rc = ops.rename(toPosixPath(stageFile), normArchive, replaceExisting = true)
            if (rc != 0) throw IOException("无法原子替换归档文件 $normArchive (errno=$rc)")
            return
        }
        val parentDir = PathFormat.parentPath(normArchive)
        val remoteTmp = PathFormat.childPath(parentDir, ".fts-zip-commit-${UUID.randomUUID().toString().take(8)}.tmp")
        val buf = ByteArray(chunkSize)
        try {
            FileInputStream(stageFile).use { input ->
                ops.openOutputStream(remoteTmp).use { out ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                    out.flush()
                }
            }
            val rc = ops.rename(remoteTmp, normArchive, replaceExisting = true)
            if (rc != 0) {
                throw IOException("无法原子提交远程归档文件 $normArchive (errno=$rc)")
            }
        } catch (err: Exception) {
            runCatching { ops.unlinkSingle(remoteTmp) }
            throw err
        }
    }

    /**
     * Packs sourcePaths (files and/or directories) into ZIP (with optional compression level,
     * AES-256 / AES-128 / ZipCrypto encryption, and split volumes), 7Z, TAR, TAR.GZ, TAR.BZ2, or TAR.XZ.
     */
    fun createArchive(
        sourcePaths: List<String>,
        outputArchivePath: String,
        format: ArchiveFormat,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onProgress: (ArchiveProgress) -> Unit = {},
        options: ArchiveCreateOptions = ArchiveCreateOptions(),
    ): ArchiveOperationResult {
        if (!format.supportsCreate) {
            throw IOException("不支持打包为 ${format.label} 格式")
        }
        val normOut = normInputPath(outputArchivePath)
        val parentDir = PathFormat.parentPath(normOut)
        ensureDirectoryExists(parentDir, ops)

        val itemsToPack = ArrayList<Pair<String, String>>() // (sourcePath, archiveRelPath)
        for (src in sourcePaths) {
            val normSrc = normInputPath(src)
            val baseName = PathFormat.fileName(normSrc)
            collectPackItems(normSrc, baseName, ops, itemsToPack, cancelled)
        }

        // Split ZIP requires writing a multi-file volume set cleanly via SplitOutputStream
        if (format == ArchiveFormat.ZIP && options.splitSizeBytes != null) {
            return createSplitZipArchive(
                itemsToPack = itemsToPack,
                normOut = normOut,
                parentDir = parentDir,
                ops = ops,
                cancelled = cancelled,
                onProgress = onProgress,
                options = options,
            )
        }

        if (format == ArchiveFormat.SEVEN_Z) {
            return createSevenZArchive(
                itemsToPack = itemsToPack,
                normOut = normOut,
                ops = ops,
                cancelled = cancelled,
                onProgress = onProgress,
                options = options,
            )
        }

        val tempOut = PathFormat.childPath(parentDir, ".fts-pack-${System.nanoTime()}.tmp")
        var count = 0
        var totalBytes = 0L
        val buffer = ByteArray(chunkSize)

        try {
            when (format) {
                ArchiveFormat.ZIP -> {
                    val encType = options.effectiveZipEncryption
                    val pwdChars = if (encType != ZipEncryptionType.NONE) options.password?.toCharArray() else null
                    ops.openOutputStream(tempOut).use { rawOut ->
                        Zip4jOutputStream(BufferedOutputStream(rawOut, chunkSize), pwdChars).use { zos ->
                            for ((srcPath, relPath) in itemsToPack) {
                                if (cancelled.get()) break
                                val isDir = ops.isDirectoryNoFollow(srcPath)
                                val entryName = if (isDir) "${relPath.trimEnd('/')}/" else relPath.trimEnd('/')
                                val params = buildZip4jParameters(srcPath, entryName, isDir, ops, options)
                                zos.putNextEntry(params)
                                if (!isDir) {
                                    ops.openInputStream(srcPath).use { input ->
                                        while (true) {
                                            if (cancelled.get()) break
                                            val n = input.read(buffer)
                                            if (n <= 0) break
                                            zos.write(buffer, 0, n)
                                            totalBytes += n
                                        }
                                    }
                                }
                                zos.closeEntry()
                                count++
                                onProgress(ArchiveProgress(entryName, count, itemsToPack.size, totalBytes))
                            }
                        }
                    }
                }
                ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_BZ2, ArchiveFormat.TAR_XZ -> {
                    ops.openOutputStream(tempOut).use { rawOut ->
                        val buffered = BufferedOutputStream(rawOut, chunkSize)
                        val targetStream: OutputStream = when (format) {
                            ArchiveFormat.TAR_GZ -> ConfigurableGzipOutputStream(
                                buffered,
                                chunkSize,
                                options.compressionLevel.deflateLevel,
                            )
                            ArchiveFormat.TAR_BZ2 -> BZip2CompressorOutputStream(
                                buffered,
                                options.compressionLevel.bzip2BlockSize.coerceIn(1, 9),
                            )
                            ArchiveFormat.TAR_XZ -> XZCompressorOutputStream(
                                buffered,
                                options.compressionLevel.lzma2SafePreset.coerceIn(1, 6),
                            )
                            else -> buffered
                        }
                        targetStream.use { tarOut ->
                            for ((srcPath, relPath) in itemsToPack) {
                                if (cancelled.get()) break
                                val isDir = ops.isDirectoryNoFollow(srcPath)
                                val entryName = if (isDir) "${relPath.trimEnd('/')}/" else relPath.trimEnd('/')
                                val fileSize = if (isDir) 0L else (ops.fileSizeNoFollow(srcPath) ?: 0L)
                                writeTarEntryHeader(tarOut, entryName, fileSize, isDir)
                                if (!isDir && fileSize > 0L) {
                                    var written = 0L
                                    ops.openInputStream(srcPath).use { input ->
                                        while (written < fileSize) {
                                            if (cancelled.get()) break
                                            val toRead = minOf(buffer.size.toLong(), fileSize - written).toInt()
                                            val n = input.read(buffer, 0, toRead)
                                            if (n <= 0) break
                                            tarOut.write(buffer, 0, n)
                                            written += n
                                            totalBytes += n
                                        }
                                    }
                                    val pad = ((512L - (written % 512L)) % 512L).toInt()
                                    if (pad > 0) tarOut.write(ByteArray(pad))
                                }
                                count++
                                onProgress(ArchiveProgress(entryName, count, itemsToPack.size, totalBytes))
                            }
                            tarOut.write(ByteArray(1024))
                        }
                    }
                }
                else -> throw IOException("不支持打包格式: ${format.label}")
            }

            if (cancelled.get()) {
                ops.unlinkSingle(tempOut)
                return ArchiveOperationResult(normOut, count, totalBytes, cancelled = true)
            }
            val rnErr = ops.rename(tempOut, normOut, replaceExisting = true)
            if (rnErr != 0) {
                ops.unlinkSingle(tempOut)
                throw IOException("无法落盘归档文件 $normOut (errno=$rnErr)")
            }
            return ArchiveOperationResult(
                outputPath = normOut,
                entryCount = count,
                totalBytes = totalBytes,
                cancelled = false,
                createdVolumePaths = listOf(normOut),
            )
        } catch (err: Exception) {
            runCatching { ops.unlinkSingle(tempOut) }
            throw err
        }
    }

    private fun createSplitZipArchive(
        itemsToPack: List<Pair<String, String>>,
        normOut: String,
        parentDir: String,
        ops: PosixOpsAdapter,
        cancelled: AtomicBoolean,
        onProgress: (ArchiveProgress) -> Unit,
        options: ArchiveCreateOptions,
    ): ArchiveOperationResult {
        val splitBytes = requireNotNull(options.splitSizeBytes)
        if (splitBytes < ArchiveCreateOptions.MIN_ZIP_SPLIT_BYTES) {
            throw IOException("ZIP 分卷大小不能小于 64 KiB (${ArchiveCreateOptions.MIN_ZIP_SPLIT_BYTES} 字节)")
        }
        val outName = PathFormat.fileName(normOut)
        val stageDir = if (ops is DefaultPosixOpsAdapter) {
            File(toHostFile(parentDir), ".fts-split-${UUID.randomUUID().toString().take(8)}").apply { mkdirs() }
        } else {
            File.createTempFile("fts-split-", "").apply {
                delete()
                mkdirs()
            }
        }
        val stageZipFile = File(stageDir, outName)
        var count = 0
        var totalBytes = 0L
        val buffer = ByteArray(chunkSize)

        try {
            val encType = options.effectiveZipEncryption
            val pwdChars = if (encType != ZipEncryptionType.NONE) options.password?.toCharArray() else null
            SplitOutputStream(stageZipFile, splitBytes).use { splitOut ->
                Zip4jOutputStream(splitOut, pwdChars).use { zos ->
                    for ((srcPath, relPath) in itemsToPack) {
                        if (cancelled.get()) break
                        val isDir = ops.isDirectoryNoFollow(srcPath)
                        val entryName = if (isDir) "${relPath.trimEnd('/')}/" else relPath.trimEnd('/')
                        val params = buildZip4jParameters(srcPath, entryName, isDir, ops, options)
                        zos.putNextEntry(params)
                        if (!isDir) {
                            ops.openInputStream(srcPath).use { input ->
                                while (true) {
                                    if (cancelled.get()) break
                                    val n = input.read(buffer)
                                    if (n <= 0) break
                                    zos.write(buffer, 0, n)
                                    totalBytes += n
                                }
                            }
                        }
                        zos.closeEntry()
                        count++
                        onProgress(ArchiveProgress(entryName, count, itemsToPack.size, totalBytes))
                    }
                }
            }

            if (cancelled.get()) {
                return ArchiveOperationResult(normOut, count, totalBytes, cancelled = true)
            }

            val producedFiles = stageDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
            if (producedFiles.isEmpty()) {
                throw IOException("未能生成分卷压缩文件")
            }

            val finalPaths = ArrayList<String>(producedFiles.size)
            for (vol in producedFiles) {
                val dstPath = PathFormat.childPath(parentDir, vol.name)
                if (ops is DefaultPosixOpsAdapter) {
                    val rc = ops.rename(toPosixPath(vol), dstPath, replaceExisting = true)
                    if (rc != 0) throw IOException("无法提交分卷文件 ${vol.name} (errno=$rc)")
                } else {
                    FileInputStream(vol).use { input ->
                        ops.openOutputStream(dstPath).use { out ->
                            while (true) {
                                val n = input.read(buffer)
                                if (n <= 0) break
                                out.write(buffer, 0, n)
                            }
                            out.flush()
                        }
                    }
                }
                finalPaths += dstPath
            }

            return ArchiveOperationResult(
                outputPath = normOut,
                entryCount = count,
                totalBytes = totalBytes,
                cancelled = false,
                createdVolumePaths = finalPaths,
            )
        } finally {
            runCatching { stageDir.deleteRecursively() }
        }
    }

    private fun createSevenZArchive(
        itemsToPack: List<Pair<String, String>>,
        normOut: String,
        ops: PosixOpsAdapter,
        cancelled: AtomicBoolean,
        onProgress: (ArchiveProgress) -> Unit,
        options: ArchiveCreateOptions,
    ): ArchiveOperationResult {
        val parentDir = PathFormat.parentPath(normOut)
        val stageFile = if (ops is DefaultPosixOpsAdapter) {
            File(toHostFile(parentDir), ".fts-7z-${UUID.randomUUID().toString().take(8)}.tmp")
        } else {
            File.createTempFile("fts-7z-", ".tmp")
        }
        var count = 0
        var totalBytes = 0L
        val buffer = ByteArray(chunkSize)

        try {
            SevenZOutputFile(stageFile).use { sevenOut ->
                if (options.compressionLevel == ArchiveCompressionLevel.STORE) {
                    sevenOut.setContentCompression(SevenZMethod.COPY)
                } else {
                    val preset = options.compressionLevel.lzma2SafePreset.coerceIn(1, 6)
                    sevenOut.setContentMethods(
                        listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2, LZMA2Options(preset))),
                    )
                }
                for ((srcPath, relPath) in itemsToPack) {
                    if (cancelled.get()) break
                    val isDir = ops.isDirectoryNoFollow(srcPath)
                    val entryName = if (isDir) "${relPath.trimEnd('/')}/" else relPath.trimEnd('/')
                    val entry = SevenZArchiveEntry().apply {
                        name = entryName
                        isDirectory = isDir
                        val mtime = ops.lastModifiedMsNoFollow(srcPath)
                        if (mtime != null && mtime > 0L) {
                            setLastModifiedTime(java.nio.file.attribute.FileTime.fromMillis(mtime))
                        }
                    }
                    sevenOut.putArchiveEntry(entry)
                    if (!isDir) {
                        ops.openInputStream(srcPath).use { input ->
                            while (true) {
                                if (cancelled.get()) break
                                val n = input.read(buffer)
                                if (n <= 0) break
                                sevenOut.write(buffer, 0, n)
                                totalBytes += n
                            }
                        }
                    }
                    sevenOut.closeArchiveEntry()
                    count++
                    onProgress(ArchiveProgress(entryName, count, itemsToPack.size, totalBytes))
                }
                if (!cancelled.get()) {
                    sevenOut.finish()
                }
            }

            if (cancelled.get()) {
                return ArchiveOperationResult(normOut, count, totalBytes, cancelled = true)
            }

            if (ops is DefaultPosixOpsAdapter) {
                val rc = ops.rename(toPosixPath(stageFile), normOut, replaceExisting = true)
                if (rc != 0) throw IOException("无法落盘 7Z 归档 $normOut (errno=$rc)")
            } else {
                FileInputStream(stageFile).use { input ->
                    ops.openOutputStream(normOut).use { out ->
                        while (true) {
                            val n = input.read(buffer)
                            if (n <= 0) break
                            out.write(buffer, 0, n)
                        }
                        out.flush()
                    }
                }
            }

            return ArchiveOperationResult(
                outputPath = normOut,
                entryCount = count,
                totalBytes = totalBytes,
                cancelled = false,
                createdVolumePaths = listOf(normOut),
            )
        } finally {
            runCatching { if (stageFile.exists()) stageFile.delete() }
        }
    }

    private fun buildZip4jParameters(
        srcPath: String,
        entryName: String,
        isDir: Boolean,
        ops: PosixOpsAdapter,
        options: ArchiveCreateOptions,
    ): ZipParameters {
        val params = ZipParameters()
        params.fileNameInZip = entryName
        val mtime = ops.lastModifiedMsNoFollow(srcPath)
        if (mtime != null && mtime > 0L) {
            params.lastModifiedFileTime = mtime
        }
        if (isDir) {
            params.compressionMethod = CompressionMethod.STORE
            params.entrySize = 0L
            params.entryCRC = 0L
        } else if (options.compressionLevel == ArchiveCompressionLevel.STORE) {
            params.compressionMethod = CompressionMethod.STORE
            val (size, crc) = computeSizeAndCrc32(srcPath, ops)
            params.entrySize = size
            params.entryCRC = crc
        } else {
            params.compressionMethod = CompressionMethod.DEFLATE
            params.compressionLevel = when (options.compressionLevel) {
                ArchiveCompressionLevel.STORE -> CompressionLevel.NORMAL
                ArchiveCompressionLevel.FASTEST -> CompressionLevel.FASTEST
                ArchiveCompressionLevel.FAST -> CompressionLevel.FAST
                ArchiveCompressionLevel.NORMAL -> CompressionLevel.NORMAL
                ArchiveCompressionLevel.MAXIMUM -> CompressionLevel.MAXIMUM
                ArchiveCompressionLevel.ULTRA -> CompressionLevel.ULTRA
            }
        }
        val enc = options.effectiveZipEncryption
        if (!isDir && enc != ZipEncryptionType.NONE) {
            params.isEncryptFiles = true
            when (enc) {
                ZipEncryptionType.AES_256 -> {
                    params.encryptionMethod = EncryptionMethod.AES
                    params.aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                }
                ZipEncryptionType.AES_128 -> {
                    params.encryptionMethod = EncryptionMethod.AES
                    params.aesKeyStrength = AesKeyStrength.KEY_STRENGTH_128
                }
                ZipEncryptionType.ZIP_STANDARD -> {
                    params.encryptionMethod = EncryptionMethod.ZIP_STANDARD
                }
                ZipEncryptionType.NONE -> Unit
            }
        }
        return params
    }

    private fun computeSizeAndCrc32(srcPath: String, ops: PosixOpsAdapter): Pair<Long, Long> {
        val crc = CRC32()
        val buf = ByteArray(chunkSize)
        var size = 0L
        ops.openInputStream(srcPath).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                crc.update(buf, 0, n)
                size += n
            }
        }
        return size to crc.value
    }

    private fun <T> withRandomAccessArchiveFile(
        archivePath: String,
        ops: PosixOpsAdapter,
        includeSplitZipSiblings: Boolean,
        block: (File) -> T,
    ): T {
        if (ops is DefaultPosixOpsAdapter) {
            return block(toHostFile(normInputPath(archivePath)))
        }
        // Non-ordinary backends (Root/Shizuku/SMB/SFTP/FTP): stage into a temporary directory
        val stageDir = File.createTempFile("fts-arc-stage-", "").apply {
            delete()
            mkdirs()
        }
        try {
            val normArchive = normInputPath(archivePath)
            val mainName = PathFormat.fileName(normArchive)
            val mainTarget = File(stageDir, mainName)
            copyOpsFileToHostFile(ops, archivePath, mainTarget)

            if (includeSplitZipSiblings && mainName.lowercase(Locale.ROOT).endsWith(".zip")) {
                val parent = PathFormat.parentPath(normArchive)
                val stem = mainName.substring(0, mainName.length - 4)
                val siblings = runCatching { ops.listChildren(parent) }.getOrDefault(emptyList())
                val splitRegex = Regex("^" + Regex.escape(stem) + "\\.z\\d{2,}$", RegexOption.IGNORE_CASE)
                for (sib in siblings) {
                    val sibName = PathFormat.fileName(normInputPath(sib))
                    if (splitRegex.matches(sibName)) {
                        copyOpsFileToHostFile(ops, sib, File(stageDir, sibName))
                    }
                }
            }
            return block(mainTarget)
        } finally {
            runCatching { stageDir.deleteRecursively() }
        }
    }

    private fun copyOpsFileToHostFile(ops: PosixOpsAdapter, srcPath: String, dstFile: File) {
        val buf = ByteArray(chunkSize)
        ops.openInputStream(srcPath).use { input ->
            FileOutputStream(dstFile).use { out ->
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
                out.flush()
            }
        }
    }

    private fun openSevenZFile(hostFile: File, password: String?): SevenZFile {
        val builder = SevenZFile.builder().setFile(hostFile)
        if (!password.isNullOrEmpty()) {
            builder.setPassword(password.toCharArray())
        }
        return builder.get()
    }

    private fun isSevenZEntryEncrypted(entry: SevenZArchiveEntry): Boolean {
        val methods = entry.contentMethods ?: return false
        return methods.any { it.method == SevenZMethod.AES256SHA256 }
    }

    private fun isSevenZPasswordError(err: Throwable, password: String?): Boolean {
        var cur: Throwable? = err
        while (cur != null) {
            if (cur is PasswordRequiredException) return true
            val msg = cur.message.orEmpty().lowercase(Locale.ROOT)
            if (
                "password" in msg ||
                "badpadding" in msg ||
                "aes" in msg ||
                (!password.isNullOrEmpty() && ("crc" in msg || "corrupt" in msg || "lzma" in msg))
            ) {
                return true
            }
            cur = cur.cause
        }
        return false
    }

    private fun extractSplitZipEntry(
        zipFile: ZipFile,
        header: net.lingala.zip4j.model.FileHeader,
        outPath: String,
        ops: PosixOpsAdapter,
        buffer: ByteArray,
        cancelled: AtomicBoolean,
    ): Long {
        if (ops is DefaultPosixOpsAdapter) {
            val hostOut = toHostFile(outPath)
            hostOut.parentFile?.mkdirs()
            zipFile.extractFile(header, hostOut.parentFile!!.absolutePath, hostOut.name)
            return hostOut.length().coerceAtLeast(0L)
        }
        val stageDir = File.createTempFile("fts-split-ext-", "").apply {
            delete()
            mkdirs()
        }
        try {
            val stagedName = "entry.bin"
            zipFile.extractFile(header, stageDir.absolutePath, stagedName)
            val stagedFile = File(stageDir, stagedName)
            return FileInputStream(stagedFile).use { input ->
                copyBoundedStream(input, outPath, ops, buffer, cancelled)
            }
        } finally {
            runCatching { stageDir.deleteRecursively() }
        }
    }

    private fun isZipPasswordIoError(err: Throwable): Boolean {
        var cur: Throwable? = err
        while (cur != null) {
            val msg = cur.message.orEmpty().lowercase(Locale.ROOT)
            if ("password" in msg || "mac" in msg || "crc" in msg || "decrypt" in msg || "invalid" in msg) {
                return true
            }
            cur = cur.cause
        }
        return false
    }

    private fun mapZipException(err: ZipException, password: String?): IOException {
        return when (err.type) {
            ZipException.Type.WRONG_PASSWORD -> ArchivePasswordRequiredException(
                message = if (password.isNullOrEmpty()) "该 ZIP 压缩包已加密，请输入密码" else "ZIP 密码错误，请重试",
                wrongPassword = !password.isNullOrEmpty(),
            )
            else -> {
                val msg = err.message.orEmpty().lowercase(Locale.ROOT)
                if ("password" in msg) {
                    ArchivePasswordRequiredException(
                        message = if (password.isNullOrEmpty()) "该 ZIP 压缩包已加密，请输入密码" else "ZIP 密码错误，请重试",
                        wrongPassword = !password.isNullOrEmpty(),
                    )
                } else {
                    IOException(err.message ?: "ZIP 解析失败", err)
                }
            }
        }
    }

    private fun stripSingleSuffix(fileName: String, suffix: String): String {
        return if (fileName.lowercase(Locale.ROOT).endsWith(suffix) && fileName.length > suffix.length) {
            fileName.substring(0, fileName.length - suffix.length)
        } else {
            "decompressed.bin"
        }
    }

    private fun toHostFile(posixPath: String): File {
        val raw = if (isWindowsHost && posixPath.length >= 3 && posixPath[0] == '/' && posixPath[2] == ':') {
            posixPath.substring(1)
        } else {
            posixPath
        }
        return File(raw)
    }

    private fun toPosixPath(file: File): String {
        val raw = file.absolutePath.replace('\\', '/')
        return if (raw.startsWith("/")) raw else "/$raw"
    }

    private class ConfigurableGzipOutputStream(
        out: OutputStream,
        bufferSize: Int,
        deflateLevel: Int,
    ) : GZIPOutputStream(out, bufferSize) {
        init {
            def.setLevel(deflateLevel.coerceIn(0, 9))
        }
    }

    private fun collectPackItems(
        sourcePath: String,
        relPath: String,
        ops: PosixOpsAdapter,
        out: MutableList<Pair<String, String>>,
        cancelled: AtomicBoolean,
    ) {
        if (cancelled.get()) return
        if (ops.isSymlink(sourcePath)) return // Avoid following external symlinks into archives
        if (ops.isDirectoryNoFollow(sourcePath)) {
            val children = ops.listChildren(sourcePath)
            if (children.isEmpty()) {
                out += sourcePath to relPath
            } else {
                out += sourcePath to relPath
                for (child in children) {
                    if (cancelled.get()) return
                    val normChild = normInputPath(child)
                    val childRel = "$relPath/${PathFormat.fileName(normChild)}"
                    collectPackItems(normChild, childRel, ops, out, cancelled)
                }
            }
        } else {
            out += sourcePath to relPath
        }
    }

    private fun normInputPath(raw: String): String =
        PathFormat.normalizePosixPath(raw.replace('\\', '/'))

    private fun ensureDirectoryExists(dirPath: String, ops: PosixOpsAdapter) {
        val norm = normInputPath(dirPath)
        if (norm == "/" || ops.isDirectoryNoFollow(norm)) return
        val parent = PathFormat.parentPath(norm)
        if (parent != norm) ensureDirectoryExists(parent, ops)
        ops.createDirectory(norm)
    }

    private fun copyBoundedStream(
        input: InputStream,
        outPath: String,
        ops: PosixOpsAdapter,
        buffer: ByteArray,
        cancelled: AtomicBoolean,
    ): Long {
        var total = 0L
        ops.openOutputStream(outPath).use { out ->
            while (true) {
                if (cancelled.get()) break
                val n = input.read(buffer)
                if (n <= 0) break
                out.write(buffer, 0, n)
                total += n
            }
            out.flush()
        }
        return total
    }

    // ---- Pure Kotlin POSIX ustar / PAX TAR Reader & Writer ----

    private fun readTarStream(
        input: InputStream,
        onEntry: (ArchiveEntryInfo, InputStream?) -> Unit,
    ) {
        val header = ByteArray(512)
        var pendingGnuLongName: String? = null
        var pendingPaxPath: String? = null
        var pendingPaxSize: Long? = null

        while (true) {
            val read = readFully(input, header, 0, 512)
            if (read < 512 || header.all { it == 0.toByte() }) break

            val rawName = readTarString(header, 0, 100)
            val prefix = readTarString(header, 345, 155)
            val size = pendingPaxSize ?: parseTarOctal(header, 124, 12)
            val mtimeSec = parseTarOctal(header, 136, 12)
            val typeFlag = header[156].toInt().toChar()
            val linkName = readTarString(header, 157, 100)

            val combinedName = pendingPaxPath
                ?: pendingGnuLongName
                ?: if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName

            pendingGnuLongName = null
            pendingPaxPath = null
            pendingPaxSize = null

            val payload = LimitedInputStream(input, size)
            when (typeFlag) {
                'L' -> {
                    val bytes = payload.readAllBytesCompat()
                    pendingGnuLongName = String(bytes, StandardCharsets.UTF_8).trimEnd('\u0000')
                }
                'x', 'g' -> {
                    val paxText = String(payload.readAllBytesCompat(), StandardCharsets.UTF_8)
                    val paxMap = parsePaxRecords(paxText)
                    if (typeFlag == 'x') {
                        pendingPaxPath = paxMap["path"]
                        pendingPaxSize = paxMap["size"]?.toLongOrNull()
                    }
                }
                else -> {
                    val norm = normalizeEntryPath(combinedName)
                    val isDir = typeFlag == '5' || combinedName.endsWith("/")
                    val isSymlink = typeFlag == '2'
                    if (norm.isNotEmpty()) {
                        val info = ArchiveEntryInfo(
                            normalizedPath = norm,
                            isDirectory = isDir,
                            uncompressedSize = if (isDir) 0L else size,
                            compressedSize = -1L,
                            modifiedEpochMs = mtimeSec * 1000L,
                            isSymlink = isSymlink,
                            symlinkTarget = linkName.ifBlank { null },
                        )
                        onEntry(info, if (isDir || isSymlink) null else payload)
                    }
                }
            }
            payload.drainRemaining()
            val pad = ((512L - (size % 512L)) % 512L)
            if (pad > 0L) skipFully(input, pad)
        }
    }

    private fun writeTarEntryHeader(
        out: OutputStream,
        entryName: String,
        sizeBytes: Long,
        isDirectory: Boolean,
    ) {
        val nameUtf8 = entryName.toByteArray(StandardCharsets.UTF_8)
        val needsPax = nameUtf8.size > 99 || nameUtf8.any { (it.toInt() and 0x80) != 0 } || sizeBytes > 0x1FFFFFFFFL
        if (needsPax) {
            val paxContent = buildPaxRecord("path", entryName) +
                if (sizeBytes > 0x1FFFFFFFFL) buildPaxRecord("size", sizeBytes.toString()) else ""
            val paxBytes = paxContent.toByteArray(StandardCharsets.UTF_8)
            val paxHeader = buildUstarHeader(
                name = "PaxHeaders/${PathFormat.fileName(entryName).take(40)}",
                size = paxBytes.size.toLong(),
                typeFlag = 'x',
                mode = 0b110_100_100,
            )
            out.write(paxHeader)
            out.write(paxBytes)
            val paxPad = ((512 - (paxBytes.size % 512)) % 512)
            if (paxPad > 0) out.write(ByteArray(paxPad))
        }

        val fallbackAscii = entryName.map { ch -> if (ch.code in 32..126) ch else '_' }.joinToString("").take(99)
        val header = buildUstarHeader(
            name = if (needsPax) fallbackAscii else entryName,
            size = if (sizeBytes > 0x1FFFFFFFFL) 0L else sizeBytes,
            typeFlag = if (isDirectory) '5' else '0',
            mode = if (isDirectory) 0b111_101_101 else 0b110_100_100,
        )
        out.write(header)
    }

    private fun buildUstarHeader(name: String, size: Long, typeFlag: Char, mode: Int): ByteArray {
        val h = ByteArray(512)
        val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
        System.arraycopy(nameBytes, 0, h, 0, minOf(nameBytes.size, 100))
        writeTarOctal(h, 100, 8, mode.toLong())
        writeTarOctal(h, 108, 8, 0L) // uid
        writeTarOctal(h, 116, 8, 0L) // gid
        writeTarOctal(h, 124, 12, size)
        writeTarOctal(h, 136, 12, System.currentTimeMillis() / 1000L)
        for (i in 148 until 156) h[i] = ' '.code.toByte()
        h[156] = typeFlag.code.toByte()
        "ustar\u000000".toByteArray(StandardCharsets.US_ASCII).copyInto(h, 257)
        var sum = 0L
        for (b in h) sum += (b.toInt() and 0xFF)
        val sumStr = sum.toString(8).padStart(6, '0')
        sumStr.toByteArray(StandardCharsets.US_ASCII).copyInto(h, 148)
        h[154] = 0
        h[155] = ' '.code.toByte()
        return h
    }

    private fun buildPaxRecord(key: String, value: String): String {
        val body = " $key=$value\n"
        var totalLen = body.toByteArray(StandardCharsets.UTF_8).size + 1
        while (true) {
            val lenStr = totalLen.toString()
            val actual = lenStr.length + body.toByteArray(StandardCharsets.UTF_8).size
            if (actual == totalLen) return "$lenStr$body"
            totalLen = actual
        }
    }

    private fun parsePaxRecords(text: String): Map<String, String> {
        val map = HashMap<String, String>()
        var idx = 0
        while (idx < text.length) {
            val space = text.indexOf(' ', idx)
            if (space <= idx) break
            val eq = text.indexOf('=', space + 1)
            val nl = text.indexOf('\n', space + 1)
            if (eq <= space || nl <= eq) break
            val key = text.substring(space + 1, eq)
            val value = text.substring(eq + 1, nl)
            map[key] = value
            idx = nl + 1
        }
        return map
    }

    private fun readTarString(buf: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val max = offset + length
        while (end < max && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, StandardCharsets.UTF_8)
    }

    private fun parseTarOctal(buf: ByteArray, offset: Int, length: Int): Long {
        val raw = readTarString(buf, offset, length).trim()
        if (raw.isEmpty()) return 0L
        return raw.toLongOrNull(8) ?: 0L
    }

    private fun writeTarOctal(buf: ByteArray, offset: Int, length: Int, value: Long) {
        val str = value.toString(8).padStart(length - 1, '0')
        val bytes = str.toByteArray(StandardCharsets.US_ASCII)
        System.arraycopy(bytes, maxOf(0, bytes.size - (length - 1)), buf, offset, minOf(bytes.size, length - 1))
        buf[offset + length - 1] = 0
    }

    private fun readFully(input: InputStream, buf: ByteArray, off: Int, len: Int): Int {
        var total = 0
        while (total < len) {
            val n = input.read(buf, off + total, len - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun skipFully(input: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val discard = ByteArray(1024)
        while (remaining > 0L) {
            val n = input.read(discard, 0, minOf(discard.size.toLong(), remaining).toInt())
            if (n <= 0) break
            remaining -= n
        }
    }

    private class LimitedInputStream(
        private val delegate: InputStream,
        private var remaining: Long,
    ) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val b = delegate.read()
            if (b >= 0) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val n = delegate.read(b, off, toRead)
            if (n > 0) remaining -= n
            return n
        }

        fun drainRemaining() {
            val discard = ByteArray(4096)
            while (remaining > 0L) {
                val n = read(discard, 0, minOf(discard.size.toLong(), remaining).toInt())
                if (n <= 0) break
            }
        }

        fun readAllBytesCompat(): ByteArray {
            val baos = ByteArrayOutputStream(remaining.coerceIn(0L, 65536L).toInt())
            val buf = ByteArray(4096)
            while (true) {
                val n = read(buf)
                if (n <= 0) break
                baos.write(buf, 0, n)
            }
            return baos.toByteArray()
        }
    }

    companion object {
        fun normalizeEntryPath(raw: String): String =
            raw.replace('\\', '/')
                .trimStart('/')
                .replace(Regex("/+"), "/")
                .trimEnd('/')

        /**
         * Validates that an archive entry path cannot escape extraction destination (Zip-Slip / Tar-Slip guard).
         * Throws SecurityException on explicit traversal attacks (".."), returns null for empty root entries.
         */
        fun validateSafeRelativePath(raw: String): String? {
            val cleaned = raw.replace('\\', '/').trim()
            if (cleaned.isEmpty() || cleaned == "." || cleaned == "./") return null
            if (cleaned.startsWith("/") || (cleaned.length >= 2 && cleaned[1] == ':')) {
                throw SecurityException("检测到非法绝对路径归档条目: $raw")
            }
            val segments = cleaned.split('/').filter { it.isNotEmpty() && it != "." }
            if (segments.isEmpty()) return null
            if (segments.any { it == ".." || '\u0000' in it }) {
                throw SecurityException("检测到路径穿越风险归档条目 (Zip-Slip): $raw")
            }
            val joined = segments.joinToString("/")
            val anchor = File("/fts-safe-anchor")
            val resolved = File(anchor, joined).toPath().normalize()
            if (!resolved.startsWith(anchor.toPath().normalize())) {
                throw SecurityException("归档条目越界: $raw")
            }
            return joined
        }
    }
}
