using System;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

internal static class MobileControlViewport
{
	// All distances, including stored stick offsets, use the same 1080p reference units.
	internal static float Resolution(int width, int height) => Math.Min(width / 1920f, height / 1080f);

	// The widest simple cluster reaches 192 units toward the centre. Allow a four-unit gap.
	private static float ClusterHalfWidth => ControlLayoutRules.Shared.ClusterHalfWidth;
	internal static float ClusterScale(float requested, int width) => Math.Min(requested, width / (4f * ClusterHalfWidth));

	internal static Vector2 StickCenter(bool left, int width, int height, float scale, float edge, Vector2 offset, bool mirrored = false)
	{
		bool wide = left && !mirrored;
		var rules = ControlLayoutRules.Shared;
		var template = rules.Template(mirrored);
		var anchor = left ? template.Move : template.Aim;
		float unit = mirrored ? rules.Unit(scale) : scale;
		float padding = mirrored ? edge - 9f * scale : edge;
		float inset = Math.Max(width * anchor.MinWidth, anchor.X * unit + padding);
		float bottomInset = anchor.Y * unit + padding;
		Vector2 center = new(left ? inset : width - inset, height - bottomInset);
		float marginX = Math.Min(width * .25f, ClusterHalfWidth * scale);
		// The right cluster needs more room on its inner edge for the simple layout's zoom button.
		float outerX = Math.Min(marginX, rules.OuterMargin * scale);
		float top = Math.Min(height * .5f, anchor.Top * scale);
		float bottom = Math.Min(height * .5f, anchor.Bottom * scale);
		return Vector2.Clamp(center + offset * Resolution(width, height),
			new Vector2(left ? (wide ? marginX : outerX) : width * .5f + marginX, top),
			new Vector2(left ? width * .5f - marginX : width - outerX, height - bottom));
	}

	internal static Vector2 RotatedSize(Vector2 size, float degrees)
	{
		float angle = MathHelper.ToRadians(degrees);
		float cos = MathF.Abs(MathF.Cos(angle)), sin = MathF.Abs(MathF.Sin(angle));
		return new(size.X * cos + size.Y * sin, size.Y * cos + size.X * sin);
	}

	internal static Vector2 FitSize(Vector2 size, float rotation, int width, int height)
	{
		Vector2 span = RotatedSize(size, rotation);
		float fit = Math.Min(1f, Math.Min(width / Math.Max(1f, span.X), height / Math.Max(1f, span.Y)));
		return size * fit;
	}
}
