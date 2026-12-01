# 开源实现与本地基线参考

核查日期：2026-12-02。联网检索表明，Android 生态中尚无成熟的「原生运行 + Win11 Fluent 2 布局 + 平板优先 + 开发者/Root」开源文件管理器，因此本项目按**底层 VFS/Root**、**Compose 特权接入**、**Win11 Fluent 2 UX 标杆**、**Fluent 2 组件库**与**本地已验证资产**五个维度分别对标参考。

---

## 1. Android 底层 VFS 与超级用户架构标杆

### MaterialFiles
- **仓库**：[zhanghai/MaterialFiles](https://github.com/zhanghai/MaterialFiles)（GPL-3.0，Kotlin / Java）
- **核心价值**：Android 开源文件管理器架构标杆。
- **重点借鉴**：
  - 以 **`java.nio.file`（NIO.2）** 抽象统一普通本地存储、SAF、归档、远程协议、**`libsu` RootService** 与 **Shizuku**，完全避免解析 `ls` / `cp` 文本输出。
  - 完整处理 Linux 文件系统语义：符号链接（不误穿透）、POSIX 权限、UID/GID、SELinux Context 与跨权限流式外部打开（`FileProvider`）。
- **本项目取舍**：借鉴其强类型 VFS 抽象、Shizuku/libsu 路由策略和 Linux 语义处理；为兼容本机既有 C++ 扫描/监听资产，本地与 Root 目录遍历和 `inotify` 采用轻量 C++ NDK 核心而非纯 Java 回退实现。

---

## 2. Jetpack Compose + Root / Shizuku 现代参考

以下项目均基于 **Kotlin + Jetpack Compose**（UI 为 Material 3，非 Fluent 2），适合参考 Compose 状态组织、双栏、拖拽与 Shizuku / `libsu` 集成方式：

| 项目 | 仓库 | 主要技术特征 | 可借鉴点 |
| --- | --- | --- | --- |
| **ROSE** | [NarayanChetri/ROSE](https://github.com/NarayanChetri/ROSE) | Compose + `libsu` + Shizuku | 同时整合 `libsu` Root 与 Shizuku 桥接访问 `/Android/data`、`/Android/obb` 的架构与归档任务封装 |
| **XFiles** | [Local1stDotApp/XFiles](https://github.com/Local1stDotApp/XFiles) | Compose + Shizuku `UserService` + `su` | 使用 Shizuku `UserService` 传递真实 `ParcelFileDescriptor` 进行文件读写，规避 Binder 载荷限制 |
| **Strata** | [CluvexStudio/Strata](https://github.com/CluvexStudio/Strata) | Compose 双栏 + Root/Shizuku | 平板/宽屏双栏交互、拖拽操作、内置代码与 APK 工具的交互组织 |
| **FreeFile** | [MetxStudio/FreeFile](https://github.com/MetxStudio/FreeFile) | Compose 双栏 + Root/Shizuku | 开发者导向的终端/APK 工具入口与双栏任务状态同步 |

---

## 3. Win11 Fluent 2 文件资源管理器 UX 与视觉标杆（Windows 侧）

### Files
- **仓库**：[files-community/Files](https://github.com/files-community/Files)（MIT，Windows App SDK / WinUI 3）
- **核心价值**：目前开源社区完成度最高的 Win11 Fluent 2 文件资源管理器。
- **重点借鉴**：
  - 顶部融合标签栏与双栏（Dual Pane / Split View）切换逻辑；
  - 命令栏分级收纳、可点击/可编辑面包屑地址栏、详细信息列布局；
  - 右侧 Details / Preview 面板的信息密度与排版层次；
  - 状态栏与右上/右下角任务中心浮窗、键盘快捷键映射。

### ADB-Explorer
- **仓库**：[Alex4SSB/ADB-Explorer](https://github.com/Alex4SSB/ADB-Explorer)（Windows Fluent UI + ADB）
- **重点借鉴**：PC 端以 Fluent Design 风格呈现 Android 存储卷、`/data` 分区、Root 状态徽章、应用列表与文件传输进度的信息组织方式。

---

## 4. Compose Fluent 2 组件与 Token 参考

### compose-fluent
- **仓库**：[compose-fluent/compose-fluent-ui](https://github.com/compose-fluent/compose-fluent-ui)（Jetpack Compose / Compose Multiplatform，支持 Android 目标）
- **重点借鉴**：
  - Fluent 2 亮/暗色阶 Token、Mica/Acrylic 表面层次、`NavigationView`、`MenuFlyout`、`TextBox`、`Button` 与 Fluent System Icons 封装方式。
- **本项目取舍**：首版在 `ui.fluent2` 中自建精简 Token 与核心组件，保持零重型第三方 UI 耦合与平板触控热区完全可控；需要时可局部对照其色值与组件细节，或仅引入官方开源的 Fluent System Icons 矢量资产。

---

## 5. 本地已验证项目基线（最高优先级复用）

本机已有两个在同一调试设备（`Xiaomi 24018RPACC` / Android 16 / KernelSU）与同一工具链上通过完整验证的开发者工具，其 Kotlin 与 C++ 核心可直接作为本项目底层实现参考：

### DiskSize（`E:\Projects\disksize-android`）
- **C++ 流式目录遍历与元数据读取**：`android/app/src/main/cpp/core/stream_scanner.cpp`
- **`libsu 6.0.0` RootService 与管道协议**：`android/app/src/main/kotlin/com/example/disksize/root/`
- **Root 挂载命名空间实测记录**：`docs/root-mount-namespace.md`
- **外部打开与隔离文档提供器**：`android/app/src/main/kotlin/com/example/disksize/open/`
- **工具链与验证脚本范式**：`tools/enter-android-env.ps1`

### RtPath（`E:\Projects\rtpath`）
- **C++ `inotify` / `fanotify` 与挂载探测**：`android/app/src/main/cpp/inotify_watch.cpp`、`filesystem_probe.cpp`
- **Root 挂载视图与能力探针**：`android/app/src/main/kotlin/io/github/eltancex/rtpath/CapabilityProbe.kt`、`scan/RootBackend.kt`、`scan/RootScannerService.kt`
- **外部打开与只读临时 URI 授权**：`android/app/src/main/kotlin/io/github/eltancex/rtpath/open/ExternalOpener.kt`、`SelectedDocumentsProvider.kt`
- **真机安装脚本（支持普通与 `-UseRoot`）**：`tools/install-android-apk.ps1`

[文档索引](README.md) · [首版实现方案](v1-design.md) · [首版实现步骤](v1-implementation-steps.md)
