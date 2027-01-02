# 整合包优化助手（Modpack Optimization Assistant）

> 面向 Android 的 Minecraft 整合包一键优化工具：自动扫描 FCL / Zalith Launcher 实例，识别游戏版本与加载器，按可自由配置的优化方案完成配置部署，并自动备份、支持一键恢复与 AI 日志诊断。

![Platform](https://img.shields.io/badge/Platform-Android%207.0%2B-3DDC84?logo=android&logoColor=white)
![Version](https://img.shields.io/badge/Version-1.6--beta-blue)
![Language](https://img.shields.io/badge/Language-Java%2017%20%2B%20Rust-orange)
![Privacy](https://img.shields.io/badge/Data-Local%20Only-success)

![预览图](docs/preview.png)

## ✨ 功能特性

- **启动器实例扫描（Rust 核心）**：扫描核心使用 Rust 实现（`libpackscanner.so`，通过 JNI 调用），自动检测 FCL（Fold Craft Launcher）与 Zalith Launcher 的整合包实例，支持共有目录、私有目录和自定义路径；没有 Root 时可通过 Shizuku 授权访问私有目录。支持**多线程扫描**（单次提权调用枚举全部目录、实例识别线程池并行、全内存识别不落盘）、**GPU 加速搜索**（Vulkan 计算着色器并行完成模组文件名的小写化与后缀/特征检索，设备不支持 Vulkan 时自动回退 CPU，可在扫描页开关）与**后台静默扫描**（前台低优先级通知中运行，不弹窗、不刷屏，结果写入缓存供下次秒开）。
- **disabled.json 模组禁用清单**：优化方案 zip 根目录（或 `overrides/`）若包含 `disabled.json`，开始优化时会在实例 `mods/` 目录中检索清单列出的模组名称，命中后把 `.jar` 重命名为 `.jar.disabled`（同时清理远端/SAF 中的旧 `.jar`）；zip 中没有该文件时完全跳过此项检测。支持字符串数组、对象/映射、`{"disabled":[...]}` 与逐行文本等格式。
- **精准识别实例信息**：解析实例元数据，识别整合包名称、游戏版本、加载器及版本号（Forge / NeoForge / Fabric / Quilt / Cleanroom），并统计模组数量与已禁用模组。
- **优化方案完全自主配置**：模组规则、配置规则、冲突规则均由方案 JSON 驱动，不内置硬编码的模组清单；支持应用内编辑、导入、导出与直接修改 JSON。
- **一键优化与部署**：按方案将规则与文件部署到所选实例或整合包，支持「清单型方案」直接释放方案压缩包内文件。
- **CurseForge 整合包安装（新增）**：导入方案 zip 时校验 `key.txt` / `Version.txt`，通过后把与它们同级目录的整合包 zip 复制到应用私有目录；点击「开始优化」后参考 [zack-zzq/curseforge-dl](https://github.com/zack-zzq/curseforge-dl) 的流程解析 `manifest.json`，经 CurseForge API 解析并下载模组 / 资源包 / 光影到私有目录，再将 zip 内 `overrides` 与下载的文件一并写入对应启动器实例。已配置有效 API Key 时优先使用 CurseForge 官方 API，未配置或 Key 失效时自动降级到免 Key 的 MCIM 镜像（[mod.mcimirror.top/curseforge](https://mod.mcimirror.top/curseforge)）。**仅下载附加文件，不下载 Minecraft 游戏本体、加载器库或资源索引**。
- **自动备份与恢复**：优化前可自动备份被修改的文件，随时一键恢复。
- **冲突修复**：按冲突规则提示或自动禁用冲突模组。
- **AI 分享日志**：优先读取实例最新的 `crash-reports` 崩溃报告，没有崩溃报告时读取 `logs` 游戏日志；自动脱敏 `accessToken` 后上传到 mclo.gs，把生成的短链接复制到剪贴板，并在内置网页中打开 WorkBuddy（[workbuddy.cn/app](https://www.workbuddy.cn/app)），方便直接把链接粘贴给 AI 分析。
- **关于页网盘展开菜单**：点击「关于 → APP更新网盘」会高亮该行并在右下方弹出液态玻璃浮层（与底部导航同款玻璃观感），带缩放回弹与淡入动画，展开后可选择「百度网盘」或「夸克网盘」跳转浏览器；点击外部、返回键、滚动或切换页面时自动收起。
- **APP动效管理**：设置页新增「APP动效」栏目，可即时开关液态玻璃效果、导航栏弹性动效、开关动效、页面切换动效，并选择轻柔 / 标准 / 灵动三档动效强度；配置持久化保存。
- **启动更新检测**：每次启动检查 GitHub Releases，发现高于当前版本的更新时弹出更新日志；点击「前往更新」可选择 GitHub 更新或网盘更新，点击「网盘更新」会展开与关于页一致的液态玻璃网盘列表（百度网盘 / 夸克网盘）并跳转对应下载页；关于页提供「检测更新」按钮，可随时手动检测并提示最新版本或网络失败。
- **本地优先，隐私友好**：目录扫描、优化、备份、日志整理全部在设备本地完成，应用不收集或上传个人数据。
- **现代界面**：开屏动效、深浅色自动跟随、底部与开关采用 AndroidLiquidGlass 风格液态玻璃（模糊 + 圆角折射透镜 + 色散 + 45° 边缘高光 + 弹性形变），支持 8 种玻璃风格与「APP动效」中统一管理。

## 📱 运行要求

| 项目 | 要求 |
| --- | --- |
| 系统版本 | Android 7.0（API 24）及以上 |
| 目标版本 | Android 14（API 34） |
| 启动器 | FCL（`com.tungsten.fcl`）或 Zalith Launcher（`com.movtery.zalithlauncher.v2`） |
| 高权限 | Root 或 Shizuku（访问启动器私有目录、采集游戏日志时需要） |
| CurseForge API Key | 可选。安装 CurseForge 整合包时用于解析文件信息：有有效 Key 时优先调用官方 API，留空或 Key 失效时自动切换为免 Key 的 MCIM 镜像（`mod.mcimirror.top/curseforge`）。可在「设置」或「优化方案配置」页填写，设置页提供「获取 CurseForge API Key → 前往控制台」入口（[console.curseforge.com](https://console.curseforge.com/#/login)） |
| 其他 | 首次使用需授予所选目录的存储访问权限，并在引导页同意用户协议与免责声明 |

## 🚀 安装

1. 前往本仓库的 [Releases](https://github.com/dspqle/Modpack-Optimization-Assistant/releases/latest) 页面下载最新 APK（当前版本 `1.7-beta`）。
2. 如无法访问 GitHub，可通过应用内「关于 → APP更新网盘」展开液态玻璃列表，选择百度网盘或夸克网盘打开下载页获取安装包。
3. 安装后按首次启动引导完成准备项检测：已安装启动器、Root 或 Shizuku 权限。

## 🧭 快速上手

1. **下载优化方案**：在「主页 → 优化方案」中点击「下载优化方案」，获取方案压缩包。
2. **导入方案**：进入「功能 → 优化方案配置」→「导入」，选择下载的方案压缩包；应用会校验 `key.txt` 与 `Version.txt`，并把同级的 CurseForge 整合包 zip 复制到应用私有目录。也可在此编辑模组 / 配置 / 冲突规则或直接修改方案 JSON。
3. **配置 API Key（可选）**：在「优化方案配置」或「设置」页填写 CurseForge API Key（可在 [CurseForge for Studios 控制台](https://console.curseforge.com/#/login) 申请，设置页已提供直达链接）。填写有效 Key 时优先使用官方 API，留空或 Key 失效时会自动降级到免 Key 的 MCIM 镜像，无需 Key 也能正常下载。
4. **扫描实例**：进入 App 后会在后台自动静默扫描启动器目录并缓存结果（可在扫描页关闭自动开关）；进入「功能 → 扫描启动器整合包」时后台扫描会暂停并记录已完成根目录的断点，关闭扫描页后自动按断点继续。应用会自动识别 FCL / ZL 目录，也可以手动选择整合包文件夹、整合包 zip / `.mrpack` 或添加自定义路径。点击「扫描整合包实例」会调用 Rust 多线程扫描并输出日志与表格（若存在未完成的断点记录，会自动续扫而不是从头开始）；点击「后台静默扫描」可在页面内手动触发后台执行。然后勾选需要优化的实例。
5. **开始优化**：选中实例后回到「功能 → 优化操作」点击「开始优化」。CurseForge 整合包模式会解析 manifest、下载模组并释放 `overrides` 到对应版本实例；普通方案则按规则优化并在需要时自动备份。**所有下载与释放操作均在点击「开始优化」后执行**。
6. **后续维护**：可随时点击「冲突修复」按规则处理冲突，或点击「恢复备份」还原到优化前的状态。

## 🔍 启动器实例扫描说明

- **Rust 扫描核心**：`app/src/main/rust/packscanner` 编译为 `libpackscanner.so`（arm64-v8a / armeabi-v7a / x86_64 / x86），负责枚举结果解析、内存识别（不再写磁盘镜像）与有效性校验，Java 仅通过 `PrivilegedIO.execScan` 提供 Root / Shizuku 提权执行通道。
- **多线程扫描**：逐根目录调用提权枚举（脚本经 stdin 送入 `sh -s`，每次只处理一个根目录以便暂停与断点记录；脚本内用 shell 内建与 glob 完成枚举，避免逐文件派生进程），枚举结果解析后由线程池并行在内存中完成整合包识别与校验（默认使用设备最大线程数，可在扫描页用滑动条减少，上限 32），不再创建镜像文件。扫描日志会显示本次使用的线程数与耗时。
- **GPU 加速搜索**：扫描页新增「GPU 加速搜索」开关（默认开启，可在关闭后仅使用 CPU）。Rust 侧通过 `gpu_vk.c` 动态加载 `libvulkan.so`（不强制依赖 Vulkan 运行库），用 SPIR-V 计算着色器（`modsearch.comp` → `modsearch.spv`）批量并行处理所有实例的模组文件名：ASCII 小写化、`.disabled`/`.old` 后缀识别、`.jar`/`.zip`/`.litemod` 判定以及 OptiFine / CleanroomRelauncher 特征检索，识别阶段直接复用 GPU 结果。没有 Vulkan、初始化失败或计算失败时自动逐项回退 CPU，结果与纯 CPU 路径保持一致；扫描日志与缓存状态会显示 GPU 名称、设备类型与处理条数。
- **后台静默扫描与断点续扫**：进入 App 且 Root / Shizuku 权限就绪后，`ScanService` 自动以前台低优先级通知运行静默扫描，完成后将结果写入 `ScanCache`（`files/rust_scan_cache.tsv`）。进入扫描页时自动暂停后台扫描，Rust 会把已完成根目录的实例识别结果写入断点文件 `scan/scan_checkpoint.tsv`（每个根目录完成后立即落盘）；关闭扫描页后在后台按断点继续，手动点击「扫描整合包实例」同样会复用断点继续扫描，已识别的根目录不会重复枚举。全部完成后自动清理断点文件。
- 自动识别以下目录：FCL 共有目录、FCL 私有目录、ZL 私有目录、ZL 共有目录（自动探测公共存储中的 `ZalithLauncher/.minecraft` 等公共 `.minecraft` 目录），并支持自定义路径。每个目录会实时显示「可读写 / 仅可读 / 无权限（Android/data 受限）/ 不存在」访问状态。
- **Shizuku 访问增强**：授权后自动探测运行身份（Shell UID 2000 或 Root UID 0）。**Shell 身份即可直接读写共享存储与 `Android/data` 下的私有目录，无需 Root 或 `su` 提权**；若目录仍显示「无权限（Android/data 受限）」，会在日志中给出排查提示。远程进程统一由独立阻塞等待线程回收，规避 `ShizukuRemoteProcess` 在进程运行期间调用 `exitValue()` / 超时等待抛出 `RuntimeException` 导致扫描立即失败的问题；进程通道初始化、流读取与等待异常均会转换为可读错误信息写入日志。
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

## 📦 CurseForge 整合包安装流程

适用于「优化方案 zip 内包含 CurseForge 整合包」的分发方式，流程如下：

1. **导入校验**：保持原有校验规则，检查 `key.txt`（Base64 解码后等于授权密钥）与 `Version.txt`（不得高于当前 APP 版本）。
2. **提取整合包**：在 `key.txt` / `Version.txt` 同级目录查找整合包 zip，并复制到应用私有目录 `files/curse_pack/modpack.zip`。
3. **点击开始优化后执行**：
   - 解析整合包内 `manifest.json`（名称、版本、MC 版本、加载器、文件清单、`overrides` 前缀）。
   - 通过 CurseForge v1 API 解析每个 `projectID` / `fileID` 的文件名、下载地址和 `classId`：已配置 API Key 时优先请求官方 API（`x-api-key`）；未配置 Key 时直接使用 MCIM 免 Key 镜像（`https://mod.mcimirror.top/curseforge`）；Key 失效（HTTP 401/403）时自动降级并切换至 MCIM 镜像，其他请求失败也会尝试镜像兜底。下载地址为空时按 curseforge-dl 的规则回退到 `https://edge.forgecdn.net/files/{id/1000}/{id%1000}/{fileName}`。
   - 按 `classId` 归入 `mods` / `resourcepacks` / `shaderpacks`，并发下载到私有目录 `files/curse_pack/downloads/`（失败自动重试 3 次），同时生成 `resolved_manifest.json`。
   - 将整合包 zip 内 `overrides/` 下的全部文件释放到目标实例目录，再把下载好的模组 / 资源包 / 光影并入对应目录；同名文件会被覆盖。
   - **不会下载 Minecraft 游戏本体、加载器库、资源索引或启动器本体**。
4. **写入实例**：通过 Root / Shizuku 将变更文件同步到所选启动器实例（支持多选实例，共用一次下载缓存）。

> 该流程在 Java 中按 MIT 协议的 [zack-zzq/curseforge-dl](https://github.com/zack-zzq/curseforge-dl) 实现思路复刻，无需在设备上运行 Python。

## 🤖 AI 诊断日志

当游戏崩溃或需要排查问题时，可在「功能 → 分享 → AI分享日志」中选择实例。应用会按以下规则检索并上传日志：

- **优先**：实例目录下 `crash-reports` 中最新的崩溃报告（读取前部内容，通常包含崩溃原因与堆栈）
- **回退**：没有崩溃报告时读取 `logs` 日志，依次尝试 `logs/latest.log`、`logs/debug.log`、`logs/fml-client-latest.log`，再回退到 `logs` 目录下最新文件（取末尾内容）
- 上传前自动脱敏 `--accessToken` 等敏感字段，再通过 mclo.gs 公开 API 上传（单条上限 10 MiB / 25000 行，由 mclo.gs 自动处理 IP 等敏感信息）
- 上传成功后把 mclo.gs 日志链接复制到剪贴板，并自动在内置网页中打开 [WorkBuddy](https://www.workbuddy.cn/app)，直接粘贴链接即可让 AI 协助分析；多选实例时会逐个上传并复制对应链接

## 🧱 技术栈与构建

- 语言：Java 17（Android）+ Rust 2021（扫描核心 `libpackscanner.so`，JNI）
- SDK：`compileSdk 34` / `targetSdk 34` / `minSdk 24`
- 构建插件：Android Gradle Plugin 8.5.2
- 主要依赖：AndroidX Core、AndroidX DocumentFile、Shizuku API / Provider 13.1.0；Rust 侧依赖 `jni 0.21`
- 高权限读写：`PrivilegedIO` 在 Root 或 Shizuku 环境下通过 shell 完成私有目录读取、文件拷贝与写回；Shizuku 通道统一使用 `/system/bin/sh` 绝对路径，支持 Shell / Root 身份探测、目录级权限探针（区分「不存在」与「权限被拒」）与远程进程通信异常隔离（独立阻塞等待线程规避 `ShizukuRemoteProcess.exitValue` 抛 `RuntimeException`）；Shizuku 以 Shell 身份即可访问 FCL / ZL 的私有目录与共有目录，无需 Root；扫描时由 Rust 通过 `PrivilegedIO.execScan` 复用提权通道执行枚举脚本（脚本经 stdin 传入 `sh -s`，避免超长命令行参数）
- 扫描核心构建：`app/src/main/rust/packscanner/build-android.sh`（需要 Rust 工具链 + `rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android i686-linux-android`，Android NDK 27）；脚本会先用 NDK 的 `glslc` 编译 `modsearch.comp` 为 `modsearch.spv`，`build.rs` 再用 NDK clang 把 `gpu_vk.c` 编译成静态库链接进扫描核心（`libvulkan.so` 运行时通过 `dlopen` 加载，无 Vulkan 设备也能正常加载库）。链接器已开启 `-Wl,-z,max-page-size=16384`，生成的 `libpackscanner.so` 全部按 16 KB 页对齐，兼容 Android 15+ 的 16 KB 页设备

构建调试包：

```bash
# 1) 重新编译 Rust 扫描核心并输出到 app/src/main/jniLibs/<abi>/（仓库已包含预编译产物，如无修改可跳过）
app/src/main/rust/packscanner/build-android.sh
# 2) 构建 APK：需要已安装 JDK 17、Android SDK（API 34）与 Gradle 8.x
export ANDROID_HOME=/path/to/android-sdk
gradle assembleDebug
```

产物位于 `app/build/outputs/apk/debug/app-debug.apk`。Rust 侧单元测试：`cd app/src/main/rust/packscanner && cargo test`。

## 📂 项目结构

```text
app/src/main/java/com/packoptimizer/app/
├── OnboardingActivity.java   # 首次启动引导：准备项检测、协议确认、开屏动效
├── MainActivity.java         # 主页 / 功能 / 设置 / 关于，优化、备份、日志分享入口
├── InstanceActivity.java     # 启动器目录扫描、实例列表与校验结果（多线程扫描 / 后台静默扫描入口）
├── RustScanner.java          # Rust 扫描核心 JNI 封装与 TSV 结果解析
├── ScanService.java          # 后台静默扫描前台服务（低优先级通知、自动取消）
├── ScanBus.java              # 后台扫描状态总线（连接服务与页面）
├── ScanCache.java            # 扫描结果磁盘缓存
├── OptimizerEngine.java      # 版本与加载器识别、方案执行、扫描与冲突检测
├── DisabledMods.java         # disabled.json 解析与模组 .jar -> .jar.disabled 重命名
├── Plan.java                 # 可配置优化方案的数据模型与序列化
├── PlanActivity.java         # 方案导入导出与规则编辑界面
├── PlanImporter.java         # 方案压缩包校验与导入（含同级 CurseForge 整合包提取）
├── CurseManifest.java        # CurseForge 整合包 manifest.json 解析
├── CursePackStore.java       # 整合包 zip 与下载缓存的私有目录存储
├── CurseForgeInstaller.java  # CurseForge 模组解析、下载与 overrides 安装流程
├── NetdiskPopupView.java     # 网盘展开列表的玻璃浮层视图（关于页 / 下载方案 / 更新弹窗共用）
├── NetdiskExpandPopup.java   # 网盘展开列表的锚点定位、背景采样与展开/收起动画控制
├── PrivilegedIO.java         # Root / Shizuku 高权限文件读写与提权执行桥（execScan）
├── WebViewActivity.java      # 内置网页（WorkBuddy、链接页面）
├── ZipHelper.java            # 压缩包处理
├── SplashFxView.java         # 开屏动效绘制
├── AppMotionConfig.java      # 设置页「APP动效」配置持久化与同步
├── com/kyant/backdrop/       # AndroidLiquidGlass 风格液态玻璃（导航栏 / 网盘浮层 / 开关 / 渲染器 / 动效开关）
app/src/main/rust/packscanner/
├── Cargo.toml
├── build.rs                  # 编译 gpu_vk.c 为静态库并链接
├── build-android.sh          # 编译 SPIR-V 着色器 + 交叉编译 4 个 ABI 到 app/src/main/jniLibs/
└── src/
    ├── lib.rs                # JNI 入口（nativeScan / nativeCancel / nativeVersion）
    ├── scan.rs               # 单次 root 枚举 + GPU 预分类 + 线程池内存识别、TSV 输出
    ├── gpu.rs                # GPU 加速批处理封装（Vulkan 不可用时回退 CPU）
    ├── gpu_vk.c              # Vulkan 计算管线（动态加载 libvulkan.so）
    ├── modsearch.comp        # 计算着色器源码（模组文件名检索/分类）
    ├── modsearch.spv         # 预编译 SPIR-V
    ├── detect.rs             # 整合包识别与有效性校验（移植自 OptimizerEngine.detect）
    ├── hint.rs               # MC 版本 / 加载器版本提示解析
    ├── json.rs               # 轻量 JSON 解析
    ├── model.rs              # 扫描数据模型
    └── scan_script.sh        # 设备端提权枚举脚本
```

## 🙏 致谢

- [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)：液态玻璃折射 / 色散 / 高光着色器与导航栏、网盘浮层、开关交互效果（Apache License 2.0）
- [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix)：UI 风格参考
- [FCL-Team/FoldCraftLauncher](https://github.com/FCL-Team/FoldCraftLauncher)：FCL 启动器及日志分享、实例诊断逻辑参考
- [Zalith Launcher](https://github.com/ZalithLauncher/ZalithLauncher) 与 [Shizuku](https://github.com/RikkaApps/Shizuku)：启动器环境与权限框架
- [Cleanroom](https://github.com/CleanroomMC/Cleanroom)：Minecraft 1.12.2 加载器
- [zack-zzq/curseforge-dl](https://github.com/zack-zzq/curseforge-dl)：CurseForge 整合包解析与模组下载流程参考（MIT License）
- 开发灵感：[b23.tv/hUVD5DV](https://b23.tv/hUVD5DV)

## ⚠️ 免责声明

- 本项目为免费、非官方的个人学习与交流工具，与 Mojang Studios、Microsoft、FCL、Zalith Launcher、Shizuku、Cleanroom 等官方或第三方项目无任何关联。
- 本工具会修改所选整合包目录内的配置文件，并在修改前自动创建备份。请在使用前自行确认数据安全；因误操作、第三方模组或设备环境导致的任何直接或间接损失，均由使用者自行承担。
- 请确保你对所选整合包及模组拥有合法使用权，不得将本工具用于商业用途或任何违法用途。
- Minecraft 及相关内容的版权归其各自权利人所有。
