using System;
using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input.Touch;
using Terraria;
using Terraria.GameContent.UI.Elements;
using Terraria.GameInput;
using Terraria.UI;

namespace MobileJoystick;

public sealed partial class MobileExternalUiSystem
{
	private static int foreignScrollFinger = -1;
	private static UIScrollbar foreignScrollBar;
	private static UIState foreignScrollState;
	private static float foreignScrollScale = 1f;
	private static float foreignScrollDragOffset;
	private static bool foreignPanelTouchActive;

	private static readonly Func<object, float> uiScrollbarViewSizeGet =
		CompileFieldGetter<float>(typeof(UIScrollbar).GetField("_viewSize", Flags));
	private static readonly Func<object, float> uiScrollbarMaxViewSizeGet =
		CompileFieldGetter<float>(typeof(UIScrollbar).GetField("_maxViewSize", Flags));
	private static readonly Func<object, Rectangle> uiScrollbarHandleRectGet =
		CompileZeroArgMethod<Rectangle>(typeof(UIScrollbar).GetMethod("GetHandleRectangle", Flags, null, Type.EmptyTypes, null));

	internal static bool OwnsForeignScrollContact(int id) => foreignScrollFinger >= 0 && foreignScrollFinger == id;
	internal static bool BlocksWorldClickThrough => foreignScrollFinger >= 0 || foreignPanelTouchActive || MobileModPopupTouch.Captured;

	internal static void ResetForeignTouchScroll()
	{
		foreignScrollFinger = -1;
		foreignScrollBar = null;
		foreignScrollState = null;
		foreignScrollDragOffset = 0f;
		foreignPanelTouchActive = false;
	}

	private static void UpdateForeignTouchScroll()
	{
		foreignPanelTouchActive = false;
		if (Main.dedServ || Main.gameMenu || Main.mapFullscreen || !Main.hasFocus
			|| Main.hideUI || Main.ingameOptionsWindow || Main.inFancyUI || MobileChatSystem.IsOpen
			|| MobileJoystickConfig.Instance is not { EnableMobileControls: true, EnableTouchInput: true }
			|| MobileTrackpad.Enabled || PlayerInput.UsingGamepad || MobileTouchInput.UsingKeyboardMouse) {
			ResetForeignTouchScroll();
			return;
		}

		TouchCollection touches = MobileTouchInput.GetState();
		if (touches.Count == 0) {
			foreignScrollFinger = -1;
			foreignScrollBar = null;
			foreignScrollState = null;
			return;
		}

		if (foreignScrollFinger >= 0) {
			bool found = false;
			foreach (var touch in touches) {
				if (touch.Id != foreignScrollFinger) continue;
				found = true;
				Vector2 pos = MobileJoystickInput.ScaleTouchPosition(touch.Position);
				UIElement root = foreignScrollBar;
				while (root?.Parent != null) root = root.Parent;
				bool attached = foreignScrollState != null && ReferenceEquals(root, foreignScrollState)
					&& InputInterfaceFor(foreignScrollState) != null;
				if (attached && touch.State != TouchLocationState.Invalid) {
					ApplyForeignScrollbarDrag(pos);
					SuppressWorldClickThrough();
				}
				if (!attached || touch.State is TouchLocationState.Invalid or TouchLocationState.Released) {
					foreignScrollFinger = -1;
					foreignScrollBar = null;
					foreignScrollState = null;
				}
				break;
			}
			if (!found) {
				foreignScrollFinger = -1;
				foreignScrollBar = null;
				foreignScrollState = null;
			}
		}

		if (foreignScrollFinger < 0 && !MobileModPopupTouch.Captured && (drawingInterfaces.Count > 0 || visibleInterfaces.Count > 0)) {
			foreach (var touch in touches) {
				if (touch.State != TouchLocationState.Pressed || MobileJoystickInput.ButtonOwnsContact(touch.Id) || MobileJoystickInput.IsStickFinger(touch.Id)
					|| MobileInventorySystem.OwnsContact(touch.Id) || MobileNpcDialogSystem.OwnsContact(touch.Id)) continue;
				Vector2 pos = MobileJoystickInput.ScaleTouchPosition(MobileTouchInput.UiPress(touch));
				if (!TryFindForeignScrollbar(pos, out UIScrollbar bar, out float scale, out var state)
					|| MobileJoystickInput.StartsOnHudControl(touch)) continue;
				if (!TryReadUiScrollbarMetrics(bar, out float viewPos, out float viewSize, out float maxViewSize, out Rectangle handleRect, includeHandleRect: true))
					continue;
				foreignScrollFinger = touch.Id;
				foreignScrollBar = bar;
				foreignScrollState = state;
				foreignScrollScale = scale;
				Vector2 uiPos = MobileSpriteLayerLayout.NativeScreenPoint(state, pos) / scale;
				CalculatedStyle inner = bar.GetInnerDimensions();
				bool hitHandle = handleRect.Width > 0 && handleRect.Height > 0
					&& uiPos.Y >= handleRect.Y - 12f && uiPos.Y <= handleRect.Bottom + 12f;
				foreignScrollDragOffset = hitHandle
					? uiPos.Y - handleRect.Y
					: (viewSize / Math.Max(1f, maxViewSize) * inner.Height) * 0.5f;
				if (!hitHandle) ApplyForeignScrollbarDrag(pos);
				SuppressWorldClickThrough();
				break;
			}
		}

		if (!HasAnyForeignPanels && !Main.playerInventory) return;

		// Protect Recipe Browser, Boss Checklist, Calamity, and other foreign mod UI panels
		// from leaking touch taps into world weapon swings / item uses.
		foreach (var touch in touches) {
			if (touch.State == TouchLocationState.Invalid || MobileJoystickInput.ButtonOwnsContact(touch.Id) || MobileJoystickInput.IsStickFinger(touch.Id)) continue;
			Vector2 pos = MobileJoystickInput.ScaleTouchPosition(touch.Position);
			if (BlocksInventory(pos) && !MobileJoystickInput.StartsOnHudControl(touch)) {
				foreignPanelTouchActive = true;
				if (Main.myPlayer >= 0 && Main.myPlayer < Main.maxPlayers) {
					Main.LocalPlayer.mouseInterface = true;
				}
				break;
			}
		}
	}

	private static void SuppressWorldClickThrough()
	{
		if (Main.myPlayer >= 0 && Main.myPlayer < Main.maxPlayers) {
			Main.LocalPlayer.mouseInterface = true;
		}
		Main.mouseLeft = false;
		PlayerInput.Triggers.Current.MouseLeft = false;
		PlayerInput.Triggers.JustPressed.MouseLeft = false;
	}

	private static void ApplyForeignScrollbarDrag(Vector2 screenPos)
	{
		if (foreignScrollBar == null) return;
		if (!TryReadUiScrollbarMetrics(foreignScrollBar, out _, out float viewSize, out float maxViewSize, out _, includeHandleRect: false)) return;
		CalculatedStyle inner = foreignScrollBar.GetInnerDimensions();
		if (inner.Height <= 1f) return;
		Vector2 uiPos = MobileSpriteLayerLayout.NativeScreenPoint(foreignScrollState, screenPos) / foreignScrollScale;
		float coord = (uiPos.Y - inner.Y) - foreignScrollDragOffset;
		foreignScrollBar.ViewPosition = MathHelper.Clamp(coord / inner.Height * maxViewSize, 0f, maxViewSize - viewSize);
	}

	private static bool TryReadUiScrollbarMetrics(UIScrollbar bar, out float viewPos, out float viewSize, out float maxViewSize, out Rectangle handleRect, bool includeHandleRect = true)
	{
		viewPos = bar.ViewPosition;
		viewSize = uiScrollbarViewSizeGet != null ? uiScrollbarViewSizeGet(bar) : 0f;
		maxViewSize = uiScrollbarMaxViewSizeGet != null ? uiScrollbarMaxViewSizeGet(bar) : 0f;
		handleRect = includeHandleRect && uiScrollbarHandleRectGet != null ? uiScrollbarHandleRectGet(bar) : Rectangle.Empty;
		return maxViewSize > viewSize + 0.001f;
	}

	private static readonly System.Collections.Generic.List<System.Predicate<UIState>> HandlesPanelScroll = new();

	private static bool TryFindForeignScrollbar(Vector2 screenPoint, out UIScrollbar scrollbar, out float scale, out UIState state)
	{
		state = null;
		scrollbar = null;
		scale = 1f;
		// A self-drawn panel or a non-Terraria framework can cover a native scrollbar.
		if (FrontmostPanel(screenPoint, out var topHit, out var topPoint) is { } front) {
			state = front.Interface?.CurrentState;
			if (state == null || HandlesPanelScroll.Exists(handles => handles(front.Interface.CurrentState))) return false;
			scale = front.Scale;
			scrollbar = FindHitUiScrollbar(topHit, topPoint);
			return scrollbar != null;
		}
		if (HitsLegacyView(screenPoint) || HitsSilkyPanel(drawingSilkyPanels, screenPoint) || HitsSilkyPanel(visibleSilkyPanels, screenPoint)) return false;
		// Also allow the padded grip of an otherwise empty viewport.
		for (int pass = 0; pass < 2; pass++) {
			var panels = pass == 0 ? drawingInterfaces : visibleInterfaces;
			for (int i = panels.Count - 1; i >= 0; i--) {
				var panel = panels[i];
				if (!ReferenceEquals(panel.Interface.CurrentState, panel.State) || !layerOrder.ContainsKey(panel.LayerName)
					|| pass == 1 && finishedLayers.Contains(panel.LayerName)) continue;
				using var scope = new MobileUiScale.ViewportScope(panel.Scale, setInput: false);
				Vector2 uiPoint = MobileModPopupTouch.LocalPoint(MobileSpriteLayerLayout.NativeScreenPoint(panel.State, screenPoint), panel.Scale);
				UIElement hit = panel.State.GetElementAt(uiPoint);
				if (hit == null) continue;
				if (!HandlesPanelScroll.Exists(handles => handles(panel.State))) {
					scrollbar = FindHitUiScrollbar(hit, uiPoint);
					if (scrollbar != null) {
						scale = panel.Scale;
						state = panel.State;
						return true;
					}
				}
				// A control in the foreground owns its tap even when a scrollbar lies behind it.
				if (hit != panel.State && !IsViewportContainer(hit, panel.State, panel.Scale)) return false;
			}
		}
		return false;
	}

	private static UIScrollbar FindHitUiScrollbar(UIElement hit, Vector2 uiPoint)
	{
		for (UIElement element = hit; element != null; element = element.Parent) {
			if (element is UIScrollbar direct)
				return TryReadUiScrollbarMetrics(direct, out _, out _, out _, out _, includeHandleRect: false) ? direct : null;
		}
		// Expand into the bar's own container, but never over a neighbouring control.
		foreach (UIElement child in hit.Children) {
			if (child is UIScrollbar bar && !bar.IgnoresMouseInteraction) {
				CalculatedStyle dims = bar.GetDimensions();
				if (dims.Width > 1f && dims.Height > 1f) {
					// Generous touch hitbox around thin desktop UIScrollbars (Recipe Browser, Boss Checklist, Calamity, etc.).
					const float padX = 24f;
					const float padY = 8f;
					if (uiPoint.X >= dims.X - padX && uiPoint.X <= dims.X + dims.Width + padX
						&& uiPoint.Y >= dims.Y - padY && uiPoint.Y <= dims.Y + dims.Height + padY
						&& TryReadUiScrollbarMetrics(bar, out _, out _, out _, out _, includeHandleRect: false)) {
						return bar;
					}
				}
			}
		}
		return null;
	}
}
