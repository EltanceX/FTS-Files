# Phase 2 验证记录：0ms 选中优化与 C++ POSIX 普通存储只读 VFS

完成日期：2026-12-02。

## 本阶段交付范围

### 1. 0ms 即时选中与触控滚动零竞争优化
- **根因**：[FluentDetailsTable.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/ui/explorer/FluentDetailsTable.kt) 在 Phase 1 中向 `combinedClickable` 传入了 `onDoubleClick`，导致 Compose 每次单击后必须等待系统 `doubleTapTimeout`（约 300–500ms+）才触发 `onClick`。
- **修复**：移除 `combinedClickable` 的 `onDoubleClick` 回调，改为 0ms 立即选中/进入，并在键鼠模式下通过 `SystemClock.uptimeMillis()` 380ms 时间窗判定双击打开；同时将空白区矩形框选（Marquee）限定为 `Mouse` / `Stylus` 指针触发，避免与手指触控滚动产生手势竞争。

### 2. C++20 POSIX 原生核心与 `FTS1` 紧凑二进制协议
- [posix_fs.h](../app/src/main/cpp/posix_fs.h) / [posix_fs.cpp](../app/src/main/cpp/posix_fs.cpp)：
  - `listDirectoryPacked`：使用 `open(O_RDONLY | O_DIRECTORY | O_CLOEXEC)` + `fdopendir` + `readdir` + `fstatat(AT_SYMLINK_NOFOLLOW)` + `readlinkat`，不自动穿越符号链接，将整目录元数据打包为单块小端序 `FTS1` 二进制包跨 JNI 回传，消除逐条目 JNI 对象创建开销。
  - `statMountAndSpace`：通过 `statvfs` 读取挂载只读状态（`ST_RDONLY`）与真实卷剩余/总容量。
  - `readSelinuxContext`：按需通过 `lgetxattr(..., "security.selinux")` 读取 SELinux Context。
  - `readBoundedTextPreview`：使用 `O_RDONLY | O_NOFOLLOW` 有界读取（默认 32 KiB），自动检测 NUL/控制字符屏蔽二进制文件，并安全裁剪截断末尾不完整 UTF-8 序列。
- [NativePosixFs.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/nativebridge/NativePosixFs.kt)：解码 `FTS1` 数据包，格式化完整 POSIX 权限位（含 `suid`/`sgid`/`sticky`）与 Android UID/GID 映射。

### 3. 真实普通存储 VFS、权限引导、异步预览与外部打开
- [VfsRepository.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/vfs/VfsRepository.kt) / [OrdinaryPosixVfsRepository.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/vfs/OrdinaryPosixVfsRepository.kt)：
  - 统一真实存储与 Mock VFS 接口；真实存储通过 `StorageManager` 动态发现外置卷，同时提供「应用私有目录」「应用外部目录」和共享存储快捷入口。
  - 后台 `Dispatchers.IO` 异步加载目录并带代际令牌（`loadGeneration`）防快速切换串结果；在未授予 `MANAGE_EXTERNAL_STORAGE` 时展示 Fluent 2 权限引导条，返回前台自动刷新。
  - Phase 2 对真实存储保持严格只读护栏（写入口给出 Phase 3 提示，避免误动用户文件）。
- [MediaPreviewLoader.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/preview/MediaPreviewLoader.kt)：内存 LRU 缓存异步解码图片下采样缩略图、视频首帧、APK 图标及 APK 包名/版本信息。
- [ExternalOpener.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/open/ExternalOpener.kt) / [SelectedDocumentsProvider.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/open/SelectedDocumentsProvider.kt)：借鉴 `rtpath` 实现，支持共享存储系统文档 URI 与带 inode/path 校验的受控临时只读 `DocumentsProvider` 外部打开。

## 实机与自动化验证

- **测试设备**：Xiaomi `24018RPACC`（`sheng`，Android 16 / API 36，`arm64-v8a`）。
- **执行命令**：
  ```powershell
  . .\tools\enter-android-env.ps1 -AndroidSdk 'I:\Software\Android\SDK' -Jdk 'D:\Software Environment\java21'
  .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:connectedDebugAndroidTest --no-daemon
  ```
- **验证结果**：
  - C++20（`-Wall -Wextra -Werror`，`arm64-v8a` / `x86_64`）与 Kotlin 2.4.0 编译均 **0 错误、0 警告**。
  - **JVM 单元测试（15/15 通过）**：[PathFormatTest.kt](../app/src/test/kotlin/io/github/eltancex/ftsfilemanager/vfs/PathFormatTest.kt)、[ExplorerControllerTest.kt](../app/src/test/kotlin/io/github/eltancex/ftsfilemanager/ui/explorer/ExplorerControllerTest.kt)、[NativePosixFsPacketTest.kt](../app/src/test/kotlin/io/github/eltancex/ftsfilemanager/nativebridge/NativePosixFsPacketTest.kt)。
  - **平板真机测试（5/5 通过）**：
    - [ExplorerScreenUiTest.kt](../app/src/androidTest/kotlin/io/github/eltancex/ftsfilemanager/ui/explorer/ExplorerScreenUiTest.kt)（3/3，Mock VFS UI 交互）。
    - [OrdinaryPosixVfsDeviceTest.kt](../app/src/androidTest/kotlin/io/github/eltancex/ftsfilemanager/vfs/OrdinaryPosixVfsDeviceTest.kt)（2/2，验证真实目录、隐藏文件、自环符号链接不死循环、有界文本预览与二进制屏蔽、`SelectedDocumentsProvider` 只读流读取，以及 **10,000 条真实文件经 `FTS1` 列表读取仅耗时 `402ms`（Debug 构建）**）。
  - **真机截图走查**：安装 Phase 2 APK 后实测读取真实 `/storage/emulated/0`（21 项）、真实权限位与卷容量（`356.49 GiB / 478.70 GiB`），权限横幅与三栏布局正常。

[文档索引](README.md) · [首版实现方案](v1-design.md) · [首版实现步骤](v1-implementation-steps.md)
