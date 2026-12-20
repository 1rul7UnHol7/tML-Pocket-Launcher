using System;
using System.Collections.Generic;
using System.IO;
using System.Text;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

// Temporary diagnostic probe for Virtual Mouse / trackpad debugging. Fork-only; remove before upstream.
internal static class VirtualMouseDiag
{
	private static readonly object Gate = new();
	private static string logPath;
	private static bool initialized;
	private static StreamWriter writer;
	private static readonly Dictionary<string, long> LastAt = new();
	internal static int CaptureCalls, DrawCursorCalls, DrawBorderCalls, SampleCalls, ReadPointerCalls, InventoryReads, InventoryDraws;

	private static void EnsureInit()
	{
		if (initialized) return;
		initialized = true;
		foreach (string directory in new[] { "/storage/emulated/0/tml stuff", Main.SavePath }) {
			try {
				if (string.IsNullOrEmpty(directory) || !Directory.Exists(directory)) continue;
				string candidate = Path.Combine(directory, "vm-diag.log");
				using (File.Create(candidate)) { }
				writer = new StreamWriter(candidate, append: true, Encoding.UTF8) { AutoFlush = true };
				logPath = candidate;
				Write("init", $"diag started path={candidate}");
				return;
			}
			catch (Exception) { }
		}
	}

	internal static void Write(string tag, string message, int minIntervalMs = 250, bool force = false)
	{
		try {
			EnsureInit();
			if (writer == null) return;
			long now = Environment.TickCount64;
			lock (Gate) {
				if (!force && LastAt.TryGetValue(tag, out long last) && now - last < minIntervalMs) return;
				LastAt[tag] = now;
				writer.WriteLine($"[{now}] {tag}: {message}");
			}
		}
		catch (Exception) { }
	}

	internal static string CursorState()
	{
		bool gamepadCursor = false;
		try { gamepadCursor = PlayerInput.SettingsForUI.ShowGamepadCursor; } catch (Exception) { }
		bool switchOn = AppContext.TryGetSwitch("MobileLauncher.ShowMouseCursor", out bool on) && on;
		Vector2 screen = MobileTrackpad.ScreenPosition;
		MouseState mouse = PlayerInput.MouseInfo;
		return $"menu={Main.gameMenu} inv={Main.playerInventory} hideUI={Main.hideUI} map={Main.mapFullscreen} " +
			$"mouseXY={Main.mouseX},{Main.mouseY} screen={screen.X:0},{screen.Y:0} piMouse={PlayerInput.MouseX},{PlayerInput.MouseY} " +
			$"info={mouse.X},{mouse.Y} infoBtn={mouse.LeftButton}/{mouse.RightButton} mode={PlayerInput.CurrentInputMode} " +
			$"trackpad={MobileTrackpad.Enabled} kbMouse={MobileTouchInput.UsingKeyboardMouse} usingTouch={MobileTouchInput.UsingTouch} " +
			$"showCfg={MobileJoystickConfig.Instance?.ShowMouseCursor} switch={switchOn} gamepad={PlayerInput.UsingGamepad} gpadCursor={gamepadCursor} " +
			$"enabledFrame={MobileJoystickInput.EnabledThisFrame} cursorOverride={Main.cursorOverride} cursorColorA={Main.cursorColor.A} cursorScale={Main.cursorScale:0.00}";
	}

	internal static void Sample(float x, float y, bool pressed)
	{
		SampleCalls++;
		if (pressed) Write("sample", $"pressed=true pos={x:0},{y:0}", force: true);
	}

	internal static void ReadPointer(bool down, Vector2 pos, bool trackpad)
	{
		ReadPointerCalls++;
		if (trackpad && down) Write("readPtr", $"down=true pos={pos.X:0},{pos.Y:0}", force: true);
	}

	internal static void InventoryRead(string state)
	{
		InventoryReads++;
		Write("invRead", state);
	}

	internal static void InventoryDraw(string state, bool fresh)
	{
		InventoryDraws++;
		Write("invDraw", $"fresh={fresh} {state}");
	}

	internal static void InventoryTap(string state)
	{
		Write("invTap", state, force: true);
	}

	internal static void Heartbeat()
	{
		Write("heartbeat", $"{CursorState()} caps={CaptureCalls} drawCur={DrawCursorCalls} border={DrawBorderCalls} sampleN={SampleCalls} readN={ReadPointerCalls} invRead={InventoryReads} invDraw={InventoryDraws}", 500);
		CaptureCalls = DrawCursorCalls = DrawBorderCalls = SampleCalls = ReadPointerCalls = InventoryReads = InventoryDraws = 0;
	}
}
