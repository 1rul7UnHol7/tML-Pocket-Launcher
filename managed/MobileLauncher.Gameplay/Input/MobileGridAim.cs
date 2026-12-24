using Microsoft.Xna.Framework;
using Terraria;
using Terraria.ID;

namespace MobileJoystick;

internal static partial class MobileJoystickInput
{
	private static MobileGridAim gridAim;

	// The grid follows the selected tile. The right-stick cross can move inside it.
	internal static bool GridAimItem(Item item) => item is { IsAir: false } &&
		(MobileWorldInteraction.IsPrecisionItem(item) || item.tileWand >= 0 ||
		 item.type is ItemID.Paintbrush or ItemID.PaintRoller or ItemID.SpectrePaintbrush or ItemID.SpectrePaintRoller);
}

internal struct MobileGridAim
{
	// A short center press uses the parked tile. Only a new press can start the wait.
	private const int CenterHoldTicks = 12; // ~200 ms at 60 Hz
	private const float CenterRadius = .20f;
	private int? finger;
	private int remaining;

	internal bool HoldCenter(Vector2 axis, int contact)
	{
		if (finger != contact) {
			finger = contact;
			remaining = CenterHoldTicks;
		}
		if (axis.LengthSquared() > CenterRadius * CenterRadius) remaining = 0;
		if (remaining == 0) return false;
		remaining--;
		return true;
	}

	internal static Vector2 Target(Vector2 fingerDelta, Vector2 padCenter, float padRadius,
		float sensitivity, Vector2 origin, Vector2 size, Vector2 min, Vector2 max)
	{
		// Each pad position maps to a point relative to the player, even across taps.
		Vector2 delta = fingerDelta / padRadius * (size.Y * .16f * 1.5f * sensitivity);
		delta = MobileStickMotion.ExtendThrow(delta, fingerDelta, padCenter, padRadius, size, origin, min, max);
		return Vector2.Clamp(origin + delta, min, max);
	}
}
