using System;
using System.Reflection;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameContent.UI.Elements;
using Terraria.UI;

namespace MobileJoystick;

public sealed partial class MobileExternalUiSystem : MobileSystem
{
	private const BindingFlags Flags = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance | BindingFlags.Static;

	internal static bool BlocksWorldClickThrough => MobileModPopupTouch.Captured;

	internal static bool HasDedicatedKeyboardClick(UIElement field) =>
		field.GetType().FullName == MagicStorageSearchBarName || browserTextBox?.IsInstanceOfType(field) == true;

	internal static bool BlocksInventory(Vector2 point) => MobileCalamityUiSystem.HitsEnchantPanel(point)
		|| MobileCalamityUiSystem.HitsDifficulty(point) || MobileInventorySystem.FargoNativeHit(point) || BrowserElement(point) != null || HitsModPopup(point);

	public override void Load()
	{
		if (Main.dedServ) return;
		On_UserInterface.Update += UpdateExternalInterface;
		On_UIImageButton.DrawSelf += ExternalUiElementScale.DrawImageButton;
		LoadForeignInterfaces();
	}

	public override void PostSetupContent()
	{
		if (Main.dedServ) return;
		FindForeignPanelTypes();
		LoadRecipeBrowser();
		LoadMagicStorageSearch();
	}

	// All optional mods have created their UI by this stage, regardless of
	// PostSetupContent ordering. Drawing and hit tests share the real UIElement.
	public override void PostAddRecipes()
	{
		RegisterBrowserLayout();
		RegisterBossLogButton();
		statSign = StatSignLayout.Register();
	}

	internal static bool IsFullScreenModPage(UserInterface ui) => ui?.CurrentState is { } state
		&& (Main.gameMenu ? Main.menuMode == 888 && ui == Main.MenuUI : Main.inFancyUI && ui == Main.InGameUI)
		&& (IsForeignState(state) || state.GetType().Namespace == "Terraria.ModLoader.Config.UI"
                || state.GetType().Namespace == "Terraria.ModLoader.UI"
                || state.GetType().Namespace?.StartsWith("Terraria.ModLoader.UI.", StringComparison.Ordinal) == true
                || state is Terraria.GameContent.UI.States.UIWorkshopHub);

	[ThreadStatic] private static Terraria.ModLoader.ModSystem updatingSystem;
	private static readonly System.Runtime.CompilerServices.ConditionalWeakTable<UIState, Terraria.ModLoader.ModSystem> inputSystems = new();

	internal static void UpdateModSystem(Terraria.ModLoader.ModSystem system, GameTime time)
	{
		var previous = updatingSystem;
		updatingSystem = system;
		try {
			using var mask = Main.playerInventory && MobileControlsSession.TryGet<MobileInventorySystem>(out var bag)
				&& bag.DropState is { } target && inputSystems.TryGetValue(target, out var owner) && owner != system
				? MobileModPopupTouch.PointerScope.Preview() : default;
			// Plain UIState instances need a mod owner for layout classification.
			// The mod reads Terraria's mouse directly.
			system.UpdateUI(time);
		} finally { updatingSystem = previous; }
	}

	// Non-UI interface layers use screen pixels, including their UpdateUI pass.
	// Prefer the last completed draw, excluding layers already redrawn without this state.
	private static bool? DrawnUnscaled(UIState state)
	{
		if (state == null) return null;
		for (int i = drawingInterfaces.Count - 1; i >= 0; --i)
			if (ReferenceEquals(drawingInterfaces[i].State, state)) return drawingInterfaces[i].Unscaled;
		for (int i = visibleInterfaces.Count - 1; i >= 0; --i) {
			var panel = visibleInterfaces[i];
			if (ReferenceEquals(panel.State, state) && !finishedLayers.Contains(panel.LayerName)
				&& layerOrder.ContainsKey(panel.LayerName)) return panel.Unscaled;
		}
		return null;
	}

	private static void UpdateExternalInterface(On_UserInterface.orig_Update orig, UserInterface self, GameTime time)
	{
		if (MobileJoystickInput.UseNativeInterface) { orig(self, time); return; }
		if (Main.ingameOptionsWindow && IsForeignState(self.CurrentState) && MobileMenuSystem.DrawingEditorScene) {
			if (MobileMenuSystem.EditingInterfaceLayout) {
				// Refresh visibility and geometry without UserInterface's pointer
				// dispatcher. Editor gestures must never click or drag a mod button.
				using var scene = new MobileMenuSystem.EditorSceneScope(true);
				using var previewViewport = new MobileUiScale.ViewportScope(DrawnUnscaled(self.CurrentState) == true ? 1f : 0f);
				RefreshModLayout(self);
				self.CurrentState.Update(time);
			}
			return;
		}
		var state = self.CurrentState;
		// One system may update multiple overlapping windows in the same tick.
		using var mask = Main.playerInventory && MobileControlsSession.TryGet<MobileInventorySystem>(out var bag)
			&& bag.DropState is { } target && target != state
			? MobileModPopupTouch.PointerScope.Preview() : default;
		using var menu = new MobileModMenuLayout(self);
		bool fullScreen = menu.Active || IsFullScreenModPage(self);
		bool overlay = !fullScreen && !Main.gameMenu && IsForeignState(state);
		if (overlay) {
			inputInterfaces.AddOrUpdate(state, self);
			if (updatingSystem != null) inputSystems.AddOrUpdate(state, updatingSystem);
		}
		using var viewport = new MobileUiScale.ViewportScope(overlay && DrawnUnscaled(state) == true ? 1f : menu.Scale);
		if (overlay || fullScreen) RefreshModLayout(self, menu.NeedsRecalculate);
		if (overlay && Main.InReforgeMenu && MobileInventorySystem.Active)
			MobileControlsSession.Get<MobileInventorySystem>().PlaceReforgePanel(self, MobileUiScale.CurrentScale);
		if (statSign != null && state == statSign.Root) statSign.Apply();
		ApplyObservedBeforeInput(self.CurrentState);
		MobileSpriteLayerLayout.UpdateInterface(orig, self, time);
	}

	private sealed class LayoutSize { internal Vector2 Value; }
	private static readonly System.Runtime.CompilerServices.ConditionalWeakTable<UIState, LayoutSize> layoutSizes = new();

	private static void RefreshModLayout(UserInterface ui, bool force = false)
	{
		var dimensions = ui.GetDimensions();
		var size = new Vector2(dimensions.Width, dimensions.Height);
		var saved = layoutSizes.GetOrCreateValue(ui.CurrentState);
		if (!force && saved.Value == size) return;
		ui.Use();
		ui.Recalculate();
		saved.Value = size;
	}

	internal static Rectangle PanelBounds(UIElement panel)
		=> PanelBounds(panel, MobileUiScale.CurrentScale);

	private static Rectangle PanelBounds(UIElement panel, float scale)
	{
		if (panel == null) return Rectangle.Empty;
		CalculatedStyle bounds = panel.GetOuterDimensions();
		return ExternalUiTransform.Identity.Bounds(bounds.Position(), new Vector2(bounds.Width, bounds.Height), scale);
	}

	public override void Unload()
	{
		if (!Main.dedServ) {
			On_UserInterface.Update -= UpdateExternalInterface;
			On_UIImageButton.DrawSelf -= ExternalUiElementScale.DrawImageButton;
		}
		UnloadRecipeBrowser();
		UnloadMagicStorage();
		statSign?.Restore();
		statSign = null;
		UnloadForeignInterfaces();
	}
}
