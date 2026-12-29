using System;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

// A placement is expressed in either screen pixels or UI units. Converting between
// them changes only the translation. Never round a center before inverting it.
internal readonly record struct ExternalUiTransform(float Scale, Vector2 Offset)
{
	internal static ExternalUiTransform Identity => new(1f, Vector2.Zero);
	internal static ExternalUiTransform Around(Vector2 pivot, float scale) => new(scale, pivot * (1f - scale));
	internal ExternalUiTransform InPixels(float pixelsPerUnit) => new(Scale, Offset * pixelsPerUnit);
	internal Vector2 Place(Vector2 point) => point * Scale + Offset;
	internal Vector2 Inverse(Vector2 point) => (point - Offset) / Scale;
	internal Matrix Matrix => Matrix.CreateScale(Scale, Scale, 1f) * Matrix.CreateTranslation(Offset.X, Offset.Y, 0f);

	internal static Vector2 ClampCenter(Vector2 center, Vector2 size, Vector2 viewport)
	{
		var half = Vector2.Min(size, viewport) * .5f;
		return Vector2.Clamp(center, half, viewport - half);
	}

	// Native UIElements have already reflowed their children at the edited scale.
	// For those panels only the translation remains to be applied.
	internal static ExternalUiTransform ForLayout(MobileInterfaceRegionLayout layout, Vector2 nativeCenter,
		Vector2 size, Vector2 viewport, bool reflowed = false)
	{
		if (layout == null || !float.IsFinite(layout.CenterX) || !float.IsFinite(layout.CenterY)
			|| !float.IsFinite(layout.Scale) || viewport.X <= 0 || viewport.Y <= 0) return Identity;
		float scale = reflowed ? 1f : Math.Clamp(layout.Scale, .5f, 2f);
		var center = ClampCenter(new Vector2(layout.CenterX, layout.CenterY) * viewport, size * scale, viewport);
		return new(scale, center - nativeCenter * scale);
	}

	internal static ExternalUiTransform ForLayout(MobileInterfaceRegionLayout layout, Rectangle native, Vector2 viewport)
	{
		var size = new Vector2(native.Width, native.Height);
		return ForLayout(layout, new Vector2(native.X, native.Y) + size * .5f, size, viewport);
	}

	internal Rectangle Bounds(Rectangle rectangle) => Bounds(new Vector2(rectangle.X, rectangle.Y),
		new Vector2(rectangle.Width, rectangle.Height));

	internal Rectangle Bounds(Vector2 corner, Vector2 size, float pixelsPerUnit = 1f)
	{
		if (size.X <= 0 || size.Y <= 0 || pixelsPerUnit <= 0) return Rectangle.Empty;
		Vector2 min = Place(corner) * pixelsPerUnit, max = Place(corner + size) * pixelsPerUnit;
		int x = (int)MathF.Floor(min.X), y = (int)MathF.Floor(min.Y);
		return new Rectangle(x, y, (int)MathF.Ceiling(max.X) - x, (int)MathF.Ceiling(max.Y) - y);
	}
}
