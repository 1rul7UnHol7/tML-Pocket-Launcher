using System;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

// All collisions are in real screen pixels. The source bounds include the provider's
// decorations and the entire stack, in the coordinates it passes to SpriteBatch.
internal readonly record struct MobileBossBarPlacement(Rectangle Bounds, float Scale)
{
	internal Matrix Transform(Vector2 sourceCenter) =>
		Matrix.CreateTranslation(-sourceCenter.X, -sourceCenter.Y, 0) *
		Matrix.CreateScale(Scale, Scale, 1) *
		Matrix.CreateTranslation(Bounds.Center.X, Bounds.Center.Y, 0);
}

internal static class MobileBossBarLayout
{
	internal static float Lift(float value) => float.IsFinite(value) ? Math.Clamp(value, 0, .25f) : 0;
	internal static float Width(float value) => float.IsFinite(value) ? Math.Clamp(value, .16f, .40f) : .22f;

	internal static Rectangle Around(Vector2 center, Vector2 size)
	{
		int left = (int)MathF.Floor(center.X - size.X / 2);
		int top = (int)MathF.Floor(center.Y - size.Y / 2);
		return new Rectangle(left, top, (int)MathF.Ceiling(center.X + size.X / 2) - left,
			(int)MathF.Ceiling(center.Y + size.Y / 2) - top);
	}

	internal static Rectangle ButtonBounds(MobileControlButton button, float expansion = 1)
	{
		if (button.ToolbarFace.Width > 0) return button.ToolbarFace;
		float scale = Math.Max(1f, expansion);
		if (button.Launcher != null) {
			Rectangle rotated = MobileControlGeometry.Bounds(button);
			return scale <= 1f ? rotated : Around(button.Center, new Vector2(rotated.Width, rotated.Height) * scale);
		}
		Vector2 size = button.Dimensions.X > 0 && button.Dimensions.Y > 0
			? button.Dimensions : new Vector2(button.Radius * 2);
		return Around(button.Center, size * scale);
	}

	internal static bool TryFit(Rectangle viewport, Point sourceSize, float width, float uiScale,
		ReadOnlySpan<Rectangle> controls, out MobileBossBarPlacement result, float lift = 0)
	{
		result = default;
		if (sourceSize.X <= 0 || sourceSize.Y <= 0 || viewport.Width <= 0 || viewport.Height <= 0 ||
			!float.IsFinite(uiScale) || uiScale <= 0) return false;

		// Keep small displays legible without locking out the width slider or multi-bar stacks.
		float cappedUi = Math.Min(uiScale, Math.Min(viewport.Width / 900f, viewport.Height / 600f));
		float heightLimit = viewport.Height * .45f / sourceSize.Y;
		float floor = Math.Max(.55f, Math.Min(cappedUi * .5f, .85f));
		float minScale = Math.Max(.5f, Math.Min(floor, heightLimit));
		float desired = Math.Max(minScale, viewport.Width * Width(width) / sourceSize.X);
		float scale = Math.Min(desired, heightLimit);
		int gap = Math.Max(4, (int)MathF.Ceiling(viewport.Height * .015f));
		int bottom = viewport.Bottom - Math.Max(gap * 2, (int)MathF.Round(viewport.Height * Lift(lift)));
		int top = viewport.Center.Y + gap * 2;
		while (scale >= minScale) {
			int w = (int)MathF.Ceiling(sourceSize.X * scale);
			int h = (int)MathF.Ceiling(sourceSize.Y * scale);
			int mid = viewport.Center.X - w / 2;
			// Prefer the center. Move horizontally only when a centered group
			// would cover the player or run out of free space.
			for (int i = 0; i <= 12; i++) {
				int x = mid + ((i + 1) / 2) * (i % 2 == 0 ? 1 : -1) * Math.Max(1, viewport.Width / 32);
				if (x < viewport.Left + gap || x + w > viewport.Right - gap) continue;
				int y = bottom - h;
				while (y >= top) {
					int next = y;
					foreach (Rectangle r in controls) {
						if (r.Width <= 0 || r.Height <= 0 || x >= r.Right + gap || x + w <= r.Left - gap ||
							y >= r.Bottom + gap || y + h <= r.Top - gap) continue;
						next = Math.Min(next, r.Top - gap - h);
					}
					if (next == y) {
						result = new MobileBossBarPlacement(new Rectangle(x, y, w, h), scale);
						return true;
					}
					y = next;
				}
			}
			if (scale <= minScale) break;
			scale = Math.Max(minScale, scale * .9f);
		}
		return false;
	}

	internal static bool TryPin(Rectangle viewport, Rectangle safe, Rectangle defaultSingle, Point singleSize,
		Point groupSize, MobileInterfaceRegionLayout entry, out MobileBossBarPlacement result)
	{
		result = default;
		if (entry == null || !float.IsFinite(entry.CenterX) || !float.IsFinite(entry.CenterY) ||
			!float.IsFinite(entry.Scale) || singleSize.X <= 0 || singleSize.Y <= 0 ||
			groupSize.X <= 0 || groupSize.Y <= 0 || viewport.Width <= 0 || viewport.Height <= 0 ||
			safe.Width <= 0 || safe.Height <= 0) return false;
		var (center, uiScale) = MobileInterfaceLayoutProfile.Placement(entry, defaultSingle, viewport, viewport);
		float baseScale = defaultSingle.Width > 0 ? defaultSingle.Width / (float)singleSize.X : 1f;
		float maxScale = Math.Min(safe.Width / (float)groupSize.X, safe.Height * .9f / groupSize.Y);
		float scale = Math.Min(baseScale * uiScale, maxScale);
		if (!(scale > 0f) || !float.IsFinite(scale)) return false;
		int w = Math.Max(1, (int)MathF.Ceiling(groupSize.X * scale));
		int h = Math.Max(1, (int)MathF.Ceiling(groupSize.Y * scale));
		int singleH = Math.Max(1, (int)MathF.Ceiling(singleSize.Y * scale));
		// Anchor the bottom bar to the pinned HUD slot so multi-boss stacks grow upward cleanly.
		int x = Math.Clamp((int)MathF.Round(center.X - w * .5f), safe.Left, Math.Max(safe.Left, safe.Right - w));
		int bottom = (int)MathF.Round(center.Y + singleH * .5f);
		int y = Math.Clamp(bottom - h, safe.Top, Math.Max(safe.Top, safe.Bottom - h));
		result = new MobileBossBarPlacement(new Rectangle(x, y, w, h), scale);
		return true;
	}
}
