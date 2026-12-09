package io.github.eltancex.ftsfilemanager.remote

import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import io.github.eltancex.ftsfilemanager.vfs.VfsListResult
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.withLock

/**
 * FTP / FTPS remote driver powered by Apache Commons Net (`commons-net:3.11.1`).
 *
 * Highlights:
 * - Supports plaintext FTP (port 21), Explicit FTPS (`AUTH TLS`, port 21), and Implicit FTPS (port 990).
 * - Enforces SHA-256 Trust-On-First-Use (TOFU) X.509 certificate verification for FTPS servers
 *   (including self-signed LAN / SFTPGo servers), rejecting unexpected certificate changes.
 * - Uses UTF-8 control encoding (`OPTS UTF8 ON`), binary transfer mode, RFC 3659 `MLSD`/`MLST`
 *   with automatic fallback to classic `LIST`, and PASV/PORT mode selection with LAN NAT IP fixup.
 * - Uses a synchronized control connection for metadata operations and dedicated short-lived
 *   sessions for streaming reads/writes so background transfers never stall directory browsing.
 */
class FtpVfsDriver(
    override val profile: RemoteProfile,
    private val onCertificateTrusted: ((fingerprint: String) -> Unit)? = null,
) : RemoteVfsDriver {
    private val lock = ReentrantLock()
    private var metaClient: FTPClient? = null
    private var supportsMlsd: Boolean? = null
    private var activeTrustedFingerprint: String = profile.trustedHostKeyFingerprint.trim()

    private val isFtps: Boolean
        get() = profile.protocol == RemoteProtocol.FTPS

    private val effectiveBackend: AccessBackend
        get() = if (isFtps) AccessBackend.FTPS else AccessBackend.FTP

    fun connect() {
        lock.withLock {
            ensureClientLocked()
        }
    }

    override fun isConnected(): Boolean = lock.withLock {
        val c = metaClient
        c != null && c.isConnected
    }

    private fun ensureClientLocked(): FTPClient {
        val existing = metaClient
        if (existing != null && existing.isConnected) {
            val alive = runCatching { existing.sendNoOp() }.getOrDefault(false)
            if (alive) return existing
        }
        closeLocked()
        val (client, newlyTrustedFp) = openConfiguredClient(
            expectedFingerprint = activeTrustedFingerprint,
        )
        metaClient = client
        supportsMlsd = runCatching { client.hasFeature("MLST") }.getOrDefault(false)
        if (!newlyTrustedFp.isNullOrEmpty()) {
            activeTrustedFingerprint = newlyTrustedFp
            onCertificateTrusted?.invoke(newlyTrustedFp)
        }
        return client
    }

    private fun openConfiguredClient(
        expectedFingerprint: String,
        preferTls12: Boolean = true,
    ): Pair<FTPClient, String?> {
        val host = profile.host.trim()
        if (host.isEmpty()) {
            throw IOException("${profile.protocol.label} 主机地址不能为空")
        }

        var firstSeenFp: String? = null
        var certMismatchError: String? = null

        val client: FTPClient = if (isFtps) {
            val trustManager = TofuX509TrustManager(
                expectedFingerprint = expectedFingerprint,
                onFirstSeen = { fp -> firstSeenFp = fp },
                onMismatch = { msg -> certMismatchError = msg },
            )
            val sslContext = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
            }
            val isImplicit = profile.ftpsMode == FtpsMode.IMPLICIT_TLS
            FTPSClient(isImplicit, sslContext).apply {
                setTrustManager(trustManager)
                isEndpointCheckingEnabled = false
                if (preferTls12) {
                    // Prefer TLSv1.2 on FTPS to avoid the TLS 1.3 post-handshake NewSessionTicket
                    // TCP RST bug on upload-only STOR data sockets (Apache NET-711 / Go crypto/tls).
                    enabledProtocols = arrayOf("TLSv1.2")
                }
            }
        } else {
            FTPClient()
        }

        client.controlEncoding = StandardCharsets.UTF_8.name()
        client.connectTimeout = CONNECT_TIMEOUT_MS
        client.defaultTimeout = IO_TIMEOUT_MS
        client.setDataTimeout(Duration.ofMillis(DATA_TIMEOUT_MS.toLong()))

        try {
            client.connect(host, profile.port)
            client.soTimeout = IO_TIMEOUT_MS
            val reply = client.replyCode
            if (!FTPReply.isPositiveCompletion(reply)) {
                throw IOException("服务器拒绝连接 (${reply}: ${client.replyString?.trim().orEmpty()})")
            }

            val loginUser = if (profile.authMode == RemoteAuthMode.GUEST_OR_ANONYMOUS) {
                "anonymous"
            } else {
                profile.username.trim().ifEmpty {
                    throw IOException("${profile.protocol.label} 用户名不能为空")
                }
            }
            val loginPass = if (profile.authMode == RemoteAuthMode.GUEST_OR_ANONYMOUS) {
                "fts-files@localhost"
            } else {
                profile.password
            }

            if (!client.login(loginUser, loginPass)) {
                throw IOException("登录失败 (${client.replyCode}: ${client.replyString?.trim().orEmpty()})")
            }

            // Best-effort UTF-8 activation on servers supporting RFC 2640
            runCatching { client.sendCommand("OPTS", "UTF8 ON") }

            if (client is FTPSClient) {
                client.execPBSZ(0)
                client.execPROT("P")
            }

            if (!client.setFileType(FTP.BINARY_FILE_TYPE)) {
                throw IOException("无法切换为二进制传输模式 (TYPE I)")
            }

            if (profile.ftpPassiveMode) {
                client.enterLocalPassiveMode()
                client.isRemoteVerificationEnabled = false
                client.setPassiveNatWorkaroundStrategy(LanSafeNatResolver(host))
            } else {
                client.enterLocalActiveMode()
            }

            return client to firstSeenFp
        } catch (err: Exception) {
            runCatching {
                if (client.isConnected) {
                    runCatching { client.logout() }
                    client.disconnect()
                }
            }
            if (isFtps && preferTls12 && certMismatchError == null && err is javax.net.ssl.SSLHandshakeException) {
                return openConfiguredClient(expectedFingerprint = expectedFingerprint, preferTls12 = false)
            }
            val detail = certMismatchError ?: err.message ?: err.javaClass.simpleName
            throw IOException("${profile.protocol.label} 连接失败 ($host:${profile.port}): $detail", err)
        }
    }

    private inline fun <T> withMetaClient(remotePath: String, block: (FTPClient, ParsedRemotePath.Ftp) -> T): T {
        val parsed = ParsedRemotePath.parse(remotePath) as? ParsedRemotePath.Ftp
            ?: throw IOException("无效的 FTP/FTPS 路径: $remotePath")
        return lock.withLock {
            val client = ensureClientLocked()
            try {
                block(client, parsed)
            } catch (firstErr: Exception) {
                val broken = !client.isConnected || !runCatching { client.sendNoOp() }.getOrDefault(false)
                if (broken) {
                    val fresh = ensureClientLocked()
                    block(fresh, parsed)
                } else {
                    throw firstErr
                }
            }
        }
    }

    override fun listDirectory(remotePath: String): VfsListResult {
        return try {
            withMetaClient(remotePath) { client, parsed ->
                val rawFiles = listRawFilesLocked(client, parsed.remotePosixPath)
                val entries = ArrayList<FsEntry>(rawFiles.size)
                for (ftpFile in rawFiles) {
                    val name = ftpFile.name?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    if (name == "." || name == "..") continue
                    entries += toFsEntry(ftpFile, name, parsed)
                }
                VfsListResult(
                    entries = entries,
                    isReadOnlyMount = false,
                    totalSpaceBytes = -1L,
                    availableSpaceBytes = -1L,
                    effectiveBackend = effectiveBackend,
                )
            }
        } catch (err: Exception) {
            VfsListResult(
                entries = emptyList(),
                errorMessage = err.message ?: "无法读取 ${profile.protocol.label} 目录",
                effectiveBackend = effectiveBackend,
            )
        }
    }

    private fun listRawFilesLocked(client: FTPClient, remoteDir: String): Array<FTPFile> {
        if (!client.changeWorkingDirectory(remoteDir)) {
            throw IOException("无法进入远程目录 $remoteDir (${client.replyCode}: ${client.replyString?.trim().orEmpty()})")
        }
        val mlsdPreferred = supportsMlsd == true
        if (mlsdPreferred) {
            val mlsdAttempt = runCatching { client.mlistDir() }
            if (mlsdAttempt.isSuccess) {
                val arr = mlsdAttempt.getOrNull()
                if (arr != null && FTPReply.isPositiveCompletion(client.replyCode)) {
                    return arr
                }
            }
            supportsMlsd = false
        }
        return client.listFiles() ?: emptyArray()
    }

    private fun toFsEntry(
        ftpFile: FTPFile,
        name: String,
        parentParsed: ParsedRemotePath.Ftp,
    ): FsEntry {
        val kind = when {
            ftpFile.isSymbolicLink -> FsEntryKind.SYMLINK
            ftpFile.isDirectory -> FsEntryKind.DIRECTORY
            ftpFile.isFile -> FsEntryKind.FILE
            else -> FsEntryKind.OTHER
        }
        val mtime = extractEpochMs(ftpFile)
        val size = if (kind == FsEntryKind.DIRECTORY) null else ftpFile.size.coerceAtLeast(0L)
        val modeBits = extractUnixPermissions(ftpFile)
        val owner = buildOwnerLabel(ftpFile)
        val userLabel = if (profile.authMode == RemoteAuthMode.GUEST_OR_ANONYMOUS) {
            "anonymous"
        } else {
            profile.username.trim().ifEmpty { profile.protocol.key }
        }
        return FsEntry(
            path = parentParsed.childVirtualPath(name),
            name = name,
            kind = kind,
            sizeBytes = size,
            modifiedLabel = RemoteFormatters.formatEpochMs(mtime),
            modifiedEpochMs = mtime,
            typeLabel = RemoteFormatters.typeLabelFor(name, kind),
            posixMode = RemoteFormatters.formatUnixMode(modeBits, kind),
            owner = owner,
            selinuxContext = "${parentParsed.scheme}://$userLabel@${profile.host}",
            symlinkTarget = if (kind == FsEntryKind.SYMLINK) ftpFile.link else null,
            isReadOnlyMount = false,
        )
    }

    override fun stat(remotePath: String): RemoteStat {
        return runCatching {
            withMetaClient(remotePath) { client, parsed ->
                if (parsed.remotePosixPath == "/") {
                    return@withMetaClient RemoteStat(
                        exists = true,
                        isDirectory = true,
                        isSymlink = false,
                        sizeBytes = null,
                        modifiedEpochMs = 0L,
                        posixMode = "drwxr-xr-x",
                        owner = "",
                        isReadOnly = false,
                    )
                }

                // 1. Try RFC 3659 MLST (fast single roundtrip)
                if (supportsMlsd != false) {
                    val mlst = runCatching { client.mlistFile(parsed.remotePosixPath) }.getOrNull()
                    if (mlst != null) {
                        return@withMetaClient toRemoteStat(mlst)
                    }
                }

                // 2. Fallback: inspect parent directory listing for exact entry name
                val parentPosix = PathFormat.parentPath(parsed.remotePosixPath)
                val targetName = PathFormat.fileName(parsed.remotePosixPath)
                val siblings = runCatching { listRawFilesLocked(client, parentPosix) }.getOrNull().orEmpty()
                val match = siblings.firstOrNull { it.name == targetName }
                if (match != null) {
                    return@withMetaClient toRemoteStat(match)
                }

                // 3. Final fallback: probe CWD for directory
                if (client.changeWorkingDirectory(parsed.remotePosixPath)) {
                    RemoteStat(
                        exists = true,
                        isDirectory = true,
                        isSymlink = false,
                        sizeBytes = null,
                        modifiedEpochMs = 0L,
                        posixMode = "drwxr-xr-x",
                    )
                } else {
                    RemoteStat(exists = false)
                }
            }
        }.getOrElse { RemoteStat(exists = false) }
    }

    private fun toRemoteStat(ftpFile: FTPFile): RemoteStat {
        val kind = when {
            ftpFile.isSymbolicLink -> FsEntryKind.SYMLINK
            ftpFile.isDirectory -> FsEntryKind.DIRECTORY
            ftpFile.isFile -> FsEntryKind.FILE
            else -> FsEntryKind.OTHER
        }
        return RemoteStat(
            exists = true,
            isDirectory = kind == FsEntryKind.DIRECTORY,
            isSymlink = kind == FsEntryKind.SYMLINK,
            sizeBytes = if (kind == FsEntryKind.DIRECTORY) null else ftpFile.size.coerceAtLeast(0L),
            modifiedEpochMs = extractEpochMs(ftpFile),
            posixMode = RemoteFormatters.formatUnixMode(extractUnixPermissions(ftpFile), kind),
            owner = buildOwnerLabel(ftpFile),
            isReadOnly = false,
        )
    }

    override fun readSymlinkTarget(remotePath: String): String? {
        return runCatching {
            withMetaClient(remotePath) { client, parsed ->
                val parentPosix = PathFormat.parentPath(parsed.remotePosixPath)
                val targetName = PathFormat.fileName(parsed.remotePosixPath)
                val siblings = listRawFilesLocked(client, parentPosix)
                siblings.firstOrNull { it.name == targetName && it.isSymbolicLink }?.link
            }
        }.getOrNull()
    }

    override fun listChildPaths(remotePath: String): List<String> {
        return withMetaClient(remotePath) { client, parsed ->
            val raw = listRawFilesLocked(client, parsed.remotePosixPath)
            raw.mapNotNull { entry ->
                val name = entry.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                if (name == "." || name == "..") return@mapNotNull null
                parsed.childVirtualPath(name)
            }
        }
    }

    override fun createDirectory(remotePath: String): Int {
        return try {
            withMetaClient(remotePath) { client, parsed ->
                if (client.makeDirectory(parsed.remotePosixPath)) {
                    0
                } else {
                    // Check if directory already exists
                    if (client.changeWorkingDirectory(parsed.remotePosixPath)) {
                        0
                    } else {
                        mapFtpErrno(client.replyCode)
                    }
                }
            }
        } catch (_: Exception) {
            EIO
        }
    }

    override fun createEmptyFile(remotePath: String): Int {
        return try {
            withMetaClient(remotePath) { client, parsed ->
                val ok = client.storeFile(parsed.remotePosixPath, ByteArrayInputStream(ByteArray(0)))
                if (ok) 0 else mapFtpErrno(client.replyCode)
            }
        } catch (_: Exception) {
            EIO
        }
    }

    override fun rename(srcPath: String, dstPath: String, replaceExisting: Boolean): Int {
        val dstParsed = ParsedRemotePath.parse(dstPath) as? ParsedRemotePath.Ftp ?: return EINVAL
        return try {
            withMetaClient(srcPath) { client, srcParsed ->
                if (srcParsed.profileId != dstParsed.profileId) return@withMetaClient EXDEV
                if (replaceExisting) {
                    runCatching {
                        if (!client.deleteFile(dstParsed.remotePosixPath)) {
                            client.removeDirectory(dstParsed.remotePosixPath)
                        }
                    }
                }
                if (client.rename(srcParsed.remotePosixPath, dstParsed.remotePosixPath)) {
                    0
                } else {
                    mapFtpErrno(client.replyCode)
                }
            }
        } catch (_: Exception) {
            EIO
        }
    }

    override fun unlinkSingle(remotePath: String): Int {
        return try {
            withMetaClient(remotePath) { client, parsed ->
                if (client.deleteFile(parsed.remotePosixPath)) {
                    0
                } else if (client.removeDirectory(parsed.remotePosixPath)) {
                    0
                } else {
                    mapFtpErrno(client.replyCode)
                }
            }
        } catch (_: Exception) {
            EIO
        }
    }

    override fun openInputStream(remotePath: String): InputStream {
        val parsed = ParsedRemotePath.parse(remotePath) as? ParsedRemotePath.Ftp
            ?: throw IOException("无效的 FTP/FTPS 路径: $remotePath")
        val pinnedFp = lock.withLock { activeTrustedFingerprint }
        val (streamClient, newlyTrustedFp) = openConfiguredClient(pinnedFp)
        if (!newlyTrustedFp.isNullOrEmpty()) {
            lock.withLock {
                if (activeTrustedFingerprint.isEmpty()) {
                    activeTrustedFingerprint = newlyTrustedFp
                    onCertificateTrusted?.invoke(newlyTrustedFp)
                }
            }
        }
        val rawStream = try {
            streamClient.retrieveFileStream(parsed.remotePosixPath)
                ?: throw IOException(
                    "无法读取远程文件 ${parsed.remotePosixPath} (${streamClient.replyCode}: ${streamClient.replyString?.trim().orEmpty()})",
                )
        } catch (err: Exception) {
            closeClientQuietly(streamClient)
            throw err
        }

        val closed = AtomicBoolean(false)
        return object : FilterInputStream(rawStream) {
            override fun close() {
                if (!closed.compareAndSet(false, true)) return
                try {
                    super.close()
                } finally {
                    runCatching { streamClient.completePendingCommand() }
                    closeClientQuietly(streamClient)
                }
            }
        }
    }

    override fun openOutputStream(remotePath: String): OutputStream {
        val parsed = ParsedRemotePath.parse(remotePath) as? ParsedRemotePath.Ftp
            ?: throw IOException("无效的 FTP/FTPS 路径: $remotePath")
        val pinnedFp = lock.withLock { activeTrustedFingerprint }
        val (streamClient, newlyTrustedFp) = openConfiguredClient(pinnedFp)
        if (!newlyTrustedFp.isNullOrEmpty()) {
            lock.withLock {
                if (activeTrustedFingerprint.isEmpty()) {
                    activeTrustedFingerprint = newlyTrustedFp
                    onCertificateTrusted?.invoke(newlyTrustedFp)
                }
            }
        }
        val rawStream = try {
            streamClient.storeFileStream(parsed.remotePosixPath)
                ?: throw IOException(
                    "无法写入远程文件 ${parsed.remotePosixPath} (${streamClient.replyCode}: ${streamClient.replyString?.trim().orEmpty()})",
                )
        } catch (err: Exception) {
            closeClientQuietly(streamClient)
            throw err
        }

        val closed = AtomicBoolean(false)
        return object : FilterOutputStream(rawStream) {
            override fun write(b: ByteArray, off: Int, len: Int) {
                out.write(b, off, len)
            }

            override fun close() {
                if (!closed.compareAndSet(false, true)) return
                var closeError: Throwable? = null
                try {
                    out.flush()
                    out.close()
                    if (!streamClient.completePendingCommand()) {
                        closeError = IOException(
                            "FTP 上传提交失败 (${streamClient.replyCode}: ${streamClient.replyString?.trim().orEmpty()})",
                        )
                    }
                } catch (err: Throwable) {
                    closeError = err
                } finally {
                    closeClientQuietly(streamClient)
                }
                if (closeError != null) throw closeError
            }
        }
    }

    override fun readBoundedPreview(remotePath: String, maxBytes: Int): String? {
        if (maxBytes <= 0) return ""
        return runCatching {
            openInputStream(remotePath).use { input ->
                val out = ByteArrayOutputStream(maxBytes.coerceAtMost(8192))
                val buf = ByteArray(4096)
                var remaining = maxBytes
                while (remaining > 0) {
                    val n = input.read(buf, 0, minOf(buf.size, remaining))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    remaining -= n
                }
                val bytes = out.toByteArray()
                if (bytes.any { it == 0.toByte() }) return@use null
                String(bytes, StandardCharsets.UTF_8)
            }
        }.getOrNull()
    }

    override fun setLastModified(remotePath: String, epochMs: Long) {
        if (epochMs <= 0L) return
        runCatching {
            val formatted = mfmtFormatter.get()?.format(Date(epochMs)) ?: return
            withMetaClient(remotePath) { client, parsed ->
                client.setModificationTime(parsed.remotePosixPath, formatted)
            }
        }
    }

    override fun close() {
        lock.withLock {
            closeLocked()
        }
    }

    private fun closeLocked() {
        val c = metaClient
        metaClient = null
        supportsMlsd = null
        if (c != null) {
            closeClientQuietly(c)
        }
    }

    private fun closeClientQuietly(client: FTPClient) {
        runCatching {
            if (client.isConnected) {
                runCatching { client.logout() }
                client.disconnect()
            }
        }
    }

    private fun extractEpochMs(ftpFile: FTPFile): Long {
        val instant = runCatching { ftpFile.timestampInstant }.getOrNull()
        if (instant != null) return instant.toEpochMilli()
        return ftpFile.timestamp?.timeInMillis ?: 0L
    }

    private fun extractUnixPermissions(ftpFile: FTPFile): Int {
        var bits = 0
        if (ftpFile.hasPermission(FTPFile.USER_ACCESS, FTPFile.READ_PERMISSION)) bits = bits or 0b100_000_000
        if (ftpFile.hasPermission(FTPFile.USER_ACCESS, FTPFile.WRITE_PERMISSION)) bits = bits or 0b010_000_000
        if (ftpFile.hasPermission(FTPFile.USER_ACCESS, FTPFile.EXECUTE_PERMISSION)) bits = bits or 0b001_000_000
        if (ftpFile.hasPermission(FTPFile.GROUP_ACCESS, FTPFile.READ_PERMISSION)) bits = bits or 0b000_100_000
        if (ftpFile.hasPermission(FTPFile.GROUP_ACCESS, FTPFile.WRITE_PERMISSION)) bits = bits or 0b000_010_000
        if (ftpFile.hasPermission(FTPFile.GROUP_ACCESS, FTPFile.EXECUTE_PERMISSION)) bits = bits or 0b000_001_000
        if (ftpFile.hasPermission(FTPFile.WORLD_ACCESS, FTPFile.READ_PERMISSION)) bits = bits or 0b000_000_100
        if (ftpFile.hasPermission(FTPFile.WORLD_ACCESS, FTPFile.WRITE_PERMISSION)) bits = bits or 0b000_000_010
        if (ftpFile.hasPermission(FTPFile.WORLD_ACCESS, FTPFile.EXECUTE_PERMISSION)) bits = bits or 0b000_000_001
        if (bits == 0) {
            bits = if (ftpFile.isDirectory) 0b111_101_101 else 0b110_100_100
        }
        return bits
    }

    private fun buildOwnerLabel(ftpFile: FTPFile): String {
        val u = ftpFile.user?.trim().orEmpty()
        val g = ftpFile.group?.trim().orEmpty()
        return when {
            u.isNotEmpty() && g.isNotEmpty() -> "$u:$g"
            u.isNotEmpty() -> u
            else -> ""
        }
    }

    private fun mapFtpErrno(replyCode: Int): Int = when (replyCode) {
        550 -> ENOENT
        553, 530 -> EACCES
        552 -> ENOSPC
        else -> EIO
    }

    /**
     * Resolves non-routable PASV server replies (`0.0.0.0`, `127.0.0.1`) back to the configured host
     * so LAN / portable / containerized FTP servers work cleanly behind NAT.
     */
    private class LanSafeNatResolver(private val fallbackHost: String) : FTPClient.HostnameResolver {
        override fun resolve(hostname: String?): String {
            val trimmed = hostname?.trim().orEmpty()
            return if (
                trimmed.isEmpty() ||
                trimmed == "0.0.0.0" ||
                trimmed == "127.0.0.1" ||
                trimmed == "::" ||
                trimmed == "::1"
            ) {
                fallbackHost
            } else {
                trimmed
            }
        }
    }

    /**
     * Trust-On-First-Use (TOFU) X.509 certificate verifier for FTPS servers.
     * - When [expectedFingerprint] is already pinned, requires exact SHA-256 leaf cert match.
     * - On first connection ([expectedFingerprint] empty), validates basic cert chain structure
     *   and records the leaf certificate SHA-256 fingerprint for future verification.
     */
    internal class TofuX509TrustManager(
        private val expectedFingerprint: String,
        private val onFirstSeen: (String) -> Unit,
        private val onMismatch: (String) -> Unit,
    ) : X509TrustManager {
        private val platformTrustManager: X509TrustManager? = runCatching {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as KeyStore?)
            tmf.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
        }.getOrNull()

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            if (chain.isNullOrEmpty()) {
                throw CertificateException("FTPS 服务器未提供有效的 TLS 证书")
            }
            val leaf = chain[0]
            val actualFp = computeCertSha256Fingerprint(leaf.encoded)
            if (expectedFingerprint.isEmpty()) {
                // Record first-seen certificate fingerprint (supports both CA-signed and self-signed LAN certs)
                onFirstSeen(actualFp)
                return
            }
            if (expectedFingerprint.equals(actualFp, ignoreCase = true)) {
                return
            }
            val msg = "FTPS 服务器 TLS 证书指纹不匹配（可能存在中间人风险或服务器已更换证书）。\n" +
                "已信任: $expectedFingerprint\n当前服务器: $actualFp"
            onMismatch(msg)
            throw CertificateException(msg)
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> =
            platformTrustManager?.acceptedIssuers ?: emptyArray()
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val IO_TIMEOUT_MS = 20_000
        private const val DATA_TIMEOUT_MS = 25_000
        private const val ENOENT = 2
        private const val EIO = 5
        private const val EACCES = 13
        private const val EXDEV = 18
        private const val EINVAL = 22
        private const val ENOSPC = 28

        private val mfmtFormatter = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue(): SimpleDateFormat =
                SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
        }

        fun computeCertSha256Fingerprint(certDerBytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(certDerBytes)
            val b64 = Base64.getEncoder().withoutPadding().encodeToString(digest)
            return "SHA256:$b64"
        }
    }
}
