using System;
using Terraria;
using Terraria.ID;
using Terraria.GameContent;

namespace MobileJoystick;

internal static partial class MobileJoystickInput
{
	private enum AimCategory { Other, Weapon, Tool, Placeable }
	private static MobileAimCategory aimCategory;
	private static AimStickMode aimStickMode;
	public static bool SmartCursorEnabled { get; private set; }

	// A modded holdout (e.g. Photon Ripper) can have axe power but use the mouse
	// distance for its charged attack. Decide before the first use, not from player.channel.
	internal static bool IsGridTool(Item item)
	{
		if (item.pick <= 0 && item.axe <= 0 && item.hammer <= 0) return false;
		if (item.type < ItemID.Count || !item.channel || item.damage <= 0 || item.shoot <= 0) return true;
		return ContentSamples.ProjectilesByType.TryGetValue(item.shoot, out var shot)
			&& shot.aiStyle == ProjAIStyleID.Drill;
	}

	private static AimCategory HeldCategory {
		get {
			if (Main.gameMenu || GetHeldItem() is not { IsAir: false } item) return AimCategory.Other;
			if (IsGridTool(item) || item.fishingPole > 0) return AimCategory.Tool;
			if (item.createTile >= 0 || item.createWall > 0 || item.tileWand >= 0) return AimCategory.Placeable;
			if (item.damage > 0) return AimCategory.Weapon;
			return item.useStyle > 0 && !item.consumable ? AimCategory.Tool : AimCategory.Other;
		}
	}

	internal static bool CategoryPlacement => MobileJoystickConfig.Instance?.AimMode == MobileAimMode.ByCategory && HeldCategory == AimCategory.Placeable;
	internal static bool PlaceButtonUsesLeft => CategoryPlacement;
	internal static bool FullWeaponCursor => HeldCategory == AimCategory.Weapon;

	private static MobileAimCategory AimKey(MobileJoystickConfig config, MobileAimCategory category)
		=> config.AimMode == MobileAimMode.ByCategory ? category : MobileAimCategory.None;

	private static bool DefaultSmartCursor(MobileJoystickConfig config, MobileAimCategory category)
	{
		bool enabled = MobileAimCategories.Defaults(category).SmartCursor;
		if (config.WeaponSmartCursor && config.ToolSmartCursor && !config.PlaceableSmartCursor) return enabled;
		return HeldCategory switch {
			AimCategory.Weapon => config.WeaponSmartCursor && enabled,
			AimCategory.Tool => config.ToolSmartCursor && enabled,
			AimCategory.Placeable => config.PlaceableSmartCursor || enabled,
			_ => enabled
		};
	}

	internal static void SyncAimMode(MobileJoystickConfig config, MobileAimCategory category)
	{
		var key = AimKey(config, category);
		if (!config.AimModes.TryGetValue(key, out var next) || !Enum.IsDefined(next))
			next = key == MobileAimCategory.None || MobileAimCategories.Defaults(category).AimAndUse
				? AimStickMode.AimAndUse : AimStickMode.AimOnly;
		if (next == AimStickMode.RightClick && !config.IncludeRightClickInAimCycle)
			config.AimModes[key] = next = AimStickMode.AimAndUse;
		if (!config.SmartCursors.TryGetValue(category, out bool smart)) smart = DefaultSmartCursor(config, category);
		if (category == MobileAimCategory.NonFire) {
			smart = false;
			if (next == AimStickMode.AimAndUse) next = AimStickMode.AimOnly;
		}
		bool cursorChanged = aimCategory != category || SmartCursorEnabled != smart;
		if (!cursorChanged && aimStickMode == next) return;
		if (statusTextTime > 0 && StatusText == AimModeLabel && aimStickMode != next) statusTextTime = 0;
		aimCategory = category;
		aimStickMode = next;
		SmartCursorEnabled = smart;
		if (AimOnlyMode) MobileTargetLock.Suspend();
		if (cursorChanged) ResetStickMotion();
		else {
			// Changing just the trigger must not move the stick or restart cursor smoothing.
			weaponAim = default;
			weaponOffset = null;
		}
	}

	internal static void ToggleSmartCursor()
	{
		var config = MobileJoystickConfig.Instance;
		if (aimCategory != MobileAimCategory.NonFire) {
			config.SmartCursors[aimCategory] = !SmartCursorEnabled;
			SyncAimMode(config, aimCategory);
		}
		ShowStatusText(MobileSettingsCatalog.Text(SmartCursorEnabled ? "SmartCursorEnabled" : "SmartCursorDisabled"), aim: true);
	}

	private static void SaveAimPreferences()
	{
		try { MobileJoystickConfig.Instance.SaveFromMobileMenu(); }
		catch (Exception error) when (error is System.IO.IOException or UnauthorizedAccessException) {
			MobileControlsSession.Logger.Warn("Unable to save aim preferences", error);
			ShowStatusText(MobileSettingsCatalog.Text("UnableToSaveSettings"));
		}
	}
}
