using System;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

// Clockwise from twelve o'clock. Drawing, editing and release use the same slots.
internal static class RadialLayout
{
	internal const float Expansion = 2.8f;
	private const float DeadZone = .8f;

	internal static Vector2 Position(MobileControlButton button, int slot, float travel = 1f)
	{
		Vector2 direction = slot switch {
			0 => -Vector2.UnitY, 1 => Vector2.UnitX, 2 => Vector2.UnitY, _ => -Vector2.UnitX
		};
		return button.Center + direction * Orbit(button.Radius * 2, Expansion, travel);
	}

	internal static float Orbit(float diameter, float expansion, float travel) =>
		MathHelper.Lerp(diameter * .25f, diameter * .95f * (expansion / Expansion), travel);

	internal static Rectangle EditorTarget(MobileControlButton button, int slot)
		=> MobileControlGeometry.Bounds(Position(button, slot), new Vector2(button.Radius * .6f));

	internal static int Select(MobileControlButton button, Vector2 offset)
	{
		float threshold = button.Radius * DeadZone;
		if (button.Action == MobileControlAction.Zoom)
			return Math.Abs(offset.X) < threshold ? -1 : offset.X < 0 ? 3 : 1;
		if (offset.LengthSquared() < threshold * threshold) return -1;
		return Math.Abs(offset.Y) >= Math.Abs(offset.X)
			? offset.Y < 0 ? 0 : 2 : offset.X > 0 ? 1 : 3;
	}

	internal static MobileControlAction? Action(MobileControlButton button, int slot)
	{
		if ((uint)slot >= 4) return null;
		return button.Action switch {
			MobileControlAction.RadialMenu when button.RadialActions?.Count > slot
				&& button.RadialActions[slot] != MobileControlAction.Unbound => button.RadialActions[slot],
			MobileControlAction.Zoom => slot switch { 1 => MobileControlAction.ZoomIn, 3 => MobileControlAction.ZoomOut, _ => null },
			MobileControlAction.QuickPotions => slot switch {
				0 => MobileControlAction.Heal, 1 => MobileControlAction.Mana, 2 => MobileControlAction.Buff, _ => null
			},
			_ => null
		};
	}
}
