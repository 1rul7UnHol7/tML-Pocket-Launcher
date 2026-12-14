using Terraria;
using Terraria.ID;
using Terraria.ModLoader;
using Terraria.UI;

namespace MobileJoystick;

public partial class MobileInventorySystem
{
	private static bool TryGetOpenContainer(out Item[] items)
	{
		items = null;
		int chest = Main.LocalPlayer.chest;
		if (chest < -5 || chest == -1 || chest >= Main.chest.Length || chest >= 0 && Main.chest[chest] == null) return false;
		ChestUI.GetContainerUsageInfo(out _, out items);
		return items != null;
	}

	private bool CanUseContainerAction => Active && rightPage == 2 && !editorRendering && !MobileShop
		&& display.Owner == null && !Main.InReforgeMenu && Main.mouseItem.IsAir
		&& !dragSource.HasValue && !magicDragging
		&& Main.LocalPlayer.itemAnimation == 0 && Main.LocalPlayer.ItemTimeIsZero && !Main.LocalPlayer.HasLockedInventory();

	private static int BagContext(int slot) => slot < 50 ? ItemSlot.Context.InventoryItem
		: slot < 54 ? ItemSlot.Context.InventoryCoin : ItemSlot.Context.InventoryAmmo;

	private int SelectedBagContext => BagContext(selectedSlot);

	private bool CanDepositSelected => CanUseContainerAction && !splitSource.HasValue && leftPage == 0 && (uint)selectedSlot < 58
		&& !selectedContainerSlot.HasValue && !HasSelectedMagicSlot && TryGetOpenContainer(out var items)
		&& Main.LocalPlayer.inventory[selectedSlot] is { IsAir: false, favorited: false } item
		&& CanFitSelectedStack(item, items) && ChestUI.TryPlacingInChest(item, true, SelectedBagContext);

	private static bool CanFitSelectedStack(Item source, Item[] storage)
	{
		int remaining = source.stack;
		for (int i = 0; i < System.Math.Min(Chest.maxItems, storage.Length); i++) {
			Item target = storage[i];
			if (target.stack == 0) return true;
			if (source.maxStack <= 1 || target.stack >= target.maxStack || source.netID != target.netID || source.type != target.type
				|| !ItemLoader.CanStack(target, source)) continue;
			remaining -= target.maxStack - target.stack;
			if (remaining <= 0) return true;
		}
		return false;
	}

	private bool CanLootSelected => CanUseContainerAction && ContainerSelectionValid
		&& (!splitSource.HasValue || SplittingContainer && splitSource.Value.SameSlot(selectedContainerSlot.Value))
		&& Main.LocalPlayer.ItemSpace(selectedContainerItem).CanTakeItemToPersonalInventory;

	private static void SyncSplitChestSlot(InventoryGestureSlot slot)
	{
		if (slot.Context == ItemSlot.Context.ChestItem) SyncWorldChestSlot(slot.Items, slot.Index);
	}

	private static void SyncWorldChestSlot(Item[] items, int index)
	{
		int chest = Main.LocalPlayer.chest;
		if (Main.netMode != NetmodeID.SinglePlayer && chest >= 0
			&& TryGetOpenContainer(out var openItems) && ReferenceEquals(items, openItems))
			NetMessage.SendData(MessageID.SyncChestItem, -1, -1, null, chest, index);
	}

	private bool TryStackInventoryToContainer() => TransferExistingStacks(deposit: true);

	private bool TryRestockInventoryFromContainer() => TransferExistingStacks(deposit: false);

	private bool TransferExistingStacks(bool deposit)
	{
		if (!CanUseContainerAction || splitSource.HasValue || !TryGetOpenContainer(out var items)) return false;
		Player player = Main.LocalPlayer;
		Item[] bag = player.inventory;
		int bagCount = System.Math.Min(58, bag.Length);
		int containerCount = System.Math.Min(Chest.maxItems, items.Length);
		int containerContext = player.chest >= 0 ? ItemSlot.Context.ChestItem
			: player.chest == -5 ? ItemSlot.Context.VoidItem : ItemSlot.Context.BankItem;
		bool moved = false;
		for (int c = 0; c < containerCount; c++) {
			Item containerItem = items[c];
			if (containerItem.IsAir || (deposit ? containerItem.stack >= containerItem.maxStack : containerItem.favorited)) continue;
			bool slotChanged = false;
			for (int b = 0; b < bagCount; b++) {
				if (player.inventoryChestStack[b]) continue;
				Item source = deposit ? bag[b] : containerItem;
				Item target = deposit ? containerItem : bag[b];
				if (source.IsAir || source.favorited || target.IsAir || target.stack >= target.maxStack
					|| source.maxStack <= 1 || source.type != target.type || source.netID != target.netID) continue;
				if (ItemSlot.PickItemMovementAction(deposit ? items : bag, deposit ? containerContext : BagContext(b),
					deposit ? c : b, source) < 0) continue;
				if (!ItemLoader.TryStackItems(target, source, out int transferred) || transferred <= 0) continue;
				if (source.stack <= 0) source.TurnToAir();
				slotChanged = true;
				if (deposit ? target.stack >= target.maxStack : source.IsAir) break;
			}
			if (!slotChanged) continue;
			moved = true;
			SyncWorldChestSlot(items, c);
		}
		if (moved) FinishSelectedTransfer();
		return moved;
	}

	private void DepositSelected()
	{
		if (!CanDepositSelected) return;
		Item item = Main.LocalPlayer.inventory[selectedSlot];
		int before = item.stack;
		// Native placement runs stacking hooks and synchronizes the changed world chest slots.
		ChestUI.TryPlacingInChest(item, false, SelectedBagContext);
		if (item.IsAir || item.stack < before) FinishSelectedTransfer();
	}

	private void PlaceSplitStack(bool right)
	{
		Player player = Main.LocalPlayer;
		if (splitSource is not { } source || source.Locked || !Main.mouseItem.IsAir || player.itemAnimation != 0
			|| !player.ItemTimeIsZero || player.HasLockedInventory() || !ReferenceEquals(source.Item, splitItem)
			|| source.Item.stack != splitStack || source.Item.type != splitType || source.Item.prefix != splitPrefix) return;
		if (SplittingContainer ? !ContainerSelectionValid : !ReferenceEquals(source.Items, player.inventory)) return;
		Item[] destination = player.inventory;
		bool toChest = right && OnContainerPage;
		if (toChest && !TryGetOpenContainer(out destination)) return;
		bool sameStorage = ReferenceEquals(source.Items, destination);
		int amount = right ? SplitOutputAmount : splitStack - SplitOutputAmount;
		int count = System.Math.Min(toChest ? Chest.maxItems : 58, destination.Length);
		int emptySlot = -1;
		int remaining = amount;
		var merges = new System.Collections.Generic.List<(int Slot, int Count)>();
		// Reserve capacity for the entire preview before changing either storage.
		for (int i = 0; i < count && remaining > 0; i++) {
			if (!toChest && player.inventoryChestStack[i]) continue;
			int context = !toChest ? BagContext(i) : player.chest >= 0 ? ItemSlot.Context.ChestItem
				: player.chest == -5 ? ItemSlot.Context.VoidItem : ItemSlot.Context.BankItem;
			if (ItemSlot.PickItemMovementAction(destination, context, i, source.Item) < 0) continue;
			Item target = destination[i];
			if (target.IsAir) {
				if (emptySlot < 0) emptySlot = i;
				if (sameStorage) break;
			} else if (!sameStorage && target.stack < target.maxStack && CanMergeItems(target, source.Item)) {
				int take = System.Math.Min(remaining, target.maxStack - target.stack);
				merges.Add((i, take));
				remaining -= take;
			}
		}
		if (remaining > 0 && emptySlot < 0) return;
		foreach (var merge in merges) {
			ItemLoader.StackItems(destination[merge.Slot], source.Item, out _, numToTransfer: merge.Count);
			if (toChest) SyncWorldChestSlot(destination, merge.Slot);
		}
		if (remaining > 0) {
			destination[emptySlot] = ItemLoader.TransferWithLimit(source.Item, remaining);
			if (toChest) SyncWorldChestSlot(destination, emptySlot);
		}
		SyncSplitChestSlot(source);
		splitSource = null;
		splitSliding = false;
		FinishSelectedTransfer();
	}

	private void LootSelected()
	{
		if (!CanLootSelected) return;
		if (SplittingContainer) {
			PlaceSplitStack(right: false);
			return;
		}
		var slot = selectedContainerSlot.Value;
		int before = slot.Item.stack;
		slot.Items[slot.Index] = Main.LocalPlayer.GetItem(Main.myPlayer, slot.Item, GetItemSettings.InventoryUIToInventorySettings);
		if (!slot.Item.IsAir && slot.Item.stack == before) return;
		SyncSplitChestSlot(slot);
		splitSource = null;
		selectedContainerItem = slot.Item;
		if (slot.Item.IsAir) {
			selectedContainerSlot = null;
			selectedContainerItem = null;
		}
		FinishSelectedTransfer();
	}

	private void FinishSelectedTransfer()
	{
		lastTappedSlot = null;
		lastTappedItem = null;
		CloseRecipeDetails();
		Recipe.FindRecipes();
	}
}
