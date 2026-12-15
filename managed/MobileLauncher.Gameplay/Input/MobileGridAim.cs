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
	private bool active;
	private int finger;
	private Vector2 anchorOffset;

	internal Vector2 Advance(Vector2 fingerDelta, Vector2 padCenter, float padRadius, int contact,
		float sensitivity, Vector2 parked, Vector2 origin, Vector2 size, Vector2 min, Vector2 max)
	{
		// Capture once per press, relative to the player, as in v0.2.0 RightGridCursor.
		Vector2 zoom = Main.GameViewMatrix.Zoom;
		if (!active || finger != contact) {
			active = true;
			finger = contact;
			anchorOffset = (Vector2.Clamp(parked, min, max) - origin) / zoom;
		}
		Vector2 anchor = Vector2.Clamp(origin + anchorOffset * zoom, min, max);
		Vector2 axis = fingerDelta / padRadius;
		Vector2 delta = axis * (size.Y * .16f * 1.5f * sensitivity);
		// Keep fine motion linear and use the launcher's existing outer travel for full-screen aim.
		delta = MobileStickMotion.ExtendThrow(delta, fingerDelta, padCenter, padRadius, size, anchor, min, max);
		return Vector2.Clamp(anchor + delta, min, max);
	}
}
