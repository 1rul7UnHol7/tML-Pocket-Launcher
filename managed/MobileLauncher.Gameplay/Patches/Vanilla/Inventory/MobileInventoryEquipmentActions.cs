using System;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.ModLoader;
using Terraria.UI;

namespace MobileJoystick;

public partial class MobileInventorySystem
{
	private InventoryGestureSlot? selectedEquipment;
	private Item selectedEquipmentItem;
	private Item[] accessoryPreview = Array.Empty<Item>();

	// PickItemMovementAction checks every equipped item, including the one
	// still in the drag origin. Reproduce the two native placements on a copy
	// so previewing a move never unequips anything or changes the cursor.
	private bool CanMoveAccessory(InventoryGestureSlot source, InventoryGestureSlot target)
	{
		if (source.Locked || MobileInventoryNative.AccessoryConflict is not { } conflicts
			|| MobileInventoryNative.ModAccessories is not { } modded) return false;
		var armor = Main.LocalPlayer.armor;
		int from = source.Index + (source.Context < 0 ? armor.Length : 0);
		int to = target.Index + (target.Context < 0 ? armor.Length : 0);
		if (!ReferenceEquals(source.Items, source.Context < 0 ? modded : armor)
			|| !ReferenceEquals(target.Items, target.Context < 0 ? modded : armor)) return false;
		int count = armor.Length + modded.Length;
		if (accessoryPreview.Length != count) accessoryPreview = new Item[count];
		armor.CopyTo(accessoryPreview, 0);
		modded.CopyTo(accessoryPreview, armor.Length);
		try {
			accessoryPreview[from] = emptyDragSlot;
			if (!Fits(target, source.Item, to)) return false;
			if (target.Item.IsAir) return true;
			accessoryPreview[to] = source.Item;
			return Fits(source, target.Item, from);
		}
		finally { Array.Clear(accessoryPreview); }

		bool Fits(InventoryGestureSlot slot, Item item, int index) => item.accessory
			&& (Math.Abs(slot.Context) != ItemSlot.Context.EquipAccessoryVanity || item.FitsAccessoryVanitySlot)
			&& (slot.Context >= 0 || LoaderManager.Get<AccessorySlotLoader>().CanAcceptItem(slot.Index, item, slot.Context))
			&& !conflicts(accessoryPreview, item, index);
	}

	private void InspectEquipment(InventoryGestureSlot slot)
	{
		SelectEquipment(slot);
		if (slot.Item.IsAir) CloseRecipeDetails();
		else OpenItemDetails(slot);
	}

	private void SwapEquipmentPair(InventoryGestureSlot tapped)
	{
		// Vanilla and modded equipment arrays both store vanity in the second half.
		// Match by array and index, even when the user has moved individual cells.
		int half = tapped.Items.Length / 2;
		int partner = tapped.Index < half ? tapped.Index + half : tapped.Index - half;
		foreach (var slot in gestureSlots) {
			if (!slot.HasVanityPair || !ReferenceEquals(slot.Items, tapped.Items) || slot.Index != partner) continue;
			if (!CanDropOnSlot(tapped, slot)) return;
			var vanity = tapped.Index >= half ? tapped : slot;
			MobileMouseButtons.RightClickInventorySlot(vanity.Items, vanity.Context, vanity.Index, vanity.Bounds.Center.ToVector2());
			ConsumeNativeClick();
			InspectEquipment(tapped.Item.IsAir ? slot : tapped);
			return;
		}
	}

	private void SelectEquipment(InventoryGestureSlot slot)
	{
		ClearOtherSlotSelections();
		selectedEquipment = slot.Item.IsAir ? null : slot;
		selectedEquipmentItem = slot.Item.IsAir ? null : slot.Item;
	}

	private bool IsSelectedEquipment(InventoryGestureSlot slot) => selectedEquipment is { } selected
		&& slot.Context == selected.Context && slot.SameSlot(selected) && ReferenceEquals(slot.Item, selectedEquipmentItem);

	private bool TryGetEquipmentHidden(int context, int index, out bool hidden)
	{
		Player player = Main.LocalPlayer;
		switch (context) {
			case ItemSlot.Context.EquipAccessory:
				hidden = player.hideVisibleAccessory[index];
				return true;
			case ItemSlot.Context.ModdedAccessorySlot when MobileInventoryNative.ModVisibility is { } flags && (uint)index < flags.Length:
				hidden = flags[index];
				return true;
			case 19: // pet
			case 20: // light pet
				hidden = player.hideMisc[index];
				return true;
			default:
				hidden = false;
				return false;
		}
	}

	private void ToggleEquipmentVisibility(int context, int index)
	{
		Player player = Main.LocalPlayer;
		switch (context) {
			case ItemSlot.Context.ModdedAccessorySlot:
				// ModAccessorySlotPlayer.SendClientChanges sends this slot's visual state.
				if (MobileInventoryNative.ModVisibility is { } flags && (uint)index < flags.Length) flags[index] = !flags[index];
				return;
			case ItemSlot.Context.EquipAccessory: player.hideVisibleAccessory[index] = !player.hideVisibleAccessory[index]; break;
			case 19: player.TogglePet(); break;
			case 20: player.ToggleLight(); break;
			default: return;
		}
		SyncAppearance();
	}

	private void DrawSlotVisibility(Rectangle bounds, int context, int index)
	{
		// Direct touch uses the eye button below the grid. Keep the entire cell
		// available for a swipe, including the corner used by the desktop toggle.
		if (!TryGetEquipmentHidden(context, index, out bool hidden)) return;
		if (MobileTouchInput.UsingTouch && !MobileJoystickInput.TouchpadActive) {
			visibilityTicks.Add((PeLayoutMetrics.VisibilityBadge(bounds), hidden));
			return;
		}
		Visibility(bounds, hidden, () => ToggleEquipmentVisibility(context, index));
	}

	private void DrawEquipmentActions()
	{
		// Resolve against the slots actually drawn in this frame. A loadout change, a
		// disappearing mod slot or a replacement item invalidates the old selection.
		InventoryGestureSlot? current = null;
		if (selectedEquipment.HasValue) {
			foreach (var slot in gestureSlots) {
				if (!IsSelectedEquipment(slot) || slot.Item.IsAir) continue;
				current = slot;
				break;
			}
			if (!current.HasValue) { selectedEquipment = null; selectedEquipmentItem = null; }
		}
		if (!dragging && current is { } selected && !equipmentFaceDrawn) Border(selected.Bounds, Color.Gold);
		bool hidden = false;
		bool canToggle = !dragging && current is { } target && TryGetEquipmentHidden(target.Context, target.Index, out hidden);
		if (IconButton(layout.EquipmentVisibility, hidden ? "VisibilityOff" : "VisibilityOn", T(hidden ? "Show" : "Hide"), enabled: canToggle))
			ToggleEquipmentVisibility(current.Value.Context, current.Value.Index);

		Rectangle bounds = layout.CraftAction;
		Player player = Main.LocalPlayer;
		int destination = !dragging && current is { } source && Main.mouseItem.IsAir && player.itemAnimation == 0 && player.itemTime == 0
			? FindUnequipDestination(player, source.Item) : -1;
		bool enabled = destination >= 0;
		Color tint = enabled ? Color.White : Color.White * .4f;
		InventoryButtonSurface(bounds, "SlotGreen", tint * .86f, enabled);
		if (!DrawElement(layout.CraftAction, tint, "UnequipBag"))
			InventoryGlyph("UnequipBag", ActionInset(bounds, 10, 4, 42, 42), tint);
		Text(T("Unequip"), ActionInset(bounds, 0, 42, 62, 20), .8f, tint);
		Tooltip(bounds, T("Unequip"));
		if (!enabled || !Click(bounds)) return;

		var equipment = current.Value;
		int previousOverride = Main.cursorOverride;
		try {
			Main.cursorOverride = 0;
			// Empty-cursor removal is valid even for a disabled but occupied slot.
			// Native LeftClick enforces item locks and the signed tML slot context.
			NativeTouchClick(() => ItemSlot.LeftClick(equipment.Items, equipment.Context, equipment.Index));
			if (!Main.mouseItem.IsAir) {
				// A mod callback may have changed the inventory while handling removal.
				// Recheck before placement. Keep any unaccepted remainder on the cursor.
				int targetSlot = FindUnequipDestination(player, Main.mouseItem);
				if (targetSlot >= 0) NativeTouchClick(() => ItemSlot.LeftClick(player.inventory, ItemSlot.Context.InventoryItem, targetSlot));
			}
		} finally { Main.cursorOverride = previousOverride; }
		if (!Main.mouseItem.IsAir) { touchCursorItem = Main.mouseItem; touchCursorPosition = pointer; }
		CloseRecipeDetails();
		Recipe.FindRecipes();
	}

	private static int FindUnequipDestination(Player player, Item item)
	{
		int empty = -1;
		for (int i = 0; i < 50; i++) {
			Item other = player.inventory[i];
			if (other.IsAir) { if (empty < 0) empty = i; continue; }
			if (item.stack <= other.maxStack - other.stack && other.type == item.type && other.prefix == item.prefix && ItemLoader.CanStack(other, item)) return i;
		}
		return empty;
	}
}
