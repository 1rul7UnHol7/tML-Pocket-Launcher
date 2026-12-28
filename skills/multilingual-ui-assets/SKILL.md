---
name: multilingual-ui-assets
description: Check all five Android launcher locales for labels, settings, errors, accessibility text and translation assets. Verify both website languages when changing the site.
---

# Multilingual UI and assets

## Neutral project text

Keep source files, documentation and skills free of tool, model and assistant brand names unless the project requirement explicitly calls for a product name. Use neutral descriptions of workflows and contributors.

## Cohesive commits

Group related source, test, localization, build and documentation changes into one logical commit. Do not commit after a small edit or a single-file adjustment. Before committing, review the complete feature diff and keep separate commits only for independent features or upstream merge ancestry.

Use English for source code, comments, diagnostics and default UI text. Keep Chinese in localization resources and language-specific fixture data, including for tests, scripts and native code. Preserve explicit language selections and the opt-in system setting. Never hide source text with Unicode escapes. Run `python scripts/checks/check_source_language.py` for both checkouts.

Treat a visible string as incomplete until the supported locales, placeholders, fallback, and layout behavior are checked together.

## Supported surfaces

- Android `launcher-strings.xz` with `k`, `en`, `zh`, `ru`, `es`, and `pt` arrays
- Android XML under `android/app/src/main/res/values*/strings.xml` with English defaults, `zh-rCN`, `ru`, `es` and `pt`
- Gameplay resources in `managed/MobileLauncher.Gameplay/Localization` and patch runtime messages in the patch checkout's `Localization/messages.json`
- English and Simplified Chinese website editions in `website/i18n/`, rendered by `scripts/website/build.mjs`
- Legacy Android aliases and localized parser inputs in `android/app/src/main/resources/i18n/`. Keep localized test data under test resources or the owning test suite's fixtures.

## Workflow

1. Trace all displayed strings, including card tags, short summaries, dynamic descriptions and accessibility text. Compare the actual UI inputs to the catalog independently of the test key list.
2. Route Compose and Rust UI text through the Android translation mechanism. Keep website strings aligned in English and Simplified Chinese. Keep stable keys separate from localized values.
3. Keep source keys unique and nonblank. Require one nonblank translation at the same index in each locale. Match placeholder names and counts and preserve technical tokens such as CPU, ADPF, `.NET`, Gen0, percentages, and ABI names.
4. For Android, follow `LauncherStrings.translate` through the selected catalog, English and the original input. The English source is the unique key. Retain old Chinese aliases for previously stored events. Use the selected locale for UI and service requests. A new profile defaults to `en` even on a Chinese device. Check for missing keys as well as empty entries. Compare with the parent revision to distinguish old omissions from regressions. Require translations for new launcher strings in every supported language.
5. Check long Russian, Spanish, and Portuguese strings in the affected narrow and wide layouts.
6. Keep the same translatable XML keys and format arguments in all five resource directories. Preserve positional arguments such as `%1$s`. Update locale tests with new required feature keys. Adding a language requires changing the supported locale type, resolver, assets, and tests together.

## Updating the launcher catalog

Export the existing compressed catalog, edit the JSON rows under the ignored build directory and pack the result. Each row needs `en`, `zh`, `ru`, `es` and `pt`. Set `template` to true only for runtime messages that arrive after interpolation. Keep field names stable when the word order changes. Run the validator again and review the compressed asset diff.

```powershell
python scripts/build/launcher_strings.py --export build/launcher-strings.json
python scripts/build/launcher_strings.py --pack build/launcher-strings.json
python scripts/build/launcher_strings.py
```

## Required checks

For Android changes, run `python scripts/build/launcher_strings.py` and compare the XML keys and format arguments across all five locales. Review the changed translations for meaning and layout.

For website changes, run `node scripts/website/build.mjs build/site` and `node scripts/website/check.mjs build/site`. Check the English and Simplified Chinese versions of the changed pages, including any strings selected at runtime.

Do not accept a Chinese source string silently appearing in another locale when the feature has a user-visible translation requirement.

## Completion report

List changed keys, placeholder checks, layout checks and any intentional fallback. Report all five locale results for Android changes and both languages for website changes.
