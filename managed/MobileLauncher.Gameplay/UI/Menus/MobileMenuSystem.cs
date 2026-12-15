using System;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input;
using Microsoft.Xna.Framework.Input.Touch;
using Newtonsoft.Json.Linq;
using Terraria;
using Terraria.Audio;
using Terraria.GameContent;
using Terraria.GameInput;
using Terraria.ID;
using Terraria.ModLoader;
using Terraria.Social.Steam;
using Terraria.Social;
using Terraria.UI;
using ReLogic.Content;
using ReLogic.Graphics;
using Terraria.ModLoader.Config;

namespace MobileJoystick;

// The options window retains Terraria's pause/update lifecycle; only its view
// and navigation are replaced. Coordinates here are physical client pixels.
public partial class MobileMenuSystem : MobileSystem
{
	private enum Page { Pause, Settings, TouchEditor, InterfaceEditor }
	private enum TouchEditorView { Overview, Edit, ActionPicker, CopyPicker, PanelColorPicker, Properties }
	private enum BindingCategory { Basic, Mod, Keyboard }
	private Page page;
	private bool hasEditorArtwork;
	[DllImport("main", EntryPoint = "tml_pocket_bridge_poll_control_editor")]
	private static extern int PollControlEditor(int available);
	private int category;
	private bool session, returningFromFancy, forceClose, modDirty, settingsDirty;
	private bool wasDown, down, pressed, released, consumed, waitForRelease;
	private Vector2 pointer, pressPosition, previousPointer;
	private Vector2 clickPressPosition, clickReleasePosition;
	private bool clickWasScrolling;
	private int touchId = -1;
	private float scroll;
	private bool scrolling;
	private MobileSetting slider, dropdown;
	private Rectangle sliderBounds;
	private List<MobileSetting> items = new();
	private Action pendingDisplayChange;
	private Page fancyReturnPage;
	private int fancyReturnCategory;
	private int touchEditorTab;
	private Page touchEditorReturnPage;
	private int touchEditorReturnCategory;
	private TouchEditorView touchEditorView;
	private TouchEditorView pickerReturnView;
	// No placement tool is active until the user chooses one, as on the phone.
	private MobileCustomControlKind? addControlKind;
	private bool presetPickerOpen;
	private bool editorInputBlocked;
	private MobileCustomPreset editorDraft;
	private MobileInterfaceLayoutProfile editorHotbarProfile;
	private MobileControlEditorHistory editorHistory;
	private readonly Dictionary<int, MobileCustomPreset> pendingPresetCopies = new();
	private int selectedCustomPreset;
	private int selectedRadialSlot = -1;
	private BindingCategory bindingCategory;
	private int bindingPage;
	private readonly List<string> selectedModKeys = new();
	private readonly record struct BindingCell(int Row, int Column, string Key, string Heading);
	private List<List<BindingCell>> modBindingPages;
	private const int BindingRows = 8;
	private int BindingColumns => bindingCategory == BindingCategory.Mod ? 2 : 3;
	private int BindingsPerPage => BindingColumns * BindingRows;
	private string selectedControlId;
	private bool editorDragging, editorGestureChanged;
	private bool editorSizing => propertyDrag == PropertyDrag.Slider && touchEditorView == TouchEditorView.Edit;
	private Vector2 editorGestureStart, editorControlStartCenter;
	private ControlSnapAxis snapX, snapY;
	private bool editorLayoutChanged;
	private readonly Dictionary<string, MobileControlButton> editorControls = new(StringComparer.Ordinal);
	private readonly MobileInterfaceLayoutEditor interfaceEditor = new();
	private bool interfaceRegionDragging, interfaceRegionSizing;
	private enum DockGesture { None, Pressed, SliderPressed, Moving, Scaling }
	private DockGesture dockGesture;
	private Vector2 dockGrabOffset;
	private Vector2? dockPosition;
	private bool interfaceToolbarHidden;
	private bool showEditorBackground = true, showTouchEditorHud = true, returnEditorToGame, touchHotbarDrawn;
	private bool quickEditing;
	private string quickExitId;
	private bool inventoryBeforePause, pauseEditorView;
	internal const string EditorLayerName = "MobileJoystick: Interface Editor";
	internal static bool DrawingEditorScene => EditingInterfaceLayout || TouchEditorOpen;
	internal static bool DrawingModLayout => MobileControlsSession.Get<MobileMenuSystem>().interfaceEditor is { IsOpen: true, ExternalView: true };
	internal static bool EditingMod(string name) => MobileControlsSession.Get<MobileMenuSystem>().interfaceEditor is { IsOpen: true, ExternalView: true } editor
		&& string.Equals(editor.SelectedModName, name, StringComparison.OrdinalIgnoreCase);

	private static readonly FieldInfo legacyDrawMethod = typeof(LegacyGameInterfaceLayer).GetField("_drawMethod", BindingFlags.Instance | BindingFlags.NonPublic);
	private sealed class CachedLayerOwner { internal string Name; }
	private static readonly System.Runtime.CompilerServices.ConditionalWeakTable<GameInterfaceLayer, CachedLayerOwner> layerOwnerCache = new();

	internal static bool ShouldHideModLayer(GameInterfaceLayer layer)
	{
		var editor = MobileControlsSession.Get<MobileMenuSystem>().interfaceEditor;
		if (!editor.IsOpen || !editor.ExternalView || editor.SelectedModName == null) return false;
		string owner = GetLayerModName(layer);
		return owner != null && !string.Equals(owner, editor.SelectedModName, StringComparison.OrdinalIgnoreCase);
	}

	internal static string GetLayerModName(GameInterfaceLayer layer)
	{
		if (MobileExternalUiSystem.SilkyLayerModName(layer) is string consumer) return consumer;
		if (layerOwnerCache.TryGetValue(layer, out var cached)) return cached.Name;
		string resolved = ResolveLayerModName(layer);
		layerOwnerCache.AddOrUpdate(layer, new CachedLayerOwner { Name = resolved });
		return resolved;
	}

	private static string ResolveLayerModName(GameInterfaceLayer layer)
	{
		string name = layer.Name;
		int colon = name.IndexOf(':');
		string prefix = colon > 0 ? name[..colon].Trim() : null;
		if (prefix is "Vanilla" or "MobileJoystick" or "ModLoader") return null;
		if (prefix != null && ModLoader.TryGetMod(prefix, out var named)) return named.Name;
		// Legacy layers often use a display label instead of the owner in the layer name.
		var owner = layer is LegacyGameInterfaceLayer && legacyDrawMethod?.GetValue(layer) is Delegate draw
			? draw.Method.DeclaringType?.Assembly : layer.GetType().Assembly;
		if (owner == null || owner == typeof(GameInterfaceLayer).Assembly || owner == typeof(MobileMenuSystem).Assembly) return null;
		var mods = ModLoader.Mods;
		for (int i = 0; i < mods.Length; i++)
			if (mods[i].Code == owner && mods[i].Name != "ModLoader") return mods[i].Name;
		return null;
	}

	private static bool TouchEditorOpen => Main.ingameOptionsWindow && MobileControlsSession.Get<MobileMenuSystem>() is { session: true, page: Page.TouchEditor };
	internal static MobileCustomPreset TouchPreviewPreset {
		get {
			if (!TouchEditorOpen) return null;
			var menu = MobileControlsSession.Get<MobileMenuSystem>();
			return menu.touchEditorTab == 2 ? menu.editorDraft ?? menu.CustomOverviewPreset(MobileJoystickConfig.Instance) : null;
		}
	}
	internal static bool DrawingEditorHud => MobileControlsSession.Get<MobileMenuSystem>().interfaceEditor is { IsOpen: true, InventoryView: false }
		|| TouchEditorOpen && MobileControlsSession.Get<MobileMenuSystem>().showTouchEditorHud;
	internal static bool DrawingEditorInventory => MobileControlsSession.Get<MobileMenuSystem>().interfaceEditor is { IsOpen: true, InventoryView: true }
		|| TouchEditorOpen && Main.playerInventory && MobileInventorySystem.CanEditMobileInventory;
	internal static void RecordHudRegion(MobileInterfaceRegion region, Rectangle bounds = default)
	{
		var menu = MobileControlsSession.Get<MobileMenuSystem>();
		if (region == MobileInterfaceRegion.Hotbar) menu.touchHotbarDrawn = true;
		var editor = menu.interfaceEditor;
		if (editor.IsOpen && !editor.InventoryView) editor.RenderedRegions[region] = bounds;
	}
	private bool interfaceToolbarPressed, interfaceToolbarDragging;
	private Vector2? interfaceToolbarCenter;
	private Vector2 interfaceToolbarGrabOffset;
	private Vector2 interfaceGestureStart, interfaceGestureCenter;
	private float interfaceGestureScale;
	private int interfaceGestureWidth;
	private bool CanScaleInterfaceSelection => EditingElements ? selectedElementId != null
		: interfaceEditor.ExternalView ? interfaceEditor.SelectedExternalUi?.CanScale == true : interfaceEditor.SceneRegions.Length > 0;
	private Rectangle interfaceHeaderArea, interfaceFooterArea;
	private static readonly MobileControlAction[] BindingActions = {
		MobileControlAction.Interact, MobileControlAction.SwapUseInteract, MobileControlAction.SmartCursor,
		MobileControlAction.SmartInteract, MobileControlAction.AimModeToggle, MobileControlAction.Jump,
		MobileControlAction.UseItem, MobileControlAction.Inventory, MobileControlAction.TargetLockToggle,
		MobileControlAction.Buff, MobileControlAction.Settings, MobileControlAction.CycleUseProfile,
		MobileControlAction.Heal, MobileControlAction.Grapple, MobileControlAction.Loadout1,
		MobileControlAction.Mana, MobileControlAction.QuickMount, MobileControlAction.Loadout2,
		MobileControlAction.AutoSelect, MobileControlAction.ZoomIn, MobileControlAction.Loadout3,
		MobileControlAction.Unbound, MobileControlAction.ZoomOut, MobileControlAction.SwitchLoadout,
		MobileControlAction.ToggleGameControls, MobileControlAction.TogglePointerMode, MobileControlAction.PerformanceDisplay, MobileControlAction.ShowKeyboard,
		MobileControlAction.PreviousHotbarSlot, MobileControlAction.NextHotbarSlot,
		MobileControlAction.MouseMiddle, MobileControlAction.MouseLeftAndRight, MobileControlAction.Dash,
		MobileControlAction.KeyboardPanel, MobileControlAction.MousePanel, MobileControlAction.EditCurrentPage
	};
	private bool draggingLeftStick, draggingRightStick;
	private Vector2 dragStartPointer;
	private Vector2 dragStartOffset;
	private readonly RasterizerState clip = new() { ScissorTestEnable = true, CullMode = CullMode.None };
	private MobileMenuLayout layout;
	private Rectangle touchEditorPanel;
	private MobilePauseAction[] pauseActions = Array.Empty<MobilePauseAction>();
	private static readonly string SettingsStylePath = Environment.GetEnvironmentVariable("TML_DESKTOP_SETTINGS_STYLE_PATH");
	private static bool CanChooseSettingsStyle => !string.IsNullOrEmpty(SettingsStylePath);
	private static bool? preferOriginalSettings;
	internal static bool PreferOriginalSettings => CanChooseSettingsStyle && (preferOriginalSettings ??= ReadSettingsStyle());
	private static string T(string key) => MobileSettingsCatalog.Text(key);

	private static bool ReadSettingsStyle()
	{
		try {
			return System.IO.File.Exists(SettingsStylePath) && System.IO.File.ReadAllText(SettingsStylePath).Trim() == "original";
		}
		catch (Exception ex) when (ex is System.IO.IOException or UnauthorizedAccessException) {
			MobileControlsSession.Logger.Warn("Could not read settings style; using the mobile style.");
			return false;
		}
	}

	internal static bool EditingCustomControls {
		get {
			if (!Main.ingameOptionsWindow) return false;
			var menu = MobileControlsSession.Get<MobileMenuSystem>();
			return menu.session && menu.page == Page.TouchEditor && menu.touchEditorTab == 2 && menu.touchEditorView != TouchEditorView.Overview;
		}
	}
	internal static bool PreviewingInputDeviceSize {
		get {
			if (!Main.ingameOptionsWindow) return false;
			var menu = MobileControlsSession.Get<MobileMenuSystem>();
			return menu.session && menu.page == Page.TouchEditor && (menu.touchEditorView is TouchEditorView.Edit or TouchEditorView.PanelColorPicker)
				&& menu.SelectedCustomControl() is { } control && DevicePanelAction(control).HasValue;
		}
	}

	internal static bool EditingInterfaceLayout => MobileControlsSession.Get<MobileMenuSystem>().interfaceEditor.IsOpen;
	internal static bool IsPauseMenuOpen => Main.ingameOptionsWindow
		&& MobileControlsSession.Get<MobileMenuSystem>() is { session: true, page: Page.Pause };
	internal static bool UsesDirectEditorTouch => MobileTitleEditor.Active || Main.ingameOptionsWindow
		&& MobileControlsSession.Get<MobileMenuSystem>().page is Page.TouchEditor or Page.InterfaceEditor;
	internal static MobileInterfaceLayoutProfile InterfaceLayoutDraft {
		get {
			var menu = MobileControlsSession.Get<MobileMenuSystem>();
			return menu.interfaceEditor.Draft ?? (TouchEditorOpen ? menu.editorHotbarProfile : null);
		}
	}

	public override void Load()
	{
		if (Main.dedServ) return;
		hasEditorArtwork = UiTextureAssets.Available;
		On_IngameOptions.Open += Open;
		On_IngameOptions.Close += Close;
		On_IngameOptions.Draw += Draw;
		On_IngameFancyUI.Close += CloseFancy;
	}

	public override void Unload()
	{
		modIconChoices = null;
		FinishModName(false);
		if (Main.dedServ) return;
		PollControlEditor(0);
		MobileInventorySystem.EndEditorInventory();
		if (interfaceEditor.IsOpen) interfaceEditor.Close();
		On_IngameOptions.Open -= Open;
		On_IngameOptions.Close -= Close;
		On_IngameOptions.Draw -= Draw;
		On_IngameFancyUI.Close -= CloseFancy;
		clip.Dispose();
	}

	public override void OnWorldUnload()
	{
		FinishModName(false);
		PollControlEditor(0);
		MobileInventorySystem.EndEditorInventory();
		if (interfaceEditor.IsOpen) interfaceEditor.Close();
		quickEditing = returnEditorToGame = false;
		session = returningFromFancy = false;
		slider = dropdown = null;
		draggingLeftStick = draggingRightStick = false;
		ResetCustomEditor();
	}

	public override void PostUpdateInput()
	{
		bool canOpen = hasEditorArtwork && MobileJoystickConfig.Instance?.EnableMobileControls == true
			&& !Main.gameMenu && !Main.inFancyUI && !Main.mapFullscreen && !Main.hideUI && Main.LocalPlayer.active
			&& (!Main.ingameOptionsWindow || session && page == Page.Pause);
		int requestedEditor = PollControlEditor(canOpen ? 1 : 0);
		bool shortcut = canOpen && !Main.ingameOptionsWindow && MobileJoystickInput.WasActionPressed(MobileControlAction.EditCurrentPage);
		if (shortcut || requestedEditor != 0) {
			bool fromGame = !Main.ingameOptionsWindow;
			bool current = shortcut || requestedEditor == 1;
			bool editBag = current && Main.playerInventory && MobileInventorySystem.CanEditMobileInventory;
			if (fromGame) IngameOptions.Open();
			if (session && Main.ingameOptionsWindow) {
				if (editBag || requestedEditor is 2 or 3) {
					OpenInterfaceLayoutEditorPage(inventory: editBag || requestedEditor == 2, currentPage: editBag);
				}
				else {
					OpenTouchEditorPage();
					var config = MobileJoystickConfig.Instance;
					showTouchEditorHud = true;
					if (config.ControlLayout != MobileControlLayoutMode.Custom) {
						editingBuiltIn = config.ControlLayout;
						var active = config.EditedLayout(config.ControlLayout) ??
							MobileCustomControls.Snapshot(config, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
						BeginCustomEdit(active);
					} else BeginCustomEdit();
					touchEditorTab = 2;
				}
				returnEditorToGame = fromGame;
				quickEditing = shortcut;
				ResetInput();
			}
		}
		if (!session || !Main.ingameOptionsWindow) return;
		ReadPointer();
	}

	public override void ModifyInterfaceLayers(List<GameInterfaceLayer> layers)
	{
		if (!EditingInterfaceLayout && !TouchEditorOpen) return;
		touchHotbarDrawn = false;
		interfaceEditor.RenderedRegions.Clear();
		inventoryPreviewElements.Clear();
		// Vanilla options draws a second minimap and stops the remaining HUD layers.
		layers.RemoveAll(layer => layer.Name is "Vanilla: Ingame Options" or "Vanilla: Interface Logic 3"
			or "Vanilla: Settings Button" or "Vanilla: Builder Accessories Bar"
			or "Vanilla: Cursor" or "Vanilla: Radial Hotbars");
		if ((pauseEditorView && interfaceEditor.IsOpen) || (TouchEditorOpen && !showTouchEditorHud)) layers.Clear();
		if (!quickEditing && !showEditorBackground)
			layers.Insert(0, new LegacyGameInterfaceLayer("MobileJoystick: Editor Background", () => {
				Main.spriteBatch.Draw(TextureAssets.MagicPixel.Value, new Rectangle(0, 0, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight), new Color(29, 33, 41));
				return true;
			}, InterfaceScaleType.None));
		int inventoryIndex = layers.FindIndex(layer => layer.Name == "Vanilla: Inventory");
		if (DrawingEditorInventory && (!TouchEditorOpen || showTouchEditorHud)) {
			if (inventoryIndex >= 0) layers[inventoryIndex] = new LegacyGameInterfaceLayer("MobileJoystick: Editor Inventory", () => {
				MobileInventorySystem.DrawEditorInventory(new MobileInventoryLayout(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight, -1, interfaceEditor.Draft), inventoryPreviewElements);
				return true;
			}, InterfaceScaleType.None);
			layers.RemoveAll(layer => layer.Name is "Vanilla: Resource Bars" or "Vanilla: Map / Minimap" or "Vanilla: Info Accessories Bar"
				or "Vanilla: Hotbar" or "MobileJoystick: Mobile Hotbar" or "Vanilla: NPC / Sign Dialog");
		}
		else if (inventoryIndex >= 0) layers.RemoveAt(inventoryIndex);
		if (DrawingEditorHud && !DrawingEditorInventory) {
			// GUIBarsDrawInner suppresses the normal buff pass while options are open.
			int resources = layers.FindIndex(layer => layer.Name == "Vanilla: Resource Bars" && layer.Active);
			if (resources >= 0) layers.Insert(resources + 1, new LegacyGameInterfaceLayer("MobileJoystick: Editor Buffs", () => {
				Main.instance.DrawInterface_Resources_Buffs();
				return true;
			}, InterfaceScaleType.UI));
		}
		layers.Add(new LegacyGameInterfaceLayer(EditorLayerName, () => {
			DrawMenu(Main.spriteBatch);
			return true;
		}, InterfaceScaleType.UI));
	}

	private void Open(On_IngameOptions.orig_Open orig)
	{
		if (!UiTextureAssets.Available || MobileJoystickConfig.Instance?.EnableMobileControls != true || PlayerInput.UsingGamepad) { orig(); return; }
		inventoryBeforePause = Main.playerInventory;
		string npcText = Main.npcChatText;
		bool editingChest = Main.editChest;
		orig();
		Main.playerInventory = inventoryBeforePause;
		Main.npcChatText = npcText;
		Main.editChest = editingChest;
		session = true;
		page = Page.Pause;
		ResetInput();
	}

	private void Close(On_IngameOptions.orig_Close orig)
	{
		if (!session || forceClose) { orig(); return; }
		if (dropdown != null) { dropdown = null; return; }
		if (page != Page.Pause) { Back(); return; }
		if (!Save()) return;
		orig();
		Main.playerInventory = inventoryBeforePause;
		quickEditing = session = false;
		ResetInput();
	}

	private void CloseFancy(On_IngameFancyUI.orig_Close orig)
	{
		orig();
		if (!returningFromFancy || Main.gameMenu) return;
		returningFromFancy = false;
		IngameOptions.Open();
		// Preserve the current session even if its enable switch was turned off.
		session = true;
		page = Page.Pause;
		if (fancyReturnPage == Page.Settings) Settings(fancyReturnCategory);
		Main.ingameOptionsWindow = true;
		Main.playerInventory = false;
		ResetInput();
	}

	private void ShowFancy(Action open)
	{
		if (!Save()) return;
		fancyReturnPage = page;
		fancyReturnCategory = category;
		returningFromFancy = true;
		Main.ingameOptionsWindow = false;
		open();
		consumed = true;
	}

	private void Settings(int index)
	{
		category = index;
		page = Page.Settings;
		items = index == 8 ? MobileSettingsCatalog.ModConfigs(config => ShowFancy(() => config.Open(onClose: IngameFancyUI.Close)))
			: index == 10 ? LauncherControlPackSettings.Create(() => Settings(10))
			: MobileSettingsCatalog.Create(index, () => ShowFancy(IngameFancyUI.OpenKeybinds), () => Settings(8), () => Settings(9), action => pendingDisplayChange = action);
		scroll = 0;
		slider = dropdown = null;
		consumed = true;
		ClickSound();
	}

	internal static void OpenTouchEditor()
		=> MobileControlsSession.Get<MobileMenuSystem>().OpenTouchEditorPage();

	internal static void OpenLauncherControlPacks()
	{
		if (Main.gameMenu) MobileTitleSettingsSystem.OpenLauncherControlPacks();
		else MobileControlsSession.Get<MobileMenuSystem>().Settings(10);
	}

	internal static void OpenInterfaceLayoutEditor()
		=> MobileControlsSession.Get<MobileMenuSystem>().OpenInterfaceLayoutEditorPage();

	private void OpenInterfaceLayoutEditorPage(bool inventory = false, bool currentPage = false)
	{
		returnEditorToGame = false;
		interfaceEditorReturnPage = page;
		pauseEditorView = false;
		MobileInventorySystem.BeginEditorInventory();
		interfaceEditor.Open(MobileJoystickConfig.Instance?.InterfaceLayout);
		interfaceEditor.InventoryView = inventory && MobileInventorySystem.CanEditMobileInventory;
		if (interfaceEditor.InventoryView) {
			interfaceEditor.Selected = MobileInterfaceRegion.InventoryLeftPanel;
			if (!currentPage) MobileInventorySystem.EnsureEditorInventoryPanels();
		}
		inventoryGroupMode = !currentPage;
		inventoryPagePickerOpen = false;
		CloseModUiPicker();
		selectedElementId = null;
		SetCurrentInventoryEditorPage();
		editorInputBlocked = false;
		interfaceRegionDragging = interfaceRegionSizing = false;
		dockGesture = DockGesture.None;
		interfaceToolbarHidden = false;
		inventoryTexturesOpen = inventoryTextureError = false;
		inventoryTextureRequest = null;
		page = Page.InterfaceEditor;
		consumed = true;
		ClickSound();
	}

	private Page interfaceEditorReturnPage;

	private void LeaveInterfaceEditor(bool applied = false)
	{
		MobileInventorySystem.EndEditorInventory();
		interfaceEditor.Close(keepExternalChanges: applied);
		interfaceRegionDragging = interfaceRegionSizing = false;
		dockGesture = DockGesture.None;
		if (returnEditorToGame) {
			returnEditorToGame = false;
			page = Page.Pause;
			IngameOptions.Close();
			return;
		}
		if (interfaceEditorReturnPage == Page.Settings) Settings(1);
		else { page = Page.Pause; ResetInput(); }
	}

	private void OpenTouchEditorPage()
	{
		MobileCustomControls.EnsureInitialized(MobileJoystickConfig.Instance);
		MobileInventorySystem.BeginEditorInventory();
		touchEditorReturnPage = page == Page.Settings ? Page.Settings : Page.Pause;
		touchEditorReturnCategory = category;
		page = Page.TouchEditor;
		touchEditorTab = MobileJoystickConfig.Instance?.ControlLayout switch {
			MobileControlLayoutMode.Advanced => 1,
			MobileControlLayoutMode.Custom => 2,
			_ => 0
		};
		ResetCustomEditor();
		draggingLeftStick = draggingRightStick = false;
		slider = dropdown = null;
		consumed = true;
		ClickSound();
	}

	private void Back()
	{
		if (namingControl != null) { PollModName(); FinishModName(true); return; }
		if (page == Page.InterfaceEditor && ModUiPickerOpen) { CloseModUiPicker(); return; }
		if (page == Page.InterfaceEditor && inventoryPagePickerOpen) { inventoryPagePickerOpen = false; return; }
		if (page == Page.InterfaceEditor && inventoryTexturesOpen) {
			if (inventoryTextureRequest == null) inventoryTexturesOpen = false;
			return;
		}
		if (page == Page.InterfaceEditor) { LeaveInterfaceEditor(); return; }
		if (page == Page.TouchEditor && touchEditorView == TouchEditorView.PanelColorPicker) {
			touchEditorView = TouchEditorView.Edit;
			ResetInput();
			return;
		}
		if (!Save()) return;
		if (page == Page.Settings && category >= 8) { Settings(category == 8 ? 7 : 4); return; }
		if (page == Page.TouchEditor) {
			if (touchEditorView == TouchEditorView.Properties) { FinishPropertyDrag(); touchEditorView = TouchEditorView.Edit; consumed = true; return; }
			if (touchEditorView is TouchEditorView.ActionPicker or TouchEditorView.CopyPicker) {
				touchEditorView = pickerReturnView;
				selectedRadialSlot = -1;
				consumed = true;
				return;
			}
			if (touchEditorView == TouchEditorView.Edit) { DiscardCustomDraft(); consumed = true; return; }
			ResetCustomEditor();
			MobileInventorySystem.EndEditorInventory();
			if (touchEditorReturnPage == Page.Settings) { Settings(touchEditorReturnCategory); return; }
			page = Page.Pause;
			consumed = true;
			ClickSound();
			return;
		}
		page = Page.Pause;
		slider = dropdown = null;
		consumed = true;
		ClickSound();
	}

	private bool Save()
	{
		try {
			if (modDirty) MobileJoystickConfig.Instance.SaveFromMobileMenu();
			if (settingsDirty && (!Main.SaveSettings() || !PlayerInput.Save()))
				throw new System.IO.IOException("Terraria could not save settings or the input profile.");
			modDirty = settingsDirty = false;
			return true;
		}
		catch (Exception ex) {
			MobileControlsSession.Logger.Error("Could not save mobile menu settings", ex);
			Main.NewText(T("SettingsCouldNotBeSavedCheckFilePermissionsAndRetry"), Color.OrangeRed);
			return false;
		}
	}

	private void Quit()
	{
		if (!Save()) return;
		SteamedWraps.StopPlaytimeTracking();
		SystemLoader.PreSaveAndQuit();
		forceClose = true;
		try { IngameOptions.Close(); }
		finally { forceClose = false; }
		session = false;
		Main.menuMode = 10;
		Main.gameMenu = true;
		WorldGen.SaveAndQuit();
	}

	private void ResetInput()
	{
		FinishPropertyDrag();
		quickExitId = null;
		waitForRelease = true;
		wasDown = false;
		pressed = released = false;
		touchId = -1;
		slider = dropdown = null;
		scrolling = false;
		interfaceToolbarPressed = interfaceToolbarDragging = false;
		dockGesture = DockGesture.None;
		toolbarPressed = toolbarMoving = toolbarOwnsPointer = false;
	}

	private void ReadPointer()
	{
		down = MobileTouchInput.ReadUiPointer(ref touchId, ref pointer, out bool cancelled);
		if (cancelled) { ResetInput(); down = false; return; }
		bool justPressed = down && !wasDown;
		pressed |= justPressed;
		// A later press can arrive before DrawMenu consumes this release.
		if (!down && wasDown && !released) {
			released = true;
			clickPressPosition = pressPosition;
			clickReleasePosition = pointer;
			clickWasScrolling = scrolling;
		}
		wasDown = down;
		if (waitForRelease) {
			if (!down) waitForRelease = false;
			pressed = released = false;
		}
		if (justPressed) { pressPosition = pointer; scrolling = false; }
	}

	private bool Hit(Rectangle r)
	{
		if (editorInputBlocked || consumed || !released || clickWasScrolling || slider != null
			|| !r.Contains(clickReleasePosition.ToPoint()) || !r.Contains(clickPressPosition.ToPoint())) return false;
		consumed = true;
		ClickSound();
		return true;
	}

	private static void ClickSound() => SoundEngine.PlaySound(SoundID.MenuTick);

	private void Draw(On_IngameOptions.orig_Draw orig, Main main, SpriteBatch sb)
	{
		if (session && !DrawingEditorScene && PlayerInput.UsingGamepad) { session = false; ResetInput(); }
		if (!session) { orig(main, sb); return; }
		DrawMenu(sb);
	}

	private void DrawMenu(SpriteBatch sb)
	{
		consumed = false;
		Main.LocalPlayer.mouseInterface = true;
		Main.LocalPlayer.controlUseItem = Main.LocalPlayer.controlUseTile = false;
		PlayerInput.LockVanillaMouseScroll("MobileJoystick: Menu");
		pauseActions = MobilePauseMenu.Create(SocialAPI.Network?.CanInvite() == true, Main.LocalPlayer.difficulty == 3);
		// Keep the track under the finger while a UI-size change is being dragged.
		if (page != Page.Settings || slider == null)
			layout = new MobileMenuLayout(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight, page != Page.Pause,
				pauseActions.Length, editorTools: page is Page.TouchEditor or Page.InterfaceEditor);
		sb.End();
		Begin(sb);
		try {
			if (page == Page.Settings) MobileMenuFrame.DrawSettingsPanel(sb, layout, .38f);
			else if (page == Page.Pause) {
				sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(0, 0, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight), Color.Black * .38f);
				MobileMenuFrame.DrawTexture(sb, MobileMenuFrame.MenuTexture("Panel"), layout.Panel, Color.White, layout.Scale, 12);
			}
			if (quickEditing) DrawQuickEditor(sb);
			else if (page == Page.Settings) DrawSettings(sb);
			else if (page == Page.TouchEditor) DrawTouchEditor(sb);
			else if (page == Page.InterfaceEditor) DrawInterfaceLayoutEditor(sb);
			else DrawPause(sb);
		}
		finally {
			editorInputBlocked = false;
			if (released) { slider = null; scrolling = false; dockGesture = DockGesture.None; }
			pressed = released = false;
			previousPointer = pointer;
			Main.mouseLeftRelease = false;
			sb.End();
			sb.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp,
				DepthStencilState.None, RasterizerState.CullCounterClockwise, null, Main.UIScaleMatrix);
		}
		if (!quickEditing || MobileTouchInput.UsingKeyboardMouse) Main.DrawCursor(Main.DrawThickCursor());
		Action displayChange = pendingDisplayChange;
		pendingDisplayChange = null;
		displayChange?.Invoke();
	}

	private static void Begin(SpriteBatch sb, RasterizerState raster = null) => sb.Begin(SpriteSortMode.Deferred,
		BlendState.AlphaBlend, SamplerState.LinearClamp, DepthStencilState.None, raster ?? RasterizerState.CullCounterClockwise, null, Matrix.Identity);

	private void DrawPause(SpriteBatch sb)
	{
		foreach (MobilePauseAction action in pauseActions) {
			int i = Array.IndexOf(pauseActions, action);
			Rectangle r = layout.PauseButton(i);
			MobileMenuFrame.DrawTexture(sb, MobileMenuFrame.MenuTexture("PauseButton"), r, r.Contains(pointer.ToPoint()) ? new Color(230, 238, 255) : Color.White, layout.Scale, 12);
			sb.Draw(MobileMenuFrame.MenuTexture("Pause" + action), layout.At(18, 20 + i * 60, 44, 40), Color.White);
			Label(sb, PauseLabel(action), layout.At(58, 12 + i * 60, 238, 54), 1.06f, true, display: true);
			if (!Hit(r)) continue;
			switch (action) {
				case MobilePauseAction.Resume: IngameOptions.Close(); break;
				case MobilePauseAction.Invite:
					if (SocialAPI.Network?.CanInvite() == true && Save()) {
						IngameOptions.Close();
						SocialAPI.Network.OpenInviteInterface();
					}
					break;
				case MobilePauseAction.Controls: OpenTouchEditorPage(); break;
				case MobilePauseAction.Settings:
					if (!PreferOriginalSettings) Settings(0);
					else if (Save()) {
						// Open already ran the native initializer. Let native Draw and Close own the window.
						session = false;
						ResetInput();
					}
					break;
				case MobilePauseAction.Journey:
					if (Save()) Main.LocalPlayer.ToggleCreativeMenu();
					break;
				case MobilePauseAction.Achievements: ShowFancy(IngameFancyUI.OpenAchievements); break;
				case MobilePauseAction.Bestiary: ShowFancy(() => { IngameFancyUI.OpenUIState(Main.BestiaryUI); Main.BestiaryUI.OnOpenPage(); }); break;
				case MobilePauseAction.SaveExit: Quit(); break;
			}
			break;
		}
	}

	private static string PauseLabel(MobilePauseAction action) => action switch {
		MobilePauseAction.Resume => T("Resume"),
		MobilePauseAction.Invite => T("Invite"),
		MobilePauseAction.Controls => T("GameControls"),
		MobilePauseAction.Settings => T("Settings"),
		MobilePauseAction.Journey => T("Journey"),
		MobilePauseAction.Achievements => T("Achievements"),
		MobilePauseAction.Bestiary => T("Bestiary"),
		_ => T("SaveExit")
	};

	private void DrawInterfaceLayoutEditor(SpriteBatch sb)
	{
		int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
		float s = Math.Min(layout.Scale, width / 900f);
		if (ModUiPickerOpen) { DrawModUiPicker(sb, width, height, s); return; }
		if (inventoryTexturesOpen) { DrawInventoryTextures(sb, width, height, s); return; }
		if (inventoryPagePickerOpen) { DrawInventoryPagePicker(sb, width, height, s); return; }
		int dockWidth = Math.Min((int)(900 * s), width - (int)(20 * s));
		int dockHeight = (int)(112 * s);
		Vector2 travel = new(Math.Max(0, width - dockWidth), Math.Max(0, height - dockHeight));
		Vector2 origin = dockPosition is Vector2 position ? position * travel : new Vector2(travel.X / 2, Math.Max(0, travel.Y - (int)(8 * s)));
		Rectangle dock = new((int)MathF.Round(origin.X), (int)MathF.Round(origin.Y), dockWidth, dockHeight);
		Rectangle ScaleTrack() => new(dock.X + (int)(408 * s) + (int)(58 * s), dock.Y + (int)(62 * s) + (int)(14 * s), (int)(180 * s), (int)(12 * s));
		bool beginScale = false;
		if (!interfaceToolbarHidden) {
			if (pressed && !editorInputBlocked && dock.Contains(pressPosition.ToPoint())) {
				dockGrabOffset = pressPosition - dock.Location.ToVector2();
				var scaleHit = ScaleTrack();
				scaleHit.Inflate((int)(12 * s), (int)(18 * s));
				dockGesture = CanScaleInterfaceSelection && scaleHit.Contains(pressPosition.ToPoint()) ? DockGesture.SliderPressed : DockGesture.Pressed;
			}
			Vector2 delta = pointer - pressPosition;
			float threshold = Math.Max(5f, 8f * s);
			if (dockGesture is DockGesture.Pressed or DockGesture.SliderPressed) {
				bool moved = delta.LengthSquared() >= threshold * threshold;
				if (dockGesture == DockGesture.SliderPressed && (moved ? Math.Abs(delta.X) >= Math.Abs(delta.Y) : released)) {
					dockGesture = DockGesture.Scaling;
					beginScale = true;
				}
				else if (moved) dockGesture = DockGesture.Moving;
			}
			if (dockGesture == DockGesture.Moving) {
				Vector2 target = Vector2.Clamp(pointer - dockGrabOffset, Vector2.Zero, travel);
				dock.Location = target.ToPoint();
				dockPosition = target / Vector2.Max(Vector2.One, travel);
			}
			if (dockGesture is DockGesture.Moving or DockGesture.Scaling) consumed = true;
		}
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		int inset = Math.Max(4, (int)((config?.EdgePadding ?? 18) * MobileJoystickLayout.GetHudScale(width, height) * .5f));
		int safeTop = Math.Max(inset, (int)(8 * s));
		Rectangle toolbarToggle = UpdateInterfaceToolbarToggle(width, height, s, safeTop, dock);
		interfaceHeaderArea = toolbarToggle;
		interfaceFooterArea = interfaceToolbarHidden ? Rectangle.Empty : dock;
		if (interfaceToolbarHidden) {
			DrawInterfaceLayoutOverlay(sb, width, height);
			DrawInterfaceToolbarToggle(sb, toolbarToggle);
			UpdateInterfaceRegionGesture(width, height, s);
			return;
		}

		DrawInterfaceLayoutOverlay(sb, width, height);
		Nine(sb, "EditorSelected", dock, new Color(188, 198, 215, 238), 10);
		int left = dock.X + (int)(8 * s);
		int right = dock.X + (int)(408 * s);
		int rowOneY = dock.Y + (int)(8 * s);
		int rowTwoY = dock.Y + (int)(62 * s);
		Rectangle Tab(int i) => new(left + (int)(i * 79 * s), rowOneY, (int)(76 * s), (int)(40 * s));
		Rectangle hotbarTab = Tab(0), inventoryTab = Tab(1), externalTab = Tab(2), backgroundTab = Tab(3);
		void SceneTab(Rectangle tab, string key, bool active, bool enabled = true) {
			DrawEditorSurface(sb, tab, active, enabled);
			Label(sb, T(key), tab, .62f, true, display: true);
		}
		SceneTab(hotbarTab, "OutsideInventory", !interfaceEditor.InventoryView && !interfaceEditor.ExternalView);
		SceneTab(inventoryTab, "InsideInventory", interfaceEditor.InventoryView && !interfaceEditor.ExternalView, MobileInventorySystem.CanEditMobileInventory);
		SceneTab(backgroundTab, "Background", showEditorBackground);
		if (Hit(backgroundTab)) showEditorBackground = !showEditorBackground;
		SceneTab(externalTab, "ModUI", interfaceEditor.ExternalView);
		if (Hit(hotbarTab) || MobileInventorySystem.CanEditMobileInventory && Hit(inventoryTab)) {
			pauseEditorView = false;
			interfaceEditor.ExternalView = false;
			interfaceEditor.InventoryView = inventoryTab.Contains(clickPressPosition.ToPoint());
			interfaceEditor.Selected = interfaceEditor.SceneRegions.FirstOrDefault();
			if (interfaceEditor.InventoryView) {
				inventoryGroupMode = true;
				selectedElementId = null;
				MobileInventorySystem.EnsureEditorInventoryPanels();
				SetCurrentInventoryEditorPage();
			}
			return;
		}
		if (Hit(externalTab)) {
			OpenModUiPicker();
			return;
		}

		Rectangle undo = new(left + (int)(320 * s), rowOneY, (int)(38 * s), (int)(40 * s));
		Rectangle redo = new(undo.Right + (int)(6 * s), undo.Y, undo.Width, undo.Height);
		DrawEditorToolSurface(sb, undo, interfaceEditor.CanUndo);
		DrawEditorToolSurface(sb, redo, interfaceEditor.CanRedo);
		Texture2D historyArrow = Texture("Back");
		float historyArrowScale = Math.Min(20 * s / historyArrow.Width, 20 * s / historyArrow.Height);
		sb.Draw(historyArrow, undo.Center.ToVector2(), null, interfaceEditor.CanUndo ? Color.White : Color.Silver, 0, historyArrow.Size() * .5f, historyArrowScale, SpriteEffects.None, 0);
		sb.Draw(historyArrow, redo.Center.ToVector2(), null, interfaceEditor.CanRedo ? Color.White : Color.Silver, MathHelper.Pi, historyArrow.Size() * .5f, historyArrowScale, SpriteEffects.None, 0);
		if (Hit(undo) && interfaceEditor.CanUndo) interfaceEditor.Undo();
		if (Hit(redo) && interfaceEditor.CanRedo) interfaceEditor.Redo();
		if (interfaceEditor.InventoryView && !interfaceEditor.ExternalView && DrawInventoryEditorTools(sb, left, rowTwoY, s)) return;
		Rectangle selectedNameBounds = new(left + (int)(160 * s), rowTwoY, (int)(230 * s), (int)(40 * s));
		string selectedName = interfaceEditor.ExternalView
			? interfaceEditor.SelectedExternalUi?.Name ?? T("NoEditableModUi")
			: interfaceEditor.SceneRegions.Length > 0 ? InterfaceRegionName(interfaceEditor.Selected) + "  ›" : "—";
		if (!interfaceEditor.InventoryView || interfaceEditor.ExternalView) {
			var scene = new Rectangle(left, rowTwoY, (int)(154 * s), (int)(40 * s));
			if (!interfaceEditor.ExternalView) {
				SceneTab(scene, "LayoutPauseMenu", pauseEditorView);
				if (Hit(scene)) {
					pauseEditorView = !pauseEditorView;
					interfaceEditor.Selected = pauseEditorView ? MobileInterfaceRegion.PauseMenu : MobileInterfaceRegion.Hotbar;
					return;
				}
			}
			else Label(sb, interfaceEditor.SelectedModDisplayName, scene, .62f, display: true);
			Label(sb, selectedName, selectedNameBounds, .54f, true, display: true);
		}
		if ((!interfaceEditor.InventoryView || interfaceEditor.ExternalView) && Hit(selectedNameBounds)) {
			if (interfaceEditor.ExternalView) CycleExternalUiSelection();
			else {
				var choices = interfaceEditor.SceneRegions;
				if (choices.Length > 0) interfaceEditor.Selected = choices[(Array.IndexOf(choices, interfaceEditor.Selected) + 1) % choices.Length];
			}
		}

		Rectangle reset = new(right, rowOneY, (int)(92 * s), (int)(40 * s));
		Rectangle defaults = new(reset.Right + (int)(6 * s), reset.Y, (int)(100 * s), reset.Height);
		DrawEditorFooterButton(sb, reset, "Back", T(EditingElements ? "ResetInventoryElement" : "ResetRegion"));
		DrawEditorFooterButton(sb, defaults, "Back", T("Defaults"));
		if (Hit(reset)) {
			if (interfaceEditor.ExternalView) interfaceEditor.ResetSelectedExternalUi();
			else if (EditingElements) interfaceEditor.ResetElement(selectedElementId);
			else if (interfaceEditor.SceneRegions.Length > 0) interfaceEditor.ResetSelected(width, height);
		}
		if (Hit(defaults)) {
			if (interfaceEditor.ExternalView) interfaceEditor.ResetExternalUiDefaults();
			else interfaceEditor.RestoreDefaults();
		}

		Rectangle discard = new(defaults.Right + (int)(6 * s), defaults.Y, (int)(84 * s), defaults.Height);
		Rectangle apply = new(discard.Right + (int)(6 * s), discard.Y, (int)(84 * s), discard.Height);
		DrawEditorFooterButton(sb, discard, "EditorDiscard", T("Discard"));
		DrawEditorFooterButton(sb, apply, "EditorApply", T("Apply"));
		if (Hit(discard)) { LeaveInterfaceEditor(); return; }
		if (Hit(apply)) { ApplyInterfaceLayout(); return; }

		ExternalUiLayoutAdapter selectedAdapter = interfaceEditor.ExternalView ? interfaceEditor.SelectedExternalUi : null;
		bool canScale = CanScaleInterfaceSelection;
		float maximumScale = interfaceEditor.ExternalView || EditingElements ? 2f : interfaceEditor.MaximumScale(interfaceEditor.Selected, width, height);
		Rectangle interfaceScaleSlider = ScaleTrack();
		float currentScale = EditingElements ? interfaceEditor.ElementScale(selectedElementId)
			: interfaceEditor.ExternalView ? selectedAdapter?.Scale ?? 1f : interfaceEditor.Resolve(interfaceEditor.Selected, width, height).Scale;
		Label(sb, T("Size"), new Rectangle(right, rowTwoY, (int)(54 * s), (int)(40 * s)), .68f, true);
		sb.Draw(TextureAssets.MagicPixel.Value, interfaceScaleSlider, canScale ? new Color(55, 65, 78) : new Color(55, 65, 78) * .45f);
		int knobX = interfaceScaleSlider.X + (int)((currentScale - .5f) / Math.Max(.001f, maximumScale - .5f) * interfaceScaleSlider.Width);
		sb.Draw(Texture("PlayerSliderKnob"), new Rectangle(knobX - (int)(10 * s), interfaceScaleSlider.Center.Y - (int)(13 * s), (int)(20 * s), (int)(26 * s)), canScale ? Color.White : Color.Silver);
		Label(sb, canScale ? $"{currentScale:0.00}×" : T("MoveOnly"), new Rectangle(interfaceScaleSlider.Right + (int)(4 * s), rowTwoY, (int)(54 * s), (int)(40 * s)), .56f, true);
		if (interfaceEditor.ExternalView && MobileInventorySystem.CanEditMobileInventory) {
			int sceneX = interfaceScaleSlider.Right + (int)(64 * s);
			var scene = new Rectangle(sceneX, rowTwoY, dock.Right - sceneX - (int)(8 * s), (int)(40 * s));
			DrawEditorSurface(sb, scene);
			Label(sb, T(interfaceEditor.InventoryView ? "InsideInventory" : "OutsideInventory") + " ⇄", scene, .62f, true);
			if (Hit(scene)) {
				interfaceEditor.InventoryView = !interfaceEditor.InventoryView;
				if (interfaceEditor.InventoryView) MobileInventorySystem.EnsureEditorInventoryPanels();
				interfaceEditor.CaptureExternalSelection(null);
				return;
			}
		}
		if (interfaceEditor.InventoryView && !interfaceEditor.ExternalView) {
			int labelX = interfaceScaleSlider.Right + (int)(64 * s);
			var selection = new Rectangle(labelX, rowTwoY, dock.Right - labelX - (int)(8 * s), (int)(40 * s));
			if (EditingElements) DrawElementSelection(sb, selection);
			else {
				DrawEditorSurface(sb, selection);
				Label(sb, InterfaceRegionName(interfaceEditor.Selected) + " ⇄", selection, .62f, true);
				if (Hit(selection)) interfaceEditor.Selected = interfaceEditor.Selected == MobileInterfaceRegion.InventoryLeftPanel
					? MobileInterfaceRegion.InventoryRightPanel : MobileInterfaceRegion.InventoryLeftPanel;
			}
		}
		if (canScale && beginScale) {
			if (EditingElements) CaptureElementGeometry(selectedElement);
			interfaceEditor.BeginGesture();
			consumed = true;
		}
		if (canScale && dockGesture == DockGesture.Scaling && (down || released)) {
			float value = .5f + (maximumScale - .5f) * MathHelper.Clamp((pointer.X - interfaceScaleSlider.X) / Math.Max(1f, interfaceScaleSlider.Width), 0f, 1f);
			if (interfaceEditor.ExternalView) selectedAdapter?.Resize(value);
			else if (EditingElements) interfaceEditor.PlaceElement(selectedElementId, selectedElement.Panel, interfaceGestureCenter, value, elementBaseSize, width, height);
			else interfaceEditor.SetScale(interfaceEditor.Selected, value, width, height, false);
			consumed = true;
		}
		DrawInterfaceToolbarToggle(sb, toolbarToggle);
		UpdateInterfaceRegionGesture(width, height, s);
	}

	private void DrawInterfaceToolbarToggle(SpriteBatch sb, Rectangle bounds)
	{
		DrawEditorSurface(sb, bounds);
		Label(sb, T(interfaceToolbarHidden ? "ShowLayoutToolbar" : "HideLayoutToolbar"), bounds, .66f, true, display: true);
	}

	private Rectangle UpdateInterfaceToolbarToggle(int width, int height, float scale, int inset, Rectangle dock)
	{
		int buttonWidth = Math.Max(1, (int)(132 * scale));
		int buttonHeight = Math.Max(1, (int)(40 * scale));
		Vector2 halfSize = new(buttonWidth * .5f, buttonHeight * .5f);
		Vector2 viewport = new(width, height);
		Vector2 minCenter = new Vector2(inset) + halfSize;
		Vector2 maxCenter = Vector2.Max(minCenter, viewport - new Vector2(inset) - halfSize);
		Rectangle Bounds(Vector2 center)
		{
			center = Vector2.Clamp(center, minCenter, maxCenter);
			var bounds = new Rectangle((int)(center.X - halfSize.X), (int)(center.Y - halfSize.Y), buttonWidth, buttonHeight);
			if (!interfaceToolbarHidden && bounds.Intersects(dock))
				bounds.Y = dock.Top - buttonHeight >= inset ? dock.Top - buttonHeight : dock.Bottom;
			return bounds;
		}

		Vector2 center = interfaceToolbarCenter is Vector2 position
			? position * viewport : new Vector2(width * .5f, minCenter.Y);
		Rectangle target = Bounds(center);
		if (pressed && !editorInputBlocked && dockGesture == DockGesture.None && target.Contains(pressPosition.ToPoint())) {
			interfaceToolbarPressed = true;
			interfaceToolbarDragging = false;
			interfaceToolbarGrabOffset = target.Center.ToVector2() - pressPosition;
		}
		if (!interfaceToolbarPressed) return target;

		consumed = true;
		float dragThreshold = Math.Max(5f, 8f * scale);
		if ((down || released) && Vector2.DistanceSquared(pressPosition, pointer) >= dragThreshold * dragThreshold)
			interfaceToolbarDragging = true;
		if (interfaceToolbarDragging && (down || released)) {
			target = Bounds(pointer + interfaceToolbarGrabOffset);
			interfaceToolbarCenter = target.Center.ToVector2() / viewport;
		}
		if (released && !interfaceToolbarDragging && target.Contains(pointer.ToPoint())) {
			interfaceToolbarHidden = !interfaceToolbarHidden;
			target = Bounds(center);
			ClickSound();
		}
		if (!down || released) interfaceToolbarPressed = interfaceToolbarDragging = false;
		return target;
	}

	private void DrawInterfaceLayoutOverlay(SpriteBatch sb, int width, int height)
	{
		if (pauseEditorView) {
			var editorLayout = layout;
			layout = new MobileMenuLayout(width, height, false, pauseActions.Length);
			bool blocked = editorInputBlocked;
			editorInputBlocked = true;
			try {
				MobileMenuFrame.DrawTexture(sb, MobileMenuFrame.MenuTexture("Panel"), layout.Panel, Color.White, layout.Scale, 12);
				DrawPause(sb);
				RecordHudRegion(MobileInterfaceRegion.PauseMenu, layout.Panel);
			}
			finally { layout = editorLayout; editorInputBlocked = blocked; }
		}
		if (EditingElements) {
			DrawInventoryElements(sb);
			return;
		}
		if (interfaceEditor.ExternalView) {
			if (interfaceEditor.SelectedExternalUi?.Visible != true) CycleExternalUiSelection();
			DrawExternalUiLayoutPreview(sb, width, height, interfaceFooterArea);
		}
		else {
			var regions = interfaceEditor.SceneRegions;
			if (regions.Length > 0 && Array.IndexOf(regions, interfaceEditor.Selected) < 0) interfaceEditor.Selected = regions[0];
			foreach (var region in regions)
				DrawInterfaceRegion(sb, region, EditorRegionBounds(region, width, height), width, height);
		}
	}

	private void DrawExternalUiLayoutPreview(SpriteBatch sb, int width, int height, Rectangle dock)
	{
		IReadOnlyList<ExternalUiBounds> panels = interfaceEditor.PreviewPanels();
		IReadOnlyList<ExternalUiLayoutAdapter> adapters = interfaceEditor.SelectedModAdapters;
		if (!adapters.Any(adapter => adapter.Visible) && panels.Count == 0) {
			Label(sb, T("OpenModPanelForLayoutPreview"),
				new Rectangle(0, height / 3, width, (int)(42 * layout.Scale)), .8f, true, new Color(225, 230, 240));
			return;
		}
		// Draw inactive mod panels from their artwork, without running their click handlers.
		var selectedPanel = interfaceEditor.SelectedExternalUi;
		foreach (var adapter in adapters)
			if (adapter != selectedPanel && adapter.DrawPreview != null && adapter.Visible) adapter.DrawPreview(sb, adapter.Bounds);
		if (selectedPanel?.DrawPreview != null && selectedPanel.Visible) selectedPanel.DrawPreview(sb, selectedPanel.Bounds);
		DrawModUiConflicts(sb, width, height, panels);
		foreach (var panel in panels)
			if (panel.AdapterId == null)
				DrawInterfaceRegion(sb, panel.Name, panel.Bounds, false, false, new Color(194, 184, 225));

		foreach (ExternalUiLayoutAdapter adapter in adapters) {
			bool visible = adapter.Visible;
			if (!visible) continue;
			bool selected = adapter.Id == interfaceEditor.SelectedExternalUiId;
			string name = adapter.Name;
			Rectangle bounds = adapter.Bounds;
			DrawInterfaceRegion(sb, name, bounds, selected, selected && adapter.CanScale);
		}
		for (int i = 0; i < panels.Count; i++) {
			for (int j = i + 1; j < panels.Count; j++) {
				if (panels[i].Name == panels[j].Name) continue;
				Rectangle overlap = Rectangle.Intersect(panels[i].Bounds, panels[j].Bounds);
				if (overlap.Width > 0 && overlap.Height > 0)
					sb.Draw(TextureAssets.MagicPixel.Value, overlap, new Color(255, 111, 88) * .35f);
			}
		}
		if (dock.IsEmpty) return;
		int legendHeight = Math.Max(24, (int)(30 * layout.Scale));
		var legend = new Rectangle(dock.X, dock.Top - legendHeight - 4, dock.Width, legendHeight);
				sb.Draw(TextureAssets.MagicPixel.Value, legend, new Color(31, 40, 57, 232));
		Label(sb, T("ModUiConflictLegend"), legend, .58f, true, Color.White);
	}

	private void DrawModUiConflicts(SpriteBatch sb, int width, int height, IReadOnlyList<ExternalUiBounds> panels)
	{
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		if (config == null || config.HideGameControls || interfaceEditor.InventoryView) return;
		MobileControlLayout controls = MobileJoystickLayout.CreateControlsLayout(config, width, height);
		MobileHotbarLayout hotbar = MobileJoystickLayout.CreateHotbarLayout(config, width, height, true, interfaceEditor.Draft);
		foreach (var button in controls.Buttons) {
			if (button.Id == null && button.Action is MobileControlAction.Inventory or MobileControlAction.Settings) continue;
			DrawControlOverlap(sb, MobileControlGeometry.Bounds(button), panels, button);
		}
		foreach (var stick in controls.Sticks) {
			if (stick.Radius <= 0f || stick.Role == MobileJoystickRole.Grapple) continue;
			DrawControlOverlap(sb, MobileControlGeometry.Bounds(stick.Center, new Vector2(stick.Radius)), panels, stick: stick);
		}
		for (int i = 0; i < MobileHotbarLayout.SlotCount; i++)
			DrawControlOverlap(sb, hotbar.GetSlot(i), panels);
		if (config.ControlLayout != MobileControlLayoutMode.Custom) {
			DrawControlOverlap(sb, hotbar.InventoryButton, panels);
			DrawControlOverlap(sb, hotbar.SettingsButton, panels);
		}
	}

	private static void DrawControlOverlap(SpriteBatch sb, Rectangle bounds, IReadOnlyList<ExternalUiBounds> panels,
		MobileControlButton? button = null, MobileControlStick? stick = null)
	{
		if (bounds.Width < 1 || bounds.Height < 1) return;
		Texture2D pixel = TextureAssets.MagicPixel.Value;
		foreach (var panel in panels) {
			Rectangle overlap = Rectangle.Intersect(bounds, panel.Bounds);
			if (overlap.Width <= 0 || overlap.Height <= 0) continue;
			if (button.HasValue && !MobileControlGeometry.Overlaps(button.Value, panel.Bounds)) continue;
			if (stick.HasValue && !MobileControlGeometry.CircleOverlaps(stick.Value.Center, stick.Value.Radius, panel.Bounds)) continue;
			sb.Draw(pixel, overlap, new Color(255, 111, 88) * .60f);
		}
	}

	private void CycleExternalUiSelection()
	{
		var adapters = interfaceEditor.SelectedModAdapters.Where(adapter => adapter.Visible).ToList();
		if (adapters.Count == 0) { interfaceEditor.CaptureExternalSelection(null); return; }
		int index = -1;
		for (int i = 0; i < adapters.Count; i++) if (adapters[i].Id == interfaceEditor.SelectedExternalUiId) { index = i; break; }
		interfaceEditor.CaptureExternalSelection(adapters[(index + 1) % adapters.Count].Id);
	}

	private Rectangle EditorRegionBounds(MobileInterfaceRegion region, int width, int height)
		=> interfaceEditor.RenderedRegions.TryGetValue(region, out var bounds) && !bounds.IsEmpty
			? bounds : interfaceEditor.Bounds(region, width, height);

	private void DrawInterfaceRegion(SpriteBatch sb, MobileInterfaceRegion region, Rectangle bounds, int width, int height)
		=> DrawInterfaceRegion(sb, InterfaceRegionName(region), bounds, interfaceEditor.Selected == region, true,
			resizeFromLeft: region == MobileInterfaceRegion.InventoryRightPanel);

	private Rectangle RegionResizeHandle(Rectangle bounds, bool resizeFromLeft)
	{
		Rectangle handle = ResizeHandle(bounds);
		if (resizeFromLeft) handle.X = bounds.Left;
		return handle;
	}

	private void DrawInterfaceRegion(SpriteBatch sb, string name, Rectangle bounds, bool selected, bool canScale, Color? accent = null, bool resizeFromLeft = false)
	{
		if (bounds.IsEmpty) return;
		Color color = accent ?? (selected ? new Color(255, 219, 106) : new Color(117, 205, 228));
		int edge = Math.Max(2, (int)(3 * layout.Scale));
		sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(bounds.Left, bounds.Top, bounds.Width, edge), color);
		sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(bounds.Left, bounds.Bottom - edge, bounds.Width, edge), color);
		sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(bounds.Left, bounds.Top, edge, bounds.Height), color);
		sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(bounds.Right - edge, bounds.Top, edge, bounds.Height), color);
		if (selected && canScale) {
			var handle = RegionResizeHandle(bounds, resizeFromLeft);
			int handleSize = handle.Width;
			sb.Draw(TextureAssets.MagicPixel.Value, handle, Color.White);
			sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(handle.X + handleSize / 3, handle.Y + handleSize / 3, handleSize / 3, handleSize / 3), color);
		}
		Label(sb, name, new Rectangle(bounds.X, bounds.Y - (int)(25 * layout.Scale), Math.Max(bounds.Width, (int)(100 * layout.Scale)), (int)(24 * layout.Scale)), .62f, true, color);
	}

	private void UpdateInterfaceRegionGesture(int width, int height, float scale)
	{
		if (EditingElements) {
			UpdateInventoryElementGesture(width, height);
			return;
		}
		if (interfaceEditor.ExternalView) {
			UpdateExternalUiGesture(width, height, scale);
			return;
		}
		var regions = interfaceEditor.SceneRegions;
		if (pressed && !consumed) {
			if (interfaceHeaderArea.Contains(pressPosition.ToPoint()) || interfaceFooterArea.Contains(pressPosition.ToPoint())) return;
			foreach (MobileInterfaceRegion region in regions.OrderByDescending(region => region == interfaceEditor.Selected)) {
				Rectangle bounds = EditorRegionBounds(region, width, height);
				Rectangle handle = RegionResizeHandle(bounds, region == MobileInterfaceRegion.InventoryRightPanel);
				if (!bounds.Contains(pressPosition.ToPoint())) continue;
				interfaceRegionSizing = interfaceEditor.Selected == region && handle.Contains(pressPosition.ToPoint());
				interfaceEditor.Selected = region;
				interfaceGestureStart = pressPosition;
				interfaceGestureScale = interfaceEditor.Resolve(region, width, height).Scale;
				interfaceRegionDragging = !interfaceRegionSizing;
				interfaceEditor.BeginGesture();
				consumed = true;
				break;
			}
		}
		if (down && interfaceRegionDragging) {
			Vector2 delta = pointer - interfaceGestureStart;
			interfaceEditor.Move(interfaceEditor.Selected, delta, width, height, false);
			interfaceGestureStart = pointer;
			consumed = true;
		}
		if ((down || released) && interfaceRegionSizing) {
			var region = interfaceEditor.Selected;
			Rectangle bounds = MobileInterfaceLayoutEditor.DefaultBounds(region, width, height);
			Vector2 delta = pointer - interfaceGestureStart;
			float deltaScale = delta.X / Math.Max(48f, bounds.Width);
			if (region is MobileInterfaceRegion.InventoryLeftPanel or MobileInterfaceRegion.InventoryRightPanel) {
				Vector2 diagonal = new(region == MobileInterfaceRegion.InventoryLeftPanel ? bounds.Width : -bounds.Width, bounds.Height);
				deltaScale = Vector2.Dot(delta, diagonal) / Math.Max(1f, diagonal.LengthSquared());
			}
			interfaceEditor.SetScale(region, interfaceGestureScale + deltaScale, width, height, false);
			consumed = true;
		}
		if (released || !down) interfaceRegionDragging = interfaceRegionSizing = false;
	}

	private void UpdateExternalUiGesture(int width, int height, float scale)
	{
		if (pressed && !consumed) {
			if (interfaceFooterArea.Contains(pressPosition.ToPoint()) || interfaceHeaderArea.Contains(pressPosition.ToPoint())) return;
			IReadOnlyList<ExternalUiLayoutAdapter> adapters = interfaceEditor.SelectedModAdapters;
			Point contact = pressPosition.ToPoint();
			var hits = adapters.Where(adapter => adapter.Visible && adapter.Bounds.Contains(contact))
				.OrderByDescending(adapter => adapter.Id == interfaceEditor.SelectedExternalUiId && ResizeHandle(adapter.Bounds).Contains(contact))
				.ThenByDescending(adapter => adapter.Id == interfaceEditor.SelectedExternalUiId && (adapter.DrawPreview != null || MobileSpriteLayerLayout.IsLayerAdapter(adapter.Id)))
				.ThenBy(adapter => (long)adapter.Bounds.Width * adapter.Bounds.Height)
				.ThenBy(adapter => MobileSpriteLayerLayout.IsLayerAdapter(adapter.Id));
			foreach (var adapter in hits) {
				Rectangle bounds = adapter.Bounds;
				bool sizing = adapter.Id == interfaceEditor.SelectedExternalUiId && adapter.CanScale && ResizeHandle(bounds).Contains(contact);
				interfaceEditor.CaptureExternalSelection(adapter.Id);
				interfaceGestureStart = pointer;
				interfaceGestureCenter = bounds.Center.ToVector2();
				interfaceGestureScale = adapter.Scale;
				interfaceGestureWidth = Math.Max(1, bounds.Width);
				interfaceRegionSizing = sizing;
				interfaceRegionDragging = !interfaceRegionSizing;
				interfaceEditor.BeginGesture();
				consumed = true;
				break;
			}
		}

		ExternalUiLayoutAdapter selected = interfaceEditor.SelectedExternalUi;
		if (selected != null && down && interfaceRegionDragging) {
			selected.Move(interfaceGestureCenter + pointer - interfaceGestureStart);
			consumed = true;
		}
		if (selected?.CanScale == true && down && interfaceRegionSizing) {
			Rectangle bounds = selected.Bounds;
			float deltaScale = (pointer.X - interfaceGestureStart.X) / Math.Max(48f, interfaceGestureWidth);
			selected.Resize(interfaceGestureScale + deltaScale);
			consumed = true;
		}
		if (released || !down) interfaceRegionDragging = interfaceRegionSizing = false;
	}

	private void ApplyInterfaceLayout()
	{
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		MobileInterfaceLayoutProfile previous = config.InterfaceLayout?.Clone();
		try {
			config.InterfaceLayout = interfaceEditor.Apply();
			config.SaveFromMobileMenu();
			LeaveInterfaceEditor(applied: true);
		}
		catch (Exception ex) {
			config.InterfaceLayout = previous;
			MobileControlsSession.Logger.Error("Could not save interface layout", ex);
			Main.NewText(T("InterfaceLayoutCouldNotBeSavedCheckFilePermissionsAndRetry"), Color.OrangeRed);
		}
	}

	private static string InterfaceRegionName(MobileInterfaceRegion region) => region switch {
		MobileInterfaceRegion.Hotbar => T("Hotbar"),
		MobileInterfaceRegion.InventoryLeftPanel => T("InventoryLeftPanel"),
		MobileInterfaceRegion.InventoryRightPanel => T("InventoryRightPanel"),
		MobileInterfaceRegion.InventoryItems => T("ItemGrid"),
		MobileInterfaceRegion.CoinAmmo => T("CoinsAndAmmo"),
		MobileInterfaceRegion.InventoryActions => T("InventoryControls"),
		MobileInterfaceRegion.Equipment => T("EquipmentAndLoadouts"),
		MobileInterfaceRegion.Crafting => T("CraftingArea"),
		_ => T("Layout" + region)
	};

	private void DrawTouchEditorLegacy(SpriteBatch sb)
	{
		float s = layout.Scale;
		int width = PlayerInput.RealScreenWidth;
		int height = PlayerInput.RealScreenHeight;
		sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(0, 0, width, height), Color.Black * .2f);
		touchEditorPanel = new((width - (int)(536 * s)) / 2, (int)(14 * s), (int)(536 * s), (int)(200 * s));
		Nine(sb, "Panel", touchEditorPanel, Color.White, 12);

		Rectangle simple = EditorAt(10, 10, 166, 44);
		Rectangle advanced = EditorAt(185, 10, 166, 44);
		Rectangle custom = EditorAt(360, 10, 166, 44);
		DrawEditorTab(sb, simple, "Tab5", T("Simple"), touchEditorTab == 0);
		DrawEditorTab(sb, advanced, "Tab4", T("Advanced"), touchEditorTab == 1);
		DrawEditorTab(sb, custom, "Tab6", T("Custom"), touchEditorTab == 2);
		if (Hit(simple)) SelectControlLayout(MobileControlLayoutMode.Simple);
		if (Hit(advanced)) SelectControlLayout(MobileControlLayoutMode.Advanced);
		if (Hit(custom)) touchEditorTab = 2;

		if (touchEditorTab == 2) {
			DrawEditorPresetLegacy(sb);
		}
		else {
			string description = touchEditorTab == 0
				? T("UseTwoSticksToMoveAndAimWithSeparateShortcutButtons")
				: T("UseTwoSticksToMoveAndAimSuitableForAdvancedPlay");
			Label(sb, description, EditorAt(24, 66, 488, 48), .72f, true, new Color(220, 228, 246));
		}

		MobileControlLayout controls = MobileJoystickLayout.CreateControlsLayout(MobileJoystickConfig.Instance, width, height);
		if (touchEditorTab == 2) {
			UpdateTouchEditorDrag(controls);
			controls = MobileJoystickLayout.CreateControlsLayout(MobileJoystickConfig.Instance, width, height);
		}
		DrawTouchEditorControls(sb, controls, touchEditorTab == 2);

		Rectangle back = EditorAt(10, 145, 166, 44);
		Rectangle move = EditorAt(360, 145, 166, 44);
		DrawEditorFooterButton(sb, back, "Back", T("Back"));
		DrawEditorFooterButton(sb, move, "JoystickPad", T("Move"));
		if (Hit(back)) Back();
		if (Hit(move)) touchEditorTab = 2;
		if (touchEditorTab == 2) {
			Label(sb, T("CustomMode"), EditorAt(184, 145, 168, 44), .68f, true, new Color(175, 191, 228));
		}
	}

	private static bool IsQuickEditButton(MobileControlButton button) =>
		button.Action == MobileControlAction.EditCurrentPage || button.Launcher?.String("keycode") == "ACTION_EditCurrentPage";

	private void DrawQuickEditor(SpriteBatch sb)
	{
		int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
		bool inventory = page == Page.InterfaceEditor;
		var config = MobileJoystickConfig.Instance;
		var preset = inventory ? MobileJoystickLayout.GetCustomPreset(config) : editorDraft;
		RefreshEditorControls(config, preset, width, height);

		// Keep the toggle anchored and above the draggable controls, including the bag.
		// Only a new press and release on the same button can finish the edit.
		if (pressed) {
			quickExitId = null;
			foreach (var button in editorControls.Values) {
				if (!IsQuickEditButton(button) || !button.Contains(pressPosition)
					|| inventory && !MobileJoystickInput.ShowOnInventoryOverlay(button)) continue;
				quickExitId = button.Id;
				break;
			}
		}
		if (quickExitId != null) {
			consumed = true;
			if (released) {
				bool apply = editorControls.TryGetValue(quickExitId, out var toggle)
					&& toggle.Contains(clickPressPosition) && toggle.Contains(clickReleasePosition);
				quickExitId = null;
				if (apply) {
					if (inventory) ApplyInterfaceLayout();
					else ApplyCustomDraft();
					return;
				}
			}
		}
		if (inventory) {
			interfaceHeaderArea = interfaceFooterArea = Rectangle.Empty;
			if (pressed) selectedElement = default;
			UpdateInventoryElementGesture(width, height);
		}
		else {
			editorLayoutChanged = false;
			UpdateCustomEditorGestures(width, height);
			if (editorLayoutChanged) RefreshEditorControls(config, preset, width, height);
			DrawCustomPreview(sb, preset);
			DrawSnapGuides(sb, width, height);
		}
		DrawCustomPreview(sb, preset, togglesOnly: true);
	}

	private void DrawTouchEditor(SpriteBatch sb)
	{
		InputDeviceHud.DrawEditorPreview(sb);
		PollModName();
		var normalLayout = layout;
		int width = PlayerInput.RealScreenWidth;
		int height = PlayerInput.RealScreenHeight;
		if (touchEditorView == TouchEditorView.Properties && SelectedCustomControl() == null)
			touchEditorView = TouchEditorView.Edit;
		bool details = touchEditorView == TouchEditorView.Properties;
		bool propertyInput = false, dragThresholdReached = false;
		bool editingCustom = touchEditorTab == 2 && touchEditorView != TouchEditorView.Overview;
		editorInputBlocked = touchEditorView is TouchEditorView.ActionPicker or TouchEditorView.CopyPicker or TouchEditorView.PanelColorPicker || presetPickerOpen;
		bool modalBlocked = editorInputBlocked;
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		var drawnDraft = editorDraft;
		editorLayoutChanged = false;
		if (editingCustom) RefreshEditorControls(config, editorDraft, width, height);
		var drawnHotbar = editorHotbarProfile;
		int drawnHotbarVersion = drawnHotbar?.Version ?? 0;
		if ((details || touchEditorView == TouchEditorView.Edit) && !modalBlocked && SelectedCustomControl() is { } propertyOwner) {
			Rectangle panel = details ? DetailBounds(width, height, out float propertyScale) : CustomPropertyBounds(propertyOwner, out propertyScale);
			Vector2 start = released ? clickPressPosition : pressPosition;
			if (pressed && propertyDrag == PropertyDrag.None && panel.Contains(start.ToPoint())) {
				propertyDrag = PropertyDrag.Pressed;
				propertyStart = start;
				propertyStartPanel = panel;
			}
			propertyInput = propertyDrag != PropertyDrag.None;
			if (propertyInput) {
				editorInputBlocked = true;
				float threshold = Math.Max(4f, 8f * propertyScale);
				dragThresholdReached = Vector2.DistanceSquared(propertyStart, PropertyPointer) >= threshold * threshold;
				if (propertyDrag == PropertyDrag.Moving || propertyDrag == PropertyDrag.Pressed && !pressed && dragThresholdReached)
					MovePropertyPanel(details, width, height);
			}
		}
		LayoutTouchToolbar(width, height, editingCustom, editorInputBlocked);
		layout = new MobileMenuLayout(normalLayout, toolbarPixels);
		try {
		DrawEditorPanel(sb, touchEditorPanel);
		if (editingCustom) DrawToolbarAdjustment(sb);
		Rectangle background = EditorAt(-120, 10, 114, 44), hud = EditorAt(-120, 60, 114, 44);
		DrawEditorSurface(sb, background, showEditorBackground);
		Label(sb, T("Background"), background, .64f, true);
		DrawEditorSurface(sb, hud, showTouchEditorHud);
		Label(sb, T("Interface"), hud, .64f, true);
		if (Hit(background)) showEditorBackground = !showEditorBackground;
		if (Hit(hud)) showTouchEditorHud = !showTouchEditorHud;
		bool onPreviewSwitch = background.Contains(pressPosition.ToPoint()) || hud.Contains(pressPosition.ToPoint());
		if (editingCustom) {
			var snap = EditorAt(-120, 110, 114, 44);
			DrawEditorSurface(sb, snap, config.EditorSnap);
			Label(sb, T("EditorSnap"), snap, .64f, true);
			if (Hit(snap)) {
				config.EditorSnap = !config.EditorSnap;
				modDirty = true;
			}
			onPreviewSwitch |= snap.Contains(pressPosition.ToPoint());
		}
		if (onPreviewSwitch && !editorInputBlocked) { editorInputBlocked = modalBlocked = true; }

		if (!editingCustom) {
			Rectangle simple = EditorAt(10, 10, 172, 44);
			Rectangle advanced = EditorAt(182, 10, 172, 44);
			Rectangle custom = EditorAt(354, 10, 172, 44);
			DrawEditorTab(sb, simple, "EditorSimple", T("Simple"), touchEditorTab == 0);
			DrawEditorTab(sb, advanced, "EditorAdvanced", T("Advanced"), touchEditorTab == 1);
			DrawEditorTab(sb, custom, "EditorCustom", T("Custom"), touchEditorTab == 2);
			if (Hit(simple)) SelectControlLayout(MobileControlLayoutMode.Simple);
			if (Hit(advanced)) SelectControlLayout(MobileControlLayoutMode.Advanced);
			if (Hit(custom) && touchEditorTab != 2) OpenCustomOverview();
		}
		else {
			DrawCustomEditorHeader(sb);
		}
		} finally { layout = normalLayout; }
		// Apply/discard and Edit change the draft while this frame is being drawn.
		// Draw the new view on the next frame instead of using the previous view's state.
		if (editingCustom != (touchEditorTab == 2 && touchEditorView != TouchEditorView.Overview)) return;

		if (touchEditorTab == 2) {
			if (editingCustom) {
				layout = new MobileMenuLayout(normalLayout, toolbarPixels);
				try { DrawCustomAddModes(sb, width, height); }
				finally { layout = normalLayout; }
				editorInputBlocked = modalBlocked || toolbarOwnsPointer || propertyInput;
				UpdateCustomEditorGestures(width, height);
				// The HUD already drew its slots for this frame. Advance both buttons with them on the next frame.
				if ((editorLayoutChanged || drawnDraft != editorDraft) && drawnHotbar == editorHotbarProfile && drawnHotbarVersion == editorHotbarProfile.Version)
					RefreshEditorControls(config, editorDraft, width, height);
				DrawCustomPreview(sb, editorDraft);
				DrawSnapGuides(sb, width, height);
				// Only a stationary panel press may click a button. Sliders claim their own press as they draw.
				editorInputBlocked = !propertyInput || modalBlocked || toolbarOwnsPointer || propertyDrag != PropertyDrag.Pressed || dragThresholdReached;
				if (details && touchEditorView == TouchEditorView.Properties && SelectedCustomControl() is { } owner) {
					Rectangle panel = DetailBounds(width, height, out float scale);
					layout = new MobileMenuLayout(normalLayout, scale);
					try { DrawMoreProperties(sb, owner, width, height, panel); }
					finally { layout = normalLayout; }
				} else DrawCustomProperties(sb, width, height);
				if (propertyInput && propertyDrag == PropertyDrag.Pressed && dragThresholdReached)
					MovePropertyPanel(details, width, height);
				if (released) FinishPropertyDrag();
				editorInputBlocked = false;
				if (touchEditorView == TouchEditorView.ActionPicker) DrawActionPicker(sb, width, height);
				else if (touchEditorView == TouchEditorView.CopyPicker) DrawCopyPicker(sb, width, height);
				else if (touchEditorView == TouchEditorView.PanelColorPicker) DrawPanelColorPicker(sb, width, height);
			}
			else if (touchEditorView == TouchEditorView.Overview) {
				DrawEditorPreset(sb);
				if (touchEditorView != TouchEditorView.Overview) return;
				var previewPreset = CustomOverviewPreset(config);
				RefreshEditorControls(config, previewPreset, width, height);
				DrawCustomPreview(sb, previewPreset);
				DrawCustomOverviewFooter(sb);
				Label(sb, T("TryTheseControlsAndMoveThemWhereTheyFeelComfortableOrEditYourOwnCustomLayout"),
					EditorScreenAt(-80, 206, 696, 58), .7f, true);
				if (presetPickerOpen) DrawCustomPresetPicker(sb);
			}
		}
		else {
			string description = touchEditorTab == 0
				? T("UseTwoSticksToMoveAndAimWithSeparateShortcutButtons")
				: T("UseTwoSticksToMoveAndAimSuitableForAdvancedPlay");
			Label(sb, description, EditorAt(24, 66, 488, 48), .72f, true, new Color(220, 228, 246));
			var controls = MobileJoystickLayout.CreateControlsLayout(config, width, height);
			DrawTouchEditorControls(sb, controls, false);
			Rectangle back = EditorAt(10, 145, 166, 44);
			Rectangle move = EditorAt(360, 145, 166, 44);
			DrawEditorFooterButton(sb, back, "Back", T("Back"));
			DrawEditorFooterButton(sb, move, "EditorMove", T("Move"));
			if (Hit(back)) Back();
			if (Hit(move)) OpenCustomOverview();
		}
	}

	private void DrawEditorPreset(SpriteBatch sb)
	{
		Rectangle preset = EditorAt(62, 66, 230, 44);
		Rectangle edit = EditorAt(300, 66, 166, 44);
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		string name = CustomEditorPresetLabel(CustomOverviewPreset(config));
		DrawEditorSurface(sb, preset);
		Label(sb, name, new Rectangle(preset.X, preset.Y, preset.Width - (int)(30 * layout.Scale), preset.Height), .76f, true, display: true);
		DrawEditorDropdownArrow(sb, preset);
		if (Hit(preset)) presetPickerOpen = !presetPickerOpen;
		DrawEditorToolSurface(sb, edit);
		Texture2D gear = Texture("EditorGear");
		if (gear != null) {
			int size = Math.Max(20, (int)(27 * layout.Scale));
			Rectangle icon = new(edit.X + (int)(12 * layout.Scale), edit.Center.Y - size / 2, size, size);
			sb.Draw(gear, icon, Color.White);
			Label(sb, T("Edit"), new Rectangle(icon.Right, edit.Y, edit.Right - icon.Right, edit.Height), .76f, true, display: true);
		}
		else Label(sb, T("Edit"), edit, .76f, true, display: true);
		if (Hit(edit)) BeginCustomEdit();
	}

	private void DrawCustomPresetPicker(SpriteBatch sb)
	{
		editorInputBlocked = false;
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		for (int i = 0; i < MobileCustomControls.PresetCount; i++) {
			Rectangle option = EditorAt(62, 112 + i * 38, 230, 36);
			DrawEditorSurface(sb, option, i == selectedCustomPreset);
			string optionName = config?.CustomPresets != null && i < config.CustomPresets.Count ? config.CustomPresets[i].Name : "Custom " + (i + 1);
			Label(sb, CustomPresetLabel(i, optionName), option, .72f, true);
			if (Hit(option)) {
				selectedCustomPreset = i;
				config.ActiveCustomPresetIndex = i;
				SelectControlLayout(MobileControlLayoutMode.Custom);
				modDirty = true;
				presetPickerOpen = false;
			}
		}
		if (released && !consumed) { presetPickerOpen = false; consumed = true; }
	}

	private void DrawCustomOverviewFooter(SpriteBatch sb)
	{
		Rectangle back = EditorAt(10, 145, 166, 44);
		Rectangle move = EditorAt(360, 145, 166, 44);
		DrawEditorFooterButton(sb, back, "Back", T("Back"));
		DrawEditorFooterButton(sb, move, "EditorMove", T("Move"));
		if (Hit(back)) Back();
		if (Hit(move)) BeginCustomEdit();
	}

	private void DrawCustomEditorHeader(SpriteBatch sb)
	{
		Rectangle copy = EditorAt(10, 10, 52, 44);
		Rectangle title = EditorAt(70, 10, 340, 44);
		Rectangle undo = EditorAt(420, 10, 48, 44);
		Rectangle redo = EditorAt(474, 10, 52, 44);
		DrawEditorToolSurface(sb, copy);
		Texture2D copyIcon = Texture("EditorCopy");
		sb.Draw(copyIcon, new Rectangle(copy.Center.X - (int)(15 * layout.Scale), copy.Center.Y - (int)(15 * layout.Scale), (int)(30 * layout.Scale), (int)(30 * layout.Scale)), Color.White);
		DrawEditorSurface(sb, title);
		Texture2D titleIcon = Texture("WorldName");
		sb.Draw(titleIcon, new Rectangle(title.X + (int)(10 * layout.Scale), title.Center.Y - (int)(15 * layout.Scale), (int)(30 * layout.Scale), (int)(30 * layout.Scale)), Color.White);
		Label(sb, CustomEditorPresetLabel(editorDraft), new Rectangle(title.X + (int)(45 * layout.Scale), title.Y, title.Width - (int)(50 * layout.Scale), title.Height), .82f, true, display: true);
		DrawEditorToolSurface(sb, undo, editorHistory?.CanUndo == true);
		DrawEditorToolSurface(sb, redo, editorHistory?.CanRedo == true);
		Texture2D undoIcon = Texture("EditorUndo");
		Texture2D redoIcon = Texture("EditorRedo");
		sb.Draw(undoIcon, new Rectangle(undo.Center.X - (int)(14 * layout.Scale), undo.Center.Y - (int)(14 * layout.Scale), (int)(28 * layout.Scale), (int)(28 * layout.Scale)), Color.White * (editorHistory?.CanUndo == true ? 1f : .45f));
		sb.Draw(redoIcon, new Rectangle(redo.Center.X - (int)(14 * layout.Scale), redo.Center.Y - (int)(14 * layout.Scale), (int)(28 * layout.Scale), (int)(28 * layout.Scale)), Color.White * (editorHistory?.CanRedo == true ? 1f : .45f));
		if (Hit(copy)) { pickerReturnView = touchEditorView; touchEditorView = TouchEditorView.CopyPicker; }
		if (editorHistory?.CanUndo == true && Hit(undo)) RestoreEditorHistory(editorHistory.Undo());
		if (editorHistory?.CanRedo == true && Hit(redo)) RestoreEditorHistory(editorHistory.Redo());

		Rectangle discard = EditorAt(10, 66, 184, 48);
		Rectangle defaults = EditorAt(201, 66, 134, 48);
		Rectangle apply = EditorAt(342, 66, 184, 48);
		DrawEditorFooterButton(sb, discard, "EditorDiscard", T("Discard"));
		DrawEditorSurface(sb, defaults, EditorPressed(defaults));
		Label(sb, T("Defaults"), defaults, .68f, true);
		DrawEditorFooterButton(sb, apply, "EditorApply", T("Apply"));
		if (Hit(discard)) DiscardCustomDraft();
		if (Hit(defaults)) RestoreCustomDefaults();
		if (Hit(apply)) ApplyCustomDraft();
	}

	private void DrawCustomAddModes(SpriteBatch sb, int width, int height)
	{
		Rectangle panel = EditorScreenAt(-86, 184, 708, 60);
		DrawEditorPanel(sb, panel);
		Rectangle joystick = EditorScreenAt(-76, 193, 172, 44);
		Rectangle button = EditorScreenAt(96, 193, 172, 44);
		Rectangle radial = EditorScreenAt(268, 193, 172, 44);
		Rectangle pad = EditorScreenAt(440, 193, 172, 44);
		DrawControlModeTab(sb, pad, "EditorPlainButton", T("Touchpad"), addControlKind == MobileCustomControlKind.Touchpad);
		if (Hit(pad)) SelectCustomAddTool(MobileCustomControlKind.Touchpad);
		DrawControlModeTab(sb, joystick, "EditorJoystick", T("Joystick"), addControlKind == MobileCustomControlKind.Joystick);
		DrawControlModeTab(sb, button, "EditorPlainButton", T("Button"), addControlKind == MobileCustomControlKind.Button);
		DrawControlModeTab(sb, radial, "EditorRadial", T("RadialMenu"), addControlKind == MobileCustomControlKind.RadialMenu);
		if (Hit(joystick)) SelectCustomAddTool(MobileCustomControlKind.Joystick);
		if (Hit(button)) SelectCustomAddTool(MobileCustomControlKind.Button);
		if (Hit(radial)) SelectCustomAddTool(MobileCustomControlKind.RadialMenu);
		string instruction = addControlKind switch {
			MobileCustomControlKind.Joystick => T("TapAnywhereToAddANewJoystick"),
			MobileCustomControlKind.Button => T("TapAnywhereToAddANewButton"),
			MobileCustomControlKind.RadialMenu => T("TapAnywhereToAddANewRadialMenu"),
			MobileCustomControlKind.Touchpad => T("TapAnywhereToAddANewTouchpad"),
			_ => T("TapAnyControlToEditItOrHoldAndDragToMoveIt")
		};
		Label(sb, instruction,
			EditorScreenAt(-80, 250, 696, 38), .7f, true);
	}

	private void SelectCustomAddTool(MobileCustomControlKind kind)
	{
		addControlKind = kind;
		selectedControlId = null;
		selectedRadialSlot = -1;
		editorDragging = editorGestureChanged = false;
	}

	private void DrawControlModeTab(SpriteBatch sb, Rectangle bounds, string iconName, string text, bool active)
	{
		DrawEditorSurface(sb, bounds, active);
		int size = Math.Max(20, (int)(28 * layout.Scale));
		Texture2D icon = Texture(iconName);
		Rectangle iconBounds = new((int)(bounds.X + 8 * layout.Scale), bounds.Center.Y - size / 2, size, size);
		sb.Draw(icon, iconBounds, Color.White);
		Label(sb, text, new Rectangle(bounds.X + (int)(42 * layout.Scale), bounds.Y, bounds.Width - (int)(46 * layout.Scale), bounds.Height), .68f, true);
	}

	private void RefreshEditorControls(MobileJoystickConfig config, MobileCustomPreset preset, int width, int height)
	{
		editorControls.Clear();
		if (preset == null) return;
		var layout = MobileJoystickLayout.CreateControlsLayout(config, width, height, preset);
		foreach (var button in layout.Buttons)
			if (button.Id != null) editorControls[button.Id] = button;
		foreach (var stick in layout.Sticks)
			if (stick.Id != null) editorControls[stick.Id] = new(MobileControlAction.Unbound, stick.TextureName, stick.Center, stick.Radius, stick.Id);
		// Hidden launcher controls are absent from the HUD but must remain editable to restore visibility.
		if (quickEditing || touchEditorView != TouchEditorView.Edit || preset.UseMobileLayoutPositions) return;
		foreach (var control in preset.Controls) {
			if (control.Launcher == null || control.Launcher.Flag("isVisible", true)) continue;
			var dimensions = MobileJoystickLayout.GetCustomControlDimensions(control, config, width, height);
			var center = MobileJoystickLayout.GetCustomControlCenter(control, width, height, dimensions);
			editorControls[control.Id] = new(control.Action, control.TextureName, center, Math.Max(dimensions.X, dimensions.Y) * .5f, control.Id,
				launcher: control.Launcher, dimensions: dimensions, customTexture: control.CustomTexture, name: control.Name);
		}
	}

	private void DrawCustomPreview(SpriteBatch sb, MobileCustomPreset preset, bool togglesOnly = false)
	{
		if (preset == null) return;
		foreach (MobileCustomControl control in preset.Controls) {
			if (!editorControls.TryGetValue(control.Id, out var button)) continue;
			float opacity = MobileJoystickConfig.Instance?.Opacity ?? .78f;
			float radius = button.Radius;
			Vector2 center = button.Center;
			if (quickEditing && (togglesOnly != IsQuickEditButton(button)
				|| page == Page.InterfaceEditor && !MobileJoystickInput.ShowOnInventoryOverlay(button))) continue;
			bool selected = quickEditing ? togglesOnly : touchEditorView == TouchEditorView.Edit && control.Id == selectedControlId;
			bool held = !quickEditing && touchEditorView == TouchEditorView.Overview && PreviewControlHeld(button);
			if (control.Launcher?.Flag("isVisible", true) == false) {
				if (touchEditorView == TouchEditorView.Overview) continue;
				opacity *= .25f;
			}
			Color color = Color.White;
			if (held) opacity = 1f;
			if (control.Kind == MobileCustomControlKind.Button && LauncherControlArtwork.DrawModButton(sb, button, color * opacity, held || selected)) continue;
			if (button.Launcher != null) {
				LauncherControlArtwork.Draw(sb, button, color * opacity, selected);
				continue;
			}
			if (button.ToolbarFace.Width > 0 && button.Appearance == null && MobileHudArtwork.DrawToolbar(sb, button, held || selected)) continue;
			if ((control.Kind == MobileCustomControlKind.Button || control.Kind == MobileCustomControlKind.RadialMenu && !(selected || held))
				&& LauncherControlArtwork.DrawGameButton(sb, button, color * opacity, held || selected)) continue;
			if (!(control.Kind == MobileCustomControlKind.Button && MobileControlArtwork.ShowLockedTarget(control.Action))
				&& CustomControlTextures.Draw(sb, control.CustomTexture, center, new Vector2(radius * 2), LauncherControlArtwork.TextureTint(control.Appearance, color * opacity))) continue;
			if (control.Appearance is { } appearance) {
				if (control.Kind == MobileCustomControlKind.Joystick)
					LauncherControlArtwork.DrawStyledStick(sb, appearance, center, radius, PreviewStickOffset(center, radius), color * opacity, held, control.JoystickRole, control.TextureName);
				else if (!quickEditing && control.Kind == MobileCustomControlKind.RadialMenu && appearance.GameSurface)
					DrawEditorRadialPreview(sb, control, center, radius, selected);
				else LauncherControlArtwork.DrawStyledButton(sb, new(control.Action, control.TextureName, center, radius, control.Id, appearance: appearance, name: control.Name, keyboardKey: control.KeyboardKey), color * opacity, held);
				continue;
			}
			if (control.Kind == MobileCustomControlKind.Joystick) {
                NativeControlTheme.Stick(sb, control.JoystickRole, center, radius,
                    PreviewStickOffset(center, radius), color * opacity, held, selected, control.TextureName);
                continue;
            }
			if (control.Kind == MobileCustomControlKind.RadialMenu && (selected || held)) {
				DrawEditorRadialPreview(sb, control, center, radius, selected);
				continue;
			}
			if (control.Kind == MobileCustomControlKind.RadialMenu && MobileControlArtwork.DrawButton(sb, MobileControlAction.RadialMenu, center, radius, color * opacity, textureName: control.TextureName)) continue;
			if (control.Kind == MobileCustomControlKind.Button && control.Action == MobileControlAction.KeyboardKey) {
				string keyTexture = string.IsNullOrWhiteSpace(control.TextureName) ? MobileJoystickLayout.GetDefaultTexture(control.Action) : control.TextureName;
				DrawControlTexture(sb, keyTexture, center, radius * 2f, color * opacity);
				LauncherControlArtwork.DrawFittedButtonLabel(sb, MobileKeyboardBindings.Label(control.KeyboardKey), center, new Vector2(radius * 2), color * opacity);
				continue;
			}
			if (control.Kind == MobileCustomControlKind.Button && MobileControlArtwork.DrawButton(sb, control.Action, center, radius,
				color * opacity, selected || held, textureName: control.TextureName)) continue;
			string texture = string.IsNullOrWhiteSpace(control.TextureName)
				? MobileJoystickLayout.GetDefaultTexture(control.Kind == MobileCustomControlKind.RadialMenu ? MobileControlAction.RadialMenu : control.Action)
				: control.TextureName;
			if (control.Action == MobileControlAction.AimModeToggle) texture = MobileJoystickInput.AimAndUseMode ? "AimUseMode" : "PhoneInteractGlyph";
			if (control.Action == MobileControlAction.SmartCursor) texture = MobileJoystickInput.SmartCursorEnabled ? "SmartCursorOff" : "SmartCursor";
			if (control.Action is MobileControlAction.Interact or MobileControlAction.UseItem) texture = "ItemButtonFrame";
			DrawControlTexture(sb, texture, center, radius * 2f, color * opacity);
			if (selected || held) DrawSelectedEditorButton(sb, control.Action, center, radius);
			if (control.Action is MobileControlAction.Interact or MobileControlAction.UseItem)
				MobileJoystickSystem.DrawButtonItemIcon(sb, control.Action == MobileControlAction.Interact
					? MobileJoystickInput.GetPriorityRightClickOrHeldItem() : MobileJoystickInput.GetHeldItem(), center, radius * 1.35f, color * opacity);
		}
	}

	private void DrawEditorSprite(SpriteBatch sb, string name, Vector2 center, float size, Color color)
	{
		NativeControlTheme.Legacy(sb, name, center, size, color);
	}

	private bool PreviewControlHeld(MobileControlButton button)
		=> down && !waitForRelease && !editorInputBlocked && !presetPickerOpen
			&& !touchEditorPanel.Contains(pressPosition.ToPoint()) && button.Contains(pressPosition);

	private Vector2 PreviewStickOffset(Vector2 center, float radius)
	{
		if (touchEditorView != TouchEditorView.Overview || !PreviewControlHeld(new(MobileControlAction.Unbound, null, center, radius)) || radius <= 0f) return Vector2.Zero;
		Vector2 offset = (pointer - center) / radius;
		return offset.LengthSquared() > 1f ? Vector2.Normalize(offset) : offset;
	}

	private void DrawSelectedEditorButton(SpriteBatch sb, MobileControlAction action, Vector2 center, float radius)
	{
        MobileControlArtwork.DrawButton(sb, action, center, radius, Color.White, true);
	}

	private static Vector2 EditorRadialDirection(int slot) => slot switch {
		0 => -Vector2.UnitY, 1 => Vector2.UnitX, 2 => Vector2.UnitY, _ => -Vector2.UnitX
	};

	private void DrawEditorRadialPreview(SpriteBatch sb, MobileCustomControl control, Vector2 center, float radius, bool selected)
	{
		var frameColor = Color.White * .8f;
		if (control.Appearance?.GameSurface == true) frameColor = LauncherControlArtwork.ArtworkTint(control.Appearance, frameColor);
		MobileControlArtwork.DrawRadialFrame(sb, center, radius, frameColor);
		for (int slot = 0; slot < 4; slot++) {
			Vector2 position = center + EditorRadialDirection(slot) * radius * 2.05f;
			MobileControlAction action = control.RadialActions[slot];
			if (action == MobileControlAction.KeyboardKey)
				MobileKeyboardBindings.DrawLabel(sb, control.RadialKeyboardKeys.ElementAtOrDefault(slot), position, radius * 1.5f, .65f * layout.Scale, Color.White);
			else if (action == MobileControlAction.ModKeybind) {
				string modKey = control.RadialModKeybinds.ElementAtOrDefault(slot);
				if (!ModKeybindArtwork.DrawRadialIcon(sb, modKey, position, radius, Color.White) && !control.HideModKeybindLabel)
					MobileModKeybinds.DrawLabel(sb, modKey, position, radius * 1.6f, .65f * layout.Scale, Color.White);
			}
			else if (!MobileControlArtwork.DrawActionIcon(sb, action, position, radius, Color.White))
				DrawControlTexture(sb, MobileJoystickLayout.GetDefaultTexture(action), position, radius, Color.White);
			Vector2 numberCenter = center + EditorRadialDirection(slot) * radius * 1.25f;
			if (action != MobileControlAction.ModKeybind || !control.HideModKeybindLabel)
				Label(sb, (slot + 1).ToString(), new Rectangle((int)(numberCenter.X - radius / 2), (int)(numberCenter.Y - radius / 2),
				(int)radius, (int)radius), .6f, true);
			Rectangle hit = new((int)(position.X - radius * .6f), (int)(position.Y - radius * .6f), (int)(radius * 1.2f), (int)(radius * 1.2f));
			if (selected && Hit(hit)) OpenBindingPicker(slot);
		}
	}

	private Rectangle EditorScreenAt(float x, float y, float width, float height)
	{
		return new(touchEditorPanel.X + (int)(x * toolbarPixels), touchEditorPanel.Y + (int)(y * toolbarPixels),
			Math.Max(1, (int)(width * toolbarPixels)), Math.Max(1, (int)(height * toolbarPixels)));
	}

	private MobileCustomControl SelectedCustomControl()
		=> editorDraft?.Controls?.FirstOrDefault(control => control.Id == selectedControlId);

	private Vector2? propertyPosition;

	private static MobileControlAction? DevicePanelAction(MobileCustomControl control)
	{
		if (control.Kind != MobileCustomControlKind.Button) return null;
		var action = EditorBinding(control, -1).Action;
		return action is MobileControlAction.KeyboardPanel or MobileControlAction.MousePanel ? action : null;
	}

	private Rectangle CustomPropertyBounds(MobileCustomControl control) => CustomPropertyBounds(control, out _);

	private Rectangle CustomPropertyBounds(MobileCustomControl control, out float s)
	{
		int rowsHeight = control.Launcher != null ? (control.Launcher.Type == "button" ? 156 : 108)
			: control.Kind == MobileCustomControlKind.RadialMenu ? 284 : 156;
		rowsHeight += 48; // Per-control inventory visibility.
		if (DevicePanelAction(control) is { } device) rowsHeight += device == MobileControlAction.MousePanel ? 192 : 144;
		if (ModNameKey(control) != null) rowsHeight += 48;
		if (ModNameKey(control) != null || control.Kind == MobileCustomControlKind.RadialMenu) rowsHeight += 48;
		const int designWidth = 440;
		int designHeight = rowsHeight + 48;
		int gap = PropertyEdgeGap();
		int availableWidth = Math.Max(1, PlayerInput.RealScreenWidth - 2 * gap);
		int availableHeight = Math.Max(1, PlayerInput.RealScreenHeight - 2 * gap);
		s = Math.Min(layout.Scale, Math.Min(availableWidth / (float)designWidth, availableHeight / (float)designHeight));
		int width = Math.Clamp((int)(designWidth * s), 1, availableWidth);
		int height = Math.Clamp((int)(designHeight * s), 1, availableHeight);
		if (editorSizing) return propertyStartPanel;
		if (!editorControls.TryGetValue(control.Id, out var button)) return Rectangle.Empty;
		float radius = button.Radius * (control.Kind == MobileCustomControlKind.RadialMenu ? 2.8f : 1f);
		Vector2 center = button.Center;
		float cx = center.X;
		float cy = center.Y;
		if (propertyPosition is Vector2 location) {
			int travelX = Math.Max(0, PlayerInput.RealScreenWidth - width - 2 * gap);
			int travelY = Math.Max(0, PlayerInput.RealScreenHeight - height - 2 * gap);
			return new Rectangle(gap + (int)MathF.Round(location.X * travelX), gap + (int)MathF.Round(location.Y * travelY), width, height);
		}
		int left = cx < PlayerInput.RealScreenWidth * .5f ? (int)(cx + radius + gap) : (int)(cx - radius - gap - width);
		left = Math.Clamp(left, gap, Math.Max(gap, PlayerInput.RealScreenWidth - width - gap));
		int top = Math.Clamp((int)(cy - height * .5f), gap, Math.Max(gap, PlayerInput.RealScreenHeight - height - gap));
		return new Rectangle(left, top, width, height);
	}

	private Rectangle PropertyAt(Rectangle panel, float x, float y, float width, float height)
		=> PropertyAt(panel, x, y, width, height, layout.Scale);

	private static Rectangle PropertyAt(Rectangle panel, float x, float y, float width, float height, float scale) => new(
		panel.X + (int)(x * scale), panel.Y + (int)(y * scale),
		Math.Max(1, (int)(width * scale)), Math.Max(1, (int)(height * scale)));

	private int PropertyEdgeGap() => Math.Min(Math.Max(4, (int)(8 * layout.Scale)),
		Math.Max(0, (Math.Min(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight) - 1) / 2));

	private static string JoystickRoleLabel(MobileJoystickRole role) => role switch {
		MobileJoystickRole.Move => T("Move"), MobileJoystickRole.Aim => T("Aim"),
		MobileJoystickRole.Grapple => T("GrappleAim"), _ => T("Unbound") };

	private void DrawCustomProperties(SpriteBatch sb, int width, int height)
	{
		MobileCustomControl control = SelectedCustomControl();
		if (control == null || touchEditorView != TouchEditorView.Edit) return;
		Rectangle panel = CustomPropertyBounds(control, out float propertyScale);
		var normalLayout = layout;
		layout = new MobileMenuLayout(normalLayout, propertyScale);
		try { DrawCustomPropertyPanel(sb, width, height, control, panel); }
		finally { layout = normalLayout; }
	}

	private float DrawPropertyTrack(SpriteBatch sb, Rectangle panel, int y, string key, float value, float min, float max)
	{
		Rectangle track = PropertyAt(panel, 122, y, 214, 32);
		Rectangle rail = new(track.X, track.Center.Y - (int)(7 * layout.Scale), track.Width, (int)(14 * layout.Scale));
		MobileMenuFrame.Draw(sb, Texture("EditorSliderTrack"), rail, Color.White, layout.Scale, 6);
		int w = Math.Max(1, (int)(25 * layout.Scale)), h = Math.Max(1, (int)(32 * layout.Scale));
		float amount = max > min ? Math.Clamp((value - min) / (max - min), 0f, 1f) : 0f;
		Rectangle knob = new(track.X + (int)(amount * track.Width) - w / 2, track.Center.Y - h / 2, w, h);
		if (PropertySliderHeld(key, track, knob)) {
			amount = Math.Clamp((PropertyPointer.X - track.X) / track.Width, 0f, 1f);
			value = MathHelper.Lerp(min, max, amount);
			knob.X = track.X + (int)(amount * track.Width) - w / 2;
			consumed = true;
		}
		sb.Draw(Texture("PlayerSliderKnob"), knob, Color.White);
		return value;
	}

	private int DrawPercentPropertyRow(SpriteBatch sb, Rectangle panel, int y, string key, int value, int min, int max)
	{
		DrawEditorSurface(sb, PropertyAt(panel, 10, y, 420, 42), true);
		int next = (int)MathF.Round(DrawPropertyTrack(sb, panel, y + 5, key, value, min, max));
		Label(sb, T(key), PropertyAt(panel, 10, y, 102, 42), .68f, true);
		Label(sb, $"{next}%", PropertyAt(panel, 350, y, 80, 42), .68f, true);
		if (next != value) propertyValueChanged = true;
		return next;
	}

	private void DrawCustomPropertyPanel(SpriteBatch sb, int width, int height, MobileCustomControl control, Rectangle panel)
	{
		DrawEditorPanel(sb, panel);
		DrawEditorSurface(sb, PropertyAt(panel, 10, 8, 420, 46), true);
		var (value, minimum, maximum) = EditorSizeRange(control, width, height);
		Rectangle doubleSize = PropertyAt(panel, 350, 8, 80, 46);
		DrawEditorSurface(sb, doubleSize, EditorPressed(doubleSize));
		Label(sb, "1× / 2×", doubleSize, .65f, true);
		if (Hit(doubleSize)) {
			float target = Math.Clamp(value < 1.99f ? 2f : 1f, minimum, maximum);
			if (MobileJoystickLayout.IsHotbarButton(editorDraft, control)) {
				PlaceEditorHotbar(MobileJoystickLayout.CreateHotbarLayout(MobileJoystickConfig.Instance, width, height).Center, target, width, height);
			} else control.Size = target;
			ConstrainCustomControl(control, width, height);
			RecordCustomEdit();
		}
		bool wasSizing = editorSizing;
		float size = DrawPropertyTrack(sb, panel, 15, "Size", value, minimum, maximum);
		bool hotbar = MobileJoystickLayout.IsHotbarButton(editorDraft, control);
		if (!wasSizing && editorSizing) editorControlStartCenter = hotbar
			? MobileJoystickLayout.CreateHotbarLayout(MobileJoystickConfig.Instance, width, height).Center : editorControls[control.Id].Center;
		if (Math.Abs(value - size) > .001f) {
			if (hotbar) PlaceEditorHotbar(editorControlStartCenter, size, width, height);
			else {
				control.Size = size;
				MobileJoystickLayout.SetCustomControlCenter(MobileJoystickConfig.Instance, editorDraft, control, width, height, editorControlStartCenter);
			}
			propertyValueChanged = true;
			value = size;
		}
		Label(sb, T("SizeLabel") + $" {value:0.##}×", PropertyAt(panel, 10, 8, 102, 46), .68f, true);

		int rowOffset = 0;
		if (DevicePanelAction(control) is { } device) {
			bool keyboard = device == MobileControlAction.KeyboardPanel;
			string key = keyboard ? "KeyboardPanelSize" : "MousePanelSize";
			float current = InputDeviceHud.GetPanelScale(editorDraft, keyboard);
			DrawEditorSurface(sb, PropertyAt(panel, 10, 58, 420, 42), true);
			float next = DrawPropertyTrack(sb, panel, 63, key, current, minimum, maximum);
			Label(sb, T(key), PropertyAt(panel, 10, 58, 102, 42), .68f, true);
			Label(sb, $"{next:0.##}×", PropertyAt(panel, 350, 58, 80, 42), .68f, true);
			if (Math.Abs(next - current) > .001f) {
				if (keyboard) editorDraft.KeyboardPanelScale = next;
				else editorDraft.MousePanelScale = next;
				propertyValueChanged = true;
			}
			if (keyboard) {
				editorDraft.KeyboardPanelOpacity = DrawPercentPropertyRow(sb, panel, 106, "KeyboardPanelOpacity", editorDraft.KeyboardPanelOpacity, 0, 100);
			} else {
				editorDraft.MousePanelSensitivity = DrawPercentPropertyRow(sb, panel, 106, "MousePanelSensitivity", editorDraft.MousePanelSensitivity, 1, 200);
				rowOffset += 48;
				editorDraft.MousePanelOpacity = DrawPercentPropertyRow(sb, panel, 106 + rowOffset, "MousePanelOpacity", editorDraft.MousePanelOpacity, 0, 100);
			}
			var panelColor = editorDraft.GetPanelColor(keyboard);
			int colorY = 154 + rowOffset;
			Rectangle colorRow = PropertyAt(panel, 10, colorY, 420, 42);
			DrawPropertyRow(sb, panel, colorY, 42, T(keyboard ? "KeyboardPanelColor" : "MousePanelColor"));
			Label(sb, PanelColorLabel(panelColor), PropertyAt(panel, 212, colorY, 160, 42), .68f, right: true);
			DrawEditorDropdownArrow(sb, colorRow);
			if (Hit(colorRow)) touchEditorView = TouchEditorView.PanelColorPicker;
			rowOffset += 144;
		}
		string modKey = ModNameKey(control);
		if (modKey != null) {
			DrawModNameRow(sb, control, modKey, panel);
			rowOffset += 48;
		}
		if (modKey != null || control.Kind == MobileCustomControlKind.RadialMenu) {
			bool hide = DrawCustomToggleRow(sb, panel, 58 + rowOffset, "HideModKeybindLabel", "Settings", control.HideModKeybindLabel);
			if (hide != control.HideModKeybindLabel) { control.HideModKeybindLabel = hide; RecordCustomEdit(); }
			rowOffset += 48;
		}
		bool showInInventory = MobileJoystickInput.InventoryVisibilitySetting(control);
		bool show = DrawCustomToggleRow(sb, panel, 58 + rowOffset, "ShowInInventory", "BackpackIcon", showInInventory);
		if (show != showInInventory) {
			control.ShowInInventory = show;
			RecordCustomEdit();
		}

		int firstRow = 106 + rowOffset, secondRow = 154 + rowOffset;
		if (control.Launcher != null) {
			int deleteY = firstRow;
			if (control.Launcher.Type == "button") {
				var (action, key) = EditorBinding(control, -1);
				Rectangle binding = PropertyAt(panel, 10, firstRow, 420, 42);
				string label = action == MobileControlAction.LauncherControl ? key : CustomBindingLabel(action, key, key, control.AdditionalModKeybinds);
				DrawPropertyActionRow(sb, binding, label, action);
				if (Hit(binding)) OpenBindingPicker(-1);
				deleteY = secondRow;
			}
			DrawCustomDeleteRow(sb, panel, deleteY, 42);
		}
		else if (control.Kind == MobileCustomControlKind.Button) {
			Rectangle action = PropertyAt(panel, 10, firstRow, 420, 42);
			DrawPropertyActionRow(sb, action, CustomBindingLabel(control.Action, control.ModKeybind, control.KeyboardKey, control.AdditionalModKeybinds), control.Action);
			if (Hit(action)) OpenBindingPicker(-1);
			DrawCustomDeleteRow(sb, panel, secondRow, 42);
		}
		else if (control.Kind == MobileCustomControlKind.Joystick) {
			Rectangle role = PropertyAt(panel, 10, firstRow, 420, 42);
			DrawPropertyRow(sb, panel, firstRow, 42, T("JoystickRole"));
			Label(sb, JoystickRoleLabel(control.JoystickRole),
				PropertyAt(panel, 260, firstRow, 158, 42), .7f, true, Color.White);
			if (Hit(role)) {
				bool usesDefaultKnob = NativeControlTheme.UsesDefaultKnob(control.JoystickRole, control.TextureName);
				control.JoystickRole = (MobileJoystickRole)(((int)control.JoystickRole + 1) % Enum.GetValues<MobileJoystickRole>().Length);
				if (usesDefaultKnob)
					control.TextureName = control.JoystickRole == MobileJoystickRole.Move ? "JoystickKnob" : "AttackAimUse";
				RecordCustomEdit();
			}
			DrawCustomDeleteRow(sb, panel, secondRow, 42);
		}
		else {
			for (int i = 0; i < 4; i++) {
				Rectangle action = PropertyAt(panel, 10, firstRow + i * 42, 420, 38);
				MobileControlAction bound = control.RadialActions != null && i < control.RadialActions.Count ? control.RadialActions[i] : MobileControlAction.Unbound;
				DrawPropertyActionRow(sb, action, CustomBindingLabel(bound, control.RadialModKeybinds.ElementAtOrDefault(i), control.RadialKeyboardKeys.ElementAtOrDefault(i), control.AdditionalKeys(i)), bound, i + 1);
				if (Hit(action)) OpenBindingPicker(i);
			}
			int deleteY = firstRow + 176;
			if (ImproveGameKeybinds.CanApplyImproveGameRadial(control)) {
				Rectangle preset = PropertyAt(panel, 206, deleteY, 224, 42);
				DrawEditorSurface(sb, preset);
				Label(sb, T("ImproveGamePreset"), preset, .68f, true);
				if (Hit(preset)) {
					ImproveGameKeybinds.ApplyImproveGameRadial(control);
					RecordCustomEdit();
				}
				DrawCustomDeleteRow(sb, panel, deleteY, 42, 190);
			}
			else DrawCustomDeleteRow(sb, panel, deleteY, 42);
		}
		var more = new Rectangle(panel.X + (int)(10 * layout.Scale), panel.Bottom - (int)(50 * layout.Scale),
		    (int)(420 * layout.Scale), (int)(42 * layout.Scale));
		var neighbor = FindMergeableButton(control, width, height);
		if (neighbor != null) {
			more.Width = (int)(204 * layout.Scale);
			var merge = PropertyAt(panel, 222, (panel.Height / layout.Scale) - 50, 208, 42);
			DrawEditorSurface(sb, merge);
			Label(sb, T("MergeDoubleSize"), merge, .68f, true);
			if (Hit(merge)) {
				control.Size = Math.Min(MobileCustomControls.MaximumSize, control.Size * 2);
				editorDraft.Controls.Remove(neighbor);
				ConstrainCustomControl(control, width, height);
				RecordCustomEdit();
			}
		}
		DrawEditorSurface(sb, more);
		Label(sb, T("MoreControlProperties"), more, .7f, true);
		if (Hit(more)) {
			Vector2 center = MobileJoystickLayout.GetCustomControlCenter(control, width, height, EditorDimensions(control, width, height));
			detailPosition = new Vector2(center.X < width * .5f ? 1f : 0f, 1f);
			propertyPage = propertyVertex = 0;
			modIconChoices = null;
			touchEditorView = TouchEditorView.Properties;
		}

	}

	private MobileCustomControl FindMergeableButton(MobileCustomControl control, int width, int height)
	{
		if (control.Kind != MobileCustomControlKind.Button) return null;
		var binding = EditorBinding(control, -1);
		if (binding.Action == MobileControlAction.Unbound) return null;
		(Vector2 Center, Vector2 HalfSize) Bounds(MobileCustomControl button) {
			var size = EditorDimensions(button, width, height);
			return (MobileJoystickLayout.GetCustomControlCenter(button, width, height, size), size * .5f);
		}
		var selected = Bounds(control);
		foreach (var other in editorDraft.Controls) {
			if (other == control || other.Kind != MobileCustomControlKind.Button || EditorBinding(other, -1) != binding
				|| !(control.AdditionalKeys(-1) ?? new()).SequenceEqual(other.AdditionalKeys(-1) ?? new())
				|| control.ShowInInventory != other.ShowInInventory
				|| binding.Action == MobileControlAction.ModKeybind && !(control.AdditionalModKeybinds ?? new()).ToHashSet().SetEquals(other.AdditionalModKeybinds ?? new())
				|| (control.Launcher?.Flag("isToggle") == true) != (other.Launcher?.Flag("isToggle") == true)) continue;
			var candidate = Bounds(other);
			var range = selected.HalfSize + candidate.HalfSize;
			if (Math.Abs(selected.Center.X - candidate.Center.X) <= range.X && Math.Abs(selected.Center.Y - candidate.Center.Y) <= range.Y) return other;
		}
		return null;
	}

	private bool DrawCustomToggleRow(SpriteBatch sb, Rectangle panel, int y, string label, string glyph, bool enabled)
	{
		Rectangle row = PropertyAt(panel, 10, y, 420, 42);
		DrawEditorSurface(sb, row, true);
		NativeControlTheme.Glyph(sb, glyph, new Vector2(row.X + 24 * layout.Scale, row.Center.Y), 28 * layout.Scale, Color.White);
		Label(sb, T(label), PropertyAt(panel, 54, y, 220, 42), .68f);
		MobileMenuFrame.ToggleBounds(row, layout.Scale, out Rectangle off, out Rectangle on);
		MobileMenuFrame.Draw(sb, Texture("EditorButton"), new Rectangle(off.X, off.Y, off.Width + on.Width, off.Height), Color.White, layout.Scale, 8);
		MobileMenuFrame.Draw(sb, Texture(enabled ? "ToggleOn" : "ToggleOff"), enabled ? on : off, Color.White, layout.Scale, 8);
		Label(sb, T("Off"), off, .65f, true, enabled ? Color.Gray : Color.White);
		Label(sb, T("On"), on, .65f, true, enabled ? Color.White : Color.Gray);
		if (Hit(off)) return false;
		if (Hit(on)) return true;
		return enabled;
	}

	private void DrawPropertyRow(SpriteBatch sb, Rectangle panel, int y, int height, string text)
	{
		Rectangle row = PropertyAt(panel, 10, y, 420, height);
		DrawEditorSurface(sb, row, true);
		Label(sb, text, PropertyAt(panel, 22, y, 180, height), .68f, false);
	}

	private void DrawPropertyActionRow(SpriteBatch sb, Rectangle row, string text, MobileControlAction action, int slot = -1)
	{
		DrawEditorSurface(sb, row, true);
		Texture2D icon = action == MobileControlAction.Unbound ? Texture("EditorUnbound") : ControlTexture(MobileJoystickLayout.GetDefaultTexture(action));
		if (!MobileControlArtwork.DrawActionIcon(sb, action, new Vector2(row.X + 24 * layout.Scale, row.Center.Y), 28 * layout.Scale, Color.White) && icon != null) {
			int size = Math.Max(18, (int)(28 * layout.Scale));
			sb.Draw(icon, new Rectangle(row.X + (int)(10 * layout.Scale), row.Center.Y - size / 2, size, size), Color.White);
		}
		if (slot >= 0) Label(sb, slot.ToString(), new Rectangle(row.X + (int)(48 * layout.Scale), row.Y, (int)(40 * layout.Scale), row.Height), .66f);
		int inset = slot >= 0 ? 88 : 44;
		Label(sb, text, new Rectangle(row.X + (int)(inset * layout.Scale), row.Y, row.Width - (int)((inset + 56) * layout.Scale), row.Height), .66f, right: true);
		DrawEditorDropdownArrow(sb, row);
	}

	private void DrawCustomDeleteRow(SpriteBatch sb, Rectangle panel, int y, int height, int width = 420)
	{
		Rectangle row = PropertyAt(panel, 10, y, width, height);
		DrawEditorSurface(sb, row, true);
		int size = Math.Max(20, (int)(28 * layout.Scale));
		NativeControlTheme.Glyph(sb, "Trash", new Vector2(row.X + 14 * layout.Scale + size / 2f, row.Center.Y), size, Color.White);
		Label(sb, T("DeleteControl"), new Rectangle(row.X + (int)(48 * layout.Scale), row.Y, row.Width - (int)(58 * layout.Scale), row.Height), .68f, true);
		if (Hit(row)) DeleteSelectedControl();
	}

	private (float Value, float Minimum, float Maximum) EditorSizeRange(MobileCustomControl control, int width, int height)
	{
		if (!MobileJoystickLayout.IsHotbarButton(editorDraft, control))
			return (control.Size, MobileCustomControls.MinimumSize, MobileCustomControls.MaximumSize);
		var config = MobileJoystickConfig.Instance;
		var group = MobileJoystickLayout.CreateHotbarLayout(config, width, height, false).Bounds;
		float maximum = MobileInterfaceLayoutProfile.MaximumScaleFor(group, new Rectangle(0, 0, width, height));
		return (Math.Min(maximum, editorHotbarProfile.Get(MobileInterfaceRegion.Hotbar).Scale), .5f, maximum);
	}

	private void PlaceEditorHotbar(Vector2 center, float scale, int width, int height)
	{
		var config = MobileJoystickConfig.Instance;
		var group = MobileJoystickLayout.CreateHotbarLayout(config, width, height, false).Bounds;
		var viewport = new Rectangle(0, 0, width, height);
		var entry = new MobileInterfaceRegionLayout { CenterX = center.X / width, CenterY = center.Y / height, Scale = scale };
		var placement = MobileInterfaceLayoutProfile.Placement(entry, group, viewport, viewport);
		entry.CenterX = placement.Center.X / width;
		entry.CenterY = placement.Center.Y / height;
		entry.Scale = placement.Scale;
		editorHotbarProfile.Set(MobileInterfaceRegion.Hotbar, entry);
	}

	private void UpdateCustomEditorGestures(int width, int height)
	{
		bool basicProperties = touchEditorView == TouchEditorView.Edit;
		if ((!basicProperties && touchEditorView != TouchEditorView.Properties) || editorDraft == null) return;
		MobileCustomControl selected = SelectedCustomControl();
		if (!quickEditing && basicProperties && selected != null && editorControls.TryGetValue(selected.Id, out var selectedButton)) {
			if (selected.Launcher == null && selected.Kind == MobileCustomControlKind.RadialMenu && pressed && !editorInputBlocked) {
				float radius = selectedButton.Radius;
				Vector2 center = selectedButton.Center;
				for (int slot = 0; slot < 4; slot++) {
					if (Vector2.DistanceSquared(pressPosition, center + EditorRadialDirection(slot) * radius * 2.05f) <= radius * radius * .36f) {
						consumed = true;
						return;
					}
				}
			}
		}

		Rectangle addPanel = EditorScreenAt(-86, 184, 708, 60);
		if (pressed && !consumed && !editorInputBlocked && (quickEditing || !touchEditorPanel.Contains(pressPosition.ToPoint())
			&& !addPanel.Contains(pressPosition.ToPoint()) && (!basicProperties || selected == null || !CustomPropertyBounds(selected).Contains(pressPosition.ToPoint())))) {
			MobileCustomControl hit = FindCustomControlAt(pressPosition);
			if (hit == null && touchHotbarDrawn && addControlKind == null) {
				var hotbar = MobileJoystickLayout.CreateHotbarLayout(MobileJoystickConfig.Instance, width, height);
				for (int slot = 0; slot < MobileHotbarLayout.SlotCount; slot++) {
					if (!hotbar.GetSlot(slot).Contains(pressPosition.ToPoint())) continue;
					hit = editorDraft.Controls.Find(control => MobileJoystickLayout.IsHotbarButton(editorDraft, control));
					break;
				}
			}
			if (hit != null) {
				addControlKind = null;
				if (DevicePanelAction(hit).HasValue) propertyPosition = null;
				selectedControlId = hit.Id;
				Vector2 center = MobileJoystickLayout.IsHotbarButton(editorDraft, hit)
					? MobileJoystickLayout.CreateHotbarLayout(MobileJoystickConfig.Instance, width, height).Center
					: editorControls[hit.Id].Center;
				BeginEditorGesture(center, false);
				consumed = true;
			}
			else {
				MobileCustomControl added = CreateEditorControl();
				selectedControlId = null;
				if (added != null) {
					addControlKind = null;
					editorDraft.Controls.Add(added);
					selectedControlId = added.Id;
					BeginEditorGesture(pressPosition, true);
					consumed = true;
				}
			}
		}

		if (!editorDragging) return;
		MobileCustomControl moving = SelectedCustomControl();
		if (moving == null) { editorDragging = editorGestureChanged = false; return; }
		if (down || released) {
			Vector2 delta = (released ? clickReleasePosition : pointer) - editorGestureStart;
			if (editorGestureChanged || delta.LengthSquared() > 16f * layout.Scale * layout.Scale) {
				Vector2 center = editorControlStartCenter + delta;
				if (MobileJoystickLayout.IsHotbarButton(editorDraft, moving))
					PlaceEditorHotbar(center, EditorSizeRange(moving, width, height).Value, width, height);
				else {
					var config = MobileJoystickConfig.Instance;
					var dimensions = EditorDimensions(moving, width, height);
					if (config.EditorSnap) center = SnapControl(moving, center, dimensions, width, height);
					MobileJoystickLayout.SetCustomControlCenter(config, editorDraft, moving, width, height, center);
					// Only toolbar joins and newly created controls need another layout pass.
					if (!editorControls.TryGetValue(moving.Id, out var current) || current.ToolbarFace.Width > 0)
						editorLayoutChanged = true;
					else editorControls[moving.Id] = current with {
						Center = MobileJoystickLayout.GetCustomControlCenter(moving, width, height, dimensions)
					};
				}
				editorGestureChanged = true;
			}
			consumed = true;
		}
		if (released || !down) {
			if (editorGestureChanged) RecordCustomEdit();
			editorDragging = editorGestureChanged = false;
		}
	}

	private Vector2 SnapControl(MobileCustomControl moving, Vector2 center, Vector2 dimensions, int width, int height)
	{
		var half = MobileControlViewport.RotatedSize(dimensions, moving.Launcher?.Number("rotation") ?? 0) * .5f;
		float range = Math.Clamp(5f * layout.Scale, 3f, 14f);
		snapX.Begin(center.X, half.X, width, range);
		snapY.Begin(center.Y, half.Y, height, range);
		foreach (var other in editorControls.Values) {
			if (other.Id == moving.Id || other.Launcher?.Flag("isVisible", true) == false) continue;
			var size = other.Launcher == null ? new Vector2(other.Radius * 2) :
				MobileControlViewport.RotatedSize(other.Dimensions, other.Launcher.Number("rotation"));
			var span = size * .5f + half;
			snapX.Align(other.Center.X, size.X * .5f, Math.Abs(center.Y - other.Center.Y) <= span.Y + range);
			snapY.Align(other.Center.Y, size.Y * .5f, Math.Abs(center.X - other.Center.X) <= span.X + range);
		}
		return new Vector2(snapX.Position, snapY.Position);
	}

	private void DrawSnapGuides(SpriteBatch sb, int width, int height)
	{
		if (!editorDragging || !editorGestureChanged || !MobileJoystickConfig.Instance.EditorSnap) return;
		int stroke = Math.Max(1, (int)MathF.Round(layout.Scale));
		Color tint = new Color(111, 234, 255) * .75f;
		if (snapX.Guide is float x) sb.Draw(TextureAssets.MagicPixel.Value,
			new Rectangle(Math.Clamp((int)MathF.Round(x), 0, width - stroke), 0, stroke, height), tint);
		if (snapY.Guide is float y) sb.Draw(TextureAssets.MagicPixel.Value,
			new Rectangle(0, Math.Clamp((int)MathF.Round(y), 0, height - stroke), width, stroke), tint);
	}

	private MobileCustomControl FindCustomControlAt(Vector2 position)
	{
		for (int i = editorDraft.Controls.Count - 1; i >= 0; i--) {
			MobileCustomControl control = editorDraft.Controls[i];
			if (editorControls.TryGetValue(control.Id, out var button) && button.Contains(position)) return control;
		}
		return null;
	}

	private MobileCustomControl CreateEditorControl()
	{
		if (addControlKind is not { } kind) return null;
		MobileCustomControl control = new() {
			Id = "control-" + Guid.NewGuid().ToString("N"),
			Kind = kind,
			Action = MobileControlAction.Unbound,
			TextureName = addControlKind == MobileCustomControlKind.RadialMenu ? "DirectionalArrowsOriginal" : "ItemButtonFrame",
			Size = 1f,
			Multitouch = true
		};
		if (kind == MobileCustomControlKind.Touchpad) {
			control.Action = MobileControlAction.LauncherControl;
			control.Launcher = new() { Data = MobileLauncherControl.Defaults("touchpad") };
			control.Launcher.Data["name"] = T("Touchpad");
		}
		if (addControlKind == MobileCustomControlKind.Joystick) {
			HashSet<MobileJoystickRole> roles = editorDraft.Controls
				.Where(existing => existing.Kind == MobileCustomControlKind.Joystick)
				.Select(existing => existing.JoystickRole).ToHashSet();
			control.JoystickRole = Enum.GetValues<MobileJoystickRole>().FirstOrDefault(role => !roles.Contains(role), MobileJoystickRole.Unbound);
			control.TextureName = control.JoystickRole == MobileJoystickRole.Move ? "JoystickKnob" : "AttackAimUse";
		}
		if (addControlKind == MobileCustomControlKind.RadialMenu)
			control.RadialActions = Enumerable.Repeat(MobileControlAction.Unbound, 4).ToList();
		return control;
	}

	private void BeginEditorGesture(Vector2 center, bool added)
	{
		snapX = snapY = default;
		editorGestureStart = pressPosition;
		editorControlStartCenter = center;
		editorGestureChanged = added;
		editorDragging = true;
	}

	private void RecordCustomEdit()
	{
		if (editorDraft == null || editorHistory == null) return;
		MobileCustomControls.Validate(editorDraft);
		editorHistory.Record(editorDraft, pendingPresetCopies, editorHotbarProfile);
	}

	private void RestoreCustomDefaults()
	{
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		if (config == null || editorDraft == null) return;
		string presetName = editorDraft.Name;
		if (editingBuiltIn is { } mode) {
			var defaults = config.ForDefaultLayout();
			defaults.ControlLayout = mode;
			editorDraft = MobileCustomControls.Snapshot(defaults, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		} else editorDraft = MobileCustomControls.CreateDefaults(config)[selectedCustomPreset];
		editorDraft.Name = presetName;
		editorHotbarProfile.Reset(MobileInterfaceRegion.Hotbar);
		selectedControlId = null;
		selectedRadialSlot = -1;
		addControlKind = null;
		RecordCustomEdit();
	}

	private void RestoreEditorHistory(MobileCustomPreset restored)
	{
		editorDraft = restored;
		editorHotbarProfile = editorHistory.CurrentHotbarProfile;
		pendingPresetCopies.Clear();
		foreach (KeyValuePair<int, MobileCustomPreset> pair in editorHistory.CurrentCopies) pendingPresetCopies[pair.Key] = pair.Value;
		if (SelectedCustomControl() == null) selectedControlId = null;
	}

	private void DeleteSelectedControl()
	{
		MobileCustomControl selected = SelectedCustomControl();
		if (selected == null) return;
		editorDraft.Controls.Remove(selected);
		selectedControlId = null;
		RecordCustomEdit();
	}

	private static (MobileControlAction Action, string Key) EditorBinding(MobileCustomControl control, int slot)
	{
		if (control.Launcher != null) {
			var data = control.Launcher.Data;
			string code = slot < 0 ? control.Launcher.String("keycode", "UNKNOWN")
				: control.Launcher.Type == "joystick" ? data["joystickKeys"]?.ElementAtOrDefault(slot)?.ToString()
				: data["sectors"]?.ElementAtOrDefault(slot)?["keycode"]?.ToString();
			code ??= "UNKNOWN";
			if (code.StartsWith("ACTION_", StringComparison.Ordinal) && Enum.TryParse(code[7..], out MobileControlAction bound)) return (bound, "");
			if (MobileModKeybinds.IsModTrigger(code)) return (MobileControlAction.ModKeybind, code[8..]);
			if (code.StartsWith(MobileKeyboardBindings.LauncherPrefix, StringComparison.Ordinal)) return (MobileControlAction.KeyboardKey, code[MobileKeyboardBindings.LauncherPrefix.Length..]);
			if (code.StartsWith("KEYBOARD_", StringComparison.Ordinal) && LauncherControlBindings.InputName(code) is string name) return (MobileControlAction.KeyboardKey, name);
			return code == "UNKNOWN" ? (MobileControlAction.Unbound, "") : (MobileControlAction.LauncherControl, code);
		}
		MobileControlAction action = slot < 0 ? control.Action : control.RadialActions[slot];
		return (action, action switch {
			MobileControlAction.KeyboardKey => slot < 0 ? control.KeyboardKey : control.RadialKeyboardKeys.ElementAtOrDefault(slot),
			MobileControlAction.ModKeybind => slot < 0 ? control.ModKeybind : control.RadialModKeybinds.ElementAtOrDefault(slot),
			_ => ""
		});
	}

	private static List<List<BindingCell>> GroupBindingPages(IEnumerable<string> keys, Func<string, string> displayName)
	{
		var pages = new List<List<BindingCell>> { new() };
		int row = 0;
		var groups = keys.Where(key => !string.IsNullOrEmpty(key)).Distinct(StringComparer.Ordinal)
			.OrderBy(key => key, StringComparer.Ordinal).GroupBy(key => key.Split('/', 2)[0], StringComparer.Ordinal);
		foreach (var group in groups) {
			string heading = displayName(group.Key);
			using var entries = group.GetEnumerator();
			bool hasKey = entries.MoveNext();
			while (hasKey) {
				// Keep the heading and its first row together, including on continuation pages.
				if (BindingRows - row < 2) { pages.Add(new()); row = 0; }
				var page = pages[^1];
				page.Add(new(row++, 0, null, heading));
				while (hasKey && row < BindingRows) {
					for (int column = 0; column < 2 && hasKey; column++) {
						page.Add(new(row, column, entries.Current, null));
						hasKey = entries.MoveNext();
					}
					row++;
				}
			}
		}
		return pages;
	}

	private List<List<BindingCell>> ModBindingPages => modBindingPages ??= GroupBindingPages(
		MobileModKeybinds.Registered.Concat(selectedModKeys), name => ModLoader.TryGetMod(name, out var mod) ? ModDisplayName(mod) : name);

	private void OpenBindingPicker(int radialSlot)
	{
		selectedRadialSlot = radialSlot;
		modBindingPages = null;
		bindingCategory = BindingCategory.Basic;
		bindingPage = 0;
		selectedModKeys.Clear();
		if (SelectedCustomControl() is { } selected) {
			var (action, key) = selected.Launcher == null && selected.Kind == MobileCustomControlKind.Joystick && radialSlot >= 0
				? (MobileControlAction.Unbound, "") : EditorBinding(selected, radialSlot);
			if (action == MobileControlAction.KeyboardKey) {
				bindingCategory = BindingCategory.Keyboard;
				bindingPage = Math.Max(0, Array.IndexOf(MobileKeyboardBindings.Names, key)) / BindingsPerPage;
			}
			else if (action == MobileControlAction.ModKeybind) {
				bindingCategory = BindingCategory.Mod;
				if (!string.IsNullOrEmpty(key)) selectedModKeys.Add(key);
				if (selected.AdditionalKeys(radialSlot) is { } additional) selectedModKeys.AddRange(additional);
				bindingPage = Math.Max(0, ModBindingPages.FindIndex(page => page.Any(cell => cell.Key != null && cell.Key == key)));
			}
			else bindingPage = Math.Max(0, Array.IndexOf(BindingActions, action)) / BindingsPerPage;
		}
		pickerReturnView = touchEditorView;
		touchEditorView = TouchEditorView.ActionPicker;
	}

	private void SetCustomBinding(MobileControlAction action, string key)
	{
		MobileCustomControl selected = SelectedCustomControl();
		if (selected == null) return;
		if (selected.Kind == MobileCustomControlKind.Joystick && selectedRadialSlot >= 0) {
			var launch = EditableLauncher(selected, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
			launch.Data["mode"] = "KEYBOARD";
			if (launch.Data["joystickKeys"] is not JArray { Count: 4 })
				launch.Data["joystickKeys"] = MobileLauncherControl.Defaults("joystick")["joystickKeys"];
		}
		if (selectedRadialSlot < 0 && EditorBinding(selected, -1) != (action, key))
			selected.ModIconItem = string.Empty;
		selected.SetAdditionalKeys(selectedRadialSlot, action == MobileControlAction.ModKeybind ? selectedModKeys.Skip(1).ToList() : new());
		if (selected.Launcher != null) {
			var data = selected.Launcher.Data;
			string code = PropertyKey(action, key);
			if (selectedRadialSlot >= 0 && selected.Launcher.Type == "joystick")
				data["joystickKeys"][selectedRadialSlot] = code;
			else if (selectedRadialSlot >= 0 && selected.Launcher.Type == "radialmenu")
				data["sectors"][selectedRadialSlot]["keycode"] = code;
			else {
				bool native = code.StartsWith("ACTION_", StringComparison.Ordinal) && !selected.Launcher.Flag("isToggle");
				selected.Action = native ? action : MobileControlAction.LauncherControl;
				data["nativeButton"] = native;
				data["keycode"] = code;
			}
		}
		else if (selectedRadialSlot >= 0) {
			selected.RadialActions ??= new List<MobileControlAction>();
			while (selected.RadialActions.Count < 4) selected.RadialActions.Add(MobileControlAction.Unbound);
			selected.RadialActions[selectedRadialSlot] = action;
			selected.RadialModKeybinds ??= new();
			while (selected.RadialModKeybinds.Count < 4) selected.RadialModKeybinds.Add(string.Empty);
			selected.RadialModKeybinds[selectedRadialSlot] = action == MobileControlAction.ModKeybind ? key : string.Empty;
			selected.RadialKeyboardKeys ??= new();
			while (selected.RadialKeyboardKeys.Count < 4) selected.RadialKeyboardKeys.Add(string.Empty);
			selected.RadialKeyboardKeys[selectedRadialSlot] = action == MobileControlAction.KeyboardKey ? key : string.Empty;
		}
		else {
			if (selected.Action != action) selected.TextureName = MobileJoystickLayout.GetDefaultTexture(action);
			selected.Action = action;
			selected.ModKeybind = action == MobileControlAction.ModKeybind ? key : string.Empty;
			selected.KeyboardKey = action == MobileControlAction.KeyboardKey ? key : string.Empty;
		}
		RecordCustomEdit();
		selectedRadialSlot = -1;
		touchEditorView = pickerReturnView;
	}

	private static string CustomBindingLabel(MobileControlAction action, string modKey, string keyboardKey, IReadOnlyList<string> additional = null) => action switch {
		MobileControlAction.KeyboardKey => MobileKeyboardBindings.Label(keyboardKey),
		MobileControlAction.ModKeybind => MobileModKeybinds.Label(modKey) + (additional is { Count: > 0 } ? " +" + additional.Count : ""),
		MobileControlAction.Unbound => T("Unbound"),
		_ => ActionLabel(action)
	};

	private void DrawActionPicker(SpriteBatch sb, int width, int height)
	{
		Rectangle panel = new((width - (int)(590 * layout.Scale)) / 2, (height - (int)(450 * layout.Scale)) / 2,
			(int)(590 * layout.Scale), (int)(450 * layout.Scale));
		sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(0, 0, width, height), Color.Black * .28f);
		DrawEditorPanel(sb, panel);
		Label(sb, T("ChooseAction"), PropertyAt(panel, 8, 4, 574, 38), .82f, true, display: true);
		DrawBindingCategory(sb, panel, BindingCategory.Basic, "BasicActions");
		DrawBindingCategory(sb, panel, BindingCategory.Mod, "ModKeybinds");
		DrawBindingCategory(sb, panel, BindingCategory.Keyboard, "FullKeyboard");
		var modPages = bindingCategory == BindingCategory.Mod ? ModBindingPages : null;
		string[] keys = bindingCategory == BindingCategory.Keyboard ? MobileKeyboardBindings.Names : Array.Empty<string>();
		// The last action needs its own button so it remains tappable while editing.
		int total = bindingCategory == BindingCategory.Basic ? BindingActions.Length - (selectedRadialSlot >= 0 ? 1 : 0) : keys.Length;
		int pages = modPages?.Count ?? Math.Max(1, (total + BindingsPerPage - 1) / BindingsPerPage);
		if (released && !consumed && pages > 1 && panel.Contains(clickPressPosition.ToPoint())) {
			Vector2 swipe = clickReleasePosition - clickPressPosition;
			if (Math.Abs(swipe.Y) > 32 * layout.Scale && Math.Abs(swipe.Y) > Math.Abs(swipe.X)) {
				bindingPage += swipe.Y > 0 ? 1 : -1;
				consumed = true;
			}
		}
		bindingPage = Math.Clamp(bindingPage, 0, pages - 1);
		const int gridWidth = 566, columnGap = 7;
		int offset = bindingPage * BindingsPerPage;
		var cells = modPages?[bindingPage];
		int count = cells?.Count ?? Math.Min(BindingsPerPage, total - offset);
		if (bindingCategory == BindingCategory.Mod && count == 0) Label(sb, T("NoModKeybindsAreLoaded"), PropertyAt(panel, 10, 110, 570, 60), .75f, true);
		MobileCustomControl selected = SelectedCustomControl();
		if (selected == null) return;
		var (selectedAction, selectedKey) = EditorBinding(selected, selectedRadialSlot);
		int columns = BindingColumns;
		float columnStep = (gridWidth + columnGap) / (float)columns;
		for (int i = 0; i < count; i++) {
			int row = cells?[i].Row ?? i / columns;
			int column = cells?[i].Column ?? i % columns;
			if (cells?[i].Heading is string heading) {
				Label(sb, heading, PropertyAt(panel, 8, 83 + row * 40, gridWidth, 36), .73f, true, Color.Gold);
				continue;
			}
			Rectangle option = PropertyAt(panel, 8 + column * columnStep, 83 + row * 40, columnStep - columnGap, 36);
			MobileControlAction action = bindingCategory switch {
				BindingCategory.Mod => MobileControlAction.ModKeybind,
				BindingCategory.Keyboard => MobileControlAction.KeyboardKey,
				_ => BindingActions[offset + i]
			};
			string key = cells?[i].Key ?? (bindingCategory == BindingCategory.Keyboard ? keys[offset + i] : string.Empty);
			bool active = action == MobileControlAction.ModKeybind ? selectedModKeys.Contains(key) : selectedAction == action && key == selectedKey;
			string material = action is MobileControlAction.Grapple or MobileControlAction.QuickMount ? "EditorActionGreen"
				: action == MobileControlAction.Unbound ? "EditorActionUnbound"
				: column == 0 ? "EditorSelected" : "EditorActionTeal";
			MobileMenuFrame.Draw(sb, Texture(active || EditorPressed(option) ? "EditorPressed" : material), option, Color.White, layout.Scale, 8,
				new Color(185, 185, 215));
			if (action == MobileControlAction.KeyboardKey) Label(sb, MobileKeyboardBindings.Label(key), option, .67f, true);
			else {
				Texture2D icon = ControlTexture(MobileJoystickLayout.GetDefaultTexture(action));
				if (!MobileControlArtwork.DrawActionIcon(sb, action, new Vector2(option.X + 20 * layout.Scale, option.Center.Y), 27 * layout.Scale, Color.White) && icon != null) {
					int size = Math.Max(17, (int)(27 * layout.Scale));
					sb.Draw(icon, new Rectangle(option.X + (int)(7 * layout.Scale), option.Center.Y - size / 2, size, size), Color.White);
				}
				Label(sb, action == MobileControlAction.ModKeybind ? MobileModKeybinds.FunctionName(key) : ActionLabel(action),
					new Rectangle(option.X + (int)(38 * layout.Scale), option.Y, option.Width - (int)(48 * layout.Scale), option.Height), .64f, right: true);
			}
			if (Hit(option)) {
				if (action == MobileControlAction.ModKeybind) {
					if (!selectedModKeys.Remove(key)) selectedModKeys.Add(key);
				} else SetCustomBinding(action, key);
				return;
			}
		}
		if (bindingCategory == BindingCategory.Mod) {
			Rectangle apply = PropertyAt(panel, 142, 405, 120, 34);
			DrawEditorSurface(sb, apply, EditorPressed(apply));
			Label(sb, T("Apply") + " (" + selectedModKeys.Count + ")", apply, .68f, true);
			if (Hit(apply)) {
				SetCustomBinding(selectedModKeys.Count == 0 ? MobileControlAction.Unbound : MobileControlAction.ModKeybind,
					selectedModKeys.FirstOrDefault() ?? string.Empty);
				return;
			}
		}
		if (pages > 1) {
			Rectangle previous = PropertyAt(panel, 268, 405, 84, 34), next = PropertyAt(panel, 498, 405, 84, 34);
			DrawEditorSurface(sb, previous, EditorPressed(previous));
			DrawEditorSurface(sb, next, EditorPressed(next));
			Label(sb, "<", previous, .7f, true, bindingPage == 0 ? Color.Gray : Color.White);
			Label(sb, ">", next, .7f, true, bindingPage == pages - 1 ? Color.Gray : Color.White);
			Label(sb, $"{bindingPage + 1} / {pages}", PropertyAt(panel, 354, 405, 142, 34), .7f, true);
			if (Hit(previous)) bindingPage = Math.Max(0, bindingPage - 1);
			if (Hit(next)) bindingPage = Math.Min(pages - 1, bindingPage + 1);
		}
		Rectangle cancel = PropertyAt(panel, 8, 405, 130, 34);
		DrawEditorFooterButton(sb, cancel, "Back", T("Back"));
		if (Hit(cancel)) { selectedRadialSlot = -1; touchEditorView = pickerReturnView; }
	}

	private void DrawBindingCategory(SpriteBatch sb, Rectangle panel, BindingCategory category, string labelKey)
	{
		Rectangle tab = PropertyAt(panel, 8 + (int)category * 191, 43, 184, 35);
		DrawEditorSurface(sb, tab, category == bindingCategory);
		Label(sb, T(labelKey), tab, .66f, true);
		if (Hit(tab) && category != bindingCategory) {
			bindingCategory = category;
			bindingPage = 0;
		}
	}

	private static readonly InputPanelColor[] PanelColors = { InputPanelColor.Black, InputPanelColor.Rgb, InputPanelColor.Transparent };

	private static string PanelColorLabel(InputPanelColor color) => T(color switch {
		InputPanelColor.Rgb => "PanelColorRgb", InputPanelColor.Transparent => "PanelColorTransparent",
		_ => "PanelColorBlack"
	});

	private void DrawPanelColorPicker(SpriteBatch sb, int width, int height)
	{
		if (SelectedCustomControl() is not { } control || DevicePanelAction(control) is not { } device) {
			touchEditorView = TouchEditorView.Edit;
			return;
		}
		bool keyboard = device == MobileControlAction.KeyboardPanel;
		var current = editorDraft.GetPanelColor(keyboard);
		int w = (int)(360 * layout.Scale), h = (int)(220 * layout.Scale);
		Rectangle panel = new((width - w) / 2, (height - h) / 2, w, h);
		sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(0, 0, width, height), Color.Black * .28f);
		Nine(sb, "Panel", panel, Color.White, 12);
		Label(sb, T(keyboard ? "KeyboardPanelColor" : "MousePanelColor"), PropertyAt(panel, 10, 6, 340, 40), .82f, true, display: true);
		for (int i = 0; i < PanelColors.Length; i++) {
			var color = PanelColors[i];
			Rectangle option = PropertyAt(panel, 12 + (i % 2) * 172, 52 + (i / 2) * 54, i == 2 ? 336 : 164, 46);
			DrawEditorSurface(sb, option, current == color);
			Label(sb, PanelColorLabel(color), option, .76f, true);
			if (!Hit(option)) continue;
			if (color != current) {
				editorDraft.SetPanelColor(keyboard, color);
				RecordCustomEdit();
			}
			touchEditorView = TouchEditorView.Edit;
			return;
		}
		Rectangle back = PropertyAt(panel, 100, 164, 160, 44);
		DrawEditorFooterButton(sb, back, "Back", T("Back"));
		if (Hit(back) || (released && !consumed && !panel.Contains(clickPressPosition.ToPoint()) && !panel.Contains(clickReleasePosition.ToPoint()))) {
			touchEditorView = TouchEditorView.Edit;
			consumed = true;
		}
	}

	private void DrawCopyPicker(SpriteBatch sb, int width, int height)
	{
		Rectangle panel = new((width - (int)(380 * layout.Scale)) / 2, (height - (int)(230 * layout.Scale)) / 2,
			(int)(380 * layout.Scale), (int)(230 * layout.Scale));
		sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(0, 0, width, height), Color.Black * .28f);
		Nine(sb, "Panel", panel, Color.White, 12);
		Label(sb, T("CopyToPreset"), PropertyAt(panel, 8, 4, 364, 38), .82f, true, display: true);
		for (int i = 0; i < MobileCustomControls.PresetCount; i++) {
			Rectangle option = PropertyAt(panel, 10 + (i % 2) * 181, 48 + (i / 2) * 60, 174, 52);
			DrawEditorSurface(sb, option, i == selectedCustomPreset);
			Texture2D icon = Texture("WorldName");
			sb.Draw(icon, new Rectangle(option.X + (int)(8 * layout.Scale), option.Center.Y - (int)(14 * layout.Scale), (int)(28 * layout.Scale), (int)(28 * layout.Scale)), Color.White);
			MobileJoystickConfig config = MobileJoystickConfig.Instance;
			string name = config?.CustomPresets != null && i < config.CustomPresets.Count ? config.CustomPresets[i].Name : "Custom " + (i + 1);
			Label(sb, CustomPresetLabel(i, name), new Rectangle(option.X + (int)(40 * layout.Scale), option.Y, option.Width - (int)(44 * layout.Scale), option.Height), .68f, true);
			if (!Hit(option)) continue;
			if (i != selectedCustomPreset && editorDraft != null) {
				MobileCustomPreset copy = MobileCustomControls.Clone(editorDraft);
				copy.Name = name;
				pendingPresetCopies[i] = copy;
				RecordCustomEdit();
			}
			touchEditorView = pickerReturnView;
			return;
		}
		Rectangle cancel = PropertyAt(panel, 125, 176, 130, 36);
		DrawEditorFooterButton(sb, cancel, "Back", T("Cancel"));
		if (Hit(cancel)) touchEditorView = pickerReturnView;
	}

	internal static string ActionLabel(MobileControlAction action) => action switch {
		MobileControlAction.Interact => T("MouseRightClick"),
		MobileControlAction.SwapUseInteract => T("SwapUseInteract"),
		MobileControlAction.SmartCursor => T("SmartCursor"),
		MobileControlAction.SmartInteract => T("SmartInteract"),
		MobileControlAction.AimModeToggle => T("AimMode"),
		MobileControlAction.Jump => T("Jump"),
		MobileControlAction.UseItem => T("UseItem"),
		MobileControlAction.Inventory => T("InventorySlots"),
		MobileControlAction.TargetLockToggle => T("Lock"),
		MobileControlAction.Buff => T("QuickBuff"),
		MobileControlAction.Settings => T("Menu"),
		MobileControlAction.CycleUseProfile => T("CycleUseProfile"),
		MobileControlAction.Heal => T("QuickHeal"),
		MobileControlAction.Grapple => T("Grapple"),
		MobileControlAction.Loadout1 => T("Loadout1"),
		MobileControlAction.Mana => T("QuickMana"),
		MobileControlAction.QuickMount => T("QuickMount"),
		MobileControlAction.Loadout2 => T("Loadout2"),
		MobileControlAction.AutoSelect => T("AutoSelect"),
		MobileControlAction.ZoomIn => T("ZoomIn"),
		MobileControlAction.Loadout3 => T("Loadout3"),
		MobileControlAction.Unbound => T("Unbind"),
		MobileControlAction.ZoomOut => T("ZoomOut"),
		MobileControlAction.SwitchLoadout => T("SwitchLoadout"),
		MobileControlAction.PreviousHotbarSlot => T("PreviousHotbarSlot"),
		MobileControlAction.NextHotbarSlot => T("NextHotbarSlot"),
		MobileControlAction.ToggleGameControls => T("ToggleGameControls"),
		MobileControlAction.TogglePointerMode => T("TogglePointerMode"),
		MobileControlAction.PerformanceDisplay => T("PerformanceDisplay"),
		MobileControlAction.ShowKeyboard => T("ShowKeyboard"),
		MobileControlAction.KeyboardPanel => T("KeyboardPanel"),
		MobileControlAction.MousePanel => T("MousePanel"),
		MobileControlAction.EditCurrentPage => T("EditCurrentPage"),
		MobileControlAction.MouseMiddle => T("MouseMiddleClick"),
		MobileControlAction.MouseLeftAndRight => T("MouseLeftAndRightClick"),
		MobileControlAction.Dash => T("Dash"),
		MobileControlAction.Mount => T("QuickMount"),
		MobileControlAction.QuickPotions => T("QuickPotions"),
		MobileControlAction.Zoom => T("Zoom"),
		MobileControlAction.Map => T("Map"),
		MobileControlAction.MapStyle => T("MapStyle"),
		MobileControlAction.Chat => T("Chat"),
		MobileControlAction.ModKeybind => T("ModKeybind"),
		MobileControlAction.LauncherControl => T("LauncherControl"),
		MobileControlAction.MapAlphaCycle => T("MapAlphaCycle"),
		MobileControlAction.KeyboardKey => T("FullKeyboard"),
		MobileControlAction.RadialMenu => T("RadialMenuAction"),
		_ => action.ToString()
	};

	private void ApplyCustomDraft()
	{
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		if (config == null || editorDraft == null) return;
		MobileCustomControls.Validate(editorDraft);
		Dictionary<int, MobileCustomPreset> originals = new();
		foreach (int index in pendingPresetCopies.Keys.Append(selectedCustomPreset).Distinct())
			originals[index] = MobileCustomControls.Clone(config.CustomPresets[index]);
		MobileControlLayoutMode oldMode = config.ControlLayout;
		int oldIndex = config.ActiveCustomPresetIndex;
		var oldProfile = config.InterfaceLayout;
		var region = MobileInterfaceRegion.Hotbar;
		var oldHotbar = oldProfile?.Has(region) == true ? oldProfile.Get(region) : null;
		if (editorHotbarProfile.Has(region))
			(config.InterfaceLayout ??= new()).Set(region, editorHotbarProfile.Get(region));
		else if (oldHotbar != null) oldProfile.Reset(region);
		bool wasDirty = modDirty;
		foreach (KeyValuePair<int, MobileCustomPreset> pair in pendingPresetCopies)
			config.CustomPresets[pair.Key] = MobileCustomControls.Clone(pair.Value);
		var previousBuiltIn = config.EditedLayout(oldMode);
		if (editingBuiltIn is { } mode) config.SetEditedLayout(mode, MobileCustomControls.Clone(editorDraft));
		else {
			config.CustomPresets[selectedCustomPreset] = MobileCustomControls.Clone(editorDraft);
			config.ActiveCustomPresetIndex = selectedCustomPreset;
			config.ControlLayout = MobileControlLayoutMode.Custom;
		}
		modDirty = true;
		if (!Save()) {
			foreach (KeyValuePair<int, MobileCustomPreset> pair in originals) config.CustomPresets[pair.Key] = pair.Value;
			config.ActiveCustomPresetIndex = oldIndex;
			config.ControlLayout = oldMode;
			if (editingBuiltIn.HasValue) config.SetEditedLayout(oldMode, previousBuiltIn);
			config.InterfaceLayout = oldProfile;
			if (oldHotbar != null) oldProfile.Set(region, oldHotbar);
			else oldProfile?.Reset(region);
			modDirty = wasDirty;
			return;
		}
		ResetCustomEditor();
		FinishToolballEditor();
	}

	private void FinishToolballEditor()
	{
		if (!returnEditorToGame) return;
		returnEditorToGame = false;
		MobileInventorySystem.EndEditorInventory();
		page = Page.Pause;
		IngameOptions.Close();
	}

	private void DiscardCustomDraft()
	{
		addControlKind = null;
		editorDraft = null;
		editorHotbarProfile = null;
		editorControls.Clear();
		editorHistory = null;
		pendingPresetCopies.Clear();
		selectedControlId = null;
		selectedRadialSlot = -1;
		editorDragging = editorGestureChanged = false;
		touchEditorView = TouchEditorView.Overview;
		ClickSound();
		FinishToolballEditor();
	}

	private MobileCustomPreset CustomOverviewPreset(MobileJoystickConfig config)
		=> config?.CustomPresets?.ElementAtOrDefault(selectedCustomPreset);

	private string CustomEditorPresetLabel(MobileCustomPreset preset)
		=> editingBuiltIn is { } mode ? T(mode.ToString())
			: CustomPresetLabel(selectedCustomPreset, preset?.Name ?? "Custom " + (selectedCustomPreset + 1));

	private void OpenCustomOverview()
	{
		ResetCustomEditor();
		SelectControlLayout(MobileControlLayoutMode.Custom);
	}

	private MobileControlLayoutMode? editingBuiltIn;

	private void BeginCustomEdit(MobileCustomPreset current = null)
	{
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		if (config == null) return;
		MobileCustomControls.EnsureInitialized(config);
		selectedCustomPreset = Math.Clamp(selectedCustomPreset, 0, MobileCustomControls.PresetCount - 1);
		propertyPosition = null;
		FinishPropertyDrag();
		editorHotbarProfile = config.InterfaceLayout?.Clone() ?? new();
		editorDraft = MobileCustomControls.Clone(current ?? CustomOverviewPreset(config));
		if (editorDraft.UseMobileLayoutPositions) {
			int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
			RefreshEditorControls(config, editorDraft, width, height);
			editorDraft.UseMobileLayoutPositions = false;
			foreach (var control in editorDraft.Controls)
				if (!MobileJoystickLayout.IsHotbarButton(editorDraft, control) && editorControls.TryGetValue(control.Id, out var button))
					MobileJoystickLayout.SetCustomControlCenter(config, editorDraft, control, width, height, button.Center);
		}
		editorHistory = new MobileControlEditorHistory(editorDraft, editorHotbarProfile);
		pendingPresetCopies.Clear();
		selectedControlId = null;
		selectedRadialSlot = -1;
		addControlKind = null;
		presetPickerOpen = false;
		touchEditorView = TouchEditorView.Edit;
		ClickSound();
	}

	private void ResetCustomEditor()
	{
		editingBuiltIn = null;
		FinishPropertyDrag();
		propertyTextureRequest = null;
		propertyTextureOwner = null;
		FinishModName(false);
		addControlKind = null;
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		touchEditorView = TouchEditorView.Overview;
		pickerReturnView = TouchEditorView.Overview;
		selectedCustomPreset = Math.Clamp(config?.ActiveCustomPresetIndex ?? 0, 0, MobileCustomControls.PresetCount - 1);
		selectedRadialSlot = -1;
		selectedControlId = null;
		editorDraft = null;
		editorHotbarProfile = null;
		editorControls.Clear();
		editorHistory = null;
		pendingPresetCopies.Clear();
		presetPickerOpen = false;
		editorDragging = editorGestureChanged = false;
	}

	private void SelectControlLayout(MobileControlLayoutMode mode)
	{
		touchEditorTab = mode switch { MobileControlLayoutMode.Custom => 2, MobileControlLayoutMode.Advanced => 1, _ => 0 };
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		if (config != null && config.ControlLayout != mode) {
			config.ControlLayout = mode;
			modDirty = true;
		}
	}

	private Rectangle EditorAt(float x, float y, float width, float height) => new(
		touchEditorPanel.X + (int)(x * layout.Scale), touchEditorPanel.Y + (int)(y * layout.Scale),
		Math.Max(1, (int)(width * layout.Scale)), Math.Max(1, (int)(height * layout.Scale)));

	private bool EditorPressed(Rectangle bounds)
		=> !editorInputBlocked && down && !waitForRelease && !scrolling && bounds.Contains(pressPosition.ToPoint()) && bounds.Contains(pointer.ToPoint());

	internal static string CustomPresetLabel(int slot, string name)
	{
		for (int i = 1; i <= MobileCustomControls.PresetCount; i++)
			if (name == "Custom " + i) return MobileSettingsCatalog.Text("CustomPresetName", i);
		// The launcher assigns stable IDs to shipped packs. Imported copies get their own IDs.
		if (slot == 0) {
			return (MobileJoystickConfig.Instance?.ActiveLayoutPackId, name) switch {
				(MobileJoystickConfig.DefaultLayoutPackId, "默认布局") => T("DefaultLayoutName"),
				("5455188a-9162-3731-801d-a71107b44bf9", "灾厄实用简洁布局") => T("CalamityLayoutName"),
				("1bd16ab0-b88d-3a75-919f-cb0646ea8329", "玩家自创") => T("PlayerLayoutName"),
				_ => name
			};
		}
		return name;
	}

	private void DrawEditorDropdownArrow(SpriteBatch sb, Rectangle row)
	{
		MobileMenuFrame.DropdownDivider(sb, row, layout.Scale);
		Texture2D arrow = Texture("WorldDropdown");
		sb.Draw(arrow, new Vector2(row.Right - 22 * layout.Scale, row.Center.Y), null, Color.White, -MathHelper.PiOver2,
			arrow.Size() * .5f, 20 * layout.Scale / Math.Max(arrow.Width, arrow.Height), SpriteEffects.None, 0f);
	}

	private void DrawEditorSurface(SpriteBatch sb, Rectangle bounds, bool selected = false, bool enabled = true)
	{
		bool held = enabled && EditorPressed(bounds);
		string texture = held ? "EditorPressed" : selected ? "EditorSelected" : "EditorButton";
		MobileMenuFrame.Draw(sb, Texture(texture), bounds, enabled ? Color.White : Color.White * .5f, layout.Scale, 8,
			new Color(185, 185, 215) * (enabled ? 1f : .5f));
	}

	private void DrawEditorToolSurface(SpriteBatch sb, Rectangle bounds, bool enabled = true)
	{
		MobileMenuFrame.Draw(sb, Texture(enabled && EditorPressed(bounds) ? "EditorPressed" : "EditorToolButton"),
			bounds, Color.White, layout.Scale, 8);
	}

	private void DrawEditorPanel(SpriteBatch sb, Rectangle bounds)
		=> MobileMenuFrame.Draw(sb, Texture("EditorSelected"), bounds, new Color(130, 150, 120, 205), layout.Scale, 8);

	private void DrawEditorTab(SpriteBatch sb, Rectangle bounds, string icon, string text, bool active)
	{
		DrawEditorSurface(sb, bounds, active);
		Texture2D tabIcon = EditorTabTexture(icon);
		int size = Math.Max(20, (int)(30 * layout.Scale));
		Rectangle iconBounds = new(bounds.X + (int)(8 * layout.Scale), bounds.Center.Y - size / 2, size, size);
		sb.Draw(tabIcon, iconBounds, active ? Color.White : Color.White * .65f);
		Label(sb, text, new Rectangle(iconBounds.Right, bounds.Y, bounds.Right - iconBounds.Right - (int)(5 * layout.Scale), bounds.Height), .75f, true, display: true);
	}

	private Texture2D EditorTabTexture(string name)
	{
		string menuPath = $"MobileJoystick/Assets/MobileMenu/{name}";
		if (UiTextureAssets.HasAsset(menuPath)) return Texture(name);
		string inventoryPath = $"MobileJoystick/Assets/MobileInventory/{name}";
		if (UiTextureAssets.HasAsset(inventoryPath))
			return UiTextureAssets.Request(inventoryPath, AssetRequestMode.ImmediateLoad).Value;
		return ControlTexture(name);
	}

	private void DrawEditorFooterButton(SpriteBatch sb, Rectangle bounds, string icon, string text)
	{
		DrawEditorSurface(sb, bounds);
		Texture2D buttonIcon = UiTextureAssets.HasAsset($"MobileJoystick/Assets/MobileMenu/{icon}") ? Texture(icon) : ControlTexture(icon);
		if (buttonIcon != null) {
			int size = Math.Max(20, (int)(28 * layout.Scale));
			Rectangle iconBounds = new(bounds.X + (int)(10 * layout.Scale), bounds.Center.Y - size / 2, size, size);
			sb.Draw(buttonIcon, iconBounds, Color.White);
			Label(sb, text, new Rectangle(iconBounds.Right, bounds.Y, bounds.Right - iconBounds.Right - (int)(8 * layout.Scale), bounds.Height), .76f, true, display: true);
		}
		else Label(sb, text, bounds, .76f, true, display: true);
	}

	private void DrawEditorPresetLegacy(SpriteBatch sb)
	{
		Rectangle preset = EditorAt(62, 66, 230, 44);
		Rectangle edit = EditorAt(300, 66, 226, 44);
		Nine(sb, "Button", preset, new Color(119, 132, 172));
		Label(sb, T("CustomFirst"), new Rectangle(preset.X, preset.Y, preset.Width - (int)(30 * layout.Scale), preset.Height), .76f, true);
		Label(sb, ">", new Rectangle(preset.Right - (int)(30 * layout.Scale), preset.Y, (int)(25 * layout.Scale), preset.Height), .9f, true, Color.White * .85f);
		Nine(sb, "Button", edit, new Color(130, 190, 211));
		Texture2D gear = ControlTexture("Settings");
		if (gear != null) {
			int size = Math.Max(20, (int)(27 * layout.Scale));
			Rectangle icon = new(edit.X + (int)(12 * layout.Scale), edit.Center.Y - size / 2, size, size);
			sb.Draw(gear, icon, Color.White);
			Label(sb, T("Edit"), new Rectangle(icon.Right, edit.Y, edit.Right - icon.Right, edit.Height), .76f, true, display: true);
		}
		else Label(sb, T("Edit"), edit, .76f, true, display: true);
	}

	private void DrawTouchEditorControls(SpriteBatch sb, MobileControlLayout controls, bool editable)
	{
		Color color = Color.White * (MobileJoystickConfig.Instance?.Opacity ?? .78f);
        NativeControlTheme.Stick(sb, MobileJoystickRole.Move, controls.JoystickCenter,
            controls.JoystickRadius, PreviewStickOffset(controls.JoystickCenter, controls.JoystickRadius), color);
        if (controls.AttackRadius > 0f)
            NativeControlTheme.Stick(sb, MobileJoystickRole.Aim, controls.AttackCenter,
                controls.AttackRadius, PreviewStickOffset(controls.AttackCenter, controls.AttackRadius), color);
        foreach (MobileControlButton button in controls.Buttons) {
            if (button.Action is MobileControlAction.Inventory or MobileControlAction.Settings) continue;
            MobileControlArtwork.DrawButton(sb, button.Action, button.Center, button.Radius, color,
                PreviewControlHeld(button), textureName: button.TextureName);
        }
		if (editable) {
			DrawControlLabel(sb, T("Move"), controls.JoystickCenter, controls.JoystickRadius);
			if (controls.AttackRadius > 0f) DrawControlLabel(sb, T("Aim"), controls.AttackCenter, controls.AttackRadius);
		}
	}

	private void DrawControlLabel(SpriteBatch sb, string text, Vector2 center, float radius)
	{
		Rectangle bounds = new((int)(center.X - radius), (int)(center.Y - radius), (int)(radius * 2f), (int)(radius * 2f));
		Label(sb, text, bounds, .55f, true, Color.White * .9f);
	}

	private void DrawControlTexture(SpriteBatch sb, string name, Vector2 center, float maxSize, Color color)
        => NativeControlTheme.Legacy(sb, name, center, maxSize, color);

    private static Texture2D ControlTexture(string name) => NativeControlTheme.Texture(name);

	private void UpdateTouchEditorDrag(MobileControlLayout controls)
	{
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		if (config == null) return;
		if (pressed && !consumed) {
			if (Vector2.DistanceSquared(pointer, controls.JoystickCenter) <= controls.JoystickRadius * controls.JoystickRadius) {
				draggingLeftStick = true;
				dragStartPointer = pointer;
				dragStartOffset = new Vector2(config.LeftStickOffsetX, config.LeftStickOffsetY);
				consumed = true;
			}
			else if (Vector2.DistanceSquared(pointer, controls.AttackCenter) <= controls.AttackRadius * controls.AttackRadius) {
				draggingRightStick = true;
				dragStartPointer = pointer;
				dragStartOffset = new Vector2(config.RightStickOffsetX, config.RightStickOffsetY);
				consumed = true;
			}
		}

		if (draggingLeftStick || draggingRightStick) {
			float resolution = MobileControlViewport.Resolution(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
			if (resolution <= 0f) return;
			Vector2 offset = dragStartOffset + (pointer - dragStartPointer) / resolution;
			if (draggingLeftStick) {
				config.LeftStickOffsetX = Math.Clamp(offset.X, -800f, 800f);
				config.LeftStickOffsetY = Math.Clamp(offset.Y, -800f, 800f);
			}
			else {
				config.RightStickOffsetX = Math.Clamp(offset.X, -800f, 800f);
				config.RightStickOffsetY = Math.Clamp(offset.Y, -800f, 800f);
			}
			modDirty = true;
			consumed = true;
			if (released || !down) {
				draggingLeftStick = draggingRightStick = false;
				Save();
			}
		}
	}

	private void DrawSettings(SpriteBatch sb)
	{
		Heading(sb, MobileSettingsCatalog.Heading(category));
		int activeTab = category == 8 ? 7 : category is 9 or 10 ? 4 : category;
		for (int slot = 0; slot < MobileSettingsCatalog.VisibleCategories.Length; slot++) {
			int i = MobileSettingsCatalog.VisibleCategories[slot];
			Rectangle r = layout.Tab(slot);
			MobileMenuFrame.DrawTab(sb, i, r, i == activeTab, layout.Scale);
			if (dropdown == null && Hit(r)) { Settings(i); return; }
		}

		Rectangle viewport = category == 9 ? layout.Viewport : layout.ListViewport;
		float maximum = category == 9 ? 0 : Math.Max(0, items.Count * 52 - layout.ListHeight);
		if (dropdown == null && slider == null && viewport.Contains(pointer.ToPoint())) {
			scroll -= PlayerInput.ScrollWheelDelta / 120f * 40;
			if (down && !pressed && viewport.Contains(pressPosition.ToPoint()) && Math.Abs(pointer.Y - pressPosition.Y) > 8 * layout.Scale) scrolling = true;
			if (scrolling && down) scroll -= (pointer.Y - previousPointer.Y) / layout.Scale;
		}
		scroll = MathHelper.Clamp(scroll, 0, maximum);
		if (slider != null && (down || released)) Change(slider, MathHelper.Lerp(slider.Min, slider.Max, MathHelper.Clamp((pointer.X - sliderBounds.X) / Math.Max(1, sliderBounds.Width), 0, 1)));

		sb.End();
		Rectangle previousScissor = Main.graphics.GraphicsDevice.ScissorRectangle;
		Main.graphics.GraphicsDevice.ScissorRectangle = viewport;
		Begin(sb, clip);
		try {
			if (category == 9) MobileMenuFrame.CursorHeader(sb, layout, items,
				(text, bounds) => Label(sb, text, bounds, .78f, true), Change, pointer, pressed,
				ref consumed, ref slider, ref sliderBounds);
			for (int i = category == 9 ? 2 : 0; i < items.Count; i++) {
				Rectangle r = category == 9 ? layout.CursorAdjustmentRow(i - 2) : layout.Row(i, scroll);
				if (!r.Intersects(viewport)) continue;
				DrawSetting(sb, items[i], r, dropdown == null && viewport.Contains(pointer.ToPoint()));
			}
		}
		finally {
			sb.End();
			Main.graphics.GraphicsDevice.ScissorRectangle = previousScissor;
			Begin(sb);
		}
		if (maximum > 0) {
			Rectangle track = layout.At(521, 84, 4, layout.ListHeight);
			sb.Draw(TextureAssets.MagicPixel.Value, track, Color.Black * .5f);
			int thumbHeight = Math.Max((int)(25*layout.Scale), track.Height * layout.ListHeight / (items.Count*52));
			sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(track.X, track.Y + (int)((track.Height-thumbHeight)*scroll/maximum), track.Width, thumbHeight), new Color(115,171,170));
		}
		if (UiTextureAssets.UseMobileTextures) {
			Nine(sb, "PauseButton", layout.Back, Color.White, 8);
			Label(sb, T("Back"), layout.Back, .9f, true);
		} else Button(sb, layout.Back, T("Back"));
		Texture2D arrow = Texture("Back");
		sb.Draw(arrow, layout.At(22, 438, 25, 21), Color.White);
		if (!UiTextureAssets.UseMobileTextures) Label(sb, T("SavedWhenYouReturn"), layout.At(315, 430, 200, 36), .65f, true, new Color(180,203,205));
		if (dropdown == null && Hit(layout.Back)) Back();
		if (dropdown != null) DrawDropdown(sb);
	}

	private void DrawSetting(SpriteBatch sb, MobileSetting item, Rectangle r, bool canInput)
	{
		float s = layout.Scale;
		MobileMenuFrame.DrawSettingsRow(sb, r, s);
		Rectangle label = new(r.X + (int)(11*s), r.Y, (int)((item.Kind == MobileSettingKind.Slider ? 210 : 265)*s), r.Height);
		Label(sb, item.Label, label, .9f);
		Rectangle control = new(r.Right - (int)(208*s), r.Y + (int)(7*s), (int)(197*s), r.Height - (int)(14*s));
		switch (item.Kind) {
			case MobileSettingKind.Toggle:
				bool on = item.Read() > .5f;
				MobileMenuFrame.ToggleBounds(r, s, out Rectangle offRect, out Rectangle onRect);
				MobileMenuFrame.Toggle(sb, Texture("Button"), Texture("SwitchOn"), offRect, onRect, on, s);
				Label(sb, T("Off"), offRect, .7f, true, !on ? Color.White : Color.Silver);
				Label(sb, T("On"), onRect, .7f, true, on ? Color.White : Color.Silver);
				if (canInput && Hit(offRect)) Change(item, 0);
				if (canInput && Hit(onRect)) Change(item, 1);
				break;
			case MobileSettingKind.Slider:
				Rectangle bar = MobileMenuFrame.SliderTrack(r, s);
				float fraction = MathHelper.Clamp((item.Read()-item.Min)/(item.Max-item.Min),0,1);
				MobileMenuFrame.Slider(sb, Texture("PlayerSliderKnob"), bar, fraction, s, item);
				Label(sb, item.Display(), new Rectangle(r.X+(int)(225*s), r.Y, (int)(68*s), r.Height), .8f, true);
				Rectangle sliderHit = new(bar.X-(int)(12*s), r.Y, bar.Width+(int)(24*s), r.Height);
				if (canInput && !consumed && pressed && sliderHit.Contains(pointer.ToPoint())) {
					slider = item; sliderBounds = bar; consumed = true;
					Change(item, MathHelper.Lerp(item.Min,item.Max,MathHelper.Clamp((pointer.X-bar.X)/bar.Width,0,1)));
				}
				break;
			case MobileSettingKind.CursorStyle:
				MobileMenuFrame.CursorStyleField(sb, control, r, s, (MobileCursorStyle)(int)item.Read());
				if (canInput && Hit(r)) dropdown = item;
				break;
			case MobileSettingKind.Choice:
				Label(sb, item.Choices[Math.Clamp((int)item.Read(),0,item.Choices.Length-1)], new Rectangle(control.X, control.Y, control.Width-(int)(35*s), control.Height), .7f, true);
				MobileMenuFrame.DropdownDivider(sb, r, s);
				sb.Draw(Texture("WorldDropdown"), new Rectangle(r.Right-(int)(37*s), r.Center.Y-(int)(9*s), (int)(24*s), (int)(18*s)), Color.White);
				if (canInput && Hit(control)) dropdown = item;
				break;
			case MobileSettingKind.Action:
				Button(sb, control, item.Display?.Invoke() ?? T("EditEllipsis"), .68f);
				if (canInput && Hit(control)) { item.Activate(); settingsDirty = true; }
				break;
		}
	}

	private void Change(MobileSetting item, float value)
	{
		if (Math.Abs(item.Read() - value) < .0001f) return;
		item.Write(value);
		if (item.ModSetting) modDirty = true;
		else settingsDirty = true;
	}

	private void DrawDropdown(SpriteBatch sb)
	{
		MobileSetting item = dropdown;
		sb.Draw(TextureAssets.MagicPixel.Value, layout.Panel, Color.Black * .6f);
		if (item.Kind == MobileSettingKind.CursorStyle) {
			var picked = MobileMenuFrame.CursorStylePicker(sb, layout, (MobileCursorStyle)(int)item.Read(),
				bounds => Label(sb, item.Label, bounds, .8f, true), Hit, out Rectangle picker);
			if (picked.HasValue) {
				Change(item, (int)picked.Value);
				if (Save()) dropdown = null;
			} else if (!consumed && released && !picker.Contains(clickReleasePosition.ToPoint())) {
				dropdown = null;
				consumed = true;
			}
			return;
		}
		Rectangle panel = layout.DropdownPanel(item.Choices.Length, out float rowStep);
		Nine(sb, "CreationPopup", panel, Color.White, 12);
		Label(sb, item.Label, new Rectangle(panel.X+8,panel.Y+4,panel.Width-16,(int)(46*layout.Scale)), .8f,true);
		for (int i = 0; i < item.Choices.Length; i++) {
			Rectangle r = new(panel.X+(int)(10*layout.Scale),panel.Y+(int)((50+i*rowStep)*layout.Scale),panel.Width-(int)(20*layout.Scale),(int)((rowStep-6)*layout.Scale));
			bool enabled = item.ChoiceEnabled?.Invoke(i) ?? true;
			Nine(sb, (int)item.Read() == i ? "CreationOptionSelected" : "CreationOption", r, enabled ? Color.White : Color.Gray, 8);
			Label(sb, item.Choices[i], r, .8f, true);
			if (enabled && Hit(r)) { Change(item,i); dropdown=null; break; }
		}
		if (!consumed && released && !panel.Contains(pointer.ToPoint())) { dropdown = null; consumed = true; }
	}

	private Texture2D Texture(string name)
	{
		if (page == Page.Settings) return MobileMenuFrame.MenuTexture(name);
		return UiTextureAssets.Request($"MobileJoystick/Assets/MobileMenu/{name}", AssetRequestMode.ImmediateLoad).Value;
	}

	private void Heading(SpriteBatch sb, string text)
	{
		Nine(sb, "Title", layout.Title, Color.White, 20);
		Label(sb, text, layout.Title, 1f, true, display: true);
	}

	private void Button(SpriteBatch sb, Rectangle r, string text, float font = .9f)
	{
		Nine(sb, "Button", r, r.Contains(pointer.ToPoint()) ? new Color(230,238,255) : Color.White);
		Label(sb, text, r, font, true);
	}

	private void Label(SpriteBatch sb, string text, Rectangle r, float font, bool center = false, Color? color = null, bool right = false, bool display = false, (int Start, int End)? selection = null)
	{
		font *= MobileUiMetrics.FontScale;
		if (display) font *= MobileUiMetrics.DisplayFontScale;
		if (page == Page.TouchEditor) font *= 1.45f;
		DynamicSpriteFont face = display ? FontAssets.DeathText.Value : FontAssets.MouseText.Value;
		Vector2 size = face.MeasureString(text);
		const string caretGlyph = "|";
		const float caretGap = 4f;
		bool hasCaret = selection is { } span && span.Start == span.End;
		float caretWidth = hasCaret ? face.MeasureString(caretGlyph).X : 0f;
		float lineWidth = size.X + (hasCaret ? caretWidth + 2 * caretGap : 0f);
		float scale = Math.Min(font*layout.Scale, (r.Width-10*layout.Scale)/Math.Max(1,lineWidth));
		int top = int.MaxValue, bottom = int.MinValue, lineTop = 0;
		foreach (char c in text) {
			if (c == '\n') { lineTop += face.LineSpacing; continue; }
			if (char.IsWhiteSpace(c) || !face.SpriteCharacters.TryGetValue(c, out var glyph)) continue;
			top = Math.Min(top, lineTop + glyph.Padding.Y);
			bottom = Math.Max(bottom, lineTop + glyph.Padding.Y + glyph.Glyph.Height);
		}
		float middle = top == int.MaxValue ? size.Y / 2 : (top + bottom) / 2f;
		Vector2 position = new(right ? r.Right - lineWidth * scale : center ? r.Center.X - lineWidth * scale / 2 : r.X, r.Center.Y - middle * scale);
		position = new Vector2(MathF.Round(position.X), MathF.Round(position.Y));
		int border = Math.Max(1, (int)MathF.Round(layout.Scale));
		void DrawRun(string run, Vector2 origin, Color tint) {
			if (run.Length == 0) return;
			for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++)
				if (x != 0 || y != 0) sb.DrawString(face, run, origin + new Vector2(x * border, y * border), Color.Black, 0, Vector2.Zero, scale, SpriteEffects.None, 0);
			sb.DrawString(face, run, origin, tint, 0, Vector2.Zero, scale, SpriteEffects.None, 0);
		}
		if (selection is { } range) {
			int Offset(int index) => (int)MathF.Round(position.X + face.MeasureString(text[..Math.Clamp(index, 0, text.Length)]).X * scale);
			int start = Offset(range.Start), end = Offset(range.End);
			if (hasCaret) {
				int split = Math.Clamp(range.Start, 0, text.Length);
				DrawRun(text[..split], position, color ?? Color.White);
				if (Environment.TickCount64 % 1000 < 500) {
					float caretMiddle = face.SpriteCharacters.TryGetValue(caretGlyph[0], out var glyph)
						? glyph.Padding.Y + glyph.Glyph.Height / 2f : face.MeasureString(caretGlyph).Y / 2f;
					float caretY = MathF.Round(r.Center.Y - caretMiddle * scale);
					DrawRun(caretGlyph, new Vector2(start + caretGap * scale, caretY), Color.White);
				}
				DrawRun(text[split..], new Vector2(start + (caretWidth + 2 * caretGap) * scale, position.Y), color ?? Color.White);
				return;
			}
			int h = Math.Max(1, (int)(r.Height * .65f));
			var mark = new Rectangle(Math.Min(start, end), r.Center.Y - h / 2, Math.Max(border, Math.Abs(end - start)), h);
			sb.Draw(TextureAssets.MagicPixel.Value, mark, Color.CornflowerBlue * .65f);
		}
		DrawRun(text, position, color ?? Color.White);
	}

	private void Nine(SpriteBatch sb, string name, Rectangle destination, Color tint, int border = 12)
	{
		Texture2D tex = Texture(name);
		int src = Math.Min(border, Math.Min(tex.Width,tex.Height)/2);
		int b = Math.Min(Math.Max(1, (int)(src*layout.Scale)),Math.Min(destination.Width,destination.Height)/2);
		int[] sx={0,src,tex.Width-src,tex.Width}, sy={0,src,tex.Height-src,tex.Height};
		int[] dx={destination.Left,destination.Left+b,destination.Right-b,destination.Right}, dy={destination.Top,destination.Top+b,destination.Bottom-b,destination.Bottom};
		for (int y=0;y<3;y++) for(int x=0;x<3;x++) {
			Rectangle dest = new(dx[x],dy[y],dx[x+1]-dx[x],dy[y+1]-dy[y]);
			if (dest.Width>0 && dest.Height>0) sb.Draw(tex,dest,new Rectangle(sx[x],sy[y],sx[x+1]-sx[x],sy[y+1]-sy[y]),tint);
		}
	}
}
