---
name: preview-feature-development
description: >-
  Use when adding new launcher features, Rust UI screens or widgets, Compose
  overlays/dialogs, settings, touch/HUD controls, Mod Studio features, release/channel
  workflows, mod/Workshop/store integrations, or managed gameplay features in
  C:\MTPort-preview.
---

# Preview Feature Development

Guide for building clean, maintainable features in `C:\MTPort-preview` that can later be promoted smoothly into `tmlp-beta` and `upstream/main`.

## 1. Choose the Owning Layer & Contracts

- **Core platform & runtime**: `android/app/src/main/java/app/com/tmlpocket/core/` (`GameRuntime`, `AssetBootstrap`, `DotnetRuntime`, `AndroidBridge`, `NativeCoreClr`).
  - `AssetBootstrap` uses pinned `.NET 10.0.16` NuGet byte ranges + SHA-256 and `.NET 11.0.0` SHA-256, guarded by cross-process OS `FileLock` (`launcher-assets.lock`) + atomic `AssetDirectory` staging.
- **Feature modules**: `android/app/src/main/java/app/com/tmlpocket/feature/{files,game,installation,launcher,mods,patches,releases,renderers,stores}/`.
  - **Promotion boundary**: Keep **new** code under `feature/installation` and `feature/releases` free of `android.*` and `app.com.tmlpocket.{core,feature.launcher,feature.game}.*` (pass ABIs/package metadata in as arguments; place Android-dependent preview code under `feature/launcher/` when promoting to `tmlp-beta`, where `check-layout.ps1` enforces this strictly). On `preview`, 17 pre-existing files currently import `android.*` (`PreviewKeyManager`/`PreviewCrashUploader` live in `feature/releases/` here).
- **Native Rust Launcher UI (primary screens — protocol v8)**:
  - Rust renderer & pages: `android/native/perf-rs/crates/launcher-ui/src/` (`state.rs`, `ui_home.rs`, `ui_library.rs`, `ui_saves.rs`, `ui_settings.rs`, `ui_steam.rs`, `ui_store.rs`, `ui_widgets.rs`).
  - Kotlin bridge & packers: `feature/launcher/ui/RustUiBridge.kt`, `RustLauncherView.kt`, `RustLibraryState.kt`, `RustSaveState.kt`, `RustSettingsState.kt`, `RustSettingsPacker.kt`, `RustStoreState.kt`, `RustStorePacker.kt`, plus action dispatch in `MainActivity.kt` (note: `preview` does **not** have a `feature/launcher/actions/` directory).
  - **Wire & text-atlas contract**: Keep Rust `state.rs` binary protocol v8 and Kotlin packers in strict lockstep. Rust does not shape text — `RustLauncherView` (`tml-rust-ui` `HandlerThread`) calls `nativePrepareFrame()` and, when true, `RustUiBridge.servicePendingTextRequests()` rasterizes text via Android `TextPaint`/`StaticLayout` into `nativeUploadTextGlyph()` (note fixed JNI buffers: `16384` B text request, `4096` B action).
- **Compose Transient Overlays & Preview Gate**:
  - Hosted inside `LauncherApp.kt` (`RustTransientOverlays`) and controlled by `MainActivity.startRustUiSync()`.
  - Every new Compose overlay flag **must** be wired into `hasComposeOverlay` (or `ui.rustOverlayCustomize`) so `MainActivity` yields screen ownership (`owns = false`, `composeView.visibility = View.VISIBLE`).
  - Never break the Preview Key Gate: `MainActivity.startRustUiSync()` must observe `PreviewGateState.gateVersion` and require `previewUnlocked` alongside `!(ui.launching && ui.launchError.isEmpty())` before `owns` becomes `true`. `PreviewKeyManager` has no offline bypass (`TMLP-PV-*` + hashed `dv1-` device ID, re-checked every 5 min).
- **Background & IO dispatch (`LauncherController.kt`)**:
  - `LauncherController.request(name, params, reply)` dispatches string action names across private executors (`workshopReadWorker` pool=2, `filesWorker`, `modUpdateWorker`, `detailsWorker`, `rendererDownloadWorker`, `downloadWorker` pool=5, `worker` serialized mutations, `launchWorker`). Never run disk/network I/O on UI or EGL threads.
- **5-process & lifecycle constraints**:
  - Default launcher, `:game` (`GameActivity` subclassing abstract `GameHostActivity`), `:server` (`DedicatedServerService`), `:studioanalysis` (`StudioAnalysisService`), and `:modbuild` (`ModBuildService`).
  - `ModBuildService` and `StudioAnalysisService` use single-shot `Messenger` IPC and call `Process.killProcess()` in `onDestroy()` because CoreCLR cannot re-init in-process.
  - `ModLoadingService` is `@RequiresApi(29)` — guard with `Build.VERSION.SDK_INT >= 29` because ARM32 targets `minSdk = 25`.
- **Managed gameplay, saves, stores & Mod Studio**:
  - `managed/MobileLauncher.{Bootstrap,Host,Gameplay,SaveCore,Saves,Stores}/` (`MobileLauncher.Saves.csproj` is excluded from `MobileLauncher.slnx`; `MobileLauncher.Gameplay` uses `namespace MobileJoystick;` and auto-discovers `MobileSystem` subclasses ordered `MobileJoystickSystem (0) -> others (1) -> MobileMenuSystem (2)`).
  - Store/Workshop/Cloud/Config IPC lives in `MobileLauncher.Stores` (Unix socket + `FixedTimeEquals` secret, separate `saveGate` vs account `gate`, `TmodConfigInspector`).
  - In-app Mod Studio lives in `android/app/src/main/java/dev/tmod/studio/` + `managed/MobileLauncher.Bootstrap/Compatibility/{EditorModBuild,MobileModCompiler}.cs`.
- **R8 / ProGuard, Linker Exports & Manifest**:
  - Release builds enable `isMinifyEnabled = true`, `-allowaccessmodification`, and strip `Log.v`/`Log.d` (`android/app/proguard-rules.pro`). Add `-keep` rules for any new JNI class/callback or reflection target.
  - Linker exports: `libtml_ui.map` exports **only** `Java_app_com_tmlpocket_feature_launcher_ui_RustUiBridge_*;` (new `libtml_ui.so` JNI methods must live on `RustUiBridge`); `libmain.map` wildcards `Java_*;`/`tml_*;`/`gpu_clock_pin_*;`, while new Rust `perf-core` P/Invoke exports need `-Wl,-u,<sym>` in `TML_SWAPPY_EXPORTS` (`CMakeLists.txt`).
  - `FileProvider` authority `${applicationId}.controlpacks` is shared by control packs, crash archives, and APK update installs (`res/xml/control_pack_paths.xml`). `AndroidManifest.xml` uses `tools:node="remove"` to strip unwanted Discord SDK permissions.

## 2. Settings, Localization, Flavors & Packaging

- **Settings**: Wire defaults, clamping/normalization, persistence, `SettingsTransfer` export/import, and UI together.
- **Localization on `preview` (`launcher-strings.xz` + `LauncherStrings.kt`)**:
  - `android/app/src/main/assets/launcher-strings.xz` uses JSON keys **`['k', 'en', 'ru', 'es', 'pt']`** (equal-length arrays; **no `"zh"` array** — `"k"` holds Chinese source keys; `translate("zh", s)` returns `s` unchanged).
  - Preview also has `extraEnglish` / `extraRussian` fallback maps in `LauncherStrings.kt` (missing `es`/`pt` fall back to `extraEnglish`). There is no build script generating `launcher-strings.xz`; validate it with `AssetArchiveTest`. *(Note: upstream `main` / `tmlp-beta` migrated to English source keys with a `"zh"` array — adapt keys when promoting to `tmlp-beta`.)*
- **Gradle flavors & defaults (`android/app/build.gradle.kts`)**:
  - `previewBuild` defaults to **`true`** (`app.com.tmlpocket.preview`, `0.2.1.55`); other flags: `-PpreviewBuild=false`, `-Parm32` (`minSdk=25`, `desugar_jdk_libs_nio`), `-PantutuCompat` (`com.antutu.ABenchMark`, `IS_PREVIEW=false`), `-PinferTester` (`app.com.tmlpocket.infer`), `-PfirstFrameTest`, `-PbuildArm32Native`, `-PFETCHCONTENT_SOURCE_DIR_<DEP>`.
  - Never hardcode double version suffixes (e.g. `0.2.2-beta.1-preview`); guard hyphenated `versionName` values.
- **Packaging**: `scripts/build/prepare-launcher.ps1` packs managed DLLs, touch drawings, and patches into `assets/launcher/payload.tar.xz` (`-x prepareLauncherAssets` skips this!). Never run retired `scripts/build/prepare-launcher-ui.ps1` (`assets/ui/*` fails `check-apk.ps1`).

## 3. Verification Before Finishing

1. Build managed code & run applicable C# checks under `scripts/checks/` (`GameplayInput`, `LauncherSaves`, `ModCompatibility`, `ModConfigRegression`, `PeTextures`, `SaveCore`, `SteamCloudRoutes`):
   ```powershell
   dotnet build MobileLauncher.slnx -c Release
   dotnet build managed/MobileLauncher.Saves/MobileLauncher.Saves.csproj -c Release
   dotnet format whitespace MobileLauncher.slnx --no-restore --verify-no-changes --verbosity quiet
   ```
2. Compile Kotlin & run unit tests (JDK 21; add a JVM test for new pure logic; include `AssetArchiveTest` when touching `launcher-strings.xz` or `tml-api.json.xz`):
   ```powershell
   $env:JAVA_HOME = 'C:\Tools\jdk-21'; $env:PATH = "C:\Tools\jdk-21\bin;$env:PATH"
   Push-Location android
   .\gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest -x prepareLauncherAssets -x verifyExternalSources --no-daemon
   Pop-Location
   ```
3. If `android/native/perf-rs/` was touched, run `cargo fmt --all -- --check` and `cargo test --workspace` inside `android/native/perf-rs`. If `org/libsdl/app/` or SDL changed, run `scripts/checks/check-sdl-jni.ps1 -SdlSourcePath external/SDL`. For ARM64 APK packaging changes, run `scripts/checks/check-apk.ps1 -ApkPath <apk>`.
4. Check `git status -sb` in both `C:\MTPort-preview` and `external/tML-Pocket-Patches` to confirm no stray artifacts.
