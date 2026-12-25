using System;
using System.Collections.Generic;
using System.Linq;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

internal readonly struct MobileHotbarLayout
{
	public const int SlotCount = 10;
	private readonly Rectangle defaultBounds;
	private readonly Vector2 groupCenter;
	private readonly float groupScale;
	private readonly MobileHotbarOrientation orientation;
	private readonly Rectangle inventoryBounds, settingsBounds;
	private readonly bool hasInventory, hasSettings;

	public MobileHotbarLayout(float scale, int slotSize, int padding, int startX, int startY, int sideButtonSize,
		MobileInterfaceLayoutProfile profile = null, int width = 0, int height = 0,
		Rectangle? usableBoundsOverride = null, MobileHotbarOrientation orientation = MobileHotbarOrientation.Vertical,
		bool hasInventory = true, bool hasSettings = true)
	{
		this.hasInventory = hasInventory;
		this.hasSettings = hasSettings;
		Scale = scale;
		SlotSize = slotSize;
		Padding = padding;
		StartX = startX;
		StartY = startY;
		SideButtonSize = sideButtonSize;
		this.orientation = orientation;
		var viewport = new Rectangle(0, 0, width, height);
		int left = startX - padding - sideButtonSize;
		inventoryBounds = new Rectangle(left, startY, sideButtonSize, sideButtonSize);
		Rectangle lastSlot = GetBaseSlot(SlotCount - 1);
		int settingsY = orientation == MobileHotbarOrientation.Horizontal ? lastSlot.Bottom + padding : lastSlot.Bottom - sideButtonSize;
		settingsBounds = new Rectangle(left, settingsY, sideButtonSize, sideButtonSize);
		defaultBounds = Rectangle.Union(Rectangle.Union(inventoryBounds, settingsBounds), lastSlot);
		(groupCenter, groupScale) = profile?.Has(MobileInterfaceRegion.Hotbar) == true
			? MobileInterfaceLayoutProfile.Placement(profile.Get(MobileInterfaceRegion.Hotbar), defaultBounds, viewport,
				usableBoundsOverride ?? viewport)
			: (BaseCenter, 1f);
	}

	public float Scale { get; }

	public int SlotSize { get; }

	public int Padding { get; }

	public int StartX { get; }

	public int StartY { get; }

	public int SideButtonSize { get; }
	public int Rows => orientation == MobileHotbarOrientation.Horizontal ? 1 : 5;

	internal static Vector2 ButtonCenter(Rectangle bounds) => new(bounds.X + bounds.Width * .5f, bounds.Y + bounds.Height * .5f);
	public Rectangle InventoryButton => hasInventory ? Apply(inventoryBounds) : Rectangle.Empty;
	public Rectangle SettingsButton => hasSettings ? Apply(settingsBounds) : Rectangle.Empty;
	private Vector2 BaseCenter => new(defaultBounds.X + defaultBounds.Width * .5f, defaultBounds.Y + defaultBounds.Height * .5f);
	internal Vector2 Center => groupCenter;
	public Rectangle Bounds => Apply(defaultBounds);
	public Rectangle GetSlot(int slotIndex) => Apply(GetBaseSlot(slotIndex));

	private Rectangle GetBaseSlot(int slotIndex)
	{
		int column = orientation == MobileHotbarOrientation.Horizontal ? slotIndex : slotIndex / Rows;
		int row = orientation == MobileHotbarOrientation.Horizontal ? 0 : slotIndex % Rows;
		return new Rectangle(StartX + column * (SlotSize + Padding), StartY + row * (SlotSize + Padding), SlotSize, SlotSize);
	}

	public float EffectiveScale => GetSlot(0).Width / 50f;

	private Rectangle Apply(Rectangle rectangle)
	{
		Vector2 origin = BaseCenter;
		// Round shared edges identically, including the bottom of Settings and the last slot.
		int left = (int)MathF.Round(groupCenter.X + (rectangle.Left - origin.X) * groupScale);
		int top = (int)MathF.Round(groupCenter.Y + (rectangle.Top - origin.Y) * groupScale);
		int right = (int)MathF.Round(groupCenter.X + (rectangle.Right - origin.X) * groupScale);
		int bottom = (int)MathF.Round(groupCenter.Y + (rectangle.Bottom - origin.Y) * groupScale);
		return new Rectangle(left, top, right - left, bottom - top);
	}
}

internal static class MobileJoystickLayout
{
	private const float HotbarLeftMargin = .047f;

	internal static float GetHudScale(int width, int height)
		=> 1.8f * Math.Min(height / 1080f, width / 1920f) * MobileUiScale.HudRatio;

	public static float GetControlScale(MobileJoystickConfig config)
		=> GetControlScale(config, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);

	internal static float GetControlScale(MobileJoystickConfig config, int width, int height)
	{
		float screenScale = Math.Min(height / 1080f, width / 1920f);
		return (config?.ControlScale ?? 1.8f) * screenScale;
	}

	public static MobileHotbarLayout CreateHotbarLayout(MobileJoystickConfig config)
		=> CreateHotbarLayout(config, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);

	internal static MobileHotbarLayout CreateHotbarLayout(MobileJoystickConfig config, int width, int height)
		=> CreateHotbarLayout(config, width, height, true);

	internal static MobileHotbarLayout CreateHotbarLayout(MobileJoystickConfig config, int width, int height, bool applyInterfaceLayout)
		=> CreateHotbarLayout(config, width, height, applyInterfaceLayout, null);

	internal static MobileHotbarLayout CreateHotbarLayout(MobileJoystickConfig config, int width, int height,
		bool applyInterfaceLayout, MobileInterfaceLayoutProfile profileOverride)
		=> CreateHotbarLayout(config, width, height, applyInterfaceLayout, profileOverride, null);

	internal static MobileHotbarLayout CreateHotbarLayout(MobileJoystickConfig config, int width, int height,
		bool applyInterfaceLayout, MobileInterfaceLayoutProfile profileOverride, Rectangle? usableBoundsOverride, MobileCustomPreset preset = null)
	{
		bool horizontal = config?.HotbarOrientation == MobileHotbarOrientation.Horizontal;
		float fit = horizontal ? Math.Min(width / 590f, height / 110f) : width / 166f;
		float scale = Math.Min(GetHudScale(width, height), fit);
		int slotSize = Math.Max(16, (int)(50f * scale));
		int padding = Math.Max(2, (int)(3f * scale));
		int sideButtonSize = Math.Max(1, (int)(slotSize * (38f / 50f)));
		int edge = Math.Max(4, (int)((config?.EdgePadding ?? 18) * scale * 0.5f));
		int startX = Math.Max(edge, (int)(width * HotbarLeftMargin)) + sideButtonSize + padding;
		int startY = Math.Max(4, (int)(6f * scale));
		preset ??= MobileMenuSystem.TouchPreviewPreset ?? GetCustomPreset(config);
		bool useCustomButtons = preset != null && !preset.UseMobileLayoutPositions;
		var (inventory, settings) = useCustomButtons ? FindHotbarButtons(preset) : (null, null);

		int columns = horizontal ? 10 : 2;
		startX = Math.Clamp(startX, edge + sideButtonSize + padding,
			Math.Max(edge + sideButtonSize + padding, width - edge - columns * (slotSize + padding) + padding));
		return new MobileHotbarLayout(scale, slotSize, padding, startX, startY, sideButtonSize,
			applyInterfaceLayout ? profileOverride ?? MobileMenuSystem.InterfaceLayoutDraft ?? config?.InterfaceLayout : null, width, height,
			usableBoundsOverride,
			config?.HotbarOrientation ?? MobileHotbarOrientation.Vertical, !useCustomButtons || inventory != null, !useCustomButtons || settings != null);
	}

	private static (MobileCustomControl Inventory, MobileCustomControl Settings) FindHotbarButtons(MobileCustomPreset preset)
		=> (FindHotbarButton(preset, MobileControlAction.Inventory), FindHotbarButton(preset, MobileControlAction.Settings));

	private static MobileCustomControl FindHotbarButton(MobileCustomPreset preset, MobileControlAction action)
	{
		MobileCustomControl first = null;
		string defaultId = action switch {
			MobileControlAction.Inventory => "button-Inventory",
			MobileControlAction.Settings => "button-Settings",
			_ => "button-" + action
		};
		string launcherBinding = action switch {
			MobileControlAction.Inventory => "ACTION_Inventory",
			MobileControlAction.Settings => "ACTION_Settings",
			_ => "ACTION_" + action
		};
		foreach (var control in preset.Controls) {
			if (control.Kind != MobileCustomControlKind.Button) continue;
			if (control.Launcher == null ? control.Action != action
				: control.Launcher.Type != "button" || !control.Launcher.Flag("isVisible", true)
					|| (control.Launcher.String("keycode") != launcherBinding
						&& !(action == MobileControlAction.Settings && control.Launcher.String("keycode") == "KEYBOARD_ESCAPE"))) continue;
			if (control.Id == defaultId) return control;
			first ??= control;
		}
		return first;
	}

	internal static bool IsHotbarButton(MobileCustomPreset preset, MobileCustomControl control)
		=> preset != null && control != null && (FindHotbarButton(preset, MobileControlAction.Inventory) == control
			|| FindHotbarButton(preset, MobileControlAction.Settings) == control);

	internal static MobileCustomPreset GetCustomPreset(MobileJoystickConfig config)
	{
		if (config?.EditedLayout(config.ControlLayout) is { } edited) return edited;
		if (config?.ControlLayout == MobileControlLayoutMode.Custom
			&& config.CustomPresets != null && config.CustomPresets.Count > 0) {
			int selectedPreset = Math.Clamp(config.ActiveCustomPresetIndex, 0, config.CustomPresets.Count - 1);
			return config.CustomPresets[selectedPreset];
		}
		return null;
	}

	// The HUD layout is rebuilt by several callers every frame; reuse it until any input to it changes.
	private readonly record struct ControlsLayoutKey(MobileJoystickConfig Config, int Width, int Height, MobileCustomPreset Preset,
		List<MobileCustomControl> PresetControls, bool PresetUsesMobilePositions, int PresetControlCount, float ControlScale, int EdgePadding,
		float LeftOffsetX, float LeftOffsetY, float RightOffsetX, float RightOffsetY, MobileControlLayoutMode Mode, bool ShowTopButtons,
		bool ShowModHotkeyWheel, int ModWheelCount, MobileHotbarOrientation Orientation, float UiScaleWanted, float ToolbarY,
		MobileInterfaceLayoutProfile Profile, int ProfileVersion, bool OverlayButtons);

	private static bool hasCachedControlsLayout;
	private static ControlsLayoutKey cachedControlsLayoutKey;
	private static MobileControlLayout cachedControlsLayout;

	internal static bool OverlayMapVisible => Main.mapEnabled && Main.mapStyle == 2 && !Main.mapFullscreen && !Main.gameMenu;

	public static MobileControlLayout CreateControlsLayout(MobileJoystickConfig config, int width, int height, MobileCustomPreset customPreset = null,
		bool includeOverlayControls = true)
	{
		if (MobileMenuSystem.EditingCustomControls || MobileMenuSystem.DrawingEditorScene) {
			hasCachedControlsLayout = false;
			return BuildControlsLayout(config, width, height, customPreset);
		}
		if (customPreset != null)
			return BuildControlsLayout(config, width, height, customPreset);

		MobileCustomPreset preset = GetCustomPreset(config);
		MobileInterfaceLayoutProfile profile = MobileMenuSystem.InterfaceLayoutDraft ?? config?.InterfaceLayout;
		MobileJoystickConfig active = config ?? MobileJoystickConfig.Instance;
		var key = new ControlsLayoutKey(active, width, height, preset, preset?.Controls, preset?.UseMobileLayoutPositions ?? false, preset?.Controls?.Count ?? 0,
			config?.ControlScale ?? 1.8f, config?.EdgePadding ?? 18,
			active?.LeftStickOffsetX ?? 0f, active?.LeftStickOffsetY ?? 0f, active?.RightStickOffsetX ?? 0f, active?.RightStickOffsetY ?? 0f,
			config?.ControlLayout ?? default, config?.ShowTopButtons ?? false, config?.EnableMobileControls == true && config.ShowModHotkeyWheel, MobileModKeybinds.WheelSignature,
			config?.HotbarOrientation ?? MobileHotbarOrientation.Vertical,
			Main.UIScaleWanted, MobileResourceLayoutSystem.ToolbarCenterY(width, height), profile, profile?.Version ?? 0,
			includeOverlayControls && OverlayMapVisible);
		if (hasCachedControlsLayout && key.Equals(cachedControlsLayoutKey)) return cachedControlsLayout;

		MobileControlLayout layout = BuildControlsLayout(config, width, height, null);
		if (key.OverlayButtons) layout = AddMapOpacityButtons(layout, width, height);
		cachedControlsLayoutKey = key;
		cachedControlsLayout = layout;
		hasCachedControlsLayout = true;
		return layout;
	}

	private static MobileControlLayout AddMapOpacityButtons(MobileControlLayout layout, int width, int height)
	{
		var anchors = layout.Buttons.Where(b => IsToolbarButton(b)
			&& b.Center.X >= width * .5f && b.Center.Y < height * .25f)
			.OrderBy(b => b.Center.X).Take(2).ToArray();
		if (anchors.Length < 2) return layout;
		var buttons = new List<MobileControlButton>(layout.Buttons);
		for (int i = 0; i < anchors.Length; i++) {
			var anchor = anchors[i];
			var action = i == 0 ? MobileControlAction.MapAlphaDown : MobileControlAction.MapAlphaUp;
			string symbol = i == 0 ? "−" : "+";
			var center = anchor.Center + new Vector2(0, MobileControlGeometry.Bounds(anchor).Height);
			var style = anchor.Launcher?.Clone();
			if (style != null) {
				style.Data["keycode"] = "ACTION_" + action;
				style.Data["name"] = symbol;
				style.Data.Remove("nativeTexture");
				style.InvalidateCache();
			}
			buttons.Add(new(action, GetDefaultTexture(action), center, anchor.Radius, "overlay-" + action,
				launcher: style, dimensions: anchor.Dimensions, appearance: anchor.Appearance, name: symbol,
				showInInventory: anchor.ShowInInventory));
		}
		return new(layout.JoystickCenter, layout.JoystickRadius, layout.AttackCenter, layout.AttackRadius, buttons.ToArray(), layout.Scale, layout.Sticks);
	}

	private static MobileControlLayout BuildControlsLayout(MobileJoystickConfig config, int width, int height, MobileCustomPreset customPreset)
	{
		float scale = GetControlScale(config, width, height);
		customPreset ??= GetCustomPreset(config);
		if (customPreset != null && !customPreset.UseMobileLayoutPositions)
			return CreateCustomControlsLayout(customPreset, width, height, scale, config);

		scale = MobileControlViewport.ClusterScale(scale, width);
		float edge = (config?.EdgePadding ?? 18) * scale * .5f;
		MobileHotbarLayout hotbar = CreateHotbarLayout(config, width, height, true, null, null, customPreset);
		MobileJoystickConfig activeConfig = config ?? MobileJoystickConfig.Instance;
		Vector2 move = MobileControlViewport.StickCenter(true, width, height, scale, edge,
			new(activeConfig?.LeftStickOffsetX ?? 0f, activeConfig?.LeftStickOffsetY ?? 0f));
		Vector2 attack = MobileControlViewport.StickCenter(false, width, height, scale, edge,
			new(activeConfig?.RightStickOffsetX ?? 0f, activeConfig?.RightStickOffsetY ?? 0f));
		float large = 32f * scale;
		float medium = 25f * scale;
		float small = 24f * scale;
		List<MobileControlButton> buttons = new() {
			new(MobileControlAction.Grapple, "GrappleHook", attack + new Vector2(-106f, -84f) * scale, large),
			new(MobileControlAction.Jump, "Jump", attack + new Vector2(122f, -84f) * scale, large),
			new(MobileControlAction.Mount, "Mount", attack + new Vector2(126f, 7f) * scale, small),
			new(MobileControlAction.TargetLockToggle, "TargetLockOn", attack + new Vector2(-104f, 80f) * scale, small),
			new(MobileControlAction.SmartCursor, "SmartCursor", attack + new Vector2(104f, 80f) * scale, small),
			new(MobileControlAction.Interact, "HeldItem", move + new Vector2(-106f, -84f) * scale, large),
			new(MobileControlAction.AimModeToggle, "AimUseMode", move + new Vector2(-96f, 80f) * scale, small),
			new(MobileControlAction.UseItem, "HeldItem", attack + new Vector2(-126f, 7f) * scale, medium),
			new(MobileControlAction.Inventory, "BackpackIcon", MobileHotbarLayout.ButtonCenter(hotbar.InventoryButton), hotbar.InventoryButton.Width * .5f) { PartOfHotbar = true },
			new(MobileControlAction.Settings, "Settings", MobileHotbarLayout.ButtonCenter(hotbar.SettingsButton), hotbar.SettingsButton.Width * .5f) { PartOfHotbar = true }
		};

		if (customPreset != null || config.ControlLayout == MobileControlLayoutMode.Advanced) {
			buttons.Add(new(MobileControlAction.QuickPotions, "QuickPotions", move + new Vector2(110f, -84f) * scale, large));
			buttons.Add(new(MobileControlAction.Zoom, "ZoomPair", move + new Vector2(104f, 80f) * scale, small));
		}
		else {
			buttons.Add(new(MobileControlAction.Heal, "Heal", move + new Vector2(110f, -84f) * scale, large));
			buttons.Add(new(MobileControlAction.Mana, "Mana", move + new Vector2(128f, 7f) * scale, small));
			buttons.Add(new(MobileControlAction.Buff, "Buff", move + new Vector2(106f, 80f) * scale, small));
			buttons.Add(new(MobileControlAction.ZoomOut, "ZoomOut", move + new Vector2(176f, 80f) * scale, 16f * scale));
			buttons.Add(new(MobileControlAction.ZoomIn, "ZoomIn", attack + new Vector2(-176f, 80f) * scale, 16f * scale));
		}

		if (config.EnableMobileControls && config.ShowModHotkeyWheel) {
			IReadOnlyList<string> wheelKeys = MobileModKeybinds.WheelSlots;
			if (wheelKeys.Count > 0) {
				var radialActions = new MobileControlAction[4];
				var radialKeys = new string[4];
				for (int i = 0; i < 4; i++) {
					if (i < wheelKeys.Count) {
						radialActions[i] = MobileControlAction.ModKeybind;
						radialKeys[i] = wheelKeys[i];
					}
					else {
						radialActions[i] = MobileControlAction.Unbound;
						radialKeys[i] = string.Empty;
					}
				}
				Vector2 wheelCenter = (customPreset != null || config.ControlLayout == MobileControlLayoutMode.Advanced)
					? move + new Vector2(128f, 7f) * scale
					: attack + new Vector2(-176f, -64f) * scale;
				buttons.Add(new MobileControlButton(
					MobileControlAction.RadialMenu,
					"DirectionalArrowsOriginal",
					wheelCenter,
					small,
					id: "builtin-mod-hotkey-wheel",
					radialActions: radialActions,
					radialModKeybinds: radialKeys));
			}
		}

		buttons.Add(CreatePerformanceButton(config, width, height));
		if (config.ShowTopButtons) {
			for (int i = 0; i < 3; i++) {
				Rectangle bounds = GetToolbarButton(config, i, width, height);
				MobileControlAction action = i == 0 ? MobileControlAction.Chat : i == 1 ? MobileControlAction.MapStyle : MobileControlAction.Map;
				buttons.Add(new MobileControlButton(action, i == 0 ? "Chat" : i == 1 ? "MapStyle" : "Map", MobileHotbarLayout.ButtonCenter(bounds), bounds.Width * 0.5f));
			}
		}

		var layout = new MobileControlLayout(move, 66f * scale, attack, 66f * scale, buttons.ToArray(), scale);
		if (customPreset == null) return layout;
		var skins = customPreset.Controls;
		for (int i = 0; i < layout.Buttons.Length; i++) {
			var button = layout.Buttons[i];
			var skin = skins.Find(c => c.Kind == MobileCustomControlKind.Button && c.Action == button.Action);
			if (skin != null)
				layout.Buttons[i] = new(button.Action, button.TextureName, button.Center, button.Radius,
					skin.Id, button.RadialActions, button.ModKeybind, button.RadialModKeybinds,
					customTexture: skin.CustomTexture, appearance: skin.Appearance, name: skin.Name, showInInventory: skin.ShowInInventory, customControl: skin) { PartOfHotbar = button.PartOfHotbar };
		}
		var sticks = layout.Sticks.Select(stick => {
			var skin = skins.Find(c => c.Kind == MobileCustomControlKind.Joystick && c.JoystickRole == stick.Role);
			return skin == null ? stick : stick with { Id = skin.Id, CustomTexture = skin.CustomTexture, Appearance = skin.Appearance, ShowInInventory = skin.ShowInInventory };
		}).ToArray();
		return new(move, layout.JoystickRadius, attack, layout.AttackRadius, layout.Buttons, scale, sticks);
	}

	private static MobileControlLayout CreateCustomControlsLayout(MobileCustomPreset preset, int width, int height, float scale, MobileJoystickConfig config)
	{
		Vector2 move = Vector2.Zero;
		Vector2 aim = Vector2.Zero;
		float moveRadius = 0f;
		float aimRadius = 0f;
		List<MobileControlButton> buttons = new();
		List<MobileControlStick> sticks = new();
		var (inventory, settings) = FindHotbarButtons(preset);
		var hotbar = CreateHotbarLayout(config, width, height, true, null, null, preset);
		foreach (MobileCustomControl control in preset.Controls) {
			Vector2 dimensions = GetCustomControlDimensions(control, config, width, height);
			float radius = Math.Max(dimensions.X, dimensions.Y) * .5f;
			Vector2 center;
			bool partOfHotbar = control == inventory || control == settings;
			if (partOfHotbar) {
				Rectangle bounds = control == inventory ? hotbar.InventoryButton : hotbar.SettingsButton;
				center = MobileHotbarLayout.ButtonCenter(bounds);
				radius = bounds.Width * .5f;
				if (control.Launcher != null) dimensions *= bounds.Width / Math.Max(dimensions.X, dimensions.Y);
			}
			else center = GetCustomControlCenter(control, width, height, dimensions);
			if (control.Launcher != null) {
				// The editor can rebind an imported native button without updating its old Action.
				// Only native actions use that input path. A TRIGGER_ binding goes through HoldLauncherKey.
				string code = control.Launcher.String("keycode");
				var actionForButton = control.Launcher.Flag("nativeButton") && control.Launcher.Type == "button"
					&& !control.Launcher.Flag("isToggle") && code.StartsWith("ACTION_", StringComparison.Ordinal)
					&& Enum.TryParse<MobileControlAction>(code.AsSpan(7), out var nativeAction) && Enum.IsDefined(nativeAction)
					? nativeAction : MobileControlAction.LauncherControl;
				if (control.Launcher.Flag("isVisible", true)) buttons.Add(new MobileControlButton(actionForButton, "", center, radius, control.Id,
					modKeybind: control.ModKeybind, keyboardKey: control.KeyboardKey,
					launcher: control.Launcher, dimensions: dimensions, customTexture: control.CustomTexture, name: control.Name,
					showInInventory: control.ShowInInventory, customControl: control) { PartOfHotbar = partOfHotbar });
				continue;
			}
			if (control.Kind == MobileCustomControlKind.Joystick) {
				float joystickRadius = radius;
				sticks.Add(new(control.Id, control.JoystickRole, center, radius, control.TextureName, control.CustomTexture, control.Appearance, control.ShowInInventory));
				if (control.JoystickRole == MobileJoystickRole.Grapple)
					buttons.Add(new(MobileControlAction.Grapple, "GrappleHook", center, radius, control.Id, customTexture: control.CustomTexture,
						showInInventory: control.ShowInInventory));
				if (control.JoystickRole == MobileJoystickRole.Move && moveRadius == 0f) {
					move = center;
					moveRadius = joystickRadius;
				}
				else if (control.JoystickRole == MobileJoystickRole.Aim && aimRadius == 0f) {
					aim = center;
					aimRadius = joystickRadius;
				}
				continue;
			}

			MobileControlAction action = control.Kind == MobileCustomControlKind.RadialMenu
				? MobileControlAction.RadialMenu : control.Action;
			string textureName = string.IsNullOrWhiteSpace(control.TextureName) ? GetDefaultTexture(action) : control.TextureName;
			float buttonRadius = radius;
			buttons.Add(new MobileControlButton(action, textureName, center, buttonRadius, control.Id,
				control.Kind == MobileCustomControlKind.RadialMenu ? control.RadialActions : null, control.ModKeybind, control.RadialModKeybinds,
				keyboardKey: control.KeyboardKey, radialKeyboardKeys: control.RadialKeyboardKeys, customTexture: control.CustomTexture,
				appearance: control.Appearance, name: control.Name, showInInventory: control.ShowInInventory, customControl: control) { PartOfHotbar = partOfHotbar });
		}

		if (!buttons.Exists(button => button.Action == MobileControlAction.PerformanceDisplay ||
			button.Launcher?.Type == "button" && button.Launcher.String("keycode") == "ACTION_PerformanceDisplay"))
			buttons.Add(CreatePerformanceButton(config, width, height));
		return new MobileControlLayout(move, moveRadius, aim, aimRadius, buttons.ToArray(), scale, sticks);
	}

	internal static void SetCustomControlCenter(MobileJoystickConfig config, MobileCustomPreset preset, MobileCustomControl control,
		int width, int height, Vector2 screenCenter)
	{
		if (IsHotbarButton(preset, control)) return;
		Vector2 dimensions = GetCustomControlDimensions(control, config, width, height);
		Vector2 position = ConstrainCenter(control, screenCenter, width, height, dimensions);
		if (control.Launcher != null) position -= dimensions * .5f;
		control.X = Math.Clamp(position.X / width, 0f, 1f);
		control.Y = Math.Clamp(position.Y / height, 0f, 1f);
	}

	internal static Vector2 GetCustomControlCenter(MobileCustomControl control, int width, int height, Vector2 dimensions)
	{
		Vector2 center = new(control.X * width, control.Y * height);
		if (control.Launcher != null) center += dimensions * .5f;
		return ConstrainCenter(control, center, width, height, dimensions);
	}

	private static Vector2 ConstrainCenter(MobileCustomControl control, Vector2 center, int width, int height, Vector2 size)
	{
		if (control.Launcher == null) return ClampCustomControlCenter(center, size.X * .5f, width, height);
		Vector2 half = Vector2.Min(new Vector2(width, height),
			MobileControlViewport.RotatedSize(size, control.Launcher.Number("rotation"))) * .5f;
		return Vector2.Clamp(center, half, new Vector2(width, height) - half);
	}

	internal static bool IsHudAction(MobileControlAction action) => action is MobileControlAction.PerformanceDisplay or MobileControlAction.EditCurrentPage
		or MobileControlAction.Chat or MobileControlAction.MapStyle or MobileControlAction.Map or MobileControlAction.Inventory or MobileControlAction.Settings;

	private static bool UsesHudScale(MobileCustomControl control)
	{
		if (control.Kind != MobileCustomControlKind.Button) return false;
		if (control.Launcher == null) return IsHudAction(control.Action);
		return control.Launcher.String("keycode") is "ACTION_PerformanceDisplay" or "ACTION_EditCurrentPage" or "ACTION_Chat" or "ACTION_MapStyle"
			or "ACTION_Map" or "ACTION_Inventory" or "ACTION_Settings" or "KEYBOARD_ESCAPE";
	}

	internal static float CustomControlScale(MobileCustomControl control, MobileJoystickConfig config, int width, int height)
		=> UsesHudScale(control) ? GetHudScale(width, height) : GetControlScale(config, width, height);

	// Imported widths and heights are fractions of the reference 1080-high landscape canvas.
	internal static float LauncherDimensionUnit(MobileCustomControl control, MobileJoystickConfig config, int width, int height)
		=> (1080f / 1.8f) * CustomControlScale(control, config, width, height) * control.Size;

	internal static Vector2 GetCustomControlDimensions(MobileCustomControl control, MobileJoystickConfig config, int width, int height)
	{
		float scale = CustomControlScale(control, config, width, height);
		if (control.Launcher != null) {
			float unit = LauncherDimensionUnit(control, config, width, height);
			return MobileControlViewport.FitSize(control.Launcher.Dimensions(unit), control.Launcher.Number("rotation"), width, height);
		}
		float size = control.Kind == MobileCustomControlKind.Button && control.Action == MobileControlAction.Inventory
			? Math.Max(1f, control.Size) : control.Size;
		return new Vector2((control.Kind == MobileCustomControlKind.Joystick ? 132f : 48f) * scale * size);
	}

	internal static Vector2 ClampCustomControlCenter(Vector2 center, float radius, int width, int height, MobileJoystickConfig config = null)
	{
		float insetX = Math.Min(radius, width * .5f);
		float insetY = Math.Min(radius, height * .5f);
		return new Vector2(Math.Clamp(center.X, insetX, width - insetX), Math.Clamp(center.Y, insetY, height - insetY));
	}

	internal static string GetDefaultTexture(MobileControlAction action) => action switch {
		MobileControlAction.Jump => "Jump",
		MobileControlAction.Grapple => "GrappleHook",
		MobileControlAction.Heal => "Heal",
		MobileControlAction.Mana => "Mana",
		MobileControlAction.Buff => "Buff",
		MobileControlAction.Mount => "Mount",
		MobileControlAction.SmartCursor or MobileControlAction.SmartInteract => "SmartCursor",
		MobileControlAction.AimModeToggle => "AimUseMode",
		MobileControlAction.TargetLockToggle => "TargetLockOn",
		MobileControlAction.Interact or MobileControlAction.UseItem => "ItemButtonFrame",
		MobileControlAction.Inventory => "BackpackIcon",
		MobileControlAction.Map => "Map",
		MobileControlAction.MapStyle or MobileControlAction.MapAlphaCycle => "MapStyle",
		MobileControlAction.Settings or MobileControlAction.ToggleGameControls => "Settings",
		MobileControlAction.TogglePointerMode or MobileControlAction.PerformanceDisplay or MobileControlAction.ShowKeyboard
			or MobileControlAction.KeyboardPanel or MobileControlAction.MousePanel or MobileControlAction.EditCurrentPage
			or MobileControlAction.PreviousHotbarSlot or MobileControlAction.NextHotbarSlot or MobileControlAction.MouseMiddle or MobileControlAction.MouseLeftAndRight
			or MobileControlAction.Dash => "PhoneTealCircle",
		MobileControlAction.Chat => "ChatBubble",
		MobileControlAction.ZoomIn => "ZoomIn",
		MobileControlAction.ZoomOut => "ZoomOut",
		MobileControlAction.QuickPotions => "QuickPotions",
		MobileControlAction.Zoom => "ZoomPair",
		MobileControlAction.RadialMenu => "DirectionalArrowsOriginal",
		MobileControlAction.SwapUseInteract => "ItemButtonFrame",
		MobileControlAction.CycleUseProfile or MobileControlAction.AutoSelect => "SmartCursor",
		MobileControlAction.QuickMount => "Mount",
		MobileControlAction.Loadout1 or MobileControlAction.Loadout2 or MobileControlAction.Loadout3 or MobileControlAction.SwitchLoadout => "BackpackIcon",
		_ => "ItemButtonFrame"
	};

	private static MobileControlButton CreatePerformanceButton(MobileJoystickConfig config, int width, int height)
	{
		Rectangle bounds = GetToolbarButton(config, -1, width, height);
		return new(MobileControlAction.PerformanceDisplay, "PhoneTealCircle", MobileHotbarLayout.ButtonCenter(bounds), bounds.Width * .5f);
	}

	internal static bool IsToolbarButton(MobileControlButton button) => button.Action is MobileControlAction.Chat
		or MobileControlAction.Map or MobileControlAction.MapStyle or MobileControlAction.PerformanceDisplay or MobileControlAction.EditCurrentPage
		or MobileControlAction.MapAlphaDown or MobileControlAction.MapAlphaUp
		|| button.Launcher?.String("keycode") is "ACTION_Chat" or "ACTION_Map" or "ACTION_MapStyle" or "ACTION_PerformanceDisplay" or "ACTION_EditCurrentPage";

	public static Rectangle GetToolbarButton(MobileJoystickConfig config, int index, int width, int height)
	{
		float scale = GetHudScale(width, height);
		int size = Math.Max(1, (int)(40f * scale));
		int edge = Math.Max(4, (int)(config.EdgePadding * scale * .3f));
		int top = Math.Max(0, (int)MathF.Round(MobileResourceLayoutSystem.ToolbarCenterY(width, height) - size * .5f));
		return new Rectangle(width - edge - (3 - index) * size, top, size, size);
	}

	public static Rectangle GetMinimapBounds(MobileJoystickConfig config, int width, int height)
	{
		var layout = new MobileInventoryLayout(width, height, config?.EdgePadding ?? 18, MobileMenuSystem.InterfaceLayoutDraft ?? config?.InterfaceLayout);
		return layout.PlacedBounds(MobileInterfaceRegion.Minimap);
	}

	internal static Rectangle DefaultMinimapBounds(MobileJoystickConfig config, int width, int height)
	{
		float scale = GetHudScale(width, height);
		Point size = MobileMinimapSystem.LogicalFrameSize;
		// At 100% the native map has Terraria's own logical dimensions at the current UI scale.
		Point mapSize = config?.LargeMinimap == true ? MobileUiScale.NativeMinimapSize(size, Main.UIScale, Main.MapScale)
			: MobileUiScale.CompactMinimapSize(width, height, Main.MapScale);
		int mapWidth = mapSize.X, mapHeight = mapSize.Y;
		int edge = Math.Max(4, (int)((config?.EdgePadding ?? 18) * scale * .5f));
		var bounds = new Rectangle(width - edge - (int)(40f * scale) - mapWidth, (int)(64f * scale), mapWidth, mapHeight);
		return MobileResourceLayoutSystem.PlaceMinimap(bounds, width, height, Math.Max(1, (int)MathF.Round(3f * scale)));
	}
}
