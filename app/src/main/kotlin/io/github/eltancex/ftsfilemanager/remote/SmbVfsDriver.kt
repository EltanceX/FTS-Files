package io.github.eltancex.ftsfilemanager.remote

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msdtyp.FileTime
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileBasicInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2Dialect
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.protocol.commons.EnumWithValue
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File as SmbFile
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.VfsListResult
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.EnumSet
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * SMB 2.0.2 / 2.1 / 3.0 / 3.1.1 remote driver powered by `com.hierynomus:smbj`.
 *
 * Supports:
 * - Windows 10/11 Everyone/Guest/Anonymous shares as well as NTLM username/password/domain.
 * - Optional share name: when `profile.shareName` is empty (or when browsing `smb://<id>`),
 *   enumerates all visible disk shares via `IPC$` `srvsvc` `NetrShareEnum` and dynamically caches
 *   multiple [DiskShare] connections over the same authenticated [Session].
 * - Zero-copy random-access reads (`openRandomAccess`) for streaming large videos/PDFs directly.
 */
class SmbVfsDriver(
    override val profile: RemoteProfile,
) : RemoteVfsDriver {
    private val connLock = ReentrantLock()
    private var client: SMBClient? = null
    private var connection: Connection? = null
    private var session: Session? = null
    private val openShares = LinkedHashMap<String, DiskShare>(8, 0.75f, true)

    fun connect() {
        connLock.withLock {
            ensureSessionLocked()
            val configuredShare = profile.shareName.trim().replace('\\', '/').trim('/')
            if (configuredShare.isNotEmpty()) {
                ensureShareLocked(configuredShare)
            }
        }
    }

    override fun isConnected(): Boolean = connLock.withLock {
        val c = connection
        val s = session
        c != null && c.isConnected && s != null
    }

    private fun ensureSessionLocked(): Session {
        val existingConn = connection
        val existingSess = session
        if (existingConn != null && existingConn.isConnected && existingSess != null) {
            return existingSess
        }

        closeLocked()

        val configs = if (profile.authMode == RemoteAuthMode.GUEST_OR_ANONYMOUS) {
            listOf(
                // SMB 2.1 / 2.0.2 avoids SMBJ 0.13.0's SMB3 KDF NPE when Windows Guest/Everyone returns no session key
                SmbConfig.builder()
                    .withTimeout(15, TimeUnit.SECONDS)
                    .withSoTimeout(30, TimeUnit.SECONDS)
                    .withDialects(SMB2Dialect.SMB_2_1, SMB2Dialect.SMB_2_0_2)
                    .build(),
                SmbConfig.builder()
                    .withTimeout(15, TimeUnit.SECONDS)
                    .withSoTimeout(30, TimeUnit.SECONDS)
                    .withMultiProtocolNegotiate(true)
                    .build(),
            )
        } else {
            listOf(
                SmbConfig.builder()
                    .withTimeout(15, TimeUnit.SECONDS)
                    .withSoTimeout(30, TimeUnit.SECONDS)
                    .withMultiProtocolNegotiate(true)
                    .build(),
            )
        }

        var lastErr: Exception? = null
        for (config in configs) {
            val smbClient = SMBClient(config)
            try {
                val conn = smbClient.connect(profile.host.trim(), profile.port)
                val sess = authenticateWithFallback(conn)
                client = smbClient
                connection = conn
                session = sess
                return sess
            } catch (err: Exception) {
                lastErr = err
                runCatching { smbClient.close() }
                closeLocked()
            }
        }
        throw IOException(
            "SMB 连接失败 (${profile.host}:${profile.port}): ${lastErr?.message ?: lastErr?.javaClass?.simpleName ?: "未知错误"}",
            lastErr,
        )
    }

    private fun ensureShareLocked(targetShareName: String): DiskShare {
        val cleanShare = targetShareName.trim().replace('\\', '/').trim('/')
        if (cleanShare.isEmpty()) {
            throw IOException("未指定 SMB 共享名，请先进入一个共享文件夹")
        }
        val sess = ensureSessionLocked()
        val key = cleanShare.lowercase(Locale.ROOT)
        val cached = openShares[key]
        if (cached != null && cached.isConnected) {
            return cached
        }
        if (cached != null) {
            openShares.remove(key)
            runCatching { cached.close() }
        }
        val rawShare = try {
            sess.connectShare(cleanShare)
        } catch (err: Exception) {
            throw IOException(
                "无法连接共享 \"$cleanShare\" (${profile.host}:${profile.port}): ${err.message ?: err.javaClass.simpleName}",
                err,
            )
        }
        val diskShare = rawShare as? DiskShare
            ?: run {
                runCatching { rawShare.close() }
                throw IOException("共享 \"$cleanShare\" 不是文件磁盘共享")
            }
        openShares[key] = diskShare
        while (openShares.size > MAX_CACHED_SHARES) {
            val oldest = openShares.entries.firstOrNull() ?: break
            openShares.remove(oldest.key)
            runCatching { oldest.value.close() }
        }
        return diskShare
    }

    private fun authenticateWithFallback(conn: Connection): Session {
        if (profile.authMode == RemoteAuthMode.GUEST_OR_ANONYMOUS) {
            // Windows "Everyone" shares typically accept Guest or Anonymous SMB sessions
            val guestRes = runCatching { conn.authenticate(AuthenticationContext.guest()) }
            if (guestRes.isSuccess) return guestRes.getOrThrow()
            val anonRes = runCatching { conn.authenticate(AuthenticationContext.anonymous()) }
            if (anonRes.isSuccess) return anonRes.getOrThrow()
            val emptyUserRes = runCatching { conn.authenticate(AuthenticationContext("Guest", CharArray(0), "")) }
            if (emptyUserRes.isSuccess) return emptyUserRes.getOrThrow()
            throw guestRes.exceptionOrNull() ?: anonRes.exceptionOrNull() ?: IOException("访客与匿名认证均被拒绝")
        }
        val auth = AuthenticationContext(
            profile.username.trim(),
            profile.password.toCharArray(),
            profile.domain.trim().ifEmpty { null },
        )
        return conn.authenticate(auth)
    }

    private inline fun <T> withSession(block: (Session) -> T): T {
        return connLock.withLock {
            val sess = ensureSessionLocked()
            try {
                block(sess)
            } catch (firstErr: Exception) {
                val broken = connection?.isConnected != true
                if (broken) {
                    closeLocked()
                    val fresh = ensureSessionLocked()
                    block(fresh)
                } else {
                    throw firstErr
                }
            }
        }
    }

    private inline fun <T> withShare(remotePath: String, block: (DiskShare, ParsedRemotePath.Smb) -> T): T {
        val parsed = ParsedRemotePath.parse(remotePath) as? ParsedRemotePath.Smb
            ?: throw IOException("无效的 SMB 路径: $remotePath")
        if (parsed.isServerRoot) {
            throw IOException("SMB 服务器根目录不支持此文件操作，请先进入具体共享文件夹")
        }
        return connLock.withLock {
            val diskShare = ensureShareLocked(parsed.shareName)
            try {
                block(diskShare, parsed)
            } catch (firstErr: Exception) {
                // Retry once on stale/reset socket or evicted share tree
                val broken = connection?.isConnected != true || !diskShare.isConnected
                if (broken) {
                    if (connection?.isConnected != true) {
                        closeLocked()
                    } else {
                        val key = parsed.shareName.lowercase(Locale.ROOT)
                        openShares.remove(key)?.let { runCatching { it.close() } }
                    }
                    val fresh = ensureShareLocked(parsed.shareName)
                    block(fresh, parsed)
                } else {
                    throw firstErr
                }
            }
        }
    }

    override fun listDirectory(remotePath: String): VfsListResult {
        val parsed = ParsedRemotePath.parse(remotePath) as? ParsedRemotePath.Smb
            ?: return VfsListResult(
                entries = emptyList(),
                errorMessage = "无效的 SMB 路径: $remotePath",
                effectiveBackend = AccessBackend.SMB,
            )

        if (parsed.isServerRoot) {
            return listServerShares(parsed)
        }

        return try {
            withShare(remotePath) { diskShare, p ->
                val rawItems = diskShare.list(p.smbRelativePath)
                val entries = ArrayList<FsEntry>(rawItems.size)
                for (item in rawItems) {
                    val name = item.fileName ?: continue
                    if (name == "." || name == "..") continue
                    val attrs = item.fileAttributes
                    val isDir = EnumWithValue.EnumUtils.isSet(attrs, FileAttributes.FILE_ATTRIBUTE_DIRECTORY)
                    val isReadOnly = EnumWithValue.EnumUtils.isSet(attrs, FileAttributes.FILE_ATTRIBUTE_READONLY)
                    val kind = if (isDir) FsEntryKind.DIRECTORY else FsEntryKind.FILE
                    val mtime = runCatching { item.lastWriteTime.toEpochMillis() }.getOrDefault(0L)
                    val size = if (isDir) null else item.endOfFile.coerceAtLeast(0L)
                    val mode = when {
                        isDir -> if (isReadOnly) "dr-xr-xr-x" else "drwxr-xr-x"
                        isReadOnly -> "-r--r--r--"
                        else -> "-rw-r--r--"
                    }
                    entries += FsEntry(
                        path = p.childVirtualPath(name),
                        name = name,
                        kind = kind,
                        sizeBytes = size,
                        modifiedLabel = RemoteFormatters.formatEpochMs(mtime),
                        modifiedEpochMs = mtime,
                        typeLabel = RemoteFormatters.typeLabelFor(name, kind),
                        posixMode = mode,
                        owner = "SMB",
                        selinuxContext = "smb://${profile.host}/${p.shareName}",
                        isReadOnlyMount = false,
                    )
                }

                var totalBytes = -1L
                var availBytes = -1L
                runCatching {
                    val info = diskShare.shareInformation
                    totalBytes = info.totalSpace
                    availBytes = info.callerFreeSpace
                }

                VfsListResult(
                    entries = entries,
                    isReadOnlyMount = false,
                    totalSpaceBytes = totalBytes,
                    availableSpaceBytes = availBytes,
                    effectiveBackend = AccessBackend.SMB,
                )
            }
        } catch (err: Exception) {
            VfsListResult(
                entries = emptyList(),
                errorMessage = err.message ?: "无法读取 SMB 目录",
                effectiveBackend = AccessBackend.SMB,
            )
        }
    }

    private fun listServerShares(parsed: ParsedRemotePath.Smb): VfsListResult {
        return try {
            val shares = withSession { sess ->
                val raw = SmbShareEnumerator.enumerateShares(sess, profile.host.trim())
                SmbShareEnumerator.filterVisibleDiskShares(raw, includeSpecial = false)
            }
            val entries = shares.map { share ->
                FsEntry(
                    path = parsed.childVirtualPath(share.name),
                    name = share.name,
                    kind = FsEntryKind.DIRECTORY,
                    sizeBytes = null,
                    modifiedLabel = "—",
                    modifiedEpochMs = 0L,
                    typeLabel = if (share.remark.isNotBlank()) "共享文件夹 · ${share.remark}" else "共享文件夹",
                    posixMode = "drwxr-xr-x",
                    owner = "SMB",
                    selinuxContext = "smb://${profile.host}/${share.name}",
                    isReadOnlyMount = false,
                )
            }
            VfsListResult(
                entries = entries,
                isReadOnlyMount = true,
                effectiveBackend = AccessBackend.SMB,
            )
        } catch (err: Exception) {
            val fallbackShare = profile.shareName.trim().replace('\\', '/').trim('/')
            val hint = if (fallbackShare.isEmpty()) {
                "无法自动枚举共享列表（${err.message ?: "IPC$ 受限"}），可在配置中手动填写「共享名称」后重连"
            } else {
                err.message ?: "无法枚举 SMB 共享列表"
            }
            VfsListResult(
                entries = emptyList(),
                isReadOnlyMount = true,
                errorMessage = hint,
                effectiveBackend = AccessBackend.SMB,
            )
        }
    }

    override fun stat(remotePath: String): RemoteStat {
        val parsed = ParsedRemotePath.parse(remotePath) as? ParsedRemotePath.Smb
            ?: return RemoteStat(exists = false)
        if (parsed.isServerRoot) {
            return RemoteStat(
                exists = true,
                isDirectory = true,
                posixMode = "dr-xr-xr-x",
                owner = "SMB",
                isReadOnly = true,
            )
        }
        return runCatching {
            withShare(remotePath) { diskShare, p ->
                if (p.smbRelativePath.isEmpty()) {
                    return@withShare RemoteStat(
                        exists = true,
                        isDirectory = true,
                        posixMode = "drwxr-xr-x",
                        owner = "SMB",
                    )
                }
                val isDir = diskShare.folderExists(p.smbRelativePath)
                val isFile = if (isDir) false else diskShare.fileExists(p.smbRelativePath)
                if (!isDir && !isFile) {
                    return@withShare RemoteStat(exists = false)
                }
                val info = runCatching { diskShare.getFileInformation(p.smbRelativePath) }.getOrNull()
                val mtime = runCatching { info?.basicInformation?.lastWriteTime?.toEpochMillis() ?: 0L }.getOrDefault(0L)
                val size = if (isDir) null else info?.standardInformation?.endOfFile?.coerceAtLeast(0L)
                val ro = info?.basicInformation?.fileAttributes?.let {
                    EnumWithValue.EnumUtils.isSet(it, FileAttributes.FILE_ATTRIBUTE_READONLY)
                } == true
                RemoteStat(
                    exists = true,
                    isDirectory = isDir,
                    isSymlink = false,
                    sizeBytes = size,
                    modifiedEpochMs = mtime,
                    posixMode = when {
                        isDir -> if (ro) "dr-xr-xr-x" else "drwxr-xr-x"
                        ro -> "-r--r--r--"
                        else -> "-rw-r--r--"
                    },
                    owner = "SMB",
                    isReadOnly = ro,
                )
            }
        }.getOrDefault(RemoteStat(exists = false))
    }

    override fun readSymlinkTarget(remotePath: String): String? = null

    override fun listChildPaths(remotePath: String): List<String> =
        listDirectory(remotePath).entries.map { it.path }

    override fun createDirectory(remotePath: String): Int = runCatching {
        withShare(remotePath) { diskShare, parsed ->
            if (parsed.smbRelativePath.isEmpty()) return@withShare 17
            if (diskShare.folderExists(parsed.smbRelativePath) || diskShare.fileExists(parsed.smbRelativePath)) {
                return@withShare 17 // EEXIST
            }
            diskShare.mkdir(parsed.smbRelativePath)
            0
        }
    }.getOrDefault(5)

    override fun createEmptyFile(remotePath: String): Int = runCatching {
        withShare(remotePath) { diskShare, parsed ->
            if (parsed.smbRelativePath.isEmpty()) return@withShare 22
            if (diskShare.fileExists(parsed.smbRelativePath) || diskShare.folderExists(parsed.smbRelativePath)) {
                return@withShare 17 // EEXIST
            }
            diskShare.openFile(
                parsed.smbRelativePath,
                EnumSet.of(AccessMask.GENERIC_WRITE),
                EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_CREATE,
                EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
            ).use { }
            0
        }
    }.getOrDefault(5)

    override fun rename(srcPath: String, dstPath: String, replaceExisting: Boolean): Int = runCatching {
        val dstParsed = ParsedRemotePath.parse(dstPath) as? ParsedRemotePath.Smb ?: return 22
        withShare(srcPath) { diskShare, srcParsed ->
            if (!srcParsed.shareName.equals(dstParsed.shareName, ignoreCase = true)) {
                return@withShare 18 // EXDEV
            }
            val isDir = diskShare.folderExists(srcParsed.smbRelativePath)
            if (isDir) {
                diskShare.openDirectory(
                    srcParsed.smbRelativePath,
                    EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_WRITE),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    EnumSet.of(SMB2CreateOptions.FILE_DIRECTORY_FILE),
                ).use { dir ->
                    dir.rename(dstParsed.smbRelativePath, replaceExisting)
                }
            } else {
                diskShare.openFile(
                    srcParsed.smbRelativePath,
                    EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_WRITE),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
                ).use { file ->
                    file.rename(dstParsed.smbRelativePath, replaceExisting)
                }
            }
            0
        }
    }.getOrDefault(5)

    override fun unlinkSingle(remotePath: String): Int = runCatching {
        withShare(remotePath) { diskShare, parsed ->
            if (parsed.smbRelativePath.isEmpty()) return@withShare 13
            if (diskShare.folderExists(parsed.smbRelativePath)) {
                diskShare.rmdir(parsed.smbRelativePath, false)
            } else if (diskShare.fileExists(parsed.smbRelativePath)) {
                diskShare.rm(parsed.smbRelativePath)
            }
            0
        }
    }.getOrDefault(5)

    override fun openInputStream(remotePath: String): InputStream {
        return withShare(remotePath) { diskShare, parsed ->
            val smbFile: SmbFile = diskShare.openFile(
                parsed.smbRelativePath,
                EnumSet.of(AccessMask.GENERIC_READ),
                null,
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN,
                EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
            )
            val rawIn = smbFile.inputStream
            object : FilterInputStream(rawIn) {
                override fun close() {
                    try {
                        super.close()
                    } finally {
                        runCatching { smbFile.close() }
                    }
                }
            }
        }
    }

    override fun openRandomAccess(remotePath: String): RemoteRandomAccessSource {
        val initialFile = openReadOnlySmbFile(remotePath)
        val totalSize = try {
            initialFile.fileInformation.standardInformation.endOfFile.coerceAtLeast(0L)
        } catch (err: Exception) {
            runCatching { initialFile.close() }
            throw IOException("无法获取 SMB 文件长度: ${err.message ?: err.javaClass.simpleName}", err)
        }
        return object : RemoteRandomAccessSource {
            private val ioLock = Any()
            private var handle: SmbFile? = initialFile
            private var closed = false

            override val sizeBytes: Long = totalSize

            override fun readAt(fileOffset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                if (fileOffset < 0L || fileOffset >= totalSize) return -1
                if (length <= 0) return 0
                val clampedLen = minOf(length.toLong(), totalSize - fileOffset).toInt()
                synchronized(ioLock) {
                    if (closed) throw IOException("SMB 随机读句柄已关闭")
                    val cur = handle ?: openReadOnlySmbFile(remotePath).also { handle = it }
                    return try {
                        cur.read(buffer, fileOffset, bufferOffset, clampedLen)
                    } catch (firstErr: Exception) {
                        // Reopen once in case of idle SMB socket/tree timeout during long paused playback
                        runCatching { cur.close() }
                        handle = null
                        val fresh = openReadOnlySmbFile(remotePath).also { handle = it }
                        try {
                            fresh.read(buffer, fileOffset, bufferOffset, clampedLen)
                        } catch (secondErr: Exception) {
                            throw IOException("SMB 随机读取失败 (offset=$fileOffset): ${secondErr.message ?: firstErr.message}", secondErr)
                        }
                    }
                }
            }

            override fun close() {
                synchronized(ioLock) {
                    if (closed) return
                    closed = true
                    runCatching { handle?.close() }
                    handle = null
                }
            }
        }
    }

    private fun openReadOnlySmbFile(remotePath: String): SmbFile = withShare(remotePath) { diskShare, parsed ->
        if (parsed.smbRelativePath.isEmpty()) {
            throw IOException("无法以文件方式打开 SMB 共享根目录")
        }
        diskShare.openFile(
            parsed.smbRelativePath,
            EnumSet.of(AccessMask.GENERIC_READ),
            null,
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
        )
    }

    override fun openOutputStream(remotePath: String): OutputStream {
        return withShare(remotePath) { diskShare, parsed ->
            val smbFile: SmbFile = diskShare.openFile(
                parsed.smbRelativePath,
                EnumSet.of(AccessMask.GENERIC_WRITE),
                EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OVERWRITE_IF,
                EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
            )
            val rawOut = smbFile.outputStream
            object : FilterOutputStream(rawOut) {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    out.write(b, off, len)
                }

                override fun close() {
                    try {
                        super.close()
                    } finally {
                        runCatching { smbFile.close() }
                    }
                }
            }
        }
    }

    override fun readBoundedPreview(remotePath: String, maxBytes: Int): String? = runCatching {
        val cap = maxBytes.coerceIn(256, 64 * 1024)
        openInputStream(remotePath).use { input ->
            val out = ByteArrayOutputStream(minOf(cap, 8192))
            val buf = ByteArray(4096)
            var remaining = cap
            while (remaining > 0) {
                val n = input.read(buf, 0, minOf(buf.size, remaining))
                if (n <= 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
            val bytes = out.toByteArray()
            if (bytes.any { it == 0.toByte() }) return@runCatching null
            String(bytes, StandardCharsets.UTF_8)
        }
    }.getOrNull()

    override fun setLastModified(remotePath: String, epochMs: Long) {
        if (epochMs <= 0L) return
        runCatching {
            withShare(remotePath) { diskShare, parsed ->
                if (parsed.smbRelativePath.isEmpty()) return@withShare
                val zero = FileTime.ofEpochMillis(0L)
                val writeTime = FileTime.ofEpochMillis(epochMs)
                val basic = FileBasicInformation(zero, zero, writeTime, zero, 0L)
                if (diskShare.folderExists(parsed.smbRelativePath)) {
                    diskShare.openDirectory(
                        parsed.smbRelativePath,
                        EnumSet.of(AccessMask.FILE_WRITE_ATTRIBUTES),
                        null,
                        SMB2ShareAccess.ALL,
                        SMB2CreateDisposition.FILE_OPEN,
                        EnumSet.of(SMB2CreateOptions.FILE_DIRECTORY_FILE),
                    ).use { it.setFileInformation(basic) }
                } else {
                    diskShare.openFile(
                        parsed.smbRelativePath,
                        EnumSet.of(AccessMask.FILE_WRITE_ATTRIBUTES),
                        null,
                        SMB2ShareAccess.ALL,
                        SMB2CreateDisposition.FILE_OPEN,
                        EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
                    ).use { it.setFileInformation(basic) }
                }
            }
        }
    }

    private fun closeLocked() {
        openShares.values.forEach { runCatching { it.close() } }
        openShares.clear()
        runCatching { session?.close() }
        runCatching { connection?.close() }
        runCatching { client?.close() }
        session = null
        connection = null
        client = null
    }

    override fun close() {
        connLock.withLock {
            closeLocked()
        }
    }

    companion object {
        private const val MAX_CACHED_SHARES = 8
    }
}
