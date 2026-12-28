# Architecture

tML Pocket Launcher installs precompiled game packages and hosts them on Android. Building this repository does not compile tModLoader or managed FNA.

## Repository map

```text
android/                         Android Gradle project
  app/src/main/java/
    app/com/tmlpocket/
      feature/launcher/          Launcher lifecycle, workers and operation state
        actions/                 Navigation and page action handlers
        requests/                Worker routing, access policy and background operations
        protocol/                Binary snapshot writer shared with Rust
        ui/                      Android host, Compose screens, UI state and page packers
      feature/settings/          Preference persistence and launcher icon selection
      feature/renderers/         Renderer discovery, drivers and downloads
      feature/installation/
        domain/                  Package validation, ZIP extraction, transactions and save recovery
        platform/                Installed apps, Android storage, permissions and directory sync
        conversion/              PE conversion, texture preparation and previews
        MobileTerrariaConverter.kt  Stable JNI entry point
      feature/files/             Restricted external file browser, export and image decoding
      feature/releases/          Official release metadata and downloads
      feature/mods/              TMOD metadata, enabled.json, packs and public Workshop
      feature/patches/           Built-in adapter catalog and declarative launch patches
      feature/stores/            Store runtime, Keystore tokens and official GOG login
      feature/game/              SDL activity and startup presentation
      core/config/               Runtime choices and performance policy
      core/localization/         Translation resolution
      core/ui/                   Color palette shared across Android screens
      core/platform/             Android services exposed through JNI
      core/runtime/              CoreCLR preparation and launch
    org/libsdl/app/               SDL Java bindings
    net/dot/android/crypto/       CoreCLR Android crypto bindings
  native/                        JNI bridge and hostfxr integration
    launcher-ui/                 JNI entry points for the Rust UI
    perf-rs/crates/launcher-ui/   Rust launcher rendering and input
managed/
  Directory.Build.props         Shared C# build settings
  MobileLauncher.Host/           Managed process entry point
  MobileLauncher.Bootstrap/      Assembly loading and Android compatibility
  MobileLauncher.Stores/         Store process dispatch
    Steam/ and Gog/              Provider sessions and connections
    CloudSaves/ and Workshop/    Steam cloud transport and Workshop operations
    ModConfigs/                  Read-only TMOD metadata and localization
    Storage/ and Resources/      Staged transfers and tML resource lookup
    Saves/                       Isolated loader for the save worker
  MobileLauncher.SaveCore/       Save format readers and preview logic
  MobileLauncher.Saves/          Game-dependent save worker loaded by Stores
  MobileLauncher.Gameplay/       In-game input, vanilla UI and mod compatibility patches
scripts/
  build/                         Launcher publish and APK preparation
  checks/                        Repository and package verification
external/
  tML-Pocket-Patches/           Separate Git repository for bundled patches
    Game/                       Shared touch, rendering, performance and hosting
    Runtime/ModTargets/         Target selection and optional patch loading
    Mods/<name>/Runtime/        Single-mod hooks in the patch assembly
    Mods/<name>/Gameplay/       Adapters linked into MobileLauncher.Gameplay
  SDL/                           Pinned SDL dependency, distinct from fetched SDL3
  FNA3D/                         Native graphics backend source
  FAudio/                        Native audio backend source
  monomod/                       Prebuilt Android MonoMod dependencies
docs/                            Current architecture and contributor reference
website/                         Bilingual project site and announcements
build/                           Ignored generated artifacts and diagnostics
```

## Dependency direction

Android source sets stay under `android/app/src/`. The root solution registers the launcher projects under `managed/` and the external patches project. Source placement and test locations follow [the ownership guide](../skills/project-source-placement/SKILL.md).

`MainActivity` owns Android lifecycle events, system pickers, permissions and input. It routes page actions to `feature/launcher/actions/`. The controller schedules requests according to `RequestRoute`, checks operation state and retains cancellation and install locks. Handlers in `feature/launcher/requests/` call repositories on the selected worker. They must not depend on screens.

Settings persistence belongs to `feature/settings`. Runtime, renderer and store code can consume shared configuration without importing launcher screens. The existing Android JNI host and game overlays still call launcher UI for activity handoff and shared presentation. The placement checker limits those callbacks to the current host files.

`MainActivity` hosts the [native launcher UI](ui-framework.md). When `libtml_ui.so`
is available, `RustLauncherView` renders supported pages. Compose handles other
screens and provides a fallback. `RustUiBridge` packs Kotlin state for Rust over JNI.
The GOG authorization WebView is separate from the launcher renderer.

`feature/launcher` coordinates `feature/installation` and `feature/releases`. Android supplies the supported ABIs to the release client. The release client and installation domain use JVM APIs and remain independent of each other. `feature/game` invokes `core/runtime`, which reads verified installation state, prepares launcher/runtime files, and enters the native host. The native host starts `MobileLauncher.Host`; `MobileLauncher.Bootstrap` loads the imported game and applies Android adapters.

UI classes render state and forward actions. Controllers own background operation lifetime. Archive parsing, HTTP, manifest validation, and filesystem transactions belong outside UI classes. Introduce an interface only when there are multiple implementations or a useful testing boundary.

## Managed build boundaries

The launcher compiles `Mods/*/Gameplay/**/*.cs` and the shared `Runtime/BuiltinPatchSettings.cs` reader from the patch checkout. The patch project explicitly compiles `Game/`, `Runtime/` and `Mods/*/Runtime/` only. The SDK and tests have their own projects. Keep single-mod performance work under `Mods/<name>/Runtime/Performance/`, preserving the manager's registration and unload order. Read the patch checkout's `AGENTS.md` before editing it.

`MobileLauncher.Stores` loads the game-dependent save worker through an isolated assembly context. `MobileLauncher.SaveCore` contains standalone format readers. `scripts/checks/StoreCatalog` covers offline Workshop and mod configuration examples. `scripts/checks/LauncherSaves` exercises import and recovery on disposable copies of supplied player and world fixtures.

## Installation boundaries

- `GameStorage` selects the ZIP reader for the device. Both readers enforce the same entry, path, size and checksum checks. API 25 also inspects the central directory before opening the archive.
- `GamePackageInstaller` serializes changes with a shared lock. `PackageInventory` reads installed layouts and builds launcher status from plain `MobilePackage` values. `PackageTransactions` journals changes before the first rename and treats the atomic manifest update as the commit point.
- Android supplies the PE profile check and the directory sync operation. The save repository checks the directory first. The Android adapter opens it with `O_NOFOLLOW` and preserves the existing filesystem-specific error handling.
- Conversion uses the platform and domain packages. Keep `MobileTerrariaConverter.convertNative` in its original package. The callback is `platform.MobileTerrariaPackage.Progress`. Update JNI, R8 and bridge tests together when changing either signature.
- `scripts/checks/check-layout.ps1` checks Kotlin source locations, direct layer dependencies and the converter keep rules. Run `python scripts/checks/test_feature_boundaries.py` to test the dependency checker itself.

## On-device data

| Location under app files | Owner | Updated by |
| --- | --- | --- |
| `launcher/` | Managed host and compatibility libraries | APK asset preparation |
| `runtime/` | Android CoreCLR | APK runtime extraction |
| `games/tmodloader/` | Legacy/first imported tML release and its Content | Version-aware import/download installer |
| `games/tmodloader-<UUID>/` | Additional independent tML releases and their Content | Version-aware import/download installer |
| `games/terraria/` | Imported Terraria resources | Import installer |
| `userdata/` | Saves, mods, game configuration | Game process |
| `installed-packages.json` | Validated version catalog, selected tML and shared Terraria layout | Package installer |

Launcher updates must never merge packaged game binaries over imported packages. Installation uses staging, a durable transaction journal and recovery so cancellation or process interruption cannot silently replace the last valid installation. User data stays outside replaceable package directories.

The tML catalog is keyed by `legacy` or canonical UUIDs; filesystem destinations are derived from these keys, never from version labels or bridge paths. Older single-install manifests remain readable without moving files. A successful install selects its release; the same normalized label replaces only that release. Selection atomically updates metadata, and `installation()` supplies the selected root to runtime preparation. Uninstall renames only the specified release into a transaction backup, commits catalog/selection, then removes the backup. Interrupted uninstalls roll back before the metadata commit or finish cleanup afterward. Format-1 journals from older launcher builds remain recoverable. Version selection and uninstall are blocked while the game process runs. All versions share Terraria resources and `userdata/`; uninstall never removes either.

## Native and managed boundaries

SDL3 owns rendering and native input. The JNI bridge provides Android clipboard, IME, display, lifecycle and input events. `NativeCoreClr` package names, JNI entry symbols and native class lookups must change together. Numeric input event IDs and C ABI struct layout are versioned contracts; do not reorder enum members.

The Android application ID and source namespace are `app.com.tmlpocket`. Manifest activity names use complete source class names. Android creates the external application directory under `Android/data/app.com.tmlpocket/`; private runtime and game data remain under the application's internal files directory. The former template application ID is a separate installation and its data is not automatically migrated. The published renderer-discovery action stays `dev.tml.mobilelauncher.action.RENDERER_PLUGIN` so existing renderer APKs remain discoverable.

FNA.dll comes from the selected tML release. The launcher builds FNA3D and FAudio against SDL3. It loads sdl2-compat to translate the game's SDL2 API calls to SDL3. Windows/Linux native libraries included in release ZIPs cannot replace the APK's Android libraries.

### GPU profiles

The bundled SDL3 engine (`libFNA3D_sdl3.so`) owns its [device profiles](../external/FNA3D/src/GPUProfiles). The [FNA3D build](../external/FNA3D/CMakeLists.txt) compiles them for Android with SDL3 using the same [sources](../external/FNA3D/src/GPUProfiles/FNA3D_GPUProfiles.cmake) as its tests. The launcher supplies `TML_GPU_SOC` for diagnostics. The actual GPU and driver determine the profile.

| Module | Responsibility |
| --- | --- |
| [FNA3D_GPUIdentification.c](../external/FNA3D/src/GPUProfiles/FNA3D_GPUIdentification.c) | Identify the active GL context and GPU model. |
| [FNA3D_OpenGL_Translation.c](../external/FNA3D/src/GPUProfiles/FNA3D_OpenGL_Translation.c) | Detect wrappers before native GPU names and enforce ANGLE and Zink upload restrictions. |
| [FNA3D_OpenGL_Profile.c](../external/FNA3D/src/GPUProfiles/FNA3D_OpenGL_Profile.c) | Resolve per-field overrides against hardware and safety limits once per renderer. |
| [FNA3D_OpenGL_Adreno.c](../external/FNA3D/src/GPUProfiles/FNA3D_OpenGL_Adreno.c) | Select Adreno family, series, model and exact driver settings. |
| [FNA3D_OpenGL_ARM.c](../external/FNA3D/src/GPUProfiles/FNA3D_OpenGL_ARM.c) | Configure Mali and Immortalis uploads independently of Adreno stream packing. |
| [FNA3D_OpenGL_Xclipse.c](../external/FNA3D/src/GPUProfiles/FNA3D_OpenGL_Xclipse.c) and [FNA3D_OpenGL_PowerVR.c](../external/FNA3D/src/GPUProfiles/FNA3D_OpenGL_PowerVR.c) | Keep separate profiles for Xclipse and PowerVR. Unknown GPUs keep generic settings. |
| [FNA3D_Vulkan_Drivers.c](../external/FNA3D/src/GPUProfiles/FNA3D_Vulkan_Drivers.c) | Distinguish Qualcomm, ARM, Turnip and PanVK using the selected Vulkan driver. |
| [FNA3D_Vulkan_Profile.c](../external/FNA3D/src/GPUProfiles/FNA3D_Vulkan_Profile.c) | Resolve transfer sizes, mailbox eligibility, direct uploads and pipeline caching. |

Each rule specifies only the fields it owns. A driver-specific vertex change inherits the model's index mode, the series settings and the family ring limit. Hardware limits and translation safety checks always win. For experiments set `TML_GLES_VERTEX_UPLOAD` or `TML_GLES_INDEX_UPLOAD` to `map` or `subdata` before creation. Partial updates without overwrite information and failed maps use the driver upload path.

The [OpenGL driver](../external/FNA3D/src/FNA3D_Driver_OpenGL.c) selects the upload paths and stream offsets. The launcher build enables its additional texture storage, sampler, discard and MojoShader cache capabilities. The [SDL GPU driver](../external/FNA3D/src/FNA3D_Driver_SDL.c) uses the same per-renderer limits for transfer allocation and rollover and checks presentation mode support on swapchain recreation. The [SDL bridge](../android/native/cmake/sdl-vulkan-gpu-profile.patch) supplies the selected Vulkan device to FNA3D through a synchronous [callback](../external/FNA3D/src/GPUProfiles/FNA3D_Vulkan_ProfileBridge.h). SDL retains no profile pointer. Unmodified SDL uses the generic Vulkan defaults.

Run the standalone resolver tests from a shell with a C11 compiler.

```sh
cmake -S external/FNA3D/tests/GPUProfiles -B build/fna3d-profile-tests
cmake --build build/fna3d-profile-tests --config Release
ctest --test-dir build/fna3d-profile-tests -C Release --output-on-failure
```

## Repository scope

Keep only the current launcher implementation and its dependencies in the working tree. Retired source-port code, design drafts, screenshots and investigation files belong in an external backup. Generated launcher output goes under the ignored `build/` directory; Gradle and .NET keep their conventional local output directories. External source trees retain their upstream layout and licenses.

## Touch system and bundled patches

See [touch and mouse ownership](touch-mouse-ownership.md) for pointer selection, gameplay isolation and regression checks.

SDL forwards raw contacts directly to FNA. `MobileLauncher.Patches` adapts FNA polling and the Terraria menu pointer. `MobileLauncher.Gameplay` provides touch input, vanilla UI adaptations and mod-specific patches. Bootstrap loads both APK assemblies before the game entry point. The touch patch attaches and releases its systems on tML content load and unload.

The game and Android preview load `shared/controls/control-layout.json` as an embedded resource. The simple and advanced templates describe stick anchors and ordered button offsets. Automatic presets supply skins by role or action. Free presets supply their own positions, bindings and sizes. The game resolves a single `MobileControlLayout` for drawing and input. The HUD and touch editor share `MobileControlRenderer` and `RadialLayout`. Kotlin projects these rules on a 1080-high preview, with a two-row life meter when player state is unavailable. Compose and the Rust settings screen consume this projection without resizing individual controls. Both test suites read the same pixel bounds in `scripts/checks/ControlLayers/Fixtures/control-bounds.json`.

`LegacyTouchMod` moves previous MobileJoystick files to `userdata/Mods/.launcher-backup` and removes the old entry from the enabled list. The launcher preview and in-game control editors share `userdata/MobileControls.json`. On first use they can read the previous MobileJoystick settings from `userdata/ModConfigs`.

Only the fixed APK-owned `MobileLauncher.Patches.dll` can execute patches. Required adapters, including the hosting patch, are initialized once per game process. The optional 120 FPS patch defaults off. The touch HUD reads frame statistics from successful presents. Hosting checks the exact assembly MVID for tML 2026.09.3.1 and 2026.10.3.1. On other versions, the game falls back to client mode. Players create rooms from inside the game. The existing resource/social/logging/URL adapters cover the upstream base patch without installing a competing base DLL. The successful final buffer swap owns the startup overlay's first-frame signal.

Compile-only references are staged under ignored `build/game-references` from a precompiled release. No tML, FNA or Terraria resource files are included in the APK or rebuilt. The build invokes tML's packager with a separate `build/mod-packaging-userdata` directory; it never uses the developer's normal mod/save directory.
