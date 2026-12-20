using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameInput;
using Terraria.UI;

namespace MobileJoystick;

public sealed partial class MobileExternalUiSystem
{
	// Only retain geometry, never Item[] or a ref Item. A preview or an output slot
	// is allowed to decline the same ordinary click that a desktop client sends.
	internal readonly record struct DrawnCell(string Layer, string Mod, UIState State, Rectangle Bounds, int Context, int Index);
	private static List<DrawnCell> cells = new(), previousCells = new();
	private static string drawingSlotMod;
	private static string drawingSlotLayer;

	private static void ObserveSlot(On_ItemSlot.orig_Draw_SpriteBatch_ItemArray_int_int_Vector2_Color orig,
		SpriteBatch batch, Item[] items, int context, int index, Vector2 position, Color color)
	{
		if (drawingSlotMod != null && batch == Main.spriteBatch && cells.Count < 2048 && Main.playerInventory
			&& context != ItemSlot.Context.ChatItem && context != 21 && !Main.hideUI && Main.inventoryScale > 0f
			&& batch.GraphicsDevice.GetRenderTargetsNoAllocEXT(null) == 0) {
			var m = MobileItemDrawing.Transform(batch);
			var bounds = CellBounds(position, Main.inventoryScale, m, batch.GraphicsDevice.Viewport.Bounds);
			if (MobileItemDrawing.Rasterizer(batch)?.ScissorTestEnable == true)
				bounds = Rectangle.Intersect(bounds, batch.GraphicsDevice.ScissorRectangle);
			var state = drawingInterface?.CurrentState;
			bounds = state != null ? MobileSpriteLayerLayout.ScreenBounds(state, bounds) : MobileSpriteLayerLayout.ActiveBounds(bounds);
			if (bounds.Width > 1 && bounds.Height > 1)
				cells.Add(new(drawingSlotLayer, drawingSlotMod, state, bounds, context, index));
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
		if (best is not { } found || HitsLegacyView(screen, highest) || HitsSilkyPanel(drawingSilkyPanels, screen, highest)
			|| HitsSilkyPanel(visibleSilkyPanels, screen, highest) || HitsInnoVaultHandle(screen, highest)) return null;
		if (FrontmostPanel(screen, out _, out _) is { } top && layerOrder[top.LayerName] >= highest
			&& (top.LayerName != found.Layer || !ReferenceEquals(top.Interface?.CurrentState, found.State))) return null;
		return found;
	}
}

public partial class MobileInventorySystem
{
	private sealed record CellDrop(MobileExternalUiSystem.DrawnCell Target, Vector2 Point, InventoryGestureSlot Source,
		Item Item, int Type, int Stack, int Prefix, int Amount, ulong Tick);
	private static CellDrop queuedDrop;
	internal static void CancelCellDrop() => queuedDrop = null;

	private bool QueueCellDrop(Vector2 position)
	{
		if (MobileExternalUiSystem.CellAt(position) is not { } cell) return false;
		if (cell.Mod is "MagicStorage" or "RecipeBrowser" || queuedDrop != null || MobileModPopupTouch.Busy
			|| !Main.mouseItem.IsAir || dragSource is not { Locked: false } source || !ReferenceEquals(source.Items, Main.LocalPlayer.inventory)
			|| source.Context != ItemSlot.Context.InventoryItem || (uint)source.Index >= 50) return true;
		queuedDrop = new(cell, position, source, dragItem, dragType, dragStack, dragPrefix, dragAmount, InventoryUiTick);
		return true;
	}

	// A slot polled inside Draw cannot be driven by calling UIElement.LeftClick. Offer one
	// left edge during the owner's real draw, with the item on the native cursor only then.
	internal static bool DrawWithCellDrop(On_GameInterfaceLayer.orig_Draw orig, GameInterfaceLayer layer, string mod)
	{
		if (queuedDrop is not { } drop) return orig(layer);
		if (!Active || !Main.hasFocus || Main.hideUI || Main.mapFullscreen || Main.ingameOptionsWindow || Main.inFancyUI
			|| Main.LocalPlayer.HasLockedInventory() || InventoryUiTick - drop.Tick > 15 || MobileModPopupTouch.Busy
			|| MobileTouchInput.UsingKeyboardMouse || PlayerInput.UsingGamepad || Instance.dragSource.HasValue) {
			queuedDrop = null;
			return orig(layer);
		}
		if (layer.Name != drop.Target.Layer || mod != drop.Target.Mod) return orig(layer);
		queuedDrop = null;
		var source = drop.Source;
		if (!ReferenceEquals(source.Items, Main.LocalPlayer.inventory) || !ReferenceEquals(source.Item, drop.Item)
			|| source.Item.IsAir || source.Item.type != drop.Type || source.Item.stack != drop.Stack || source.Item.prefix != drop.Prefix
			|| !Main.mouseItem.IsAir || Main.LocalPlayer.itemTime != 0 || Main.LocalPlayer.itemAnimation != 0
			|| MobileExternalUiSystem.CellAt(drop.Point) != drop.Target) return orig(layer);
		var cursor = Main.cursorOverride;
		var previous = MobileModPopupTouch.Current;
		try {
			Main.cursorOverride = 0;
			if (drop.Amount > 0 && drop.Amount < drop.Stack) Main.mouseItem = Terraria.ModLoader.ItemLoader.TransferWithLimit(source.Item, drop.Amount);
			else Instance.NativeTouchClick(() => ItemSlot.LeftClick(source.Items, source.Context, source.Index));
			if (Main.mouseItem.IsAir || MobileExternalUiSystem.CellAt(drop.Point) != drop.Target) return orig(layer);
			var state = drop.Target.State;
			var sample = new MobileModPopupTouch.Sample(drop.Point, MobileModPopupTouch.Phase.Down, state,
				Custom: new(layer.Name, mod, null));
			MobileModPopupTouch.OverrideForDraw(sample);
			using var pointer = new MobileModPopupTouch.PointerScope(sample,
				layer.ScaleType == InterfaceScaleType.UI ? MobileUiScale.GameplayLayerScale : 1f, state, syntheticClick: true);
			try { return orig(layer); }
			finally { MobileSpriteLayerLayout.RestoreActivePointer(); }
		} finally {
			MobileModPopupTouch.OverrideForDraw(previous);
			try {
				Main.cursorOverride = 0;
				if (!Main.mouseItem.IsAir && source.Accepts(Main.mouseItem) && (source.Item.IsAir ||
					source.Item.type == Main.mouseItem.type && source.Item.prefix == Main.mouseItem.prefix && Terraria.ModLoader.ItemLoader.CanStack(source.Item, Main.mouseItem)))
					Instance.NativeTouchClick(() => ItemSlot.LeftClick(source.Items, source.Context, source.Index));
			} finally { Main.cursorOverride = cursor; }
			Recipe.FindRecipes();
		}
	}
}
