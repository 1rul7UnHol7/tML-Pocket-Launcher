using System;
using System.Collections.Generic;
using System.IO;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

// A control's enamel and trim follow its outline. The action glyph or live item
// is painted separately and never passes through the shape projection.
internal sealed class ControlPlate
{
	private const int Grid = 30;
	private static readonly Dictionary<(UiTextureSource, string), ControlPlate> plates = new();
	private readonly Color[] pixels = new Color[Grid * Grid];
	private readonly bool gilt;

	internal static void Clear() => plates.Clear();

	internal static ControlPlate Get(string name)
	{
		var entry = DefaultControlTextures.FindTexture(name);
		if (entry?.Category != "surface") return null;
		var key = (UiTextureAssets.Source, entry.Id);
		if (plates.TryGetValue(key, out var plate)) return plate;
		try {
			using var stream = UiTextureAssets.OpenDrawing(Path.ChangeExtension(entry.File, null));
			if (stream != null) plate = Read(stream, UiTextureAssets.UseCalamityTextures);
		}
		catch (IOException) { /* A partial extraction can still use the normal shape paint. */ }
		return plates[key] = plate;
	}

	internal static ControlPlate Read(Stream stream, bool gilt)
	{
		using var reader = new BinaryReader(stream, System.Text.Encoding.UTF8, leaveOpen: true);
		if (reader.ReadInt32() != 1) return null;
		int w = reader.ReadInt32(), h = reader.ReadInt32();
		if (w is < 1 or > 512 || h is < 1 or > 512 || stream.Length != 12L + 4L * w * h) return null;
		byte[] bytes = reader.ReadBytes(4 * w * h);
		if (bytes.Length != 4 * w * h) return null;
		return new ControlPlate(bytes, w, h, gilt);
	}

	private ControlPlate(byte[] rgba, int w, int h, bool gilt)
	{
		this.gilt = gilt;
		for (int y = 0; y < Grid; y++) for (int x = 0; x < Grid; x++) {
			int offset = 4 * ((2 * x + 1) * w / (2 * Grid) + (2 * y + 1) * h / (2 * Grid) * w);
			pixels[y * Grid + x] = new Color(rgba[offset], rgba[offset + 1], rgba[offset + 2], rgba[offset + 3]);
		}
	}

	private Color Pixel(int x, int y) => pixels[y * Grid + x];

	internal (Vector2 Offset, float Radius) Rasterize(RalControlStyle.SurfacePaint paint, Vector2 dimensions, Point size, Color[] output)
	{
		// Work on a square pixel grid even after the user unlocks the aspect ratio.
		// Test each polygon edge once per logical cell, not per backing texel.
		float radius = Math.Min(dimensions.X, dimensions.Y) * .5f;
		float unit = radius * 2 / Grid;
		int cols = Math.Clamp((int)MathF.Round(dimensions.X / unit), 1, size.X);
		int rows = Math.Clamp((int)MathF.Round(dimensions.Y / unit), 1, size.Y);
		Vector2 best = Vector2.Zero;
		float fit = paint.IsPolygon ? Math.Max(0, -paint.Distance(new Vector2(.5f))) : radius;
		for (int y = 0; y < rows; y++) for (int x = 0; x < cols; x++) {
			Vector2 uv = new((x + .5f) / cols, (y + .5f) / rows);
			float distance = paint.Distance(uv);
			if (paint.IsPolygon && -distance > fit + unit * .5f) {
				fit = -distance;
				best = (uv - new Vector2(.5f)) * dimensions;
			}
			Color c = distance > 0 ? Color.Transparent :
				paint.SampleArtwork(Sample(uv, -distance / unit), distance, unit);
			int left = x * size.X / cols, right = (x + 1) * size.X / cols;
			int bottom = (y + 1) * size.Y / rows;
			for (int j = y * size.Y / rows; j < bottom; j++)
				Array.Fill(output, c, j * size.X + left, right - left);
		}
		return (best, Math.Min(radius, fit));
	}

	internal Color Sample(Vector2 uv, float depth)
	{
		// Sample along a normal to the edge, so even a diamond retains a
		// continuous metal rim. Keep the clasps at the centre of each side.
		int band = Math.Clamp((int)depth, 0, 14);
		if (!gilt) {
			if (band >= 4) return Pixel(14, Math.Clamp((int)(uv.Y * Grid), 5, 24));
			return uv.X + uv.Y < 1 ? Pixel(14, band) : Pixel(15, 29 - band);
		}
		if (band >= 6) return Pixel(15, Math.Clamp((int)(uv.Y * Grid), 6, 23));
		bool vertical = Math.Abs(uv.Y - .5f) >= Math.Abs(uv.X - .5f);
		int along = Math.Clamp((int)((vertical ? uv.X : uv.Y) * Grid), 6, 23);
		if (vertical) {
			var c = Pixel(along, uv.Y < .5f ? band : 29 - band);
			return c.A == 0 ? Pixel(1, 14) : c;
		}
		// The side rails of the original tile start one cell in.
		return Pixel(uv.X < .5f ? band + 1 : 28 - band, along);
	}
}
