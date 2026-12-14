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
	private static Vector2 buffPressPosition;
	private static long inspectUntil, firstBuffTap;

	public override void OnWorldUnload() => ResetBuffTouch();

	internal static void ResetBuffTouch()
	{
		drawnBuffs.Clear();
		buffFinger = -1;
		pressedBuff = inspectedBuff = pendingBuffClick = 0;
	}

	private static int BuffAt(Vector2 position)
	{
		if (Main.GameUpdateCount - buffDrawTick > 2 || buffPlacement.Scale <= 0f) return 0;
		Point local = ((position / Main.UIScale - buffPlacement.Offset) / buffPlacement.Scale).ToPoint();
		foreach (var entry in drawnBuffs) if (entry.Bounds.Contains(local)) return entry.Type;
		return 0;
	}

	internal static bool ReadBuffTouches(List<MobileTouchContact> contacts)
	{
		if (Main.playerInventory || Main.hideUI || Main.mapFullscreen || Main.ingameOptionsWindow || Main.inFancyUI
			|| MobileMenuSystem.DrawingEditorHud || MobileChatSystem.IsOpen || MobileTrackpad.Enabled || !Main.hasFocus) {
			ResetBuffTouch();
			return false;
		}
		if (buffFinger >= 0 && !contacts.Exists(c => c.Id == buffFinger)) buffFinger = -1;
		bool consumed = false;
		for (int i = 0; i < contacts.Count; i++) {
			var contact = contacts[i];
			if (contact.Id < 0) continue;
			if (contact.State == TouchLocationState.Pressed && buffFinger < 0) {
				int type = BuffAt(contact.Position);
				if (type == 0 || MobileExternalUiSystem.BlocksInventory(contact.Position)) continue;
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
		if (inspectedBuff == type && now - firstBuffTap <= 450 && !Main.debuff[type]
			&& type is not (BuffID.LeafCrystal or BuffID.SoulDrain) && BuffLoader.RightClick(type, slot)) {
			if (Main.LocalPlayer.buffType[slot] == type) Main.TryRemovingBuff(slot, type);
			inspectedBuff = pendingBuffClick = 0;
			return;
		}
		inspectedBuff = type;
		pendingBuffClick = type;
		firstBuffTap = now;
		inspectUntil = now + 3500;
	}

	private static void DrawTouchBuffs(On_Main.orig_DrawInterface_Resources_Buffs draw, Main self)
	{
		// Mods can act on mouseLeft immediately after vanilla builds the buff tooltip.
		// Only the completed HUD tap supplies a click, even while its tooltip stays visible.
		int type = pendingBuffClick;
		pendingBuffClick = 0;
		int slot = type > 0 ? Main.LocalPlayer.FindBuffIndex(type) : -1;
		bool left = Main.mouseLeft, leftRelease = Main.mouseLeftRelease, right = Main.mouseRight;
		int x = Main.mouseX, y = Main.mouseY;
		try {
			Main.mouseLeft = slot >= 0;
			Main.mouseLeftRelease = true;
			Main.mouseRight = false;
			if (slot >= 0) {
				var icon = BuffIconPosition(slot);
				Main.mouseX = icon.X + 16;
				Main.mouseY = icon.Y + 16;
			}
			draw(self);
		}
		finally {
			Main.mouseX = x;
			Main.mouseY = y;
			Main.mouseLeft = left;
			Main.mouseLeftRelease = leftRelease;
			Main.mouseRight = right;
		}
	}
}
