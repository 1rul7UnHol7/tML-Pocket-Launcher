using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;

namespace MobileJoystick;

// Coordinates here are in the mod's UIKit units, before Terraria's UI matrix.
internal readonly record struct LegacyUiTransform(float Scale, Vector2 Offset, bool ClipSlidingWindow = false)
{
	private static RasterizerState slidingClip;
	private static SpriteBatch clippedBatch;
	private static Rectangle activeClip;
	internal static bool HasSlidingClip => clippedBatch != null;
	internal static Rectangle IntersectClip(SpriteBatch batch, Rectangle clip) => batch == clippedBatch ? Rectangle.Intersect(clip, activeClip) : clip;
	internal static void KeepSlidingClip(SpriteBatch batch, ref RasterizerState rasterizer)
	{
		if (batch != clippedBatch || batch.GraphicsDevice.GetRenderTargetsNoAllocEXT(null) != 0) return;
		if (rasterizer?.ScissorTestEnable != true) rasterizer = slidingClip;
	}
	internal static void Unload() { clippedBatch = null; slidingClip?.Dispose(); slidingClip = null; }
	internal static LegacyUiTransform Identity => new(1f, Vector2.Zero);
	internal Rectangle Clip(Rectangle screen, float uiScale)
	{
		var min = Offset * uiScale;
		var max = min + new Vector2(screen.Width, screen.Height) * Scale;
		var origin = new Point((int)MathF.Floor(min.X), (int)MathF.Floor(min.Y));
		return Rectangle.Intersect(screen, new Rectangle(origin.X, origin.Y, (int)MathF.Ceiling(max.X) - origin.X, (int)MathF.Ceiling(max.Y) - origin.Y));
	}
	internal Vector2 Place(Vector2 point) => point * Scale + Offset;
	internal PointerScope MapPointer() => new(this);
	internal DrawScope BeginDraw(SpriteBatch batch) => new(this, batch);

	internal readonly struct PointerScope : IDisposable
	{
		private readonly int x, y, lastX, lastY;
		internal PointerScope(LegacyUiTransform transform)
		{
			x = Main.mouseX; y = Main.mouseY;
			lastX = Main.lastMouseX; lastY = Main.lastMouseY;
			if (!float.IsFinite(transform.Scale) || transform.Scale <= 0) return;
			Vector2 local = (new Vector2(x, y) - transform.Offset) / transform.Scale;
			Vector2 previous = (new Vector2(lastX, lastY) - transform.Offset) / transform.Scale;
			Main.mouseX = (int)MathF.Round(local.X); Main.mouseY = (int)MathF.Round(local.Y);
			Main.lastMouseX = (int)MathF.Round(previous.X); Main.lastMouseY = (int)MathF.Round(previous.Y);
		}
		public void Dispose() {
			Main.mouseX = x; Main.mouseY = y;
			Main.lastMouseX = lastX; Main.lastMouseY = lastY;
		}
	}

	internal readonly struct DrawScope : IDisposable
	{
		private readonly SpriteBatch batch;
		private readonly SpriteBatch previousClippedBatch;
		private readonly Rectangle previousActiveClip;
		private readonly Matrix original, originalUi;
		private readonly RasterizerState originalRaster;
		private readonly Rectangle originalClip;
		internal DrawScope(LegacyUiTransform transform, SpriteBatch batch)
		{
			this.batch = batch;
			previousClippedBatch = clippedBatch;
			previousActiveClip = activeClip;
			original = MobileItemDrawing.Transform(batch);
			originalUi = Main.UIScaleMatrix;
			Matrix local = Matrix.CreateScale(transform.Scale, transform.Scale, 1f) * Matrix.CreateTranslation(transform.Offset.X, transform.Offset.Y, 0f);
			originalRaster = MobileItemDrawing.Rasterizer(batch);
			originalClip = batch.GraphicsDevice.ScissorRectangle;
			Rectangle? clip = null;
			RasterizerState raster = originalRaster;
			if (transform.ClipSlidingWindow) {
				clip = transform.Clip(batch.GraphicsDevice.Viewport.Bounds, Main.UIScale);
				slidingClip ??= new RasterizerState { ScissorTestEnable = true, CullMode = CullMode.None };
				if (originalRaster?.ScissorTestEnable == true) clip = Rectangle.Intersect(originalClip, clip.Value);
				else raster = slidingClip;
			}
			MobileItemDrawing.RestartWithTransform(batch, local * original, raster, clip);
			// UIKit scroll views use this matrix for both their nested Begin and their screen-space scissor.
			MobileItemDrawing.UiMatrix(null) = local * originalUi;
			if (clip.HasValue) { clippedBatch = batch; activeClip = clip.Value; }
		}
		public void Dispose()
		{
			clippedBatch = previousClippedBatch;
			activeClip = previousActiveClip;
			MobileItemDrawing.UiMatrix(null) = originalUi;
			MobileItemDrawing.RestartWithTransform(batch, original, originalRaster, originalClip);
		}
	}
}
