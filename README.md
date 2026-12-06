# FTS Files (FTS File Manager)

[![Release](https://img.shields.io/badge/release-v1.1.0-0067C0?style=flat-square)](https://github.com/EltanceX/FTS-Files/releases/tag/v1.1.0)
[![Android](https://img.shields.io/badge/Android-10%2B%20(API%2029--36)-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/)
[![Stack](https://img.shields.io/badge/Kotlin%20%2B%20Compose%20%2B%20C%2B%2B20-7F52FF?style=flat-square)](#核心特性)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue?style=flat-square)](LICENSE)

面向开发者的 **Windows 11 Fluent 2 风格 Android 平板优先文件资源管理器**。基于原生 **Kotlin + Jetpack Compose + Android NDK C++20** 从零构建，还原 Win11 24H2 文件资源管理器的多标签、双栏与键鼠/触控交互体验，并内建普通存储、`Shizuku`（UID 2000）与 `libsu 6.0.0 RootService`（`uid=0`）三态隔离文件系统后端。

---

## 实机截图

| 亮色模式 · Win11 Fluent 2 主界面 & 动态 Root 挂载视图 | 暗色模式 · POSIX / UID:GID / SELinux 权限编辑矩阵 |
| :---: | :---: |
| ![亮色模式实机截图](docs/images/screenshot-light-explorer.png) | ![暗色模式开发者权限弹窗](docs/images/screenshot-dark-permissions.png) |

> 以上截图均采自 **Xiaomi Pad（Android 16 / API 36，3048×2032，KernelSU）** 上运行的 R8 混淆 Release 版（`v1.1.0` `arm64-v8a` 为 `3.61 MB`）。

---

## 核心特性

### 1. Win11 24H2 Fluent 2 平板优先界面与双模交互
- **零第三方 UI 控件依赖**：自建 `ui.fluent2` 亮/暗双色板、自绘 Fluent 矢量图标集与完整桌面级控件（融合式多标签栏、分段面包屑与 `Ctrl+L` 路径编辑、命令栏、可折叠导航树、可调列宽详情表 / 紧凑列表 / 大图标网格、右侧详情预览栏、状态栏与浮层菜单）。
- **0ms 即时响应 & 键鼠/触控双模**：桌面键鼠支持悬停高亮、0ms 单击选中 / 双击打开、`Ctrl`/`Shift` 多选、右键菜单、空白处矩形框选与完整 Win11 快捷键；触控模式支持单击直达、复选框多选与平滑滚动。
- **双栏 Split View、系统级拖拽与多窗口**：支持左右分栏拖拽比例、文件行/网格直接起拖（Win11 圆角计数浮卡阴影）、拖入子文件夹/侧栏导航/快速访问（拖拽即固定）/面包屑/标签栏，支持通过 `SelectedDocumentsProvider`（`DRAG_FLAG_GLOBAL_URI_READ`）与外部应用/多窗口双向拖出与拖入文件。
- **设置中心、沉浸式状态栏与会话管理 (`Ctrl+,`)**：支持浅色/深色/跟随系统主题、沉浸式状态栏全屏铺满、启动时恢复上次标签页与双栏会话（或每次重置默认标签页），以及侧栏快速访问项固定、取消固定与上下排序。

### 2. C++20 高性能原生 VFS、递归统计、搜索与实时监听
- **`FTS1` 原生目录列表协议**：通过 C++20 `opendir`/`readdir` + `fstatat(AT_SYMLINK_NOFOLLOW)` 打包紧凑小端二进制包跨 JNI 回传，万级目录流畅浏览且彻底杜绝符号链接死循环。
- **`FTS2` 递归高速搜索引擎**：迭代式 BFS + 未命中常规文件跳过 `fstatat` + `(st_dev, st_ino)` 防环，支持关键词 / 通配符 (`*?`) / 正则 / 体积 / 类型过滤与随时中止，且通过匿名管道同样适用于 Root 与 Shizuku 目录；目录过滤框同步支持 `*.kt`、`ext:apk,zip`、`type:dir`、`>10m` 等组合语法。
- **`FTS3` 文件夹大小递归统计**：C++20 迭代式 BFS + `(st_dev, st_ino)` 硬链接去重与环路防护，经 64 字节管道流式实时回传逻辑大小、磁盘占用空间与文件/目录/链接数，支持随时中止并完整覆盖普通存储、Shizuku 与 Root 目录（集成于属性弹窗与右侧详情栏）。
- **Linux `inotify` 活跃目录自动刷新**：底层基于 `inotify` + `eventfd` 监听当前活跃普通目录，外部（如 ADB shell）修改文件后 1 秒内自动刷新，切换目录立即释放 watch。

### 3. 安全隔离的超级用户后端（Ordinary-first）
- **永不静默提权**：应用冷启动始终以普通 UID 运行，全部缓存与 UI 状态均归属普通进程；Root（`libsu 6.0.0` + `Shell.FLAG_MOUNT_MASTER`）与 Shizuku（`13.1.5` UserService）均需显式点击连接/断开。
- **突破 1 MB Binder 上限**：目录列表与递归搜索经 `ParcelFileDescriptor` 管道流式传输，大文件跨进程/跨后端读写经 `ParcelFileDescriptor` 零拷贝传输。
- **动态 Root 挂载视图 & 权限编辑**：实时解析 `/proc/self/mountinfo` 展示分区文件系统与 `RO` 只读徽标；支持 `3×3 rwx` + `SUID/SGID/Sticky` 矩阵、`UID:GID`（`lchown`）、`SELinux Context`（`lsetxattr`）编辑及创建符号链接。

### 4. 文件任务引擎与内置开发者工具链
- **流式文件操作与前台服务**：支持新建、重命名、复制、剪切/移动（同卷 `renameat2` 快路径 + 跨卷流式拷贝）、删除（Root 路径二次警告）、同名冲突决策（替换/跳过/保留两者 + 应用到全部）、暂停/取消与 `dataSync` 前台任务浮窗。
- **压缩归档虚拟浏览、解压与打包**：零额外依赖支持 `.zip` / `.apk` / `.jar` / `.tar` / `.tar.gz` / `.tgz` / `.gz` 虚拟目录浏览、单选/全量解压及 `.zip`/`.tar.gz`/`.tar` 打包（完整兼容 POSIX `ustar` + PAX 长路径/UTF-8，内置 Zip-Slip / Tar-Slip 防护）。
- **单遍多算法校验和与比对**：单遍流式计算 `CRC32` / `MD5` / `SHA-1` / `SHA-256` / `SHA-512`，粘贴预期哈希自动识别算法并校验一致/不匹配。
- **内置高性能文本编辑器 & 图像查看器**：
  - **内置文本编辑器**：采用原生 `DynamicLayout` 增量排版引擎，内建 `O(可见行)` 同步行号槽、异步防抖语法着色、超长单行极速纯文本保护与一键 **格式化 XML / JSON**、右侧可拖拽 Win11 滚动条与 `OverScroller` 惯性快滑、查找/替换（`Ctrl+F` / `Ctrl+H`）、合并撤销/重做、UTF-8 BOM 与 LF/CRLF 保留；保存采用内存备份 + 原地 FD 覆写（`O_WRONLY | O_TRUNC`），完整保留原有 `inode`、POSIX 权限、`UID:GID` 与 `SELinux Context`；超阈值（可配 `1–8 MiB`）自动降级至只读分页查看器。
  - **内置图片查看器**：直连三态 `PosixOpsAdapter`（普通 / Shizuku / Root 图像直看，不向外部泄露特权 URI），基于 `inJustDecodeBounds` + `inSampleSize` 防 OOM 自动降采样与 EXIF 方向自动扶正，支持双指捏合/双击/滚轮缩放（`0.5x ~ 8x`）、拖拽平移、90° 旋转、透明棋盘格切换与同目录左右切图。
- **OOM 安全大文件查看器 & APK 深度解析**：基于 `FileChannel.position()` `O(1)` 随机分页浏览 50 MiB+ 大文件，支持 **文本/日志（带行号与自动换行开关）**、**JSON 格式化校验（兼容 UTF-8 BOM）**、**16 字节对齐 Hex + ASCII（支持 `0x...`/`64k` 偏移跳转）** 与 **APK 解析**（ABI、DEX、签名 SHA-256、权限清单）。
- **正则批量重命名 (`Ctrl+R`)**：支持正则捕获组 `$1`、序号模板 `{n:03}`、前后缀、大小写转换、保留扩展名与实时冲突检测预览表。

---

## 真机性能实测（v1.1.0）

实测设备：Xiaomi Pad `24018RPACC`（Android 16 / API 36，`arm64-v8a`，3048×2032，KernelSU）。

| 指标 | 实测结果 | 备注 |
| --- | --- | --- |
| Release APK 体积 (`arm64-v8a`) | **`3.61 MB`** | R8 混淆 + 资源收缩（`x86_64` `3.60 MB` / `universal` `4.65 MB`） |
| Release 冷启动耗时（3 次中位数） | **`218 ms`** | `am start -W`（`218 / 212 / 219 ms`） |
| Release 冷启动快速滑动帧耗 | **`9 ms`（掉帧 `0.40%`）** | 250 帧 `90th=12ms` / `95th=13ms` / `99th=17ms` |
| Release 内存占用（Dalvik / Native Heap） | **`6.7 MiB` / `10.4 MiB`** | 3048×2032 屏 Total PSS `139.8 MiB` |
| 内置编辑器 24K XML 惯性快滑 | **`11 ms`（掉帧 `1.76%`）** | 170 帧 `90th=16ms`，原生 `DynamicLayout` + `OverScroller` |
| 10,000 文件目录列表 (`FTS1`) | **`342 ms`** | 3 次中位数（C++20 原生协议） |
| 10,000 文件递归通配符搜索 (`FTS2`) | **`6 ms`** | 扫描 10,000 项命中 100 项 |
| 64 MiB 流式拷贝速率 | **`313.7 MiB/s`**（`204 ms`） | 运行堆内存仅 `16 MiB` |
| 64 MiB 单遍 5 算法哈希 | **`247.1 MiB/s`**（`259 ms`） | CRC32 + MD5 + SHA-1/256/512 |

完整压测数据与自动化测试清单（`47` 项 JVM 单元测试 + `22` 项真机仪器化测试）见 [v1.1.0 发布验收报告](docs/v1.1-release-acceptance.md) 与 [v1.0.0 发布验收报告](docs/phase6-v1-release-acceptance.md)。

---

## 常用快捷键

| 快捷键 | 功能 |
| --- | --- |
| `Ctrl+L` | 编辑地址栏路径 |
| `Ctrl+F` / `Ctrl+Shift+F` | 当前目录实时过滤 / C++ 原生递归搜索 |
| `Ctrl+T` / `Ctrl+W` / `Ctrl+Tab` | 新建 / 关闭 / 切换标签页 |
| `Ctrl+Shift+S` | 开启或关闭双栏 Split View |
| `Alt+←` / `Alt+→` / `Backspace` | 后退 / 前进 / 上一级目录 |
| `Ctrl+C` / `Ctrl+X` / `Ctrl+V` / `Ctrl+A` | 复制 / 剪切 / 粘贴 / 全选 |
| `Ctrl+Shift+N` / `F2` / `Ctrl+R` / `Del` | 新建文件夹 / 重命名 / 正则批量重命名 / 删除 |
| `Alt+Enter` | 打开属性、文件夹大小统计与开发者权限 (`chmod`/`chown`/`SELinux`) |
| `Ctrl+,` | 打开 Fluent 2 设置中心（外观、沉浸式状态栏、启动会话、默认打开方式） |
| `Ctrl+H` / `Space` / `F5` / `F1` (`Ctrl+/`) | 隐藏项 / 详情栏 / 刷新 / 快捷键说明 |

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

# 2. 构建 Debug APK、运行 JVM 单元测试（47 项）与 Android Lint
./gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug

# 3. 构建 v1.1.0 R8 Release 分 ABI + Universal APK 并生成 SHA256SUMS.txt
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
- [v1.1 路线图与实施文档](docs/v1.1-plan.md)：[Step 1 设置与会话](docs/v1.1-step1-settings-session.md) · [Step 2 快速访问与文件夹统计](docs/v1.1-step2-quickaccess-folder-stats.md) · [Step 3 系统级拖拽](docs/v1.1-step3-system-drag-drop.md) · [Step 4 文本编辑器与图片查看器](docs/v1.1-step4-editor-image-viewer.md) · [v1.1.0 发布验收报告](docs/v1.1-release-acceptance.md)
- [首版详细实现方案](docs/v1-design.md) · [分阶段实现步骤](docs/v1-implementation-steps.md) · [开源项目参考](docs/open-source-references.md)
- 首版阶段验证记录：[Phase 1](docs/phase1-fluent2-ui.md) · [Phase 2](docs/phase2-ordinary-vfs.md) · [Phase 3](docs/phase3-file-jobs.md) · [Phase 4](docs/phase4-privileged-backends.md) · [Phase 5](docs/phase5-devtools-search-archive.md) · [Phase 6 v1.0.0 验收报告](docs/phase6-v1-release-acceptance.md)

---

## 开源协议

本项目采用 **[Apache License 2.0](LICENSE)** 开源协议发布。详见仓库根目录下的 [LICENSE](LICENSE) 文件。
