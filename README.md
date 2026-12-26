# 整合包优化助手（Modpack Optimization Assistant）

> 面向 Android 的 Minecraft 整合包一键优化工具：自动扫描 FCL / Zalith Launcher 实例，识别游戏版本与加载器，按可自由配置的优化方案完成配置部署，并自动备份、支持一键恢复与 AI 日志诊断。

![Platform](https://img.shields.io/badge/Platform-Android%207.0%2B-3DDC84?logo=android&logoColor=white)
![Version](https://img.shields.io/badge/Version-1.1--beta-blue)
![Language](https://img.shields.io/badge/Language-Java%2017-orange)
![Privacy](https://img.shields.io/badge/Data-Local%20Only-success)

<!-- 预览图：把截图放到 docs/preview.png 后取消下面这行注释 -->
<!-- ![预览图](docs/preview.png) -->

## ✨ 功能特性

- **启动器实例扫描**：自动检测 FCL（Fold Craft Launcher）与 Zalith Launcher 的整合包实例，支持共有目录、私有目录和自定义路径；没有 Root 时可通过 Shizuku 授权访问私有目录。
- **精准识别实例信息**：解析实例元数据，识别整合包名称、游戏版本、加载器及版本号（Forge / NeoForge / Fabric / Quilt / Cleanroom），并统计模组数量与已禁用模组。
- **优化方案完全自主配置**：模组规则、配置规则、冲突规则均由方案 JSON 驱动，不内置硬编码的模组清单；支持应用内编辑、导入、导出与直接修改 JSON。
- **一键优化与部署**：按方案将规则与文件部署到所选实例或整合包，支持「清单型方案」直接释放方案压缩包内文件。
- **自动备份与恢复**：优化前可自动备份被修改的文件，随时一键恢复。
- **冲突修复**：按冲突规则提示或自动禁用冲突模组。
- **AI 分享日志**：一键收集实例信息、模组清单、游戏日志、崩溃报告与 JVM `hs_err` 日志，自动脱敏 `accessToken`，复制到剪贴板并在内置网页中打开豆包，方便把日志粘贴给 AI 分析。
- **本地优先，隐私友好**：目录扫描、优化、备份、日志整理全部在设备本地完成，应用不收集或上传个人数据。
- **现代界面**：开屏动效、深浅色自动跟随、底部液态玻璃导航与多种玻璃风格切换。

## 📱 运行要求

| 项目 | 要求 |
| --- | --- |
| 系统版本 | Android 7.0（API 24）及以上 |
| 目标版本 | Android 14（API 34） |
| 启动器 | FCL（`com.tungsten.fcl`）或 Zalith Launcher（`com.movtery.zalithlauncher.v2`） |
| 高权限 | Root 或 Shizuku（访问启动器私有目录、采集游戏日志时需要） |
| 其他 | 首次使用需授予所选目录的存储访问权限，并在引导页同意用户协议与免责声明 |

## 🚀 安装

1. 前往本仓库的 [Releases](https://github.com/dspqle/Modpack-Optimization-Assistant/releases/latest) 页面下载最新 APK（当前版本 `1.1-beta`）。
2. 如无法访问 GitHub，可通过应用内「设置 → APP更新网盘」入口对应的网盘获取安装包。
3. 安装后按首次启动引导完成准备项检测：已安装启动器、Root 或 Shizuku 权限。

## 🧭 快速上手

1. **下载优化方案**：在「主页 → 优化方案」中点击「下载优化方案」，获取方案压缩包。
2. **导入方案**：进入「功能 → 优化方案配置」→「导入」，选择下载的方案压缩包；也可在此编辑模组 / 配置 / 冲突规则或直接修改方案 JSON。
3. **扫描实例**：进入「功能 → 扫描启动器整合包」，应用会自动识别 FCL / ZL 目录；也可以手动选择整合包文件夹、整合包 zip / `.mrpack` 或添加自定义路径，然后勾选需要优化的实例。
4. **开始优化**：回到「主页 → 优化操作」点击「开始优化」。若方案开启自动备份，会先生成备份，再部署方案。
5. **后续维护**：可随时点击「冲突修复」按规则处理冲突，或点击「恢复备份」还原到优化前的状态。

## 🔍 启动器实例扫描说明

- 自动识别以下目录：FCL 共有目录、FCL 私有目录、ZL 私有目录，并支持自定义路径。
- 实例名称统一使用**实例文件夹名**，列表展示加载器、游戏版本、模组数量与禁用模组数量。
- 校验规则：
  - 普通实例：要求 jar 与版本 json 文件的名称集合一致（忽略扩展名），不以整合包文件夹名称做校验。
  - FCL `versions/<id>` 实例：校验 `<id>.json` 可解析、`jarId` 可解析，且 `versions/<jarId>/<jarId>.jar` 存在。
- 读取的元数据包括：`modpack.cfg`、`manifest.json`、`modrinth.index.json`、`mmc-pack.json`、`instance.cfg`、`instance.toml`、`version.json`。
- 加载器识别支持 **Forge、NeoForge、Fabric、Quilt、Cleanroom**，并额外检测 OptiFine；其中 **Cleanroom** 识别面向 Minecraft 1.12.2，支持 `config/relauncher.json` 与 `cleanroom-relauncher` 模组的检测，以及 `0.x.y-alpha` 形式的版本号解析。

## 🛠 优化方案

优化方案是一套用户可编辑的规则集合，包含：

| 规则类型 | 作用 |
| --- | --- |
| 模组规则 | 按名称、版本、加载器、关键词等匹配模组，执行启用 / 禁用等操作 |
| 配置规则 | 指定配置路径与内容，按策略（仅新建 / 覆盖 / 缺失时追加）写入 |
| 冲突规则 | 定义互斥模组关键词对，按「仅提示 / 禁用 A / 禁用 B」处理 |
| 方案设置 | 并发数、是否自动备份、是否覆盖已有配置、是否自动修复冲突、清单型方案释放等 |

内置 **九大优化模块** 供规则归类：启动优化、帧数优化、游戏刻优化、生成优化、网络优化、资源优化、物品管理器优化、特性优化、通用优化。

> 应用本身不内置任何优化清单，需导入由方案分享渠道提供的优化方案压缩包后使用；方案规则完全可见、可改，风险由使用者自行评估。

## 🤖 AI 诊断日志

当游戏崩溃或需要排查问题时，可在「功能 → 分享 → AI分享日志」中选择实例。应用会整理并收集：

- 实例名称、文件夹名、游戏版本、加载器、模组 / 禁用模组清单、FCL 版本信息
- 应用内运行日志快照
- 游戏与启动器日志（`latest.log`、`debug.log`、`fml-client-latest.log`、`logs/latest_game.log` 等）
- 最新崩溃报告（`crash-reports`）与 JVM 崩溃日志（`hs_err_pid*.log`）
- 对 `--accessToken` 等敏感字段自动脱敏

整理完成后日志会复制到剪贴板，并自动在内置网页中打开豆包，直接粘贴即可让 AI 协助分析。

## 🧱 技术栈与构建

- 语言：Java 17（Android）
- SDK：`compileSdk 34` / `targetSdk 34` / `minSdk 24`
- 构建插件：Android Gradle Plugin 8.5.2
- 主要依赖：AndroidX Core、AndroidX DocumentFile、Shizuku API / Provider 13.1.0
- 高权限读写：`PrivilegedIO` 在 Root 或 Shizuku 环境下通过 shell 脚本完成私有目录读取、文件拷贝与写回

构建调试包：

```bash
# 需要已安装 JDK 17、Android SDK（API 34）与 Gradle 8.x
export ANDROID_HOME=/path/to/android-sdk
gradle assembleDebug
```

产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 📂 项目结构

```text
app/src/main/java/com/packoptimizer/app/
├── OnboardingActivity.java   # 首次启动引导：准备项检测、协议确认、开屏动效
├── MainActivity.java         # 主页 / 功能 / 设置 / 关于，优化、备份、日志分享入口
├── InstanceActivity.java     # 启动器目录扫描、实例列表与校验结果
├── OptimizerEngine.java      # 版本与加载器识别、方案执行、扫描与冲突检测
├── Plan.java                 # 可配置优化方案的数据模型与序列化
├── PlanActivity.java         # 方案导入导出与规则编辑界面
├── PlanImporter.java         # 方案压缩包校验与导入
├── PrivilegedIO.java         # Root / Shizuku 高权限文件读写与目录扫描
├── WebViewActivity.java      # 内置网页（豆包、链接页面）
├── ZipHelper.java            # 压缩包处理
├── SplashFxView.java         # 开屏动效绘制
└── com/qyin/liquidglass/     # 液态玻璃导航组件
```

## 🙏 致谢

- [Qyin24/qyin-liquid-glass](https://github.com/Qyin24/qyin-liquid-glass)：液态玻璃效果（MIT License）
- [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix)：UI 风格参考
- [FCL-Team/FoldCraftLauncher](https://github.com/FCL-Team/FoldCraftLauncher)：FCL 启动器及日志分享、实例诊断逻辑参考
- [Zalith Launcher](https://github.com/ZalithLauncher/ZalithLauncher) 与 [Shizuku](https://github.com/RikkaApps/Shizuku)：启动器环境与权限框架
- [Cleanroom](https://github.com/CleanroomMC/Cleanroom)：Minecraft 1.12.2 加载器
- 开发灵感：[b23.tv/hUVD5DV](https://b23.tv/hUVD5DV)

## ⚠️ 免责声明

- 本项目为免费、非官方的个人学习与交流工具，与 Mojang Studios、Microsoft、FCL、Zalith Launcher、Shizuku、Cleanroom 等官方或第三方项目无任何关联。
- 本工具会修改所选整合包目录内的配置文件，并在修改前自动创建备份。请在使用前自行确认数据安全；因误操作、第三方模组或设备环境导致的任何直接或间接损失，均由使用者自行承担。
- 请确保你对所选整合包及模组拥有合法使用权，不得将本工具用于商业用途或任何违法用途。
- Minecraft 及相关内容的版权归其各自权利人所有。
