using Microsoft.Xna.Framework;

namespace MobileJoystick;

// Colours for layers drawn with MagicPixel, alongside the PC frames in interface-frames.mjs.
// Resolve the source at draw time so switching layouts also updates open editors.
internal static class PcUiPalette
{
	internal static bool Active => UiTextureAssets.Source == UiTextureSource.Pc && !MobileInterfaceSkin.Active;
	internal static readonly Color Outline = new(18, 18, 38);
	internal static readonly Color Backdrop = new(25, 36, 72);
	internal static readonly Color Panel = new(32, 48, 96);
	internal static readonly Color Row = new(43, 58, 116);
	internal static readonly Color Button = new(55, 59, 123);
	internal static readonly Color Selected = new(63, 82, 151);
	internal static readonly Color Divider = new(90, 120, 190);
	internal static readonly Color Trim = new(113, 141, 211);
	internal static readonly Color Muted = new(179, 195, 232);
	internal static readonly Color Text = new(238, 245, 255);
	internal static readonly Color Accent = new(174, 212, 255);
	internal static readonly Color Focus = new(255, 231, 69);

	// Tint the shared panel sprites without changing the user's selected textures.
	internal static readonly Color EditorPanelTint = new(130, 188, 162);
	internal static readonly Color ToolPanelTint = new(97, 107, 188);
	internal static readonly Color ItemDetailsTint = new(98, 113, 148);
}
