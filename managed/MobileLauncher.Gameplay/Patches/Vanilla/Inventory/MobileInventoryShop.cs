using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameContent;
using Terraria.GameContent.UI;
using Terraria.ID;
using Terraria.ModLoader;
using Terraria.UI;

namespace MobileJoystick;

public partial class MobileInventorySystem
{
	private int selectedShopSlot = -1, selectedShopNpc = -1;
	private Item[] selectedShopStock;
	private Item pendingOffer;
	private int pendingType, pendingQuantity;
	private ulong nextShopQuantityTick, shopPressTick;
	// Two updates at this budget cover the acceleration through a full 9,999-item stack.
	private const int ShopUnitsPerUpdate = 48;
	private (ulong Tick, int Units, int Type, bool ToCursor) shopRemainder;

	private void SelectShopItem(Item[] stock, int index, Rectangle bounds)
	{
		selectedShopStock = stock; selectedShopNpc = Main.LocalPlayer.talkNPC;
		selectedShopSlot = index;
		repeatingOutput = null;
		if (!stock[index].IsAir) OpenItemDetails(new InventoryGestureSlot(stock, ItemSlot.Context.ShopItem, index, bounds, false));
		else CloseRecipeDetails();
	}

	private void DrawShop()
	{
		if (Main.npcShop <= 0 || Main.npcShop >= Main.instance.shop.Length || Main.instance.shop[Main.npcShop] is not Chest shop) return;
		if (!ReferenceEquals(selectedShopStock, shop.item) || selectedShopNpc != Main.LocalPlayer.talkNPC) {
			selectedShopSlot = -1;
			pendingOffer = null;
		}
		for (int i = 0; i < Math.Min(40, shop.item.Length); i++) {
			var cell = layout.ShopSlot(i);
			Rectangle r = layout.Pick(cell, MobileInterfaceRegion.Shop);
			DrawPhoneSlot(shop.item[i], ItemSlot.Context.ShopItem, i, cell);
			if (!used && pointerPressed && Hover(r)) {
				SelectShopItem(shop.item, i, r);
				pendingOffer = Main.mouseItem.IsAir && !shop.item[i].IsAir ? shop.item[i] : null;
				pendingType = shop.item[i].type;
				pendingQuantity = 1;
				shopPressTick = inputVersion;
				nextShopQuantityTick = inputVersion + 20;
				used = true;
			}
		}
		if (selectedShopSlot >= 0 && !shop.item[selectedShopSlot].IsAir) {
			Rectangle selected = layout.ShopSlot(selectedShopSlot);
			InventorySurface(selected, "ToolOutline", Color.YellowGreen);
			if (itemDetailsSource is { Context: ItemSlot.Context.ShopItem }) recipeDetailsExpires = InventoryUiTick + 300;
		}
		UpdateShopDrag(shop.item);
		NPC npc = Main.npc[Main.LocalPlayer.talkNPC];
		Rectangle close = layout.ShopClose;
		InventoryButtonSurface(close, "SlotShop", Color.White);
		if (!DrawElement(layout.ShopClose, Color.White, "SlotShop")) MobileInteractionArtwork.DrawNpc(Main.spriteBatch, npc, close.Center.ToVector2(), close.Width * .8f, Color.White);
		Tooltip(close, T("CloseShop"));
		if (Click(close)) { Main.LocalPlayer.SetTalkNPC(-1); Main.SetNPCShopIndex(0); selectedShopSlot = -1; CloseRecipeDetails(); Recipe.FindRecipes(); return; }
		Rectangle buy = layout.ShopBuy;
		bool available = selectedShopSlot >= 0 && !shop.item[selectedShopSlot].IsAir;
		InventoryButtonSurface(buy, "SlotShop", available ? Color.White : Color.White * .4f, available);
		DrawElement(layout.ShopBuy, available ? Color.White : Color.White * .4f, "SlotShop");
		if (available) MobileJoystickSystem.DrawItemIcon(Main.spriteBatch, shop.item[selectedShopSlot], buy.Center.ToVector2() - new Vector2(0, buy.Width * (8f / 62)), buy.Width * .65f, Color.White);
		Text(T("Buy"), new Rectangle(buy.X, buy.Bottom - (int)(buy.Width * (22f / 62)), buy.Width, (int)(buy.Width * (22f / 62))), .8f);
		Item offer = available ? shop.item[selectedShopSlot] : null;
		if (TakeTransactionPress(offer, buy, crafting: false)) BuyShopItem(selectedShopSlot);
		double price = Main.LocalPlayer.currentShoppingSettings.PriceAdjustment;
		Text(T("Price") + $" {price:P0}", layout.WithinRight(MobileInterfaceRegion.Shop, 300, 260, 150, 32), .75f);
		long savings = ShopSavings(Main.LocalPlayer);
		string balance = savings == 0 ? "0 " + Lang.inter[18].Value : CoinPrice(savings);
		Text(Lang.inter[66].Value + " " + balance, layout.WithinRight(MobileInterfaceRegion.Shop, 74, 292, 376, 30), .75f);
	}

	private static long ShopSavings(Player player) => Utils.CoinsCombineStacks(out _,
		Utils.CoinsCount(out _, player.bank.item), Utils.CoinsCount(out _, player.bank2.item),
		Utils.CoinsCount(out _, player.bank3.item), Utils.CoinsCount(out _, player.bank4.item));

	private void UpdateShopDrag(Item[] stock)
	{
		if (pendingOffer == null) return;
		if ((uint)selectedShopSlot >= stock.Length || !ReferenceEquals(stock[selectedShopSlot], pendingOffer)
			|| pendingOffer.type != pendingType || pendingOffer.IsAir || !Main.mouseItem.IsAir || pointerCancelled
			|| Main.LocalPlayer.HasLockedInventory()) { pendingOffer = null; return; }
		bool overOffer = layout.Pick(layout.ShopSlot(selectedShopSlot), MobileInterfaceRegion.Shop).Contains(pointer.ToPoint());
		bool held = inputVersion - shopPressTick >= 20;
		if (!held && !overOffer) { pendingOffer = null; return; }
		if (pointerDown && inputVersion >= nextShopQuantityTick && overOffer) {
			int limit = pendingOffer.buyOnce ? Math.Min(pendingOffer.stack, pendingOffer.maxStack) : pendingOffer.maxStack;
			pendingQuantity = Math.Min(limit, pendingQuantity + 1);
			nextShopQuantityTick = inputVersion + (ulong)ShopRepeatDelay(inputVersion - shopPressTick);
		}
		Point drop = (pointerReleased ? pointerReleasePosition : pointer).ToPoint();
		if (held) {
			CloseRecipeDetails();
			int size = Math.Max(1, ((Rectangle)layout.ShopSlot(selectedShopSlot)).Height);
			MobileJoystickSystem.DrawItemIcon(Main.spriteBatch, pendingOffer, new Vector2(drop.X, drop.Y - size), size * .85f, Color.White);
			Text(pendingQuantity.ToString(), new Rectangle(drop.X, drop.Y - size, size, size / 2));
		}
		if (!pointerReleased) return;
		Item offer = pendingOffer;
		pendingOffer = null;
		if (!held || MobileExternalUiSystem.BlocksInventory(pointerReleasePosition)) return;
		if (offer.uniqueStack && Main.LocalPlayer.HasItem(offer.type)) return;
		foreach (var slot in gestureSlots) {
			if (!ReferenceEquals(slot.Items, Main.LocalPlayer.inventory) || slot.Index >= 50 || slot.Locked || !slot.Bounds.Contains(drop)) continue;
			if (!slot.Item.IsAir && !CanMergeItems(slot.Item, offer)) return;
			int capacity = slot.Item.IsAir ? offer.maxStack : slot.Item.maxStack - slot.Item.stack;
			int amount = Math.Min(pendingQuantity, capacity);
			if (amount <= 0) return;
			PurchaseShopUnits(stock, selectedShopSlot, amount);
			if (!Main.mouseItem.IsAir) {
				if (slot.Item.IsAir) { slot.Items[slot.Index] = Main.mouseItem; Main.mouseItem = new Item(); }
				else if (CanMergeItems(slot.Item, Main.mouseItem))
					ItemLoader.StackItems(slot.Item, Main.mouseItem, out _);
				Recipe.FindRecipes();
			}
			return;
		}
	}

	private bool IsShopDropTarget(Point point)
	{
		if (layout.ShopArea.Contains(point) || layout.ShopSell.Contains(point)) return true;
		var stock = Main.npcShop < Main.instance.shop.Length ? Main.instance.shop[Main.npcShop]?.item : null;
		for (int i = 0; stock != null && i < Math.Min(40, stock.Length); i++)
			if (layout.Pick(layout.ShopSlot(i), MobileInterfaceRegion.Shop).Contains(point)) return true;
		return false;
	}

	private void DrawShopSellAction()
	{
		Rectangle bounds = layout.ShopSell;
		bool available = selectedSlot >= 0 && selectedSlot < 50 && !Main.LocalPlayer.inventory[selectedSlot].IsAir;
		Item item = available ? Main.LocalPlayer.inventory[selectedSlot] : null;
		bool enabled = available && !item.favorited && (item.type < ItemID.CopperCoin || item.type > ItemID.PlatinumCoin);
		InventoryButtonSurface(bounds, "SlotShop", enabled ? Color.White : Color.White * .4f, enabled);
		DrawElement(layout.ShopSell, enabled ? Color.White : Color.White * .4f, "SlotShop");
		if (available) MobileJoystickSystem.DrawItemIcon(Main.spriteBatch, item, bounds.Center.ToVector2() - new Vector2(0, bounds.Width * (8f / 62)), bounds.Width * .65f, Color.White);
		Text(T("Sell"), new Rectangle(bounds.X, bounds.Bottom - (int)(bounds.Width * (22f / 62)), bounds.Width, (int)(bounds.Width * (22f / 62))), .8f);
		if (enabled && Click(bounds)) {
			int amount = splitSource.HasValue && splitSource.Value.Index == selectedSlot ? splitAmount : 0;
			SellInventoryItem(new InventoryGestureSlot(Main.LocalPlayer.inventory, ItemSlot.Context.InventoryItem, selectedSlot, layout.Inventory(selectedSlot), false), amount);
		}
	}

	// The mobile game's stack delay drops from 7 to 2 after successive holds of 30, 25, 20, 15 and 10 ticks.
	private static int ShopRepeatDelay(ulong heldTicks) => heldTicks switch {
		< 30 => 7, < 55 => 6, < 75 => 5, < 90 => 4, < 100 => 3, _ => 2
	};

	private void BuyShopItem(int index)
	{
		if (!MobileShop || Main.npcShop >= Main.instance.shop.Length) return;
		Item[] stock = Main.instance.shop[Main.npcShop].item;
		Item offer = stock[index];
		if (offer.IsAir) return;
		ulong heldTicks = inputVersion - transactionStartTick;
		int limit = offer.buyOnce ? Math.Min(offer.stack, offer.maxStack) : offer.maxStack;
		int type = offer.type;
		bool toCursor = !Main.mouseItem.IsAir;
		int requested;
		if (heldTicks > 0 && inputVersion == shopRemainder.Tick) {
			// This is the intervening tick of a two-tick repeat. Keep the original cadence.
			nextTransactionTick = inputVersion + 1;
			if (type != shopRemainder.Type || toCursor != shopRemainder.ToCursor) return;
			requested = Math.Min(shopRemainder.Units, limit);
		}
		else {
			// Once fully accelerated, vanilla adds one purchase every five more held ticks.
			ulong extra = heldTicks < 130 ? 0 : 1 + (heldTicks - 130) / 5;
			requested = 1 + (int)Math.Min(extra, (ulong)(limit - 1));
		}
		int amount = Math.Min(requested, ShopUnitsPerUpdate);
		if (toCursor) {
			int before = Main.mouseItem.stack;
			PurchaseShopUnits(stock, index, amount);
			if (Main.mouseItem.stack - before < amount) return;
		}
		else {
			int bought = 0;
			while (bought < amount) {
				if (offer.IsAir || offer.type != type || !ReferenceEquals(stock[index], offer)
					|| !Main.LocalPlayer.ItemSpace(offer).CanTakeItemToPersonalInventory) break;
				PurchaseShopUnits(stock, index, 1);
				if (Main.mouseItem.IsAir) break;
				bought++;
				Main.mouseItem = Main.LocalPlayer.GetItem(Main.myPlayer, Main.mouseItem, GetItemSettings.InventoryUIToInventorySettingsShowAsNew);
				if (!Main.mouseItem.IsAir) { repeatingOutput = null; break; }
			}
			if (bought > 0) Recipe.FindRecipes();
			if (bought < amount) return;
		}
		// Only a still-held, validated press can spend the second half. Never queue catch-up work.
		if (requested > amount && repeatingOutput != null) {
			nextTransactionTick = inputVersion + 1;
			shopRemainder = (nextTransactionTick, Math.Min(requested - amount, ShopUnitsPerUpdate), type, toCursor);
		}
	}

	private static void PurchaseShopUnits(Item[] stock, int index, int amount)
	{
		// Stop at the last available unit before vanilla turns a finite offer into air.
		if (stock[index].buyOnce) amount = Math.Min(amount, stock[index].stack);
		if (amount <= 0) return;
		bool oldRight = Main.mouseRight;
		int stackSplit = Main.stackSplit, fastStack = Main.superFastStack;
		try {
			Main.mouseRight = true;
			Main.stackSplit = 1;
			Main.superFastStack = amount - 1;
			ItemSlot.RightClick(stock, ItemSlot.Context.ShopItem, index);
		}
		finally {
			Main.mouseRight = oldRight;
			Main.stackSplit = stackSplit;
			Main.superFastStack = fastStack;
		}
	}

	private void SellInventoryItem(InventoryGestureSlot source, int amount = 0)
	{
		if (!MobileShop || source.Locked || !ReferenceEquals(source.Items, Main.LocalPlayer.inventory)
			|| source.Index >= 58 || source.Item.IsAir || source.Item.favorited
			|| source.Item.type >= ItemID.CopperCoin && source.Item.type <= ItemID.PlatinumCoin) return;
		if (amount > 0 && amount < source.Item.stack) {
			Item[] part = { ItemLoader.TransferWithLimit(source.Item, amount) };
			try { ItemSlot.SellOrTrash(part, source.Context, 0); }
			finally { if (!part[0].IsAir) ItemLoader.StackItems(source.Item, part[0], out _); }
		}
		else ItemSlot.SellOrTrash(source.Items, source.Context, source.Index);
		splitSource = null;
		CloseRecipeDetails();
	}

	// Add prices before ModifyTooltips so currency and mod tooltip hooks still apply.
	private void AppendShopPrice(Item item, ref int count, string[] text, string[] names)
	{
		if (!MobileShop || item.value < 0 || item.type >= ItemID.CopperCoin && item.type <= ItemID.PlatinumCoin) return;
		bool buying = itemDetailsSource is { Context: ItemSlot.Context.ShopItem };
		Main.LocalPlayer.GetItemExpectedPrice(item, out long selling, out long purchase);
		long price = buying ? purchase : Math.Max(1, selling / 5) * item.stack;
		if (!buying && selling > 0) price += (purchase - Math.Max(1, selling / 5)) * Math.Min(Main.shopSellbackHelper.GetAmount(item), item.stack);
		if (item.shopSpecialCurrency != -1) {
			int first = count;
			CustomCurrencyManager.GetPriceText(item.shopSpecialCurrency, text, ref count, buying ? purchase : selling);
			for (int i = first; i < count; i++) names[i] = "SpecialPrice";
			return;
		}
		names[count] = "Price";
		text[count++] = (buying ? Lang.tip[50].Value : Lang.tip[49].Value) + " " + (selling <= 0 && !buying ? T("NoValue") : CoinPrice(price));
	}

	private static string CoinPrice(long price)
	{
		var coins = new List<string>();
		int[] amounts = Utils.CoinsSplit(price);
		for (int i = 3; i >= 0; i--)
			if (amounts[i] > 0) coins.Add(amounts[i] + " " + Lang.inter[18 - i].Value);
		return coins.Count == 0 ? T("Free") : string.Join(" ", coins);
	}
}
