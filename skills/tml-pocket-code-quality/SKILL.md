---
name: tml-pocket-code-quality
description: Review and improve tML Pocket Launcher changes for release readiness, obsolete code and tests, and multilingual quality. Use for Android or Rust runtime changes, performance profiles, launcher UI, translations, refactors, feature removal, code review and pre-commit checks. Check Chinese, English, Russian, Spanish and Portuguese when Android strings change.
---

# tML Pocket Launcher code quality

## Neutral project text

Keep source files, documentation and skills free of tool, model and assistant brand names unless the project requirement explicitly calls for a product name. Use neutral descriptions of workflows and contributors.

## Cohesive commits

Group related source, test, localization, build and documentation changes into one logical commit. Do not commit after a small edit or a single-file adjustment. Before committing, review the complete feature diff and keep separate commits only for independent features or upstream merge ancestry.

Apply the sections relevant to the changed behavior. Check cleanup and test coverage during every change review.

## Review the change set

1. Read the current diff and the parent implementation before editing. Use [source placement](../project-source-placement/SKILL.md) to locate the owner and matching test package before creating files.
2. Keep unrelated worktree changes intact. Do not copy a whole source archive over the repository.
3. For settings, trace the action through persisted preferences, Kotlin effective values, native environment variables and Rust consumers.
4. When a change replaces or removes behavior, follow [legacy code and test cleanup](../legacy-code-cleanup/SKILL.md). Check for abandoned implementations, obsolete tests and stale build or CI references. Preserve coverage for surviving behavior and supported upgrades.
5. Report findings with severity, file and line, a reproducible input, the observed result, and the smallest safe fix.

## Installation and updates

Keep `installation/domain` and `releases` free of Android and JNI dependencies. Pass ABI lists and package metadata in from Android. Keep platform storage operations in `installation/platform` and PE rendering in `installation/conversion`. Preserve the JNI class path, progress callback signature and matching R8 rules.

Run `scripts/checks/check-layout.ps1` when changing these boundaries. Run `python scripts/checks/test_feature_boundaries.py` when changing the checker. Inspect the packaged converter export with `scripts/checks/check-apk.ps1` for ARM64 builds.

## Touch layout parity

For any change to touch controls, interface geometry, inventory gestures, layout packs, previews or textures, follow the [touch layout checks](../managed-game-patch-compatibility/SKILL.md#touch-layouts-and-texture-changes). Compare all shipped automatic layouts under each texture source. Reject changes that make a gameplay action, touch target or gesture depend on an art pack. Retain explicit custom placement, scale and bindings. Add a cross-layout regression for each corrected difference.

## Performance profile invariants

When a change touches performance profiles, check all of these paths together.

- CPU scheduling, ADPF, thermal policy, and managed GC are independent dimensions in custom mode.
- Each dimension has one effective-value resolver with a safe fallback for missing or invalid values.
- A custom CPU choice reaches Rust through a CPU-specific environment variable. ADPF selection must not overwrite it.
- A custom GC choice drives every GC-dependent value, including high-memory thresholds, Gen0 floors, and diagnostic logging.
- Explicit `adpfEnabled=false` wins over a custom ADPF selection. The UI must expose a clear way to re-enable it.
- Base profiles preserve their existing behavior. `high`, `max`, and `ultra` must be checked separately.
- Legacy variables remain a fallback for older launch paths, while new variables have explicit precedence.
- Warnings in the settings UI describe the behavior that the runtime actually applies.

Avoid using the raw `performanceProfile` value in a function that needs an individual effective dimension. Pass a value named for the dimension, such as `cpuProfile` or `gcProfile`.

## Multilingual quality gate

Use English for source code, comments, diagnostics and default UI text. Keep Chinese in localization resources and language-specific fixture data, including for tests, scripts and native code. Preserve explicit language selections and the opt-in system setting. Never hide source text with Unicode escapes. Run `python scripts/checks/check_source_language.py` for both checkouts.

The Android launcher supports `zh-CN`, `en`, `ru`, `es`, and `pt`. Require a nonblank entry for every supported locale. Follow the [multilingual checks](../multilingual-ui-assets/SKILL.md) for both the compressed catalog and XML resources.

- Route Android UI labels, descriptions, warnings, search text, and accessibility text through `ui.t(...)`.
- Keep translation keys stable. Do not use a localized value as a preference key, action prefix, environment value, or test identifier.
- When adding strings to `launcher-strings.xz`, keep the `k`, `en`, `zh`, `ru`, `es`, and `pt` arrays the same length.
- Check that new feature keys exist in every locale and that translated placeholder names match the source placeholders.
- Preserve technical tokens such as `CPU`, `ADPF`, `.NET`, `Gen0`, `MAILBOX`, percentages, and `nice=-6` while translating surrounding text naturally.
- Test at least one settings screen in each supported locale. A Chinese fallback appearing in English, Russian, Spanish, or Portuguese is a quality failure.

Add newly required feature keys to the locale test. Preserve names that have the same spelling across languages explicitly in each locale. Keep runtime fallback for compatibility and reject missing translations in the shipped assets.

## Required tests

Add or update tests with the feature. Pure resolver logic belongs in JVM unit tests. Native mapping and fallback logic belongs in Rust tests.

For performance profile changes, cover the applicable cases below.

- Custom CPU `high` with ADPF `balanced` still requests performance CPU scheduling.
- Custom ADPF `off` disables ADPF.
- `adpfEnabled=false` overrides a stored custom ADPF profile.
- Invalid custom values normalize to a safe profile.
- Custom thermal and GC values are independent of CPU and ADPF.
- Base profiles keep their expected environment values.
- A new game thread clears stale steady-FPS state.
- Performance settings render translated labels and warnings in `en`, `ru`, `es`, and `pt`.

## Verification gate

Check both staged and unstaged changes. Run the applicable suites for the affected layers and report any blockers.

```powershell
git diff --check
git diff --cached --check
git status --short
Push-Location android/native/perf-rs
try {
    cargo fmt --all -- --check
    cargo test -p tml-launcher-ui-rs
} finally {
    Pop-Location
}
```

Use `python scripts/build/launcher_strings.py` to validate the catalog. Maintain `LauncherStringsLocaleTest` coverage for placeholders, XML keys, format arguments and required performance keys. When adding a language, update the supported locale list, both resource formats and the tests in the same change.

Run Android Gradle unit tests and the full Rust host suite only on explicit request. For Android builds, prefer the configured Android target.

Review the changed Kotlin and Rust files for formatting separately when the repository-wide formatter reports unrelated legacy differences. Do not reformat unrelated files only to make the gate green.

## Completion report

Use this structure in the final review.

```text
Summary
- Overall quality and release recommendation.

Findings
- Severity. File:line. Reproduction, impact, and fix.

Verification
- Obsolete code and tests removed, coverage migrated and compatibility checks retained, when applicable.
- Commands that passed.
- Commands blocked by the environment and the exact reason.

Remaining risk
- Untested device, renderer, thermal, or memory scenarios.
```

A quality gate improves confidence and makes failures visible. It cannot guarantee behavior on every Android device, so device-specific thermal, scheduler, renderer, and memory behavior should remain explicit in the remaining-risk section.

Do not push or send changes externally unless the user explicitly asks for that action.
