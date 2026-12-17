using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria.GameContent;
using Terraria.GameInput;

namespace MobileJoystick;

public partial class MobileMenuSystem
{
	private void DrawInterfaceRegion(SpriteBatch sb, string name, Rectangle bounds, bool selected, bool canScale,
		Color? accent = null, bool resizeFromLeft = false)
	{
		int shortest = Math.Min(bounds.Width, bounds.Height);
		if (shortest < 2) return;
		float s = layout.Scale;
		var pixel = TextureAssets.MagicPixel.Value;
		int thin = Math.Max(1, (int)MathF.Round(s));
		int stroke = Math.Min(shortest / 2, Math.Max(1, (int)MathF.Round((selected ? 3 : 2) * s)));
		int arm = Math.Clamp((int)((selected ? 16 : 9) * s), stroke, Math.Max(stroke, shortest / 3));
		Color edge = selected ? InterfaceGold : (accent ?? InterfaceMuted) * .72f;
		if (selected) {
			Color line = InterfaceAccent * .66f;
			sb.Draw(pixel, new Rectangle(bounds.X, bounds.Y, bounds.Width, thin), line);
			sb.Draw(pixel, new Rectangle(bounds.X, bounds.Bottom - thin, bounds.Width, thin), line);
			sb.Draw(pixel, new Rectangle(bounds.X, bounds.Y, thin, bounds.Height), line);
			sb.Draw(pixel, new Rectangle(bounds.Right - thin, bounds.Y, thin, bounds.Height), line);
		}
		for (int i = 0; i < 4; i++) {
			bool right = (i & 1) != 0, bottom = (i & 2) != 0;
			int x = right ? bounds.Right - stroke : bounds.X;
			int y = bottom ? bounds.Bottom - stroke : bounds.Y;
			Rectangle horizontal = new(right ? bounds.Right - arm : bounds.X, y, arm, stroke);
			Rectangle vertical = new(x, bottom ? bounds.Bottom - arm : bounds.Y, stroke, arm);
			var shadeX = horizontal;
			var shadeY = vertical;
			shadeX.Inflate(thin, thin);
			shadeY.Inflate(thin, thin);
			sb.Draw(pixel, shadeX, InterfaceInk * .75f);
			sb.Draw(pixel, shadeY, InterfaceInk * .75f);
			sb.Draw(pixel, horizontal, edge);
			sb.Draw(pixel, vertical, edge);
		}
		if (!selected) return;
		if (canScale) {
			var handle = RegionResizeHandle(bounds, resizeFromLeft);
			int step = Math.Max(1, handle.Width / 7);
			sb.Draw(pixel, handle, InterfaceInk * .96f);
			// Two stepped diagonals point towards the active corner of the panel.
			for (int n = 2; n <= 4; n += 2)
				for (int j = 0; j < n; j++) {
					int x = resizeFromLeft ? handle.Left + (1 + j) * step : handle.Right - (2 + j) * step;
					sb.Draw(pixel, new Rectangle(x, handle.Bottom - (n + 1 - j) * step, step, step), n == 2 ? InterfaceGold : InterfaceAccent);
				}
		}
		if (string.IsNullOrEmpty(name)) return;
		int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
		int gap = Math.Max(2, (int)(5 * s));
		int labelWidth = (int)((FontAssets.MouseText.Value.MeasureString(name).X * .75f * MobileUiMetrics.FontScale + 28) * s);
		int w = Math.Min(width, Math.Clamp(labelWidth, (int)(78 * s), (int)(242 * s)));
		int h = Math.Max(1, (int)(30 * s));
		int left = Math.Clamp(bounds.Center.X - w / 2, 0, width - w);
		int middle = Math.Clamp(bounds.Center.Y - h / 2, 0, Math.Max(0, height - h));
		for (int i = 0; i < 4; i++) {
			Rectangle tag = i switch {
				0 => new(left, bounds.Top - gap - h, w, h),
				1 => new(left, bounds.Bottom + gap, w, h),
				2 => new(bounds.Right + gap, middle, w, h),
				_ => new(bounds.Left - gap - w, middle, w, h)
			};
			if (tag.Left < 0 || tag.Top < 0 || tag.Right > width || tag.Bottom > height || tag.Intersects(interfaceToolbarArea)) continue;
			sb.Draw(pixel, tag, InterfaceInk * .96f);
			sb.Draw(pixel, new Rectangle(tag.X, tag.Y, stroke, tag.Height), InterfaceAccent);
			Label(sb, name, tag, .75f, true, InterfaceGold);
			break;
		}
	}
}
