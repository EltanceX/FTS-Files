package io.github.eltancex.ftsfilemanager.viewer

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily as AndroidFontFamily
import androidx.compose.ui.text.font.FontFamily
import io.github.eltancex.ftsfilemanager.jobs.DefaultPosixOpsAdapter
import io.github.eltancex.ftsfilemanager.jobs.PosixOpsAdapter
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Loaded font session owning a private temporary sfnt/TTC file under `cacheDir/fts_font_preview/`
 * so Ordinary / Root / Shizuku / SMB / SFTP / FTP fonts and WOFF/WOFF2 transcoded fonts can all
 * be rendered natively via Android API 29+ [Font.Builder] with full TTC face-index support.
 */
class FontLoadedSession(
    val inspectResult: FontInspectResult,
    private val tempSfntFile: File,
) : Closeable {
    private val faceCache = HashMap<Int, FontFamily>()

    @Synchronized
    fun fontFamilyForFace(faceIndex: Int): FontFamily {
        val safeIdx = faceIndex.coerceIn(0, (inspectResult.faces.size - 1).coerceAtLeast(0))
        faceCache[safeIdx]?.let { return it }

        val typeface = buildTypeface(tempSfntFile, safeIdx)
        val composeFamily = FontFamily(typeface)
        faceCache[safeIdx] = composeFamily
        return composeFamily
    }

    override fun close() {
        runCatching {
            if (tempSfntFile.exists()) {
                tempSfntFile.delete()
            }
        }
    }

    companion object {
        private fun buildTypeface(sfntFile: File, faceIndex: Int): Typeface {
            return runCatching {
                val builder = Font.Builder(sfntFile)
                if (faceIndex > 0) {
                    builder.setTtcIndex(faceIndex)
                }
                val font = builder.build()
                val family = AndroidFontFamily.Builder(font).build()
                Typeface.CustomFallbackBuilder(family)
                    .setSystemFallback("sans-serif")
                    .build()
            }.recoverCatching {
                // Fallback for edge-case single-face fonts with non-standard OS/2 flags
                Typeface.createFromFile(sfntFile)
            }.getOrElse { err ->
                throw IOException("Android 字体引擎无法渲染该字体: ${err.message}", err)
            }
        }
    }
}

sealed interface FontLoadOutcome {
    data class Ready(val session: FontLoadedSession) : FontLoadOutcome
    data class Failed(val message: String) : FontLoadOutcome
}

object FontSessionLoader {
    const val MAX_FONT_FILE_BYTES = 64 * 1024 * 1024 // 64 MiB
    private const val PREVIEW_CACHE_SUBDIR = "fts_font_preview"

    fun load(
        context: Context,
        path: String,
        fileNameHint: String = PathFormat.fileName(path),
        ops: PosixOpsAdapter = DefaultPosixOpsAdapter(),
    ): FontLoadOutcome {
        return try {
            val rawBytes = readBoundedBytes(path, ops, MAX_FONT_FILE_BYTES)
            if (rawBytes.size < 12) {
                return FontLoadOutcome.Failed("文件过小 (${rawBytes.size} B)，不是有效的字体文件")
            }

            val transcoded = WoffTranscoder.transcodeToSfnt(rawBytes)
            val inspected = FontInspector.inspectSfnt(
                sfntBytes = transcoded.sfntBytes,
                containerFormat = transcoded.sourceFormat,
                originalFileSizeBytes = rawBytes.size.toLong(),
                isWoffTranscoded = transcoded.wasTranscoded,
                fallbackFileName = fileNameHint,
            )

            val cacheRoot = File(context.cacheDir, PREVIEW_CACHE_SUBDIR).apply { mkdirs() }
            val ext = when {
                inspected.isCollection -> "ttc"
                transcoded.sourceFormat == FontContainerFormat.OTF -> "otf"
                else -> "ttf"
            }
            val tempFile = File(cacheRoot, "font_${UUID.randomUUID()}.$ext")
            tempFile.writeBytes(transcoded.sfntBytes)

            val session = FontLoadedSession(inspected, tempFile)
            // Eagerly validate face #0 rendering on IO thread so broken glyphs fail gracefully here
            try {
                session.fontFamilyForFace(0)
            } catch (renderErr: Exception) {
                session.close()
                return FontLoadOutcome.Failed(renderErr.message ?: "无法加载字体渲染引擎")
            }

            FontLoadOutcome.Ready(session)
        } catch (err: Exception) {
            FontLoadOutcome.Failed(err.message ?: "解析字体文件失败")
        }
    }

    fun cleanupStaleCache(cacheDir: File, maxAgeMs: Long = 30L * 60L * 1000L) {
        runCatching {
            val dir = File(cacheDir, PREVIEW_CACHE_SUBDIR)
            if (!dir.isDirectory) return
            val cutoff = System.currentTimeMillis() - maxAgeMs
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.lastModified() < cutoff) {
                    runCatching { f.delete() }
                }
            }
        }
    }

    private fun readBoundedBytes(path: String, ops: PosixOpsAdapter, capBytes: Int): ByteArray {
        return ops.openInputStream(path).use { input ->
            val out = ByteArrayOutputStream(32 * 1024)
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > capBytes) {
                    throw IOException("字体文件体积超过内置预览上限 (${PathFormat.formatBytes(capBytes.toLong())})")
                }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }
}
