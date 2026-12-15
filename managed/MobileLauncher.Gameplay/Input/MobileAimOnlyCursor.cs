using System;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

internal static partial class MobileJoystickInput
{
    // One screen-space resting point shared by world touches and the aim stick.
    private static Vector2? parkedCursor;
    internal static bool KeepPrecisionAim => !AimOnlyMode && CanUseWorldItem && !Main.playerInventory && Main.LocalPlayer.talkNPC < 0
        && !ControlsHidden && !SmartCursorEnabled && !MobileTouchInput.UsingKeyboardMouse && !PlayerInput.UsingGamepad;
    internal static bool AimStickHeld => attackFingerId != int.MinValue;
    internal static bool AimOnlyStickHeld => AimStickHeld || launcherCursorActive;
    internal static bool AimOnlyWorld => AimOnlyMode && CanUseWorldItem && !Main.playerInventory;
    internal static Vector2 AimOnlyCursor => ClampItemCursor(parkedCursor
        ?? MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter));

    internal static Vector2 ClampCursor(Vector2 point) => Vector2.Clamp(point, Vector2.Zero,
        new Vector2(Math.Max(0, PlayerInput.RealScreenWidth - 1), Math.Max(0, PlayerInput.RealScreenHeight - 1)));

    // All held items share the viewport. Gameplay still checks actual interaction range.
    private static void CursorBounds(out Vector2 min, out Vector2 max) =>
        MobilePrecisionMagnifier.MarkerBounds(SmartCursorEnabled, out min, out max);

    internal static Vector2 ClampItemCursor(Vector2 point)
    {
        CursorBounds(out var min, out var max);
        return Vector2.Clamp(point, min, max);
    }

    internal static void KeepAimOnlyCursorParked() => ParkAimOnlyCursor(AimOnlyCursor);

    internal static void ParkAimOnlyCursor(Vector2 screen) => parkedCursor = ClampItemCursor(screen);
}
