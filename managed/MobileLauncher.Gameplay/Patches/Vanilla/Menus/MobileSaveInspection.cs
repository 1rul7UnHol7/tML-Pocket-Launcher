using System;
using System.Linq;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameContent.UI.Elements;
using Terraria.ID;
using Terraria.IO;
using Terraria.ModLoader;
using Terraria.UI;

namespace MobileJoystick;

public partial class MobileSelectionSystem
{
	private FileData inspection;
	private int container, inspectedSlot;
	private Item[] inspectedItems;
	private string[] worldInfo;
	private int worldPage;

	private Rectangle DetailsButton(Rectangle card) => layout.CardAt(card, 218, card.Height / layout.Scale - 56, 100, 46);
	private Rectangle Tab(int i) => layout.At(379 + 88 * i, 84, 82, 42);
	private Rectangle Slot(int i) => layout.At(390 + 50 * (i % 10), 138 + 49 * (i / 10), 46, 46);

	private int InspectionHit(Vector2 point)
	{
		if (layout.Back.Contains(point.ToPoint())) return 18;
		if (inspection is WorldFileData) return worldInfo.Length > 8 && layout.New.Contains(point.ToPoint()) ? 19 : -1;
		for (int i = 0; i < 6; i++) if (Tab(i).Contains(point.ToPoint())) return 20 + i;
		for (int i = 0; i < inspectedItems.Length; i++) if (Slot(i).Contains(point.ToPoint())) return 30 + i;
		return -1;
	}

	private void CloseInspection()
	{
		inspection = null;
		inspectedItems = null;
		worldInfo = null;
		CancelPress();
	}

	private void Inspect(int action, UIElement item)
	{
		if (action == 18) { CloseInspection(); return; }
		if (action == 19) { worldPage = (worldPage + 1) % ((worldInfo.Length + 7) / 8); return; }
		if (action == 17) {
			inspection = Data(item);
			if (inspection is WorldFileData world) {
				worldPage = 0;
				worldInfo = new[] {
					$"{world.WorldSizeName}    {world.WorldSizeX} × {world.WorldSizeY}",
					MobileSettingsCatalog.Text("CreatedOn", world.CreationTime.ToString("d")),
					T(world.HasCrimson ? "Crimson" : "Corruption"),
					$"{T("Seed")}    {world.GetFullSeedText(false)}"
				}.Concat(ModLoader.Mods.Select(mod => world.TryGetModVersionGeneratedWith(mod.Name, out var version)
					? $"{mod.DisplayNameClean}  {version}" : null).Where(s => s != null)).ToArray();
				return;
			}
			action = 20;
		}
		if (action >= 30) { inspectedSlot = action - 30; return; }
		if (inspection is not PlayerFileData data) return;
		Player p = data.Player;
		container = action - 20;
		inspectedSlot = -1;
		inspectedItems = container switch {
			0 => p.inventory.Take(58).ToArray(),
			1 => p.armor.Concat(p.dye).Concat(p.miscEquips).Concat(p.miscDyes).ToArray(),
			2 => p.bank.item,
			3 => p.bank2.item,
			4 => p.bank4.item,
			_ => p.bank3.item
		};
	}

	private void DrawInspection()
	{
		Label(inspection.Name, layout.Title, 1.2f, display: true);
		Button(T("Back"), layout.Back, 1.2f, "Back");
		if (inspection is WorldFileData) {
			if (worldInfo.Length > 8) Button($"{worldPage + 1} / {(worldInfo.Length + 7) / 8}  >", layout.New, 1f);
			for (int i = 0; i < Math.Min(worldInfo.Length - worldPage * 8, 8); i++)
				Info(worldInfo[worldPage * 8 + i], layout.At(380, 85 + 48 * i, 520, 42));
			return;
		}
		for (int i = 0; i < 6; i++) {
			string name = i switch {
				0 => T("Inventory"), 1 => T("Equipment"), 2 => Lang.GetItemNameValue(ItemID.PiggyBank),
				3 => Lang.GetItemNameValue(ItemID.Safe), 4 => Lang.GetItemNameValue(ItemID.VoidVault),
				_ => Lang.GetItemNameValue(ItemID.DefendersForge)
			};
			Nine(i == container ? "SelectionSelected" : "MultiplayerButton", Tab(i), Color.White);
			Label(name, Tab(i), .9f);
		}
		for (int i = 0; i < inspectedItems.Length; i++) {
			Rectangle slot = Slot(i);
			Nine(i == inspectedSlot ? "SelectionSelected" : "Stat", slot, Color.White);
			Item item = inspectedItems[i];
			if (item == null || item.IsAir) continue;
			MobileJoystickSystem.DrawItemIcon(Main.spriteBatch, item, slot.Center.ToVector2(), 32 * layout.Scale, Color.White);
			if (item.stack > 1) Label(item.stack.ToString(), layout.CardAt(slot, 2, 29, 42, 15), .68f, false);
		}
		if (inspectedSlot >= 0 && inspectedItems[inspectedSlot] is { IsAir: false } chosen)
			Label(chosen.AffixName() + (chosen.ModItem == null ? "" : $"  ·  {chosen.ModItem.Mod.DisplayNameClean}"),
				layout.At(380, 436, 520, 34), 1f);
	}
}
