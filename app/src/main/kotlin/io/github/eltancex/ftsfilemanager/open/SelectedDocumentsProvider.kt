package io.github.eltancex.ftsfilemanager.open

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import android.webkit.MimeTypeMap
import io.github.eltancex.ftsfilemanager.R
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.util.Locale
import java.util.UUID

/** Scoped read-only DocumentsProvider rooted at entries explicitly opened in FTS File Manager. */
class SelectedDocumentsProvider : DocumentsProvider() {
    override fun onCreate() = true

    override fun queryRoots(projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: rootColumns).apply {
            row(
                mapOf(
                    Root.COLUMN_ROOT_ID to ROOT_ID,
                    Root.COLUMN_DOCUMENT_ID to ROOT_ID,
                    Root.COLUMN_TITLE to "FTS Files · 已选位置",
                    Root.COLUMN_FLAGS to (Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_IS_CHILD),
                    Root.COLUMN_MIME_TYPES to "*/*",
                    Root.COLUMN_ICON to R.mipmap.ic_launcher,
                ),
            )
        }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: documentColumns).apply {
            if (documentId == ROOT_ID) {
                row(
                    mapOf(
                        Document.COLUMN_DOCUMENT_ID to ROOT_ID,
                        Document.COLUMN_DISPLAY_NAME to "已选位置",
                        Document.COLUMN_MIME_TYPE to Document.MIME_TYPE_DIR,
                        Document.COLUMN_FLAGS to 0,
                    ),
                )
            } else {
                val selection = selection(documentId)
                open(selection).use {
                    document(documentId, File(selection.path).name.ifEmpty { selection.path }, stat(it))
                }
            }
        }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val result = MatrixCursor(projection ?: documentColumns)
        if (parentDocumentId == ROOT_ID) {
            for ((token, scope) in selections()) {
                try {
                    open(Selection(scope, "")).use {
                        result.document(token, File(scope.path).name.ifEmpty { scope.path }, stat(it))
                    }
                } catch (_: FileNotFoundException) {
                    // Selection changed after it was issued.
                }
            }
            return result
        }

        val selection = selection(parentDocumentId)
        open(selection).use { parent ->
            if (!OsConstants.S_ISDIR(stat(parent).st_mode)) throw FileNotFoundException("目标不是目录")
            val directory = File(fdPath(parent)).toPath()
            Files.newDirectoryStream(directory).use { stream ->
                for (child in stream) {
                    if (result.count == 1000) {
                        result.extras = Bundle().apply {
                            putString(DocumentsContract.EXTRA_INFO, "仅显示前 1000 项，请在 FTS Files 中打开更深目录。")
                        }
                        break
                    }
                    val name = child.fileName.toString()
                    if (child != directory.resolve(name)) continue
                    val relative = if (selection.relative.isEmpty()) name else "${selection.relative}/$name"
                    val id = "${parentDocumentId.substringBefore(':')}:$relative"
                    try {
                        openChecked("${fdPath(parent)}/$name").use { entry ->
                            checkPath(entry, "${selection.path.trimEnd('/')}/$name")
                            result.document(id, name, stat(entry))
                        }
                    } catch (_: FileNotFoundException) {
                        // Entry unreadable or moved.
                    }
                }
            }
        }
        return result
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = try {
        val child = selection(documentId)
        open(child).close()
        if (parentDocumentId == ROOT_ID) {
            true
        } else {
            val parent = selection(parentDocumentId)
            parent.scope === child.scope &&
                child.path != parent.path &&
                child.path.startsWith("${parent.path.trimEnd('/')}/")
        }
    } catch (_: FileNotFoundException) {
        false
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("仅允许只读打开")
        signal?.throwIfCanceled()
        val file = open(selection(documentId))
        try {
            if (!OsConstants.S_ISREG(stat(file).st_mode)) throw FileNotFoundException("目标不是普通文件")
            return file
        } catch (error: Exception) {
            file.close()
            throw error
        }
    }

    private fun selection(id: String): Selection {
        val scope = selections()[id.substringBefore(':')]
            ?: throw FileNotFoundException("打开授权已过期，请回到 FTS Files 重新打开")
        val relative = id.substringAfter(':', "")
        if (':' in id && relative.split('/').any { it.isEmpty() || it == "." || it == ".." || '\u0000' in it }) {
            throw FileNotFoundException("无效的文档路径")
        }
        return Selection(scope, relative)
    }

    private fun open(selection: Selection): ParcelFileDescriptor {
        val scope = selection.scope
        var current = openChecked(scope.path)
        try {
            val identity = stat(current)
            if (identity.st_dev != scope.device || identity.st_ino != scope.inode) {
                throw FileNotFoundException("所选位置已变化，请回到 FTS Files 重新打开")
            }
            if (selection.relative.isNotEmpty()) {
                for (name in selection.relative.split('/')) {
                    val child = current.use { openChecked("${fdPath(it)}/$name") }
                    current = child
                }
            }
            checkPath(current, selection.path)
            return current
        } catch (error: Exception) {
            current.close()
            throw error
        }
    }

    private data class Scope(val path: String, val device: Long, val inode: Long, val expires: Long)
    private data class Selection(val scope: Scope, val relative: String) {
        val path get() = if (relative.isEmpty()) scope.path else "${scope.path.trimEnd('/')}/$relative"
    }

    companion object {
        private const val ROOT_ID = "selected"
        private const val LIFETIME_MS = 24 * 60 * 60 * 1000L
        private val active = LinkedHashMap<String, Scope>()
        private val rootColumns = arrayOf(
            Root.COLUMN_ROOT_ID,
            Root.COLUMN_DOCUMENT_ID,
            Root.COLUMN_TITLE,
            Root.COLUMN_FLAGS,
            Root.COLUMN_MIME_TYPES,
            Root.COLUMN_ICON,
        )
        private val documentColumns = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED,
        )

        @Synchronized
        private fun selections(): Map<String, Scope> {
            active.values.removeAll { it.expires <= SystemClock.elapsedRealtime() }
            return active.toMap()
        }

        @Synchronized
        internal fun issue(context: Context, file: File, expected: StructStat): Uri {
            val path = file.canonicalPath
            openChecked(path).use { descriptor ->
                val current = stat(descriptor)
                if (current.st_dev != expected.st_dev ||
                    current.st_ino != expected.st_ino ||
                    current.st_mode != expected.st_mode
                ) {
                    throw FileNotFoundException("目标已变化，请重新打开")
                }
                checkPath(descriptor, path)
            }
            val token = UUID.randomUUID().toString()
            selections()
            if (active.size >= 64) active.remove(active.keys.first())
            active[token] = Scope(path, expected.st_dev, expected.st_ino, SystemClock.elapsedRealtime() + LIFETIME_MS)
            val authority = "${context.packageName}.selected-documents"
            context.contentResolver.notifyChange(DocumentsContract.buildRootsUri(authority), null)
            return if (OsConstants.S_ISDIR(expected.st_mode)) {
                DocumentsContract.buildDocumentUriUsingTree(
                    DocumentsContract.buildTreeDocumentUri(authority, token),
                    token,
                )
            } else {
                DocumentsContract.buildDocumentUri(authority, token)
            }
        }

        @Synchronized
        internal fun issueForDrag(context: Context, file: File): Pair<Uri, String>? = runCatching {
            val st = Os.lstat(file.path)
            val isDir = OsConstants.S_ISDIR(st.st_mode)
            val isReg = OsConstants.S_ISREG(st.st_mode)
            if (!isDir && !isReg) return@runCatching null
            if (!file.canRead() || (isDir && !file.canExecute())) return@runCatching null
            val uri = issue(context, file, st)
            val mimeType = if (isDir) Document.MIME_TYPE_DIR else mime(file.name)
            uri to mimeType
        }.getOrNull()

        private fun fdPath(file: ParcelFileDescriptor) = "/proc/self/fd/${file.fd}"
        private fun stat(file: ParcelFileDescriptor) = checked { Os.fstat(file.fileDescriptor) }
        private fun checkPath(file: ParcelFileDescriptor, expectedPath: String) {
            if (checked { Os.readlink(fdPath(file)) } != expectedPath) {
                throw FileNotFoundException("目标已变化或不在授权范围内")
            }
        }

        private fun openChecked(path: String): ParcelFileDescriptor = checked {
            val before = Os.lstat(path)
            if (!OsConstants.S_ISDIR(before.st_mode) && !OsConstants.S_ISREG(before.st_mode)) {
                throw FileNotFoundException("不支持链接或特殊文件")
            }
            val fd = Os.open(
                path,
                OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC or OsConstants.O_NONBLOCK,
                0,
            )
            try {
                val after = Os.fstat(fd)
                if (after.st_dev != before.st_dev || after.st_ino != before.st_ino || after.st_mode != before.st_mode) {
                    throw FileNotFoundException("目标已变化，请重新打开")
                }
                ParcelFileDescriptor.dup(fd)
            } finally {
                Os.close(fd)
            }
        }

        private inline fun <T> checked(block: () -> T): T = try {
            block()
        } catch (error: ErrnoException) {
            throw FileNotFoundException("目标不存在或无法读取").apply { initCause(error) }
        }

        internal fun mime(name: String): String {
            val ext = File(name).extension.lowercase(Locale.ROOT)
            return when (ext) {
                "kt", "kts", "java", "c", "cc", "cpp", "cxx", "h", "hpp", "rs", "go", "py", "rb", "lua",
                "js", "ts", "jsx", "tsx", "toml", "yaml", "yml", "ini", "cfg", "conf", "prop", "properties",
                "gradle", "cmake", "sql", "md", "markdown", "log", "sh", "bash", "ps1", "bat", "txt",
                -> "text/plain"
                "json" -> "application/json"
                "xml" -> "application/xml"
                "html", "htm" -> "text/html"
                "css" -> "text/css"
                "csv" -> "text/csv"
                "pdf" -> "application/pdf"
                "apk" -> "application/vnd.android.package-archive"
                "zip" -> "application/zip"
                "gz", "tgz" -> "application/gzip"
                "tar" -> "application/x-tar"
                "7z" -> "application/x-7z-compressed"
                "rar" -> "application/vnd.rar"
                "jpg", "jpeg", "jfif" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "bmp" -> "image/bmp"
                "heic" -> "image/heic"
                "heif" -> "image/heif"
                "svg" -> "image/svg+xml"
                "mp4", "m4v" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "webm" -> "video/webm"
                "mov" -> "video/quicktime"
                "mp3" -> "audio/mpeg"
                "m4a", "aac" -> "audio/mp4"
                "flac" -> "audio/flac"
                "wav" -> "audio/wav"
                "ogg", "opus" -> "audio/ogg"
                "ttf" -> "font/ttf"
                "otf" -> "font/otf"
                "ttc", "otc" -> "font/collection"
                "woff" -> "font/woff"
                "woff2" -> "font/woff2"
                else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
            }
        }

        private fun MatrixCursor.document(id: String, name: String, stat: StructStat) {
            val directory = OsConstants.S_ISDIR(stat.st_mode)
            row(
                mapOf(
                    Document.COLUMN_DOCUMENT_ID to id,
                    Document.COLUMN_DISPLAY_NAME to name,
                    Document.COLUMN_MIME_TYPE to if (directory) Document.MIME_TYPE_DIR else mime(name),
                    Document.COLUMN_FLAGS to 0,
                    Document.COLUMN_SIZE to if (directory) null else stat.st_size,
                    Document.COLUMN_LAST_MODIFIED to stat.st_mtime * 1000L,
                ),
            )
        }

        private fun MatrixCursor.row(values: Map<String, Any?>) =
            addRow(columnNames.map { values[it] }.toTypedArray())
    }
}
