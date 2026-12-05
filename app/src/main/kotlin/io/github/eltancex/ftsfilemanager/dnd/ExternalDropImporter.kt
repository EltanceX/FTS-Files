package io.github.eltancex.ftsfilemanager.dnd

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.view.DragAndDropPermissions
import android.view.DragEvent
import android.webkit.MimeTypeMap
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExternalImportResult(
    val importedPaths: List<String>,
    val failedCount: Int,
    val firstError: String? = null,
)

object ExternalDropImporter {
    private const val COPY_BUF_BYTES = 64 * 1024

    fun sanitizeFileName(raw: String, fallbackBase: String = "dropped_file"): String {
        val cleaned = raw
            .replace('\\', '_')
            .replace('/', '_')
            .replace('\u0000', '_')
            .trim()
            .trim('.')
        return if (cleaned.isBlank()) fallbackBase else cleaned.take(180)
    }

    fun resolveNonCollidingPath(
        targetDirPath: String,
        desiredName: String,
        exists: (String) -> Boolean,
    ): String {
        val clean = sanitizeFileName(desiredName)
        fun joinChild(name: String): String = if (targetDirPath.startsWith("/")) {
            PathFormat.childPath(targetDirPath, name)
        } else {
            java.io.File(targetDirPath, name).path
        }
        val initial = joinChild(clean)
        if (!exists(initial)) return initial

        val dot = clean.lastIndexOf('.')
        val (stem, ext) = if (dot > 0 && dot < clean.lastIndex) {
            clean.substring(0, dot) to clean.substring(dot)
        } else {
            clean to ""
        }
        var idx = 1
        while (idx < 10_000) {
            val candidate = joinChild("$stem ($idx)$ext")
            if (!exists(candidate)) return candidate
            idx++
        }
        return joinChild("${stem}_${System.currentTimeMillis()}$ext")
    }

    fun acquirePermissionsSync(activity: Activity?, dragEvent: DragEvent): DragAndDropPermissions? =
        runCatching { activity?.requestDragAndDropPermissions(dragEvent) }.getOrNull()

    fun importExternalUris(
        context: Context,
        permissions: DragAndDropPermissions?,
        uris: List<Uri>,
        targetDirPath: String,
        ops: PosixOpsAdapter,
    ): ExternalImportResult {
        val imported = mutableListOf<String>()
        var failed = 0
        var firstErr: String? = null
        val buf = ByteArray(COPY_BUF_BYTES)

        try {
            val resolver = context.contentResolver
            for ((index, uri) in uris.withIndex()) {
                try {
                    val displayName = resolveDisplayName(context, uri, index)
                    val destPath = resolveNonCollidingPath(targetDirPath, displayName) { path ->
                        ops.existsNoFollow(path)
                    }
                    val input = resolver.openInputStream(uri)
                        ?: throw IOException("无法打开外部数据源: $uri")
                    input.use { src ->
                        ops.openOutputStream(destPath).use { dst ->
                            while (true) {
                                val read = src.read(buf)
                                if (read <= 0) break
                                dst.write(buf, 0, read)
                            }
                            dst.flush()
                        }
                    }
                    imported += destPath
                } catch (err: Throwable) {
                    failed++
                    if (firstErr == null) firstErr = err.message ?: err.javaClass.simpleName
                }
            }
        } finally {
            runCatching { permissions?.release() }
        }
        return ExternalImportResult(importedPaths = imported, failedCount = failed, firstError = firstErr)
    }

    fun importPlainText(
        text: String,
        targetDirPath: String,
        ops: PosixOpsAdapter,
    ): Result<String> = runCatching {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val destPath = resolveNonCollidingPath(targetDirPath, "dropped_text_$stamp.txt") { path ->
            ops.existsNoFollow(path)
        }
        ops.openOutputStream(destPath).use { out ->
            out.write(text.toByteArray(StandardCharsets.UTF_8))
            out.flush()
        }
        destPath
    }

    private fun resolveDisplayName(context: Context, uri: Uri, index: Int): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)
                    if (!name.isNullOrBlank()) return sanitizeFileName(name)
                }
            }
        }
        val segment = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')
        if (!segment.isNullOrBlank()) {
            return sanitizeFileName(segment)
        }
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        val base = "dropped_${index + 1}"
        return if (!ext.isNullOrBlank()) "$base.$ext" else base
    }
}
