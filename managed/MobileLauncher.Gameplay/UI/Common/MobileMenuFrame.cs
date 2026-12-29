using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;

namespace MobileJoystick;

// Draw the original pixel-art corners without stretching them into the edges.
internal static partial class MobileMenuFrame
{
	internal static Texture2D MenuTexture(string name)
	{
		Texture2D replacement = name switch {
			"Heart" => ResourcePackUi.FromPack(TextureAssets.Heart),
			"Mana" => ResourcePackUi.FromPack(TextureAssets.Mana),
			"PlayerSliderKnob" => ResourcePackUi.FromPack(TextureAssets.ColorSlider),
			_ => null
		};
		return replacement ?? UiTextureAssets.Request("MenuChrome/" + name).Value;
	}

	internal static void DrawMenuPanel(SpriteBatch batch, string name, Rectangle bounds, Color tint, float scale, int corner)
	{
		if (!ResourcePackUi.TryDrawPanel(batch, name, bounds, tint, scale))
			DrawTexture(batch, MenuTexture(name), bounds, tint, scale, corner);
	}

	internal static void DrawSettingsPanel(SpriteBatch batch, MobileMenuLayout layout, float dim)
	{
		if (!UiTextureAssets.UseMobileTextures) {
			batch.Draw(Terraria.GameContent.TextureAssets.MagicPixel.Value,
				new Rectangle(0, 0, Terraria.GameInput.PlayerInput.RealScreenWidth, Terraria.GameInput.PlayerInput.RealScreenHeight),
				Color.Black * dim);
			DrawMenuPanel(batch, "Panel", layout.Panel, Color.White, layout.Scale, 12);
			SettingsDividers(batch, layout);
			return;
		}

		// The PE panel sprite is opaque. The PE list backdrop has the translucent
		// centre needed here, so the world remains visible through the settings.
		if (!ResourcePackUi.TryDrawPanel(batch, "Panel", layout.Panel, Color.White, layout.Scale))
			DrawTexture(batch, MenuTexture("MultiplayerPanel"), layout.Panel, Color.White, layout.Scale, 12);
		var pixel = Terraria.GameContent.TextureAssets.MagicPixel.Value;
		batch.Draw(pixel, layout.At(2, 75, 532, 2), Color.Black * .32f);
		batch.Draw(pixel, layout.At(2, 410, 532, 2), Color.Black * .32f);
	}

	internal static void DrawTab(SpriteBatch batch, int category, Rectangle bounds, bool selected, float scale)
	{
		if (UiTextureAssets.UseMobileTextures) {
			DrawPeTab(batch, MenuTexture("Tab" + category), bounds, selected, scale);
			return;
		}
		DrawMenuPanel(batch, selected ? "PreviewSelected" : "CreationOption", bounds, Color.White, scale, 8);
		int size = (int)(Math.Min(bounds.Width, bounds.Height) * .7f);
		batch.Draw(MenuTexture("Tab" + category), new Rectangle(bounds.Center.X - size / 2, bounds.Center.Y - size / 2, size, size),
			selected ? Color.White : Color.White * .84f);
		if (selected && !PcUiPalette.Active) {
			int step = Math.Max(1, (int)(2 * scale));
			for (int i = 0; i < 3; i++) batch.Draw(TextureAssets.MagicPixel.Value,
				new Rectangle(bounds.Center.X - (3 - i) * step, bounds.Bottom - step + i * step, (6 - 2 * i) * step, step),
				new Color(255, 218, 116));
		}
	}

	private static void DrawPeTab(SpriteBatch batch, Texture2D tab, Rectangle bounds, bool selected, float scale)
	{
		int edge = Math.Max(1, (int)MathF.Round(2 * scale));
		var face = bounds;
		face.Inflate(-edge, -edge);
		if (face.Width < 1 || face.Height < 1) return;
		var pixel = Terraria.GameContent.TextureAssets.MagicPixel.Value;
		bool themed = ResourcePackUi.TryDrawPanel(batch, selected ? "SelectionSelected" : "Button", bounds, Color.White, scale);
		if (!themed) batch.Draw(pixel, bounds, new Color(14, 19, 40) * .9f);
		// Imported tabs already contain a button AND a glyph. Use the interior
		// at its original aspect ratio, extending the flat sides to the hit area.
		bool framed = tab.Width == 64 && tab.Height == 52;
		var source = framed ? new Rectangle(10, 6, 44, 40) : tab.Bounds;
		float fit = Math.Min(face.Width / (float)source.Width, face.Height / (float)source.Height);
		if (!framed) fit = Math.Min(fit, scale);
		int w = Math.Max(1, (int)MathF.Round(source.Width * fit)), h = Math.Max(1, (int)MathF.Round(source.Height * fit));
		var icon = new Rectangle(face.X + (face.Width - w) / 2, face.Y + (face.Height - h) / 2, w, h);
		var tint = selected ? Color.White : new Color(214, 222, 245);
		if (!themed) {
			if (framed) batch.Draw(tab, face, new Rectangle(8, 26, 1, 1), tint);
			else batch.Draw(pixel, face, new Color(63, 82, 151).MultiplyRGB(tint));
		}
		batch.Draw(tab, icon, source, tint);
		if (selected && !themed) batch.Draw(pixel, new Rectangle(face.X, face.Y, face.Width, edge), new Color(112, 141, 211));
	}

	internal static void ToggleBounds(Rectangle row, float scale, out Rectangle off, out Rectangle on)
	{
		int width = Math.Max(2, (int)(130 * scale));
		int height = Math.Max(2, (int)(34 * scale));
		int right = row.Right - (int)(7 * scale);
		off = new Rectangle(right - width, row.Center.Y - height / 2, width / 2, height);
		on = new Rectangle(off.Right, off.Y, width - off.Width, height);
	}

	internal static void Toggle(SpriteBatch batch, Rectangle off, Rectangle on, bool enabled, float scale)
	{
		if (!UiTextureAssets.UseMobileTextures) {
			var active = enabled ? on : off;
			DrawMenuPanel(batch, "Row", Rectangle.Union(off, on), Color.White, scale, 8);
			DrawMenuPanel(batch, enabled ? "SwitchOn" : "ToggleOff", active, Color.White, scale, 8);
			int side = Math.Max(1, (int)(16 * scale));
			batch.Draw(UiTextureAssets.Request(enabled ? "MobileMenu/EditorApply" : "MobileMenu/EditorDiscard").Value,
				new Rectangle(active.X + (int)(5 * scale), active.Center.Y - side / 2, side, side), Color.White);
			return;
		}
		int inset = Math.Max(1, (int)(4 * scale));
		Rectangle background = new(off.X, off.Y + inset, off.Width + on.Width, Math.Max(1, off.Height - 2 * inset));
		DrawMenuPanel(batch, "Button", background, new Color(90, 99, 125), scale, 8);
		DrawMenuPanel(batch, enabled ? "SwitchOn" : "Button", enabled ? on : off,
			enabled ? Color.White : new Color(165, 174, 190), scale, 8);
	}

	internal static Rectangle SliderTrack(Rectangle row, float scale) => new(
		row.X + (int)(305 * scale), row.Center.Y - Math.Max(2, (int)(7 * scale)),
		Math.Max(1, (int)(178 * scale)), Math.Max(4, (int)(14 * scale)));

	internal static void Slider(SpriteBatch batch, Texture2D knob, Rectangle track, float fraction, float scale, MobileSetting item)
	{
		Texture2D pixel = Terraria.GameContent.TextureAssets.MagicPixel.Value;
		bool flatTrack = PcUiPalette.Active && item.TrackColor == null;
		if (!flatTrack) batch.Draw(pixel, track, new Color(8, 11, 20));
		int inset = Math.Max(1, (int)(2 * scale));
		Rectangle inner = new(track.X + inset, track.Y + inset, Math.Max(1, track.Width - inset * 2), Math.Max(1, track.Height - inset * 2));
		if (item.TrackColor == null) {
			DrawTexture(batch, UiTextureAssets.Request("MobileInventory/SliderTrack").Value, track,
				Color.White, scale, UiTextureAssets.UseMobileTextures ? 3 : 6);
			if (!UiTextureAssets.UseMobileTextures) {
				int edge = Math.Max(1, (int)(5 * scale));
				int fill = (int)(MathHelper.Clamp(fraction, 0, 1) * track.Width) - edge;
				fill = Math.Min(fill, track.Width - 2 * edge);
				if (fill > 0) {
					batch.Draw(pixel, new Rectangle(track.X + edge, track.Center.Y - inset, fill, inset * 2),
						flatTrack ? PcUiPalette.Accent : SettingsTrim);
					if (!flatTrack) batch.Draw(pixel, new Rectangle(track.X + edge, track.Center.Y - inset, fill, inset), SettingsValue);
				}
			}
		} else {
			int steps = Math.Min(48, inner.Width);
			var texel = new Rectangle(0, 0, 1, 1);
			for (int i = 0; i < steps; i++) {
				int left = inner.X + i * inner.Width / steps;
				int right = inner.X + (i + 1) * inner.Width / steps;
				float value = MathHelper.Lerp(item.Min, item.Max, i / (float)Math.Max(1, steps - 1));
				batch.Draw(pixel, new Rectangle(left, inner.Y, right - left, inner.Height), texel, item.TrackColor(value));
			}
		}
		int width = Math.Max(1, (int)(25 * scale)), height = Math.Max(1, (int)(32 * scale));
		int x = track.X + (int)(MathHelper.Clamp(fraction, 0, 1) * track.Width);
		batch.Draw(knob, new Rectangle(x - width / 2, track.Center.Y - height / 2, width, height), Color.White);
	}

	// The color page fits two pinned hue sliders and all five remaining controls in the viewport.
	internal static void CursorHeader(SpriteBatch batch, MobileMenuLayout layout, List<MobileSetting> items,
		Action<string, Rectangle> label, Action<MobileSetting, float> change, Vector2 pointer, bool pressed,
		ref bool consumed, ref MobileSetting slider, ref Rectangle sliderBounds)
	{
		Texture2D knob = MenuTexture("PlayerSliderKnob");
		for (int index = 0; index < 2; index++) {
			int y = 84 + index * 40;
			MobileSetting hue = items[index];
			label(hue.Label, layout.At(16, y, 104, 38));
			Rectangle bar = layout.At(172, y + 11, 163, 16);
			if (pressed && !consumed && layout.At(162, y, 183, 38).Contains(pointer.ToPoint())) {
				slider = hue;
				sliderBounds = bar;
				consumed = true;
				change(hue, MathHelper.Clamp((pointer.X - bar.X) / bar.Width, 0f, 1f));
			}
			label(hue.Display(), layout.At(119, y, 46, 38));
			Slider(batch, knob, bar, hue.Read(), layout.Scale, hue);
		}
		label(MobileSettingsCatalog.Text("CursorPreview"), layout.At(353, 82, 161, 29));
		Rectangle swatch = layout.At(353, 112, 161, 49);
		var pixel = Terraria.GameContent.TextureAssets.MagicPixel.Value;
		var texel = new Rectangle(0, 0, 1, 1);
		if (UiTextureAssets.UseMobileTextures) batch.Draw(pixel, swatch, texel, new Color(29, 33, 46));
		else DrawMenuPanel(batch, "Row", swatch, Color.White, layout.Scale, 8);
		int inset = Math.Max(1, (int)((UiTextureAssets.UseMobileTextures ? 2 : 6) * layout.Scale));
		swatch.Inflate(-inset, -inset);
		batch.Draw(pixel, swatch, texel, new Color(97, 104, 120));
		var ring = new Vector2(swatch.Left + swatch.Width * .31f, swatch.Center.Y);
		var cross = new Vector2(swatch.Left + swatch.Width * .69f, swatch.Center.Y);
		MobilePrecisionMagnifier.DrawCursorPreview(batch, ring, cross, 26f * layout.Scale);
	}

	private static readonly MobileCursorStyle[] cursorStyles = {
		MobileCursorStyle.Vanilla, MobileCursorStyle.DottedDiagonalCross, MobileCursorStyle.TickedRing, MobileCursorStyle.HeldItemFlame
	};

	internal static void CursorStyleField(SpriteBatch batch, Rectangle control, Rectangle row, float scale, MobileCursorStyle style)
	{
		var preview = DrawChoiceField(batch, control, row, scale);
		MobilePrecisionMagnifier.DrawCursorStylePreview(batch, preview, style);
	}

	internal static MobileCursorStyle? CursorStylePicker(SpriteBatch batch, MobileMenuLayout layout, MobileCursorStyle selected,
		Action<Rectangle> drawHeading, Func<Rectangle, bool> hit, out Rectangle panel)
	{
		// Two rows keep both icons in a paired preview at the same size as the original cards.
		panel = layout.At(124, 106, 288, 268);
		DrawMenuPanel(batch, "CreationPopup", panel, Color.White, layout.Scale, 12);
		drawHeading(layout.At(136, 112, 264, 42));
		MobileCursorStyle? picked = null;
		for (int i = 0; i < cursorStyles.Length; i++) {
			MobileCursorStyle style = cursorStyles[i];
			int x = 136 + (i % 2) * 136;
			int y = 160 + (i / 2) * 104;
			Rectangle card = layout.At(x, y, 128, 96);
			DrawSettingsOption(batch, card, layout.Scale, style == selected, true, preview: true);
			MobilePrecisionMagnifier.DrawCursorStylePreview(batch, layout.At(x + 10, y + 14, 108, 68), style);
			if (hit(card)) picked = style;
		}
		return picked;
	}

	internal static void DropdownDivider(SpriteBatch batch, Rectangle row, float scale)
	{
		int width = Math.Max(1, (int)MathF.Round(2 * scale));
		int x = row.Right - (int)(44 * scale);
		int inset = Math.Max(1, (int)(3 * scale));
		batch.Draw(Terraria.GameContent.TextureAssets.MagicPixel.Value,
			new Rectangle(x, row.Top + inset, width, row.Height - inset * 2),
			UiTextureAssets.Source switch {
				UiTextureSource.Fargo => FargoPalette.Trim,
				UiTextureSource.Calamity => new Color(171, 81, 44),
				_ => new Color(66, 86, 151)
			});
	}

	internal static void Draw(SpriteBatch batch, Texture2D texture, Rectangle destination, Color tint, float scale, int corner = 20, Color? bottomTint = null)
	{
		if (MobileInterfaceSkin.DrawPanel(batch, destination, tint, bottomTint.HasValue)) return;
		DrawTexture(batch, texture, destination, tint, scale, corner, bottomTint);
	}

	internal static void DrawTexture(SpriteBatch batch, Texture2D texture, Rectangle destination, Color tint, float scale, int corner, Color? bottomTint = null)
	{
		int sourceX = Math.Min(corner, texture.Width / 2);
		int sourceY = Math.Min(corner, texture.Height / 2);
		int edgeX = Math.Min(Math.Max(1, (int)MathF.Round(sourceX * scale)), destination.Width / 2);
		int edgeY = Math.Min(Math.Max(1, (int)MathF.Round(sourceY * scale)), destination.Height / 2);
		ReadOnlySpan<int> sx = [0, sourceX, texture.Width - sourceX, texture.Width];
		ReadOnlySpan<int> sy = [0, sourceY, texture.Height - sourceY, texture.Height];
		ReadOnlySpan<int> dx = [destination.Left, destination.Left + edgeX, destination.Right - edgeX, destination.Right];
		ReadOnlySpan<int> dy = [destination.Top, destination.Top + edgeY, destination.Bottom - edgeY, destination.Bottom];
		for (int y = 0; y < 3; y++) for (int x = 0; x < 3; x++) {
			if (dx[x + 1] <= dx[x] || dy[y + 1] <= dy[y] || sx[x + 1] <= sx[x] || sy[y + 1] <= sy[y]) continue;
			if (bottomTint.HasValue) {
				// Shade the original sprite mask, including its pixel corners. An
				// unmasked rectangle here would reintroduce square corner fringes.
				for (int row = dy[y]; row < dy[y + 1]; row++) {
					int sourceRow = sy[y] + (row - dy[y]) * (sy[y + 1] - sy[y]) / (dy[y + 1] - dy[y]);
					Color shade = Color.Lerp(tint, bottomTint.Value, (row - destination.Top) / (float)System.Math.Max(1, destination.Height - 1));
					batch.Draw(texture, new Rectangle(dx[x], row, dx[x + 1] - dx[x], 1),
						new Rectangle(sx[x], sourceRow, sx[x + 1] - sx[x], 1), shade);
				}
				continue;
			}
			batch.Draw(texture, new Rectangle(dx[x], dy[y], dx[x + 1] - dx[x], dy[y + 1] - dy[y]),
				new Rectangle(sx[x], sy[y], sx[x + 1] - sx[x], sy[y + 1] - sy[y]), tint);
		}
	}
}
