using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameInput;
using Terraria.UI;

namespace MobileJoystick;

public partial class MobileInventorySystem
{
	// Like the editor preview, this view uses the inventory renderer with its own
	// selection, tooltip cache and scroll state. It never runs inventory input.
	private MobileInventorySystem hotbarDetailsView;
	private bool renderingHotbarDetails;
	private Rectangle hotbarDetailsGroup;
	private int hotbarDetailsType;
	private LegacyGameInterfaceLayer hotbarDetailsLayer;
	private readonly HashSet<int> hotbarDetailsContacts = new();
	private int? hotbarScrollFinger;

	private static bool CanInspectHotbar => !Main.playerInventory && !Main.hideUI && !Main.mapFullscreen
		&& !MobileMenuSystem.EditingInterfaceLayout && !MobileMenuSystem.UsesDirectEditorTouch
		&& !MobileJoystickInput.ControlsHidden && !MobileChatSystem.IsOpen && !Main.drawingPlayerChat
		&& MobileJoystickInput.ShouldUseControls(MobileJoystickConfig.Instance);

	internal static void ShowHotbarDetails(int slot, Rectangle bounds)
	{
		var owner = Instance;
		if (!CanInspectHotbar || (uint)slot >= MobileHotbarLayout.SlotCount || bounds.Width <= 0 || bounds.Height <= 0
			|| Main.LocalPlayer.inventory[slot] is not { IsAir: false } item) {
			owner.DismissHotbarDetails();
			return;
		}
		var view = owner.hotbarDetailsView ??= new MobileInventorySystem { renderingHotbarDetails = true };
		view.OpenItemDetails(new InventoryGestureSlot(Main.LocalPlayer.inventory, ItemSlot.Context.InventoryItem, slot, bounds, false));
		view.hotbarDetailsType = item.type;
		view.recipeDetailsBounds = Rectangle.Empty; // Hit testing starts after the panel's first draw.
		owner.hotbarScrollFinger = null;
	}

	internal static void CloseHotbarDetails() => Instance.DismissHotbarDetails();

	private void DismissHotbarDetails()
	{
		if (hotbarDetailsView?.recipeDetailsOpen == true) hotbarDetailsView.CloseRecipeDetails();
		hotbarScrollFinger = null;
	}

	private void DisposeHotbarDetails()
	{
		DismissHotbarDetails();
		hotbarDetailsContacts.Clear();
		hotbarDetailsView?.recipeDetailsClip.Dispose();
		hotbarDetailsView = null;
	}

	private bool HasHotbarDetails()
	{
		var view = hotbarDetailsView;
		if (view?.itemDetailsSource is not { } source) return false;
		if (CanInspectHotbar && InventoryUiTick < view.recipeDetailsExpires
			&& Main.LocalPlayer.selectedItem == source.Index && ReferenceEquals(source.Items, Main.LocalPlayer.inventory)
			&& ReferenceEquals(source.Item, view.itemDetailsItem) && !source.Item.IsAir && source.Item.type == view.hotbarDetailsType) return true;
		DismissHotbarDetails();
		return false;
	}

	public override void PostUpdateInput()
	{
		ValidateChestRename();
		HasHotbarDetails();
		if (hotbarDetailsContacts.Count != 0 && !CanInspectHotbar) hotbarDetailsContacts.Clear();
	}

	internal static bool HotbarDetailsOpen => Instance.hotbarDetailsView?.recipeDetailsOpen == true;

	internal static bool HotbarDetailsContains(Vector2 point) => Instance.hotbarDetailsView is { recipeDetailsOpen: true } view
		&& !Main.playerInventory && view.recipeDetailsBounds.Contains(point.ToPoint());

	internal static bool ReadHotbarDetailsContacts(List<MobileTouchContact> contacts)
	{
		var owner = Instance;
		bool open = owner.HasHotbarDetails();
		var captured = owner.hotbarDetailsContacts;
		if (!open && captured.Count == 0) return false;
		var view = owner.hotbarDetailsView;
		// A vanished finger (with no release event) must not keep its scroll capture.
		if (captured.Count != 0) captured.RemoveWhere(id => !contacts.Exists(c => c.Id == id));
		if (owner.hotbarScrollFinger is int finger && !captured.Contains(finger)) owner.hotbarScrollFinger = null;
		bool consumed = false;
		for (int i = 0; i < contacts.Count; i++) {
			var contact = contacts[i];
			if (contact.State == TouchPhase.Pressed) {
				captured.Remove(contact.Id);
				if (owner.hotbarScrollFinger == contact.Id) owner.hotbarScrollFinger = null;
				if (open && view.recipeDetailsBounds.Contains(contact.Position.ToPoint())) {
					captured.Add(contact.Id);
					if (!owner.hotbarScrollFinger.HasValue) {
						owner.hotbarScrollFinger = contact.Id;
						view.recipeDetailsLastY = contact.Position.Y;
					}
				}
			}
			if (!captured.Contains(contact.Id)) continue;
			if (open && owner.hotbarScrollFinger == contact.Id) {
				view.recipeDetailsScroll = Math.Clamp(view.recipeDetailsScroll + view.recipeDetailsLastY - contact.Position.Y,
					0, view.recipeDetailsMaxScroll);
				view.recipeDetailsLastY = contact.Position.Y;
				view.recipeDetailsExpires = InventoryUiTick + 300;
			}
			if (contact.IsReleased) {
				captured.Remove(contact.Id);
				if (owner.hotbarScrollFinger == contact.Id) owner.hotbarScrollFinger = null;
			}
			contacts.RemoveAt(i--);
			consumed = true;
		}
		return consumed;
	}

	private void AddHotbarDetailsLayer(List<GameInterfaceLayer> layers)
	{
		if (!HasHotbarDetails()) return;
		int index = layers.FindIndex(layer => layer.Name == "MobileJoystick: Mobile Hotbar");
		if (index < 0 || !layers[index].Active) { DismissHotbarDetails(); return; }
		hotbarDetailsLayer ??= new LegacyGameInterfaceLayer("MobileJoystick: Hotbar Item Details", DrawHotbarDetails, InterfaceScaleType.None);
		hotbarDetailsLayer.Active = true;
		int controls = layers.FindIndex(layer => layer.Name == "MobileJoystick: Mobile Touch Controls");
		layers.Insert(Math.Max(index, controls) + 1, hotbarDetailsLayer);
	}

	private bool DrawHotbarDetails()
	{
		if (!HasHotbarDetails()) return true;
		var view = hotbarDetailsView;
		int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
		var hotbar = MobileJoystickLayout.CreateHotbarLayout(MobileJoystickConfig.Instance, width, height);
		var layout = new MobileInventoryLayout(width, height);
		if (view.layout.Width != width || view.layout.Height != height || view.hotbarDetailsGroup != hotbar.Bounds)
			view.recipeDetailCacheValid = false;
		view.layout = layout;
		view.hotbarDetailsGroup = hotbar.Bounds;
		view.recipeDetailsAnchor = hotbar.GetSlot(view.itemDetailsSource.Value.Index);
		Item previousHover = Main.HoverItem;
		string previousName = Main.hoverItemName;
		int previousRarity = Main.rare;
		bool previousMouseInterface = Main.LocalPlayer.mouseInterface;
		try { view.DrawRecipeDetails(); }
		finally {
			Main.HoverItem = previousHover;
			Main.hoverItemName = previousName;
			Main.rare = previousRarity;
			Main.LocalPlayer.mouseInterface = previousMouseInterface;
		}
		return true;
	}
}
