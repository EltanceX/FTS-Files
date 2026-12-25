# FTS Files (FTS File Manager)

[![Release](https://img.shields.io/badge/release-v1.8.0-0067C0?style=flat-square)](https://github.com/EltanceX/FTS-Files/releases/tag/v1.8.0)
[![Android](https://img.shields.io/badge/Android-10%2B%20(API%2029--36)-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/)
[![Stack](https://img.shields.io/badge/Kotlin%20%2B%20Compose%20%2B%20C%2B%2B20-7F52FF?style=flat-square)](#核心特性)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue?style=flat-square)](LICENSE)

面向开发者的 **Windows 11 Fluent 2 风格 Android 平板优先文件资源管理器**。基于原生 **Kotlin + Jetpack Compose + Android NDK C++20** 从零构建，还原 Win11 24H2 文件资源管理器的多标签、双栏与键鼠/触控交互体验，内建普通存储、`Shizuku`（UID 2000）、`libsu 6.0.0 RootService`（`uid=0`）以及 **SMB2/3、SFTP (SSH)、FTP / FTPS** 统一虚拟文件系统后端。

---

## 实机截图

| 亮色模式 · Win11 Fluent 2 主界面 & 动态 Root 挂载视图 | 暗色模式 · POSIX / UID:GID / SELinux 权限编辑矩阵 |
| :---: | :---: |
| ![亮色模式实机截图](docs/images/screenshot-light-explorer.png) | ![暗色模式开发者权限弹窗](docs/images/screenshot-dark-permissions.png) |

> 以上截图均采自 **Xiaomi Pad（Android 16 / API 36，3048×2032，KernelSU）** 上运行的 R8 混淆 Release 版（`v1.8.0` `arm64-v8a` 含内置字体查看器与 WOFF2 转码、`.ts` 优化与 B 站手势视频播放器、MIDI/TinySoundFont `.sf2` 音乐播放器、原生多列复制/双向拖放压缩包管理器、通用内容探针与全文件打开、触控连续多选与桌面快捷方式、锚点缩放双页 PDF 查看器、Win11 预览窗格与列自定义、120Hz 终端、SMB/SFTP 零拷贝流式直连、Hex 编辑器与 APK 提取器为 `8.99 MB`）。

---

## 核心特性

### 1. Win11 24H2 Fluent 2 平板优先界面与双模交互
- **零第三方 UI 控件依赖 & Win11 工作区深度定制**：自建 `ui.fluent2` 亮/暗双色板、自绘 Fluent 矢量图标集（含高辨识度音视频、PDF、字体、压缩归档与 APK 专属徽标）与完整桌面级控件（**融合式多标签栏支持 Windows 风格拖拽排序与会话持久化**、分段面包屑与 `Ctrl+L` 路径编辑、命令栏、可折叠导航树、**左右侧边栏宽度拖拽调节与双击重置持久化**、**详细信息表头右键/长按自定义列与同步水平滚动**、紧凑列表 / 大图标网格、**Win11 风格「预览窗格」（支持多页 PDF 实时连续滚动预览与字体实时样张预览）与「详细信息窗格」互斥切换**、状态栏多选总大小统计与浮层菜单）。
- **0ms 即时响应 & 持久化键鼠/触控双模（含触控连续多选、全部取消与触控板双指滚动兼容）**：窗口级硬件键盘事件分发保障蓝牙键盘 `Ctrl+*` 100% 稳定触发，内置 `PointerInputGuards` 与触控板无按键双指滑动桥接完美兼容平板外设键盘触控板；支持方向键 / `Shift+方向键` / `Home` / `End` / `PageUp` / `PageDown` 焦点导航与 `Enter` 直达打开、悬停高亮、0ms 单击选中 / 双击打开、`Ctrl`/`Shift` 多选、右键菜单、鼠标空白区矩形框选与 **Win11 风格剪切文件图标半透明虚化**；触控模式支持单击直达、**复选框列单指滑动连续多选（带边缘 56dp 自动滚屏与零残留区间快照）**、**底部悬浮 Fluent 2 多选胶囊（全选 / 反选 / 范围连选 / 填充区间 / 全部取消）** 与命令栏「全部取消」(`Esc`)，**模式切换支持持久化，重启后自动恢复**。
- **双栏 Split View、系统级拖拽、桌面快捷方式与多窗口**：支持左右分栏拖拽比例、文件行/网格直接起拖（Win11 圆角计数浮卡阴影）、拖入子文件夹/侧栏导航/快速访问（拖拽即固定）/面包屑/标签栏、**文件夹 ↔ 压缩包双向拖放**，支持通过 `SelectedDocumentsProvider`（`DRAG_FLAG_GLOBAL_URI_READ`）与外部应用/多窗口双向拖出与拖入文件，并支持为任意文件或文件夹**创建自定义名称与 Fluent 2 自适应分类图标/缩略图的 Android 桌面快捷方式**（冷/热启动深链直达并适配 HyperOS 权限引导）。
- **设置中心、版本详情、默认打开方式与优雅退出 (`Ctrl+,`)**：支持浅色/深色/跟随系统主题、沉浸式状态栏全屏铺满、启动时恢复上次标签页与双栏会话（或每次重置默认标签页）、快速访问项固定排序、按文件类型默认打开规则管理、二级「版本详情」页（运行环境诊断复制、离线更新日志与 GitHub Releases 外部跳转），以及底部「退出程序」一键优雅停止全部会话/后台服务并释放资源。

### 2. C++20 高性能原生 VFS、递归统计、搜索与实时监听
- **`FTS1` 原生目录列表协议**：通过 C++20 `opendir`/`readdir` + `fstatat(AT_SYMLINK_NOFOLLOW)` 打包紧凑小端二进制包跨 JNI 回传，万级目录流畅浏览且彻底杜绝符号链接死循环。
- **`FTS2` 递归高速搜索引擎**：迭代式 BFS + 未命中常规文件跳过 `fstatat` + `(st_dev, st_ino)` 防环，支持关键词 / 通配符 (`*?`) / 正则 / 体积 / 类型过滤与随时中止，且通过匿名管道同样适用于 Root 与 Shizuku 目录；目录过滤框同步支持 `*.kt`、`ext:apk,zip`、`type:dir`、`>10m` 等组合语法。
- **`FTS3` 文件夹大小递归统计与多选总大小统计**：C++20 迭代式 BFS + `(st_dev, st_ino)` 硬链接去重与环路防护，经 64 字节管道流式实时回传逻辑大小、磁盘占用空间与文件/目录/链接数，支持随时中止并完整覆盖普通存储、Shizuku 与 Root 目录（集成于属性弹窗、右侧详情栏及状态栏多选总大小统计——含文件夹时仅手动点击后触发）。
- **Linux `inotify` 活跃目录自动刷新**：底层基于 `inotify` + `eventfd` 监听当前活跃普通目录，外部（如 ADB shell）修改文件后 1 秒内自动刷新，切换目录立即释放 watch。

### 3. 安全隔离的超级用户后端（Ordinary-first）与特权 APK 安装
- **永不静默提权**：应用冷启动始终以普通 UID 运行，全部缓存与 UI 状态均归属普通进程；Root（`libsu 6.0.0` + `Shell.FLAG_MOUNT_MASTER`）与 Shizuku（`13.1.5` UserService）均需显式点击连接/断开；`/Android/data`、`/Android/obb` 与 `/data/local/tmp` 自动复用已连接的 Root 或 Shizuku 后端。
- **突破 1 MB Binder 上限 & Android 11/12 兼容加固**：目录列表、递归搜索与 `/proc/self/mountinfo` 挂载表全部经 `ParcelFileDescriptor` 匿名管道流式传输，彻底消除 Android 11/12 高挂载设备上的 Binder 缓冲区溢出；支持 `FLAG_MOUNT_MASTER` 自动兼容降级、断连检测与**离线脱敏错误诊断报告一键导出**。
- **Shizuku / Root 流式特权安装 APK**：在特权进程内经 stdin 管道直接执行 `cmd package install -S`（零 shell 注入），支持普通存储及 `/data/local/tmp`、`/Android/data` 内 APK 安装，附带 Fluent 2 安装确认、`-r`/`-t`/`-d`/`-g` 选项与实时日志。
- **动态 Root 挂载视图 & 权限编辑**：实时解析 `/proc/self/mountinfo` 展示分区文件系统与 `RO` 只读徽标；支持 `3×3 rwx` + `SUID/SGID/Sticky` 矩阵、`UID:GID`（`lchown`）、`SELinux Context`（`lsetxattr`）编辑及创建符号链接。

### 4. 远程文件系统（SMB2/3 · SFTP · FTP / FTPS）
- **四协议原生支持 & SMB 免填共享名枚举**：集成 `smbj`（SMB 2.0.2–3.1.1，兼容 Windows 共享/NAS 匿名与 NTLM；**留空共享名时自动经 `IPC$` `srvsvc` 列举服务器全部共享文件夹**，同一会话无缝跨共享浏览）、`mwiede/jsch`（SFTP 密码/OpenSSH 私钥 + TOFU SHA-256 主机密钥校验）与 `commons-net`（FTP、显式 FTPS `AUTH TLS`、隐式 FTPS 直连 TLS + TOFU SHA-256 证书指纹校验，支持 `MLSD`/UTF-8 与 PASV/PORT 模式）。
- **硬件级凭据加密**：网络驱动器密码与私钥口令全部使用平台原生 `AndroidKeyStore` AES-256-GCM 加密落盘，绝不明文保存。
- **双端流式互传与零拷贝大文件流式播放**：升级双端 `(sourceOps, targetOps)` 文件任务引擎，支持 **本地 ↔ SMB ↔ SFTP ↔ FTP/FTPS ↔ Root** 任意跨端拷贝/移动/拖拽；基于原生 `StorageManager.openProxyFileDescriptor` 与块缓存随机读源实现 **SMB/SFTP 多 GB 大视频与 PDF 零拷贝流式供流与随机 Seek**（本地 0 字节拷贝、无需明文端口），既可供内置视频/PDF 查看器直连，也可直接拉起外部播放器播放。

### 5. 文件任务引擎、内置外部打开选择器与开发者工具链
- **通用文件内容探针、全文件任意内置打开与默认规则**：内置 8 KiB 多后端魔数与结构探针 `FileContentInspector`，Fluent 2「打开方式」选择器对**所有文件（含无后缀与改后缀文件）平铺开放全部内置工具**并按真实内容置顶推荐，打开时再按内容实际校验并提供友好不匹配提示与一键切换；同时聚合外部已安装应用真实图标，支持 MIME 分类筛选与勾选「始终使用此方式打开 `.xxx` 文件」（卸载自动清理回退）。
- **流式文件操作、撤销/重做 (`Ctrl+Z` / `Ctrl+Y`) 与前台服务**：支持新建、重命名、复制、剪切/移动（同卷 `renameat2` 快路径 + 跨卷流式拷贝）、删除（Root 路径二次警告）、同名冲突决策（替换/跳过/保留两者 + 应用到全部）、暂停/取消与 `dataSync` 前台任务浮窗；单文件/原子批量重命名、移动、复制（带修改校验防误删）与新建空文件/目录支持内存级双栈撤销与重做。
- **Bandizip 风格原生多列压缩包管理器、复制粘贴与双向拖放（纯 Apache-2.0 / 0BSD）**：压缩包作为一等公民标签页 / 双栏分屏视图打开，展示 6 列可排序可调宽信息表（**名称+精准图标/加密徽章、压缩后大小、原始大小、类型、修改日期、压缩率**）、底部统计栏、包内文件跨后端一键预览与一键「双栏对照」；支持 `.zip` / `.apk` / `.jar` / `.7z` / `.tar` / `.tar.gz` / `.tgz` / `.gz` / `.tar.bz2` / `.bz2` / `.tar.xz` / `.xz` 浏览、全格式无落盘流式完整性校验、单选/全量解压与多格式打包（ZIP 支持 6 档级别、AES-256 / AES-128 / ZipCrypto 加密与分卷）；**支持在归档浏览器内选中条目后直接点击「复制」按钮或 `Ctrl+C`，再粘贴解压到任意文件夹或粘贴添加到其他可写 `.zip`**；非分卷 `.zip` 支持安全原子添加/删除，且支持 **文件夹 → 压缩包窗格/标签页/`.zip` 文件行** 弹出 Bandizip 风格「压缩文件选项」弹窗与 **压缩包 → 文件夹/导航树/面包屑/标签页** 剥离前缀拖出定向解压（内置全格式 Zip-Slip / Tar-Slip 防护）。
- **内置 120Hz 单 Canvas 终端模拟器 (`` Ctrl+` ``)**：零第三方 UI 控件依赖，自研纯 Kotlin 零分配 VT100 / xterm-256color / TrueColor 终端仿真器 + 单 Canvas 批渲染视图，原生支持本地 C++20 NDK PTY、已连 Root / Shizuku AIDL 零拷贝 PTY 与已连 SFTP SSH `ChannelShell`；具备多标签会话、底部保活迷你胶囊、平板快捷功能键栏、点击自动弹出输入法与零回弹 120Hz IME 动画。
- **单遍多算法校验和与比对**：单遍流式计算 `CRC32` / `MD5` / `SHA-1` / `SHA-256` / `SHA-512`，粘贴预期哈希自动识别算法并校验一致/不匹配。
- **内置高性能文本编辑器、Hex 编辑器、图像/PDF/字体查看器、音视频播放器与安装包提取器**：
  - **内置基础视频播放器（`.ts` 深度优化 + Bilibili 风格手势）**：基于 `androidx.media3:media3-exoplayer` 纯内核（零 `media3-ui`，100% 自绘 Fluent 2 `TextureView` 覆层与一键沉浸全屏），**扩大 `TsExtractor` PCR 搜索窗口至 2 MiB 并结合纯 Kotlin `MpegTsProbe`（188B/192B/33-bit 回绕/PES PTS 回退）彻底解决稀疏 PCR `.ts` 显示 `00:00` 与不可拖动问题**；支持 **Bilibili 风格快捷手势（长按 2.0x 临时倍速、双指 0.5x–4.0x 任意比例锚点缩放与放大平移、双击任意处播放/暂停、原比例左右滑动精准调进度）**、本地/Root/Shizuku 零拷贝 FD 及 SMB/SFTP 零拷贝流式直连、同目录队列、`0.5x–2.0x` 倍速、`适应/填充/原始` 画面比例、硬件快捷键与音乐播放器互斥音频焦点；右侧详情栏同步展示 16:9 视频封面帧与时长/分辨率。
  - **内置字体查看器（含 WOFF/WOFF2 & 右侧预览联动）**：原生支持 `.ttf` / `.otf` / `.ttc` / `.otc` / `.woff` / `.woff2`（集成轻量 MIT `org.brotli:dec` 纯 Kotlin WOFF 1.0/2.0 转码与 OpenType `name`/`head`/`OS/2`/`maxp`/`post`/`cmap` 表解析），提供 Win11 阶梯瀑布流、自定义样张（12–96sp 字号调节）、真实字符集网格与字形放大卡、TTC/OTC 多子字体切换、浅/深色画布切换与同目录切字；右侧「预览窗格」与「详细信息窗格」同步实时渲染字体样张。
  - **内置 PDF 查看器**：基于 Android 原生 `PdfRenderer`（零三方重库），单线程串行渲染 + 48 MiB LRU 高清缩放（**`35%–400%` 零漂移锚点缩放：双指中点缩放+平移、单击按钮/双击视口中点缩放、`Ctrl+滚轮` 光标缩放**）、**单页 / 左右双页视图（附「封面单独」开关）**、页码跳转、柔和夜间反色与 API 35+ 密码解锁，支持本地/Root/Shizuku/SMB/SFTP 流式直读；右侧「预览窗格」同步提供多页连续白纸实时预览。
  - **内置文本编辑器**：采用原生 `DynamicLayout` 增量排版引擎，内建 `O(可见行)` 同步行号槽、异步防抖语法着色、超长单行极速纯文本保护与一键 **格式化 XML / JSON**、右侧可拖拽 Win11 滚动条与 `OverScroller` 惯性快滑、查找/替换（`Ctrl+F` / `Ctrl+H`）、合并撤销/重做、UTF-8 BOM 与 LF/CRLF 保留；保存采用内存备份 + 原地 FD 覆写（`O_WRONLY | O_TRUNC`），完整保留原有 `inode`、POSIX 权限、`UID:GID` 与 `SELinux Context`；超阈值（可配 `1–8 MiB`）自动降级至只读分页查看器。
  - **内置原地 Hex 编辑器**：专注安全原地覆写（不改变文件长度），采用 64 位连续虚拟滚动 + `64 KiB` 滑动 LRU 块缓存 + `Canvas.drawGlyphs` 120Hz 批量渲染，支持百 MB 级大文件与 Root/Shizuku 路径 `Os.pwrite` 原地保权保存、稀疏补丁撤销/重做、跨块流式 Hex/UTF-8 查找与 LE/BE Data Inspector。
  - **内置图片查看器**：直连三态 `PosixOpsAdapter`（普通 / Shizuku / Root 图像直看，不向外部泄露特权 URI），基于 `inJustDecodeBounds` + `inSampleSize` 防 OOM 自动降采样与 EXIF 方向自动扶正，支持双指捏合/双击/滚轮缩放（`0.5x ~ 8x`）、拖拽平移、90° 旋转、透明棋盘格切换与同目录左右切图。
  - **内置音乐播放器（含 MIDI & 可选 `.sf2` 音色库）**：基于 `media3-exoplayer` 纯音轨内核（禁用视频轨解码、0 体积增量），实现应用内播放弹窗 + 底部可收起迷你条，**支持 `.mid`/`.midi`/`.rmi`/`.smf` MIDI 播放（纯 Kotlin SMF/Tempo Map 解析、默认系统 Sonivox GM 零体积播放 + NDK C++20 MIT `TinySoundFont` 可选自定义 `.sf2` 音色库高保真合成与无变调倍速热切换）**、支持以「仅播音频」形式打开视频文件、**「允许与其他应用同时播放」混音开关**、**独立 `0%–100%` 相对音量控制条（与系统 Ducking 乘算联动）**、切目录/切标签页续播、封面与编解码参数展示、同目录队列、循环/随机、`0.5x–2.5x` 倍速与耳机拔出自动暂停，兼容普通路径、Root/Shizuku 零拷贝 FD 与 SMB/SFTP 2 GB+ 零拷贝流式直读。
  - **用户与系统安装包提取器**：支持单 APK 与 App Bundle Split `.apks` 零重压缩批量提取，内置国产 ROM `GET_INSTALLED_APPS` 运行时权限申请与引导，收拢于顶部命令栏 `"..."` 溢出菜单中一键直达。
- **OOM 安全大文件查看器 & APK 深度解析**：基于 `FileChannel.position()` `O(1)` 随机分页浏览 50 MiB+ 大文件，支持 **文本/日志（带行号与自动换行开关）**、**JSON 格式化校验（兼容 UTF-8 BOM）**、**16 字节对齐 Hex + ASCII（支持 `0x...`/`64k` 偏移跳转）** 与 **APK 解析**（ABI、DEX、签名 SHA-256、权限清单）。
- **正则批量重命名 (`Ctrl+R`)**：支持正则捕获组 `$1`、序号模板 `{n:03}`、前后缀、大小写转换、保留扩展名与实时冲突检测预览表。

---

## 真机性能实测（v1.8.0）

实测设备：Xiaomi Pad `24018RPACC`（Android 16 / API 36，`arm64-v8a`，3048×2032，120Hz，KernelSU）。

| 指标 | 实测结果 | 备注 |
| --- | --- | --- |
| Release APK 体积 (`arm64-v8a`) | **`8.99 MB`** | R8 混淆 + 资源收缩 + 16 KB ELF 对齐（`x86_64` `8.98 MB` / `universal` `10.08 MB`） |
| Release 冷启动耗时（3 次中位数） | **`268 ms`** | `am start -W`（`298 / 251 / 268 ms`） |
| Release 内存占用（Dalvik / Native Heap） | **`6.4 MiB` / `29.3 MiB`** | 3048×2032 屏 Total PSS `173.5 MiB` |
| SMB `1.93 GiB` 视频流式直连与 50% Seek | **本地 `0 B` 拷贝** | 零拷贝提取封面/元信息 + ExoPlayer 流式秒开与中段 Seek，按需读 `< 96 MiB` |
| 内置终端 120Hz 快速上下滑动 | **`0.00%` 掉帧（P50 `4.31 ms`）** | 220 帧 `0` 掉帧，自研纯 Kotlin VT + 单 Canvas 批渲染 |
| 内置终端软键盘弹出 / 收回动画 | **`0.00%` 掉帧（0 px 回弹）** | 134 帧 `0` 掉帧，窗口内单管线 `WindowInsets` 零重排 |
| 内置 Hex 编辑器 120Hz 连续快滑 | **`P50 12–13ms` / `P90 16–17ms`** | `Canvas.drawGlyphs` + `64 KiB` 滑动块缓存，大文件零白屏 |
| 内置文本编辑器 24K XML 惯性快滑 | **`11 ms`（掉帧 `1.76%`）** | 170 帧 `90th=16ms`，原生 `DynamicLayout` + `OverScroller` |
| 10,000 文件目录列表 (`FTS1`) | **`342 ms`** | 3 次中位数（C++20 原生协议） |
| 10,000 文件递归通配符搜索 (`FTS2`) | **`6 ms`** | 扫描 10,000 项命中 100 项 |
| 64 MiB 流式拷贝速率 | **`313.7 MiB/s`**（`204 ms`） | 运行堆内存仅 `16 MiB` |
| 64 MiB 单遍 5 算法哈希 | **`247.1 MiB/s`**（`259 ms`） | CRC32 + MD5 + SHA-1/256/512 |

完整压测数据与自动化测试清单（`211` 项 JVM 单元测试 + `83` 项真机全量回归）见 [v1.8.0 发布验收报告](docs/v1.8-release-acceptance.md)、[v1.7.0 发布验收报告](docs/v1.7-release-acceptance.md)、[v1.6.0 发布验收报告](docs/v1.6-release-acceptance.md)、[v1.5.0 发布验收报告](docs/v1.5-release-acceptance.md)、[v1.4.0 发布验收报告](docs/v1.4-release-acceptance.md)、[v1.3.0 发布验收报告](docs/v1.3-release-acceptance.md)、[v1.2.0 发布验收报告](docs/v1.2-release-acceptance.md)、[v1.1.0 发布验收报告](docs/v1.1-release-acceptance.md) 与 [v1.0.0 发布验收报告](docs/phase6-v1-release-acceptance.md)。

---

## 常用快捷键

| 快捷键 | 功能 |
| --- | --- |
| `↑/↓/←/→` / `Shift+方向键` / `Enter` | 键盘焦点选文件 / 连续扩选 / 打开文件或进入目录 |
| `Ctrl+L` | 编辑地址栏路径 |
| `Ctrl+F` / `Ctrl+Shift+F` | 当前目录实时过滤 / C++ 原生递归搜索 |
| `Ctrl+T` / `Ctrl+W` / `Ctrl+Tab` | 新建 / 关闭 / 切换标签页 |
| `Ctrl+Shift+S` | 开启或关闭双栏 Split View |
| `Alt+←` / `Alt+→` / `Backspace` | 后退 / 前进 / 上一级目录 |
| `Ctrl+C` / `Ctrl+X` / `Ctrl+V` / `Ctrl+A` | 复制 / 剪切 / 粘贴 / 全选 |
| `Ctrl+Z` / `Ctrl+Y` | 撤销 / 重做最近的文件操作（重命名、移动、复制、新建） |
| `` Ctrl+` `` | 在当前目录打开内置 120Hz 终端模拟器（本地 / Root / Shizuku / SSH） |
| `Ctrl+Shift+N` / `F2` / `Ctrl+R` / `Del` | 新建文件夹 / 重命名 / 正则批量重命名 / 删除 |
| `Alt+Enter` | 打开属性、文件夹大小统计与开发者权限 (`chmod`/`chown`/`SELinux`) |
| `Ctrl+,` | 打开 Fluent 2 设置中心（外观、沉浸式状态栏、启动会话、默认打开方式） |
| `Alt+P` / `Alt+Shift+P` / `Space` | 切换 Win11 右侧「预览窗格」/「详细信息窗格」/ 快速开关右侧窗格 |
| `Ctrl+H` / `F5` / `F1` (`Ctrl+/`) | 隐藏项 / 刷新 / 快捷键说明 |

---

## 构建、测试与安装

### 环境要求

| 组件 | 基线版本 |
| --- | --- |
| Android SDK | Android 10+（`minSdk 29`，`compileSdk / targetSdk 36`） |
| JDK | OpenJDK 21 |
| Gradle / AGP / Kotlin | 9.3.1 / 9.1.0 / 2.4.0 |
| Android NDK / CMake | 28.2.13676358 / 3.22.1 |
| 支持 ABI | `arm64-v8a`、`x86_64` |

### 在 Windows PowerShell 中构建

```powershell
# 1. 配置当前终端的 Android SDK 与 JDK 环境
. ./tools/enter-android-env.ps1 `
  -AndroidSdk 'I:\Software\Android\SDK' `
  -Jdk 'D:\Software Environment\java21'

# 2. 构建 Debug APK、运行 JVM 单元测试（211 项）与 Android Lint
./gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug

# 3. 构建 v1.8.0 R8 Release 分 ABI + Universal APK 并生成 SHA256SUMS.txt
#    （可选配置环境变量 FTS_KEYSTORE_PATH / FTS_KEYSTORE_PASSWORD / FTS_KEY_ALIAS / FTS_KEY_PASSWORD 使用正式发布签名）
./tools/build-release-apks.ps1

# 4. 覆盖安装到已连接设备（保留已有 Root/KSU 授权）
adb devices
./tools/install-android-apk.ps1 -Serial '<device-id>' `
  -Apk 'app/build/outputs/apk/release/app-arm64-v8a-release.apk'
adb -s '<device-id>' shell am start -W -n io.github.eltancex.ftsfilemanager/.MainActivity
```

> 若设备已授权 ADB Shell 使用 `su`，可向 `install-android-apk.ps1` 追加 `-UseRoot` 通过 `pm install -r` 覆盖安装。

---

## 文档索引

- [文档总目录](docs/README.md)
- [v1.8 路线图与实施文档](docs/v1.8-plan.md)：[Step 1 标签栏拖拽排序](docs/v1.8-step1-tab-reorder.md) · [Step 2 归档复制粘贴](docs/v1.8-step2-archive-copy-paste.md) · [Step 3 内容探针与全文件打开](docs/v1.8-step3-content-open-any.md) · [Step 4 内置字体查看器](docs/v1.8-step4-font-viewer.md) · [Step 5 `.ts` 优化与 B 站视频手势](docs/v1.8-step5-ts-video-gestures.md) · [v1.8.0 发布验收报告](docs/v1.8-release-acceptance.md)
- [v1.7 路线图与实施文档](docs/v1.7-plan.md)：[Step 1 触控连续多选与全部取消](docs/v1.7-step1-touch-multiselect.md) · [Step 2 桌面快捷方式](docs/v1.7-step2-desktop-shortcuts.md) · [Step 3 MIDI 与 `.sf2` 音色库](docs/v1.7-step3-midi-soundfont.md) · [Step 4 压缩包原生多列窗格](docs/v1.7-step4-archive-pane-engine.md) · [Step 5 压缩包双向拖放](docs/v1.7-step5-archive-dnd.md) · [v1.7.0 发布验收报告](docs/v1.7-release-acceptance.md)
- [v1.6 路线图与实施文档](docs/v1.6-plan.md)：[Step 1 Issue #4 触控板双指滚动与侧栏调宽](docs/v1.6-step1-trackpad-sidebar-resize.md) · [Step 2 Win11 预览窗格](docs/v1.6-step2-preview-pane.md) · [Step 3 详细信息列头自定义](docs/v1.6-step3-details-columns.md) · [Step 4 PDF 锚点缩放与双页视图](docs/v1.6-step4-pdf-reader.md) · [Step 5 音乐播放器增强](docs/v1.6-step5-music-player.md) · [v1.6.0 发布验收报告](docs/v1.6-release-acceptance.md)
- [v1.5 路线图与实施文档](docs/v1.5-plan.md)：[Step 1 界面精简与剪切虚化](docs/v1.5-step1-ui-polish-cut-ghost.md) · [Step 2 Issue #3 SMB 免填共享与流式供流](docs/v1.5-step2-issue3-smb-enum-streaming.md) · [Step 3 内置 PDF 查看器](docs/v1.5-step3-pdf-viewer.md) · [Step 4 内置视频播放器](docs/v1.5-step4-video-player.md) · [v1.5.0 发布验收报告](docs/v1.5-release-acceptance.md)
- [v1.4 路线图与实施文档](docs/v1.4-plan.md)：[Step 1 退出程序与文件撤销/重做](docs/v1.4-step1-undo-exit.md) · [Step 2 压缩包功能拓展](docs/v1.4-step2-archive-expansion.md) · [Step 3 内置 120Hz 终端模拟器](docs/v1.4-step3-terminal.md) · [v1.4.0 发布验收报告](docs/v1.4-release-acceptance.md)
- [v1.3 路线图与实施文档](docs/v1.3-plan.md)：[Step 1 Root 加固、诊断导出与交互模式持久化](docs/v1.3-step1-root-diagnostics-input.md) · [Step 2 安装包提取器](docs/v1.3-step2-app-extractor.md) · [Step 3 内置 Hex 编辑器](docs/v1.3-step3-hex-editor.md) · [Step 4 内置音乐播放器与音视频图标](docs/v1.3-step4-music-player.md) · [v1.3.0 发布验收报告](docs/v1.3-release-acceptance.md)
- [v1.2 路线图与实施文档](docs/v1.2-plan.md)：[Step 1 键鼠与 Issue #2](docs/v1.2-step1-input-issue2.md) · [Step 2 特权 APK 安装](docs/v1.2-step2-privileged-apk-install.md) · [Step 3 内置打开选择器](docs/v1.2-step3-open-with-defaults.md) · [Step 4 SMB/SFTP 远程存储](docs/v1.2-step4-sftp-smb.md) · [v1.2.0 发布验收报告](docs/v1.2-release-acceptance.md)
- [v1.1 路线图与实施文档](docs/v1.1-plan.md)：[Step 1 设置与会话](docs/v1.1-step1-settings-session.md) · [Step 2 快速访问与文件夹统计](docs/v1.1-step2-quickaccess-folder-stats.md) · [Step 3 系统级拖拽](docs/v1.1-step3-system-drag-drop.md) · [Step 4 文本编辑器与图片查看器](docs/v1.1-step4-editor-image-viewer.md) · [v1.1.0 发布验收报告](docs/v1.1-release-acceptance.md)
- [首版详细实现方案](docs/v1-design.md) · [分阶段实现步骤](docs/v1-implementation-steps.md) · [开源项目参考](docs/open-source-references.md)
- 首版阶段验证记录：[Phase 1](docs/phase1-fluent2-ui.md) · [Phase 2](docs/phase2-ordinary-vfs.md) · [Phase 3](docs/phase3-file-jobs.md) · [Phase 4](docs/phase4-privileged-backends.md) · [Phase 5](docs/phase5-devtools-search-archive.md) · [Phase 6 v1.0.0 验收报告](docs/phase6-v1-release-acceptance.md)

---

## 开源协议

本项目采用 **[Apache License 2.0](LICENSE)** 开源协议发布。详见仓库根目录下的 [LICENSE](LICENSE) 文件。
