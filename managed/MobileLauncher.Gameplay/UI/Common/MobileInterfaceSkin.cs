using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria.GameContent;
using Terraria;

namespace MobileJoystick;

internal static class MobileInterfaceSkin
{
	private static string Style => UiTextureAssets.Source switch {
		UiTextureSource.Compact => "compact",
		UiTextureSource.Pc when !Main.gameMenu => MobileJoystickConfig.Instance?.InterfaceLayout?.Style,
		_ => null
	};
	internal static bool Active => Style is "compact" or "calamity" or "player";
	internal static bool DrawPanel(SpriteBatch batch, Rectangle bounds, Color tint, bool accent = false)
	{
		string style = Style;
		if (style is not ("compact" or "calamity" or "player") || bounds.Width < 1 || bounds.Height < 1) return false;
		bool player = style == "player";
		Color fill = player ? (accent ? new Color(104, 84, 154) : new Color(67, 67, 73)) : new Color(41, 44, 49);
		Color rim = player ? (accent ? new Color(224, 200, 138) : new Color(37, 37, 43))
			: (accent ? new Color(229, 232, 235) : new Color(166, 172, 176));
		float alpha = tint.A / 255f;
		Color shade = Color.Lerp(Color.White, new Color(tint.R, tint.G, tint.B), .3f);
		fill = fill.MultiplyRGB(shade) * (alpha * (player ? .87f : .78f));
		rim *= alpha * (player ? .95f : .75f);
		var pixel = TextureAssets.MagicPixel.Value;
		int border = Math.Clamp(Math.Min(bounds.Width, bounds.Height) / 25, 1, player ? 3 : 2);
		batch.Draw(pixel, bounds, fill);
		batch.Draw(pixel, new Rectangle(bounds.X, bounds.Y, bounds.Width, border), rim);
		batch.Draw(pixel, new Rectangle(bounds.X, bounds.Bottom - border, bounds.Width, border), rim);
		int middle = bounds.Height - border * 2;
		if (middle > 0) {
			batch.Draw(pixel, new Rectangle(bounds.X, bounds.Y + border, border, middle), rim);
			batch.Draw(pixel, new Rectangle(bounds.Right - border, bounds.Y + border, border, middle), rim);
		}
		return true;
	}
}
