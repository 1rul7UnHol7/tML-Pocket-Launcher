# Launcher UI framework

The Android launcher uses Rust and Jetpack Compose. See [Android launcher](android-launcher.md) for supported operations and service limits.

## Rendering and state

- [MainActivity](../android/app/src/main/java/app/com/tmlpocket/feature/launcher/ui/MainActivity.kt) hosts `RustLauncherView` and `ComposeView`. It selects the renderer for the current page and pauses Rust rendering when the surface is inactive. Compose is also the fallback if `libtml_ui.so` cannot load.
- [RustUiBridge](../android/app/src/main/java/app/com/tmlpocket/feature/launcher/ui/RustUiBridge.kt) packs state for the [Rust UI](../android/native/perf-rs/crates/launcher-ui/src/) through [JNI](../android/native/launcher-ui/). Keep [LauncherStateWriter](../android/app/src/main/java/app/com/tmlpocket/feature/launcher/protocol/LauncherStateWriter.kt) aligned with the [Rust decoder](../android/native/perf-rs/crates/launcher-ui/src/state/protocol.rs). Kotlin and Rust test the same [download snapshot](../android/app/src/test/resources/protocol/download-v8.hex). Trace action names through [page handlers](../android/app/src/main/java/app/com/tmlpocket/feature/launcher/actions/) and [request routing](../android/app/src/main/java/app/com/tmlpocket/feature/launcher/requests/RequestRoute.kt).
- Kotlin owns launcher settings, background operations and navigation. GOG authorization uses a dedicated WebView. Keep account handling and launcher actions separate from web content.
- [LauncherStrings](../android/app/src/main/java/app/com/tmlpocket/core/localization/LauncherStrings.kt) reads `launcher-strings.xz`. Check Chinese, English, Russian, Spanish and Portuguese in both renderers, including placeholders, long labels and accessibility text.

## Navigation

| Destination | Primary responsibility | Main actions |
| --- | --- | --- |
| Home | Current game version, resource readiness, enabled mod count and recent activity | Prepare or launch; open the relevant failed readiness check |
| Games | Terraria resources, tML versions and linked store accounts | Launch Steam client, GOG download or import, tML ZIP import, version selection |
| Mods | Installed `.tmod` files, mod downloads and enabled-list packs | Search/filter, download/update with dependencies, import, batch enable/disable, inspect/delete, manage packs |
| Patches | Android compatibility and optional extensions | Inspect required adapters; import, validate, enable and restore optional patches |
| Settings | Launcher appearance, runtime preferences, input, storage and diagnostics | Change preferences, customize backgrounds, inspect data and logs |

Make active downloads accessible across pages. Keep the selected version, tasks and account state consistent across orientations. Allow the central content to scroll independently of navigation and launch controls.

## Pages and flows

### Home

Show readiness for Terraria resources, tModLoader and the runtime. Link failures to their recovery action. Base launch availability, mod counts and task progress on controller state.

### Games and accounts

Terraria acquisition offers the Steam client, GOG download or installer import, and installed Android editions. tML acquisition offers the official GitHub version list and local ZIP import. Present stable/preview channel, exact release version, size, source and compatibility before replacement.

The Steam card offers **Launch Steam client**. Sign-in and installation happen in the client. On return, scan for completed installations. Show **Manage** when an edition is installed.

GOG flow: open official web authorization, return to the launcher, verify ownership, choose a supported installer/resource version, download, extract and validate. Authorization cancellation, expired sessions, unavailable installers and extraction failures each have a distinct recovery path.

Local import flow: open the launcher file browser, identify the package, show detected metadata, check compatibility/storage, stage and validate, commit or restore the previous installation. Keep user saves and mods outside replaced game packages.

### Downloads

Task state belongs to the operation controller, independent of page navigation. Show source, progress, transferred/total bytes when known, current stage and recoverable error. Provide cancellation and retry; offer pause/resume only when the underlying transport supports it. Download, validation and installation are separate stages. Do not show invented speed or remaining time.

### Mods

Use three tabs: 已安装 / 下载模组 / 模组包. Keep the compact shared header and import action; filter controls belong to the selected tab. Local management reads archive metadata and enabled lists without starting Terraria, loading mod assemblies or invoking a mod reload. Changes apply on the next game launch; lock file mutations while the affected instance is running.

Installed: show internal name, display name, author, version, source, target tML, runtime side and dependencies. Support name/author search, enabled filters, sorting, single and batch enable/disable, dependency details and confirmed deletion. Enabling recursively includes installed required dependencies; missing dependencies offer a download plan. Disabling a required dependency explicitly lists and confirms dependent mods. Deletion cannot leave dependent packages unresolved. Search updates the list without replacing the input or losing its focus.

Downloads: browse the Steam Workshop catalog, search by name or author, sort/filter, inspect metadata, target compatibility and required dependencies. Confirm the complete recursive download plan and size before enqueuing files. Support new downloads, individual updates, update all, pause/resume where the transport supports it, cancellation and recoverable failures. New installs remain disabled; updates retain each existing enabled state. Resolve the selected tML channel/version before installing and preserve the previous usable files if validation fails. Query and download are distinct provider operations; a browsable listing does not prove that file downloads are available.

Packs: save the current enabled internal-name list with its target configuration; rename, import/export, replace or add to the enabled set, update from the current set, list missing entries, download missing packages and remove the list. Removing a pack preserves mod files and saves. Keep enabled lists separate from binary snapshots.

Configuration: manage existing `ModConfigs` JSON separately from binary packages. tML's typed configuration screens depend on loaded mod assemblies; leave those screens in game. Do not execute mod code merely to display a launcher settings form or pretend syntax validation is a mod-specific schema check.

#### tModLoader source references

Paths below are relative to `src/tModLoader/Terraria` in tModLoader.

| Source | Observed behavior | Launcher adaptation |
| --- | --- | --- |
| `ModLoader/UI/ModBrowser/UIModBrowser.Elements.cs` | Search scope, ordering, time period, installed/update state, side, tags and update all | Search row plus filter sheet and update action |
| `ModLoader/UI/ModBrowser/UIModBrowser.cs`, `UIModDownloadItem.cs` | Recursive dependencies, update/download plans, tML version requirements | Confirm dependencies and compatibility before shared transfer task |
| `ModLoader/UI/UIMods.cs`, `UIModItem.cs` | Batch enable/disable, dependency/dependent changes, deletion and loaded config screens | Offline enabled-list edits; explicit cascade confirmation; no reload button |
| `ModLoader/UI/UIModPacks.cs`, `UIModPackItem.cs` | Save enabled list, apply/add, missing downloads, snapshots | Enabled-list pack workflow; binary snapshots remain a separate format |
| `ModLoader/Core/TmodFile.cs`, `BuildProperties.cs`, `LocalMod.cs`, `ModOrganizer.cs` | TMOD header/table, `Info` entry metadata, dependency properties, `enabled.json` | Independent metadata reader and versioned local index; no assembly execution |
| `Social/Steam/WorkshopBrowserModule.cs` | Query catalog, cached install state and download through Steam backend | Separate Workshop provider; desktop Steam integration cannot be assumed available on Android |

The referenced classes depend on the game and desktop services; do not copy their initialization or load the full game into the launcher to reuse the menus. Keep downloadable Workshop IDs and package source identity in the native index, rather than trusting an arbitrary matching display name.

### Patches

Separate built-in adapters and optional packages into two counted tabs. Keep import in the shared header and show compatibility rules through its help button. Preserve the selected category and optional enabled state across navigation. Support arrow keys, Home/End and selected-tab focus.

Required Android adapters are read-only entries with purpose, shipped version and diagnostic status. They are part of the launch environment and must not have a destructive disable switch.

Optional patch details include identifier, source, version, compatible tML/runtime versions, dependencies, affected files, conflicts and restore behavior. Validate a manifest before changing any files. Core compatibility hooks and external patch packages need an explicit supported contract; arbitrary ZIPs or DLLs are not implicitly compatible. Stage replacements, preserve originals, record patch state and recover interrupted changes.

### Settings

Appearance: system/light/dark theme, motion preference, default plain background, optional local wallpaper and panel opacity. Keep text contrast measurable after compositing; old devices can use static translucent surfaces.

Game and runtime: pre-launch validation, supported renderer choices, and advanced launch arguments. Do not add controls whose changes cannot reach the runtime, such as a fictitious JVM/RAM slider for a CoreCLR game.

Input: virtual controls visibility, dedicated layout editor, opacity and system keyboard integration. Storage: paths, network preferences, tasks and scoped cache cleanup. Cache actions must explicitly preserve saves, mods and account sessions. About: build version, dependency notices, diagnostics and log export.

## Visual system

- Default palette: charcoal surfaces, cool white text and ice-blue accents; a separately defined light palette.
- Use a 4/8 spacing rhythm, consistent outline icons, clear labels and Android touch areas of at least 48 dp in the native implementation.
- Restrained glass treatment on navigation, sheets and optional wallpaper overlays. Text and primary controls stay on legible surfaces.
- Keep real branding proportions. Pixel art belongs to optional backgrounds and game assets, not body type or every control.
- Support reduced motion, large text, keyboard navigation and focus restoration after modal dismissal.

## Verification

Run from the repository root in PowerShell.

```powershell
.\android\gradlew.bat -p android :app:testDebugUnitTest
cargo test --manifest-path android/native/perf-rs/Cargo.toml -p tml-launcher-ui-rs
```

For packaging changes, assemble the APK and run [the package check](../scripts/checks/check-apk.ps1). On a device, check rotation, Back, keyboard focus, touch targets, resume after login and the transition to the game process. Include the renderer and device in the test record.
