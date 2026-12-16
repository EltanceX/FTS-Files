package io.github.eltancex.ftsfilemanager.remote

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.UserInfo
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.VfsListResult
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.Properties
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

interface SshShellHandle : Closeable {
    val inputStream: InputStream
    val outputStream: OutputStream
    val isConnected: Boolean
    val exitStatus: Int
    fun resize(cols: Int, rows: Int)
}

/**
 * SFTP (SSH2) remote driver powered by `com.github.mwiede:jsch`.
 *
 * Security & Concurrency:
 * - Supports Password and OpenSSH / PEM private key (Ed25519 / RSA-SHA2 / ECDSA) authentication.
 * - Enforces SHA-256 Trust-On-First-Use (TOFU) host-key verification DURING SSH handshake (before auth).
 * - Uses a synchronized metadata channel for ls/stat/mkdir/rename, and spawns dedicated lightweight
 *   SFTP channels over the multiplexed SSH session for streaming file read/write so transfers never block browsing.
 */
class SftpVfsDriver(
    override val profile: RemoteProfile,
    private val onHostKeyTrusted: ((fingerprint: String) -> Unit)? = null,
) : RemoteVfsDriver {
    private val lock = ReentrantLock()
    private var session: Session? = null
    private var metaChannel: ChannelSftp? = null

    fun connect() {
        lock.withLock {
            ensureChannelsLocked()
        }
    }

    override fun isConnected(): Boolean = lock.withLock {
        val s = session
        val c = metaChannel
        s != null && s.isConnected && c != null && c.isConnected
    }

    private fun ensureChannelsLocked(): ChannelSftp {
        val curSess = session
        val curCh = metaChannel
        if (curSess != null && curSess.isConnected && curCh != null && curCh.isConnected) {
            return curCh
        }

        closeLocked()

        val jsch = JSch()
        var hostKeyMismatchError: String? = null
        var firstSeenFingerprint: String? = null
        val expectedFp = profile.trustedHostKeyFingerprint.trim()

        jsch.hostKeyRepository = object : HostKeyRepository {
            override fun check(host: String?, key: ByteArray?): Int {
                if (key == null) return HostKeyRepository.NOT_INCLUDED
                val actualFp = computeSha256Fingerprint(key)
                if (expectedFp.isEmpty()) {
                    firstSeenFingerprint = actualFp
                    return HostKeyRepository.OK
                }
                return if (expectedFp.equals(actualFp, ignoreCase = true)) {
                    HostKeyRepository.OK
                } else {
                    hostKeyMismatchError = "SSH 主机密钥指纹不匹配（可能存在中间人风险或服务器已重装）。\n已信任: $expectedFp\n当前服务器: $actualFp"
                    HostKeyRepository.CHANGED
                }
            }

            override fun add(hostkey: HostKey?, ui: UserInfo?) = Unit
            override fun remove(host: String?, type: String?) = Unit
            override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
            override fun getKnownHostsRepositoryID(): String = "fts-tofu"
            override fun getHostKey(): Array<HostKey> = emptyArray()
            override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
        }

        if (profile.authMode == RemoteAuthMode.SSH_PRIVATE_KEY) {
            val pem = profile.privateKeyPem.trim()
            if (pem.isEmpty()) {
                throw IOException("SSH 私钥不能为空")
            }
            val passBytes = profile.privateKeyPassphrase.takeIf { it.isNotEmpty() }
                ?.toByteArray(StandardCharsets.UTF_8)
            jsch.addIdentity(
                profile.id,
                pem.toByteArray(StandardCharsets.UTF_8),
                null,
                passBytes,
            )
        }

        val user = profile.username.trim().ifEmpty {
            throw IOException("SFTP 用户名不能为空")
        }

        val newSession = jsch.getSession(user, profile.host.trim(), profile.port)
        val cfg = Properties().apply {
            put("StrictHostKeyChecking", "yes")
            put("PreferredAuthentications", if (profile.authMode == RemoteAuthMode.SSH_PRIVATE_KEY) {
                "publickey,keyboard-interactive,password"
            } else {
                "password,keyboard-interactive,publickey"
            })
        }
        newSession.setConfig(cfg)
        if (profile.authMode == RemoteAuthMode.PASSWORD) {
            newSession.setPassword(profile.password)
        }
        newSession.serverAliveInterval = 25_000
        newSession.serverAliveCountMax = 3

        try {
            newSession.connect(15_000)
            val ch = newSession.openChannel("sftp") as ChannelSftp
            ch.connect(15_000)
            session = newSession
            metaChannel = ch
            firstSeenFingerprint?.let { fp -> onHostKeyTrusted?.invoke(fp) }
            return ch
        } catch (err: Exception) {
            runCatching { newSession.disconnect() }
            closeLocked()
            val detail = hostKeyMismatchError ?: err.message ?: err.javaClass.simpleName
            throw IOException("SFTP 连接失败 (${profile.host}:${profile.port}): $detail", err)
        }
    }

    private inline fun <T> withMetaChannel(remotePath: String, block: (ChannelSftp, ParsedRemotePath.Sftp) -> T): T {
        val parsed = ParsedRemotePath.parse(remotePath) as? ParsedRemotePath.Sftp
            ?: throw IOException("无效的 SFTP 路径: $remotePath")
        return lock.withLock {
            val ch = ensureChannelsLocked()
            try {
                block(ch, parsed)
            } catch (firstErr: Exception) {
                val broken = session?.isConnected != true || metaChannel?.isConnected != true
                if (broken) {
                    val fresh = ensureChannelsLocked()
                    block(fresh, parsed)
                } else {
                    throw firstErr
                }
            }
        }
    }

    private fun openDedicatedStreamChannel(): ChannelSftp {
        val sess = lock.withLock {
            ensureChannelsLocked()
            session ?: throw IOException("SFTP 会话未连接")
        }
        val ch = sess.openChannel("sftp") as ChannelSftp
        ch.connect(15_000)
        return ch
    }

    override fun listDirectory(remotePath: String): VfsListResult {
        return try {
            withMetaChannel(remotePath) { ch, parsed ->
                val rawList = ch.ls(parsed.remotePosixPath)
                val entries = ArrayList<FsEntry>(rawList.size)
                for (lsEntry in rawList) {
                    val name = lsEntry.filename ?: continue
                    if (name == "." || name == "..") continue
                    val attrs = lsEntry.attrs
                    val kind = when {
                        attrs.isLink -> FsEntryKind.SYMLINK
                        attrs.isDir -> FsEntryKind.DIRECTORY
                        attrs.isReg -> FsEntryKind.FILE
                        else -> FsEntryKind.OTHER
                    }
                    val mtime = attrs.mTime.toLong() * 1000L
                    val size = if (kind == FsEntryKind.DIRECTORY) null else attrs.size.coerceAtLeast(0L)
                    val symTarget = if (kind == FsEntryKind.SYMLINK) {
                        val fullRemote = if (parsed.remotePosixPath == "/") "/$name" else "${parsed.remotePosixPath}/$name"
                        runCatching { ch.readlink(fullRemote) }.getOrNull()
                    } else {
                        null
                    }
                    entries += FsEntry(
                        path = parsed.childVirtualPath(name),
                        name = name,
                        kind = kind,
                        sizeBytes = size,
                        modifiedLabel = RemoteFormatters.formatEpochMs(mtime),
                        modifiedEpochMs = mtime,
                        typeLabel = RemoteFormatters.typeLabelFor(name, kind),
                        posixMode = RemoteFormatters.formatUnixMode(attrs.permissions, kind),
                        owner = "${attrs.uId}:${attrs.gId}",
                        selinuxContext = "sftp://${profile.username}@${profile.host}",
                        symlinkTarget = symTarget,
                        isReadOnlyMount = false,
                    )
                }

                var totalBytes = -1L
                var availBytes = -1L
                runCatching {
                    val vfs = ch.statVFS(parsed.remotePosixPath)
                    val frSize = vfs.fragmentSize.takeIf { it > 0L } ?: vfs.blockSize
                    if (frSize > 0L && vfs.blocks > 0L) {
                        totalBytes = vfs.blocks * frSize
                        availBytes = vfs.availBlocks * frSize
                    }
                }

                VfsListResult(
                    entries = entries,
                    isReadOnlyMount = false,
                    totalSpaceBytes = totalBytes,
                    availableSpaceBytes = availBytes,
                    effectiveBackend = AccessBackend.SFTP,
                )
            }
        } catch (err: Exception) {
            VfsListResult(
                entries = emptyList(),
                errorMessage = err.message ?: "无法读取 SFTP 目录",
                effectiveBackend = AccessBackend.SFTP,
            )
        }
    }

    override fun stat(remotePath: String): RemoteStat {
        return runCatching {
            withMetaChannel(remotePath) { ch, parsed ->
                val attrs = ch.lstat(parsed.remotePosixPath)
                val kind = when {
                    attrs.isLink -> FsEntryKind.SYMLINK
                    attrs.isDir -> FsEntryKind.DIRECTORY
                    attrs.isReg -> FsEntryKind.FILE
                    else -> FsEntryKind.OTHER
                }
                RemoteStat(
                    exists = true,
                    isDirectory = attrs.isDir,
                    isSymlink = attrs.isLink,
                    sizeBytes = if (attrs.isDir) null else attrs.size.coerceAtLeast(0L),
                    modifiedEpochMs = attrs.mTime.toLong() * 1000L,
                    posixMode = RemoteFormatters.formatUnixMode(attrs.permissions, kind),
                    owner = "${attrs.uId}:${attrs.gId}",
                    isReadOnly = false,
                )
            }
        }.getOrDefault(RemoteStat(exists = false))
    }

    override fun readSymlinkTarget(remotePath: String): String? = runCatching {
        withMetaChannel(remotePath) { ch, parsed ->
            ch.readlink(parsed.remotePosixPath)
        }
    }.getOrNull()

    override fun listChildPaths(remotePath: String): List<String> =
        listDirectory(remotePath).entries.map { it.path }

    override fun createDirectory(remotePath: String): Int = runCatching {
        withMetaChannel(remotePath) { ch, parsed ->
            ch.mkdir(parsed.remotePosixPath)
            0
        }
    }.getOrElse { mapSftpErrno(it) }

    override fun createEmptyFile(remotePath: String): Int = runCatching {
        withMetaChannel(remotePath) { ch, parsed ->
            val exists = runCatching { ch.lstat(parsed.remotePosixPath); true }.getOrDefault(false)
            if (exists) return@withMetaChannel 17
            ch.put(parsed.remotePosixPath, ChannelSftp.OVERWRITE).use { }
            0
        }
    }.getOrElse { mapSftpErrno(it) }

    override fun rename(srcPath: String, dstPath: String, replaceExisting: Boolean): Int = runCatching {
        val dstParsed = ParsedRemotePath.parse(dstPath) as? ParsedRemotePath.Sftp ?: return 22
        withMetaChannel(srcPath) { ch, srcParsed ->
            if (srcParsed.profileId != dstParsed.profileId) return@withMetaChannel 18
            if (replaceExisting) {
                val dstExists = runCatching { ch.lstat(dstParsed.remotePosixPath) }.getOrNull()
                if (dstExists != null && !dstExists.isDir) {
                    runCatching { ch.rm(dstParsed.remotePosixPath) }
                }
            }
            ch.rename(srcParsed.remotePosixPath, dstParsed.remotePosixPath)
            0
        }
    }.getOrElse { mapSftpErrno(it) }

    override fun unlinkSingle(remotePath: String): Int = runCatching {
        withMetaChannel(remotePath) { ch, parsed ->
            val attrs = ch.lstat(parsed.remotePosixPath)
            if (attrs.isDir && !attrs.isLink) {
                ch.rmdir(parsed.remotePosixPath)
            } else {
                ch.rm(parsed.remotePosixPath)
            }
            0
        }
    }.getOrElse { mapSftpErrno(it) }

    override fun openInputStream(remotePath: String): InputStream {
        val parsed = ParsedRemotePath.parse(remotePath) as? ParsedRemotePath.Sftp
            ?: throw IOException("无效的 SFTP 路径: $remotePath")
        val ch = openDedicatedStreamChannel()
        return try {
            val rawIn = ch.get(parsed.remotePosixPath)
            object : FilterInputStream(rawIn) {
                override fun close() {
                    try {
                        super.close()
                    } finally {
                        runCatching { ch.disconnect() }
                    }
                }
            }
        } catch (err: Exception) {
            runCatching { ch.disconnect() }
            throw IOException("无法打开 SFTP 读取流: ${parsed.remotePosixPath}", err)
        }
    }

    override fun openRandomAccess(remotePath: String): RemoteRandomAccessSource {
        val parsed = ParsedRemotePath.parse(remotePath) as? ParsedRemotePath.Sftp
            ?: throw IOException("无效的 SFTP 路径: $remotePath")
        val st = stat(remotePath)
        if (!st.exists || st.isDirectory) {
            throw IOException("远程 SFTP 文件不存在或是目录: ${parsed.remotePosixPath}")
        }
        val totalSize = (st.sizeBytes ?: 0L).coerceAtLeast(0L)
        return object : RemoteRandomAccessSource {
            private val ioLock = Any()
            private var channel: ChannelSftp? = null
            private var stream: InputStream? = null
            private var streamOffset: Long = 0L
            private var closed = false

            override val sizeBytes: Long = totalSize

            private fun resetStreamLocked() {
                runCatching { stream?.close() }
                runCatching { channel?.disconnect() }
                stream = null
                channel = null
                streamOffset = 0L
            }

            private fun ensureStreamAtLocked(targetOffset: Long): InputStream {
                val curStream = stream
                val curCh = channel
                if (curStream != null && curCh != null && curCh.isConnected) {
                    if (streamOffset == targetOffset) return curStream
                    val gap = targetOffset - streamOffset
                    if (gap in 1L..65_536L) {
                        // Drain small forward gap to avoid reopening an SFTP channel
                        var remain = gap
                        val scratch = ByteArray(8192)
                        while (remain > 0L) {
                            val n = curStream.read(scratch, 0, minOf(scratch.size.toLong(), remain).toInt())
                            if (n <= 0) break
                            streamOffset += n
                            remain -= n
                        }
                        if (streamOffset == targetOffset) return curStream
                    }
                }
                resetStreamLocked()
                val freshCh = openDedicatedStreamChannel()
                return try {
                    val freshIn = freshCh.get(parsed.remotePosixPath, null, targetOffset)
                    channel = freshCh
                    stream = freshIn
                    streamOffset = targetOffset
                    freshIn
                } catch (err: Exception) {
                    runCatching { freshCh.disconnect() }
                    throw IOException("无法定位 SFTP 随机读偏移 ($targetOffset): ${err.message}", err)
                }
            }

            override fun readAt(fileOffset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                if (fileOffset < 0L || fileOffset >= totalSize) return -1
                if (length <= 0) return 0
                val clamped = minOf(length.toLong(), totalSize - fileOffset).toInt()
                synchronized(ioLock) {
                    if (closed) throw IOException("SFTP 随机读句柄已关闭")
                    return try {
                        val input = ensureStreamAtLocked(fileOffset)
                        val n = input.read(buffer, bufferOffset, clamped)
                        if (n > 0) streamOffset += n
                        n
                    } catch (firstErr: Exception) {
                        resetStreamLocked()
                        val retryIn = ensureStreamAtLocked(fileOffset)
                        val n = retryIn.read(buffer, bufferOffset, clamped)
                        if (n > 0) streamOffset += n
                        n
                    }
                }
            }

            override fun close() {
                synchronized(ioLock) {
                    if (closed) return
                    closed = true
                    resetStreamLocked()
                }
            }
        }
    }

    override fun openOutputStream(remotePath: String): OutputStream {
        val parsed = ParsedRemotePath.parse(remotePath) as? ParsedRemotePath.Sftp
            ?: throw IOException("无效的 SFTP 路径: $remotePath")
        val ch = openDedicatedStreamChannel()
        return try {
            val rawOut = ch.put(parsed.remotePosixPath, ChannelSftp.OVERWRITE)
            object : FilterOutputStream(rawOut) {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    out.write(b, off, len)
                }

                override fun close() {
                    try {
                        super.close()
                    } finally {
                        runCatching { ch.disconnect() }
                    }
                }
            }
        } catch (err: Exception) {
            runCatching { ch.disconnect() }
            throw IOException("无法打开 SFTP 写入流: ${parsed.remotePosixPath}", err)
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
            withMetaChannel(remotePath) { ch, parsed ->
                ch.setMtime(parsed.remotePosixPath, (epochMs / 1000L).toInt())
            }
        }
    }

    /**
     * Opens an interactive SSH PTY shell (`ChannelShell`) multiplexed over the already-authenticated
     * TOFU-verified SSH session.
     */
    fun openInteractiveShell(
        initialRemoteDir: String?,
        cols: Int,
        rows: Int,
    ): SshShellHandle {
        val activeSession = lock.withLock {
            ensureChannelsLocked()
            session ?: throw IOException("SSH 会话未就绪")
        }
        val safeCols = cols.coerceIn(16, 400)
        val safeRows = rows.coerceIn(4, 200)
        val channel = activeSession.openChannel("shell") as ChannelShell
        channel.setPty(true)
        channel.setPtyType("xterm-256color", safeCols, safeRows, 0, 0)
        val inStream = channel.inputStream
        val outStream = channel.outputStream
        try {
            channel.connect(12_000)
            val targetDir = initialRemoteDir?.trim().orEmpty()
            if (targetDir.isNotEmpty() && targetDir != "/") {
                val escaped = targetDir.replace("'", "'\\''")
                outStream.write("cd '$escaped'\n".toByteArray(StandardCharsets.UTF_8))
                outStream.flush()
            }
        } catch (err: Exception) {
            runCatching { channel.disconnect() }
            throw IOException("打开 SSH 交互终端失败: ${err.message ?: err.javaClass.simpleName}", err)
        }
        return object : SshShellHandle {
            override val inputStream: InputStream = inStream
            override val outputStream: OutputStream = outStream
            override val isConnected: Boolean get() = channel.isConnected && !channel.isClosed
            override val exitStatus: Int get() = channel.exitStatus

            override fun resize(cols: Int, rows: Int) {
                if (channel.isConnected) {
                    runCatching {
                        channel.setPtySize(cols.coerceIn(16, 400), rows.coerceIn(4, 200), 0, 0)
                    }
                }
            }

            override fun close() {
                runCatching { outStream.close() }
                runCatching { inStream.close() }
                runCatching { channel.disconnect() }
            }
        }
    }

    private fun mapSftpErrno(err: Throwable): Int {
        val sftp = err as? SftpException ?: return 5
        return when (sftp.id) {
            ChannelSftp.SSH_FX_NO_SUCH_FILE -> 2
            ChannelSftp.SSH_FX_PERMISSION_DENIED -> 13
            ChannelSftp.SSH_FX_FAILURE -> 5
            else -> 5
        }
    }

    private fun closeLocked() {
        runCatching { metaChannel?.disconnect() }
        runCatching { session?.disconnect() }
        metaChannel = null
        session = null
    }

    override fun close() {
        lock.withLock {
            closeLocked()
        }
    }

    companion object {
        fun computeSha256Fingerprint(hostKeyBytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(hostKeyBytes)
            val b64 = Base64.getEncoder().withoutPadding().encodeToString(digest)
            return "SHA256:$b64"
        }
    }
}
