package io.github.eltancex.ftsfilemanager.open

import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.util.Locale

enum class FileOpenAction {
    TEXT_EDITOR,
    READ_ONLY_VIEWER,
    IMAGE_VIEWER,
    ARCHIVE_BROWSER,
    PRIVILEGED_APK_INSTALL,
    EXTERNAL,
}

data class FileOpenDecision(
    val action: FileOpenAction,
    val notice: String? = null,
)

/**
 * Pure, testable default-open routing matrix connecting file types, access backends,
 * and AppSettings preferences (built-in text editor / image viewer toggles & size caps).
 */
object BuiltInFileRouter {
    private val textExtensions: Set<String> = setOf(
        "txt", "md", "markdown", "rst", "adoc",
        "json", "json5", "jsonc", "xml", "xsl", "xsd", "plist",
        "yaml", "yml", "toml", "ini", "cfg", "conf", "config", "prop", "properties",
        "sh", "bash", "zsh", "fish", "ksh", "bat", "cmd", "ps1",
        "kt", "kts", "java", "groovy", "scala", "gradle",
        "c", "cc", "cpp", "cxx", "h", "hh", "hpp", "hxx",
        "rs", "go", "py", "pyw", "rb", "php", "lua", "pl", "swift", "dart",
        "js", "mjs", "cjs", "ts", "mts", "cts", "jsx", "tsx", "vue", "svelte",
        "css", "scss", "sass", "less", "html", "htm", "xhtml", "svg",
        "sql", "cmake", "mk", "mak", "aidl", "proto", "thrift", "graphql",
        "csv", "tsv", "log", "env", "rc", "rules", "policy", "service", "list",
        "pro", "proguard", "pem", "crt", "pub", "srt", "vtt", "ass", "lrc", "vcf", "ics",
        "gitignore", "gitattributes", "dockerignore", "editorconfig", "npmrc", "yarnrc",
    )

    private val knownExtensionlessTextNames: Set<String> = setOf(
        "makefile", "gnumakefile", "dockerfile", "containerfile",
        "license", "licence", "copying", "readme", "changelog", "authors", "notice", "todo",
        "hosts", "fstab", "passwd", "group", "resolv", "profile", "bashrc", "zshrc", "vimrc",
        "gemfile", "rakefile", "procfile", "gradlew", "vagrantfile", "jenkinsfile",
        "cmakelists.txt", "build.prop", "default.prop", "local.properties",
    )

    private val imageExtensions: Set<String> = setOf(
        "jpg", "jpeg", "jfif", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "ico",
    )

    fun isTextEditableFileName(fileName: String): Boolean {
        val trimmed = fileName.trim()
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower in knownExtensionlessTextNames) return true
        val dotIndex = lower.lastIndexOf('.')
        if (dotIndex == 0 && lower.length > 1) {
            // Dotfiles like .bashrc, .gitignore, .env
            val dotName = lower.substring(1)
            return dotName in textExtensions || dotName in knownExtensionlessTextNames
        }
        if (dotIndex > 0 && dotIndex < lower.lastIndex) {
            val ext = lower.substring(dotIndex + 1)
            return ext in textExtensions
        }
        return false
    }

    fun isImageFileName(fileName: String): Boolean {
        val lower = fileName.trim().lowercase(Locale.ROOT)
        val dotIndex = lower.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex >= lower.lastIndex) return false
        return lower.substring(dotIndex + 1) in imageExtensions
    }

    fun isApkFileName(fileName: String): Boolean =
        fileName.trim().endsWith(".apk", ignoreCase = true)

    fun resolveDefaultOpen(
        entry: FsEntry,
        backend: AccessBackend,
        settings: AppSettings,
        isRealFileSystem: Boolean = true,
    ): FileOpenDecision {
        if (isApkFileName(entry.name) && backend != AccessBackend.ORDINARY && isRealFileSystem) {
            return FileOpenDecision(FileOpenAction.PRIVILEGED_APK_INSTALL)
        }
        val archiveFormat = ArchiveFormat.detect(entry.name)
        val isDirectArchive = archiveFormat != null && !entry.name.endsWith(".apk", ignoreCase = true)
        if (isDirectArchive && isRealFileSystem) {
            return FileOpenDecision(FileOpenAction.ARCHIVE_BROWSER)
        }

        val sizeBytes = (entry.sizeBytes ?: 0L).coerceAtLeast(0L)

        if (isImageFileName(entry.name)) {
            if (settings.openImagesWithBuiltInViewer) {
                if (sizeBytes <= settings.maxInlineImageBytes) {
                    return FileOpenDecision(FileOpenAction.IMAGE_VIEWER)
                }
                return if (backend == AccessBackend.ORDINARY) {
                    FileOpenDecision(
                        action = FileOpenAction.EXTERNAL,
                        notice = "图片体积超出内置上限 (${PathFormat.formatBytes(settings.maxInlineImageBytes)})，已使用外部应用打开",
                    )
                } else {
                    FileOpenDecision(
                        action = FileOpenAction.IMAGE_VIEWER,
                        notice = "特权目录图片不可直接外开，已使用内置查看器降采样安全预览",
                    )
                }
            } else {
                return if (backend == AccessBackend.ORDINARY) {
                    FileOpenDecision(FileOpenAction.EXTERNAL)
                } else {
                    FileOpenDecision(
                        action = FileOpenAction.IMAGE_VIEWER,
                        notice = "特权目录文件无法直接外开，已使用内置图片查看器打开",
                    )
                }
            }
        }

        if (isTextEditableFileName(entry.name)) {
            if (settings.openTextWithBuiltInEditor) {
                if (sizeBytes <= settings.maxInlineTextEditBytes) {
                    return FileOpenDecision(FileOpenAction.TEXT_EDITOR)
                }
                return FileOpenDecision(
                    action = FileOpenAction.READ_ONLY_VIEWER,
                    notice = "文本体积超过编辑上限 (${PathFormat.formatBytes(settings.maxInlineTextEditBytes)})，已自动降级为只读分页查看器",
                )
            } else {
                return if (backend == AccessBackend.ORDINARY) {
                    FileOpenDecision(FileOpenAction.EXTERNAL)
                } else {
                    FileOpenDecision(FileOpenAction.READ_ONLY_VIEWER)
                }
            }
        }

        return if (backend == AccessBackend.ORDINARY) {
            FileOpenDecision(FileOpenAction.EXTERNAL)
        } else {
            FileOpenDecision(FileOpenAction.READ_ONLY_VIEWER)
        }
    }
}
