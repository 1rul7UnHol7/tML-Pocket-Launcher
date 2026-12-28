---
name: managed-game-patch-compatibility
description: Review managed tModLoader hosting, MonoMod patches, gameplay adapters, and version compatibility in tML Pocket Launcher. Use for C# patch, bootstrap, hook, game-thread, save integration, or tML version changes.
---

# Managed game and patch compatibility

Keep launcher-owned adapters compatible with the selected precompiled tModLoader release while preserving the boundary around external upstream sources.

## Scope

- `managed/MobileLauncher.Bootstrap/`
- `managed/MobileLauncher.Host/`
- `managed/MobileLauncher.Gameplay/`
- `managed/MobileLauncher.Stores/`, `managed/MobileLauncher.SaveCore/` and `managed/MobileLauncher.Saves/`
- `managed/Directory.Build.props`
- `external/tML-Pocket-Patches/`
- `scripts/checks/ControlLayers/`

## Workflow

1. Read [C# ownership](../project-source-placement/SKILL.md) and inspect both Git worktrees. For patch work read `external/tML-Pocket-Patches/AGENTS.md` and its assembly placement skill. Identify the target tModLoader versions, assembly MVID checks, managed reference source, and patch initialization order.
2. Confirm required adapters initialize once per game process and detach on unload or failure.
3. Check game-thread access, hook signatures, reflection names, input state, rendering callbacks, and CoreCLR startup together.
4. Preserve client fallback behavior for unsupported versions. Do not broaden compatibility by removing a version guard.
5. Keep external source layout and license text intact. Do not compile tModLoader or Terraria source into the launcher.
6. Check that optional patches retain their documented defaults and that patch state cannot leave a partially modified installation.

## Touch layouts and texture changes

All touch layouts share mobile interaction rules. Use this checklist for controls, inventory, hotbar, crafting, HUD placement, the editor and launcher previews.

1. Trace input from contact capture through hit testing and action dispatch. Keep aim and use, aim only, the optional right-click cycle, item categories, smart cursor, interaction priority and potion gestures independent of artwork. Keep keyboard, mouse and gamepad ownership rules intact.
2. Use the same mobile grid for drawing and picking inventory, equipment, accessories, coins, ammunition, containers, shops and recipes. Keep vertical hotbar slots aligned with the bag. Preserve drag thresholds, tap and hold handling, visibility actions, split controls and recipe scrolling across themes.
3. Choose geometry from the layout mode, explicit placement, viewport, padding and saved scale. Keep simple mode, horizontal hotbars, per-slot overrides, free controls and imported shapes editable. When converting automatic positions into editable controls, preserve both centers and radii.
4. Limit texture availability, theme names, pack IDs and sprite choices to artwork, labels and asset fallback. A missing texture or a theme switch must leave touch geometry and input behavior unchanged. Check both the managed runtime and Android preview for hidden theme checks. A pack may supply its own actions or positions through the profile.
5. Update Android preview calculations and managed hit tests in the same change. Run ControlLayers against the three classic layouts and all bundled automatic profiles under every texture source. Include narrow and wide screens, an edited layout, and an explicit horizontal bar. Capture the PE reference once per viewport before switching themes. Compare coordinates, radii, hotbar slots and hit results against that fixed reference. Include maximum scale when testing the transition to free editing.
6. Run InventoryEquipment, GameplayInput and ExternalUiTransform. Keep Android preview cases in ControlPackStyleTest. Check that a theme switch and a save/reload preserve user overrides and optional right-click settings. Report device testing separately from simulated input.
7. Default to PE for the Android edition and PC for GOG and Steam. Resolve the edition from the selected game, never from texture availability or account status. Keep launcher previews and runtime defaults aligned. Cover listing before installation, first launch, switching editions in one instance, legacy defaults and explicit overrides in ControlPackStyleTest.
8. Sweep the UI slider from 50% to 100% and back on the same layout. Check saved defaults from another resolution, manual overrides, toolbar and overlay map hit targets, and hotbar-to-inventory alignment. Keep factory presets responsive until the player edits them. Never persist transient map controls in an editor snapshot.
9. Compare the actual artwork before and after saving a default control. A generated ID alone does not indicate a custom skin. Verify the default grapple retains its fixed pad and moving knob on every theme. Keep full hit targets for the bag and settings icons, including after saving or switching themes. Check the closed and expanded radial menu in the packaged drawings as well as the previews.

10. Keep shared automatic slots, anchors, dimensions, toolbar order, touchpad limits and default faces in `shared/controls/control-layout.json`. Both the gameplay assembly and Android resources package this file. Use `MobileControlRenderer` in the HUD and editor, `RadialLayout` for selection and drawing, and `visibleControls` with `controlBounds` for both Android previews. Avoid thumbnail-only scaling. Keep both consumers aligned with `scripts/checks/ControlLayers/Fixtures/control-bounds.json` and verify the resource in the release APK.

## Required checks

```powershell
.\scripts\checks\verify.ps1
```

Run the following command to reproduce the release build with shared launcher properties. The patch project also supplies its own fallback framework when built directly.

```powershell
$props = (Resolve-Path managed/Directory.Build.props).Path
dotnet build MobileLauncher.slnx -c Release "-p:DirectoryBuildPropsPath=$props"
```

Run focused regression projects under `scripts/checks` and the external patch tests when their inputs are available. Report missing precompiled game references separately from code failures.

## Completion report

Report supported tModLoader versions, hook and lifecycle checks, managed build and regression results, and behavior on unsupported versions.
