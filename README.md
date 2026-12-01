# FTS File Manager

面向开发者的 **Fluent 2 风格 Android 平板优先文件资源管理器**，采用原生 Kotlin、Jetpack Compose 与 Android NDK C++，尽可能还原 Windows 11 文件资源管理器的布局与键鼠/触控操作体验，并支持可选的 Shizuku 与 Root（`libsu`）超级用户后端。

## 文档

- [文档索引](docs/README.md)
- [首版详细实现方案](docs/v1-design.md)
- [首版实现步骤与验收标准](docs/v1-implementation-steps.md)
- [开源项目与本地参考基线](docs/open-source-references.md)

## 当前状态

已完成 **Phase 0 工程初始化**：
- 原生 Android + Jetpack Compose + C++ NDK（`arm64-v8a` / `x86_64`）仓库骨架；
- 首版 Fluent 2 亮/暗双色板与 Win11 平板优先布局预览壳子（多标签栏、命令栏、面包屑地址栏、左导航栏、主视图与状态栏）；
- C++ JNI 原生探针（验证 NDK 构建、`stat` / UID / ABI 与存储权限检测）。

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
