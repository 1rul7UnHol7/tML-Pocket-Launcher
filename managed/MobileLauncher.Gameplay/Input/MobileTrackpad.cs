using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input.Touch;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

internal static class MobileTrackpad
{
    private const int NoContact = -1;
    private const int TapMilliseconds = 350;
    private const int DoubleTapMilliseconds = 280;
    private const int HoldMilliseconds = 200;
    private static readonly Dictionary<int, bool> directControls = new();
    private static readonly List<TouchLocation> controlSamples = new();
    private static readonly List<int> expiredContacts = new();
    private static readonly HashSet<int> switchingContacts = new();
    private static readonly List<MobileTouchContact> pinchContacts = new();
    private static Vector2 cursor = new(.5f, .5f);
    private static Vector2 fingerStart, lastFinger;
    private static int fingerId = NoContact;
    private static bool active, moved, dragging, pressed, mapPressEligible, heldPress;
    private static long startedAt, lastTapAt = -DoubleTapMilliseconds - 1;
    private static int pairFirst = NoContact, pairSecond = NoContact;
    private static Vector2 pairFirstStart, pairSecondStart;
    private static long pairStartedAt;
    private static bool pairMoved, pairFirstReleased, pairSecondReleased;
    private static bool rightPulse;
    // A two-finger tap is latched on release until the mouse publisher consumes it, so
    // the click is not lost if the input sample and publish passes are ordered either way.
    internal static bool ConsumeRightPulse()
    {
        bool pulse = rightPulse && Enabled;
        rightPulse = false;
        return pulse;
    }

    // A HUD finger must never become a native mouse press on the panel below it.
    // Keep the mouse parked unless a separate finger is operating the UI.
    private static readonly HashSet<int> pointerControlFingers = new();
    private static bool parkDirectPointer;
    private static int directPointerFinger = NoContact;
    private static readonly HashSet<int> ralControlFingers = new();
    private static int ralPointerFinger = NoContact;
    internal static Vector2 WheelPointer => Enabled || parkDirectPointer && directPointerFinger != NoContact
        ? ScreenPosition : MobileMouseButtons.LastPointer;
    internal static bool Enabled => !MobileTouchInput.UsingKeyboardMouse && MobileJoystickConfig.Instance?.ShowMouseCursor == true;
    private static bool DirectModPage => MobileExternalUiSystem.IsFullScreenModPage(Main.gameMenu ? Main.MenuUI : Main.InGameUI)
        && MobileJoystickConfig.Instance is { EnableMobileControls: true, EnableTouchInput: true };
    internal static bool WantsTapMouse => Main.hasFocus && (Main.gameMenu || Main.inFancyUI)
        && MobileJoystickConfig.Instance is { EnableTouchInput: true } && (!Enabled || DirectModPage)
        && !MobileMenuSystem.UsesDirectEditorTouch && switchingContacts.Count == 0;
    // Read synchronously during this input update, before the next sample mutates the list.
    internal static ReadOnlySpan<TouchLocation> ControlContacts => System.Runtime.InteropServices.CollectionsMarshal.AsSpan(controlSamples);
    internal static IReadOnlyList<MobileTouchContact> PinchContacts => pinchContacts;
    internal static void CancelMapPress() => mapPressEligible = false;
    private static Vector2 Bounds => new(Math.Max(1, TouchPanel.DisplayWidth), Math.Max(1, TouchPanel.DisplayHeight));
    internal static Vector2 ScreenPosition => MobileJoystickInput.ScaleTouchPosition(cursor * (Bounds - Vector2.One));

    private static Vector2 ToTouchPanel(Vector2 screen)
    {
        int dw = TouchPanel.DisplayWidth > 0 ? TouchPanel.DisplayWidth : PlayerInput.RealScreenWidth;
        int dh = TouchPanel.DisplayHeight > 0 ? TouchPanel.DisplayHeight : PlayerInput.RealScreenHeight;
        int rw = Math.Max(1, PlayerInput.RealScreenWidth);
        int rh = Math.Max(1, PlayerInput.RealScreenHeight);
        return new Vector2(screen.X * dw / rw, screen.Y * dh / rh);
    }

    private static (Vector2 Position, bool Pressed)? SampleRalDirect()
    {
        MobileTouchInput.SampleTapMouse(false);
        ClearGesture();
        pointerControlFingers.Clear();
        directPointerFinger = NoContact;
        parkDirectPointer = false;

        if (!Main.hasFocus || MobileTouchInput.UsingKeyboardMouse || PlayerInput.UsingGamepad || MobileMenuSystem.UsesDirectEditorTouch) {
            ralControlFingers.Clear();
            ralPointerFinger = NoContact;
            return null;
        }

        if (MobileJoystickInput.TouchpadActive && MobileJoystickInput.TouchpadPointer is { } padScreen) {
            SetScreenPosition(padScreen);
            return (ToTouchPanel(padScreen), MobileJoystickInput.TouchpadLeft);
        }

        TouchCollection touches = MobileTouchInput.GetState();
        ralControlFingers.RemoveWhere(id => !ContainsContact(touches, id));
        TouchLocation? selected = null;
        foreach (var touch in touches) {
            if (touch.State == TouchLocationState.Pressed && !Main.gameMenu && MobileJoystickInput.StartsOnDirectControl(touch)) {
                ralControlFingers.Add(touch.Id);
            }
            if (ralControlFingers.Contains(touch.Id)) continue;
            if (ralPointerFinger == NoContact && touch.State == TouchLocationState.Pressed) {
                ralPointerFinger = touch.Id;
            }
            if (touch.Id == ralPointerFinger) {
                selected = touch;
            }
        }

        if (selected is { } activeTouch) {
            bool down = activeTouch.State is TouchLocationState.Pressed or TouchLocationState.Moved;
            cursor = Vector2.Clamp(activeTouch.Position / Vector2.Max(Bounds - Vector2.One, Vector2.One), Vector2.Zero, Vector2.One);
            if (!down) ralPointerFinger = NoContact;
            return (activeTouch.Position, down);
        }

        ralPointerFinger = NoContact;
        if (MobileJoystickInput.RalMouseCursor is { } stickScreen) {
            SetScreenPosition(stickScreen);
            return (ToTouchPanel(stickScreen), MobileJoystickInput.RalMouseLeftDown);
        }
        return (cursor * (Bounds - Vector2.One), false);
    }

    internal static void SetScreenPosition(Vector2 position)
    {
        var screen = MobileJoystickInput.ScaleTouchPosition(Bounds - Vector2.One);
        cursor = Vector2.Clamp(position / Vector2.Max(screen, Vector2.One), Vector2.Zero, Vector2.One);
    }

    internal static bool ReadPointer(ref Vector2 position)
    {
        if (MobileJoystickInput.TouchpadActive && MobileJoystickInput.TouchpadPointer is { } pointer) {
            position = pointer;
            return MobileJoystickInput.TouchpadLeft;
        }
        position = ScreenPosition;
        return pressed;
    }

    internal static (Vector2 Position, bool Pressed)? Sample()
    {
        var activeConfig = MobileJoystickConfig.Instance;
        if (activeConfig?.IsPcMode == true) {
            MobileTouchInput.SampleTapMouse(false);
            ClearGesture();
            pointerControlFingers.Clear();
            directPointerFinger = NoContact;
            parkDirectPointer = false;
            ralControlFingers.Clear();
            ralPointerFinger = NoContact;
            return null;
        }
        if (activeConfig?.IsRalMode == true) {
            return SampleRalDirect();
        }
        ralControlFingers.Clear();
        ralPointerFinger = NoContact;

        if (InputDeviceHud.HasTargets || InputDeviceHud.CapturedThisSample) {
            var remaining = MobileTouchInput.GetState();
            if (InputDeviceHud.CapturedThisSample && !MobileTouchInput.UsingKeyboardMouse) {
                if (!Enabled) parkDirectPointer = true;
                if (remaining.Count == 0) {
                    MobileTouchInput.SampleTapMouse(WantsTapMouse);
                    ClearGesture();
                    SetScreenPosition(MobileMouseButtons.LastPointer);
                    return (cursor * (Bounds - Vector2.One), InputDeviceHud.TouchLeftDown);
                }
            }
        }
        if (StargazingTouch.Sample() is { } telescope) {
            MobileTouchInput.SampleTapMouse(false);
            ClearGesture();
            cursor = Vector2.Clamp(telescope.Position / Vector2.Max(Bounds - Vector2.One, Vector2.One), Vector2.Zero, Vector2.One);
            return telescope;
        }
        var directMouse = MobileTouchInput.SampleTapMouse(WantsTapMouse);
        if (DirectModPage) {
            ClearGesture();
            return directMouse;
        }
        if (!Enabled && Main.hasFocus && !MobileMenuSystem.UsesDirectEditorTouch && !Main.gameMenu && !Main.inFancyUI) {
            var directTouches = MobileTouchInput.GetState();
            // Keep the release reserved across repeated polls of the same sample.
            pointerControlFingers.RemoveWhere(id => !ContainsContact(directTouches, id));
            TouchLocation? otherTouch = null;
            foreach (var touch in directTouches) {
                if (touch.State == TouchLocationState.Pressed && MobileJoystickInput.StartsOnDirectControl(touch, pointerControlsOnly: true)) {
                    pointerControlFingers.Add(touch.Id);
                    parkDirectPointer = true;
                }
                if (pointerControlFingers.Contains(touch.Id)) continue;
                if (touch.Id == directPointerFinger || !otherTouch.HasValue && touch.State == TouchLocationState.Pressed
                    && !MobileJoystickInput.StartsOnDirectControl(touch)) otherTouch = touch;
            }
            if (MobileTouchInput.UsingKeyboardMouse || PlayerInput.UsingGamepad) {
                pointerControlFingers.Clear();
                directPointerFinger = NoContact;
                parkDirectPointer = false;
            } else if (pointerControlFingers.Count == 0 && !InputDeviceHud.CapturedThisSample && !InputDeviceHud.MouseVisible) {
                parkDirectPointer = false;
            }
            if (parkDirectPointer && otherTouch is { } other) {
                if (InputDeviceHud.CapturedThisSample || pointerControlFingers.Count != 0 || other.Id == directPointerFinger) {
                    // Keep the UI finger independent of the wheel finger.
                    directPointerFinger = other.Id;
                    SetScreenPosition(MobileJoystickInput.ScaleTouchPosition(other.Position));
                    return (other.Position, other.State is TouchLocationState.Pressed or TouchLocationState.Moved);
                }
                parkDirectPointer = false;
            }
            directPointerFinger = otherTouch?.Id ?? NoContact;
            if (parkDirectPointer) {
                SetScreenPosition(MobileMouseButtons.LastPointer);
                return (cursor * (Bounds - Vector2.One), false);
            }
        } else {
            pointerControlFingers.Clear();
            directPointerFinger = NoContact;
            parkDirectPointer = false;
        }
        if (!Enabled || !Main.hasFocus || MobileMenuSystem.UsesDirectEditorTouch) {
            ClearGesture();
            if (switchingContacts.Count > 0) {
                var current = MobileTouchInput.GetState();
                switchingContacts.RemoveWhere(id => !ContainsActiveContact(current, id));
                if (switchingContacts.Count > 0) return (cursor * (Bounds - Vector2.One), false);
            }
            return Enabled && !PlayerInput.UsingGamepad ? (cursor * (Bounds - Vector2.One), false) : directMouse;
        }

        TouchCollection touches = MobileTouchInput.GetState();
        if (PlayerInput.UsingGamepad && touches.Count == 0) {
            ClearGesture();
            return null;
        }
        if (!active) {
            // Suppress carried-over contacts, but hit-test fresh presses normally.
            foreach (var touch in touches)
                if (touch.State != TouchLocationState.Pressed)
                    directControls[touch.Id] = false;
            active = true;
        }

        controlSamples.Clear();
        pinchContacts.Clear();
        pressed = false;
        TouchLocation selected = default;
        var config = MobileJoystickConfig.Instance;
        bool canPinch = config.EnableTouchInput && MobileJoystickInput.ShouldUseControls(config)
            && (Main.mapFullscreen || config.EnablePinchZoom && !Main.playerInventory && !MobileChatSystem.IsOpen);
        Vector2 bounds = Bounds;
        long now = Environment.TickCount64;
        int previousFinger = fingerId;
        TouchLocation? nextPress = null;
        int activeContacts = 0;
        bool pairActive = pairFirst != NoContact;
        TouchLocation pairDownFirst = default, pairDownSecond = default;
        bool pairDownFirstFound = false, pairDownSecondFound = false;
        foreach (var touch in touches) {
            bool down = touch.State is TouchLocationState.Pressed or TouchLocationState.Moved;
            if (down) activeContacts++;
            if (!directControls.TryGetValue(touch.Id, out bool direct) && down) {
                direct = MobileExternalUiSystem.HitsModPopup(MobileJoystickInput.ScaleTouchPosition(touch.Position))
                    || MobileJoystickInput.StartsOnDirectControl(touch)
                    || MobileJoystickInput.AimOnlyWorld && Main.LocalPlayer.talkNPC < 0 && !MobileExternalUiSystem.BlocksInventory(MobileJoystickInput.ScaleTouchPosition(touch.Position))
                    && !MobileChatSystem.BlocksControl(MobileJoystickInput.ScaleTouchPosition(touch.Position));
                directControls[touch.Id] = direct;
                if (!direct && !pairActive) {
                    if (previousFinger == NoContact && fingerId == NoContact) BeginGesture(touch, now);
                    else if (previousFinger != NoContact && touch.State == TouchLocationState.Pressed)
                        nextPress ??= touch;
                }
            }
            if (direct) controlSamples.Add(touch);
            else {
                if (canPinch && down)
                    pinchContacts.Add(new MobileTouchContact(touch.Id, MobileJoystickInput.ScaleTouchPosition(touch.Position), touch.State));
                if (!pairActive && down) {
                    if (!pairDownFirstFound) { pairDownFirst = touch; pairDownFirstFound = true; }
                    else if (!pairDownSecondFound) { pairDownSecond = touch; pairDownSecondFound = true; }
                }
            }
            if (!down) directControls.Remove(touch.Id);
            if (touch.Id == fingerId) selected = touch;
        }

        float slop = Math.Max(4f, Math.Min(bounds.X, bounds.Y) * .008f);
        if (pairFirst != NoContact) {
            Vector2 firstPosition = pairFirstStart, secondPosition = pairSecondStart;
            bool firstDown = false, secondDown = false;
            foreach (var touch in touches) {
                bool down = touch.State is TouchLocationState.Pressed or TouchLocationState.Moved;
                if (touch.Id == pairFirst) { firstDown = down; if (down) firstPosition = touch.Position; }
                else if (touch.Id == pairSecond) { secondDown = down; if (down) secondPosition = touch.Position; }
            }
            if (!firstDown) pairFirstReleased = true;
            else if (Vector2.DistanceSquared(firstPosition, pairFirstStart) > slop * slop) pairMoved = true;
            if (!secondDown) pairSecondReleased = true;
            else if (Vector2.DistanceSquared(secondPosition, pairSecondStart) > slop * slop) pairMoved = true;
            if (!pairMoved && now - pairStartedAt > TapMilliseconds) pairMoved = true;
            if (pairFirstReleased && pairSecondReleased) {
                if (!pairMoved && now - pairStartedAt <= TapMilliseconds) rightPulse = true;
                ResetPair();
            }
        }
        if (pairFirst == NoContact && pairDownSecondFound) {
            bool tracked = fingerId != NoContact && fingerId == pairDownFirst.Id;
            BeginPair(pairDownFirst, pairDownSecond, tracked && (moved || dragging || now - startedAt > TapMilliseconds), now);
            selected = default;
        }
        if (pairFirst != NoContact) selected = default;

        bool mapTap = false;
        mapPressEligible &= activeContacts <= 1;
        if (pinchContacts.Count >= 2) {
            fingerId = NoContact;
            lastTapAt = -DoubleTapMilliseconds - 1;
        }
        else if (selected.State != TouchLocationState.Invalid) {
            moved |= Vector2.DistanceSquared(selected.Position, fingerStart) >= slop * slop;
            if (moved || dragging) {
                float gain = config?.CursorSensitivity ?? 1f;
                Vector2 delta = (selected.Position - lastFinger) * gain / Vector2.Max(bounds - Vector2.One, Vector2.One);
                cursor = Vector2.Clamp(cursor + delta, Vector2.Zero, Vector2.One);
                lastFinger = selected.Position;
            }
            mapPressEligible = mapPressEligible && !moved && !dragging && MobileJoystickInput.CanPressMapFromTrackpad(selected.Position);
            long elapsed = now - startedAt;
            if (mapPressEligible && elapsed >= MobileJoystickInput.MapLongPressMilliseconds) {
                MobileJoystickInput.QueueMapPress(ScreenPosition, longPress: true);
                mapPressEligible = false;
            }
            bool holdClick = !Main.gameMenu && !Main.playerInventory && !Main.inFancyUI && !Main.mapFullscreen
                && !Main.ingameOptionsWindow && !Main.drawingPlayerChat;
            if (holdClick && !dragging && !moved && elapsed >= HoldMilliseconds) heldPress = true;
            if (selected.State != TouchLocationState.Released) pressed = dragging || heldPress;
            else {
                // A stationary press held in the world becomes a held mouse button;
                // release must not deliver a second tap click in that case.
                pressed = !heldPress && !moved && !dragging && elapsed <= TapMilliseconds;
                if (pressed) {
                    lastTapAt = now;
                    mapTap = mapPressEligible;
                }
                heldPress = false;
                fingerId = NoContact;
            }
        }
        else fingerId = NoContact;

        // Finish the previous gesture before claiming a fresh press from this sample.
        if (pairFirst == NoContact && pinchContacts.Count < 2 && fingerId == NoContact && nextPress is { } next) {
            BeginGesture(next, now);
            mapPressEligible &= activeContacts <= 1;
        }

        // A trackpad tap happens at the cursor, independently of the finger that moved it.
        Vector2 cursorPosition = cursor * (bounds - Vector2.One);
        if (mapTap) MobileJoystickInput.QueueMapPress(ScreenPosition, longPress: false);

        expiredContacts.Clear();
        foreach (int id in directControls.Keys)
            if (!ContainsContact(touches, id)) expiredContacts.Add(id);
        foreach (int id in expiredContacts) directControls.Remove(id);
        return (cursorPosition, pressed);
    }

    private static void BeginGesture(TouchLocation touch, long now)
    {
        fingerId = touch.Id;
        lastFinger = fingerStart = touch.Position;
        startedAt = now;
        moved = false;
        heldPress = false;
        mapPressEligible = MobileJoystickInput.CanPressMapFromTrackpad(touch.Position);
        // A quick second touch after a click holds the mouse button for dragging.
        dragging = now - lastTapAt <= DoubleTapMilliseconds;
        lastTapAt = -DoubleTapMilliseconds - 1;
    }

    private static void BeginPair(TouchLocation first, TouchLocation second, bool movedBeforePair, long now)
    {
        pairFirst = first.Id;
        pairSecond = second.Id;
        pairFirstStart = first.Position;
        pairSecondStart = second.Position;
        pairStartedAt = now;
        pairMoved = movedBeforePair;
        pairFirstReleased = pairSecondReleased = false;
        fingerId = NoContact;
        pressed = false;
        mapPressEligible = false;
        lastTapAt = -DoubleTapMilliseconds - 1;
    }

    private static void ResetPair()
    {
        pairFirst = pairSecond = NoContact;
        pairMoved = pairFirstReleased = pairSecondReleased = false;
    }

    private static bool ContainsContact(TouchCollection touches, int id)
    {
        foreach (var touch in touches)
            if (touch.Id == id) return true;
        return false;
    }

    private static bool ContainsActiveContact(TouchCollection touches, int id)
    {
        foreach (var touch in touches)
            if (touch.Id == id && touch.State is TouchLocationState.Pressed or TouchLocationState.Moved) return true;
        return false;
    }

    internal static void SuppressDirectPointerUntilRelease()
    {
        // Keep the finger that switched off the trackpad from becoming a click.
        foreach (var touch in MobileTouchInput.GetState())
            if (touch.State is TouchLocationState.Pressed or TouchLocationState.Moved) switchingContacts.Add(touch.Id);
    }

    private static void ClearGesture()
    {
        heldPress = false;
        if (!active) return;
        active = pressed = mapPressEligible = false;
        fingerId = NoContact;
        lastTapAt = -DoubleTapMilliseconds - 1;
        rightPulse = false;
        ResetPair();
        directControls.Clear();
        pinchContacts.Clear();
        controlSamples.Clear();
    }

    internal static void Reset()
    {
        ClearGesture();
        switchingContacts.Clear();
        pointerControlFingers.Clear();
        directPointerFinger = NoContact;
        parkDirectPointer = false;
        ralControlFingers.Clear();
        ralPointerFinger = NoContact;
        cursor = new(.5f, .5f);
        rightPulse = false;
        ResetPair();
    }
}
