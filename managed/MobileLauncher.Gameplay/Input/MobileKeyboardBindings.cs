using System;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input;
using MonoMod.RuntimeDetour;
using Terraria;
using Terraria.GameContent;
using Terraria.GameInput;
using Terraria.UI;

namespace MobileJoystick;

internal static class MobileKeyboardBindings
{
	internal const string LauncherPrefix = "NATIVE_KEYBOARD_";
	private static HashSet<Keys> held = new(), previousHeld = new();
	private static readonly List<Keys> textPresses = new();
	private static readonly Action<char> sendText = typeof(TextInputEXT)
		.GetMethod("OnTextInput", BindingFlags.Static | BindingFlags.NonPublic | BindingFlags.Public)
		.CreateDelegate<Action<char>>();
	private static bool capsLock;
	private static readonly List<Keys> mergeBuffer = new(16);
	private static readonly Keys[] singleEscape = { Keys.Escape };
	private static readonly Dictionary<string, Keys> byName = Enum.GetValues<Keys>().Distinct()
		.Where(key => key != Keys.None).ToDictionary(key => key.ToString(), StringComparer.Ordinal);
	internal static readonly string[] Names = byName.Values.OrderBy(KeyGroup).ThenBy(key => key).Select(key => key.ToString()).ToArray();
	private static KeyboardState physical, previousPhysical;
	private static bool merged, previouslyMerged;
	private static bool pollingGameInput;
	private static bool backAsEscape;

	[DllImport("main", EntryPoint = "tml_pocket_bridge_take_back")]
	private static extern int TakeAndroidBack();

	internal static IDisposable InstallBackInput()
		=> new Hook(typeof(Keyboard).GetMethod(nameof(Keyboard.GetState), Type.EmptyTypes),
			(Func<Func<KeyboardState>, KeyboardState>)ReadKeyboard);

	private static KeyboardState ReadKeyboard(Func<KeyboardState> original)
	{
		KeyboardState keyboard = original();
		keyboard = InputDeviceHud.MergeKeys(keyboard);
		if (!pollingGameInput && held.Count > 0 && MobileTextInputSystem.HasTextReader)
			keyboard = MergeHeld(keyboard, held);
		return backAsEscape && keyboard.IsKeyUp(Keys.Escape)
			? Merge(keyboard, singleEscape) : keyboard;
	}

	private static bool RouteBack()
	{
		if (Main.gameMenu) {
			if (MobileTitleEditor.Close() || MobileTitleSettingsSystem.HandleBack()) return true;
			// Escape can leave the title screen. Android Back stays in the game.
			return Main.menuMode == 0;
		}
		if (PlayerInput.WritingText || MobileChatSystem.IsOpen || StargazingTouch.SceneActive) return false;
		if (Main.ingameOptionsWindow) {
			IngameOptions.Close();
		}
		else if (Main.inFancyUI) {
			IngameFancyUI.Close();
		}
		else if (Main.mapFullscreen) {
			Main.mapFullscreen = false;
		}
		else if (Main.playerInventory || Main.LocalPlayer.chest != -1 || Main.LocalPlayer.talkNPC != -1) {
			return false;
		}
		else IngameOptions.Open();
		return true;
	}

	private static int KeyGroup(Keys key) => key switch {
		>= Keys.A and <= Keys.Z => 0,
		>= Keys.D0 and <= Keys.D9 => 1,
		Keys.Space or Keys.Enter or Keys.Tab or Keys.Escape or Keys.Back or Keys.Delete or Keys.Up or Keys.Down or Keys.Left or Keys.Right => 2,
		>= Keys.F1 and <= Keys.F24 => 3,
		_ => 4
	};

	internal static bool HasPhysicalKeyDown()
	{
		if (MobileTextInputSystem.HasTextReader) return false;
		KeyboardState state = Keyboard.GetState();
		if (state == default) return false;
		Keys[] pressed = state.GetPressedKeys();
		for (int i = 0; i < pressed.Length; i++) {
			Keys key = pressed[i];
			if (key == Keys.None) continue;
			if (backAsEscape && key == Keys.Escape) continue;
			if (held.Contains(key)) continue;
			return true;
		}
		return false;
	}

	internal static string Validate(string name) => name != null && byName.ContainsKey(name) ? name : string.Empty;
	internal static void BeginFrame()
	{
		(previousHeld, held) = (held, previousHeld);
		held.Clear();
		textPresses.Clear();
	}
	internal static void Hold(string name)
	{
		if (name == null || !byName.TryGetValue(name, out Keys key) || !held.Add(key)) return;
		if (!previousHeld.Contains(key)) textPresses.Add(key);
		var profile = PlayerInput.CurrentProfile;
		if (profile == null || MobileTextInputSystem.HasTextReader) return;
		// The later Main.keyState merge does not populate tModLoader's mod triggers.
		foreach (var binding in profile.InputModes[InputMode.Keyboard].KeyStatus) {
			if (!binding.Key.Contains('/')) continue;
			var list = binding.Value;
			for (int i = 0; i < list.Count; i++) {
				if (string.Equals(list[i], name, StringComparison.OrdinalIgnoreCase)) {
					MobileModKeybinds.Hold(binding.Key);
					break;
				}
			}
		}
	}
	internal static bool IsHeld(string name) => name != null && byName.TryGetValue(name, out Keys key) && held.Contains(key);
	internal static KeyboardState Merge(KeyboardState keyboard, IEnumerable<Keys> keys)
	{
		mergeBuffer.Clear();
		Keys[] pressed = keyboard.GetPressedKeys();
		for (int i = 0; i < pressed.Length; i++) mergeBuffer.Add(pressed[i]);
		foreach (Keys key in keys)
		{
			if (keyboard.IsKeyUp(key) && !mergeBuffer.Contains(key)) mergeBuffer.Add(key);
		}
		return new KeyboardState(mergeBuffer.ToArray());
	}

	private static KeyboardState MergeHeld(KeyboardState keyboard, HashSet<Keys> keys)
	{
		mergeBuffer.Clear();
		Keys[] pressed = keyboard.GetPressedKeys();
		for (int i = 0; i < pressed.Length; i++) mergeBuffer.Add(pressed[i]);
		foreach (Keys key in keys)
		{
			if (keyboard.IsKeyUp(key)) mergeBuffer.Add(key);
		}
		return new KeyboardState(mergeBuffer.ToArray());
	}

	internal static void HandleInput(On_Main.orig_DoUpdate_HandleInput orig, Main self)
	{
		if ((merged || previouslyMerged) && !MobileJoystickInput.ShouldUseControls(MobileJoystickConfig.Instance)) Reset();
		backAsEscape = TakeAndroidBack() != 0 && Main.hasFocus && !RouteBack();
		MobileMouseButtons.BeginFrame();
		if (InputDeviceHud.KeyboardOpen || InputDeviceHud.MouseOpen) MobileTouchInput.RefreshInputMode();
		// Keep the hardware snapshot separate. Text fields polling after this pass
		// should see custom modifiers and editing keys in Keyboard.GetState too.
		pollingGameInput = true;
		try { orig(self); }
		finally { pollingGameInput = false; }
		previousPhysical = merged ? physical : Main.oldKeyState;
		previouslyMerged = merged;
		physical = Main.keyState;
		merged = false;
		if (Main.hasFocus && held.Count > 0)
		{
			foreach (Keys key in held)
			{
				if (physical.IsKeyUp(key))
				{
					merged = true;
					break;
				}
			}
		}
		if (merged) Main.keyState = MergeHeld(physical, held);
		if (Main.hasFocus && textPresses.Count > 0)
			SendTextPresses(textPresses, Main.keyState);
	}

	internal static void Reset()
	{
		if (merged) Main.keyState = physical;
		if (previouslyMerged) Main.oldKeyState = previousPhysical;
		merged = previouslyMerged = false;
		backAsEscape = false;
		held.Clear();
		previousHeld.Clear();
		textPresses.Clear();
	}

	internal static void SendTextPresses(List<Keys> keys, KeyboardState state)
	{
		if (state.IsKeyDown(Keys.LeftControl) || state.IsKeyDown(Keys.RightControl)
			|| state.IsKeyDown(Keys.LeftAlt) || state.IsKeyDown(Keys.RightAlt)) return;
		bool shift = state.IsKeyDown(Keys.LeftShift) || state.IsKeyDown(Keys.RightShift);
		foreach (Keys key in keys) {
			if (key == Keys.CapsLock) capsLock = !capsLock;
			if (Character(key, shift, capsLock) is not char ch) continue;
			int count = Main.keyCount;
			sendText(ch);
			// FnaIme forwards this event only while enabled. Mod fields can also
			// read Terraria's character queue with the Android IME closed.
			if (MobileTextInputSystem.HasTextReader && Main.keyCount == count
				&& count < Main.keyInt.Length && count < Main.keyString.Length) {
				Main.keyInt[count] = ch;
				Main.keyString[count] = ch.ToString();
				Main.keyCount++;
			}
		}
	}

	private static char? Character(Keys key, bool shift, bool caps)
	{
		if (key is >= Keys.A and <= Keys.Z) return (char)((shift ^ caps ? 'A' : 'a') + (key - Keys.A));
		if (key is >= Keys.D0 and <= Keys.D9) return (shift ? ")!@#$%^&*(" : "0123456789")[key - Keys.D0];
		return key switch {
			>= Keys.NumPad0 and <= Keys.NumPad9 => (char)('0' + (key - Keys.NumPad0)),
			Keys.Decimal => '.', Keys.Add => '+', Keys.Subtract => '-', Keys.Divide => '/', Keys.Multiply => '*',
			Keys.Space => ' ', Keys.Back => '\b', Keys.Enter => '\r', Keys.Tab => '\t',
			Keys.OemTilde => shift ? '~' : (char)96, Keys.OemMinus => shift ? '_' : '-', Keys.OemPlus => shift ? '+' : '=',
			Keys.OemOpenBrackets => shift ? '{' : '[', Keys.OemCloseBrackets => shift ? '}' : ']',
			Keys.OemBackslash or Keys.OemPipe => shift ? '|' : '\\', Keys.OemSemicolon => shift ? ':' : ';', Keys.OemQuotes => shift ? '"' : '\'',
			Keys.OemComma => shift ? '<' : ',', Keys.OemPeriod => shift ? '>' : '.', Keys.OemQuestion => shift ? '?' : '/',
			_ => null
		};
	}

	internal static string Label(string name)
	{
		if (name?.Length == 2 && name[0] == 'D' && char.IsAsciiDigit(name[1])) return name[1..];
		if (name?.StartsWith("NumPad", StringComparison.Ordinal) == true) return "Num " + name[6..];
		return name switch {
			"Escape" => "Esc", "Back" => "Backspace", "CapsLock" => "Caps Lock",
			"LeftControl" => "L Ctrl", "RightControl" => "R Ctrl", "LeftShift" => "L Shift", "RightShift" => "R Shift",
			"LeftAlt" => "L Alt", "RightAlt" => "R Alt", "LeftWindows" => "L Win", "RightWindows" => "R Win",
			"OemMinus" => "-", "OemPlus" => "=", "OemOpenBrackets" => "[", "OemCloseBrackets" => "]",
			"OemBackslash" or "OemPipe" => "\\", "OemSemicolon" => ";", "OemQuotes" => "'", "OemTilde" => "`",
			"OemComma" => ",", "OemPeriod" => ".", "OemQuestion" => "/",
			"Divide" => "Num /", "Multiply" => "Num *", "Subtract" => "Num -", "Add" => "Num +", "Decimal" => "Num .",
			_ => name ?? string.Empty
		};
	}

	internal static void DrawLabel(SpriteBatch batch, string name, Vector2 center, float width, float scale, Color color)
	{
		string label = Label(name);
		scale = Math.Min(scale, width / Math.Max(1f, FontAssets.MouseText.Value.MeasureString(label).X));
		Utils.DrawBorderString(batch, label, center, color, scale, .5f, .5f);
	}
}
