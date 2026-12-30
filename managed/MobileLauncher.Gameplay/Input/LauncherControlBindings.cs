using System;
using System.Collections.Generic;
using System.Linq;
using Microsoft.Xna.Framework.Input;
using Newtonsoft.Json.Linq;
using Terraria.GameInput;

namespace MobileJoystick;

internal static class LauncherControlBindings
{
	private static readonly Dictionary<string, string> aliases = new(StringComparer.Ordinal) {
		["RETURN"] = "Enter", ["ESCAPE"] = "Escape", ["BACKSPACE"] = "Back", ["SPACE"] = "Space",
		["MINUS"] = "OemMinus", ["EQUALS"] = "OemPlus", ["LEFTBRACKET"] = "OemOpenBrackets", ["RIGHTBRACKET"] = "OemCloseBrackets",
		["BACKSLASH"] = "OemPipe", ["NONUSBACKSLASH"] = "OemBackslash", ["SEMICOLON"] = "OemSemicolon", ["APOSTROPHE"] = "OemQuotes",
		["GRAVE"] = "OemTilde", ["COMMA"] = "OemComma", ["PERIOD"] = "OemPeriod", ["SLASH"] = "OemQuestion",
		["LCTRL"] = "LeftControl", ["RCTRL"] = "RightControl", ["LSHIFT"] = "LeftShift", ["RSHIFT"] = "RightShift",
		["LALT"] = "LeftAlt", ["RALT"] = "RightAlt", ["LGUI"] = "LeftWindows", ["RGUI"] = "RightWindows",
		["KP_ENTER"] = "Enter", ["KP_DIVIDE"] = "Divide", ["KP_MULTIPLY"] = "Multiply", ["KP_MINUS"] = "Subtract", ["KP_PLUS"] = "Add",
		["KP_PERIOD"] = "Decimal", ["NUMLOCKCLEAR"] = "NumLock", ["SCROLLLOCK"] = "Scroll", ["APPLICATION"] = "Apps"
	};
	internal static string InputName(string key)
	{
		if (key == null) return null;
		if (key == "MOUSE_LEFT") return "Mouse1";
		if (key == "MOUSE_RIGHT") return "Mouse2";
		if (key == "MOUSE_MIDDLE") return "Mouse3";
		if (!key.StartsWith("KEYBOARD_", StringComparison.Ordinal)) return null;
		string name = key[9..];
		if (aliases.TryGetValue(name, out string alias)) return alias;
		if (name.Length == 1 && char.IsDigit(name[0])) return "D" + name;
		if (name.StartsWith("KP_") && name.Length == 4 && char.IsDigit(name[3])) return "NumPad" + name[3];
		return Enum.TryParse(name, true, out Keys value) && Enum.IsDefined(value) && value != Keys.None ? value.ToString() : null;
	}
	internal static MobileControlAction? WheelAction(string keycode) => keycode switch {
		"MOUSE_WHEEL_UP" or "ACTION_PreviousHotbarSlot" or "TRIGGER_HotbarMinus" => MobileControlAction.PreviousHotbarSlot,
		"MOUSE_WHEEL_DOWN" or "ACTION_NextHotbarSlot" or "TRIGGER_HotbarPlus" => MobileControlAction.NextHotbarSlot,
		_ => null
	};
	internal static bool Supported(string key) => key is "UNKNOWN" or "MOUSE_WHEEL_UP" or "MOUSE_WHEEL_DOWN" or "SPECIAL_TOUCHPAD_RIGHT_BUTTON" || InputName(key) != null
		|| key?.StartsWith(MobileKeyboardBindings.LauncherPrefix, StringComparison.Ordinal) == true && MobileKeyboardBindings.Validate(key[MobileKeyboardBindings.LauncherPrefix.Length..]).Length > 0
		|| key?.StartsWith("TRIGGER_", StringComparison.Ordinal) == true && key.Length > 8
		|| key?.StartsWith("ACTION_", StringComparison.Ordinal) == true && Enum.TryParse(key[7..], out MobileControlAction action) && Enum.IsDefined(action) && action is not (MobileControlAction.LauncherControl or MobileControlAction.RadialMenu or MobileControlAction.QuickPotions or MobileControlAction.Zoom or MobileControlAction.KeyboardKey);
	// Recognize obsolete serialized bindings only so old presets can be cleaned.
	internal static bool RemovedBinding(string key) => key?.StartsWith("XBOX_", StringComparison.Ordinal) == true;
	internal static bool RemovedPointerBinding(string key) => false;
	internal static IEnumerable<string> Resolve(string key)
	{
		string input = InputName(key);
		if (input == null || PlayerInput.CurrentProfile == null) return Array.Empty<string>();
		return Resolve(input, PlayerInput.CurrentProfile.InputModes[InputMode.Keyboard].KeyStatus);
	}
	internal static void ResolveKeyInto(string key, List<string> results)
	{
		results.Clear();
		string input = InputName(key);
		if (input == null || PlayerInput.CurrentProfile == null) return;
		ResolveInto(input, PlayerInput.CurrentProfile.InputModes[InputMode.Keyboard].KeyStatus, results);
	}
	internal static void ResolveInto(string input, IDictionary<string, List<string>> bindings, List<string> results)
	{
		results.Clear();
		if (input == null || bindings == null) return;
		if (bindings is Dictionary<string, List<string>> dict) {
			foreach (var pair in dict) {
				List<string> keys = pair.Value;
				if (keys == null) continue;
				for (int i = 0; i < keys.Count; i++) {
					if (string.Equals(keys[i], input, StringComparison.OrdinalIgnoreCase)) {
						results.Add(pair.Key);
						break;
					}
				}
			}
			return;
		}
		foreach (var pair in bindings) {
			List<string> keys = pair.Value;
			if (keys == null) continue;
			for (int i = 0; i < keys.Count; i++) {
				if (string.Equals(keys[i], input, StringComparison.OrdinalIgnoreCase)) {
					results.Add(pair.Key);
					break;
				}
			}
		}
	}
	internal static string[] Resolve(string input, IDictionary<string, List<string>> bindings)
	{
		if (input == null || bindings == null) return Array.Empty<string>();
		var matches = new List<string>();
		ResolveInto(input, bindings, matches);
		return matches.Count == 0 ? Array.Empty<string>() : matches.ToArray();
	}
	internal static bool HasKey(JObject data, string target)
	{
		if (data == null || string.IsNullOrEmpty(target)) return false;
		if (data["joystickKeys"] is JArray joystickKeys) {
			for (int i = 0; i < joystickKeys.Count; i++) {
				if (joystickKeys[i] is JValue { Type: JTokenType.String } v && string.Equals(v.Value<string>(), target, StringComparison.Ordinal))
					return true;
			}
		}
		return HasKeyInObject(data, target);
	}
	private static bool HasKeyInObject(JToken token, string target)
	{
		if (token is JObject obj) {
			foreach (JProperty prop in obj.Properties()) {
				string name = prop.Name;
				if ((name.EndsWith("Keycode", StringComparison.Ordinal) || name == "keycode")
					&& prop.Value is JValue { Type: JTokenType.String } v
					&& string.Equals(v.Value<string>(), target, StringComparison.Ordinal)) {
					return true;
				}
				if (prop.Value is JObject or JArray && HasKeyInObject(prop.Value, target))
					return true;
			}
		} else if (token is JArray arr) {
			for (int i = 0; i < arr.Count; i++) {
				if (arr[i] is JObject or JArray && HasKeyInObject(arr[i], target))
					return true;
			}
		}
		return false;
	}
	internal static MobileControlAction? Action(string trigger) => trigger switch {
		"Jump" => MobileControlAction.Jump, "MouseLeft" => MobileControlAction.UseItem, "MouseRight" => MobileControlAction.Interact,
		"Grapple" => MobileControlAction.Grapple, "QuickHeal" => MobileControlAction.Heal, "QuickMana" => MobileControlAction.Mana,
		"QuickBuff" => MobileControlAction.Buff, "QuickMount" => MobileControlAction.QuickMount, "SmartCursor" => MobileControlAction.SmartCursor,
		"SmartSelect" => MobileControlAction.AutoSelect, "Inventory" => MobileControlAction.Inventory, "MapFull" => MobileControlAction.Map,
		"MapStyle" => MobileControlAction.MapStyle, "MapAlphaCycle" => MobileControlAction.MapAlphaCycle, "Chat" => MobileControlAction.Chat, "Loadout1" => MobileControlAction.Loadout1,
		"LockOn" => MobileControlAction.TargetLockToggle,
		"HotbarMinus" => MobileControlAction.PreviousHotbarSlot, "HotbarPlus" => MobileControlAction.NextHotbarSlot,
		"Loadout2" => MobileControlAction.Loadout2, "Loadout3" => MobileControlAction.Loadout3, "ToggleCreativeMenu" => null,
		_ => null
	};
	internal static IEnumerable<string> ControlKeys(JObject data)
		=> data.Descendants().OfType<JProperty>().Where(p => p.Name.EndsWith("Keycode", StringComparison.Ordinal) || p.Name == "keycode")
			.Select(p => p.Value.Value<string>()).Concat((data["joystickKeys"] as JArray ?? new JArray()).Values<string>());
	internal static int Sector(Microsoft.Xna.Framework.Vector2 offset, int count)
	{
		float angle = MathF.Atan2(offset.X, -offset.Y);
		if (angle < 0) angle += MathF.Tau;
		return (int)MathF.Floor(angle / MathF.Tau * count + .5f) % count;
	}
}
