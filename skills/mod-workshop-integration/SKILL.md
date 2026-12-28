---
name: mod-workshop-integration
description: Review Steam Workshop, local mod metadata, dependency resolution, mod packs, downloads, and enabled-state changes in tML Pocket Launcher. Use for mod catalog, Workshop transport, TMOD parsing, pack import, or mod installation changes.
---

# Mod and Workshop integration

Keep catalog browsing, metadata parsing, dependency planning, transport, validation, installation, and game activation as separate responsibilities.

## Scope

- `android/app/src/main/java/app/com/tmlpocket/feature/mods/`
- `managed/MobileLauncher.Stores/`
- `managed/MobileLauncher.SaveCore/`
- Android `feature/launcher/ui/` and `android/native/perf-rs/crates/launcher-ui/`

## Workflow

1. Verify Workshop app identity, account or anonymous access mode, item ID validation, provider boundaries, and cache behavior.
2. Parse metadata without loading arbitrary mod assemblies or starting Terraria. Validate names, versions, dependencies, target tModLoader, and package type.
3. Resolve recursive dependencies with cycle detection and a complete size or download plan before mutating files.
4. Stage downloads, verify content, preserve the previous usable package on failure, and keep new installs disabled unless explicitly requested.
5. Preserve enabled state on updates, prevent deletion of required dependencies, and lock file mutations while the affected game instance runs.
6. Test cancellation, expired sessions, denied items, unavailable downloads, malformed metadata, hash failures, and missing dependencies.

## Required checks

Maintain Android regression coverage in `ModDependenciesTest`, `LocalModUpdateTest` and `WorkshopModNamesTest`. Use `scripts/checks/SaveCore/SaveCoreChecks.csproj` for local mod metadata. Separate fixture coverage from live Steam transport on a device. Verify catalog access and file downloads independently.

## Completion report

Report provider and account mode, dependency plan, archive validation, enabled-state behavior, cancellation and recovery, and live-device coverage.
