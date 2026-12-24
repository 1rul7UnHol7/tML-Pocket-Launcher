using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;

namespace MobileJoystick;

public partial class MobileMenuSystem
{
	private static readonly (MobileInterfaceRegion Region, bool Categories)[] elementPages = {
		(MobileInterfaceRegion.InventoryItems, false), (MobileInterfaceRegion.CoinAmmo, false),
		(MobileInterfaceRegion.Equipment, false), (MobileInterfaceRegion.Equipment, true), (MobileInterfaceRegion.Crafting, false),
		(MobileInterfaceRegion.Crafting, true), (MobileInterfaceRegion.InventoryActions, false),
		(MobileInterfaceRegion.Container, false), (MobileInterfaceRegion.Shop, false),
		(MobileInterfaceRegion.Housing, false), (MobileInterfaceRegion.Pvp, false),
		(MobileInterfaceRegion.Reforge, false), (MobileInterfaceRegion.StackSplit, false)
	};
	private readonly List<InventoryPreviewElement> inventoryPreviewElements = new();
	private int elementPageIndex;
	private bool inventoryGroupMode, elementGestureChanged, inventoryPagePickerOpen;
	private string selectedElementId;
	private InventoryPreviewElement selectedElement;
	private Vector2 elementBaseSize;
	private bool EditingElements => interfaceEditor.InventoryView && !interfaceEditor.ExternalView && !inventoryGroupMode;

	private void SetCurrentInventoryEditorPage()
		=> elementPageIndex = Math.Max(0, Array.IndexOf(elementPages, MobileInventorySystem.CurrentEditorPage));

	private void DrawInventoryElements(SpriteBatch batch)
	{
		selectedElement = default;
		foreach (var element in inventoryPreviewElements) {
			if (element.Id != selectedElementId) continue;
			selectedElement = element;
			break;
		}
		if (selectedElement.Id == null && inventoryPreviewElements.Count > 0) selectedElement = inventoryPreviewElements[0];
		selectedElementId = selectedElement.Id;
		if (selectedElementId != null)
			DrawInterfaceRegion(batch, ElementName(selectedElement), selectedElement.Bounds, true, true);
	}

	private static string ElementName(InventoryPreviewElement element)
	{
		string id = element.Id;
		int digit = 0;
		while (digit < id.Length && !char.IsAsciiDigit(id[digit])) digit++;
		if (digit < id.Length && int.TryParse(id.AsSpan(digit), out int index)) {
			string label = id[..digit] switch {
				"Inventory" => "InventoryElementSlot", "CoinAmmo" => "CoinsAndAmmo",
				"Recipe" => "CraftingArea", "Container" => "LayoutContainer", "ShopSlot" => "LayoutShop",
				"Housing" => "LayoutHousing", "Team" => "Team",
				_ => null
			};
			if (label != null) return T(label) + " " + (id.StartsWith("CoinAmmo", StringComparison.Ordinal) ? index - 49 : index + 1);
		}
		if (id.StartsWith("Gear", StringComparison.Ordinal)) return T("InvArtEquipment") + " " + id[4..].Replace('_', '·');
		if (element.Material == "LootAllToBag") return T("LootAll");
		if (element.Material == "DepositAllToChest") return T("DepositAll");
		string action = id switch {
			"ShopClose" or "ReforgeClose" => "Close",
			"LeftAction6" => "Sort",
			"LeftAction7" when MobileInventorySystem.EditingContainerAction => "Stack",
			"ContainerAction2" => "Restock",
			"ContainerAction4" => "SortContainer",
			"CraftAction" when MobileInventorySystem.EditingContainerAction => "TakeSelected",
			"SelectedAction" when element.Material == "Chest" => "DepositSelected",
			"ShopBuy" => "Buy", "ShopSell" => "Sell", "ContainerOption" => Terraria.Main.LocalPlayer.chest == -5 ? "Vacuum" : "Rename",
			"InfoPhone" => "InfoPhoneButton", "InfoPanel" => "LayoutInfoDisplays",
			"SelectedAction" => "OpenUse", "ReforgeAction" or "ReforgeSlot" => "LayoutReforge",
			"CraftAction" when element.Material == "UnequipBag" => "Unequip", "EquipmentVisibility" => "EquipmentVisibility",
			"Trash" => "InvArtTrash", "CraftClearSearch" => "InventoryClearSearch",
			"HousingPrevious" or "CraftPrevious" => "InventoryPreviousPage",
			"HousingNext" or "CraftNext" => "InventoryNextPage",
			"SplitInput" => "InventorySplitInput", "SplitOutput" => "InventorySplitOutput",
			_ => null
		};
		if (action != null) return T(action);
		return Array.IndexOf(inventoryTextureKeys, element.Material) >= 0 ? T("InvArt" + element.Material) : id;
	}

	private bool DrawInventoryEditorTools(SpriteBatch batch, InterfaceToolbarLayout bar)
	{
		bool Button(Rectangle rect, string text, bool enabled = true) {
			DrawEditorSurface(batch, rect, false, enabled);
			Label(batch, text, rect, .74f, true, enabled ? Color.White : Color.Gray);
			return enabled && Hit(rect);
		}
		void Mode(Rectangle target, string key, bool active) {
			batch.Draw(Terraria.GameContent.TextureAssets.MagicPixel.Value, target,
				active || EditorPressed(target) ? InterfaceAccent * .17f : Color.Black * .24f);
			Label(batch, T(key), target, .74f, true, active ? InterfaceAccent : InterfaceMuted);
		}
		Mode(bar.Group, "InventoryEditGroups", inventoryGroupMode);
		Mode(bar.Element, "InventoryEditElements", !inventoryGroupMode);
		if ((!inventoryGroupMode && Hit(bar.Group)) || (inventoryGroupMode && Hit(bar.Element))) {
			inventoryGroupMode = !inventoryGroupMode;
			interfaceRegionDragging = interfaceRegionSizing = false;
			return true;
		}
		if (Button(bar.Page, InventoryPageLabel(elementPageIndex) + " ›")) {
			inventoryPagePickerOpen = true;
			return true;
		}
		if (Button(bar.Artwork, T(EditingElements ? "InventoryElementTexture" : "InventoryArtwork"), !EditingElements || selectedElementId != null)) {
			textureElementId = EditingElements ? selectedElementId : null;
			inventoryTextureError = false;
			inventoryTexturesOpen = true;
			return true;
		}
		return false;
	}

	private string InventoryPageLabel(int index)
	{
		var page = elementPages[index];
		return page.Categories ? T(page.Region == MobileInterfaceRegion.Equipment ? "LayoutInfoDisplays" : "InventoryCraftCategories") : InterfaceRegionName(page.Region);
	}

	private void DrawInventoryPagePicker(SpriteBatch batch, int width, int height, float scale)
	{
		var pages = Array.FindAll(elementPages, page => MobileInventorySystem.EditorPageAvailable(page.Region));
		int rows = (pages.Length + 1) / 2;
		var current = elementPages[elementPageIndex];
		int subpages = MobileInventorySystem.EditorSubpageCount(current.Region);
		int totalRows = rows + 2 + (subpages > 1 ? 1 : 0);
		int h = Math.Max(1, Math.Min((int)(48 * scale), height / (totalRows + 1)));
		int w = Math.Min(width / 2 - 4, (int)(200 * scale));
		int x = width / 2 - w, y = (height - totalRows * h) / 2;
		var panel = new Rectangle(x - 4, y - 4, 2 * w + 8, totalRows * h + 8);
		batch.Draw(Terraria.GameContent.TextureAssets.MagicPixel.Value, new Rectangle(0, 0, width, height), Color.Black * .65f);
		DrawEditorPanel(batch, panel);
		Label(batch, T("InventoryElementPage"), new Rectangle(x, y, w * 2, h), .75f, true);
		for (int i = 0; i < pages.Length; i++) {
			var bounds = new Rectangle(x + i % 2 * w + 2, y + (1 + i / 2) * h + 2, w - 4, h - 4);
			var page = pages[i];
			DrawEditorSurface(batch, bounds, page == current);
			int index = Array.IndexOf(elementPages, page);
			Label(batch, InventoryPageLabel(index), bounds, .64f, true);
			if (!Hit(bounds)) continue;
			MobileInventorySystem.SelectEditorPage(page.Region, page.Categories);
			elementPageIndex = index;
			if (inventoryGroupMode) {
				interfaceEditor.Selected = page.Region is MobileInterfaceRegion.Crafting or MobileInterfaceRegion.Equipment
					? MobileInterfaceRegion.InventoryRightPanel : MobileInterfaceRegion.InventoryLeftPanel;
			}
			selectedElementId = null;
			inventoryPagePickerOpen = false;
			return;
		}
		if (subpages > 1) {
			int index = MobileInventorySystem.EditorSubpageIndex(current.Region);
			for (int direction = -1; direction <= 1; direction += 2) {
				var bounds = new Rectangle(x + (direction < 0 ? 0 : w) + 2, y + (1 + rows) * h + 2, w - 4, h - 4);
				int target = index + direction;
				bool available = target >= 0 && target < subpages;
				DrawEditorSurface(batch, bounds, false, available);
				Label(batch, T(direction < 0 ? "InventoryPreviousPage" : "InventoryNextPage") + $"  {index + 1}/{subpages}", bounds, .64f, true);
				if (!available || !Hit(bounds)) continue;
				MobileInventorySystem.SelectEditorSubpage(current.Region, target);
				selectedElementId = null;
				inventoryPagePickerOpen = false;
				return;
			}
		}
		var back = new Rectangle(x + w / 2, y + (totalRows - 1) * h + 2, w, h - 4);
		DrawEditorFooterButton(batch, back, "Back", T("Back"));
		if (Hit(back)) inventoryPagePickerOpen = false;
	}

	private void CaptureElementGeometry(InventoryPreviewElement element)
	{
		interfaceGestureCenter = element.Bounds.Center.ToVector2();
		interfaceGestureScale = interfaceEditor.ElementScale(element.Id);
		elementBaseSize = new Vector2(element.Bounds.Width, element.Bounds.Height) / interfaceGestureScale;
	}

	private void DrawElementSelection(SpriteBatch batch, Rectangle bounds)
	{
		if (selectedElement.Id == null) return;
		var center = selectedElement.Bounds.Center;
		int next = -1;
		int current = inventoryPreviewElements.IndexOf(selectedElement);
		for (int step = 1; step < inventoryPreviewElements.Count; step++) {
			int i = (current + step) % inventoryPreviewElements.Count;
			if (inventoryPreviewElements[i].Bounds.Contains(center)) { next = i; break; }
		}
		Label(batch, ElementName(selectedElement) + (next >= 0 ? "  ›" : ""), bounds, .78f, true, InterfaceAccent);
		if (next >= 0 && Hit(bounds)) selectedElementId = inventoryPreviewElements[next].Id;
	}

	private Rectangle ResizeHandle(Rectangle bounds)
	{
		int size = Math.Max(1, Math.Min(Math.Min(bounds.Width, bounds.Height) / 3, Math.Max(12, (int)(24 * layout.Scale))));
		return new Rectangle(bounds.Right - size, bounds.Bottom - size, size, size);
	}

	private void UpdateInventoryElementGesture(int width, int height)
	{
		if (pressed && !consumed && !interfaceToolbarArea.Contains(pressPosition.ToPoint())) {
			for (int i = inventoryPreviewElements.Count - 1; i >= 0; i--) {
				var element = selectedElement.Id != null && selectedElement.Bounds.Contains(pressPosition.ToPoint())
					? selectedElement : inventoryPreviewElements[i];
				if (!element.Bounds.Contains(pressPosition.ToPoint())) continue;
				interfaceRegionSizing = !quickEditing && selectedElementId == element.Id && ResizeHandle(element.Bounds).Contains(pressPosition.ToPoint());
				interfaceRegionDragging = !interfaceRegionSizing;
				elementGestureChanged = false;
				selectedElement = element;
				selectedElementId = element.Id;
				interfaceGestureStart = pressPosition;
				CaptureElementGeometry(element);
				consumed = true;
				break;
			}
		}
		if ((down || released) && (interfaceRegionDragging || interfaceRegionSizing)) {
			var delta = pointer - interfaceGestureStart;
			float threshold = Math.Max(2f, layout.Scale * 3f);
			if (!elementGestureChanged && delta.LengthSquared() >= threshold * threshold) {
				interfaceEditor.BeginGesture();
				elementGestureChanged = true;
			}
			if (elementGestureChanged) {
				float scale = interfaceRegionSizing ? interfaceGestureScale + 2 * Vector2.Dot(delta, elementBaseSize) / Math.Max(1f, elementBaseSize.LengthSquared()) : interfaceGestureScale;
				var center = interfaceRegionDragging ? interfaceGestureCenter + delta : interfaceGestureCenter;
				interfaceEditor.PlaceElement(selectedElementId, selectedElement.Panel, center, scale, elementBaseSize, width, height);
			}
			consumed = true;
		}
		if (!down || released) interfaceRegionDragging = interfaceRegionSizing = false;
	}
}
