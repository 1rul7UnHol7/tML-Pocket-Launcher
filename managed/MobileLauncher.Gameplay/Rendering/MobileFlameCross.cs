using System;
using System.IO;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using ReLogic.Content;
using Terraria;

namespace MobileJoystick;

internal static class MobileFlameCross
{
	private const string AtlasPath = "Assets/HeldItemFlameCross.png";
	private const int Columns = 8, FrameCount = 48, FrameSize = 64, FrameMilliseconds = 55;
	// Each 64px cell contains a 40px cross face plus room for the animated flames.
	private const float FaceWidth = 40f;
	private static Asset<Texture2D> atlas;

	internal static void Draw(SpriteBatch batch, Vector2 center, float diameter, float opacity = 1f, float brightness = 1f)
	{
		if (diameter <= 0f || opacity <= 0f) return;
		if (atlas == null || atlas.Value.IsDisposed || atlas.Value.GraphicsDevice != batch.GraphicsDevice) {
			Unload();
			using var stream = UiTextureAssets.Open(AtlasPath) ?? throw new FileNotFoundException(AtlasPath);
			atlas = Main.Assets.CreateUntracked<Texture2D>(stream, ".png", AssetRequestMode.ImmediateLoad);
		}
		int frame = (int)((Environment.TickCount64 / FrameMilliseconds) % FrameCount);
		var cell = new Rectangle((frame % Columns) * FrameSize, (frame / Columns) * FrameSize, FrameSize, FrameSize);
		batch.Draw(atlas.Value, center, cell, new Color(brightness, brightness, brightness, 1f) * Math.Clamp(opacity, 0f, 1f), 0f,
			new Vector2(FrameSize / 2f), diameter / FaceWidth, SpriteEffects.None, 0f);
	}

	internal static void Unload()
	{
		atlas?.Dispose();
		atlas = null;
	}
}
