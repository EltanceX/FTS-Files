package io.github.eltancex.ftsfilemanager.player

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import io.github.eltancex.ftsfilemanager.open.RemoteStreamProvider
import io.github.eltancex.ftsfilemanager.privileged.PrivilegedBackendManager
import io.github.eltancex.ftsfilemanager.remote.RemoteConnectionManager
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.io.File
import java.io.FileInputStream
import java.util.Locale

data class VideoQuickMetadata(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val bitrateBps: Int? = null,
    val mimeType: String? = null,
) {
    fun formatCompactBadge(): String? =
        VideoMetadataFormatter.formatCompactBadge(durationMs, width, height)

    fun formatSummary(): String? =
        VideoMetadataFormatter.formatFullSummary(durationMs, width, height, bitrateBps, mimeType)
}

/**
 * Multi-backend video metadata & cover frame probe for the right-side details pane.
 *
 * - Ordinary: local path directly.
 * - Root / Shizuku: zero-copy [ParcelFileDescriptor] via privileged AIDL service.
 * - SMB / SFTP: zero-copy seekable [ParcelFileDescriptor] via [RemoteStreamProvider.openProxyDescriptor]
 *   so even multi-GB remote videos preview cover frames, duration, and resolution with 0 bytes copied.
 */
object VideoMetadataProbe {
    fun probeMetadata(
        context: Context,
        path: String,
        backend: AccessBackend,
        privilegedManager: PrivilegedBackendManager? = null,
        remoteManager: RemoteConnectionManager? = null,
    ): VideoQuickMetadata? {
        val retrieverMeta = withRetriever(context, path, backend, privilegedManager, remoteManager) { retriever ->
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            val (width, height) = if (rotation == 90 || rotation == 270) rawH to rawW else rawW to rawH
            val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                ?.toIntOrNull()?.takeIf { it > 0 }
            val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                ?.trim()?.takeIf { it.isNotEmpty() }
            if (durationMs <= 0L && (width <= 0 || height <= 0)) {
                null
            } else {
                VideoQuickMetadata(
                    durationMs = durationMs,
                    width = width,
                    height = height,
                    bitrateBps = bitrate,
                    mimeType = mime,
                )
            }
        }
        if (retrieverMeta != null && retrieverMeta.durationMs > 0L) {
            return retrieverMeta
        }

        // Sparse-PCR MPEG-TS fallback: Android MediaMetadataRetriever uses a small tail window
        // and often yields duration=0 for live-stream .ts/.m2ts recordings.
        val lower = path.lowercase(Locale.ROOT)
        val looksLikeTs = lower.endsWith(".ts") || lower.endsWith(".m2ts") ||
            retrieverMeta?.mimeType?.contains("mp2t", ignoreCase = true) == true
        if (!looksLikeTs) return retrieverMeta

        val tsProbe = probeMpegTsDuration(context, path, backend, privilegedManager, remoteManager)
            ?: return retrieverMeta
        return if (retrieverMeta != null) {
            retrieverMeta.copy(
                durationMs = tsProbe.durationMs,
                bitrateBps = retrieverMeta.bitrateBps ?: tsProbe.bitrateBps,
                mimeType = retrieverMeta.mimeType ?: "video/mp2t",
            )
        } else {
            VideoQuickMetadata(
                durationMs = tsProbe.durationMs,
                width = 0,
                height = 0,
                bitrateBps = tsProbe.bitrateBps,
                mimeType = "video/mp2t",
            )
        }
    }

    fun probeMpegTsDuration(
        context: Context,
        path: String,
        backend: AccessBackend,
        privilegedManager: PrivilegedBackendManager? = null,
        remoteManager: RemoteConnectionManager? = null,
    ): MpegTsProbeResult? {
        var pfd: ParcelFileDescriptor? = null
        return try {
            when {
                backend == AccessBackend.ORDINARY && !PathFormat.isRemotePath(path) -> {
                    MpegTsProbe.probeFile(File(path))
                }
                backend.isPrivileged -> {
                    pfd = privilegedManager?.serviceFor(backend)?.openFileRead(path)
                    val opened = pfd ?: return null
                    FileInputStream(opened.fileDescriptor).use { fis ->
                        MpegTsProbe.probeChannel(fis.channel)
                    }
                }
                backend == AccessBackend.SMB ||
                    backend == AccessBackend.SFTP ||
                    path.startsWith("smb://", ignoreCase = true) ||
                    path.startsWith("sftp://", ignoreCase = true) -> {
                    val rm = remoteManager ?: RemoteConnectionManager.getShared(context.applicationContext)
                    val opened = RemoteStreamProvider.openProxyDescriptor(
                        context = context.applicationContext,
                        remotePath = path,
                        remoteManager = rm,
                    )
                    pfd = opened
                    FileInputStream(opened.fileDescriptor).use { fis ->
                        MpegTsProbe.probeChannel(fis.channel)
                    }
                }
                else -> null
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { pfd?.close() }
        }
    }

    fun extractCoverFrame(
        context: Context,
        path: String,
        backend: AccessBackend,
        targetMaxWidthPx: Int,
        targetMaxHeightPx: Int = (targetMaxWidthPx * 9 / 16).coerceAtLeast(180),
        privilegedManager: PrivilegedBackendManager? = null,
        remoteManager: RemoteConnectionManager? = null,
    ): Bitmap? {
        return withRetriever(context, path, backend, privilegedManager, remoteManager) { retriever ->
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            // Pick a representative frame ~10% in (clamped to [1s, 8s]) to avoid all-black intro frames
            val sampleTimeUs = when {
                durationMs >= 15_000L -> minOf(durationMs / 10L, 8_000L) * 1000L
                durationMs >= 2_000L -> 1_000_000L
                else -> 0L
            }
            runCatching {
                retriever.getScaledFrameAtTime(
                    sampleTimeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    targetMaxWidthPx.coerceIn(120, 640),
                    targetMaxHeightPx.coerceIn(90, 480),
                )
            }.getOrNull()
                ?: runCatching {
                    retriever.getScaledFrameAtTime(
                        -1L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        targetMaxWidthPx.coerceIn(120, 640),
                        targetMaxHeightPx.coerceIn(90, 480),
                    )
                }.getOrNull()
                ?: runCatching {
                    retriever.getFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull()
        }
    }

    private inline fun <T> withRetriever(
        context: Context,
        path: String,
        backend: AccessBackend,
        privilegedManager: PrivilegedBackendManager?,
        remoteManager: RemoteConnectionManager?,
        block: (MediaMetadataRetriever) -> T?,
    ): T? {
        val retriever = MediaMetadataRetriever()
        var pfd: ParcelFileDescriptor? = null
        return try {
            val attached = when {
                backend == AccessBackend.ORDINARY && !PathFormat.isRemotePath(path) -> {
                    val f = File(path)
                    if (!f.isFile || !f.canRead()) {
                        false
                    } else {
                        retriever.setDataSource(path)
                        true
                    }
                }
                backend.isPrivileged -> {
                    val opened = privilegedManager?.serviceFor(backend)?.openFileRead(path)
                    pfd = opened
                    if (opened != null) {
                        retriever.setDataSource(opened.fileDescriptor)
                        true
                    } else {
                        false
                    }
                }
                backend == AccessBackend.SMB ||
                    backend == AccessBackend.SFTP ||
                    path.startsWith("smb://", ignoreCase = true) ||
                    path.startsWith("sftp://", ignoreCase = true) -> {
                    val rm = remoteManager ?: RemoteConnectionManager.getShared(context.applicationContext)
                    val opened = RemoteStreamProvider.openProxyDescriptor(
                        context = context.applicationContext,
                        remotePath = path,
                        remoteManager = rm,
                    )
                    pfd = opened
                    retriever.setDataSource(opened.fileDescriptor)
                    true
                }
                else -> false
            }
            if (!attached) null else block(retriever)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
            runCatching { pfd?.close() }
        }
    }
}
