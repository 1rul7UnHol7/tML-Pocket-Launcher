# tML Pocket Launcher — Preview (`C:\MTPort-preview`)

This checkout is the **experimental sandbox** (`preview` branch -> `Khuraie/tML-Pocket-Launcher:preview`). New features, performance optimizations, and managed/native patches are prototyped and verified here first before promoting winners cleanly to `tmlp-beta` (`C:\MTPort-tmlp-beta`) and upstream PRs (`FireworkSky/tML-Pocket-Launcher:main`).

## Task Skills (load the matching skill before editing)

| Task | Skill |
| --- | --- |
| Performance tuning, GPU profiles, Vulkan/GLES/ASTC, ADPF/Swappy, Rust kernels, CMake patches, or `tML-Pocket-Patches` | [preview-optimization-patches](.agents/skills/preview-optimization-patches/SKILL.md) |
| Adding launcher UI, settings, controls/HUD, Mod Studio, store/Workshop features, or managed gameplay features | [preview-feature-development](.agents/skills/preview-feature-development/SKILL.md) |
| Debugging crashes, freezes, visual/input/mod regressions, `.NET 10/11`/MonoMod issues, or updater/storage bugs | [preview-bugfix-debugging](.agents/skills/preview-bugfix-debugging/SKILL.md) |

## Codebase & Process Map

- **5 Android processes** (`AndroidManifest.xml`): default launcher (`MainActivity`, `DownloadService`, `StudioActivity`, `GogLoginActivity` — only process installing `LauncherDiagnostics`), `:game` (`GameActivity` -> abstract `GameHostActivity`, `ControlPropertiesActivity`, `ModLoadingService`), `:server` (`DedicatedServerService`), `:studioanalysis` (`StudioAnalysisService`), and `:modbuild` (`ModBuildService`).
- **Android Kotlin/Java**: `android/app/src/main/java/app/com/tmlpocket/` (`core/` runtime & platform; `feature/{files,game,installation,launcher,mods,patches,releases,renderers,stores}/`), `dev/tmod/studio/` (in-app Mod Studio), `org/libsdl/app/` (SDL Java bridge), `net/dot/android/crypto/` (.NET TLS bridge).
- **Native Rust UI & Perf**: `android/native/perf-rs/crates/` (`launcher-ui`, `perf-core`, `astc`, `converter`, `turnip`) — built via `cargo build --offline` (no external crates) with `panic = "abort"`.
- **Native C++, GPU Profiles & Dependency Patches**: `android/native/{src,dotnethost,turnip,mobile-terraria,launcher-ui,shaders}/`, `android/native/gpu-profiles/` (`tml_gpu_profiles` C99 library + host CTest), symbol version scripts (`*.map`) & `TML_SWAPPY_EXPORTS` (`-Wl,-u`), and `android/native/cmake/*.patch` (SDL3 is fetched via `FetchContent`, not `external/SDL`; 3 FNA3D variants: `FNA3D_sdl3` + GLES-only legacy `FNA3D_017`/`FNA3D_016`).
- **Managed .NET**: `managed/MobileLauncher.{Bootstrap,Host,Gameplay,SaveCore,Saves,Stores}/` (`MobileLauncher.Saves.csproj` is **not** in `MobileLauncher.slnx` — build/format it separately).
- **Managed Game & Mod Patches + BossEffects**: `external/tML-Pocket-Patches/` (separate Git repository on `preview` — inspect `git -C external/tML-Pocket-Patches status -sb` independently; `Mods/*/Gameplay/**/*.cs` compile into `MobileLauncher.Gameplay.dll`) and `plugins/BossEffects/` (re-run `python plugins/BossEffects/package.py` after editing `.cs` files).
- **Localization & Release Rules**: `android/app/src/main/assets/launcher-strings.xz` (keys `['k', 'en', 'ru', 'es', 'pt']` where `"k"` is Chinese source strings, plus `LauncherStrings.kt` fallbacks), `external/tML-Pocket-Patches/Localization/messages.json` (`en`/`zh`/`ru`/`es`/`pt`), and `android/app/proguard-rules.pro` (R8 release minification; `Log.v`/`Log.d` stripped).

## Non-Negotiable Rules

1. **Preserve WIP**: Inspect `git status -sb` in both `C:\MTPort-preview` and `external/tML-Pocket-Patches` before editing. Never revert or overwrite unrelated local edits.
2. **Known `preview` baseline vs promotion boundaries**: `scripts/checks/check-layout.ps1` currently trips on 17 pre-existing Android-importing files (13 in `feature/installation/`, all 4 in `feature/releases/`) and legacy C# namespaces (`MobileJoystick` / flat `MobileLauncher.SaveCore`), which also stops `verify.ps1` early — run layer build/test commands directly on `preview`, while keeping **new** `installation/domain` and `releases` code Android-free so it promotes cleanly to `tmlp-beta` / `main`.
3. **Keep preview-only code isolated**: Separate experimental toggles, preview key-gate/crash-uploader code, preview package IDs, and GPL-3.0 code (`gpu_clock_pin.rs`) from upstream PR candidates.
4. **Packaging & verification**: Never run obsolete `scripts/build/prepare-launcher-ui.ps1` (`assets/ui/*` fails `check-apk.ps1`). Remember `-x prepareLauncherAssets` skips `scripts/build/prepare-launcher.ps1` (`payload.tar.xz`), so release APKs must run it. Never commit, push, or publish APKs without explicit user approval.
