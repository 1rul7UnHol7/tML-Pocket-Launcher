using System;
using Terraria;
using Terraria.Audio;
using Terraria.ID;
using Terraria.GameContent;
using Terraria.ModLoader;

namespace MobileJoystick;

internal static partial class MobileJoystickInput
{
	private enum AimCategory { Other, Weapon, Tool, Placeable }
	private static bool otherSmartCursor = true;
	private static bool manualAimOnly;
	private static MobileAimMode? lastAimSetting;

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

	// Tool and placement gestures retain their own activation distances.
	private static float NonWeaponUseDeadZone(Item item)
	{
		if (item == null || item.IsAir) return .30f;
		ContentSamples.ProjectilesByType.TryGetValue(item.shoot, out var shot);
		if (shot?.aiStyle == ProjAIStyleID.Hook) return .425f;
		if (item.fishingPole > 0) return .30f;
		if (IsGridTool(item) || item.createTile >= 0 || item.createWall > 0 || item.tileWand >= 0) return 0f;
		if (item.damage == 0 && shot == null && item.useStyle > 0 && !item.consumable) return 0f;
		return .30f;
	}

	internal static bool CategoryPlacement => MobileJoystickConfig.Instance?.AimMode == MobileAimMode.ByCategory && HeldCategory == AimCategory.Placeable;
	internal static bool PlaceButtonUsesLeft => CategoryPlacement;
	public static bool AimOnlyMode => manualAimOnly;
	internal static bool FullWeaponCursor => HeldCategory == AimCategory.Weapon;

	public static bool SmartCursorEnabled => !AimOnlyMode && PreferredSmartCursor;
	private static bool PreferredSmartCursor => HeldCategory switch {
		AimCategory.Weapon => MobileJoystickConfig.Instance?.WeaponSmartCursor ?? true,
		AimCategory.Tool => MobileJoystickConfig.Instance?.ToolSmartCursor ?? true,
		AimCategory.Placeable => MobileJoystickConfig.Instance?.PlaceableSmartCursor ?? false,
		_ => otherSmartCursor
	};

	private static void ToggleSmartCursor()
	{
		var config = MobileJoystickConfig.Instance;
		bool enabled = !PreferredSmartCursor;
		var category = HeldCategory;
		switch (category) {
			case AimCategory.Weapon: config.WeaponSmartCursor = enabled; break;
			case AimCategory.Tool: config.ToolSmartCursor = enabled; break;
			case AimCategory.Placeable: config.PlaceableSmartCursor = enabled; break;
			default: otherSmartCursor = enabled; break;
		}
		if (category != AimCategory.Other) {
			try { config.SaveFromMobileMenu(); }
			catch (Exception error) when (error is System.IO.IOException or UnauthorizedAccessException) {
				MobileControlsSession.Logger.Warn("Unable to save smart cursor setting", error);
				ShowStatusText(MobileSettingsCatalog.Text("UnableToSaveSettings"));
				return;
			}
		}
		ShowStatusText(MobileSettingsCatalog.Text(enabled ? "SmartCursorEnabled" : "SmartCursorDisabled"));
		SoundEngine.PlaySound(SoundID.MenuTick);
	}
}
