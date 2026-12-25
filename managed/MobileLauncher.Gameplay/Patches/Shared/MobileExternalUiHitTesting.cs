using System;
using System.Collections.Generic;
using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.UI;

namespace MobileJoystick;

public sealed partial class MobileExternalUiSystem
{
	// Remember the layer's native coordinate space, never a previous slider value.
	private readonly record struct DrawnInterface(UserInterface Interface, UIState State, bool Unscaled, string LayerName)
	{
		internal float Scale => Unscaled ? 1f : MobileUiScale.GameplayLayerScale;
	}
	private static List<DrawnInterface> visibleInterfaces = new(), drawingInterfaces = new();

	private readonly struct HitPosition : IDisposable
	{
		private readonly int x, y;
		internal HitPosition(Vector2 point) {
			x = Main.mouseX; y = Main.mouseY;
			if (!Program.IsMainThread) return;
			Main.mouseX = (int)point.X; Main.mouseY = (int)point.Y;
		}
		public void Dispose() {
			if (!Program.IsMainThread) return;
			Main.mouseX = x; Main.mouseY = y;
		}
	}

	private readonly record struct DrawnRoot(UIElement Root, UserInterface Interface, bool Unscaled, string LayerName)
	{
		internal float Scale => Unscaled ? 1f : MobileUiScale.GameplayLayerScale;
		internal bool Available => Root.Parent == null && (Interface != null
			? ReferenceEquals(Interface.CurrentState, Root) : RootCanInteract(Root));

		internal UIElement Hit(Vector2 screenPoint, out Vector2 point)
		{
			point = default;
			float pixels = Scale;
			if (!Available || !float.IsFinite(pixels) || pixels <= 0) return null;
			// Custom ContainsPoint implementations also inspect Main.UIScale, the viewport
			// and Main.MouseScreen. The caller can be in inventory or world coordinates.
			point = MobileModPopupTouch.LocalPoint(MobileSpriteLayerLayout.NativeScreenPoint(Root, screenPoint), pixels);
			using var viewport = new MobileUiScale.ViewportScope(Program.IsMainThread ? pixels : 0f, setInput: false);
			using var pointer = new HitPosition(point);
			var hit = Root.GetElementAt(point);
			if (ReferenceEquals(Root, starsDialogueRoot) && hit == starsDialogueArea && hit != null
				&& !StarsDialogueTextContains(point)) return null;
			return hit != null && !hit.IgnoresMouseInteraction && !IsViewportContainer(hit, Root, pixels)
				&& (Interface == null || hit != Root) ? hit : null;
		}
	}

	// Some self-drawn frameworks keep disabled or fading panels attached during transitions.
	private static readonly Dictionary<Type, (Func<object, bool> Enabled, Func<object, bool> NotSelectable)> rootInteraction = new();
	private static bool RootCanInteract(UIElement root)
	{
		var type = root.GetType();
		if (!rootInteraction.TryGetValue(type, out var flags)) {
			Func<object, bool> Getter(string name) => CompilePropertyGetter<bool>(type.GetProperty(name, typeof(bool), Type.EmptyTypes));
			rootInteraction.Add(type, flags = (Getter("Enabled"), Getter("IsNotSelectable")));
		}
		return flags.Enabled?.Invoke(root) != false && flags.NotSelectable?.Invoke(root) != true;
	}

	private static List<DrawnRoot> visibleRoots = new(), drawingRoots = new();
	private static readonly HashSet<string> finishedLayers = new();
	private static readonly Dictionary<string, int> layerOrder = new();
	private static readonly List<(GameInterfaceLayer Layer, bool Active, string Name)> lastCapturedLayers = new();
	internal static bool HasNpcDialogLayer => layerOrder.ContainsKey("Vanilla: NPC / Sign Dialog");
	private static string drawingUiLayer;
	private static bool drawingUnscaled;
	private static readonly HashSet<GameInterfaceLayer> baseLayers = new(), modLayers = new();
	private static MobileModPopupTouch.Sample? layerSample;
	private static UserInterface drawingInterface;
	private static bool drewInterfaceChild;
	// A mod can call state.Draw directly while a separate UserInterface dispatches its input.
	private static readonly System.Runtime.CompilerServices.ConditionalWeakTable<UIState, UserInterface> inputInterfaces = new();

	private static UserInterface InputInterfaceFor(UIState state)
	{
		if (state == null) return null;
		if (ReferenceEquals(drawingInterface?.CurrentState, state)) return drawingInterface;
		if (inputInterfaces.TryGetValue(state, out var owner) && ReferenceEquals(owner.CurrentState, state)) return owner;
		var active = UserInterface.ActiveInstance;
		return ReferenceEquals(active?.CurrentState, state) ? active : null;
	}

	private static event Action<UIState> InterfaceDrawn;
	private static event Action InterfacesCleared;

	private static Assembly starsAboveAssembly;
	private static UIState starsDialogueRoot;
	private static UIElement starsDialogueArea, starsDialogueNext;
	private static readonly UIElement[] starsChoices = new UIElement[3];
	private static HashSet<int> starsSeenFingers = new(), starsDownNow = new();
	private static int starsDialogueTrace;
	private static int starsFinger = -1, starsQuietFrames;
	private static UIElement starsPressed;
	private static Vector2 starsLastPoint;
	private static readonly MobileModPopupTouch.Sample quietStarsPointer = new(new Vector2(-10000f), MobileModPopupTouch.Phase.Hover, null);

	private static void ClearStarsDialogue()
	{
		ResetStarsFinger();
		Array.Clear(starsChoices);
		starsDialogueRoot = null;
		starsDialogueArea = starsDialogueNext = null;
	}

	private static bool StarsDialogueTextContains(Vector2 point)
	{
		var box = starsDialogueArea.GetDimensions();
		return box.Width > 0 && box.Height > 0 && point.X >= box.X + box.Width * .12f
			&& point.X <= box.X + box.Width * .88f && point.Y >= box.Y + box.Height * .61f
			&& point.Y <= box.Y + box.Height * .95f;
	}

	private static void ResetStarsFinger()
	{
		starsFinger = -1;
		starsPressed = null;
		starsQuietFrames = 0;
	}

	private static UIElement StarsButtonAt(Vector2 point)
	{
		if (starsDialogueArea == null || starsDialogueArea.Parent != starsDialogueRoot) return null;
		foreach (var button in starsChoices)
			if (button?.Parent == starsDialogueArea && button.ContainsPoint(point)) return button;
		return starsDialogueNext?.Parent == starsDialogueArea && (starsDialogueNext.ContainsPoint(point) || StarsDialogueTextContains(point)) ? starsDialogueNext : null;
	}

	private static bool HandleStarsFinger(UIState state, float scale)
	{
		if (!ReferenceEquals(state, starsDialogueRoot)) return false;
		if (!Main.hasFocus || Main.ingameOptionsWindow || Main.playerInventory || Main.mapFullscreen || Main.inFancyUI || MobileChatSystem.IsOpen
			|| MobileJoystickConfig.Instance is not { EnableMobileControls: true, EnableTouchInput: true } || scale <= 0 || starsDialogueArea?.Parent != state) {
			ResetStarsFinger();
			return false;
		}
		var touches = MobileTouchInput.GetState();
		(starsSeenFingers, starsDownNow) = (starsDownNow, starsSeenFingers);
		starsDownNow.Clear();
		foreach (var touch in touches)
			if (touch.State is Microsoft.Xna.Framework.Input.Touch.TouchLocationState.Pressed or Microsoft.Xna.Framework.Input.Touch.TouchLocationState.Moved) starsDownNow.Add(touch.Id);
		foreach (var touch in touches) {
			var screen = MobileJoystickInput.ScaleTouchPosition(touch.Position);
			var point = MobileSpriteLayerLayout.NativeScreenPoint(state, screen) / scale;
			if (starsFinger < 0) {
				if (!starsDownNow.Contains(touch.Id) || starsSeenFingers.Contains(touch.Id)) continue;
				var button = StarsButtonAt(point);
				if (starsDialogueTrace++ < 120) Console.WriteLine($"[StarsTouch] dialogue press screen={screen} local={point} hit={button?.GetType().Name ?? "-"}");
				if (button == null) continue;
				starsFinger = touch.Id;
				starsPressed = button;
				starsLastPoint = point;
			}
			if (starsFinger != touch.Id) continue;
			if (Vector2.DistanceSquared(starsLastPoint, point) > 28f * 28f || StarsButtonAt(point) != starsPressed) starsPressed = null;
			if (touch.State is Microsoft.Xna.Framework.Input.Touch.TouchLocationState.Released or Microsoft.Xna.Framework.Input.Touch.TouchLocationState.Invalid) {
				var clicked = starsPressed;
				ResetStarsFinger();
				starsQuietFrames = 3;
				if (touch.State == Microsoft.Xna.Framework.Input.Touch.TouchLocationState.Released && clicked != null) {
					Console.WriteLine($"[StarsTouch] direct dialogue click {(clicked == starsDialogueNext ? "next" : "choice")}");
					clicked.LeftClick(new UIMouseEvent(clicked, point));
				}
			}
			return true;
		}
		if (starsFinger >= 0) { ResetStarsFinger(); starsQuietFrames = 3; }
		if (starsQuietFrames <= 0) return false;
		starsQuietFrames--;
		return true;
	}

	private static void BindStarsDialogue(UIState state)
	{
		if (ReferenceEquals(state, starsDialogueRoot) || state.GetType().Assembly != starsAboveAssembly
			|| state.GetType().FullName != "StarsAbove.UI.VN.VN") return;
		ClearStarsDialogue();
		var type = state.GetType();
		starsDialogueRoot = state;
		starsDialogueArea = type.GetField("area", Flags)?.GetValue(state) as UIElement;
		starsDialogueNext = type.GetField("imageButton", Flags)?.GetValue(state) as UIElement;
		for (int i = 0; i < starsChoices.Length; i++)
			starsChoices[i] = type.GetField($"dialogueOption{i + 1}", Flags)?.GetValue(state) as UIElement;
	}

	private static void FindForeignPanelTypes()
	{
		starsAboveAssembly = Terraria.ModLoader.ModLoader.TryGetMod("StarsAbove", out var mod) ? mod.Code : null;
		// This always-drawn location title has a 1000 x 700 container and no input handlers.
		// Keep drawing it normally, but never register its transparent bounds as a touch target.
		if (starsAboveAssembly?.GetType("StarsAbove.UI.CelestialCartography.AreaNameUI") is { } areaNameType)
			foreignStateCache[areaNameType] = false;
		FindLegacyViews();
		FindImproveGameLayout();
		FindSilkyPanels();
		FindInnoVaultPanels();
	}

	private static void LoadForeignInterfaces()
	{
		On_ItemSlot.Draw_SpriteBatch_ItemArray_int_int_Vector2_Color += ObserveSlot;
		On_GameInterfaceLayer.Draw += DrawInterfaceLayer;
		On_UserInterface.Draw += RecordDrawnInterface;
		On_UIElement.Draw += RecordDrawnElement;
	}

	private static void UnloadForeignInterfaces()
	{
		if (!Main.dedServ) {
			On_ItemSlot.Draw_SpriteBatch_ItemArray_int_int_Vector2_Color -= ObserveSlot;
			On_UserInterface.Draw -= RecordDrawnInterface;
			On_GameInterfaceLayer.Draw -= DrawInterfaceLayer;
			On_UIElement.Draw -= RecordDrawnElement;
		}
		baseLayers.Clear();
		modLayers.Clear();
		MobileSpriteLayerLayout.Unload();
		ClearObservedLayouts();
		UnbindHeroSearch();
		UnloadHeroHotbar();
		cheatSheetClipHook?.Dispose();
		cheatSheetClipHook = null;
		UnloadImproveGame();
		UnloadSilkyPanels();
		UnloadInnoVaultPanels();
		legacyViews.Clear();
		ClearStarsDialogue();
		starsAboveAssembly = null;
		foreignStateCache.Clear();
		rootInteraction.Clear();
		storageRules.Clear();
		itemSearchTargets.Clear();
		lastCapturedLayers.Clear();
		ClearForeignInterfaces();
	}

	// Layer ownership is used to route touches and item drops only.
	internal static void RememberBaseLayers(List<GameInterfaceLayer> layers)
	{
		baseLayers.Clear();
		baseLayers.UnionWith(layers);
	}

	internal static void IdentifyModLayers(List<GameInterfaceLayer> layers)
	{
		modLayers.Clear();
		foreach (var layer in layers)
			if (!baseLayers.Contains(layer)) modLayers.Add(layer);
		baseLayers.Clear();
	}

	internal static void CaptureLayerOrder(List<GameInterfaceLayer> layers)
	{
		finishedSilkyUis.Clear();
		if (layers.Count == lastCapturedLayers.Count) {
			bool unchanged = true;
			for (int i = 0; i < layers.Count; i++) {
				var cur = layers[i];
				var prev = lastCapturedLayers[i];
				if (!ReferenceEquals(cur, prev.Layer) || cur.Active != prev.Active || !string.Equals(cur.Name, prev.Name, StringComparison.Ordinal)) {
					unchanged = false;
					break;
				}
			}
			if (unchanged) return;
		}
		lastCapturedLayers.Clear();
		layerOrder.Clear();
		silkyLayerOrder.Clear();
		for (int i = 0; i < layers.Count; i++) {
			var layer = layers[i];
			lastCapturedLayers.Add((layer, layer.Active, layer.Name));
			if (!layer.Active || layer.Name is not string name) continue;
			layerOrder[name] = i;
			// Silky may create multiple layers called NONE, and recreates the layer wrappers each draw.
			if (SilkyLayerUi(layer) is { } ui) silkyLayerOrder[ui] = i;
		}
	}

	public override void ModifyInterfaceLayers(List<GameInterfaceLayer> layers)
	{
		MobileInventorySystem.UpdateStatsPreview();
		NextInnoVaultFrame();
		MobileSpriteLayerLayout.NextFrame();
		observedFrame++;
		ApplyLegacyLayouts();
		ExternalUiLayoutRegistry.ApplyNativeScales();
		// Inventory may draw before a mod's layer. Use the last completed draw until that layer runs.
		finishedLayers.Clear();
		(previousCells, cells) = (cells, previousCells);
		cells.Clear();
		(visibleInterfaces, drawingInterfaces) = (drawingInterfaces, visibleInterfaces);
		drawingInterfaces.Clear();
		(visibleRoots, drawingRoots) = (drawingRoots, visibleRoots);
		drawingRoots.Clear();
		(visibleSilkyPanels, drawingSilkyPanels) = (drawingSilkyPanels, visibleSilkyPanels);
		drawingSilkyPanels.Clear();
		(visibleLegacyBounds, drawingLegacyBounds) = (drawingLegacyBounds, visibleLegacyBounds);
		drawingLegacyBounds.Clear();
	}

	public override void OnWorldUnload() { ResetForeignTouchScroll(); ClearForeignInterfaces(); ClearObservedLayouts(); }

	private static void ClearForeignInterfaces()
	{
		ClearLegacyLayouts();
		ClearInnoVaultLayouts();
		heroClickedField = null;
		InterfacesCleared?.Invoke();
		MobileModPopupTouch.Reset();
		cells.Clear(); previousCells.Clear();
		MobileInventorySystem.CancelCellDrop();
		inputSystems.Clear();
		inputInterfaces.Clear();
		visibleInterfaces.Clear();
		drawingInterfaces.Clear();
		visibleRoots.Clear();
		drawingRoots.Clear();
		finishedLayers.Clear();
		layerOrder.Clear();
		silkyLayerOrder.Clear();
		lastCapturedLayers.Clear();
		visibleSilkyPanels.Clear();
		drawingSilkyPanels.Clear();
		visibleLegacyBounds.Clear();
		drawingLegacyBounds.Clear();
	}

	internal static bool DrewRoot(UIElement root) => drawingRoots.Exists(panel => ReferenceEquals(panel.Root, root));

	private static bool DrawInterfaceLayer(On_GameInterfaceLayer.orig_Draw orig, GameInterfaceLayer layer)
	{
		if (MobileMenuSystem.ShouldHideModLayer(layer)) return true;
		if (statSign != null && layer.Name == "Fargos: Stat Sheet Toggler" && MobileMenuSystem.DrawingModLayout) return true;
		bool passive = MobileMenuSystem.DrawingEditorScene && layer.Name != MobileMenuSystem.EditorLayerName;
		using var editorScene = new MobileMenuSystem.EditorSceneScope(passive);
		string previous = drawingUiLayer;
		bool previousUnscaled = drawingUnscaled;
		var previousSample = layerSample;
		string oldMod = drawingSlotMod, oldLayer = drawingSlotLayer;
		bool modLayer = layer.Active && layer.ScaleType != InterfaceScaleType.Game && modLayers.Contains(layer);
		drawingUnscaled = modLayer && layer.ScaleType == InterfaceScaleType.None;
		drawingUiLayer = layer.Active && (layer.ScaleType == InterfaceScaleType.UI || modLayer)
			&& !string.IsNullOrEmpty(layer.Name) && !Main.gameMenu
			&& MobileJoystickConfig.Instance?.EnableMobileControls == true ? layer.Name : null;
		try {
			drawingSlotLayer = layer.Name;
			drawingSlotMod = modLayer && !passive && !Main.gameMenu && Main.playerInventory && !string.IsNullOrEmpty(layer.Name)
				? MobileMenuSystem.GetLayerModName(layer) : null;
			using var viewport = new MobileUiScale.ViewportScope(drawingUnscaled && !Main.gameMenu ? 1f : 0f);
			// SpriteBatch-only panels often poll their buttons inside the layer's draw callback.
			var drawInput = layerSample = modLayer && !passive ? MobileModPopupTouch.ForLayer(layer.Name) : null;
			using var pointer = new MobileModPopupTouch.PointerScope(drawInput,
				layer.ScaleType == InterfaceScaleType.UI ? MobileUiScale.GameplayLayerScale : 1f, null, customPanel: true, receiver: new(layer.Name, null, null));
			using var spriteScope = MobileSpriteLayerLayout.Begin(layer);
			if (drawingUiLayer != null && (HasSavedLegacyLayer(drawingUiLayer) || HasSavedSilkyLayout(layer) || IsInnoVaultLayer(layer)))
				MobileSpriteLayerLayout.PreferElementAdapter();
			bool result = !passive && layer.Active && MobileNpcDialogSystem.RoutesLayer(layer.Name)
				? MobileNpcDialogSystem.DrawModLayer(orig, layer)
				: MobileInventorySystem.DrawWithCellDrop(orig, layer, drawingSlotMod);
			if (drawingSlotMod != null) {
				finishedLayers.Add(layer.Name);
				if (MobileModPopupTouch.Current is { BagIndex: >= 0, Target: null } tap
					&& tap.Custom.Layer == layer.Name && tap.Custom.Mod == drawingSlotMod)
					MobileModPopupTouch.CompleteWithdrawal(null);
			}
			if (drawingUiLayer != null) { RecordLegacyLayer(layer.Name); finishedLayers.Add(layer.Name); }
			RecordSilkyLayer(layer);
			spriteScope.Complete();
			return result;
		}
		finally {
			drawingUiLayer = previous;
			drawingUnscaled = previousUnscaled;
			layerSample = previousSample;
			drawingSlotMod = oldMod; drawingSlotLayer = oldLayer;
		}
	}

	private static void RecordDrawnInterface(On_UserInterface.orig_Draw orig, UserInterface ui, SpriteBatch batch, GameTime time)
	{
		var previous = drawingInterface;
		bool previousChild = drewInterfaceChild;
		var state = ui.CurrentState;
		using var menu = new MobileModMenuLayout(ui);
		bool page = menu.Active || (IsFullScreenModPage(ui) && MobileJoystickConfig.Instance?.EnableMobileControls == true);
		bool overlay = drawingUiLayer != null && IsForeignState(state);
		using var viewport = new MobileUiScale.ViewportScope(menu.Scale);
		float scale = Main.UIScale;
		var previousMatrix = menu.Active ? MobileItemDrawing.Transform(batch) : default;
		bool changeMatrix = menu.Active && previousMatrix != Main.UIScaleMatrix;
		var sample = page && Main.hasFocus && MobileJoystickConfig.Instance is { EnableMobileControls: true, EnableTouchInput: true }
			? MobileTouchInput.PointerForPage(state) : null;
		using var pointer = new MobileModPopupTouch.PointerScope(page ? sample : drawingUiLayer != null && IsForeignState(state)
			? MobileModPopupTouch.ForState(state) : null, scale, state);
		try {
			drawingInterface = ui;
			drewInterfaceChild = false;
			if (changeMatrix) MobileItemDrawing.RestartWithTransform(batch, Main.UIScaleMatrix);
			if (page || overlay) RefreshModLayout(ui, menu.NeedsRecalculate);
			orig(ui, batch, time);
			if (overlay && ReferenceEquals(ui.CurrentState, state)) {
				MobileModPopupTouch.CompleteWithdrawal(state);
				// A HUD can stay attached while its Draw returns early. Only publish
				// a custom root that skipped base.Draw if it actually drew children.
				if (drewInterfaceChild) RecordInterface(ui, state);
			}
		}
		finally {
			drawingInterface = previous;
			drewInterfaceChild = previousChild;
			if (changeMatrix) MobileItemDrawing.RestartWithTransform(batch, previousMatrix);
		}
	}

	private static void RecordInterface(UserInterface ui, UIState state)
	{
		foreach (var panel in drawingInterfaces)
			if (ReferenceEquals(panel.Interface, ui) && ReferenceEquals(panel.State, state) && panel.LayerName == drawingUiLayer) return;
		BindStarsDialogue(state);
		drawingInterfaces.Add(new DrawnInterface(ui, state, drawingUnscaled, drawingUiLayer));
		drawingRoots.Add(new DrawnRoot(state, ui, drawingUnscaled, drawingUiLayer));
		InterfaceDrawn?.Invoke(state);
	}

	private static readonly Dictionary<Type, bool> foreignStateCache = new();
	private static bool IsForeignState(UIState state)
	{
		if (state == null) return false;
		Type type = state.GetType();
		if (type == typeof(UIState)) return inputSystems.TryGetValue(state, out _) || updatingSystem?.Mod != null
			&& !ReferenceEquals(Main.InGameUI?.CurrentState, state) && !ReferenceEquals(Main.MenuUI?.CurrentState, state);
		if (foreignStateCache.TryGetValue(type, out bool cached)) return cached;
		Assembly assembly = type.Assembly;
		bool foreign = !IsBossCursorOverlay(state)
			&& assembly != typeof(UIState).Assembly && assembly != typeof(MobileExternalUiSystem).Assembly;
		foreignStateCache[type] = foreign;
		return foreign;
	}

	internal static bool HasAnyForeignPanels => drawingRoots.Count > 0 || visibleRoots.Count > 0
		|| drawingSilkyPanels.Count > 0 || visibleSilkyPanels.Count > 0
		|| drawingLegacyBounds.Count > 0 || visibleLegacyBounds.Count > 0;

	private static void RecordDrawnElement(On_UIElement.orig_Draw orig, UIElement element, SpriteBatch batch)
	{
		if (!drewInterfaceChild && element.Parent is UIState parent && ReferenceEquals(parent, drawingInterface?.CurrentState))
			drewInterfaceChild = true;
		if (statSign != null) {
			if (element == statSign.Root) {
				statSign.Apply();
				MobileSpriteLayerLayout.PreferElementAdapter();
			}
			else if (statSign.DrawHighlight(element, batch)) return;
		}
		PlaceFisherBelowBag(element);
		bool root = drawingUiLayer != null && element.Parent == null && (element is UIState state
			? IsForeignState(state) : PanelOwner(element, drawingUiLayer) != null);
		if (root) {
			MobileInventorySystem.PlaceDrawnStats(element);
			ObserveRoot(element, drawingUiLayer);
		}
		if (observedPanels.Count > 0 && observedElements.TryGetValue(element, out var observed)) {
			if (drawingUiLayer != null && observed.LastDraw == observedFrame) observed.Apply();
			else observed.Restore();
		}
		if (!root) { orig(element, batch); return; }
		float scale = Main.UIScale;
		var ui = InputInterfaceFor(element as UIState);
		bool managed = ui != null;
		// UserInterface.Draw already scoped its pointer. Scope directly drawn roots here.
		// A draw-only root should see the same edge as its layer, even when
		// multiple updates occurred before this draw.
		var input = !managed ? layerSample ?? MobileModPopupTouch.Current : ui != drawingInterface ? MobileModPopupTouch.ForState((UIState)element) : null;
		using var pointer = new MobileModPopupTouch.PointerScope(input, scale,
			managed ? (UIState)element : null, customPanel: !managed, receiver: new(drawingUiLayer, null, element));
		orig(element, batch);
		if (scale <= 0f) return;
		if (managed) RecordInterface(ui, (UIState)element);
		else drawingRoots.Add(new DrawnRoot(element, null, drawingUnscaled, drawingUiLayer));
	}

	private static DrawnRoot? FrontmostPanel(Vector2 screenPoint, out UIElement element, out Vector2 point)
	{
		DrawnRoot? best = null;
		UIElement hit = null;
		Vector2 local = default;
		int highest = -1;
		void Check(List<DrawnRoot> roots, bool previousFrame) {
			foreach (var panel in roots) {
				if (previousFrame && finishedLayers.Contains(panel.LayerName)
					|| !layerOrder.TryGetValue(panel.LayerName, out int order) || order < highest) continue;
				if (panel.Hit(screenPoint, out var position) is not { } candidate) continue;
				best = panel; highest = order; hit = candidate; local = position;
			}
		}
		Check(visibleRoots, true);
		Check(drawingRoots, false);
		if (best.HasValue && (HitsLegacyView(screenPoint, highest) || HitsSilkyPanel(drawingSilkyPanels, screenPoint, highest)
			|| HitsSilkyPanel(visibleSilkyPanels, screenPoint, highest) || HitsInnoVaultHandle(screenPoint, highest))) best = null;
		element = best.HasValue ? hit : null; point = local;
		return best;
	}

	private static MobileModPopupTouch.Route? PlacedSpriteAt(Vector2 point)
		=> MobileSpriteLayerLayout.SpriteAt(point, layerOrder, finishedLayers);

	internal static string DropPanelOwner(Vector2 point)
	{
		if (CellAt(point) is { } cell) return cell.Mod;
		if (FrontmostPanel(point, out _, out _) is { } panel) return PanelOwner(panel.Root, panel.LayerName);
		// These frameworks own their callbacks and cannot accept Terraria slot or query drops.
		return HitsLegacyView(point) || HitsSilkyPanel(drawingSilkyPanels, point) || HitsSilkyPanel(visibleSilkyPanels, point) ? string.Empty : PlacedInnoVaultAt(point)?.Mod ?? PlacedSpriteAt(point)?.Mod;
	}

	internal static UIElement FrontmostModRoot(Vector2 point) => FrontmostPanel(point, out _, out _)?.Root;
	internal static UIState CapturePanel(Vector2 point, out MobileModPopupTouch.Route route)
	{
		route = default;
		var front = FrontmostPanel(point, out _, out _);
		if (CellAt(point) is { } cell) {
			if (cell.State != null) return cell.State;
			if (front?.LayerName != cell.Layer) {
				route = new(cell.Layer, cell.Mod, null);
				return null;
			}
		}
		if (front is { } panel) {
			if (panel.Interface != null) return panel.Interface.CurrentState;
			if (panel.Root is UIState state && IsWandMenu(state)) return state;
			route = new(panel.LayerName, PanelOwner(panel.Root, panel.LayerName), panel.Root);
		} else if (FrontmostLegacyView(point) is { } legacy) {
			route = new(legacy.Name, legacy.ModName, null);
		} else if (PlacedInnoVaultAt(point) is { } vault) route = vault;
		else if (PlacedSpriteAt(point) is { } sprite) route = sprite;
		return null;
	}
	internal static bool HitsModPopup(Vector2 point) => !Main.hideUI && !Main.mapFullscreen && !Main.gameMenu
		&& (CreateWandUiAt(point) != null || (HitsForeignInterface(point) || CellAt(point).HasValue || PlacedInnoVaultAt(point).HasValue || PlacedSpriteAt(point).HasValue)
			&& !HotbarAbovePanels(point));

	// The hotbar replaces the vanilla layer and can be below a real popup even
	// when the sticks are painted last. Only its visible slots occlude lower UI.
	internal static bool HotbarAbovePanels(Vector2 point) =>
		layerOrder.TryGetValue(MobileJoystickSystem.HotbarLayerName, out int hotbar)
		&& MobileJoystickInput.VisibleHotbarSlotAt(point) && !HasPanelAbove(point, hotbar);

	// The final HUD pass is above every mod. When the HUD was drawn in the layer
	// list instead, only a later panel can intercept a press on a visible control.
	internal static bool CoversControl(Vector2 point)
	{
		if (!MobileJoystickSystem.ControlsDrawnInLayer ||
			!layerOrder.TryGetValue(MobileJoystickSystem.ControlsLayerName, out int hud)) return false;
		return HasPanelAbove(point, hud);
	}

	private static bool HasPanelAbove(Vector2 point, int hud)
	{
		bool Above(string layer) => layer != null && layerOrder.TryGetValue(layer, out int index) && index > hud;
		return HitsLegacyView(point, hud + 1) || HitsSilkyPanel(drawingSilkyPanels, point, hud + 1)
			|| HitsSilkyPanel(visibleSilkyPanels, point, hud + 1)
			|| Above(FrontmostPanel(point, out _, out _)?.LayerName)
			|| Above(CellAt(point)?.Layer) || Above(PlacedInnoVaultAt(point)?.Layer) || Above(PlacedSpriteAt(point)?.Layer);
	}

	private static int starsTouchTraceCount;
	internal static void TraceStarsPress(MobileTouchContact contact)
	{
		if (starsAboveAssembly == null || starsTouchTraceCount >= 160 || contact.State != Microsoft.Xna.Framework.Input.Touch.TouchLocationState.Pressed) return;
		starsTouchTraceCount++;
		var panel = FrontmostPanel(contact.Position, out var element, out _);
		Console.WriteLine($"[StarsTouch] down={contact.Position} layer={panel?.LayerName ?? "-"} element={element?.GetType().Name ?? "-"} blocked={BlocksInventory(contact.Position)} button={MobileJoystickInput.ButtonOwnsContact(contact.Id)}");
	}

	// Sprite-drawn frameworks have no UIElement click event. Only accept a
	// down/up that our dispatcher actually assigned to this visible panel layer.
	internal static bool ClickedCustomTextLayer()
	{
		if (drawingUiLayer == null || MobileModPopupTouch.Current is not { Target: null, Untargeted: false } tap
			|| tap.Phase is not (MobileModPopupTouch.Phase.Down or MobileModPopupTouch.Phase.Up)) return false;
		if (tap.SilkyUi != null) {
			foreach (var panel in visibleSilkyPanels)
				if (ReferenceEquals(panel.Ui, tap.SilkyUi) && panel.Name == drawingUiLayer) return true;
			return false;
		}
		foreach (var panel in visibleLegacyBounds)
			if (panel.Name == drawingUiLayer && panel.Name == tap.Custom.Layer && panel.ModName != "HEROsMod" && panel.Bounds.Contains(tap.Point.ToPoint())) return true;
		return false;
	}

	internal static bool HitsForeignInterface(Vector2 point)
	{
		if (!HasAnyForeignPanels || Main.hideUI || Main.gameMenu || Main.mapFullscreen || MobileJoystickConfig.Instance?.EnableMobileControls != true) return false;
		return FrontmostPanel(point, out _, out _).HasValue
			|| (drawingSilkyPanels.Count > 0 && HitsSilkyPanel(drawingSilkyPanels, point))
			|| (visibleSilkyPanels.Count > 0 && HitsSilkyPanel(visibleSilkyPanels, point))
			|| ((drawingLegacyBounds.Count > 0 || visibleLegacyBounds.Count > 0) && HitsLegacyView(point));
	}

	private static bool IsViewportContainer(UIElement element, UIElement root, float scale)
	{
		CalculatedStyle bounds = element.GetDimensions(), viewport = root.GetDimensions();
		var screen = new Rectangle(0, 0, Terraria.GameInput.PlayerInput.RealScreenWidth, Terraria.GameInput.PlayerInput.RealScreenHeight);
		var pixels = ScreenBounds(bounds.X, bounds.Y, bounds.Width, bounds.Height, scale);
		return CoversViewport(pixels, screen) || IsPaddedCanvas(element, pixels, screen, scale)
			|| CoversViewport(ScreenBounds(viewport.X, viewport.Y, viewport.Width, viewport.Height, scale), screen)
				&& bounds.X <= viewport.X + 1 && bounds.Y <= viewport.Y + 1
				&& bounds.X + bounds.Width >= viewport.X + viewport.Width - 1
				&& bounds.Y + bounds.Height >= viewport.Y + viewport.Height - 1;
	}
}
