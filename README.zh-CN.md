<div align="center">

<h1>tML Pocket Launcher</h1>

<img src="docs/branding/tml-pocket-launcher/current/pocket-launcher-192.png" width="80" height="80" alt="tML Pocket Launcher 启动器图标" />

**在 Android 上用桌面版 tModLoader 玩《泰拉瑞亚》，直接从 Steam 创意工坊安装模组。**

[![启动器版本](https://img.shields.io/github/v/release/FireworkSky/tML-Pocket-Launcher?label=launcher&color=409566)](https://github.com/FireworkSky/tML-Pocket-Launcher/releases/latest)
![Android 9+ · ARM64](https://img.shields.io/badge/Android-9%2B%20%7C%20ARM64-278557?logo=android&logoColor=white)
![.NET 10 / 11](https://img.shields.io/badge/.NET-10%20%2F%2011-512BD4?logo=dotnet&logoColor=white)
[![GPL-3.0-only](https://img.shields.io/badge/license-GPL--3.0--only-e56b24)](LICENSE)
<br />
[![累计下载](https://img.shields.io/github/downloads/FireworkSky/tML-Pocket-Launcher/total?color=1675d1)](https://github.com/FireworkSky/tML-Pocket-Launcher/releases)
[![最近提交](https://img.shields.io/github/last-commit/FireworkSky/tML-Pocket-Launcher?color=62b122)](https://github.com/FireworkSky/tML-Pocket-Launcher/commits/main/)

[![下载 Android APK](https://img.shields.io/badge/Download-APK-238636?logo=android&logoColor=white)](https://fireworksky.github.io/tML-Pocket-Launcher/index.html#install)
[![iOS 项目](https://img.shields.io/badge/iOS-Project-0969da?logo=apple&logoColor=white)](https://github.com/IndiiSkies/tML-Pocket-iOS)
[![Discord 成员人数](https://img.shields.io/badge/dynamic/json?url=https%3A%2F%2Fdiscord.com%2Fapi%2Fv10%2Finvites%2FEzChN5tDW%3Fwith_counts%3Dtrue&query=%24.approximate_member_count&label=Discord&suffix=%20members&logo=discord&logoColor=white&color=5865F2)](https://discord.gg/EzChN5tDW)
[![QQ 群](https://img.shields.io/badge/QQ-Group-12b7f5?logo=qq&logoColor=white)](https://qm.qq.com/q/260HNI4rsU)
[![YouTube](https://img.shields.io/badge/YouTube-%40tMLPocketLauncher-202124?logo=youtube&logoColor=white)](https://www.youtube.com/@tMLPocketLauncher)

iPhone 和 iPad 版仍处于实验阶段。[查看 iOS 设备要求与安装指南](https://github.com/IndiiSkies/tML-Pocket-iOS)

[安装指南](docs/getting-started.md) · [常见问题](docs/troubleshooting.md) · [项目文档](docs/README.md) · [社区](#社区与联系方式) · [English](README.md)

<img src="website/assets/1.jpg" width="100%" alt="模组实机画面与触控布局" />

</div>

## 主要功能

- **模组管理**　导入本地模组、检查更新、下载前置模组，用分享码或二维码共享模组包。
- **游戏来源**　从 Steam、GOG 下载或导入游戏，也能直接转换已安装的 Terraria PE 资源。
- **多版本与存档**　同时安装多个 tModLoader 版本，分开管理角色、世界和模组，启动前可自动备份。
- **触控与键鼠**　在游戏里调整摇杆和按键位置，绑定模组快捷键，或接入键鼠。
- **性能调节**　切换 OpenGL ES 或 Vulkan，调整分辨率、内存和帧率上限。
- **多人联机**　用手机创建多人世界，与好友联机（实验性）。

## 开始使用

需要 **Android 9 或更高版本（ARM64）** 和正版《泰拉瑞亚》。[Steam](https://store.steampowered.com/app/105600/Terraria/) · [GOG](https://www.gog.com/en/game/terraria) · [Google Play](https://play.google.com/store/apps/details?id=com.and.games505.TerrariaPaid)

1. [安装启动器 APK](https://github.com/FireworkSky/tML-Pocket-Launcher/releases/latest)，打开「游戏 → 添加游戏」，选择游戏来源。
2. 在首页点「准备游戏」，选择并安装 tModLoader 版本。
3. 点「下载模组」，在「模组管理」中启用想玩的模组，再点「启动游戏」。

[安装与备份](docs/getting-started.md) · [Terraria PE 转换](docs/terraria-pe.md) · [版本说明](https://github.com/FireworkSky/tML-Pocket-Launcher/releases)

<details>
<summary>离线启动、PE 转换与兼容性</summary>

- 通过启动器下载的 Steam 版和导入的 GOG 版可离线启动。手动导入 Steam ZIP 后，每次启动都需要联网验证所有权。GOG 仅支持单文件安装包。
- 支持已安装的国际版和日版 Terraria PE。首次转换请预留至少 2 GiB 空间。
- 联机托管支持 tModLoader `2026.09.3.1` 和 `2026.10.3.1`。模组兼容性和实际帧率取决于设备及驱动。
- ARMv7 测试版使用 .NET 11，详见[构建指南](docs/development.md#building-the-armv7-test-apk)。[更多兼容性说明](docs/android-launcher.md)

</details>

## 社区与联系方式

[Discord](https://discord.gg/EzChN5tDW) · [QQ 群](https://qm.qq.com/q/260HNI4rsU) · [腾讯频道](https://pd.qq.com/s/dl5d1o946h) · [YouTube](https://www.youtube.com/@tMLPocketLauncher) · [Issues](https://github.com/FireworkSky/tML-Pocket-Launcher/issues) · [Patreon](https://www.patreon.com/cw/tMLPocketLauncher)

[贡献指南](CONTRIBUTING.md) · [开发文档](docs/development.md) · [安全报告](SECURITY.md)

反馈问题时请附上设备型号、系统和启动器版本、复现步骤及脱敏日志。

## 致谢 tModLoader 团队

感谢 tModLoader 团队和所有贡献者长期维护模组加载器、开发接口和文档。得益于你们的工作，Android 玩家也能体验《泰拉瑞亚》社区为桌面版 tModLoader 创作的模组。[tModLoader 官方仓库](https://github.com/tModLoader/tModLoader)

## 从源码构建

<details>
<summary>构建步骤与项目结构</summary>

推荐使用 **Windows + PowerShell**；当前脚本按该环境组织，其他主机环境尚未完整验证。

### 环境

| 工具        | 要求                                                           |
| ----------- | -------------------------------------------------------------- |
| .NET SDK    | 10，具体策略见 [`global.json`](global.json)                    |
| Java        | JDK 21 或兼容的 Android Studio JBR                             |
| Android SDK | Platform 37                                                    |
| Android NDK | `30.0.14904198 rc1`，见 Gradle 配置                            |
| CMake       | `3.22.1`                                                       |
| Node.js     | 22+，仅用于旧版网页预览，配合 npm                                                  |
| Python      | 3.10+，用于编译触控界面的几何绘图指令                       |
| Git         | 支持子模块；首次克隆需要 `--recurse-submodules`                |
| 编译参考    | 已安装的预编译 Terraria `1.4.4.9` / tML `2026.09.3.1` 发行目录 |

```powershell
git clone --recurse-submodules https://github.com/FireworkSky/tML-Pocket-Launcher.git tML-Pocket-Launcher
Set-Location tML-Pocket-Launcher

# 路径替换成自己的本地安装目录；只准备编译引用，不打包游戏本体。
.\scripts\build\prepare-game-references.ps1 -TmlRoot '<预编译 tModLoader 安装目录>'

# 配置 JAVA_HOME、ANDROID_HOME，或在 android/local.properties 中设置 sdk.dir。
.\scripts\checks\verify.ps1 -Android -Assemble
```

首次构建需要下载 Gradle、Maven、NuGet 和 npm 依赖。详见 [开发指南](docs/development.md)，不要把本机 SDK 路径、账号凭据或游戏资源加入仓库。

调试 APK 输出到 `android/app/build/outputs/apk/debug/app-arm64-v8a-debug.apk`。

### 单独预览界面

```powershell
Set-Location ui/launcher
npm ci
npm run dev
```

打开 `http://127.0.0.1:8769/preview.html` 可查看横竖屏手机预览。该预览对应旧版网页界面。生产 APK 的启动器及 Android 游戏工具使用 Jetpack Compose，游戏渲染在独立 SDL/CoreCLR 进程中运行。

### 验证

```powershell
# 布局、命名规范与托管构建
.\scripts\checks\verify.ps1

# 旧版浏览器预览的类型检查、构建与格式检查
Push-Location ui/launcher
npm run check
npm run build
npm run format:check
Pop-Location

# APK 的必要文件与游戏本体排除检查
.\scripts\checks\check-apk.ps1 -ApkPath android/app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```

Android Studio 和命令行的 Debug、Release 构建默认包含 Terraria PE 转换器。转换使用内置贴图尺寸清单和本机 PE 资源。启动器会检查所选 tModLoader 版本是否包含转换资源所需的着色器和纹理。

真机启动、账号资源传输和触控游玩需在设备上验证。

## 项目结构

```text
tML-Pocket-Launcher/
├── android/                  Android 应用、Gradle、JNI 与原生运行宿主
│   └── app/src/              Android Kotlin/Java 源码
├── managed/                  C# 宿主、平台兼容与 Steam/GOG 服务
│   ├── MobileLauncher.Bootstrap/、Host/Stores/ 启动器托管组件
│   ├── MobileLauncher.Gameplay/ 游戏内输入、原版界面与模组适配
├── ui/launcher/              旧版 React + TypeScript 浏览器预览
├── scripts/
│   ├── build/                启动器构建准备脚本
│   ├── checks/               结构、运行时与 APK 校验
│   └── design/               图标源文件与导出工具
├── external/                 SDL、FNA3D、FAudio、补丁源码子模块及 MonoMod 依赖
│   ├── tML-Pocket-Patches/   移动端补丁独立项目
├── docs/                     使用、架构、开发与设计文档
└── MobileLauncher.slnx       C# 解决方案入口
```

Android、C# 与 Web UI 源码分别归位；`build/`、`bin/`、`obj/` 和缓存不上传。架构与数据目录见 [架构说明](docs/architecture.md)。

</details>

## 许可证

启动器自有代码采用 GNU General Public License v3.0（`GPL-3.0-only`）。[完整许可证](LICENSE)

Terraria 资源和第三方标志归各自权利人所有。[第三方声明](THIRD_PARTY_NOTICES.md)

<details>
<summary>致谢与第三方组件授权</summary>

感谢 [tModLoader](https://github.com/tModLoader/tModLoader)、[FNA](https://github.com/FNA-XNA/FNA)、Re-Logic、[RotatingArtDev](https://github.com/RotatingArtDev)、SteamKit、SDL、FNA3D、FAudio、MonoMod，以及 React、Animate UI、Inspira UI、Lucide 等依赖的贡献者。

启动器和 README 使用用户选定的像素齿轮与树木图标。当前图标原图、各尺寸导出和 Android 裁切预览见 [`docs/branding/tml-pocket-launcher/current`](docs/branding/tml-pocket-launcher/current)；其他方案保留为历史设计。

下表列出启动器使用的主要组件和素材。Android 适配分支、随包声明和其他依赖见[第三方声明](THIRD_PARTY_NOTICES.md)。

### 游戏运行与资源读取

| 库或素材 | 版权署名 | 许可证 | 官方链接 |
| --- | --- | --- | --- |
| SDL 3.2.31 | Sam Lantinga | Zlib | [RotatingArtDev/SDL](https://github.com/RotatingArtDev/SDL/tree/8cddfc209463f76072304c0425024fed47c69361) |
| FNA3D | Ethan Lee | Zlib | [FNA-XNA/FNA3D](https://github.com/FNA-XNA/FNA3D) |
| FAudio | Ethan Lee, Luigi Auriemma, MonoGame Team | Zlib | [FNA-XNA/FAudio](https://github.com/FNA-XNA/FAudio) |
| Theorafile | Ethan Lee (Theorafile), Ryan C. Gordon (TheoraPlay) | Zlib | [FNA-XNA/Theorafile](https://github.com/FNA-XNA/Theorafile) |
| libogg / libtheora / libvorbis | Xiph.Org Foundation | BSD-3-Clause | [Xiph.Org](https://xiph.org/) |
| SteamKit2 3.5.0 | Ryan Stecker & SteamRE Team | LGPL-2.1¹ | [SteamRE/SteamKit](https://github.com/SteamRE/SteamKit/tree/3.5.0) |
| Apache Commons Compress 1.28.0 | The Apache Software Foundation | Apache-2.0 | [Apache Commons](https://commons.apache.org/proper/commons-compress/) |

¹ SteamKit2 的 [NuGet 包元数据](https://www.nuget.org/packages/SteamKit2/3.5.0) 标注 `LGPL-2.1-only`，随包的[许可证正文](android/app/src/main/assets/licenses/steamkit-license.txt)写明可使用 2.1 或更高版本。

### 启动器界面

| 库或素材 | 版权署名 | 许可证 | 官方链接 |
| --- | --- | --- | --- |
| React / React DOM | Meta Platforms, Inc. and affiliates | MIT | [facebook/react](https://github.com/facebook/react) |
| Motion | Motion B.V. | MIT | [Motion](https://motion.dev/) |
| Radix UI | WorkOS | MIT | [Radix UI](https://www.radix-ui.com/) |
| Animate UI 2.4.5 | Elliot Sutton | MIT + Commons Clause | [Animate UI](https://animate-ui.com/docs) |
| Inspira UI · LiquidGlass | rahulv.dev | MIT | [unovue/inspira-ui](https://github.com/unovue/inspira-ui) |
| core-js | Denis Pushkarev, CoreJS Company | MIT | [zloirock/core-js](https://github.com/zloirock/core-js) |

</details>
