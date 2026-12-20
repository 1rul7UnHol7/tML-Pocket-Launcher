using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using ReLogic.Content;
using Terraria;
using Terraria.GameContent;

namespace MobileJoystick;

internal static class MobileHudArtwork
{
	internal static Texture2D Texture(string name) => UiTextureAssets.Request(
		"MobileJoystick/Assets/MobileHud/" + name, AssetRequestMode.ImmediateLoad).Value;

	private static bool StockButton(MobileControlButton b) =>
		b.Launcher == null && (b.Appearance == null || b.Appearance.GameSurface) && string.IsNullOrEmpty(b.CustomTexture)
		&& MobileJoystickLayout.IsToolbarButton(b) && DefaultFace(b.Action, b.TextureName);

	private static bool DefaultFace(MobileControlAction action, string name) =>
		MobileControlArtwork.UsesDefaultTexture(name, MobileJoystickLayout.GetDefaultTexture(action))
		|| action == MobileControlAction.Chat && MobileControlArtwork.UsesDefaultTexture(name, "Chat");

	private static int ToolbarSlot(MobileControlAction action) => action switch {
		MobileControlAction.PerformanceDisplay => 0,
		MobileControlAction.Chat => 1,
		MobileControlAction.MapStyle => 2,
		MobileControlAction.Map => 3,
		_ => -1
	};

	// Derive shared edges from each layout, without changing the saved anchors.
	internal static void JoinToolbar(MobileControlButton[] buttons)
	{
		Span<int> row = stackalloc int[4] { -1, -1, -1, -1 };
		for (int i = 0; i < buttons.Length; i++) {
			var button = buttons[i];
			if (!StockButton(button)) continue;
			int slot = ToolbarSlot(button.Action);
			if (slot >= 0) row[slot] = row[slot] == -1 ? i : -2;
			Rectangle r = button.Bounds;
			int left = r.Left, right = r.Right;
			bool joinLeft = false, joinRight = false;
			for (int j = 0; j < buttons.Length; j++) {
				if (i == j || !StockButton(buttons[j])) continue;
				Rectangle other = buttons[j].Bounds;
				if (Math.Abs(r.Top - other.Top) > 2 || Math.Abs(r.Bottom - other.Bottom) > 2) continue;
				int gap = Math.Min(r.Width, other.Width) * 2 / 5;
				if (other.Left - r.Right >= -2 && other.Left - r.Right <= gap) {
					right = (r.Right + other.Left) / 2;
					joinRight = true;
				}
				if (r.Left - other.Right >= -2 && r.Left - other.Right <= gap) {
					left = (other.Right + r.Left) / 2;
					joinLeft = true;
				}
			}
			buttons[i] = button with { ToolbarFace = new Rectangle(left, r.Y, right - left, r.Height),
				JoinLeft = joinLeft, JoinRight = joinRight };
		}

		// Older layouts can have gaps. Keep the outside edges and the centre seam
		// fixed, letting only the end caps absorb spacing between the four buttons.
		foreach (int index in row) if (index < 0) return;
		for (int i = 1; i < row.Length; i++) {
			var prev = buttons[row[i - 1]];
			var next = buttons[row[i]];
			if (!prev.JoinRight || !next.JoinLeft || prev.ToolbarFace.Right != next.ToolbarFace.Left ||
				prev.Bounds.Height != next.Bounds.Height || prev.Bounds.Top != next.Bounds.Top) return;
		}
		Rectangle first = buttons[row[0]].ToolbarFace, last = buttons[row[3]].ToolbarFace;
		int seam = buttons[row[1]].ToolbarFace.Right, side = first.Height;
		if (seam - side <= first.Left || seam + side >= last.Right) return;
		Span<int> edges = stackalloc int[5] { first.Left, seam - side, seam, seam + side, last.Right };
		for (int i = 0; i < row.Length; i++)
			buttons[row[i]] = buttons[row[i]] with { ToolbarFace = new Rectangle(edges[i], first.Top, edges[i + 1] - edges[i], side) };
	}

	internal static bool DrawToolbar(MobileControlButton button, bool pressed = false) =>
		DrawToolbar(Main.spriteBatch, button, pressed);

	internal static bool DrawToolbar(SpriteBatch batch, MobileControlButton button, bool pressed) =>
		DrawToolbar(batch, button.Action, button.TextureName, button.Bounds, Color.White, pressed, button);

	internal static bool DrawToolbar(SpriteBatch batch, MobileControlAction action, string textureName,
		Rectangle bounds, Color tint, bool pressed, MobileControlButton button = default, bool glyphOnly = false)
	{
		var (glyph, selected) = action switch {
			MobileControlAction.EditCurrentPage => ("EditCurrentPageGlyph", false),
			MobileControlAction.PerformanceDisplay => ("PerformanceGlyph", MobilePerformanceHud.Visible),
			MobileControlAction.KeyboardPanel => ("KeyboardGlyph", InputDeviceHud.KeyboardOpen),
			MobileControlAction.MousePanel => ("MouseMiddleGlyph", InputDeviceHud.MouseOpen),
			MobileControlAction.Chat => MobileChatSystem.IsOpen ? ("HudChatSelected", true) : ("HudChat", false),
			MobileControlAction.MapStyle => Main.mapStyle is 1 or 2 && !Main.mapFullscreen ? ("HudMinimapSelected", true) : ("HudMinimap", false),
			MobileControlAction.Map => Main.mapFullscreen ? ("HudMapSelected", true) : ("HudMap", false),
			_ => (null, false)
		};
		bool opacityButton = action is MobileControlAction.MapAlphaDown or MobileControlAction.MapAlphaUp;
		if (glyph == null && !opacityButton) return false;
		// Saved default layouts use Chat, while new action bindings use ChatBubble.
		if (!DefaultFace(action, textureName)) return false;
		Rectangle face = button.ToolbarFace.Width > 0 ? button.ToolbarFace : bounds;
		if (!glyphOnly && !MobileInterfaceSkin.DrawPanel(batch, face, tint, pressed || selected)) {
			if (UiTextureAssets.UseCalamityTextures)
				batch.Draw(Texture(pressed || selected ? "ToolbarSelected" : "Toolbar"), face, tint);
			else {
				bool daylight = Main.dayTime && button.ToolbarFace.Width > 0 && ToolbarSlot(action) >= 0;
				DrawSegment(batch, face, button.JoinLeft, button.JoinRight, tint, pressed, daylight);
			}
		}
		Color ink = action == MobileControlAction.PerformanceDisplay && selected ? tint.MultiplyRGB(new Color(255, 207, 104))
			: pressed ? tint : tint * .95f;
		Vector2 center = MobileHotbarLayout.ButtonCenter(face);
		float size = Math.Min(face.Width, face.Height) * (UiTextureAssets.UseCalamityTextures && !glyphOnly ? 2f / 3f : .72f);
		if (opacityButton || !DefaultControlTextures.TryDraw(batch, glyph, center, size, ink))
			MobileControlArtwork.DrawActionIcon(batch, action, center, size, selected ? tint.MultiplyRGB(new Color(244, 218, 106)) : ink);
		return true;
	}

	internal static void DrawTitleCorners(SpriteBatch batch, int width, int height)
	{
		Texture2D thorn = Texture("Thorn");
		int size = Math.Max(1, Math.Min(width, height) / 8);
		int gap = size / 10;
		for (int i = 0; i < 4; i++) {
			bool right = (i & 1) != 0, bottom = (i & 2) != 0;
			var bounds = new Rectangle(right ? width - size - gap : gap, bottom ? height - size - gap : gap, size, size);
			var flip = (right ? SpriteEffects.FlipHorizontally : SpriteEffects.None)
				| (bottom ? SpriteEffects.FlipVertically : SpriteEffects.None);
			batch.Draw(thorn, bounds, null, Color.White, 0f, Vector2.Zero, flip, 0f);
		}
	}

	private static (int Unit, Color Edge, Rectangle Interior) SegmentFrame(Rectangle rect, bool left, bool daylight)
	{
		int unit = Math.Max(1, rect.Height / (daylight ? 40 : 20));
		int inset = daylight || !left ? unit : 0;
		Color edge = daylight ? new Color(54, 87, 106) : new Color(23, 34, 47);
		return (unit, edge, new Rectangle(rect.X + inset, rect.Y + unit,
			rect.Width - inset - unit, rect.Height - 2 * unit));
	}

	// The 36px PE tile has a 2px black rim and a further 2px shadow at the bottom.
	// Sample its middle strip so the original highlight survives without a second rim.
	private static Rectangle DayToolbarSource(int width, int height)
	{
		int cap = width / 4, rim = height / 18;
		return new Rectangle(cap, rim, width - 2 * cap, height - 3 * rim);
	}

	private static void DrawSegment(SpriteBatch batch, Rectangle rect, bool left, bool right, Color tint, bool pressed, bool daylight)
	{
		if (UiTextureAssets.UseMobileTextures && !daylight) {
			// Crop only the joined ends. The outer caps retain the PE toolbar corners.
			var toolbar = Texture("Toolbar");
			int cap = Math.Max(1, toolbar.Width / 4);
			var source = new Rectangle(left ? cap : 0, 0,
				Math.Max(1, toolbar.Width - (left ? cap : 0) - (right ? cap : 0)), toolbar.Height);
			batch.Draw(toolbar, rect, source, pressed ? tint * .75f : tint);
			if (right) batch.Draw(TextureAssets.MagicPixel.Value,
				new Rectangle(rect.Right - 1, rect.Y, 1, rect.Height), Color.Black * (.45f * tint.A / 255f));
			return;
		}
		var (unit, edge, interior) = SegmentFrame(rect, left, daylight);
		void Band(Rectangle r, int y, int h, int inset, Color color) {
			int l = left ? 0 : inset, w = r.Width - l - (right ? 0 : inset);
			if (w > 0 && h > 0) batch.Draw(TextureAssets.MagicPixel.Value, new Rectangle(r.X + l, y, w, h), color);
		}
		void Panel(Rectangle r, Color color) {
			if (left && right || r.Height < 6 * unit) { Band(r, r.Y, r.Height, 0, color); return; }
			Band(r, r.Top, unit, 3 * unit, color);
			Band(r, r.Top + unit, unit * 2, unit, color);
			Band(r, r.Top + 3 * unit, r.Height - 6 * unit, 0, color);
			Band(r, r.Bottom - 3 * unit, unit * 2, unit, color);
			Band(r, r.Bottom - unit, unit, 3 * unit, color);
		}
		Panel(rect, tint.MultiplyRGB(edge));
		if (interior.Width <= 0 || interior.Height <= 0) return;
		if (UiTextureAssets.UseMobileTextures) {
			var toolbar = Texture("Toolbar");
			batch.Draw(toolbar, interior, DayToolbarSource(toolbar.Width, toolbar.Height), pressed ? tint * .75f : tint);
		} else {
			Panel(interior, tint.MultiplyRGB(pressed ? new Color(114, 163, 182) : new Color(77, 111, 132)));
		}
	}

	internal static void Icon(string name, Rectangle bounds, Color color, float fraction = .8f)
	{
		Texture2D texture = Texture(name);
		Main.spriteBatch.Draw(texture, bounds.Center.ToVector2(), null, color, 0f, texture.Size() * .5f,
			Math.Min(bounds.Width, bounds.Height) * fraction / Math.Max(texture.Width, texture.Height), SpriteEffects.None, 0f);
	}

	internal static void Nine(string name, Rectangle bounds, Color color, float scale)
	{
		if (MobileInterfaceSkin.DrawPanel(Main.spriteBatch, bounds, color, name == "EmoteHeader")) return;
		// Chat tabs stretch horizontally. Keep the square ruby clasp on the HUD buttons.
		Texture2D texture = Texture(name == "Toolbar" && UiTextureAssets.UseCalamityTextures ? "EmoteSlot" : name);
		// Corners follow the UI scale, never the stretched panel dimensions.
		MobileMenuFrame.Draw(Main.spriteBatch, texture, bounds, color, scale, 10);
	}
}
