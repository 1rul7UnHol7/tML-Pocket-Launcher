using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.ID;

namespace MobileJoystick;

// Shared by gameplay controls, custom layout previews and radial action menus.
// Pack sprites replace individual artwork layers; game items remain dynamic.
internal static class MobileControlArtwork
{
	internal static bool PeArtwork => UiTextureAssets.UseMobileTextures;
	internal static SamplerState ControlSampler => PeArtwork ? SamplerState.PointClamp : SamplerState.LinearClamp;

	internal static string AimKnobTexture => MobileJoystickInput.AimAndUseMode && MobileJoystickInput.GetHeldItem() is { IsAir: false }
		? "AttackAimUse" : "AttackAimOnly";

	internal static bool ShowLockedTarget(MobileControlAction action)
		=> action == MobileControlAction.TargetLockToggle && MobileJoystickInput.TargetLockEnabled;

	// A saved layout gives even the default grapple an ID. Only explicit artwork replaces the pad.
	internal static MobileControlButton? GrappleKnob(MobileControlButton button, Vector2 offset)
	{
		if (button.Action != MobileControlAction.Grapple || button.Launcher != null
			|| (button.Appearance ?? button.CustomControl?.Appearance) is { GameSurface: false }
			|| !string.IsNullOrWhiteSpace(button.CustomTexture)) return null;
		string texture = button.CustomControl?.TextureName ?? button.TextureName;
		if (!UsesDefaultTexture(texture, "GrappleHook") && !(button.CustomControl?.Kind == MobileCustomControlKind.Joystick
			&& NativeControlTheme.UsesDefaultKnob(MobileJoystickRole.Grapple, texture))) return null;
		float radius = button.Radius * ControlLayoutRules.Shared.GrappleFace;
		return button with { Center = button.Center + offset * button.Radius, Radius = radius, Dimensions = new Vector2(radius * 2f) };
	}

	private static uint cachedActionTick = uint.MaxValue;
	private static int cachedActionPlayer = -1;
	private static bool cachedGrappleValid, cachedHealValid, cachedManaValid;
	private static Item cachedGrappleItem, cachedHealItem, cachedManaItem;

	internal static void ClearCache()
	{
		cachedActionTick = uint.MaxValue;
		cachedActionPlayer = -1;
		cachedGrappleValid = cachedHealValid = cachedManaValid = false;
		cachedGrappleItem = cachedHealItem = cachedManaItem = null;
	}

	internal static Item GetActionItem(MobileControlAction action)
	{
		if (Main.gameMenu || Main.myPlayer < 0 || Main.myPlayer >= Main.maxPlayers) {
			if (cachedActionPlayer != -1) ClearCache();
			return null;
		}
		Player player = Main.LocalPlayer;
		if (action is MobileControlAction.UseItem)
			return Main.playerInventory ? MobileInventorySystem.HighlightedQueryItem ?? player.HeldItem : player.HeldItem;
		if (action is MobileControlAction.Interact) return MobileJoystickInput.GetPriorityRightClickOrHeldItem();
		if (action is MobileControlAction.Mount or MobileControlAction.QuickMount) return player.miscEquips[3];
		if (action is not (MobileControlAction.Grapple or MobileControlAction.Heal or MobileControlAction.Mana)) return null;

		// Bypass the per-tick cache while paused so Autopause inventory swaps update icons immediately.
		if (Main.gamePaused) {
			return action switch {
				MobileControlAction.Grapple => player.QuickGrapple_GetItemToUse(),
				MobileControlAction.Heal => player.QuickHeal_GetItemToUse(),
				MobileControlAction.Mana => player.QuickMana_GetItemToUse(),
				_ => null
			};
		}

		uint tick = Main.GameUpdateCount;
		int playerIndex = Main.myPlayer;
		if (tick != cachedActionTick || playerIndex != cachedActionPlayer) {
			cachedActionTick = tick;
			cachedActionPlayer = playerIndex;
			cachedGrappleValid = cachedHealValid = cachedManaValid = false;
			cachedGrappleItem = cachedHealItem = cachedManaItem = null;
		}

		switch (action) {
			case MobileControlAction.Grapple:
				if (!cachedGrappleValid) { cachedGrappleItem = player.QuickGrapple_GetItemToUse(); cachedGrappleValid = true; }
				return cachedGrappleItem;
			case MobileControlAction.Heal:
				if (!cachedHealValid) { cachedHealItem = player.QuickHeal_GetItemToUse(); cachedHealValid = true; }
				return cachedHealItem;
			case MobileControlAction.Mana:
				if (!cachedManaValid) { cachedManaItem = player.QuickMana_GetItemToUse(); cachedManaValid = true; }
				return cachedManaItem;
			default:
				return null;
		}
	}

	internal static bool DrawButton(SpriteBatch batch, MobileControlAction action, Vector2 center,
		float radius, Color color, bool highlighted = false, Item itemOverride = null, string textureName = null)
	{
		string defaultTexture = MobileJoystickLayout.GetDefaultTexture(action);
		bool custom = !UsesDefaultTexture(textureName, defaultTexture) && textureName != "HeldItem";
		ControlTextureEntry entry = custom ? DefaultControlTextures.FindTexture(textureName) : null;
		if (action == MobileControlAction.RadialMenu && entry == null && RadialArtwork.Available) {
			RadialArtwork.Hub(batch, center, radius * 2f, highlighted ? Color.White : color);
			return true;
		}
		bool gamePotionArtwork = action is MobileControlAction.Heal or MobileControlAction.Mana
			or MobileControlAction.Buff or MobileControlAction.QuickPotions;
		if (action == MobileControlAction.QuickPotions) {
			DrawQuickPotions(batch, center, radius, color);
			return true;
		}
		// A chosen complete sprite owns the button. Surface selections replace only
		// its base, keeping the live item or action glyph above it.
		if (!gamePotionArtwork && !ShowLockedTarget(action) && entry != null && entry.Category != "surface"
			&& DefaultControlTextures.TryDraw(batch, textureName, center, radius * 2f, color)) return true;
		string background = entry?.Category == "surface" ? textureName : GetButtonBackground(action);
		bool pe = PeArtwork && !custom;
		if (pe && action == MobileControlAction.Zoom) background = "PhoneTealCircle";
		if (background == null && UiTextureAssets.UseOrnateTextures && action is
			MobileControlAction.AutoSelect or MobileControlAction.CycleUseProfile or MobileControlAction.MapAlphaCycle)
			background = "PhoneTealCircle";
		if (background == null && action == MobileControlAction.AutoSelect)
			return DrawActionIcon(batch, action, center, radius * 2f, color);
		if (background == null) {
			if (!custom && action is MobileControlAction.Inventory or MobileControlAction.Settings)
				radius *= ControlLayoutRules.Shared.HotbarFace * (highlighted ? 1.1f : 1f);
			NativeControlTheme.Legacy(batch, defaultTexture, center, radius * 2f, highlighted ? Color.White : color);
			return true;
		}
		Item item = itemOverride ?? GetActionItem(action);
		if (UiTextureAssets.UseMobileTextures && !highlighted && entry == null &&
			action is (MobileControlAction.Grapple or MobileControlAction.Mount or MobileControlAction.QuickMount)
			&& item is not { IsAir: false }) color *= .52f;
		if (entry?.Category != "surface" || !DefaultControlTextures.TryDraw(batch, background, center, radius * 2f, highlighted ? Color.White : color))
			NativeControlTheme.Legacy(batch, highlighted && entry == null ? "PhonePressedCircle" : background,
				center, radius * 2f, highlighted ? Color.White : color);
		if (pe && action == MobileControlAction.Zoom) {
			Vector2 shift = new(radius * .51f, 0);
			DefaultControlTextures.TryDraw(batch, "PhoneZoomOutGlyph", center - shift, radius * .76f, color);
			DefaultControlTextures.TryDraw(batch, "PhoneZoomInGlyph", center + shift, radius * .76f, color);
			return true;
		}
		float iconSize = radius * (pe ? action switch {
			MobileControlAction.TargetLockToggle => 1.35f,
			MobileControlAction.UseItem or MobileControlAction.Grapple => 1.2f,
			_ => 1.1f
		} : 1.35f);
		if (action == MobileControlAction.Interact && MobileInteractionArtwork.DrawTarget(batch, center, iconSize, color)) return true;
		if (item is { IsAir: false })
			MobileJoystickSystem.DrawButtonItemIcon(batch, item, center, iconSize, color);
		else {
			if (!UiTextureAssets.UseMobileTextures && entry == null) iconSize = radius * (4f / 3f);
			DrawDefaultActionIcon(batch, action, center, iconSize, color);
		}
		return true;
	}

	internal static int PotionItemType(MobileControlAction action) => action switch {
		MobileControlAction.Heal => ItemID.LesserHealingPotion,
		MobileControlAction.Mana => ItemID.LesserManaPotion,
		MobileControlAction.Buff => ItemID.WrathPotion,
		_ => 0
	};

	internal static void DrawPotionItemIcon(SpriteBatch batch, MobileControlAction action, Vector2 center, float size, Color color)
	{
		Item available = action is MobileControlAction.Heal or MobileControlAction.Mana ? GetActionItem(action) : null;
		if (available is { IsAir: false })
			MobileJoystickSystem.DrawButtonItemIcon(batch, available, center, size, color);
		else if (!UiTextureAssets.UseMobileTextures || !DefaultControlTextures.TryDraw(batch, GetActionGlyph(action), center, size, color))
			DrawItemTypeIcon(batch, PotionItemType(action), center, size, color);
	}

	internal static void DrawQuickPotions(SpriteBatch batch, Vector2 center, float radius, Color color)
	{
		NativeControlTheme.Legacy(batch, "PhoneTealCircle", center, radius * 2f, color);
		if (PeArtwork && !Main.gameMenu && Main.myPlayer >= 0 && Main.myPlayer < Main.maxPlayers) {
			float size = radius * .66f;
			var player = Main.LocalPlayer;
			DrawPotionItemIcon(batch, MobileControlAction.Heal, center - Vector2.UnitY * radius * .5f,
				size, player.statLife < player.statLifeMax2 ? color : color * .36f);
			DrawPotionItemIcon(batch, MobileControlAction.Mana, center + Vector2.UnitX * radius * .5f,
				size, player.statMana < player.statManaMax2 ? color : color * .36f);
			DrawItemTypeIcon(batch, ItemID.SpelunkerPotion, center + Vector2.UnitY * radius * .5f, size, color);
			return;
		}
		DrawPotionIcons(batch, center, radius, color);
	}

	internal static void DrawPotionIcons(SpriteBatch batch, Vector2 center, float radius, Color color)
	{
		float diameter = radius * 2f;
		float iconSize = diameter * (20f / 64f);
		DrawPotionItemIcon(batch, MobileControlAction.Heal, center + new Vector2(0f, -16f) * (diameter / 64f), iconSize, color);
		DrawPotionItemIcon(batch, MobileControlAction.Mana, center + new Vector2(16f, 0f) * (diameter / 64f), iconSize, color);
		DrawPotionItemIcon(batch, MobileControlAction.Buff, center + new Vector2(0f, 16f) * (diameter / 64f), iconSize, color);
	}

	internal static void DrawItemTypeIcon(SpriteBatch batch, int itemType, Vector2 center, float maxSize, Color color)
	{
		if (itemType <= 0) return;
		if (!UiTextureAssets.UseMobileTextures) {
			string path = itemType switch {
				ItemID.LesserHealingPotion => "Items/Item_28",
				ItemID.LesserManaPotion => "Items/Item_110",
				ItemID.WrathPotion => "Items/Item_2349",
				_ => null
			};
			if (path != null) {
				var icon = UiTextureAssets.Request(path).Value;
				batch.Draw(icon, center, null, color, 0f, icon.Size() * .5f,
					maxSize / Math.Max(icon.Width, icon.Height), SpriteEffects.None, 0f);
				return;
			}
		}
		Main.instance.LoadItem(itemType);
		Texture2D texture = TextureAssets.Item[itemType].Value;
		Rectangle frame = Main.itemAnimations[itemType]?.GetFrame(texture) ?? texture.Frame();
		batch.Draw(texture, center, frame, color, 0f, frame.Size() * .5f,
			maxSize / Math.Max(frame.Width, frame.Height), SpriteEffects.None, 0f);
	}

	internal static bool UsesDefaultTexture(string selected, string defaultTexture)
	{
		if (string.IsNullOrWhiteSpace(selected) || selected == defaultTexture) return true;
		ControlTextureEntry entry = DefaultControlTextures.FindTexture(selected);
		return entry != null && entry.Id == DefaultControlTextures.FindTexture(defaultTexture)?.Id;
	}

	internal static string GetButtonBackground(MobileControlAction action) => action switch {
		MobileControlAction.Jump or MobileControlAction.AimModeToggle or MobileControlAction.TargetLockToggle
			or MobileControlAction.SmartCursor or MobileControlAction.ToggleGameControls or MobileControlAction.PerformanceDisplay or MobileControlAction.ShowKeyboard
			or MobileControlAction.KeyboardPanel or MobileControlAction.MousePanel or MobileControlAction.EditCurrentPage
			or MobileControlAction.PreviousHotbarSlot or MobileControlAction.NextHotbarSlot or MobileControlAction.MouseMiddle or MobileControlAction.MouseLeftAndRight
			or MobileControlAction.Dash or MobileControlAction.ToggleTouchpad => "PhoneTealCircle",
		MobileControlAction.Grapple or MobileControlAction.Mount or MobileControlAction.QuickMount => "PhoneGreenCircle",
		MobileControlAction.Interact or MobileControlAction.UseItem or MobileControlAction.Heal
			or MobileControlAction.Mana or MobileControlAction.Buff or MobileControlAction.Unbound
			or MobileControlAction.SmartInteract or MobileControlAction.SwapUseInteract or MobileControlAction.RadialMenu => "PhonePurpleCircle",
		_ => null
	};

	internal static string GetActionGlyph(MobileControlAction action) => action switch {
		MobileControlAction.EditCurrentPage => "EditCurrentPageGlyph",
		MobileControlAction.ToggleTouchpad => "TrackpadGlyph",
		MobileControlAction.Jump => "PhoneJumpGlyph",
		MobileControlAction.Grapple => "PhoneEmptyGrappleGlyph",
		MobileControlAction.Mount or MobileControlAction.QuickMount => "PhoneMountGlyph",
		MobileControlAction.AimModeToggle => MobileJoystickInput.AimRightClickMode ? "PhoneInteractGlyph"
			: MobileJoystickInput.AimAndUseMode ? "PhoneAimModeGlyph" : "PhoneAimCross",
		MobileControlAction.TargetLockToggle => MobileJoystickInput.TargetLockEnabled ? "PhoneTargetLockedGlyph" : "PhoneTargetGlyph",
		MobileControlAction.SmartCursor => MobileJoystickInput.SmartCursorEnabled ? "PhoneSmartCursorOnGlyph" : "PhoneSmartCursorGlyph",
		MobileControlAction.Heal => "Heal",
		MobileControlAction.Mana => "Mana",
		MobileControlAction.Buff => "Buff",
		MobileControlAction.SmartInteract => "PhoneSmartInteractGlyph",
		MobileControlAction.SwapUseInteract => "PhoneSwapGlyph",
		MobileControlAction.Interact => "PhoneInteractGlyph",
		MobileControlAction.UseItem => "PhoneUseGlyph",
		MobileControlAction.PreviousHotbarSlot => "MouseWheelUpGlyph",
		MobileControlAction.NextHotbarSlot => "MouseWheelDownGlyph",
		MobileControlAction.MouseMiddle => "MouseMiddleGlyph",
		MobileControlAction.KeyboardPanel => "KeyboardGlyph",
		MobileControlAction.MousePanel => "MouseMiddleGlyph",
		MobileControlAction.MouseLeftAndRight => "MouseLeftAndRightGlyph",
		MobileControlAction.Dash => !Main.gameMenu && Main.myPlayer >= 0 && Main.myPlayer < Main.maxPlayers
			&& Main.LocalPlayer.direction < 0 ? "DashGlyphLeft" : "DashGlyph",
		MobileControlAction.AutoSelect => "PhoneAutoSelectGlyph",
		MobileControlAction.CycleUseProfile => "PhoneUseProfileGlyph",
		MobileControlAction.Unbound => "PhoneUnboundGlyph",
		MobileControlAction.RadialMenu => "PhoneRadialGlyph",
		MobileControlAction.ZoomIn => "PhoneZoomInGlyph",
		MobileControlAction.ZoomOut => "PhoneZoomOutGlyph",
		MobileControlAction.Inventory => "PhoneInventoryGlyph",
		MobileControlAction.Loadout1 or MobileControlAction.Loadout2 or MobileControlAction.Loadout3
			or MobileControlAction.SwitchLoadout => "PhoneLoadoutGlyph",
		MobileControlAction.Zoom => "ZoomPair",
		MobileControlAction.Chat => "Chat",
		MobileControlAction.Map => "Map",
		MobileControlAction.MapStyle or MobileControlAction.MapAlphaCycle => "MapStyle",
		MobileControlAction.Settings or MobileControlAction.ToggleGameControls => "PhoneMenuGlyph",
		_ => null
	};

	internal static bool DrawActionIcon(SpriteBatch batch, MobileControlAction action, Vector2 center, float size, Color color)
	{
		if (action == MobileControlAction.Zoom && !UiTextureAssets.UseMobileTextures)
			return DrawZoomPair(batch, center, size, color);
		if (action is MobileControlAction.MapAlphaDown or MobileControlAction.MapAlphaUp) {
			var pixel = Terraria.GameContent.TextureAssets.MagicPixel.Value;
			int span = Math.Max(3, (int)MathF.Round(size * .68f));
			int stroke = Math.Max(1, span / 5);
			batch.Draw(pixel, new Rectangle((int)center.X - span / 2, (int)center.Y - stroke / 2, span, stroke), color);
			if (action == MobileControlAction.MapAlphaUp)
				batch.Draw(pixel, new Rectangle((int)center.X - stroke / 2, (int)center.Y - span / 2, stroke, span), color);
			return true;
		}
		Item item = GetActionItem(action);
		if (item is { IsAir: false }) {
			MobileJoystickSystem.DrawButtonItemIcon(batch, item, center, size, color);
			return true;
		}
		return DrawDefaultActionIcon(batch, action, center, size, color);
	}

	private static bool DrawZoomPair(SpriteBatch batch, Vector2 center, float size, Color color)
	{
		const string path = "ControlInsets/ZoomPair";
		if (!UiTextureAssets.HasAsset(path)) return DefaultControlTextures.TryDraw(batch, "PhoneZoomInGlyph", center, size, color);
		var icon = UiTextureAssets.Request(path).Value;
		batch.Draw(icon, center, null, color, 0, icon.Size() * .5f, size / icon.Width, SpriteEffects.None, 0);
		return true;
	}

	// A saved choice may refer to an entire button. Reuse its bare symbol
	// inside the new shape so the old frame is not drawn a second time.
	internal static bool DrawSelectedIcon(SpriteBatch batch, ControlTextureEntry entry, Vector2 center, float size, Color color)
	{
		string name = System.IO.Path.GetFileNameWithoutExtension(entry.File);
		if (name == "ZoomPair" && !UiTextureAssets.UseMobileTextures) return DrawZoomPair(batch, center, size, color);
		string glyph = name switch {
			"Jump" => "PhoneJumpGlyph",
			"GrappleHook" or "GrappleHookIdle" => "PhoneEmptyGrappleGlyph",
			"Mount" => "PhoneMountGlyph",
			"SmartCursor" => "PhoneSmartCursorOnGlyph", "SmartCursorOff" => "PhoneSmartCursorGlyph",
			"TargetLockOn" => "PhoneTargetLockedGlyph", "TargetLockOff" => "PhoneTargetGlyph",
			"AimOnlyMode" => "PhoneAimCross", "AimUseMode" => "PhoneAimModeGlyph",
			"Chat" => "HudChat", "Map" => "HudMap", "BackpackIcon" => "PhoneInventoryGlyph",
			"Settings" => "PhoneMenuGlyph", "ZoomIn" => "PhoneZoomInGlyph", "ZoomOut" => "PhoneZoomOutGlyph",
			_ => entry.Id
		};
		return DefaultControlTextures.TryDraw(batch, glyph, center, size, color);
	}

	private static bool DrawDefaultActionIcon(SpriteBatch batch, MobileControlAction action, Vector2 center, float size, Color color)
	{
		if (action == MobileControlAction.ShowKeyboard)
			return DefaultControlTextures.TryDrawDefault(batch, "KeyboardGlyph", center, size, color);
		if (action == MobileControlAction.PerformanceDisplay)
			return DefaultControlTextures.TryDrawDefault(batch, "PerformanceGlyph", center, size, color);
		if ((UiTextureAssets.Source != UiTextureSource.Pc ||
			action is MobileControlAction.Grapple or MobileControlAction.Mount or MobileControlAction.QuickMount)
			&& DefaultControlTextures.TryDraw(batch, GetActionGlyph(action), center, size, color)) return true;
		int item = action switch {
			MobileControlAction.Grapple => ItemID.GrapplingHook,
			MobileControlAction.Mount or MobileControlAction.QuickMount => ItemID.SlimySaddle,
			MobileControlAction.UseItem => ItemID.WoodenSword,
			MobileControlAction.AutoSelect => ItemID.Torch,
			_ => PotionItemType(action)
		};
		if (item > 0) {
			DrawItemTypeIcon(batch, item, center, size, color);
			return true;
		}
		return DefaultControlTextures.TryDrawDefault(batch, GetActionGlyph(action), center, size, color);
	}

}
