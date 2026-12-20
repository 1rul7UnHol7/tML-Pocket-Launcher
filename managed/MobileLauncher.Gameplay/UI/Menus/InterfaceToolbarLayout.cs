using System;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

// The drawing and gesture code share rounded edges, including the enlarged slider target.
internal readonly struct InterfaceToolbarLayout
{
	public readonly Rectangle Bounds;
	public readonly Vector2 Travel;
	public readonly float Scale;
	private readonly bool compact;

	public InterfaceToolbarLayout(int width, int height, float scale, bool collapsed, bool compact, Vector2? position)
	{
		Scale = Math.Min(scale, Math.Min(width / 992f, height / 152f));
		this.compact = compact;
		int w = Pixels(collapsed ? 202 : 968), h = Pixels(collapsed ? 56 : 122);
		Travel = new Vector2(Math.Max(0, width - w), Math.Max(0, height - h));
		var origin = position.HasValue ? position.Value * Travel : new Vector2(Travel.X * .5f, Travel.Y - Pixels(12));
		origin = Vector2.Clamp(origin, Vector2.Zero, Travel);
		Bounds = new Rectangle((int)MathF.Round(origin.X), (int)MathF.Round(origin.Y), w, h);
	}

	private int Pixels(int units) => (int)MathF.Round(units * Scale);
	public Rectangle At(int x, int y, int w, int h) => new(Bounds.Left + Pixels(x), Bounds.Top + Pixels(y),
		Math.Max(1, Pixels(x + w) - Pixels(x)), Math.Max(1, Pixels(y + h) - Pixels(y)));

	public Rectangle Tab(int index) => At(156 + index * 102, 9, 100, 46);
	public Rectangle Background => At(574, 9, 44, 46);
	public Rectangle Undo => At(620, 9, 44, 46);
	public Rectangle Redo => At(666, 9, 44, 46);
	public Rectangle Discard => At(724, 9, 86, 46);
	public Rectangle Apply => At(816, 9, 94, 46);
	public Rectangle Collapse => At(914, 9, 44, 46);

	public Rectangle Selection => At(12, 67, compact ? 136 : 244, 44);
	public Rectangle Group => At(154, 67, 62, 44);
	public Rectangle Element => At(218, 67, 66, 44);
	public Rectangle Page => At(290, 67, 90, 44);
	public Rectangle Artwork => At(386, 67, 88, 44);
	public Rectangle ModName => At(154, 67, 190, 44);
	public Rectangle ModScene => At(350, 67, 124, 44);
	public Rectangle Size => compact ? At(478, 67, 52, 44) : At(280, 67, 62, 44);
	public Rectangle Track => compact ? At(542, 82, 128, 14) : At(354, 82, 316, 14);
	public Rectangle ScaleHit => compact ? At(530, 66, 152, 46) : At(342, 66, 340, 46);
	public Rectangle Factor => At(682, 67, 70, 44);
	public Rectangle Reset => At(758, 67, 94, 44);
	public Rectangle Defaults => At(858, 67, 98, 44);
}
