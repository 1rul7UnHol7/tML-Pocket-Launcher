using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;

namespace MobileJoystick;

public partial class MobileMinimapSystem
{
	// A resource pack can replace a texture without changing the selected theme. Keep
	// weak keys so the cache follows the actual artwork and doesn't retain old packs.
	private readonly System.Runtime.CompilerServices.ConditionalWeakTable<Texture2D, MeasuredAperture> apertures = new();
	private sealed record MeasuredAperture(Rectangle Source, Rectangle Visible, Rectangle[] Bands = null);

	private static MeasuredAperture MeasureTexture(Texture2D texture)
	{
		int width = texture.Width, height = texture.Height;
		if (texture.Format != SurfaceFormat.Color || (long)width * height > 1_048_576)
			return new(Rectangle.Empty, texture.Bounds);
		var pixels = new Color[width * height];
		try {
			texture.GetData(pixels);
		} catch (Exception e) when (e is not OutOfMemoryException) {
			MobileControlsSession.Logger.Warn($"Could not read minimap frame pixels; using the theme opening ({e.Message}).");
			return new(Rectangle.Empty, texture.Bounds);
		}
		// Native frames retain their texture padding. Align the visible rim with the meters.
		int left = width, top = height, right = 0, bottom = 0;
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				if (pixels[y * width + x].A == 0) continue;
				left = Math.Min(left, x); top = Math.Min(top, y);
				right = Math.Max(right, x + 1); bottom = Math.Max(bottom, y + 1);
			}
		}
		Rectangle visible = right > left ? new(left, top, right - left, bottom - top) : texture.Bounds;
		Rectangle opening = FindAperture(pixels, width, height, out var bands);
		return new(opening, visible, bands);
	}

	// Only the transparent region connected to the center is the window. A bounding
	// box over all transparent pixels would also include the exterior and leaf tips.
	internal static Rectangle FindAperture(Color[] pixels, int width, int height, out Rectangle[] bands)
	{
		bands = null;
		int cx = width / 2, cy = height / 2, seed = cy * width + cx;
		if (pixels[seed].A >= 128) return Rectangle.Empty;
		int left = cx, right = cx, top = cy, bottom = cy;
		var queue = new int[pixels.Length];
		int count = 0;
		void Visit(int i) {
			if (pixels[i].A >= 128) return;
			pixels[i] = Color.White;
			queue[count++] = i;
		}
		Visit(seed);
		for (int n = 0; n < count; ++n) {
			int i = queue[n], x = i % width, y = i / width;
			// Open artwork has no enclosed window. Use that theme's fallback.
			if (x == 0 || x == width - 1 || y == 0 || y == height - 1) return Rectangle.Empty;
			left = Math.Min(left, x); right = Math.Max(right, x);
			top = Math.Min(top, y); bottom = Math.Max(bottom, y);
			Visit(i - 1); Visit(i + 1); Visit(i - width); Visit(i + width);
		}
		// Keep the actual window, including steps in branch and leaf borders. The
		// bounding box alone also contains transparent pixels outside those rims.
		var window = new bool[pixels.Length];
		for (int n = 0; n < count; n++) window[queue[n]] = true;
		// The flood fill is complete. Reuse its queue to track the latest band at
		// each left edge so multiple spans on a row can all continue downward.
		int[] bandAt = queue;
		Array.Fill(bandAt, -1, left, right - left + 1);
		var runs = new System.Collections.Generic.List<Rectangle>();
		for (int y = top; y <= bottom; y++) {
			for (int x = left; x <= right;) {
				if (!window[y * width + x]) { x++; continue; }
				int start = x++;
				while (x <= right && window[y * width + x]) x++;
				int index = bandAt[start];
				if (index >= 0 && runs[index] is var band && band.Bottom == y && band.Right == x) {
					band.Height++;
					runs[index] = band;
				} else {
					bandAt[start] = runs.Count;
					runs.Add(new Rectangle(start, y, x - start, 1));
				}
			}
		}
		bands = runs.ToArray();
		return new Rectangle(left, top, right - left + 1, bottom - top + 1);
	}

	// X/Y/Z/W are left/top/right/bottom in logical frame units. Compact artwork
	// can map a source pixel to a fraction of a unit, especially on its Y axis.
	private Vector4[] activeBands, cachedBands;
	private readonly Vector4[] fallbackBand = new Vector4[1];
	private MeasuredAperture cachedAperture;
	private Rectangle cachedMobile, cachedImported;
	private bool cachedNative;

	private Rectangle SelectOpening(Texture2D texture, bool native)
	{
		var measured = apertures.GetValue(texture, MeasureTexture);
		if (measured.Bands == null) {
			Rectangle fallback = mobileOpening;
			if (native) {
				var guide = texture.Width == FrameWidth && texture.Height == FrameHeight ? mobileOpening : importedOpening;
				fallback = Rectangle.Intersect(guide, texture.Bounds);
				if (fallback.IsEmpty) fallback = texture.Bounds;
			}
			fallbackBand[0] = Edges(fallback);
			activeBands = fallbackBand;
			return fallback;
		}
		bool sliced = DrawsSliced(texture);
		if (!ReferenceEquals(cachedAperture, measured) || cachedNative != native || cachedMobile != mobileOpening || cachedImported != importedOpening) {
			cachedBands = new Vector4[measured.Bands.Length];
			for (int i = 0; i < cachedBands.Length; i++) {
				var band = measured.Bands[i];
				cachedBands[i] = native ? Edges(band) : ProjectEdges(band, texture.Width, texture.Height, importedOpening, mobileOpening, sliced);
			}
			cachedAperture = measured;
			cachedNative = native;
			cachedMobile = mobileOpening;
			cachedImported = importedOpening;
		}
		activeBands = cachedBands;
		return native ? measured.Source : ProjectAperture(measured.Source, texture.Width, texture.Height, importedOpening, mobileOpening, sliced);
	}

	private static Vector4 Edges(Rectangle r) => new(r.Left, r.Top, r.Right, r.Bottom);

	// Use the same SpriteBatch quad as Draw, with fractional UVs where a band
	// cuts through a scaled map texel. Integer source rectangles would leave seams.
	[System.Runtime.CompilerServices.UnsafeAccessor(System.Runtime.CompilerServices.UnsafeAccessorKind.Method, Name = "PushSprite")]
	private static extern void PushTile(SpriteBatch batch, Texture2D texture, float u, float v, float du, float dv,
		float x, float y, float w, float h, Color color, float originX, float originY, float sin, float cos, float depth, byte effects);

	private void DrawTerrainTile(SpriteBatch batch, Texture2D texture, Vector2 pos, Rectangle? source, Color color,
		float rotation, Vector2 origin, float scale, SpriteEffects effects, float depth)
	{
		if (activeBands == null || source is not { } src || rotation != 0 || origin != Vector2.Zero || effects != SpriteEffects.None || scale <= 0) {
			batch.Draw(texture, pos, source, color, rotation, origin, scale, effects, depth);
			return;
		}
		float endX = pos.X + src.Width * scale, endY = pos.Y + src.Height * scale;
		float du = 1f / (texture.Width * scale), dv = 1f / (texture.Height * scale);
		foreach (var band in activeBands) {
			float x = Math.Max(pos.X, frameBounds.X + band.X), y = Math.Max(pos.Y, frameBounds.Y + band.Y);
			float w = Math.Min(endX, frameBounds.X + band.Z) - x, h = Math.Min(endY, frameBounds.Y + band.W) - y;
			if (w <= 0 || h <= 0) continue;
			PushTile(batch, texture, src.X / (float)texture.Width + (x - pos.X) * du,
				src.Y / (float)texture.Height + (y - pos.Y) * dv, w * du, h * dv,
				x, y, w, h, color, 0f, 0f, 0f, 1f, depth, 0);
		}
	}

	private bool DrawsSliced(Texture2D texture) => (texture.Width != FrameWidth || texture.Height != FrameHeight)
		&& importedOpening.Right < texture.Width && importedOpening.Bottom < texture.Height;

	internal static Vector4 ProjectEdges(Rectangle source, int width, int height, Rectangle imported, Rectangle mobile, bool sliced)
	{
		// Use the same piecewise transform as DrawMobileFrame. The actual hole can
		// extend across the importer's nine-slice guides on any of its four sides.
		static float Edge(int p, int size, int dst, int s1, int s2, int d1, int d2, bool sliced) {
			if (!sliced) return p * (float)dst / size;
			if (p < s1) return p * (float)d1 / s1;
			if (p <= s2) return d1 + (p - s1) * (float)(d2 - d1) / (s2 - s1);
			return d2 + (p - s2) * (float)(dst - d2) / (size - s2);
		}
		float X(int x) => Edge(x, width, FrameWidth, imported.Left, imported.Right, mobile.Left, mobile.Right, sliced);
		float Y(int y) => Edge(y, height, FrameHeight, imported.Top, imported.Bottom, mobile.Top, mobile.Bottom, sliced);
		return new Vector4(X(source.Left), Y(source.Top), X(source.Right), Y(source.Bottom));
	}

	internal static Rectangle ProjectAperture(Rectangle source, int width, int height, Rectangle imported, Rectangle mobile, bool sliced)
	{
		var edges = ProjectEdges(source, width, height, imported, mobile, sliced);
		// Preserve the compact map's camera and tile coverage. The bands clip the final pixels.
		int left = Math.Max(0, (int)MathF.Floor(edges.X) - 1);
		int top = Math.Max(0, (int)MathF.Floor(edges.Y) - 1);
		int right = Math.Min(FrameWidth, (int)MathF.Ceiling(edges.Z) + 1);
		int bottom = Math.Min(FrameHeight, (int)MathF.Ceiling(edges.W) + 1);
		return new Rectangle(left, top, right - left, bottom - top);
	}
}
