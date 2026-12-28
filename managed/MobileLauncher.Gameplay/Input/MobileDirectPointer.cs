using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

internal static class MobileDirectPointer
{
    private static readonly TouchPointerOwner owner = new();
    private static Vector2 cursor = new(.5f, .5f);

    // A HUD finger must never become a native mouse press on the panel below it.
    // Keep the mouse parked unless a separate finger is operating the UI.
    private static bool parkDirectPointer;
    internal static bool HasContact => owner.Active;
    internal static bool Held => owner.Held;
    internal static uint Sequence => owner.Sequence;
    internal static bool InterfaceActive => owner.InterfaceActive;
    internal static Vector2 ContactPosition => owner.Position;
    internal static bool OwnsInterface(int id) => owner.OwnsInterface(id);
    internal static void ClaimInterface() => owner.ClaimInterface();
    internal static Vector2 WheelPointer => owner.Active ? ScreenPosition : MobileMouseButtons.LastPointer;
    internal static bool WantsTapMouse => Main.hasFocus && (Main.gameMenu || Main.inFancyUI)
        && !MobileMenuSystem.UsesDirectEditorTouch;
    private static Vector2 Bounds => MobileTouchInput.Bounds;
    internal static Vector2 ScreenPosition => cursor * (Bounds - Vector2.One);

    internal static void SetScreenPosition(Vector2 position)
    {
        var screen = Bounds - Vector2.One;
        cursor = Vector2.Clamp(position / Vector2.Max(screen, Vector2.One), Vector2.Zero, Vector2.One);
    }

    internal static bool ReadTouchpad(ref Vector2 position)
    {
        if (MobileJoystickInput.TouchpadActive && MobileJoystickInput.TouchpadPointer is { } pointer)
        {
            position = pointer;
            return MobileJoystickInput.TouchpadLeft;
        }
        position = ScreenPosition;
        return false;
    }

    internal static (Vector2 Position, bool Pressed)? Sample()
    {
        var contacts = MobileTouchInput.GetState();
        if (InputDeviceHud.CapturedThisSample && contacts.Count == 0 && !owner.Active)
        {
            parkDirectPointer = true;
            MobileTouchInput.SampleTapMouse(WantsTapMouse);
            SetScreenPosition(MobileMouseButtons.LastPointer);
            return (ScreenPosition, InputDeviceHud.TouchLeftDown);
        }
        if (StargazingTouch.Sample() is { } telescope)
        {
            owner.Reset();
            MobileTouchInput.SampleTapMouse(false);
            SetScreenPosition(telescope.Position);
            return telescope;
        }
        var menuMouse = MobileTouchInput.SampleTapMouse(WantsTapMouse);
        if (!Main.hasFocus || Main.gameMenu || Main.inFancyUI || MobileMenuSystem.UsesDirectEditorTouch)
        {
            owner.Reset();
            parkDirectPointer = false;
            return menuMouse;
        }

        if (InputDeviceHud.CapturedThisSample) parkDirectPointer = true;
        var pointer = owner.Sample(contacts, Classify);
        if (PlayerInput.UsingGamepad) parkDirectPointer = false;
        if (pointer is { } sample)
        {
            parkDirectPointer = false;
            if (sample.Position.X >= 0) SetScreenPosition(sample.Position);
            return sample;
        }
        if (!parkDirectPointer) return null;
        SetScreenPosition(MobileMouseButtons.LastPointer);
        return (ScreenPosition, false);
    }

    private static TouchPointerRoute Classify(MobileTouchContact touch)
    {
        var route = MobileJoystickInput.PointerRoute(touch);
        if (route == TouchPointerRoute.Control) parkDirectPointer = true;
        return route;
    }

    internal static void Reset()
    {
        owner.Reset();
        parkDirectPointer = false;
        cursor = new(.5f, .5f);
    }
}
