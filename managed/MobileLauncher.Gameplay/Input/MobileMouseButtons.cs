using System;
using System.Collections.Generic;
using System.Reflection;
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
	private static readonly FieldInfo fnaWheel = typeof(Mouse).GetField("INTERNAL_MouseWheel", BindingFlags.Static | BindingFlags.NonPublic);
	private static Action<int> notifySyntheticWheel;

	internal static void Scroll(int notches)
	{
		if (notches == 0) return;
		int delta = unchecked(notches * 120);
		notifySyntheticWheel ??= AppContext.GetData("MobileLauncher.NotifySyntheticWheel") as Action<int>;
		notifySyntheticWheel?.Invoke(delta);
		if (fnaWheel?.GetValue(null) is int total) {
			// Hardware was sampled before PostUpdateInput. Publish this notch to the
			// same cumulative counter and to the snapshots mods will read this tick.
			fnaWheel.SetValue(null, unchecked(total + delta));
			var mouse = PlayerInput.MouseInfo;
			PlayerInput.MouseInfo = new MouseState(mouse.X, mouse.Y, unchecked(mouse.ScrollWheelValue + delta),
				mouse.LeftButton, mouse.MiddleButton, mouse.RightButton, mouse.XButton1, mouse.XButton2);
			PlayerInput.ScrollWheelValue += delta;
			PlayerInput.ScrollWheelDelta += delta;
			PlayerInput.ScrollWheelDeltaForUI += delta;
			return;
		}
		// Other FNA builds can still consume a wheel event during their next SDL poll.
		var wheelEvent = new SDL2.SDL.SDL_Event {
			wheel = new SDL2.SDL.SDL_MouseWheelEvent {
				type = SDL2.SDL.SDL_EventType.SDL_MOUSEWHEEL,
				windowID = SDL2.SDL.SDL_GetWindowID(Main.instance.Window.Handle),
				y = notches,
				preciseY = notches
			}
		};
		SDL2.SDL.SDL_PushEvent(ref wheelEvent);
	}
	private static Vector2? lastPointer, controlPointer;
	internal static Vector2 LastPointer => lastPointer ?? new Vector2(PlayerInput.MouseInfoOld.X, PlayerInput.MouseInfoOld.Y);

	internal static void RememberPointer()
	{
		if (!MobileJoystickInput.HasAnyControlTouch && controlPointer == null)
			lastPointer = new Vector2(PlayerInput.MouseInfo.X, PlayerInput.MouseInfo.Y);
	}

	internal static void PositionPointer(Vector2 point)
	{
		lastPointer = controlPointer = point;
		PlayerInput.MouseX = (int)point.X;
		PlayerInput.MouseY = (int)point.Y;
		PlayerInput.MouseInfo = Merge(PlayerInput.MouseInfo, active);
		MobileWorldInteraction.SetPointer(point);
	}

	internal static IDisposable Install()
		=> new Hook(typeof(Mouse).GetMethod(nameof(Mouse.GetState), Type.EmptyTypes),
			(Func<Func<MouseState>, MouseState>)ReadMouse, new DetourConfig("app.com.tmlpocket.ui.mouse"));

	internal static void BeginFrame() { previous = active; active = Buttons.None; controlPointer = null; maskTouchLeft = rightSnapshot = false; }
	internal static void Reset() { active = previous = heldControlButtons = Buttons.None; controlPointer = lastPointer = null; maskTouchLeft = rightSnapshot = lastWorldLeft = lastWorldRight = false; worldLeft = null; }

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

	private readonly struct WorldMouseScope : IDisposable
	{
		private readonly bool left, release, right, rightRelease, overrideRight;
		private readonly bool? outer;
		private readonly MouseState current, previousMouse;

		private static MouseState WithRight(MouseState s, bool down) => new(s.X, s.Y, s.ScrollWheelValue,
			s.LeftButton, s.MiddleButton, down ? ButtonState.Pressed : ButtonState.Released, s.XButton1, s.XButton2);

		internal WorldMouseScope(bool down, bool wasDown, bool alt, bool wasAlt)
		{
			left = Main.mouseLeft; release = Main.mouseLeftRelease; outer = worldLeft;
			current = PlayerInput.MouseInfo; previousMouse = PlayerInput.MouseInfoOld;
			bool effective = down || (active & Buttons.Left) != 0 || MobileTouchInput.UsingKeyboardMouse && left;
			worldLeft = Main.mouseLeft = effective;
			bool oldLeft = wasDown && !MobileJoystickInput.FreshPrimary;
			Main.mouseLeftRelease = !effective || !oldLeft;
			PlayerInput.MouseInfo = WithUiPointer(current, new Vector2(current.X, current.Y), effective);
			PlayerInput.MouseInfoOld = WithUiPointer(previousMouse, new Vector2(previousMouse.X, previousMouse.Y), oldLeft);
			right = Main.mouseRight;
			rightRelease = Main.mouseRightRelease;
			overrideRight = alt || wasAlt && !right && !MobileTouchInput.UsingKeyboardMouse;
			if (overrideRight) {
				bool oldRight = wasAlt && !MobileWorldInteraction.RightJustPressed;
				Main.mouseRight = alt;
				Main.mouseRightRelease = !alt || !oldRight;
				PlayerInput.MouseInfo = WithRight(PlayerInput.MouseInfo, alt);
				PlayerInput.MouseInfoOld = WithRight(PlayerInput.MouseInfoOld, oldRight);
			}
		}

		public void Dispose()
		{
			worldLeft = outer;
			PlayerInput.MouseInfo = current; PlayerInput.MouseInfoOld = previousMouse;
			Main.mouseLeft = left; Main.mouseLeftRelease = release;
			if (overrideRight) { Main.mouseRight = right; Main.mouseRightRelease = rightRelease; }
		}
	}

	private static bool WorldInputEligible => MobileJoystickConfig.Instance?.EnableMobileControls == true
		&& Main.hasFocus && !Main.gameMenu && !Main.playerInventory && Main.LocalPlayer.talkNPC < 0
		&& MobileJoystickInput.CanUseWorldItem && !MobileExternalUiSystem.BlocksWorldClickThrough;
	private static bool WorldLeftDown => (MobileWorldInteraction.DirectUseHeld || MobileWorldInteraction.LeftControlHeld)
		&& (!MobileWorldInteraction.UsesRightTrigger || MobileWorldInteraction.ControlMouseChord);
	[ThreadStatic] private static bool? worldLeft;
	private static bool lastWorldLeft, lastWorldRight;
	private static MouseState ReadMouse(Func<MouseState> original)
	{
		if (ScopedUiMouse is { } ui) return ui;
		var state = Merge(original(), SnapshotButtons);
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
			&& !Main.gamePaused && !MobileCalamityUiSystem.Dragging;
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
		active = heldControlButtons | InputDeviceHud.ApplyMouse() | (trackpadRight ? Buttons.Right : Buttons.None) | (middle ? Buttons.Middle : Buttons.None) | (both ? Buttons.Left | Buttons.Right : Buttons.None);
		if (MobileJoystickInput.TouchpadLeft || MobileJoystickInput.LauncherMouseLeft) active |= Buttons.Left;
		if (MobileJoystickInput.LauncherMouseRight) active |= Buttons.Right;
		// SDL can keep emulating left while another HUD finger remains down.
		// A deliberate chord still supplies Buttons.Left, which wins in Merge.
		maskTouchLeft = MobileWorldInteraction.MaskAimTouchMouse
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

	[ThreadStatic] private static List<string> resolvedBindings;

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
				var matches = resolvedBindings ??= new List<string>(4);
				LauncherControlBindings.ResolveInto(mouseKey, PlayerInput.CurrentProfile.InputModes[InputMode.Keyboard].KeyStatus, matches);
				for (int i = 0; i < matches.Count; i++) {
					string binding = matches[i];
					if (binding.Contains('/')) MobileModKeybinds.Hold(binding);
				}
			}
		} else if (!down) release = true;
	}
}
