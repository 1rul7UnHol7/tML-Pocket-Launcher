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

	// Derive shared edges from each layout, without changing the saved anchors.
	internal static void JoinToolbar(MobileControlButton[] buttons)
	{
		for (int i = 0; i < buttons.Length; i++) {
			var button = buttons[i];
			if (!StockButton(button)) continue;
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
			DrawSegment(batch, face, button.JoinLeft, button.JoinRight, tint, pressed);
		}
		Color ink = action == MobileControlAction.PerformanceDisplay && selected ? tint.MultiplyRGB(new Color(255, 207, 104))
			: pressed ? tint : tint * .95f;
		Vector2 center = new(bounds.X + bounds.Width * .5f, bounds.Y + bounds.Height * .5f);
		float size = Math.Min(bounds.Width, bounds.Height) * .72f;
		if (opacityButton || !DefaultControlTextures.TryDraw(batch, glyph, center, size, ink))
			MobileControlArtwork.DrawActionIcon(batch, action, center, size, selected ? tint.MultiplyRGB(new Color(244, 218, 106)) : ink);
		return true;
	}

	// Two stepped corners on exposed ends, one shared dark separator per join.
	private static void DrawSegment(SpriteBatch batch, Rectangle rect, bool left, bool right, Color tint, bool pressed)
	{
		if (UiTextureAssets.UseMobileTextures) {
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
		int unit = Math.Max(1, rect.Height / 20);
		var edge = tint.MultiplyRGB(new Color(23, 34, 47));
		var fill = tint.MultiplyRGB(pressed ? new Color(114, 163, 182) : new Color(77, 111, 132));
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
		Panel(rect, edge);
		Panel(new Rectangle(rect.X + (left ? 0 : unit), rect.Y + unit,
			rect.Width - (left ? 0 : unit) - unit, rect.Height - 2 * unit), fill);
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
		Texture2D texture = Texture(name);
		// Corners follow the UI scale, never the stretched panel dimensions.
		MobileMenuFrame.Draw(Main.spriteBatch, texture, bounds, color, scale, 10);
	}
}
