using System;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input;
using Terraria;
using Terraria.Audio;
using Terraria.GameContent;
using Terraria.GameInput;
using Terraria.ID;
using Terraria.ModLoader;
using Terraria.UI;
using ReLogic.Content;
using ReLogic.Graphics;

namespace MobileJoystick;

public partial class MobileInventorySystem : MobileSystem
{
	private int leftPage, rightPage = 1, recipeStart, equipmentPage, housingPage, lastChest = -1;
	private int touchId = -1, selectedSlot = -1;
	private bool nativeView, wasOpen, pointerDown, pointerPressed, pointerReleased, pointerCancelled, used, touchInput, nativeClickConsumed;
	private bool pointerNeedsRelease;
	private bool suppressOpeningPointer;
	private Vector2 pointer, pointerReleasePosition;
	private (Vector2 Position, bool Touch)? pendingPointerPress;
	private ulong inputVersion, drawnVersion;
	private Item repeatingOutput;
	private Rectangle transactionBounds;
	private ulong transactionStartTick, nextTransactionTick;
	private MobileInventoryLayout layout;
	private readonly Dictionary<string, Texture2D> textures = new();
	private UiTextureSource cachedTextureSource;
	private readonly Item[] trashSlot = { new Item() };
	private static string T(string key) => MobileSettingsCatalog.Text(key);
	private static ulong InventoryUiTick => (ulong)(System.Diagnostics.Stopwatch.GetTimestamp() * (60.0 / System.Diagnostics.Stopwatch.Frequency));
	private static MobileInventorySystem Instance => MobileControlsSession.Get<MobileInventorySystem>();
	internal static bool Enabled => MobileJoystickConfig.Instance is { EnableMobileControls: true, UseMobileInventory: true };
	private static bool SpecialEditor => Main.CreativeMenu.Enabled || Main.LocalPlayer.creativeInterface
		|| RequiresNativeTileInventory() || Main.hairWindow || (Main.editChest && Instance.renameChest == null) || Main.editSign;
	private static bool MobileShop => Main.npcShop > 0 && Main.LocalPlayer.talkNPC >= 0;
	internal static bool CanEditMobileInventory => Enabled
		&& (!MobileJoystickInput.UseNativeInterface || Instance.renameChest != null && !PlayerInput.UsingGamepad) && !Instance.nativeView && !SpecialEditor;
	internal static bool Active => Main.playerInventory && !Main.gameMenu && !Main.ingameOptionsWindow && !Main.inFancyUI
		&& CanEditMobileInventory && !MobileMenuSystem.EditingInterfaceLayout;
	private InventoryGestureSlot? selectedContainerSlot;
	private Item selectedContainerItem;
	private int selectedContainerId;

	private bool ContainerSelectionValid => selectedContainerSlot is { } slot && rightPage == 2
		&& Main.LocalPlayer.chest == selectedContainerId && TryGetOpenContainer(out var items)
		&& ReferenceEquals(items, slot.Items) && (uint)slot.Index < items.Length
		&& ReferenceEquals(slot.Item, selectedContainerItem) && !slot.Item.IsAir;

	internal static Item HighlightedQueryItem {
		get {
			if (!Active || Instance.dragging || Instance.magicDragging) return null;
			if (Instance.GetSelectedMagicItem() is { IsAir: false } magicItem) return magicItem;
			if (Instance.ContainerSelectionValid) return Instance.selectedContainerItem;
			return Instance.leftPage == 0 && (uint)Instance.selectedSlot < 50 ? Main.LocalPlayer.inventory[Instance.selectedSlot] : null;
		}
	}
	internal static bool BlocksControl(Vector2 point) => Active && Instance.HitArea(point);
	internal static bool LoadoutPickerOpen => Active && Instance.loadoutOpen;
	internal static bool AllowsWorldItem => !Active || !Instance.HousingCursorActive && !Instance.inventoryToolsOpen && !Instance.infoPanelOpen && !Instance.loadoutOpen
		&& !Instance.craftingCategoryOpen && !Instance.splitSource.HasValue && !Instance.dragSource.HasValue;
	internal static bool MinimapVisible => Instance.rightPage < 0 && Instance.display.Owner == null && !MobileShop && !Instance.ReforgePageOpen;
	private static readonly string[] LeftTabIcons = { "Bag", "House", "Pvp" };
	internal static bool OwnsContact(int id) => id >= 0 && Active
		&& (Instance.touchId == id || Instance.worldUseFinger == id || Instance.magicScrollFinger == id || Instance.magicDragFinger == id);
	internal static void OpenedFromControl()
	{
		// The newly visible bag tab must not receive the press that opened it.
		Instance.suppressOpeningPointer = true;
		Instance.pointerNeedsRelease = true;
	}
	internal static bool BlocksWorldUse => Active && (Instance.dragSource.HasValue || Instance.touchId >= 0
		|| (Instance.pointerDown && Instance.HitArea(Instance.pointer))
		|| Instance.HitArea(new Vector2(Main.mouseX, Main.mouseY)));
	private bool HitArea(Vector2 p) => MobileCalamityUiSystem.IsMachineSlot(p) || HitsInventoryUi(p);
	internal static bool HitsInventoryUi(Vector2 p) => Active && Instance.ContainsInventoryUi(p);
	private bool ContainsInventoryUi(Vector2 p)
	{
		if (renameChest != null || loadoutOpen) return true;
		if (MobileExternalUiSystem.BlocksInventory(p)) return false;
		Point point = p.ToPoint();
		if (infoPanelOpen) return true; // Outside taps dismiss the popup before reaching inventory or world controls.
		foreach (Rectangle area in visibleHitAreas) if (area.Contains(point)) return true;
		return recipeDetailsOpen && recipeDetailsBounds.Contains(point)
			|| splitSource.HasValue && (SplitPanel.Contains(point) || SplitTouchBounds.Contains(point))
			|| inventoryToolsOpen && InsideInventoryTools(point)
			|| craftingCategoryOpen && layout.CraftCategoryPanel.Contains(point);
	}

	// Publish only complete frames. Input, including drop-on-release, uses the same
	// physical rectangles as the controls that were last visible to the player.
	private HashSet<Rectangle> visibleHitAreas = new(), drawingHitAreas = new();
	private bool recordingHitAreas;
	private void RecordHitArea(Rectangle area)
	{
		if (recordingHitAreas && area.Width > 0 && area.Height > 0) drawingHitAreas.Add(area);
	}

	[AttributeUsage(AttributeTargets.Method)]
	private sealed class DropTargetAttribute(string mod, int priority, bool clearSplit = true) : Attribute
	{
		internal string Mod => mod;
		internal int Priority => priority;
		internal bool ClearSplit => clearSplit;
	}

	private readonly List<(string Mod, Func<Vector2, bool> Handle, bool ClearSplit)> dropAdapters = new();

	public override void PostSetupContent()
	{
		// Resolve optional handlers only after the mod list is available.
		// Every PE inventory also needs the shared search and UIElement targets.
		dropAdapters.Clear();
		var targets = GetType().GetMethods(BindingFlags.Instance | BindingFlags.NonPublic)
			.Select(method => (method, target: method.GetCustomAttribute<DropTargetAttribute>()))
			.Where(pair => pair.target != null && ModLoader.HasMod(pair.target.Mod))
			.OrderBy(pair => pair.target.Priority);
		dropAdapters.Add((null, point => MobileExternalUiSystem.DropItemOnSearch(point, dragSource.Value.Item), false));
		foreach (var (method, target) in targets)
			dropAdapters.Add((target.Mod, method.CreateDelegate<Func<Vector2, bool>>(this), target.ClearSplit));
		dropAdapters.Add((null, DropOnStorageSlot, true));
	}

	public override void Load()
	{
		if (!Main.dedServ) On_Main.DoDraw_UpdateCameraPosition += UpdateInventoryCamera;
		if (!Main.dedServ) On_Main.DrawInventory += DrawInventory;
		if (!Main.dedServ) On_Recipe.FindRecipes += TrackRecipeRefresh;
		if (!Main.dedServ) On_Main.InputTextChest += InputTextChest;
		if (!Main.dedServ) IL_Main.DrawInterface_38_MouseCarriedObject += FilterTouchCarriedIcon;
		if (!Main.dedServ) On_Main.CanPauseGame += CanPauseInventoryUse;
	}
	public override void Unload()
	{
		dropAdapters.Clear();
		RegisterReforgePanel(null, null);
		DisposeHotbarDetails();
		repeatingOutput = null;
		EndEditorInventory();
		RestoreInventoryCamera();
		if (!Main.dedServ) On_Main.DoDraw_UpdateCameraPosition -= UpdateInventoryCamera;
		inventoryCamera.Reset();
		FinishChestRename(false);
		if (!Main.dedServ) On_Main.InputTextChest -= InputTextChest;
		if (!Main.dedServ) On_Main.DrawInventory -= DrawInventory;
		if (!Main.dedServ) On_Recipe.FindRecipes -= TrackRecipeRefresh;
		if (!Main.dedServ) IL_Main.DrawInterface_38_MouseCarriedObject -= FilterTouchCarriedIcon;
		if (!Main.dedServ) On_Main.CanPauseGame -= CanPauseInventoryUse;
		textures.Clear();
		PeSlotPalette.Clear();
		loadoutIcons?.Dispose();
		loadoutIcons = null;
		recipeDetailsClip.Dispose();
	}
	public override void OnWorldUnload()
	{
		RestoreFargoReforge();
		FinishChestRename(false);
		worldInfoPlayer = null;
		DisposeHotbarDetails();
		display = default;
		EndEditorInventory();
		if (guideSession) CloseGuideSession();
		RestoreInventoryCamera();
		inventoryCamera.Reset();
		suppressOpeningPointer = false;
		nativeView = wasOpen = false;
		selectedSlot = -1;
		selectedContainerSlot = null;
		selectedContainerItem = null;
		ClearSelectedMagicItem();
		selectedEquipment = null;
		selectedEquipmentItem = null;
		touchId = -1;
		lastChest = -1;
		CancelInventoryGesture();
		leftPage = recipeStart = equipmentPage = housingPage = 0;
		rightPage = 1;
		craftingCategory = 9;
		selectedRecipe = -1;
		craftingSearch = "";
		craftingRecipes.Clear();
		cachedCraftNumAvailable = -1;
		cachedCraftSource = null;
		craftingExpanded = false;
	}
	public override void ModifyInterfaceLayers(List<GameInterfaceLayer> layers)
	{
		AddHotbarDetailsLayer(layers);
		if (!Active) return;
		RaiseStatsLayer(layers);
		RaiseModInventoryPanels(layers);
		foreach (var layer in layers)
			if (layer.Name is "Vanilla: Settings Button" or "Vanilla: Info Accessories Bar" || (!MinimapVisible && (layer.Name == "Vanilla: Resource Bars" || layer.Name == "Vanilla: Map / Minimap"))) layer.Active = false;
	}

	internal void DrawInventoryForeground()
	{
		DrawSelectedMagicSlot();
		DrawInventoryDragPreview();
	}

	// Called after the controls' single touch sample in PostUpdateInput.
	internal void ReadPointer()
	{
		inputVersion++;
		if (!MobileShop) pendingOffer = null;
		pendingRightItem = null;
		pendingRightSlot = null;
		selectedItemRightHeld = false;
		selectedRightPointer = null;
		if (selectedContainerSlot.HasValue && (!Active || !ContainerSelectionValid)) {
			selectedContainerSlot = null;
			selectedContainerItem = null;
		}
		if (Main.ingameOptionsWindow || MobileMenuSystem.EditingInterfaceLayout
			|| MobileJoystickInput.UseNativeInterface && renameChest == null) {
			pendingOffer = null;
			pendingPointerPress = null;
			ClearWorldUse();
			// Never deliver a menu contact (or a release from a previous drag) to an inventory slot.
			pointerDown = pointerPressed = pointerReleased = touchInput = dragging = splitSliding = false;
			touchId = -1;
			dragSource = null;
			repeatingOutput = null;
			pendingSelectedUse = explicitUseActive = false;
			pointerNeedsRelease = true;
			return;
		}
		if (Enabled && Main.InReforgeMenu && (!Main.playerInventory || Main.LocalPlayer.talkNPC < 0
			|| Main.LocalPlayer.chest != -1 || Main.npcShop != 0 || Main.InGuideCraftMenu))
			CloseReforge();
		UpdateGuideSession();
		pointerCancelled = false;
		if (!Main.playerInventory || !Main.hasFocus) {
			if (!Main.playerInventory) {
				visibleHitAreas.Clear();
				lastChest = -1;
				if (rightPage == 2) rightPage = 1;
			}
			suppressOpeningPointer = false;
			if (!Main.hasFocus) pointerNeedsRelease = true;
			pendingPointerPress = null;
			wasOpen = nativeView = pointerDown = false;
			pointerPressed = pointerReleased = touchInput = false;
			touchId = -1;
			CancelInventoryGesture();
			return;
		}
		if (!Active) CancelInventoryGesture();
		if (suppressOpeningPointer) {
			ClearWorldUse();
			suppressOpeningPointer = false;
			pointerDown = pointerPressed = touchInput = false;
			touchId = -1;
			return;
		}
		if (!wasOpen) { selectedSlot = Math.Clamp(Main.LocalPlayer.selectedItem, 0, 49); recipeStart = 0; wasOpen = true; }
		if (lastChest != Main.LocalPlayer.chest) {
			// A pending drag or item detail can still point into the previous container's array.
			CancelInventoryGesture();
			if (Main.LocalPlayer.chest != -1) rightPage = 2;
			else if (rightPage == 2) rightPage = 1;
			lastChest = Main.LocalPlayer.chest;
		}
		bool previous = pointerDown;
		bool previousTouch = touchInput;
		MouseState mouse = PlayerInput.MouseInfo;
		if (touchId < 0) pointer = new(mouse.X, mouse.Y);
		bool touchpadActive = MobileJoystickInput.TouchpadActive;
		if (!touchpadActive && mouse.LeftButton == ButtonState.Released) pointerNeedsRelease = false;
		bool hasTouch = !touchpadActive && MobileTouchInput.HasRawContacts;
		// SDL's mouse follows one finger, which may still be holding a joystick.
		// Real contacts own their press/release edges; do not mix in that mouse.
		if (hasTouch) pointerNeedsRelease = true;
		bool StartsOnInventory(MobileTouchContact contact) => contact.Id >= 0
			&& contact.State == TouchPhase.Pressed
			&& (HitArea(contact.Position) || IsHousingRoomPosition(contact.Position));

		pointerDown = !hasTouch && !previousTouch && !pointerNeedsRelease && mouse.LeftButton == ButtonState.Pressed;
		touchInput = false;
		if (!touchpadActive && touchId >= 0) {
			bool ownerPresent = false, replacementPressed = false;
			foreach (var contact in MobileJoystickInput.ActiveContacts) {
				if (MobileJoystickInput.ContactBelongsToControl(contact)) continue;
				if (contact.Id == touchId) { ownerPresent = true; break; }
				replacementPressed |= StartsOnInventory(contact);
			}
			if (!ownerPresent && replacementPressed) {
				// Cancel the vanished contact before the fresh press reaches the slot.
				touchId = -1;
				pointerDown = pointerPressed = pointerReleased = false;
				pendingPointerPress = null;
				CancelInventoryGesture();
			}
		}
		foreach (var contact in MobileJoystickInput.ActiveContacts) {
			if (MobileJoystickInput.ContactBelongsToControl(contact)) continue;
			if (contact.Id < 0 || (touchId < 0 && !StartsOnInventory(contact))
				|| (touchId >= 0 && touchId != contact.Id)) continue;
			if (touchId < 0) previous = false;
			touchId = contact.Id;
			pointer = contact.Position;
			pointerDown = !contact.IsReleased;
			pointerCancelled = contact.State == TouchPhase.Invalid;
			touchInput = true;
			if (contact.IsReleased) touchId = -1;
			break;
		}
		if (touchId >= 0 && !touchInput) { pointerDown = false; touchId = -1; pointerCancelled = true; }
		if (touchId < 0 && !touchInput && InputDeviceHud.ReadPanelPointer(ref pointer, out bool panelDown)) {
			pointerDown = panelDown;
			pointerNeedsRelease = false;
		} else if (!touchInput && touchpadActive) {
			bool cursorDown = MobileDirectPointer.ReadTouchpad(ref pointer);
			if (!cursorDown) pointerNeedsRelease = false;
			pointerDown = cursorDown && !pointerNeedsRelease;
		}
		if (!pointerDown || !previous || !transactionBounds.Contains(pointer.ToPoint())) {
			repeatingOutput = null;
		}
		// Movement and release can both arrive before the next draw. Start
		// the gesture at the original slot, including for the virtual mouse.
		if (pointerDown && !previous && !pointerPressed) {
			pendingPointerPress = (pointer, touchInput);
			pointerPressed = true;
		}
		if (!pointerReleased && !pointerDown && previous && !pointerCancelled) {
			pointerReleased = true;
			pointerReleasePosition = pointer;
		}
		if (renameChest != null) {
			if (pointerCancelled) { pendingPointerPress = null; pointerPressed = pointerReleased = false; }
			Main.LocalPlayer.mouseInterface = true;
			return;
		}
		UpdateWorldUse(!hasTouch && pointerDown && !previous);
		if (touchCursorItem != null) {
			if (Main.mouseItem.IsAir || !ReferenceEquals(touchCursorItem, Main.mouseItem)) touchCursorItem = null;
			else if (worldUseFinger >= 0) touchCursorPosition = cursorUsePosition;
			else if (touchInput || MobileTouchInput.UsingTouch && hasTouch) touchCursorPosition = pointer;
		}
		if (pointerCancelled) { pendingPointerPress = null; pointerPressed = pointerReleased = false; CancelInventoryGesture(); }
		if (MobileJoystickInput.InventoryInteractRepeat || MobileJoystickInput.WasActionPressed(MobileJoystickInput.SecondaryButton))
			RightClickSelectedItem();
		if (Active && HitArea(pointer)) Main.LocalPlayer.mouseInterface = true;
	}

	private void DrawInventory(On_Main.orig_DrawInventory orig, Main self)
	{
		if (MobileMenuSystem.EditingInterfaceLayout || Main.ingameOptionsWindow && CanEditMobileInventory && Main.playerInventory) return;
		if (!Main.ingameOptionsWindow) UpdateGuideSession();
		if (!Active) {
			repeatingOutput = null;
			UpdateDisplayInventory(default);
			visibleHitAreas.Clear();
			orig(self);
			return;
		}
		UpdateDisplayInventory(DisplayInventory.Read(Main.LocalPlayer.tileEntityAnchor.GetTileEntity()));
		Recipe.GetThroughDelayedFindRecipes();
		layout = new(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		bool fresh = inputVersion != drawnVersion;
		used = !fresh;
		drawnVersion = inputVersion;
		Vector2 sampledPosition = pointer;
		bool sampledTouch = touchInput;
		if (pointerPressed && pendingPointerPress is { } press)
			(pointer, touchInput) = press;
		int mouseX = Main.mouseX, mouseY = Main.mouseY;
		bool left = Main.mouseLeft, release = Main.mouseLeftRelease, right = Main.mouseRight, rightRelease = Main.mouseRightRelease;
		bool inventoryRight = fresh && !touchInput && !SelectedItemRightHeld && !MobileWorldInteraction.UsesRightTrigger && !WorldRightUseHeld;
		float scale = Main.inventoryScale;
		Color back = Main.inventoryBack;
		Begin();
		drawingHitAreas.Clear();
		recordingHitAreas = true;
		try {
			// Slot bounds, editor rectangles and touch samples are all in screen pixels.
			// Native slot callbacks also consult the screen and mouse state set by PlayerInput.
			PlayerInput.SetZoom_Unscaled();
			Main.mouseX = (int)pointer.X; Main.mouseY = (int)pointer.Y;
			Main.mouseLeft = fresh && pointerDown;
			Main.mouseLeftRelease = fresh && pointerPressed;
			// A captured HUD press stays visible to mods while item details are drawn.
			Main.mouseRight = (inventoryRight || SelectedItemRightHeld) && right;
			Main.mouseRightRelease = (inventoryRight || SelectedItemRightHeld) && rightRelease;
			Main.inventoryBack = Color.White;
			if (renameChest == null) DrawInventoryFrame(fresh);
			else {
				// Keep the chest visible while the name field owns all inventory presses.
				Vector2 editorPointer = pointer;
				used = true;
				pointer = new Vector2(-1, -1);
				Main.mouseLeft = Main.mouseLeftRelease = Main.mouseRight = Main.mouseRightRelease = false;
				DrawInventoryFrame(false);
				pointer = editorPointer;
				used = !fresh;
				DrawChestRename(fresh);
			}
			(visibleHitAreas, drawingHitAreas) = (drawingHitAreas, visibleHitAreas);
		}
		finally {
			recordingHitAreas = false;
			bool consumeClick = ConsumeNativeClickRelease();
			pointer = sampledPosition;
			touchInput = sampledTouch;
			pendingPointerPress = null;
			pointerPressed = pointerReleased = false;
			toolsBlockFrame = false;
			PlayerInput.SetZoom_UI();
			Main.mouseX = mouseX; Main.mouseY = mouseY;
			// The mobile housing page owns room presses. The later native NPC-head layer sees the SDL mouse.
			Main.mouseLeft = left; Main.mouseLeftRelease = release && !consumeClick && !(left && HousingCursorActive);
			// A native slot can consume the physical right edge during this draw.
			Main.mouseRight = right;
			if (!inventoryRight || !right) Main.mouseRightRelease = rightRelease;
			Main.inventoryScale = scale; Main.inventoryBack = back;
			Main.spriteBatch.End();
			Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp,
				DepthStencilState.None, RasterizerState.CullCounterClockwise, null, Main.UIScaleMatrix);
		}
	}

	private void DrawInventoryFrame(bool fresh)
	{
		drawnDetailBounds = Rectangle.Empty;
		trashDropConsumed = false;
		if (rightPage != 1 || MobileShop || ReforgePageOpen || display.Owner != null) infoPanelOpen = loadoutOpen = false;
		bool phoneWasOpen = infoPanelOpen;
		bool loadoutWasOpen = loadoutOpen;
		BeginInventoryGestureFrame(fresh);
		BeginInventoryToolsFrame();
		if (loadoutWasOpen) {
			used = toolsBlockFrame = true;
			if (fresh && pointerPressed && !editorRendering) SelectLoadout(pointer.ToPoint());
		}
		if (phoneWasOpen) {
			used = toolsBlockFrame = true;
			if (!editorRendering && fresh && pointerPressed && !layout.InfoPanel.Contains(pointer.ToPoint())) {
				infoPanelOpen = false;
				ConsumeNativeClick();
			}
		}
		if (!toolsBlockFrame && TrashPanelVisible && TrashPanelBounds.Contains(pointer.ToPoint()))
			toolsBlockFrame = true;
		if (pointerPressed) heldHint = null;
		if (itemDetailsSource.HasValue) ReadItemDetailsPointer();
		visibilityTicks.Clear();
		equipmentFaceDrawn = false;
		DrawNavigation();
		if (rightPage != 0 || MobileShop || ReforgePageOpen || display.Owner != null) EndRecipeTouch();
		if (!editorRendering && !Main.playerInventory) return;
		if (rightPage != 0 && !itemDetailsSource.HasValue) CloseRecipeDetails();
		panelTextScale = layout.PanelPlacement(MobileInterfaceRegion.InventoryLeftPanel).Scale;
		if (leftPage == 0) DrawBag();
		else if (leftPage == 1) DrawHousing();
		else DrawPvp();
		panelTextScale = 1f;
		bool drewReforgeSlot = false;
		if (display.Owner != null) DrawDisplayInventory();
		else if (MobileShop) DrawShop();
		else if (ReforgePageOpen) drewReforgeSlot = Main.InReforgeMenu && DrawReforge();
		else if (rightPage is 0 or 1) {
			panelTextScale = layout.PanelPlacement(MobileInterfaceRegion.InventoryRightPanel).Scale;
			if (rightPage == 0) DrawCrafting();
			else { DrawInfoPhone(); DrawEquipment(); DrawEquipmentActions(); }
			panelTextScale = 1f;
		}
		else if (rightPage == 2 && Main.LocalPlayer.chest != -1) DrawContainer();
		DrawInventoryGesture(fresh);
		if (!editorRendering && drewReforgeSlot && Main.InReforgeMenu) Main.reforgeItem = reforgeSlot[0];
		SyncGuideQuerySlot();
		Rectangle detailsPanel = itemDetailsSource.HasValue ? DrawRecipeDetails() : Rectangle.Empty;
		if (!editorRendering && leftPage == 0) Main.LocalPlayer.trashItem = trashSlot[0];
		foreach (var tick in visibilityTicks) {
			if (!tick.bounds.Intersects(detailsPanel)) InventoryGlyph(tick.hidden ? "VisibilityOff" : "VisibilityOn", tick.bounds, Color.White, 1f);
		}
		DrawInventoryTools(fresh);
		if (!toolsOpenAtFrameStart) DrawTrashPanel(fresh);
		if (infoPanelOpen) {
			used = !fresh || !phoneWasOpen;
			DrawInfoPanel();
		}
		if (loadoutOpen) DrawLoadoutPicker();
		else DrawHeldInventoryHint();
	}

	private void CloseMobileInventory()
	{
		CancelInventoryGesture();
		touchId = -1;
		pointerPressed = pointerReleased = pointerDown = touchInput = false;
		pendingPointerPress = null;
		pointerNeedsRelease = true;
		ConsumeNativeClick();
		if (Main.playerInventory) Main.LocalPlayer.ToggleInv();
	}

	private void DrawNavigation()
	{
		for (int i = 0; i < LeftTabIcons.Length; i++) {
			int index = i;
			string label = i == 0 ? T("Inventory") : i == 1 ? T("Housing") : "PvP";
			// The bag tab doubles as the inventory toggle, including when returning from housing or PvP.
			if (NavigationButton(layout.LeftTab(i), LeftTabIcons[i], label, leftPage == i, allowDuringItemUse: i == 0)) {
				if (i == 0 && leftPage == 0) { CloseMobileInventory(); return; }
				if (HousingCursorActive && index != 1) Main.instance.SetMouseNPC(-1, -1);
				leftPage = index; Main.EquipPage = index == 1 ? 1 : 0;
			}
		}
		if (display.Owner != null || MobileShop || ReforgePageOpen || guideSession) return;
		bool containerOpen = TryGetOpenContainer(out _);
		if (containerOpen && NavigationButton(layout.RightTab(2, 0), "Chest", T("Container"), rightPage == 2, OpenContainerIcon())) {
			rightPage = 2;
			CloseRecipeDetails();
		}
		for (int i = 0; i < 2; i++) {
			if (NavigationButton(layout.RightTab(i, containerOpen ? i + 1 : i), i == 0 ? "Craft" : "Equipment", i == 0 ? T("Crafting") : T("Equipment"), rightPage == i)) {
				if (i == 0 && rightPage == 0) ToggleCraftingSize();
				else rightPage = rightPage == i ? -1 : i;
			}
		}
	}

	private void DrawBag()
	{
		Player p = Main.LocalPlayer;
		for (int i = 0; i < 50; i++) {
			var r = layout.Inventory(i);
			Slot(p.inventory, ItemSlot.Context.InventoryItem, i, r);
		}
		Text(T("Coins"), layout.CoinAmmoLabel(ammo: false), .65f);
		Text(T("Ammo"), layout.CoinAmmoLabel(ammo: true), .65f);
		for (int i = 50; i < 58; i++) Slot(p.inventory, i < 54 ? 1 : 2, i, layout.CoinAmmo(i));
		bool hasSelection = selectedSlot >= 0 && !p.inventory[selectedSlot].IsAir;
		bool favorite = hasSelection && p.inventory[selectedSlot].favorited;
		if (IconButton(layout.LeftAction(1), favorite ? "Unfavorite" : "Favorite", favorite ? T("Unfavorite") : T("Favorite"), false, hasSelection))
			p.inventory[selectedSlot].favorited = !p.inventory[selectedSlot].favorited;
		DrawSplitButton(container: false);
		if (OnContainerPage && TryGetOpenContainer(out _)
			&& IconButton(layout.BagDepositAll, "DepositAllToChest", T("DepositAll"), enabled: CanUseContainerAction && !splitSource.HasValue)) {
			ChestUI.DepositAll(Terraria.DataStructures.ContainerTransferContext.FromUnknown(p));
			FinishSelectedTransfer();
		}
		DrawTrashButton();
		DrawUpperSkill();
		if (IconButton(layout.LeftAction(3), "Settings", T("Settings"))) { IngameOptions.Open(); return; }
		if (IconButton(layout.LeftAction(6), "Sort", T("Sort"))) { ItemSorting.SortInventory(); Recipe.FindRecipes(); }
		if (OnContainerPage) {
			if (IconButton(layout.LeftAction(7), QuickStackGlyph, T("Stack"), enabled: CanUseContainerAction && !splitSource.HasValue))
				TryStackInventoryToContainer();
		} else if (IconButton(layout.LeftAction(7), QuickStackGlyph, T("QuickStackInventory"))) QuickStackInventory();
		if (IconButton(layout.LeftAction(8), "InventorySort", T("Tools"))) {
			CancelInventoryGesture();
			inventoryToolsOpen = true;
		}
		var trash = layout.Trash;
		trashSlot[0] = p.trashItem;
		Slot(trashSlot, ItemSlot.Context.TrashItem, 0, trash);
		DrawSelectedItemAction();
	}

	private bool equipmentFaceDrawn;

	private void Slot(Item[] items, int context, int index, InventoryElement element, bool locked = false, Rectangle? hitBounds = null)
	{
		Rectangle r = element;
		SetSlotScale(r);
		Rectangle hit = hitBounds ?? r;
		if (!hitBounds.HasValue) {
			hit = context switch {
				ItemSlot.Context.InventoryItem => layout.Pick(element, MobileInterfaceRegion.InventoryItems),
				ItemSlot.Context.InventoryCoin or ItemSlot.Context.InventoryAmmo => layout.Pick(element, MobileInterfaceRegion.CoinAmmo, index),
				>= 8 and <= 12 or >= 16 and <= 20 or 33 => layout.Pick(element, MobileInterfaceRegion.Equipment),
				_ => r
			};
		}
		var slot = new InventoryGestureSlot(items, context, index, hit, locked);
		gestureSlots.Add(slot);
		bool hovering = Hover(slot.Bounds);
		if (hovering) {
			Main.LocalPlayer.mouseInterface = true;
			if (!used) {
				if (UseNativeInventoryClick) {
					if (!locked && touchInput && pointerPressed && !Main.mouseItem.IsAir) {
						ClickCursorSlot(slot, pointer);
					}
					else if (!locked || Main.mouseItem.IsAir) {
						// A complete tap can arrive before this draw. Replay its press only for this slot.
						bool left = Main.mouseLeft, right = Main.mouseRight, rightRelease = Main.mouseRightRelease;
						bool hudRight = SelectedItemRightHeld;
						try {
							if (hudRight) Main.mouseRight = Main.mouseRightRelease = false;
							if (pointerPressed && pointerReleased) Main.mouseLeft = true;
							if (Main.mouseRight && Main.mouseRightRelease) {
								Main.HoverItem = slot.Item;
								Main.hoverItemName = slot.Item.HoverName;
							}
							ItemSlot.Handle(items, context, index);
						}
						finally {
							Main.mouseLeft = left;
							if (hudRight) { Main.mouseRight = right; Main.mouseRightRelease = rightRelease; }
						}
					}
					else ItemSlot.MouseHover(items, Math.Abs(context), index);
				}
				else {
					ItemSlot.MouseHover(items, Math.Abs(context), index);
					if (pointerPressed && splitSource.HasValue && !dragSource.HasValue && (SplittingContainer || IsContainerSlot(slot))) {
						splitSource = null;
						splitSliding = false;
					}
					if (pointerPressed && !splitSource.HasValue) {
						if (ReferenceEquals(items, Main.LocalPlayer.inventory) && (index < 50 || rightPage == 2 && index < 58)) {
							ClearOtherSlotSelections();
							selectedSlot = index;
							if (index < 50) Main.LocalPlayer.selectedItem = index;
						}
						else if (context is ItemSlot.Context.ChestItem or ItemSlot.Context.BankItem or ItemSlot.Context.VoidItem) {
							ClearOtherSlotSelections();
							selectedSlot = -1;
							selectedContainerSlot = slot.Item.IsAir ? null : slot;
							selectedContainerItem = slot.Item;
							selectedContainerId = Main.LocalPlayer.chest;
						}
						if (slot.IsEquipment) SelectEquipment(slot);
						BeginInventoryDrag(slot);
						if (!items[index].IsAir && !MobileExternalUiSystem.HasBagStoragePanel) OpenItemDetails(slot);
					}
				}
				used = true;
			}
		}
		if (hovering) { Main.HoverItem = new Item(); Main.hoverItemName = ""; }
		bool dropTarget = IsHighlightedDropSlot(slot);
		bool bag = ReferenceEquals(items, Main.LocalPlayer.inventory) && index < 50;
		Item displayed = dragging && dragSource is { } source && source.SameSlot(slot) && ReferenceEquals(slot.Item, dragItem)
			? dragRemainder : slot.Item;
		bool selectedCoinOrAmmo = rightPage == 2 && context is (ItemSlot.Context.InventoryCoin or ItemSlot.Context.InventoryAmmo)
			&& index == selectedSlot && !dragging && !magicDragging && !HasSelectedMagicSlot;
		bool dim = dragging && dragFromTouch && dragSource is { IsAccessory: true } && !slot.IsAccessory
			&& (slot.IsEquipment || context is ItemSlot.Context.InventoryAmmo or ItemSlot.Context.InventoryCoin);
		bool selectedStorage = !dragging && !magicDragging && selectedContainerSlot is { } selected && selected.Index == index
			&& ReferenceEquals(selected.Items, items) && ContainerSelectionValid;
		bool selectedGear = !dragging && !magicDragging && slot.IsEquipment && IsSelectedEquipment(slot);
		Texture2D selection = null;
		if (UiTextureAssets.UseMobileTextures && (selectedStorage || selectedGear)
			&& TextureProfile?.InventoryElementTextures?.ContainsKey(element.Id) != true
			&& TextureProfile?.InventoryTextures?.ContainsKey(SlotMaterial(displayed, context, false)) != true
			&& PackSlotBackground(context, index, SlotMaterial(displayed, context, false)) == null)
			selection = PeSlotPalette.Get(selectedStorage ? PeSlotFace.ChestTab : PeSlotFace.EquipmentSelected);
		DrawPhoneSlot(displayed, context, index, element, locked, dropTarget && bag || selectedCoinOrAmmo, dim, selection);
		if (selectedGear && selection != null) equipmentFaceDrawn = true;
		if ((dropTarget && !bag) || selectedStorage && selection == null) Border(r, Color.Yellow);
	}
	private static void SetSlotScale(Rectangle r) => Main.inventoryScale = r.Width / (float)TextureAssets.InventoryBack.Value.Width;
	private bool Hover(Rectangle r, bool allowDuringItemUse = false)
	{
		RecordHitArea(r);
		return !editorRendering && !suppressOpeningPointer && (touchInput || !pointerNeedsRelease) && !toolsBlockFrame
			&& (!PlayerInput.IgnoreMouseInterface || allowDuringItemUse && Main.LocalPlayer.itemAnimation > 0 && !PlayerInput.UsingGamepad)
			&& r.Contains(pointer.ToPoint()) && (renameChest != null || !MobileExternalUiSystem.BlocksInventory(pointer));
	}
	private bool Click(Rectangle r, bool allowDuringItemUse = false)
	{
		if (used || !pointerPressed || !Hover(r, allowDuringItemUse)) return false;
		used = true; ConsumeNativeClick();
		SoundEngine.PlaySound(SoundID.MenuTick);
		return true;
	}

	// Only a fresh press arms a transaction. Draws between input samples cannot advance it.
	private bool TakeTransactionPress(Item output, Rectangle bounds, bool crafting)
	{
		if (output == null || !Hover(bounds)) {
			repeatingOutput = null;
			return false;
		}
		if (used) return false;
		if (pointerPressed) {
			bool canRepeat = pointerDown && !pointerReleased && output.maxStack > 1 && (!crafting || !output.CanHavePrefixes());
			repeatingOutput = canRepeat ? output : null;
			transactionBounds = bounds;
			transactionStartTick = inputVersion;
			nextTransactionTick = inputVersion + 20;
			ConsumeNativeClick();
		}
		else {
			if (!pointerDown || !ReferenceEquals(output, repeatingOutput) || bounds != transactionBounds) {
				repeatingOutput = null;
				return false;
			}
			if (inputVersion < nextTransactionTick) return false;
			// Both mobile buttons accelerate with the captured hold, independently of desktop mouse state.
			int delay = ShopRepeatDelay(inputVersion - transactionStartTick);
			nextTransactionTick = inputVersion + (ulong)delay;
		}
		used = true;
		return true;
	}
	private void ConsumeNativeClick() { nativeClickConsumed = true; Main.mouseLeftRelease = false; }
	private bool ConsumeNativeClickRelease()
	{
		bool consumed = nativeClickConsumed;
		nativeClickConsumed = false;
		return consumed;
	}
	private static void Begin()
	{
		Main.spriteBatch.End();
		Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp,
			DepthStencilState.None, RasterizerState.CullCounterClockwise);
	}
	private Texture2D OriginalTexture(string name)
	{
		if (cachedTextureSource != UiTextureAssets.Source) {
			textures.Clear();
			cachedTextureSource = UiTextureAssets.Source;
		}
		if (textures.TryGetValue(name, out var texture)) return texture;
		// Keep the element IDs for saved layouts, but use the inset glyphs on the themed tool face.
		string glyph = UiTextureAssets.Source == UiTextureSource.Pc ? name switch {
			"LootAllToBag" => "LootAll",
			"DepositAllToChest" => "DepositAll",
			"RestockBackpack" => "Restock",
			_ => name
		} : name;
		string path = "MobileJoystick/Assets/MobileInventory/" + glyph;
		return textures[name] = UiTextureAssets.HasAsset(path)
			? UiTextureAssets.Request(path, AssetRequestMode.ImmediateLoad).Value : null;
	}

	private bool IconButton(InventoryElement r, string icon, string hint, bool active = false, bool enabled = true, bool chestSort = false)
	{
		string material = active ? "ToolSelected" : icon is "Favorite" or "Unfavorite" or "Sort" ? "Slot"
			: icon.StartsWith("QuickStack", StringComparison.Ordinal) || icon == "Settings" ? "SlotPink" : "Tool";
		bool transfer = UiTextureAssets.UseMobileTextures
			&& icon is "DepositAllToChest" or "LootAllToBag" or "RestockBackpack";
		bool sortChest = chestSort && UiTextureAssets.UseMobileTextures;
		if (icon == "Split" && !active && UiTextureAssets.UseMobileTextures)
			InventorySurface(r, material, Color.White * (enabled ? .86f : .5f), PeSlotPalette.Get(OnContainerPage && r.Id == layout.ContainerSplit.Id ? PeSlotFace.Chest : PeSlotFace.BagSplit));
		else if (icon is ("VisibilityOn" or "VisibilityOff") && UiTextureAssets.UseMobileTextures)
			InventorySurface(r, material, Color.White * (enabled ? .86f : .5f), PeSlotPalette.Get(PeSlotFace.Green));
		else if (transfer || sortChest)
			InventorySurface(r, material, Color.White * .86f, PeSlotPalette.Get(PeSlotFace.Chest));
		else if (UiTextureAssets.UseMobileTextures && icon == "Settings") RecordHitArea(r);
		else InventoryButtonSurface(r, material, Color.White * .86f, enabled);
		Color tint = enabled ? Color.White : Color.White * .3f;
		if (!DrawElement(r, tint, icon)) {
			if (transfer && TextureProfile?.InventoryTextures?.ContainsKey(icon) != true) {
				// These embedded icons include their own square backing. Keep the rounded PE corners.
				// The imported pair is named after the source. Show the destination on the button.
				Texture2D face = UiTextureAssets.EmbeddedIcon(icon switch {
					"DepositAllToChest" => "LootAllToBag", "LootAllToBag" => "DepositAllToChest", _ => icon
				});
				int inset = face.Width / 10;
				Rectangle crop = face.Bounds;
				crop.Inflate(-inset, -inset);
				Rectangle target = r.Bounds;
				target.Inflate(-target.Width / 10, -target.Height / 10);
				Main.spriteBatch.Draw(face, target, crop, tint);
			}
			else if (sortChest && TextureProfile?.InventoryTextures?.ContainsKey(icon) != true && OriginalTexture("Loot") != null)
				InventoryGlyph("Loot", r, tint, .91f);
			else if (UiTextureAssets.UseMobileTextures && icon == "Settings" && TextureProfile?.InventoryTextures?.ContainsKey(icon) != true)
				NativeControlTheme.Legacy(Main.spriteBatch, icon, r.Bounds.Center.ToVector2(), r.Bounds.Width * .69f, tint);
			else if (icon.StartsWith("Category", StringComparison.Ordinal)) DrawCraftCategoryGlyph(int.Parse(icon.AsSpan(8)), r, tint);
			else InventoryGlyph(icon, r, tint);
		} else if (icon == "VisibilityOff") {
			DrawVisibilitySlash(Main.spriteBatch, r.Bounds, tint, .82f);
		}
		Tooltip(r, hint);
		return enabled && Click(r);
	}
	private bool ControlIcon(Rectangle r, string name, string hint)
	{
		NativeControlTheme.Legacy(Main.spriteBatch, name, r.Center.ToVector2(), Math.Min(r.Width, r.Height), Color.White);
		Tooltip(r, hint);
		return Click(r);
	}
	private void Tooltip(Rectangle r, string hint)
	{
		if (!Hover(r)) return;
		Main.LocalPlayer.mouseInterface = true;
		if (pointerPressed || pointerDown) { heldHint = hint; heldHintBounds = r; heldHintExpires = InventoryUiTick + 45; }
	}
	private bool TextButton(InventoryElement r, string label, bool active = false)
	{
		InventoryButtonSurface(r, active ? "ToolSelected" : "Tool", Color.White * .86f);
		if (!DrawElement(r, Color.White, active ? "ToolSelected" : "Tool")) Text(label, r, .75f);
		Tooltip(r, label);
		return Click(r);
	}
	private float panelTextScale = 1f;

	private void Text(string text, Rectangle r, float size = .8f, Color? color = null, bool alignRight = false)
	{
		var font = FontAssets.MouseText.Value;
		float textScale = layout.Scale * panelTextScale;
		float width = font.MeasureString(text).X;
		float scale = Math.Min(size * MobileUiMetrics.FontScale * textScale, Math.Max(1f, r.Width - 4 * textScale) / Math.Max(1, width));
		int top = int.MaxValue, bottom = int.MinValue;
		foreach (char c in text) if (!char.IsWhiteSpace(c) && font.SpriteCharacters.TryGetValue(c, out var g)) { top = Math.Min(top, g.Padding.Y); bottom = Math.Max(bottom, g.Padding.Y + g.Glyph.Height); }
		Vector2 pos = new(alignRight ? r.Right - width * scale : r.Center.X - width * scale / 2, r.Center.Y - (top == int.MaxValue ? font.LineSpacing / 2f : (top + bottom) / 2f) * scale);
		int edge = Math.Max(1, UiTextureAssets.UseMobileTextures ? (int)MathF.Round(textScale) : (int)layout.Scale);
		Color shadow = Color.Black * (UiTextureAssets.UseMobileTextures ? (color?.A ?? 255) / 255f : 1f);
		for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) if (x != 0 || y != 0)
			Main.spriteBatch.DrawString(font, text, pos + new Vector2(x * edge, y * edge), shadow, 0, Vector2.Zero, scale, SpriteEffects.None, 0);
		Main.spriteBatch.DrawString(font, text, pos, color ?? Color.White, 0, Vector2.Zero, scale, SpriteEffects.None, 0);
	}
}
