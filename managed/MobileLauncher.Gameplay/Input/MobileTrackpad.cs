using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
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
    private static readonly List<MobileTouchContact> controlSamples = new();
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

    internal static Vector2 WheelPointer => Enabled ? ScreenPosition : MobileMouseButtons.LastPointer;
    internal static bool Enabled => !MobileTouchInput.UsingKeyboardMouse && !PlayerInput.UsingGamepad
        && MobileJoystickConfig.Instance?.ShowMouseCursor == true;
    private static bool DirectModPage => MobileExternalUiSystem.IsFullScreenModPage(Main.gameMenu ? Main.MenuUI : Main.InGameUI)
        && MobileJoystickConfig.Instance is { EnableMobileControls: true, EnableTouchInput: true };
    internal static bool WantsTapMouse => Main.hasFocus && (Main.gameMenu || Main.inFancyUI)
        && MobileJoystickConfig.Instance is { EnableTouchInput: true } && (!Enabled || DirectModPage)
        && !MobileMenuSystem.UsesDirectEditorTouch && switchingContacts.Count == 0;
    internal static bool HasSwitchingContacts => switchingContacts.Count != 0;
    internal static bool IsSuppressed(int id) => switchingContacts.Contains(id);
    internal static bool ShouldHandlePointer => Enabled && !DirectModPage && !MobileMenuSystem.UsesDirectEditorTouch;
    // Read synchronously during this input update, before the next sample mutates the list.
    internal static IReadOnlyList<MobileTouchContact> ControlContacts => controlSamples;
    internal static IReadOnlyList<MobileTouchContact> PinchContacts => pinchContacts;
    internal static void CancelMapPress() => mapPressEligible = false;
    private static Vector2 Bounds => MobileTouchInput.Bounds;
    internal static Vector2 ScreenPosition => cursor * (Bounds - Vector2.One);

    internal static void SetScreenPosition(Vector2 position)
    {
        var screen = Bounds - Vector2.One;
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

    internal static bool HandleSwitchingContacts(IReadOnlyList<MobileTouchContact> touches)
    {
        if (switchingContacts.Count == 0) return false;
        switchingContacts.RemoveWhere(id => !ContainsActiveContact(touches, id));
        return switchingContacts.Count > 0;
    }

    // Keep the release reserved across repeated polls of the same sample.
    internal static void PruneSwitchingContacts(IReadOnlyList<MobileTouchContact> touches) => switchingContacts.RemoveWhere(id => !ContainsContact(touches, id));

    internal static (Vector2 Position, bool Pressed)? Sample(IReadOnlyList<MobileTouchContact> touches)
    {
        if (InputDeviceHud.CapturedThisSample && touches.Count == 0) {
            ClearGesture();
            SetScreenPosition(MobileMouseButtons.LastPointer);
            return (ScreenPosition, InputDeviceHud.TouchLeftDown);
        }
        if (StargazingTouch.Sample() is { } telescope) {
            ClearGesture();
            SetScreenPosition(telescope.Position);
            return telescope;
        }
        if (PlayerInput.UsingGamepad && touches.Count == 0) {
            ClearGesture();
            return null;
        }
        if (!active) {
            // Suppress carried-over contacts, but hit-test fresh presses normally.
            foreach (var touch in touches)
                if (touch.State != TouchPhase.Pressed)
                    directControls[touch.Id] = false;
            active = true;
        }

        controlSamples.Clear();
        pinchContacts.Clear();
        pressed = false;
        MobileTouchContact? selected = null;
        var config = MobileJoystickConfig.Instance;
        bool canPinch = config.EnableTouchInput && MobileJoystickInput.ShouldUseControls(config)
            && (Main.mapFullscreen || config.EnablePinchZoom && !Main.playerInventory && !MobileChatSystem.IsOpen);
        Vector2 bounds = Bounds;
        long now = Environment.TickCount64;
        int previousFinger = fingerId;
        MobileTouchContact? nextPress = null;
        int activeContacts = 0;
        bool pairActive = pairFirst != NoContact;
        MobileTouchContact? pairDownFirst = null, pairDownSecond = null;
        foreach (var touch in touches) {
            bool down = IsDown(touch);
            if (down) activeContacts++;
            if (!directControls.TryGetValue(touch.Id, out bool direct) && down) {
                direct = MobileExternalUiSystem.HitsModPopup(touch.Position)
                    || IsDirectControl(touch)
                    || MobileJoystickInput.AimOnlyWorld && Main.LocalPlayer.talkNPC < 0 && !MobileExternalUiSystem.BlocksInventory(touch.Position)
                    && !MobileChatSystem.BlocksControl(touch.Position);
                directControls[touch.Id] = direct;
                if (!direct && !pairActive) {
                    if (previousFinger == NoContact && fingerId == NoContact) BeginGesture(touch, now);
                    else if (previousFinger != NoContact && touch.State == TouchPhase.Pressed)
                        nextPress ??= touch;
                }
            }
            if (direct) controlSamples.Add(touch);
            else {
                if (canPinch && down)
                    pinchContacts.Add(touch);
                if (!pairActive && down) {
                    if (!pairDownFirst.HasValue) pairDownFirst = touch;
                    else if (!pairDownSecond.HasValue) pairDownSecond = touch;
                }
            }
            if (!down) directControls.Remove(touch.Id);
            if (touch.Id == fingerId) selected = touch;
        }

        float slop = Math.Max(4f, Math.Min(bounds.X, bounds.Y) * .008f);
        if (pairFirst != NoContact) {
            Vector2 firstPosition = pairFirstStart, secondPosition = pairSecondStart;
            bool pairFirstDown = false, pairSecondDown = false;
            foreach (var touch in touches) {
                bool down = IsDown(touch);
                if (touch.Id == pairFirst) { pairFirstDown = down; if (down) firstPosition = touch.Position; }
                else if (touch.Id == pairSecond) { pairSecondDown = down; if (down) secondPosition = touch.Position; }
            }
            if (!pairFirstDown) pairFirstReleased = true;
            else if (Vector2.DistanceSquared(firstPosition, pairFirstStart) > slop * slop) pairMoved = true;
            if (!pairSecondDown) pairSecondReleased = true;
            else if (Vector2.DistanceSquared(secondPosition, pairSecondStart) > slop * slop) pairMoved = true;
            if (!pairMoved && now - pairStartedAt > TapMilliseconds) pairMoved = true;
            if (pairFirstReleased && pairSecondReleased) {
                if (!pairMoved && now - pairStartedAt <= TapMilliseconds) rightPulse = true;
                ResetPair();
            }
        }
        if (pairFirst == NoContact && pairDownSecond is { } secondDown) {
            var firstDown = pairDownFirst.GetValueOrDefault();
            bool tracked = fingerId != NoContact && fingerId == firstDown.Id;
            BeginPair(firstDown, secondDown, tracked && (moved || dragging || now - startedAt > TapMilliseconds), now);
            selected = null;
        }
        if (pairFirst != NoContact) selected = null;

        bool mapTap = false;
        mapPressEligible &= activeContacts <= 1;
        if (pinchContacts.Count >= 2) {
            fingerId = NoContact;
            lastTapAt = -DoubleTapMilliseconds - 1;
            selected = null;
        }
        else if (selected is { } current && current.State != TouchPhase.Invalid) {
            moved |= Vector2.DistanceSquared(current.Position, fingerStart) >= slop * slop;
            if (moved || dragging) {
                float gain = config?.CursorSensitivity ?? 1f;
                Vector2 delta = (current.Position - lastFinger) * gain / Vector2.Max(bounds - Vector2.One, Vector2.One);
                cursor = Vector2.Clamp(cursor + delta, Vector2.Zero, Vector2.One);
                lastFinger = current.Position;
            }
            mapPressEligible = mapPressEligible && !moved && !dragging && MobileJoystickInput.CanPressMapFromTrackpad(current.Position);
            long elapsed = now - startedAt;
            if (mapPressEligible && elapsed >= MobileJoystickInput.MapLongPressMilliseconds) {
                MobileJoystickInput.QueueMapPress(ScreenPosition, longPress: true);
                mapPressEligible = false;
            }
            bool holdClick = !Main.gameMenu && !Main.playerInventory && !Main.inFancyUI && !Main.mapFullscreen
                && !Main.ingameOptionsWindow && !Main.drawingPlayerChat;
            if (holdClick && !dragging && !moved && elapsed >= HoldMilliseconds) heldPress = true;
            if (current.State != TouchPhase.Released) pressed = dragging || heldPress;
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

    private static bool IsDirectControl(MobileTouchContact touch)
    {
        if (touch.State != TouchPhase.Pressed) return directControls.TryGetValue(touch.Id, out bool known) && known;
        var route = MobileJoystickInput.PointerRoute(touch);
        return route is TouchPointerRoute.Control or TouchPointerRoute.Reserved;
    }

    private static bool IsDown(MobileTouchContact touch) => touch.State is TouchPhase.Pressed or TouchPhase.Moved;

    private static void BeginGesture(MobileTouchContact touch, long now)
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

    private static void BeginPair(MobileTouchContact first, MobileTouchContact second, bool movedBeforePair, long now)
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

    private static bool ContainsContact(IReadOnlyList<MobileTouchContact> touches, int id)
    {
        for (int i = 0; i < touches.Count; i++)
            if (touches[i].Id == id) return true;
        return false;
    }

    private static bool ContainsActiveContact(IReadOnlyList<MobileTouchContact> touches, int id)
    {
        for (int i = 0; i < touches.Count; i++)
            if (touches[i].Id == id && IsDown(touches[i])) return true;
        return false;
    }

    internal static void SuppressDirectPointerUntilRelease()
    {
        // Keep the finger that switched off the trackpad from becoming a click.
        foreach (var touch in MobileTouchInput.GetState())
            if (IsDown(touch)) switchingContacts.Add(touch.Id);
    }

    internal static void ClearGesture()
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
        cursor = new(.5f, .5f);
        rightPulse = false;
        ResetPair();
    }
}
