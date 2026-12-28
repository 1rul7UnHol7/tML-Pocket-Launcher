using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input;
using Mono.Cecil.Cil;
using MonoMod.Cil;
using Terraria;
using Terraria.GameContent;
using Terraria.ID;
using Terraria.ModLoader;
using Terraria.UI;

namespace MobileJoystick;

public partial class MobileInventorySystem
{
	private readonly record struct InventoryGestureSlot(Item[] Items, int Context, int Index, Rectangle Bounds, bool Locked)
	{
		public Item Item => Items[Index];
		public bool IsAccessory => Math.Abs(Context) is ItemSlot.Context.EquipAccessory or ItemSlot.Context.EquipAccessoryVanity;
		public bool HasVanityPair => IsAccessory || Context is ItemSlot.Context.EquipArmor or ItemSlot.Context.EquipArmorVanity;
		public bool IsEquipment => HasVanityPair || Math.Abs(Context) is ItemSlot.Context.EquipDye or ItemSlot.Context.EquipMiscDye
			or ItemSlot.Context.EquipGrapple or ItemSlot.Context.EquipMount or ItemSlot.Context.EquipMinecart or ItemSlot.Context.EquipPet or ItemSlot.Context.EquipLight;
		public bool Accepts(Item candidate)
		{
			// The native dye action checks the item only when executing the swap.
			if (Math.Abs(Context) is ItemSlot.Context.EquipDye or ItemSlot.Context.EquipMiscDye or ItemSlot.Context.DisplayDollDye or ItemSlot.Context.HatRackDye
				&& candidate.dye <= 0 && !candidate.IsAir)
				return false;
			if (Math.Abs(Context) == ItemSlot.Context.EquipAccessoryVanity && !candidate.IsAir && !candidate.FitsAccessoryVanitySlot) return false;
			return ItemSlot.PickItemMovementAction(Items, Context, Index, candidate) >= 0;
		}
		public bool SameSlot(InventoryGestureSlot other) => ReferenceEquals(Items, other.Items) && Index == other.Index;
	}

	private readonly List<InventoryGestureSlot> gestureSlots = new();

	// Only reserve cells from the last visible PE inventory. The same physical
	// bounds are used by Slot for hover, drag start and release.
	internal static bool HitsGestureSlot(Vector2 position)
	{
		if (!Active || Main.hideUI || Main.mapFullscreen) return false;
		Point point = position.ToPoint();
		foreach (var slot in Instance.gestureSlots)
			if (slot.Bounds.Contains(point) && Instance.visibleHitAreas.Contains(slot.Bounds)) return true;
		return false;
	}

	private InventoryGestureSlot? dragSource, splitSource;
	private Item dragItem, splitItem, dragRemainder;
	private readonly Item emptyDragSlot = new();
	private int dragStack, dragAmount, dragType, dragPrefix, splitStack, splitAmount, splitType, splitPrefix;
	private Vector2 dragStart;
	private Item touchCursorItem;
	private Vector2 touchCursorPosition;
	private ulong dragStartedAt;
	private InventoryGestureSlot? lastTappedSlot;
	private Item lastTappedItem;
	private bool dragFromTouch, lastTapFromTouch;
	private long lastItemTapMs;
	private const int TouchDoubleTapMs = 500, MouseDoubleClickMs = 300;
	private const ulong InspectHoldTicks = 24;
	private bool dragging, splitSliding;
	private bool pendingSelectedUse;
	private int worldUseFinger = -1;
	private bool worldUsePressed, usingCursorItem, worldUseRight, worldRightStarted;
	private bool worldAimOnly, aimOnlyTouchThisFrame;
	internal static bool AimOnlyWorldTouch => Active && Instance.aimOnlyTouchThisFrame;
	private bool worldChestTouch, worldChestPending, worldNpcTouch, worldNpcPending;
	private long npcPressExpires;
	private static bool HasWorldFinger => Active && Instance.worldUseFinger >= 0;
	internal static bool WorldNpcHeld => HasWorldFinger && Instance.worldNpcTouch;

	internal static bool TakeWorldNpcPress()
	{
		bool pressed = Instance.worldNpcPending;
		Instance.worldNpcPending = false;
		return pressed;
	}
	private const int TouchpadWorldContact = int.MaxValue;
	private const int MouseWorldContact = int.MaxValue - 1;
	private bool touchpadWasDown;
	private Point worldChestTile;
	internal static bool WorldChestHeld => HasWorldFinger && Instance.worldChestTouch;

	internal static bool TryTakeWorldChestPress(out Point tile)
	{
		tile = Instance.worldChestTile;
		if (!WorldChestHeld || !Instance.worldChestPending) return false;
		Instance.worldChestPending = false;
		return true;
	}
	private Vector2 cursorUsePosition;
	private int cursorUseType, worldUseSlot;
	internal static bool WorldUseHeld => HasWorldFinger && !Instance.worldAimOnly;
	internal static bool WorldLeftUseHeld => WorldUseHeld && !Instance.worldUseRight;
	internal static bool WorldRightUseHeld => WorldUseHeld && Instance.worldUseRight;
	internal static bool WorldRightUseStarted => WorldRightUseHeld && Instance.worldRightStarted;
	internal static Vector2 WorldUsePosition => Instance.cursorUsePosition;

	private void ClearWorldUse()
	{
		worldUseFinger = -1;
		worldAimOnly = false;
		worldUsePressed = worldUseRight = worldRightStarted = worldChestTouch = worldChestPending = worldNpcTouch = worldNpcPending = false;
	}

	private bool CanUseOutsideBag => Active && Main.hasFocus && !Main.mapFullscreen && !HousingCursorActive
		&& display.Owner == null && Main.LocalPlayer.talkNPC < 0 && !MobileChatSystem.IsOpen && !Main.drawingPlayerChat
		&& !inventoryToolsOpen && !infoPanelOpen && !loadoutOpen && !craftingCategoryOpen && !dragSource.HasValue && !splitSource.HasValue && touchId < 0;

	private bool WorldItemStillSelected(Player player) => worldNpcTouch || worldChestTouch || (usingCursorItem
		? !Main.mouseItem.IsAir && Main.mouseItem.type == cursorUseType
		: Main.mouseItem.IsAir && player.selectedItem == worldUseSlot && player.inventory[worldUseSlot].type == cursorUseType);

	private void UpdateWorldUse(bool mousePressed)
	{
		worldRightStarted = false;
		var player = Main.LocalPlayer;
		bool touchAimMode = MobileJoystickInput.AimOnlyMode && !MobileTouchInput.UsingKeyboardMouse;
		// SDL can report a pressed mouse after the world finger's release or disappearance.
		aimOnlyTouchThisFrame = touchAimMode && (worldAimOnly || aimOnlyTouchThisFrame && !MobileTouchInput.HasRawContacts
			&& Terraria.GameInput.PlayerInput.MouseInfo.LeftButton == ButtonState.Pressed);
		Vector2 padPosition = default;
		bool touchpad = MobileJoystickInput.TouchpadActive;
		bool padDown = touchpad && MobileDirectPointer.ReadTouchpad(ref padPosition);
		bool padStart = padDown && !touchpadWasDown;
		touchpadWasDown = padDown;
		if (MobileJoystickInput.AimStickHeld || !CanUseOutsideBag || player.dead || player.noItems || player.CCed
			|| worldUseFinger >= 0 && (worldAimOnly != touchAimMode || !worldAimOnly && !WorldItemStillSelected(player))) { ClearWorldUse(); return; }
		if (touchpad) {
			if (padDown && Accept(TouchpadWorldContact, padPosition, padStart)) return;
		}
		else {
			foreach (var contact in MobileJoystickInput.ActiveContacts) {
				if (contact.IsReleased || MobileJoystickInput.ContactBelongsToControl(contact)) continue;
				int id = contact.Id < 0 ? MouseWorldContact : contact.Id;
				if (Accept(id, contact.Position, contact.State == TouchPhase.Pressed)) return;
			}
			// A physical mouse still works when mouse-to-touch simulation is disabled.
			if (MobileJoystickInput.ActiveContacts.Count == 0 && pointerDown && IsWorldDropPosition(pointer)
				&& Accept(MouseWorldContact, pointer, mousePressed)) return;
		}
		// Short taps can finish between paused input polls. Deliver one action to the
		// next player update, then release. Entering a panel cancels it in Accept.
		if (!worldUsePressed && !worldChestPending && !(worldNpcPending && Environment.TickCount64 < npcPressExpires)) ClearWorldUse();

		bool Accept(int id, Vector2 p, bool started) {
			if (worldUseFinger >= 0 ? id != worldUseFinger : !started) return false;
			if (p.X < 0 || p.Y < 0 || p.X >= Terraria.GameInput.PlayerInput.RealScreenWidth || p.Y >= Terraria.GameInput.PlayerInput.RealScreenHeight
				|| HitArea(p) || MobileCalamityUiSystem.IsMachineSlot(p) || MobileExternalUiSystem.BlocksInventory(p)) {
				if (id == worldUseFinger) ClearWorldUse();
				return false;
			}
			if (worldUseFinger < 0) {
				usingCursorItem = !Main.mouseItem.IsAir;
				worldUseSlot = player.selectedItem;
				var world = MobileWorldInteraction.ToWorld(p);
				worldNpcTouch = worldNpcPending = !usingCursorItem && MobileWorldInteraction.HasChatTarget(world);
				if (worldNpcPending) npcPressExpires = Environment.TickCount64 + 250;
				worldChestTile = world.ToTileCoordinates();
				worldChestTouch = worldChestPending = !worldNpcTouch && MobileWorldInteraction.IsWorldChest(worldChestTile);
				// Terraria's alternate-use check excludes the mouse item (slot 58).
				bool right = worldNpcTouch || worldChestTouch || !usingCursorItem && MobileJoystickInput.AimRightClickMode;
				if (!touchAimMode && !worldNpcTouch && !worldChestTouch && !usingCursorItem
					&& ((uint)worldUseSlot >= 50 || !right && player.inventory[worldUseSlot].IsAir)) return false;
				worldAimOnly = touchAimMode;
				worldUseRight = worldRightStarted = right;
				cursorUseType = worldAimOnly || worldNpcTouch || worldChestTouch ? 0 : usingCursorItem ? Main.mouseItem.type : player.inventory[worldUseSlot].type;
				worldUseFinger = id;
				worldUsePressed = !worldAimOnly;
			}
			cursorUsePosition = p;
			if (worldAimOnly) {
				aimOnlyTouchThisFrame = true;
				MobileJoystickInput.ParkAimOnlyCursor(p);
				MobileWorldInteraction.SetPointer(p);
			}
			return true;
		}
	}

	internal static bool ApplyCursorUse(Player player)
	{
		var inventory = Instance;
		// Aim-only chest and NPC presses are consumed in their native interaction passes.
		// Leave independent HUD actions intact when another finger owns the world cursor.
		if (inventory.worldUseFinger < 0 || inventory.worldAimOnly || player.whoAmI != Main.myPlayer) return false;
		if (!inventory.CanUseOutsideBag || !inventory.WorldItemStillSelected(player) || player.dead || player.noItems || player.CCed) {
			inventory.ClearWorldUse();
			return false;
		}
		// Vanilla's dropItemCheck selects cursor slot 58 after SetControls and handles consumption.
		MobileWorldInteraction.SetPointer(inventory.cursorUsePosition);
		player.mouseInterface = Main.blockMouse = false;
		if (inventory.worldUsePressed) player.delayUseItem = false;
		player.controlUseTile = inventory.worldUseRight && !inventory.worldNpcTouch;
		player.controlUseItem = !inventory.worldUseRight;
		if (inventory.worldUseRight) {
			if (inventory.worldUsePressed) player.releaseUseTile = true;
		}
		else if (inventory.worldUsePressed) player.releaseUseItem = true;
		inventory.worldUsePressed = false;
		inventory.explicitUseActive = true;
		inventory.explicitUseGrace = 2;
		return true;
	}
	private bool explicitUseActive;
	private int explicitUseGrace;
	internal static bool HasItemGesture => Active && Instance.dragSource.HasValue;

	private bool CanPauseInventoryUse(On_Main.orig_CanPauseGame orig)
	{
		if (MobileChatSystem.IsOpen || MobileJoystickInput.ShowNpcControls && MobileJoystickInput.HasAnyControlTouch) return false;
		// Vanilla blocks every mouse UI while itemAnimation > 0. Finish the
		// existing attack before autopause freezes that timer indefinitely.
		if ((Active || MobileJoystickInput.ShowNpcControls) && Main.autoPause
			&& (Main.LocalPlayer.itemAnimation > 0 || Main.LocalPlayer.itemTime > 0)) return false;
		if (Main.hasFocus && (WorldUseHeld || WorldChestHeld || WorldNpcHeld
			|| MobileJoystickInput.InventoryGameplayControls && MobileJoystickInput.HasAnyControlTouch)) return false;
		if (Active && (pendingSelectedUse || explicitUseActive)) {
			if (pendingSelectedUse || explicitUseGrace-- > 0 || Main.LocalPlayer.itemAnimation > 0) return false;
			explicitUseActive = false;
		}
		return orig();
	}

	internal static bool ConsumeSelectedUse()
	{
		bool pending = Active && Instance.pendingSelectedUse;
		Instance.pendingSelectedUse = false;
		if (pending) { Instance.explicitUseActive = true; Instance.explicitUseGrace = 2; }
		return pending;
	}

	private bool UseNativeInventoryClick => !Main.mouseItem.IsAir || Main.mouseRight
		|| Main.keyState.IsKeyDown(Keys.LeftShift) || Main.keyState.IsKeyDown(Keys.RightShift)
		|| Main.keyState.IsKeyDown(Keys.LeftControl) || Main.keyState.IsKeyDown(Keys.RightControl)
		|| Main.keyState.IsKeyDown(Keys.LeftAlt) || Main.keyState.IsKeyDown(Keys.RightAlt);
	private static bool IsContainerSlot(InventoryGestureSlot slot) => slot.Context is ItemSlot.Context.ChestItem or ItemSlot.Context.BankItem or ItemSlot.Context.VoidItem;
	private bool SplittingContainer => splitSource is { } source && IsContainerSlot(source);
	private bool OnContainerPage => rightPage == 2 && Main.LocalPlayer.chest != -1 && display.Owner == null && !MobileShop && !Main.InReforgeMenu;
	private Rectangle SplitPanel => SplittingContainer ? layout.ContainerSplitPanel : layout.PlacedBounds(MobileInterfaceRegion.StackSplit);
	private InventoryElement SplitInput => SplittingContainer ? layout.ContainerSplitInput : layout.SplitInput;
	private InventoryElement SplitOutput => SplittingContainer ? layout.ContainerSplitOutput : layout.SplitOutput;
	private InventoryElement SplitSlider => SplittingContainer ? layout.ContainerSplitTrack : layout.SplitTrack;
	private Rectangle SplitTrack => SplitSlider;
	// Both panels show the bag on the left and the open container on the right.
	private int SplitOutputAmount => SplittingContainer ? splitStack - splitAmount : splitAmount;
	private Rectangle SplitTouchBounds {
		get {
			var r = SplitTrack;
			r.Inflate(Math.Max(1, r.Height / 3), Math.Max(1, r.Height * 4 / 3));
			return r;
		}
	}

	private void CancelInventoryGesture()
	{
		EndRecipeTouch();
		CancelCellDrop();
		pendingOffer = null;
		lastTappedSlot = null;
		lastTappedItem = null;
		selectedShopSlot = selectedShopNpc = -1;
		selectedShopStock = null;
		repeatingOutput = null;
		inventoryToolsOpen = false;
		infoPanelOpen = false;
		loadoutOpen = false;
		trashOpen = false;
		heldHint = null;
		touchCursorItem = null;
		aimOnlyTouchThisFrame = false;
		ClearWorldUse();
		ClearMagicStorageTouch();
		CloseRecipeDetails();
		dragSource = splitSource = null;
		dragItem = splitItem = null;
		dragging = splitSliding = false;
		pendingSelectedUse = false;
		explicitUseActive = false;
		explicitUseGrace = 0;
		craftingCategoryOpen = false;
	}

	private void BeginInventoryDrag(InventoryGestureSlot source, int amount = 0)
	{
		if (source.Item.IsAir) { lastTappedSlot = null; return; }
		dragSource = source;
		dragItem = source.Item;
		dragStack = source.Item.stack;
		dragType = source.Item.type;
		dragPrefix = source.Item.prefix;
		dragAmount = amount;
		dragStart = pointer;
		dragStartedAt = InventoryUiTick;
		dragFromTouch = touchInput;
		dragging = false;
	}

	private void BeginInventoryGestureFrame(bool fresh)
	{
		if (fresh && pointerPressed && touchInput) YieldItemDetailsToSlot();
		gestureSlots.Clear();
		if (!fresh) return;
		if (dragSource.HasValue && (!ReferenceEquals(dragSource.Value.Item, dragItem) || dragItem.stack != dragStack
			|| dragItem.type != dragType || dragItem.prefix != dragPrefix)) {
			dragSource = null;
			dragging = false;
		}
		if (splitSource.HasValue && (!ReferenceEquals(splitSource.Value.Item, splitItem) || splitItem.stack != splitStack
			|| splitItem.type != splitType || splitItem.prefix != splitPrefix || SplittingContainer && (!OnContainerPage || !ContainerSelectionValid))) {
			if (dragAmount > 0) { dragSource = null; dragging = false; }
			splitSource = null;
			splitSliding = false;
		}
		if (pointerDown || pointerReleased) UpdateDragDistance(pointerReleased ? pointerReleasePosition : pointer);
		if (!splitSource.HasValue) return;
		if (Click(SplitInput)) {
			PlaceSplitStack(right: false);
			return;
		}
		if (Main.mouseItem.IsAir && Click(SplitOutput)) {
			BeginInventoryDrag(splitSource.Value, SplitOutputAmount);
			return;
		}
		if (pointerPressed && SplitTouchBounds.Contains(pointer.ToPoint())) {
			splitSliding = true;
			CloseRecipeDetails();
		}
		if (splitSliding && (pointerDown || pointerReleased)) {
			float x = pointerReleased ? pointerReleasePosition.X : pointer.X;
			splitAmount = Math.Clamp((int)MathF.Round((x - SplitTrack.X) / SplitTrack.Width * splitStack), 1, splitStack - 1);
			used = true;
		}
		if (!pointerDown) splitSliding = false;
		if (SplitPanel.Contains(pointer.ToPoint())) used = true;
	}

	private void UpdateDragDistance(Vector2 position)
	{
		if (dragging || !dragSource.HasValue || Vector2.DistanceSquared(position, dragStart) < 64 * layout.Scale * layout.Scale) return;
		dragging = true;
		dragRemainder = emptyDragSlot;
		if (dragAmount > 0 && dragAmount < dragStack) {
			dragRemainder = dragItem.Clone();
			dragRemainder.stack = dragStack - dragAmount;
		}
		lastTappedSlot = null;
		CloseRecipeDetails();
	}

	private void DrawSplitButton(bool container)
	{
		bool active = splitSource.HasValue && SplittingContainer == container;
		bool hasStack = container ? ContainerSelectionValid && selectedContainerItem.stack > 1
			: !HasSelectedMagicSlot && !ContainerSelectionValid && (uint)selectedSlot < 58 && Main.LocalPlayer.inventory[selectedSlot].stack > 1;
		bool available = hasStack && !splitSource.HasValue && Main.mouseItem.IsAir && !dragSource.HasValue && !magicDragging;
		var button = container ? layout.ContainerSplit : layout.LeftAction(2);
		if (!IconButton(button, "Split", T(active ? "CancelSplit" : "SplitStack"), active, active || available)) return;
		if (active) {
			splitSource = null;
			splitSliding = false;
			CloseRecipeDetails();
		} else if (container) OpenSplit(selectedContainerSlot.Value);
		else OpenSelectedSplit();
	}

	private void OpenSelectedSplit()
	{
		Rectangle r = selectedSlot < 50 ? layout.Inventory(selectedSlot) : layout.CoinAmmo(selectedSlot);
		OpenSplit(new InventoryGestureSlot(Main.LocalPlayer.inventory, SelectedBagContext, selectedSlot, r, false));
	}

	private void OpenSplit(InventoryGestureSlot source)
	{
		CloseRecipeDetails();
		lastTappedSlot = null;
		splitSliding = false;
		splitSource = source;
		splitItem = source.Item;
		splitStack = splitItem.stack;
		splitType = splitItem.type;
		splitPrefix = splitItem.prefix;
		splitAmount = Math.Clamp(splitStack / 2, 1, splitStack - 1);
	}

	private bool selectedItemRightHeld;
	private InventoryGestureSlot? pendingRightSlot;
	private Item pendingRightItem;
	private Vector2? selectedRightPointer;
	internal static bool SelectedItemRightHeld => Enabled && Instance.selectedItemRightHeld;
	internal static Vector2? SelectedRightPointer => Active ? Instance.selectedRightPointer : null;

	private void ClearOtherSlotSelections()
	{
		selectedEquipment = selectedContainerSlot = null;
		selectedEquipmentItem = selectedContainerItem = null;
		selectedShopSlot = -1;
		ClearSelectedMagicItem();
	}

	private InventoryGestureSlot? SelectedNativeSlot()
	{
		if (MobileShop && Main.npcShop < Main.instance.shop.Length && selectedShopNpc == Main.LocalPlayer.talkNPC
			&& selectedShopStock != null && ReferenceEquals(Main.instance.shop[Main.npcShop]?.item, selectedShopStock)
			&& (uint)selectedShopSlot < selectedShopStock.Length && !selectedShopStock[selectedShopSlot].IsAir)
			return new(selectedShopStock, ItemSlot.Context.ShopItem, selectedShopSlot, layout.ShopSlot(selectedShopSlot), false);
		if (ContainerSelectionValid) return selectedContainerSlot;
		if (rightPage == 1 && !MobileShop && !Main.InReforgeMenu && display.Owner == null && selectedEquipment.HasValue)
			foreach (var slot in gestureSlots)
				if (IsSelectedEquipment(slot) && !slot.Item.IsAir) return slot;
		if (leftPage == 0 && (uint)selectedSlot < 50)
			return new(Main.LocalPlayer.inventory, ItemSlot.Context.InventoryItem, selectedSlot, layout.Inventory(selectedSlot), false);
		if (rightPage == 2 && selectedSlot is >= 50 and < 58)
			return new(Main.LocalPlayer.inventory, SelectedBagContext, selectedSlot, layout.CoinAmmo(selectedSlot), false);
		return null;
	}

	private InventoryGestureSlot? SlotUnderRightClick(Vector2 point)
	{
		if (!MobileExternalUiSystem.BlocksInventory(point))
			foreach (var slot in gestureSlots)
				if (slot.Bounds.Contains(point.ToPoint())) return slot;
		return null;
	}

	private bool pendingRightShift;

	private static bool CanRightClickItem(Item item, out bool needsShift)
	{
		needsShift = false;
		if (item == null || item.IsAir) return false;
		if (ItemLoader.CanRightClick(item)) return true;
		if (item.ModItem == null || Main.keyState.IsKeyDown(Keys.LeftShift)) return false;
		KeyboardState previous = Main.keyState;
		Main.keyState = WithLeftShift(previous);
		try {
			if (!ItemLoader.CanRightClick(item)) return false;
			needsShift = true;
			return true;
		}
		finally { Main.keyState = previous; }
	}

	private void RightClickSelectedItem()
	{
		if (!Active) return;
		// Let Magic Storage handle its own right press, including single-item withdrawal and network sync.
		Vector2? cursor = MobileJoystickInput.InventoryRightCursor;
		bool atCursor = cursor.HasValue;
		Vector2 point = cursor.GetValueOrDefault();
		Rectangle bounds = default;
		bool magic = !atCursor && ResolveSelectedMagicItem(false, out bounds) != null;
		InventoryGestureSlot? target = atCursor ? SlotUnderRightClick(point) : magic ? null : SelectedNativeSlot();
		bool overPanel = atCursor && (HitArea(point) || MobileExternalUiSystem.BlocksInventory(point));
		// Only a visible cursor outside the panels may pass this press to the world.
		if (atCursor && !target.HasValue && !overPanel) return;
		selectedItemRightHeld = true;
		if (!magic && !target.HasValue && !overPanel) return;
		if (MobileJoystickInput.InventoryInteractRepeat) MobileJoystickInput.InventoryInteractRepeated = true;
		if (touchId >= 0 || dragSource.HasValue || splitSource.HasValue || inventoryToolsOpen || infoPanelOpen || loadoutOpen
			|| craftingCategoryOpen || magicDragFinger >= 0 || magicScrollFinger >= 0 || magicDragPendingDrop) return;
		if (!target.HasValue) {
			selectedRightPointer = atCursor ? point : bounds.Center.ToVector2();
			return;
		}
		var slot = target.Value;
		if (slot.Locked || slot.Item.IsAir && Main.mouseItem.IsAir) return;
		bool canRightClick = CanRightClickItem(slot.Item, out bool needsShift);
		if (itemDetailsSource is { } source && source.SameSlot(slot) && ReferenceEquals(source.Item, itemDetailsItem)) {
			// Mod tooltip hooks can read Mouse.GetState even for items without a CanRightClick action.
			selectedRightPointer = cursor ?? slot.Bounds.Center.ToVector2();
			if (Main.mouseItem.IsAir && slot.Item.ModItem != null && !canRightClick && slot.Item.maxStack == 1) return;
		}
		pendingRightSlot = slot;
		pendingRightItem = slot.Item;
		pendingRightShift = needsShift;
	}

	internal static void DispatchSelectedItemRightClick()
	{
		var bag = Instance;
		if (bag.pendingRightSlot is not { } pending) return;
		bool withShift = bag.pendingRightShift;
		bag.pendingRightSlot = null;
		bag.pendingRightShift = false;
		if (!Active) return;
		Vector2? cursor = MobileJoystickInput.InventoryRightCursor;
		Vector2 point = cursor ?? pending.Bounds.Center.ToVector2();
		var target = cursor.HasValue ? bag.SlotUnderRightClick(point) : bag.SelectedNativeSlot();
		if (target is not { } current || !current.SameSlot(pending) || current.Context != pending.Context
			|| current.Locked || !ReferenceEquals(current.Item, bag.pendingRightItem)) return;
		MobileMouseButtons.RightClickInventorySlot(current.Items, current.Context, current.Index, point, withShift);
	}

	private static Rectangle ActionInset(Rectangle bounds, int x, int y, int w, int h) => new(
		bounds.X + bounds.Width * x / 62, bounds.Y + bounds.Height * y / 62,
		Math.Max(1, bounds.Width * w / 62), Math.Max(1, bounds.Height * h / 62));

	private static bool IsEquippable(Item item) => item.accessory || item.headSlot >= 0 || item.bodySlot >= 0 || item.legSlot >= 0
		|| item.mountType != MountID.None || item.dye > 0 || item.shoot > ProjectileID.None && Main.projHook[item.shoot]
		|| item.buffType > 0 && (Main.vanityPet[item.buffType] || Main.lightPet[item.buffType]);

	private void DrawSelectedItemAction()
	{
		if (MobileShop) { DrawShopSellAction(); return; }
		if (rightPage == 2 && display.Owner == null && !Main.InReforgeMenu && TryGetOpenContainer(out _)) {
			if (ContainerTransferButton(layout.SelectedAction, deposit: true, enabled: CanDepositSelected)) DepositSelected();
			return;
		}
		if (selectedSlot < 0 || selectedSlot >= 50) return;
		Item item = Main.LocalPlayer.inventory[selectedSlot];
		bool equip = IsEquippable(item);
		bool canRight = CanRightClickItem(item, out bool shiftRight);
		bool rightClick = canRight && (!shiftRight || !equip);
		Rectangle r = layout.SelectedAction;
		InventoryButtonSurface(r, "SlotPurple", item.IsAir ? Color.White * .3f : Color.White * .86f, !item.IsAir);
		DrawElement(layout.SelectedAction, item.IsAir ? Color.White * .3f : Color.White, "SlotPurple");
		Rectangle icon = ActionInset(r, 10, 4, 42, 42);
		SetSlotScale(icon);
		MobileItemDrawing.DrawSlot(Main.spriteBatch, ref item, 14, icon.TopLeft());
		Text(rightClick ? T("OpenUse") : equip ? T("Equip") : T("Use"), ActionInset(r, 0, 42, 62, 20), rightClick ? .65f : .8f);
		if (item.IsAir || !Click(r)) return;
		if (rightClick) MobileMouseButtons.RightClickInventoryItem(Main.LocalPlayer, selectedSlot, shiftRight);
		else if (equip) { ItemSlot.SwapEquip(Main.LocalPlayer.inventory, 0, selectedSlot); Recipe.FindRecipes(); }
		else { Main.LocalPlayer.selectedItem = selectedSlot; pendingSelectedUse = true; }
	}

	private void DrawInventoryGesture(bool fresh)
	{
		if (splitSource.HasValue) {
			if (UiTextureAssets.UseMobileTextures && TextureProfile?.InventoryTextures?.ContainsKey("Tool") != true) {
				RecordHitArea(SplitPanel);
				var face = SplittingContainer ? PeSlotFace.ChestSplit : PeSlotFace.BagSplit;
				MobileMenuFrame.Draw(Main.spriteBatch, PeSlotPalette.Get(face) ?? OriginalTexture("Tool") ?? TextureAssets.InventoryBack.Value,
					SplitPanel, Color.White, layout.Scale, 6);
			} else InventoryFrame(SplitPanel, "Tool", Color.White);
			DrawSplitPreview(SplitInput, splitStack - SplitOutputAmount);
			if (dragging && dragAmount > 0) {
				if (!DrawElement(SplitOutput, Color.White * .86f, "Slot")) InventorySurface(SplitOutput, "Slot", Color.White * .86f);
			}
			else DrawSplitPreview(SplitOutput, SplitOutputAmount);
			if (!DrawElement(SplitSlider, Color.White, "SliderTrack")) InventorySurface(SplitTrack, "SliderTrack", Color.White);
			Rectangle thumb = new(0, 0, Math.Max(1, SplitTrack.Height * 3 / 2), SplitTrack.Height * 2);
			thumb.X = SplitTrack.X + (int)(SplitTrack.Width * splitAmount / (float)splitStack) - thumb.Width / 2;
			thumb.Y = SplitTrack.Center.Y - thumb.Height / 2;
			InventorySurface(thumb, "SliderKnob", UiTextureAssets.UseMobileTextures ? new Color(172, 212, 255) : Color.White);
		}
		CommitPendingMagicStorageDragOut(fresh);
		if (!dragSource.HasValue) return;
		if (!fresh || !pointerReleased) return;
		Vector2 dropPosition = pointerReleasePosition;
		// Slot drawing can start a drag after BeginInventoryGestureFrame in the same frame as release.
		UpdateDragDistance(dropPosition);
		Point dropPoint = dropPosition.ToPoint();
		var held = dragSource.Value;
		if (dragAmount > 0 && splitSource.HasValue && !dragging && SplitOutput.Contains(dropPoint) && Main.mouseItem.IsAir) {
			PlaceSplitStack(right: true);
		}
		if (!dragging && dragAmount == 0 && !splitSource.HasValue && Main.mouseItem.IsAir) {
			bool shortTap = InventoryUiTick - dragStartedAt < InspectHoldTicks;
			long now = Environment.TickCount64;
			bool sameItem = lastTappedSlot is { } previous && held.SameSlot(previous)
				&& previous.Context == held.Context && ReferenceEquals(lastTappedItem, held.Item);
			bool doubleTap = shortTap && sameItem && dragFromTouch == lastTapFromTouch
				&& now - lastItemTapMs <= (dragFromTouch ? TouchDoubleTapMs : MouseDoubleClickMs);
			lastTappedSlot = null;
			lastTappedItem = null;
			foreach (var slot in gestureSlots) {
				if (slot.Locked || !held.SameSlot(slot) || !slot.Bounds.Contains(dropPoint)
					|| MobileExternalUiSystem.BlocksInventory(dropPosition)) continue;
				if (doubleTap && dragFromTouch) DoubleTapSlot(slot, dropPosition);
				else if (doubleTap) ClickCursorSlot(slot, dropPosition);
				else {
					OpenItemDetails(slot);
					if (shortTap) {
						lastTappedSlot = slot;
						lastTappedItem = slot.Item;
						lastTapFromTouch = dragFromTouch;
						lastItemTapMs = now;
					}
				}
				break;
			}
		}

		if (dragging && !(splitSource.HasValue && SplitPanel.Contains(dropPoint))) {
			string owner = MobileExternalUiSystem.DropPanelOwner(dropPosition);
			foreach (var target in dropAdapters) {
				if (owner != null && target.Mod != null && target.Mod != owner || !target.Handle(dropPosition)) continue;
				if (dragAmount > 0 && held.Item.stack != dragStack) SyncSplitChestSlot(held);
				dragSource = null;
				if (target.ClearSplit) splitSource = null;
				dragging = false;
				CloseRecipeDetails();
				return;
			}
			// An unknown foreign panel is never an instruction to discard a stack.
			if (MobileExternalUiSystem.BlocksInventory(dropPosition)) { dragSource = null; dragging = false; return; }
			if (MobileShop && layout.ShopArea.Contains(dropPoint)) {
				SellInventoryItem(dragSource.Value, dragAmount);
				dragSource = null; dragging = false;
				return;
			}
			bool overSlot = false;
			foreach (var target in gestureSlots) {
				if (target.Bounds.Contains(dropPoint)) {
					overSlot = true;
					if (dragFromTouch && held.IsEquipment && held.SameSlot(target)) InspectEquipment(target);
					else if (!target.Locked) CommitInventoryDrag(target);
					break;
				}
			}
			if (!overSlot) {
				if (MobileShop && IsShopDropTarget(dropPoint)) SellInventoryItem(dragSource.Value, dragAmount);
				else if (IsWorldDropPosition(dropPosition)) DropInventoryItem(dragSource.Value, dragAmount);
			}
		}
		dragSource = null;
		dragging = false;
	}

	private void DoubleTapSlot(InventoryGestureSlot slot, Vector2 position)
	{
		if (slot.HasVanityPair) { SwapEquipmentPair(slot); return; }
		Player player = Main.LocalPlayer;
		bool bag = ReferenceEquals(slot.Items, player.inventory) && (uint)slot.Index < 58;
		bool container = IsContainerSlot(slot);
		if (!bag && !container) { ClickCursorSlot(slot, position); return; }
		if (player.itemAnimation != 0 || !player.ItemTimeIsZero || player.HasLockedInventory() || slot.Item.IsAir
			|| bag && player.inventoryChestStack[slot.Index]
			|| container && (!TryGetOpenContainer(out var open) || !ReferenceEquals(open, slot.Items))) return;

		Item item = slot.Item;
		if ((slot.Context == ItemSlot.Context.InventoryItem && ItemLoader.CanRightClick(item))
			|| (item.stack == 1 && IsEquippable(item))) {
			MobileMouseButtons.RightClickInventorySlot(slot.Items, slot.Context, slot.Index, position);
			ConsumeNativeClick();
			if (!Main.mouseItem.IsAir) { touchCursorItem = Main.mouseItem; touchCursorPosition = position; }
			Recipe.FindRecipes();
		}
		else if (item.stack > 1 && slot.Context != ItemSlot.Context.InventoryAmmo) {
			// Reserve a free cell before splitting. Coins stay in the dedicated column.
			bool coins = slot.Context == ItemSlot.Context.InventoryCoin;
			for (int i = coins ? 53 : 49; i >= (coins ? 50 : 0); i--) {
				if (player.inventoryChestStack[i] || !player.inventory[i].IsAir
					|| ItemSlot.PickItemMovementAction(player.inventory, BagContext(i), i, item) < 0) continue;
				player.inventory[i] = ItemLoader.TransferWithLimit(item, 1);
				SyncSplitChestSlot(slot);
				Recipe.FindRecipes();
				break;
			}
		}
		if (slot.Item.IsAir) CloseRecipeDetails();
		else OpenItemDetails(slot);
	}

	private void ClickCursorSlot(InventoryGestureSlot slot, Vector2 position)
	{
		NativeTouchClick(() => ItemSlot.LeftClick(slot.Items, slot.Context, slot.Index));
		ConsumeNativeClick();
		CloseRecipeDetails();
		touchCursorItem = touchInput ? Main.mouseItem : null;
		touchCursorPosition = position;
	}

	private bool HasTouchCursorPreview => !Main.mouseItem.IsAir
		&& ReferenceEquals(touchCursorItem, Main.mouseItem);

	private static void FilterTouchCarriedIcon(ILContext il)
	{
		var cursor = new ILCursor(il);
		if (!cursor.TryGotoNext(i => i.MatchLdsfld<Main>(nameof(Main.spriteBatch)),
			i => i.MatchLdsflda<Main>(nameof(Main.mouseItem)), i => i.MatchLdcI4(21))) return;
		var argsStart = cursor.Next;
		if (!cursor.TryGotoNext(MoveType.After, i => i.MatchCall(typeof(ItemSlot), nameof(ItemSlot.Draw)))) return;
		var afterIcon = cursor.MarkLabel();
		cursor.Goto(argsStart, MoveType.Before);
		// Bypass only the duplicate sprite. Vanilla still updates cursor state and restores inventoryScale.
		cursor.EmitDelegate<Func<bool>>(() => Active && Instance.HasTouchCursorPreview);
		cursor.Emit(OpCodes.Brtrue, afterIcon);
	}

	private bool IsHighlightedDropSlot(InventoryGestureSlot slot)
	{
		if (slot.Locked || editorRendering || toolsBlockFrame) return false;
		if (magicDragging && magicDragPreview is { IsAir: false })
			return slot.Bounds.Contains(magicDragPos.ToPoint()) && !MobileExternalUiSystem.BlocksInventory(magicDragPos)
				&& slot.Accepts(magicDragPreview);
		if (!dragging || dragSource is not { } source || !slot.Bounds.Contains(pointer.ToPoint())
			|| MobileExternalUiSystem.BlocksInventory(pointer) || source.SameSlot(slot)) return false;
		Point point = pointer.ToPoint();
		if (splitSource.HasValue && SplitPanel.Contains(point) || TrashPanelVisible && TrashPanelBounds.Contains(point)
			|| MobileShop && layout.ShopArea.Contains(point)) return false;
		return CanDropOnSlot(source, slot);
	}

	private void DrawInventoryDragPreview()
	{
		bool previewDrag = dragging && dragSource.HasValue && dragItem != null && !dragItem.IsAir;
		bool previewMagicOut = !previewDrag && magicDragging && magicDragPreview != null && !magicDragPreview.IsAir;
		Item preview;
		Vector2 position;
		if (previewDrag) {
			Rectangle queryBounds = MobileExternalUiSystem.ItemSearchBounds(pointer);
			if (queryBounds.IsEmpty) queryBounds = MobileExternalUiSystem.QueryDropBounds(pointer);
			if (queryBounds.IsEmpty) queryBounds = MobileExternalUiSystem.MagicStorageDropBounds(pointer);
			if (queryBounds.IsEmpty && MobileExternalUiSystem.CellAt(pointer) is { } cell) queryBounds = cell.Bounds;
			if (!queryBounds.IsEmpty) Border(queryBounds, Color.Gold);
			else DrawTrashDropPreview();
			preview = dragItem;
			position = pointer;
		}
		else if (previewMagicOut) {
			preview = magicDragPreview;
			position = magicDragPos;
		}
		else {
			if (!HasTouchCursorPreview) return;
			preview = Main.mouseItem;
			position = touchCursorPosition;
		}
		Rectangle r = layout.At(0, 0, 48, 48);
		r.X = (int)position.X - r.Width / 2;
		r.Y = (int)position.Y - ((previewDrag || previewMagicOut) ? r.Height / 2 : r.Height);
		if (previewMagicOut || previewDrag && dragFromTouch) {
			// Keep the highlighted cell under the finger and the equipment icon
			// one cell toward the middle of the screen, clear of the fingertip.
			if (previewDrag && dragSource is { IsEquipment: true } gear) {
				r.Width = gear.Bounds.Width;
				r.Height = gear.Bounds.Height;
				int direction = gear.Bounds.Center.X >= layout.Width / 2 ? -1 : 1;
				r.X = (int)position.X - r.Width / 2 + direction * (r.Width + r.Width / 4);
				r.Y = (int)position.Y;
			}
			else r.Y = (int)position.Y - r.Height;
			r.X = Math.Clamp(r.X, layout.SafeViewport.Left, Math.Max(layout.SafeViewport.Left, layout.SafeViewport.Right - r.Width));
			r.Y = Math.Clamp(r.Y, layout.SafeViewport.Top, Math.Max(layout.SafeViewport.Top, layout.SafeViewport.Bottom - r.Height));
		}
		float previousScale = Main.inventoryScale;
		int savedStack = preview.stack;
		try {
			if (previewDrag && dragAmount > 0) preview.stack = dragAmount;
			SetSlotScale(r);
			MobileItemDrawing.DrawSlot(Main.spriteBatch, ref preview, ItemSlot.Context.ChatItem, r.TopLeft());
		}
		finally {
			preview.stack = savedStack;
			Main.inventoryScale = previousScale;
		}
	}

	private bool IsWorldDropPosition(Vector2 position)
	{
		if (position.X < 0 || position.Y < 0 || position.X >= layout.Width || position.Y >= layout.Height
			|| Main.mapFullscreen || HitArea(position) || MobileChatSystem.BlocksControl(position)) return false;
		Vector2 normalized = position / new Vector2(layout.Width, layout.Height);
		if (MobileKeyboardButton.Hit(normalized) || MobilePerformanceHud.CanGrab && MobilePerformanceHud.Drag.Hit(normalized)) return false;
		if (MobileJoystickInput.EnabledThisFrame) {
			var controls = MobileJoystickInput.Layout;
			foreach (var button in controls.Buttons)
				if (MobileJoystickInput.ShowOnInventoryOverlay(button) && button.Contains(position)) return false;
			foreach (var stick in controls.Sticks)
				if (MobileJoystickInput.IsStickAvailable(stick)
					&& Vector2.DistanceSquared(position, stick.Center) <= stick.Radius * stick.Radius) return false;
		}
		return true;
	}

	// Use Terraria's drop routine to retain mod data, animation and multiplayer sync.
	private void DropInventoryItem(InventoryGestureSlot source, int amount = 0)
	{
		if (source.Locked || !ReferenceEquals(source.Items, Main.LocalPlayer.inventory) || source.Index >= 58 || source.Item.IsAir
			|| source.Item.favorited || !Main.mouseItem.IsAir || !ReferenceEquals(source.Item, dragItem)
			|| source.Item.stack != dragStack || source.Item.type != dragType || source.Item.prefix != dragPrefix
			|| amount < 0 || amount > source.Item.stack) return;
		// The native drop handles active item animations and transfers ownership of the dropped instance.
		if (amount > 0 && amount < source.Item.stack) {
			Item part = ItemLoader.TransferWithLimit(source.Item, amount);
			Main.LocalPlayer.DropSelectedItem(source.Index, ref part);
		}
		else Main.LocalPlayer.DropSelectedItem(source.Index, ref source.Items[source.Index]);
		splitSource = null;
		CloseRecipeDetails();
	}

	private void DrawSplitPreview(InventoryElement element, int amount)
	{
		Rectangle r = element;
		Item preview = splitItem;
		int savedStack = preview.stack;
		try {
			preview.stack = amount;
			SetSlotScale(r);
			if (!DrawElement(element, Color.White * .86f, "Slot")) InventorySurface(r, "Slot", Color.White * .86f);
			MobileItemDrawing.DrawSlot(Main.spriteBatch, ref preview, 14, r.TopLeft());
		}
		finally { preview.stack = savedStack; }
	}

	private static bool CanMergeItems(Item destination, Item source) =>
		destination.type == source.type && destination.prefix == source.prefix && ItemLoader.CanStack(destination, source);

	private static bool SplitFitsTarget(InventoryGestureSlot source, InventoryGestureSlot target) =>
		!target.Locked && !source.SameSlot(target) && target.Accepts(source.Item)
		&& (target.Item.IsAir || target.Item.stack < target.Item.maxStack && CanMergeItems(target.Item, source.Item));

	private bool CanDropOnSlot(InventoryGestureSlot source, InventoryGestureSlot target)
	{
		if (source.SameSlot(target) || target.Locked || source.Item.IsAir || !Main.mouseItem.IsAir
			|| Main.LocalPlayer.itemAnimation != 0 || Main.LocalPlayer.itemTime != 0 || Main.LocalPlayer.HasLockedInventory()) return false;
		if (dragAmount > 0) return SplitFitsTarget(source, target);
		if (source.IsAccessory && target.IsAccessory) return CanMoveAccessory(source, target);
		return target.Accepts(source.Item) && (target.Item.IsAir || target.Item.type == source.Item.type
			|| !source.Locked && source.Accepts(target.Item));
	}

	private void CommitInventoryDrag(InventoryGestureSlot target)
	{
		var source = dragSource.Value;
		if (source.IsEquipment && !gestureSlots.Exists(slot => slot.Context == source.Context && slot.SameSlot(source) && slot.Locked == source.Locked))
			return;
		if (!CanDropOnSlot(source, target)) return;
		int oldMouseX = Main.mouseX, oldMouseY = Main.mouseY;
		bool oldLeft = Main.mouseLeft, oldRelease = Main.mouseLeftRelease;
		int oldOverride = Main.cursorOverride;
		try {
			Main.mouseX = Main.mouseY = -1;
			Main.mouseLeft = Main.mouseLeftRelease = true;
			Main.cursorOverride = 0;
			if (dragAmount > 0) {
				int capacity = target.Item.IsAir ? source.Item.maxStack : target.Item.maxStack - target.Item.stack;
				Main.mouseItem = ItemLoader.TransferWithLimit(source.Item, Math.Min(capacity, dragAmount));
			}
			else ItemSlot.LeftClick(source.Items, source.Context, source.Index);
			if (Main.mouseItem.IsAir) return;
			ItemSlot.LeftClick(target.Items, target.Context, target.Index);
			if (!Main.mouseItem.IsAir) ItemSlot.LeftClick(source.Items, source.Context, source.Index);
			// A mod may veto the final placement even after a successful preview.
			// Keep the real remainder accessible instead of losing the touch icon.
			if (dragFromTouch && !Main.mouseItem.IsAir) {
				touchCursorItem = Main.mouseItem;
				touchCursorPosition = pointerReleasePosition;
			}
			if (dragFromTouch && target.IsEquipment && !target.Item.IsAir && target.Item.type == dragType && Main.mouseItem.IsAir) {
				InspectEquipment(target);
			}
			else {
				if (ReferenceEquals(target.Items, Main.LocalPlayer.inventory) && (target.Index < 50 || rightPage == 2 && target.Index < 58)) {
					ClearOtherSlotSelections();
					selectedSlot = target.Index;
					if (target.Index < 50) Main.LocalPlayer.selectedItem = target.Index;
				}
				if (dragFromTouch && Main.mouseItem.IsAir && !target.Item.IsAir && target.Item.type == dragType
					&& (ReferenceEquals(target.Items, Main.LocalPlayer.inventory) || target.Context == ItemSlot.Context.TrashItem)
					&& !MobileExternalUiSystem.HasBagStoragePanel) OpenItemDetails(target);
			}
			splitSource = null;
			Recipe.FindRecipes();
		}
		finally {
			if (dragAmount > 0 && source.Item.stack != dragStack) SyncSplitChestSlot(source);
			Main.mouseX = oldMouseX; Main.mouseY = oldMouseY;
			Main.mouseLeft = oldLeft; Main.mouseLeftRelease = oldRelease;
			Main.cursorOverride = oldOverride;
		}
	}
}
