# Development

## Tools

- .NET SDK 10 (see `global.json`)
- JDK 21
- Android SDK Platform 37 and NDK 30.0.14904198 rc1
- CMake 3.22.1, Git and PowerShell
- Node.js 22+ for the built-in control artwork.

Configure `JAVA_HOME` and `ANDROID_HOME` locally, or use an ignored `android/local.properties` with `sdk.dir`. Do not embed developer machine paths in committed files. Native dependency sources live under `external/`; managed game sources are not build inputs.

SDL3 is fetched at the commit pinned in `android/native/CMakeLists.txt`. An explicit `TML_SDL3_SOURCE_DIR` overrides it. When CMake is configured without that variable, the previous override is cleared and the pinned source is restored. CMake checks the SDL version and every JNI registration against the launcher's Java declarations and stops before compiling incompatible bindings. For a standalone check, run `scripts/checks/check-sdl-jni.ps1 -SdlSourcePath <SDL3 source directory>`.

The default build patches SDL's Vulkan feature negotiation so FNA3D can run on Android GPUs that lack optional features. If you override SDL with a local checkout of the pinned revision, apply `android/native/cmake/sdl-vulkan-optional-features.patch` to that checkout to get the same behavior. [SDL upstream change](https://github.com/libsdl-org/SDL/pull/13016)

## Commands

```powershell
# Native dependencies
git submodule update --init --recursive external/SDL external/FNA3D external/FAudio external/tML-Pocket-Patches

# Managed projects
.\scripts\build\prepare-game-references.ps1 -TmlRoot '<installed precompiled tModLoader release>'
dotnet build MobileLauncher.slnx -c Release

# All repository checks
.\scripts\checks\verify.ps1

# Android application (publishes only launcher-managed code)
Push-Location android
.\gradlew.bat :app:assembleDebug --console=plain
Pop-Location

# Inspect the generated APK
.\scripts\checks\check-apk.ps1 -ApkPath android/app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```

The general patch assembly is checked out from `external/tML-Pocket-Patches`. The gameplay patch assembly is built from `managed/MobileLauncher.Gameplay`. Both use this checkout's game references and MonoMod dependencies.

### Building the ARM64 Steam client

Use the MaliBridge revision listed in [third-party notices](../THIRD_PARTY_NOTICES.md). The bridge build applies the Steam AHardwareBuffer readback probe to a temporary copy of the server source. Rebuild both components and stage the WebHelper wrapper together before assembling the signed APK.

```powershell
python scripts/build/build_deck_bridge.py '<MaliBridge>' '<NDK>' '<zig>'
python scripts/build/prepare_deck_pocket.py '<Deck Pocket>' --steam-api '<Android arm64 libsteam_api.so>'
.\android\gradlew.bat -p android :app:assembleRelease -PdeckPocket=true
```

Steam WebHelper uses ANGLE's Vulkan backend through the system driver bridge. Xwayland still needs its GLX entry for startup discovery. The existing runtime download includes Mesa libraries, but the launcher no longer selects Zink. Verify the login page, the Steam menu background and the on-screen keyboard after a driver or WebHelper update.

### Building the ARMv7 test APK

On ARM64, Settings → Game and runtime selects .NET 10.0.16 (default) or .NET 11.0.0 for the next game launch. Each instance saves its own selection. Both ARM64 runtimes download on demand from NuGet. Upgrading from 10.0.4 requires a new .NET 10 download. All instances on the device share the installation.

The ARM32 build targets Android API 25. Run the following command from the repository root.

```powershell
.\android\gradlew.bat -p android -Parm32 :app:assembleDebug
```

The output is `android/app/build/outputs/apk/debug/app-armeabi-v7a-debug.apk`. ARMv7 bundles .NET 11.0.0 as its only runtime. To build offline, pass `-Parm32RuntimePackage=<absolute-path-to-nupkg>`.

On Android 7.1.2 ARMv7, tModLoader 2026.09.3.1 with the GOG Terraria 1.4.6.1 resources reached the title screen, loaded an existing character and world, and received touch input in single player. The ARM32 game process disables CoreCLR tiered compilation because recompiling a hooked `SpriteBatch.Begin` caused an illegal instruction. It also resolves closed virtual delegates to the game's overrides so tModLoader can discover player hooks and initialize accessory slots when loading saves.

When preparing APK assets, the launcher script also passes `DirectoryBuildPropsPath` to the external patch build so it reads `managed/Directory.Build.props`. Android Studio does not need a shell environment variable for these shared settings.

The APK includes launcher/store hosts and Android native libraries. When the player chooses Set Up Game without a usable tML version selected, the launcher opens the release catalog. The player chooses which release to download and install. The catalog and default download use Gitee for mainland China (CN) and the official GitHub repository elsewhere. Android supplies the mobile network country when available, with the system region as fallback.

The app can download or import additional tML releases. For Steam, choose **Launch Steam client** and install Terraria in the embedded client. The launcher detects completed installations on return. For GOG, download the game or import a single-file Linux `.sh` installer. GOG resources require no login at launch.

Gradle compiles the Compose launcher and in-game Android overlays with the Android app. Run `:app:compileDebugKotlin` to check UI compilation or `:app:assembleDebug` to build an APK.
See [implemented Android paths and limits](android-launcher.md).

## Runtime validation

The Terraria PE resource converter uses C++ and JNI on Android arm64 and is included
in both Debug and Release builds, including Android Studio Run/Build.
For tML `2026.09.3.1`, the converter reads the image inventory and embedded UI
from the installed `tModLoader.dll`. tModLoader resolves its textures and shaders
from the installed release. The converter assembles UI locally from PE sprites
and programmatic drawings. The APK contains the mobile control recipes and
`lib/arm64-v8a/libterraria_converter.so`. Run `check-apk.ps1` to verify the package.

To use an installed Android edition, select tModLoader `2026.09.3.1` and
use **Home → Launch game** with the international or Japanese Android edition installed.
With no desktop source selected, the launcher detects the mobile package and
prepares its assets in `games/terraria-android` during the first launch. The Installed tab can select desktop
Terraria resources again.

Keep at least 2 GiB free on the device during conversion. The converter uses the installed Terraria PE APK as the
source of music, sound effects, fonts, and available textures.

Install the APK, add your Terraria edition, select or install tML, and launch. Confirm the game reaches its main menu, then check touch controls, text input and a second launch for the selected tML release.

For account transport validation, use an account that owns Terraria. Open the
Steam client or the GOG sign-in page from Games. Complete authentication on the
device and keep passwords and codes out of scripts and logs. Verify ownership, download,
cancellation, installation rollback on failure and token restore after reopening.
Store protocol code is in `managed/MobileLauncher.Stores`; Android token/runtime
glue is in `feature/stores`. Run managed compilation before the Gradle build,
since both restore and publish the same projects and share their obj directories.

```powershell
adb install -r android/app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
adb shell am start -n app.com.tmlpocket/app.com.tmlpocket.feature.launcher.ui.MainActivity
adb logcat -v time tMLPocketLauncher:I tMLPocketCoreClr:I tMLPocketNative:I tMLPocketStatus:I tMLPocketRenderers:I SDL:I tMLPocketIme:I libc:F DEBUG:F AndroidRuntime:E "*:S"
```

## Windows Java socket issue

If a Java stack trace shows `PipeImpl` → `UnixDomainSockets.connect` → `Invalid argument`, the host's Unix-domain socket support is failing before Gradle configuration. For that environment only, set `JAVA_TOOL_OPTIONS` to `-Djdk.net.unixdomain.tmpdir=<a nonexistent local directory>` so Java's selector falls back to TCP. Apply this locally and to child JVMs; it is not an application setting.

## Bundled touch mod and patch references

Use a precompiled Terraria 1.4.4.9 / tML 2026.09.3.1 release as `TML_REFERENCE_ROOT`, or stage it with the command above. The chosen source path is remembered only in ignored `build/game-references/source.txt`. Do not point it at the tML source checkout. The launcher's build compiles MobileJoystick and its own patch assembly, never the game or FNA.

Gradle bundles `MobileLauncher.Gameplay.dll` with its textures and localization, `MobileLauncher.Patches.dll` and upstream GPL text.
