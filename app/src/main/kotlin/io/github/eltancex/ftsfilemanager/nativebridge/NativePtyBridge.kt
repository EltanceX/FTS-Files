package io.github.eltancex.ftsfilemanager.nativebridge

import android.os.ParcelFileDescriptor

data class SpawnedPtyHandle(
    val masterPfd: ParcelFileDescriptor,
    val childPid: Int,
)

/**
 * Low-level POSIX PTY JNI bridge backed by `pty_session.cpp` in `libfts_native_core.so` (16 KB aligned).
 */
object NativePtyBridge {
    const val PROCESS_STILL_RUNNING = -1000

    val isNativeLoaded: Boolean by lazy {
        runCatching {
            System.loadLibrary("fts_native_core")
            true
        }.getOrDefault(false)
    }

    fun spawnPty(
        cwd: String,
        shellPath: String = "/system/bin/sh",
        termEnv: String = "xterm-256color",
        cols: Int = 80,
        rows: Int = 24,
    ): Result<SpawnedPtyHandle> = runCatching {
        check(isNativeLoaded) { "原生 PTY 库 (libfts_native_core.so) 未加载" }
        val raw = nativeSpawnPty(cwd, shellPath, termEnv, cols, rows)
            ?: error("无法分配 PTY 结果数组")
        val masterFd = raw[0]
        val childPid = raw[1]
        val errnoCode = raw[2]
        if (masterFd < 0 || childPid <= 0) {
            error("创建本地 PTY 失败 (errno=$errnoCode)")
        }
        val pfd = ParcelFileDescriptor.adoptFd(masterFd)
        SpawnedPtyHandle(masterPfd = pfd, childPid = childPid)
    }

    fun resizePty(masterFd: Int, cols: Int, rows: Int): Int {
        if (!isNativeLoaded || masterFd < 0) return -1
        return nativeResizePty(masterFd, cols, rows)
    }

    fun waitProcessNoHang(childPid: Int): Int {
        if (!isNativeLoaded || childPid <= 0) return -1
        return nativeWaitProcessNoHang(childPid)
    }

    fun terminateProcess(childPid: Int): Int {
        if (!isNativeLoaded || childPid <= 0) return 0
        return nativeTerminateProcess(childPid)
    }

    private external fun nativeSpawnPty(
        cwd: String,
        shellPath: String,
        termEnv: String,
        cols: Int,
        rows: Int,
    ): IntArray?

    private external fun nativeResizePty(masterFd: Int, cols: Int, rows: Int): Int
    private external fun nativeWaitProcessNoHang(childPid: Int): Int
    private external fun nativeTerminateProcess(childPid: Int): Int
}
