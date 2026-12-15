using System;
using System.Collections.Generic;
using System.Linq;
using System.Runtime.CompilerServices;
using Microsoft.Xna.Framework.Input;

namespace MobileJoystick;

// Single keys retain their existing names in presets. '+' is never part of an
// enum name (the actual plus keys are OemPlus and Add).
internal static class KeyboardChord
{
	private static readonly Dictionary<string, Keys> keys = Enum.GetValues<Keys>().Distinct()
		.Where(k => k != Keys.None).ToDictionary(k => k.ToString(), StringComparer.Ordinal);
	private static readonly ConditionalWeakTable<string, string[]> parsed = new();
	internal const string PadEnter = "NumEnter";
	internal static bool TryKey(string id, out Keys key)
	{
		// FNA exposes both physical Return keys as Keys.Enter.
		if (id == PadEnter) { key = Keys.Enter; return true; }
		return keys.TryGetValue(id, out key);
	}
	private static string[] Parse(string value)
	{
		if (value.Length > 2048) return Array.Empty<string>();
		var names = value.Split('+');
		if (names.Length > 104) return Array.Empty<string>();
		var unique = new HashSet<string>(StringComparer.Ordinal);
		foreach (string name in names)
			if (!TryKey(name, out _) || !unique.Add(name)) return Array.Empty<string>();
		return names;
	}
	internal static string[] Members(string value) => string.IsNullOrEmpty(value) ? Array.Empty<string>() : parsed.GetValue(value, Parse);
	internal static string Validate(string value) => Members(value).Length == 0 ? string.Empty : value;
	internal static string Encode(List<string> selection) => Validate(string.Join('+', selection));
}
