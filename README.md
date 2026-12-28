<div align="center">

<h1>tML Pocket Launcher</h1>

<img src="docs/branding/tml-pocket-launcher/current/pocket-launcher-192.png" width="80" height="80" alt="tML Pocket Launcher icon" />

**Play modded Terraria on Android with desktop tModLoader. Install mods directly from the Steam Workshop.**

[![Launcher release](https://img.shields.io/github/v/release/FireworkSky/tML-Pocket-Launcher?label=launcher&color=409566)](https://github.com/FireworkSky/tML-Pocket-Launcher/releases/latest)
![Android 9+ · ARM64](https://img.shields.io/badge/Android-9%2B%20%7C%20ARM64-278557?logo=android&logoColor=white)
![.NET 10 / 11](https://img.shields.io/badge/.NET-10%20%2F%2011-512BD4?logo=dotnet&logoColor=white)
[![GPL-3.0-only](https://img.shields.io/badge/license-GPL--3.0--only-e56b24)](LICENSE)
<br />
[![Total downloads](https://img.shields.io/github/downloads/FireworkSky/tML-Pocket-Launcher/total?color=1675d1)](https://github.com/FireworkSky/tML-Pocket-Launcher/releases)
[![Last commit](https://img.shields.io/github/last-commit/FireworkSky/tML-Pocket-Launcher?color=62b122)](https://github.com/FireworkSky/tML-Pocket-Launcher/commits/main/)

[![Download Android APK](https://img.shields.io/badge/Download-APK-238636?logo=android&logoColor=white)](https://fireworksky.github.io/tML-Pocket-Launcher/en.html#install)
[![iOS project](https://img.shields.io/badge/iOS-Project-0969da?logo=apple&logoColor=white)](https://github.com/IndiiSkies/tML-Pocket-iOS)
[![Server Hoster](https://img.shields.io/badge/Server-Hoster-409566?logo=github&logoColor=white)](https://github.com/ItzOliverGuys/tML-Pocket-Hoster)
[![Discord members](https://img.shields.io/badge/dynamic/json?url=https%3A%2F%2Fdiscord.com%2Fapi%2Fv10%2Finvites%2FEzChN5tDW%3Fwith_counts%3Dtrue&query=%24.approximate_member_count&label=Discord&suffix=%20members&logo=discord&logoColor=white&color=5865F2)](https://discord.gg/RE5ffzDXWx)
[![QQ group](https://img.shields.io/badge/QQ-Group-12b7f5?logo=qq&logoColor=white)](https://qm.qq.com/q/260HNI4rsU)
[![YouTube](https://img.shields.io/badge/YouTube-%40tMLPocketLauncher-202124?logo=youtube&logoColor=white)](https://www.youtube.com/@tMLPocketLauncher)

The iPhone and iPad port is experimental. [Check device requirements and setup instructions](https://github.com/IndiiSkies/tML-Pocket-iOS).

[Quick start](#quick-start) · [Troubleshooting](docs/troubleshooting.md) · [Docs](docs/README.md) · [Community](#community-and-contact) · [简体中文](README.zh-CN.md)

<img src="website/assets/1.jpg" width="100%" alt="Modded gameplay with touch controls" />

</div>

## Features

- **Mods** — Install Workshop mods, fetch missing dependencies, and share modpacks with a share code or QR code.
- **Game sources** — Download Terraria from Steam or GOG, import local files, or use an installed copy of Terraria PE.
- **Profiles** — Keep multiple tModLoader versions installed. Each instance has its own characters, worlds, mods, and optional automatic backups.
- **Controls** — Move joysticks and buttons in-game, bind mod hotkeys, or use a keyboard and mouse.
- **Performance** — Switch between OpenGL ES and Vulkan. Adjust resolution, memory, and frame rate.
- **Multiplayer** — Host a world on your phone and invite friends to join (experimental), or run a dedicated server with [tML Pocket Hoster](https://github.com/ItzOliverGuys/tML-Pocket-Hoster).

## Quick start

You need **Android 9 or later (ARM64)** and a copy of Terraria from [Steam](https://store.steampowered.com/app/105600/Terraria/), [GOG](https://www.gog.com/en/game/terraria), or [Google Play](https://play.google.com/store/apps/details?id=com.and.games505.TerrariaPaid).

1. [Install the launcher APK](https://github.com/FireworkSky/tML-Pocket-Launcher/releases/latest). Open **Games → Add game** and choose your game source.
2. On Home, select **Set up game** and install a tModLoader version.
3. Tap **Get mods**, enable your picks in **Mod management**, then tap **Launch game**.

[Setup and backups](docs/getting-started.md) · [Terraria PE](docs/terraria-pe.md) · [Release notes](https://github.com/FireworkSky/tML-Pocket-Launcher/releases)

<details>
<summary>Offline play, PE conversion, and compatibility</summary>

- Terraria downloaded through the launcher from Steam and imported GOG copies work offline. Steam ZIP imports require an online ownership check at every launch. GOG imports require a single-file installer.
- For Terraria PE, install the international or Japanese Android edition and leave at least 2 GiB free for initial conversion.
- Hosting supports tModLoader `2026.09.3.1` and `2026.10.3.1`. Mod compatibility and performance depend on the device and GPU driver.
- ARM64 ships with .NET 10 and can download .NET 11. [Experimental ARMv7 builds](docs/development.md#building-the-armv7-test-apk) use .NET 11 only.
- Renderer plugins and custom drivers run native code in the game process. SHA-256 checks verify file integrity. [Compatibility notes](docs/android-launcher.md)

</details>

## Community and contact

[Discord](https://discord.gg/RE5ffzDXWx) · [QQ group](https://qm.qq.com/q/260HNI4rsU) · [QQ Channel](https://pd.qq.com/s/dl5d1o946h) · [YouTube](https://www.youtube.com/@tMLPocketLauncher) · [Issues](https://github.com/FireworkSky/tML-Pocket-Launcher/issues) · [Patreon](https://www.patreon.com/cw/tMLPocketLauncher)

[Contributing](CONTRIBUTING.md) · [Development](docs/development.md) · [Security](SECURITY.md)

When reporting an issue, include your device, Android and launcher versions, steps to reproduce, and sanitized logs.

## Thanks to the tModLoader team

Thank you to the tModLoader team and everyone who contributes to the mod loader, its APIs, and its documentation. Your work makes it possible for Android players to enjoy the mods that the Terraria community creates for desktop tModLoader. [tModLoader on GitHub](https://github.com/tModLoader/tModLoader)

## Build

<details>
<summary>Build instructions and repository layout</summary>

### Prerequisites

Install these tools on either Windows or Linux before building:

- .NET SDK 10 (see `global.json`)
- JDK 21 (or an Android Studio JBR 21)
- Android SDK Platform 37, NDK `30.0.14904198 rc1`, and CMake `3.28.3`, `3.31.6`, or `3.22.1` (Gradle automatically picks from those versions under `$ANDROID_HOME/cmake/`)
- Git and Python 3.10+ (`python` on Windows, `python3` on Linux)
- Node.js 22+ for compiling the built-in PC and Calamity touch artwork
- A precompiled Terraria `1.4.4.9` / tModLoader `2026.09.3.1` directory for compile-only references (copied to ignored `build/game-references/`, never packaged in the APK)

Set `JAVA_HOME` and `ANDROID_HOME` in your environment, or create an ignored `android/local.properties` containing `sdk.dir=<path-to-android-sdk>`.

### Windows (PowerShell)

```powershell
git clone --recurse-submodules https://github.com/FireworkSky/tML-Pocket-Launcher.git tML-Pocket-Launcher
Set-Location tML-Pocket-Launcher

# Stage compile-only tModLoader references once (saved in build/game-references/source.txt)
.\scripts\build\prepare-game-references.ps1 -TmlRoot '<path-to-precompiled-tModLoader>'

# Run layout, managed, formatting, runtime, Gradle, and APK checks
.\scripts\checks\verify.ps1 -Android -Assemble
```

To build directly with Gradle without the full check suite:

```powershell
.\android\gradlew.bat -p android :app:assembleDebug --console=plain
```

### Linux

Gradle detects non-Windows hosts and runs `scripts/build/prepare-launcher-linux.py` automatically during `preBuild`, so no PowerShell is required on Linux.

```bash
git clone --recurse-submodules https://github.com/FireworkSky/tML-Pocket-Launcher.git tML-Pocket-Launcher
cd tML-Pocket-Launcher

# Point Gradle and the Linux prep script to your local SDK, JDK, and tML references
export JAVA_HOME=/path/to/jdk-21
export ANDROID_HOME=/path/to/Android/Sdk
export TML_REFERENCE_ROOT=/path/to/precompiled-tModLoader

# Build managed hosts, bundled patches, native libraries, and the arm64 debug APK
./android/gradlew -p android :app:assembleDebug --console=plain
```

`TML_REFERENCE_ROOT` only needs to be exported on the first build; `prepare-launcher-linux.py` remembers the path in ignored `build/game-references/source.txt`. You can also verify packaged runtime and control assets inside the APK with:

```bash
python3 scripts/checks/check-runtime-assets.py android/app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```

### Build outputs and variants

- ARM64 debug APK: `android/app/build/outputs/apk/debug/app-arm64-v8a-debug.apk`
- ARM64 release APK: replace `:app:assembleDebug` with `:app:assembleRelease`
- Experimental ARMv7 test APK (`armeabi-v7a`, Android API 25, .NET 11): pass `-Parm32` (for example `./android/gradlew -p android -Parm32 :app:assembleDebug` or `.\android\gradlew.bat -p android -Parm32 :app:assembleDebug`); output is written to `android/app/build/outputs/apk/debug/app-armeabi-v7a-debug.apk` (see [development](docs/development.md#building-the-armv7-test-apk))

Both Debug and Release builds (from Android Studio or the command line) include the Terraria PE converter. See [development](docs/development.md), [renderer plugins](docs/renderer-plugin.md), and [Android behavior and limitations](docs/android-launcher.md) for more build options.

## Layout

| Directory          | Responsibility                                                             |
| ------------------ | -------------------------------------------------------------------------- |
| `android/`         | Compose and Rust UI, native CoreCLR/SDL3/FNA3D host, PE converter         |
| `managed/`         | C# host, compatibility, stores, and bundled MobileJoystick gameplay mod    |
| `plugins/`         | Opt-in boss optimization patches (Calamity, Fargo's Souls, Wrath)          |
| `website/`         | GitHub Pages site and bilingual announcements                              |
| `scripts/build/`   | Windows and Linux launcher asset preparation and renderer manifest scripts |
| `scripts/checks/`  | Layout, runtime, SDL JNI, and APK verification scripts                     |
| `scripts/website/` | Static site builder used by `.github/workflows/pages.yml`                  |
| `external/`        | Native submodules (`SDL`, `FNA3D`, `FAudio`, `tML-Pocket-Patches`)         |
| `docs/`            | User, architecture, renderer plugin, development, and branding docs        |

</details>

## License

The original launcher code is licensed under the GNU General Public License v3.0 (`GPL-3.0-only`). [Full license](LICENSE)

Terraria assets and third-party marks belong to their respective owners. [Third-party notices](THIRD_PARTY_NOTICES.md)

<details>
<summary>Third-party components and licenses</summary>

The tables list the main libraries and assets shipped in the Android launcher. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for Android forks and bundled license notices.

### Runtime, graphics, and resource loading

| Library or asset | Copyright / attribution | License | Official link |
| --- | --- | --- | --- |
| SDL 3.2.31 | Sam Lantinga | Zlib | [RotatingArtDev/SDL](https://github.com/RotatingArtDev/SDL/tree/8cddfc209463f76072304c0425024fed47c69361) |
| FNA3D | Ethan Lee | Zlib | [FNA-XNA/FNA3D](https://github.com/FNA-XNA/FNA3D) |
| FAudio | Ethan Lee, Luigi Auriemma, MonoGame Team | Zlib | [FNA-XNA/FAudio](https://github.com/FNA-XNA/FAudio) |
| Theorafile | Ethan Lee (Theorafile), Ryan C. Gordon (TheoraPlay) | Zlib | [FNA-XNA/Theorafile](https://github.com/FNA-XNA/Theorafile) |
| libogg / libtheora / libvorbis | Xiph.Org Foundation | BSD-3-Clause | [Xiph.Org](https://xiph.org/) |
| Arm ASTC Encoder 5.7.1 | Arm | Apache-2.0 | [ARM-software/astc-encoder](https://github.com/ARM-software/astc-encoder) |
| Mesa Turnip 26.3.1 | Mesa contributors (ARM64 KGSL build) | MIT | [nihui/mesa-turnip-android-driver](https://github.com/nihui/mesa-turnip-android-driver/releases/tag/26.3.1) |
| AdrenoTools | bylaws | BSD-2-Clause | [bylaws/libadrenotools](https://github.com/bylaws/libadrenotools) |
| LZ4 1.10.0 | Yann Collet | BSD-2-Clause | [lz4/lz4](https://github.com/lz4/lz4) |
| vgmstream | vgmstream contributors | ISC | [vgmstream/vgmstream](https://github.com/vgmstream/vgmstream) |
| SteamKit2 3.5.0 | Ryan Stecker & SteamRE Team | LGPL-2.1¹ | [SteamRE/SteamKit](https://github.com/SteamRE/SteamKit/tree/3.5.0) |
| Apache Commons Compress 1.28.0 | The Apache Software Foundation | Apache-2.0 | [Apache Commons](https://commons.apache.org/proper/commons-compress/) |
| XZ for Java 1.10 | Lasse Collin | Public Domain / 0BSD | [Tukaani XZ for Java](https://tukaani.org/xz/java.html) |

¹ SteamKit2's [NuGet metadata](https://www.nuget.org/packages/SteamKit2/3.5.0) declares `LGPL-2.1-only`. Its [bundled license text](android/app/src/main/assets/licenses/steamkit-license.txt) permits version 2.1 or later.

### Android app

| Library or asset | Copyright / attribution | License | Official link |
| --- | --- | --- | --- |
| Jetpack Compose & AndroidX | Google / Android Open Source Project | Apache-2.0 | [AndroidX](https://developer.android.com/jetpack/androidx) |

</details>
