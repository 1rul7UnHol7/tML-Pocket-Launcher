# Touch and mouse ownership

The direct touch path shares Terraria's native mouse with ordinary mod UI. The native contact queue, title-menu pacing and explicit inventory transfers have separate responsibilities.

## Decision

Use the existing SDL-to-mouse bridge for ordinary UI. A mod that accepts a desktop mouse should receive a pointer without registration, a known panel type or a launcher-generated click callback. Keep the engine responsible for hover, focus, double-click timing, dragging, event bubbling and consumption.

One finger can move the player while another clicks a window. This requires two independent outputs from the same contact sample. The UI gets one mouse. Gameplay gets movement, aim, use and interaction intents. Blocking an attack changes gameplay intent only.

~~~mermaid
flowchart TD
    A[SDL contacts] --> B[Sample once per input pass]
    B --> C[Resolve ownership per finger]
    C --> D[PE controls and inventory gestures]
    C --> E[Default pointer]
    F[Physical mouse] --> G[Select pointer source]
    E --> G
    G --> H[Publish current and previous mouse state once]
    H --> I[Terraria and mod UI]
    I --> J[UI capture and consumption]
    C --> K[Pending world actions]
    J --> L[Allow or suppress world actions]
    K --> L
    D --> L
    L --> M[Player controls and scoped weapon input]
~~~

## Input sequence

1. The native queue in `android/native/src/sdl/touch_controls.hpp` preserves down and up across polls. `MobileTouchInput.SamplePointer` samples it once at the input boundary. `TouchPointerOwner` picks one eligible contact and remembers the fingers that started over UI.
2. `Game/Touch/TouchInputPatch.cs` publishes the mouse to Terraria and FNA. A standard widget can read it without identifying itself to the launcher.
3. `MobileJoystickInput.ReadTouchContacts` excludes UI contacts from gameplay gestures. `MobileWorldInteraction` rejects world attempts from a captured pointer, including the release sample. Aim-only filtering cannot revoke a captured UI button.
4. `MobileMouseButtons.WorldMouseScope` gives weapon callbacks a temporary view of combat input. World simulation masks a captured UI click, including trigger edges. Disposal restores the incoming mouse state even on exceptions.
5. `MobileControlsSession.UpdateModUI` observes new native mouse claims. A claim can retain the drag even for an unknown widget. It cannot retroactively undo a world action that ran before the widget.

## Ownership rules

| Boundary | Responsibility |
| --- | --- |
| Native contacts and `MobileTouchInput` | Sample once, preserve contact IDs, cancellation and the original down point. Use the existing native edge queue. |
| `MobileDirectPointer` and control hit tests | At down, reserve visible launcher controls and PE gestures in actual draw order. The first remaining finger drives the default mouse. Keep its identity through up or cancel. |
| `TouchInputPatch` | Publish the selected source through the existing bridge. Repeated reads observe the same sample. Update previous state once per input pass. Keep native mouse, gamepad and menu behavior. |
| `MobileJoystickInput`, `MobileWorldInteraction` and `MobileJoystickPlayer` | Derive world actions from eligible contacts. Reject UI-owned use, tile interaction and aim changes. Keep independent stick movement. |
| `MobileMouseButtons` | Compose explicit virtual buttons centrally. Restrict any weapon compatibility override to the world callback and restore it on all exits. Keep UI callbacks on the canonical pointer. |
| `MobileExternalUiSystem` and rendering | Report visible bounds, stacking and placement. Never require a known panel for mouse delivery. |

### Event order

1. Use the last completed layout to reserve foreground controls. A visible popup above a control wins the overlap. A movement finger never becomes a click when it slides into a window. A second unclaimed finger cannot inherit a held mouse after the first lifts.
2. Publish the pointer before UI polling. Use the same current and previous samples for raw mouse, `PlayerInput.MouseInfo`, triggers and Terraria's initial mouse fields. Respect any subsequent consumption by Terraria or a widget. Never re-arm a consumed press in another callback or draw.
3. Treat a possible world press as pending. Suppress it immediately for a known UI hit. Otherwise respect the engine's mouse ownership and blocking flags at the actual use boundary. Capture a UI claim through release, including drags outside the initial bounds. No world action may be replayed after the window closes.
4. Some world checks can precede a mod's first UI callback. Verify hook order against the supported build. A late claim cannot undo an item use. For this case use last-frame geometry or a framework-level hit test before the irreversible action. A custom renderer that exposes neither geometry nor consumption needs an explicit compatibility test. Never delay all world input waiting for a draw.
5. On cancellation, focus loss, input generation change, world unload or page replacement, clear ownership and pending actions. Release a published hold without activating a new target. Resume hardware input without inheriting synthetic buttons.

### PE item gestures

An exposed PE item slot reserves its finger at press using the last visible slot bounds. The inventory tracks that contact through release or cancellation. A drag commits through Terraria's item slot rules once on release. Publishing a simultaneous default mouse press would allow a later UI claim to remove that finger from the inventory. A second finger on the pad cannot replace the drop position. Foreground panels, native inventory slots and ordinary UI keep their mouse input.

### Coordinate contract

Keep current and previous positions in render pixels. For example, a touch at (1340, 242) on a 2400 by 1080 surface maps to approximately (893, 161) on a full 1600 by 720 render target. Account for viewport offsets if present. FNA raw mouse and Terraria UI coordinates are different representations of this point.

Use Terraria's UI projection once for standard layers. For a panel repositioned by the launcher, undo only its additional draw transform before native hit testing. Apply the same inverse to both samples. Use the actual draw matrix for a custom viewport. Restore coordinates on exit, preserving button consumption. A layout adapter must never generate a press.

## Layout touchpad

The touchpad and its visibility button appear by default, including in inventory and shops. The button hides only the pad and cancels its gesture. Press it again to restore the pad. This choice lasts for the session. Global control visibility and explicit layout overrides still apply.

Automatic placement reserves the inventory panels, existing controls and the bottom shortcut strip even with the bag closed. When scaling the UI would cover a saved unrotated pad, the layout moves it below the panels and shortens it if necessary, without rewriting its coordinates. The editor saves generated controls as editable entries and remembers deletions.

The touchpad uses relative motion. Only fingers captured by the same pad participate. A movement stick, a direct screen touch and a second pad cannot supply the second finger. A direct pointer takes priority over the pad.

Cursor speed scales with the distance traveled per second as a fraction of the shorter viewport dimension. The gain rises smoothly from 1.25× for fine movement to 2.8× for fast swipes. The user's cursor sensitivity multiplies this gain. The wheel and aim stick keep their own response curves.

| Gesture on the pad | Mouse at the current cursor |
| --- | --- |
| Slide one finger | Move without pressing |
| Tap once | Left click |
| Hold one finger for 400 ms, or slide within 280 ms of a tap | Left drag |
| Tap with two fingers | Right click without a preceding left press |
| Slide two fingers vertically before the hold threshold | Scroll by the midpoint displacement |
| Hold two fingers still for 400 ms and slide | Right drag |
| Add a second finger after a left drag has started | Hold both buttons and release each with its own finger |

Two-finger taps fire on the first lift. The remaining contact cannot start a new tap. Movement beyond the tolerance cancels a pending tap even if the fingers move in opposite directions.

On left press, the cursor checks the visible layout using the same stacking order as direct touch. Virtual buttons, sticks, hotbar slots and minimap buttons receive a single control contact through release or cancellation. A tap releases on the next input frame. The physical pad fingers stay out of the control pass. Dragging across a control cannot transfer a mouse press to it, and a captured control cannot send a second click to the world.

Other left clicks and right clicks use `MobileMouseButtons.Apply`. The aim stick retains its separate world alternate-use mode. Ordinary screen taps have no pad recognition delay.

## Compatibility boundary

The PE inventory registers drop targets after content loads. A drag from a PE cell uses one target on release. A native mod slot keeps its own mouse press. When that press puts an item on an empty cursor, only the same contact can finish the transfer into a visible, compatible bag cell. Cancellation, a replaced cursor item, or an occupied incompatible cell leaves the native cursor alone.

Reforge layout adapters register the actual UI state and panel types. Placement runs before native input. The PE reforge slot is hidden only while the registered panel is attached to the current state. Closing the panel or using the default menu restores the PE layout.

Fargo's Mutant Mod can intercept the Goblin Tinkerer dialogue before Terraria opens its reforge menu. Its active AutoReforgeUI reserves the right page. The panel and its separate item slot move together, leaving space for savings above the panel. Bag drops use the slot's native HandleItem method so Fargo retains ownership of item validation, prefix choices and automatic reforging.

The HEROsMod toolbar opens its own UIKit prefix window independently of the Goblin Tinkerer. Its default position follows the same top-right anchor as AutoReroll and the PE reforge panel. A saved window layout or a manual drag takes precedence. The visible window reserves the right inventory page and accepts whole bag stacks through its functional slot's own click event. Closing it restores the previous page.

`MobileModPopupTouch` retains scoped input for explicit inventory transfers, dialogue and editor previews. Its coordinate types are used by the pinned InnoVault and SilkyUI adapters. Ordinary clicks never enter a per-panel queue. Standard scrollbars use the engine mouse. Magic Storage has its own scroll integration.

## Regression checks

The managed UI fixture exercises Terraria's `UserInterface` and a synthetic button. It supplies the mouse fields normally populated by the FNA bridge. It does not load a Workshop mod or establish device parity.

| Test owner | Required evidence |
| --- | --- |
| `scripts/checks/ControlLayers` | Stick plus tap, drag outside a window, fast tap, cancellation, missing owner, held finger handoff, pad tap, drag, scroll, chord release order and hardware selection. |
| `scripts/checks/InventoryEquipment` | PE and native mod slot transfers in both directions, swap, rejection, cancellation, a late UI claim, simultaneous pad input, panel visibility and reforge geometry across UI scales. |
| `scripts/checks/ModCompatibility` | One native down, up and click under repeated UI updates in each aim mode at 100%, 125% and 150%. Check polling state and blocked world use. |
| `scripts/checks/ExternalUiTransform` | Default and changed UI scales, a translated panel, pixel layers and current/previous coordinates at edges. |
| Release device (manual) | Compare touch and mouse on the same close button, text focus and drag in two independent UI frameworks. Check PE inventory, menus and world use separately. Capture coordinates and observed effects. |
