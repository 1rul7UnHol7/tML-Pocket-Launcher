---
name: preview-optimization-patches
description: >-
  Use when designing, implementing, auditing, or benchmarking performance optimizations,
  GPU profiles, Vulkan/GLES/ASTC/Turnip changes, ADPF/Swappy frame pacing, GC/memory tuning,
  native CMake patches, Rust perf kernels, or managed game/mod patches in
  C:\MTPort-preview and external/tML-Pocket-Patches.
---

# Preview Optimization & Patches

Guide for safe, measurable performance and patch work in `C:\MTPort-preview`.

## 1. Pick the Right Layer

| Goal | Owning Location |
| --- | --- |
| Managed engine/frame-rate/render/GC/JIT/lighting patches | `external/tML-Pocket-Patches/Game/{Performance,Performance/PerfFixes,FrameRate,Rendering,Compatibility,Hosting,Touch,Ui}/` |
| Mod-specific compatibility, perf patches & BossEffects | `external/tML-Pocket-Patches/Mods/<ModName>/{Gameplay,Runtime}/` + `manifest.json`; `plugins/BossEffects/{Calamity,Fargo,Wrath}.cs` (+ shared `CombatLoad.cs`; run `python plugins/BossEffects/package.py` to rebuild `.tmlpatch`) |
| Native CPU scheduling, ADPF, Swappy, GPU clock pin, SIMD kernels | `android/native/perf-rs/crates/perf-core/src/` (`adpf.rs`, `cpu_scheduling.rs`, `gpu_clock_pin.rs`, `render_kernels.rs`, `swappy.rs`) |
| ASTC / texture / converter / Turnip / present shaders | `android/native/perf-rs/crates/{astc,converter,turnip}/`, `android/native/turnip/`, `android/native/mobile-terraria/`, `android/native/shaders/` (`present*.frag`/`vert`) |
| Per-GPU OpenGL/Vulkan profile classification & presets | `android/native/gpu-profiles/` (`FNA3D_GPUProfile.h`, `FNA3D_GPUIdentification.c`, `FNA3D_OpenGL_Profile.c`, `FNA3D_Vulkan_Profile.c`, `tests/FNA3D_GPUProfileTests.c`) |
| SDL3 / FNA3D (3 variants) / FAudio native patches | `android/native/cmake/*.patch` (`FNA3D_sdl3`, GLES-only legacy `FNA3D_017`/`FNA3D_016`, `fna3d-gpu-profiles.patch`, `sdl-vulkan-gpu-profile.patch`) |
| Runtime env vars, settings persistence, profile resolvers | `android/app/src/main/java/app/com/tmlpocket/{core/runtime,feature/launcher,feature/renderers}/` |

Trace every new knob end-to-end before coding: **UI / saved preference → Kotlin effective resolver → env var / JNI bridge → native or managed (`PerfConfig.cs`) consumer**.

## 2. Managed & Mod-Compatibility Invariants

- **Split compilation of `Mods/*/Gameplay/**/*.cs`**: `MobileLauncher.Patches.csproj` **excludes** `Mods/*/Gameplay/**/*.cs`; `managed/MobileLauncher.Gameplay/MobileLauncher.Gameplay.csproj` compiles them into `MobileLauncher.Gameplay.dll` (`namespace MobileJoystick`, `<Nullable>disable</Nullable>`). Rebuild `MobileLauncher.Gameplay` when editing them. `Runtime/BuiltinPatchSettings.cs` compiles into both assemblies.
- **MonoMod / `ILHook` rules**:
  - Always pass `config: null` to `IlConflictGuard.TryInstallILHook` — any non-null `DetourConfig` runs in `ilhookGraph` before Workshop mod `noConfigIlhooks` and breaks mod matchers (`IlConflictGuard` silently discards non-null configs).
  - Never pass open generic methods (`target.ContainsGenericParameters`) to `new ILHook(...)` (PF-23: throws and corrupts `SourceClone`).
  - Never destroy `HookMemory` rebuild hooks across mod reloads; preserve live `On_`-only detours; clear static caches on unload.
  - `PerfPatchManager.OnModContentLoad`/`OnModLoaderUnload` run on a worker thread and must marshal detour install/dispose via `OnGameThread`. When standalone `PerformanceFixes` mod is enabled (`HasStandalonePerformanceFixesMod()`), built-in `PerfFixes` skip installation.
- **Startup & `DecoupledWorldScalePatch` ordering**:
  - **Never touch `Terraria.Main` in `PatchSession.Initialize()`** (runs before `Program.SavePath` is set; triggers `Main..cctor()` `ArgumentNullException`).
  - Keep `DecoupledWorldScalePatch` priority `950` outer to `GpuBandwidthFastPathPatch.FilterBypass` (`902`) and mod hooks (`0`); resolution percent clamps to `30..100` and reports native viewport via `[UnsafeAccessor]` on `INTERNAL_viewport`.
- **Recurring mod-compat guards** (`docs/PatchFixes.md`, `docs/MOD-COMPATIBILITY-2026-12-21.md`):
  - **Save & Exit race (`PF-1`/`PF-6`)**: `SystemLoader.OnWorldUnload` runs on a TP worker while `Main.DoDraw` runs on the main thread — lock + snapshot collections before clearing.
  - **Dangling RTs (`PF-2`)**: when parking `Main.renderCount = -1`, run `EnsureBackBufferBound` before `GraphicsDevice.Clear`.
  - **Early JIT inlining**: `ParticleUpdateCompatibility.Prepare()` must run before client mods load so small methods aren't inlined before late hooks.
  - **External lighting/RT hooks (`PF-21`/`PF-21a`/`PF-22`)**: guard `BlurAhead` on `ProcessBlur`/`Blur`/`ProcessArea`/`Present` (not `UpdateLightDecay`); disable `RenderTargetCachePatch` parking on external `RenderTiles`/`RenderTiles2` hooks.
  - **`LazyTextures` + `ShaderWarmup` (`PF-7`/`PF-11`/`PF-24`)**: check `VertexTextures` & mark `modifiedSamplers[0]` dirty; register stand-ins before `SubmitLoadedContentFast`; `finally`-restore `Effect.CurrentTechnique` around `pass.Apply()`.
- **Deferred JIT & Rust NEON kernels**:
  - Run heavy pre-JIT / shader warmup in menus or startup, and **pause in-world** to avoid gameplay hitches.
  - `NativeRenderKernels.cs` Rust NEON path is **opt-in** (`TML_ENABLE_RUST_RENDER_KERNELS=1`); `.NET 10` TieredPGO `AdvSimd.Arm64` is faster by default across FFI.
- **Patch runtime localization**: add new strings to `external/tML-Pocket-Patches/Localization/messages.json` (`en`, `zh`, `ru`, `es`, `pt` with matching `{0}` placeholders) and route through `Runtime/PatchText.cs`.

## 3. GPU Profiles, Frame Pacing & Native Build Traps

- **GPU Profiles (`android/native/gpu-profiles/`, `tml_gpu_profiles`)**:
  - Put vendor/arch/driver tuning here (Adreno 6xx/7xx/8xx + Turnip, Mali Midgard/Bifrost/Valhall/5th-Gen + PanVK, PowerVR Rogue/B/D, Samsung Xclipse, Huawei Maleoon, software, and ANGLE/Zink/GL4ES/MobileGL/MobileGlues) instead of ad-hoc string checks in SDL/FNA3D.
  - **Strict precedence**: `AUTO` < `FNA3D_GPU_PROFILE` preset (`safe` = `GL_PRESET_TRANSLATION` on GL, `VK_PRESET_SOFTWARE` on Vulkan) < per-knob A/B overrides (`FNA3D_GL_BUFFER_UPLOAD`, `FNA3D_GL_STREAM_DISCARD`, `FNA3D_GL_RING_SLOTS` `2..4` [does not set `ENV_OVERRIDE`], `FNA3D_VK_UMA_BUFFERS`, `FNA3D_VK_COLOR_DONT_CARE`, `FNA3D_VK_SINGLE_SUBMIT`, `FNA3D_VK_BATCH_INIT_BARRIERS`, `FNA3D_VK_PREROTATE`) < Compatible Mode `=0` kill switches (`FNA3D_OPENGL_USE_MAP_BUFFER_RANGE=0`, `TML_GLES_TEXTURE_STORAGE=0`, `TML_GLES_SAMPLER_OBJECTS=0`, `TML_GLES_DISCARD_DEPTH=0`, `TML_VULKAN_*=0`), which **always** win.
  - **Defaults & hazards**: `TML_GLES_DISCARD_TARGETS` is **opt-in** (`=1`, gated on ASTC); `allowColorDontCareLoadOp` defaults to `0` across **all** Vulkan presets (and `FNA3D_VK_COLOR_DONT_CARE=1` is suppressed on Adreno 8xx proprietary unless `FNA3D_GPU_PROFILE` overrides the preset); `allowUmaDirectUpload` requires `hasUmaCoherentMemory` and stays `0` on PowerVR/software; PowerVR & GL translation layers avoid `glMapBufferRange` (`SubDataOrphan`). Bump `FNA3D_GPU_PROFILE_ABI_VERSION` if modifying `FNA3D_VulkanGPUInfo` (`tml.gpu.vulkan.identity`).
- **ADPF, Swappy, CPU & KGSL**:
  - Managed `AdpfPatch.cs` anchors uncapped `0` FPS to `120 Hz`; native `adpf.rs` clamps `MIN_TARGET_WORK_DURATION_NANOS` at `4_000_000` (250 Hz; API 33+ NDK, 31–32 Java fallback). Env: `TML_PERF_ADPF=0`, `TML_PERFORMANCE_PROFILE`, `TML_CPU_PROFILE`, `TML_CPU_SCHEDULING=performance`, `TML_GAME_CORES`, `TML_STEADY_CORES`, `TML_GAME_FRAME_RATE_CAP` (all-big SoCs skip pinning).
  - Preserve 60 FPS fixed-step catch-up cap (≤2 updates/draw). Swappy (`swappy.rs`: `TML_PERF_SWAPPY=0`, `TML_PERF_SWAPPY_VK=0`) disables auto-pipeline at `>=90 FPS`, nudges `swap_ns ^ 1` after `resetFramePacing()`, skips reset on `GAME_STATE_CONTENT` mode `3`, bypasses GL after 3 failures.
  - `TML_GPU_HIGH_CLOCK=1` (`gpu_clock_pin.rs`) is ARM64 Adreno `/dev/kgsl-3d0` only and pauses on background/thermal throttling. **Note**: `gpu_clock_pin.rs` carries a **GPL-3.0** provenance header — check licensing before any upstream PR!
- **CMake, SDL3 FetchContent, Rust Offline & Symbol Exports**:
  - **SDL3 comes from `FetchContent`** (`CMakeLists.txt`, override via `TML_SDL3_SOURCE_DIR`), **not** `external/SDL` (3 patches in `FetchContent PATCH_COMMAND` + 17 via `ApplyPatchIdempotent.cmake`; watch `CMakeLists.txt` including `external/SDL/include` for header drift). `FNA3D` & `FAudio` run raw `git apply --ignore-space-change` on build-tree copies. Keep all `.patch` files **LF**.
  - **Legacy FNA3D**: `FNA3D_017`/`FNA3D_016` are **GLES+SDL only** (no Vulkan, DXVK, or `tml_gpu_profiles`). `FNA3D_sdl3`/`017`/`016` use `NO_SONAME` + `-Wl,-soname,libFNA3D.so` (and `libFAudio.so`/`libSDL2.so`) for runtime preloading.
  - **Release CMake trap**: AGP builds release as `RelWithDebInfo`, so guard release flags with `$<$<NOT:$<CONFIG:Debug>>:...>`, never `$<$<CONFIG:Release>:...>`.
  - **Rust offline**: CMake runs `cargo build --offline` across 5 separate `--target-dir`s (never add external crates); `armeabi-v7a` builds `astcenc-none-static`.
  - **Linker exports**: `libmain.map` already wildcards `Java_*;`, `tml_*;`, `gpu_clock_pin_*;`, but static archive `libtml_perf_core.a` is linked with `--gc-sections` — add **`-Wl,-u,<sym>` in `TML_SWAPPY_EXPORTS`** (`CMakeLists.txt`) for every new Rust P/Invoke export so it isn't stripped.
- **Submodule Git discipline**: `external/tML-Pocket-Patches` is a separate Git repo (`preview` branch). Verify and commit/push it before bumping the parent gitlink.

## 4. Verification & Benchmarking

1. **Targeted build & test checks** (run for touched layers; skip `verify.ps1` on `preview` due to pre-existing `check-layout.ps1` baseline):
   ```powershell
   # Managed solution + separate MobileLauncher.Saves
   dotnet build MobileLauncher.slnx -c Release
   dotnet build managed/MobileLauncher.Saves/MobileLauncher.Saves.csproj -c Release
   # External patch tests (Exe — requires build/game-references/tModLoader.dll)
   dotnet run --project external/tML-Pocket-Patches/Tests/MobileLauncher.Patches.Tests.csproj -c Release
   dotnet run --project scripts/checks/ModCompatibility/ModCompatibility.csproj -c Release
   # Native C99 GPU profile tests (uses -Werror on non-MSVC)
   cmake -S android/native/gpu-profiles/tests -B build/gpu-profile-tests
   cmake --build build/gpu-profile-tests
   ctest --test-dir build/gpu-profile-tests --output-on-failure
   # Rust workspace tests
   Push-Location android/native/perf-rs; cargo test --workspace; Pop-Location
   # Native source/SDL/runtime/APK checks
   powershell.exe -NoProfile -File scripts/checks/check-native-sources.ps1
   powershell.exe -NoProfile -File scripts/checks/check-sdl-jni.ps1 -SdlSourcePath external/SDL
   powershell.exe -NoProfile -File scripts/checks/check-runtime.ps1
   # Kotlin compile + unit tests (JDK 21)
   Push-Location android; .\gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest -x prepareLauncherAssets -x verifyExternalSources --no-daemon; Pop-Location
   # ARM64 APK DT_NEEDED closure & asset check
   powershell.exe -NoProfile -File scripts/checks/check-apk.ps1 -ApkPath <signed-arm64.apk>
   ```
2. **Performance evidence** (required for any FPS / latency / memory claim):
   - Use `C:\MTPort-workspace\tools\bench\run-mumu-bench.ps1` (`TmlPocketBench`: `town_ui`, `boss_bullethell`, `world_sweep`, `-Baseline` or `-CompareMainPreview`).
   - Use MuMu 12 for relative CPU (`upd`/`light`/`draw`), GC, mod-load, and low-RAM checks; use `-Serial <adb-id>` on a real phone for TBDR GPU, Turnip, ADPF, and Swappy 90/120 Hz pacing. Record renderer, resolution, effective profile dimensions, and thermal state.
3. **Promotion tagging**: clearly mark **beta/PR candidates** (`preview` → `tmlp-beta` → `main`) vs preview-only experiments.
