---
name: android-release-device-verification
description: Validate Android launcher build variants, APK contents, signing, runtime assets, and real-device startup. Use for Gradle, Android SDK or NDK changes, release APKs, ABI changes, JNI packaging, or device verification.
---

# Android release and device verification

Use this skill for changes that can alter the APK, its native libraries, runtime files, or launch behavior.

## Scope

- `android/`
- `scripts/build/`
- `scripts/checks/check-apk.ps1`
- `scripts/checks/check-runtime.ps1`
- `scripts/checks/check-layout.ps1`
- `.github/workflows/release.yml`

## Workflow

1. Read the changed Gradle, manifest, native packaging, and release workflow files together.
2. Identify the affected variants. The release matrix includes standard ARM64, Antutu-compatible ARM64, and ARMv7.
3. Confirm application ID, package names, ABI filters, JNI libraries, runtime assets, and version metadata remain consistent.
4. Run the narrowest supported build first, then assemble the affected APK variant.
5. Inspect ARM64 packages with `scripts/checks/check-apk.ps1`. It expects ARM64 libraries and on-demand runtimes. For ARMv7, compare the APK entries with the ARM32 Gradle configuration, including its bundled runtime. Check the merged manifest and duplicate entries separately.
6. Verify release signatures with `apksigner` when a signed APK exists. Never expose keystore material or passwords in output.
7. With a connected device, install the matching APK and verify launcher startup, resource setup, a second launch, and the affected feature. Capture focused `adb logcat` output.

## Required checks

```powershell
.\scripts\checks\check-layout.ps1
.\scripts\checks\check-runtime.ps1
Push-Location android
try { .\gradlew.bat :app:compileDebugKotlin --console=plain } finally { Pop-Location }
```

For standard ARM64 verification, run `scripts/checks/verify.ps1` from the repository root and build `:app:assembleDebug` with `:app:lintDebug` from `android/`. Inspect the resulting APK with `scripts/checks/check-apk.ps1`. If verification stops early, record the failure and run independent checks. Report build results separately from device behavior.

## Completion report

Report the variants built, APK inspection result, signature result, device scenarios exercised, commands that passed, and remaining device-specific risk.
