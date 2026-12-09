package io.github.eltancex.ftsfilemanager.privileged

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import io.github.eltancex.ftsfilemanager.BuildConfig
import io.github.eltancex.ftsfilemanager.ipc.IPrivilegedFsService
import io.github.eltancex.ftsfilemanager.nativebridge.NativeDirListResult
import io.github.eltancex.ftsfilemanager.nativebridge.NativeMountSpace
import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import io.github.eltancex.ftsfilemanager.nativebridge.NativeSearchResult
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class ConnectionPhase(val label: String) {
    DISCONNECTED("未连接"),
    CONNECTING("连接中..."),
    CONNECTED("已连接"),
    UNAVAILABLE("不可用"),
    PERMISSION_REQUIRED("需要授权"),
    ERROR("连接失败"),
}

data class PrivilegedEndpointState(
    val phase: ConnectionPhase = ConnectionPhase.DISCONNECTED,
    val uid: Int? = null,
    val pid: Int? = null,
    val mountNamespace: String? = null,
    val selinuxLabel: String? = null,
    val mounts: List<MountPointEntry> = emptyList(),
    val message: String? = null,
) {
    val isConnected: Boolean get() = phase == ConnectionPhase.CONNECTED
}

data class PrivilegedConnectionsState(
    val root: PrivilegedEndpointState = PrivilegedEndpointState(),
    val shizuku: PrivilegedEndpointState = PrivilegedEndpointState(),
)

class PrivilegedBackendManager(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val lock = Any()

    private var rootConnection: ManagedConnection? = null
    private var shizukuConnection: ManagedConnection? = null
    private var shizukuArgs: Shizuku.UserServiceArgs? = null

    private val _state = MutableStateFlow(PrivilegedConnectionsState())
    val state: StateFlow<PrivilegedConnectionsState> = _state.asStateFlow()

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_PERMISSION_REQ_CODE) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                connectShizuku()
            } else {
                _state.update {
                    it.copy(
                        shizuku = PrivilegedEndpointState(
                            phase = ConnectionPhase.PERMISSION_REQUIRED,
                            message = "Shizuku 授权被拒绝",
                        ),
                    )
                }
            }
        }
    }

    init {
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermissionListener) }
        refreshShizukuAvailability()
    }

    private inner class ManagedConnection(
        val isRoot: Boolean,
    ) : ServiceConnection {
        val future = CompletableFuture<IPrivilegedFsService>()
        @Volatile var bound = false
        @Volatile var remote: IPrivilegedFsService? = null

        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service == null) {
                onConnectionLost(this, "服务返回空 Binder")
                return
            }
            val iface = IPrivilegedFsService.Stub.asInterface(service)
            synchronized(lock) {
                val active = if (isRoot) rootConnection else shizukuConnection
                if (active !== this) {
                    mainHandler.post { unbindConnection(this) }
                    return
                }
                bound = true
                remote = iface
                future.complete(iface)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            onConnectionLost(this, if (isRoot) "Root 服务已断开" else "Shizuku 服务已断开")
        }

        override fun onBindingDied(name: ComponentName?) {
            onConnectionLost(this, if (isRoot) "Root 进程已退出" else "Shizuku 进程已退出")
        }

        override fun onNullBinding(name: ComponentName?) {
            onConnectionLost(this, if (isRoot) "Root 绑定失败" else "Shizuku 绑定失败")
        }
    }

    fun refreshShizukuAvailability() {
        val current = _state.value.shizuku
        if (current.isConnected || current.phase == ConnectionPhase.CONNECTING) return
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) {
            _state.update {
                it.copy(shizuku = PrivilegedEndpointState(phase = ConnectionPhase.UNAVAILABLE, message = "未检测到运行中的 Shizuku 服务"))
            }
            return
        }
        val granted = runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        _state.update {
            it.copy(
                shizuku = PrivilegedEndpointState(
                    phase = if (granted) ConnectionPhase.DISCONNECTED else ConnectionPhase.PERMISSION_REQUIRED,
                    message = if (granted) "Shizuku 就绪，可点击连接" else "Shizuku 已运行，需授权后连接",
                ),
            )
        }
    }

    fun connectRoot() {
        val conn = synchronized(lock) {
            if (rootConnection != null) return
            ManagedConnection(isRoot = true).also { rootConnection = it }
        }
        _state.update {
            it.copy(root = PrivilegedEndpointState(phase = ConnectionPhase.CONNECTING, message = "正在请求 Root 授权并启动服务..."))
        }
        executor.execute {
            try {
                if (!Shell.getShell().isRoot) {
                    throw IllegalStateException("Root 授权被拒绝或未检测到 su（请在 KernelSU/Magisk 中授予本应用权限）")
                }
                mainHandler.post {
                    synchronized(lock) {
                        if (rootConnection !== conn) return@post
                        try {
                            conn.bound = true
                            RootService.bind(Intent(appContext, RootFsService::class.java), conn)
                        } catch (err: Exception) {
                            conn.future.completeExceptionally(err)
                        }
                    }
                }
                val remote = conn.future.get(20, TimeUnit.SECONDS)
                val info = remote.inspect()
                val uid = info.getInt("uid", -1)
                check(uid == 0) { "Root 服务未运行在 uid=0 (实际 uid=$uid)" }
                val mounts = MountInfoParser.parseMountInfo(info.getString("mountinfo").orEmpty())
                synchronized(lock) {
                    if (rootConnection !== conn) return@execute
                    _state.update {
                        it.copy(
                            root = PrivilegedEndpointState(
                                phase = ConnectionPhase.CONNECTED,
                                uid = uid,
                                pid = info.getInt("pid", -1),
                                mountNamespace = info.getString("namespace"),
                                selinuxLabel = info.getString("selinux"),
                                mounts = mounts,
                                message = "Root 已连接 (uid=0, ${mounts.size} 个挂载点)",
                            ),
                        )
                    }
                }
            } catch (err: Exception) {
                Log.w(TAG, "Root connect failed", err)
                synchronized(lock) {
                    if (rootConnection === conn) {
                        rootConnection = null
                        _state.update {
                            it.copy(
                                root = PrivilegedEndpointState(
                                    phase = ConnectionPhase.ERROR,
                                    message = err.message ?: "Root 服务启动失败",
                                ),
                            )
                        }
                    }
                }
                mainHandler.post { unbindConnection(conn) }
                closeRootShell()
            }
        }
    }

    fun disconnectRoot() {
        val previous = synchronized(lock) {
            val cur = rootConnection
            rootConnection = null
            cur?.future?.completeExceptionally(IllegalStateException("Root 已手动断开"))
            cur
        }
        _state.update { it.copy(root = PrivilegedEndpointState(phase = ConnectionPhase.DISCONNECTED, message = "Root 已断开")) }
        if (previous != null) {
            mainHandler.post { unbindConnection(previous) }
            executor.execute { closeRootShell() }
        }
    }

    fun connectShizuku() {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) {
            _state.update {
                it.copy(shizuku = PrivilegedEndpointState(phase = ConnectionPhase.UNAVAILABLE, message = "Shizuku 未启动或未安装"))
            }
            return
        }
        if (Shizuku.isPreV11()) {
            _state.update {
                it.copy(shizuku = PrivilegedEndpointState(phase = ConnectionPhase.UNAVAILABLE, message = "需要 Shizuku v11 以上版本"))
            }
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            _state.update {
                it.copy(shizuku = PrivilegedEndpointState(phase = ConnectionPhase.PERMISSION_REQUIRED, message = "正在请求 Shizuku 授权..."))
            }
            runCatching { Shizuku.requestPermission(SHIZUKU_PERMISSION_REQ_CODE) }
            return
        }

        val conn = synchronized(lock) {
            if (shizukuConnection != null) return
            ManagedConnection(isRoot = false).also { shizukuConnection = it }
        }
        _state.update {
            it.copy(shizuku = PrivilegedEndpointState(phase = ConnectionPhase.CONNECTING, message = "正在启动 Shizuku UserService..."))
        }

        executor.execute {
            try {
                val args = Shizuku.UserServiceArgs(
                    ComponentName(appContext.packageName, ShizukuFsService::class.java.name),
                )
                    .daemon(false)
                    .processNameSuffix("shizuku_fs")
                    .debuggable(BuildConfig.DEBUG)
                    .version(BuildConfig.VERSION_CODE)
                shizukuArgs = args

                mainHandler.post {
                    synchronized(lock) {
                        if (shizukuConnection !== conn) return@post
                        try {
                            conn.bound = true
                            Shizuku.bindUserService(args, conn)
                        } catch (err: Exception) {
                            conn.future.completeExceptionally(err)
                        }
                    }
                }
                val remote = conn.future.get(15, TimeUnit.SECONDS)
                val info = remote.inspect()
                val uid = info.getInt("uid", -1)
                val mounts = MountInfoParser.parseMountInfo(info.getString("mountinfo").orEmpty())
                synchronized(lock) {
                    if (shizukuConnection !== conn) return@execute
                    _state.update {
                        it.copy(
                            shizuku = PrivilegedEndpointState(
                                phase = ConnectionPhase.CONNECTED,
                                uid = uid,
                                pid = info.getInt("pid", -1),
                                mountNamespace = info.getString("namespace"),
                                selinuxLabel = info.getString("selinux"),
                                mounts = mounts,
                                message = "Shizuku 已连接 (uid=$uid)",
                            ),
                        )
                    }
                }
            } catch (err: Exception) {
                Log.w(TAG, "Shizuku connect failed", err)
                synchronized(lock) {
                    if (shizukuConnection === conn) {
                        shizukuConnection = null
                        _state.update {
                            it.copy(
                                shizuku = PrivilegedEndpointState(
                                    phase = ConnectionPhase.ERROR,
                                    message = err.message ?: "Shizuku UserService 启动失败",
                                ),
                            )
                        }
                    }
                }
                mainHandler.post { unbindConnection(conn) }
            }
        }
    }

    fun disconnectShizuku() {
        val previous = synchronized(lock) {
            val cur = shizukuConnection
            shizukuConnection = null
            cur?.future?.completeExceptionally(IllegalStateException("Shizuku 已断开"))
            cur
        }
        _state.update { it.copy(shizuku = PrivilegedEndpointState(phase = ConnectionPhase.DISCONNECTED, message = "Shizuku 已断开")) }
        if (previous != null) {
            mainHandler.post { unbindConnection(previous) }
        }
    }

    fun serviceFor(backend: AccessBackend): IPrivilegedFsService? = synchronized(lock) {
        val conn = when (backend) {
            AccessBackend.ROOT -> rootConnection
            AccessBackend.SHIZUKU -> shizukuConnection
            AccessBackend.ORDINARY, AccessBackend.SMB, AccessBackend.SFTP, AccessBackend.FTP, AccessBackend.FTPS -> return null
        }
        val remote = conn?.remote ?: return null
        if (!remote.asBinder().isBinderAlive) return null
        remote
    }

    fun listDirectoryViaService(
        service: IPrivilegedFsService,
        path: String,
        isReadOnlyMount: Boolean,
        maxEntries: Int = 200_000,
    ): NativeDirListResult {
        val pipe = ParcelFileDescriptor.createPipe()
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        return try {
            writeEnd.use { w ->
                service.listDirectoryToPipe(path, maxEntries, w)
            }
            val bytes = ParcelFileDescriptor.AutoCloseInputStream(readEnd).use { input ->
                val baos = ByteArrayOutputStream(8192)
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    baos.write(buf, 0, n)
                }
                baos.toByteArray()
            }
            NativePosixFs.decodeFts1Packet(path, bytes, isReadOnlyMount)
        } catch (err: Exception) {
            Log.w(TAG, "Pipe directory list failed for $path", err)
            runCatching { readEnd.close() }
            runCatching { writeEnd.close() }
            NativeDirListResult(errnoCode = -2, entries = emptyList())
        }
    }

    fun statMountViaService(service: IPrivilegedFsService, path: String): NativeMountSpace {
        val raw = runCatching { service.statMountAndSpace(path) }.getOrNull()
            ?: return NativeMountSpace(-1, false, -1L, -1L)
        if (raw.size < 4) return NativeMountSpace(-1, false, -1L, -1L)
        return NativeMountSpace(
            errnoCode = raw[0].toInt(),
            isReadOnly = raw[1] != 0L,
            totalBytes = raw[2],
            availableBytes = raw[3],
        )
    }

    fun searchDirectoryViaService(
        service: IPrivilegedFsService,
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
    ): NativeSearchResult {
        val pipe = ParcelFileDescriptor.createPipe()
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        return try {
            writeEnd.use { w ->
                service.searchDirectoryToPipe(
                    rootPath,
                    query,
                    matchMode,
                    caseSensitive,
                    includeHidden,
                    kindFilter,
                    minSizeBytes,
                    maxSizeBytes,
                    maxDepth,
                    maxResults,
                    searchId,
                    w,
                )
            }
            val bytes = ParcelFileDescriptor.AutoCloseInputStream(readEnd).use { input ->
                val baos = ByteArrayOutputStream(8192)
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    baos.write(buf, 0, n)
                }
                baos.toByteArray()
            }
            NativePosixFs.decodeFts2SearchPacket(bytes)
        } catch (err: Exception) {
            Log.w(TAG, "Pipe directory search failed for $rootPath", err)
            runCatching { readEnd.close() }
            runCatching { writeEnd.close() }
            NativeSearchResult(-2, emptyList(), 0, 0L, truncated = false, cancelled = false)
        }
    }

    fun installApkViaBackend(
        backend: AccessBackend,
        apkPath: String,
        options: ApkInstallOptions,
        onProgress: (ApkInstallProgress) -> Unit,
    ): ApkInstallResult {
        val service = serviceFor(backend)
            ?: return ApkInstallResult(
                success = false,
                exitCode = -2,
                summary = "尚未连接 ${backend.displayLabel}，请先显式连接后重试",
                rawOutput = "",
            )
        val pipe = ParcelFileDescriptor.createPipe()
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        var state = ApkInstallProgress(stage = ApkInstallStage.PREPARING)
        onProgress(state)
        return try {
            writeEnd.use { w ->
                service.installApkToPipe(
                    apkPath,
                    options.replaceExisting,
                    options.allowTest,
                    options.allowDowngrade,
                    options.grantPermissions,
                    w,
                )
            }
            ParcelFileDescriptor.AutoCloseInputStream(readEnd).bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    state = PrivilegedApkInstaller.reducePipeLine(state, line)
                    onProgress(state)
                }
            }
            state.result ?: ApkInstallResult(
                success = false,
                exitCode = -2,
                summary = "特权安装管道意外中断，未收到安装结果",
                rawOutput = state.logLines.joinToString("\n"),
            )
        } catch (err: Exception) {
            Log.w(TAG, "Privileged APK install failed for $apkPath via $backend", err)
            runCatching { readEnd.close() }
            runCatching { writeEnd.close() }
            ApkInstallResult(
                success = false,
                exitCode = -2,
                summary = err.message ?: "特权安装通道调用失败",
                rawOutput = state.logLines.joinToString("\n"),
            )
        }
    }

    private fun onConnectionLost(conn: ManagedConnection, reason: String) {
        conn.bound = false
        synchronized(lock) {
            if (conn.isRoot) {
                if (rootConnection !== conn) return
                rootConnection = null
                _state.update {
                    it.copy(root = PrivilegedEndpointState(phase = ConnectionPhase.DISCONNECTED, message = reason))
                }
            } else {
                if (shizukuConnection !== conn) return
                shizukuConnection = null
                _state.update {
                    it.copy(shizuku = PrivilegedEndpointState(phase = ConnectionPhase.DISCONNECTED, message = reason))
                }
            }
            conn.future.completeExceptionally(IllegalStateException(reason))
        }
    }

    private fun unbindConnection(conn: ManagedConnection) {
        if (!conn.bound) return
        conn.bound = false
        if (conn.isRoot) {
            runCatching { RootService.unbind(conn) }
        } else {
            val args = shizukuArgs
            if (args != null) {
                runCatching { Shizuku.unbindUserService(args, conn, true) }
            }
        }
    }

    private fun closeRootShell() {
        runCatching { Shell.getCachedShell()?.close() }
    }

    companion object {
        private const val TAG = "FtsPrivileged"
        private const val SHIZUKU_PERMISSION_REQ_CODE = 4001

        @Volatile
        private var sharedInstance: PrivilegedBackendManager? = null

        init {
            Shell.setDefaultBuilder(
                Shell.Builder.create()
                    .setFlags(Shell.FLAG_MOUNT_MASTER)
                    .setTimeout(15),
            )
        }

        fun getShared(context: Context): PrivilegedBackendManager {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: PrivilegedBackendManager(context.applicationContext).also {
                    sharedInstance = it
                }
            }
        }
    }
}
