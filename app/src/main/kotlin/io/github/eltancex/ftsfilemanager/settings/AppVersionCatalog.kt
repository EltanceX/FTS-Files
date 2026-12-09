package io.github.eltancex.ftsfilemanager.settings

import io.github.eltancex.ftsfilemanager.BuildConfig
import io.github.eltancex.ftsfilemanager.nativebridge.CapabilitySnapshot

data class AppReleaseNote(
    val version: String,
    val title: String,
    val summary: String,
    val highlights: List<String>,
)

data class AppBuildInfo(
    val versionName: String,
    val versionCode: Int,
    val buildType: String,
    val applicationId: String,
    val androidRelease: String,
    val sdkInt: Int,
    val primaryAbi: String,
    val nativeProbeSummary: String,
    val allFilesAccessGranted: Boolean,
) {
    val versionDisplay: String
        get() = "v$versionName ($versionCode)"

    val isDebugBuild: Boolean
        get() = buildType.equals("debug", ignoreCase = true)

    fun formatDiagnostics(): String = buildString {
        appendLine("FTS Files $versionDisplay [$buildType]")
        appendLine("Package: $applicationId")
        appendLine("Android: $androidRelease (API $sdkInt) · ABI: $primaryAbi")
        appendLine("AllFilesAccess: ${if (allFilesAccessGranted) "Granted" else "Denied"}")
        append("NativeEngine: $nativeProbeSummary")
    }

    companion object {
        fun fromRuntime(capabilities: CapabilitySnapshot): AppBuildInfo = AppBuildInfo(
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            buildType = BuildConfig.BUILD_TYPE,
            applicationId = BuildConfig.APPLICATION_ID,
            androidRelease = capabilities.release,
            sdkInt = capabilities.sdkInt,
            primaryAbi = capabilities.primaryAbi,
            nativeProbeSummary = capabilities.nativeProbeSummary,
            allFilesAccessGranted = capabilities.allFilesAccessGranted,
        )
    }
}

object AppVersionCatalog {
    const val APP_NAME: String = "FTS Files"
    const val APP_SUBTITLE: String = "Windows 11 Fluent 2 开发者文件管理器"
    const val LICENSE_NAME: String = "Apache-2.0"
    const val GITHUB_REPO_URL: String = "https://github.com/EltanceX/FTS-Files"
    const val GITHUB_RELEASES_URL: String = "https://github.com/EltanceX/FTS-Files/releases"
    const val GITHUB_ISSUES_URL: String = "https://github.com/EltanceX/FTS-Files/issues"

    val releaseHistory: List<AppReleaseNote> = listOf(
        AppReleaseNote(
            version = "v1.2.0",
            title = "远程存储、内置打开选择器与键鼠体验升级",
            summary = "完善桌面级键鼠操作、特权安装、内置应用选择器、SMB/SFTP/FTP 远程文件系统与版本详情页。",
            highlights = listOf(
                "根治蓝牙键盘 Ctrl+* 快捷键与鼠标空白区框选，新增方向键与 Enter 键盘导航",
                "修复 Issue #2：已连接 Root 时可直接浏览 /Android/data 与 /Android/obb",
                "新增 Shizuku / Root 流式特权安装 APK 弹窗与安装选项控制",
                "新增内置「外部打开」应用选择器与按文件类型记忆默认打开方式",
                "新增 SMB2/SMB3、SFTP (SSH) 与 FTP / FTPS（显式与隐式 TLS + TOFU 指纹校验）远程文件系统，凭据采用 AndroidKeyStore AES-256-GCM 加密",
                "设置页新增「版本详情」二级页，支持环境诊断信息复制与一键跳转 GitHub Releases",
            ),
        ),
        AppReleaseNote(
            version = "v1.1.0",
            title = "设置中心、FTS3 统计、跨应用拖拽与内置编辑器/看图器",
            summary = "补全平板生产力工作流，优化大文件编辑与快速滚动流畅度。",
            highlights = listOf(
                "新增 Fluent 2 设置中心、主题切换、沉浸式状态栏与历史标签页会话恢复",
                "集成 NDK C++20 FTS3 文件夹体积统计引擎与自定义快速访问固定目录",
                "支持 Android 跨应用系统级文件拖拽导入与拖出",
                "内置高性能语法高亮文本编辑器（支持大文件与右侧滚动条）及手势缩放图片查看器",
            ),
        ),
        AppReleaseNote(
            version = "v1.0.0",
            title = "首个公开版本 · Fluent 2 + NDK POSIX + Root/Shizuku",
            summary = "奠定自建 Fluent 2 设计系统、原生 POSIX/inotify 引擎与双特权后端基础。",
            highlights = listOf(
                "平板优先 Windows 11 Fluent 2 界面：多标签页、双栏分屏、面包屑与详情预览面板",
                "C++20 NDK POSIX 目录遍历、实时 inotify 监听与并发索引搜索",
                "显式授权 Root (libsu) 与 Shizuku 后端，严守 Ordinary-first 安全原则",
                "内置归档浏览解压、批量重命名、多算法哈希校验与只读/Hex 文本查看器",
            ),
        ),
    )

    fun isSupportedExternalUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
    }
}
