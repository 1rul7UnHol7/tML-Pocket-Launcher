---
name: preview-bugfix-debugging
description: >-
  Use when investigating or fixing crashes, freezes, ANRs, rendering/GPU glitches,
  touch/input/controller issues, .NET 10/11 or MonoMod failures, mod incompatibilities,
  save/download failures, or regressions in C:\MTPort-preview and
  external/tML-Pocket-Patches.
---

# Preview Bugfix & Debugging

Root-cause workflow for diagnosing and fixing bugs cleanly in `C:\MTPort-preview`.

## 1. Triage From Evidence First

1. **Locate the failing layer** using the crash ZIP (`report.log`), `StartupStageJournal` (exact boot phase before hang/crash), `NativeTombstone` (native signal trace), `RenderDiagnosticReport` / `renderDiagnostics.arm`, `TML_VULKAN_DIAGNOSTICS=1` (`vulkanDiagnostics`), `logcat`, or `FrameStatistics`:
   - **Note on GPU profile logs**: `android/native/src/logger.cpp` does **not** copy `"FNA3D GLProfile:"` / `"FNA3D VulkanProfile:"` into persistent `render-device.log` — check rotated game logs or `logcat` for them.
   - Kotlin/Java exception or ANR → `android/app/src/main/java/{app/com/tmlpocket,dev/tmod/studio,org/libsdl/app,net/dot/android}/`
   - Native `SIGSEGV` / `SIGABRT` / EGL / Vulkan / SDL3 / FNA3D / FAudio crash or GPU artifacts → `android/native/{src,dotnethost,turnip,mobile-terraria,launcher-ui,gpu-profiles,shaders,cmake,perf-rs}/`
   - Managed `.NET` / MonoMod (`InvalidProgramException`, `MissingMethodException`, `TypeLoadException`, mod hook crash) → `managed/` or `external/tML-Pocket-Patches/` (plus `plugins/BossEffects/`)
2. **Isolate WIP first**: Run `git status -sb` in both `C:\MTPort-preview` and `external/tML-Pocket-Patches` so you know what is already modified locally.
3. **Check every caller & sibling variant before editing**:
   - Grep all callers of the buggy function and fix the root cause once in the shared path.
   - Check symmetry across: **ARM64 (`minSdk=28`) vs ARM32 (`minSdk=25`)**, **`.NET 10` vs `.NET 11`**, **Adreno vs Mali/PowerVR/Xclipse/Maleoon**, **GLES vs Vulkan vs legacy `FNA3D_017`/`016`**, **Mobile vs PC/RAL controls**, **Rust UI vs Compose overlays**, and **Preview vs Stable/AnTuTu/Infer (`IS_PREVIEW`, `ANTUTU_COMPAT`)**.
4. **Never paper over bugs**: Do not silence exceptions that guard save writes, APK integrity, or preview key-gate enforcement.

## 2. High-Frequency Preview Bug Checklist

- **Rust UI ↔ Compose handoff**:
  - `MainActivity.startRustUiSync()`: verify `owns` checks `previewUnlocked` (`PreviewGateState.gateVersion`), `!(ui.launching && ui.launchError.isEmpty())`, `!ui.rustOverlayCustomize`, and every `hasComposeOverlay` flag. Missing one hides Compose behind the GL view or breaks input.
  - Text-glyph & EGL lifecycle: `RustLauncherView` renders on `tml-rust-ui` `HandlerThread` (`LauncherRenderState.paused = !resumed || !ownsScreen`) and fulfills `nativePrepareFrame()` → `servicePendingTextRequests()` → `nativeUploadTextGlyph()`. Ensure `resetThumbCache()` and `WallpaperVideo.kt` rebind cleanly on EGL recreation.
- **5-process, threading & native contracts**:
  - Only the default launcher process installs `LauncherDiagnostics`. `:game` hosts `GameActivity` (abstract `GameHostActivity`, which shims `viewOwners` for Compose error UI during `super.onCreate`). `ModBuildService` (`:modbuild`) and `StudioAnalysisService` (`:studioanalysis`) call `Process.killProcess()` in `onDestroy()`. `ModLoadingService` is `@RequiresApi(29)` (guard on ARM32 `minSdk=25`).
  - `AndroidBridge.readProcessRssKiB()` intentionally reads `/proc/self/status` (`VmRSS:`) — never replace with `/proc/self/smaps` (`Debug.getMemoryInfo` stalls kernel `mmap_lock` on modded tML).
  - `JniAndroidBridge.RunOnUiThread(Action)` runs **inline** (does not marshal arbitrary C# delegates to Android's UI thread).
  - Input hot paths (`android/native/src/jni_entry.cpp`, `android/native/src/sdl/sdl_entry.cpp`): avoid per-frame allocations; keep atomic fast-path flags updated under the same mutex as every writer.
  - Native quirks: `nativeSetEnv` uses `SDL_setenv_unsafe` (SDL3 snapshots env early); `rs_turnip_clear_hint()` must use `SDL_ResetHint` (NULL), not `""`; `turnip` upgrades Vulkan `1.0 → 1.1` for Android 17 WSI; `mobile_launcher_detach_current_thread()` is intentionally a no-op (auto-detach via `pthread_key_t`); `DiscordPresence.nativeStop` intentionally skips `Discord_Client_Drop`.
  - `FileProvider`: verify authority `${applicationId}.controlpacks` and `res/xml/control_pack_paths.xml`.
- **Release-only crashes (Debug works, Release breaks)**:
  - Check `android/app/proguard-rules.pro` (`isMinifyEnabled = true`, `-allowaccessmodification`, `Log.v`/`Log.d` stripped — use `Log.i`/`w`/`e` for release breadcrumbs).
  - Check `TML_SWAPPY_EXPORTS` (`-Wl,-u,<sym>` in `CMakeLists.txt`) for stripped Rust `perf-core` P/Invoke exports, `libtml_ui.map` (only `RustUiBridge_*`), and `libmain.map` / `turnip/libtml_turnip.map`.
  - On ARM32 (`minSdk=25`), check core-library desugaring (`j$/util/*` in DEX), `libtml_arm_unwind.so`, and `FNA3D_016` `crc32_z` shim.
- **`.NET 10` / `.NET 11`, MonoMod & mod-reload regressions**:
  - `.NET 11` ARM64 loads `MonoMod.Android11` (different `PlatformTriple.TryDisableInlining` arity), requires `AndroidVirtualDelegates.Install()`, and uses `tml_monomod_jit_config11(110)` (vs `60` on `.NET 10`). CoreCLR exit `0x80008089` triggers `.NET 11` fallback (`DotnetRuntime.needsNet11`).
  - `RuntimeMethodHook` rejects open generics, byref returns, and `ref`/`in` parameters. `IlConflictGuard` requires `config: null` for perf `ILHook`s. Never touch `Terraria.Main` in `PatchSession.Initialize()`.
  - Mod reload / Save & Exit: check `HookMemory`/`ILHook` reload survival, `OnWorldUnload` worker-thread vs `Main.DoDraw` locking, `EnsureBackBufferBound` when `renderCount = -1`, and `DecoupledWorldScale`/`SilkyUIFramework` rounding (`MathF.Round`) + `GameSurfacePolicy.resolveAspectTarget()`.
  - Remember `Mods/*/Gameplay/**/*.cs` compile into `MobileLauncher.Gameplay.dll` (not `MobileLauncher.Patches.dll`), and `prepare-launcher.ps1` must run to refresh `assets/launcher/payload.tar.xz`.
- **GPU / driver / artifact bugs**:
  - Read `FNA3D GLProfile:` / `FNA3D VulkanProfile:` in rotated game logs or `logcat` to see detected vendor/arch/driver class, active upload mode, and which override or Compatible Mode kill switch won.
  - Isolate GLES/Vulkan regressions with `FNA3D_GPU_PROFILE=safe` (or `FNA3D_GL_BUFFER_UPLOAD=subdata`, `FNA3D_VK_UMA_BUFFERS=0`, `FNA3D_VK_SINGLE_SUBMIT=0`, `FNA3D_VK_PREROTATE=0`); check `fna3d-android-dxvk.patch` `VK_SUBOPTIMAL_KHR` handling if on DXVK.
- **Updater, APK, Stores & Submodule drift**:
  - Atomic downloads (`.part` → ZIP magic `PK\x03\x04` + size check → rename); protect active downloads/exports from cache cleanup; check `MobileLauncher.Stores` Unix-socket IPC (`saveGate` vs `gate`).
  - Run `scripts/checks/check-native-sources.ps1` (`SDL`/`FNA3D`/`FAudio`) AND `git submodule status` (covers `tML-Pocket-Patches` too; remember SDL3 itself comes from `FetchContent`, not `external/SDL`).

## 3. Regression Test & Verification

1. **Leave a regression check** whenever fixing non-trivial logic:
   - Kotlin tests (`android/app/src/test/java/app/com/tmlpocket/`): `AndroidBridge*`, `AssetArchiveTest` (`launcher-strings.xz` & `tml-api.json.xz`), `RuntimeCryptoTest`, `GameRuntimeHeapLimitTest`, `GameRuntimeRendererModeTest`, `CrashRecoveryTest`, `StartupStageJournalTest`, `GameSurfacePolicyTest`, `GameHostHardwareInputTest`, `LegacySaveRecoveryTest`, `SaveBackupMergeTest`, `SteamCloudImportTest`, `ControlModeAndRalPackTest`, `PerfCustomConfigTest`, `SettingsTransferTest`, `PreviewKeyManagerTest`, `PreviewCrashUploaderTest`, `TurnipDriverElfAlignmentTest`, `TurnipLaunchTest`, `CSharpColorTest`, `SDLWindowStyleTest`.
   - Native GPU profiles: `android/native/gpu-profiles/tests/FNA3D_GPUProfileTests.c` (`ctest`).
   - Rust kernels / UI state: `#[test]` under `android/native/perf-rs/crates/`.
   - Managed / save / mod-compat / PE texture / Steam Cloud: `scripts/checks/{GameplayInput,LauncherSaves,ModCompatibility,ModConfigRegression,PeTextures,SaveCore,SteamCloudRoutes}/` or `external/tML-Pocket-Patches/Tests/` (run via `dotnet run --project ...`).
2. **Run verification for all touched layers**:
   ```powershell
   # Managed (build MobileLauncher.Saves separately — not in .slnx)
   dotnet build MobileLauncher.slnx -c Release
   dotnet build managed/MobileLauncher.Saves/MobileLauncher.Saves.csproj -c Release
   # Kotlin (JDK 21)
   Push-Location android; .\gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest -x prepareLauncherAssets -x verifyExternalSources --no-daemon; Pop-Location
   # Rust
   Push-Location android/native/perf-rs; cargo test --workspace; Pop-Location
   # ARM64 APK packaging / DT_NEEDED closure
   powershell.exe -NoProfile -File scripts/checks/check-apk.ps1 -ApkPath <signed-arm64.apk>
   ```
3. **Report clearly**: root cause (`file:line`), exact fix, tests/checks run, and any remaining device-only risk (GPU driver, thermal, or live mod-pack behavior not reproducible on desktop).
