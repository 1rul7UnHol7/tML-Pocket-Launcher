using System;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.Audio;
using Terraria.GameInput;
using Terraria.ID;

namespace MobileJoystick;

internal static partial class MobileJoystickInput
{
	private static void UpdateHotbarSelection(MobileJoystickConfig config)
	{
		var hotbar = MobileJoystickLayout.CreateHotbarLayout(config);
		Player player = Main.LocalPlayer;
		bool pressStillHeld = false;
		foreach (MobileTouchContact contact in Contacts) {
			if (contact.IsReleased || ButtonOwnsContact(contact.Id) || IsRadialContact(contact.Id) || IsGrappleContact(contact.Id) || IsInteractContact(contact.Id) || IsStickFinger(contact.Id)
				|| launcherGestures.ContainsKey(contact.Id) || MobileChatSystem.BlocksControl(contact.Position)
				|| ShowNpcControls && (npcHudContacts.Contains(contact.Id) || MobileNpcDialogSystem.OwnsContact(contact.Id) || MobileNpcDialogSystem.ContainsPoint(contact.Position))) continue;
			for (int i = 0; i < MobileHotbarLayout.SlotCount; i++) {
				Rectangle slot = hotbar.GetSlot(i);
				if (!slot.Contains(contact.Position.ToPoint())) continue;
				if (HasHeldOnlyMouseItem) {
					// Pre-select the post-suit hotbar slot without knocking HeldOnlyItem off slot 58.
					lastHotbarSlot = player.oldSelectItem = i;
					HasAnyControlTouch = true;
					break;
				}
				if (player.selectedItem != i || contact.State == TouchPhase.Pressed)
					MobileInventorySystem.CloseHotbarDetails();
				player.selectedItem = i;
				lastHotbarSlot = i;
				HasAnyControlTouch = true;
				Item item = player.inventory[i];
				if (contact.State == TouchPhase.Pressed) {
					hotbarPress = item.IsAir ? null : (contact.Id, i, item, contact.Position, Environment.TickCount64);
					pressStillHeld = hotbarPress.HasValue;
				}
				else if (hotbarPress is { } press && press.Finger == contact.Id && press.Slot == i
					&& ReferenceEquals(press.Item, item) && !item.IsAir) {
					float slop = Math.Max(4f, slot.Width * .16f);
					pressStillHeld = Vector2.DistanceSquared(press.Start, contact.Position) <= slop * slop;
					if (pressStillHeld && Environment.TickCount64 - press.Time >= HotbarInspectMilliseconds) {
						MobileInventorySystem.ShowHotbarDetails(i, slot);
						hotbarPress = null;
					}
				}
				break;
			}
		}
		if (!pressStillHeld || hotbarPress?.Slot != player.selectedItem) hotbarPress = null;
	}

	private static void UpdateRadialControls()
	{
		foreach (MobileTouchContact contact in Contacts) {
			if (radialsByContact.TryGetValue(contact.Id, out var radial)) {
				radialContactsThisFrame.Add(contact.Id);
				var button = radial.Button;
				if (!IsButtonAvailable(button)) {
					radialsByContact.Remove(contact.Id);
					continue;
				}
				var committed = radial.Update(contact, out int slot);
				if (committed == MobileControlAction.ModKeybind && button.RadialModKeybinds?.Count > slot)
					MobileModKeybinds.Hold(button.RadialModKeybinds[slot], button.CustomControl?.AdditionalKeys(slot));
				if (committed == MobileControlAction.KeyboardKey && button.RadialKeyboardKeys?.Count > slot)
					MobileKeyboardBindings.Hold(button.RadialKeyboardKeys[slot]);
				if (committed.HasValue) CurrentActions.Add(committed.Value);
				if (!radial.Active) radialsByContact.Remove(contact.Id);
				else if (button.Action == MobileControlAction.Zoom && radial.Selection.HasValue)
					CurrentActions.Add(radial.Selection.Value);
				continue;
			}

			if (contact.State != TouchPhase.Pressed || IsRadialContact(contact.Id) || IsGrappleContact(contact.Id) || IsInteractContact(contact.Id)
				|| contact.Id == joystickFingerId || contact.Id == attackFingerId
				|| PanelBlocksHudContact(contact)) continue;
			foreach (MobileControlButton button in Layout.Buttons) {
				if (button.Action is not (MobileControlAction.QuickPotions or MobileControlAction.Zoom or MobileControlAction.RadialMenu)
					|| !IsCapturedButton(contact.Id, button) || !IsButtonAvailable(button) || !button.Contains(contact.Position)) continue;
				radial = new MobileRadialControl();
				radial.Begin(button, contact);
				radialsByContact.Add(contact.Id, radial);
				radialContactsThisFrame.Add(contact.Id);
				break;
			}
		}
		// Missing contacts cancel silently. Dictionary.Remove preserves enumerators on .NET 10.
		foreach (int id in radialsByContact.Keys)
			if (!radialContactsThisFrame.Contains(id)) radialsByContact.Remove(id);
		if (radialContactsThisFrame.Count > 0) HasAnyControlTouch = true;
	}

	private static void UpdateButtonActions()
	{
		foreach (MobileTouchContact contact in Contacts) {
			// Held skill buttons must survive thumb drift, just like the item-use button.
			bool capturedUseButton = CanUseWorldItem && !Main.playerInventory && Main.LocalPlayer.talkNPC < 0
				&& buttonOwners.TryGetValue(contact.Id, out var owner) && (owner.Action is MobileControlAction.UseItem
					or MobileControlAction.SmartInteract or MobileControlAction.AutoSelect or MobileControlAction.SwapUseInteract
					|| owner.Action == MobileControlAction.ModKeybind && MobileModKeybinds.HoldableRadialKeys.Contains(owner.ModKeybind));
			if (contact.IsReleased || IsRadialContact(contact.Id) || IsGrappleContact(contact.Id) || IsInteractContact(contact.Id) || !capturedUseButton && PanelBlocksHudContact(contact)) {
				continue;
			}

			if (contact.Id == joystickFingerId || contact.Id == attackFingerId) {
				continue;
			}

			foreach (MobileControlButton button in Layout.Buttons) {
				if (button.Action is MobileControlAction.LauncherControl or MobileControlAction.Interact or MobileControlAction.QuickPotions or MobileControlAction.Zoom or MobileControlAction.RadialMenu or MobileControlAction.Unbound) continue;
				if (button.Action == MobileControlAction.Grapple) continue;
				// Closing the bag exposes this HUD button beneath the same contact.
				// A held or moved contact must not immediately open it again.
				if (button.Action is MobileControlAction.Inventory or MobileControlAction.Chat or MobileControlAction.Map or MobileControlAction.MapStyle
					or MobileControlAction.PerformanceDisplay or MobileControlAction.ToggleGameControls or MobileControlAction.EditCurrentPage
					or MobileControlAction.AimModeToggle or MobileControlAction.ToggleTouchpad
					&& contact.State != TouchPhase.Pressed) continue;
				if (!IsCapturedButton(contact.Id, button) || !IsButtonAvailable(button) || !capturedUseButton && !button.Contains(contact.Position)) {
					continue;
				}

				CurrentActions.Add(button.Action);
				// A new finger can press on the same frame that the previous finger lifts.
				if (contact.State == TouchPhase.Pressed && button.Action is MobileControlAction.UseItem
					or MobileControlAction.AimModeToggle or MobileControlAction.ToggleTouchpad)
					PressedActions.Add(button.Action);
				// Carry an already-held button into a dialogue opened by this input frame.
				if (!ShowNpcControls) npcHudContacts.Add(contact.Id);
				if (button.Action == MobileControlAction.ModKeybind) MobileModKeybinds.Hold(button.ModKeybind, button.CustomControl?.AdditionalModKeybinds);
				if (button.Action == MobileControlAction.KeyboardKey) MobileKeyboardBindings.Hold(button.KeyboardKey);
				HasAnyControlTouch = true;
			}
		}

		foreach (MobileControlAction action in CurrentActions) {
			if (!PreviousActions.Contains(action)) {
				PressedActions.Add(action);
			}
		}
		if (IsActionDown(MobileControlAction.AutoSelect)) MobileKeyboardBindings.Hold("LeftShift");
		if (WasActionPressed(MobileControlAction.SwapUseInteract)) UseInteractSwapped = !UseInteractSwapped;
	}

	private static int lastHotbarSlot = -1;

    internal static bool FreshPrimary => AttackJustPressed && AimAndUseMode || WasActionPressed(PrimaryButton)
        || WasActionPressed(MobileControlAction.SmartInteract) && MobileWorldInteraction.SmartUseLeft
        || WasActionPressed(MobileControlAction.MouseLeftAndRight);

    internal static void ApplyGameplayTriggers()
    {
        if (!MobileTouchInput.UsingTouch) {
            gameplayUseWasDown = false;
            return;
        }
        if (MobileJoystickConfig.Instance?.EnableMobileControls == true) {
            // Publish gameplay triggers for CopyInto. Only the scoped world callbacks
            // in MobileMouseButtons mirror weapon input into the engine mouse.
            bool use = CanUseWorldItem && (!MobileWorldInteraction.UsesRightTrigger || MobileWorldInteraction.ControlMouseChord)
                && (MobileWorldInteraction.DirectUseHeld || MobileInventorySystem.WorldLeftUseHeld || ItemUseControlHeld);
            if (use) {
                PlayerInput.Triggers.Current.MouseLeft = true;
                PlayerInput.Triggers.JustPressed.MouseLeft = !gameplayUseWasDown || FreshPrimary;
                PlayerInput.Triggers.JustReleased.MouseLeft = false;
            }
            else if (gameplayUseWasDown && !HasExternalUiTouch && !PlayerInput.Triggers.Current.MouseLeft) {
                PlayerInput.Triggers.JustReleased.MouseLeft = true;
            }
            gameplayUseWasDown = use;
        }
        else {
            gameplayUseWasDown = false;
        }
        if (!EnabledThisFrame || Main.mapFullscreen) return;
        // CopyInto and mod ProcessTriggers run before SetControls. Expose stick direction there too.
        if (!Main.drawingPlayerChat) {
            ApplyHeldTrigger("Left", JoystickVector.X < -.25f);
            ApplyHeldTrigger("Right", JoystickVector.X > .25f);
            ApplyHeldTrigger("Up", JoystickVector.Y < -.45f);
            ApplyHeldTrigger("Down", JoystickVector.Y > .45f);
        }
        if (MobileJoystickLayout.OverlayMapVisible) {
            ApplyHeldTrigger(nameof(TriggersSet.MapAlphaDown), IsActionDown(MobileControlAction.MapAlphaDown));
            ApplyHeldTrigger(nameof(TriggersSet.MapAlphaUp), IsActionDown(MobileControlAction.MapAlphaUp));
        }
        ApplyHeldTrigger(nameof(TriggersSet.SmartSelect), IsActionDown(MobileControlAction.AutoSelect));
        ApplyHeldTrigger("QuickHeal", IsActionDown(MobileControlAction.Heal));
        ApplyHeldTrigger("QuickMana", IsActionDown(MobileControlAction.Mana));
        ApplyHeldTrigger("QuickBuff", IsActionDown(MobileControlAction.Buff));
        bool mount = IsActionDown(MobileControlAction.Mount) || IsActionDown(MobileControlAction.QuickMount);
        PlayerInput.Triggers.Current.QuickMount |= mount;
        if (mount) {
            PlayerInput.Triggers.JustPressed.QuickMount = !PlayerInput.Triggers.Old.QuickMount;
            PlayerInput.Triggers.JustReleased.QuickMount = false;
        }
    }

    private static void ApplyHeldTrigger(string key, bool held)
    {
        if (!held) return;
        var triggers = PlayerInput.Triggers;
        triggers.Current.KeyStatus[key] = true;
        triggers.JustPressed.KeyStatus[key] = !triggers.Old.KeyStatus[key];
        triggers.JustReleased.KeyStatus[key] = false;
    }

	private static long nextWheelRepeat;
	private static int heldWheelDirection;

	internal static int SampleWheel(int direction, long now)
	{
		if (direction != heldWheelDirection) {
			heldWheelDirection = direction;
			nextWheelRepeat = now + 400;
			return direction;
		}
		if (direction == 0 || now < nextWheelRepeat) return 0;
		nextWheelRepeat = now + 100;
		return direction;
	}

	internal static void PressMapStyle() => ApplyHeldTrigger(nameof(TriggersSet.MapStyle), true);

	private static void ApplyImmediateActions()
	{
		Player player = Main.LocalPlayer;
		int direction = (IsActionDown(MobileControlAction.PreviousHotbarSlot) ? 1 : 0)
			- (IsActionDown(MobileControlAction.NextHotbarSlot) ? 1 : 0);
		if (direction != 0)
			MobileMouseButtons.PositionPointer(MobileTrackpad.Enabled ? MobileTrackpad.WheelPointer : MobileDirectPointer.WheelPointer);
		MobileMouseButtons.Scroll(SampleWheel(direction, Environment.TickCount64));
		if (WasActionPressed(MobileControlAction.ShowKeyboard)) MobileTextInputSystem.ShowKeyboard();
		if (WasActionPressed(MobileControlAction.KeyboardPanel)) InputDeviceHud.KeyboardOpen = !InputDeviceHud.KeyboardOpen;
		if (WasActionPressed(MobileControlAction.MousePanel)) InputDeviceHud.MouseOpen = !InputDeviceHud.MouseOpen;
		if (WasActionPressed(MobileControlAction.PerformanceDisplay)) {
			MobilePerformanceHud.Cycle();
			SoundEngine.PlaySound(SoundID.MenuTick);
		}

		if (WasActionPressed(MobileControlAction.Inventory)) {
			player.ToggleInv();
			if (Main.playerInventory && MobileInventorySystem.Enabled) MobileInventorySystem.OpenedFromControl();
		}

		if (WasActionPressed(MobileControlAction.MapStyle)) {
			PressMapStyle();
		}
		else if (WasActionPressed(MobileControlAction.MapAlphaCycle)) {
			if (Main.mapFullscreen) { Main.mapFullscreen = false; Main.mapStyle = 1; }
			else Main.mapStyle = (Main.mapStyle + 1) % 3;
			SoundEngine.PlaySound(SoundID.MenuTick);
		}
		else if (WasActionPressed(MobileControlAction.Map)) {
			if (Main.mapFullscreen) {
				Main.mapFullscreen = false;
				SoundEngine.PlaySound(SoundID.MenuClose);
			}
			else {
				MobileChatSystem.Hide();
				player.TryOpeningFullscreenMap();
			}
		}

		if (WasActionPressed(MobileControlAction.Settings)) {
			IngameOptions.Open();
		}

		if (WasActionPressed(MobileControlAction.ToggleGameControls)) {
			MobileJoystickConfig.Instance.HideGameControls = !MobileJoystickConfig.Instance.HideGameControls;
			if (MobileJoystickConfig.Instance.HideGameControls) {
				MoveKnobOffset = JoystickVector = AttackKnobOffset = Vector2.Zero;
				AttackHeld = AttackJustPressed = false;
				MobileWorldInteraction.Reset();
				ResetTouchAim();
			}
			ShowStatusText(MobileSettingsCatalog.Text(MobileJoystickConfig.Instance.HideGameControls ? "GameControlsHidden" : "GameControlsShown"));
			SoundEngine.PlaySound(SoundID.MenuTick);
		}

		if (WasActionPressed(MobileControlAction.ToggleTouchpad)) {
			ToggleTouchpad();
			SoundEngine.PlaySound(SoundID.MenuTick);
		}

		bool cycleAim = WasActionPressed(MobileControlAction.AimModeToggle);
		bool toggleSmart = WasActionPressed(MobileControlAction.SmartCursor);
		if (cycleAim || toggleSmart) {
			if (cycleAim) CycleAimMode();
			if (toggleSmart) ToggleSmartCursor();
			SaveAimPreferences();
			SoundEngine.PlaySound(SoundID.MenuTick);
		}

		if (WasActionPressed(MobileControlAction.TargetLockToggle)) {
			TargetLockEnabled = !TargetLockEnabled;
			if (!TargetLockEnabled) MobileTargetLock.Release();
			ShowStatusText(MobileSettingsCatalog.Text(TargetLockEnabled ? "TargetLockEnabled" : "TargetLockDisabled"));

			SoundEngine.PlaySound(SoundID.MenuTick);
		}

		if (WasActionPressed(MobileControlAction.Chat)) {
			MobileChatSystem.Toggle();
		}

		if (WasActionPressed(MobileControlAction.CycleUseProfile)) CycleTargetLockPriority();
		if (WasActionPressed(MobileControlAction.Loadout1)) player.TrySwitchingLoadout(0);
		if (WasActionPressed(MobileControlAction.Loadout2)) player.TrySwitchingLoadout(1);
		if (WasActionPressed(MobileControlAction.Loadout3)) player.TrySwitchingLoadout(2);
		if (WasActionPressed(MobileControlAction.SwitchLoadout)) player.TrySwitchingLoadout((player.CurrentLoadoutIndex + 1) % player.Loadouts.Length);
	}

	internal static bool AimStatus { get; private set; }

	private static void ShowStatusText(string text, bool aim = false)
	{
		StatusText = text;
		AimStatus = aim;
		statusTextTime = aim ? 60 : StatusTextFrames;
	}

	private static void CycleTargetLockPriority()
	{
		var config = MobileJoystickConfig.Instance;
		var previous = config.TargetLockPriority;
		config.TargetLockPriority = previous == MobileTargetLockPriority.Nearest ? MobileTargetLockPriority.NearCursor : MobileTargetLockPriority.Nearest;
		try { config.SaveFromMobileMenu(); }
		catch (Exception error) when (error is System.IO.IOException or UnauthorizedAccessException) {
			config.TargetLockPriority = previous;
			MobileControlsSession.Logger.Warn("Unable to save target lock priority", error);
			ShowStatusText(MobileSettingsCatalog.Text("UnableToSaveSettings"));
			return;
		}
		ShowStatusText(MobileSettingsCatalog.Text(config.TargetLockPriority == MobileTargetLockPriority.Nearest ? "NearestTarget" : "TargetNearCursor"));
	}

	internal static void CycleAimMode()
	{
		var config = MobileJoystickConfig.Instance;
		var next = aimStickMode switch {
			AimStickMode.AimAndUse => AimStickMode.AimOnly,
			AimStickMode.AimOnly when config.IncludeRightClickInAimCycle => AimStickMode.RightClick,
			_ => AimStickMode.AimAndUse
		};
		if (next == AimStickMode.AimOnly) {
			// Switching modes during a short preview must not commit it as the resting cross.
			if (!DirectionalCursor && !MoveStickAiming && (DrawnCursor ?? (HasTouchAimPosition ? TouchAimPosition : null)) is { } cursor) {
				parkedCursor = cursor;
				parkedStickOffset = AimStickHeld && LimitStickRange ? StickRange(SmartCursorEnabled).Offset(cursor) : null;
			}
			parkedCursor ??= MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter);
		}
		config.AimModes[AimKey(config, aimCategory)] = next;
		SyncAimMode(config, aimCategory);
		AttackHeld = AttackJustPressed = false;
		if (KeepPrecisionAim) KeepAimOnlyCursorParked();
		ShowStatusText(AimModeLabel, aim: true);
	}

	public static Item GetPriorityRightClickOrHeldItem()
	{
		if (Main.myPlayer < 0 || Main.myPlayer >= Main.maxPlayers) {
			return null;
		}

		Player player = Main.LocalPlayer;
		return player.HeldItem;
	}

	public static Item GetHeldItem()
	{
		if (Main.myPlayer < 0 || Main.myPlayer >= Main.maxPlayers) {
			return null;
		}

		return Main.LocalPlayer.HeldItem;
	}

}
