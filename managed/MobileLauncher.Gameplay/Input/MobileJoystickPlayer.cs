using Microsoft.Xna.Framework;
using System.Collections.Generic;
using Microsoft.Xna.Framework.Input;
using Terraria;
using Terraria.GameInput;
using Terraria.ID;
using Terraria.ModLoader;

namespace MobileJoystick;

public class MobileJoystickPlayer
{
	internal static bool CursorUseApplied { get; private set; }
	private static bool hadWorldItemUse;
	private static int lastUsedItemSlot = -1;

	public static void SetControls(Player player)
	{
		if (player.whoAmI != Main.myPlayer) return;
		CursorUseApplied = false;
		bool npcHud = MobileJoystickInput.ShowNpcControls;
		if (MobileJoystickConfig.Instance?.EnableMobileControls == true
			&& !PlayerInput.UsingGamepad
			&& !MobileTouchInput.UsingKeyboardMouse
			&& (Main.mapFullscreen || player.talkNPC >= 0 && !npcHud
				|| Main.ingameOptionsWindow || Main.inFancyUI || Main.playerInventory && !npcHud && !MobileJoystickInput.InventoryGameplayControls)) {
			bool physicalKey = MobileKeyboardBindings.HasPhysicalKeyDown();
			if (!physicalKey) {
				player.controlUseItem = player.controlUseTile = player.controlHook = player.controlMount = false;
				player.controlLeft = player.controlRight = player.controlUp = player.controlDown = player.controlJump = false;
			}
			return;
		}
		// Dialogue and shop clicks belong to their panels. Explicit HUD actions are applied below.
		if (npcHud) player.controlUseItem = player.controlUseTile = false;
		bool mobileBag = Main.playerInventory && MobileInventorySystem.Active;
		if (!MobileJoystickInput.EnabledThisFrame) {
			hadWorldItemUse = false;
			lastUsedItemSlot = -1;
			if (mobileBag) CursorUseApplied = MobileInventorySystem.ApplyCursorUse(player);
			return;
		}

		// Vanilla processes these before ModPlayer.SetControls and skips that
		// phase while chat is writing. Dispatch only touch press edges here.
		if (MobileChatSystem.IsOpen && Main.drawingPlayerChat) {
			if (MobileJoystickInput.WasActionPressed(MobileControlAction.Heal)) player.QuickHeal();
			if (MobileJoystickInput.WasActionPressed(MobileControlAction.Mana)) player.QuickMana();
			if (MobileJoystickInput.WasActionPressed(MobileControlAction.Buff)) player.QuickBuff();
			if (MobileJoystickInput.WasActionPressed(MobileControlAction.Mount)
				|| MobileJoystickInput.WasActionPressed(MobileControlAction.QuickMount)) player.QuickMount();
		}
		ApplyMoveStick(player);

		if (MobileJoystickInput.IsActionDown(MobileControlAction.Jump)) {
			// A separate button press must work even while the stick still holds Up.
			if (MobileJoystickInput.WasActionPressed(MobileControlAction.Jump)) player.releaseJump = true;
			player.controlJump = true;
		}

		// Vanilla sees the fallback mouse press too. Preserve independent keyboard use.
		if ((MobileJoystickInput.HasAnyControlTouch || MobileJoystickInput.HasExternalUiTouch) && !KeyboardUseItemHeld()) {
			player.controlUseItem = false;
		}
		if (mobileBag && (!MobileTouchInput.UsingKeyboardMouse || MobileInventorySystem.BlocksWorldUse))
			player.controlUseItem = player.controlUseTile = false;

		bool canUseWorldItem = MobileJoystickInput.CanUseWorldItem;
		bool swapUse = MobileJoystickInput.IsActionDown(MobileControlAction.SwapUseInteract);
		if (canUseWorldItem && swapUse && MobileWorldInteraction.UsesRightTrigger) player.controlUseTile = true;
		if (MobileInventorySystem.ConsumeSelectedUse() && Main.mouseItem.IsAir) {
			// This is an explicit UI action; vanilla's previous UI hover must not
			// discard its one-update press through delayUseItem.
			player.delayUseItem = false;
			player.releaseUseItem = true;
			ApplyTouchAim();
			player.controlUseItem = true;
			player.mouseInterface = false;
			Main.blockMouse = false;
		}
		if (MobileJoystickInput.StickAiming && canUseWorldItem) {
			ApplyTouchAim();
		}

		if (canUseWorldItem && MobileJoystickInput.ItemUseControlHeld) {
			// Explicit world-use controls are never UI clicks; clear stale UI latches, re-arm on slot transitions,
			// and re-arm held melee swings when an alternate swing consumed the press.
			player.delayUseItem = false;
			if (MobileJoystickInput.AttackJustPressed || MobileJoystickInput.WasActionPressed(MobileControlAction.UseItem)
				|| MobileJoystickInput.WasActionPressed(MobileControlAction.SwapUseInteract)
				|| ReadyForHeldMelee(player)
				|| !hadWorldItemUse || lastUsedItemSlot != player.selectedItem) {
				player.releaseUseItem = true;
			}
			hadWorldItemUse = true;
			lastUsedItemSlot = player.selectedItem;
			ApplyTouchAim();
			player.controlUseItem = true;
			player.mouseInterface = false;
			Main.blockMouse = false;
		}
		else {
			hadWorldItemUse = false;
			lastUsedItemSlot = -1;
		}

		if (MobileJoystickInput.IsActionDown(MobileControlAction.Grapple)) {
			player.releaseHook = true;
			player.controlHook = true;
		}
		if (MobileJoystickInput.IsActionDown(MobileControlAction.SmartInteract)) player.controlUseTile = true;

		// QuickMount is consumed before SetControls; injected in PostUpdateInput.
		if (MobileJoystickInput.IsActionDown(MobileControlAction.AutoSelect)) PlayerInput.Triggers.Current.SmartSelect = true;

		// Keep smart cursor active when mining with touch sticks while the mobile bag is open,
		// without overwriting keyboard/mouse smart cursor state or mutating it while unfocused.
		if (!MobileTouchInput.UsingKeyboardMouse && Main.hasFocus) {
			Main.SmartCursorWanted_Mouse = MobileJoystickInput.SmartCursorEnabled
				&& (!Main.playerInventory || MobileJoystickInput.InventoryGameplayControls && MobileJoystickInput.ItemUseControlHeld);
			player.controlSmart = Main.SmartCursorWanted_Mouse;
		}

		// QuickBuff/QuickHeal/QuickMana/QuickMount are injected via PlayerInput.Triggers in PostUpdateInput.
		MobileWorldInteraction.SetControls(player);
		if (MobileCalamityUiSystem.Dragging && !MobileJoystickInput.AttackHeld && !MobileJoystickInput.IsActionDown(MobileControlAction.UseItem))
			player.controlUseItem = player.controlUseTile = false;
		// A direct world finger owns the final aim; movement, jumping and hook input have already been applied.
		if (mobileBag) CursorUseApplied = MobileInventorySystem.ApplyCursorUse(player);
		if (canUseWorldItem && MobileJoystickInput.IsActionDown(MobileControlAction.MouseLeftAndRight)) {
			player.controlUseItem = player.controlUseTile = true;
			player.delayUseItem = false;
			if (MobileJoystickInput.WasActionPressed(MobileControlAction.MouseLeftAndRight)) {
				player.releaseUseItem = player.releaseUseTile = true;
			}
			player.mouseInterface = false;
			Main.blockMouse = false;
		}
	}

	internal static bool ReadyForHeldMelee(Player player) => !MobileWorldInteraction.UsesRightTrigger
		&& player.itemAnimation == 0 && player.itemTime == 0 && player.reuseDelay == 0
		&& player.HeldItem is { IsAir: false, channel: false, consumable: false, damage: > 0 } item
		&& item.CountsAsClass(DamageClass.Melee);

	private static void ApplyMoveStick(Player player)
	{
		Vector2 move = MobileJoystickInput.JoystickVector;
		if (!MobileDashInput.HandlesHorizontalStick && System.Math.Abs(move.X) > 0.25f) {
			player.controlLeft = move.X < 0f;
			player.controlRight = move.X > 0f;
		}
		player.controlDown |= move.Y > 0.45f;
		player.controlUp |= move.Y < -0.45f;
		if (move.Y >= -0.7f || MobileJoystickConfig.Instance?.JoystickUpJumps != true) return;

		// Native FindPulley refuses to grab a rope while jumping.
		Point rope = new Vector2(player.Center.X, player.position.Y - 8f).ToTileCoordinates();
		bool climbingRope = player.pulley || WorldGen.InWorld(rope.X, rope.Y, 2) && WorldGen.IsRope(rope.X, rope.Y);
		if (!climbingRope) player.controlJump = true;
	}

	// Enum.TryParse allocates and is slow; re-parse only when the binding list changes.
	private static List<string> cachedBindingsRef;
	private static string[] cachedBindingsRaw = System.Array.Empty<string>();
	private static Keys[] cachedBindingKeys = System.Array.Empty<Keys>();

	private static bool KeyboardUseItemHeld()
	{
		var bindings = PlayerInput.CurrentProfile.InputModes[InputMode.Keyboard].KeyStatus["MouseLeft"];
		bool unchanged = ReferenceEquals(bindings, cachedBindingsRef) && cachedBindingsRaw.Length == bindings.Count;
		for (int i = 0; unchanged && i < bindings.Count; i++)
			unchanged = string.Equals(bindings[i], cachedBindingsRaw[i], System.StringComparison.Ordinal);
		if (!unchanged) {
			var keys = new List<Keys>(bindings.Count);
			foreach (string binding in bindings)
				if (System.Enum.TryParse(binding, out Keys key)) keys.Add(key);
			cachedBindingsRef = bindings;
			cachedBindingsRaw = bindings.ToArray();
			cachedBindingKeys = keys.ToArray();
		}
		foreach (Keys key in cachedBindingKeys) {
			if (Main.keyState.IsKeyDown(key)) return true;
		}
		return false;
	}

	internal static void ApplyTouchAim() => MobileWorldInteraction.SetPointer(GetTouchAimPointer());

	internal static Vector2 GetTouchAimPointer()
	{
		if (MobileJoystickInput.GrappleOwnsCursor) return MobileJoystickInput.GrappleCursor;
		if (MobileJoystickInput.HasInteractAim) return MobileJoystickInput.InteractAimPosition;
		if (MobileJoystickInput.AimOnlyWorld) return MobileJoystickInput.AimOnlyCursor;
		Player player = Main.LocalPlayer;
		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		float aimDistance = config?.AimDistance ?? 440f;
		Vector2 playerScreenCenter = MobileWorldInteraction.ToScreen(player.MountedCenter);
		Vector2 cursor;
		if (MobileTrackpad.Enabled && !MobileJoystickInput.AttackHeld && !MobileJoystickInput.HasExplicitTouchAim) {
			cursor = MobileTrackpad.ScreenPosition;
		}
		else if (MobileJoystickInput.HasTouchAimPosition) {
			cursor = MobileJoystickInput.TouchAimPosition;
		}
		else if (Main.playerInventory && MobileWorldInteraction.IsPrecisionItem(player.HeldItem)) {
			// A bag Use press has no world coordinate. Aim building tools at the
			// tile in front of the player's feet, within normal placement reach.
			Vector2 feet = player.gravDir < 0 ? player.Top : player.Bottom;
			cursor = MobileWorldInteraction.ToScreen(feet + new Vector2(player.direction * 32f, -8f * player.gravDir));
		}
		else {
			Vector2 aim = new(player.direction == 0 ? 1f : player.direction, 0f);
			cursor = playerScreenCenter + aim * aimDistance * Main.GameViewMatrix.Zoom;
		}

		return ProjectSmartBuildingAim(cursor);
	}

	internal static Vector2 ProjectSmartBuildingAim(Vector2 screen)
	{
		Player player = Main.LocalPlayer;
		Item item = player.HeldItem;
		// Native smart block placement only searches when its input is inside
		// the reachable rectangle. Preserve the stick's direction at its edge.
		if (!MobileJoystickInput.SmartCursorEnabled || !Player.SmartCursorSettings.SmartBlocksEnabled
			|| item.createTile <= -1 || !Main.tileSolid[item.createTile] || Main.tileSolidTop[item.createTile]
			|| Main.tileFrameImportant[item.createTile] || ItemID.Sets.GrassSeeds[item.type]
			|| item.type is ItemID.StaffofRegrowth or ItemID.AcornAxe) return screen;
		Vector2 world = MobileWorldInteraction.ToWorld(screen);
		Vector2 origin = player.Center;
		Vector2 delta = world - origin;
		float left = ((int)(player.position.X / 16f) - Player.tileRangeX - item.tileBoost + 1) * 16f;
		float right = ((int)(player.Right.X / 16f) + Player.tileRangeX + item.tileBoost) * 16f - 1f;
		float top = ((int)(player.position.Y / 16f) - Player.tileRangeY - item.tileBoost + 1) * 16f;
		float bottom = ((int)(player.Bottom.Y / 16f) + Player.tileRangeY + item.tileBoost - 1) * 16f - 1f;
		float fraction = 1f;
		if (delta.X > 0) fraction = System.Math.Min(fraction, (right - origin.X) / delta.X);
		else if (delta.X < 0) fraction = System.Math.Min(fraction, (left - origin.X) / delta.X);
		if (delta.Y > 0) fraction = System.Math.Min(fraction, (bottom - origin.Y) / delta.Y);
		else if (delta.Y < 0) fraction = System.Math.Min(fraction, (top - origin.Y) / delta.Y);
		return MobileWorldInteraction.ToScreen(origin + delta * MathHelper.Clamp(fraction, 0f, 1f));
	}
}
