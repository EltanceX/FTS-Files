# FTS File Manager

面向开发者的 **Fluent 2 风格 Android 平板优先文件资源管理器**，采用原生 Kotlin、Jetpack Compose 与 Android NDK C++，尽可能还原 Windows 11 文件资源管理器的布局与键鼠/触控操作体验，并支持可选的 Shizuku 与 Root（`libsu`）超级用户后端。

## 文档

- [文档索引](docs/README.md)
- [首版详细实现方案](docs/v1-design.md)
- [首版实现步骤与验收标准](docs/v1-implementation-steps.md)
- [开源项目与本地参考基线](docs/open-source-references.md)

## 当前状态

已完成 **Phase 0～Phase 5（Fluent 2 平板优先 UI + C++20 POSIX VFS + 文件任务引擎 + Root/Shizuku 后端 + 开发者搜索/归档/工具链）**：
- 原生 Android + Jetpack Compose + C++20 NDK（`arm64-v8a` / `x86_64`）提供 `FTS1` 目录列表、`FTS2` 递归搜索、`inotify` 实时监听、POSIX 写原语与 `chmod`/`lchown`/`lsetxattr` 权限原语；
- 自建 `ui.fluent2` 亮/暗双色板、自绘 Fluent 图标与 Win11 24H2 核心控件（多标签、地址栏/编辑态、命令栏、可折叠导航树、可调列宽详情表/紧凑/大图标网格、右侧详情预览、状态栏、任务进度浮窗、冲突弹窗、属性/权限矩阵与全套开发者工具弹窗）；
- 支持 0ms 即时选中、双栏 Split View 与跨栏拖放、流式复制/移动/删除与 `dataSync` 前台服务、显式 `libsu 6.0.0 RootService` + `Shizuku` 后端与动态挂载视图、C++ 原生全子树搜索与活跃目录 `inotify` 自动刷新、ZIP/TAR/TAR.GZ/GZ 浏览解压打包（含 Zip-Slip 防护）、单遍多算法校验和比对、50 MiB+ OOM 安全分页文本/JSON/Hex/APK 查看器及正则批量重命名（详见 [Phase 1](docs/phase1-fluent2-ui.md) · [Phase 2](docs/phase2-ordinary-vfs.md) · [Phase 3](docs/phase3-file-jobs.md) · [Phase 4](docs/phase4-privileged-backends.md) · [Phase 5](docs/phase5-devtools-search-archive.md)）。

## 本机开发环境

| 项目 | 基线配置 |
| --- | --- |
| Android SDK | Android 10+（`minSdk 29`，`compileSdk / targetSdk 36`） |
| JDK | JDK 21 |
| Gradle / AGP / Kotlin | 9.3.1 / 9.1.0 / 2.4.0 |
| Android NDK / CMake | 28.2.13676358 / 3.22.1 |
| ABI | `arm64-v8a`、`x86_64` |

### 在 Windows PowerShell 中构建与安装

```powershell
# 1. 配置当前终端的 Android SDK 与 JDK 环境
. ./tools/enter-android-env.ps1 `
  -AndroidSdk 'I:\Software\Android\SDK' `
  -Jdk 'D:\Software Environment\java21'

# 2. 构建 Debug APK 并运行单元测试
./gradlew.bat :app:assembleDebug :app:testDebugUnitTest

# 3. 安装到已连接设备并启动
adb devices
./tools/install-android-apk.ps1 -Serial '<device-id>' `
  -Apk 'app/build/outputs/apk/debug/app-debug.apk'
adb -s '<device-id>' shell am start -W -n io.github.eltancex.ftsfilemanager/.MainActivity
```

设备已授权 ADB Shell 使用 `su` 时，可给 `install-android-apk.ps1` 追加 `-UseRoot` 通过包管理器静默覆盖安装。本机私有配置（如 `local.properties`、`.local/`）默认由 `.gitignore` 忽略。
