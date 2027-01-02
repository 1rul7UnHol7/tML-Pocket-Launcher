---
name: crash-logging-observability
description: Improve or review launcher logs, crash reports, crash advice, startup diagnostics, and sensitive-data redaction. Use for error handling, crash advisor rules, log formats, diagnostics UI, or troubleshooting changes.
---

# Crash logging and observability

Logs should explain the failing stage and recovery action while excluding credentials, tokens, codes, cookies, private URLs, and machine-specific paths.

## Scope

- Android `feature/game/GameCrashReports.kt`, `feature/game/CrashDiagnostics.kt`, `feature/launcher/LauncherDiagnostics.kt` and `MainActivity.checkGameCrash`
- managed runtime logging under `managed/`
- `docs/troubleshooting.md`

## Workflow

1. Identify the operation stage, owner, user-facing message, log category, and recovery action for each failure path.
2. Preserve the actionable cause when translating exceptions into UI state. Do not convert an invalid state into success.
3. Bound crash reports and log tails. Redact account data, authorization URLs, tokens, codes, cookies, user names, and private file paths.
4. Keep diagnostic classification stable enough for the UI to suggest the right next step. Separate native, CoreCLR, renderer, storage, network, and compatibility failures.
5. Test malformed, cancelled, low-storage, low-memory, native-signal, and unsupported-version reports without requiring a live game.

## Required checks

Run focused checks for the changed diagnostic producer and its active UI consumer. With a device, capture the documented `adb logcat` categories and verify that the resulting report contains stage and recovery information without secrets.

## Completion report

Report failure classes covered, redaction checks, bounded-output checks, tests, and any diagnosis that still requires a real device.
