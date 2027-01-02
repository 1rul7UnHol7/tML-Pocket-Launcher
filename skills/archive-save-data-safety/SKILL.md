---
name: archive-save-data-safety
description: Safely review installation, archive extraction, save, mod, and package data flows in tML Pocket Launcher. Use for ZIP or GOG imports, Steam downloads, save management, backup, uninstall, path handling, or transaction recovery.
---

# Archive and save data safety

Assume imported archives, filenames, metadata, remote responses, and mod packages are untrusted. Preserve the last usable installation and user data across failures.

## Scope

- `android/app/src/main/java/app/com/tmlpocket/feature/installation/domain/` for ZIP checks, transaction recovery and save operations
- `feature/installation/platform/` for package discovery, API selection and Android directory sync
- `feature/installation/conversion/` for PE resource conversion and texture handling
- `android/app/src/main/java/app/com/tmlpocket/feature/files/`
- `android/app/src/main/java/app/com/tmlpocket/feature/mods/`
- `managed/MobileLauncher.SaveCore/`
- `managed/MobileLauncher.Saves/`
- `managed/MobileLauncher.Stores/`
- `scripts/checks/SaveCore/`

## Workflow

1. Map source archive or download, validation, staging directory, journal, commit, cleanup, and recovery.
2. Canonicalize every destination and reject absolute paths, traversal, unexpected roots, and unsafe symbolic links before writing.
3. Bound archive entries, decompression size, nesting, filenames, and metadata parsing. Validate hashes and required manifests before replacement.
4. Keep imported game packages, launcher files, saves, mods, and shared Terraria resources in their documented directories.
5. Make cancellation and process interruption recover to the previous valid state. Uninstall only the selected release and never remove shared user data.
6. Check sensitive account paths separately. Tokens stay in Android Keystore-backed storage and credentials or codes stay out of logs.

Keep `PackageTransactions` under the shared installation lock. Preserve the manifest commit point and ensure restart recovery handles interruptions both before and after that point. Keep the save repository's directory validation and Android `O_NOFOLLOW` sync together.

## Required tests

Keep regression coverage for both ZIP readers, backup rollback and malformed archives. For PE changes run the converter bridge test and inspect the ARM64 APK with `scripts/checks/check-apk.ps1`.

Cover malformed archives, traversal paths, links, duplicate entries, hash failures, disk-full or cancellation, interrupted journals, rollback, legacy metadata, and dependent mod or save deletion. Maintain the Android fixtures and run the applicable `scripts/checks/SaveCore` regressions.

Do not call a source archive valid because it contains a single DLL. Do not claim external publisher authenticity from an archive hash alone.

## Completion report

List each untrusted input, validation boundary, rollback result, tests executed, and any remaining data-loss or recovery risk.
