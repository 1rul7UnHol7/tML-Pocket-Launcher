using System;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input;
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
	[DllImport("main", EntryPoint = "tml_pocket_bridge_controls_hidden")]
	private static extern int TemporaryControlsHidden(int reset);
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
	private bool interfaceRegionDragging, interfaceRegionSizing, interfaceGestureChanged;
	private bool interfaceControlDragging;
	private string interfaceControlId;
	private readonly List<MobileControlButton> renderedInterfaceControls = new();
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
	// Mods may attach inventory-only children during UpdateUI, register their
	// layer conditionally, or check inventory directly in the draw callback.
	internal readonly struct EditorSceneScope : IDisposable
	{
		private readonly bool active, inventory, left, right, leftRelease, rightRelease;
		private readonly MobileModPopupTouch.PointerScope preview;

		internal EditorSceneScope(bool enabled, bool maskPointer = true)
		{
			if (!enabled) return;
			active = true;
			inventory = Main.playerInventory;
			left = Main.mouseLeft; right = Main.mouseRight;
			leftRelease = Main.mouseLeftRelease; rightRelease = Main.mouseRightRelease;
			if (maskPointer) preview = MobileModPopupTouch.PointerScope.Preview();
			Main.playerInventory = DrawingEditorInventory;
			Main.mouseLeft = Main.mouseRight = Main.mouseLeftRelease = Main.mouseRightRelease = false;
		}

		public void Dispose()
		{
			if (!active) return;
			preview.Dispose();
			Main.playerInventory = inventory;
			Main.mouseLeft = left; Main.mouseRight = right;
			Main.mouseLeftRelease = leftRelease; Main.mouseRightRelease = rightRelease;
		}
	}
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
		if (MobileExternalUiSystem.IsInnoVaultLayer(layer)) return false;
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
	private Vector2 interfaceGestureStart, interfaceGestureCenter;
	private float interfaceGestureScale;
	private int interfaceGestureWidth;
	private bool CanScaleInterfaceSelection => EditingElements ? selectedElementId != null
		: interfaceEditor.ExternalView ? interfaceEditor.SelectedExternalUi?.CanScale == true : interfaceControlId == null && interfaceEditor.SceneRegions.Length > 0;
	private Rectangle interfaceToolbarArea;
	private static readonly MobileControlAction[] BindingActions = {
		MobileControlAction.Interact, MobileControlAction.SwapUseInteract, MobileControlAction.SmartCursor,
		MobileControlAction.SmartInteract, MobileControlAction.AimModeToggle, MobileControlAction.Jump,
		MobileControlAction.UseItem, MobileControlAction.Inventory, MobileControlAction.TargetLockToggle,
		MobileControlAction.Buff, MobileControlAction.Settings, MobileControlAction.CycleUseProfile,
		MobileControlAction.Heal, MobileControlAction.Grapple, MobileControlAction.Loadout1,
		MobileControlAction.Mana, MobileControlAction.QuickMount, MobileControlAction.Loadout2,
		MobileControlAction.AutoSelect, MobileControlAction.ZoomIn, MobileControlAction.Loadout3,
		MobileControlAction.Unbound, MobileControlAction.ZoomOut, MobileControlAction.SwitchLoadout,
		MobileControlAction.ToggleGameControls, MobileControlAction.PerformanceDisplay, MobileControlAction.ShowKeyboard,
		MobileControlAction.PreviousHotbarSlot, MobileControlAction.NextHotbarSlot,
		MobileControlAction.MouseMiddle, MobileControlAction.MouseLeftAndRight, MobileControlAction.Dash,
		MobileControlAction.KeyboardPanel, MobileControlAction.MousePanel, MobileControlAction.EditCurrentPage,
		MobileControlAction.ToggleTouchpad
	};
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
	internal static MobileCustomPreset InterfaceControlDraft
		=> MobileControlsSession.Get<MobileMenuSystem>().interfaceEditor.ControlDraft;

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
		DismissLayerPicker();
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
		TemporaryControlsHidden(1);
		MobileJoystickInput.TemporarilyHidden = false;
		DismissLayerPicker();
		FinishModName(false);
		PollControlEditor(0);
		MobileInventorySystem.EndEditorInventory();
		if (interfaceEditor.IsOpen) interfaceEditor.Close();
		quickEditing = returnEditorToGame = false;
		session = returningFromFancy = false;
		slider = dropdown = null;
		ResetCustomEditor();
	}

	public override void PostUpdateInput()
	{
		MobileJoystickInput.TemporarilyHidden = TemporaryControlsHidden(0) != 0;
		if (MobileJoystickInput.UseNativeInterface && !DrawingEditorScene) {
			PollControlEditor(0);
			if (session && Save()) {
				session = returningFromFancy = false;
				ResetInput();
			}
			return;
		}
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
		renderedInterfaceControls.Clear();
		inventoryPreviewElements.Clear();
		// Vanilla options draws a second minimap and stops the remaining HUD layers.
		layers.RemoveAll(layer => layer.Name is "Vanilla: Ingame Options" or "Vanilla: Interface Logic 3"
			or "Vanilla: Settings Button" or "Vanilla: Builder Accessories Bar"
			or "Vanilla: Cursor" or "Vanilla: Radial Hotbars");
		if ((pauseEditorView && interfaceEditor.IsOpen) || (TouchEditorOpen && !showTouchEditorHud)) layers.Clear();
		if (!quickEditing && !showEditorBackground)
			layers.Insert(0, new LegacyGameInterfaceLayer("MobileJoystick: Editor Background", () => {
				Main.spriteBatch.Draw(TextureAssets.MagicPixel.Value, new Rectangle(0, 0, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight),
					PcUiPalette.Active ? PcUiPalette.Backdrop : new Color(29, 33, 41));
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
			layers.Add(new LegacyGameInterfaceLayer("MobileJoystick: Editor Boss Bar", () => {
				MobileBossBarSystem.DrawEditorPreview(Main.spriteBatch);
				return true;
			}, InterfaceScaleType.None));
		}
		layers.Add(new LegacyGameInterfaceLayer(EditorLayerName, () => {
			DrawMenu(Main.spriteBatch);
			return true;
		}, InterfaceScaleType.UI));
	}

	private void Open(On_IngameOptions.orig_Open orig)
	{
		if (!UiTextureAssets.Available || MobileJoystickConfig.Instance?.EnableMobileControls != true || MobileJoystickInput.UseNativeInterface) { orig(); return; }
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
		if (MobileJoystickInput.UseNativeInterface) return;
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
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		MobileCustomPreset controls = MobileJoystickLayout.GetCustomPreset(config)
			?? MobileCustomControls.Snapshot(config, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		interfaceEditor.Open(config?.InterfaceLayout, controls);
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
		ClearInterfaceControlSelection();
		DismissLayerPicker();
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
		ClearInterfaceControlSelection();
		DismissLayerPicker();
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

	private void ClearInterfaceControlSelection()
	{
		interfaceControlDragging = false;
		interfaceControlId = null;
		interfaceGestureChanged = false;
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
		slider = dropdown = null;
		consumed = true;
		ClickSound();
	}

	private void Back()
	{
		if (namingControl != null) { PollModName(); FinishModName(true); return; }
		if (page == Page.InterfaceEditor && layerPicker != null) { CloseLayerPicker(); ResetInput(); return; }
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
		interfaceControlDragging = interfaceRegionDragging = interfaceRegionSizing = false;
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
				MobileMenuFrame.DrawMenuPanel(sb, "Panel", layout.Panel, Color.White, layout.Scale, 12);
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
			bool pe = UiTextureAssets.UseMobileTextures;
			string panel = pe ? "PauseButton" : action switch {
				MobilePauseAction.Resume => "PreviewSelected",
				MobilePauseAction.SaveExit => "ToggleOff",
				_ => "PauseButton"
			};
			MobileMenuFrame.DrawMenuPanel(sb, panel, r, r.Contains(pointer.ToPoint()) ? new Color(230, 238, 255) : Color.White,
				layout.Scale, panel == "PauseButton" ? 12 : 8);
			var icon = pe ? layout.At(18, 20 + i * 60, 44, 40) : layout.At(22, 21 + i * 60, 36, 36);
			sb.Draw(MobileMenuFrame.MenuTexture("Pause" + action), icon, Color.White);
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
			DrawExternalUiLayoutPreview(sb, width, height, interfaceToolbarHidden ? Rectangle.Empty : interfaceToolbarArea);
		}
		else {
			var regions = interfaceEditor.SceneRegions;
			if (regions.Length > 0 && Array.IndexOf(regions, interfaceEditor.Selected) < 0) interfaceEditor.Selected = regions[0];
			foreach (var region in regions)
				if (interfaceControlId != null || region != interfaceEditor.Selected)
					DrawInterfaceRegion(sb, null, EditorRegionBounds(region, width, height), false, false);
			if (interfaceEditor.Control(interfaceControlId) is { } control) {
				foreach (var button in renderedInterfaceControls)
					if (button.Id == interfaceControlId)
						DrawInterfaceRegion(sb, PropertyControlName(control), button.Bounds, true, false);
			}
			else if (regions.Length > 0) {
				var selected = interfaceEditor.Selected;
				DrawInterfaceRegion(sb, InterfaceRegionName(selected), EditorRegionBounds(selected, width, height), true, true,
					resizeFromLeft: selected == MobileInterfaceRegion.InventoryRightPanel);
			}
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
		int y = dock.Top >= legendHeight + 4 ? dock.Top - legendHeight - 4 : dock.Bottom + 4;
		var legend = new Rectangle(dock.X, y, dock.Width, legendHeight);
		sb.Draw(TextureAssets.MagicPixel.Value, legend, InterfaceInk * .92f);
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

	internal static void RecordInterfaceControl(MobileControlButton button)
	{
		var menu = MobileControlsSession.Get<MobileMenuSystem>();
		if (menu.interfaceEditor.IsOpen && !menu.interfaceEditor.InventoryView && !menu.interfaceEditor.ExternalView && !menu.pauseEditorView)
			menu.renderedInterfaceControls.Add(button);
	}

	private MobileControlButton? InterfaceControlAt(Vector2 point)
	{
		// Only controls actually drawn in this scene participate, in reverse draw order.
		for (int i = renderedInterfaceControls.Count - 1; i >= 0; i--) {
			var button = renderedInterfaceControls[i];
			if (button.Contains(point) && interfaceEditor.Control(button.Id) != null) return button;
		}
		return null;
	}

	private Rectangle RegionResizeHandle(Rectangle bounds, bool resizeFromLeft)
	{
		Rectangle handle = ResizeHandle(bounds);
		if (resizeFromLeft) handle.X = bounds.Left;
		return handle;
	}

	private bool InterfaceGestureMoved(float scale)
	{
		if (!interfaceRegionDragging && !interfaceRegionSizing) return false;
		if (interfaceGestureChanged) return true;
		float threshold = Math.Max(2f, scale * 3f);
		if (Vector2.DistanceSquared(pointer, interfaceGestureStart) < threshold * threshold) return false;
		interfaceEditor.BeginGesture();
		return interfaceGestureChanged = true;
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
		if (pressed && !consumed && !pauseEditorView && !interfaceToolbarArea.Contains(pressPosition.ToPoint())
			&& InterfaceControlAt(pressPosition) is { } button) {
			interfaceControlId = button.Id;
			interfaceControlDragging = true;
			interfaceGestureCenter = button.Center;
			interfaceGestureStart = pressPosition;
			interfaceGestureChanged = false;
			consumed = true;
		}
		if (interfaceControlDragging) {
			var contact = released ? clickReleasePosition : pointer;
			var delta = contact - interfaceGestureStart;
			float threshold = Math.Max(3f, scale * 4f);
			if ((down || released) && (interfaceGestureChanged || delta.LengthSquared() >= threshold * threshold)
				&& interfaceEditor.Control(interfaceControlId) is { } control) {
				if (!interfaceGestureChanged) interfaceEditor.BeginGesture();
				var preset = interfaceEditor.ControlDraft;
				if (MobileJoystickLayout.IsHotbarButton(preset, control)) {
					interfaceEditor.Move(MobileInterfaceRegion.Hotbar, delta, width, height, false);
					interfaceGestureStart = contact;
				}
				else {
					var config = MobileJoystickConfig.Instance;
					MaterializeControlPositions(config, preset, width, height);
					MobileJoystickLayout.SetCustomControlCenter(config, preset, control, width, height, interfaceGestureCenter + delta);
				}
				interfaceGestureChanged = true;
				consumed = true;
			}
			if (released || !down) interfaceControlDragging = false;
			return;
		}
		var regions = interfaceEditor.SceneRegions;
		if (pressed && !consumed) {
			if (interfaceToolbarArea.Contains(pressPosition.ToPoint())) return;
			foreach (MobileInterfaceRegion region in regions.OrderByDescending(region => region == interfaceEditor.Selected)) {
				Rectangle bounds = EditorRegionBounds(region, width, height);
				Rectangle handle = RegionResizeHandle(bounds, region == MobileInterfaceRegion.InventoryRightPanel);
				if (!bounds.Contains(pressPosition.ToPoint())) continue;
				ClearInterfaceControlSelection();
				interfaceRegionSizing = interfaceEditor.Selected == region && handle.Contains(pressPosition.ToPoint());
				interfaceEditor.Selected = region;
				interfaceGestureStart = pressPosition;
				interfaceGestureScale = interfaceEditor.Resolve(region, width, height).Scale;
				interfaceRegionDragging = !interfaceRegionSizing;
				interfaceGestureChanged = false;
				consumed = true;
				break;
			}
		}
		bool moved = (down || released) && InterfaceGestureMoved(scale);
		if (moved && interfaceRegionDragging) {
			Vector2 delta = pointer - interfaceGestureStart;
			interfaceEditor.Move(interfaceEditor.Selected, delta, width, height, false);
			interfaceGestureStart = pointer;
			consumed = true;
		}
		if (moved && interfaceRegionSizing) {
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
			if (interfaceToolbarArea.Contains(pressPosition.ToPoint())) return;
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
				interfaceGestureStart = pressPosition;
				interfaceGestureCenter = bounds.Center.ToVector2();
				interfaceGestureScale = adapter.Scale;
				interfaceGestureWidth = Math.Max(1, bounds.Width);
				interfaceRegionSizing = sizing;
				interfaceRegionDragging = !interfaceRegionSizing;
				interfaceGestureChanged = false;
				consumed = true;
				break;
			}
		}

		ExternalUiLayoutAdapter selected = interfaceEditor.SelectedExternalUi;
		bool moved = selected != null && (down || released) && InterfaceGestureMoved(scale);
		if (moved && interfaceRegionDragging) {
			selected.Move(interfaceGestureCenter + pointer - interfaceGestureStart);
			consumed = true;
		}
		if (moved && selected.CanScale && interfaceRegionSizing) {
			float deltaScale = (pointer.X - interfaceGestureStart.X) / Math.Max(48f, interfaceGestureWidth);
			selected.Resize(interfaceGestureScale + deltaScale);
			consumed = true;
		}
		if (released || !down) interfaceRegionDragging = interfaceRegionSizing = false;
	}

	private void ApplyInterfaceLayout()
	{
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		try {
			interfaceEditor.Save(config, config.SaveFromMobileMenu);
			LeaveInterfaceEditor(applied: true);
		}
		catch (Exception ex) {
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
		MobileMenuFrame.SettingsScroll(sb, layout, items.Count, scroll, maximum, new Color(115,171,170));
		if (UiTextureAssets.UseMobileTextures) {
			Nine(sb, "PauseButton", layout.Back, Color.White, 8);
			Label(sb, T("Back"), layout.Back, .9f, true);
		} else Button(sb, layout.Back, T("Back"));
		Texture2D arrow = Texture("Back");
		sb.Draw(arrow, layout.At(22, 438, 25, 21), Color.White);
		if (!UiTextureAssets.UseMobileTextures) Label(sb, T("SavedWhenYouReturn"), layout.At(315, 430, 200, 36), .65f, true, MobileMenuFrame.SettingsValue);
		if (dropdown == null && Hit(layout.Back)) Back();
		if (dropdown != null) DrawDropdown(sb);
	}

	private void DrawSetting(SpriteBatch sb, MobileSetting item, Rectangle r, bool canInput)
	{
		float s = layout.Scale;
		Rectangle label = MobileMenuFrame.DrawSettingsRow(sb, item, r, s);
		Label(sb, item.Label, label, .9f);
		Rectangle control = new(r.Right - (int)(208*s), r.Y + (int)(7*s), (int)(197*s), r.Height - (int)(14*s));
		switch (item.Kind) {
			case MobileSettingKind.Toggle:
				bool on = item.Read() > .5f;
				MobileMenuFrame.ToggleBounds(r, s, out Rectangle offRect, out Rectangle onRect);
				MobileMenuFrame.Toggle(sb, offRect, onRect, on, s);
				Label(sb, T("Off"), MobileMenuFrame.ToggleLabel(offRect, !on, s), .7f, true, !on ? Color.White : Color.Silver);
				Label(sb, T("On"), MobileMenuFrame.ToggleLabel(onRect, on, s), .7f, true, on ? Color.White : Color.Silver);
				if (canInput && Hit(offRect)) Change(item, 0);
				if (canInput && Hit(onRect)) Change(item, 1);
				break;
			case MobileSettingKind.Slider:
				Rectangle bar = MobileMenuFrame.SliderTrack(r, s);
				float fraction = MathHelper.Clamp((item.Read()-item.Min)/(item.Max-item.Min),0,1);
				MobileMenuFrame.Slider(sb, Texture("PlayerSliderKnob"), bar, fraction, s, item);
				Label(sb, item.Display(), MobileMenuFrame.DrawSliderValue(sb, r, s), .8f, true,
					UiTextureAssets.UseMobileTextures ? Color.White : MobileMenuFrame.SettingsValue);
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
				Label(sb, item.Choices[Math.Clamp((int)item.Read(),0,item.Choices.Length-1)],
					MobileMenuFrame.DrawChoiceField(sb, control, r, s), .7f, true);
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
		MobileMenuFrame.DimSettings(sb, layout);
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
			var label = MobileMenuFrame.DrawSettingsOption(sb, r, layout.Scale, (int)item.Read() == i, enabled);
			Label(sb, item.Choices[i], label, .8f, true, enabled || UiTextureAssets.UseMobileTextures ? Color.White : Color.Silver);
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
		Label(sb, text, MobileMenuFrame.SettingsHeadingText(sb, layout), 1f, true, display: true);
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
		if (page == Page.Settings && ResourcePackUi.TryDrawPanel(sb, name, destination, tint, layout.Scale)) return;
		if (page == Page.TouchEditor && name == "Panel" && !UiTextureAssets.UseMobileTextures) border = 20;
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
