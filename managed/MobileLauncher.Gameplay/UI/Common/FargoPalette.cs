using Microsoft.Xna.Framework;

namespace MobileJoystick;

// Match the midnight panels and prismatic trim in the generated Fargo drawings.
internal static class FargoPalette
{
    internal static bool Active => UiTextureAssets.Source == UiTextureSource.Fargo;
    internal static readonly Color Trim = new(85, 184, 255);
    internal static readonly Color Highlight = new(255, 230, 119);
    internal static readonly Color Accent = new(75, 255, 209);
    internal static readonly Color Ink = new(13, 12, 41);
    internal static readonly Color Muted = new(218, 194, 255);
}
