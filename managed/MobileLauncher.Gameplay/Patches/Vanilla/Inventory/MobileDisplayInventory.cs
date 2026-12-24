using System.Reflection;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.DataStructures;
using Terraria.GameContent.Tile_Entities;
using Terraria.ID;
using Terraria.UI;

namespace MobileJoystick;

public partial class MobileInventorySystem
{
	private readonly record struct DisplayInventory(TileEntity Owner, Item[] Items, Item[] Dyes)
	{
		private const BindingFlags Fields = BindingFlags.Instance | BindingFlags.NonPublic | BindingFlags.Public;
		private static readonly FieldInfo DollItems = typeof(TEDisplayDoll).GetField("_items", Fields);
		private static readonly FieldInfo DollDyes = typeof(TEDisplayDoll).GetField("_dyes", Fields);
		private static readonly FieldInfo RackItems = typeof(TEHatRack).GetField("_items", Fields);
		private static readonly FieldInfo RackDyes = typeof(TEHatRack).GetField("_dyes", Fields);

		public static DisplayInventory Read(TileEntity entity)
		{
			bool rack = entity is TEHatRack;
			if (!rack && entity is not TEDisplayDoll) return default;
			int count = rack ? 2 : 8;
			if ((rack ? RackItems : DollItems)?.GetValue(entity) is not Item[] items || items.Length != count
				|| (rack ? RackDyes : DollDyes)?.GetValue(entity) is not Item[] dyes || dyes.Length != count)
				return default;
			return new(entity, items, dyes);
		}
	}

	private DisplayInventory display;

	private void UpdateDisplayInventory(DisplayInventory next)
	{
		if (next == display) return;
		// A delayed release must never transfer an item from the previous furniture.
		CancelInventoryGesture();
		visibleHitAreas.Clear();
		pendingPointerPress = null;
		pointerPressed = pointerReleased = pointerDown = false;
		pointerNeedsRelease = true;
		touchId = -1;
		display = next;
		if (next.Owner != null) {
			leftPage = 0;
			Main.instance.SetMouseNPC(-1, -1);
			Main.EquipPage = 0;
		}
	}

	private void DrawDisplayInventory()
	{
		bool rack = display.Owner is TEHatRack;
		int count = display.Items.Length;
		InventoryFrame(layout.WithinRight(MobileInterfaceRegion.Equipment, 50, 0, count * 50 + 6, 176), "Tool", Color.White);
		Rectangle Row(int y) => layout.WithinRight(MobileInterfaceRegion.Equipment, 54, y, count * 50 - 2, 28);
		Text(Lang.GetItemNameValue(rack ? ItemID.HatRack : ItemID.Mannequin), Row(4));
		Text(T("Dyes"), Row(90));
		for (int index = 0; index < count; index++) {
			int x = 54 + (count - 1 - index) * 50;
			int context = rack ? ItemSlot.Context.HatRackHat
				: index < 3 ? ItemSlot.Context.DisplayDollArmor : ItemSlot.Context.DisplayDollAccessory;
			Slot(display.Items, context, index, layout.WithinRight(MobileInterfaceRegion.Equipment, x, 36));
			Slot(display.Dyes, rack ? ItemSlot.Context.HatRackDye : ItemSlot.Context.DisplayDollDye,
				index, layout.WithinRight(MobileInterfaceRegion.Equipment, x, 122));
		}
		if (TextButton(layout.WithinRight(MobileInterfaceRegion.Equipment, 54, 184, 98, 44), T("Close"))) {
			var player = Main.LocalPlayer;
			TileEntity.BasicOpenCloseInteraction(player, player.tileEntityAnchor.X, player.tileEntityAnchor.Y, display.Owner.ID);
			CancelInventoryGesture();
		}
	}
}
