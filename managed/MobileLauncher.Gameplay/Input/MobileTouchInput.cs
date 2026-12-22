using System;
using System.Collections.Generic;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Threading;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input.Touch;
using Microsoft.Xna.Framework.Input;
using MonoMod.RuntimeDetour;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

// SDL can deliver both edges between FNA's state polls. Keep the press until
// a mobile UI consumer samples it, then deliver its release on the next sample.
internal static class MobileTouchInput
{
    private delegate void TouchEvent(int id, TouchLocationState state, float x, float y, float dx, float dy);
    private delegate void TouchEventHook(TouchEvent orig, int id, TouchLocationState state, float x, float y, float dx, float dy);
    private static Hook eventHook, updateHook;
    private static readonly object Sync = new();
    private static readonly SingleTouchMouse tapMouse = new();
    private static bool tapMouseEnabled;
    private static Terraria.UI.UIState sampledPage;
    private static bool rawPageDown;
    private static MobileModPopupTouch.Sample? pagePointer;

    internal static MobileModPopupTouch.Sample? PointerForPage(Terraria.UI.UIState page) =>
        page != null && ReferenceEquals(sampledPage, page) ? pagePointer : null;
    private static readonly TouchEdgeBuffer edges = new();
    private static readonly Dictionary<int, Vector2> latestMotion = new();
    // Cover one missing state poll for a finger whose SDL event stream is still down.
    // Never revive released fingers, or keep missing contacts alive indefinitely.
    private static readonly HashSet<int> missedPoll = new();
    private static void BridgeMissingContacts()
    {
        if (!Main.hasFocus || Main.gameMenu || Main.playerInventory || Main.inFancyUI || contactIds.Count == 0) { missedPoll.Clear(); return; }
        lock (Sync) {
            foreach (int id in contactIds.Keys) {
                if (scratchContacts.ContainsKey(id) || edges.Contains(id)
                    || !latestMotion.TryGetValue(id, out var position)) { missedPoll.Remove(id); continue; }
                if (missedPoll.Add(id)) scratchContacts[id] = new(id, TouchLocationState.Moved, position);
            }
        }
    }
    // The world may aim at the latest motion, but a button must see the original press.
    private static readonly Dictionary<int, Vector2> uiPresses = new();
    internal static Vector2 UiPress(TouchLocation touch) => uiPresses.TryGetValue(touch.Id, out var start) ? start : touch.Position;

    // The update thread assigns logical IDs. Read movement for an existing owner
    // without consuming the next input edge or assigning a reused SDL finger to it.
    internal static bool TryGetAimMotion(int logicalId, out Vector2 position)
    {
        lock (Sync) {
            foreach (var contact in contactIds) {
                if (contact.Value == logicalId && !edges.Contains(contact.Key)
                    && latestMotion.TryGetValue(contact.Key, out var raw)) {
                    position = MobileJoystickInput.ScaleTouchPosition(raw);
                    return true;
                }
            }
        }
        position = default;
        return false;
    }
    private static readonly Dictionary<int, TouchLocation> scratchEdges = new();
    private static readonly HashSet<int> queuedIds = new();
    private static readonly Dictionary<int, TouchLocation> scratchContacts = new();
    private static readonly List<TouchLocation> scratchResult = new(8);
    private static readonly HashSet<int> scratchPresent = new();
    private static readonly List<int> scratchStaleIds = new(8);
    private static readonly TouchCollection emptyTouches = new(Array.Empty<TouchLocation>());
    private static readonly TouchLocation[][] pooledTouchArrays = new TouchLocation[17][];
    [DllImport("main", EntryPoint = "tml_pocket_hardware_input_active")]
    private static extern int HardwareInputActive();
    private static bool hasHardwareInputBridge = true;
    private static int pendingEdges;
    private static TouchCollection cached;
    private static bool sampled;
    private static readonly Dictionary<int, int> contactIds = new();
    private static int nextContactId;
    internal static bool UsingTouch { get; private set; }
    internal static bool HasRawContacts { get; private set; }
    internal static bool UsingKeyboardMouse { get; private set; }
    private static bool suppressMouseUntilRelease;
    private static int? hudFingerThisSample;
    private static readonly HashSet<int> keyboardFingers = new(), capturedKeyboardSample = new();
    private static Vector2 Normalized(Vector2 p) => p / new Vector2(Math.Max(1, TouchPanel.DisplayWidth), Math.Max(1, TouchPanel.DisplayHeight));

    internal static void Load()
    {
        var flags = BindingFlags.NonPublic | BindingFlags.Static;
        var onEvent = typeof(TouchPanel).GetMethod("INTERNAL_onTouchEvent", flags);
        var update = typeof(TouchPanel).GetMethod("Update", flags);
        if (onEvent == null || update == null) return;
        eventHook = new Hook(onEvent, (TouchEventHook)OnTouch);
        updateHook = new Hook(update, (Action<Action>)(orig => {
            orig();
            sampled = false;
        }));
        AppContext.SetData("MobileLauncher.KeyboardFinger", (Func<int, bool>)(id => {
            GetState();
            return capturedKeyboardSample.Contains(id);
        }));
        AppContext.SetData("MobileLauncher.FpsFinger", (Func<int?>)(() => {
            if (!MobilePerformanceHud.CanGrab) return null;
            GetState();
            return hudFingerThisSample;
        }));
    }

    internal static void Unload()
    {
        AppContext.SetData("MobileLauncher.KeyboardFinger", null);
        AppContext.SetData("MobileLauncher.FpsFinger", null);
        MobileTrackpad.Reset();
        updateHook?.Dispose(); eventHook?.Dispose();
        updateHook = eventHook = null;
        Reset();
    }

    internal static void Reset(bool preserveContactIdentities = false)
    {
        lock (Sync) {
            tapMouseEnabled = rawPageDown = false;
            MobileExternalUiSystem.ClearPageGesture();
            sampledPage = null;
            pagePointer = null;
            tapMouse.Reset();
            edges.Clear(); latestMotion.Clear();
            Volatile.Write(ref pendingEdges, 0);
        }
        uiPresses.Clear();
        scratchEdges.Clear(); queuedIds.Clear();
        scratchContacts.Clear(); scratchResult.Clear(); scratchPresent.Clear(); scratchStaleIds.Clear(); missedPoll.Clear();
        // The joystick keeps its previous contact sample across focus loss.
        // Keep held contacts stable and do not recycle their IDs for new presses.
        if (!preserveContactIdentities) {
            contactIds.Clear();
            nextContactId = 0;
        }
        HasRawContacts = false;
        UsingTouch = true;
        fallbackKeyboardMouse = false;
        hardwareMouseSeqReader ??= AppContext.GetData("MobileLauncher.HardwareMouseSeq") as Func<long>;
        if (hardwareMouseSeqReader != null) {
            lastHardwareMouseSeq = hardwareMouseSeqReader();
        }
        SetKeyboardMouseActive(false);
        suppressMouseUntilRelease = false;
        hudFingerThisSample = null;
        keyboardFingers.Clear();
        capturedKeyboardSample.Clear();
        MobileKeyboardButton.Clear();
        InputDeviceHud.ResetContacts();
        MobilePerformanceHud.ClearBounds();
        sampled = false; cached = default;
    }

    private static void OnTouch(TouchEvent orig, int id, TouchLocationState state, float x, float y, float dx, float dy)
    {
        orig(id, state, x, y, dx, dy);
        lock (Sync) {
            // Keep raw subpixel motion separate from UI hit tests and the emulated mouse.
            var raw = new Vector2(x * TouchPanel.DisplayWidth, y * TouchPanel.DisplayHeight);
            if (state is TouchLocationState.Pressed or TouchLocationState.Moved) latestMotion[id] = raw;
            else latestMotion.Remove(id);
            var position = new Vector2(MathF.Round(raw.X), MathF.Round(raw.Y));
            // The first DOWN after closing an Android dialog can precede the
            // next PlayerInput poll. Arm the same menu route before recording it.
            if ((Main.gameMenu || Main.inFancyUI) && Main.hasFocus && state == TouchLocationState.Pressed) {
                ConfigureTapMouse(MobileTrackpad.WantsTapMouse);
            }
            if (tapMouseEnabled && Main.hasFocus) {
                SyncTapMousePage();
                bool reserved = state == TouchLocationState.Pressed &&
                    (InputDeviceHud.Hit(new Vector2(x, y)) || MobileKeyboardButton.Hit(new Vector2(x, y)) ||
                     MobilePerformanceHud.CanGrab && MobilePerformanceHud.Drag.Hit(new Vector2(x, y)) ||
                     MobileJoystickInput.StartsOnDirectControl(new TouchLocation(-1, state, position), checkExistingOwners: false));
                tapMouse.Record(id, state, position, reserved);
            }
            if (state != TouchLocationState.Moved) {
                edges.Record(new TouchLocation(id, state, position));
                Volatile.Write(ref pendingEdges, 1);
            }
        }
    }

    private static void SyncTapMousePage() => tapMouse.SetMenuPage(Main.gameMenu ? Main.menuMode : null,
        Main.gameMenu && Main.menuMode == 888 ? Main.MenuUI?.CurrentState : Main.inFancyUI ? Main.InGameUI?.CurrentState : null);

    private static void ConfigureTapMouse(bool enabled)
    {
        enabled &= eventHook != null;
        if (enabled == tapMouseEnabled) return;
        var mouse = Mouse.GetState();
        tapMouse.Reset(new Vector2(mouse.X, mouse.Y));
        tapMouseEnabled = enabled;
    }

    internal static (Vector2 Position, bool Pressed)? SampleTapMouse(bool enabled)
    {
        var previous = pagePointer;
        sampledPage = null;
        pagePointer = null;
        if (!enabled && !tapMouseEnabled) return null;
        lock (Sync) {
            ConfigureTapMouse(enabled);
            if (!tapMouseEnabled) return null;
            SyncTapMousePage();
            // Keep the event stream authoritative while a finger owns the menu.
            // A hardware mouse or gamepad can take over once queued edges drain.
            bool retainMenuPointer = (Main.gameMenu || Main.inFancyUI) && !PlayerInput.UsingGamepad && HardwareInputActive() == 0;
            bool nativeTitle = retainMenuPointer && Main.gameMenu && Main.menuMode == 0
                && !MobileTitleSettingsSystem.Active && !MobileTitleEditor.Active;
            var ui = Main.gameMenu ? Main.MenuUI : Main.InGameUI;
            bool directPage = retainMenuPointer && MobileJoystickConfig.Instance?.EnableMobileControls == true
                && MobileExternalUiSystem.IsFullScreenModPage(ui);
            if (!directPage || previous == null || !ReferenceEquals(previous.Value.Target, ui.CurrentState)) {
                MobileExternalUiSystem.ClearPageGesture();
                rawPageDown = false;
            } else if (MobileExternalUiSystem.TakePageUp(ui.CurrentState, out var up)) {
                sampledPage = ui.CurrentState;
                pagePointer = up;
                var factor = MobileJoystickInput.ScaleTouchPosition(Vector2.One);
                return (up.Point / Vector2.Max(factor, new Vector2(.001f)), false);
            }
            var sample = tapMouse.Sample(retainMenuPointer, nativeTitle ? MobileTitleSystem.CompletedDraws : null);
            if (retainMenuPointer && sample is { } touch) {
                sampledPage = Main.gameMenu ? Main.MenuUI?.CurrentState : Main.InGameUI?.CurrentState;
                bool wasDown = previous is { } last && ReferenceEquals(last.Target, sampledPage)
                    && last.Phase is MobileModPopupTouch.Phase.Down or MobileModPopupTouch.Phase.Hold;
                if (directPage) { wasDown = rawPageDown; rawPageDown = touch.Pressed; }
                var phase = touch.Pressed ? (wasDown ? MobileModPopupTouch.Phase.Hold : MobileModPopupTouch.Phase.Down)
                    : (wasDown ? MobileModPopupTouch.Phase.Up : MobileModPopupTouch.Phase.Hover);
                pagePointer = new(MobileJoystickInput.ScaleTouchPosition(touch.Position), phase, sampledPage);
                if (directPage) {
                    var filtered = MobileExternalUiSystem.FilterPage(pagePointer.Value);
                    pagePointer = filtered;
                    var factor = MobileJoystickInput.ScaleTouchPosition(Vector2.One);
                    return (filtered.Point / Vector2.Max(factor, new Vector2(.001f)), filtered.Phase is MobileModPopupTouch.Phase.Down or MobileModPopupTouch.Phase.Hold);
                }
            }
            return sample;
        }
    }

    internal static TouchCollection GetState()
    {
        if (eventHook == null) { uiPresses.Clear(); return NormalizeContacts(TouchPanel.GetState()); }
        if (sampled) return cached;
        uiPresses.Clear();

        scratchEdges.Clear();
        queuedIds.Clear();
        if (Volatile.Read(ref pendingEdges) != 0) {
            lock (Sync) {
                edges.Sample(scratchEdges, queuedIds);
                Volatile.Write(ref pendingEdges, edges.Count);
            }
        }

        TouchCollection raw = TouchPanel.GetState();
        if (raw.Count == 0 && contactIds.Count == 0 && scratchEdges.Count == 0) {
            cached = NormalizeContacts(emptyTouches);
            sampled = true;
            return cached;
        }

        scratchContacts.Clear();
        foreach (var touch in raw) scratchContacts[touch.Id] = touch;
        foreach (var edge in scratchEdges.Values) {
            if (edge.State != TouchLocationState.Pressed) {
                scratchContacts[edge.Id] = edge;
                continue;
            }
            // SDL can reuse the same finger ID immediately after a short tap. Give each
            // real down edge a distinct logical contact even on adjacent state samples.
            contactIds.Remove(edge.Id);
            if (Main.playerInventory) {
                scratchContacts[edge.Id] = new(edge.Id, TouchLocationState.Pressed, edge.Position);
            } else {
                // Controls need the original hit-test position, and telescope
                // gestures measure drag slop from that same down edge.
                bool startsOnHud = InputDeviceHud.Hit(Normalized(edge.Position)) || MobilePerformanceHud.CanGrab && MobilePerformanceHud.Drag.Hit(Normalized(edge.Position));
                var position = edge.Position;
                // A newer finger can already own this raw ID in the FNA poll.
                if (!queuedIds.Contains(edge.Id) && !startsOnHud && !MobileTrackpad.Enabled && !StargazingTouch.Active && !MobileJoystickInput.AimRightClickMode && !MobileJoystickInput.AimOnlyWorld
                    && scratchContacts.TryGetValue(edge.Id, out var touch)
                    && touch.State is TouchLocationState.Pressed or TouchLocationState.Moved
                    && touch.Position != edge.Position
                    && !MobileExternalUiSystem.HitsModPopup(MobileJoystickInput.ScaleTouchPosition(edge.Position))
                    && !MobileJoystickInput.StartsOnDirectControl(new TouchLocation(-1, TouchLocationState.Pressed, edge.Position), checkExistingOwners: false)) {
                    position = touch.Position;
                }
                scratchContacts[edge.Id] = new(edge.Id, TouchLocationState.Pressed, position);
            }
        }

        BridgeMissingContacts();
        cached = NormalizeContactsFromDictionary(scratchContacts);
        sampled = true;
        return cached;
    }

    // SDL finger IDs are signed 64-bit values; launchers can truncate them to
    // negative ints. UI consumers reserve negative IDs for mouse/no contact.
    private static TouchCollection NormalizeContacts(TouchCollection touches)
    {
        InputDeviceHud.CapturedThisSample = false;
        scratchResult.Clear();
        scratchPresent.Clear();
        hudFingerThisSample = null;
        capturedKeyboardSample.Clear();
        foreach (var touch in touches) {
            ProcessContact(touch);
        }
        return FinalizeNormalizedContacts();
    }

    private static TouchCollection NormalizeContactsFromDictionary(Dictionary<int, TouchLocation> contacts)
    {
        InputDeviceHud.CapturedThisSample = false;
        scratchResult.Clear();
        scratchPresent.Clear();
        hudFingerThisSample = null;
        capturedKeyboardSample.Clear();
        foreach (var touch in contacts.Values) {
            ProcessContact(touch);
        }
        return FinalizeNormalizedContacts();
    }

    private static void ProcessContact(TouchLocation touch)
    {
        if (touch.State == TouchLocationState.Invalid) return;
        scratchPresent.Add(touch.Id);
        if (InputDeviceHud.Consume(touch.Id, touch.State, Normalized(touch.Position))) {
            capturedKeyboardSample.Add(touch.Id);
            return;
        }
        if (touch.State == TouchLocationState.Pressed && Main.hasFocus && MobileKeyboardButton.Hit(Normalized(touch.Position))
            && keyboardFingers.Add(touch.Id)) MobileTextInputSystem.ShowKeyboard();
        if (keyboardFingers.Contains(touch.Id)) {
            capturedKeyboardSample.Add(touch.Id);
            if (touch.State == TouchLocationState.Released) keyboardFingers.Remove(touch.Id);
            return;
        }
        if (MobilePerformanceHud.Drag.Consume(touch.Id, touch.State, Normalized(touch.Position), Main.hasFocus && MobilePerformanceHud.CanGrab)) {
            hudFingerThisSample = touch.Id;
            return;
        }
        if (!contactIds.TryGetValue(touch.Id, out int id)) {
            id = nextContactId = nextContactId == int.MaxValue ? 1 : nextContactId + 1;
            contactIds[touch.Id] = id;
        }
        if (touch.State == TouchLocationState.Pressed && scratchEdges.TryGetValue(touch.Id, out var start))
            uiPresses[id] = start.Position;
        scratchResult.Add(new TouchLocation(id, touch.State, touch.Position));
    }

    private static Func<long> hardwareMouseSeqReader;
    private static Action<bool> setShowMouseCursorCallback;
    private static long lastHardwareMouseSeq;
    private static bool fallbackKeyboardMouse;

    private static bool TryReadHardwareInputActive()
    {
        if (!hasHardwareInputBridge) return false;
        try {
            return HardwareInputActive() != 0;
        }
        catch (Exception ex) when (ex is DllNotFoundException or EntryPointNotFoundException) {
            hasHardwareInputBridge = false;
            return false;
        }
    }

    internal static bool ResolveFallbackKeyboardMouse(
        bool isAndroid,
        bool nativeHwActive,
        bool hasRawContacts,
        bool hasTextReader,
        bool hwMouseSeqChanged,
        bool hasPhysicalKeyDown,
        ref bool fallbackLatch)
    {
        if (hasRawContacts) {
            fallbackLatch = false;
            return false;
        }

        // On Android, GameHostActivity tracks real physical keyboard/mouse devices authoritatively.
        // Do not latch KBM mode from IME scancodes, media keys, or native Mouse.GetState() drift.
        if (isAndroid && !nativeHwActive) {
            fallbackLatch = false;
            return false;
        }

        if (hwMouseSeqChanged) {
            fallbackLatch = true;
        }

        if (!hasTextReader && hasPhysicalKeyDown) {
            fallbackLatch = true;
        }

        return fallbackLatch;
    }

    private static bool ReadFallbackKeyboardMouse(bool nativeHwActive)
    {
        bool isAndroid = OperatingSystem.IsAndroid();
        hardwareMouseSeqReader ??= AppContext.GetData("MobileLauncher.HardwareMouseSeq") as Func<long>;
        bool hwMouseSeqChanged = false;
        if (hardwareMouseSeqReader != null) {
            long seq = hardwareMouseSeqReader();
            if (seq != lastHardwareMouseSeq) {
                lastHardwareMouseSeq = seq;
                hwMouseSeqChanged = true;
            }
        }

        bool hasTextReader = MobileTextInputSystem.HasTextReader;
        bool hasPhysicalKeyDown = !isAndroid && !HasRawContacts && !hasTextReader && MobileKeyboardBindings.HasPhysicalKeyDown();
        return ResolveFallbackKeyboardMouse(
            isAndroid,
            nativeHwActive,
            HasRawContacts,
            hasTextReader,
            hwMouseSeqChanged,
            hasPhysicalKeyDown,
            ref fallbackKeyboardMouse);
    }

    private static TouchCollection FinalizeNormalizedContacts()
    {
        HasRawContacts = scratchPresent.Count > 0;
        InputDeviceHud.FinishSample(scratchPresent);
        if (MobilePerformanceHud.Drag.Finger is int owner && !scratchPresent.Contains(owner)) MobilePerformanceHud.Drag.End();
        if (keyboardFingers.Count > 0) keyboardFingers.IntersectWith(scratchPresent);
        if (contactIds.Count > 0) {
            scratchStaleIds.Clear();
            foreach (int id in contactIds.Keys)
                if (!scratchPresent.Contains(id)) scratchStaleIds.Add(id);
            foreach (int id in scratchStaleIds) { contactIds.Remove(id); missedPoll.Remove(id); }
        }
        bool nativeHwActive = TryReadHardwareInputActive();
        bool keyboardMouse = !PlayerInput.UsingGamepad && Main.hasFocus && (nativeHwActive || ReadFallbackKeyboardMouse(nativeHwActive));
        UsingTouch = !keyboardMouse && !PlayerInput.UsingGamepad;
        SetKeyboardMouseActive(keyboardMouse);
        int count = scratchResult.Count;
        if (count == 0) return emptyTouches;
        TouchLocation[] buffer;
        if (count < pooledTouchArrays.Length) {
            buffer = pooledTouchArrays[count] ??= new TouchLocation[count];
            scratchResult.CopyTo(buffer);
        } else {
            buffer = scratchResult.ToArray();
        }
        return new TouchCollection(buffer);
    }

    internal static void RefreshInputMode()
    {
        if (Main.hasFocus) GetState();
    }

    internal static void SyncCursorSwitch()
    {
        bool forceCursor = MobileJoystickConfig.Instance is { ControlMode: not MobileControlMode.Mobile };
        bool show = forceCursor || UsingKeyboardMouse || InputDeviceHud.MouseVisible || MobileJoystickConfig.Instance?.ShowMouseCursor == true;
        AppContext.SetSwitch("MobileLauncher.ShowMouseCursor", show);
        setShowMouseCursorCallback ??= AppContext.GetData("MobileLauncher.SetShowMouseCursor") as Action<bool>;
        setShowMouseCursorCallback?.Invoke(show);
    }

    private static void SetKeyboardMouseActive(bool active)
    {
        if (UsingKeyboardMouse == active) return;
        UsingKeyboardMouse = active;
        SyncCursorSwitch();
    }

    internal static bool ReadUiPointer(ref int id, ref Vector2 position, out bool cancelled, Func<Vector2, bool> acceptsPress = null)
    {
        cancelled = !Main.hasFocus;
        if (cancelled) { id = -1; return false; }
        TouchCollection touches = GetState();
        if (id < 0 && touches.Count == 0 && InputDeviceHud.ReadPanelPointer(ref position, out bool panelDown))
            return panelDown && (acceptsPress == null || acceptsPress(position));
        if (MobileTrackpad.Enabled && !MobileMenuSystem.UsesDirectEditorTouch && !MobileTitleEditor.Active) {
            id = -1;
            suppressMouseUntilRelease = false;
            return MobileTrackpad.ReadPointer(ref position);
        }
        if (HasRawContacts) suppressMouseUntilRelease = true;
        bool captured = id >= 0;
        if (!captured) foreach (var touch in touches) {
            // A newly opened view must not turn the previous view's held finger into a press.
            // Only the view that captured the down edge may continue tracking moves below.
            if (touch.State != TouchLocationState.Pressed) continue;
            if (acceptsPress != null && !acceptsPress(MobileJoystickInput.ScaleTouchPosition(touch.Position))) continue;
            id = touch.Id;
            captured = true;
            break;
        }
        if (captured) {
            foreach (var touch in touches) {
                if (touch.Id != id) continue;
                int width = TouchPanel.DisplayWidth > 0 ? TouchPanel.DisplayWidth : PlayerInput.RealScreenWidth;
                int height = TouchPanel.DisplayHeight > 0 ? TouchPanel.DisplayHeight : PlayerInput.RealScreenHeight;
                position = new Vector2(touch.Position.X * PlayerInput.RealScreenWidth / Math.Max(1, width),
                    touch.Position.Y * PlayerInput.RealScreenHeight / Math.Max(1, height));
                bool down = touch.State is TouchLocationState.Pressed or TouchLocationState.Moved;
                cancelled = touch.State == TouchLocationState.Invalid;
                if (!down) id = -1;
                return down;
            }
            id = -1;
            cancelled = true;
            return false;
        }
        // Do not turn the launcher's lingering emulated mouse hold into a
        // second UI press after the touch release has already been consumed.
        if (HasRawContacts) return false;
        var mouse = PlayerInput.MouseInfo;
        if (mouse.LeftButton == ButtonState.Released) suppressMouseUntilRelease = false;
        if (suppressMouseUntilRelease) return false;
        position = new Vector2(mouse.X, mouse.Y);
        return mouse.LeftButton == ButtonState.Pressed;
    }

}
