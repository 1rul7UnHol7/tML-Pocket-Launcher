using System;
using System.Collections.Generic;
using System.Linq;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.GameInput;

namespace MobileJoystick;

public partial class MobileMenuSystem
{
	private void PlaceEditorHotbar(Vector2 center, float scale, int width, int height)
	{
		var config = MobileJoystickConfig.Instance;
		var group = MobileJoystickLayout.CreateHotbarLayout(config, width, height, false).Bounds;
		var viewport = new Rectangle(0, 0, width, height);
		var entry = new MobileInterfaceRegionLayout { CenterX = center.X / width, CenterY = center.Y / height, Scale = scale };
		var placement = MobileInterfaceLayoutProfile.Placement(entry, group, viewport, viewport);
		entry.CenterX = placement.Center.X / width;
		entry.CenterY = placement.Center.Y / height;
		entry.Scale = placement.Scale;
		editorHotbarProfile.Set(config.HotbarMode.Region, entry);
	}

	private void UpdateCustomEditorGestures(int width, int height)
	{
		bool basicProperties = touchEditorView == TouchEditorView.Edit;
		if ((!basicProperties && touchEditorView != TouchEditorView.Properties) || editorDraft == null) return;
		MobileCustomControl selected = SelectedCustomControl();
		if (!quickEditing && basicProperties && selected != null && editorControls.TryGetValue(selected.Id, out var selectedButton)) {
			if (selected.Launcher == null && selected.Kind == MobileCustomControlKind.RadialMenu && pressed && !editorInputBlocked) {
				for (int slot = 0; slot < 4; slot++) {
					if (RadialLayout.EditorTarget(selectedButton, slot).Contains(pressPosition.ToPoint())) {
						consumed = true;
						return;
					}
				}
			}
		}

		Rectangle addPanel = EditorScreenAt(-86, 184, 708, 60);
		if (pressed && !consumed && !editorInputBlocked && (quickEditing || !touchEditorPanel.Contains(pressPosition.ToPoint())
			&& !addPanel.Contains(pressPosition.ToPoint()) && (!basicProperties || selected == null || !CustomPropertyBounds(selected).Contains(pressPosition.ToPoint())))) {
			MobileCustomControl hit = FindCustomControlAt(pressPosition);
			if (hit == null && touchHotbarDrawn && addControlKind == null) {
				var hotbar = MobileJoystickLayout.CreateHotbarLayout(MobileJoystickConfig.Instance, width, height);
				for (int slot = 0; slot < MobileHotbarLayout.SlotCount; slot++) {
					if (!hotbar.GetSlot(slot).Contains(pressPosition.ToPoint())) continue;
					hit = editorDraft.Controls.Find(control => MobileJoystickLayout.IsHotbarButton(editorDraft, control));
					break;
				}
			}
			if (hit != null) {
				addControlKind = null;
				if (DevicePanelAction(hit).HasValue) propertyPosition = null;
				selectedControlId = hit.Id;
				Vector2 center = MobileJoystickLayout.IsHotbarButton(editorDraft, hit)
					? MobileJoystickLayout.CreateHotbarLayout(MobileJoystickConfig.Instance, width, height).Center
					: editorControls[hit.Id].Center;
				BeginEditorGesture(center, false);
				consumed = true;
			}
			else {
				MobileCustomControl added = CreateEditorControl();
				selectedControlId = null;
				if (added != null) {
					addControlKind = null;
					editorDraft.Controls.Add(added);
					selectedControlId = added.Id;
					BeginEditorGesture(pressPosition, true);
					consumed = true;
				}
			}
		}

		if (!editorDragging) return;
		MobileCustomControl moving = SelectedCustomControl();
		if (moving == null) { editorDragging = editorGestureChanged = false; return; }
		if (down || released) {
			Vector2 delta = (released ? clickReleasePosition : pointer) - editorGestureStart;
			if (editorGestureChanged || delta.LengthSquared() > 16f * layout.Scale * layout.Scale) {
				Vector2 center = editorControlStartCenter + delta;
				if (MobileJoystickLayout.IsHotbarButton(editorDraft, moving))
					PlaceEditorHotbar(center, EditorSizeRange(moving, width, height).Value, width, height);
				else {
					var config = MobileJoystickConfig.Instance;
					var dimensions = EditorDimensions(moving, width, height);
					if (config.EditorSnap) center = SnapControl(moving, center, dimensions, width, height);
					MobileJoystickLayout.SetCustomControlCenter(config, editorDraft, moving, width, height, center);
					// Only toolbar joins and newly created controls need another layout pass.
					if (!editorControls.TryGetValue(moving.Id, out var current) || current.ToolbarFace.Width > 0)
						editorLayoutChanged = true;
					else editorControls[moving.Id] = current with {
						Center = MobileJoystickLayout.GetCustomControlCenter(moving, width, height, dimensions)
					};
				}
				editorGestureChanged = true;
			}
			consumed = true;
		}
		if (released || !down) {
			if (editorGestureChanged) RecordCustomEdit();
			editorDragging = editorGestureChanged = false;
		}
	}

	private Vector2 SnapControl(MobileCustomControl moving, Vector2 center, Vector2 dimensions, int width, int height)
	{
		var half = MobileControlViewport.RotatedSize(dimensions, moving.Launcher?.Number("rotation") ?? 0) * .5f;
		float range = Math.Clamp(5f * layout.Scale, 3f, 14f);
		snapX.Begin(center.X, half.X, width, range);
		snapY.Begin(center.Y, half.Y, height, range);
		foreach (var other in editorControls.Values) {
			if (other.Id == moving.Id || other.Launcher?.Flag("isVisible", true) == false) continue;
			var size = other.Launcher == null ? new Vector2(other.Radius * 2) :
				MobileControlViewport.RotatedSize(other.Dimensions, other.Launcher.Number("rotation"));
			var span = size * .5f + half;
			snapX.Align(other.Center.X, size.X * .5f, Math.Abs(center.Y - other.Center.Y) <= span.Y + range);
			snapY.Align(other.Center.Y, size.Y * .5f, Math.Abs(center.X - other.Center.X) <= span.X + range);
		}
		return new Vector2(snapX.Position, snapY.Position);
	}

	private void DrawSnapGuides(SpriteBatch sb, int width, int height)
	{
		if (!editorDragging || !editorGestureChanged || !MobileJoystickConfig.Instance.EditorSnap) return;
		int stroke = Math.Max(1, (int)MathF.Round(layout.Scale));
		Color tint = (PcUiPalette.Active ? PcUiPalette.Focus : new Color(111, 234, 255)) * .75f;
		if (snapX.Guide is float x) sb.Draw(TextureAssets.MagicPixel.Value,
			new Rectangle(Math.Clamp((int)MathF.Round(x), 0, width - stroke), 0, stroke, height), tint);
		if (snapY.Guide is float y) sb.Draw(TextureAssets.MagicPixel.Value,
			new Rectangle(0, Math.Clamp((int)MathF.Round(y), 0, height - stroke), width, stroke), tint);
	}

	private MobileCustomControl FindCustomControlAt(Vector2 position)
	{
		for (int i = editorDraft.Controls.Count - 1; i >= 0; i--) {
			MobileCustomControl control = editorDraft.Controls[i];
			if (editorControls.TryGetValue(control.Id, out var button) && button.Contains(position)) return control;
		}
		return null;
	}

	private MobileCustomControl CreateEditorControl()
	{
		if (addControlKind is not { } kind) return null;
		MobileCustomControl control = new() {
			Id = "control-" + Guid.NewGuid().ToString("N"),
			Kind = kind,
			Action = MobileControlAction.Unbound,
			TextureName = addControlKind == MobileCustomControlKind.RadialMenu ? "DirectionalArrowsOriginal" : "ItemButtonFrame",
			Size = 1f,
			Multitouch = true
		};
		if (kind == MobileCustomControlKind.Touchpad) {
			control.Action = MobileControlAction.LauncherControl;
			control.Launcher = new() { Data = MobileLauncherControl.Defaults("touchpad") };
			control.Launcher.Data["name"] = T("Touchpad");
		}
		if (addControlKind == MobileCustomControlKind.Joystick) {
			HashSet<MobileJoystickRole> roles = editorDraft.Controls
				.Where(existing => existing.Kind == MobileCustomControlKind.Joystick)
				.Select(existing => existing.JoystickRole).ToHashSet();
			control.JoystickRole = Enum.GetValues<MobileJoystickRole>().FirstOrDefault(role => !roles.Contains(role), MobileJoystickRole.Unbound);
			control.TextureName = control.JoystickRole == MobileJoystickRole.Move ? "JoystickKnob" : "AttackAimUse";
		}
		if (addControlKind == MobileCustomControlKind.RadialMenu)
			control.RadialActions = Enumerable.Repeat(MobileControlAction.Unbound, 4).ToList();
		return control;
	}

	private void BeginEditorGesture(Vector2 center, bool added)
	{
		snapX = snapY = default;
		editorGestureStart = pressPosition;
		editorControlStartCenter = center;
		editorGestureChanged = added;
		editorDragging = true;
	}

	private void RecordCustomEdit()
	{
		if (editorDraft == null || editorHistory == null) return;
		MobileCustomControls.Validate(editorDraft);
		editorHistory.Record(editorDraft, pendingPresetCopies, editorHotbarProfile);
	}

	private void RestoreCustomDefaults()
	{
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		if (config == null || editorDraft == null) return;
		string presetName = editorDraft.Name;
		if (editingBuiltIn is { } mode) {
			var defaults = config.ForDefaultLayout();
			defaults.ControlLayout = mode;
			editorDraft = MobileCustomControls.Snapshot(defaults, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
			editorDraft.TouchpadLayoutEdited = true;
		} else {
			editorDraft = MobileCustomControls.CreateDefaults(config)[selectedCustomPreset];
			MaterializeControlPositions(config, editorDraft, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		}
		editorDraft.Name = presetName;
		editorHotbarProfile.Reset(config.HotbarMode.Region);
		selectedControlId = null;
		selectedRadialSlot = -1;
		addControlKind = null;
		RecordCustomEdit();
	}

	private void RestoreEditorHistory(MobileCustomPreset restored)
	{
		editorDraft = restored;
		editorHotbarProfile = editorHistory.CurrentHotbarProfile;
		pendingPresetCopies.Clear();
		foreach (KeyValuePair<int, MobileCustomPreset> pair in editorHistory.CurrentCopies) pendingPresetCopies[pair.Key] = pair.Value;
		if (SelectedCustomControl() == null) selectedControlId = null;
	}

	private void DeleteSelectedControl()
	{
		MobileCustomControl selected = SelectedCustomControl();
		if (selected == null) return;
		editorDraft.Controls.Remove(selected);
		selectedControlId = null;
		RecordCustomEdit();
	}
}
