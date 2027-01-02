using Microsoft.Xna.Framework;
using Terraria;
using Terraria.ModLoader;
using Terraria.UI;

namespace MobileJoystick;

public sealed partial class MobileExternalUiSystem
{
	// Identify the visible receiver, never its storage implementation. Custom controls
	// need neither a particular class name nor an exposed Item field.
	internal readonly record struct ItemReceiver(string Layer, object Owner, UIElement Element = null)
	{
		internal UIState State => Owner is DrawnCell cell ? cell.State : Owner as UIState;
		internal bool MatchesLayer(GameInterfaceLayer layer) => Layer == layer.Name
			&& (SilkyLayerUi(layer) is not { } ui || ReferenceEquals(Owner, ui));
	}

	internal static ItemReceiver? ReceiverAt(Vector2 point)
	{
		if (!Main.playerInventory || Main.hideUI || Main.gameMenu || Main.mapFullscreen || HotbarAbovePanels(point)) return null;
		if (CellAt(point) is { } cell) return new(cell.Layer, cell);
		if (FrontmostPanel(point, out var element, out _) is { } panel)
			return new(panel.LayerName, panel.Root, element);
		if (FrontmostSilkyUi(point) is { } silky) {
			foreach (var entry in drawingSilkyPanels)
				if (ReferenceEquals(entry.Ui, silky)) return new(entry.Name, silky);
			foreach (var entry in visibleSilkyPanels)
				if (ReferenceEquals(entry.Ui, silky)) return new(entry.Name, silky);
		}
		if (FrontmostLegacyView(point) is { } view) return new(view.Name, view.View);
		if ((PlacedInnoVaultAt(point) ?? PlacedSpriteAt(point)) is { } sprite)
			return new(sprite.Layer, sprite);
		return null;
	}
}

public partial class MobileInventorySystem
{
	private uint pickupSequence;
	private Vector2 pickupStart;
	private MobileExternalUiSystem.ItemReceiver? pickupSource;
	private Item pickupItem;

	private void ClearExternalPickup()
	{
		pickupSource = null;
		pickupItem = null;
	}

	// Observe a real press. Some mods pick up in their draw callback after UpdateUI.
	internal void BeginExternalPickup()
	{
		if (!MobileDirectPointer.HasContact || pickupSequence != MobileDirectPointer.Sequence)
			ClearExternalPickup();
		if (pickupSource.HasValue && pickupItem == null && !Main.mouseItem.IsAir)
			pickupItem = Main.mouseItem;
		if (!MobileDirectPointer.Held || pickupSequence == MobileDirectPointer.Sequence) return;
		pickupSequence = MobileDirectPointer.Sequence;
		if (!MobileDirectPointer.InterfaceActive || MobileDirectPointer.RightPointer.HasValue
			|| !Active || !Main.hasFocus || !Main.mouseItem.IsAir) return;
		pickupStart = MobileDirectPointer.ContactPosition;
		pickupSource = MobileExternalUiSystem.ReceiverAt(pickupStart);
	}

	internal void FinishExternalPickup()
	{
		if (pickupSource is not { } source) return;
		if (MobileDirectPointer.Held && Active && Main.hasFocus) {
			if (Main.mouseItem.IsAir && pickupItem == null) return;
			pickupItem ??= Main.mouseItem;
			if (ReferenceEquals(pickupItem, Main.mouseItem) && !pickupItem.IsAir) return;
		}
		var item = pickupItem;
		ClearExternalPickup();
		var point = MobileDirectPointer.ContactPosition;
		if (item == null || !ReferenceEquals(item, Main.mouseItem) || item.IsAir || !Active || !Main.hasFocus
			|| !MobileDirectPointer.InterfaceActive || MobileDirectPointer.Held || MobileDirectPointer.Sequence != pickupSequence
			|| Main.mapFullscreen || Main.hideUI || Main.LocalPlayer.HasLockedInventory() || leftPage != 0
			|| dragSource.HasValue || splitSource.HasValue || inventoryToolsOpen || infoPanelOpen || loadoutOpen
			|| Vector2.DistanceSquared(point, pickupStart) < 64 * layout.Scale * layout.Scale
			|| !HitsGestureSlot(point) || MobileExternalUiSystem.BlocksInventory(point)
			|| MobileExternalUiSystem.ReceiverAt(pickupStart) != source) return;

		foreach (var target in gestureSlots) {
			if (!target.Bounds.Contains(point.ToPoint()) || !visibleHitAreas.Contains(target.Bounds)
				|| target.Locked || target.Context != ItemSlot.Context.InventoryItem
				|| !ReferenceEquals(target.Items, Main.LocalPlayer.inventory) || !target.Accepts(item)) continue;
			if (!target.Item.IsAir && (target.Item.stack >= target.Item.maxStack || !CanMergeItems(target.Item, item))) return;
			ClickCursorSlot(target, point);
			return;
		}
	}
}
