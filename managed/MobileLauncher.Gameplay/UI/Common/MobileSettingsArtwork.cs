using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria.GameContent;

namespace MobileJoystick;

// Both settings entry points draw these layers. Input stays with the owning
// menu, including its scroll capture, save policy and mod configuration flow.
internal static partial class MobileMenuFrame
{
	private static Color SettingsTrim => UiTextureAssets.Source switch {
		UiTextureSource.Fargo => FargoPalette.Trim,
		UiTextureSource.Calamity => new Color(211, 123, 55),
		_ => PcUiPalette.Trim
	};
	internal static Color SettingsValue => UiTextureAssets.Source switch {
		UiTextureSource.Fargo => FargoPalette.Highlight,
		UiTextureSource.Calamity => new Color(255, 220, 149),
		_ => new Color(200, 224, 255)
	};

	private static void SettingsDividers(SpriteBatch batch, MobileMenuLayout layout)
	{
		var pixel = TextureAssets.MagicPixel.Value;
		var trim = SettingsTrim;
		ReadOnlySpan<int> separators = [76, 417];
		foreach (int y in separators) {
			batch.Draw(pixel, layout.At(16, y, 504, 2), trim * .55f);
			if (PcUiPalette.Active) continue;
			batch.Draw(pixel, layout.At(16, y, 14, 2), trim);
			batch.Draw(pixel, layout.At(506, y, 14, 2), trim);
		}
	}

	internal static void DimSettings(SpriteBatch batch, MobileMenuLayout layout)
	{
		var shade = Color.Black * .6f;
		var pixel = TextureAssets.MagicPixel.Value;
		batch.Draw(pixel, layout.Panel, shade);
		if (UiTextureAssets.UseMobileTextures) return;
		// The title overhangs the panel. Darken only its exposed part once.
		var title = layout.Title;
		title.Height = layout.Panel.Top - title.Top;
		if (title.Height > 0) batch.Draw(pixel, title, shade);
	}

	internal static Rectangle SettingsHeadingText(SpriteBatch batch, MobileMenuLayout layout)
	{
		if (UiTextureAssets.UseMobileTextures || PcUiPalette.Active) return layout.Title;
		var clasp = UiTextureAssets.Request("MenuChrome/PlayerSliderKnob").Value;
		batch.Draw(clasp, layout.At(131, -20, 26, 28), Color.White);
		batch.Draw(clasp, layout.At(379, -20, 26, 28), Color.White);
		return layout.At(159, -28, 218, 44);
	}

	// Localized text can change while this menu is open. Select the art by the
	// stable setting key and let the texture loader resolve the current source.
	internal static string SettingGlyph(string key) => key switch {
		"Autosave" or "PackReport" => "MobileMenu/EditorCopy",
		"AutopauseWithInventory" or "InventoryCameraShift" => "MobileInventory/Bag",
		"EnableMap" or "MinimapScale" or "MinimapSize" or "NativeMinimapBorder" => "MobileHud/Map",
		"Autofire" or "SmartAxeAfterPickaxe" => "MobileInventory/Category10",
		"ReverseArmorSetKey" => "MobileInventory/Equipment",
		"SmartDoors" or "GameMainMenu" => "MobileInventory/House",
		"HoverControl" => "MobileControls/TrackpadGlyph",
		"GameLanguage" or "InviteFriends" => "MobileHud/Chat",
		"InterfaceLayoutEditor" or "HotbarOrientation" or "TopShortcuts" => "MenuChrome/Tab1",
		"PerformanceHudDetail" or "FrameSkip" => "MobileControls/PerformanceGlyph",
		"UIScale" or "ControlSize" or "StatusTextScale" or "EdgePadding" => "MobileInventory/Ruler",
		"UIFontSize" or "StatusTextOffsetX" or "StatusTextOffsetY" or "ItemNames" => "MobileMenu/WorldName",
		"GameZoom" or "PinchZoom" => "MobileControls/PhoneZoomInGlyph",
		"HighlightNewItems" or "Quality" => "MobileInventory/Favorite",
		"HealthAndManaStyle" or "BossHealthText" or "BossBarStyle" or "FitBossBars" or "BossBarWidth" or "BossBarLift" or "BossBarMode" or "CompactPocketBossBar" or "BloodAndGore" => "MenuChrome/Heart",
		"BuildingGrid" or "SmartBlockPlacement" => "MobileInventory/Grid",
		"PlacementPreview" or "PackPreview" => "MobileInventory/VisibilityOn",
		"Background" or "Ambient" or "WindSway" or "StormEffects" => "MenuChrome/WorldSeed",
		"LightingMode" or "HeatDistortion" => "MobileInventory/EmptyLightPet",
		"Fullscreen" or "ResolutionClickToCycle" or "Parallax" or "Waves" => "MenuChrome/Tab2",
		"Music" => "MenuChrome/CharacterVoice",
		"Sound" => "MenuChrome/Tab3",
		"KeyBindings" or "AutoHideControlsForKeyboardMouse" => "MobileControls/KeyboardGlyph",
		"LauncherControlPacks" or "PackOpenFolder" or "PackSource" => "MobileInventory/InventorySort",
		"ToggleSmartCursor" or "SmartInteract" => "MobileControls/PhoneSmartCursorOnGlyph",
		"LeftStickUpToJump" => "MobileControls/PhoneJumpGlyph",
		"AimMode" => "MobileControls/PhoneAimModeGlyph",
		"IncludeRightClickInAimCycle" => "MobileControls/PhoneInteractGlyph",
		"CursorStyle" or "CursorSensitivity" or "CursorOpacity" => "MobileControls/PhoneSmartCursorGlyph",
		"CursorAndBorderColors" or "ControlTextureSource" or "ControlOpacity" or "Opacity"
			or "CursorSaturation" or "BorderSaturation" => "MobileInventory/EmptyDye",
		"CursorLightness" or "BorderLightness" or "BorderOpacity" => "MenuChrome/Mana",
		"TargetLockMode" or "LimitCursorRange" or "LockCalamityMeters" => "MobileControls/PhoneTargetLockedGlyph",
		"TouchControls" or "PackTarget" => "MobileMenu/EditorCustom",
		"PanelPriority" or "HideCoveredControls" or "RestoreCoveredControls" or "HideGameControls" => "MobileInventory/VisibilityOff",
		"StickDeadzone" or "MoveStickAim" => "MobileMenu/EditorJoystick",
		"CrosshairSensitivity" or "CrosshairSize" or "ReticleSize" or "AimDistance" => "MobileControls/PhoneAimCross",
		"ModHotkeyWheel" => "MobileMenu/EditorRadial",
		"ModConfigurationAllMods" or null => "MenuChrome/Tab7",
		_ => "MenuChrome/Tab0"
	};

	internal static Rectangle DrawSettingsRow(SpriteBatch batch, MobileSetting item, Rectangle row, float scale)
	{
		bool pe = UiTextureAssets.UseMobileTextures;
		DrawMenuPanel(batch, "CreationRow", row, Color.White * (pe ? .82f : 1f), scale, 12);
		if (!pe) {
			int size = Math.Max(1, (int)(26 * scale));
			var glyph = UiTextureAssets.Request(SettingGlyph(item.LabelKey)).Value;
			batch.Draw(glyph, new Rectangle(row.X + (int)(11 * scale), row.Center.Y - size / 2, size, size), Color.White);
		}
		int left = pe ? 11 : 42;
		int right = item.Kind switch {
			MobileSettingKind.Slider => 221,
			_ when pe => 276,
			MobileSettingKind.Toggle => 355,
			_ => 292
		};
		return new Rectangle(row.X + (int)(left * scale), row.Y, (int)((right - left) * scale), row.Height);
	}

	internal static Rectangle DrawSliderValue(SpriteBatch batch, Rectangle row, float scale)
	{
		var bounds = new Rectangle(row.X + (int)(225 * scale), row.Y, (int)(68 * scale), row.Height);
		if (!UiTextureAssets.UseMobileTextures) {
			int inset = Math.Max(1, (int)(7 * scale));
			bounds.Inflate(0, -inset);
			DrawMenuPanel(batch, "Row", bounds, Color.White, scale, 8);
		}
		return bounds;
	}

	internal static Rectangle DrawChoiceField(SpriteBatch batch, Rectangle control, Rectangle row, float scale)
	{
		if (UiTextureAssets.UseMobileTextures) DropdownDivider(batch, row, scale);
		else {
			DrawMenuPanel(batch, "Row", control, Color.White, scale, 8);
			int pad = Math.Max(1, (int)(6 * scale));
			batch.Draw(TextureAssets.MagicPixel.Value, new Rectangle(row.Right - (int)(44 * scale), control.Y + pad,
				Math.Max(1, (int)(2 * scale)), Math.Max(1, control.Height - 2 * pad)), SettingsTrim);
		}
		batch.Draw(MenuTexture("WorldDropdown"), new Rectangle(row.Right - (int)(37 * scale), row.Center.Y - (int)(9 * scale),
			(int)(24 * scale), (int)(18 * scale)), Color.White);
		return new Rectangle(control.X, control.Y, control.Width - (int)(35 * scale), control.Height);
	}

	internal static Rectangle ToggleLabel(Rectangle bounds, bool selected, float scale)
	{
		if (UiTextureAssets.UseMobileTextures || !selected) return bounds;
		int inset = (int)(16 * scale);
		return new Rectangle(bounds.X + inset, bounds.Y, bounds.Width - inset, bounds.Height);
	}

	internal static Rectangle DrawSettingsOption(SpriteBatch batch, Rectangle bounds, float scale, bool selected, bool enabled, bool preview = false)
	{
		DrawMenuPanel(batch, selected ? "CreationOptionSelected" : "CreationOption", bounds,
			enabled ? Color.White : Color.Gray, scale, 8);
		if (UiTextureAssets.UseMobileTextures || !selected) return bounds;
		int size = Math.Max(1, Math.Min((int)((preview ? 16 : 22) * scale), bounds.Height - (int)(6 * scale)));
		int y = preview ? bounds.Y + (int)(6 * scale) : bounds.Center.Y - size / 2;
		batch.Draw(UiTextureAssets.Request("MobileMenu/EditorApply").Value,
			new Rectangle(bounds.X + (int)(8 * scale), y, size, size), Color.White);
		bounds.Inflate(-(int)(30 * scale), 0);
		return bounds;
	}

	internal static void SettingsScroll(SpriteBatch batch, MobileMenuLayout layout, int count, float scroll, float maximum, Color peColor)
	{
		if (maximum <= 0) return;
		bool pe = UiTextureAssets.UseMobileTextures;
		var track = layout.At(pe ? 521 : 518, layout.ListTop, pe ? 4 : 6, layout.ListHeight);
		var pixel = TextureAssets.MagicPixel.Value;
		batch.Draw(pixel, track, Color.Black * .5f);
		int height = Math.Max((int)(25 * layout.Scale), track.Height * layout.ListHeight / (count * 52));
		var thumb = new Rectangle(track.X, track.Y + (int)((track.Height - height) * scroll / maximum), track.Width, height);
		batch.Draw(pixel, thumb, pe ? peColor : SettingsTrim);
		if (pe || PcUiPalette.Active) return;
		int bevel = Math.Max(1, (int)(2 * layout.Scale));
		batch.Draw(pixel, new Rectangle(thumb.X, thumb.Y, thumb.Width, bevel), SettingsValue);
		batch.Draw(pixel, new Rectangle(thumb.X, thumb.Bottom - bevel, thumb.Width, bevel), SettingsValue);
	}
}
