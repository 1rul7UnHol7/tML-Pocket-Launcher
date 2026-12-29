using Microsoft.Xna.Framework;

namespace MobileJoystick;

// Numeric projection of UILayout (SHA-256 d7fd96f09cc5700d456aa1748c989c61a7e8fa64d576e6213d775dd523bad7a2).
// Advanced slots use stick-local offsets. Four-page inventory coordinates use PageGroup origins.
internal static class PeLayoutMetrics
{
	internal const int CellSize = 39, Pitch = CellSize + 2, Border = 1;
	internal const int CoinX = 456, AmmoX = 497, CoinY = 47;
	internal const int CoinSize = 35, CoinPitch = CoinSize + 4;
	internal const int CoinBorderX = 3, CoinBorderY = 2, CoinOffsetX = -2;
	internal const int RecipeRows = 5, Collapsed = 15, Expanded = 40;
	internal const float DragThreshold = 10f, Momentum = 2f, Damping = 0.75f;
	internal const float EdgeDamping = .5f, EdgeReturn = .75f;

	internal static Rectangle? EquipmentFrame(string glyph) => glyph switch {
		"EmptyPet" => new Rectangle(34, 102, 34, 34),
		"EmptyLightPet" => new Rectangle(68, 170, 34, 34),
		"EmptyAccessory" => new Rectangle(68, 102, 34, 34),
		_ => null
	};

	internal static Rectangle VisibilityBadge(Rectangle cell)
	{
		int size = System.Math.Max(1, cell.Width / 4);
		return new Rectangle(cell.Right - size * 3 / 4, System.Math.Max(0, cell.Top - size / 4), size, size);
	}

}
