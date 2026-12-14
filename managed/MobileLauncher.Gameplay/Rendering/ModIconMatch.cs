using System;
using System.Linq;

namespace MobileJoystick;

internal static class ModIconMatch
{
    // Keybind identifiers often use CamelCase while display names contain spaces or punctuation.
    internal static string Normalize(string text) =>
        string.IsNullOrEmpty(text) ? "" : new string(text.Where(char.IsLetterOrDigit).Select(char.ToLowerInvariant).ToArray());

    internal static int Score(string key, string name)
    {
        if (name.Length == 0) return 0;
        if (key == name) return 10000 + name.Length;
        // Avoid matching short internal names inside unrelated actions.
        int minimum = name.Any(c => c > 127) ? 3 : 5;
        return name.Length >= minimum && key.Contains(name, StringComparison.Ordinal) ? name.Length : 0;
    }
}
