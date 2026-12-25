# FTS File Manager 文档索引

本目录记录 FTS File Manager（面向开发者的 Fluent 2 风格 Android 平板优先文件资源管理器）的设计方案、分阶段实施步骤、开源实现参考与真机验证基线。

## 首版规划文档

- [首版详细实现方案](v1-design.md)：整体架构、Win11 Fluent 2 平板优先 UI 规范、键鼠与触控双模交互、VFS 与超级用户安全边界、文件任务引擎。
- [首版实现步骤与验收标准](v1-implementation-steps.md)：从 Phase 0 基线到 Phase 6 开发者增强的分阶段交付计划、本机工具链及调试平板基线。
- [开源项目与本地参考基线](open-source-references.md)：Android VFS/Root/Shizuku、Win11 Fluent 2 交互标杆、Compose Fluent 组件库以及 `disksize-android` / `rtpath` 可复用资产对照。

## v1.8 演进规划

- [v1.8 详细实现方案与分步路线图](v1.8-plan.md)：顶部标签栏 Windows 风格拖拽排序与持久化、内置归档浏览器选中复制与粘贴闭环、通用文件内容探针 `FileContentInspector` 与全文件任意内置工具打开、内置字体查看器（`.ttf`/`.otf`/`.ttc`/`.otc`/`.woff`/`.woff2`）及内置视频播放器 `.ts` 深度优化与 Bilibili 风格快捷手势重构。
- [v1.8 Step 1：顶部标签栏 Windows 风格拖拽排序与会话持久化](v1.8-step1-tab-reorder.md)：新增 `TabReorderLogic` 自适应标签宽度（124–220dp）与 55% 覆盖换位/10% 迟滞/边缘自动滚屏引擎、`ExplorerController.reorderPrimaryTab` 会话实时持久化及 `FluentTabStrip` `key(tab.id)` 零中断跟手拖拽排序。
- [v1.8 Step 2：内置归档浏览器选中文件点击「复制」按钮复制与粘贴闭环](v1.8-step2-archive-copy-paste.md)：扩展 `ClipboardState` 支持 `ArchiveClipboardSource`、新增 `ArchiveClipboardTransfer` 四象限传输引擎，并打通归档工具栏、顶部命令栏「复制/粘贴」按钮与 `Ctrl+C`/`Ctrl+V` 快捷键（支持前缀剥离解压到目录及粘贴添加进可写 `.zip`）。
- [v1.8 Step 3：通用文件内容探针 `FileContentInspector` 与全文件任意内置工具打开](v1.8-step3-content-open-any.md)：新增 8 KiB 多后端魔数与结构探针、`FluentOpenWithDialog` 对全部文件（含无后缀）平铺开放全部内置工具并按实际内容推荐置顶、解除归档/MIDI 等后缀硬限并新增内容不匹配友好提示与一键切换推荐工具弹窗。
- [v1.8 Step 4：内置字体查看器（`.ttf` / `.otf` / `.ttc` / `.otc` / `.woff` / `.woff2`）](v1.8-step4-font-viewer.md)：引入轻量 MIT `org.brotli:dec` 实现纯 Kotlin WOFF 1.0 / WOFF 2.0 转码与 OpenType 表解析（`name`/`head`/`OS/2`/`maxp`/`post`/`cmap`）、Win11 阶梯瀑布流/可编辑样张/真实字符集网格、TTC 多子字体切换与右侧预览窗格联动，并在 `/storage/emulated/0/tmp/Fonts` 全部 9 款真实字体上实测通过。
- [v1.8 Step 5：内置视频播放器 `.ts` 深度优化与 Bilibili 风格快捷手势重构](v1.8-step5-ts-video-gestures.md)：扩大 Media3 `TsExtractor` PCR 搜索窗口至 2 MiB + 纯 Kotlin `MpegTsProbe`（188B/192B/33-bit 回绕/PES PTS 回退）根治稀疏 PCR `.ts` `00:00` 与不可拖动问题（覆盖视频/仅播音频/详情栏），迁移底层至 `TextureView` 并重构统一 Bilibili 风格手势（长按 2.0x 临时倍速、双指 0.5x–4.0x 锚点缩放与放大平移、双击任意处播放/暂停、原比例左右滑动精准调进度）。
- [v1.8 Step 6：v1.8.0 全量验收与 R8 Release 发布报告](v1.8-release-acceptance.md)：`211` 项 JVM 单测 + `83` 项真机本机全量回归、`lintDebug`/`lintVitalRelease` 零错误、16 KB ELF 对齐校验、R8 实机冷启动 `268 ms` / `8.99 MB` APK 与 SHA-256 校验清单。

## v1.7 演进规划

- [v1.7 详细实现方案与分步路线图](v1.7-plan.md)：触控模式连续多选优化与「全部取消」按钮、文件/文件夹桌面快捷方式、内置音频播放器 MIDI 支持（系统 Sonivox + 可选 NDK TinySoundFont `.sf2` 音色库），以及内置压缩包管理器升级（原生窗格多列视图、ZIP 原子增删校验与文件夹 ↔ 压缩包双向拖放）。
- [v1.7 Step 1：触控模式连续多选优化与「全部取消」按钮](v1.7-step1-touch-multiselect.md)：新增 `TouchMultiSelectLogic` 快照区间划选与边缘自动滚屏引擎、列表/紧凑左侧复选框列与网格复选框滑动连选、底部零跳动悬浮 Fluent 2 多选操作胶囊（全选/反选/范围连选/填充区间/全部取消）及命令栏溢出菜单「全部取消」。
- [v1.7 Step 2：文件与文件夹创建桌面快捷方式](v1.7-step2-desktop-shortcuts.md)：新增 `DesktopShortcutManager` 与 `DesktopShortcutIconRenderer`（192×192 Fluent 2 自适应分类图标/图片缩略图）、`FluentCreateShortcutDialog` 实时预览配置弹窗、右键/溢出菜单入口、`MainActivity` 冷/热启动深链直达（目录打开与文件自动按默认规则打开）及 HyperOS 权限引导与 Ordinary-First 安全边界。
- [v1.7 Step 3：内置音频播放器 MIDI 格式支持与可选 NDK TinySoundFont `.sf2` 音色库](v1.7-step3-midi-soundfont.md)：新增纯 Kotlin SMF/RMID 元数据与 Tempo Map 解析器、默认系统 Sonivox GM 零体积播放与可选 NDK C++20 MIT `TinySoundFont`（`tsf.h`+`tml.h`）自定义 `.sf2` 高保真/无变调倍速合成引擎、右键直设/播放器内/设置页三入口配置及真机 `/storage/emulated/0/MainFiles/Music/MIDI/` 实测验证。
- [v1.7 Step 4：内置压缩包管理器原生窗格多列视图与 ZIP 引擎增删 / 校验](v1.7-step4-archive-pane-engine.md)：升级压缩包为一等公民标签页/双栏分屏视图、新增 Bandizip 风格 6 列可排序调宽表与底部统计栏、实现 ZIP 非分卷原子添加/删除与全格式流式完整性校验、打通包内文件跨后端预览与一键双栏对照。
- [v1.7 Step 5：文件夹 ↔ 压缩包双向拖放交互与 Bandizip 风格「压缩文件选项」弹窗](v1.7-step5-archive-dnd.md)：扩展 `SystemDragAndDrop` 支持归档条目拖出定向解压（剥离当前虚拟子目录前缀，覆盖双栏/子目录行/导航树/面包屑/标签页），支持拖入压缩包窗格、归档标签页与目录内 `.zip` 行弹出 Bandizip 风格「压缩文件选项」弹窗（打开/新建/添加到当前压缩包 + AES-256/ZipCrypto 密码选项）。
- [v1.7 Step 6：v1.7.0 全量验收与 R8 Release 发布报告](v1.7-release-acceptance.md)：`188` 项 JVM 单测 + `79` 项真机全量回归、`lintDebug`/`lintVitalRelease` 零错误、16 KB ELF 对齐校验、R8 实机冷启动 `220 ms` / `8.69 MB` APK 与 SHA-256 校验清单。

## v1.6 演进规划

- [v1.6 详细实现方案与分步路线图](v1.6-plan.md)：闭环 Issue #4（触控板双指滚动兼容性根治）、左右侧边栏宽度拖拽调节与持久化、Win11 风格右侧预览窗格（支持多页 PDF 实时滚动预览）、详细信息视图顶部列头自定义、内置 PDF 阅读器锚点缩放与左右双页视图，以及内置音乐播放器升级（ExoPlayer 纯音轨内核、视频仅播音频、与其他应用混音及 0–100% 独立相对音量）。
- [v1.6 Step 1：GitHub Issue #4 触控板双指滚动修复与左右侧边栏宽度拖拽持久化](v1.6-step1-trackpad-sidebar-resize.md)：新增 `PointerInputGuards` 指针守卫与 `trackpadUnpressedMouseScroll` 桥接根治平板键盘触控板双指滚动截胡，新增 Root 坐标 1:1 跟踪的 `FluentPaneResizeSplitter` 左右侧栏分隔把手（含双击重置与宽度持久化）。
- [v1.6 Step 2：Win11 风格右侧「预览窗格」与多页 PDF 实时预览](v1.6-step2-preview-pane.md)：新增 `RightPaneMode` 与视图菜单/命令栏/`Alt+P` 互斥切换机制、`FluentPreviewPane` 多页白纸 PDF 连续滚动预览（复用 `PdfDocumentSession` + 150ms 防抖释放 + 跨后端流式直读）、图片/文本/音视频封面预览及预览窗格独立宽度拖拽持久化。
- [v1.6 Step 3：详细信息视图顶部列头自定义（Win11 表头菜单 + 「其他…」列配置弹窗）](v1.6-step3-details-columns.md)：新增 9 项零额外 I/O 列配置模型 `DetailsColumnConfig` 与 JSON 持久化、Win11 表头右键/长按/设置按钮菜单、`FluentColumnChooserDialog` 重排调宽弹窗、单列/全列自适应及表头与列表行同步水平滚动。
- [v1.6 Step 4：内置 PDF 阅读器锚点缩放、35% 缩小下限与左右双页视图](v1.6-step4-pdf-reader.md)：将缩放下限扩展至 `35%–400%`、抽离 `PdfViewportTransformMath` 零漂移水平/垂直锚点缩放引擎（双指中点缩放+平移、按钮/双击视口中点缩放、`Ctrl+滚轮` 光标缩放与非负行回溯）以及单页/左右双页+「封面单独」视图切换与 `±2` 行预取。
- [v1.6 Step 5：内置音乐播放器 ExoPlayer 纯音轨内核、视频仅播音频、混音与独立相对音量](v1.6-step5-music-player.md)：迁移至 `media3-exoplayer` 纯音轨内核与 `VfsMediaDataSourceFactory` 零拷贝流式直读、打通视频「仅播音频」全入口（含视频封面帧回退与混合目录续播）、新增「允许与其他应用同时播放」混音开关与 0–100% 独立相对音量滑块（持久化并联动 Ducking）。
- [v1.6 Step 6：v1.6.0 全量验收与 R8 Release 发布报告](v1.6-release-acceptance.md)：`157` 项 JVM 单测 + `69` 项真机全量回归、`lintDebug`/`lintVitalRelease` 零错误、16 KB ELF 对齐校验、R8 实机冷启动 `250 ms` / `8.47 MB` APK 与 SHA-256 校验清单（同步闭环 Issue #4）。

## v1.5 演进规划

- [v1.5 详细实现方案与分步路线图](v1.5-plan.md)：移除左下角 APK 提取入口与 Win11 剪切图标虚化、Issue #3（SMB 免填共享名枚举与远程大文件 `ProxyFileDescriptor` 流式直连）、内置基础 PDF 查看器（`PdfRenderer`）与内置基础视频播放器（`media3-exoplayer` 纯内核 + 自绘 Fluent 2 UI）。
- [v1.5 Step 1：移除左下角「提取应用安装包」入口与 Win11 剪切文件图标虚化](v1.5-step1-ui-polish-cut-ghost.md)：精简侧栏底部仅保留 `"..."` 溢出菜单 APK 提取入口，详情/紧凑/网格视图剪切图标 `0.42f` 虚化与 `Esc`/复制/粘贴状态闭环。
- [v1.5 Step 2：GitHub Issue #3（SMB 共享名选填自动枚举 + 远程大文件 `ProxyFileDescriptor` 流式供流）](v1.5-step2-issue3-smb-enum-streaming.md)：纯 Kotlin `IPC$` `srvsvc` `NetrShareEnum` 自动列举全部共享文件夹、多共享动态会话池与 `StorageManager.openProxyFileDescriptor` 零拷贝随机读流式外部播放。
- [v1.5 Step 3：内置基础 PDF 查看器与右侧详情栏首页预览](v1.5-step3-pdf-viewer.md)：基于原生 `PdfRenderer` 的零依赖单线程串行渲染与 48 MiB LRU 高清缩放、本地/Root/Shizuku/SMB 流式多后端直读、夜间反色/跳页/API 35+ 密码解锁、红色 PDF 图标与右侧详情栏首页缩略图预览。
- [v1.5 Step 4：内置基础视频播放器（`media3-exoplayer` 纯内核 + 自绘 Fluent 2 UI + SMB 流式直连 + 右侧视频封面预览）](v1.5-step4-video-player.md)：零 `media3-ui` 纯内核集成、多后端随机读流式 `DataSource`（实测 113 MiB / 1.33 GiB / 1.93 GiB SMB 大视频零本地拷贝直连与 50% 中段 Seek）、同目录队列过滤音频、音乐播放器音频焦点互斥、一键沉浸全屏与右侧 16:9 视频封面预览。
- [v1.5 Step 5：v1.5.0 全量验收与 R8 Release 发布报告](v1.5-release-acceptance.md)：`128` 项 JVM 单测 + `61` 项真机全量回归、`lintDebug`/`lintVitalRelease` 零错误、16 KB ELF 对齐校验、R8 实机冷启动 `237 ms` / `8.34 MB` APK 与 SHA-256 校验清单（同步闭环 Issue #3）。

## v1.4 演进规划

- [v1.4 详细实现方案与分步路线图](v1.4-plan.md)：设置页「退出程序」优雅关闭、文件操作撤销/重做（`Ctrl+Z` / `Ctrl+Y`）、压缩包拓展（高级 ZIP 级别/加密/分卷 + `7z`/`tar.bz2`/`tar.xz`）与内置 120Hz 终端模拟器。
- [v1.4 Step 1：设置页「退出程序」与文件操作撤销 / 重做（`Ctrl+Z` / `Ctrl+Y`）](v1.4-step1-undo-exit.md)：内存双栈与 5 类可逆操作（含原子互换批量重命名与复制防误删保护）、命令栏/快捷键/快捷撤销栏接入、设置页优雅退出资源清理链与真机验收。
- [v1.4 Step 2：压缩包功能拓展（高级 ZIP 级别/密码/分卷 + `7z` / `tar.bz2` / `tar.xz`）](v1.4-step2-archive-expansion.md)：引入 `zip4j` + `commons-compress` + `xz`（Apache-2.0/0BSD），支持 ZIP 6 档压缩级别、AES-256/AES-128/ZipCrypto 加密与分卷打包解压、7Z/TAR.BZ2/TAR.XZ 多格式及加密归档解锁弹窗。
- [v1.4 Step 3：内置 120Hz 终端模拟器（自研纯 Kotlin VT 引擎 + 单 Canvas 渲染 + C++20 PTY / Root / Shizuku / SSH）](v1.4-step3-terminal.md)：自研零分配 VT100/xterm-256color 仿真器与单 Canvas 120Hz 批渲染视图（移除 `termlib`）、零回弹窗口内 IME 覆层、点击自动弹出输入法、C++20 PTY / 特权 AIDL 零拷贝 PTY 与 SFTP SSH `ChannelShell`。
- [v1.4 Step 4：v1.4.0 全量验收与 R8 Release 发布报告](v1.4-release-acceptance.md)：`112` 项 JVM 单测 + `52` 项真机全量回归、`lintDebug`/`lintVitalRelease` 零错误、16 KB ELF 对齐校验、R8 实机冷启动 `253 ms` / `7.02 MB` APK 与 SHA-256 校验清单。

## v1.3 演进规划

- [v1.3 详细实现方案与分步路线图](v1.3-plan.md)：Android 11/12 Root `inspect()` 管道化与兼容加固、详细错误诊断报告导出、触控/键鼠模式持久化、用户与系统安装包提取（APK / Split `.apks`）、内置原地覆写 Hex 编辑器与内置基础音乐播放器。
- [v1.3 Step 1：Android 11/12 Root `inspect()` 管道化加固、错误诊断报告导出与交互模式持久化](v1.3-step1-root-diagnostics-input.md)：轻量握手 + `readMountInfoToPipe`、`FLAG_MOUNT_MASTER` 自动兼容回退、脱敏诊断报告导出弹窗及交互模式重启持久化实机验收。
- [v1.3 Step 2：用户与系统安装包提取器（APK / Split `.apks` 批量提取）](v1.3-step2-app-extractor.md)：`QUERY_ALL_PACKAGES` + 国产 ROM `GET_INSTALLED_APPS` 运行时权限引导、单包与 Split `.apks` 零重压缩打包、侧栏固定入口及 HyperOS 真机实测。
- [v1.3 Step 3：内置 Hex 编辑器（原地覆写、大文件稀疏补丁、Root 保权保存与 Data Inspector）](v1.3-step3-hex-editor.md)：AIDL `openFileReadWrite` + `Os.pwrite` 原地保权保存、64 KiB 滑动块连续虚拟滚动、`Canvas.drawGlyphs` 批量渲染、跨块流式查找、LE/BE Data Inspector 及 52 MiB / Root / 120Hz 真机实测。
- [v1.3 Step 4：内置基础音乐播放器（弹窗 + 底部可收起迷你条）与音视频专属图标](v1.3-step4-music-player.md)：零重依赖原生 `MediaPlayer` 多后端播放、同目录队列/倍速/循环/焦点与拔耳机处理、底部可收起迷你条、全新音视频特征图标及 `/storage/emulated/0/MainFiles/Music/` 实机验证。
- [v1.3 Step 5：v1.3.0 全量验收与 R8 Release 发布报告](v1.3-release-acceptance.md)：`93` 项 JVM 单测 + `44` 项真机全量回归、`lintDebug`/`lintVitalRelease` 零错误、R8 实机冷启动 `215 ms` / `6.31 MB` APK 与 SHA-256 校验清单。

## v1.2 演进规划

- [v1.2 详细实现方案与分步路线图](v1.2-plan.md)：蓝牙键盘 `Ctrl+*` 与鼠标框选根治、键盘方向键/回车导航、Issue #2 修复、Shizuku/Root APK 特权安装、内置「外部打开」选择器与默认打开方式、SMB/SFTP/FTP/FTPS 远程文件系统与版本详情页。
- [v1.2 Step 1：蓝牙键盘快捷键根治、鼠标空白区框选、键盘导航与 Issue #2 修复](v1.2-step1-input-issue2.md)：窗口级 `dispatchKeyEvent` 快捷键分发、`PointerEventPass.Initial` 鼠标空白区框选、方向键/`Shift+方向键`/`Enter` 导航、Root/Shizuku 通用路径路由与平板实机验收。
- [v1.2 Step 2：Shizuku / Root 模式流式特权安装 APK](v1.2-step2-privileged-apk-install.md)：AIDL `cmd package install -S` 流式安装管道、跨后端 APK 元信息解析、Fluent 2 安装确认与进度弹窗及平板实机安装验收。
- [v1.2 Step 3：内置「外部打开」应用选择器与按文件类型默认打开方式](v1.2-step3-open-with-defaults.md)：`FluentOpenWithDialog` 真实应用图标发现与 MIME 筛选、按扩展名持久化默认规则、失效组件自动回退与设置中心规则管理。
- [v1.2 Step 4：SFTP / SMB 远程文件系统](v1.2-step4-sftp-smb.md)：`smbj` + `mwiede/jsch` 驱动、`AndroidKeyStore` AES-256-GCM 凭据加密、双端流式 `FileJobManager`、侧栏网络驱动器管理及平板直连 `K:\Shared` 实机验收。
- [v1.2 Step 5：v1.2.0 全量验收与 R8 Release 发布报告](v1.2-release-acceptance.md)：涵盖 Step 4.5 版本详情页、Step 4.6 FTP/FTPS 协议支持、`74` 项 JVM 单测 + `33` 项真机全量回归 + SFTPGo 实测、R8 实机冷启动 `235 ms` 与 APK 校验清单。

## v1.1 演进规划

- [v1.1 详细实现方案与分步路线图](v1.1-plan.md)：配置与设置页、沉浸式状态栏与会话标签页持久化、快速访问固定、C++20 文件夹大小递归统计、系统级拖拽（Issue #1）、内置文本编辑器与内置图片查看器。
- [v1.1 Step 1：设置中心、沉浸式状态栏与历史标签页持久化](v1.1-step1-settings-session.md)：零依赖 JSON 持久化、`FluentSwitch` 与设置弹窗、沉浸式状态栏、防抖实时保存/冷启动恢复与重置验证。
- [v1.1 Step 2：快速访问固定/排序与 C++20 / Root / Shizuku 文件夹大小递归统计](v1.1-step2-quickaccess-folder-stats.md)：`FTS3` 64 字节管道流式递归统计、硬链接去重/符号链接环防护、Root/Shizuku AIDL 管道扩展、快速访问固定/排序与属性/详情栏集成验证。
- [v1.1 Step 3：系统级拖拽升级（Issue #1）](v1.1-step3-system-drag-drop.md)：行/网格零冲突直接起拖、Win11 浮卡拖拽阴影、跨应用 `content://` 双向流转与文件夹/侧栏/面包屑/标签栏全界面投放实测。
- [v1.1 Step 4：内置文本编辑器、内置图片查看器与默认打开方式联动](v1.1-step4-editor-image-viewer.md)：默认打开路由器、原地 FD 安全保存（保留 inode/权限/SELinux）与轻量语法着色编辑器、OOM 安全/EXIF 扶正内置图片查看器与平板实机验收。
- [v1.1 Step 5：v1.1.0 全量验收与 R8 Release 发布报告](v1.1-release-acceptance.md)：`47` 项 JVM 单测 + `22` 项真机测试、`lintDebug`/`lintVitalRelease` 0 错误、R8 Release 实机冷启动 `218 ms` / 120Hz 滑动 `9 ms`（掉帧 `0.40%`）、APK 校验清单与 Issue #1 闭环。

## 阶段验证记录

- [Phase 1：Fluent 2 设计系统与平板双模交互](phase1-fluent2-ui.md)：控件体系、键鼠/触控双模交互、双栏与平板实机验证记录。
- [Phase 2：0ms 选中优化与 C++ POSIX 普通存储只读 VFS](phase2-ordinary-vfs.md)：`FTS1` 原生目录协议、真实存储卷、异步缩略图/文本预览、外部打开与 10,000 条真机实测。
- [Phase 3：文件操作引擎、前台任务管理器与双栏拖放](phase3-file-jobs.md)：C++ POSIX 写原语、可暂停/取消流式引擎、冲突弹窗、`dataSync` 前台服务、Win11 进度浮窗与跨栏拖放实测。
- [Phase 4：超级用户后端（RootService + Shizuku）、挂载视图与权限编辑](phase4-privileged-backends.md)：统一 AIDL 特权 IPC、`libsu 6.0.0` `uid=0` 管道目录流与零拷贝 FD、动态 `/proc/self/mountinfo` 视图与 POSIX/SELinux 属性弹窗实测。
- [Phase 5：C++20 递归搜索与实时监听、归档浏览解压、校验和与开发者工具](phase5-devtools-search-archive.md)：`FTS2` 原生递归搜索、`inotify` 活跃目录监听、ZIP/TAR/TAR.GZ/GZ 归档引擎、单遍多算法哈希比对、50 MiB 分页文本/JSON/Hex/APK 查看器与正则批量重命名实测。
- [Phase 6：性能压测、多窗口打磨与 v1.0.0 Release 发布验收报告](phase6-v1-release-acceptance.md)：冷启动 `208 ms`、万级列表 `342 ms` / 递归搜索 `6 ms`、64 MiB 拷贝 `313.7 MiB/s`、Root 断连重连容错、多窗口/自动换行打磨与 `3.37 MB` R8 Release APK 校验清单。
