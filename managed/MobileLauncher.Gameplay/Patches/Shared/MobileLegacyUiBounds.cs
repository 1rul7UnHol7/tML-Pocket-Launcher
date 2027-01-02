using System;
using System.Collections;
using System.Collections.Generic;
using System.Reflection;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.ModLoader;

namespace MobileJoystick;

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
	}
	private static readonly List<LegacyViewApi> legacyViews = new();
	private readonly record struct LegacyBounds(string Name, Rectangle Bounds, string ModName,
		object View, Func<object, bool> Visible)
	{
		internal bool Hit(Point point) => Bounds.Contains(point) && Visible(View);
	}
	private static List<LegacyBounds> drawingLegacyBounds = new(), visibleLegacyBounds = new();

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
		bool containerOnly = false, LegacyUiTransform? inherited = null)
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
		if (!containerOnly && api.OverridesMouse(view) && !viewport) {
			var clipped = Rectangle.Intersect(bounds, screen);
			if (clipped.Width > 1 && clipped.Height > 1 && !Covered(clipped, name, api.ModName))
				drawingLegacyBounds.Add(new(name, clipped, api.ModName, view, api.Visible));
		}
		if (api.Children(view) is not IEnumerable children) return;
		foreach (object child in children) {
			if (child == null || (api.InParent != null && api.UpdateWhenOutOfBounds?.Invoke(child) != true && !api.InParent(child))) continue;
			string childPath = path == null ? null : LegacyChildPath(view, child, children, path);
			CollectLegacyView(api, child, name, screen, depth + 1, childPath, inherited: inherited);
		}
	}

	private static bool Covered(Rectangle bounds, string layer, string mod)
	{
		foreach (var panel in drawingLegacyBounds)
			if (panel.Name == layer && panel.ModName == mod && panel.Bounds.Contains(bounds)) return true;
		return false;
	}

	private static LegacyBounds? FrontmostLegacyView(Vector2 point)
	{
		LegacyBounds? best = null;
		int highest = -1;
		void Check(List<LegacyBounds> panels, bool previous) {
			foreach (var panel in panels) {
				if (previous && finishedLayers.Contains(panel.Name) || !panel.Hit(point.ToPoint())
					|| !layerOrder.TryGetValue(panel.Name, out int order) || order < highest) continue;
				best = panel;
				highest = order;
			}
		}
		Check(visibleLegacyBounds, true);
		Check(drawingLegacyBounds, false);
		return best.HasValue && SpriteAbove(point, highest) ? null : best;
	}

	private static bool HitsLegacyView(Vector2 point, int minLayer = -1)
	{
		bool Hit(LegacyBounds panel) => layerOrder.TryGetValue(panel.Name, out int order) && order >= minLayer && panel.Hit(point.ToPoint());
		foreach (var panel in drawingLegacyBounds) if (Hit(panel)) return true;
		foreach (var panel in visibleLegacyBounds) if (!finishedLayers.Contains(panel.Name) && Hit(panel)) return true;
		return false;
	}
}
