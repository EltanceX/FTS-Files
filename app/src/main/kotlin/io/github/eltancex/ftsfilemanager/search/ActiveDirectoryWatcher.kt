package io.github.eltancex.ftsfilemanager.search

import io.github.eltancex.ftsfilemanager.nativebridge.NativePosixFs
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight active-directory Linux inotify watcher backed by C++ eventfd wakeup.
 * Watches a single directory at a time, debounces rapid write bursts, and releases
 * the watch immediately when switching directories or pausing the Activity.
 */
class ActiveDirectoryWatcher(
    private val debounceMs: Long = 260L,
    private val onDirectoryMutated: (String) -> Unit,
) {
    private val lock = Any()
    private var watchedPath: String? = null
    private val activeHandleId = AtomicLong(0L)
    private var workerThread: Thread? = null
    private val running = AtomicBoolean(false)

    fun watch(path: String?) {
        synchronized(lock) {
            if (path == watchedPath && running.get()) return
            stopLocked()
            if (path.isNullOrBlank() || !NativePosixFs.isNativeLoaded) {
                watchedPath = null
                return
            }
            val handle = NativePosixFs.createDirWatcher(path)
            if (handle <= 0L) {
                watchedPath = null
                return
            }
            watchedPath = path
            activeHandleId.set(handle)
            running.set(true)
            val thread = Thread(
                {
                    var lastEmitMs = 0L
                    var pendingEmit = false
                    while (running.get() && activeHandleId.get() == handle) {
                        val rc = NativePosixFs.pollDirWatcher(handle, if (pendingEmit) 120 else 1500)
                        if (rc < 0) {
                            if (rc == -2 && running.get()) {
                                onDirectoryMutated(path)
                            }
                            break
                        }
                        val now = System.currentTimeMillis()
                        if (rc > 0) {
                            pendingEmit = true
                        }
                        if (pendingEmit && now - lastEmitMs >= debounceMs) {
                            pendingEmit = false
                            lastEmitMs = now
                            if (running.get() && activeHandleId.get() == handle) {
                                onDirectoryMutated(path)
                            }
                        }
                    }
                },
                "fts-inotify-watcher",
            ).apply { isDaemon = true }
            workerThread = thread
            thread.start()
        }
    }

    fun stop() {
        synchronized(lock) {
            stopLocked()
            watchedPath = null
        }
    }

    private fun stopLocked() {
        running.set(false)
        val prevHandle = activeHandleId.getAndSet(0L)
        if (prevHandle > 0L) {
            NativePosixFs.closeDirWatcher(prevHandle)
        }
        workerThread = null
    }
}
