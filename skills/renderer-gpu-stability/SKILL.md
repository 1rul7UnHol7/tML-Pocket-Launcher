---
name: renderer-gpu-stability
description: Review Android renderer discovery, Vulkan and FNA3D integration, Turnip plugins, GPU fallbacks, and graphics-specific APK behavior. Use for renderer plugins, SDL Vulkan patches, graphics libraries, ABI packaging, or frame-presentation changes.
---

# Renderer and GPU stability

Renderer behavior depends on device GPU, driver, ABI, SDL version, Vulkan capabilities, and presentation timing. Verify the complete path rather than relying on a successful compile.

## Scope

- `android/app/src/main/java/app/com/tmlpocket/feature/renderers/`
- `android/native/cmake/`
- `android/native/`
- `external/FNA3D/`
- renderer assets and manifest files
- `scripts/checks/check-apk.ps1`

## Workflow

1. Trace renderer selection, plugin discovery, native library loading, Vulkan feature negotiation, and fallback behavior.
2. Check the published renderer discovery action, package names, ABI names, library dependencies, and manifest entries together.
3. Review SDL and Vulkan patches against the pinned SDL revision. Keep optional GPU features guarded by capability checks.
4. Confirm failed renderer initialization returns a useful fallback or actionable error and does not leave a stale selected renderer.
5. Inspect frame presentation, orientation, swapchain, startup overlay, and device lifecycle changes for ordering issues.

## Required checks

Run the relevant JNI and layout checks, assemble the affected APK, inspect native libraries with `check-apk.ps1`, and test on at least one real ARM64 device when graphics behavior changes. Capture renderer and SDL logs. Do not generalize one GPU result to all Android devices.

## Completion report

Report renderer variants, device GPU and driver, fallback result, Vulkan or SDL checks, APK contents, and untested GPU families.
