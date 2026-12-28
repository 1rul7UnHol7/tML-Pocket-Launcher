using System;
using System.Collections;
using System.Collections.Generic;
using System.Reflection;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.ModLoader;

namespace MobileJoystick;

internal sealed record LegacyUiButton(object View, EventHandler Click, FieldInfo ExclusiveControl);

public sealed partial class MobileExternalUiSystem
{
	private sealed class LegacyViewApi
	{
		internal string Layer, ModName, ContainerRoot;
		internal Func<Type, LegacyViewApi, Func<object, Vector2>> ShownPosition;
		internal Func<object, Vector2> Position, Origin, LocalPosition;
		internal Action<object, Vector2> SetPosition;
		internal Func<object, float> Width, Height, Scale;
		internal Action<object, float> SetScale;
		internal Type BaseView, Image;
		internal Func<object, bool> Visible, OverridesMouse, InParent, UpdateWhenOutOfBounds;
		internal Func<object, IEnumerable> Children;
		internal Func<IEnumerable<(string Name, object View)>> Roots;
		internal Func<object, EventHandler> LeftClick;
		internal LegacyUiButton CollapseButton;
	}
	private static readonly List<LegacyViewApi> legacyViews = new();
	private static List<ExternalUiBounds> drawingLegacyBounds = new(), visibleLegacyBounds = new();

	private static void FindLegacyViews()
	{
		legacyViews.Clear();
		RegisterHEROsModViews();
		RegisterCheatSheetViews();
	}

	private static LegacyViewApi RegisterLegacyView(Mod mod, string typeName, string layer, Func<IEnumerable<(string Name, object View)>> roots,
		string containerRoot = null, Func<Type, LegacyViewApi, Func<object, Vector2>> shownPosition = null)
	{
		Type type = mod.Code.GetType(typeName);
		if (type == null) return null;
		var api = new LegacyViewApi {
			Layer = layer, ModName = mod.Name, BaseView = type,
			Roots = roots, ContainerRoot = containerRoot, ShownPosition = shownPosition,
			Position = CompilePropertyGetter<Vector2>(type.GetProperty("DrawPosition")),
			LocalPosition = CompilePropertyGetter<Vector2>(type.GetProperty("Position")),
			SetPosition = CompilePropertySetter<Vector2>(type.GetProperty("Position")),
			Scale = CompilePropertyGetter<float>(type.GetProperty("Scale")),
			SetScale = CompilePropertySetter<float>(type.GetProperty("Scale")),
			Image = mod.Code.GetType(type.Namespace + ".UIImage"),
			Origin = CompilePropertyGetter<Vector2>(type.GetProperty("Origin")),
			Width = CompilePropertyGetter<float>(type.GetProperty("Width")),
			Height = CompilePropertyGetter<float>(type.GetProperty("Height")),
			Visible = CompilePropertyGetter<bool>(type.GetProperty("Visible")),
			OverridesMouse = CompilePropertyGetter<bool>(type.GetProperty("OverridesMouse")),
			LeftClick = CompileFieldGetter<EventHandler>(type.GetField("onLeftClick", Flags)),
			Children = CompileFieldGetter<IEnumerable>(type.GetField("children")),
			InParent = CompileZeroArgMethod<bool>(type.GetMethod("InParent", Flags, null, Type.EmptyTypes, null)),
			UpdateWhenOutOfBounds = CompilePropertyGetter<bool>(type.GetProperty("UpdateWhenOutOfBounds"))
		};
		if (api.Position == null || api.Origin == null || api.Width == null || api.Height == null
			|| api.Visible == null || api.OverridesMouse == null || api.Children == null) return null;
		legacyViews.Add(api);
		return api;
	}

	private static bool HasSavedLegacyLayer(string layerName)
	{
		var entries = (MobileMenuSystem.InterfaceLayoutDraft ?? MobileJoystickConfig.Instance?.InterfaceLayout)?.ExternalElements;
		if (entries == null || entries.Count == 0) return false;
		foreach (var api in legacyViews) {
			if (api.Layer != layerName) continue;
			string prefix = api.ModName + ".Legacy/";
			foreach (string id in entries.Keys)
				if (id.StartsWith(prefix, StringComparison.Ordinal)) return true;
		}
		return false;
	}

	private static void RecordLegacyLayer(string name)
	{
		if (legacyViews.Count == 0) return;
		var screen = new Rectangle(0, 0, Terraria.GameInput.PlayerInput.RealScreenWidth, Terraria.GameInput.PlayerInput.RealScreenHeight);
		foreach (var api in legacyViews) {
			if (name != api.Layer) continue;
			int before = drawingLegacyBounds.Count;
			bool editing = MobileMenuSystem.DrawingModLayout || ExternalLayoutCount > 0;
			foreach (var (key, root) in api.Roots())
				if (root != null) CollectLegacyView(api, root, name, screen, 0, editing ? key : null,
					containerOnly: api.ContainerRoot != null && key == api.ContainerRoot);
			if (drawingLegacyBounds.Count > before) MobileSpriteLayerLayout.PreferElementAdapter();
		}
	}

	private static void CollectLegacyView(LegacyViewApi api, object view, string name, Rectangle screen, int depth, string path,
		bool containerOnly = false, LegacyUiTransform? inherited = null, bool collapseArrow = false)
	{
		if (depth > 32 || !api.Visible(view)) return;
		Vector2 position = api.Position(view) - api.Origin(view);
		float width = api.Width(view), height = api.Height(view);
		Rectangle bounds = ScreenBounds(position.X, position.Y, width, height, Main.UIScale);
		bool viewport = CoversViewport(bounds, screen);
		// HERO's service bar and its sibling submenus share one saved anchor.
		// Keep their native hit areas but never offer the individual icons as panels.
		bool heroBar = IsHeroHotbar(view);
		if (heroBar) {
			path = null;
			if (MobileMenuSystem.DrawingModLayout || ExternalLayoutCount > 0) InstallLegacyViewHooks(view.GetType(), api.BaseView);
		}
		if (!containerOnly && !viewport && path != null && api.OverridesMouse(view) && bounds.Width > 1 && bounds.Height > 1
			&& (bounds.Intersects(screen) || ExternalUiLayoutRegistry.Layout(LegacyViewId(api, path, view)) != null)) {
			ObserveLegacyView(api, view, path);
			path = null;
		}
		if (inherited == null && TryLegacyTransform(view, out var placement)) inherited = placement;
		if (inherited is { } transform) {
			bounds = transform.Placement.Bounds(position, new Vector2(width, height), Main.UIScale);
			if (transform.ClipSlidingWindow) bounds = Rectangle.Intersect(bounds, transform.Clip(screen, Main.UIScale));
		}
		if (heroBar && heroServiceBar.IsInstanceOfType(view) && bounds.Intersects(screen)) heroBarSeen = observedFrame;
		// The arrow sits outside the service bar. Its backing image has the same
		// bounds, so ordinary rectangle coalescing loses the actual click target.
		if (collapseArrow && api.OverridesMouse(view) && api.LeftClick?.Invoke(view) is { } click && bounds.Intersects(screen)) {
			if (api.CollapseButton?.View != view || api.CollapseButton.Click != click)
				api.CollapseButton = new(view, click, api.BaseView.GetField("exclusiveControl", Flags));
			// Grow away from the icons, including when the bar is below the screen.
			int extra = Math.Max(0, Math.Min(screen.Width, screen.Height) / 24 - bounds.Height);
			bounds.Y -= extra;
			bounds.Height += extra;
			drawingLegacyBounds.Add(new(name, Rectangle.Intersect(bounds, screen), ModName: api.ModName) { Button = api.CollapseButton });
		} else if (heroPrefix?.Slot(view) is { } slot && bounds.Intersects(screen)) {
			// Keep the exact cell even when its parent already covers this rectangle.
			drawingLegacyBounds.Add(new(name, Rectangle.Intersect(bounds, screen), ModName: api.ModName) { ItemSlot = slot });
		} else if (!containerOnly && api.OverridesMouse(view) && !viewport)
			AddBounds(drawingLegacyBounds, name, bounds, screen, modName: api.ModName);
		if (api.Children(view) is not IEnumerable children) return;
		object arrow = heroBar && heroServiceBar.IsInstanceOfType(view) ? heroArrow?.Invoke(view) : null;
		foreach (object child in children) {
			if (child == null || (api.InParent != null && api.UpdateWhenOutOfBounds?.Invoke(child) != true && !api.InParent(child))) continue;
			string childPath = path == null ? null : LegacyChildPath(view, child, children, path);
			CollectLegacyView(api, child, name, screen, depth + 1, childPath, inherited: inherited, collapseArrow: ReferenceEquals(child, arrow));
		}
	}

	// HERO polls the mouse in Draw. A quick tap can finish between two draws.
	// Use its own click event once, only if the same visible arrow still owns release.
	internal static void ReleaseLegacyButton(LegacyUiButton button, Vector2 point)
	{
		if (!Main.hasFocus || Main.gameMenu || Main.hideUI || Main.mapFullscreen || Main.ingameOptionsWindow || Main.inFancyUI
			|| MobileMenuSystem.DrawingEditorScene || HotbarAbovePanels(point) || FrontmostSilkyUi(point) != null
			|| CapturePanel(point, out var route) != null || !ReferenceEquals(route.Button, button)) return;
		if (button.ExclusiveControl?.GetValue(null) is { } exclusive && !ReferenceEquals(exclusive, button.View)) return;
		try { button.Click(button.View, EventArgs.Empty); }
		catch (Exception error) { MobileControlsSession.Logger.Warn("Could not activate the HERO toolbar arrow", error); }
	}

	private static ExternalUiBounds? FrontmostLegacyView(Vector2 point)
	{
		ExternalUiBounds? best = null;
		int highest = -1;
		void Check(List<ExternalUiBounds> panels, bool previous) {
			foreach (var panel in panels) {
				if (previous && finishedLayers.Contains(panel.Name) || !panel.Bounds.Contains(point.ToPoint())
					|| !layerOrder.TryGetValue(panel.Name, out int order) || order < highest) continue;
				best = panel;
				highest = order;
			}
		}
		Check(visibleLegacyBounds, true);
		Check(drawingLegacyBounds, false);
		return best.HasValue && SpriteAbove(point, highest) ? null : best;
	}

	internal static LegacyUiButton LegacyItemSlotAt(Vector2 point)
	{
		if (heroPrefix == null || FrontmostLegacyView(point)?.ItemSlot is not { } slot
			|| !ReferenceEquals(heroPrefix.Slot(slot.View), slot) || FrontmostSilkyUi(point) != null
			|| HotbarAbovePanels(point) || FrontmostModRoot(point) != null) return null;
		return slot.ExclusiveControl?.GetValue(null) is { } owner && !ReferenceEquals(owner, slot.View) ? null : slot;
	}

	private static bool HitsLegacyView(Vector2 point, int minLayer = -1)
	{
		bool Hit(ExternalUiBounds panel) => layerOrder.TryGetValue(panel.Name, out int order) && order >= minLayer && panel.Bounds.Contains(point.ToPoint());
		foreach (var panel in drawingLegacyBounds) if (Hit(panel)) return true;
		foreach (var panel in visibleLegacyBounds) if (!finishedLayers.Contains(panel.Name) && Hit(panel)) return true;
		return false;
	}
}
