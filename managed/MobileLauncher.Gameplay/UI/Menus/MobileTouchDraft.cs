using System;
using System.Collections.Generic;
using System.Linq;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using ReLogic.Content;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

public partial class MobileMenuSystem
{
	private void ApplyCustomDraft()
	{
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		if (config == null || editorDraft == null) return;
		MobileCustomControls.Validate(editorDraft);
		Dictionary<int, MobileCustomPreset> originals = new();
		foreach (int index in pendingPresetCopies.Keys.Append(selectedCustomPreset).Distinct())
			originals[index] = MobileCustomControls.Clone(config.CustomPresets[index]);
		MobileControlLayoutMode oldMode = config.ControlLayout;
		int oldIndex = config.ActiveCustomPresetIndex;
		bool wasDirty = modDirty;
		foreach (KeyValuePair<int, MobileCustomPreset> pair in pendingPresetCopies)
			config.CustomPresets[pair.Key] = MobileCustomControls.Clone(pair.Value);
		var previousBuiltIn = config.EditedLayout(oldMode);
		if (editingBuiltIn is { } mode) config.SetEditedLayout(mode, MobileCustomControls.Clone(editorDraft));
		else {
			config.CustomPresets[selectedCustomPreset] = MobileCustomControls.Clone(editorDraft);
			config.ActiveCustomPresetIndex = selectedCustomPreset;
			config.ControlLayout = MobileControlLayoutMode.Custom;
		}
		// Compare against the destination slot, including its inherited hotbar.
		var previousOverride = config.InterfaceOverride;
		var profile = config.InterfaceLayout;
		var region = config.HotbarMode.Region;
		var before = profile?.Has(region) == true ? profile.Get(region) : null;
		var after = editorHotbarProfile.Has(region) ? editorHotbarProfile.Get(region) : null;
		if (before?.CenterX != after?.CenterX || before?.CenterY != after?.CenterY || before?.Scale != after?.Scale) {
			var updated = profile?.Clone() ?? new MobileInterfaceLayoutProfile();
			if (after == null) updated.Reset(region);
			else updated.Set(region, after);
			config.InterfaceLayout = updated;
		}
		modDirty = true;
		if (!Save()) {
			config.InterfaceLayout = previousOverride;
			foreach (KeyValuePair<int, MobileCustomPreset> pair in originals) config.CustomPresets[pair.Key] = pair.Value;
			config.ActiveCustomPresetIndex = oldIndex;
			config.ControlLayout = oldMode;
			if (editingBuiltIn.HasValue) config.SetEditedLayout(oldMode, previousBuiltIn);
			modDirty = wasDirty;
			return;
		}
		ResetCustomEditor();
		FinishToolballEditor();
	}

	private void FinishToolballEditor()
	{
		if (!returnEditorToGame) return;
		returnEditorToGame = false;
		MobileInventorySystem.EndEditorInventory();
		page = Page.Pause;
		IngameOptions.Close();
	}

	private void DiscardCustomDraft()
	{
		addControlKind = null;
		editorDraft = null;
		editorHotbarProfile = null;
		editorControls.Clear();
		editorHistory = null;
		pendingPresetCopies.Clear();
		selectedControlId = null;
		selectedRadialSlot = -1;
		editorDragging = editorGestureChanged = false;
		touchEditorView = TouchEditorView.Overview;
		ClickSound();
		FinishToolballEditor();
	}

	private MobileCustomPreset CustomOverviewPreset(MobileJoystickConfig config)
		=> config?.CustomPresets?.ElementAtOrDefault(selectedCustomPreset);

	private string CustomEditorPresetLabel(MobileCustomPreset preset)
		=> editingBuiltIn is { } mode ? T(mode.ToString())
			: CustomPresetLabel(selectedCustomPreset, preset?.Name ?? "Custom " + (selectedCustomPreset + 1));

	private void OpenCustomOverview()
	{
		ResetCustomEditor();
		SelectControlLayout(MobileControlLayoutMode.Custom);
	}

	private MobileControlLayoutMode? editingBuiltIn;

	private void MaterializeControlPositions(MobileJoystickConfig config, MobileCustomPreset preset, int width, int height)
	{
		bool automatic = preset.UseMobileLayoutPositions;
		bool toolbar = MobileToolbarLayout.HasDefaultRow(preset, config.EdgePadding);
		RefreshEditorControls(config, preset, width, height);
		MobileTouchpadLayout.Materialize(preset, editorControls, config, width, height);
		if (!automatic && !toolbar) return;
		preset.UseMobileLayoutPositions = false;
		foreach (var control in preset.Controls) {
			if (!automatic && MobileToolbarLayout.Slot(control) == null) continue;
			if (MobileJoystickLayout.IsHotbarButton(preset, control) || !editorControls.TryGetValue(control.Id, out var button)) continue;
			if (control.Launcher == null) {
				float scale = MobileJoystickLayout.CustomControlScale(control, config, width, height);
				float radius = ControlLayoutRules.Shared.Diameter(control.Kind) * .5f;
				if (scale > 0) control.Size = Math.Clamp(button.Radius / (radius * scale), MobileCustomControls.MinimumSize, MobileCustomControls.MaximumSize);
			}
			MobileJoystickLayout.SetCustomControlCenter(config, preset, control, width, height, button.Center);
		}
	}

	private void BeginCustomEdit(MobileCustomPreset current = null)
	{
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		if (config == null) return;
		MobileCustomControls.EnsureInitialized(config);
		selectedCustomPreset = Math.Clamp(selectedCustomPreset, 0, MobileCustomControls.PresetCount - 1);
		propertyPosition = null;
		FinishPropertyDrag();
		editorHotbarProfile = config.InterfaceLayoutFor(editingBuiltIn ?? MobileControlLayoutMode.Custom, selectedCustomPreset)?.Clone() ?? new();
		editorDraft = MobileCustomControls.Clone(current ?? CustomOverviewPreset(config));
		MaterializeControlPositions(config, editorDraft, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		editorHistory = new MobileControlEditorHistory(editorDraft, editorHotbarProfile);
		pendingPresetCopies.Clear();
		selectedControlId = null;
		selectedRadialSlot = -1;
		addControlKind = null;
		presetPickerOpen = false;
		touchEditorView = TouchEditorView.Edit;
		ClickSound();
	}

	private void ResetCustomEditor()
	{
		editingBuiltIn = null;
		layerModNames.Clear();
		FinishPropertyDrag();
		propertyTextureRequest = null;
		propertyTextureOwner = null;
		FinishModName(false);
		addControlKind = null;
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		touchEditorView = TouchEditorView.Overview;
		pickerReturnView = TouchEditorView.Overview;
		selectedCustomPreset = Math.Clamp(config?.ActiveCustomPresetIndex ?? 0, 0, MobileCustomControls.PresetCount - 1);
		selectedRadialSlot = -1;
		selectedControlId = null;
		editorDraft = null;
		editorHotbarProfile = null;
		editorControls.Clear();
		editorHistory = null;
		pendingPresetCopies.Clear();
		presetPickerOpen = false;
		editorDragging = editorGestureChanged = false;
	}

	private void SelectControlLayout(MobileControlLayoutMode mode)
	{
		touchEditorTab = mode switch { MobileControlLayoutMode.Custom => 2, MobileControlLayoutMode.Advanced => 1, _ => 0 };
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		if (config != null && config.ControlLayout != mode) {
			config.ControlLayout = mode;
			modDirty = true;
		}
	}

	private Rectangle EditorAt(float x, float y, float width, float height) => new(
		touchEditorPanel.X + (int)(x * layout.Scale), touchEditorPanel.Y + (int)(y * layout.Scale),
		Math.Max(1, (int)(width * layout.Scale)), Math.Max(1, (int)(height * layout.Scale)));

	private bool EditorPressed(Rectangle bounds)
		=> !editorInputBlocked && down && !waitForRelease && !scrolling && bounds.Contains(pressPosition.ToPoint()) && bounds.Contains(pointer.ToPoint());

	internal static string CustomPresetLabel(int slot, string name)
	{
		for (int i = 1; i <= MobileCustomControls.PresetCount; i++)
			if (name == "Custom " + i) return MobileSettingsCatalog.Text("CustomPresetName", i);
		// The launcher assigns stable IDs to shipped packs. Imported copies get their own IDs.
		if (slot == 0) {
			return (MobileJoystickConfig.Instance?.ActiveLayoutPackId, name) switch {
				(MobileJoystickConfig.PcLayoutPackId or MobileJoystickConfig.PeLayoutPackId or MobileJoystickConfig.CalamityLayoutPackId, var title) when title == "PC layout" || title == MobileControlsText.LegacyName("PcLayoutName")
					=> T(UiTextureAssets.UseCalamityTextures ? "ClassicCalamityLayoutName" : UiTextureAssets.UseMobileTextures ? "PeLayoutName" : "PcLayoutName"),
				("5455188a-9162-3731-801d-a71107b44bf9", var title) when title == "Compact Calamity layout" || title == MobileControlsText.LegacyName("CalamityLayoutName") => T("CalamityLayoutName"),
                ("1bd16ab0-b88d-3a75-919f-cb0646ea8329", var title) when title == "Player-made layout" || title == MobileControlsText.LegacyName("PlayerLayoutName") => T("PlayerLayoutName"),
				_ => name
			};
		}
		return name;
	}

	private void DrawEditorDropdownArrow(SpriteBatch sb, Rectangle row)
	{
		MobileMenuFrame.DropdownDivider(sb, row, layout.Scale);
		Texture2D arrow = Texture("WorldDropdown");
		sb.Draw(arrow, new Vector2(row.Right - 22 * layout.Scale, row.Center.Y), null, Color.White, -MathHelper.PiOver2,
			arrow.Size() * .5f, 20 * layout.Scale / Math.Max(arrow.Width, arrow.Height), SpriteEffects.None, 0f);
	}

	private void DrawEditorSurface(SpriteBatch sb, Rectangle bounds, bool selected = false, bool enabled = true)
	{
		bool held = enabled && EditorPressed(bounds);
		string texture = held ? "EditorPressed" : selected ? "EditorSelected" : "EditorButton";
		MobileMenuFrame.Draw(sb, Texture(texture), bounds, enabled ? Color.White : Color.White * .5f, layout.Scale, 8,
			UiTextureAssets.UseMobileTextures || MobileInterfaceSkin.Active ? new Color(185, 185, 215) * (enabled ? 1f : .5f) : null);
	}

	private void DrawEditorSwitch(SpriteBatch sb, Rectangle bounds, string label, bool active, string glyph)
	{
		DrawEditorSurface(sb, bounds, active);
		if (!UiTextureAssets.UseMobileTextures) {
			int side = Math.Max(1, (int)(24 * layout.Scale));
			int inset = (int)(8 * layout.Scale);
			sb.Draw(UiTextureAssets.Request(glyph).Value,
				new Rectangle(bounds.X + inset, bounds.Center.Y - side / 2, side, side), Color.White * (active ? 1f : .7f));
			bounds = new Rectangle(bounds.X + inset + side, bounds.Y, bounds.Width - side - inset * 2, bounds.Height);
		}
		Label(sb, label, bounds, .64f, true);
	}

	private void DrawEditorToolSurface(SpriteBatch sb, Rectangle bounds, bool enabled = true)
	{
		MobileMenuFrame.Draw(sb, Texture(enabled && EditorPressed(bounds) ? "EditorPressed" : "EditorToolButton"),
			bounds, Color.White, layout.Scale, 8);
	}

	private void DrawEditorPanel(SpriteBatch sb, Rectangle bounds)
	{
		if (UiTextureAssets.UseMobileTextures)
			MobileMenuFrame.Draw(sb, Texture("EditorSelected"), bounds, new Color(130, 150, 120, 205), layout.Scale, 8);
		else
			MobileMenuFrame.Draw(sb, Texture("Panel"), bounds,
				(PcUiPalette.Active ? PcUiPalette.EditorPanelTint : Color.White) * .96f, layout.Scale, 20);
	}

	private void DrawEditorTab(SpriteBatch sb, Rectangle bounds, string icon, string text, bool active)
	{
		DrawEditorSurface(sb, bounds, active);
		Texture2D tabIcon = EditorTabTexture(icon);
		int size = Math.Max(20, (int)(30 * layout.Scale));
		Rectangle iconBounds = new(bounds.X + (int)(8 * layout.Scale), bounds.Center.Y - size / 2, size, size);
		sb.Draw(tabIcon, iconBounds, active ? Color.White : Color.White * .65f);
		Label(sb, text, new Rectangle(iconBounds.Right, bounds.Y, bounds.Right - iconBounds.Right - (int)(5 * layout.Scale), bounds.Height), .75f, true, display: true);
	}

	private Texture2D EditorTabTexture(string name)
	{
		string menuPath = $"MobileJoystick/Assets/MobileMenu/{name}";
		if (UiTextureAssets.HasAsset(menuPath)) return Texture(name);
		string inventoryPath = $"MobileJoystick/Assets/MobileInventory/{name}";
		if (UiTextureAssets.HasAsset(inventoryPath))
			return UiTextureAssets.Request(inventoryPath, AssetRequestMode.ImmediateLoad).Value;
		return ControlTexture(name);
	}

	private void DrawEditorFooterButton(SpriteBatch sb, Rectangle bounds, string icon, string text)
	{
		if (icon == "EditorApply" && !UiTextureAssets.UseMobileTextures && !PcUiPalette.Active && !EditorPressed(bounds))
			MobileMenuFrame.Draw(sb, Texture("EditorActionGreen"), bounds, Color.White, layout.Scale, 8);
		else DrawEditorSurface(sb, bounds);
		Texture2D buttonIcon = UiTextureAssets.HasAsset($"MobileJoystick/Assets/MobileMenu/{icon}") ? Texture(icon) : ControlTexture(icon);
		if (buttonIcon != null) {
			int size = Math.Max(20, (int)(28 * layout.Scale));
			Rectangle iconBounds = new(bounds.X + (int)(10 * layout.Scale), bounds.Center.Y - size / 2, size, size);
			sb.Draw(buttonIcon, iconBounds, Color.White);
			Label(sb, text, new Rectangle(iconBounds.Right, bounds.Y, bounds.Right - iconBounds.Right - (int)(8 * layout.Scale), bounds.Height), .76f, true, display: true);
		}
		else Label(sb, text, bounds, .76f, true, display: true);
	}
}
