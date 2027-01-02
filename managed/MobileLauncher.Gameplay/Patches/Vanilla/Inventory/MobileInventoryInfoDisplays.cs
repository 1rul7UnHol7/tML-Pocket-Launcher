using System;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.ID;
using Terraria.ModLoader;

namespace MobileJoystick;

public partial class MobileInventorySystem
{
	private static readonly FieldInfo InfoDisplaysField = typeof(InfoDisplayLoader).GetField("InfoDisplays", BindingFlags.Static | BindingFlags.NonPublic);
	private const int InfoColumns = 3, InfoRows = 3, InfoPageSize = InfoColumns * InfoRows;
	private bool infoPanelOpen;
	private int infoPage;
	private static List<InfoDisplay> ActiveInfoDisplays() => InfoDisplaysField?.GetValue(null) is IEnumerable<InfoDisplay> displays
		? displays.Where(InfoDisplayLoader.Active).ToList() : new();

	private Player worldInfoPlayer;
	private ulong worldInfoTick;
	private int worldInfoCount;

	internal static bool HasVisibleWorldInfo => VisibleWorldInfoCount > 0;
	internal static int VisibleWorldInfoCount => Instance.CountVisibleWorldInfo();

	private int CountVisibleWorldInfo()
	{
		var player = Main.LocalPlayer;
		if (player?.hideInfo is not { } hidden) return 0;
		ulong tick = Main.GameUpdateCount;
		if (worldInfoPlayer == player && worldInfoTick == tick) return worldInfoCount;
		int count = 0;
		if (InfoDisplaysField?.GetValue(null) is IEnumerable<InfoDisplay> displays) {
			foreach (var info in displays)
				if ((uint)info.Type < hidden.Length && !hidden[info.Type] && InfoDisplayLoader.Active(info)) count++;
		}
		worldInfoTick = tick;
		worldInfoPlayer = player;
		return worldInfoCount = count;
	}

	// Stepped corners keep the phone's rim crisp at different inventory scales.
	private static void InfoPlate(Rectangle bounds, Color color, int corner)
	{
		if (bounds.Width < 1 || bounds.Height < 1) return;
		corner = Math.Clamp(corner, 0, Math.Min(bounds.Width, bounds.Height) / 3);
		Texture2D pixel = TextureAssets.MagicPixel.Value;
		if (corner == 0) { Main.spriteBatch.Draw(pixel, bounds, color); return; }
		var cap = new Rectangle(bounds.X + corner, bounds.Y, bounds.Width - 2 * corner, corner);
		Main.spriteBatch.Draw(pixel, cap, color);
		Main.spriteBatch.Draw(pixel, new Rectangle(bounds.X, bounds.Y + corner, bounds.Width, bounds.Height - 2 * corner), color);
		cap.Y = bounds.Bottom - corner;
		Main.spriteBatch.Draw(pixel, cap, color);
	}

	private static void InfoFrame(Rectangle bounds, Color rim, Color fill, int edge)
	{
		if (!PcUiPalette.Active) {
			InfoPlate(bounds, new Color(23, 29, 48), edge * 2);
			bounds.Inflate(-edge, -edge);
		}
		InfoPlate(bounds, rim, edge);
		bounds.Inflate(-edge, -edge);
		InfoPlate(bounds, fill, edge);
	}

	private static readonly Color InfoHighlight = new(132, 211, 196);
	private static readonly Color InfoMuted = new(89, 104, 131);

	private void DrawInfoPhone()
	{
		var phone = layout.InfoPhone;
		bool mobile = UiTextureAssets.UseMobileTextures;
		bool enabled = infoPanelOpen || VisibleWorldInfoCount > 0;
		if (mobile) InventoryButtonSurface(phone, "SlotGreen", Color.White * (enabled ? .86f : .52f));
		else {
			int edge = Math.Max(1, Math.Min(phone.Bounds.Width, phone.Bounds.Height) / 26);
			if (PcUiPalette.Active)
				InfoFrame(phone, infoPanelOpen ? PcUiPalette.Focus : new Color(78, 129, 74),
					enabled ? new Color(50, 106, 46) : new Color(40, 75, 37), edge);
			else InfoFrame(phone, infoPanelOpen ? InfoHighlight : InfoMuted,
				infoPanelOpen ? new Color(47, 96, 101) : new Color(49, 66, 85), edge);
		}
		if (!DrawElement(phone, Color.White, "InfoPhone")) {
			var item = ContentSamples.ItemsByType[ItemID.CellPhone];
			float side = Math.Min(phone.Bounds.Width, phone.Bounds.Height);
			if (mobile) MobileJoystickSystem.DrawButtonItemIcon(Main.spriteBatch, item, phone.Bounds.Center.ToVector2(),
				side * .64f, Color.White * (enabled ? 1f : .45f));
			else MobileJoystickSystem.DrawItemIcon(Main.spriteBatch, item, phone.Bounds.Center.ToVector2(), side * .8f, Color.White);
		}
		Tooltip(phone, T("LayoutInfoDisplays"));
		if (infoPanelOpen || !Click(phone)) return;
		CancelInventoryGesture();
		infoPage = 0;
		infoPanelOpen = true;
	}

	private void DrawInfoPanel()
	{
		var element = layout.InfoPanel;
		Rectangle panel = element;
		bool pc = PcUiPalette.Active;
		int edge = Math.Max(1, Math.Min(panel.Width, panel.Height) / 84);
		if (!DrawElement(element, Color.White, "Tool"))
			InfoFrame(panel, pc ? PcUiPalette.Trim : new Color(100, 151, 158), pc ? PcUiPalette.Panel : new Color(32, 45, 62), edge);
		var active = ActiveInfoDisplays();
		bool[] hidden = Main.LocalPlayer.hideInfo;
		active.RemoveAll(info => (uint)info.Type >= hidden.Length);
		int pages = Math.Max(1, (active.Count + InfoPageSize - 1) / InfoPageSize);
		infoPage = Math.Clamp(infoPage, 0, pages - 1);

		// Keep three square rows even when a mod adds enough information to need a page button.
		int margin = 3 * edge;
		int gap = 2 * edge;
		int footerHeight = pages > 1 ? Math.Max(1, panel.Height / 6) : 0;
		int cell = Math.Min((panel.Width - 2 * margin - (InfoColumns - 1) * gap) / InfoColumns,
			(panel.Height - 2 * margin - footerHeight - (InfoRows - 1) * gap) / InfoRows);
		if (cell < 1) return;
		int pitch = cell + gap;
		int gridWidth = pitch * InfoColumns - gap;
		int left = panel.Left + (panel.Width - gridWidth) / 2;
		int top = panel.Top + (panel.Height - footerHeight - (pitch * InfoRows - gap)) / 2;
		int firstIndex = infoPage * InfoPageSize;
		for (int i = 0; i < InfoPageSize; i++) {
			Rectangle r = new(left + i % InfoColumns * pitch, top + i / InfoColumns * pitch, cell, cell);
			if (firstIndex + i >= active.Count) {
				InfoFrame(r, pc ? PcUiPalette.Row : new Color(55, 68, 88), pc ? PcUiPalette.Backdrop : new Color(42, 54, 72), edge);
				continue;
			}
			var info = active[firstIndex + i];
			bool off = hidden[info.Type];
			bool pressed = pointerDown && Hover(r);
			if (pc) InfoFrame(r, pressed ? PcUiPalette.Focus : off ? PcUiPalette.Divider : PcUiPalette.Accent,
				off ? PcUiPalette.Row : PcUiPalette.Selected, edge);
			else InfoFrame(r, pressed ? Color.Wheat : off ? InfoMuted : InfoHighlight,
				off ? new Color(52, 63, 82) : new Color(51, 89, 97), edge);
			Texture2D icon = ModContent.Request<Texture2D>(info.Texture).Value;
			float size = r.Width * .70f / Math.Max(icon.Width, icon.Height);
			Main.spriteBatch.Draw(icon, r.Center.ToVector2(), null, off ? Color.Gray : Color.White, 0, icon.Size() / 2, size, SpriteEffects.None, 0);
			int eyeSize = Math.Max(1, r.Width / 3);
			var eye = new Rectangle(r.Right - eyeSize - edge, r.Top + edge, eyeSize, eyeSize);
			InfoPlate(eye, pc ? PcUiPalette.Backdrop : off ? new Color(45, 43, 58) : new Color(36, 63, 71), edge);
			InventoryGlyph(off ? "VisibilityOff" : "VisibilityOn", eye, Color.White, .85f);
			Tooltip(r, info.DisplayName.Value + (off ? T("HiddenSuffix") : T("ShownSuffix")));
			if (Click(r)) {
				hidden[info.Type] = !off;
				Instance.worldInfoPlayer = null;
			}
		}
		if (active.Count == 0)
			Text(T("InfoPhoneEmpty"), new Rectangle(left, top + pitch, gridWidth, cell));
		if (pages > 1) {
			Rectangle next = new(left, panel.Bottom - margin - footerHeight + edge, gridWidth, Math.Max(1, footerHeight - edge));
			InfoFrame(next, pc ? PcUiPalette.Trim : InfoMuted, pc ? PcUiPalette.Button : new Color(43, 62, 80), edge);
			Text($"{infoPage + 1}/{pages}  ›", next, .75f);
			if (Click(next)) infoPage = (infoPage + 1) % pages;
		}
	}
}
