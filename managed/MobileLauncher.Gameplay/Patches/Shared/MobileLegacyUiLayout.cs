using System;
using System.Collections;
using System.Collections.Generic;
using System.Reflection;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

public sealed partial class MobileExternalUiSystem
{
	private static readonly Dictionary<string, LegacyPlacement> legacyPlacements = new(StringComparer.Ordinal);

	private static readonly Dictionary<object, LegacyPlacement> legacyByView = new(ReferenceEqualityComparer.Instance);

	private sealed class LegacyPlacement
	{
		internal readonly string Id;
		internal readonly LegacyViewApi Api;
		internal readonly bool Transformed, CanScale;
		private readonly Func<object, Vector2> shownPosition;
		internal object View;
		internal int Seen;
		private Vector2 original;
		private float originalScale;
		private bool applied;

		internal LegacyPlacement(string id, LegacyViewApi api, object view, bool canScale)
		{
			Id = id; Api = api; View = view;
			Transformed = InstallLegacyViewHooks(view.GetType(), api.BaseView);
			CanScale = Transformed || canScale;
			if (Transformed) shownPosition = api.ShownPosition?.Invoke(view.GetType(), api);
		}

		internal bool TryTransform(out LegacyUiTransform transform)
		{
			transform = LegacyUiTransform.Identity;
			if (!Transformed || MobileJoystickConfig.Instance?.EnableMobileControls != true || MobileJoystickInput.UseNativeInterface || Main.UIScale <= 0f
				|| ExternalUiLayoutRegistry.Layout(Id) is not { } entry) return false;
			Vector2 screen = new Vector2(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight) / Main.UIScale;
			if (screen.X <= 0 || screen.Y <= 0) return false;
			Vector2 half = new Vector2(Api.Width(View), Api.Height(View)) * .5f;
			Vector2 nativeCenter = Api.Position(View) - Api.Origin(View) + half;
			// For sliding windows place the fully open pose; preserve the native animation relative to it.
			Vector2 travel = shownPosition != null ? shownPosition(View) - Api.LocalPosition(View) : Vector2.Zero;
			nativeCenter += travel;
			var mapping = ExternalUiTransform.ForLayout(entry, nativeCenter, half * 2f, screen);
			transform = new(mapping.Scale, mapping.Offset, ClipSlidingWindow: travel.LengthSquared() > .01f);
			return transform != LegacyUiTransform.Identity;
		}

		internal Rectangle Bounds()
		{
			Vector2 corner = Api.Position(View) - Api.Origin(View);
			TryTransform(out var transform);
			Rectangle bounds = transform.Placement.Bounds(corner, new Vector2(Api.Width(View), Api.Height(View)), Main.UIScale);
			return transform.ClipSlidingWindow ? Rectangle.Intersect(bounds, transform.Clip(new Rectangle(0, 0,
				PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight), Main.UIScale)) : bounds;
		}

		internal void Apply()
		{
			if (Transformed) return;
			var entry = MobileJoystickConfig.Instance?.EnableMobileControls == true && !MobileJoystickInput.UseNativeInterface
				? ExternalUiLayoutRegistry.Layout(Id) : null;
			if (entry == null) { Restore(); return; }
			float ui = Main.UIScale;
			Vector2 screen = new(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
			if (ui <= 0 || screen.X <= 0 || screen.Y <= 0) return;
			if (!applied) {
				original = Api.LocalPosition(View);
				originalScale = CanScale ? Api.Scale(View) : 1f;
				applied = true;
			}
			if (CanScale) Api.SetScale(View, originalScale * entry.Scale);
			Vector2 half = new Vector2(Api.Width(View), Api.Height(View)) / 2f;
			Vector2 delta = ExternalUiTransform.ForLayout(entry, Api.Position(View) - Api.Origin(View) + half,
				half * 2f, screen / ui, reflowed: true).Offset;
			if (delta.LengthSquared() > .0001f) Api.SetPosition(View, Api.LocalPosition(View) + delta);
		}

		internal void Restore()
		{
			if (!applied) return;
			if (CanScale) Api.SetScale(View, originalScale);
			Api.SetPosition(View, original);
			applied = false;
		}
	}

	// Window order changes on focus. Prefer a named member; an unreferenced
	// child only has a stable type identity when it is its parent's sole instance.
	private static string LegacyChildPath(object parent, object child, IEnumerable siblings, string path)
	{
		for (var type = parent.GetType(); type != null; type = type.BaseType) {
			foreach (var field in type.GetFields(BindingFlags.DeclaredOnly | BindingFlags.Instance | BindingFlags.NonPublic | BindingFlags.Public)) {
				if (field.FieldType.IsAssignableFrom(child.GetType()) && ReferenceEquals(field.GetValue(parent), child))
					return path + "/" + field.Name;
			}
		}
		foreach (var sibling in siblings)
			if (sibling != null && sibling != child && sibling.GetType() == child.GetType()) return null;
		return path + "/" + child.GetType().Name;
	}

	private static string LegacyViewId(LegacyViewApi api, string path, object view) => api.ModName + ".Legacy/" + path + "/" + view.GetType().Name;

	private static void ObserveLegacyView(LegacyViewApi api, object view, string path)
	{
		if (api.LocalPosition == null || api.SetPosition == null) return;
		var type = view.GetType();
		string id = LegacyViewId(api, path, view);
		if (!legacyPlacements.TryGetValue(id, out var panel)) {
			// The two UIKit UIImage implementations use Scale in both Draw and
			// their size getters. A container's Scale does not transform its children.
			bool canScale = api.Image != null && api.Image.IsAssignableFrom(type) && api.Scale != null && api.SetScale != null
				&& type.GetMethod("GetWidth", Flags)?.DeclaringType == api.Image && type.GetMethod("GetHeight", Flags)?.DeclaringType == api.Image
				&& type.GetMethod("Draw", Flags, null, new[] { typeof(Microsoft.Xna.Framework.Graphics.SpriteBatch) }, null)?.DeclaringType == api.Image
				&& api.Children(view) is ICollection { Count: 0 };
			panel = new LegacyPlacement(id, api, view, canScale);
			if (!ExternalUiLayoutRegistry.RegisterProfile(id, "ModUI", () => panel.Seen == observedFrame
				&& panel.Bounds().Intersects(new Rectangle(0, 0, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight)), panel.Bounds,
				panel.Apply, panel.CanScale, path[(path.LastIndexOf('/') + 1)..])) return;
			legacyPlacements.Add(id, panel);
			legacyByView[view] = panel;
		}
		else if (panel.View != view) {
			panel.Restore();
			legacyByView.Remove(panel.View);
			panel.View = view;
			legacyByView[view] = panel;
		}
		panel.Seen = observedFrame;
		panel.Apply();
	}

	private static void ApplyLegacyLayouts()
	{
		foreach (var panel in legacyPlacements.Values) {
			if (panel.Seen == observedFrame - 1) panel.Apply();
			else panel.Restore();
		}
	}

	private static void ClearLegacyLayouts()
	{
		foreach (var panel in legacyPlacements.Values) { panel.Restore(); ExternalUiLayoutRegistry.Remove(panel.Id); }
		legacyPlacements.Clear();
		legacyByView.Clear();
		UnloadLegacyViewHooks();
	}
}
