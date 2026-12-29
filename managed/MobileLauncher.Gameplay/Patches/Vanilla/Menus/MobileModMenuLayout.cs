using System;
using Terraria;
using Terraria.GameInput;
using Terraria.UI;

namespace MobileJoystick;

// tML owns the list, filters, scrolling and buttons. Fit their native 600-unit
// layout into the same frame as the mobile world and multiplayer selectors.
internal readonly struct MobileModMenuLayout : IDisposable
{
	private const float NativeWidth = 600f;
	private readonly UIElement root;
	private readonly StyleDimension top, height, maxWidth;
	internal readonly float Scale;
	internal readonly bool NeedsRecalculate;
	internal bool Active => root != null;

	internal MobileModMenuLayout(UserInterface ui)
	{
		if (!Main.gameMenu || Main.menuMode != 888 || ui != Main.MenuUI || ui.CurrentState is not { } state
			|| MobileJoystickConfig.Instance?.EnableMobileControls != true || MobileJoystickInput.UseNativeInterface) return;
		string name = state.GetType().FullName;
		bool hub = name == "Terraria.GameContent.UI.States.UIWorkshopHub";
		if (!hub && name is not ("Terraria.ModLoader.UI.UIMods" or "Terraria.ModLoader.UI.UIModInfo"
			or "Terraria.ModLoader.UI.UIModPacks" or "Terraria.ModLoader.UI.UIModSources"
			or "Terraria.ModLoader.UI.ModBrowser.UIModBrowser" or "Terraria.ModLoader.Config.UI.UIModConfigList"
			or "Terraria.ModLoader.Config.UI.UIModConfig")) return;

		int w = PlayerInput.RealScreenWidth, h = PlayerInput.RealScreenHeight;
		if (w <= 0 || h <= 0) return;
		foreach (var child in state.Children) {
			// Leave unrelated overlays and unfamiliar layouts from other tML versions alone.
			if (child.HAlign != .5f || child.Top.Pixels <= 0) continue;
			if (hub ? child.Width.Pixels != NativeWidth || child.Height.Pixels <= 0
				: child.Height.Percent != 1f || child.Width.Percent != .8f) continue;
			root = child;
			break;
		}
		if (root == null) return;
		top = root.Top;
		height = root.Height;
		maxWidth = root.MaxWidth;
		var panel = MobileMenuPanelGeometry.SelectionPanel;
		float canvas = MobileMenuPanelGeometry.CanvasScale(w, h);
		Scale = canvas * panel.Width / NativeWidth;
		float panelHeight = panel.Height * canvas / Scale;
		// The hub uses a fixed internal grid and description, unlike the resizable lists.
		float targetHeight = hub ? Math.Min(height.Pixels, panelHeight) : panelHeight;
		float targetY = ((h - 576f * canvas) * .5f + panel.Y * canvas) / Scale + (panelHeight - targetHeight) * .5f;
		root.Top.Set(targetY, 0f);
		root.Height.Set(targetHeight, 0f);
		root.MaxWidth.Set(NativeWidth, 0f);
		var bounds = root.GetOuterDimensions();
		NeedsRecalculate = Math.Abs(bounds.Y - targetY) > .5f || Math.Abs(bounds.Height - targetHeight) > .5f
			|| Math.Abs(bounds.Width - NativeWidth) > .5f || Math.Abs(bounds.X - (w / Scale - NativeWidth) * .5f) > .5f;
	}

	public void Dispose()
	{
		if (!Active) return;
		root.Top = top;
		root.Height = height;
		root.MaxWidth = maxWidth;
	}
}
