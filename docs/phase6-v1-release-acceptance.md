# Phase 6：性能压测、多窗口打磨与 v1.0.0 Release 发布验收报告

本文记录 FTS File Manager **v1.0.0（`versionCode = 100`）** 在真机平板 **Xiaomi `24018RPACC`（`sheng`，序列号 `7b9a982f`，Android 16 / API 36，`arm64-v8a`，`3048×2032` @ 400 dpi，已授权 KernelSU）** 上的完整性能压测、多窗口与交互打磨及 Release 构建验收结果。

---

## 1. Phase 6 新增打磨与发布工程能力

- **内置查看器文本/JSON 自动换行**（`FluentFileViewerDialog.kt`）：
  - 在「文本 / 日志」与「JSON 格式化」模式下新增交互式 `自动换行` 开关（默认开启，长日志无需横向拖动；关闭后切换为单行横向滚动，适配宽表格/CSV）；「Hex 十六进制」模式保持 16 字节等宽对齐不换行。
- **Android 自由窗口（Freeform）与多窗口打磨**：
  - `AndroidManifest.xml` 增加 `<layout android:defaultWidth="1040dp" android:defaultHeight="680dp" android:minWidth="380dp" android:minHeight="420dp" />` 与 Android 11+ `<queries>` 外部打开声明；
  - `FluentDialog` 基于 `BoxWithConstraints` 自动按窗口尺寸收敛最大/最小宽高，并将主体区置入 `verticalScroll`，在 `380×420 dp` 窄分屏或小自由窗下底部操作栏永不裁切；
  - 命令栏 `...` 溢出菜单新增「打开新窗口 (多窗口/自由窗)」，通过 `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_MULTIPLE_TASK | FLAG_ACTIVITY_LAUNCH_ADJACENT` 在当前目录并行拉起第二个独立窗口；
  - `ExplorerScreen` 接入 `BackHandler` 系统返回栈（按优先级依次关闭右键菜单 → 关闭窄屏抽屉 → 退出地址编辑 → 清空选中 → 目录后退）并补充 `Ctrl+/` 快捷键呼出快捷键说明面板。
- **静态检查与兼容性加固（`lintDebug` 0 错误）**：
  - 修复 `LocalFileJobExecutor` 中 `Path.of`（API 34+）为 `Paths.get`（API 26+），确保 `minSdk 29`（Android 10～16）全版本安全运行；
  - 消除 `PrivilegedBackendManager` 静态 Context 字段告警，并完善 `proguard-rules.pro` 的 JNI / AIDL / `libsu` / `Shizuku` / `FileJobForegroundService` / `SelectedDocumentsProvider` R8 保留规则。
- **v1.0.0 Release R8 构建与 ABI 产物校验脚本**（`tools/build-release-apks.ps1`）：
  - 启用 R8 代码混淆与资源收缩（`isMinifyEnabled = true`, `isShrinkResources = true`）；支持通过环境变量 `FTS_KEYSTORE_PATH` / `FTS_KEYSTORE_PASSWORD` / `FTS_KEY_ALIAS` / `FTS_KEY_PASSWORD` 注入正式发布密钥（未配置时回退本地 debug 密钥以便本机覆盖安装实测）；
  - 通过 `-PftsSplitApks=true` 一键输出 `arm64-v8a`、`x86_64` 与 `universal` Release APK，自动校验内嵌 `.so` ABI 并生成 `SHA256SUMS.txt`。

---

## 2. 真机性能压测与验收矩阵

测试设备：Xiaomi Pad `24018RPACC`（Android 16 / API 36，`arm64-v8a`，KernelSU）。

| 验收项目 | 实测结果 | 构建类型 | 结论 |
| --- | --- | --- | --- |
| Release 冷启动耗时（3 次 `am start -W`） | `219 ms` / `206 ms` / `208 ms`（**中位数 `208 ms`**） | Release (`arm64-v8a`, R8) | 通过 |
| Release 运行内存（`dumpsys meminfo`） | Dalvik Heap `5.9 MiB` · Native Heap `10.1 MiB` · Total PSS `135.3 MiB` | Release (`arm64-v8a`, R8) | 通过 |
| 10,000 文件原生目录列表（`FTS1`） | `323 / 342 / 348 ms`（**中位数 `342 ms`**） | Debug（实测压测） | 通过 |
| 10,000 文件 C++ 递归通配符搜索（`FTS2`） | **`6 ms`**（扫描 `10,000` 项，精准命中 `100` 项） | Debug（实测压测） | 通过 |
| 全盘 `/storage/emulated/0` 递归搜索 | `303 ms`（扫描 `1,934` 项，自动防环） | Debug（实测交互） | 通过 |
| 64 MiB 流式文件拷贝速率 | **`204 ms`（`313.7 MiB/s`）**，运行堆内存仅 `16 MiB` | Debug（实测压测） | 通过 |
| 64 MiB 单遍 5 算法哈希（CRC32/MD5/SHA1/256/512） | **`259 ms`（`247.1 MiB/s`）**，SHA-256 逐字节一致 | Debug（实测压测） | 通过 |
| 50 MiB 大文件 40 MiB 偏移随机分页查看 | `< 300 ms` 零 OOM 打开，支持 JSON 格式化与 Hex 对齐 | Debug & Release | 通过 |
| `inotify` 活跃目录外部修改自动刷新 | `< 1 s` 自动刷新（ADB shell 创建文件即时呈现） | Debug & Release | 通过 |
| RootService 断开/重连容错恢复 | Cycle 1 (`pid=14510`) → 断开 → Cycle 2 (`pid=14534`, `80` 挂载点, `/data/data` `456` 项) | Debug & Release (R8) | 通过 |
| R8 混淆版 Root 直连与查看器自动换行 | `Root: uid=0`、`80` 挂载点一次连接成功；自动换行开/关实机截图核验，`logcat` 零崩溃 | Release (`arm64-v8a`, R8) | 通过 |

---

## 3. 自动化测试与静态检查汇总

- **C++20 原生构建**（`arm64-v8a` / `x86_64`，`-Wall -Wextra -Werror`）：**0 错误、0 警告**。
- **Kotlin 编译**（Debug + Release + UnitTest + AndroidTest）：**0 错误、0 警告**。
- **Android Lint**（`:app:lintDebug` 与 `:app:lintVitalRelease`）：**0 错误**。
- **JVM 单元测试**（`:app:testDebugUnitTest`）：**`29 / 29` 全部通过**。
- **真机 Instrumentation 测试**（`adb install -r` 覆盖安装，保留 KSU 授权）：**`15 / 15` 全部通过**（总耗时 `16.094s`，覆盖 UI 交互、Ordinary VFS、文件任务引擎、RootService、Phase 5 搜索/`inotify`/归档/50 MiB 分页，以及 Phase 6 压测与 Root 容错）。

---

## 4. v1.0.0 Release APK 产物校验清单

由 `./tools/build-release-apks.ps1` 构建并生成（位于 `app/build/outputs/apk/release/`）：

| 产物文件名 | 体积 | 内嵌 Native ABI | SHA-256 |
| --- | --- | --- | --- |
| `app-arm64-v8a-release.apk` | `3.37 MB` | `arm64-v8a` | `a32838e4f2fec3cdfb62c7a3189251232765da4ba57065b44bab6f3afbf1fb05` |
| `app-x86_64-release.apk` | `3.35 MB` | `x86_64` | `4bed8f903fffa0e9e98704cd3771fd0e18dfec10f527b67068050e0529954cfb` |
| `app-universal-release.apk` | `4.39 MB` | `arm64-v8a, x86_64`（含 AndroidX 通用库） | `3ae663fed05665fe266f317b8f8d615f901d229c86a47f3876ecbd8fd42d37a0` |
