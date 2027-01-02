using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.Audio;
using Terraria.GameInput;
using Terraria.ID;

namespace MobileJoystick;

internal static partial class MobileJoystickInput
{
	internal static bool UseInteractSwapped { get; private set; }
	internal static MobileControlAction PrimaryButton => UseInteractSwapped ? MobileControlAction.Interact : MobileControlAction.UseItem;
	internal static MobileControlAction SecondaryButton => UseInteractSwapped ? MobileControlAction.UseItem : MobileControlAction.Interact;
	private const int StatusTextFrames = 150;
	private const int HotbarInspectMilliseconds = 400;
	private static (int Finger, int Slot, Item Item, Vector2 Start, long Time)? hotbarPress;

	private static readonly List<MobileTouchContact> Contacts = new();
	private static readonly HashSet<int> touchFingerIds = new();
	private static readonly HashSet<int> currentTouchFingerIds = new();
	private static readonly HashSet<MobileControlAction> CurrentActions = new();
	private static readonly HashSet<MobileControlAction> PreviousActions = new();
	private static readonly HashSet<int> npcHudContacts = new();
	private static readonly Dictionary<int, MobileControlButton> buttonOwners = new();

	internal static bool HasExternalUiTouch => MobileDirectPointer.InterfaceActive || TouchpadRight;
	private static readonly HashSet<MobileControlAction> PressedActions = new();

	private static int joystickFingerId = int.MinValue;
	private static int attackFingerId = int.MinValue;
	internal static bool IsStickFinger(int id) => id == joystickFingerId || id == attackFingerId;
	private static MobileControlStick activeMoveStick, activeAimStick;
	internal static MobileControlStick MoveStick => activeMoveStick.Radius > 0 ? activeMoveStick : new(null, MobileJoystickRole.Move, Layout.JoystickCenter, Layout.JoystickRadius);
	internal static MobileControlStick AimStick => activeAimStick.Radius > 0 ? activeAimStick : new(null, MobileJoystickRole.Aim, Layout.AttackCenter, Layout.AttackRadius);
	internal static bool IsMoveStickActive(MobileControlStick stick) => joystickFingerId != int.MinValue && activeMoveStick == stick;
	internal static bool IsAimStickActive(MobileControlStick stick) => attackFingerId != int.MinValue && activeAimStick == stick;
	private static Vector2 touchAimPosition;
	private static Vector2? previousAimOrigin;
	private static bool hasTouchAimPosition;
	private static int statusTextTime;
	private static bool gameplayUseWasDown;
	private static readonly Dictionary<int, MobileRadialControl> radialsByContact = new();
	// Keep released contacts reserved until all input handlers have finished this frame.
	private static readonly HashSet<int> radialContactsThisFrame = new();
	internal static Dictionary<int, MobileRadialControl>.ValueCollection ActiveRadials => radialsByContact.Values;
	private static bool IsRadialContact(int id) => radialsByContact.ContainsKey(id) || radialContactsThisFrame.Contains(id);

	public static MobileControlLayout Layout { get; private set; }

	public static Vector2 JoystickVector { get; private set; }
	internal static Vector2 MoveKnobOffset { get; private set; }
	internal static bool StickAiming => !ControlsHidden && AimStickHeld;

	public static bool AttackHeld { get; private set; }
	internal static bool AttackJustPressed { get; private set; }
	internal static bool SmartCursorToolUseHeld => AttackHeld && AimAndUseMode && SmartCursorEnabled && !MobileWorldInteraction.UsesRightTrigger
		&& Main.LocalPlayer.HeldItem is { IsAir: false } item && IsGridTool(item);

	// Resolve every sample from the live fingers, independent of their press order.
	// A parked cross is a fallback, never a reason to block a new directional drag.
	private static bool MainStickActive => StickAiming || launcherCursorActive;
	private static bool DirectAimActive => TouchpadPointer.HasValue || MainStickActive || MobileWorldInteraction.ScreenAimActive;
	// Movement borrows the cursor only while steering. It never owns a trigger
	// or changes the precision cursor that should return when movement stops.
	internal static bool MoveStickAiming => JoystickVector != Vector2.Zero && MobileJoystickConfig.Instance?.MoveStickAim == true
		&& !DirectAimActive && !Grapple.Dragging && !HasInteractDirection
		&& !ControlsHidden && CanUseWorldItem && !Main.playerInventory && Main.LocalPlayer.talkNPC < 0
		&& !MobileWorldInteraction.OwnsWorldPress && !MobileTrackpad.Enabled && !MobileTouchInput.UsingKeyboardMouse
		&& !(InputDeviceHud.MouseVisible && InputDeviceHud.CapturedThisSample)
		&& !HasExternalUiTouch && !MobileExternalUiSystem.BlocksWorldClickThrough && MobileTargetLock.ActiveTarget == null;
	private static bool MainAimActive => DirectAimActive || MoveStickAiming;
	private static Vector2 MainAimPosition => TouchpadPointer ?? (MainStickActive ? StickAimPosition
		: MobileWorldInteraction.ScreenAimActive ? MobileWorldInteraction.ScreenAimPosition : MoveStickAimPosition());
	internal static bool InteractOwnsCursor => !MainAimActive && InteractDragging;
	internal static bool GrappleOwnsCursor => !MainAimActive && !InteractHeld && Grapple.Dragging && Grapple.Direction != Vector2.Zero;
	internal static bool DirectionalCursor => InteractOwnsCursor || GrappleOwnsCursor;
	internal static Vector2 DirectionalPosition => InteractOwnsCursor ? InteractAimPosition : GrappleCursor;
	public static Vector2 TouchAimPosition => MainAimActive ? MainAimPosition
		: HasInteractAim ? InteractAimPosition : GrappleOwnsCursor ? GrappleCursor
		: MobileTrackpad.Enabled && !AimStickHeld ? MobileTrackpad.ScreenPosition : StickAimPosition;
	private static bool UseParkedAim => AimOnlyWorld || KeepPrecisionAim && !StickAiming && !launcherCursorActive
		|| MobileInventorySystem.AimOnlyWorldTouch && !AimStickHeld;
	private static bool ReturningSmartCursor => SmartCursorEnabled && !AimStickHeld && smartStickOffset != Vector2.Zero
		&& !Main.playerInventory && CanUseWorldItem && !ControlsHidden && !launcherCursorActive && !MobileWorldInteraction.ScreenAimActive;
	private static Vector2 StickAimPosition => ReturningSmartCursor ? SmartStickPosition : UseParkedAim ? AimOnlyCursor
		: AimStickHeld && LimitStickRange && activeStickOffset is { } offset ? StickRange(SmartCursorEnabled).Screen(offset)
		: ClampItemCursor(BaseTouchAimPosition);
	// Keep the marker animated while world readers get the current attack direction.
	private static MobileWeaponAim weaponAim;
	private static Vector2? weaponOffset;
	internal static Vector2? WeaponPointer {
		get {
			if (weaponOffset is not { } offset) return null;
			Vector2 point = MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter) + offset * Main.GameViewMatrix.Zoom.X;
			return LimitStickRange ? StickRange(SmartCursorEnabled).Clamp(point) : ClampItemCursor(point);
		}
	}
	private static Vector2 BaseTouchAimPosition => touchAimPosition
		+ (previousAimOrigin.HasValue ? MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter) - previousAimOrigin.Value : Vector2.Zero);

	public static bool HasTouchAimPosition => MainAimActive || GrappleOwnsCursor || UseParkedAim || HasInteractAim || hasTouchAimPosition || ReturningSmartCursor;
	internal static bool HasExplicitTouchAim => MainAimActive || GrappleOwnsCursor || HasInteractAim;

	// Direct input takes priority over the return animation and parked marker.
	internal static Vector2? WorldMarker {
		get {
			if (MainAimActive) return MainAimPosition;
			if (DirectionalCursor) return DirectionalPosition;
			if (SmartCursorEnabled && MarkerOpacity <= 0f) return null;
			if (ReturningSmartCursor) return SmartStickPosition;
			return AimOnlyWorld || KeepPrecisionAim ? AimOnlyCursor : null;
		}
	}

	internal static bool HasButtonAimContact => interactContactThisFrame != int.MinValue || grappleContactThisFrame != int.MinValue
		|| IsActionDown(MobileControlAction.UseItem) || IsActionDown(MobileControlAction.SmartInteract);
	internal static bool ShowTouchCrosshair => MainAimActive || DirectionalCursor || ReturningSmartCursor;

	public static bool HasAnyControlTouch { get; private set; }
	internal static bool TemporarilyHidden { get; set; }
	internal static bool SuppressControls => !MobileMenuSystem.DrawingEditorHud && (TemporarilyHidden
		|| Main.playerInventory && MobileJoystickConfig.Instance?.PanelPriority == MobilePanelPriority.HideInInventory);
	internal static bool ControlsHidden => SuppressControls || MobileJoystickConfig.Instance?.HideGameControls == true;
	// UI visibility is independent of which input source is allowed to synthesize actions.
	internal static bool AutoHiddenForKeyboardMouse => MobileTouchInput.UsingKeyboardMouse
		&& MobileJoystickConfig.Instance?.AutoHideControlsForKeyboardMouse == true
		&& !MobileMenuSystem.DrawingEditorHud;

	internal static bool UseNativeInterface => PreferNativeInterface(PlayerInput.UsingGamepad,
		MobileTouchInput.UsingKeyboardMouse, MobileJoystickConfig.Instance?.AutoHideControlsForKeyboardMouse == true)
		&& !MobileTitleEditor.Active && !(Main.ingameOptionsWindow && MobileMenuSystem.DrawingEditorScene);

	internal static bool PreferNativeInterface(bool gamepad, bool keyboardMouse, bool autoHide) =>
		gamepad || keyboardMouse && autoHide;

	public static bool EnabledThisFrame { get; private set; }

	public static bool AimAndUseMode => aimStickMode == AimStickMode.AimAndUse;
	public static bool AimOnlyMode => aimStickMode == AimStickMode.AimOnly;
	internal static bool AimRightClickMode => aimStickMode == AimStickMode.RightClick;
	internal static bool AimRightClickHeld => AttackHeld && AimRightClickMode;
	internal static string AimModeLabel => MobileSettingsCatalog.Text(AimOnlyMode ? "AimOnly" : AimRightClickMode ? "MouseRightClick" : "AimAndUse");

	public static bool TargetLockEnabled { get; private set; }

	public static string StatusText { get; private set; } = string.Empty;

	public static float StatusTextOpacity => MathHelper.Clamp(statusTextTime / 30f, 0f, 1f);

	public static Vector2 AttackKnobOffset { get; private set; }

	public static IReadOnlyCollection<MobileControlAction> ActiveActions => CurrentActions;

	public static IReadOnlyList<MobileTouchContact> ActiveContacts => Contacts;

	public static bool IsActionDown(MobileControlAction action) => CurrentActions.Contains(action);
	internal static bool ItemUseControlHeld => MobileWorldInteraction.LeftControlHeld;
	internal static bool HasHeldOnlyMouseItem => !Main.mouseItem.IsAir
		&& !Main.playerInventory
		&& Main.myPlayer >= 0 && Main.myPlayer < Main.maxPlayers
		&& Main.LocalPlayer is { selectedItem: 58 } p
		&& p.inventory[58] is { IsAir: false } slot58
		&& slot58.type == Main.mouseItem.type
		&& Main.mouseItem.ModItem != null;
	internal static bool MouseItemBlocksWorld => !Main.mouseItem.IsAir && !HasHeldOnlyMouseItem;
	internal static bool CanUseWorldItem => EnabledThisFrame && !HasExternalUiTouch && !Main.mapFullscreen && !Main.ingameOptionsWindow
		&& !Main.inFancyUI && (!Main.drawingPlayerChat || MobileChatSystem.IsOpen)
		&& (!ShowNpcControls || !MouseItemBlocksWorld)
		&& (Main.playerInventory ? (InventoryGameplayControls || ShowNpcControls) && MobileInventorySystem.AllowsWorldItem : !MouseItemBlocksWorld);

	public static bool WasActionPressed(MobileControlAction action) => PressedActions.Contains(action);

	public static bool IsFingerOnJoystick(int fingerId) => joystickFingerId == fingerId;

	public static bool IsFingerOnAttack(int fingerId) => attackFingerId == fingerId;

	public static void Reset()
	{
		TouchpadHidden = false;
		InputDeviceHud.KeyboardOpen = InputDeviceHud.MouseOpen = false;
		ResetLauncherControls();
		hotbarPress = null;
		parkedCursor = null;
		parkedStickOffset = null;
		gameplayUseWasDown = false;
		lastHotbarSlot = -1;
		heldWheelDirection = 0;
		MobileMouseButtons.Reset();
		MobileDashInput.Reset();
		MobileWorldInteraction.Reset();
		ResetInteractAim();
		MobileModKeybinds.Reset();
		MobileKeyboardBindings.Reset();
		ResetMapInteraction();
		Grapple.Reset();
		pendingGrappleDirection = null;
		grappleContactThisFrame = int.MinValue;
		radialsByContact.Clear();
		radialContactsThisFrame.Clear();
		Contacts.Clear();
		touchFingerIds.Clear();
		currentTouchFingerIds.Clear();
		CurrentActions.Clear();
		PreviousActions.Clear();
		buttonOwners.Clear();
		npcHudContacts.Clear();
		PressedActions.Clear();
		joystickFingerId = attackFingerId = int.MinValue;
		activeMoveStick = activeAimStick = default;
		MoveKnobOffset = JoystickVector = AttackKnobOffset = Vector2.Zero;
		AttackHeld = AttackJustPressed = HasAnyControlTouch = EnabledThisFrame = false;
		TargetLockEnabled = false;
		aimCategory = MobileAimCategory.None;
		SmartCursorEnabled = false;
		aimStickMode = AimStickMode.AimAndUse;
		UseInteractSwapped = false;
		StatusText = string.Empty;
		AimStatus = false;
		statusTextTime = 0;
		ResetTouchAim();
		MobileTargetLock.Reset();
	}

	public static void Update()
	{
		bool previousAttackHeld = AttackHeld;
		bool previousRightHeld = AimRightClickHeld;
		var previousCategory = aimCategory;
		int previousAttackFinger = attackFingerId;
		AttackJustPressed = false;
		if (statusTextTime > 0) {
			statusTextTime--;
		}

		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		EnabledThisFrame = ShouldUseControls(config);
		MobileModKeybinds.BeginFrame();
		MobileKeyboardBindings.BeginFrame();
		PreviousActions.Clear();
		foreach (MobileControlAction action in CurrentActions) {
			PreviousActions.Add(action);
		}

		CurrentActions.Clear();
		PressedActions.Clear();
		Contacts.Clear();
		MoveKnobOffset = JoystickVector = Vector2.Zero;
		AttackHeld = false;
		AttackKnobOffset = Vector2.Zero;
		HasAnyControlTouch = false;
		radialContactsThisFrame.Clear();

		if (!EnabledThisFrame || !MobileTouchInput.UsingTouch) {
			// Auto-hide can be disabled. Keep the layout drawable without running its gestures or toggles.
			if (EnabledThisFrame) Layout = CreateLayout(config);
			MobileResourceLayoutSystem.ResetBuffTouch();
			MobileControlsSession.Get<MobileMinimapSystem>().ResetButtonTouch();
			buttonOwners.Clear();
			heldWheelDirection = 0;
			hotbarPress = null;
			npcHudContacts.Clear();
			ResetLauncherControls();
			ResetMapInteraction();
			ResetInteractAim();
			Grapple.Reset();
			pendingGrappleDirection = null;
			grappleContactThisFrame = int.MinValue;
			radialsByContact.Clear();
			if (MobileTouchInput.UsingTouch && Main.hasFocus && config?.EnableMobileControls == true && (MobileInventorySystem.Active || MobileChatSystem.Enabled && (MobileChatSystem.IsOpen || Main.drawingPlayerChat)) && !Main.gameMenu && !Main.dedServ && !Main.ingameOptionsWindow && !Main.inFancyUI)
				ReadTouchContacts();
			MobileChatSystem.UpdateInput();
			joystickFingerId = attackFingerId = int.MinValue;
			activeMoveStick = activeAimStick = default;
			ResetTouchAim();
			return;
		}

		Layout = CreateLayout(config);
		if (Main.myPlayer >= 0 && Main.myPlayer < Main.maxPlayers) {
			Player local = Main.LocalPlayer;
			if ((uint)local.selectedItem < 50) lastHotbarSlot = local.selectedItem;
			else if (HasHeldOnlyMouseItem && (uint)lastHotbarSlot < 50) local.oldSelectItem = lastHotbarSlot;
		}
		ReadTouchContacts();
		if (config.IsRalMode) {
			CaptureButtons();
			npcHudContacts.Clear();
			PrepareLauncherControls();
			UpdateLauncherControls();
			UpdateRadialControls();
			UpdateGrappleControl();
			UpdateInteractAim();
			UpdateFingerAssignments();
			weaponOffset = null;
			if (AimStickHeld && attackFingerId != previousAttackFinger) weaponAim = default;
			UpdateAnalogControls();
			AttackJustPressed = AttackHeld && (!previousAttackHeld || attackFingerId != previousAttackFinger);
			UpdateButtonActions();
			JoinWeaponButtons();
			if (IsActionDown(MobileControlAction.UseItem) || IsActionDown(MobileControlAction.MouseLeftAndRight) || AttackHeld)
				LauncherMouseLeft = true;
			if (IsActionDown(MobileControlAction.Interact) || IsActionDown(MobileControlAction.MouseLeftAndRight))
				LauncherMouseRight = true;
			if (!AimStickHeld) ReleaseStickMotion(previousAttackFinger != int.MinValue);
			hotbarPress = null;
			ApplyImmediateActions();
			weaponAim = default;
			UpdateHeldZoom();
			return;
		}
		bool buffTouch = MobileResourceLayoutSystem.ReadBuffTouches(Contacts);
		CaptureButtons();
		var player = Main.LocalPlayer;
		SyncAimMode(config, MobileAimCategories.ForPlayer(player));
		PrepareLauncherControls();
		bool minimapTouch = MobileControlsSession.Get<MobileMinimapSystem>().ReadButtonTouches(Contacts);
		if (MobileInventorySystem.ReadHotbarDetailsContacts(Contacts) || buffTouch || minimapTouch) {
			HasAnyControlTouch = true;
			MobileMouseButtons.SuppressWorldLeft();
		}
		if (ShowNpcControls) {
			npcHudContacts.RemoveWhere(id => !Contacts.Exists(contact => contact.Id == id));
			foreach (var contact in Contacts) {
				if (contact.State == TouchPhase.Pressed) npcHudContacts.Remove(contact.Id);
				if (MobileInventorySystem.OwnsContact(contact.Id) || MobileNpcDialogSystem.OwnsContact(contact.Id)) {
					npcHudContacts.Remove(contact.Id);
					continue;
				}
				if ((contact.State == TouchPhase.Pressed && HitsHudControl(contact.Position, Layout)) || IsStickFinger(contact.Id)
					|| launcherGestures.ContainsKey(contact.Id) || IsRadialContact(contact.Id) || IsInteractContact(contact.Id) || IsGrappleContact(contact.Id))
					npcHudContacts.Add(contact.Id);
			}
		}
		else npcHudContacts.Clear();
		MobileChatSystem.UpdateInput();
		Contacts.RemoveAll(contact => MobileChatSystem.OwnsContact(contact.Id));
		if (UpdateScreenPinch(config)) {
			HasAnyControlTouch = true;
			MobileMouseButtons.SuppressWorldLeft();
		}
		UpdateLauncherControls();
		UpdateRadialControls();
		UpdateGrappleControl();
		UpdateInteractAim();
		UpdateFingerAssignments();
		if (HotbarVisible) {
			int slot = player.selectedItem;
			UpdateHotbarSelection(config);
			if (slot != player.selectedItem) SyncAimMode(config, MobileAimCategories.ForPlayer(player));
		} else hotbarPress = null;
		weaponOffset = null;
		if (AimStickHeld && attackFingerId != previousAttackFinger) weaponAim = default;
		UpdateAnalogControls();
		// Keep a started right-stick attack through a reversal across the player.
		if (previousRightHeld && previousCategory == aimCategory && AimRightClickMode && AimStickHeld && attackFingerId == previousAttackFinger
			&& FullWeaponCursor && CanUseWorldItem) AttackHeld = true;
		AttackJustPressed = AttackHeld && (!previousAttackHeld || attackFingerId != previousAttackFinger || previousCategory != aimCategory);
		UpdateButtonActions();
		JoinWeaponButtons();
		if (!AimStickHeld) ReleaseStickMotion(previousAttackFinger != int.MinValue);
		ApplyImmediateActions();
		if (!CanUseWorldItem || AimOnlyMode || AimStickHeld && !AttackHeld || ControlsHidden || Main.playerInventory || Main.LocalPlayer.talkNPC >= 0
			|| MobileTouchInput.UsingKeyboardMouse || HasExternalUiTouch || launcherCursorActive || TargetLockEnabled && MobileTargetLock.ActiveTarget != null
			|| !AimStickHeld && (HasButtonAimContact || DirectionalCursor || MoveStickAiming || MobileTrackpad.Enabled))
			weaponAim = default;
		else weaponOffset = weaponAim.Take(Main.LocalPlayer.HeldItem.type, AttackHeld);
		ResolveInteractTap();
		// Cache the logical aim before native world/UI zoom contexts restore the
		// input. A HUD contact's raw screen position is never the world aim.
		if (!MobileDirectPointer.HasContact && ((!MobileTrackpad.Enabled && (HasAnyControlTouch || hasTouchAimPosition && Contacts.Count == 0 && MobileTouchInput.UsingTouch))
			|| MobileTrackpad.Enabled && (AttackHeld || HasExplicitTouchAim))
			&& !Main.playerInventory && !Main.mapFullscreen && Main.LocalPlayer.talkNPC < 0
			&& !MobileExternalUiSystem.BlocksInventory(new Vector2(Main.mouseX, Main.mouseY))) {
			if (!IsActionDown(MobileControlAction.PreviousHotbarSlot) && !IsActionDown(MobileControlAction.NextHotbarSlot))
				MobileJoystickPlayer.ApplyTouchAim();
			// World use is reconciled from its own contact in UpdateInput, after
			// this control pass. Never preserve the movement finger's mouse hold.
			MobileMouseButtons.SuppressWorldLeft();
		}
		UpdateHeldZoom();
		UpdateFullscreenMapGesture(Stopwatch.GetTimestamp());

		if (HasAnyControlTouch && !TouchpadLeft && Main.myPlayer >= 0 && Main.myPlayer < Main.maxPlayers) {
			Main.LocalPlayer.mouseInterface = true;
		}
	}
	[DllImport("main", EntryPoint = "tml_pocket_bridge_sync_virtual_mouse")]
	private static extern int SyncVirtualMouse(int current);
	[DllImport("main", EntryPoint = "tml_pocket_bridge_publish_virtual_mouse")]
	private static extern void PublishVirtualMouse(int enabled);
	private static bool hasVirtualMouseBridge = true;

	internal static void PollVirtualMouseRequest()
	{
		if (!hasVirtualMouseBridge || MobileJoystickConfig.Instance is not { } config) return;
		int request;
		try { request = SyncVirtualMouse(config.ShowMouseCursor ? 1 : 0); }
		catch (Exception error) when (error is DllNotFoundException or EntryPointNotFoundException) {
			hasVirtualMouseBridge = false;
			return;
		}
		if (request < 0) return;
		SetPointerMode(request != 0);
		PublishVirtualMouse(MobileJoystickConfig.Instance.ShowMouseCursor ? 1 : 0);
	}

	private static void SetPointerMode(bool enabled)
	{
		var config = MobileJoystickConfig.Instance;
		bool wasTrackpad = config.ShowMouseCursor;
		if (wasTrackpad == enabled) return;
		config.ShowMouseCursor = enabled;
		try { config.SaveFromMobileMenu(); }
		catch (Exception error) when (error is System.IO.IOException or UnauthorizedAccessException) {
			config.ShowMouseCursor = wasTrackpad;
			MobileControlsSession.Logger.Warn("Unable to save pointer mode", error);
			ShowStatusText(MobileSettingsCatalog.Text("UnableToSaveSettings"));
			return;
		}
		if (wasTrackpad) MobileTrackpad.SuppressDirectPointerUntilRelease();
		Main.mouseLeft = PlayerInput.Triggers.Current.MouseLeft = PlayerInput.Triggers.JustPressed.MouseLeft = false;
		ShowStatusText(MobileSettingsCatalog.Text(wasTrackpad ? "DirectTouchMode" : "TrackpadMode"));
		SoundEngine.PlaySound(SoundID.MenuTick);
	}

}
