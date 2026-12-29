using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.UI;

namespace MobileJoystick;

public sealed partial class MobileExternalUiSystem
{
	// Only retain geometry, never Item[] or a ref Item. The layer owns all button handling.
	internal readonly record struct DrawnCell(string Layer, UIState State, Rectangle Bounds, int Context, int Index);
	private static List<DrawnCell> cells = new(), previousCells = new();
	private static string drawingSlotLayer;

	private static void ObserveSlot(On_ItemSlot.orig_Draw_SpriteBatch_ItemArray_int_int_Vector2_Color orig,
		SpriteBatch batch, Item[] items, int context, int index, Vector2 position, Color color)
	{
		if (drawingSlotLayer != null && batch == Main.spriteBatch && cells.Count < 2048 && Main.playerInventory
			&& context != ItemSlot.Context.ChatItem && context != 21 && !Main.hideUI && Main.inventoryScale > 0f
			&& batch.GraphicsDevice.GetRenderTargetsNoAllocEXT(null) == 0) {
			var m = MobileItemDrawing.Transform(batch);
			var bounds = CellBounds(position, Main.inventoryScale, m, batch.GraphicsDevice.Viewport.Bounds);
			if (MobileItemDrawing.Rasterizer(batch)?.ScissorTestEnable == true)
				bounds = Rectangle.Intersect(bounds, batch.GraphicsDevice.ScissorRectangle);
			var state = drawingInterface?.CurrentState;
			bounds = state != null ? MobileSpriteLayerLayout.ScreenBounds(state, bounds) : MobileSpriteLayerLayout.ActiveBounds(bounds);
			if (bounds.Width > 1 && bounds.Height > 1)
				cells.Add(new(drawingSlotLayer, state, bounds, context, index));
		}
		orig(batch, items, context, index, position, color);
	}

	internal static Rectangle CellBounds(Vector2 position, float scale, Matrix matrix, Rectangle viewport)
	{
		if (matrix.M12 != 0 || matrix.M21 != 0 || matrix.M11 <= 0 || matrix.M22 <= 0) return Rectangle.Empty;
		var a = Vector2.Transform(position, matrix) + viewport.Location.ToVector2();
		var b = Vector2.Transform(position + new Vector2(52f * scale), matrix) + viewport.Location.ToVector2();
		int x = (int)MathF.Floor(a.X), y = (int)MathF.Floor(a.Y);
		return Rectangle.Intersect(viewport, new Rectangle(x, y, (int)MathF.Ceiling(b.X) - x, (int)MathF.Ceiling(b.Y) - y));
	}

	internal static DrawnCell? CellAt(Vector2 screen)
	{
		if (!Main.playerInventory || cells.Count + previousCells.Count == 0) return null;
		int highest = -1;
		DrawnCell? best = null;
		var point = screen.ToPoint();
		void Check(List<DrawnCell> list, bool previous) {
			for (int i = list.Count - 1; i >= 0; i--) {
				var cell = list[i];
				if (!cell.Bounds.Contains(point) || previous && finishedLayers.Contains(cell.Layer)
					|| !layerOrder.TryGetValue(cell.Layer, out int order) || order <= highest) continue;
				if (cell.State != null && InputInterfaceFor(cell.State)?.CurrentState != cell.State) continue;
				best = cell;
				highest = order;
			}
		}
		Check(cells, false);
		Check(previousCells, true);
		if (best is not { } found || SpriteAbove(screen, highest) || HitsLegacyView(screen, highest) || HitsSilkyPanel(drawingSilkyPanels, screen, highest)
			|| HitsSilkyPanel(visibleSilkyPanels, screen, highest) || HitsInnoVaultHandle(screen, highest)) return null;
		if (FrontmostPanel(screen, out _, out _) is { } top && layerOrder[top.LayerName] >= highest
			&& (top.LayerName != found.Layer || !ReferenceEquals(top.Interface?.CurrentState, found.State))) return null;
		return found;
	}
}
