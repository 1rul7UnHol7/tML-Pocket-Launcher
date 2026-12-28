using System;
using System.Collections;
using System.Collections.Generic;
using System.Reflection;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameInput;
using Terraria.UI;

namespace MobileJoystick;

internal readonly record struct ExternalUiBounds(string Name, Rectangle Bounds, string AdapterId = null, string ModName = null)
{
	internal LegacyUiButton Button { get; init; }
	internal LegacyUiButton ItemSlot { get; init; }
}

public sealed partial class MobileExternalUiSystem
{
	internal static void CollectBounds(List<ExternalUiBounds> result)
	{
		result.Clear();
		if (MobileJoystickInput.UseNativeInterface || Main.gameMenu || Main.mapFullscreen || Main.hideUI || MobileJoystickConfig.Instance?.EnableMobileControls != true) return;
		var screen = new Rectangle(0, 0, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		if (screen.Width <= 0 || screen.Height <= 0) return;

		foreach (var adapter in ExternalUiLayoutRegistry.Registered)
			if (adapter.Visible)
				AddBounds(result, adapter.Name, adapter.Bounds, screen, adapter.Id, adapter.ModName);
		foreach (var panel in drawingLegacyBounds) AddBounds(result, panel.Name, panel.Bounds, screen, modName: panel.ModName);

		foreach (var panel in drawingRoots) {
			if (!panel.Available) continue;
			var root = panel.Root;
			string owner = PanelOwner(root, panel.LayerName);
			if (panel.Interface == null && !IsViewportContainer(root, root, panel.Scale)) {
				var b = root.GetDimensions();
				AddBounds(result, panel.LayerName, MobileSpriteLayerLayout.ScreenBounds(root, ScreenBounds(b.X, b.Y, b.Width, b.Height, panel.Scale)), screen, modName: owner);
			} else CollectTerrariaChildren(result, root, panel.LayerName, panel.Scale, screen, owner);
		}
		CollectSilkyBounds(result, screen);
		// Fading messages are useful in the layout preview, but do not own touches.
		if (MobileChatSystem.TryGetClosedHistoryBounds(screen, out var history))
			result.Add(new ExternalUiBounds("Closed chat history", history));
	}

	private static void CollectTerrariaChildren(List<ExternalUiBounds> result, UIElement root, string name,
		float scale, Rectangle screen, string modName, UIElement parent = null)
	{
		foreach (UIElement child in (parent ?? root).Children) {
			if (child.IgnoresMouseInteraction) continue;
			CalculatedStyle style = child.GetDimensions();
			Rectangle bounds = ScreenBounds(style.X, style.Y, style.Width, style.Height, scale);
			if (CoversViewport(bounds, screen) || IsViewportContainer(child, root, scale)) {
				CollectTerrariaChildren(result, root, name, scale, screen, modName, child);
				continue;
			}
			AddBounds(result, name, MobileSpriteLayerLayout.ScreenBounds(root, bounds), screen, modName: modName);
		}
	}

	// Plain UIElements are often just a parent for a mod's HUD buttons. A fixed
	// padding in UI units can exceed the normal viewport tolerance on small screens.
	// Only pass through the empty canvas. GetElementAt still returns its children.
	private static readonly Func<object, Delegate>[] canvasHandlers = Array.ConvertAll(
		new[] { nameof(UIElement.OnLeftMouseDown), nameof(UIElement.OnLeftMouseUp), nameof(UIElement.OnLeftClick),
			nameof(UIElement.OnLeftDoubleClick), nameof(UIElement.OnScrollWheel) },
		name => CompileFieldGetter<Delegate>(typeof(UIElement).GetField(name, Flags)));

	private static bool IsPaddedCanvas(UIElement element, Rectangle bounds, Rectangle screen, float scale)
	{
		if (element.GetType() != typeof(UIElement) || Main.playerInventory || Main.inFancyUI || Main.ingameOptionsWindow)
			return false;
		int padding = (int)MathF.Ceiling(16f * scale);
		if (!CoversViewport(bounds, screen, padding)) return false;
		foreach (var handler in canvasHandlers)
			if (handler == null || handler(element) != null) return false;
		return true;
	}

	private static bool CoversViewport(Rectangle bounds, Rectangle screen, int? padding = null)
	{
		// A mod canvas may leave a small inset on all four edges. Only its
		// children occupy HUD space; include that inset and UI-to-pixel rounding.
		int inset = padding ?? Math.Clamp(Math.Min(screen.Width, screen.Height) / 100, 2, 16);
		return bounds.Left <= screen.Left + inset && bounds.Top <= screen.Top + inset
			&& bounds.Right >= screen.Right - inset && bounds.Bottom >= screen.Bottom - inset;
	}

	private static Rectangle ScreenBounds(float x, float y, float width, float height, float scale)
		=> ExternalUiTransform.Identity.Bounds(new Vector2(x, y), new Vector2(width, height), scale);

	private static void AddBounds(List<ExternalUiBounds> result, string name, Rectangle bounds, Rectangle screen, string adapterId = null, string modName = null)
	{
		bounds = Rectangle.Intersect(bounds, screen);
		if (bounds.Width <= 1 || bounds.Height <= 1) return;
		foreach (var existing in result)
			if (existing.ModName == modName && existing.Bounds.Contains(bounds) && (adapterId == null
				? existing.AdapterId != null || existing.Name == name : existing.AdapterId == adapterId)) return;
		result.Add(new ExternalUiBounds(name, bounds, adapterId, modName));
	}
}
