using System;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

internal static class MobileMenuPanelGeometry
{
	internal static readonly Rectangle SelectionPanel = new(366, 54, 548, 488);
	internal static float CanvasScale(int width, int height) => Math.Min(width / 1280f, height / 576f);

	internal static Rectangle Design(MobileInterfaceRegion region) => region switch {
		MobileInterfaceRegion.CharacterSelect or MobileInterfaceRegion.WorldSelect => new(366, 24, 548, 518),
		MobileInterfaceRegion.MultiplayerBrowser => new(366, 24, 548, 548),
		MobileInterfaceRegion.CharacterCreate => new(366, 146, 548, 348),
		MobileInterfaceRegion.WorldCreate => new(366, 110, 548, 398),
		MobileInterfaceRegion.PauseMenu => new(472, 70, 336, 408),
		MobileInterfaceRegion.SettingsMenu => new(372, 30, 536, 508),
		MobileInterfaceRegion.NpcDialog => new(365, 136, 550, 184),
		_ => Rectangle.Empty
	};

	internal static Rectangle DefaultBounds(MobileInterfaceRegion region, int width, int height)
	{
		var design = Design(region);
		float s = CanvasScale(width, height);
		return new((int)((width - 1280 * s) / 2 + design.X * s), (int)((height - 576 * s) / 2 + design.Y * s),
			Math.Max(1, (int)(design.Width * s)), Math.Max(1, (int)(design.Height * s)));
	}

	internal static (float Scale, float X, float Y) Canvas(MobileInterfaceRegion region, int width, int height)
	{
		float scale = CanvasScale(width, height);
		var profile = MobileTitleEditor.Draft ?? MobileJoystickConfig.Instance?.InterfaceLayout;
		if (profile?.Has(region) != true) return (scale, (width - 1280 * scale) / 2, (height - 576 * scale) / 2);
		var bounds = DefaultBounds(region, width, height);
		var view = new Rectangle(0, 0, width, height);
		var edited = MobileInterfaceLayoutProfile.Transform(profile.Get(region), bounds, bounds, view);
		var design = Design(region);
		scale = edited.Width / (float)design.Width;
		return (scale, edited.X - design.X * scale, edited.Y - design.Y * scale);
	}
}
