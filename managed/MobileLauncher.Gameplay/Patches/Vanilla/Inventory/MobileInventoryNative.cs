using System;
using System.Reflection;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.ModLoader;
using Terraria.ModLoader.Default;
using Terraria.UI;

namespace MobileJoystick;

// These cached accessors retain tML's crafting locks, custom slot callbacks,
// shared loadout checks and packet handling rather than duplicating them.
internal static class MobileInventoryNative
{
	private const BindingFlags Private = BindingFlags.Instance | BindingFlags.NonPublic;
	private const BindingFlags StaticPrivate = BindingFlags.Static | BindingFlags.NonPublic;
	private static readonly Action<Recipe> CraftItem = typeof(Main).GetMethod("CraftItem", StaticPrivate | BindingFlags.Public, null, new[] { typeof(Recipe) }, null)?.CreateDelegate<Action<Recipe>>();
	private static readonly FieldInfo Accessories = typeof(ModAccessorySlotPlayer).GetField("exAccessorySlot", Private);
	internal static readonly Func<Item[], Item, int, bool> AccessoryConflict = typeof(ItemSlot)
		.GetMethod("AccCheck_ForLocalPlayer", StaticPrivate | BindingFlags.Public, null, new[] { typeof(Item[]), typeof(Item), typeof(int) }, null)
		?.CreateDelegate<Func<Item[], Item, int, bool>>();
	internal static Item[] ModAccessories => Accessories?.GetValue(Main.LocalPlayer.GetModPlayer<ModAccessorySlotPlayer>()) as Item[];
	private static readonly FieldInfo Dyes = typeof(ModAccessorySlotPlayer).GetField("exDyesAccessory", Private);
	private static readonly FieldInfo Hidden = typeof(ModAccessorySlotPlayer).GetField("exHideAccessory", Private);
	private static readonly FieldInfo DrawCounter = typeof(AccessorySlotLoader).GetField("slotDrawLoopCounter", Private);
	private static readonly Action<AccessorySlotLoader, Item[], int, int, bool, int, int, bool> DrawSlot = typeof(AccessorySlotLoader).GetMethod("DrawSlot", Private)
		?.CreateDelegate<Action<AccessorySlotLoader, Item[], int, int, bool, int, int, bool>>();

	internal static bool CanCraft => CraftItem != null;
	internal static bool CanDrawModSlots => Accessories != null && Dyes != null && DrawCounter != null && DrawSlot != null;
	internal static bool[] ModVisibility => Hidden?.GetValue(Main.LocalPlayer.GetModPlayer<ModAccessorySlotPlayer>()) as bool[];
	internal static bool CanReceiveCraftOutput(Item output)
	{
		Item held = Main.mouseItem;
		if (held.IsAir) return Main.LocalPlayer.ItemSpace(output).CanTakeItemToPersonalInventory;
		return held.netID == output.netID && held.type == output.type && output.stack <= held.maxStack - held.stack
			&& !(held.AllowReforgeForStackableItem && held.prefix > 0) && ItemLoader.CanStack(held, output);
	}
	internal static void CraftSelectedRecipe(Recipe recipe)
	{
		Player player = Main.LocalPlayer;
		if (!CanCraft || !Main.guideItem.IsAir || !player.ItemTimeIsZero || player.itemAnimation != 0 || player.HasLockedInventory()) return;
		bool intoInventory = Main.mouseItem.IsAir;
		// The mobile craft button dispatches one recipe per accepted press or repeat.
		// Recipe hover belongs to the recipe grid and never runs as part of crafting.
		CraftItem(recipe);
		if (intoInventory && !Main.mouseItem.IsAir)
			Main.mouseItem = player.GetItem(Main.myPlayer, Main.mouseItem, GetItemSettings.InventoryUIToInventorySettingsShowAsNew);
		Recipe.FindRecipes();
	}
	internal static (Item[] Accessories, Item[] Dyes) GetModSlotItems(ModAccessorySlotPlayer player)
		=> ((Item[])Accessories.GetValue(player), (Item[])Dyes.GetValue(player));

	internal static void DrawModSlot(AccessorySlotLoader loader, Item[] items, int context, int index, Point position, bool enabled, bool skipInput)
	{
		object previousCounter = DrawCounter.GetValue(loader);
		DrawCounter.SetValue(loader, 0);
		try { DrawSlot(loader, items, context, index, !enabled, position.X, position.Y, skipInput); }
		finally { DrawCounter.SetValue(loader, previousCounter); }
	}
}
