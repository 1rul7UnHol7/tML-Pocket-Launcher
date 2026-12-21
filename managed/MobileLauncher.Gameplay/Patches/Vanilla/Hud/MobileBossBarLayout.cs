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
		Vector2 size = button.Dimensions.X > 0 && button.Dimensions.Y > 0
			? button.Dimensions : new Vector2(button.Radius * 2);
		return Around(button.Center, size * Math.Max(1, expansion));
	}

	internal static bool TryFit(Rectangle viewport, Point sourceSize, float width, float uiScale,
		ReadOnlySpan<Rectangle> controls, out MobileBossBarPlacement result, float lift = 0)
	{
		result = default;
		if (sourceSize.X <= 0 || sourceSize.Y <= 0 || viewport.Width <= 0 || viewport.Height <= 0 ||
			!float.IsFinite(uiScale) || uiScale <= 0) return false;

		// Keep small displays legible and respect larger UI preferences. A crowded
		// stack may shrink to this floor, then the provider retains its layout.
		float cappedUi = Math.Min(uiScale, Math.Min(viewport.Width / 900f, viewport.Height / 600f));
		float minScale = Math.Max(.85f, cappedUi * .72f);
		float desired = Math.Max(minScale, viewport.Width * Width(width) / sourceSize.X);
		float scale = Math.Min(desired, viewport.Height * .42f / sourceSize.Y);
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
}
