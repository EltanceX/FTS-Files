package io.github.eltancex.ftsfilemanager.archive

import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Pure Kotlin ZIP / APK / TAR / TAR.GZ / GZ archive reader, extractor, and creator.
 * Features:
 * - Strict Zip-Slip / Tar-Slip canonical path validation
 * - POSIX ustar + PAX extended UTF-8 header support
 * - Cooperative cancellation & streaming progress updates
 * - Works on both Ordinary and Root/Shizuku files via PosixOpsAdapter streams
 */
class ArchiveEngine(
    private val chunkSize: Int = 128 * 1024,
) {
    fun listEntries(
        archivePath: String,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
    ): ArchiveListing {
        val normArchive = normInputPath(archivePath)
        val fileName = PathFormat.fileName(normArchive)
        val format = ArchiveFormat.detect(fileName)
            ?: throw IOException("不支持的压缩格式: $fileName")

        val entries = ArrayList<ArchiveEntryInfo>()
        var totalUncompressed = 0L
        var totalCompressed = 0L

        when (format) {
            ArchiveFormat.ZIP -> {
                ops.openInputStream(archivePath).use { raw ->
                    ZipInputStream(BufferedInputStream(raw, chunkSize)).use { zis ->
                        while (true) {
                            val ze = zis.nextEntry ?: break
                            val norm = normalizeEntryPath(ze.name)
                            if (norm.isNotEmpty()) {
                                val size = ze.size.takeIf { it >= 0L } ?: 0L
                                val comp = ze.compressedSize.takeIf { it >= 0L } ?: -1L
                                entries += ArchiveEntryInfo(
                                    normalizedPath = norm,
                                    isDirectory = ze.isDirectory || ze.name.endsWith("/"),
                                    uncompressedSize = size,
                                    compressedSize = comp,
                                    modifiedEpochMs = ze.time.coerceAtLeast(0L),
                                )
                                totalUncompressed += size
                                if (comp > 0L) totalCompressed += comp
                            }
                            zis.closeEntry()
                        }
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
            ArchiveFormat.GZIP_SINGLE -> {
                val innerName = fileName.removeSuffix(".gz").removeSuffix(".GZ").ifBlank { "decompressed.bin" }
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
                )
            }
        }

        val dirNodes = dirs.entries.map { (name, children) ->
            val vPath = if (prefix.isEmpty()) name else "$prefix$name"
            ArchiveVirtualNode(
                name = name,
                virtualPath = vPath,
                isDirectory = true,
                sizeBytes = children.sumOf { it.uncompressedSize.coerceAtLeast(0L) },
                compressedBytes = children.sumOf { it.compressedSize.coerceAtLeast(0L) },
                modifiedEpochMs = children.maxOfOrNull { it.modifiedEpochMs } ?: 0L,
                childCount = children.count { !it.isDirectory },
            )
        }.sortedBy { it.name.lowercase() }

        return dirNodes + files.sortedBy { it.name.lowercase() }
    }

    /**
     * Safely extracts all entries or only entries matching selectedPrefixes to targetDirPath.
     * Guards against Zip-Slip / Tar-Slip traversal attacks.
     */
    fun extractArchive(
        archivePath: String,
        targetDirPath: String,
        selectedPrefixes: Set<String>? = null,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onProgress: (ArchiveProgress) -> Unit = {},
    ): ArchiveOperationResult {
        val normArchive = normInputPath(archivePath)
        val fileName = PathFormat.fileName(normArchive)
        val format = ArchiveFormat.detect(fileName)
            ?: throw IOException("不支持的压缩格式: $fileName")

        val normTargetRoot = normInputPath(targetDirPath)
        ensureDirectoryExists(normTargetRoot, ops)
        val normalizedFilters = selectedPrefixes?.map { it.trim('/') }?.filter { it.isNotEmpty() }?.toSet()

        fun shouldExtract(entryNormPath: String): Boolean {
            val clean = entryNormPath.trim('/')
            if (clean.isEmpty()) return false
            if (normalizedFilters.isNullOrEmpty()) return true
            return normalizedFilters.any { sel -> clean == sel || clean.startsWith("$sel/") }
        }

        var count = 0
        var totalBytes = 0L
        val buffer = ByteArray(chunkSize)

        when (format) {
            ArchiveFormat.ZIP -> {
                ops.openInputStream(archivePath).use { raw ->
                    ZipInputStream(BufferedInputStream(raw, chunkSize)).use { zis ->
                        while (true) {
                            if (cancelled.get()) {
                                return ArchiveOperationResult(normTargetRoot, count, totalBytes, cancelled = true)
                            }
                            val ze = zis.nextEntry ?: break
                            val safeRel = validateSafeRelativePath(ze.name)
                            if (safeRel != null && shouldExtract(safeRel)) {
                                val outPath = PathFormat.childPath(normTargetRoot, safeRel)
                                if (ze.isDirectory || ze.name.endsWith("/")) {
                                    ensureDirectoryExists(outPath, ops)
                                } else {
                                    ensureDirectoryExists(PathFormat.parentPath(outPath), ops)
                                    totalBytes += copyBoundedStream(zis, outPath, ops, buffer, cancelled)
                                }
                                count++
                                onProgress(ArchiveProgress(safeRel, count, -1, totalBytes))
                            }
                            zis.closeEntry()
                        }
                    }
                }
            }
            ArchiveFormat.TAR, ArchiveFormat.TAR_GZ -> {
                ops.openInputStream(archivePath).use { raw ->
                    val tarIn: InputStream = if (format == ArchiveFormat.TAR_GZ) {
                        GZIPInputStream(BufferedInputStream(raw, chunkSize), chunkSize)
                    } else {
                        BufferedInputStream(raw, chunkSize)
                    }
                    tarIn.use { stream ->
                        readTarStream(stream) { entry, payloadStream ->
                            if (cancelled.get()) return@readTarStream
                            val safeRel = validateSafeRelativePath(entry.normalizedPath)
                            if (safeRel != null && shouldExtract(safeRel)) {
                                val outPath = PathFormat.childPath(normTargetRoot, safeRel)
                                when {
                                    entry.isDirectory -> ensureDirectoryExists(outPath, ops)
                                    entry.isSymlink -> {
                                        // Do not blindly materialize dangerous symlinks escaping extraction root
                                        val linkTarget = entry.symlinkTarget
                                        if (!linkTarget.isNullOrBlank() && !linkTarget.startsWith("/") && ".." !in linkTarget.split('/')) {
                                            ensureDirectoryExists(PathFormat.parentPath(outPath), ops)
                                            if (ops.existsNoFollow(outPath)) ops.unlinkSingle(outPath)
                                            ops.createSymlink(linkTarget, outPath)
                                        }
                                    }
                                    payloadStream != null -> {
                                        ensureDirectoryExists(PathFormat.parentPath(outPath), ops)
                                        totalBytes += copyBoundedStream(payloadStream, outPath, ops, buffer, cancelled)
                                    }
                                }
                                count++
                                onProgress(ArchiveProgress(safeRel, count, -1, totalBytes))
                            }
                        }
                    }
                }
            }
            ArchiveFormat.GZIP_SINGLE -> {
                val innerName = validateSafeRelativePath(
                    fileName.removeSuffix(".gz").removeSuffix(".GZ").ifBlank { "decompressed.bin" },
                ) ?: "decompressed.bin"
                val outPath = PathFormat.childPath(normTargetRoot, innerName)
                ops.openInputStream(archivePath).use { raw ->
                    GZIPInputStream(BufferedInputStream(raw, chunkSize), chunkSize).use { gzis ->
                        totalBytes += copyBoundedStream(gzis, outPath, ops, buffer, cancelled)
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
     * Packs sourcePaths (files and/or directories) into a .zip or .tar.gz archive at outputArchivePath.
     */
    fun createArchive(
        sourcePaths: List<String>,
        outputArchivePath: String,
        format: ArchiveFormat,
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onProgress: (ArchiveProgress) -> Unit = {},
    ): ArchiveOperationResult {
        if (format != ArchiveFormat.ZIP && format != ArchiveFormat.TAR_GZ && format != ArchiveFormat.TAR) {
            throw IOException("仅支持打包为 ZIP / TAR / TAR.GZ 格式")
        }
        val normOut = normInputPath(outputArchivePath)
        val parentDir = PathFormat.parentPath(normOut)
        ensureDirectoryExists(parentDir, ops)
        val tempOut = PathFormat.childPath(parentDir, ".fts-pack-${System.nanoTime()}.tmp")

        val itemsToPack = ArrayList<Pair<String, String>>() // (sourcePath, archiveRelPath)
        for (src in sourcePaths) {
            val normSrc = normInputPath(src)
            val baseName = PathFormat.fileName(normSrc)
            collectPackItems(normSrc, baseName, ops, itemsToPack, cancelled)
        }

        var count = 0
        var totalBytes = 0L
        val buffer = ByteArray(chunkSize)

        try {
            when (format) {
                ArchiveFormat.ZIP -> {
                    ops.openOutputStream(tempOut).use { rawOut ->
                        ZipOutputStream(BufferedOutputStream(rawOut, chunkSize)).use { zos ->
                            for ((srcPath, relPath) in itemsToPack) {
                                if (cancelled.get()) break
                                val isDir = ops.isDirectoryNoFollow(srcPath)
                                val entryName = if (isDir) "${relPath.trimEnd('/')}/" else relPath.trimEnd('/')
                                zos.putNextEntry(ZipEntry(entryName))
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
                ArchiveFormat.TAR, ArchiveFormat.TAR_GZ -> {
                    ops.openOutputStream(tempOut).use { rawOut ->
                        val targetStream: OutputStream = if (format == ArchiveFormat.TAR_GZ) {
                            GZIPOutputStream(BufferedOutputStream(rawOut, chunkSize), chunkSize)
                        } else {
                            BufferedOutputStream(rawOut, chunkSize)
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
                                    // Pad to 512-byte TAR block boundary
                                    val pad = ((512L - (written % 512L)) % 512L).toInt()
                                    if (pad > 0) tarOut.write(ByteArray(pad))
                                }
                                count++
                                onProgress(ArchiveProgress(entryName, count, itemsToPack.size, totalBytes))
                            }
                            // End-of-archive: two 512-byte zero blocks
                            tarOut.write(ByteArray(1024))
                        }
                    }
                }
                ArchiveFormat.GZIP_SINGLE -> Unit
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
            return ArchiveOperationResult(normOut, count, totalBytes, cancelled = false)
        } catch (err: Exception) {
            runCatching { ops.unlinkSingle(tempOut) }
            throw err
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
            // Drain any unread bytes of this entry + 512-byte block alignment padding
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
        // Checksum field filled with spaces before computing sum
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
            // Double-check with canonical File resolution
            val anchor = File("/fts-safe-anchor")
            val resolved = File(anchor, joined).toPath().normalize()
            if (!resolved.startsWith(anchor.toPath().normalize())) {
                throw SecurityException("归档条目越界: $raw")
            }
            return joined
        }
    }
}
