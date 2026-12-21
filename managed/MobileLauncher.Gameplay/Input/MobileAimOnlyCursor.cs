using System;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

internal static partial class MobileJoystickInput
{
    private static Vector2? parkedCursor, precisionCursor;
    internal static bool KeepPrecisionAim => CanUseWorldItem && !Main.playerInventory && Main.LocalPlayer.talkNPC < 0
        && !ControlsHidden && !SmartCursorEnabled && !MobileTouchInput.UsingKeyboardMouse && !PlayerInput.UsingGamepad
        && (!MobileTrackpad.Enabled || AimStickHeld);
    internal static bool AimStickHeld => attackFingerId != int.MinValue;
    internal static bool AimOnlyStickHeld => AimStickHeld || launcherCursorActive;
    internal static bool AimOnlyWorld => AimOnlyMode && CanUseWorldItem && !Main.playerInventory;
    internal static Vector2 AimOnlyCursor => ClampCursor((KeepPrecisionAim ? precisionCursor : parkedCursor) ?? MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter));

    private static Vector2 ClampCursor(Vector2 point) => Vector2.Clamp(point, Vector2.Zero,
        new Vector2(Math.Max(0, PlayerInput.RealScreenWidth - 1), Math.Max(0, PlayerInput.RealScreenHeight - 1)));

    internal static void KeepAimOnlyCursorParked() => ParkAimOnlyCursor(AimOnlyCursor);

    internal static void ParkAimOnlyCursor(Vector2 screen)
    {
        if (KeepPrecisionAim) precisionCursor = ClampCursor(screen);
        else parkedCursor = ClampCursor(screen);
    }
}
