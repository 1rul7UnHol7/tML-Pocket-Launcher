using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input.Touch;
using MonoMod.Cil;
using Terraria;
using Terraria.GameInput;
using Terraria.ID;
using Terraria.ModLoader;

namespace MobileJoystick;

// Touch owns the gesture; Terraria owns the interaction and its networking.
internal static partial class MobileWorldInteraction
{
	internal static readonly System.Collections.Generic.List<Func<bool>> InteractOnPressOnly = new();
	private const int NoContact = int.MinValue;
	private static int contactId = NoContact;
	private static Vector2 target;
	private static bool tilePending, syntheticWasDown, rightDown, rightPressed;
	private static bool directToolPress, directToolStarted, rightOnlyContact, worldAltUse, suppressTouchMouseTail;
	private static bool stickRightWasDown, suppressStickLeft;
	// A tile that handled a direct press owns that finger through release. It must
	// never turn into a second right-click or an alternate attack on the next tick.
	private static int consumedTileFinger = NoContact;
	private static bool consumedTileThisFrame;
	internal static bool MaskWorldClickInUi => CombatRight || consumedTileThisFrame;
	internal static bool CombatRight { get; private set; }
	internal static bool DirectRightAim => rightOnlyContact && OwnsWorldPress;
	private static int aimOnlyFinger = NoContact;
	private static bool aimOnlyTouchHeld;
	internal static bool AimOnlyTouchHeld => aimOnlyTouchHeld;
	private static bool DirectRight => rightOnlyContact && OwnsWorldPress || MobileInventorySystem.WorldRightUseHeld;
	private static bool GuardLeft => DirectRight || machinePressHandled || !LeftControlHeld && (suppressTouchMouseTail || suppressStickLeft);
	private static bool BlocksItemUseFromPanel => MobileExternalUiSystem.BlocksWorldClickThrough && !LeftControlHeld;
	internal static bool MaskAimTouchMouse => suppressStickLeft && MobileJoystickInput.AimOnlyMode;

	private static void SuppressLeftTrigger()
	{
		Main.mouseLeft = PlayerInput.Triggers.Current.MouseLeft = false;
		PlayerInput.Triggers.JustPressed.MouseLeft = false;
	}

	internal static void BeforeItemCheck(Player player)
	{
		if (player.whoAmI != Main.myPlayer) return;
		// SmartSelectLookup cancels controlTorch over UI. Exempt the Shift
		// button itself, while retaining real inventory and panel ownership.
		if (player.controlTorch && MobileJoystickInput.IsActionDown(MobileControlAction.AutoSelect)
			&& MobileJoystickInput.CanUseWorldItem && !Main.playerInventory && player.talkNPC < 0
			&& !MobileJoystickInput.HasExternalUiTouch && !MobileExternalUiSystem.BlocksWorldClickThrough) {
			player.mouseInterface = false;
			if (MobileJoystickInput.WasActionPressed(MobileControlAction.AutoSelect)) player.selectItemOnNextUse = true;
		}
		if (MobileJoystickInput.IsActionDown(MobileControlAction.MouseLeftAndRight)) return;
		if (GuardLeft) SuppressLeftTrigger();
		else if (!BlocksItemUseFromPanel) return;
		// Vanilla resolves right-click before ItemCheck and may already have armed an alternate use.
		if (aimTap == AimTap.Projectile) player.controlUseTile = player.controlUseItem = false;
		else if (player.altFunctionUse == 0) player.controlUseItem = false;
	}
	internal static bool DirectUseHeld => OwnsWorldPress && directToolPress || placementHeld;
	internal static bool PrecisionHeld => placementHeld || DirectUseHeld && IsPrecisionItem(Main.LocalPlayer.HeldItem);
	internal static Vector2 PrecisionPosition => MobileJoystickInput.ClampItemCursor(DirectUseHeld && MobileTouchInput.TryGetAimMotion(placementHeld ? aimOnlyFinger : contactId, out var point)
		? point : placementHeld ? aimTapPosition : target);
	internal static Vector2? WandCursor { get; private set; }
	internal static bool ScreenAimActive => DirectUseHeld || DirectRightAim || WandCursor.HasValue
		|| MobileJoystickInput.AimOnlyWorld && aimOnlyFinger != NoContact && placementItemType == 0;
	internal static Vector2 ScreenAimPosition => DirectUseHeld || DirectRightAim ? PrecisionPosition
		: WandCursor ?? MobileJoystickInput.AimOnlyCursor;
	private static void UpdateWandCursor()
	{
		// A menu owns its click, but the same finger can still steer the shared cursor.
		// A live stick or another explicit aim owner keeps its own coordinates.
		if (MobileModPopupTouch.WandPoint is not { } point || Main.playerInventory || Main.LocalPlayer.talkNPC >= 0
			|| MobileJoystickInput.AimOnlyStickHeld || MobileJoystickInput.GrappleOwnsCursor || MobileJoystickInput.HasInteractAim
			|| OwnsWorldPress || placementHeld || machinePressHandled) return;
		var cursor = MobileJoystickInput.ClampItemCursor(point);
		WandCursor = cursor;
		if (MobileJoystickInput.KeepPrecisionAim || MobileJoystickInput.AimOnlyWorld) MobileJoystickInput.ParkAimOnlyCursor(cursor);
		MobileMouseButtons.PositionPointer(cursor);
	}

	// While held the HUD reads PrecisionPosition. After release it reads the parked cursor instead.
	private static void ParkDirectAim(Vector2 screen)
	{
		if (MobileJoystickInput.KeepPrecisionAim && !MobileJoystickInput.AimOnlyStickHeld)
			MobileJoystickInput.ParkAimOnlyCursor(screen);
	}

	internal static bool ShowMagnifier => PrecisionHeld && !MobileJoystickInput.DirectionalCursor && !MobileJoystickInput.AimOnlyStickHeld;
	internal static bool IsWorldChest(Point tile)
	{
		if (!WorldGen.InWorld(tile.X, tile.Y, 10)) return false;
		Tile t = Main.tile[tile.X, tile.Y];
		return t.HasTile && (TileID.Sets.BasicChest[t.TileType] || IsCalamityBatteryMachine(t.TileType));
	}

	internal static bool IsPrecisionItem(Item item) => item is { IsAir: false }
		&& (item.createTile > -1 || item.createWall > 0 || MobileJoystickInput.IsGridTool(item));
	private static bool rawLeft, rawRight, rawLeftPressed, rawLeftReleased;
	internal static bool OwnsWorldPress => contactId != NoContact;
	internal static bool UsesRightTrigger => rightDown;
	internal static bool RightJustPressed => rightPressed;
	// A left tap on terrain only asks the tile callback whether it handles the tap.
	// Never advertise that lookup as Mouse2 to ProcessTriggers or projectile AI.
	private static bool ProbeTile => OwnsWorldPress && tilePending && !rightOnlyContact;
	internal static Vector2? RightPointer { get; private set; }
	internal static bool LeftControlHeld { get; private set; }
	internal static bool RightControlHeld => rightDown && (!OwnsWorldPress || DirectUseHeld) && !MobileInventorySystem.WorldUseHeld;
	internal static bool ControlMouseChord => (LeftControlHeld || DirectUseHeld) && RightControlHeld && !GuardLeft;

	internal static void Reset()
	{
		ClearSmartPress();
		MobileInteractionTarget.Reset();
		contactId = NoContact;
		machineFinger = aimOnlyFinger = NoContact;
		placementHeld = aimOnlyTouchHeld = false;
		aimTap = AimTap.None;
		machinePressHandled = trackpadDown = false;
		rightOnlyContact = worldAltUse = directToolPress = directToolStarted = suppressTouchMouseTail = false;
		consumedTileFinger = NoContact;
		consumedTileThisFrame = CombatRight = stickRightWasDown = suppressStickLeft = false;
		WandCursor = RightPointer = null;
		borrowedCross = false;
		tilePending = LeftControlHeld = rightDown = rightPressed = false;
		if (syntheticWasDown && !rawRight) {
			Main.mouseRight = false;
			Main.mouseRightRelease = true;
			PlayerInput.Triggers.Current.MouseRight = false;
			PlayerInput.Triggers.JustPressed.MouseRight = false;
		}
		syntheticWasDown = false;
	}

	private static bool borrowedCross;

	// A directional preview must never become parkedCursor. Publish the parked
	// position back to native mouse readers on release, including lost contacts.
	internal static void SyncDirectionalCross()
	{
		bool previous = borrowedCross;
		borrowedCross = false;
		if (MobileJoystickInput.MoveStickAiming) {
			borrowedCross = true;
			if (!rightDown && !SmartPointer.HasValue) MobileMouseButtons.PositionPointer(MobileJoystickInput.TouchAimPosition);
			return;
		}
		if (!(MobileJoystickInput.KeepPrecisionAim || MobileJoystickInput.AimOnlyWorld)
			|| Main.playerInventory || Main.LocalPlayer.talkNPC >= 0 || !Main.hasFocus
			|| MobileJoystickInput.HasExternalUiTouch || MobileExternalUiSystem.BlocksWorldClickThrough
			|| ScreenAimActive || OwnsWorldPress || MobileJoystickInput.TouchpadPointer.HasValue
			|| MobileJoystickInput.AimOnlyStickHeld || MobileTouchInput.UsingKeyboardMouse) return;
		borrowedCross = MobileJoystickInput.DirectionalCursor;
		if (borrowedCross || previous && !rightDown)
			MobileMouseButtons.PositionPointer(borrowedCross ? MobileJoystickInput.DirectionalPosition : MobileJoystickInput.AimOnlyCursor);
	}

	internal static void UpdateInput()
	{
		rawLeft = PlayerInput.Triggers.Current.MouseLeft;
		rawRight = Main.hasFocus && PlayerInput.Triggers.Current.MouseRight;
		rawLeftPressed = PlayerInput.Triggers.JustPressed.MouseLeft;
		rawLeftReleased = PlayerInput.Triggers.JustReleased.MouseLeft;
		WandCursor = RightPointer = null;
		bool wasDown = syntheticWasDown;
		consumedTileThisFrame = CombatRight = false;
		if (consumedTileFinger != NoContact) {
			bool present = false;
			foreach (var touch in MobileJoystickInput.ActiveContacts) {
				if (touch.Id != consumedTileFinger || touch.State == TouchLocationState.Pressed) continue;
				present = !touch.IsReleased;
				break;
			}
			suppressTouchMouseTail = true;
			if (!present) consumedTileFinger = NoContact;
		}
		placementHeld = directToolStarted = false;
		LeftControlHeld = rightDown = rightPressed = false;
		bool mobileBag = MobileJoystickInput.InventoryGameplayControls;
		if (!MobileJoystickInput.CanUseWorldItem || MobileJoystickInput.WasActionPressed(MobileControlAction.Inventory)) {
			Reset();
			return;
		}

		bool aimOnly = MobileJoystickInput.AimOnlyWorld;
		bool npcPanel = Main.LocalPlayer.talkNPC >= 0;
		bool buttonCombat = MobileJoystickInput.WorldRightCombat;
		bool explicitUseButton = MobileJoystickInput.IsActionDown(MobileJoystickInput.PrimaryButton);
		bool both = !mobileBag && !npcPanel && MobileJoystickInput.IsActionDown(MobileControlAction.MouseLeftAndRight)
			&& MobileJoystickInput.FullWeaponCursor;
		bool stickHeld = MobileJoystickInput.AimStickHeld || buttonCombat && !DirectUseHeld
			|| (explicitUseButton || both) && MobileJoystickInput.FullWeaponCursor && !mobileBag && !npcPanel && !DirectUseHeld;
		if (stickHeld) {
			// Revoke an earlier world press before it can write the pointer or dispatch a tile click.
			contactId = machineFinger = NoContact;
			tilePending = rightOnlyContact = worldAltUse = directToolPress = suppressTouchMouseTail = false;
		}
		machinePressHandled = !buttonCombat && !aimOnly && !npcPanel && UpdateBatteryMachinePress();
		if (npcPanel) {
			contactId = machineFinger = NoContact;
			trackpadDown = rightOnlyContact = suppressTouchMouseTail = false;
		}
		if (aimOnly && !npcPanel && !buttonCombat) {
			machineFinger = contactId = NoContact;
			tilePending = directToolPress = rightOnlyContact = worldAltUse = false;
			UpdateAimOnlyTouch(stickHeld);
			// Captured mod panels get their own scoped coordinates. Keep HoldItem and
			// world previews at the parked aim while that finger operates the panel.
			if (!MobileJoystickInput.HasExternalUiTouch || MobileModPopupTouch.Captured) {
				Vector2 cursor = MobileJoystickInput.DirectionalCursor || MobileJoystickInput.MoveStickAiming
					? MobileJoystickInput.TouchAimPosition : MobileJoystickInput.AimOnlyCursor;
				MobileJoystickInput.KeepAimOnlyCursorParked();
				SetPointer(cursor);
			}
		}
		else {
			aimOnlyFinger = NoContact;
			aimOnlyTouchHeld = aimOnly && MobileJoystickInput.AimOnlyStickHeld;
			aimTap = AimTap.None;
		}
		if (machinePressHandled) {
			contactId = NoContact;
			tilePending = directToolPress = rightDown = syntheticWasDown = false;
			SuppressLeftTrigger();
			Main.mouseRight = PlayerInput.Triggers.Current.MouseRight = false;
			PlayerInput.Triggers.JustPressed.MouseRight = false;
			return;
		}

		// Inventory owns direct world presses while its panels are open.
		if (mobileBag) contactId = NoContact;
		bool found = false;
		foreach (MobileTouchContact contact in MobileJoystickInput.ActiveContacts) {
			if (contact.Id != contactId) continue;
			found = !contact.IsReleased;
			if (found && (directToolPress || rightOnlyContact)) target = contact.Position;
			// Keep the final sample from this owner only. A cancelled finger has no reliable up point.
			if (contact.State == TouchLocationState.Released && (directToolPress || rightOnlyContact)
				&& contact.Position.X >= 0 && contact.Position.X < PlayerInput.RealScreenWidth
				&& contact.Position.Y >= 0 && contact.Position.Y < PlayerInput.RealScreenHeight)
				ParkDirectAim(contact.Position);
			break;
		}
		// SDL may still report its emulated left button on the touch release sample.
		suppressTouchMouseTail = !mobileBag && !found && rawLeft && (rightOnlyContact || suppressTouchMouseTail);
		if (!found) { contactId = NoContact; tilePending = rightOnlyContact = worldAltUse = directToolPress = false; }

		bool startedContact = false;
		if (!stickHeld && !aimOnly && !mobileBag && !npcPanel && !MobileTrackpad.Enabled && contactId == NoContact) foreach (MobileTouchContact contact in MobileJoystickInput.ActiveContacts) {
			if (contact.State != TouchLocationState.Pressed || MobileJoystickInput.ContactBelongsToControl(contact)
				|| contact.Position.X < 0 || contact.Position.Y < 0 || contact.Position.X >= PlayerInput.RealScreenWidth || contact.Position.Y >= PlayerInput.RealScreenHeight
				|| MobileInventorySystem.OwnsContact(contact.Id) || MobileInventorySystem.BlocksControl(contact.Position)
				|| OverUi(contact.Position, MobileModPopupTouch.StartsOutsideWand(contact.Id))) continue;
			MobileTargetLock.ObserveWorldTouch(contact.Position);
			Vector2 world = ToWorld(contact.Position);
			Point tile = world.ToTileCoordinates();
			bool nonTile = HasChatTarget(world) || HasProjectileTarget(world);
			bool hasTile = WorldGen.InWorld(tile.X, tile.Y, 10) && Main.tile[tile.X, tile.Y].HasTile;
			bool empty = !nonTile && !hasTile;
			rightOnlyContact = MobileJoystickInput.AimRightClickMode;
			worldAltUse = empty && rightOnlyContact;
			if (empty && !rightOnlyContact && Main.LocalPlayer.HeldItem.IsAir) continue;
			suppressTouchMouseTail = false;
			contactId = contact.Id;
			startedContact = true;
			target = contact.Position;
			tilePending = !nonTile && hasTile;
			// World use belongs to this finger, independent of the movement stick
			// and the launcher's single primary-mouse contact. Interaction targets
			// still get their existing native right-click pass first.
			directToolPress = empty && !rightOnlyContact;
			directToolStarted = directToolPress;
			break;
		}

		UpdateWandCursor();
		bool aimRight = MobileJoystickInput.AimRightClickHeld;
		// MouseInfo is the sampled SDL mouse before other control passes clear the trigger.
		bool sdlLeft = PlayerInput.MouseInfo.LeftButton == Microsoft.Xna.Framework.Input.ButtonState.Pressed;
		UpdateSmartPress();
		if (SmartUseLeft) MobileMouseButtons.PositionPointer(SmartPointer.Value);
		LeftControlHeld = MobileJoystickInput.AttackHeld && MobileJoystickInput.AimAndUseMode || explicitUseButton || SmartUseLeft || both;
		bool otherLeft = DirectUseHeld || MobileInventorySystem.WorldLeftUseHeld || MobileJoystickInput.AimAndUseMode
			|| explicitUseButton || SmartUseLeft || both;
		bool aimScreenTouch = MobileJoystickInput.AimOnlyMode && MobileTouchInput.UsingTouch &&
			(aimOnly && (MobileModPopupTouch.Current.HasValue || MobileJoystickInput.HasExternalUiTouch)
			|| MobileInventorySystem.AimOnlyWorldTouch);
		suppressStickLeft = !otherLeft && (aimRight || aimOnlyTouchHeld || aimScreenTouch || stickRightWasDown || suppressStickLeft && sdlLeft);
		stickRightWasDown = aimRight;
		bool buttonRight = MobileJoystickInput.IsActionDown(MobileJoystickInput.SecondaryButton) && !MobileInventorySystem.SelectedItemRightHeld;
		bool buttonPressed = MobileJoystickInput.WasActionPressed(MobileJoystickInput.SecondaryButton);
		if (!buttonCombat && !(MobileJoystickInput.WorldSecondaryHeld && MobileJoystickInput.AimOnlyWorld) && !LeftControlHeld && InteractOnPressOnly.Exists(active => active())) {
			buttonRight &= buttonPressed;
		}
		bool interactButton = buttonRight || SmartUseRight;
		bool explicitRight = aimRight || interactButton || both;
		if (DirectUseHeld || DirectRightAim) {
			var point = PrecisionPosition;
			if (!placementHeld) ParkDirectAim(point);
			if (DirectUseHeld) SetPointer(point);
		}
		bool bagRight = mobileBag && MobileInventorySystem.WorldRightUseHeld;
		// A real second button may join a screen press without stealing its position.
		bool screenChord = DirectUseHeld && (both || buttonRight && MobileJoystickInput.WorldSecondaryHeld) && !mobileBag && !npcPanel;
		rightDown = screenChord || aimTap == AimTap.Projectile || bagRight || OwnsWorldPress && !directToolPress && !ProbeTile || (!DirectUseHeld && !MobileInventorySystem.WorldUseHeld
			&& explicitRight && (npcPanel || mobileBag || !MobileInventorySystem.BlocksWorldUse));
		rightPressed = rightDown && (!wasDown || startedContact || buttonRight && buttonPressed
			|| SmartUseRight && MobileJoystickInput.WasActionPressed(MobileControlAction.SmartInteract)
			|| both && MobileJoystickInput.WasActionPressed(MobileControlAction.MouseLeftAndRight)
			|| aimRight && MobileJoystickInput.AttackJustPressed
			|| bagRight && MobileInventorySystem.WorldRightUseStarted);
		// Both directional controls outrank hover targets, including when the other
		// thumb presses Interact. A direct world tap still gets its first lookup.
		bool screenCombat = !interactButton && !MobileJoystickInput.IsActionDown(MobileControlAction.MouseLeftAndRight)
			&& (rightOnlyContact && (!startedContact || worldAltUse)
				|| bagRight && MobileJoystickInput.AimRightClickMode && !MobileInventorySystem.WorldRightUseStarted
				&& !MobileInventorySystem.WorldChestHeld && !MobileInventorySystem.WorldNpcHeld);
		CombatRight = rightDown && (aimRight || buttonCombat || screenCombat || both);
		if (CombatRight && rightOnlyContact) {
			tilePending = false;
			worldAltUse = true;
		}
		if (ProbeTile && !rightDown) {
			SetPointer(target);
			SuppressLeftTrigger();
		}
		if (suppressTouchMouseTail || suppressStickLeft) SuppressLeftTrigger();
		if (rightDown) {
			// Keep the click, mouse snapshots, tile lookup and mod popup on one screen-space sample.
			Vector2 point = bagRight ? MobileInventorySystem.WorldUsePosition
				: screenChord ? PrecisionPosition
				: OwnsWorldPress ? (CombatRight ? PrecisionPosition : target)
				: aimTap == AimTap.Projectile ? aimTapPosition
				: SmartUseRight ? SmartPointer.Value
				: MobileJoystickInput.RightControlCursor;
			RightPointer = point;
			if (RightControlHeld) MobileMouseButtons.PositionPointer(point);
			else SetPointer(point);
			Main.mouseRight = PlayerInput.Triggers.Current.MouseRight = true;
			Main.mouseRightRelease = rightPressed || rawRight && Main.mouseRightRelease;
			PlayerInput.Triggers.JustPressed.MouseRight |= rightPressed;
			PlayerInput.Triggers.JustReleased.MouseRight = false;
			if (rightPressed && !CombatRight) Main.npcChatRelease = true;
			Main.mouseLeft = PlayerInput.Triggers.Current.MouseLeft = false;
			PlayerInput.Triggers.JustPressed.MouseLeft = false;
		}
		else if (wasDown && !rawRight) {
			Main.mouseRight = false;
			Main.mouseRightRelease = true;
			PlayerInput.Triggers.Current.MouseRight = false;
			PlayerInput.Triggers.JustPressed.MouseRight = false;
			PlayerInput.Triggers.JustReleased.MouseRight = true;
		}
		syntheticWasDown = rightDown;
	}

	internal static void SetControls(Player player)
	{
		if (machinePressHandled) {
			player.controlUseTile = player.controlUseItem = false;
			SuppressLeftTrigger();
			return;
		}
		if (DirectUseHeld) {
			SetPointer(PrecisionPosition);
			Main.SmartCursorWanted_Mouse = player.controlSmart = false;
			player.controlUseTile = ControlMouseChord;
			if (ControlMouseChord && rightPressed) player.releaseUseTile = player.releaseUseItem = true;
			player.controlUseItem = true;
			player.delayUseItem = false;
			// Re-arm single-use placeables only after Terraria finishes the previous use.
			if (directToolStarted || placementHeld && player.itemAnimation == 0 && player.itemTime == 0)
				player.releaseUseItem = true;
			player.mouseInterface = false;
			Main.blockMouse = false;
			return;
		}
		if (GuardLeft) SuppressLeftTrigger();
		// Mod UI reads Main.mouseLeft after player input. Block item use without consuming its click.
		if (GuardLeft || BlocksItemUseFromPanel) player.controlUseItem = false;
		if (ProbeTile && !rightDown) {
			player.controlUseItem = player.controlUseTile = false;
			player.mouseInterface = Main.blockMouse = false;
			return;
		}
		if (!rightDown) {
			// CopyInto has already mirrored the inventory HUD trigger to controlUseTile.
			if (MobileInventorySystem.SelectedItemRightHeld) player.controlUseTile = false;
			return;
		}
		// Native mouse snapshots can be restored between input polling and SetControls.
		if (RightPointer is { } point) SetPointer(point);
		// The two touch owners remain independent when the weapon button joins the aim stick.
		player.controlUseItem = ControlMouseChord;
		player.controlUseTile = CombatRight || smartPress != SmartPress.Entity && aimTap != AimTap.Projectile && !MobileInventorySystem.WorldNpcHeld
			&& !MobileJoystickInput.WorldNpcButtonHeld && (!OwnsWorldPress || tilePending || worldAltUse);
		if (CombatRight) player.delayUseItem = false;
		if (DirectRight) SuppressLeftTrigger();
		if (rightPressed) {
			player.releaseUseTile = true;
			if (CombatRight || !ControlMouseChord && (DirectRight || MobileJoystickInput.WorldSecondaryHeld)) {
				player.releaseUseItem = true;
				if (MobileJoystickInput.WorldSecondaryHeld) player.delayUseItem = false;
			}
		}
		player.mouseInterface = false;
		Main.blockMouse = false;
	}

	internal static void LookForInteractions(On_Player.orig_LookForTileInteractions orig, Player player)
	{
		if (CombatRight && player.whoAmI == Main.myPlayer) {
			// Even a hover-only pass invokes ModTile.MouseOver with the weapon's
			// right mouse state. Skip it and clear only the previous world target.
			player.tileInteractAttempted = player.tileInteractionHappened = false;
			player.cursorItemIconEnabled = false;
			MobileInteractionTarget.Reset();
			return;
		}
		if (player.whoAmI == Main.myPlayer && MobileJoystickInput.WorldNpcButtonHeld) {
			bool useTile = player.controlUseTile;
			try {
				player.controlUseTile = false;
				orig(player);
			} finally { player.controlUseTile = useTile; }
			return;
		}
		if (player.whoAmI == Main.myPlayer && MobileInventorySystem.WorldChestHeld) {
			LookForInventoryChest(orig, player);
			return;
		}
		bool directTile = tilePending && OwnsWorldPress;
		bool aimed = MobileInteractionTarget.HasAim || SmartUseRight;
		if (player.whoAmI != Main.myPlayer || !directTile && !aimed) { orig(player); return; }
		// A direct screen tap must not select a neighbouring smart-cursor object.
		bool smart = Main.SmartInteractShowingGenuine;
		bool inventoryOpen = Main.playerInventory;
		bool fancyOpen = Main.inFancyUI;
		var ui = Main.InGameUI.CurrentState;
		// SmartCursorLookup has already selected the mining/placement target.
		// Hover and right-click lookup use the logical crosshair temporarily;
		// ItemCheck must still receive the native smart-cursor target afterwards.
		Point toolTarget = new(Player.tileTargetX, Player.tileTargetY);
		Main.SmartInteractShowingGenuine = false;
		bool aimTile = aimTap == AimTap.Tile;
		bool probe = ProbeTile && !rightDown;
		bool consumedRelease = false;
		Vector2 pointer = aimTile ? aimTapPosition : directTile ? target : RightPointer ?? MobileJoystickPlayer.GetTouchAimPointer();
		SetPointer(pointer);
		Point tile = ToWorld(pointer).ToTileCoordinates();
		Player.tileTargetX = tile.X;
		Player.tileTargetY = tile.Y;
		if (aimed) player.cursorItemIconEnabled = false;
		bool right = Main.mouseRight, release = Main.mouseRightRelease, tileRelease = player.releaseUseTile;
		// Last draw's NPC bubble can consume releaseUseTile before the new tile gets it.
		bool buttonTile = rightPressed && !OwnsWorldPress && player.controlUseTile
			&& (smartPress == SmartPress.Tile || MobileJoystickInput.WorldSecondaryHeld && !HasProjectileTarget(ToWorld(pointer)));
		int bubble = Main.instance.currentNPCShowingChatBubble;
		bool nonTile = Main.HasInteractibleObjectThatIsNotATile;
		try {
			if (buttonTile) {
				Main.instance.currentNPCShowingChatBubble = -1;
				Main.HasInteractibleObjectThatIsNotATile = false;
			}
			if (aimTile || probe) {
				if (aimTile) aimTap = AimTap.None;
				player.controlUseTile = player.releaseUseTile = Main.mouseRight = Main.mouseRightRelease = true;
			}
			orig(player);
			consumedRelease = !Main.mouseRightRelease;
			if ((directTile || buttonTile || aimTile) && player.tileInteractionHappened) {
				consumedTileThisFrame = true;
				if (WorldGen.InWorld(tile.X, tile.Y, 10) && Main.tile[tile.X, tile.Y].TileType == TileID.BewitchingTable)
					MobileResourceLayoutSystem.ObserveTableUse(player);
			}
			if (aimTile && Main.playerInventory && !inventoryOpen) MobileInventorySystem.OpenedFromControl();
			if (aimed) MobileInteractionTarget.CaptureTile(player, tile);
		}
		finally {
			if (buttonTile) {
				Main.instance.currentNPCShowingChatBubble = bubble;
				Main.HasInteractibleObjectThatIsNotATile = nonTile;
			}
			if (aimTile || probe) {
				player.controlUseTile = false;
				player.releaseUseTile = tileRelease;
				Main.mouseRight = right;
				Main.mouseRightRelease = release;
			}
			Main.SmartInteractShowingGenuine = smart;
			if (!directTile) {
				Player.tileTargetX = toolTarget.X;
				Player.tileTargetY = toolTarget.Y;
			}
		}
		if (!directTile) return;
		tilePending = false;
		// GlobalTile.RightClick has no return value. Opening UI or consuming the
		// native press also signals that its callback handled this contact.
		bool handled = player.tileInteractionHappened || consumedRelease
			|| Main.playerInventory != inventoryOpen || Main.inFancyUI != fancyOpen || Main.InGameUI.CurrentState != ui;
		if (handled) {
			consumedTileFinger = contactId;
			consumedTileThisFrame = suppressTouchMouseTail = true;
			contactId = NoContact;
			rightOnlyContact = worldAltUse = false;
			player.controlUseItem = player.controlUseTile = false;
			SuppressLeftTrigger();
			if (!probe) {
				Main.mouseRight = Main.mouseRightRelease = false;
				PlayerInput.Triggers.Current.MouseRight = PlayerInput.Triggers.JustPressed.MouseRight = false;
			}
			if (Main.playerInventory) MobileInventorySystem.OpenedFromControl();
			return;
		}
		if (rightOnlyContact) {
			// Vanilla has finished tile dispatch. Keep this same press available to the
			// later alternate-item check, even when SDL still reports left as held.
			worldAltUse = true;
			player.controlUseTile = true;
			player.controlUseItem = false;
			SuppressLeftTrigger();
			return;
		}
		// An unhandled block tap uses the held item, even when the primary
		// mouse belongs to a movement finger. Keep handled chests/doors as UI.
		if (!player.HeldItem.IsAir) {
			directToolPress = directToolStarted = true;
			ParkDirectAim(PrecisionPosition);
		}
		else contactId = NoContact;
		rightDown = syntheticWasDown = false;
		Main.mouseRight = PlayerInput.Triggers.Current.MouseRight = rawRight;
		PlayerInput.Triggers.JustPressed.MouseRight = false;
		Main.mouseLeft = PlayerInput.Triggers.Current.MouseLeft = rawLeft || DirectUseHeld;
		PlayerInput.Triggers.JustPressed.MouseLeft = rawLeftPressed || DirectUseHeld;
		PlayerInput.Triggers.JustReleased.MouseLeft = rawLeftReleased && !DirectUseHeld;
		player.controlUseTile = rawRight;
		player.controlUseItem = rawLeft && !player.noItems && !player.CCed;
		if (DirectUseHeld) SetControls(player);
	}

	private static void LookForInventoryChest(On_Player.orig_LookForTileInteractions orig, Player player)
	{
		// Keep one native interaction per physical press, including in multiplayer while awaiting a reply.
		bool pressed = MobileInventorySystem.TryTakeWorldChestPress(out Point tile) && IsWorldChest(tile);
		bool aimOnly = MobileInventorySystem.AimOnlyWorldTouch;
		bool right = Main.mouseRight, release = Main.mouseRightRelease;
		bool useItem = player.controlUseItem, useTile = player.controlUseTile, tileRelease = player.releaseUseTile;
		bool smart = Main.SmartInteractShowingGenuine;
		Point previous = new(Player.tileTargetX, Player.tileTargetY);
		try {
			Main.SmartInteractShowingGenuine = false;
			Player.tileTargetX = tile.X;
			Player.tileTargetY = tile.Y;
			player.controlUseItem = false;
			player.controlUseTile = player.releaseUseTile = pressed;
			if (aimOnly) Main.mouseRight = Main.mouseRightRelease = pressed;
			orig(player);
		}
		finally {
			Main.SmartInteractShowingGenuine = smart;
			Player.tileTargetX = previous.X;
			Player.tileTargetY = previous.Y;
			player.controlUseTile = aimOnly && useTile;
			if (aimOnly) {
				Main.mouseRight = right;
				Main.mouseRightRelease = release;
				player.controlUseItem = useItem;
				player.releaseUseTile = tileRelease;
			}
		}
	}

	// A world target normally has priority over alternate item use. Combat-owned
	// input has already declined that interaction, so keep the native weapon path.
	internal static void AllowCombatAlternateUse(ILContext il)
	{
		var cursor = new ILCursor(il);
		// Only relax the initial conflict check on a real secondary edge. The two
		// physical holds stay visible to mods. Vanilla still checks AltFunctionUse,
		// item state and cooldown, and can fall through to ordinary primary use.
		cursor.GotoNext(MoveType.After, i => i.MatchLdfld<Player>(nameof(Player.controlUseItem)));
		cursor.EmitDelegate<Func<bool, bool>>(held => held && !(CombatRight && rightPressed && ControlMouseChord));
		cursor.GotoNext(MoveType.After, i => i.MatchLdsfld<Main>(nameof(Main.HoveringOverAnNPC)));
		cursor.EmitDelegate<Func<bool, bool>>(hover => hover && !CombatRight);
		cursor.GotoNext(MoveType.After, i => i.MatchLdsfld<Main>(nameof(Main.SmartInteractShowingGenuine)));
		cursor.EmitDelegate<Func<bool, bool>>(smart => smart && !CombatRight);
		// Treat the list of world projectiles as empty only in this arbitration loop.
		cursor.GotoNext(MoveType.After, i => i.MatchLdfld<Player>("_projectilesToInteractWith"),
			i => i.MatchCallvirt<System.Collections.Generic.List<int>>("get_Count"));
		cursor.EmitDelegate<Func<int, int>>(count => CombatRight ? 0 : count);
	}

	private static bool OverUi(Vector2 point, bool outsideWand = false)
	{
		if (MobileChatSystem.BlocksControl(point)) return true;
		// The bag hit-tests each finger. Vanilla's hover flags can still refer to a slot
		// even when the next finger starts on an uncovered tile.
		if (Main.playerInventory) {
			if (MobileCalamityUiSystem.HitsInteractivePanel(point)) return true;
		}
		// A fresh, hit-tested press outside the options supersedes the old center hover.
		else if (Main.blockMouse || !outsideWand && Main.LocalPlayer.lastMouseInterface && !MobileJoystickInput.HasAnyControlTouch) return true;
		return MobileMinimapSystem.TouchBounds().Contains(point.ToPoint());
	}

	internal static void HoverOverNpcs(On_Main.orig_HoverOverNPCs orig, Main main, Rectangle mouseRectangle)
	{
		if (CombatRight) {
			Main.HoveringOverAnNPC = false;
			main.currentNPCShowingChatBubble = -1;
			return;
		}
		bool bagNpc = MobileInventorySystem.WorldNpcHeld;
		bool aimNpc = aimTap == AimTap.Npc && MobileInteractionTarget.HasAim && Environment.TickCount64 < aimTapExpires;
		if (!bagNpc && !DirectRightAim && !MobileInteractionTarget.HasAim) { orig(main, mouseRectangle); return; }
		// NPC hover runs later, during drawing. Native smart interaction can still
		// refer to another NPC; keep preview and right-click dispatch on the crosshair.
		Vector2 point = bagNpc ? MobileInventorySystem.WorldUsePosition : aimNpc ? aimTapPosition
			: RightPointer ?? MobileJoystickInput.TouchAimPosition;
		SetPointer(point);
		Point world = ToWorld(point).ToPoint();
		bool smart = Main.SmartInteractShowingGenuine;
		Main.SmartInteractShowingGenuine = false;
		bool right = Main.mouseRight;
		try {
			if (aimNpc) {
				aimTap = AimTap.None;
				Main.mouseRight = Main.npcChatRelease = true;
			} else if (bagNpc) {
				Main.mouseRight = MobileInventorySystem.TakeWorldNpcPress();
				if (Main.mouseRight) Main.npcChatRelease = true;
			}
			orig(main, new Rectangle(world.X, world.Y, 1, 1));
		}
		finally {
			if (bagNpc || aimNpc) Main.mouseRight = right;
			Main.SmartInteractShowingGenuine = smart;
		}
	}

	internal static float SafeZoom(float zoom) => float.IsFinite(zoom) && zoom > 0.01f ? zoom : 1f;

	internal static Vector2 ToWorld(Vector2 screen)
	{
		Vector2 size = new(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		// PlayerInput.SetZoom_MouseInWorld applies Zoom.X to both mouse axes.
		float zoom = SafeZoom(Main.GameViewMatrix.Zoom.X);
		Vector2 local = size * .5f + (screen - size * .5f) / zoom;
		if (Main.LocalPlayer.gravDir == -1) local.Y = size.Y - local.Y;
		return Main.screenPosition + local;
	}
	internal static Vector2 ToScreen(Vector2 world)
	{
		Vector2 size = new(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		Vector2 local = world - Main.screenPosition;
		if (Main.LocalPlayer.gravDir == -1) local.Y = size.Y - local.Y;
		float zoom = SafeZoom(Main.GameViewMatrix.Zoom.X);
		return size * .5f + (local - size * .5f) * zoom;
	}
	internal static void SetPointer(Vector2 screen)
	{
		screen = MobileJoystickInput.ClampCursor(screen);
		PlayerInput.SetZoom_Unscaled();
		Main.mouseX = (int)screen.X;
		Main.mouseY = (int)screen.Y;
		PlayerInput.CacheMousePositionForZoom();
		PlayerInput.SetZoom_World();
	}
	internal static bool HasChatTarget(Vector2 world)
	{
		foreach (NPC npc in Main.ActiveNPCs) {
			bool canChat = NPCLoader.CanChat(npc) ?? (npc.townNPC || npc.type is 105 or 106 or 123 or 354 or 376 or 579 or 453 or 589 or 685);
			if (!canChat) continue;
			Rectangle bounds = new((int)npc.Bottom.X - npc.frame.Width / 2, (int)npc.Bottom.Y - npc.frame.Height, npc.frame.Width, npc.frame.Height);
			NPCLoader.ModifyHoverBoundingBox(npc, ref bounds);
			if (bounds.Contains(world.ToPoint())) return true;
		}
		return false;
	}
	private static bool HasProjectileTarget(Vector2 world)
	{
		Player player = Main.LocalPlayer;
		Vector2 center = player.Center;
		foreach (Projectile projectile in Main.ActiveProjectiles)
			if (projectile.Hitbox.Contains(world.ToPoint()) && player.IsProjectileInteractibleAndInInteractionRange(projectile, ref center)) return true;
		return false;
	}
}
