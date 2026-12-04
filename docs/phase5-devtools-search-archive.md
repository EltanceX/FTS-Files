# Phase 5：C++20 递归搜索与实时监听、归档浏览解压、校验和与开发者工具

本文记录 Phase 5 在已授权 KernelSU 的 Xiaomi Pad（Android 16 / API 36，`arm64-v8a`）上的架构设计与实机验证结果。

## 1. C++20 原生高速搜索、过滤加速与活跃目录 `inotify`

- **C++20 原生递归搜索引擎**（`app/src/main/cpp/search_engine.cpp`、`FileSearchEngine.kt`）：
  - 采用迭代式 BFS 队列 + `fstatat(AT_SYMLINK_NOFOLLOW)` + `(st_dev, st_ino)` 集合防符号链接与绑定挂载死循环；
  - 对 `d_type == DT_REG` 且文件名未命中的条目直接跳过 `fstatat`，显著降低 I/O 开销；
  - 支持关键词包含、通配符 (`*?`)、ECMAScript 正则、大小写开关、隐藏项开关、仅文件/仅文件夹以及最小/最大体积过滤，并通过原子 `searchId` 支持随时中止；
  - 编码为紧凑小端 `FTS2` 二进制包，并通过 `IPrivilegedFsService.searchDirectoryToPipe` 匿名管道复用至 Root / Shizuku 后端（绕过 1 MB Binder 上限）；
  - 点击搜索结果可一键跳转至目标父目录并自动高亮选中条目（`Ctrl+Shift+F` 或地址栏右侧 `全局搜` 按钮）。
- **目录实时过滤加速**（`QueryFilterMatcher.kt`）：
  - 预编译多条件过滤语法，支持多词 AND、通配符 (`*.kt`)、正则 (`/pattern/`)、扩展名 (`ext:apk,zip`)、类型 (`type:dir|file|link`) 及体积阈值 (`>10m`, `<=512k`)。
- **活跃目录 Linux `inotify` 实时刷新**（`app/src/main/cpp/dir_watcher.cpp`、`ActiveDirectoryWatcher.kt`）：
  - 基于 `inotify_init1(IN_NONBLOCK | IN_CLOEXEC)` + `eventfd` 零泄漏安全唤醒机制监听当前活跃普通目录，合并 260ms 写入抖动并自动刷新列表；切换目录或退出时立即释放 watch。

## 2. 压缩归档虚拟浏览、安全解压与打包

- **零额外第三方依赖的归档引擎**（`ArchiveEngine.kt`、`FluentArchiveDialog.kt`）：
  - 支持 `.zip` / `.apk` / `.jar` / `.tar` / `.tar.gz` / `.tgz` / `.gz` 只读虚拟目录树浏览与单选/全量解压；
  - 纯 Kotlin 实现 POSIX `ustar` + PAX 扩展头（完整支持 UTF-8 中文名与超 100 字节长路径），并支持打包为 `.zip` / `.tar.gz` / `.tar`（采用临时文件原子落盘，取消即自动清理）；
  - 严格内置 **Zip-Slip / Tar-Slip 路径穿越防护**，拒绝 `..`、绝对路径与越界符号链接；
  - 复用 `PosixOpsAdapter` 流通道，普通目录与 Root/Shizuku 目录均可读写。

## 3. 校验和与内置开发者工具套件

- **单遍流式多算法校验和**（`ChecksumEngine.kt`、`FluentChecksumDialog.kt`）：
  - 256 KiB 分块单遍并发计算 `CRC32`、`MD5`、`SHA-1`、`SHA-256`、`SHA-512`（支持取消、进度条与 Root/Shizuku 文件）；
  - 内置预期哈希粘贴框，自动识别 8/32/40/64/128 位十六进制算法并实时输出一致/不匹配徽标。
- **OOM 安全大文件查看器与 APK 深度解析**（`PagedFileReader.kt`、`ApkInspector.kt`、`FluentFileViewerDialog.kt`）：
  - 基于 `FileChannel.position()`（内核 `lseek`，对普通文件及 Root/Shizuku `ParcelFileDescriptor` 均为 `O(1)`）分页读取大文件，支持 50 MiB+ 日志零 OOM 打开；
  - 提供 **文本/日志（带行号）**、**JSON 格式化与语法校验（自动兼容 UTF-8 BOM）**、**16 字节对齐 Hex + ASCII 十六进制视图（支持 `0x1000`/`64k`/`2m` 偏移跳转）** 以及 **APK 深度解析**（包名、版本、minSdk/targetSdk、Native ABI、DEX 数量、签名 SHA-256 与声明权限清单）。
- **正则批量重命名工具**（`BatchRenameEngine.kt`、`FluentBatchRenameDialog.kt`，快捷键 `Ctrl+R`）：
  - 支持字面/正则查找替换（含捕获组 `$1`）、前后缀与序号模板 `{n:03}`、大小写转换、保留扩展名开关，实时预览原名 → 新名并拦截重复/非法命名冲突。

## 4. 验证记录

- **构建状态**：C++20（`arm64-v8a` / `x86_64`，`-Wall -Wextra -Werror`）、AIDL 与 Kotlin 全部 **0 错误、0 警告**。
- **JVM 单元测试**：`29/29` 全部通过（新增 `QueryFilterMatcherTest`、`ArchiveEngineTest`、`DevToolsEnginesTest` 覆盖通配符/正则过滤、ZIP/TAR.GZ+PAX 闭环、Zip-Slip 拦截、NIST `"abc"` 五算法哈希向量、BOM JSON/Hex 分页与正则批量重命名冲突校验）。
- **KSU 平板真机测试**（Xiaomi Pad `7b9a982f`，Android 16，`adb install -r` 覆盖安装保留 KSU 授权）：
  - 全量 `12/12` 真机测试通过（总耗时 `11.584s`），其中新增 `Phase5DevToolsDeviceTest` 4 项总耗时仅 `0.971s`（覆盖 C++20 递归搜索与符号链接防环、`inotify` <1s 实时触发、50 MiB 文件 40 MiB 偏移零 OOM 随机读取、`tar.gz` + SHA-256 闭环与 Root 管道搜索 `/data/data`）；
  - **ADB 实机交互与截图验收**：
    - 全盘扫描 `/storage/emulated/0` 共 `1,934` 项命中 `config.json` 仅耗时 `303 ms`（Debug），点击结果自动跳转并高亮选中；
    - ADB shell 在当前浏览目录写入新文件 `inotify_live_ok.txt` 后无需手动刷新即在 1 秒内自动呈现；
    - 实测发现并修复了 Windows UTF-8 BOM (`\uFEFF`) 导致 JSON 校验报错的真实边界问题；JSON 格式化、Hex 十六进制对齐视图与 5 算法校验和弹窗均经真机截图核验，`logcat` 零崩溃。
