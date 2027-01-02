using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

// Matches sdl_touch::Phase. Invalid is also the default for a missing contact.
internal enum TouchPhase { Invalid, Pressed, Moved, Released }

internal static class MobileTouchInput
{
    [StructLayout(LayoutKind.Sequential)]
    private struct Sample
    {
        internal int Id;
        internal TouchPhase Phase;
        internal Vector2 Normalized;
    }

    [DllImport("main", EntryPoint = "tml_pocket_sdl_contacts")]
    private static extern int ReadContacts([Out] Sample[] data, int capacity, out uint generation);
    [DllImport("main", EntryPoint = "tml_pocket_sdl_motion")]
    private static extern int ReadMotion(int id, out float x, out float y);
    [DllImport("main", EntryPoint = "tml_pocket_clear_sdl_contacts")]
    private static extern void ClearContacts();
    [DllImport("main", EntryPoint = "tml_pocket_stop_sdl_contacts")]
    private static extern void StopContacts();

    private static readonly Sample[] samples = new Sample[32];
    private static readonly List<MobileTouchContact> contacts = new(8);
    private static readonly HashSet<int> present = new(), keyboardFingers = new();
    private static readonly SingleTouchMouse tapMouse = new();
    private static uint generation;
    private static bool tapMouseEnabled, suppressMouseUntilRelease;
    internal static bool UsingTouch => !UsingKeyboardMouse && !PlayerInput.UsingGamepad;
    internal static bool HasRawContacts { get; private set; }
    internal static bool UsingKeyboardMouse { get; private set; }
    internal static Vector2 Bounds => new(Math.Max(1, PlayerInput.RealScreenWidth), Math.Max(1, PlayerInput.RealScreenHeight));

    // UI hit tests share one snapshot per PlayerInput pass, including the original down point.
    internal static List<MobileTouchContact> GetState() => contacts;

    internal static bool TryGetAimMotion(int id, out Vector2 position)
    {
        if (ReadMotion(id, out float x, out float y) != 0) {
            position = new Vector2(x, y) * Bounds;
            return true;
        }
        position = default;
        return false;
    }

    internal static void Unload()
    {
        StopContacts();
        MobileTrackpad.Reset();
        ResetState();
    }

    internal static void Reset()
    {
        ClearContacts();
        MobileTrackpad.Reset();
        ResetState();
    }

    internal static void SyncCursorSwitch()
    {
        // The native touch patch queries the live PointerDeviceActive callback.
    }

    private static void ResetState()
    {
        InventoryRightDown = false;
        tapMouseEnabled = suppressMouseUntilRelease = HasRawContacts = false;
        tapMouse.Reset();
        MobileDirectPointer.Reset();
        MobileJoystickInput.ResetTouchpad();
        contacts.Clear();
        present.Clear();
        keyboardFingers.Clear();
        InputDeviceHud.ResetContacts();
        MobileKeyboardButton.Clear();
        MobilePerformanceHud.ClearBounds();
        UsingKeyboardMouse = false;
    }

    // Called once by the mouse bridge, before the game or any mod reads
    // Mouse.GetState. SDL event callbacks never run game code on the UI thread.
    internal static (bool UseHardware, (Vector2 Position, bool Pressed)? Touch) SamplePointer(bool hardware)
    {
        if (!Main.hasFocus) {
            bool held = MobileDirectPointer.Held;
            Reset();
            return (false, held ? (TouchPointerOwner.CancelPoint, false) : null);
        }
        int count = ReadContacts(samples, samples.Length, out uint epoch);
        if (count < 0) throw new InvalidOperationException("SDL3 touch event watch could not be installed.");
        if (generation != epoch) {
            generation = epoch;
            bool held = MobileDirectPointer.Held;
            ResetState();
            // Android ACTION_CANCEL clears the native queue. A release at the
            // last button position would otherwise activate that button.
            if (held && count == 0) return (false, (TouchPointerOwner.CancelPoint, false));
        }
        present.Clear();
        contacts.Clear();
        InputDeviceHud.CapturedThisSample = false;
        HasRawContacts = count != 0;
        // Finish a captured gesture, including its UP, before handing over the single game pointer.
        // Never infer the device from Keyboard.GetState or Mouse.GetState after virtual input was merged.
        bool useHardware = SelectHardware(hardware, HasRawContacts);
        if (useHardware) {
            if (!UsingKeyboardMouse) {
                tapMouse.Reset();
                suppressMouseUntilRelease = tapMouseEnabled = false;
                MobileDirectPointer.Reset();
                MobileTrackpad.Reset();
                InputDeviceHud.ResetContacts();
                MobileMouseButtons.Reset();
            }
            UsingKeyboardMouse = true;
            return (true, null);
        }
        UsingKeyboardMouse = false;
        return (false, SampleTouch(count));
    }

    internal static bool SelectHardware(bool hardware, bool hasContacts) => hardware && !hasContacts;

    internal static bool InventoryRightDown { get; private set; }

    internal static Vector2? ConsumeRightClick()
    {
        var map = MobileJoystickInput.ConsumeMapRightClick();
        var trackpad = MobileTrackpad.ConsumeRightPulse() ? new Vector2?(MobileTrackpad.ScreenPosition) : null;
        var inventory = MobileControlsSession.TryGet<MobileInventorySystem>(out var bag)
            ? bag.ConsumeDoubleTapRight() : null;
        var right = MobileDirectPointer.RightPointer ?? inventory;
        InventoryRightDown = !map.HasValue && !trackpad.HasValue && right.HasValue;
        return map ?? trackpad ?? right;
    }

    private static (Vector2 Position, bool Pressed)? SampleTouch(int count)
    {
        ConfigureTapMouse(MobileDirectPointer.WantsTapMouse);
        if (tapMouseEnabled) SyncTapMousePage();
        var size = Bounds;
        for (int i = 0; i < count; i++) {
            var sample = samples[i];
            var normalized = sample.Normalized;
            Vector2 raw = normalized * size;
            var point = new Vector2(MathF.Round(raw.X), MathF.Round(raw.Y));
            int id = sample.Id;
            var phase = sample.Phase;
            if (phase != TouchPhase.Invalid) present.Add(id);
            if (InputDeviceHud.Consume(id, phase, normalized)) continue;
            if (phase == TouchPhase.Pressed && MobileKeyboardButton.Hit(normalized)
                && keyboardFingers.Add(id)) MobileTextInputSystem.ShowKeyboard();
            if (keyboardFingers.Contains(id)) continue;
            if (MobilePerformanceHud.Drag.Consume(id, phase, normalized, MobilePerformanceHud.CanGrab)) continue;
            var touch = new MobileTouchContact(id, point, phase);
            contacts.Add(touch);
            if (tapMouseEnabled && !MobileTrackpad.IsSuppressed(id)) {
                bool reserved = phase == TouchPhase.Pressed
                    && MobileJoystickInput.PointerRoute(touch) is TouchPointerRoute.Control or TouchPointerRoute.Reserved;
                tapMouse.Record(id, phase, point, reserved);
            }
        }
        InputDeviceHud.FinishSample(present);
        if (MobilePerformanceHud.Drag.Finger is int owner && !present.Contains(owner)) MobilePerformanceHud.Drag.End();
        if (keyboardFingers.Count != 0) keyboardFingers.IntersectWith(present);

        if (MobileTrackpad.ShouldHandlePointer)
            return MobileTrackpad.Sample(contacts);
        if (MobileTrackpad.Enabled)
            MobileTrackpad.ClearGesture();
        if (!MobileTrackpad.Enabled && MobileTrackpad.HandleSwitchingContacts(contacts)) {
            MobileDirectPointer.Reset();
            return (MobileTrackpad.ScreenPosition, false);
        }
        return MobileDirectPointer.Sample();
    }

    private static void SyncTapMousePage() => tapMouse.SetMenuPage(Main.gameMenu ? Main.menuMode : null,
        Main.gameMenu && Main.menuMode == 888 ? Main.MenuUI?.CurrentState : Main.inFancyUI ? Main.InGameUI?.CurrentState : null);

    private static void ConfigureTapMouse(bool enabled)
    {
        if (enabled == tapMouseEnabled) return;
        tapMouse.Reset(new Vector2(PlayerInput.MouseInfo.X, PlayerInput.MouseInfo.Y));
        tapMouseEnabled = enabled;
    }

    internal static (Vector2 Position, bool Pressed)? SampleTapMouse(bool enabled)
    {
        ConfigureTapMouse(enabled);
        if (!enabled) return null;
        SyncTapMousePage();
        bool retain = (Main.gameMenu || Main.inFancyUI) && !PlayerInput.UsingGamepad;
        bool title = retain && Main.gameMenu && Main.menuMode == 0
            && !MobileTitleSettingsSystem.Active && !MobileTitleEditor.Active;
        return tapMouse.Sample(retain, title ? MobileTitleSystem.CompletedDraws : null);
    }

    internal static bool ReadUiPointer(ref int id, ref Vector2 position, out bool cancelled, Func<Vector2, bool> acceptsPress = null)
    {
        cancelled = !Main.hasFocus;
        if (cancelled) { id = -1; return false; }
        var touches = GetState();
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
            if (touch.State != TouchPhase.Pressed) continue;
            if (acceptsPress != null && !acceptsPress(touch.Position)) continue;
            id = touch.Id;
            captured = true;
            break;
        }
        if (captured) {
            foreach (var touch in touches) {
                if (touch.Id != id) continue;
                position = touch.Position;
                bool down = touch.State is TouchPhase.Pressed or TouchPhase.Moved;
                cancelled = touch.State == TouchPhase.Invalid;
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
