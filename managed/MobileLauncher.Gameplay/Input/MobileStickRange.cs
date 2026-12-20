using System;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.DataStructures;
using Terraria.GameContent.Golf;
using Terraria.GameInput;
using Terraria.ID;
using Terraria.ModLoader;

namespace MobileJoystick;

// The touch stick moves in world pixels along the screen axes. The target throw
// and the final, tile-aligned interaction rectangle are separate limits.
internal readonly struct MobileStickRange
{
	private readonly Vector2 origin;
	private readonly float zoom;
	internal readonly bool WholeScreen;
	private readonly Vector2 throwRadius, min, max;

	internal MobileStickRange(Player player, bool smart, bool autoSelect)
	{
		Item item = player.HeldItem;
		int type = item.type;
		zoom = Main.GameViewMatrix.Zoom.X;
		WholeScreen = autoSelect || player.scope || Main.instance?.mouseNPCType >= 0
			|| (uint)type < ItemID.Sets.GamepadWholeScreenUseRange.Length && ItemID.Sets.GamepadWholeScreenUseRange[type]
			|| GolfHelper.IsPlayerHoldingClub(player)
			|| !smart && (player.rulerLine && BuilderToggle.RulerLine.CurrentState == 0
				|| player.rulerGrid && BuilderToggle.RulerGrid.CurrentState == 0);
		MobilePrecisionMagnifier.MarkerBounds(smart, out var first, out var last);
		if (WholeScreen) {
			Vector2 size = new(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
			origin = size * .5f;
			throwRadius = new Vector2(Math.Max(size.X, size.Y) * .5f / zoom);
			min = first;
			max = last;
			return;
		}

		origin = MobileWorldInteraction.ToScreen(player.Center);
		int extra = ExtraTiles(player, item);
		throwRadius = Vector2.Max(Vector2.Zero, new Vector2(Player.tileRangeX + extra + 1, Player.tileRangeY + extra + 1) * 16f);

		// This tML version exposes GetRanges but not the mobile GetWorldRegion.
		TileReachCheckSettings.Simple.GetRanges(player, out int rx, out int ry);
		Vector2 reach = new(Math.Max(0, rx + extra), Math.Max(0, ry + extra));
		Vector2 topLeft = player.position / 16f;
		Vector2 bottomRight = (player.position + player.Size) / 16f;
		var a = MobileWorldInteraction.ToScreen((new Vector2(MathF.Floor(topLeft.X), MathF.Floor(topLeft.Y)) - reach) * 16f);
		var b = MobileWorldInteraction.ToScreen((new Vector2(MathF.Ceiling(bottomRight.X), MathF.Ceiling(bottomRight.Y)) + reach) * 16f - Vector2.One);
		// Reverse gravity exchanges the two Y endpoints. A camera away from the
		// character can also put both endpoints beyond the same viewport edge.
		min = Vector2.Clamp(Vector2.Min(a, b), first, last);
		max = Vector2.Clamp(Vector2.Max(a, b), first, last);
	}

	private static int ExtraTiles(Player player, Item item)
	{
		if (player.mount.Active && player.mount.Type == MountID.Drill) return 10;
		int type = item.type;
		int extra = item.tileBoost;
		if ((uint)type < ItemID.Sets.GamepadExtraRange.Length) extra += ItemID.Sets.GamepadExtraRange[type];
		if (player.yoyoString && (uint)type < ItemID.Sets.Yoyo.Length && ItemID.Sets.Yoyo[type]) extra += 5;
		else if (item.createTile < 0 && item.createWall <= 0 && item.shoot > 0) extra += 10;
		if (item.createTile > 0 || item.createWall > 0 || item.tileWand > 0) extra += player.blockRange;
		return extra;
	}

	internal Vector2 Clamp(Vector2 screen) => Vector2.Clamp(screen, min, max);
	internal Vector2 Screen(Vector2 offset) => Clamp(origin + offset * zoom);
	internal Vector2 Offset(Vector2 screen) => (screen - origin) / zoom;

	// Keep the movement direction even when vertical reach is shorter than horizontal reach.
	internal Vector2 DirectionTarget(Vector2 playerCenter, Vector2 axis) =>
		MobileStickMotion.RayTarget(playerCenter, axis * (Math.Max(throwRadius.X, throwRadius.Y) * zoom), min, max);

	internal Vector2 Advance(Vector2 current, Vector2 finger, float radius, bool smart, float sensitivity, out Vector2 target)
	{
		Vector2 axis = MobileStickMotion.TouchAxis(finger, radius);
		Vector2 desired = current;
		if (axis != Vector2.Zero) {
			if (smart) {
				axis *= sensitivity;
				if (axis.LengthSquared() > 1f) axis.Normalize();
				desired = axis * throwRadius;
			} else {
				// The physical pad offset stops at the rim. Travel beyond it still
				// contributes through the length of the unclipped touch axis.
				Vector2 pad = finger / Math.Max(1f, finger.Length() / radius);
				Vector2 delta = MobileStickMotion.Truncate(pad / zoom) * (3f * sensitivity * Math.Max(1f, axis.Length()));
				desired = Vector2.Clamp(delta, -throwRadius, throwRadius);
			}
		}
		target = Screen(desired);
		Vector2 next = MobileStickMotion.Follow(current, desired);
		// Avoid rounding the moving offset through screen coordinates on each
		// tick. At fractional zoom this can cost a world pixel even at rest.
		return MobileStickMotion.Truncate(Vector2.Clamp(next, Offset(min), Offset(max)));
	}
}
