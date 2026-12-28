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
		if (!MobileToolbarLayout.DefaultFace(action, textureName)) return false;
		Rectangle face = button.ToolbarFace.Width > 0 ? button.ToolbarFace : bounds;
		if (!glyphOnly && !MobileInterfaceSkin.DrawPanel(batch, face, tint, pressed || selected)) {
			if (UiTextureAssets.UseCalamityTextures)
				batch.Draw(Texture(pressed || selected ? "ToolbarSelected" : "Toolbar"), face, tint);
			else {
				// A saved slot and a transient map key can both have an ID on the same PE toolbar.
				if (MobileControlArtwork.PeArtwork && (button.Id == null || button.ToolbarFace.Width > 0))
					DrawPeSegment(batch, face, button.JoinLeft, button.JoinRight, tint, pressed);
				else {
					bool daylight = Main.dayTime && button.ToolbarFace.Width > 0 && MobileToolbarLayout.ToolbarSlot(action) >= 0;
					DrawSegment(batch, face, button.JoinLeft, button.JoinRight, tint, pressed, daylight);
				}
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

	private static void DrawPeSegment(SpriteBatch batch, Rectangle rect, bool left, bool right, Color tint, bool pressed)
	{
		int rim = Math.Max(1, (int)MathF.Round(rect.Height / 16f));
		if (rect.Width <= 2 * rim || rect.Height <= 2 * rim) return;
		var pixel = TextureAssets.MagicPixel.Value;
		Color edge = tint.MultiplyRGB(new Color(21, 31, 42)) * .9f;
		batch.Draw(pixel, new Rectangle(rect.X, rect.Y + rim, rect.Width, rect.Height - 2 * rim), edge);
		var inner = rect;
		inner.Inflate(-rim, 0);
		batch.Draw(pixel, inner, edge);
		inner.Inflate(0, -rim);
		if (left) { inner.X -= rim / 2; inner.Width += rim / 2; }
		if (right) inner.Width += rim / 2;
		Color paint = tint.MultiplyRGB(pressed ? new Color(67, 101, 121) : new Color(105, 132, 151));
		batch.Draw(pixel, inner, paint);
		batch.Draw(pixel, new Rectangle(inner.X, inner.Y, inner.Width, rim), Color.White * .22f);
		batch.Draw(pixel, new Rectangle(inner.X, inner.Y + rim, rim, inner.Height - rim), Color.White * .15f);
		batch.Draw(pixel, new Rectangle(inner.X, inner.Bottom - rim, inner.Width, rim), Color.Black * .18f);
		batch.Draw(pixel, new Rectangle(inner.Right - rim, inner.Y + rim, rim, inner.Height - 2 * rim), Color.Black * .12f);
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
			Panel(interior, tint.MultiplyRGB(pressed ? new Color(77, 173, 188) : new Color(69, 144, 163)));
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
		const string chatToolbar = "MenuIcons/MobileHud/Toolbar";
		Texture2D texture = name == "Toolbar" && PcUiPalette.Active && UiTextureAssets.HasAsset(chatToolbar)
			? UiTextureAssets.Request(chatToolbar).Value
			: Texture(name == "Toolbar" && UiTextureAssets.UseCalamityTextures ? "EmoteSlot" : name);
		// Corners follow the UI scale, never the stretched panel dimensions.
		MobileMenuFrame.Draw(Main.spriteBatch, texture, bounds, color, scale, 10);
	}
}
