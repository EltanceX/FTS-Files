# Phase 4：超级用户后端（libsu 6.0.0 RootService + Shizuku）、Root 挂载视图与 POSIX/SELinux 属性编辑

本文记录 Phase 4 在已授权 KernelSU 的 Xiaomi Pad（Android 16 / API 36，`arm64-v8a`）上的架构落地、安全边界设计与实机验证结果。

## 1. 核心架构与安全边界

- **普通 UID 优先（Ordinary-first）**：应用冷启动绝不自动提权，全部 UI 状态、缓存与配置均保留在普通应用 UID 进程内。Root 与 Shizuku 均需用户在命令栏 `超级用户 ▾` 下拉菜单或受限目录的引导卡片中显式点击连接。
- **统一特权 IPC 协议 (`IPrivilegedFsService.aidl`)**：
  - Root 后端 (`RootFsService : com.topjohnwu.superuser.ipc.RootService`) 以 `Shell.FLAG_MOUNT_MASTER` 运行在独立 `uid=0` 进程内，并在 Binder 入口强制校验 `Os.getuid() == 0 && Os.geteuid() == 0` 及调用方 UID (`Binder.getCallingUid() == applicationInfo.uid`)。
  - Shizuku 后端 (`ShizukuFsService : PrivilegedFsBinder`) 运行在 Shizuku UserService（通常为 `UID 2000` ADB Shell 或 Root 守护进程），实现了 Shizuku 约定的 `destroy() = 16777114` 生命周期事务码与权限实时探测 (`Shizuku.pingBinder()` / `Shizuku.requestPermission`)。
  - **突破 1 MB Binder 事务上限**：目录列表通过 `ParcelFileDescriptor.createPipe()` 将 C++20 `FTS1` 紧凑二进制包从特权进程流式写入匿名管道；大文件读写与跨后端复制则通过 `openFileRead` / `openFileWrite` 传递 `ParcelFileDescriptor` 实现零拷贝跨进程文件描述符传输。

## 2. C++20 原生扩展与 VFS / 任务引擎集成

- **C++20 POSIX 原语扩展** (`app/src/main/cpp/posix_fs.cpp`, `NativePosixFs.kt`)：
  - `statBriefPosix`（`lstat` 读取类型、完整模式位、`uid`、`gid`、`size`、`st_dev`）
  - `readSymlinkTargetPosix`（`readlink`）
  - `readMountInfoRaw`（读取 `/proc/self/mountinfo`）
  - `chmodEntryPosix`（先 `lstat` 保护符号链接不误改目标权限，再 `chmod`）
  - `chownEntryPosix`（`lchown` 安全修改所有者/用户组，不穿透符号链接）
  - `setSelinuxContextPosix`（`lsetxattr("security.selinux", ...)`）
- **跨后端任务执行 (`RemotePosixOpsAdapter` & `BackendAwareOpsProvider`)**：
  - `FileJobRequest` 新增 `sourceBackend` / `targetBackend`，使 Phase 3 的 `LocalFileJobExecutor` 无缝复用到 Root/Shizuku 目录及跨后端（如 `Root → Ordinary`）的流式复制、移动、删除与冲突处理。
- **动态 Root 挂载视图 (`MountInfoParser`)**：
  - 连接 Root 后解析 `uid=0` 视角下的 `/proc/self/mountinfo`，自动过滤虚拟文件系统、对同挂载点保留顶层挂载、还原转义空白字符并按开发高频优先级排序（`/`, `/data`, `/system`, `/vendor`, `/product`, `/system_ext`, `/odm`, `/apex`, `/mnt` 等），在左侧导航栏实时展示文件系统类型与 `RO` 只读徽标。

## 3. Fluent 2 开发者交互与权限编辑

- **命令栏 `超级用户 ▾` 控制中心**：实时展示未连接 / 连接中 / `Root: uid=0` / `Shizuku` 状态，支持显式连接与断开。
- **受限目录上下文引导**：访问 `/data/data`、`/Android/data` 等目录未连接对应后端时，视图内直接提供一键连接按钮；已连接后标签页、地址栏与状态栏同步显示 `ROOT` / `SHIZUKU` 与 `RO/RW` 徽标。
- **属性与开发者权限弹窗 (`FluentPropertiesDialog`)**：
  - 可通过右键菜单、右侧详情栏 `属性/权限` 按钮、命令栏信息图标或快捷键 `Alt+Enter` 打开；
  - 内置交互式 `3×3 rwx` + `SUID / SGID / Sticky` 矩阵，与 4 位八进制输入框双向实时联动；
  - 支持 `UID:GID` 编辑（附 `root:root` / `shell:shell` / `system:system` 快捷预设）与 `SELinux Context (lsetxattr)` 修改；
  - Root 路径下显示醒目提示条，只读挂载点自动锁定编辑态。
- **新建符号链接 (`FluentCreateSymlinkDialog`)**：在命令栏 `+ 新建` 菜单中新增 `新建符号链接`，支持在普通与特权目录创建软链接。

## 4. 验证记录

- **构建状态**：C++20（`arm64-v8a` / `x86_64`，`-Wall -Wextra -Werror`）、AIDL 与 Kotlin 全部 **0 错误、0 警告**。
- **JVM 单元测试**：`22/22` 全部通过（新增 `MountInfoParserTest` 3 项，覆盖 `/proc/self/mountinfo` 过滤/去重/优先级/转义与八进制/`rwx` 特殊位互转）。
- **真机测试（Xiaomi Pad `7b9a982f`，Android 16 + KernelSU，`adb install -r` 覆盖安装保留授权）**：
  - 全量 `8/8` 真机测试通过（总耗时 `11.361s`）；
  - 新增 `RootBackendDeviceTest` 首跑通过（`1.135s`）：验证 `uid=0`、`/proc/self/mountinfo` 解析、匿名管道列出 `/data/data`、`/data/local/tmp/fts-phase4-root-test` 下目录/1 MiB 零拷贝写入/符号链接/`chmod 0640`/`chown 2000:2000`/SELinux 读取、跨后端 `Root → Ordinary` 字节一致复制与递归清理。
- **实机视觉与交互验收（ADB 截图核验）**：
  - 冷启动确认普通存储优先且 `Root 挂载视图 (未连接)`，并正确探测本机已运行的 Shizuku 守护进程；
  - 点击 `连接 Root (libsu)` 后实时加载 `uid=0` 与 `80` 个挂载点，左侧导航栏动态渲染 `/ (erofs) [RO]`、`/data (f2fs)`、`/vendor (erofs) [RO]` 等分区，成功浏览 `/data/data` 下 `456` 个真实应用数据目录；
  - 打开 `/data/data/android` 的 `属性与开发者权限` 弹窗，准确读取并展示 `drwx------` (`0700`)、`1000:1000` (`system:system`) 与 `u:object_r:system_app_data_file:s0`，全程 `logcat` 零崩溃、零异常。
