using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input.Touch;
using Terraria;
using Terraria.ID;
using Terraria.ModLoader;

namespace MobileJoystick;

public partial class MobileResourceLayoutSystem
{
	private static readonly List<(int Type, Rectangle Bounds)> drawnBuffs = new();
	private static Placement buffPlacement;
	private static ulong buffDrawTick;
	private static int buffFinger = -1, pressedBuff, inspectedBuff, pendingBuffClick;
	private static int drawingBuffClick;
	private static Vector2 buffPressPosition;
	private static long inspectUntil, firstBuffTap;
	private static int firstBuffFinger = -1;

	private static void ClearBuffTap()
	{
		inspectedBuff = pendingBuffClick = 0;
		firstBuffFinger = -1;
	}

	// A mod may remove Bewitched in the first update after touching the table.
	// Record the caller once per world, without overriding immunity, expiry or death.
	private static ulong? tableBuffTick;
	private static bool reportedEarlyRemoval;

	internal static void ObserveTableUse(Player player)
	{
		if (!reportedEarlyRemoval && player.FindBuffIndex(BuffID.Bewitched) >= 0)
			tableBuffTick = Main.GameUpdateCount;
	}

	private static void TraceTableBuff(On_Player.orig_DelBuff orig, Player player, int slot)
	{
		if (tableBuffTick is ulong tick && player.whoAmI == Main.myPlayer) {
			if (Main.GameUpdateCount - tick > 3) tableBuffTick = null;
			else if ((uint)slot < player.buffType.Length && player.buffType[slot] == BuffID.Bewitched && !player.dead) {
				tableBuffTick = null;
				reportedEarlyRemoval = true;
				MobileControlsSession.Logger.Warn($"[TouchBuff] Bewitched removed after {Main.GameUpdateCount - tick} ticks, time={player.buffTime[slot]}, immune={player.buffImmune[BuffID.Bewitched]}\n{new System.Diagnostics.StackTrace(1, false)}");
			}
		}
		orig(player, slot);
	}

	public override void OnWorldUnload()
	{
		tableBuffTick = null;
		reportedEarlyRemoval = false;
		ResetBuffTouch();
	}

	internal static void ResetBuffTouch()
	{
		drawnBuffs.Clear();
		buffFinger = -1;
		pressedBuff = 0;
		ClearBuffTap();
	}

	private static int BuffAt(Vector2 position)
	{
		if (Main.GameUpdateCount - buffDrawTick > 2 || buffPlacement.Scale <= 0f) return 0;
		Point local = ((position / Main.UIScale - buffPlacement.Offset) / buffPlacement.Scale).ToPoint();
		foreach (var entry in drawnBuffs) if (entry.Bounds.Contains(local)) return entry.Type;
		return 0;
	}

	internal static bool HitsBuff(Vector2 position) => BuffAt(position) > 0;

	internal static bool ReadBuffTouches(List<MobileTouchContact> contacts)
	{
		if (Main.playerInventory || Main.hideUI || Main.mapFullscreen || Main.ingameOptionsWindow || Main.inFancyUI
			|| MobileMenuSystem.DrawingEditorHud || MobileChatSystem.IsOpen || MobileTrackpad.Enabled || !Main.hasFocus) {
			ResetBuffTouch();
			return false;
		}
		if (inspectedBuff > 0 && Main.LocalPlayer.FindBuffIndex(inspectedBuff) < 0) ClearBuffTap();
		if (buffFinger >= 0 && !contacts.Exists(c => c.Id == buffFinger)) buffFinger = -1;
		bool consumed = false;
		for (int i = 0; i < contacts.Count; i++) {
			var contact = contacts[i];
			if (contact.Id < 0 || MobileNpcDialogSystem.OwnsContact(contact.Id)) continue;
			if (contact.State == TouchLocationState.Pressed && buffFinger < 0) {
				int type = BuffAt(contact.Position);
				if (type == 0 || MobileExternalUiSystem.BlocksInventory(contact.Position)) {
					firstBuffFinger = -1;
					continue;
				}
				buffFinger = contact.Id;
				pressedBuff = type;
				buffPressPosition = contact.Position;
			}
			if (contact.Id != buffFinger) continue;
			if (BuffAt(contact.Position) != pressedBuff || Vector2.Distance(contact.Position, buffPressPosition) >
				12 * buffPlacement.Scale * Main.UIScale) pressedBuff = 0;
			if (contact.IsReleased) {
				if (pressedBuff > 0 && contact.State == TouchLocationState.Released
					&& !MobileExternalUiSystem.BlocksInventory(contact.Position)) TapBuff(pressedBuff);
				buffFinger = -1;
			}
			contacts.RemoveAt(i--);
			Main.LocalPlayer.mouseInterface = true;
			consumed = true;
		}
		return consumed;
	}

	private static void TapBuff(int type)
	{
		int slot = Main.LocalPlayer.FindBuffIndex(type);
		if (slot < 0) return;
		long now = Environment.TickCount64;
		if (firstBuffFinger >= 0 && firstBuffFinger != buffFinger && inspectedBuff == type
			&& now - firstBuffTap <= 450 && !Main.debuff[type]
			&& type is not (BuffID.LeafCrystal or BuffID.SoulDrain) && BuffLoader.RightClick(type, slot)) {
			ClearBuffTap();
			if (Main.LocalPlayer.buffType[slot] == type) Main.TryRemovingBuff(slot, type);
			return;
		}
		firstBuffFinger = buffFinger;
		inspectedBuff = type;
		pendingBuffClick = type;
		firstBuffTap = now;
		inspectUntil = now + 3500;
	}

	// Mutant and other HUD mods can hide buffs and compact their slots inside draw(self).
	// Wait for the tapped type to be drawn. A newly hidden buff must not click its neighbor.
	internal static void MatchBuffClick(ref int pending, int type, Point icon)
	{
		if (pending <= 0 || pending != type) return;
		pending = 0;
		Main.mouseX = icon.X + 16;
		Main.mouseY = icon.Y + 16;
		Main.mouseLeft = true;
	}

	private static void DrawTouchBuffs(On_Main.orig_DrawInterface_Resources_Buffs draw, Main self)
	{
		// Mods can act on mouseLeft immediately after vanilla builds the buff tooltip.
		// Only the completed HUD tap supplies a click, even while its tooltip stays visible.
		int previous = drawingBuffClick;
		drawingBuffClick = pendingBuffClick;
		pendingBuffClick = 0;
		bool left = Main.mouseLeft, leftRelease = Main.mouseLeftRelease;
		bool right = Main.mouseRight, rightRelease = Main.mouseRightRelease;
		int x = Main.mouseX, y = Main.mouseY;
		try {
			Main.mouseLeft = false;
			Main.mouseLeftRelease = true;
			Main.mouseRight = Main.mouseRightRelease = false;
			// A world cursor can overlap a freshly drawn icon. Only an actual HUD
			// tap may present that icon as hovered to vanilla or a mod.
			Main.mouseX = Main.mouseY = -10000;
			draw(self);
		}
		finally {
			drawingBuffClick = previous;
			Main.mouseX = x;
			Main.mouseY = y;
			Main.mouseLeft = left;
			Main.mouseLeftRelease = leftRelease;
			Main.mouseRight = right;
			Main.mouseRightRelease = rightRelease;
		}
	}
}
