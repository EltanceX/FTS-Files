# Phase 3 验证记录：文件操作引擎、前台任务管理器与双栏拖放

完成日期：2026-12-02。

## 本阶段交付范围

### 1. C++20 POSIX 原生写原语（为 Phase 4 Root/Shizuku 复用打底）
- [posix_fs.h](../app/src/main/cpp/posix_fs.h) / [posix_fs.cpp](../app/src/main/cpp/posix_fs.cpp) / [NativePosixFs.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/nativebridge/NativePosixFs.kt)：
  - `createDirectoryPosix`（`mkdir`）、`createEmptyFilePosix`（`open(O_CREAT | O_EXCL)` 原子新建不覆盖）；
  - `renameEntryPosix`（优先使用 `renameat2(..., RENAME_NOREPLACE)` 防竞争覆盖，不支持时优雅回退 `lstat + rename`，返回 `EXDEV` 供上层跨卷降级）；
  - `unlinkSingleEntryPosix`（先 `lstat` 区分目录与非目录，绝不跟随符号链接误删目标）；
  - `createSymlinkPosix`、`copyTimestampsPosix`（`utimensat(AT_SYMLINK_NOFOLLOW)`）、`statDeviceIdPosix`（`st_dev` 同卷判断）。

### 2. 流式文件任务引擎与前台服务
- [FileJobModels.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/jobs/FileJobModels.kt)：不可变 `FileJobRequest`、`FileJobSnapshot`、`ConflictPrompt` / `ConflictDecision` 与 `JobManagerUiState`。
- [LocalFileJobExecutor.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/jobs/LocalFileJobExecutor.kt)：
  - 抽象 `PosixOpsAdapter`（封装全部元数据与文件流打开），同时支持 Android 原生 C++ 与宿主 JVM 单测；
  - 预扫描统计总条目与总字节、阻止目录复制/移动到自身或子目录；
  - 同卷移动优先走原子 `rename` 快路径；跨卷或合并目录自动降级为 256 KiB 分块流式拷贝 + 临时文件 `.fts-part-*` 原子落盘 + `fsync` + 时间戳保留；
  - 逐块响应暂停与取消，取消后自动清理未完成临时文件并保证源文件完好；
  - 符号链接复制保留为符号链接、递归删除按后序遍历且绝不穿透符号链接目录；
  - 同名冲突通过 `CompletableDeferred` 挂起等待用户决策（`替换` / `跳过` / `保留两者自动编号` + `应用到全部冲突`）。
- [FileJobManager.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/jobs/FileJobManager.kt) / [FileJobForegroundService.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/jobs/FileJobForegroundService.kt)：
  - 串行调度写任务并向 UI 暴露 `StateFlow` 与目录刷新监听；
  - 对批量/流式任务（`COPY`/`MOVE`/`DELETE`）在运行超过 250ms 时拉起 `dataSync` 前台服务展示系统进度通知与取消动作，且服务始终在确保已执行 `startForeground()` 后于无活跃任务时自停（彻底规避 Android 12–16 的 `ForegroundServiceDidNotStartInTimeException`）。

### 3. Win11 任务进度浮窗、冲突弹窗与双栏拖放
- [FluentJobOverlay.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/ui/jobs/FluentJobOverlay.kt)：右下角可折叠 Acrylic 风格 `FluentJobProgressCard`（进度条、速率、暂停/继续、取消、失败详情展开与清除已完成）与 `FluentConflictDialog`。
- [ExplorerScreen.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/ui/explorer/ExplorerScreen.kt) / [OrdinaryPosixVfsRepository.kt](../app/src/main/kotlin/io/github/eltancex/ftsfilemanager/vfs/OrdinaryPosixVfsRepository.kt)：开放真实普通存储写操作路由（仍保留只读挂载护栏），并在双栏模式下提供 `dragAndDropSource`（选中项长按拖放胶囊）+ `dragAndDropTarget`（跨栏高亮投放遮罩）以及右键菜单「复制/移动到对侧栏」。

## 实机与自动化验证

- **测试设备**：Xiaomi `24018RPACC`（`sheng`，Android 16 / API 36，`arm64-v8a`）。
- **验证结果**：
  - C++20（`-Wall -Wextra -Werror`）与 Kotlin 2.4.0 编译 **0 错误、0 警告**。
  - **JVM 单元测试（19/19 通过）**：新增 [LocalFileJobExecutorTest.kt](../app/src/test/kotlin/io/github/eltancex/ftsfilemanager/jobs/LocalFileJobExecutorTest.kt)，覆盖新建/重命名/复制/移动/删除全生命周期、三类冲突策略与 `applyToAll`、中途取消清理临时文件且保留源文件、自身子目录防护。
  - **平板真机测试（7/7 通过，12.68s）**：新增 [FileJobEngineDeviceTest.kt](../app/src/androidTest/kotlin/io/github/eltancex/ftsfilemanager/jobs/FileJobEngineDeviceTest.kt)，在真机上验证了符号链接安全复制与删除（外部目标文件完好无损）以及 4 MiB 文件冲突决策（`KEEP_BOTH`）。
  - **真机实操与 6 秒稳定性复测**：在平板应用私有目录实测新建、同目录复制自动编号、任务进度浮窗与剪贴板角标，并针对实测捕获的 Android 16 快速任务前台服务竞态完成修复与复测（6 秒后进程存活无异常，ADB 截图走查通过）。

[文档索引](README.md) · [首版实现方案](v1-design.md) · [首版实现步骤](v1-implementation-steps.md)
