package io.github.eltancex.ftsfilemanager.open

import io.github.eltancex.ftsfilemanager.archive.ArchiveFormat
import io.github.eltancex.ftsfilemanager.settings.AppSettings
import io.github.eltancex.ftsfilemanager.settings.BuiltInOpenTarget
import io.github.eltancex.ftsfilemanager.settings.DefaultOpenTarget
import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import io.github.eltancex.ftsfilemanager.vfs.PathFormat
import java.util.Locale

enum class FileOpenAction {
    TEXT_EDITOR,
    READ_ONLY_VIEWER,
    HEX_EDITOR,
    IMAGE_VIEWER,
    PDF_VIEWER,
    FONT_VIEWER,
    AUDIO_PLAYER,
    VIDEO_PLAYER,
    ARCHIVE_BROWSER,
    PRIVILEGED_APK_INSTALL,
    EXTERNAL_COMPONENT,
    EXTERNAL,
}

data class FileOpenDecision(
    val action: FileOpenAction,
    val notice: String? = null,
    val externalTarget: DefaultOpenTarget.ExternalApp? = null,
    val matchedRuleKey: String? = null,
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

    private val audioExtensions: Set<String> = setOf(
        "mp3", "flac", "ogg", "oga", "wav", "m4a", "aac", "opus", "amr",
        "mid", "midi", "rmi", "smf", "mka", "weba", "aiff", "aif",
    )

    private val midiExtensions: Set<String> = setOf(
        "mid", "midi", "rmi", "smf",
    )

    private val videoExtensions: Set<String> = setOf(
        "mp4", "mkv", "mov", "webm", "m4v", "avi", "3gp", "3gpp", "ts", "m2ts", "flv", "wmv", "mpg", "mpeg",
    )

    private val fontExtensions: Set<String> = setOf(
        "ttf", "otf", "ttc", "otc", "woff", "woff2",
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

    fun isAudioFileName(fileName: String): Boolean {
        val lower = fileName.trim().lowercase(Locale.ROOT)
        val dotIndex = lower.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex >= lower.lastIndex) return false
        return lower.substring(dotIndex + 1) in audioExtensions
    }

    fun isMidiFileName(fileName: String): Boolean {
        val lower = fileName.trim().lowercase(Locale.ROOT)
        val dotIndex = lower.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex >= lower.lastIndex) return false
        return lower.substring(dotIndex + 1) in midiExtensions
    }

    fun isSoundFontFileName(fileName: String): Boolean =
        fileName.trim().endsWith(".sf2", ignoreCase = true)

    fun isVideoFileName(fileName: String): Boolean {
        val lower = fileName.trim().lowercase(Locale.ROOT)
        val dotIndex = lower.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex >= lower.lastIndex) return false
        return lower.substring(dotIndex + 1) in videoExtensions
    }

    fun isApkFileName(fileName: String): Boolean =
        fileName.trim().endsWith(".apk", ignoreCase = true)

    fun isPdfFileName(fileName: String): Boolean =
        fileName.trim().endsWith(".pdf", ignoreCase = true)

    fun isFontFileName(fileName: String): Boolean {
        val lower = fileName.trim().lowercase(Locale.ROOT)
        val dotIndex = lower.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex >= lower.lastIndex) return false
        return lower.substring(dotIndex + 1) in fontExtensions
    }

    /**
     * Normalizes a file name into a lowercase extension rule key (without leading dot),
     * e.g. `"Report.PDF" -> "pdf"`, `"backup.tar.gz" -> "tar.gz"`.
     * Returns `null` for extensionless files or dotfiles like `.bashrc` so we never bind
     * a single rule to all extensionless files.
     */
    fun fileTypeRuleKey(fileName: String): String? {
        val lower = fileName.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return null
        val compound = listOf("tar.gz", "tar.bz2", "tar.xz", "tar.zst")
        for (ext in compound) {
            if (lower.endsWith(".$ext") && lower.length > ext.length + 1) {
                return ext
            }
        }
        val dotIndex = lower.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex >= lower.lastIndex) return null
        return lower.substring(dotIndex + 1).takeIf { it.isNotEmpty() && !it.contains('/') }
    }

    fun formatRuleKeyLabel(ruleKey: String): String =
        ".${ruleKey.trim().lowercase(Locale.ROOT).removePrefix(".")}"

    fun resolveDefaultOpen(
        entry: FsEntry,
        backend: AccessBackend,
        settings: AppSettings,
        isRealFileSystem: Boolean = true,
    ): FileOpenDecision {
        val sizeBytes = (entry.sizeBytes ?: 0L).coerceAtLeast(0L)
        val ruleKey = fileTypeRuleKey(entry.name)
        val savedRule = ruleKey?.let { settings.defaultOpenRules[it] }

        if (savedRule != null) {
            when (savedRule) {
                is DefaultOpenTarget.BuiltIn -> {
                    when (savedRule.target) {
                        BuiltInOpenTarget.TEXT_EDITOR -> {
                            return if (sizeBytes <= settings.maxInlineTextEditBytes) {
                                FileOpenDecision(
                                    action = FileOpenAction.TEXT_EDITOR,
                                    matchedRuleKey = ruleKey,
                                )
                            } else {
                                FileOpenDecision(
                                    action = FileOpenAction.READ_ONLY_VIEWER,
                                    notice = "文本体积超过编辑上限 (${PathFormat.formatBytes(settings.maxInlineTextEditBytes)})，已自动降级为只读分页查看器",
                                    matchedRuleKey = ruleKey,
                                )
                            }
                        }
                        BuiltInOpenTarget.IMAGE_VIEWER -> {
                            return FileOpenDecision(
                                action = FileOpenAction.IMAGE_VIEWER,
                                matchedRuleKey = ruleKey,
                            )
                        }
                        BuiltInOpenTarget.PDF_VIEWER -> {
                            return FileOpenDecision(
                                action = FileOpenAction.PDF_VIEWER,
                                matchedRuleKey = ruleKey,
                            )
                        }
                        BuiltInOpenTarget.FONT_VIEWER -> {
                            return FileOpenDecision(
                                action = FileOpenAction.FONT_VIEWER,
                                matchedRuleKey = ruleKey,
                            )
                        }
                        BuiltInOpenTarget.AUDIO_PLAYER -> {
                            return FileOpenDecision(
                                action = FileOpenAction.AUDIO_PLAYER,
                                matchedRuleKey = ruleKey,
                            )
                        }
                        BuiltInOpenTarget.VIDEO_PLAYER -> {
                            return FileOpenDecision(
                                action = FileOpenAction.VIDEO_PLAYER,
                                matchedRuleKey = ruleKey,
                            )
                        }
                        BuiltInOpenTarget.READ_ONLY_VIEWER -> {
                            return FileOpenDecision(
                                action = FileOpenAction.READ_ONLY_VIEWER,
                                matchedRuleKey = ruleKey,
                            )
                        }
                        BuiltInOpenTarget.HEX_EDITOR -> {
                            return FileOpenDecision(
                                action = FileOpenAction.HEX_EDITOR,
                                matchedRuleKey = ruleKey,
                            )
                        }
                        BuiltInOpenTarget.ARCHIVE_BROWSER -> {
                            if (isRealFileSystem) {
                                return FileOpenDecision(
                                    action = FileOpenAction.ARCHIVE_BROWSER,
                                    matchedRuleKey = ruleKey,
                                )
                            }
                        }
                    }
                }
                is DefaultOpenTarget.ExternalApp -> {
                    if (!backend.isPrivileged) {
                        return FileOpenDecision(
                            action = FileOpenAction.EXTERNAL_COMPONENT,
                            externalTarget = savedRule,
                            matchedRuleKey = ruleKey,
                        )
                    }
                    // Security invariant: NEVER leak Root / Shizuku files to external apps.
                    return resolvePrivilegedFallback(entry, sizeBytes, settings, isRealFileSystem)
                }
            }
        }

        if (isApkFileName(entry.name) && backend.isPrivileged && isRealFileSystem) {
            return FileOpenDecision(FileOpenAction.PRIVILEGED_APK_INSTALL)
        }
        val archiveFormat = ArchiveFormat.detect(entry.name)
        val isDirectArchive = archiveFormat != null && !entry.name.endsWith(".apk", ignoreCase = true)
        if (isDirectArchive && isRealFileSystem) {
            return FileOpenDecision(FileOpenAction.ARCHIVE_BROWSER)
        }

        if (isImageFileName(entry.name)) {
            if (settings.openImagesWithBuiltInViewer) {
                if (sizeBytes <= settings.maxInlineImageBytes) {
                    return FileOpenDecision(FileOpenAction.IMAGE_VIEWER)
                }
                return if (!backend.isPrivileged) {
                    FileOpenDecision(
                        action = FileOpenAction.EXTERNAL,
                        notice = "图片体积超出内置上限 (${PathFormat.formatBytes(settings.maxInlineImageBytes)})，请选择外部应用打开",
                    )
                } else {
                    FileOpenDecision(
                        action = FileOpenAction.IMAGE_VIEWER,
                        notice = "特权目录图片不可直接外开，已使用内置查看器降采样安全预览",
                    )
                }
            } else {
                return if (!backend.isPrivileged) {
                    FileOpenDecision(FileOpenAction.EXTERNAL)
                } else {
                    FileOpenDecision(
                        action = FileOpenAction.IMAGE_VIEWER,
                        notice = "特权目录文件无法直接外开，已使用内置图片查看器打开",
                    )
                }
            }
        }

        if (isPdfFileName(entry.name)) {
            return if (settings.openPdfWithBuiltInViewer) {
                FileOpenDecision(FileOpenAction.PDF_VIEWER)
            } else if (!backend.isPrivileged) {
                FileOpenDecision(FileOpenAction.EXTERNAL)
            } else {
                FileOpenDecision(
                    action = FileOpenAction.PDF_VIEWER,
                    notice = "特权目录文件无法直接外开，已使用内置 PDF 查看器打开",
                )
            }
        }

        if (isFontFileName(entry.name)) {
            return if (settings.openFontsWithBuiltInViewer) {
                FileOpenDecision(FileOpenAction.FONT_VIEWER)
            } else if (!backend.isPrivileged) {
                FileOpenDecision(FileOpenAction.EXTERNAL)
            } else {
                FileOpenDecision(
                    action = FileOpenAction.FONT_VIEWER,
                    notice = "特权目录文件无法直接外开，已使用内置字体查看器打开",
                )
            }
        }

        if (isAudioFileName(entry.name)) {
            return if (settings.openAudioWithBuiltInPlayer) {
                FileOpenDecision(FileOpenAction.AUDIO_PLAYER)
            } else if (!backend.isPrivileged) {
                FileOpenDecision(FileOpenAction.EXTERNAL)
            } else {
                FileOpenDecision(
                    action = FileOpenAction.AUDIO_PLAYER,
                    notice = "特权目录文件无法直接外开，已使用内置音乐播放器打开",
                )
            }
        }

        if (isVideoFileName(entry.name)) {
            return if (settings.openVideoWithBuiltInPlayer) {
                FileOpenDecision(FileOpenAction.VIDEO_PLAYER)
            } else if (!backend.isPrivileged) {
                FileOpenDecision(FileOpenAction.EXTERNAL)
            } else {
                FileOpenDecision(
                    action = FileOpenAction.VIDEO_PLAYER,
                    notice = "特权目录文件无法直接外开，已使用内置视频播放器打开",
                )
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
                return if (!backend.isPrivileged) {
                    FileOpenDecision(FileOpenAction.EXTERNAL)
                } else {
                    FileOpenDecision(FileOpenAction.READ_ONLY_VIEWER)
                }
            }
        }

        return if (!backend.isPrivileged) {
            FileOpenDecision(FileOpenAction.EXTERNAL)
        } else {
            FileOpenDecision(FileOpenAction.READ_ONLY_VIEWER)
        }
    }

    private fun resolvePrivilegedFallback(
        entry: FsEntry,
        sizeBytes: Long,
        settings: AppSettings,
        isRealFileSystem: Boolean,
    ): FileOpenDecision {
        if (isApkFileName(entry.name) && isRealFileSystem) {
            return FileOpenDecision(
                action = FileOpenAction.PRIVILEGED_APK_INSTALL,
                notice = "特权目录文件无法直接外开，已改用特权 APK 安装通道",
            )
        }
        val archiveFormat = ArchiveFormat.detect(entry.name)
        if (archiveFormat != null && !entry.name.endsWith(".apk", ignoreCase = true) && isRealFileSystem) {
            return FileOpenDecision(
                action = FileOpenAction.ARCHIVE_BROWSER,
                notice = "特权目录文件无法直接外开，已改用内置归档浏览器",
            )
        }
        if (isImageFileName(entry.name)) {
            return FileOpenDecision(
                action = FileOpenAction.IMAGE_VIEWER,
                notice = "特权目录文件无法直接外开，已改用内置图片查看器",
            )
        }
        if (isPdfFileName(entry.name)) {
            return FileOpenDecision(
                action = FileOpenAction.PDF_VIEWER,
                notice = "特权目录文件无法直接外开，已改用内置 PDF 查看器",
            )
        }
        if (isFontFileName(entry.name)) {
            return FileOpenDecision(
                action = FileOpenAction.FONT_VIEWER,
                notice = "特权目录文件无法直接外开，已改用内置字体查看器",
            )
        }
        if (isAudioFileName(entry.name)) {
            return FileOpenDecision(
                action = FileOpenAction.AUDIO_PLAYER,
                notice = "特权目录文件无法直接外开，已改用内置音乐播放器",
            )
        }
        if (isVideoFileName(entry.name)) {
            return FileOpenDecision(
                action = FileOpenAction.VIDEO_PLAYER,
                notice = "特权目录文件无法直接外开，已改用内置视频播放器",
            )
        }
        if (isTextEditableFileName(entry.name) && sizeBytes <= settings.maxInlineTextEditBytes) {
            return FileOpenDecision(
                action = FileOpenAction.TEXT_EDITOR,
                notice = "特权目录文件无法直接外开，已改用内置文本编辑器",
            )
        }
        return FileOpenDecision(
            action = FileOpenAction.READ_ONLY_VIEWER,
            notice = "特权目录文件无法直接外开，已改用内置只读查看器",
        )
    }
}
