using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input;
using MonoMod.RuntimeDetour;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

internal static class MobileMouseButtons
{
	[Flags]
	internal enum Buttons { None = 0, Left = 1, Right = 2, Middle = 4 }

	private static Buttons active, previous;
	private static Buttons heldControlButtons;
	private static bool maskTouchLeft;
	private static bool rightSnapshot;

	internal static void RightClickInventoryItem(Player player, int slot, bool withShift = false)
		=> RightClickInventorySlot(player.inventory, Terraria.UI.ItemSlot.Context.InventoryItem, slot, null, withShift);

	internal static void RightClickInventorySlot(Item[] items, int context, int slot, Vector2? position, bool withShift = false)
	{
		var mouse = PlayerInput.MouseInfo;
		var previousKeys = Main.keyState;
		Vector2? savedPointer = controlPointer;
		int x = Main.mouseX, y = Main.mouseY;
		Item hover = Main.HoverItem;
		string hoverName = Main.hoverItemName;
		bool right = Main.mouseRight, release = Main.mouseRightRelease, snapshot = rightSnapshot;
		try {
			rightSnapshot = Main.mouseRight = Main.mouseRightRelease = true;
			if (withShift) Main.keyState = MobileInventorySystem.WithLeftShift(previousKeys);
			if (position is { } point) {
				controlPointer = point;
				Main.mouseX = (int)point.X;
				Main.mouseY = (int)point.Y;
			}
			PlayerInput.MouseInfo = Merge(mouse, SnapshotButtons);
			Main.HoverItem = items[slot];
			Main.hoverItemName = Main.HoverItem.HoverName;
			Terraria.UI.ItemSlot.RightClick(items, context, slot);
		}
		finally {
			Main.keyState = previousKeys;
			rightSnapshot = snapshot;
			controlPointer = savedPointer;
			Main.mouseX = x;
			Main.mouseY = y;
			PlayerInput.MouseInfo = mouse;
			Main.mouseRight = right;
			Main.mouseRightRelease = release;
			Main.HoverItem = hover;
			Main.hoverItemName = hoverName;
		}
	}
	// FNA owns the hardware counter. Keep a separate cumulative offset for readers of
	// Mouse.GetState so switching devices never produces an inverse wheel delta.
	private static int wheelOffset;

	internal static MouseState WithWheelOffset(MouseState state, int delta) => delta == 0 ? state
		: new MouseState(state.X, state.Y, unchecked(state.ScrollWheelValue + delta),
			state.LeftButton, state.MiddleButton, state.RightButton, state.XButton1, state.XButton2);

	internal static void Scroll(int notches)
	{
		if (notches == 0) return;
		int delta = unchecked(notches * 120);
		wheelOffset = unchecked(wheelOffset + delta);
		PlayerInput.MouseInfo = WithWheelOffset(PlayerInput.MouseInfo, delta);
		PlayerInput.ScrollWheelValue += delta;
		PlayerInput.ScrollWheelDelta += delta;
		PlayerInput.ScrollWheelDeltaForUI += delta;
	}

	private static Vector2? lastPointer, controlPointer;
	internal static Vector2 LastPointer => lastPointer ?? new Vector2(PlayerInput.MouseInfoOld.X, PlayerInput.MouseInfoOld.Y);

	internal static void RememberPointer()
	{
		if (!MobileJoystickInput.HasAnyControlTouch && controlPointer == null)
			lastPointer = new Vector2(PlayerInput.MouseInfo.X, PlayerInput.MouseInfo.Y);
	}

	// A world action can be disallowed without consuming the UI mouse.
	internal static void SuppressWorldLeft()
	{
		if (MobileDirectPointer.InterfaceActive) return;
		Main.mouseLeft = PlayerInput.Triggers.Current.MouseLeft = false;
		PlayerInput.Triggers.JustPressed.MouseLeft = false;
	}

	internal static void PositionPointer(Vector2 point)
	{
		if (MobileDirectPointer.InterfaceActive) return;
		lastPointer = controlPointer = point;
		PlayerInput.MouseX = (int)point.X;
		PlayerInput.MouseY = (int)point.Y;
		PlayerInput.MouseInfo = Merge(PlayerInput.MouseInfo, active);
		MobileWorldInteraction.SetPointer(point);
	}

	internal static IDisposable Install()
		=> new Hook(typeof(Mouse).GetMethod(nameof(Mouse.GetState), Type.EmptyTypes),
			(Func<Func<MouseState>, MouseState>)ReadMouse, new DetourConfig("app.com.tmlpocket.ui.mouse"));

	private static bool previousPadRight;
	internal static void BeginFrame()
	{
		previousPadRight = MobileJoystickInput.TouchpadRight;
		previous = active;
		active = Buttons.None;
		controlPointer = null;
		maskTouchLeft = rightSnapshot = false;
	}

	internal static void Reset()
	{
		active = previous = heldControlButtons = Buttons.None;
		controlPointer = lastPointer = null;
		maskTouchLeft = rightSnapshot = lastWorldLeft = lastWorldRight = previousPadRight = false;
		worldLeft = worldRight = null;
	}

	[ThreadStatic] internal static MouseState? ScopedUiMouse;

	internal static MouseState WithUiPointer(MouseState state, Vector2 point, bool down)
		=> new((int)point.X, (int)point.Y, state.ScrollWheelValue, down ? ButtonState.Pressed : ButtonState.Released,
			state.MiddleButton, state.RightButton, state.XButton1, state.XButton2);

	private static Buttons SnapshotButtons => active | (rightSnapshot ? Buttons.Right : Buttons.None);

	// Some weapon mods cache both buttons in PostUpdateInput, before DoUpdateInWorld.
	// Give those callbacks the same press, hold and release as the later projectile update.
	internal static void PollModInput(Action poll)
	{
		bool down = WorldLeftDown;
		bool right = MobileWorldInteraction.CombatRight;
		if (!WorldInputEligible || !down && !lastWorldLeft && !right && !lastWorldRight) { poll(); return; }
		var player = Main.LocalPlayer;
		bool hud = player.mouseInterface, blocked = Main.blockMouse;
		try {
			if (down || right) player.mouseInterface = Main.blockMouse = false;
			using var mouse = new WorldMouseScope(down, lastWorldLeft, right, lastWorldRight);
			poll();
		} finally {
			if (down || right) { player.mouseInterface = hud; Main.blockMouse = blocked; }
		}
	}

	private readonly record struct TriggerSnapshot(string Key, bool Current, bool Old, bool Pressed, bool Released)
	{
		internal static TriggerSnapshot Mask(string key, bool wasDown)
		{
			var t = PlayerInput.Triggers;
			var saved = new TriggerSnapshot(key, t.Current.KeyStatus[key], t.Old.KeyStatus[key],
				t.JustPressed.KeyStatus[key], t.JustReleased.KeyStatus[key]);
			t.Current.KeyStatus[key] = t.JustPressed.KeyStatus[key] = false;
			t.Old.KeyStatus[key] = t.JustReleased.KeyStatus[key] = wasDown;
			return saved;
		}

		internal void Restore()
		{
			if (Key == null) return;
			var t = PlayerInput.Triggers;
			t.Current.KeyStatus[Key] = Current;
			t.Old.KeyStatus[Key] = Old;
			t.JustPressed.KeyStatus[Key] = Pressed;
			t.JustReleased.KeyStatus[Key] = Released;
		}
	}

	private static MouseState WithRight(MouseState s, bool down) => new(s.X, s.Y, s.ScrollWheelValue,
		s.LeftButton, s.MiddleButton, down ? ButtonState.Pressed : ButtonState.Released, s.XButton1, s.XButton2);

	private readonly struct WorldMouseScope : IDisposable
	{
		private readonly bool left, release, right, rightRelease, overrideRight;
		private readonly bool? outer, outerRight;
		private readonly TriggerSnapshot leftTrigger, rightTrigger;
		private readonly MouseState current, previousMouse;

		internal WorldMouseScope(bool down, bool wasDown, bool alt, bool wasAlt, bool maskTriggers = false, bool maskRight = false)
		{
			left = Main.mouseLeft; release = Main.mouseLeftRelease; outer = worldLeft;
			outerRight = worldRight;
			current = PlayerInput.MouseInfo; previousMouse = PlayerInput.MouseInfoOld;
			if (maskTriggers) leftTrigger = TriggerSnapshot.Mask("MouseLeft", wasDown);
			if (maskRight) rightTrigger = TriggerSnapshot.Mask("MouseRight", wasAlt);
			bool effective = !maskTriggers && (down || (active & Buttons.Left) != 0);
			worldLeft = Main.mouseLeft = effective;
			bool oldLeft = wasDown && !MobileJoystickInput.FreshPrimary;
			Main.mouseLeftRelease = !effective || !oldLeft;
			PlayerInput.MouseInfo = WithUiPointer(current, new Vector2(current.X, current.Y), effective);
			PlayerInput.MouseInfoOld = WithUiPointer(previousMouse, new Vector2(previousMouse.X, previousMouse.Y), oldLeft);
			right = Main.mouseRight;
			rightRelease = Main.mouseRightRelease;
			overrideRight = maskRight || alt || wasAlt && !right;
			if (overrideRight) {
				worldRight = alt;
				bool oldRight = wasAlt && !MobileWorldInteraction.RightJustPressed;
				Main.mouseRight = alt;
				Main.mouseRightRelease = !alt || !oldRight;
				PlayerInput.MouseInfo = WithRight(PlayerInput.MouseInfo, alt);
				PlayerInput.MouseInfoOld = WithRight(PlayerInput.MouseInfoOld, oldRight);
			}
		}

		public void Dispose()
		{
			leftTrigger.Restore();
			rightTrigger.Restore();
			worldLeft = outer;
			worldRight = outerRight;
			PlayerInput.MouseInfo = current; PlayerInput.MouseInfoOld = previousMouse;
			Main.mouseLeft = left; Main.mouseLeftRelease = release;
			if (overrideRight) { Main.mouseRight = right; Main.mouseRightRelease = rightRelease; }
		}
	}

	private static bool WorldInputEligible => MobileJoystickConfig.Instance?.EnableMobileControls == true
		&& MobileTouchInput.UsingTouch && Main.hasFocus && !Main.gameMenu && !Main.playerInventory && Main.LocalPlayer.talkNPC < 0
		&& MobileJoystickInput.CanUseWorldItem && !MobileExternalUiSystem.BlocksWorldClickThrough;
	private static bool WorldLeftDown => (MobileWorldInteraction.DirectUseHeld || MobileWorldInteraction.LeftControlHeld)
		&& (!MobileWorldInteraction.UsesRightTrigger || MobileWorldInteraction.ControlMouseChord);
	[ThreadStatic] private static bool? worldLeft, worldRight;
	private static bool lastWorldLeft, lastWorldRight;
	private static MouseState ReadMouse(Func<MouseState> original)
	{
		if (ScopedUiMouse is { } ui) return ui;
		var state = WithWheelOffset(original(), wheelOffset);
		if (!MobileTouchInput.UsingTouch) return state;
		state = Merge(state, SnapshotButtons);
		if (worldRight is { } right) state = WithRight(state, right);
		return worldLeft is { } down ? WithUiPointer(state, new Vector2(state.X, state.Y), down) : state;
	}

	// ModPlayer and held projectiles can poll the mouse on every simulation tick,
	// independently of Player.controlUseItem. A separate left press after an alt-use
	// must reach those readers even if the two contacts never formed a chord.
	internal static void UpdateWorld(On_Main.orig_DoUpdateInWorld next, Main main, System.Diagnostics.Stopwatch timer)
	{
		bool eligible = WorldInputEligible;
		bool down = eligible && WorldLeftDown;
		bool wasDown = lastWorldLeft;
		lastWorldLeft = down;
		bool right = eligible && MobileWorldInteraction.CombatRight;
		bool wasRight = lastWorldRight;
		lastWorldRight = right;
		bool skill = eligible && MobileModKeybinds.OverhaulWorldInput
			&& !MobileJoystickInput.HasExternalUiTouch && !MobileTouchInput.UsingKeyboardMouse
			&& !Main.drawingPlayerChat && !Main.editChest && !Main.editSign && !Main.blockInput
			&& !Main.gamePaused;
		bool padRelease = previousPadRight && MobileTouchInput.UsingTouch && !MobileDirectPointer.HasContact
			&& active == Buttons.None && !down && !right && !Main.mouseRight;
		bool maskRight = MobileJoystickInput.TouchpadRight || padRelease || MobileTouchInput.InventoryRightDown;
		if (maskRight || MobileDirectPointer.InterfaceActive || eligible && MobileWorldInteraction.MaskAimTouchMouse && !down && !right) {
			// Weapon mods can poll the raw mouse during world simulation.
			// Restore the existing UI press unchanged when that callback exits.
			using var quiet = new WorldMouseScope(false, wasDown, false, wasRight, maskTriggers: true, maskRight: maskRight);
			next(main, timer);
			return;
		}
		if (!eligible || !down && !wasDown && !right && !wasRight && !skill) { next(main, timer); return; }

		var player = Main.LocalPlayer;
		// ProcessTriggers runs before SetControls, while Onikiri also reads the
		// same key in PostUpdate. Scope the HUD exemption to this world update.
		bool restoreHud = skill && !down && !right && player.mouseInterface;
		if (down || right || skill) player.mouseInterface = false;
		if (down || right) Main.blockMouse = false;
		try {
			// The SDL finger on a skill alone must never become an attack.
			using var mouse = new WorldMouseScope(down, wasDown, right, wasRight);
			next(main, timer);
		} finally {
			if (restoreHud) player.mouseInterface = true;
		}
	}

	private static MouseState Merge(MouseState state, Buttons buttons)
	{
		if (buttons == Buttons.None && !maskTouchLeft && controlPointer == null) return state;
		return new MouseState((int)(controlPointer?.X ?? state.X), (int)(controlPointer?.Y ?? state.Y), state.ScrollWheelValue,
			(buttons & Buttons.Left) != 0 ? ButtonState.Pressed
				: maskTouchLeft ? ButtonState.Released : state.LeftButton,
			(buttons & Buttons.Middle) != 0 ? ButtonState.Pressed : state.MiddleButton,
			(buttons & Buttons.Right) != 0 ? ButtonState.Pressed : state.RightButton,
			state.XButton1, state.XButton2);
	}

	internal static void Apply(bool middle, bool both)
	{
		if (!MobileTouchInput.UsingTouch) return;
		if (MobileDirectPointer.InterfaceActive) {
			// Drop any previous combat chord without masking the new native mouse.
			heldControlButtons = active = Buttons.None;
			maskTouchLeft = rightSnapshot = false;
			return;
		}
		// Once the two fingers form a chord, keep each mouse button down until its own finger lifts.
		if (MobileWorldInteraction.ControlMouseChord) heldControlButtons = Buttons.Left | Buttons.Right;
		else if (heldControlButtons != Buttons.None) {
			bool left = WorldLeftDown && PlayerInput.Triggers.Current.MouseLeft;
			heldControlButtons = (left ? Buttons.Left : Buttons.None)
				| (MobileWorldInteraction.RightControlHeld ? Buttons.Right : Buttons.None);
		}
		// Only publish a UI mouse pulse when the tooltip or storage UI actually reads it.
		// Native slots receive their single explicit ItemSlot callback below the input pass.
		var selectionPoint = MobileInventorySystem.SelectedRightPointer;
		if (selectionPoint is { } point) PositionPointer(point);
		bool trackpadRight = MobileTrackpad.ConsumeRightPulse();
		if (trackpadRight) PositionPointer(MobileTrackpad.ScreenPosition);
		active = heldControlButtons | InputDeviceHud.ApplyMouse() | (trackpadRight ? Buttons.Right : Buttons.None)
			| (middle ? Buttons.Middle : Buttons.None) | (both ? Buttons.Left | Buttons.Right : Buttons.None);
		active |= MobileJoystickInput.TouchpadButtons;
		if (MobileJoystickInput.LauncherMouseLeft) active |= Buttons.Left;
		if (MobileJoystickInput.LauncherMouseRight) active |= Buttons.Right;
		if ((MobileJoystickInput.TouchpadRight || trackpadRight) && (active & Buttons.Left) == 0) SuppressWorldLeft();
		// SDL can keep emulating left while another HUD finger remains down.
		// A deliberate chord still supplies Buttons.Left, which wins in Merge.
		maskTouchLeft = MobileJoystickInput.TouchpadRight || trackpadRight || MobileWorldInteraction.MaskAimTouchMouse && !MobileDirectPointer.HasContact
			|| MobileTouchInput.UsingTouch && MobileWorldInteraction.RightControlHeld && !PlayerInput.Triggers.Current.MouseLeft;
		// World interaction already publishes the logical right-click edges, including repeats.
		// Mirror the hold only in the mouse snapshots so those edges are not recomputed.
		rightSnapshot = MobileWorldInteraction.RightControlHeld || MobileWorldInteraction.CombatRight || selectionPoint.HasValue;
		if (selectionPoint.HasValue) Main.mouseRight = Main.mouseRightRelease = true;
		if ((SnapshotButtons | previous) == Buttons.None && !maskTouchLeft) return;
		PlayerInput.MouseInfo = Merge(PlayerInput.MouseInfo, SnapshotButtons);
		if (((active | previous) & Buttons.Left) != 0)
			MergeTrigger("MouseLeft", "Mouse1", Buttons.Left, ref Main.mouseLeft, ref Main.mouseLeftRelease);
		if (((active | previous) & Buttons.Right) != 0)
			MergeTrigger("MouseRight", "Mouse2", Buttons.Right, ref Main.mouseRight, ref Main.mouseRightRelease);
		if (((active | previous) & Buttons.Middle) != 0)
			MergeTrigger("MouseMiddle", "Mouse3", Buttons.Middle, ref Main.mouseMiddle, ref Main.mouseMiddleRelease);
	}

	private static void MergeTrigger(string key, string mouseKey, Buttons button, ref bool mouseDown, ref bool release)
	{
		var triggers = PlayerInput.Triggers;
		bool synthetic = (active & button) != 0;
		bool down = synthetic || triggers.Current.KeyStatus[key];
		bool wasDown = (previous & button) != 0 || triggers.Old.KeyStatus[key];
		if (button == Buttons.Left && WorldLeftDown && MobileJoystickInput.FreshPrimary
			|| button == Buttons.Right && MobileWorldInteraction.RightJustPressed) wasDown = false;
		triggers.Current.KeyStatus[key] = mouseDown = down;
		triggers.JustPressed.KeyStatus[key] = down && !wasDown;
		triggers.JustReleased.KeyStatus[key] = !down && wasDown;
		if (synthetic) {
			release = !wasDown;
			if (!PlayerInput.MouseKeys.Contains(mouseKey)) PlayerInput.MouseKeys.Add(mouseKey);
			if (PlayerInput.CurrentProfile != null) {
				foreach (string binding in LauncherControlBindings.Resolve(mouseKey, PlayerInput.CurrentProfile.InputModes[InputMode.Keyboard].KeyStatus))
					if (binding.Contains('/')) MobileModKeybinds.Hold(binding);
			}
		} else if (!down) release = true;
	}
}
