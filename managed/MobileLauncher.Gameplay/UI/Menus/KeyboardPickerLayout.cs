using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

internal static class KeyboardPickerLayout
{
	internal readonly record struct Cap(string Id, string Text, Rectangle Box, bool Alternate, string Shift);
	internal static readonly Cap[] Caps = Build();
	internal static readonly Rectangle Deck = new(0, 94, 1788, 542);
	internal static readonly Rectangle Header = new(427, 0, 934, 84);
	internal static readonly Rectangle Footer = new(427, 644, 934, 84);
	internal static Rectangle Slot(int i, bool footer) => new(440 + i * 306, (footer ? Footer.Y : Header.Y) + 7, 296, 70);
	internal static float Scale(int width, int height) => Math.Min(width * .94f / 1788, height / 1080f);
	internal static Rectangle Fit(Rectangle r, int width, int height, float scale) => new(
		(int)MathF.Round(width * .5f + (r.X - 894) * scale), (int)MathF.Round(height * .5f + (r.Y - 364) * scale),
		(int)MathF.Round(r.Width * scale), (int)MathF.Round(r.Height * scale));

	private static Cap[] Build()
	{
		var caps = new List<Cap>(104);
		const int nav = 1206, pad = 1458;
		int x = 28, y = 118;
		void Key(string id, string text = null, float units = 1, bool alt = false, string shift = null, int rows = 1) {
			int advance = (int)(76 * units);
			caps.Add(new(id, text ?? id, new(x, y, advance - 6, 81 * rows - 7), alt, shift));
			x += advance;
		}
		void Letters(string text) { foreach (char c in text) Key(c.ToString()); }
		void Row(int n) { x = 28; y = 212 + n * 81; }
		Key("Escape", "Esc", alt: true);
		x += 76;
		for (int i = 1; i <= 12; i++) { if (i is 5 or 9) x += 38; Key("F" + i); }
		x = nav; Key("PrintScreen", "PrtSc", alt: true); Key("Scroll", "Scroll\nLock", alt: true); Key("Pause", "Pause\nBreak", alt: true);
		Row(0); Key("OemTilde", "`", shift: "~");
		for (int i = 0; i < 10; i++) Key("D" + (i + 1) % 10, ((i + 1) % 10).ToString(), shift: "!@#$%^&*()"[i].ToString());
		Key("OemMinus", "-", shift: "_"); Key("OemPlus", "=", shift: "+"); Key("Back", "Backspace", 2, true);
		x = nav; Key("Insert", "Ins", alt: true); Key("Home", alt: true); Key("PageUp", "PgUp", alt: true);
		x = pad; Key("NumLock", "Num\nLock", alt: true); Key("Divide", "/", alt: true); Key("Multiply", "*", alt: true); Key("Subtract", "-", alt: true);
		Row(1); Key("Tab", units: 1.5f, alt: true); Letters("QWERTYUIOP");
		Key("OemOpenBrackets", "[", shift: "{"); Key("OemCloseBrackets", "]", shift: "}"); Key("OemPipe", "\\", 1.5f, shift: "|");
		x = nav; Key("Delete", "Del", alt: true); Key("End", alt: true); Key("PageDown", "PgDn", alt: true);
		Row(2); Key("CapsLock", "Caps Lock", 1.75f, true); Letters("ASDFGHJKL");
		Key("OemSemicolon", ";", shift: ":"); Key("OemQuotes", "'", shift: "\""); Key("Enter", units: 2.25f, alt: true);
		Row(3); Key("LeftShift", "Shift", 2.25f, true); Letters("ZXCVBNM");
		Key("OemComma", ",", shift: "<"); Key("OemPeriod", ".", shift: ">"); Key("OemQuestion", "/", shift: "?"); Key("RightShift", "Shift", 2.75f, true);
		x = nav + 76; Key("Up", "↑");
		Row(4); Key("LeftControl", "Ctrl", 1.25f, true); Key("LeftWindows", "Win", 1.25f, true); Key("LeftAlt", "Alt", 1.25f, true);
		Key("Space", units: 6.25f); Key("RightAlt", "Alt", 1.25f, true); Key("RightWindows", "Win", 1.25f, true); Key("Apps", "Menu", 1.25f, true); Key("RightControl", "Ctrl", 1.25f, true);
		x = nav; Key("Left", "←"); Key("Down", "↓"); Key("Right", "→");
		for (int i = 1; i <= 3; i++) {
			Row(i); x = pad;
			for (int n = 10 - 3 * i; n <= 12 - 3 * i; n++) Key("NumPad" + n, n.ToString());
			if (i == 1) Key("Add", "+", alt: true, rows: 2);
			if (i == 3) Key(KeyboardChord.PadEnter, "Enter", alt: true, rows: 2);
		}
		Row(4); x = pad; Key("NumPad0", "0", 2); Key("Decimal", ".");
		return caps.ToArray();
	}
}
