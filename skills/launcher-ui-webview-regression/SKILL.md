---
name: launcher-ui-webview-regression
description: Test tML Pocket Launcher Android Compose and Rust UI changes and embedded WebViews. Use for navigation, settings, input, layout and lifecycle regressions.
---

# Launcher UI and WebView regression

The Android launcher uses Compose and Rust. Check embedded WebViews such as GOG login separately from native rendering.

## Scope

- `android/app/src/main/java/app/com/tmlpocket/feature/stores/GogLoginActivity.kt`
- `android/app/src/main/java/app/com/tmlpocket/feature/launcher/`
- `android/app/src/main/java/app/com/tmlpocket/feature/launcher/ui/`
- `android/native/perf-rs/crates/launcher-ui/`

## Workflow

1. Trace Android actions from Compose or the Rust UI through Kotlin dispatch, controller state and the next render. Trace Rust settings from `RustSettingsPacker.kt` to `feature/launcher/actions/` and the matching request in `feature/launcher/requests/`. Check host-only effects in `MainActivity.kt`. For protocol changes compare `LauncherStateWriter.kt` with `state/protocol.rs` and check both sides against the shared fixture.
2. Check request validation, cancellation and repeated actions. For embedded WebViews, verify allowed origins, bridge isolation and lifecycle cleanup.
3. Test narrow and wide launcher layouts, keyboard or IME focus, back navigation, modal dismissal, loading, error, and empty states.
4. Use an Android device for touch, native rendering and WebView behavior. Check that rotation or returning from login restores the correct screen.
5. Check localized text and accessible names for every new control.

## Required checks

For Android changes, run `scripts/checks/check-layout.ps1`. For native UI changes run `cargo test -p tml-launcher-ui-rs` from `android/native/perf-rs`.

## Completion report

Report device scenarios, viewport and accessibility checks, bridge error handling, and any untested WebView behavior.
