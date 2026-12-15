using System;
using System.Collections.Generic;
using System.Reflection;
using System.IO;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.ModLoader;
using Terraria.ModLoader.Config;

namespace MobileJoystick;

// These two tML menu integrations have no public enumeration/cycling API.
// Use the installed loader's own collections and callback so other mods keep
// their server permissions, custom config editors and boss-bar selection.
internal static class MobileNativeSettings
{
	private static readonly FieldInfo ConfigsField = typeof(ConfigManager).GetField("Configs", BindingFlags.Static | BindingFlags.NonPublic);
	private static readonly MethodInfo BossMenu = typeof(BossBarLoader).GetMethod("InsertMenu", BindingFlags.Static | BindingFlags.NonPublic);

	internal static IEnumerable<ModConfig> Configs()
	{
		var all = (IDictionary<Mod, List<ModConfig>>)ConfigsField.GetValue(null);
		foreach (var list in all.Values) foreach (ModConfig config in list) yield return config;
	}

	internal static string BossBarLabel()
	{
		object[] arguments = { null };
		return (string)BossMenu.Invoke(null, arguments);
	}

	internal static void CycleBossBar()
	{
		object[] arguments = { null };
		BossMenu.Invoke(null, arguments);
		((Action)arguments[0])();
	}

	private static Point displaySize, initialRenderSize;

	internal static Point CurrentRenderSize()
	{
		var buffer = Main.graphics.GraphicsDevice.PresentationParameters;
		return new Point(buffer.BackBufferWidth, buffer.BackBufferHeight);
	}

	internal static void CycleResolution()
	{
		var display = GraphicsAdapter.DefaultAdapter.CurrentDisplayMode;
		Point native = new(Math.Max(display.Width, display.Height), Math.Min(display.Width, display.Height));
		Point current = CurrentRenderSize();
		if (displaySize != native || initialRenderSize == Point.Zero) {
			displaySize = native;
			initialRenderSize = current;
		}

		var modes = new List<Point>();
		void Add(int width, int height) {
			Point mode = new(width, height);
			// Keep the launcher's percentage-scaled starting size even below its custom-size floor.
			if (mode != initialRenderSize && !CanRestoreSize(mode)) return;
			if (width >= Main.minScreenW && height >= Main.minScreenH && width <= Main.maxScreenW && height <= Main.maxScreenH && !modes.Contains(mode))
				modes.Add(mode);
		}
		// SDL's fullscreen list can omit the desktop size. Keep the exact starting
		// backbuffer too, including odd dimensions or a launcher-scaled size.
		Add(initialRenderSize.X, initialRenderSize.Y);
		Add(2400, 1080);
		Add(1600, 720);
		Add(native.X, native.Y);
		for (int i = 0; i < Main.numDisplayModes; i++) Add(Main.displayWidth[i], Main.displayHeight[i]);
		foreach (float scale in new[] { .85f, .75f, 2f / 3f, .5f })
			Add((int)(native.X * scale) / 2 * 2, (int)(native.Y * scale) / 2 * 2);
		if (modes.Count == 0) return;
		modes.Sort((a, b) => a.X == b.X ? b.Y.CompareTo(a.Y) : b.X.CompareTo(a.X));
		Point next = modes[(modes.IndexOf(current) + 1) % modes.Count];
		if (next == current) return;

		const string key = "MobileLauncher.RenderResolution";
		var previous = AppContext.GetData(key);
		AppContext.SetData(key, (next.X, next.Y));
		try {
			Main.SetResolution(next.X, next.Y);
		} catch {
			AppContext.SetData(key, previous);
			throw;
		}
		SaveRenderSize(next);
	}

	// Match LauncherSettings' custom mode limits. Native and percentage modes can be outside them.
	private static bool CanRestoreSize(Point size) => size.X is >= 640 and <= 3840
		&& size.Y is >= 480 and <= 2160 && size.X >= size.Y;

	// Persist only explicit menu changes. Transient SDL surface sizes must never replace them.
	private static void SaveRenderSize(Point size)
	{
		var path = Environment.GetEnvironmentVariable("TML_RENDER_RESOLUTION_PATH");
		if (string.IsNullOrEmpty(path)) return;
		var temp = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
		try {
			// The original percentage or native setting already lives in the launcher.
			if (size == initialRenderSize && !CanRestoreSize(size)) {
				File.Delete(path);
				return;
			}
			try {
				File.WriteAllText(temp, FormattableString.Invariant($"{size.X}x{size.Y}"));
				File.Move(temp, path, overwrite: true);
			} finally {
				if (File.Exists(temp)) File.Delete(temp);
			}
		} catch (Exception error) when (error is IOException or UnauthorizedAccessException) {
			Console.WriteLine($"[MobileSettings] Could not save render resolution: {error.Message}");
		}
	}

	internal static float CursorComponent(bool border, int component)
	{
		var hsl = (border ? Main.mouseBorderColorSlider : Main.mouseColorSlider).GetHSLVector();
		return component == 0 ? hsl.X : component == 1 ? hsl.Y : hsl.Z;
	}

	internal static Color CursorTrackColor(bool border, int component, float value)
	{
		var hsl = (border ? Main.mouseBorderColorSlider : Main.mouseColorSlider).GetHSLVector();
		return component switch {
			0 => Main.hslToRgb(value, 1f, .5f),
			1 => Main.hslToRgb(hsl.X, value, hsl.Z),
			_ => Main.hslToRgb(hsl.X, hsl.Y, value)
		};
	}

	internal static void SetCursorComponent(bool border, int component, float value)
	{
		var color = border ? Main.mouseBorderColorSlider : Main.mouseColorSlider;
		var hsl = color.GetHSLVector();
		if (component == 0) hsl.X=value;
		else if (component == 1) hsl.Y=value;
		else hsl.Z=value;
		color.SetHSL(hsl);
		color.ApplyToMainLegacyBars();
		if (border) Main.MouseBorderColor=color.GetColor();
		else Main.mouseColor=color.GetColor();
	}
}
