---
name: rust-android-native
description: Review or change the Rust, C, C++ and JNI boundary used by the Android launcher. Use for Cargo crates, Android cross-compilation, SDL3 bindings, native scheduling, converter code, C ABI changes, or JNI symbol changes.
---

# Rust Android native boundary

Treat the native layer as a versioned contract between Kotlin, JNI, C or C++, Rust, SDL3, and managed startup.

## Scope

- `android/native/`
- `android/app/src/main/java/org/libsdl/app/`
- `android/app/src/main/java/app/com/tmlpocket/core/platform/`
- `android/native/perf-rs/`
- `android/native/cmake/`
- `scripts/checks/check-sdl-jni.*`

## Workflow

1. Trace each changed value or call from Kotlin through JNI or C ABI to its native consumer.
2. Check Java package names, native registration symbols, function signatures, struct layout, enum ordering, ownership, thread affinity, and lifecycle callbacks together.
3. Keep Android target behavior separate from host tests. A host test does not validate an Android linker, ABI, or device API.
4. Check Rust feature and crate boundaries before changing shared types. Preserve the workspace target and release profile.
5. Inspect SDL3 and renderer patch application when a native dependency or CMake path changes.

## Required checks

```powershell
Push-Location android/native/perf-rs
try {
    cargo fmt --all -- --check
    cargo check --workspace --tests --target aarch64-linux-android
    cargo check --workspace --tests --target armv7-linux-androideabi
} finally { Pop-Location }
```

For SDL changes, set `$sdlSource` to the SDL3 source directory used by the active CMake build (look for `include/SDL3/SDL_version.h`). Run `.\scripts\checks\check-sdl-jni.ps1 -SdlSourcePath $sdlSource` from the repository root. The `external/SDL` submodule is a different dependency.

For launcher UI changes, run `cargo test -p tml-launcher-ui-rs` from the workspace. Report cross-target checks as compilation only.

Run the checks supported by the machine and report missing linkers, targets, SDK components, or device APIs as blockers. Do not reorder numeric input IDs or silently change an FFI contract.

## Completion report

Describe the boundary path changed, target and host checks, ABI or JNI compatibility result, and any unverified device behavior.
