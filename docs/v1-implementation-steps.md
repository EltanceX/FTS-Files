# FTS File Manager 首版实现步骤

遵循「先跑通 Fluent 2 平板壳子与普通只读浏览，再做文件写任务，再接入超级用户后端，最后打磨开发者增强与真机验收」的渐进节奏。每个阶段都对应一个可独立构建、在调试平板上实际运行并验收的里程碑。

---

## 本机环境与调试平板基线

| 项目 | 当前已核验配置 |
| --- | --- |
| 工作区路径 | `E:\Projects\fts-filemanager` |
| Android SDK | `I:\Software\Android\SDK`（Platform 36 / 37.0，Build Tools `36.0.0`） |
| Android NDK / CMake | `I:\Software\Android\SDK\ndk\28.2.13676358` / `3.22.1` |
| Android Studio | `I:\Software\Android\Studio` |
| JDK（Gradle 构建） | `D:\Software Environment\java21`（OpenJDK 21.0.7 LTS） |
| 构建基线 | Gradle `9.3.1` / AGP `9.1.0` / Kotlin `2.4.0` / Compose BOM `2025.08.01` |
| 目标平台 | `minSdk 29`、`compileSdk / targetSdk 36`，ABI：`arm64-v8a`、`x86_64` |
| 调试平板 | Xiaomi `24018RPACC`（`sheng`，序列号 `7b9a982f`），Android 16（API 36），`arm64-v8a`，`2032×3048` @ 400 dpi（横屏 `1219×813 dp`） |
| 参考项目 | `E:\Projects\disksize-android`、`E:\Projects\rtpath` |

---

## Phase 0：仓库初始化、构建基线与能力探针

- **核心任务**：
  1. 初始化纯 Kotlin + Jetpack Compose + C++ NDK Android 工程（包名 `io.github.eltancex.ftsfilemanager`），配置 Gradle Wrapper（9.3.1）、AGP 9.1.0、Kotlin 2.4.0、Compose Compiler、CMake 3.22.1 与 `libsu 6.0.0` 依赖通道。
  2. 复刻参考项目的 PowerShell 工具脚本到 `tools/`（`enter-android-env.ps1`、`install-android-apk.ps1`），并配置 `.gitignore` 忽略 `local.properties`、`.local/` 与构建产物。
  3. 搭建最小可运行 Win11 Fluent 2 壳子页面与本机/C++ JNI 能力探针（探测当前应用 UID、ABI、存储权限状态、C++ POSIX `statx`/`readdir` 可用性及设备窗口 dp 断点）。
- **验收标准**：
  - `./gradlew :app:assembleDebug`、`testDebugUnitTest`、`lintDebug` 通过。
  - 在 `Xiaomi 24018RPACC` 真机安装并启动，主界面呈现 Fluent 2 深/浅主题骨架，且 C++ JNI 探针正确回显系统与权限信息。

## Phase 1：Fluent 2 设计系统与 Win11 平板交互壳子

- **核心任务**：
  1. 完善 `ui.fluent2` 模块：深浅两套 Layered Neutral Surface 色板、Accent 色、1dp Stroke、Fluent 2 排版、API 31+ Acrylic 浮层容器、Fluent System Icons 矢量集。
  2. 实现核心 Win11 Explorer 控件：`FluentTabStrip`（多标签 + 双栏开关）、`FluentCommandBar`（含溢出菜单）、`FluentBreadcrumbBar`（分段面包屑 + `Ctrl+L` 编辑态）、`FluentTreeView`（左导航栏）、`FluentDetailsTable`（表头排序 + 列宽拖拽）、`FluentContextMenu`、`FluentStatusBar`。
  3. 用可控内存假数据源（Mock VFS）把**键鼠交互**（悬停高亮、单击选中/双击打开、右键菜单、`Ctrl`/`Shift` 多选、空白处矩形框选、快捷键）和**触控交互**（单击进入、图标/长按多选、响应式断点）全部调顺并写 UI 测试。
- **验收标准**：
  - 在平板横屏（`1219×813 dp`）、竖屏（`813×1219 dp`）及分屏窗口下布局无错位、无截断；
  - 外接鼠标/键盘与纯手指触控均符合契约，核心交互有自动化 Compose 测试覆盖。

## Phase 2：普通权限 VFS 浏览、详情预览与外部打开

- **核心任务**：
  1. 实现 C++ `posix_fs`（`readdir` + `fstatat(AT_SYMLINK_NOFOLLOW)` + 权限/UID/GID/符号链接目标读取）与 Kotlin `OrdinaryPosixVfsBackend`。
  2. 接入 `MANAGE_EXTERNAL_STORAGE` 引导、存储卷探测（`StorageManager`）与基础 SAF 文档树挂载入口。
  3. 接通多标签真实浏览、前进/后退/向上历史栈、当前目录实时过滤、隐藏文件开关、多种排序（名称自然排序、修改时间、类型、大小、权限）及右侧 Details 栏。
  4. 实现异步缩略图/APK 图标缓存、轻量图片与有界只读文本/JSON 预览，以及借鉴 `rtpath` 的 `ExternalOpener` + `FileProvider` 外部打开与路径复制。
- **验收标准**：
  - 在真机上顺畅浏览 10,000+ 文件目录且滚动不掉帧；符号链接不触发死循环；支持多标签独立历史和外部应用打开常见文件。

## Phase 3：文件操作引擎与前台任务管理器

- **核心任务**：
  1. 实现 `FileJobService`（前台 Service + 通知栏进度）及写操作执行器：新建文件/文件夹、重命名、复制、剪切/移动（同卷 `renameat2` 快路径 + 跨卷流式拷贝）、删除（二次确认）。
  2. 实现剪贴板会话（支持跨标签、跨双栏粘贴）和标准冲突决策流（替换 / 跳过 / 保留两者 + 应用到全部）。
  3. 实现 Win11 风格右下角 Acrylic 任务进度浮窗，支持暂停、取消、错误详情展开与重试。
  4. 补充跨应用/双栏内拖拽移动与复制（Android `dragAndDropSource` / `dragAndDropTarget`）。
- **验收标准**：
  - 在真机受控测试目录上通过创建、大文件复制/取消、跨目录移动、同名冲突、批量删除与双栏拖拽验证；取消或异常中断后不破坏源文件。

## Phase 4：超级用户后端（`libsu RootService` + Shizuku）

- **核心任务**：
  1. 移植 `disksize-android` / `rtpath` 已验证的 `libsu 6.0.0` `RootService` + AIDL 通道与管道/FD 流式传输，复用同一 C++ `posix_fs` 与 `mount_probe` 核心；实现显式 Root 连接、断开检测与异常恢复。
  2. 接入可选 **Shizuku** `UserService` 后端，使未 Root 设备也能以 UID 2000 浏览和编辑 `/Android/data`、`/Android/obb` 与 `/data/local/tmp`。
  3. 在左导航栏加入「Root 挂载视图」（展示实际挂载点、文件系统类型与 `ro`/`rw` 状态），标签头与状态栏清晰区分 Normal / Shizuku / Root 上下文。
  4. 实现开发者属性编辑：POSIX 权限（八进制 + `rwx` 勾选矩阵 `chmod`）、所有者（`chown`）、SELinux Context 查看/修改（`lgetxattr`/`lsetxattr`）以及符号链接创建。
  5. 为只读挂载与高风险系统路径增加写操作护栏与二次确认。
- **验收标准**：
  - 在真机 KernelSU/Magisk 环境下可显式连接 Root 浏览 `/data/data`、`/data/local/tmp`、`/system`，并通过 FD 完成大文件读写、权限修改与安全断开；应用数据库与缩略图仍严格归属普通 UID。

## Phase 5：开发者效率增强（实时刷新、压缩包与内置预览）

- **核心任务**：
  1. 复用 `rtpath` 的 C++ `inotify` 机制，为**当前活跃标签页目录**提供轻量实时监听（新建/修改/重命名/删除自动增量刷新列表，后台或切目录立即释放 watch）。
  2. 支持常见归档格式（`zip`、`tar`、`tar.gz`、`7z` / `zst` 按依赖评估）只读虚拟浏览与解压/打包任务。
  3. 增强右侧与全屏内置只读预览器：大日志/文本分块查看、JSON 格式化、简单 Hex 十六进制视图、APK 包信息与权限清单查看、文件哈希（MD5 / SHA-1 / SHA-256）计算。
  4. 加入正则表达式批量重命名工具（带实时变更预览表与冲突检测），并预留与 `rtpath`（全局搜索）及 `disksize-android`（目录空间分析）的 Intent 联动入口。
- **验收标准**：
  - 在 ADB shell 中修改当前打开目录的文件时，平板界面在 1 秒内自动刷新；内置预览打开 50MB 日志不 OOM；批量重命名与压缩包解压任务可正常取消。

## Phase 6：性能压测、键盘/多窗口打磨与 v1 发布验收

- **核心任务**：
  1. 在 `Xiaomi 24018RPACC` 上完成完整验收矩阵：冷启动耗时、万级目录加载耗时、大文件拷贝速率、内存峰值、多窗口/分屏切换、Root 强杀恢复与权限撤销降级。
  2. 打磨 Android 桌面窗口模式（Freeform / 多窗口实例）与全套快捷键提示面板（`Ctrl+/` 或 `F1`）。
  3. 生成 `arm64-v8a`、`x86_64` 与通用 Release APK 校验流程，整理真机验证报告至 `docs/`。

[文档索引](README.md) · [首版实现方案](v1-design.md) · [开源实现参考](open-source-references.md)
