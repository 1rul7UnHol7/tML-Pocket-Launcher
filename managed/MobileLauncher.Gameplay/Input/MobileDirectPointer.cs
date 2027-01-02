using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

internal static class MobileDirectPointer
{
    private static readonly TouchPointerOwner owner = new();
    private static Vector2 cursor = new(.5f, .5f);
    private static MobileExternalUiSystem.ItemReceiver? firstTarget;
    private static Vector2 tapStart;
    private static long tapTime;
    private static bool rightPress;
    internal static Vector2? RightPointer => rightPress && owner.Held ? owner.Position : null;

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
    internal static bool WantsTapMouse => MobileTrackpad.WantsTapMouse;
    private static Vector2 Bounds => MobileTouchInput.Bounds;
    internal static Vector2 ScreenPosition => cursor * (Bounds - Vector2.One);

    internal static void SetScreenPosition(Vector2 position)
    {
        var screen = Bounds - Vector2.One;
        cursor = Vector2.Clamp(position / Vector2.Max(screen, Vector2.One), Vector2.Zero, Vector2.One);
    }

    internal static bool ReadTouchpad(ref Vector2 position)
    {
        if (MobileTrackpad.Enabled)
            return MobileTrackpad.ReadPointer(ref position);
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
            Reset();
            MobileTouchInput.SampleTapMouse(false);
            SetScreenPosition(telescope.Position);
            return telescope;
        }
        var menuMouse = MobileTouchInput.SampleTapMouse(WantsTapMouse);
        if (!Main.hasFocus || Main.gameMenu || Main.inFancyUI || MobileMenuSystem.UsesDirectEditorTouch)
        {
            Reset();
            if (menuMouse is { } menu) SetScreenPosition(menu.Position);
            return menuMouse;
        }

        var config = MobileJoystickConfig.Instance;
        bool mobileUi = config?.EnableMobileControls == true;
        if (InputDeviceHud.CapturedThisSample) parkDirectPointer = true;
        bool wasHeld = owner.Held;
        var pointer = owner.Sample(contacts, Classify);
        if (mobileUi) {
            UpdateInterfaceTap(wasHeld);
            // A draw can run before the next UpdateUI. Remember the empty cursor
            // and source while the SDL press is still being sampled.
            if (!wasHeld && owner.Held && owner.InterfaceActive && !rightPress
                && Main.playerInventory && MobileControlsSession.TryGet<MobileInventorySystem>(out var bag))
                bag.BeginExternalPickup();
        } else {
            firstTarget = null;
            rightPress = false;
        }
        if (PlayerInput.UsingGamepad) parkDirectPointer = false;
        if (pointer is { } sample)
        {
            parkDirectPointer = false;
            if (sample.Position.X >= 0) SetScreenPosition(sample.Position);
            return (sample.Position, sample.Pressed && !rightPress);
        }
        if (config?.IsRalMode == true && MobileJoystickInput.RalMouseCursor is { } ralStick)
        {
            SetScreenPosition(ralStick);
            return (ralStick, MobileJoystickInput.RalMouseLeftDown);
        }
        // Follow the inventory finger for native hover and tooltip hit tests. Terraria
        // places a carried item on a fresh press, never while crossing intervening cells.
        if (mobileUi && contacts.Count != 0 && MobileInventorySystem.Active) {
            foreach (var contact in contacts) {
                if (!MobileInventorySystem.DragFinger(contact.Id) || contact.State == TouchPhase.Invalid) continue;
                SetScreenPosition(contact.Position);
                return (contact.Position, false);
            }
        }
        if (!parkDirectPointer) return null;
        SetScreenPosition(MobileMouseButtons.LastPointer);
        return (ScreenPosition, false);
    }

    // The first tap remains an ordinary left click. The second contact owns Mouse2
    // through release so UserInterface.Update can dispatch its normal RightClick.
    private static void UpdateInterfaceTap(bool wasHeld)
    {
        long now = System.Environment.TickCount64;
        bool eligible = Main.playerInventory && !Main.hideUI && !Main.mapFullscreen
            && !Main.ingameOptionsWindow && Main.mouseItem.IsAir && MobileTouchInput.UsingTouch;
        if (!eligible || owner.Active && !owner.InterfaceActive) firstTarget = null;
        if (!owner.Active) {
            if (now - tapTime > MobileInventorySystem.TouchDoubleTapMs) firstTarget = null;
            rightPress = false;
            return;
        }
        if (!wasHeld) {
            var target = owner.InterfaceActive && eligible
                ? MobileExternalUiSystem.RightClickTarget(owner.Position) : null;
            rightPress = target.HasValue && target == firstTarget
                && Vector2.DistanceSquared(owner.Position, tapStart) <= TapSlopSquared
                && now - tapTime <= MobileInventorySystem.TouchDoubleTapMs;
            firstTarget = rightPress ? null : target;
            tapStart = owner.Position;
            tapTime = now;
        } else if (firstTarget != null) {
            if (Vector2.DistanceSquared(owner.Position, tapStart) > TapSlopSquared || now - tapTime > 400
                || !owner.Held && firstTarget != MobileExternalUiSystem.ReceiverAt(owner.Position))
                firstTarget = null;
            else if (!owner.Held) tapTime = now;
        }
        if (!owner.Held) rightPress = false;
    }

    private static float TapSlopSquared
    {
        get {
            float radius = System.Math.Clamp(Bounds.Y / 30f, 12f, 48f);
            return radius * radius;
        }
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
        firstTarget = null;
        rightPress = false;
        parkDirectPointer = false;
        cursor = new(.5f, .5f);
    }
}
