using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;

namespace MobileJoystick;

// The two drawn themes share a 96-pixel dial. PE continues to use its own
// extracted ring, and imported controls can still supply their own surface.
internal static class RadialArtwork
{
	internal const float FourWayOrbit = 1.9f;
	private static readonly string[] Focus = {
		"Radial/Focus4", "Radial/Focus5", "Radial/Focus6", "Radial/Focus7", "Radial/Focus8",
		"Radial/Focus9", "Radial/Focus10", "Radial/Focus11", "Radial/Focus12"
	};

	internal static bool Available => !UiTextureAssets.UseMobileTextures && UiTextureAssets.HasAsset("Radial/Dial");

	private static void Layer(SpriteBatch batch, Texture2D texture, Vector2 center, float size, float angle, Color tint, float pivot = .5f)
		=> batch.Draw(texture, center, null, tint, angle, new Vector2(texture.Width * .5f, texture.Height * pivot),
			size / texture.Width, SpriteEffects.None, 0);

	internal static void Hub(SpriteBatch batch, Vector2 center, float size, Color tint)
		=> Layer(batch, UiTextureAssets.Request("Radial/Hub").Value, center, size, 0, tint);

	internal static void Draw(SpriteBatch batch, Vector2 center, float diameter, Color tint, RadialPose pose,
		int count = 4, float rotation = 0, MobileLauncherControl style = null, float closedSize = 0)
	{
		float pitch = diameter / 96f;
		float step = MathHelper.TwoPi / count;
		// A short turn of the outer rail settles before the symbols. The
		// spokes and focus always agree with the actual input directions.
		Layer(batch, UiTextureAssets.Request("Radial/Dial").Value, center, diameter,
			rotation - .18f * (1f - pose.Travel), tint);
		if ((uint)pose.Selected < count) {
			Color focus = style == null ? Color.White : LauncherControlArtwork.ColorValue(style.Data, "selectedColor", 0x99ffffff);
			if (focus == new Color(255, 255, 255, 153)) focus = Color.White;
			Layer(batch, UiTextureAssets.Request(Focus[count - 4]).Value, center, pitch * 64f,
				rotation + step * pose.Selected, tint.MultiplyRGB(focus) * (focus.A / 255f), .75f);
		}
		if (style?.Flag("showDividers", true) != false) {
			Color ink = style == null ? Color.White : LauncherControlArtwork.ColorValue(style.Data, "dividerColor", 0x66ffffff);
			if (ink == new Color(255, 255, 255, 102)) ink = Color.White;
			var divider = UiTextureAssets.Request("Radial/Divider").Value;
			for (int i = 0; i < count; i++) {
				float angle = rotation + step * (i + .5f);
				Vector2 axis = new(MathF.Sin(angle), -MathF.Cos(angle));
				Layer(batch, divider, center + axis * (15f * pitch), 28f * pitch, angle, tint.MultiplyRGB(ink) * (ink.A / 255f), 1f);
			}
		}
		// Keep the crystal near its resting size while the rim opens around it.
		Hub(batch, center, MathHelper.Lerp(closedSize, pitch * 30f, pose.Travel), tint);
	}
}
