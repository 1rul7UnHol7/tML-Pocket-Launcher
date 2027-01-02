using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

internal sealed class MobileInterfaceLayoutEditor
{
	private sealed record BaseEdit(MobileInterfaceLayoutProfile Layout, MobileCustomPreset Controls);
	private readonly List<BaseEdit> undo = new();
	private readonly List<BaseEdit> redo = new();
	private const MobileInterfaceRegion ModLayoutRegion = MobileInterfaceRegion.CalamityDifficulty;
	private const string CalamityModName = "CalamityMod";
	private sealed record ExternalEdit(string ModName, MobileInterfaceRegionLayout ModLayout,
		Dictionary<string, MobileInterfaceRegionLayout> Elements, Dictionary<string, (Vector2 Center, float Scale)> Panels);
	private sealed class ModHistory
	{
		internal readonly List<ExternalEdit> Undo = new(), Redo = new();
	}
	private readonly Dictionary<string, ModHistory> modHistories = new(StringComparer.OrdinalIgnoreCase);
	private ModHistory selectedModHistory;
	private readonly List<ExternalUiLayoutAdapter> selectedModAdapters = new();
	internal readonly Dictionary<MobileInterfaceRegion, Rectangle> RenderedRegions = new();
	private readonly List<ExternalUiBounds> livePanels = new();
	private readonly Dictionary<string, (Vector2 Center, float Scale)> openingPanels = new(StringComparer.OrdinalIgnoreCase);
	private bool externalSaveAttempted;
	private const int HistoryLimit = 32;

	public MobileInterfaceLayoutProfile Draft { get; private set; }
	public MobileInterfaceLayoutProfile Opening { get; private set; }
	public MobileCustomPreset ControlDraft { get; private set; }
	public MobileCustomPreset OpeningControls { get; private set; }
	public MobileInterfaceRegion Selected { get; set; } = MobileInterfaceRegion.Hotbar;
	public bool InventoryView { get; set; }
	private static readonly MobileInterfaceRegion[] InventoryPanels = {
		MobileInterfaceRegion.InventoryLeftPanel, MobileInterfaceRegion.InventoryRightPanel
	};
	public MobileInterfaceRegion[] SceneRegions => InventoryView
		? InventoryPanels
		: new List<MobileInterfaceRegion>(RenderedRegions.Keys).ToArray();

	public bool ExternalView { get; set; }
	public string SelectedModName { get; private set; }
	public string SelectedModDisplayName { get; private set; }
	public string SelectedExternalUiId { get; private set; }
	public bool IsOpen { get; private set; }
	public bool CanUndo => ExternalView ? selectedModHistory?.Undo.Count > 0 : undo.Count > 0;
	public bool CanRedo => ExternalView ? selectedModHistory?.Redo.Count > 0 : redo.Count > 0;

	internal IReadOnlyList<ExternalUiLayoutAdapter> SelectedModAdapters {
		get {
			selectedModAdapters.Clear();
			foreach (var adapter in ExternalUiLayoutRegistry.Registered)
				if (IsSelectedMod(adapter.ModName)) selectedModAdapters.Add(adapter);
			selectedModAdapters.Sort((left, right) => StringComparer.CurrentCultureIgnoreCase.Compare(left.Name, right.Name));
			return selectedModAdapters;
		}
	}

	public void SelectMod(string name, string displayName)
	{
		ExternalView = true;
		SelectedModName = name;
		SelectedModDisplayName = displayName;
		SelectedExternalUiId = null;
		if (!modHistories.TryGetValue(name, out selectedModHistory))
			modHistories[name] = selectedModHistory = new ModHistory();
	}

	private bool IsSelectedMod(string name) => SelectedModName != null && string.Equals(name, SelectedModName, StringComparison.OrdinalIgnoreCase);

	public void Open(MobileInterfaceLayoutProfile profile, MobileCustomPreset controls = null)
	{
		Opening = profile?.Clone() ?? new MobileInterfaceLayoutProfile();
		Draft = Opening.Clone();
		OpeningControls = MobileCustomControls.Clone(controls);
		ControlDraft = MobileCustomControls.Clone(controls);
		Selected = MobileInterfaceRegion.Hotbar;
		InventoryView = false;
		ExternalView = false;
		undo.Clear(); redo.Clear();
		modHistories.Clear();
		selectedModHistory = null;
		SelectedModName = SelectedModDisplayName = SelectedExternalUiId = null;
		selectedModAdapters.Clear();
		externalSaveAttempted = false;
		openingPanels.Clear();
		RenderedRegions.Clear();
		IsOpen = true;
		ExternalUiLayoutRegistry.SetEditing(true);
	}

	public void Close(bool keepExternalChanges = false)
	{
		if (!keepExternalChanges) {
			RestorePanels(openingPanels);
			if (externalSaveAttempted) SaveEditedPanels();
		}
		ExternalUiLayoutRegistry.SetEditing(false);
		IsOpen = false;
		Draft = null;
		Opening = null;
		ControlDraft = null;
		OpeningControls = null;
		undo.Clear(); redo.Clear();
		modHistories.Clear();
		selectedModHistory = null;
		SelectedModName = SelectedModDisplayName = SelectedExternalUiId = null;
		selectedModAdapters.Clear();
		openingPanels.Clear();
		RenderedRegions.Clear();
		livePanels.Clear();
	}

	private static MobileHotbarMode HotbarMode => MobileJoystickConfig.Instance?.HotbarMode ?? default;
	private static MobileInterfaceRegion StorageRegion(MobileInterfaceRegion region) =>
		region == MobileInterfaceRegion.Hotbar ? HotbarMode.Region : region;

	public MobileInterfaceRegionLayout Resolve(MobileInterfaceRegion region, int width, int height)
	{
		var entry = (region == MobileInterfaceRegion.Hotbar ? HotbarMode.Placement(Draft) : Draft?.Get(region))
			?? new MobileInterfaceRegionLayout();
		Rectangle bounds = DefaultBounds(region, width, height);
		return new MobileInterfaceRegionLayout {
			CenterX = float.IsNaN(entry.CenterX) ? bounds.Center.X / Math.Max(1f, width) : entry.CenterX,
			CenterY = float.IsNaN(entry.CenterY) ? bounds.Center.Y / Math.Max(1f, height) : entry.CenterY,
			Scale = Math.Clamp(entry.Scale, .5f, MaximumScale(region, width, height))
		};
	}

	private static bool FitRegionHeight(MobileInterfaceRegion region) => region != MobileInterfaceRegion.Hotbar
		|| HotbarMode.Orientation == MobileHotbarOrientation.Horizontal;

	public float MaximumScale(MobileInterfaceRegion region, int width, int height)
		=> MobileInterfaceLayoutProfile.MaximumScaleFor(DefaultBounds(region, width, height), new Rectangle(0, 0, width, height), FitRegionHeight(region));

	public Rectangle Bounds(MobileInterfaceRegion region, int width, int height)
	{
		if (region == MobileInterfaceRegion.Hotbar)
			return MobileJoystickLayout.CreateHotbarLayout(MobileJoystickConfig.Instance, width, height, true, Draft).Bounds;
		Rectangle defaults = DefaultBounds(region, width, height);
		if (Draft?.Has(region) != true) return defaults;
		Rectangle viewport = new(0, 0, width, height);
		return MobileInterfaceLayoutProfile.Transform(Resolve(region, width, height), defaults, defaults,
			viewport, viewport, FitRegionHeight(region));
	}


	public void Move(MobileInterfaceRegion region, Vector2 delta, int width, int height, bool record = true)
	{
		if (record) PushUndo();
		MobileInterfaceRegionLayout entry = Resolve(region, width, height);
		Rectangle defaults = DefaultBounds(region, width, height);
		Rectangle safe = new Rectangle(0, 0, width, height);
		float halfWidth = Math.Min(defaults.Width * entry.Scale * .5f, safe.Width * .5f);
		float halfHeight = Math.Min(defaults.Height * entry.Scale * .5f, safe.Height * .5f);
		// Keep fractional contact movement. Feeding the rounded render rectangle
		// back into the gesture discards small upward deltas on high-DPI phones.
		float cx = Math.Clamp(entry.CenterX * width, safe.Left + halfWidth, safe.Right - halfWidth);
		float cy = Math.Clamp(entry.CenterY * height, safe.Top + halfHeight, safe.Bottom - halfHeight);
		cx = Math.Clamp(cx + delta.X, safe.Left + halfWidth, safe.Right - halfWidth);
		cy = Math.Clamp(cy + delta.Y, safe.Top + halfHeight, safe.Bottom - halfHeight);
		Draft.Set(StorageRegion(region), new MobileInterfaceRegionLayout { CenterX = cx / Math.Max(1f, width), CenterY = cy / Math.Max(1f, height), Scale = entry.Scale });
	}

	public void SetInventoryTexture(string key, string uri)
	{
		PushUndo();
		if (uri == null) Draft.InventoryTextures?.Remove(key);
		else (Draft.InventoryTextures ??= new(StringComparer.Ordinal))[key] = uri;
	}

	public void SetElementTexture(string id, string uri)
	{
		PushUndo();
		if (uri == null) Draft.InventoryElementTextures?.Remove(id);
		else (Draft.InventoryElementTextures ??= new(StringComparer.Ordinal))[id] = uri;
	}

	public float ElementScale(string id)
		=> id != null && Draft.InventoryElements?.TryGetValue(id, out var entry) == true ? entry.Scale : 1f;

	public void PlaceElement(string id, MobileInterfaceRegion? panel, Vector2 center, float scale, Vector2 baseSize, int width, int height)
	{
		var inventory = new MobileInventoryLayout(width, height, -1, Draft);
		var safe = inventory.SafeViewport;
		if (panel is { } group) {
			var placement = inventory.PanelPlacement(group);
			Point original = inventory.RegionBounds(group).Center;
			center = new Vector2(original.X, original.Y) + (center - placement.Center) / placement.Scale;
			baseSize /= placement.Scale;
		}
		scale = Math.Clamp(scale, .5f, 2f);
		Vector2 half = Vector2.Min(baseSize * (scale / 2f), new Vector2(safe.Width, safe.Height) / 2f);
		center = Vector2.Clamp(center, new Vector2(safe.Left, safe.Top) + half, new Vector2(safe.Right, safe.Bottom) - half);
		(Draft.InventoryElements ??= new(StringComparer.Ordinal))[id] = new MobileInterfaceRegionLayout {
			CenterX = center.X / width, CenterY = center.Y / height, Scale = scale
		};
	}

	public void ResetElement(string id)
	{
		if (id == null || Draft.InventoryElements?.ContainsKey(id) != true) return;
		PushUndo();
		Draft.InventoryElements.Remove(id);
	}

	public void BeginGesture()
	{
		if (ExternalView) PushExternalUndo();
		else PushUndo();
	}

	public void SetScale(MobileInterfaceRegion region, float scale, int width, int height, bool record = true)
	{
		if (record) PushUndo();
		MobileInterfaceRegionLayout entry = Resolve(region, width, height);
		Rectangle bounds = DefaultBounds(region, width, height);
		float nextScale = Math.Clamp(scale, .5f, MaximumScale(region, width, height));
		if (region is MobileInterfaceRegion.InventoryLeftPanel or MobileInterfaceRegion.InventoryRightPanel) {
			// Keep the top outside corner in place while the panel grows inward.
			var viewport = new Rectangle(0, 0, width, height);
			var (center, oldScale) = MobileInterfaceLayoutProfile.Placement(entry, bounds, viewport, viewport);
			float direction = region == MobileInterfaceRegion.InventoryLeftPanel ? 1f : -1f;
			center += new Vector2(direction * bounds.Width, bounds.Height) * ((nextScale - oldScale) / 2f);
			Draft.Set(region, new MobileInterfaceRegionLayout { CenterX = center.X / width, CenterY = center.Y / height, Scale = nextScale });
			return;
		}
		Draft.Set(StorageRegion(region), new MobileInterfaceRegionLayout { CenterX = entry.CenterX, CenterY = entry.CenterY, Scale = nextScale });
		ClampToViewport(region, bounds, width, height);
	}

	public void ResetSelected(int width, int height)
	{
		PushUndo();
		Draft.Reset(StorageRegion(Selected));
	}

	public void RestoreDefaults()
	{
		PushUndo();
		ControlDraft = MobileCustomControls.Clone(OpeningControls);
		RestoreBaseLayout(new MobileInterfaceLayoutProfile {
			Style = Draft.Style, InventoryTextures = Draft.InventoryTextures, InventoryElementTextures = Draft.InventoryElementTextures
		});
	}

	public void Undo()
	{
		if (!CanUndo) return;
		if (ExternalView) {
			RestoreHistory(selectedModHistory.Undo, selectedModHistory.Redo);
			return;
		}
		redo.Add(CaptureBaseEdit());
		RestoreBaseEdit(undo[^1]);
		undo.RemoveAt(undo.Count - 1);
	}

	public void Redo()
	{
		if (!CanRedo) return;
		if (ExternalView) {
			RestoreHistory(selectedModHistory.Redo, selectedModHistory.Undo);
			return;
		}
		undo.Add(CaptureBaseEdit());
		RestoreBaseEdit(redo[^1]);
		redo.RemoveAt(redo.Count - 1);
	}

	public MobileInterfaceLayoutProfile Apply()
	{
		Draft.Validate();
		externalSaveAttempted = true;
		SaveEditedPanels();
		return Draft.Clone();
	}

	private bool ControlsChanged()
	{
		if (ControlDraft == null) return false;
		if (ControlDraft.UseMobileLayoutPositions != OpeningControls.UseMobileLayoutPositions) return true;
		for (int i = 0; i < ControlDraft.Controls.Count; i++) {
			var current = ControlDraft.Controls[i];
			var previous = OpeningControls.Controls[i];
			if (current.X != previous.X || current.Y != previous.Y || current.ModUiLayer != previous.ModUiLayer) return true;
		}
		return false;
	}

	internal void Save(MobileJoystickConfig config, Action save)
	{
		var previousLayout = config.InterfaceOverride;
		bool changed = ControlsChanged();
		var previousControls = MobileJoystickLayout.GetCustomPreset(config);
		void SetControls(MobileCustomPreset preset)
		{
			if (config.ControlLayout == MobileControlLayoutMode.Custom)
				config.CustomPresets[Math.Clamp(config.ActiveCustomPresetIndex, 0, config.CustomPresets.Count - 1)] = preset;
			else config.SetEditedLayout(config.ControlLayout, preset);
		}

		try {
			config.InterfaceLayout = Apply();
			if (changed) SetControls(MobileCustomControls.Clone(ControlDraft));
			save();
		}
		catch {
			config.InterfaceLayout = previousLayout;
			if (changed) SetControls(previousControls);
			throw;
		}
	}

	internal bool SetControlLayer(string id, ModUiLayerPreference preference)
	{
		var control = Control(id);
		if (control == null || control.ModUiLayer == preference) return false;
		PushUndo();
		control.ModUiLayer = preference;
		return true;
	}

	internal MobileCustomControl Control(string id)
		=> id == null ? null : ControlDraft?.Controls?.Find(control => control?.Id == id);

	private void SaveEditedPanels()
	{
		foreach (string id in openingPanels.Keys) {
			var adapter = ExternalUiLayoutRegistry.Find(id);
			if (adapter == null) continue;
			try { adapter.Save(); }
			catch (Exception error) { MobileControlsSession.Logger.Warn($"Could not save {adapter.Name} layout", error); }
		}
	}

	public void CaptureExternalSelection(string id)
	{
		var adapter = ExternalUiLayoutRegistry.Find(id);
		SelectedExternalUiId = IsSelectedMod(adapter?.ModName) ? adapter.Id : null;
	}

	public ExternalUiLayoutAdapter SelectedExternalUi {
		get {
			var adapter = ExternalUiLayoutRegistry.Find(SelectedExternalUiId);
			return IsSelectedMod(adapter?.ModName) ? adapter : null;
		}
	}

	public void ResetSelectedExternalUi()
	{
		ExternalUiLayoutAdapter adapter = SelectedExternalUi;
		if (adapter == null) return;
		PushExternalUndo();
		adapter.RestoreDefault();
	}

	public void ResetExternalUiDefaults()
	{
		if (SelectedModName == null) return;
		var adapters = SelectedModAdapters;
		var saved = CaptureExternalEdit(SelectedModName);
		if (adapters.Count == 0 && saved.Elements.Count == 0 && saved.ModLayout == null) return;
		PushExternalUndo(saved);
		foreach (ExternalUiLayoutAdapter adapter in adapters) adapter.RestoreDefault();
		foreach (var id in saved.Elements.Keys) Draft.ExternalElements?.Remove(id);
		MobileExternalUiSystem.InvalidateSavedLayoutOwners();
		if (IsSelectedMod(CalamityModName)) Draft.Reset(ModLayoutRegion);
	}

	internal IReadOnlyList<ExternalUiBounds> PreviewPanels()
	{
		MobileExternalUiSystem.CollectBounds(livePanels);
		livePanels.RemoveAll(panel => !IsSelectedMod(panel.ModName));
		return livePanels;
	}

	private ExternalEdit CaptureExternalEdit(string modName)
	{
		var panels = new Dictionary<string, (Vector2 Center, float Scale)>(StringComparer.OrdinalIgnoreCase);
		foreach (var adapter in ExternalUiLayoutRegistry.Registered) {
			if (adapter.UsesProfile || !string.Equals(adapter.ModName, modName, StringComparison.OrdinalIgnoreCase)) continue;
			Rectangle bounds = adapter.Bounds;
			if (!bounds.IsEmpty) panels[adapter.Id] = (new Vector2(bounds.Center.X, bounds.Center.Y), adapter.Scale);
		}
		var elements = new Dictionary<string, MobileInterfaceRegionLayout>(StringComparer.Ordinal);
		string prefix = modName + ".";
		if (Draft.ExternalElements != null) {
			foreach (var pair in Draft.ExternalElements)
				if (pair.Key.StartsWith(prefix, StringComparison.OrdinalIgnoreCase) && pair.Value != null)
					elements.Add(pair.Key, pair.Value.Clone());
		}
		var difficulty = string.Equals(modName, CalamityModName, StringComparison.OrdinalIgnoreCase) && Draft.Has(ModLayoutRegion)
			? Draft.Get(ModLayoutRegion).Clone() : null;
		return new ExternalEdit(modName, difficulty, elements, panels);
	}

	private static void RestorePanels(Dictionary<string, (Vector2 Center, float Scale)> panels)
	{
		foreach (var pair in panels) {
			var adapter = ExternalUiLayoutRegistry.Find(pair.Key);
			if (adapter == null || adapter.UsesProfile) continue;
			adapter.Resize(pair.Value.Scale);
			adapter.Move(pair.Value.Center, clampToScreen: false);
		}
	}

	private void RestoreExternalEdit(ExternalEdit edit)
	{
		RestorePanels(edit.Panels);
		if (string.Equals(edit.ModName, CalamityModName, StringComparison.OrdinalIgnoreCase)) {
			if (edit.ModLayout != null) Draft.Set(ModLayoutRegion, edit.ModLayout);
			else Draft.Reset(ModLayoutRegion);
		}
		string prefix = edit.ModName + ".";
		if (Draft.ExternalElements != null) {
			foreach (var id in new List<string>(Draft.ExternalElements.Keys))
				if (id.StartsWith(prefix, StringComparison.OrdinalIgnoreCase)) Draft.ExternalElements.Remove(id);
		}
		foreach (var pair in edit.Elements)
			(Draft.ExternalElements ??= new(StringComparer.Ordinal))[pair.Key] = pair.Value.Clone();
		MobileExternalUiSystem.InvalidateSavedLayoutOwners();
	}

	private void RestoreBaseLayout(MobileInterfaceLayoutProfile profile)
	{
		if (Draft.Has(ModLayoutRegion)) profile.Set(ModLayoutRegion, Draft.Get(ModLayoutRegion));
		else profile.Reset(ModLayoutRegion);
		profile.ExternalElements = Draft.ExternalElements;
		MobileExternalUiSystem.InvalidateSavedLayoutOwners();
		Draft = profile;
	}

	private BaseEdit CaptureBaseEdit() => new(Draft?.Clone(), MobileCustomControls.Clone(ControlDraft));

	private void RestoreBaseEdit(BaseEdit edit)
	{
		RestoreBaseLayout(edit.Layout);
		ControlDraft = MobileCustomControls.Clone(edit.Controls);
	}

	private void RestoreHistory(List<ExternalEdit> source, List<ExternalEdit> destination)
	{
		destination.Add(CaptureExternalEdit(SelectedModName));
		RestoreExternalEdit(source[^1]);
		source.RemoveAt(source.Count - 1);
	}

	private void PushExternalUndo(ExternalEdit snapshot = null)
	{
		if (selectedModHistory == null) return;
		snapshot ??= CaptureExternalEdit(SelectedModName);
		foreach (var pair in snapshot.Panels) openingPanels.TryAdd(pair.Key, pair.Value);
		selectedModHistory.Undo.Add(snapshot);
		if (selectedModHistory.Undo.Count > HistoryLimit) selectedModHistory.Undo.RemoveAt(0);
		selectedModHistory.Redo.Clear();
	}

	private void ClampToViewport(MobileInterfaceRegion region, Rectangle defaults, int width, int height)
	{
		Rectangle bounds = Bounds(region, width, height);
		MobileInterfaceRegionLayout entry = Resolve(region, width, height);
		Rectangle safe = new Rectangle(0, 0, width, height);
		float halfWidth = Math.Min(defaults.Width * entry.Scale * .5f, safe.Width * .5f);
		float halfHeight = Math.Min(defaults.Height * entry.Scale * .5f, safe.Height * .5f);
		float cx = Math.Clamp(bounds.Center.X, safe.Left + halfWidth, safe.Right - halfWidth);
		float cy = Math.Clamp(bounds.Center.Y, safe.Top + halfHeight, safe.Bottom - halfHeight);
		Draft.Set(StorageRegion(region), new MobileInterfaceRegionLayout { CenterX = cx / Math.Max(1f, width), CenterY = cy / Math.Max(1f, height), Scale = entry.Scale });
	}

	private void PushUndo()
	{
		if (Draft == null) return;
		undo.Add(CaptureBaseEdit());
		if (undo.Count > HistoryLimit) undo.RemoveAt(0);
		redo.Clear();
	}

	internal static Rectangle DefaultBounds(MobileInterfaceRegion region, int width, int height)
	{
		if (region == MobileInterfaceRegion.PauseMenu) {
			int rows = MobilePauseMenu.Create(Terraria.Social.SocialAPI.Network?.CanInvite() == true, Terraria.Main.LocalPlayer.difficulty == 3).Length;
			var layout = new MobileMenuLayout(width, height, false, rows, editing: true);
			return layout.VisibleBounds;
		}
		if (!MobileMenuPanelGeometry.Design(region).IsEmpty) return MobileMenuPanelGeometry.DefaultBounds(region, width, height);
		if (Array.IndexOf(MobileTitleLayout.Regions, region) >= 0) return MobileTitleLayout.DefaultBounds(region, width, height);
		if (region == MobileInterfaceRegion.PerformanceHud) return MobilePerformanceHud.DefaultBounds(width, height);
		if (region == MobileInterfaceRegion.BossBar) return MobileBossBarSystem.DefaultEditorBounds(width, height);
		if (region == MobileInterfaceRegion.Hotbar) {
			MobileHotbarLayout hotbar = MobileJoystickLayout.CreateHotbarLayout(MobileJoystickConfig.Instance, width, height, false);
			return hotbar.Bounds;
		}
		var inventory = new MobileInventoryLayout(width, height);
		return inventory.RegionBounds(region);
	}

}
