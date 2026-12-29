using System;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameInput;
using Terraria.ModLoader;
using Terraria.UI;
using Phase = MobileJoystick.MobileModPopupTouch.Phase;

namespace MobileJoystick;

public partial class MobileInventorySystem
{
	internal static bool DragFinger(int id) => id >= 0 && Instance.touchId == id && Instance.dragSource.HasValue;

	// Terraria picks up and places on separate presses. Keep the real stack in
	// its slot until the next UI update can deliver the destination press.
	private sealed class ExternalDrop(InventoryGestureSlot source, Vector2 point,
		MobileExternalUiSystem.ItemReceiver receiver, int amount, bool touch)
	{
		internal readonly InventoryGestureSlot Source = source;
		internal readonly Vector2 Point = point;
		internal readonly MobileExternalUiSystem.ItemReceiver Receiver = receiver;
		internal readonly int Amount = amount;
		internal readonly bool Touch = touch;
		internal Phase? Phase;
		internal Item Carried;
		internal int Stack;
		internal bool Drawn, Consumed;
	}

	private ExternalDrop externalDrop;
	private (InventoryGestureSlot Source, Vector2 Point, int Amount)? worldDrop;
	private (Vector2 Point, string Layer)? hoverClaim;

	// A hand-drawn panel can claim Terraria's mouse without a UIElement or an
	// ItemSlot.Draw call. Only trust a new claim at the drag finger's exact pixel.
	internal bool WatchingDrag => worldDrop.HasValue || dragFromTouch && dragSource.HasValue;

	internal void ObserveDragClaim(string layer)
	{
		if (!WatchingDrag || MobileDirectPointer.HasContact) return;
		var point = new Vector2(PlayerInput.MouseInfo.X, PlayerInput.MouseInfo.Y);
		if (point == (worldDrop?.Point ?? (pointerReleased ? pointerReleasePosition : pointer)))
			hoverClaim = (point, layer);
	}

	private void ResolveWorldDrop()
	{
		if (worldDrop is not { } pending) return;
		worldDrop = null;
		if (!Active || !Main.hasFocus || Main.hideUI || Main.mapFullscreen || !Main.mouseItem.IsAir) return;
		var receiver = MobileExternalUiSystem.ReceiverAt(pending.Point);
		if (!receiver.HasValue && hoverClaim is { } claim && claim.Point == pending.Point && !HitArea(pending.Point))
			receiver = new(claim.Layer, null);
		if (receiver.HasValue) {
			if (CanPlaceExternal) externalDrop = new(pending.Source, pending.Point, receiver.Value, pending.Amount, true);
		}
		else if (!MobileExternalUiSystem.BlocksInventory(pending.Point) && IsWorldDropPosition(pending.Point))
			DropInventoryItem(pending.Source, pending.Amount);
	}

	private bool CanPlaceExternal => Active && Main.hasFocus && !Main.hideUI && !Main.mapFullscreen
		&& !MobileModPopupTouch.Busy && !MobileDirectPointer.HasContact && !Main.LocalPlayer.HasLockedInventory()
		&& Main.LocalPlayer.itemAnimation == 0 && Main.LocalPlayer.itemTime == 0;

	private bool SourceAccessible(InventoryGestureSlot source)
	{
		if (source.Locked || Main.LocalPlayer.HasLockedInventory()) return false;
		if (IsContainerSlot(source)) return TryGetOpenContainer(out var open) && ReferenceEquals(open, source.Items);
		if (source.Items == reforgeSlot) return Main.InReforgeMenu && ReferenceEquals(source.Item, Main.reforgeItem);
		if (source.Items == guideSlot) return guideSession && guideQuery && ReferenceEquals(source.Item, Main.guideItem);
		if (source.Items == trashSlot) return ReferenceEquals(source.Item, Main.LocalPlayer.trashItem);
		return true;
	}

	// These single-slot arrays normally get written back at the end of DrawInventory.
	// A native pickup or return during UpdateUI must commit before the next draw.
	private void ClickExternalSource(InventoryGestureSlot source)
	{
		NativeTouchClick(() => ItemSlot.LeftClick(source.Items, source.Context, source.Index));
		if (source.Items == reforgeSlot) Main.reforgeItem = source.Item;
		else if (source.Items == guideSlot) SyncGuideQuerySlot();
		else if (source.Items == trashSlot) Main.LocalPlayer.trashItem = source.Item;
	}

	private void QueueExternalDrop(InventoryGestureSlot source, Vector2 point)
	{
		if (externalDrop != null || !CanPlaceExternal || !Main.mouseItem.IsAir || !SourceAccessible(source)
			|| MobileExternalUiSystem.ReceiverAt(point) is not { } receiver) return;
		externalDrop = new(source, point, receiver, dragAmount, dragFromTouch);
	}

	private bool PickUpForDrop(ExternalDrop drop)
	{
		var source = drop.Source;
		if (!SourceAccessible(source) || !Main.mouseItem.IsAir || !ReferenceEquals(source.Item, dragItem)
			|| source.Item.IsAir || source.Item.stack != dragStack || source.Item.type != dragType
			|| source.Item.prefix != dragPrefix || drop.Amount < 0 || drop.Amount > dragStack
			|| !gestureSlots.Exists(slot => slot.SameSlot(source) && slot.Context == source.Context && !slot.Locked)) return false;
		int cursor = Main.cursorOverride;
		try {
			Main.cursorOverride = 0;
			if (drop.Amount > 0 && drop.Amount < dragStack) {
				Main.mouseItem = ItemLoader.TransferWithLimit(source.Item, drop.Amount);
				SyncSplitChestSlot(source);
			}
			else ClickExternalSource(source);
			if (Main.mouseItem.IsAir) return false;
			drop.Carried = Main.mouseItem;
			drop.Stack = Main.mouseItem.stack;
			splitSource = null;
			return StillOverReceiver(drop);
		}
		finally { Main.cursorOverride = cursor; }
	}

	private static bool StillOverReceiver(ExternalDrop drop)
	{
		var current = MobileExternalUiSystem.ReceiverAt(drop.Point);
		if (drop.Receiver.Owner != null) return current == drop.Receiver;
		return current == null && !MobileExternalUiSystem.BlocksInventory(drop.Point)
			&& MobileExternalUiSystem.LayerAvailable(drop.Receiver.Layer);
	}

	// The same edge reaches UserInterface.Update, polling mods and the receiving
	// draw layer. No mod callback is invoked directly or outside its own pass.
	internal void UpdateExternalDrop(Action<GameTime> update, GameTime time)
	{
		var drop = externalDrop;
		try {
			if (drop.Phase == Phase.Up || !CanPlaceExternal || pointerDown || dragSource.HasValue
				|| !StillOverReceiver(drop)
				|| drop.Phase == null && !PickUpForDrop(drop)) {
				FinishExternalDrop();
				update(time);
				return;
			}
			// Catch-up updates can run before the first draw. Keep the mouse down
			// without repeating the edge until draw-only controls have polled it.
			drop.Phase = drop.Phase == null ? Phase.Down : drop.Drawn || drop.Consumed ? Phase.Up : Phase.Hold;
			if (drop.Phase == Phase.Up) drop.Drawn = false;
			// A draw-only claim has no UpdateUI receiver.
			bool drawOnly = drop.Receiver.Owner is MobileModPopupTouch.Route || drop.Receiver.Owner == null && drop.Receiver.Layer != null;
			using var mouse = drawOnly ? default : DropPointer(drop, drop.Phase.Value, Main.UIScale);
			update(time);
			drop.Consumed = (!drawOnly && drop.Phase == Phase.Down && !Main.mouseLeftRelease)
				|| !ReferenceEquals(drop.Carried, Main.mouseItem) || drop.Stack != Main.mouseItem.stack;
		}
		catch {
			FinishExternalDrop();
			throw;
		}
	}

	internal bool HasExternalDrop => externalDrop != null;

	internal UIState DropState => externalDrop?.Phase != null ? externalDrop.Receiver.State : null;

	private static MobileModPopupTouch.PointerScope DropPointer(ExternalDrop drop, Phase phase, float scale)
		=> new(new MobileModPopupTouch.Sample(drop.Point, phase, null), scale, null, syntheticClick: true);

	internal MobileModPopupTouch.PointerScope ExternalDrawPointer(GameInterfaceLayer layer, float scale)
	{
		if (externalDrop is not { } drop || drop.Phase == null || drop.Drawn
			|| !drop.Receiver.MatchesLayer(layer) || !CanPlaceExternal
			|| drop.Phase != Phase.Up && drop.Consumed) return default;
		drop.Drawn = true;
		return DropPointer(drop, drop.Phase == Phase.Up ? Phase.Up : Phase.Down, scale);
	}

	private void EndExternalDropFrame()
	{
		ResolveWorldDrop();
		if (externalDrop?.Phase == Phase.Up) FinishExternalDrop();
		else if (externalDrop?.Phase != null) externalDrop.Drawn = true;
	}

	internal void FinishExternalDrop()
	{
		var drop = externalDrop;
		externalDrop = null;
		if (drop?.Carried == null) return;
		// A mod can accept part of a stack, reject it or return another item.
		// Only return what is actually on the cursor, never a saved copy.
		var source = drop.Source;
		int cursor = Main.cursorOverride;
		try {
			Main.cursorOverride = 0;
			if (!Main.mouseItem.IsAir && SourceAccessible(source) && source.Accepts(Main.mouseItem)
				&& (source.Item.IsAir || source.Item.stack < source.Item.maxStack && CanMergeItems(source.Item, Main.mouseItem)))
				ClickExternalSource(source);
			if (drop.Touch && !Main.mouseItem.IsAir) {
				touchCursorItem = Main.mouseItem;
				touchCursorPosition = drop.Point;
			}
		}
		finally { Main.cursorOverride = cursor; }
		Recipe.FindRecipes();
	}
}
