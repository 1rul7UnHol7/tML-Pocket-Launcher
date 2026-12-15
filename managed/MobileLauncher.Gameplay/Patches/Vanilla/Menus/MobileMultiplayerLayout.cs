using System;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

internal readonly struct MobileMultiplayerLayout
{
	public readonly float Scale;
	private readonly float x, y;

	public MobileMultiplayerLayout(int width, int height, int editingField = -1, float imeCoverage = 0, bool host = false)
	{
		(Scale, x, y) = MobileMenuPanelGeometry.Canvas(MobileInterfaceRegion.MultiplayerBrowser, width, height);
		if (editingField < 0 || imeCoverage <= 0) return;
		var row = host ? HostOption(editingField) : Field(editingField);
		var panel = host ? HostPanel : FormPanel;
		int visibleBottom = (int)(height * (1 - Math.Clamp(imeCoverage, 0f, 1f)));
		int margin = Math.Max(1, (int)(8 * Scale));
		// Keep the footer available when it fits, then prioritize the active row.
		int shift = Math.Min(panel.Bottom + margin - visibleBottom, row.Top - margin);
		y -= Math.Max(0, shift);
	}

	public Rectangle At(float left, float top, float width, float height) => new(
		(int)(x + left * Scale), (int)(y + top * Scale),
		Math.Max(1, (int)(width * Scale)), Math.Max(1, (int)(height * Scale)));
	public Rectangle Panel => At(MobileMenuPanelGeometry.SelectionPanel);
	private Rectangle At(Rectangle r) => At(r.X, r.Y, r.Width, r.Height);
	public Rectangle Title => At(442, 24, 396, 44);
	public Rectangle JoinTab => At(426, 76, 214, 46);
	public Rectangle HostTab => At(640, 76, 214, 46);
	public Rectangle List => At(379, 138, 522, 332);
	public Rectangle ListRow(float top, float height) => At(379, 138 + top, 522, height);
	public Rectangle Back => At(379, 484, 184, 46);
	public Rectangle Add => At(715, 484, 186, 46);
	public Rectangle Hint => At(366, 545, 548, 26);
	public Rectangle FormPanel => At(366, 175, 548, 253);
	public Rectangle FormTitle => At(456, 146, 368, 44);
	public Rectangle Field(int index) => At(379, 199 + index * 52, 522, 46);
	public Rectangle FormBack => At(379, 366, 184, 46);
	public Rectangle FormAdd => At(715, 366, 186, 46);
	public Rectangle TrustPanel => At(335, 185, 610, 205);
	public Rectangle TrustText => At(354, 198, 572, 115);
	public Rectangle TrustButton(int index) => At(348 + 198 * index, 332, 185, 46);
	public Rectangle HostPanel => At(366, 123, 548, 396);
	public Rectangle MethodCard(bool integrated) => At(379, integrated ? 284 : 151, 522, 123);
	public Rectangle MethodHint => At(379, 412, 522, 40);
	public Rectangle HostTitle => At(486, 95, 308, 44);
	public Rectangle WorldSummary => At(379, 145, 522, 72);
	public Rectangle HostOption(int index) => At(379, 235 + index * 52, 522, 48);
	public Rectangle Slider => At(696, 251, 188, 18);
	public Rectangle HostBack => At(379, 460, 184, 46);
	public Rectangle HostStart => At(715, 460, 186, 46);
	public Rectangle Toggle(Rectangle row, bool on) => new(row.Right - (int)((on ? 80 : 150) * Scale),
		row.Y + (int)(6 * Scale), (int)(70 * Scale), (int)(36 * Scale));
}
