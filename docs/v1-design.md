# FTS File Manager 首版详细实现方案

## 1. 产品定位与首版范围

FTS File Manager 是一款**面向开发者、平板优先、采用 Windows 11 Fluent 2 视觉与操作体系、支持超级用户环境**的 Android 原生文件资源管理器。

- **技术栈**：原生 Kotlin + Jetpack Compose（自建轻量 Fluent 2 WinUI 3 控件层）+ Android NDK C++（高速 POSIX 元数据读取与事件监听）+ `libsu 6.0.0`（可选显式 RootService）+ 可选 Shizuku 后端。
- **目标平台**：Android 10 及以上（`minSdk 29`，`compileSdk / targetSdk 36`），构建 `arm64-v8a` 与 `x86_64`。首版真机开发与验收优先面向高分大屏平板（当前调试机为 `Xiaomi 24018RPACC / sheng`，Android 16，横屏 `1219×813 dp`），同时在竖屏与窄分屏下保持自适应降级可用。
- **首版核心范围**：
  1. 高度还原 Win11 文件资源管理器的核心布局与效率操作（多标签、命令栏、可编辑分段面包屑、可折叠导航树、可调列宽详细信息表、右侧详情/预览栏、状态栏、双栏 Split View）。
  2. 键鼠（悬停、单击选中/双击打开、右键菜单、矩形框选、全套快捷键）与触控（单击进入、图标/长按多选、防误触热区）双模自适应交互。
  3. 统一 VFS 抽象：覆盖普通共享存储 / 应用目录、SAF、可选 Shizuku（免 Root 访问 `/Android/data` 与 `/data/local/tmp`）、以及显式授权的 `libsu RootService` + C++ POSIX/SELinux 核心。
  4. 完整文件操作与前台任务引擎（新建、复制、剪切/移动、重命名、删除、冲突策略、进度浮窗/通知、暂停与取消）及外部打开能力。
  5. 面向开发者的增强视图与工具（POSIX 权限/UID:GID/SELinux Context/符号链接展示与编辑、Root 挂载视图、当前目录 `inotify` 实时刷新、只读文本/日志/JSON/APK 元数据预览、批量重命名与路径快速复制）。
- **首版明确不做（留待 v2 评估）**：SMB/SFTP/WebDAV 远程网络挂载、云盘 OAuth 同步、完整内置代码 IDE、音视频转码与全局内容全文检索（全局文件名搜索与空间分析未来通过联动 `rtpath` / `disksize-android` 实现）。

---

## 2. UI 架构：Jetpack Compose + 自建 Fluent 2 WinUI 3 设计系统

### 2.1 为什么基于 `compose.foundation` 自建 Fluent 2 层

- Microsoft 官方 Fluent UI Android 面向 Office 移动端而非 Win11 资源管理器；Material 3 的圆角、高留白、FAB 与 BottomSheet 交互范式与 Win11 桌面效率工具冲突。
- 基于 `androidx.compose.foundation` 自建精简的 `ui.fluent2` 包（约 12～15 个核心原语），可精确控制 `1dp` 低透明描边、紧凑信息密度、键鼠焦点框、悬停态与自定义弹出菜单，同时零额外框架升级负担；Token 数值与控件行为可参考 [compose-fluent](open-source-references.md#compose-fluent) 与 WinUI 3 规范。

### 2.2 Fluent 2 视觉 Token 与材质策略

| 视觉要素 | Android 落地策略 |
| --- | --- |
| **Layered Neutral Surfaces（模拟 Mica）** | 定义四层中性表面阶梯：`LayerBase`（窗口/标签栏底层）→ `LayerChrome`（命令栏与导航栏）→ `LayerContent`（主文件表与内容卡片，带 `1dp` `SurfaceStrokeDefault`）→ `LayerElevated`（浮层、菜单、弹窗）。深/浅两套色板，允许叠加低饱和 Accent Tint（默认 Win11 蓝 `#0067C0` / 深色 `#4CC2FF`，支持跟随系统动态色开关）。 |
| **Acrylic 浮层** | 右键菜单、溢出菜单、任务进度浮窗在 Android 12+（API 31+）使用 `RenderEffect` 实时背景模糊 + 半透明噪点/着色层；API 29–30 优雅降级为高不透明度 `LayerElevated` + 细描边阴影。 |
| **排版与密度** | 遵循 Fluent 2 Type Ramp（Caption `12sp`、Body `14sp`、BodyStrong `14sp SemiBold`、Subtitle `16–18sp`），文件名支持等宽路径/权限列（`FontFamily.Monospace`）用于对齐 `rwxr-xr-x`、大小、时间戳与 SHA-256。 |
| **图标体系** | 采用开源 **Fluent System Icons**（Regular/Filled 两套状态）作为矢量图标资源，目录、符号链接、只读挂载、Root 徽章与常见开发文件类型具备清晰区分。 |
| **窗口级响应断点** | `Expanded`（≥840dp，平板横屏）：三栏（左树 + 中列表 + 可选右详情/双栏）；`Medium`（600–839dp，平板竖屏/半屏）：可折叠左抽屉 + 详细信息表；`Compact`（<600dp，窄分屏/手机）：单列紧凑列表 + 底部/侧边详情抽屉。 |

### 2.3 Win11 Explorer 四区布局骨架

```text
┌───────────────────────────────────────────────────────────────────────────┐
│ [Tab 1: Download ×] [Tab 2: /data/local/tmp (ROOT) ×] [+]   [双栏] [⚙]   │  ← Tab Strip
├───────────────────────────────────────────────────────────────────────────┤
│ [+ 新建▾] | [✂] [📄] [📋] [✎] [🗑] | [↕ 排序▾] [⊞ 视图▾] [.*] [•••] [🛡Root] │  ← Command Bar
├───────────────────────────────────────────────────────────────────────────┤
│ [←] [→] [↑] [↻] │ 内部存储 ▸ Android ▸ data          │ [🔍 过滤当前目录...] │  ← Navigation & Breadcrumb
├─────────────────┬────────────────────────────────────┬────────────────────┤
│ ▸ ★ 快速访问     │ 名称 ▴     │ 修改日期   │ 权限   │ 大小 │  [图标/缩略图]     │
│   • Download    │ 📁 app     │ 12-01 22:10│ rwxr-x │  —   │  build.gradle.kts  │
│   • Documents   │ 🔗 latest  │ 12-01 21:05│ lrwxrwx│  —   │  路径 / 符号链接    │
│ ▾ 💾 存储位置    │ 📄 main.kt │ 12-01 20:40│ rw-r-- │ 4.2K │  权限: 0644 u0_a.. │
│   • 内部存储     │                                    │    │  SELinux Context   │
│   • /Android/data│   (支持列宽拖拽、框选、悬停复选框)   │    │  [文本/图片快速预览]│
│ ▾ 🛡 Root 视图   │                                    │    │  [计算 SHA-256]    │
│   • / (rootfs)  │                                    │    │                    │
│   • /data/data  │                                    │    │                    │
├─────────────────┴────────────────────────────────────┴────────────────────┤
│ 42 个项目 │ 已选中 3 项 (12.4 MiB) │ 上下文: Root (rw, /data) │ [≡] [⊞]    │  ← Status Bar
└───────────────────────────────────────────────────────────────────────────┘
```

### 2.4 键鼠与触控双模交互契约

应用通过 `PointerType`（`Mouse` / `Stylus` / `Touch`）动态区分单次交互意图，并允许用户在设置中锁定模式：

| 交互场景 | 鼠标 / 触控板 / 键鼠模式（默认） | 手指触控模式（默认） |
| --- | --- | --- |
| **单击行** | 选中当前项（更新右侧详情栏） | 直接进入目录 / 打开文件 |
| **双击行** | 进入目录 / 打开文件 | —（可通过设置切换为“桌面模式”） |
| **多选** | 悬停复选框、`Ctrl` 点选、`Shift` 范围选、空白处拖拽**矩形框选** | 点击左侧图标区域进入多选、长按项勾选、顶部多选全选/反选 |
| **上下文菜单** | 鼠标右键在指针位置弹出 Acrylic `MenuFlyout` | 长按项或点击行尾 `⋮` 弹出同款 `MenuFlyout` |
| **地址栏** | 点击空白区或 `Ctrl+L` 切换为可编辑绝对路径，支持 `Enter` 跳转与 `Esc` 取消 | 点击路径栏空白区或编辑图标切换编辑态，提供一键复制路径 |
| **核心快捷键** | `Ctrl+C/X/V/A`、`F2` 重命名、`Del` 删除、`Ctrl+T/W/Tab` 标签切换、`Alt+←/→`、`Backspace` 上一级、`Ctrl+L` 地址栏、`Ctrl+F` 过滤、`F5` 刷新、`Space` 预览栏开关、`Alt+Enter` 属性 | — |

---

## 3. 软件分层与模块边界

首版采用单 `:app` Gradle 模块配合清晰包边界（保持同步和构建速度，待体积增长后可平滑拆分为独立 Gradle 子模块）：

```text
app/src/main/
├── aidl/io/github/eltancex/ftsfilemanager/ipc/
│   ├── IRootFsService.aidl          # libsu RootService 控制与 FD 通道
│   └── IShizukuFsService.aidl       # 可选 Shizuku UserService 通道
├── cpp/
│   ├── CMakeLists.txt
│   ├── posix_fs.cpp / .h            # readdir + fstatat(AT_SYMLINK_NOFOLLOW) / statx / renameat2 / chmod / chown / lgetxattr
│   ├── mount_probe.cpp / .h         # /proc/self/mountinfo 解析与挂载读写/边界探测
│   ├── dir_watch.cpp / .h           # 单目录/活动标签 inotify 监听（复用 rtpath 思路）
│   └── jni_bridge.cpp               # JNI 封装，供普通进程与 Root/Shizuku 服务共用
└── kotlin/io/github/eltancex/ftsfilemanager/
    ├── MainActivity.kt              # Edge-to-Edge、键鼠/多窗口事件入口
    ├── ui/
    │   ├── fluent2/                 # Token、Surface、CommandBar、TabStrip、MenuFlyout、TreeView、SplitPane、Dialog
    │   ├── explorer/                # 多标签/双栏 StateHolder、文件表、网格、面包屑、详情/预览栏、框选与快捷键
    │   ├── jobs/                    # 任务进度浮窗、冲突确认弹窗、权限编辑弹窗
    │   └── settings/                # 外观、交互模式、权限与诊断页
    ├── vfs/                         # 统一路径模型、VfsBackend 接口、路由器、POSIX/SAF/Shizuku/Root 实现
    ├── privileged/                  # libsu RootService 管理、Shizuku 连接管理、能力探针
    ├── jobs/                        # 前台任务服务、复制/移动/删除/归档执行器、冲突队列
    ├── preview/                     # 缩略图/APK 图标缓存、安全只读文本/Hex/图像预览加载器
    ├── open/                        # ExternalOpener、SelectedDocumentsProvider / FileProvider 流式分享
    └── data/                        # 普通 UID 本地持久化（书签、历史、列配置、偏好设置）
```

---

## 4. VFS 抽象与超级用户安全架构

### 4.1 统一路径与节点模型

借鉴 [MaterialFiles](open-source-references.md#materialfiles) 与 `disksize-android` / `rtpath` 的实践，**绝不解析 `ls` / `stat` Shell 文本输出**，所有本地与特权后端均返回强类型结构体：

- **`FsLocation`**：由 `(backend: AccessBackend, authority/volumeId, normalizedPath, mountNamespaceHint?)` 构成。同一物理路径在 `Ordinary`、`Shizuku`、`Root` 下拥有显式上下文标签，避免权限混淆。
- **`FsEntry`**：
  - 基础元数据：`name`、`rawNameBytes`（保留非法 UTF-8 名称）、`path`、`kind`（File / Directory / Symlink / CharDev / BlockDev / Fifo / Socket / Unknown）、`size`、`allocatedBytes`、`modifiedEpochMs`、`dev`、`ino`、`nlink`。
  - 开发者元数据：`posixMode`（如 `0755`）、`uid`、`gid`、`selinuxContext`（按需查询或属性页加载）、`symlinkTarget`、`symlinkTargetKind`（延迟解析，不自动穿越避免环路）。
  - 访问提示：`isHidden`、`isReadable`、`isWritable`、`isReadOnlyMount`。

### 4.2 四种后端与路由策略

| 后端 | 运行身份 | 覆盖范围 | 传输机制 |
| --- | --- | --- | --- |
| **Ordinary POSIX** | 应用普通 UID | 应用私有目录、已获 `MANAGE_EXTERNAL_STORAGE` 的共享存储 | JNI C++ `posix_fs` / `java.nio.file` 直连 |
| **SAF** | 应用普通 UID | 用户通过 `ACTION_OPEN_DOCUMENT_TREE` 授权的外置 SD/USB/受限目录 | `DocumentsContract` + `ContentResolver` |
| **Shizuku（可选）** | ADB Shell（UID 2000） | `/Android/data`、`/Android/obb`、`/data/local/tmp` 等非 Root 受限路径 | Shizuku `UserService` + AIDL + `ParcelFileDescriptor` |
| **Root（可选）** | `uid=0`（`libsu 6.0.0 RootService`） | 全系统挂载视图（受 SELinux 与加密解锁状态约束） | `libsu RootService` + AIDL 控制 + 管道/FD 批量流式传输（复用 `disksize` / `rtpath` 模式） |

### 4.3 权限边界与防误操作护栏

1. **普通 UID 持有全部应用状态**：书签、浏览历史、缩略图缓存、SQLite 数据库和任务日志始终存于普通 UID 私有目录，且标记不参与云备份。
2. **显式授权、绝不静默提权**：Root 和 Shizuku 均需用户在 UI 显式点击连接；默认启动仅使用普通权限。
3. **标签页级权限标识与警示**：Root 标签页在标签头、地址栏和状态栏展示清晰徽章；若当前目录位于只读挂载（如 `/system`、`/vendor`），禁用写入入口或要求显式确认；对系统关键目录（`/`、`/system`、`/data` 顶层）的删除/覆盖强制二次确认并展示完整路径与条目统计。
4. **零拷贝 FD 传输**：跨进程读取/写入文件内容与生成大文件缩略图均通过 `ParcelFileDescriptor` 传递文件描述符，规避 Binder 1MB 事务上限；大目录列表通过管道流式分批回传，支持随时取消。
5. **挂载命名空间一致性**：延续 [disksize-android](file:///E:/Projects/disksize-android/docs/root-mount-namespace.md) 与 `rtpath` 实测经验，在 Root 连接时记录实际挂载表（`/proc/self/mountinfo`），区分普通进程视角与 Root 进程视角，Root 断开后仅降级对应标签页并保留路径，不影响其他普通标签页。

---

## 5. 文件任务引擎与外部打开

### 5.1 前台任务引擎（`FileJobService`）

- 所有写操作与耗时计算（复制、移动、删除、压缩/解压、批量重命名、递归统计大小、SHA-256 校验）封装为不可变 `FileJobRequest`，交由普通 UID 进程的前台 Service 顺序/并发调度。
- **同卷快速移动**：当源和目标属于同一 `AccessBackend` 且同一 `st_dev` 时，优先调用 `renameat2` / `rename` 原子移动；跨卷或跨后端自动降级为缓冲区流式复制 + 可选保留权限/修改时间 + 复制校验成功后删除源文件。
- **冲突处理**：支持挂起当前任务并向 UI 发出 `ConflictPrompt`（覆盖 / 跳过 / 自动编号保留两者 + 勾选「应用到本次任务全部冲突」）。
- **Win11 风格任务反馈**：在窗口右下角弹出可折叠 Acrylic 任务进度卡片（显示速率、剩余条目、暂停/取消），后台切出时同步 Android 通知栏进度条。

### 5.2 缩略图、预览与外部打开

- **缩略图与图标**：使用三级缓存（内存 LRU + 磁盘私有缓存 + 按需解码），支持图片、视频首帧、APK 图标（`PackageManager.getPackageArchiveInfo`）、PDF 首页；Root 目录下预览默认仅按需通过只读 FD 读取有界字节（例如文本预览默认限制首 512KB + 分块加载），避免把大文件整块读入内存。
- **外部打开**：复用 [rtpath/ExternalOpener.kt](file:///E:/Projects/rtpath/android/app/src/main/kotlin/io/github/eltancex/rtpath/open/ExternalOpener.kt) 与 `SelectedDocumentsProvider` / `FileProvider` 模式：
  - 普通共享存储按 MIME 类型直接构造授权 URI 调用外部应用；
  - 受限/Root 路径通过显式确认后以临时只读代理流或缓存副本（带生命周期清理）交给接收应用，避免泄露目录级权限。

---

## 6. 性能与质量基线

- **万级目录流畅度**：10,000+ 文件目录在 C++ 层流式返回并在后台线程排序，UI 侧 `LazyColumn` 保持 60–120fps 滚动无主线程 I/O 阻塞。
- **测试体系**：
  - JVM 单元测试：路径规范化、冲突重命名规则、排序比较器、权限位解析、任务状态机、VFS 假实现测试。
  - Compose UI 测试：多标签切换、面包屑编辑、快捷键分发、框选与触控多选交互。
  - 真机验证脚本（`tools/`）：在连接的平板上执行可控样本的普通/Root 浏览、复制/移动/冲突、大目录滚动与外部打开自动化检查。

[文档索引](README.md) · [首版实现步骤](v1-implementation-steps.md) · [开源实现参考](open-source-references.md)
