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
            version = "v1.8.0",
            title = "内置字体查看器、视频 .ts 深度优化与 B 站手势、标签栏拖拽排序、归档复制与按内容任意打开",
            summary = "新增支持 .ttf/.otf/.ttc/.otc/.woff/.woff2 的内置字体查看器与预览联动，深度优化稀疏 PCR .ts 视频播放并将视频手势重构为 Bilibili 风格，同时补齐顶部标签拖拽排序、归档浏览器复制粘贴闭环以及基于文件内容探针的全文件任意内置工具打开。",
            highlights = listOf(
                "顶部标签栏 Windows 风格拖拽排序与持久化：重构自适应宽度标签栏（124–220dp），支持任意标签长按/指针横向拖拽重排（55% 覆盖换位 + 10% 防抖迟滞 + 边缘自动滚屏），并实时持久化至启动会话",
                "内置归档浏览器复制按钮与粘贴闭环：归档工具栏、顶部命令栏及 Ctrl+C 支持直接复制归档内多选文件与目录，支持粘贴定向解压到任意文件夹（自动剥离前缀）或粘贴添加至其他可写 .zip 压缩包",
                "通用文件内容探针与全文件任意内置工具打开：新增 8 KiB 多后端魔数与结构探针 FileContentInspector，「打开方式」对所有文件（含无后缀及改后缀文件）开放全部内置工具并按真实内容置顶推荐，打开时再按内容校验并提供友好不匹配提示与一键切换",
                "内置字体查看器（含 WOFF/WOFF2 与右侧预览联动）：引入轻量 MIT org.brotli:dec 纯 Kotlin 转码 WOFF 1.0/2.0，支持 .ttf/.otf/.ttc/.otc/.woff/.woff2 全格式 OpenType 元数据解析、Win11 阶梯瀑布流、自定义样张（含字号滑块）、真实字符集网格、TTC 多子字体切换与右侧预览窗格联动",
                "内置视频播放器 .ts 深度优化与 Bilibili 风格快捷手势：扩大 Media3 TsExtractor PCR 搜索窗口至 2 MiB 并结合纯 Kotlin MpegTsProbe（188B/192B/33-bit 回绕/PES PTS 回退）根治稀疏 PCR .ts 显示 00:00 与不可拖动问题；迁移至 TextureView 并重构 B 站手势（长按 2.0x 临时倍速、双指 0.5x–4.0x 锚点缩放与平移、双击任意处播放/暂停、原比例左右滑动精准调进度）",
            ),
        ),
        AppReleaseNote(
            version = "v1.7.0",
            title = "触控连续多选与全部取消、桌面快捷方式、MIDI/SF2 播放及压缩包原生多列窗格双向拖放",
            summary = "大幅提升平板触控批量操作与桌面直达效率，为内置音乐播放器扩展 MIDI 与可选 NDK TinySoundFont 自定义音色库，并将内置压缩包管理器全面升级为 Bandizip 风格原生多列窗格与文件夹双向拖放。",
            highlights = listOf(
                "触控模式连续多选优化与「全部取消」：列表/紧凑左侧复选框列及网格复选框支持单指滑动连选（带边缘 56dp 自动滚屏与零抖动快照区间算法），新增底部零跳动悬浮 Fluent 2 多选操作条（全选 / 反选 / 范围连选 / 填充区间 / 全部取消）及命令栏溢出菜单「全部取消」",
                "文件与文件夹创建桌面快捷方式：支持自定义名称与 Fluent 2 自适应分类图标（图片可选缩略图）固定到 Android 桌面，点击冷/热启动深链直达目录或按默认规则打开文件，适配 HyperOS 权限引导并严守 Ordinary-First 安全边界",
                "内置音乐播放器支持 MIDI 与可选 `.sf2` 音色库：支持 .mid/.midi/.rmi/.smf 跨后端直播与纯 Kotlin SMF/Tempo Map 元数据解析；默认零体积系统 Sonivox GM 播放，并集成 NDK C++20 MIT TinySoundFont 支持自由指定本地 `.sf2` 音色库实现高保真音质、无变调倍速与实时热切换",
                "内置压缩包管理器原生多列窗格视图：从弹窗升级为一等公民标签页/双栏分屏视图，展示 Bandizip 风格 6 列可排序调宽表（名称+精准图标/加密徽章、压缩后大小、原始大小、类型、修改日期、压缩率）、底部统计栏、包内文件跨后端一键预览与一键「双栏对照」",
                "ZIP 安全原子增删校验与文件夹 ↔ 压缩包双向拖放：支持非分卷 .zip 暂存校验后原子添加/删除与全格式无落盘流式完整性测试；支持拖入压缩包窗格、归档标签页及列表内 `.zip` 文件行弹出 Bandizip 风格「压缩文件选项」弹窗（打开/新建/添加到当前压缩包 + AES-256/ZipCrypto 密码），以及从压缩包直接拖出条目到文件夹/导航树/面包屑/标签页剥离前缀定向解压",
            ),
        ),
        AppReleaseNote(
            version = "v1.6.0",
            title = "Issue #4 触控板双指滚动修复、Win11 预览窗格与列自定义、PDF 锚点缩放双页及音乐播放器增强",
            summary = "根治平板键盘触控板双指滚动兼容性问题，全面升级 Win11 桌面级工作区定制能力、内置 PDF 阅读器缩放与双页排版，以及 ExoPlayer 纯音轨音乐播放器。",
            highlights = listOf(
                "闭环 Issue #4 — 触控板双指滚动兼容性根治：新增 PointerInputGuards 守卫与 unpressed-mouse 触控板双指滑动桥接，彻底解决平板外设键盘触控板两指滚动被行拖拽或框选截胡的问题",
                "左右侧边栏宽度自由调节与持久化：新增 Win11 风格 FluentPaneResizeSplitter 分隔把手，支持拖拽调节、双击重置默认宽度与窄屏窗口自适应保护",
                "Win11 风格右侧「预览窗格」（与「详细信息窗格」互斥切换）：支持视图菜单、命令栏按钮与 Alt+P / Alt+Shift+P 切换；选中 PDF 时在右侧实时连续滚动预览多页白纸内容（支持本地/Root/Shizuku/SMB/SFTP 流式直读）",
                "详细信息视图顶部列头自定义：右键、触控长按或点击表头“···”弹出 Win11 列头菜单与「其他(M)...」弹窗，支持 9 项零额外 I/O 字段自由勾选、重排、调宽、单列/全列自适应、同步水平滚动与持久化",
                "内置 PDF 阅读器升级：缩小下限扩展至 35%–400%，新增零漂移锚点缩放引擎（双指中点缩放+平移、单击按钮/双击视口中点缩放、Ctrl+滚轮光标缩放）与单页/左右双页视图（附带「封面单独」开关）",
                "内置音乐播放器升级：底层迁移至 media3-exoplayer 纯音轨内核（0 体积增量、支持 SMB/SFTP 2 GB+ 零拷贝流式直连），支持以「仅播音频」形式打开视频文件、新增「允许与其他应用同时播放」混音开关与独立 0%–100% 相对音量滑块",
            ),
        ),
        AppReleaseNote(
            version = "v1.5.0",
            title = "内置基础视频/PDF 查看器、SMB 免填共享枚举与远程大文件零拷贝流式播放",
            summary = "闭环 Issue #3 网络驱动器体验痛点，新增原生 PdfRenderer 内置 PDF 查看器与 Media3 ExoPlayer 自绘 Fluent 2 视频播放器，并打磨剪切虚化与界面入口。",
            highlights = listOf(
                "闭环 Issue #3 — SMB 共享名选填自动枚举：留空共享名直接通过纯 Kotlin IPC$ srvsvc 管道列举服务器全部共享文件夹，同一会话无缝跨共享浏览",
                "闭环 Issue #3 — 远程大文件零拷贝流式供流：基于原生 StorageManager.openProxyFileDescriptor 提供 seekable 随机读流式通道，本地 0 字节拷贝即可流式播放并拖动多 GB SMB/SFTP 媒体与 PDF",
                "新增内置基础 PDF 查看器与右侧预览：零三方重库原生 PdfRenderer 串行渲染 + 48 MiB LRU 高清缩放、页码跳转、夜间反色、API 35+ 密码解锁，配合红色 PDF 图标与右侧首页缩略图预览",
                "新增内置基础视频播放器与右侧封面预览：仅引入 media3-exoplayer 纯内核（零 media3-ui，100% 自绘 Fluent 2 覆层），支持一键沉浸全屏、倍速、画面比例、同目录队列（自动过滤音频）、硬件快捷键、音乐播放器音频焦点互斥、SMB/SFTP 零拷贝流式直连与右侧 16:9 封面/时长/分辨率预览",
                "界面精简与 Win11 剪切虚化：移除侧栏左下角「提取应用安装包」固定入口（保留顶部“...”溢出菜单入口），并在详情表/紧凑列表/大图标三种视图下对剪切文件应用 Win11 风格图标虚化",
            ),
        ),
        AppReleaseNote(
            version = "v1.4.0",
            title = "内置 120Hz 终端模拟器、高级压缩包拓展与文件操作撤销/重做",
            summary = "新增零三方 UI 依赖的 120Hz 单 Canvas 内置终端模拟器、高级 ZIP/7z/tar.bz2/tar.xz 归档引擎、文件操作撤销/重做与设置页优雅退出。",
            highlights = listOf(
                "新增内置 120Hz 终端模拟器：自研纯 Kotlin VT100/xterm-256color 终端引擎 + 单 Canvas 批渲染视图，原生支持本地 C++20 PTY、已连 Root/Shizuku 零拷贝 PTY 与 SFTP SSH Shell，具备多标签、底部保活胶囊、点击自动弹出输入法与零回弹 IME 动画",
                "拓展压缩包引擎（纯 Apache-2.0 / 0BSD）：ZIP 新增 6 档压缩级别、AES-256 / AES-128 / ZipCrypto 加密与分卷打包解压（.z01..zip），新增 .7z、.tar.bz2 / .bz2、.tar.xz / .xz 虚拟浏览、解压与打包，并支持加密归档密码解锁",
                "新增文件操作撤销/重做（Ctrl+Z / Ctrl+Y）：覆盖单个与原子批量重命名、移动、复制（带修改校验防误删保护）及新建空文件/目录，集成于命令栏与底部快捷撤销条",
                "设置菜单新增「退出程序」按钮，执行完整优雅关闭链（终止终端会话、释放音乐播放器与任务、断开 Root/Shizuku/远程连接并持久化状态）",
                "为压缩包与 APK 安装包配备高辨识度专属默认图标，并在多选文件/文件夹时新增状态栏总大小统计（含文件夹时仅在手动点击后启动统计）",
            ),
        ),
        AppReleaseNote(
            version = "v1.3.0",
            title = "内置 Hex 编辑器、音乐播放器、APK 提取与 Root 管道加固",
            summary = "新增内置大文件原地 Hex 编辑器、音乐播放器与底部迷你条、用户/系统安装包提取，全面加固 Android 11/12 Root 稳定性并持久化交互模式。",
            highlights = listOf(
                "修复 Android 11/12 Root 授权 Binder 缓冲区溢出：精简 inspect() 握手、挂载表管道化传输与 FLAG_MOUNT_MASTER 自动兼容回退",
                "新增离线脱敏错误诊断报告弹窗与一键导出（应用日志 + 设备/SELinux/特权链路状态），便于定位特定机型问题",
                "触控模式与键鼠模式切换正式持久化，应用重启后自动恢复上次偏好的交互模式",
                "新增用户与系统安装包提取器：支持单 APK 及 Split .apks 零重压缩批量提取，并兼容国产 ROM GET_INSTALLED_APPS 权限引导",
                "新增内置原地覆写 Hex 编辑器：64 位连续虚拟滚动 + Canvas.drawGlyphs 120Hz 批量渲染，支持大文件稀疏补丁、Root 原地保权保存、跨块查找与 LE/BE Data Inspector",
                "新增内置基础音乐播放器（播放弹窗 + 底部可收起迷你条，切目录续播、音频焦点与拔耳机暂停），并为音视频文件提供高辨识度专属图标",
            ),
        ),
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
