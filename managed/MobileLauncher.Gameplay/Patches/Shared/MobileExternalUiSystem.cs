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

	internal static bool HasDedicatedKeyboardClick(UIElement field) =>
		field.GetType().FullName == MagicStorageSearchBarName || browserTextBox?.IsInstanceOfType(field) == true;

	internal static bool BlocksInventory(Vector2 point) => MobileCalamityUiSystem.HitsSummonPanel(point) || BlocksMachineSlot(point);

	// The codebreaker's own item slots still receive taps over its panel background.
	internal static bool BlocksMachineSlot(Vector2 point) => MobileCalamityUiSystem.HitsEnchantPanel(point)
		|| MobileCalamityUiSystem.HitsDifficulty(point) || MobileInventorySystem.FargoNativeHit(point) || BrowserElement(point) != null || HitsModPopup(point);

	public override void Load()
	{
		if (Main.dedServ) return;
		On_UserInterface.Update += UpdateExternalInterface;
		On_UIImageButton.DrawSelf += ExternalUiElementScale.DrawImageButton;
		MobileSettingsTouchAudio.Load();
		LoadForeignInterfaces();
	}

	public override void PostUpdateInput()
	{
		if (Main.dedServ) return;
		UpdateForeignTouchScroll();
		DismissBoundMasterControlHint();
	}

	public override void PostSetupContent()
	{
		if (Main.dedServ) return;
		FindForeignPanelTypes();
		LoadRecipeBrowser();
		LoadMagicStorageDragRendering();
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
			// Some systems cache Mouse.GetState before calling their UserInterface.Update.
			var target = MobileModPopupTouch.Current?.Target;
			bool owns = target != null && inputSystems.TryGetValue(target, out var owner) && ReferenceEquals(owner, system)
				&& inputInterfaces.TryGetValue(target, out var ui) && ReferenceEquals(ui.CurrentState, target);
			bool custom = MobileModPopupTouch.Current is { Custom.Mod: { } mod } && mod == system.Mod?.Name;
			using var viewport = new MobileUiScale.ViewportScope(owns && DrawnUnscaled(target) == true ? 1f : 0f);
			using var pointer = new MobileModPopupTouch.PointerScope(owns || custom, Main.UIScale, target,
				customPanel: custom, receiver: new(null, system.Mod?.Name, null));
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
		if (SuspendBrowserInput(self)) return;
		var state = self.CurrentState;
		using var menu = new MobileModMenuLayout(self);
		bool fullScreen = menu.Active || IsFullScreenModPage(self);
		bool overlay = !fullScreen && !Main.gameMenu && IsForeignState(state);
		if (overlay) {
			inputInterfaces.AddOrUpdate(state, self);
			if (updatingSystem != null) inputSystems.AddOrUpdate(state, updatingSystem);
		}
		using var viewport = new MobileUiScale.ViewportScope(overlay && DrawnUnscaled(state) == true ? 1f : menu.Scale);
		var sample = fullScreen && Main.hasFocus && MobileJoystickConfig.Instance is { EnableMobileControls: true, EnableTouchInput: true }
			? MobileTouchInput.PointerForPage(state) : null;
		if (overlay) BindStarsDialogue(state);
		var overlayPointer = overlay && HandleStarsFinger(state, Main.UIScale)
			? quietStarsPointer : WandMenuPointer(state, MobileModPopupTouch.Current, Main.UIScale);
		using var pointer = new MobileModPopupTouch.PointerScope(overlay ? overlayPointer : sample, Main.UIScale, state);
		using var quiet = sample.HasValue ? MobileSettingsTouchAudio.Enter() : default;
		if (overlay || fullScreen) RefreshModLayout(self, menu.NeedsRecalculate);
		if (statSign != null && state == statSign.Root) statSign.Apply();
		ApplyObservedBeforeInput(self.CurrentState);
		if (!overlay || !MobileInventorySystem.TryUpdateFargoMode(orig, self, time))
			MobileSpriteLayerLayout.UpdateInterface(orig, self, time);
		if (overlay && ReferenceEquals(self.CurrentState, state)) MobileModPopupTouch.CompleteWithdrawal(state);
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
	{
		if (panel == null) return Rectangle.Empty;
		CalculatedStyle bounds = panel.GetOuterDimensions();
		float scale = MobileUiScale.CurrentScale;
		int x = (int)MathF.Floor(bounds.X * scale), y = (int)MathF.Floor(bounds.Y * scale);
		return new Rectangle(x, y, (int)MathF.Ceiling((bounds.X + bounds.Width) * scale) - x,
			(int)MathF.Ceiling((bounds.Y + bounds.Height) * scale) - y);
	}

	public override void Unload()
	{
		ResetForeignTouchScroll();
		if (!Main.dedServ) {
			On_UserInterface.Update -= UpdateExternalInterface;
			On_UIImageButton.DrawSelf -= ExternalUiElementScale.DrawImageButton;
			MobileSettingsTouchAudio.Unload();
		}
		UnloadRecipeBrowser();
		UnloadMagicStorage();
		statSign?.Restore();
		statSign = null;
		UnloadForeignInterfaces();
	}
}
