using System;
using Microsoft.Xna.Framework;
using Newtonsoft.Json.Linq;
using Terraria;

namespace MobileJoystick;

// Mirrors RAL's Canvas paints. Android Paint.alpha replaces the ARGB alpha;
// SpriteBatch instead needs premultiplied colors before linear filtering.
internal static class RalControlStyle
{
	internal static readonly Color Knob = new(125, 125, 125);
	internal static readonly Color PressedKnob = new(98, 0, 238);
	internal static Color Paint(Color color, float opacity)
		=> new Color(color.R, color.G, color.B, (byte)255) * MathHelper.Clamp(opacity, 0, 1);
	internal static Color Over(Color foreground, Color background)
	{
		float remaining = 1 - foreground.A / 255f;
		return new Color((byte)Math.Min(255, foreground.R + background.R * remaining),
			(byte)Math.Min(255, foreground.G + background.G * remaining),
			(byte)Math.Min(255, foreground.B + background.B * remaining),
			(byte)Math.Min(255, foreground.A + background.A * remaining));
	}
	internal static float Coverage(float distance, float footprint)
		=> MathHelper.Clamp(.5f - distance / Math.Max(.001f, footprint), 0, 1);
	internal static bool Dark(Color color)
	{
		float Linear(byte component) { float c = component / 255f; return c <= .04045f ? c / 12.92f : MathF.Pow((c + .055f) / 1.055f, 2.4f); }
		return .2126f * Linear(color.R) + .7152f * Linear(color.G) + .0722f * Linear(color.B) < .5f;
	}
	// Decode the paint once per rasterization. Dragging a slider can redraw a
	// 512px mask every frame, including testing every edge of a custom polygon.
	internal static float CornerRadius(string side, Vector2 p, float radius) => side switch {
		"LEFT" when p.X > 0 => 0,
		"RIGHT" when p.X < 0 => 0,
		"TOP" when p.Y > 0 => 0,
		"BOTTOM" when p.Y < 0 => 0,
		_ => radius
	};

	internal sealed class SurfacePaint
	{
		private readonly Vector2 dimensions;
		private readonly bool circle, ellipse;
		internal bool IsPolygon => polygon != null;
		private readonly string cornerSide;
		private readonly Vector2[] polygon;
		private readonly float radius, corner, width;
		private readonly Color fill, border, tint;
		private readonly Color dot;
		private readonly float pitch, dotRadius, clearRadius;

		internal SurfacePaint(JObject data, Vector2 dimensions, bool pressed)
		{
			this.dimensions = dimensions;
			string type = data.Value<string>("type"), shape = data.Value<string>("shape");
			bool joystick = type == "joystick";
			bool native = type == "button" && data.Value<bool?>("gameArtwork") == true;
			bool defaultFace = native && data.Value<bool?>("customShape") != true;
			if (defaultFace) shape = UiTextureAssets.UseCalamityTextures ? "RECTANGLE" : "CIRCLE";
			circle = joystick || type == "radialmenu" || shape == "CIRCLE";
			ellipse = circle && native;
			radius = Math.Min(dimensions.X, dimensions.Y) / 2;
			cornerSide = data.Value<string>("cornerSide");
			corner = Math.Min(data.Value<float?>("cornerRadius") ?? 8, radius);
			if (!circle && shape == "POLYGON" && data["polygonPoints"] is JArray { Count: >= 3 } points) {
				polygon = new Vector2[points.Count];
				for (int i = 0; i < points.Count; i++)
					polygon[i] = new Vector2(points[i].Value<float>("x"), points[i].Value<float>("y")) * dimensions;
			}
			Color background = LauncherControlArtwork.ColorValue(data, "bgColor", 0x4D000000);
			tint = background;
			Color stroke = LauncherControlArtwork.ColorValue(data, "strokeColor", 0x66FFFFFF);
			float opacity = data.Value<float?>("opacity") ?? .5f;
			float borderOpacity = data.Value<float?>("borderOpacity") ?? 1;
			width = data.Value<float?>("strokeWidth") ?? 1;
			if (stroke.A == 0) {
				stroke = Dark(background) ? Color.White : Color.Black;
				width = joystick ? 1.5f : 1;
				borderOpacity = joystick ? opacity * .3f : borderOpacity * .6f;
			}
			if (defaultFace) width = 0;
			float multiplier = pressed && !joystick ? 1.2f : 1;
			fill = Paint(background, opacity * (joystick ? .8f : multiplier));
			border = Paint(stroke, borderOpacity * multiplier);
			if (type == "touchpad" && !circle && !IsPolygon && string.IsNullOrEmpty(data.Value<string>("nativeTexture"))) {
				var rules = ControlLayoutRules.Shared.Touchpad;
				pitch = radius * 2 * rules.DotPitch;
				dotRadius = pitch * rules.DotSize * .5f;
				clearRadius = radius * rules.GlyphSize + pitch * .5f;
				dot = Paint(stroke, rules.DotOpacity * rules.Ink(opacity));
			}
		}

		internal float Distance(Vector2 uv)
		{
			if (ellipse) return (Vector2.Distance(uv, new Vector2(.5f)) * 2 - 1) * radius;
			Vector2 position = uv * dimensions;
			Vector2 p = position - dimensions / 2;
			if (circle) return p.Length() - radius;
			if (polygon == null) {
				float corner = CornerRadius(cornerSide, p, this.corner);
				Vector2 q = new Vector2(Math.Abs(p.X), Math.Abs(p.Y)) - dimensions / 2 + new Vector2(corner);
				return Vector2.Max(q, Vector2.Zero).Length() + Math.Min(Math.Max(q.X, q.Y), 0) - corner;
			}
			float distance = float.MaxValue;
			bool inside = false;
			for (int i = 0, j = polygon.Length - 1; i < polygon.Length; j = i++) {
				Vector2 a = polygon[i], b = polygon[j], edge = b - a;
				if ((a.Y > position.Y) != (b.Y > position.Y) && position.X < (position.Y - a.Y) * edge.X / edge.Y + a.X) inside = !inside;
				float length = edge.LengthSquared();
				float t = length == 0 ? 0 : MathHelper.Clamp(Vector2.Dot(position - a, edge) / length, 0, 1);
				distance = Math.Min(distance, Vector2.DistanceSquared(position, a + edge * t));
			}
			return (inside ? -1 : 1) * MathF.Sqrt(distance);
		}

		internal Color Sample(Vector2 uv, float footprint)
		{
			float distance = Distance(uv);
			float coverage = Coverage(distance, footprint);
			if (coverage == 0) return Color.Transparent;
			float edge = width <= 0 ? 0 : Math.Min(coverage, Coverage(-distance - width, footprint));
			Color interior = fill;
			if (pitch > 0 && distance < -pitch * .5f) {
				// Keep the grip pattern centered as the pad changes aspect ratio.
				Vector2 p = (uv - new Vector2(.5f)) * dimensions;
				float x = MathF.Round(p.X / pitch) * pitch, y = MathF.Round(p.Y / pitch) * pitch;
				if (x * x + y * y > clearRadius * clearRadius) {
					float d = Math.Max(Math.Abs(p.X - x), Math.Abs(p.Y - y)) - dotRadius;
					interior = Over(dot * Coverage(d, footprint), interior);
				}
			}
			return Over(border * edge, interior * coverage);
		}

		internal Color SampleArtwork(Color surface, float distance, float footprint)
		{
			float coverage = Coverage(distance, footprint);
			if (coverage == 0) return Color.Transparent;
			float edge = width <= 0 ? 0 : Math.Min(coverage, Coverage(-distance - width, footprint));
			return Over(border * edge, surface.MultiplyRGB(tint) * (fill.A / 255f * coverage));
		}
	}
}
