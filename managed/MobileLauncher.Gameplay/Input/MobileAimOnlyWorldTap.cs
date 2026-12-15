using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input.Touch;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

internal static partial class MobileWorldInteraction
{
	private enum AimTap { None, Tile, Npc, Projectile }
	private static int placementItemType;
	private static bool placementHeld;
	private static AimTap aimTap;
	private static Vector2 aimTapStart, aimTapPosition;
	private static long aimTapStarted, aimTapExpires;
	private static bool aimTapCandidate;

	private static bool IsAimWorldPoint(MobileTouchContact touch)
	{
		Vector2 p = touch.Position;
		// The control hit test ignores releases. Check the endpoint as a live contact too.
		var sample = new MobileTouchContact(touch.Id, p, TouchLocationState.Moved);
		return p.X >= 0 && p.Y >= 0 && p.X < PlayerInput.RealScreenWidth && p.Y < PlayerInput.RealScreenHeight
			&& !MobileJoystickInput.ContactBelongsToControl(sample) && !MobileInventorySystem.OwnsContact(touch.Id)
			&& !MobileInventorySystem.BlocksControl(p) && !MobileChatSystem.BlocksControl(p)
			&& !MobileExternalUiSystem.BlocksInventory(p) && !OverUi(p);
	}

	private static void UpdateAimOnlyTouch(bool stickHeld)
	{
		var touches = MobileJoystickInput.ActiveContacts;
		// Count only independent world fingers. A captured HUD finger does not
		// cancel a tap, while an unclaimed second world finger still can.
		int allowedFingers = 1;
		foreach (var touch in touches)
			if (MobileJoystickInput.IsFingerOnJoystick(touch.Id) || MobileJoystickInput.ButtonOwnsContact(touch.Id)) allowedFingers++;
		bool available = !MobileJoystickInput.AimOnlyStickHeld && !MobileTouchInput.UsingKeyboardMouse
			&& !MobileJoystickInput.HasExternalUiTouch
			&& !BlocksItemUseFromPanel && !rawRight;
		long now = Environment.TickCount64;
		// NPC hover runs during drawing. Retain the release through catch-up updates.
		if (aimTap != AimTap.Npc || !available || touches.Count != 0 || now >= aimTapExpires) aimTap = AimTap.None;
		aimOnlyTouchHeld = MobileJoystickInput.AimOnlyStickHeld;
		MobileTouchContact? owner = null;
		foreach (var touch in touches) {
			if (touch.Id == aimOnlyFinger) { owner = touch; break; }
			if (owner == null && touch.State == TouchLocationState.Pressed && IsAimWorldPoint(touch)) owner = touch;
		}
		if (owner is not { } finger) { aimOnlyFinger = NoContact; return; }

		if (finger.Id != aimOnlyFinger) {
			aimOnlyFinger = finger.Id;
			aimTapStart = finger.Position;
			aimTapStarted = now;
			placementItemType = MobileJoystickInput.CategoryPlacement ? Main.LocalPlayer.HeldItem.type : 0;
			aimTapCandidate = finger.State == TouchLocationState.Pressed;
		}
		aimOnlyTouchHeld = true; // Includes SDL's emulated left button on the release sample.
		aimTapCandidate &= available && touches.Count <= allowedFingers && MobileTouchInput.GetState().Count <= allowedFingers;
		if (placementItemType != 0) {
			// Keep this finger until release. Distance and tap duration do not limit building.
			aimTapCandidate &= MobileJoystickInput.CategoryPlacement && placementItemType == Main.LocalPlayer.HeldItem.type && IsAimWorldPoint(finger);
			if (finger.IsReleased) aimOnlyFinger = NoContact;
			else if (aimTapCandidate) {
				directToolStarted = finger.State == TouchLocationState.Pressed;
				placementHeld = true;
				aimTapPosition = finger.Position;
				MobileJoystickInput.ParkAimOnlyCursor(aimTapPosition);
			}
			return;
		}
		float slop = Math.Max(5f, 8f * MobileJoystickInput.Layout.Scale);
		aimTapCandidate &= now - aimTapStarted <= 350
			&& Vector2.DistanceSquared(finger.Position, aimTapStart) < slop * slop;
		if (aimTapCandidate && !IsAimWorldPoint(finger)) aimTapCandidate = false;
		if (!finger.IsReleased) {
			if (!stickHeld) MobileJoystickInput.ParkAimOnlyCursor(finger.Position);
			return;
		}

		aimOnlyFinger = NoContact;
		if (!aimTapCandidate || finger.State != TouchLocationState.Released) return;
		aimTapPosition = finger.Position;
		MobileJoystickInput.ParkAimOnlyCursor(aimTapPosition);
		Vector2 world = ToWorld(aimTapPosition);
		Point tile = world.ToTileCoordinates();
		if (HasChatTarget(world)) {
			aimTap = AimTap.Npc;
			aimTapExpires = now + 250;
		} else if (HasProjectileTarget(world)) aimTap = AimTap.Projectile;
		else if (WorldGen.InWorld(tile.X, tile.Y, 10) && Main.tile[tile.X, tile.Y].HasTile) {
			machinePressHandled = TryTouchBatteryMachine(Main.LocalPlayer, tile);
			if (!machinePressHandled) aimTap = AimTap.Tile;
		}
	}
}
