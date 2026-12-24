using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria.DataStructures;
using Terraria.ModLoader;

namespace MobileJoystick;

// Tint only the generated Pocket atlas. The game's texture and all mod textures
// remain immutable. Use tML's own draw for the icon, shield and health text.
internal sealed class MobileBossBarPalette : IDisposable
{
	private readonly record struct Sample(Texture2D Atlas, Texture2D Icon, Rectangle Frame, bool Compact);
	private readonly Dictionary<Texture2D, Color> colors = new();
	private Sample pending, ready;
	private Sample pendingColor;
	private Texture2D replacement;
	private bool unavailable;
	private bool compact;
	private Texture2D original;
	private const int Width = 516, Height = 348;
	internal static readonly Color Red = new(201, 92, 113);

	internal Color SampleColor(Texture2D icon, Rectangle frame)
	{
		if (icon == null || icon.IsDisposed) return Red;
		if (colors.TryGetValue(icon, out Color cached)) return cached;
		pendingColor = new Sample(null, icon, frame.Width > 0 && frame.Height > 0 ? frame : icon.Bounds, false);
		return Red;
	}

	internal void Apply(ref BossBarDrawParams data, bool thin)
	{
		if (unavailable || data.BarColor != Color.White || data.IconTexture == null ||
			data.BarTexture == null || data.BarTexture.Width != Width || data.BarTexture.Height != Height) return;
		var stock = BossBarLoader.VanillaBossBarTexture;
		if (stock.Source is not PeTextureSource || stock.Value != data.BarTexture) return;
		// Use the first frame of animated icons as a stable color for each texture.
		if (ready.Atlas == data.BarTexture && ready.Icon == data.IconTexture && ready.Compact == thin &&
			replacement is { IsDisposed: false }) {
			data.BarTexture = replacement;
			return;
		}
		pending = new Sample(data.BarTexture, data.IconTexture, data.IconFrame, thin);
	}

	internal void Update()
	{
		var colorSample = pendingColor;
		if (colorSample.Icon != null) {
			pendingColor = default;
			if (!colorSample.Icon.IsDisposed) SampleIconColor(colorSample.Icon, colorSample.Frame);
		}
		var sample = pending;
		if (unavailable || sample.Atlas == null) return;
		pending = default;
		if (sample.Atlas.IsDisposed || sample.Icon.IsDisposed) return;
		try {
			if (original != sample.Atlas || replacement == null || replacement.IsDisposed || compact != sample.Compact) {
				if (sample.Atlas.Format != SurfaceFormat.Color) { unavailable = true; return; }
				var pixels = new Color[Width * Height];
				sample.Atlas.GetData(pixels);
				if (!Prepare(pixels, sample.Compact)) { unavailable = true; return; }
				replacement?.Dispose();
				replacement = new Texture2D(sample.Atlas.GraphicsDevice, Width, Height);
				replacement.SetData(pixels);
				original = sample.Atlas;
				compact = sample.Compact;
			}
			Color color = SampleIconColor(sample.Icon, sample.Frame);
			var strip = new Color[44];
			FillStrip(strip, color, compact);
			replacement.SetData(0, new Rectangle(32, 140, 2, 22), strip, 0, strip.Length);
			ready = sample;
		}
		catch (Exception e) {
			unavailable = true;
			MobileControlsSession.Logger.Warn("Keeping the original Pocket boss bar texture", e);
		}
	}

	private Color SampleIconColor(Texture2D icon, Rectangle frame)
	{
		if (colors.TryGetValue(icon, out Color color)) return color;
		color = Red;
		if (icon.Format == SurfaceFormat.Color && frame.Width is > 0 and <= 128 &&
			frame.Height is > 0 and <= 128 && icon.Bounds.Contains(frame)) {
			try {
				var pixels = new Color[frame.Width * frame.Height];
				icon.GetData(0, frame, pixels, 0, pixels.Length);
				color = Accent(pixels);
			}
			catch (Exception e) {
				MobileControlsSession.Logger.Warn("Using default Pocket boss bar color for unreadable icon", e);
			}
		}
		if (colors.Count >= 64) colors.Clear();
		colors[icon] = color;
		return color;
	}

	internal static void FillStrip(Span<Color> strip, Color color, bool compact)
	{
		for (int y = 0; y < 22; y++) {
			Color c;
			if (compact && (y < 4 || y >= 18)) c = Color.Transparent;
			else {
				bool highlight = compact ? y < 6 : y < 3;
				c = highlight ? Color.Lerp(color, Color.White, .65f) : Color.Lerp(color, Color.Black, y * .012f);
			}
			strip[y * 2] = strip[y * 2 + 1] = c;
		}
	}

	// MobileUiTextures.bossBar writes six 58px rows. Check its fill and shield
	// colors before changing anything, even when the source is a converted install.
	internal static bool Prepare(Span<Color> pixels, bool compact)
	{
		if (pixels.Length != Width * Height || pixels[145 * Width + 32] != Red ||
			pixels[319 * Width + 32] != new Color(111, 215, 189)) return false;
		if (compact) {
			pixels.Slice(0, Width * 58).Clear();
			for (int row = 1; row < 6; row++) {
				int offset = row * 58 + 24;
				pixels.Slice(offset * Width, 4 * Width).Clear();
				pixels.Slice((offset + 18) * Width, 4 * Width).Clear();
			}
		}
		return true;
	}

	internal static Color Accent(ReadOnlySpan<Color> pixels)
	{
		// Score the dominant saturated hue instead of averaging complementary colors to grey.
		Span<Vector4> buckets = stackalloc Vector4[12];
		buckets.Clear();
		foreach (var pixel in pixels) {
			int r = pixel.R, g = pixel.G, b = pixel.B;
			int hi = Math.Max(r, Math.Max(g, b)), chroma = hi - Math.Min(r, Math.Min(g, b));
			if (pixel.A < 180 || hi < 90 || chroma < 42) continue;
			float hue = hi == r ? (g - b) / (float)chroma : hi == g ? 2 + (b - r) / (float)chroma : 4 + (r - g) / (float)chroma;
			buckets[((int)MathF.Round(2 * hue) + 12) % 12] += new Vector4(r, g, b, 1) * chroma;
		}
		Vector4 best = default;
		foreach (var bucket in buckets) if (bucket.W > best.W) best = bucket;
		if (best.W == 0) return Red;
		float k = 225 / Math.Max(best.X, Math.Max(best.Y, best.Z));
		return new Color(Math.Max(50, (int)(best.X * k)), Math.Max(50, (int)(best.Y * k)), Math.Max(50, (int)(best.Z * k)));
	}

	public void Dispose()
	{
		replacement?.Dispose();
		replacement = original = null;
		pending = ready = pendingColor = default;
		unavailable = false;
		colors.Clear();
	}
}
