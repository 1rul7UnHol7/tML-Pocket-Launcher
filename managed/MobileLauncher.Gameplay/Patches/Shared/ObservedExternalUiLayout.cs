using System;
using System.Collections.Generic;
using System.Reflection;
using System.Runtime.CompilerServices;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameInput;
using Terraria.ModLoader;
using Terraria.UI;

namespace MobileJoystick;

public sealed partial class MobileExternalUiSystem
{
	private static readonly Dictionary<string, ObservedPanel> observedPanels = new(StringComparer.Ordinal);
	private static readonly ConditionalWeakTable<UIElement, ObservedPanel> observedElements = new();
	private static readonly Dictionary<(Type, string), string> panelOwners = new();
	private static readonly HashSet<string> savedLayoutOwners = new(StringComparer.Ordinal);
	private static readonly HashSet<string> activeObservedOwners = new(StringComparer.Ordinal);
	private static MobileInterfaceLayoutProfile cachedOwnersProfile;
	private static Dictionary<string, MobileInterfaceRegionLayout> cachedOwnersEntries;
	private static int cachedOwnersVersion = -1;
	private static int cachedOwnersCount = -1;
	private static int observedFrame;

	internal static void InvalidateSavedLayoutOwners()
	{
		cachedOwnersProfile = null;
		cachedOwnersEntries = null;
		cachedOwnersVersion = -1;
		cachedOwnersCount = -1;
	}

	private static void RefreshSavedLayoutOwners()
	{
		MobileInterfaceLayoutProfile profile = MobileMenuSystem.InterfaceLayoutDraft ?? MobileJoystickConfig.Instance?.InterfaceLayout;
		int version = profile?.Version ?? 0;
		var entries = profile?.ExternalElements;
		int count = entries?.Count ?? 0;
		if (ReferenceEquals(profile, cachedOwnersProfile)
			&& ReferenceEquals(entries, cachedOwnersEntries)
			&& version == cachedOwnersVersion
			&& count == cachedOwnersCount) return;
		cachedOwnersProfile = profile;
		cachedOwnersEntries = entries;
		cachedOwnersVersion = version;
		cachedOwnersCount = count;
		savedLayoutOwners.Clear();
		if (entries == null || count == 0) return;
		foreach (string id in entries.Keys) {
			if (string.IsNullOrEmpty(id)) continue;
			// Match all ID formats: "{owner}.UI.{...}", "{owner}.SpriteLayer/{...}", "{owner}.Legacy/{...}".
			int idx = id.IndexOf(".UI.", StringComparison.Ordinal);
			if (idx < 0) idx = id.IndexOf(".SpriteLayer/", StringComparison.Ordinal);
			if (idx < 0) idx = id.IndexOf(".Legacy/", StringComparison.Ordinal);
			if (idx > 0) savedLayoutOwners.Add(id[..idx]);
		}
	}

	private static string PanelOwner(object root, string layer)
	{
		var key = (root.GetType(), layer);
		if (panelOwners.TryGetValue(key, out string owner)) return owner;
		int colon = layer?.IndexOf(':') ?? -1;
		if (colon > 0 && ModLoader.TryGetMod(layer[..colon].Trim(), out var named)) owner = named.Name;
		else foreach (var mod in ModLoader.Mods) if (mod.Code == key.Item1.Assembly) { owner = mod.Name; break; }
		return panelOwners[key] = owner;
	}

	private sealed class ObservedPanel
	{
		internal readonly string Id;
		internal UIElement Element, Root;
		internal int LastDraw;
		internal bool Unscaled;
		private float Pixels => Unscaled ? 1f : MobileUiScale.CurrentScale;
		private readonly ExternalUiElementScale sizing = new();
		private bool moved;
		private StyleDimension originalLeft, originalTop, appliedLeft, appliedTop;

		private static bool Same(StyleDimension a, StyleDimension b) => a.Pixels == b.Pixels && a.Percent == b.Percent;

		private bool CaptureAnchor()
		{
			bool leftChanged = !moved || !Same(Element.Left, appliedLeft);
			bool topChanged = !moved || !Same(Element.Top, appliedTop);
			if (leftChanged) originalLeft = Element.Left;
			if (topChanged) originalTop = Element.Top;
			return leftChanged || topChanged;
		}

		internal ObservedPanel(string id) { Id = id; }
		internal Rectangle Bounds() => PanelBounds(Element, Pixels);
		internal bool Visible() => LastDraw == observedFrame && Element?.Parent != null && DrewRoot(Root) && !MobileSpriteLayerLayout.HasPlacedLayer(Root);

		internal void Apply()
		{
			if (Element?.Parent == null) return;
			var layout = MobileJoystickConfig.Instance?.EnableMobileControls == true ? ExternalUiLayoutRegistry.Layout(Id) : null;
			if (layout == null) { Restore(); return; }
			int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
			if (width <= 0 || height <= 0) return;
			// A mod may assign Left/Top without recalculating. Measure the new
			// anchor before computing our delta so it cannot accumulate per frame.
			bool anchorChanged = CaptureAnchor();
			moved = true;
			sizing.Set(Element, layout.Scale);
			if (anchorChanged) Element.Recalculate();
			var style = Element.GetOuterDimensions();
			float ui = Math.Max(.01f, Pixels);
			Vector2 size = new(style.Width, style.Height);
			Vector2 delta = ExternalUiTransform.ForLayout(layout, style.Position() + size * .5f,
				size, new Vector2(width, height) / ui, reflowed: true).Offset;
			if (Math.Abs(delta.X) >= .01f || Math.Abs(delta.Y) >= .01f) {
				Element.Left.Pixels += delta.X; Element.Top.Pixels += delta.Y;
				appliedLeft = Element.Left; appliedTop = Element.Top;
				Element.Recalculate();
			} else {
				appliedLeft = Element.Left; appliedTop = Element.Top;
			}
		}

		internal void Restore()
		{
			if (!moved) return;
			CaptureAnchor();
			sizing.Restore();
			Element.Left = originalLeft; Element.Top = originalTop;
			if (Element.Parent != null) Element.Recalculate();
			moved = false;
		}
	}

	private static void ApplyObservedBeforeInput(UIState state)
	{
		if (state == null || observedPanels.Count == 0) return;
		foreach (var panel in observedPanels.Values)
			if (panel.Root == state && panel.LastDraw == observedFrame && panel.Element?.Parent != null)
				panel.Apply();
	}

	private static void ObserveRoot(UIElement root, string layer)
	{
		if (!MobileMenuSystem.DrawingModLayout && observedPanels.Count == 0 && ExternalLayoutCount == 0) return;
		string owner = PanelOwner(root, layer);
		if (owner == null) return;
		if (root is UIState state) MobileSpriteLayerLayout.ObserveState(state);
		if (!MobileMenuSystem.DrawingModLayout) {
			RefreshSavedLayoutOwners();
			if (!savedLayoutOwners.Contains(owner) && !activeObservedOwners.Contains(owner)) return;
		}
		var screen = new Rectangle(0, 0, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		ObserveChildren(root, root, owner, layer, screen);
	}

	private static int ExternalLayoutCount => (MobileMenuSystem.InterfaceLayoutDraft ?? MobileJoystickConfig.Instance?.InterfaceLayout)?.ExternalElements?.Count ?? 0;

	private static void ObserveChildren(UIElement root, UIElement parent, string owner, string layer, Rectangle screen)
	{
		foreach (var child in parent.Children) {
			if (child.IgnoresMouseInteraction) continue;
			var bounds = PanelBounds(child);
			if ((CoversViewport(bounds, screen) || IsViewportContainer(child, root, Main.UIScale)) && !observedElements.TryGetValue(child, out _)) {
				ObserveChildren(root, child, owner, layer, screen);
				continue;
			}
			if (bounds.Width < 2 || bounds.Height < 2) continue;
			if (observedElements.TryGetValue(child, out var existing) && existing.Root == root) {
				existing.LastDraw = observedFrame;
				existing.Unscaled = drawingUnscaled;
				existing.Apply();
				MobileSpriteLayerLayout.ObservePanel(root, existing.Id);
				continue;
			}
			if (HasNativeAdapter(child, owner)) {
				MobileSpriteLayerLayout.PreferElementAdapter();
				continue;
			}
			string path = ElementPath(root, child);
			string id = $"{owner}.UI.{root.GetType().FullName}/{path}";
			if (!observedPanels.TryGetValue(id, out var panel)) {
				panel = new ObservedPanel(id) { Element = child, Root = root, Unscaled = drawingUnscaled };
				string title = layer.Contains(':') ? layer[(layer.IndexOf(':') + 1)..].Trim() : layer;
				string label = title + " / " + path[(path.LastIndexOf('/') + 1)..];
				if (!ExternalUiLayoutRegistry.RegisterProfile(id, "ModUI", panel.Visible, panel.Bounds, panel.Apply, true, label)) continue;
				observedPanels.Add(id, panel);
				activeObservedOwners.Add(owner);
			} else if (panel.Element != child) {
				panel.Restore();
				observedElements.Remove(panel.Element);
			}
			panel.Element = child; panel.Root = root; panel.LastDraw = observedFrame; panel.Unscaled = drawingUnscaled;
			observedElements.Remove(child);
			observedElements.Add(child, panel);
			panel.Apply();
			MobileSpriteLayerLayout.ObservePanel(root, panel.Id);
		}
	}

	private static bool HasNativeAdapter(UIElement element, string owner)
	{
		foreach (var adapter in ExternalUiLayoutRegistry.Registered)
			if (adapter.ModName == owner && adapter.NativeElement?.Invoke() == element) return true;
		return false;
	}

	private static string ElementPath(UIElement root, UIElement child)
	{
		var parent = child.Parent;
		string name = null;
		// Prefer a mod's named field or auto-property over a child index which changes when a sibling closes.
		for (Type type = parent.GetType(); type != null && type != typeof(UIElement) && name == null; type = type.BaseType) {
			foreach (var field in type.GetFields(BindingFlags.Instance | BindingFlags.DeclaredOnly | BindingFlags.Public | BindingFlags.NonPublic)) {
				if (!typeof(UIElement).IsAssignableFrom(field.FieldType) || !ReferenceEquals(field.GetValue(parent), child)) continue;
				name = field.Name;
				if (name.StartsWith('<') && name.IndexOf('>') is int end && end > 1) name = name[1..end];
				break;
			}
		}
		if (name == null) {
			int index = 0;
			foreach (var sibling in parent.Children) {
				if (sibling == child) break;
				if (sibling.GetType() == child.GetType()) index++;
			}
			name = child.GetType().Name + "[" + index + "]";
		}
		return parent == root ? name : ElementPath(root, parent) + "/" + name;
	}

	private static void ClearObservedLayouts()
	{
		foreach (var panel in observedPanels.Values) { panel.Restore(); ExternalUiLayoutRegistry.Remove(panel.Id); }
		observedPanels.Clear(); observedElements.Clear(); panelOwners.Clear();
		savedLayoutOwners.Clear(); activeObservedOwners.Clear();
		InvalidateSavedLayoutOwners();
	}
}
