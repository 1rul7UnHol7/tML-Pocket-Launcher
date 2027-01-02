---
name: legacy-code-cleanup
description: Clean up obsolete code, tests, fixtures, dependencies and build steps in tML Pocket Launcher when retiring a feature, replacing an implementation or reviewing a migration. Use for 清理旧代码、删除过期测试、移除废弃功能 and related cleanup requests.
---

# Retire code and tests together

Define what is being retired and which behavior still has to work. For a review, report candidates and evidence. For an implementation, clean up the parts made obsolete by the requested change. Leave unrelated cleanup separate.

## Establish reachability

1. Check `git status --short`, `git diff` and `git diff --cached` before editing. Record the affected test cases and baseline results where available. Use `git show HEAD:<path>` to inspect files already removed from the working tree.
2. Search for old symbols, filenames, generated paths, action strings and configuration keys. Compare `git grep -n -I -F -e '<token>' HEAD --` with the working tree and, for staged changes, `git grep --cached -n -I -F -e '<token>' --`. Check relevant untracked files separately.
3. Trace indirect uses through Gradle variants, manifests, JNI registration, Rust state decoding, C# reflection and hooks, scripts, CI and stored user settings. A zero text match alone cannot prove a path is dead. Keep compatibility readers while supported upgrades, saves or imports rely on them.

## Decide what to do with each test

| Evidence | Action |
| --- | --- |
| The feature is gone and the test only exercises its private implementation | Remove that test and its exclusive mocks, snapshots, fixtures, test data and runner entries. |
| A replacement still provides the behavior | Port the assertions to the active layer. Verify the replacement test runs before dropping the old coverage. |
| Tests overlap | Compare inputs, assertions, failure modes and platform variants. Merge only equivalent cases and retain distinct edge cases. |
| A test guards migration, fallback, error recovery or exclusion of retired assets | Keep the guard while the risk exists. For example, keep old-save recovery tests and the APK check that rejects obsolete UI assets. |
| A failure or an unused-looking fixture has an unclear cause | Reproduce it, trace consumers and report uncertainty. Do not delete, skip, weaken assertions or update snapshots merely to get a green run. |

## Remove the remaining references

- Remove superseded branches, unused imports, flags, wrappers, abandoned debug hooks and commented-out copies of the old implementation. Keep comments explaining active compatibility constraints.
- Remove resources, test tasks, CI jobs, cache keys and dependencies that have no remaining consumers. Update affected manifests and lockfiles. Check both Windows and Linux build paths.
- Move shared tools, assets and required license notices to their surviving owner before deleting the old directory. Check documentation, contributor commands and project skills for obsolete instructions.
- Keep language-specific fixtures and old names required by saved data in resources. Test compatibility before deleting aliases. For removed UI strings, check dynamic keys and shared labels first. Keep Android XML resources and the English key array, five aligned locale arrays and template indices in `launcher-strings.xz` consistent. Check both website languages when affected.
- Inspect ignored outputs separately. Remove only confirmed generated artifacts inside the intended directory. Preserve user data, local work, credentials and unrelated caches.

## Verify the surviving behavior

Repeat the reference search. Classify remaining matches as active consumers, intentional guards, compatibility code or historical records. Resolve active references to deleted paths. Check both `git diff --check` and `git diff --cached --check`.

Run the affected surviving suites from the repository root. Choose according to the changed layer.

| Affected layer | Verification |
| --- | --- |
| Android launcher | `scripts/checks/check-layout.ps1` |
| Rust launcher UI | `cargo test --manifest-path android/native/perf-rs/Cargo.toml -p tml-launcher-ui-rs` |
| Managed logic | Build the affected projects and run the matching executable under `scripts/checks/`, for example `dotnet run --project scripts/checks/SaveCore/SaveCoreChecks.csproj -c Release` for SaveCore. |
| Build or packaging | Build the affected variant without the retired inputs. Inspect ARM64 APKs with `scripts/checks/check-apk.ps1`. Check ARMv7 against its own packaging rules. |
| Website | `node scripts/website/build.mjs build/site` and check the affected English and Simplified Chinese pages. |

Confirm the expected tests were discovered and executed. Explain any drop in test count, including where retained assertions moved. A skipped suite, a filter matching zero tests or a cached result cannot establish a fresh pass. If a shared check fails, record the failure and run independent checks that remain available.

Report what was removed, what was intentionally retained and why, tests removed or migrated, verification results and untested scenarios.
