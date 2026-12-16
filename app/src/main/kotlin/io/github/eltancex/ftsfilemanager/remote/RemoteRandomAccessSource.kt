package io.github.eltancex.ftsfilemanager.remote

import java.io.Closeable
import java.io.IOException

/**
 * Random-access read-only byte source backed by a remote VFS connection (SMB / SFTP).
 *
 * Implementations may hold a dedicated protocol file handle or stream channel and must release it
 * cleanly in [close].
 */
interface RemoteRandomAccessSource : Closeable {
    /** Total file length in bytes (must be >= 0). */
    val sizeBytes: Long

    /**
     * Reads up to [length] bytes starting at [fileOffset] into [buffer] starting at [bufferOffset].
     * Returns the number of bytes read (> 0), or -1 if [fileOffset] is at or past EOF.
     */
    @Throws(IOException::class)
    fun readAt(fileOffset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int
}

/**
 * Thread-safe fixed-block LRU read-ahead wrapper around a [RemoteRandomAccessSource].
 *
 * Keeps a bounded in-memory block cache (default 4 × 512 KiB = 2 MiB) so external players,
 * ExoPlayer, and PdfRenderer can read headers/trailers (`moov`, PDF `xref`) and stream sequentially
 * over LAN SMB/SFTP with minimal round-trips and zero local disk copy.
 */
class BufferedRemoteRandomAccessReader(
    private val source: RemoteRandomAccessSource,
    private val blockSize: Int = DEFAULT_BLOCK_SIZE,
    private val maxCachedBlocks: Int = DEFAULT_MAX_CACHED_BLOCKS,
) : Closeable {
    private val lock = Any()
    private val blockCache = LinkedHashMap<Long, ByteArray>(maxCachedBlocks + 1, 0.75f, true)
    private var closed = false

    val sizeBytes: Long
        get() = source.sizeBytes

    /**
     * Reads up to [length] bytes starting at [offset] into [dest] at [destOffset].
     * Returns the exact number of bytes copied, or 0 at EOF (matching Android
     * `ProxyFileDescriptorCallback.onRead` semantics).
     */
    @Throws(IOException::class)
    fun readAt(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int {
        if (length <= 0 || offset < 0L) return 0
        val totalSize = sizeBytes
        if (offset >= totalSize) return 0
        val targetCount = minOf(length.toLong(), totalSize - offset).toInt()
        if (targetCount <= 0) return 0

        synchronized(lock) {
            if (closed) throw IOException("远程流已关闭")
            var copied = 0
            while (copied < targetCount) {
                val pos = offset + copied
                val blockIdx = pos / blockSize
                val inBlockOffset = (pos % blockSize).toInt()
                val block = loadBlockLocked(blockIdx)
                if (inBlockOffset >= block.size) break
                val chunk = minOf(targetCount - copied, block.size - inBlockOffset)
                System.arraycopy(block, inBlockOffset, dest, destOffset + copied, chunk)
                copied += chunk
            }
            return copied
        }
    }

    private fun loadBlockLocked(blockIdx: Long): ByteArray {
        blockCache[blockIdx]?.let { return it }

        val blockStart = blockIdx * blockSize.toLong()
        val expectedLen = minOf(blockSize.toLong(), (sizeBytes - blockStart).coerceAtLeast(0L)).toInt()
        if (expectedLen <= 0) return EMPTY_BYTES

        val buf = ByteArray(expectedLen)
        var filled = 0
        while (filled < expectedLen) {
            val n = source.readAt(blockStart + filled, buf, filled, expectedLen - filled)
            if (n <= 0) break
            filled += n
        }
        val exact = if (filled == expectedLen) buf else buf.copyOf(filled)
        if (exact.isNotEmpty()) {
            blockCache[blockIdx] = exact
            while (blockCache.size > maxCachedBlocks) {
                val oldestKey = blockCache.entries.firstOrNull()?.key ?: break
                blockCache.remove(oldestKey)
            }
        }
        return exact
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            blockCache.clear()
        }
        runCatching { source.close() }
    }

    companion object {
        const val DEFAULT_BLOCK_SIZE: Int = 512 * 1024 // 512 KiB
        const val DEFAULT_MAX_CACHED_BLOCKS: Int = 4   // 2 MiB max RAM per active stream
        private val EMPTY_BYTES = ByteArray(0)
    }
}
