using System;
using System.Collections.Generic;
using System.Linq;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input.Touch;
using Newtonsoft.Json.Linq;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

internal static partial class MobileJoystickInput
{
	internal sealed class LauncherGesture
	{
		internal string ControlId;
		internal Vector2 Offset;
		internal MobileModKeybinds.RadialHold RadialHold;
		internal int Sector = -1;
		internal double Started;
	}
	private static double LauncherTime => System.Diagnostics.Stopwatch.GetTimestamp() / (double)System.Diagnostics.Stopwatch.Frequency;
	private static bool launcherCursorActive;
	private static readonly LayoutTouchpadGesture touchpad = new();
	private static readonly List<MobileTouchContact> padContacts = new(2);
	private static string touchpadId;
	internal static bool TouchpadActive => padContacts.Count != 0;
	internal static bool TouchpadLeft { get; private set; }
	internal static Vector2? TouchpadPointer { get; private set; }
	internal static bool LauncherMouseLeft { get; private set; }
	internal static bool LauncherMouseRight { get; private set; }
	internal static Vector2? RalMouseCursor { get; private set; }
	internal static bool RalMouseLeftDown { get; private set; }
	private static readonly Dictionary<int, LauncherGesture> launcherGestures = new();
	private static readonly HashSet<string> launcherToggles = new(StringComparer.Ordinal);
	private static readonly HashSet<string> launcherHeld = new(StringComparer.Ordinal);
	private static readonly HashSet<string> launcherTriggers = new(StringComparer.Ordinal);
	private static readonly HashSet<string> previousLauncherTriggers = new(StringComparer.Ordinal);
	private static readonly Dictionary<string, MobileControlButton> launcherButtonScratch = new(StringComparer.Ordinal);
	private static readonly List<MobileControlButton> launcherButtonOrderScratch = new();
	private static readonly List<int> staleGestureIdsScratch = new();
	private static readonly List<string> staleToggleIdsScratch = new();
	private static readonly HashSet<int> consumedLauncherContactsScratch = new();
	internal static bool LauncherHeld(string id) => id != null && launcherHeld.Contains(id);
	internal static bool LauncherToggled(string id) => id != null && launcherToggles.Contains(id);
	internal static LauncherGesture LauncherState(string id)
	{
		if (launcherGestures.Count == 0) return null;
		foreach (LauncherGesture state in launcherGestures.Values)
			if (state.ControlId == id) return state;
		return null;
	}
	private static void ResetLauncherControls()
	{
		ResetTouchpad();
		launcherGestures.Clear();
		launcherToggles.Clear();
		launcherHeld.Clear();
		launcherTriggers.Clear();
		previousLauncherTriggers.Clear();
		launcherCursorActive = false;
		LauncherMouseLeft = false;
		LauncherMouseRight = false;
		RalMouseCursor = null;
		RalMouseLeftDown = false;
	}

	private static void UpdateLauncherControls()
	{
		padContacts.Clear();
		TouchpadLeft = false;
		LauncherMouseLeft = false;
		LauncherMouseRight = false;
		RalMouseCursor = null;
		RalMouseLeftDown = false;
		launcherHeld.Clear();
		previousLauncherTriggers.Clear();
		if (launcherTriggers.Count > 0) {
			previousLauncherTriggers.UnionWith(launcherTriggers);
			launcherTriggers.Clear();
		}
		launcherCursorActive = false;

		launcherButtonScratch.Clear();
		launcherButtonOrderScratch.Clear();
		foreach (MobileControlButton button in Layout.Buttons) {
			if (button.Action == MobileControlAction.LauncherControl && button.Launcher != null && IsButtonAvailable(button)) {
				launcherButtonScratch[button.Id] = button;
				launcherButtonOrderScratch.Add(button);
			}
		}

		if (launcherButtonScratch.Count == 0) {
			ResetTouchpad();
			if (launcherGestures.Count > 0) launcherGestures.Clear();
			if (launcherToggles.Count > 0) launcherToggles.Clear();
			return;
		}

		if (launcherGestures.Count > 0) {
			staleGestureIdsScratch.Clear();
			foreach (var pair in launcherGestures) {
				if (!launcherButtonScratch.ContainsKey(pair.Value.ControlId) || !HasContactId(pair.Key))
					staleGestureIdsScratch.Add(pair.Key);
			}
			for (int i = 0; i < staleGestureIdsScratch.Count; i++) launcherGestures.Remove(staleGestureIdsScratch[i]);
		}

		if (launcherToggles.Count > 0) {
			staleToggleIdsScratch.Clear();
			foreach (string id in launcherToggles)
				if (!launcherButtonScratch.ContainsKey(id)) staleToggleIdsScratch.Add(id);
			for (int i = 0; i < staleToggleIdsScratch.Count; i++) launcherToggles.Remove(staleToggleIdsScratch[i]);
		}

		consumedLauncherContactsScratch.Clear();
		for (int c = 0; c < Contacts.Count; c++) {
			MobileTouchContact contact = Contacts[c];
			// The pad consumes every captured contact, including both scroll
			// fingers and releases outside its bounds. Other controls stay single-owner.
			if (buttonOwners.TryGetValue(contact.Id, out var owner) && owner.Launcher?.Type == "touchpad"
				&& launcherButtonScratch.ContainsKey(owner.Id)) {
				consumedLauncherContactsScratch.Add(contact.Id);
				HasAnyControlTouch = true;
				if (!contact.IsReleased) launcherHeld.Add(owner.Id);
				if (padContacts.Count == 0 && owner.Id != touchpadId) {
					touchpad.Reset();
					touchpadId = owner.Id;
				}
				if (owner.Id == touchpadId) padContacts.Add(contact);
				continue;
			}
			bool began = false;
			if (!launcherGestures.TryGetValue(contact.Id, out LauncherGesture state)) {
				if (contact.State != TouchLocationState.Pressed || PanelBlocksHudContact(contact)) continue;
				// Last painted control has priority.
				MobileControlButton? hit = null;
				for (int i = launcherButtonOrderScratch.Count - 1; i >= 0; i--) {
					MobileControlButton candidate = launcherButtonOrderScratch[i];
					if (!IsCapturedButton(contact.Id, candidate) || !candidate.Contains(contact.Position)) continue;
					if (HasLauncherGestureForControl(candidate.Id)) continue;
					hit = candidate; break;
				}
				if (!hit.HasValue) continue;
				state = new LauncherGesture { ControlId = hit.Value.Id, Started = LauncherTime };
				launcherGestures[contact.Id] = state;
				began = true;
			}
			MobileControlButton button = launcherButtonScratch[state.ControlId];
			MobileLauncherControl data = button.Launcher;
			if (!data.Flag("isPassThrough")) {
				consumedLauncherContactsScratch.Add(contact.Id);
				HasAnyControlTouch = true;
			}
			Vector2 local = data.Local(contact.Position, button.Center);
			Vector2 offset = local / (button.Dimensions * .5f);
			if (offset.LengthSquared() > 1) offset.Normalize();
			state.Offset = offset;
			bool valid = contact.State != TouchLocationState.Invalid;
			bool down = !contact.IsReleased;
			if (down) launcherHeld.Add(button.Id);
			switch (data.Type) {
				case "button":
					if (LauncherControlBindings.WheelAction(data.String("keycode")) is { } wheelAction) {
						// Wheel repeat follows the finger even on imported toggle buttons.
						if (down && button.Contains(contact.Position)) CurrentActions.Add(wheelAction);
					}
					else if (data.String("keycode") == "ACTION_SwapUseInteract") {
						// This action already toggles on each press, including on imported toggle buttons.
						if (down) CurrentActions.Add(MobileControlAction.SwapUseInteract);
					}
					else if (data.Flag("isToggle")) {
						if (began && !launcherToggles.Add(button.Id)) launcherToggles.Remove(button.Id);
					}
					else if (down && button.Contains(contact.Position)) HoldLauncherKey(data.String("keycode"), button.CustomControl?.AdditionalModKeybinds);
					break;
				case "joystick":
					if (!down) break;
					if (data.String("mode", "KEYBOARD") == "MOUSE") {
						var activeConfig = MobileJoystickConfig.Instance;
						string holdActionName = data.String("holdAction");
						if (activeConfig?.IsRalMode == true && string.IsNullOrEmpty(holdActionName)) {
							bool uiOpen = Main.playerInventory || Main.mapFullscreen || Main.ingameOptionsWindow
								|| Main.inFancyUI || Main.LocalPlayer.talkNPC >= 0;
							Vector2 target;
							if (!uiOpen) {
								Vector2 origin = MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter);
								float reach = Math.Max(64f, activeConfig.AimDistance);
								target = ClampCursor(origin + offset * reach);
								RalMouseLeftDown = offset.Length() >= activeConfig.JoystickDeadzone;
							} else {
								Vector2 basePos = RalMouseCursor ?? MobileTrackpad.ScreenPosition;
								target = ClampCursor(basePos + offset * 10f * activeConfig.CursorSensitivity);
								RalMouseLeftDown = false;
							}
							RalMouseCursor = target;
							MobileTrackpad.SetScreenPosition(target);
							MobileMouseButtons.PositionPointer(target);
							launcherCursorActive = true;
							break;
						}
						Vector2 step = offset * 10f * activeConfig.CursorSensitivity;
						if (AimOnlyWorld) {
							ParkAimOnlyCursor(AimOnlyCursor + step);
							launcherCursorActive = true;
							break;
						}
						if (!hasTouchAimPosition) InitializeTouchAim(contact.Position);
						// A virtual mouse stick controls cursor velocity, independent of attack.
						MoveLauncherCursor(step);
						if (Enum.TryParse(holdActionName, out MobileControlAction holdAction) && holdAction != MobileControlAction.Unbound) CurrentActions.Add(holdAction);
					}
					else HoldLauncherDirections(offset, (JArray)data.Data["joystickKeys"], MobileJoystickConfig.Instance.JoystickDeadzone, button.CustomControl);
					break;
				case "radialmenu":
					int count = (int)data.Number("sectorCount", 8);
					float dead = button.Radius * data.Number("expandedScale", 2.5f) * data.Number("deadZoneRatio", .3f);
					state.Sector = local.LengthSquared() < dead * dead ? -1 : LauncherControlBindings.Sector(local, count);
					var code = state.Sector >= 0 && data.Data["sectors"] is JArray sectors && state.Sector < sectors.Count
						? sectors[state.Sector].Value<string>("keycode") : null;
					if (valid && down) {
						bool bound = MobileModKeybinds.IsModTrigger(code);
						state.RadialHold.Update(state.Sector, bound ? code[8..] : null, bound ? button.CustomControl?.AdditionalKeys(state.Sector) : null);
					} else if (valid && code != null) HoldLauncherKey(code, button.CustomControl?.AdditionalKeys(state.Sector));
					break;
			}
			if (contact.IsReleased) launcherGestures.Remove(contact.Id);
		}
		if (touchpadId != null) UpdateTouchpad();
		foreach (string id in launcherToggles) {
			var button = launcherButtonScratch[id];
			HoldLauncherKey(button.Launcher.String("keycode"), button.CustomControl?.AdditionalModKeybinds);
			launcherHeld.Add(id);
		}
		// Captured contacts cannot also activate the hotbar, native sticks, or world use.
		if (consumedLauncherContactsScratch.Count > 0) {
			for (int i = Contacts.Count - 1; i >= 0; i--)
				if (consumedLauncherContactsScratch.Contains(Contacts[i].Id)) Contacts.RemoveAt(i);
		}
	}
	private static bool HasContactId(int id)
	{
		for (int i = 0; i < Contacts.Count; i++) if (Contacts[i].Id == id) return true;
		return false;
	}
	private static bool HasLauncherGestureForControl(string controlId)
	{
		foreach (LauncherGesture gesture in launcherGestures.Values) if (gesture.ControlId == controlId) return true;
		return false;
	}
	private static void ResetTouchpad()
	{
		touchpad.Reset();
		touchpadId = null;
		padContacts.Clear();
		TouchpadPointer = null;
		TouchpadLeft = false;
	}

	private static void UpdateTouchpad()
	{
		if (!launcherButtonScratch.ContainsKey(touchpadId) || MobileTouchInput.UsingKeyboardMouse) {
			ResetTouchpad();
			return;
		}
		var (delta, left, wheel) = touchpad.Sample(padContacts, Environment.TickCount64,
			Math.Min(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight));
		if (!TouchpadActive) {
			if (MobileTrackpad.Enabled || launcherCursorActive || AimStickHeld || MobileTouchInput.HasRawContacts)
				TouchpadPointer = null;
			return;
		}
		var cursor = TouchpadPointer ?? (MobileTrackpad.Enabled ? MobileTrackpad.ScreenPosition
			: AimOnlyWorld || KeepPrecisionAim ? AimOnlyCursor : MobileMouseButtons.LastPointer);
		cursor = ClampCursor(cursor + delta * MobileJoystickConfig.Instance.CursorSensitivity);
		TouchpadPointer = cursor;
		TouchpadLeft = left;
		if (AimOnlyWorld || KeepPrecisionAim) ParkAimOnlyCursor(cursor);
		MobileTrackpad.SetScreenPosition(cursor);
		MobileMouseButtons.PositionPointer(cursor);
		MobileMouseButtons.Scroll(wheel);
	}

	private static void MoveLauncherCursor(Vector2 delta)
	{
		launcherCursorActive = true;
		if (!hasTouchAimPosition) InitializeTouchAim(Vector2.Zero);
		touchAimPosition = TouchAimPosition + delta;
		previousAimOrigin = MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter);
		touchAimPosition = CanUseWorldItem && !Main.playerInventory ? ClampItemCursor(touchAimPosition) : ClampCursor(touchAimPosition);
	}
	private static void HoldLauncherDirections(Vector2 offset, JArray keys, float deadzone, MobileCustomControl control)
	{
		if (keys == null || keys.Count < 4) return;
		void Hold(int slot) => HoldLauncherKey(keys[slot]?.Value<string>(), control?.AdditionalKeys(slot));
		if (offset.Y < -deadzone) Hold(0);
		if (offset.X > deadzone) Hold(1);
		if (offset.Y > deadzone) Hold(2);
		if (offset.X < -deadzone) Hold(3);
	}
	private static void HoldLauncherKey(string key, IReadOnlyList<string> additional = null)
	{
		if (key == "SPECIAL_TOUCHPAD_RIGHT_BUTTON") {
			LauncherMouseRight = true;
			return;
		}
		bool ralMode = MobileJoystickConfig.Instance?.IsRalMode == true;
		if (ralMode && key == "MOUSE_LEFT") {
			LauncherMouseLeft = true;
			return;
		}
		if (ralMode && key == "MOUSE_RIGHT") {
			LauncherMouseRight = true;
			return;
		}
		if (key?.StartsWith(MobileKeyboardBindings.LauncherPrefix, StringComparison.Ordinal) == true) {
			string input = MobileKeyboardBindings.Validate(key[MobileKeyboardBindings.LauncherPrefix.Length..]);
			if (input.Length == 0) return;
			MobileKeyboardBindings.Hold(input);
			return;
		}
		if (key?.StartsWith("ACTION_", StringComparison.Ordinal) == true && Enum.TryParse(key[7..], out MobileControlAction action)) { if (action != MobileControlAction.Unbound) CurrentActions.Add(action); return; }
		if (key?.StartsWith("TRIGGER_", StringComparison.Ordinal) == true) {
			if (key.Contains('/')) MobileModKeybinds.Hold(key[8..], additional);
			else HoldLauncherTrigger(key[8..]);
			return;
		}
		if (key == "KEYBOARD_ESCAPE") {
			if (ralMode) {
				MobileKeyboardBindings.Hold("Escape");
				if (!Main.ingameOptionsWindow && !Main.inFancyUI && !Main.mapFullscreen && !Main.editChest && !Main.editSign && !Main.drawingPlayerChat)
					CurrentActions.Add(MobileControlAction.Inventory);
			} else {
				CurrentActions.Add(MobileControlAction.Settings);
			}
			return;
		}
		if (key == "MOUSE_WHEEL_UP") CurrentActions.Add(MobileControlAction.PreviousHotbarSlot);
		if (key == "MOUSE_WHEEL_DOWN") CurrentActions.Add(MobileControlAction.NextHotbarSlot);
		if (key == "MOUSE_MIDDLE") CurrentActions.Add(MobileControlAction.MouseMiddle);
		// Also publish raw XNA key holds for RAL KEYBOARD_* bindings (Shift/Alt/Ctrl and mod polls of Main.keyState).
		if (key?.StartsWith("KEYBOARD_", StringComparison.Ordinal) == true
			&& LauncherControlBindings.InputName(key) is string rawKey) {
			string validated = MobileKeyboardBindings.Validate(rawKey);
			if (validated.Length > 0) MobileKeyboardBindings.Hold(validated);
		}
		var matches = resolvedTriggers ??= new List<string>(4);
		LauncherControlBindings.ResolveKeyInto(key, matches);
		for (int i = 0; i < matches.Count; i++) HoldLauncherTrigger(matches[i]);
	}
	[ThreadStatic] private static List<string> resolvedTriggers;
	private static void HoldLauncherTrigger(string trigger)
	{
		bool pressed = launcherTriggers.Add(trigger) && !previousLauncherTriggers.Contains(trigger);
		if (trigger.StartsWith("Hotbar", StringComparison.Ordinal) && int.TryParse(trigger[6..], out int slot) && slot >= 1 && slot <= 10) {
			if (pressed && !Main.playerInventory) Main.LocalPlayer.selectedItem = slot - 1;
			return;
		}
		MobileControlAction? action = LauncherControlBindings.Action(trigger);
		if (action.HasValue) CurrentActions.Add(action.Value);
		else MobileModKeybinds.Hold(trigger);
		// SetControls can read movement directly even if native UI input was suppressed.
		JoystickVector += trigger switch { "Left" => -Vector2.UnitX, "Right" => Vector2.UnitX, "Up" => -Vector2.UnitY, "Down" => Vector2.UnitY, _ => Vector2.Zero };
	}
}
