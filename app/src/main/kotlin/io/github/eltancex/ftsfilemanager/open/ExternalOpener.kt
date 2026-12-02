package io.github.eltancex.ftsfilemanager.open

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.FsEntryKind
import java.io.File
import java.io.IOException

object ExternalOpener {
    private data class SharedPath(val root: File, val volume: String, val relative: String) {
        val file: File get() = if (relative.isEmpty()) root else File(root, relative)
        val restricted: Boolean
            get() = relative.startsWith("Android/") &&
                relative.substringAfter('/').substringBefore('/') in setOf("data", "obb", "sandbox")
    }

    fun openEntry(activity: Activity, entry: FsEntry): Result<Unit> = runCatching {
        val intent = prepare(activity, entry)
        launch(activity, intent)
    }

    private fun prepare(context: Context, entry: FsEntry): Intent {
        val directory = entry.kind == FsEntryKind.DIRECTORY
        require(directory || entry.kind == FsEntryKind.FILE) {
            "符号链接和特殊文件请打开所在目录或复制路径"
        }
        val rawFile = File(entry.path)
        require(rawFile.path.toByteArray(Charsets.UTF_8).size < 4096) {
            "路径过长，Android 无法直接外部打开，可复制完整路径"
        }

        val shared = sharedPath(context, rawFile)
        val file = shared?.file ?: rawFile
        val systemDirectory = directory && shared != null && !shared.restricted
        val metadata = try {
            Os.lstat(file.path)
        } catch (error: ErrnoException) {
            when {
                systemDirectory && (error.errno == OsConstants.EACCES || error.errno == OsConstants.EPERM) -> null
                error.errno == OsConstants.ENOENT -> throw IllegalStateException("文件或目录已不存在，请刷新后重试")
                else -> throw IllegalStateException("普通应用权限无法访问该位置，可复制完整路径")
            }
        }

        val mime = if (directory) DocumentsContract.Document.MIME_TYPE_DIR else SelectedDocumentsProvider.mime(file.name)
        if (metadata != null) {
            val expected = if (directory) OsConstants.S_ISDIR(metadata.st_mode) else OsConstants.S_ISREG(metadata.st_mode)
            check(expected) { "目标类型已变化，请刷新后重试" }
        }

        if (systemDirectory) {
            val uri = DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "${shared.volume}:${shared.relative}",
            )
            return Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
        }

        if (metadata == null || !file.canRead() || (directory && !file.canExecute())) {
            throw IllegalStateException("当前权限无法读取该位置，可复制完整路径")
        }

        val uri = try {
            SelectedDocumentsProvider.issue(context, file, metadata)
        } catch (_: IOException) {
            throw IllegalStateException("无法创建临时读取授权，文件可能已移动")
        }

        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val grant = if (directory) {
                addFlags(Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
                DocumentsContract.buildTreeDocumentUri(uri.authority, DocumentsContract.getTreeDocumentId(uri))
            } else {
                uri
            }
            clipData = ClipData.newRawUri("FTS Files", grant)
        }
    }

    private fun launch(activity: Activity, view: Intent) {
        val handlers = activity.packageManager.queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY)
        if (handlers.isEmpty()) {
            throw IllegalStateException("未找到可打开此类型文件的外部应用")
        }
        val title = if (view.type == DocumentsContract.Document.MIME_TYPE_DIR) "选择文件管理器" else "使用其他应用打开"
        try {
            activity.startActivity(Intent.createChooser(view, title))
        } catch (_: ActivityNotFoundException) {
            throw IllegalStateException("未找到可打开此类型文件的外部应用")
        } catch (_: SecurityException) {
            throw IllegalStateException("系统未允许外部应用打开该位置")
        }
    }

    @Suppress("DEPRECATION")
    private fun sharedPath(context: Context, file: File): SharedPath? {
        val user = Process.myUid() / 100_000
        val primary = Environment.getExternalStorageDirectory()
        val aliases = listOf(
            primary.path,
            "/storage/emulated/$user",
            "/storage/self/primary",
            "/sdcard",
            "/data/media/$user",
        )
        for (alias in aliases) {
            val relative = relativeTo(file.path, alias) ?: continue
            return SharedPath(primary, "primary", relative)
        }
        val sm = context.getSystemService(StorageManager::class.java) ?: return null
        for (volume in sm.storageVolumes) {
            val uuid = volume.uuid ?: continue
            val root = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                volume.directory ?: continue
            } else {
                File("/storage/$uuid")
            }
            val relative = relativeTo(file.path, root.path) ?: continue
            return SharedPath(root, uuid, relative)
        }
        return null
    }

    private fun relativeTo(path: String, root: String): String? = when {
        path == root -> ""
        path.startsWith("$root/") -> path.substring(root.length + 1)
        else -> null
    }
}
