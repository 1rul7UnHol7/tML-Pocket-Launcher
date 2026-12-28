using System;
using System.Linq;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameInput;
using Terraria.ModLoader;

namespace MobileJoystick;

public partial class MobileMenuSystem
{
	private static bool IsQuickEditButton(MobileControlButton button) =>
		button.Action == MobileControlAction.EditCurrentPage || button.Launcher?.String("keycode") == "ACTION_EditCurrentPage";

	private void DrawQuickEditor(SpriteBatch sb)
	{
		int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
		bool inventory = page == Page.InterfaceEditor;
		var config = MobileJoystickConfig.Instance;
		var preset = inventory ? MobileJoystickLayout.GetCustomPreset(config) : editorDraft;
		RefreshEditorControls(config, preset, width, height);

		// Keep the toggle anchored and above the draggable controls, including the bag.
		// Only a new press and release on the same button can finish the edit.
		if (pressed) {
			quickExitId = null;
			foreach (var button in editorControls.Values) {
				if (!IsQuickEditButton(button) || !button.Contains(pressPosition)
					|| inventory && !MobileJoystickInput.ShowOnInventoryOverlay(button)) continue;
				quickExitId = button.Id;
				break;
			}
		}
		if (quickExitId != null) {
			consumed = true;
			if (released) {
				bool apply = editorControls.TryGetValue(quickExitId, out var toggle)
					&& toggle.Contains(clickPressPosition) && toggle.Contains(clickReleasePosition);
				quickExitId = null;
				if (apply) {
					if (inventory) ApplyInterfaceLayout();
					else ApplyCustomDraft();
					return;
				}
			}
		}
		if (inventory) {
			interfaceToolbarArea = Rectangle.Empty;
			if (pressed) selectedElement = default;
			UpdateInventoryElementGesture(width, height);
		}
		else {
			editorLayoutChanged = false;
			UpdateCustomEditorGestures(width, height);
			if (editorLayoutChanged) RefreshEditorControls(config, preset, width, height);
			DrawCustomPreview(sb, preset);
			DrawSnapGuides(sb, width, height);
		}
		DrawCustomPreview(sb, preset, togglesOnly: true);
	}

	private void DrawTouchEditor(SpriteBatch sb)
	{
		InputDeviceHud.DrawEditorPreview(sb);
		PollModName();
		var normalLayout = layout;
		int width = PlayerInput.RealScreenWidth;
		int height = PlayerInput.RealScreenHeight;
		if (touchEditorView == TouchEditorView.Properties && SelectedCustomControl() == null)
			touchEditorView = TouchEditorView.Edit;
		bool details = touchEditorView == TouchEditorView.Properties;
		bool propertyInput = false, dragThresholdReached = false;
		bool editingCustom = touchEditorTab == 2 && touchEditorView != TouchEditorView.Overview;
		editorInputBlocked = touchEditorView is TouchEditorView.ActionPicker or TouchEditorView.CopyPicker or TouchEditorView.PanelColorPicker || presetPickerOpen;
		bool modalBlocked = editorInputBlocked;
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		var drawnDraft = editorDraft;
		editorLayoutChanged = false;
		if (editingCustom) RefreshEditorControls(config, editorDraft, width, height);
		var drawnHotbar = editorHotbarProfile;
		int drawnHotbarVersion = drawnHotbar?.Version ?? 0;
		if ((details || touchEditorView == TouchEditorView.Edit) && !modalBlocked && SelectedCustomControl() is { } propertyOwner) {
			Rectangle panel = details ? DetailBounds(width, height, out float propertyScale) : CustomPropertyBounds(propertyOwner, out propertyScale);
			Vector2 start = released ? clickPressPosition : pressPosition;
			if (pressed && propertyDrag == PropertyDrag.None && panel.Contains(start.ToPoint())) {
				propertyDrag = PropertyDrag.Pressed;
				propertyStart = start;
				propertyStartPanel = panel;
			}
			propertyInput = propertyDrag != PropertyDrag.None;
			if (propertyInput) {
				editorInputBlocked = true;
				float threshold = Math.Max(4f, 8f * propertyScale);
				dragThresholdReached = Vector2.DistanceSquared(propertyStart, PropertyPointer) >= threshold * threshold;
				if (propertyDrag == PropertyDrag.Moving || propertyDrag == PropertyDrag.Pressed && !pressed && dragThresholdReached)
					MovePropertyPanel(details, width, height);
			}
		}
		LayoutTouchToolbar(width, height, editingCustom, editorInputBlocked);
		layout = new MobileMenuLayout(normalLayout, toolbarPixels);
		try {
		DrawEditorPanel(sb, touchEditorPanel);
		if (editingCustom) DrawToolbarAdjustment(sb);
		Rectangle background = EditorAt(-120, 10, 114, 44), hud = EditorAt(-120, 60, 114, 44);
		DrawEditorSwitch(sb, background, T("Background"), showEditorBackground,
			showEditorBackground ? "MobileInventory/VisibilityOn" : "MobileInventory/VisibilityOff");
		DrawEditorSwitch(sb, hud, T("Interface"), showTouchEditorHud, "MenuChrome/Tab1");
		if (Hit(background)) showEditorBackground = !showEditorBackground;
		if (Hit(hud)) showTouchEditorHud = !showTouchEditorHud;
		bool onPreviewSwitch = background.Contains(pressPosition.ToPoint()) || hud.Contains(pressPosition.ToPoint());
		if (editingCustom) {
			var snap = EditorAt(-120, 110, 114, 44);
			DrawEditorSwitch(sb, snap, T("EditorSnap"), config.EditorSnap, "MobileInventory/Grid");
			if (Hit(snap)) {
				config.EditorSnap = !config.EditorSnap;
				modDirty = true;
			}
			onPreviewSwitch |= snap.Contains(pressPosition.ToPoint());
		}
		if (onPreviewSwitch && !editorInputBlocked) { editorInputBlocked = modalBlocked = true; }

		if (!editingCustom) {
			Rectangle simple = EditorAt(10, 10, 172, 44);
			Rectangle advanced = EditorAt(182, 10, 172, 44);
			Rectangle custom = EditorAt(354, 10, 172, 44);
			DrawEditorTab(sb, simple, "EditorSimple", T("Simple"), touchEditorTab == 0);
			DrawEditorTab(sb, advanced, "EditorAdvanced", T("Advanced"), touchEditorTab == 1);
			DrawEditorTab(sb, custom, "EditorCustom", T("Custom"), touchEditorTab == 2);
			if (Hit(simple)) SelectControlLayout(MobileControlLayoutMode.Simple);
			if (Hit(advanced)) SelectControlLayout(MobileControlLayoutMode.Advanced);
			if (Hit(custom) && touchEditorTab != 2) OpenCustomOverview();
		}
		else {
			DrawCustomEditorHeader(sb);
		}
		} finally { layout = normalLayout; }
		// Apply/discard and Edit change the draft while this frame is being drawn.
		// Draw the new view on the next frame instead of using the previous view's state.
		if (editingCustom != (touchEditorTab == 2 && touchEditorView != TouchEditorView.Overview)) return;

		if (touchEditorTab == 2) {
			if (editingCustom) {
				layout = new MobileMenuLayout(normalLayout, toolbarPixels);
				try { DrawCustomAddModes(sb, width, height); }
				finally { layout = normalLayout; }
				editorInputBlocked = modalBlocked || toolbarOwnsPointer || propertyInput;
				UpdateCustomEditorGestures(width, height);
				// The HUD already drew its slots for this frame. Advance both buttons with them on the next frame.
				if ((editorLayoutChanged || drawnDraft != editorDraft) && drawnHotbar == editorHotbarProfile && drawnHotbarVersion == editorHotbarProfile.Version)
					RefreshEditorControls(config, editorDraft, width, height);
				DrawCustomPreview(sb, editorDraft);
				DrawSnapGuides(sb, width, height);
				// Only a stationary panel press may click a button. Sliders claim their own press as they draw.
				editorInputBlocked = !propertyInput || modalBlocked || toolbarOwnsPointer || propertyDrag != PropertyDrag.Pressed || dragThresholdReached;
				if (details && touchEditorView == TouchEditorView.Properties && SelectedCustomControl() is { } owner) {
					Rectangle panel = DetailBounds(width, height, out float scale);
					layout = new MobileMenuLayout(normalLayout, scale);
					try { DrawMoreProperties(sb, owner, width, height, panel); }
					finally { layout = normalLayout; }
				} else DrawCustomProperties(sb, width, height);
				if (propertyInput && propertyDrag == PropertyDrag.Pressed && dragThresholdReached)
					MovePropertyPanel(details, width, height);
				if (released) FinishPropertyDrag();
				editorInputBlocked = false;
				if (touchEditorView == TouchEditorView.ActionPicker) DrawActionPicker(sb, width, height);
				else if (touchEditorView == TouchEditorView.CopyPicker) DrawCopyPicker(sb, width, height);
				else if (touchEditorView == TouchEditorView.PanelColorPicker) DrawPanelColorPicker(sb, width, height);
			}
			else if (touchEditorView == TouchEditorView.Overview) {
				DrawEditorPreset(sb);
				if (touchEditorView != TouchEditorView.Overview) return;
				var previewPreset = CustomOverviewPreset(config);
				DrawTouchEditorControls(sb, MobileJoystickLayout.CreateControlsLayout(config, width, height, previewPreset));
				DrawCustomOverviewFooter(sb);
				Label(sb, T("TryTheseControlsAndMoveThemWhereTheyFeelComfortableOrEditYourOwnCustomLayout"),
					EditorScreenAt(-80, 206, 696, 58), .7f, true);
				if (presetPickerOpen) DrawCustomPresetPicker(sb);
			}
		}
		else {
			string description = touchEditorTab == 0
				? T("UseTwoSticksToMoveAndAimWithSeparateShortcutButtons")
				: T("UseTwoSticksToMoveAndAimSuitableForAdvancedPlay");
			Label(sb, description, EditorAt(24, 66, 488, 48), .72f, true, new Color(220, 228, 246));
			var controls = MobileJoystickLayout.CreateControlsLayout(config, width, height);
			DrawTouchEditorControls(sb, controls);
			Rectangle back = EditorAt(10, 145, 166, 44);
			Rectangle move = EditorAt(360, 145, 166, 44);
			DrawEditorFooterButton(sb, back, "Back", T("Back"));
			DrawEditorFooterButton(sb, move, "EditorMove", T("Move"));
			if (Hit(back)) Back();
			if (Hit(move)) OpenCustomOverview();
		}
	}

	private void DrawEditorPreset(SpriteBatch sb)
	{
		Rectangle preset = EditorAt(62, 66, 230, 44);
		Rectangle edit = EditorAt(300, 66, 166, 44);
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		string name = CustomEditorPresetLabel(CustomOverviewPreset(config));
		DrawEditorSurface(sb, preset);
		Label(sb, name, new Rectangle(preset.X, preset.Y, preset.Width - (int)(30 * layout.Scale), preset.Height), .76f, true, display: true);
		DrawEditorDropdownArrow(sb, preset);
		if (Hit(preset)) presetPickerOpen = !presetPickerOpen;
		DrawEditorToolSurface(sb, edit);
		Texture2D gear = Texture("EditorGear");
		if (gear != null) {
			int size = Math.Max(20, (int)(27 * layout.Scale));
			Rectangle icon = new(edit.X + (int)(12 * layout.Scale), edit.Center.Y - size / 2, size, size);
			sb.Draw(gear, icon, Color.White);
			Label(sb, T("Edit"), new Rectangle(icon.Right, edit.Y, edit.Right - icon.Right, edit.Height), .76f, true, display: true);
		}
		else Label(sb, T("Edit"), edit, .76f, true, display: true);
		if (Hit(edit)) BeginCustomEdit();
	}

	private void DrawCustomPresetPicker(SpriteBatch sb)
	{
		editorInputBlocked = false;
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		for (int i = 0; i < MobileCustomControls.PresetCount; i++) {
			Rectangle option = EditorAt(62, 112 + i * 38, 230, 36);
			DrawEditorSurface(sb, option, i == selectedCustomPreset);
			string optionName = config?.CustomPresets != null && i < config.CustomPresets.Count ? config.CustomPresets[i].Name : "Custom " + (i + 1);
			Label(sb, CustomPresetLabel(i, optionName), option, .72f, true);
			if (Hit(option)) {
				selectedCustomPreset = i;
				config.ActiveCustomPresetIndex = i;
				SelectControlLayout(MobileControlLayoutMode.Custom);
				modDirty = true;
				presetPickerOpen = false;
			}
		}
		if (released && !consumed) { presetPickerOpen = false; consumed = true; }
	}

	private void DrawCustomOverviewFooter(SpriteBatch sb)
	{
		Rectangle back = EditorAt(10, 145, 166, 44);
		Rectangle move = EditorAt(360, 145, 166, 44);
		DrawEditorFooterButton(sb, back, "Back", T("Back"));
		DrawEditorFooterButton(sb, move, "EditorMove", T("Move"));
		if (Hit(back)) Back();
		if (Hit(move)) BeginCustomEdit();
	}

	private void DrawCustomEditorHeader(SpriteBatch sb)
	{
		Rectangle copy = EditorAt(10, 10, 52, 44);
		Rectangle title = EditorAt(70, 10, 340, 44);
		Rectangle undo = EditorAt(420, 10, 48, 44);
		Rectangle redo = EditorAt(474, 10, 52, 44);
		DrawEditorToolSurface(sb, copy);
		Texture2D copyIcon = Texture("EditorCopy");
		sb.Draw(copyIcon, new Rectangle(copy.Center.X - (int)(15 * layout.Scale), copy.Center.Y - (int)(15 * layout.Scale), (int)(30 * layout.Scale), (int)(30 * layout.Scale)), Color.White);
		DrawEditorSurface(sb, title);
		Texture2D titleIcon = Texture("WorldName");
		sb.Draw(titleIcon, new Rectangle(title.X + (int)(10 * layout.Scale), title.Center.Y - (int)(15 * layout.Scale), (int)(30 * layout.Scale), (int)(30 * layout.Scale)), Color.White);
		Label(sb, T("TouchControls") + "  ·  " + CustomEditorPresetLabel(editorDraft), new Rectangle(title.X + (int)(45 * layout.Scale), title.Y, title.Width - (int)(50 * layout.Scale), title.Height), .82f, true, display: true);
		DrawEditorToolSurface(sb, undo, editorHistory?.CanUndo == true);
		DrawEditorToolSurface(sb, redo, editorHistory?.CanRedo == true);
		Texture2D undoIcon = Texture("EditorUndo");
		Texture2D redoIcon = Texture("EditorRedo");
		sb.Draw(undoIcon, new Rectangle(undo.Center.X - (int)(14 * layout.Scale), undo.Center.Y - (int)(14 * layout.Scale), (int)(28 * layout.Scale), (int)(28 * layout.Scale)), Color.White * (editorHistory?.CanUndo == true ? 1f : .45f));
		sb.Draw(redoIcon, new Rectangle(redo.Center.X - (int)(14 * layout.Scale), redo.Center.Y - (int)(14 * layout.Scale), (int)(28 * layout.Scale), (int)(28 * layout.Scale)), Color.White * (editorHistory?.CanRedo == true ? 1f : .45f));
		if (Hit(copy)) { pickerReturnView = touchEditorView; touchEditorView = TouchEditorView.CopyPicker; }
		if (editorHistory?.CanUndo == true && Hit(undo)) RestoreEditorHistory(editorHistory.Undo());
		if (editorHistory?.CanRedo == true && Hit(redo)) RestoreEditorHistory(editorHistory.Redo());

		Rectangle discard = EditorAt(10, 66, 184, 48);
		Rectangle defaults = EditorAt(201, 66, 134, 48);
		Rectangle apply = EditorAt(342, 66, 184, 48);
		DrawEditorFooterButton(sb, discard, "EditorDiscard", T("Discard"));
		DrawEditorSurface(sb, defaults, EditorPressed(defaults));
		Label(sb, T("Defaults"), defaults, .68f, true);
		DrawEditorFooterButton(sb, apply, "EditorApply", T("Apply"));
		if (Hit(discard)) DiscardCustomDraft();
		if (Hit(defaults)) RestoreCustomDefaults();
		if (Hit(apply)) ApplyCustomDraft();
	}

	private void DrawCustomAddModes(SpriteBatch sb, int width, int height)
	{
		Rectangle panel = EditorScreenAt(-86, 184, 708, 60);
		DrawEditorPanel(sb, panel);
		Rectangle joystick = EditorScreenAt(-76, 193, 172, 44);
		Rectangle button = EditorScreenAt(96, 193, 172, 44);
		Rectangle radial = EditorScreenAt(268, 193, 172, 44);
		Rectangle pad = EditorScreenAt(440, 193, 172, 44);
		DrawControlModeTab(sb, pad, UiTextureAssets.UseMobileTextures ? "EditorPlainButton" : "EditorMultitouch",
			T("Touchpad"), addControlKind == MobileCustomControlKind.Touchpad);
		if (Hit(pad)) SelectCustomAddTool(MobileCustomControlKind.Touchpad);
		DrawControlModeTab(sb, joystick, "EditorJoystick", T("Joystick"), addControlKind == MobileCustomControlKind.Joystick);
		DrawControlModeTab(sb, button, "EditorPlainButton", T("Button"), addControlKind == MobileCustomControlKind.Button);
		DrawControlModeTab(sb, radial, "EditorRadial", T("RadialMenu"), addControlKind == MobileCustomControlKind.RadialMenu);
		if (Hit(joystick)) SelectCustomAddTool(MobileCustomControlKind.Joystick);
		if (Hit(button)) SelectCustomAddTool(MobileCustomControlKind.Button);
		if (Hit(radial)) SelectCustomAddTool(MobileCustomControlKind.RadialMenu);
		string instruction = addControlKind switch {
			MobileCustomControlKind.Joystick => T("TapAnywhereToAddANewJoystick"),
			MobileCustomControlKind.Button => T("TapAnywhereToAddANewButton"),
			MobileCustomControlKind.RadialMenu => T("TapAnywhereToAddANewRadialMenu"),
			MobileCustomControlKind.Touchpad => T("TapAnywhereToAddANewTouchpad"),
			_ => T("TapAnyControlToEditItOrHoldAndDragToMoveIt")
		};
		Label(sb, instruction,
			EditorScreenAt(-80, 250, 696, 38), .7f, true);
	}

	private void SelectCustomAddTool(MobileCustomControlKind kind)
	{
		addControlKind = kind;
		selectedControlId = null;
		selectedRadialSlot = -1;
		editorDragging = editorGestureChanged = false;
	}

	private void DrawControlModeTab(SpriteBatch sb, Rectangle bounds, string iconName, string text, bool active)
	{
		DrawEditorSurface(sb, bounds, active);
		int size = Math.Max(20, (int)(28 * layout.Scale));
		Texture2D icon = Texture(iconName);
		Rectangle iconBounds = new((int)(bounds.X + 8 * layout.Scale), bounds.Center.Y - size / 2, size, size);
		sb.Draw(icon, iconBounds, Color.White);
		Label(sb, text, new Rectangle(bounds.X + (int)(42 * layout.Scale), bounds.Y, bounds.Width - (int)(46 * layout.Scale), bounds.Height), .68f, true);
	}

	private void RefreshEditorControls(MobileJoystickConfig config, MobileCustomPreset preset, int width, int height)
	{
		editorControls.Clear();
		if (preset == null) return;
		var layout = MobileJoystickLayout.CreateControlsLayout(config, width, height, preset);
		foreach (var button in layout.Buttons)
			if (button.Id != null) editorControls[button.Id] = button;
		foreach (var stick in layout.Sticks)
			if (stick.Id != null && stick.Role != MobileJoystickRole.Grapple)
				editorControls[stick.Id] = new(MobileControlAction.Unbound, stick.TextureName, stick.Center, stick.Radius, stick.Id);
		// Hidden launcher controls are absent from the HUD but must remain editable to restore visibility.
		if (quickEditing || touchEditorView != TouchEditorView.Edit || preset.UseMobileLayoutPositions) return;
		foreach (var control in preset.Controls) {
			if (control.Launcher == null || control.Launcher.Flag("isVisible", true)) continue;
			var dimensions = MobileJoystickLayout.GetCustomControlDimensions(control, config, width, height);
			var center = MobileJoystickLayout.GetCustomControlCenter(control, width, height, dimensions);
			editorControls[control.Id] = new(control.Action, control.TextureName, center, Math.Max(dimensions.X, dimensions.Y) * .5f, control.Id,
				launcher: control.Launcher, dimensions: dimensions, customTexture: control.CustomTexture, name: control.Name);
		}
	}

	private void DrawCustomPreview(SpriteBatch sb, MobileCustomPreset preset, bool togglesOnly = false)
	{
		if (preset == null) return;
		foreach (MobileCustomControl control in preset.Controls) {
			if (!editorControls.TryGetValue(control.Id, out var button)) continue;
			float opacity = MobileJoystickConfig.Instance?.Opacity ?? .78f;
			float radius = button.Radius;
			Vector2 center = button.Center;
			if (quickEditing && (togglesOnly != IsQuickEditButton(button)
				|| page == Page.InterfaceEditor && !MobileJoystickInput.ShowOnInventoryOverlay(button))) continue;
			bool selected = quickEditing ? togglesOnly : touchEditorView == TouchEditorView.Edit && control.Id == selectedControlId;
			if (control.Launcher?.Flag("isVisible", true) == false) opacity *= .25f;
			Color color = Color.White * opacity;
			if (control.Launcher == null && control.Kind == MobileCustomControlKind.Joystick && control.JoystickRole != MobileJoystickRole.Grapple) {
				var stick = new MobileControlStick(control.Id, control.JoystickRole, center, radius, button.TextureName,
					control.CustomTexture, control.Appearance);
				MobileControlRenderer.Stick(sb, stick, Vector2.Zero, color, false, selected);
				continue;
			}
			if (!quickEditing && selected && control.Launcher == null && control.Kind == MobileCustomControlKind.RadialMenu) {
				MobileControlRenderer.Radial(sb, color, button, RadialPose.Expanded, false);
				for (int slot = 0; slot < 4; slot++)
					if (Hit(RadialLayout.EditorTarget(button, slot))) OpenBindingPicker(slot);
				continue;
			}
			MobileControlRenderer.Button(sb, button, color, false, selected: selected);
		}
	}

	private bool PreviewControlHeld(MobileControlButton button)
		=> down && !waitForRelease && !editorInputBlocked && !presetPickerOpen
			&& !touchEditorPanel.Contains(pressPosition.ToPoint()) && button.Contains(pressPosition);

	private Vector2 PreviewStickOffset(Vector2 center, float radius)
	{
		if (touchEditorView != TouchEditorView.Overview || !PreviewControlHeld(new(MobileControlAction.Unbound, null, center, radius)) || radius <= 0f) return Vector2.Zero;
		Vector2 offset = (pointer - center) / radius;
		return offset.LengthSquared() > 1f ? Vector2.Normalize(offset) : offset;
	}

	private void DrawPreviewButton(SpriteBatch sb, MobileControlButton button, Color color, bool held)
	{
		bool dragging = held && button.Action is MobileControlAction.Grapple or MobileControlAction.Interact;
		MobileControlRenderer.Button(sb, button, color, held, dragging ? PreviewStickOffset(button.Center, button.Radius) : null,
			held && button.Launcher?.Type == "radialmenu");
	}

	private void DrawTouchEditorControls(SpriteBatch sb, MobileControlLayout controls)
	{
		Color color = Color.White * (MobileJoystickConfig.Instance?.Opacity ?? .78f);
		foreach (var stick in controls.Sticks) {
			var offset = PreviewStickOffset(stick.Center, stick.Radius);
			MobileControlRenderer.Stick(sb, stick, offset, color, offset != Vector2.Zero);
		}
		foreach (var button in controls.Buttons) {
			bool held = PreviewControlHeld(button);
			if (held && button.Launcher == null && button.Action is MobileControlAction.RadialMenu or MobileControlAction.QuickPotions or MobileControlAction.Zoom) {
				int slot = RadialLayout.Select(button, pointer - button.Center);
				MobileControlRenderer.Radial(sb, color, button, new RadialPose(1f, slot), true);
			} else DrawPreviewButton(sb, button, color, held);
		}
	}

    private static Texture2D ControlTexture(string name) => NativeControlTheme.Texture(name);
}
