---
name: project-source-placement
description: Choose the owner, package, source set and test location before creating, editing or moving code in tML Pocket Launcher. Use for 项目结构、创建文件、功能开发、代码归位、拆分大类、迁移测试 and dependency reviews across Android, Rust, JNI, managed projects and scripts.
---

# Place launcher code by responsibility

## Neutral project text

Keep source files, documentation and skills free of tool, model and assistant brand names unless the project requirement explicitly calls for a product name. Use neutral descriptions of workflows and contributors.

## Cohesive commits

Group related source, test, localization, build and documentation changes into one logical commit. Do not commit after a small edit or a single-file adjustment. Before committing, review the complete feature diff and keep separate commits only for independent features or upstream merge ancestry.

## Decide before writing

1. Run `git status --short`. Trace an existing action or symbol from its caller to the owner and test. Check nearby files, package declarations and build inputs. Search by behavior as well as filename.
2. Choose where the behavior belongs using the table below. Extend the existing owner for the same responsibility. Create a focused sibling for a distinct responsibility and a matching test. Avoid parallel implementations, catch-all utilities and empty packages.
3. Keep small changes local. Split large functions along behavior boundaries when touching them. Review files over 500 lines and functions over 80 lines for mixed responsibilities. These numbers guide review. Preserve transaction boundaries and readable cohesive algorithms.
4. Check that Gradle discovers the source set, Rust files sit under the correct crate with a tracked `Cargo.toml`, and managed sources have an owning `.csproj`. Check new manifests with `git status --short` so a fresh checkout will build them.
5. For a new source set, project or owner, update the build entry, [architecture map](../../docs/architecture.md), placement checks and positive and negative tests together. Do not widen an exception to make a misplaced file pass.

## Android ownership

Kotlin paths below are relative to `android/app/src/main/java/app/com/tmlpocket/`. Package names match the full directory exactly. Studio has its own `dev/tmod/studio/` package. Keep upstream Java bindings in their original namespaces.

| Behavior | Destination |
| --- | --- |
| Activity lifecycle, system pickers, IME, permissions and view attachment | `feature/launcher/ui/MainActivity.kt` or a focused UI host beside it |
| Navigation, mod, catalog, download, store and settings actions from the Rust UI | `feature/launcher/actions/` with the owning `*Actions.kt`. Return false for an unhandled action. Keep host callbacks narrow. |
| Request routing, game-stopped policy and background command handling | `feature/launcher/requests/RequestRoute.kt` and the owning `*Requests.kt`. Keep operation lifetime, cancellation, locks and worker selection in `LauncherController`. |
| Compose views, UI state and page packers | `feature/launcher/ui/`. Keep Android rendering and resources out of the byte writer. |
| Binary snapshot format | `feature/launcher/protocol/`, Rust `state/protocol.rs` and `state/protocol/`. Update both ends and the shared test fixture for a changed contract. |
| Shared runtime choices, CPU/ADPF/thermal/GC and effects policy | `core/config/`. Keep preference persistence and icon selection in `feature/settings/`. |
| Translation lookup and shared color palette | `core/localization/` and `core/ui/`. Update the five Android locales and run [multilingual checks](../multilingual-ui-assets/SKILL.md). |
| Package validation, extraction, transactions and save archives | `feature/installation/domain/` for JVM logic, `platform/` for Android storage and packages, `conversion/` for PE resources. Follow [archive safety](../archive-save-data-safety/SKILL.md). |
| Game lifecycle, browser, mods, releases, renderers, patches and store clients | Corresponding `feature/game`, `files`, `mods`, `releases`, `renderers`, `patches` or `stores`. Put a release download in `releases` and its button event in launcher actions. |
| JNI services and CoreCLR launch | `core/platform/` and `core/runtime/`. Keep existing exported class paths and R8 rules synchronized. |
| JVM tests and fixture data | Mirror the production package in `android/app/src/test/java/`. Use `src/test/resources/` for data, `src/androidTest/java/` for checks requiring an Android device. |

Keep common configuration, localization and the shared palette independent of features. The source checker rejects new two-way references between top-level Kotlin packages. Check indirect dependency chains during review as well. Do not import launcher UI into runtime, stores, renderers or worker handlers. Keep existing game screen and Android bridge callbacks narrowly scoped. Extract common values or inject the required operation instead of adding another reverse dependency.

## C# and repository ownership

Determine which repository and assembly consume a change before choosing its directory. Check `git status --short` here and `git -C external/tML-Pocket-Patches status --short` for patch work. A parent diff shows a submodule revision and dirty state. Inspect the actual patch diff with `git -C external/tML-Pocket-Patches diff` and check untracked files there too. Follow [managed compatibility](../managed-game-patch-compatibility/SKILL.md) and the patch checkout's `skills/patch-source-placement/SKILL.md`.

| Responsibility | File owner and regression suite |
| --- | --- |
| Entry point and process logs | `managed/MobileLauncher.Host/`. The only managed project reference is Host to Bootstrap. |
| Game assembly binding, platform calls, compatibility | `MobileLauncher.Bootstrap/{Runtime,Platform,Compatibility}/`. Preserve the patch session reflection name. Stores links only the standalone `Runtime/GameAssemblyLookup.cs` source for save inspection. Keep process-wide resolver registration in Bootstrap. |
| Shared game controls | `MobileLauncher.Gameplay/Controls/` for action and layout models, `Input/` for contacts, visibility, analog motion and button processing. Run `ControlLayers`. |
| Shared menus, HUD and vanilla patches | `Gameplay/UI/{Menus,Hud,Common}/`, `Patches/{Shared,Vanilla}/`, `Rendering/` or `TexturePacks/`. Retain `MobileJoystick`. Run `ControlLayers`, `ExternalUiTransform` and `InventoryEquipment` as applicable. |
| Accounts, Steam transfer, cloud saves and GOG | `MobileLauncher.Stores/{Steam,CloudSaves,Gog,Storage}/`. Keep process dispatch and cancellation in `Program.cs`. Run `SteamCloudRoutes` and `StoreCatalog`. |
| Workshop and mod settings | `Stores/Workshop/` for queries, downloads, community actions and item mapping. `Stores/ModConfigs/` for archive reading, metadata, fields, attributes, defaults and localization. Run `StoreCatalog` and follow [Workshop checks](../mod-workshop-integration/SKILL.md). |
| Save inspection and persistence | `SaveCore/{Players,Worlds,Mods}/` for standalone format readers. `Stores/Saves/SaveService.cs` loads `MobileLauncher.Saves.Library.Run` from a separate assembly. Keep game-dependent transactions in `MobileLauncher.Saves/`. Run `SaveCore` and `LauncherSaves` using test copies. |
| One mod's HUD, inputs, runtime or performance hooks | In the patch checkout use `Mods/<internal name>/Gameplay/` for gameplay adapters and `Runtime/` for patch hooks. The launcher links Gameplay into its own assembly. Shared game-wide hooks stay in the patch checkout's `Game/`. Test both assemblies and the matching catalog. |
| C# build tools, regression runners, standalone plugins | `scripts/build/<tool>/`, `scripts/checks/<suite>/` and `plugins/BossEffects/` respectively. Check the plugin packaging inputs separately from solution compilation. |

Run `scripts/checks/verify.ps1` for C# changes. It checks source placement in both repositories, builds the managed solution and runs the regression suites. Generated `bin`, `obj`, dependency downloads, local game files and unrelated worktrees do not belong in source control. Do not rewrite historical commits.

## Other owners

| Behavior | Destination |
| --- | --- |
| Native launcher rendering or input | `android/native/perf-rs/crates/launcher-ui/src/` by page. State models live in `state.rs`. Put tests alongside the Rust module. Kotlin and Rust check the same bytes in `android/app/src/test/resources/protocol/`. |
| Native performance, conversion, ASTC or Turnip | Matching `perf-rs/crates/{perf-core,converter,astc,turnip}/src/`. UI JNI glue lives in `android/native/launcher-ui/` and host glue in `android/native/src/`. |
| In-game controls, touch editor or compatibility | `managed/MobileLauncher.Gameplay/`. Extend the matching `UI/Menus/MobileTouch*.cs` partial for editor behavior. Keep the `MobileJoystick` namespace. |
| Managed hosting, bootstrap, account transport and saves | Matching `managed/MobileLauncher.{Host,Bootstrap,Stores,Saves,SaveCore}/` project. SaveCore owns format readers. Saves is the game-dependent worker. Register projects in `MobileLauncher.slnx`. |
| Build tools, repository checks, managed regression harnesses | `scripts/build/` or `scripts/checks/`. Put JVM tests in the Gradle source set so the standard runner discovers them. |
| Contributor docs, project skills, bilingual site, generated diagnostics | `docs/`, `skills/<name>/SKILL.md`, `website/` and ignored `build/` respectively. Keep upstream submodules under `external/` intact unless the task specifically changes them. |

## Verify placement and behavior

Run from the repository root.

```powershell
.\scripts\checks\check-layout.ps1
python -m unittest discover -s scripts/checks -p 'test_*.py'
git diff --check
git diff --cached --check
git status --short
```

Run the affected suites in [the quality checklist](../tml-pocket-code-quality/SKILL.md). For protocol changes review the shared Kotlin fixture and run `cargo test --manifest-path android/native/perf-rs/Cargo.toml -p tml-launcher-ui-rs`. For managed changes build the owning project and run its matching executable in `scripts/checks/`.

After moves, search for stale imports, reflection names, native exports, packaging inputs, workflow paths and documentation links. Apply [legacy cleanup](../legacy-code-cleanup/SKILL.md) to removed implementations. Confirm tests actually ran. Report the chosen owner, any remaining boundary exceptions and any unverified device behavior.

## Language resources

Use English for source code, comments, diagnostics and default UI text. Keep Chinese in localization resources and language-specific fixture data, including for tests, scripts and native code. Preserve explicit language selections and the opt-in system setting. Never hide source text with Unicode escapes. Run `python scripts/checks/check_source_language.py` for both checkouts.

Place Android UI messages in `launcher-strings.xz` or Android string resources. Put third-party aliases under `android/app/src/main/resources/i18n/`. Put translated samples under the test source set or the owning test suite's fixtures. Keep website copy in `website/i18n/`. See [the multilingual checks](../multilingual-ui-assets/SKILL.md) for catalog commands and managed resource owners.
