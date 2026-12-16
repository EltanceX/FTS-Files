package io.github.eltancex.ftsfilemanager.remote

import android.content.Context
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates active SMB2/3 and SFTP connections, profile persistence, live connection states,
 * and bounded temporary caching for opening remote files in external Android apps.
 */
class RemoteConnectionManager(
    val profileRepository: RemoteProfileRepository,
    private val cacheRootDir: File,
) {
    private val drivers = ConcurrentHashMap<String, RemoteVfsDriver>()
    private val driverLock = Any()

    private val _connectionStates = MutableStateFlow<Map<String, RemoteConnectionState>>(emptyMap())
    val connectionStates: StateFlow<Map<String, RemoteConnectionState>> = _connectionStates.asStateFlow()

    val profiles: StateFlow<List<RemoteProfile>>
        get() = profileRepository.profiles

    fun findProfile(profileId: String): RemoteProfile? = profileRepository.findById(profileId)

    fun saveProfile(profile: RemoteProfile): RemoteProfile {
        disconnect(profile.id)
        return profileRepository.upsert(profile)
    }

    fun deleteProfile(profileId: String) {
        disconnect(profileId)
        profileRepository.delete(profileId)
        _connectionStates.update { it - profileId }
    }

    fun disconnect(profileId: String) {
        val removed = synchronized(driverLock) { drivers.remove(profileId) }
        runCatching { removed?.close() }
        updateState(profileId, RemoteConnectionPhase.DISCONNECTED, null)
    }

    fun disconnectAll() {
        val all = synchronized(driverLock) {
            val copy = drivers.values.toList()
            drivers.clear()
            copy
        }
        all.forEach { runCatching { it.close() } }
        _connectionStates.value = emptyMap()
    }

    fun isConnected(profileId: String): Boolean =
        drivers[profileId]?.isConnected() == true

    /**
     * Resolves an active [RemoteVfsDriver] for [profileId], connecting lazily on the calling IO thread.
     */
    fun getOrConnectDriver(profileId: String): RemoteVfsDriver {
        val profile = profileRepository.findById(profileId)
            ?: throw IOException("未找到对应的网络驱动器配置 (id=$profileId)")
        val existing = drivers[profileId]
        if (existing != null && existing.isConnected()) {
            return existing
        }
        updateState(profileId, RemoteConnectionPhase.CONNECTING, "正在连接 ${profile.host}…")
        return try {
            val driver = createAndConnectDriver(profile)
            synchronized(driverLock) {
                drivers.put(profileId, driver)?.let { old -> runCatching { old.close() } }
            }
            updateState(profileId, RemoteConnectionPhase.CONNECTED, "已连接 ${profile.displayName}")
            driver
        } catch (err: Exception) {
            updateState(profileId, RemoteConnectionPhase.ERROR, err.message ?: "连接失败")
            throw err
        }
    }

    fun getOrConnectDriverForPath(remotePath: String): RemoteVfsDriver {
        val profileId = PathFormat.remoteProfileId(remotePath)
            ?: throw IOException("无法解析远程路径中的连接 ID: $remotePath")
        return getOrConnectDriver(profileId)
    }

    fun openRandomAccess(remotePath: String): RemoteRandomAccessSource? {
        val driver = getOrConnectDriverForPath(remotePath)
        return driver.openRandomAccess(remotePath)
    }

    fun openSshShell(
        profileId: String,
        initialRemoteDir: String?,
        cols: Int,
        rows: Int,
    ): SshShellHandle {
        val driver = getOrConnectDriver(profileId)
        val sftpDriver = driver as? SftpVfsDriver
            ?: throw IOException("仅 SFTP (SSH) 网络驱动器支持交互式 SSH 终端")
        return sftpDriver.openInteractiveShell(initialRemoteDir, cols, rows)
    }

    /**
     * Tests a candidate [RemoteProfile] without registering it in the active pool.
     */
    fun testConnection(profile: RemoteProfile): Result<String> = runCatching {
        val driver = createAndConnectDriver(profile, persistHostKey = false)
        try {
            val res = driver.listDirectory(profile.rootPath)
            if (res.errorMessage != null) {
                throw IOException(res.errorMessage)
            }
            if (profile.protocol == RemoteProtocol.SMB && profile.shareName.isBlank()) {
                "连接成功 · 发现 ${res.entries.size} 个共享文件夹"
            } else {
                "连接成功 · 根目录发现 ${res.entries.size} 个项目"
            }
        } finally {
            runCatching { driver.close() }
        }
    }

    /**
     * Downloads a remote file into a bounded local temporary cache so Android external apps can
     * open it safely via [io.github.eltancex.ftsfilemanager.open.SelectedDocumentsProvider].
     */
    fun stageRemoteFileToCache(
        remotePath: String,
        maxBytes: Long = MAX_SINGLE_STAGE_BYTES,
    ): Result<File> = runCatching {
        val driver = getOrConnectDriverForPath(remotePath)
        val stat = driver.stat(remotePath)
        if (!stat.exists || stat.isDirectory) {
            throw IOException("远程目标不存在或不是普通文件")
        }
        val size = stat.sizeBytes ?: 0L
        if (size > maxBytes) {
            throw IOException("远程文件超过外部打开临时缓存上限 (${PathFormat.formatBytes(maxBytes)})，请先复制到本机后再打开")
        }

        val stageDir = File(cacheRootDir, "fts_remote_open").apply { mkdirs() }
        pruneCacheDir(stageDir, MAX_TOTAL_CACHE_BYTES - size.coerceAtLeast(0L))

        val fileName = PathFormat.fileName(remotePath).replace(Regex("[/\\\\:*?\"<>|]"), "_")
        val keyHash = shortHash("$remotePath|${stat.modifiedEpochMs}|$size")
        val target = File(stageDir, "${keyHash}_$fileName")
        if (target.isFile && target.length() == size && size > 0L) {
            target.setLastModified(System.currentTimeMillis())
            return@runCatching target
        }

        val tmp = File(stageDir, ".part_${keyHash}_$fileName")
        var copied = 0L
        try {
            driver.openInputStream(remotePath).use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        copied += n
                        if (copied > maxBytes) {
                            throw IOException("远程文件超过外部打开临时缓存上限 (${PathFormat.formatBytes(maxBytes)})")
                        }
                        output.write(buf, 0, n)
                    }
                    output.flush()
                }
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            target
        } catch (err: Exception) {
            runCatching { tmp.delete() }
            throw err
        }
    }

    private fun createAndConnectDriver(
        profile: RemoteProfile,
        persistHostKey: Boolean = true,
    ): RemoteVfsDriver {
        val trustCallback: ((String) -> Unit)? = if (persistHostKey) {
            { fp -> profileRepository.updateTrustedHostKey(profile.id, fp) }
        } else {
            null
        }
        return when (profile.protocol) {
            RemoteProtocol.SMB -> SmbVfsDriver(profile).also { it.connect() }
            RemoteProtocol.SFTP -> SftpVfsDriver(
                profile = profile,
                onHostKeyTrusted = trustCallback,
            ).also { it.connect() }
            RemoteProtocol.FTP, RemoteProtocol.FTPS -> FtpVfsDriver(
                profile = profile,
                onCertificateTrusted = trustCallback,
            ).also { it.connect() }
        }
    }

    private fun updateState(profileId: String, phase: RemoteConnectionPhase, message: String?) {
        _connectionStates.update { cur ->
            cur + (profileId to RemoteConnectionState(profileId, phase, message))
        }
    }

    private fun pruneCacheDir(dir: File, budgetBytes: Long) {
        val files = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        val limit = budgetBytes.coerceAtLeast(16L * 1024L * 1024L)
        for (f in files) {
            if (total <= limit) break
            val len = f.length()
            if (f.delete()) total -= len
        }
    }

    private fun shortHash(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return digest.take(6).joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val MAX_SINGLE_STAGE_BYTES = 128L * 1024L * 1024L // 128 MiB
        private const val MAX_TOTAL_CACHE_BYTES = 256L * 1024L * 1024L // 256 MiB

        @Volatile
        private var sharedInstance: RemoteConnectionManager? = null

        fun getShared(context: Context): RemoteConnectionManager {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: RemoteConnectionManager(
                    profileRepository = RemoteProfileRepository.getShared(context),
                    cacheRootDir = context.applicationContext.cacheDir,
                ).also {
                    sharedInstance = it
                }
            }
        }
    }
}
