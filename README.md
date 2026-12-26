# Modpack-Optimization-Assistant

**整合包优化助手** —— 一个 Android 应用，用于对 Minecraft 整合包进行扫描与优化。

> 应用 ID：`com.packoptimizer.app` · 版本 `1.1-beta` (versionCode 12)

## 功能概览

- 扫描整合包目录，分析实例结构（`app/src/main/java/com/packoptimizer/app/OptimizerEngine.java`）
- 生成 / 导入优化方案（`Plan`、`PlanImporter`、`PlanPackage`、`PlanActivity`）
- 通过 **Shizuku** 获取特权文件 I/O，实现高权限读写与压缩包处理（`PrivilegedIO`、`ZipHelper`）
- 检测已安装的启动器与权限管理应用：FCL、Zalith Launcher、Shizuku
- 引导页、主界面、实例页、WebView 页面（`OnboardingActivity`、`MainActivity`、`InstanceActivity`、`WebViewActivity`）
- Liquid Glass 风格的界面组件（`com.qyin.liquidglass`）

## 环境要求

| 项目 | 版本 |
| --- | --- |
| JDK | 17 |
| Gradle | 8.7（已随仓库提供 wrapper） |
| Android Gradle Plugin | 8.5.2 |
| compileSdk / targetSdk | 34 |
| minSdk | 24 |

## 构建

仓库已包含 Gradle Wrapper，可直接构建：

```bash
# 克隆
git clone https://github.com/dspqle/Modpack-Optimization-Assistant.git
cd Modpack-Optimization-Assistant

# 构建 Debug APK
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk

# 构建 Release APK
./gradlew assembleRelease
```

Windows 下使用 `gradlew.bat assembleDebug`。

> 首次构建需要联网下载依赖。`settings.gradle` 中已配置腾讯云 Maven 镜像，国内环境可加速。
> 若 `./gradlew` 无执行权限，先运行 `chmod +x gradlew`。

### 配置 Android SDK

构建前需要让 Gradle 找到 Android SDK，二选一：

**方式一：`local.properties`**（推荐，已加入 `.gitignore`，不会提交）

```bash
cp local.properties.example local.properties
# 然后编辑 local.properties，把 sdk.dir 改成你的 SDK 路径
```

**方式二：环境变量**

```bash
export ANDROID_HOME=$HOME/Android/Sdk        # Linux
export ANDROID_HOME=~/Library/Android/sdk    # macOS
# Windows: set ANDROID_HOME=C:\Users\you\AppData\Local\Android\Sdk
```

`local.properties.example` 中提供了三种平台的路径示例，可直接参考。

## 持续集成（GitHub Actions）

仓库已配置 `.github/workflows/android-ci.yml`：

- 触发条件：推送到 `main`、向 `main` 提交 PR、或手动 `workflow_dispatch`
- 环境：`ubuntu-latest` + JDK 17 (Temurin) + `android-actions/setup-android`
- 步骤：缓存 Gradle 依赖 → `./gradlew assembleDebug` → 上传 APK 为 artifact `app-debug-apk`

构建产物可在 Actions 页面该次运行的 **Artifacts** 区域下载，无需本地安装 Android SDK。

若 CI 失败，可在日志中查看 `./gradlew assembleDebug --stacktrace` 的完整输出。

## 项目结构

```
.
├── .github/workflows/
│   └── android-ci.yml           # GitHub Actions 自动构建
├── build.gradle                 # 根构建脚本（AGP 8.5.2）
├── settings.gradle              # 仓库与模块声明（含腾讯云镜像）
├── gradle.properties
├── local.properties.example     # SDK 路径配置示例（复制为 local.properties）
├── gradlew / gradlew.bat        # Gradle Wrapper 脚本
├── gradle/wrapper/              # Wrapper 配置与 jar
└── app/
    ├── build.gradle             # 应用模块配置与依赖
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── assets/LICENSE-MIT
        ├── java/
        │   ├── com/packoptimizer/app/   # 主要业务代码
        │   └── com/qyin/liquidglass/    # Liquid Glass UI 组件
        └── res/                          # 布局、drawable、动画等资源
```

## 第三方依赖

- `androidx.documentfile:documentfile:1.0.1`
- `androidx.core:core:1.13.1`
- `dev.rikka.shizuku:api:13.1.0`
- `dev.rikka.shizuku:provider:13.1.0`

## 许可

见 `app/src/main/assets/LICENSE-MIT`。

`app/src/main/java/com/qyin/liquidglass/` 目录下的代码归属其原作者，请遵循其原有许可。