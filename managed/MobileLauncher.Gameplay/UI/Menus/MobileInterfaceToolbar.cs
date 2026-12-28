using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.GameInput;

namespace MobileJoystick;

public partial class MobileMenuSystem
{
	private static Color InterfaceGold => FargoPalette.Active ? FargoPalette.Highlight
		: PcUiPalette.Active ? PcUiPalette.Focus : new Color(255, 214, 132);
	private static Color InterfaceText => PcUiPalette.Active ? PcUiPalette.Text : InterfaceGold;
	private static Color InterfaceAccent => FargoPalette.Active ? FargoPalette.Accent
		: UiTextureAssets.Source == UiTextureSource.Calamity ? new Color(255, 166, 97)
		: MobileInterfaceSkin.Active ? PcUiPalette.Accent : new Color(99, 227, 207);
	private static Color InterfaceInk => UiTextureAssets.Source switch {
		UiTextureSource.Calamity => new Color(41, 16, 30),
		UiTextureSource.Fargo => FargoPalette.Ink,
		UiTextureSource.Pe => new Color(15, 24, 38),
		_ => PcUiPalette.Backdrop
	};
	private static Color InterfaceMuted => FargoPalette.Active ? FargoPalette.Muted
		: PcUiPalette.Active ? PcUiPalette.Muted
		: UiTextureAssets.Source == UiTextureSource.Calamity ? new Color(225, 188, 184) : new Color(179, 199, 215);

	private static string InterfacePresetName()
	{
		var config = MobileJoystickConfig.Instance;
		if (config.ControlLayout != MobileControlLayoutMode.Custom) return T(config.ControlLayout.ToString());
		int slot = Math.Clamp(config.ActiveCustomPresetIndex, 0, MobileCustomControls.PresetCount - 1);
		var name = config.CustomPresets[slot]?.Name;
		return CustomPresetLabel(slot, string.IsNullOrWhiteSpace(name) ? "Custom " + (slot + 1) : name);
	}

	private void DrawInterfaceLayoutEditor(SpriteBatch sb)
	{
		int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
		float s = Math.Min(layout.Scale, width / 900f);
		if (ModUiPickerOpen) { DrawModUiPicker(sb, width, height, s); return; }
		if (layerPicker != null) { DrawModUiLayerPicker(sb, width, height); return; }
		if (inventoryTexturesOpen) { DrawInventoryTextures(sb, width, height, s); return; }
		if (inventoryPagePickerOpen) { DrawInventoryPagePicker(sb, width, height, s); return; }

		// Preserve usable targets at the smallest game UI preference.
		float scale = Math.Max(s, Math.Min(width / 1360f, height / 760f));
		InterfaceToolbarLayout Arrange() => new(width, height, scale, interfaceToolbarHidden,
			interfaceEditor.InventoryView || interfaceEditor.ExternalView, dockPosition);
		var bar = Arrange();
		layout = new MobileMenuLayout(layout, bar.Scale);
		Vector2 contact = released ? clickReleasePosition : pointer;
		Vector2 start = released ? clickPressPosition : pressPosition;
		if (pressed && !editorInputBlocked && bar.Bounds.Contains(start.ToPoint())) {
			dockGrabOffset = start - bar.Bounds.Location.ToVector2();
			dockGesture = !interfaceToolbarHidden && CanScaleInterfaceSelection && bar.ScaleHit.Contains(start.ToPoint())
				? DockGesture.SliderPressed : DockGesture.Pressed;
		}
		bool beginScale = false;
		if (dockGesture is DockGesture.Pressed or DockGesture.SliderPressed) {
			Vector2 delta = contact - start;
			float threshold = Math.Max(5f, 8f * bar.Scale);
			bool moved = delta.LengthSquared() >= threshold * threshold;
			if (dockGesture == DockGesture.SliderPressed && (moved ? Math.Abs(delta.X) >= Math.Abs(delta.Y) : released)) {
				dockGesture = DockGesture.Scaling;
				beginScale = true;
			}
			else if (moved) dockGesture = DockGesture.Moving;
		}
		if (dockGesture == DockGesture.Moving) {
			Vector2 target = Vector2.Clamp(contact - dockGrabOffset, Vector2.Zero, bar.Travel);
			dockPosition = target / Vector2.Max(Vector2.One, bar.Travel);
			bar = Arrange();
		}
		if (dockGesture is DockGesture.Moving or DockGesture.Scaling) consumed = true;
		interfaceToolbarArea = bar.Bounds;
		DrawInterfaceLayoutOverlay(sb, width, height);
		DrawInterfaceBarFrame(sb, bar);
		if (interfaceToolbarHidden) {
			if (Hit(bar.Bounds)) interfaceToolbarHidden = false;
		}
		else {
			if (DrawInterfaceScenes(sb, bar)) return;
			if (DrawInterfaceCommands(sb, bar)) return;
			if (DrawInterfaceSelection(sb, bar)) return;
			DrawInterfaceScale(sb, bar, width, height, beginScale, contact.X);
			if (DrawInterfaceReset(sb, bar, width, height)) return;
		}
		UpdateInterfaceRegionGesture(width, height, bar.Scale);
	}

	private void DrawInterfaceBarFrame(SpriteBatch sb, InterfaceToolbarLayout bar)
	{
		var pixel = TextureAssets.MagicPixel.Value;
		bool pc = PcUiPalette.Active;
		if (!pc) {
			var shadow = bar.Bounds;
			shadow.Offset(0, Math.Max(2, (int)(4 * bar.Scale)));
			sb.Draw(pixel, shadow, Color.Black * .32f);
		}
		MobileMenuFrame.DrawMenuPanel(sb, "Panel", bar.Bounds, Color.White, bar.Scale, 12);
		if (!pc) {
			var inner = bar.Bounds;
			inner.Inflate(-(int)(6 * bar.Scale), -(int)(6 * bar.Scale));
			sb.Draw(pixel, inner, InterfaceInk * .84f);
		}
		for (int y = 0; y < 3; y++) for (int x = 0; x < 2; x++)
			sb.Draw(pixel, bar.At(15 + x * 6, (interfaceToolbarHidden ? 19 : 23) + y * 7, 3, 4), InterfaceText * .76f);
		int top = interfaceToolbarHidden ? 6 : 9;
		Label(sb, T("InterfaceEditTitle"), bar.At(35, top, 114, 23), .87f, false, InterfaceText, display: true);
		Label(sb, InterfacePresetName(), bar.At(35, top + 23, 114, 21), .69f, false, InterfaceMuted);
		if (interfaceToolbarHidden) {
			DrawFoldMark(sb, bar.At(150, 6, 42, 44), true);
			return;
		}
		Color divider = pc ? PcUiPalette.Accent : InterfaceGold;
		sb.Draw(pixel, bar.At(14, 60, 940, 1), divider * .34f);
		if (!pc) sb.Draw(pixel, bar.At(14, 61, 940, 1), Color.Black * .64f);
		sb.Draw(pixel, bar.At(149, 16, 2, 32), divider * .27f);
		sb.Draw(pixel, bar.At(566, 16, 2, 32), divider * .27f);
		sb.Draw(pixel, bar.At(716, 16, 2, 32), divider * .27f);
	}

	private void DrawFoldMark(SpriteBatch sb, Rectangle r, bool up)
	{
		int unit = Math.Max(1, (int)MathF.Round(3 * layout.Scale));
		for (int i = -3; i <= 3; i++) {
			int y = (Math.Abs(i) - 2) * (up ? 1 : -1);
			sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(r.Center.X + i * unit - unit / 2,
				r.Center.Y + y * unit - unit / 2, unit, unit * 2), EditorPressed(r) ? Color.White : InterfaceText);
		}
	}

	private static void InterfaceIcon(SpriteBatch sb, Texture2D icon, Point center, int size, float alpha = 1f)
	{
		float fit = size / (float)Math.Max(icon.Width, icon.Height);
		int w = Math.Max(1, (int)MathF.Round(icon.Width * fit)), h = Math.Max(1, (int)MathF.Round(icon.Height * fit));
		sb.Draw(icon, new Rectangle(center.X - w / 2, center.Y - h / 2, w, h), Color.White * alpha);
	}

	private bool DrawInterfaceScenes(SpriteBatch sb, InterfaceToolbarLayout bar)
	{
		int current = interfaceEditor.ExternalView ? 3 : pauseEditorView ? 2 : interfaceEditor.InventoryView ? 1 : 0;
		for (int i = 0; i < 4; i++) {
			var (key, glyph) = i switch {
				0 => ("VanillaUI", "MenuChrome/Tab1"),
				1 => ("Inventory", "MobileInventory/Bag"),
				2 => ("InterfacePauseScene", null),
				_ => ("ModUI", "MobileMenu/EditorGear")
			};
			Rectangle tab = bar.Tab(i);
			bool active = i == current, enabled = i != 1 || MobileInventorySystem.CanEditMobileInventory;
			var pixel = TextureAssets.MagicPixel.Value;
			if (active || enabled && EditorPressed(tab))
				sb.Draw(pixel, tab, InterfaceAccent * (EditorPressed(tab) ? .26f : .14f));
			if (active) sb.Draw(pixel, bar.At(162 + i * 102, 52, 88, 3), InterfaceAccent);
			int space = 0;
			if (i == 2) {
				space = (int)(31 * bar.Scale);
				for (int j = 0; j < 2; j++) {
					int x = 156 + i * 102 + 11 + j * 10;
					if (!PcUiPalette.Active) sb.Draw(pixel, bar.At(x - 2, 21, 10, 22), Color.Black * .72f);
					sb.Draw(pixel, bar.At(x, 23, 6, 18), active ? InterfaceAccent : InterfaceText);
					if (!PcUiPalette.Active) sb.Draw(pixel, bar.At(x, 23, 4, 3), Color.White * .7f);
				}
			}
			else if (UiTextureAssets.HasAsset(glyph)) {
				space = (int)(31 * bar.Scale);
				InterfaceIcon(sb, UiTextureAssets.Request(glyph).Value,
					new Point(tab.X + (int)(19 * bar.Scale), tab.Center.Y), (int)(26 * bar.Scale), enabled ? (active ? 1f : .8f) : .36f);
			}
			Label(sb, T(key), new Rectangle(tab.X + space, tab.Y, tab.Width - space, tab.Height), .81f, true,
				!enabled ? Color.Gray : active ? InterfaceAccent : Color.White);
			if (!enabled || !Hit(tab)) continue;
			if (i == 3) { OpenModUiPicker(); return true; }
			if (active) continue;
			ClearInterfaceControlSelection();
			pauseEditorView = i == 2;
			interfaceEditor.ExternalView = false;
			interfaceEditor.InventoryView = i == 1;
			interfaceEditor.Selected = i switch {
				1 => MobileInterfaceRegion.InventoryLeftPanel,
				2 => MobileInterfaceRegion.PauseMenu,
				_ => MobileInterfaceRegion.Hotbar
			};
			if (interfaceEditor.InventoryView) {
				inventoryGroupMode = true;
				selectedElementId = null;
				MobileInventorySystem.EnsureEditorInventoryPanels();
				SetCurrentInventoryEditorPage();
			}
			return true;
		}
		return false;
	}

	private bool DrawInterfaceCommands(SpriteBatch sb, InterfaceToolbarLayout bar)
	{
		void Tool(Rectangle target, string glyph, bool enabled) {
			if (enabled && EditorPressed(target)) sb.Draw(TextureAssets.MagicPixel.Value, target, InterfaceAccent * .18f);
			if (UiTextureAssets.HasAsset(glyph))
				InterfaceIcon(sb, UiTextureAssets.Request(glyph).Value, target.Center, (int)(28 * bar.Scale), enabled ? 1f : .35f);
			else if (target == bar.Background)
				Label(sb, T("Background"), target, .64f, true, showEditorBackground ? InterfaceAccent : InterfaceMuted);
			else {
				var arrow = Texture("Back");
				sb.Draw(arrow, target.Center.ToVector2(), null, Color.White * (enabled ? 1f : .35f), 0f,
					arrow.Size() * .5f, 22f * bar.Scale / Math.Max(arrow.Width, arrow.Height),
					target == bar.Redo ? SpriteEffects.FlipHorizontally : SpriteEffects.None, 0f);
			}
		}
		Tool(bar.Background, showEditorBackground ? "MobileInventory/VisibilityOn" : "MobileInventory/VisibilityOff", true);
		Tool(bar.Undo, "MobileMenu/EditorUndo", interfaceEditor.CanUndo);
		Tool(bar.Redo, "MobileMenu/EditorRedo", interfaceEditor.CanRedo);
		DrawEditorFooterButton(sb, bar.Discard, "EditorDiscard", T("Discard"));
		DrawEditorFooterButton(sb, bar.Apply, "EditorApply", T("Apply"));
		DrawFoldMark(sb, bar.Collapse, false);
		if (Hit(bar.Collapse)) { interfaceToolbarHidden = true; return true; }
		if (Hit(bar.Discard)) { LeaveInterfaceEditor(); return true; }
		if (Hit(bar.Apply)) { ApplyInterfaceLayout(); return true; }
		if (Hit(bar.Background)) showEditorBackground = !showEditorBackground;
		if (interfaceEditor.CanUndo && Hit(bar.Undo)) interfaceEditor.Undo();
		if (interfaceEditor.CanRedo && Hit(bar.Redo)) interfaceEditor.Redo();
		return false;
	}

	private bool DrawInterfaceSelection(SpriteBatch sb, InterfaceToolbarLayout bar)
	{
		var box = bar.Selection;
		sb.Draw(TextureAssets.MagicPixel.Value, box, InterfaceAccent * (EditorPressed(box) ? .22f : .09f));
		sb.Draw(TextureAssets.MagicPixel.Value, bar.At(12, 73, 3, 32), InterfaceAccent);
		if (interfaceEditor.InventoryView && !interfaceEditor.ExternalView && DrawInventoryEditorTools(sb, bar)) return true;
		if (EditingElements) {
			DrawElementSelection(sb, box);
			return false;
		}
		if (interfaceEditor.ExternalView) {
			Label(sb, interfaceEditor.SelectedModDisplayName, bar.ModName, .77f, true, InterfaceMuted);
			if (MobileInventorySystem.CanEditMobileInventory) {
				DrawEditorSurface(sb, bar.ModScene);
				Label(sb, T(interfaceEditor.InventoryView ? "InsideInventory" : "OutsideInventory") + "  ›", bar.ModScene, .74f, true);
				if (Hit(bar.ModScene)) {
					interfaceEditor.InventoryView = !interfaceEditor.InventoryView;
					if (interfaceEditor.InventoryView) MobileInventorySystem.EnsureEditorInventoryPanels();
					interfaceEditor.CaptureExternalSelection(null);
					return true;
				}
			}
			string name = interfaceEditor.SelectedExternalUi?.Name;
			Label(sb, name == null ? T("NoEditableModUi") : name + "  ›", box, .77f, true, InterfaceAccent);
			if (Hit(box)) CycleExternalUiSelection();
		}
		else {
			var choices = interfaceEditor.SceneRegions;
			var control = interfaceEditor.Control(interfaceControlId);
			string name = control == null
				? choices.Length == 0 ? "—" : InterfaceRegionName(interfaceEditor.Selected)
				: PropertyControlName(control);
			Label(sb, name + (control == null && choices.Length > 1 ? "  ›" : ""), box, .75f, true, InterfaceAccent);
			if (control != null && Hit(box)) ClearInterfaceControlSelection();
			if (control == null && choices.Length > 1 && Hit(box))
				interfaceEditor.Selected = choices[(Array.IndexOf(choices, interfaceEditor.Selected) + 1) % choices.Length];
		}
		return false;
	}

	private void DrawInterfaceScale(SpriteBatch sb, InterfaceToolbarLayout bar, int width, int height, bool beginScale, float contactX)
	{
		if (interfaceEditor.Control(interfaceControlId) is { } control) {
			var button = Rectangle.Union(bar.Size, bar.Factor);
			DrawEditorSurface(sb, button, control.ModUiLayer != null);
			Label(sb, T("ModUiLayer") + " · " + DirectionLabel(control.ModUiLayer) + "  ›", button, .74f, true, InterfaceAccent);
			if (Hit(button)) OpenInterfaceLayerPicker(control);
			return;
		}
		var adapter = interfaceEditor.ExternalView ? interfaceEditor.SelectedExternalUi : null;
		bool enabled = CanScaleInterfaceSelection;
		if (!enabled) {
			Label(sb, T("MoveOnly"), Rectangle.Union(bar.Size, bar.Factor), .76f, true, InterfaceMuted);
			return;
		}
		var track = bar.Track;
		float max = interfaceEditor.ExternalView || EditingElements ? 2f : interfaceEditor.MaximumScale(interfaceEditor.Selected, width, height);
		float value = EditingElements ? interfaceEditor.ElementScale(selectedElementId)
			: interfaceEditor.ExternalView ? adapter.Scale : interfaceEditor.Resolve(interfaceEditor.Selected, width, height).Scale;
		if (beginScale) {
			if (EditingElements) CaptureElementGeometry(selectedElement);
			interfaceEditor.BeginGesture();
		}
		if (dockGesture == DockGesture.Scaling && (down || released)) {
			value = MathHelper.Lerp(.5f, max, Math.Clamp((contactX - track.X) / track.Width, 0f, 1f));
			if (interfaceEditor.ExternalView) adapter.Resize(value);
			else if (EditingElements) interfaceEditor.PlaceElement(selectedElementId, selectedElement.Panel, interfaceGestureCenter, value, elementBaseSize, width, height);
			else interfaceEditor.SetScale(interfaceEditor.Selected, value, width, height, false);
		}
		Label(sb, T("Size"), bar.Size, .78f, true, InterfaceMuted);
		MobileMenuFrame.Draw(sb, Texture("EditorSliderTrack"), track, Color.White, bar.Scale, 6);
		float t = Math.Clamp((value - .5f) / Math.Max(.001f, max - .5f), 0f, 1f);
		int x = track.X + (int)(t * track.Width);
		int h = Math.Max(2, (int)(4 * bar.Scale)), inset = Math.Max(1, (int)(4 * bar.Scale));
		if (x > track.X + inset)
			sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(track.X + inset, track.Center.Y - h / 2, x - track.X - inset, h), InterfaceAccent);
		InterfaceIcon(sb, Texture("PlayerSliderKnob"), new Point(x, track.Center.Y), (int)(32 * bar.Scale));
		Label(sb, $"{value:0.00}×", bar.Factor, .79f, true, InterfaceText);
	}

	private bool DrawInterfaceReset(SpriteBatch sb, InterfaceToolbarLayout bar, int width, int height)
	{
		if (interfaceControlId != null) return false;
		bool hasTarget = EditingElements ? selectedElementId != null :
			interfaceEditor.ExternalView ? interfaceEditor.SelectedExternalUi != null : interfaceEditor.SceneRegions.Length != 0;
		if (hasTarget && EditorPressed(bar.Reset)) sb.Draw(TextureAssets.MagicPixel.Value, bar.Reset, InterfaceAccent * .18f);
		if (EditorPressed(bar.Defaults)) sb.Draw(TextureAssets.MagicPixel.Value, bar.Defaults, InterfaceGold * .18f);
		sb.Draw(TextureAssets.MagicPixel.Value, bar.At(854, 76, 1, 26), InterfaceGold * .3f);
		Label(sb, T(EditingElements ? "ResetInventoryElement" : "ResetRegion"), bar.Reset, .76f, true, hasTarget ? Color.White : Color.Gray);
		Label(sb, T("Defaults"), bar.Defaults, .76f, true, InterfaceMuted);
		if (hasTarget && Hit(bar.Reset)) {
			if (interfaceEditor.ExternalView) interfaceEditor.ResetSelectedExternalUi();
			else if (EditingElements) interfaceEditor.ResetElement(selectedElementId);
			else interfaceEditor.ResetSelected(width, height);
			return true;
		}
		if (!Hit(bar.Defaults)) return false;
		if (interfaceEditor.ExternalView) interfaceEditor.ResetExternalUiDefaults();
		else interfaceEditor.RestoreDefaults();
		return true;
	}
}
