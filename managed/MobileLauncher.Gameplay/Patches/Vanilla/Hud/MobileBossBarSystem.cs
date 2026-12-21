using System;
using System.Collections;
using System.Collections.Generic;
using System.Reflection;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using MonoMod.RuntimeDetour;
using Terraria;
using Terraria.GameContent.UI.BigProgressBar;
using Terraria.GameInput;
using Terraria.DataStructures;
using Terraria.ModLoader;

namespace MobileJoystick;

// Keep tML's tracker and every provider's drawing callbacks. Only change the
// projection of the active bar, including shader batches it starts on this target.
internal sealed class MobileBossBarSystem : MobileSystem
{
	private readonly List<Rectangle> obstacles = new(64);
	private readonly Dictionary<Type, bool> supported = new();
	private readonly List<Hook> hooks = new();
	private Type vanilla;
	private bool installed, fitting;
	private readonly MobileBossBarPalette palette = new();

	[UnsafeAccessor(UnsafeAccessorKind.Field, Name = "_currentBar")]
	private static extern ref IBigProgressBar CurrentBar(BigProgressBarSystem system);

	public override void PostSetupContent()
	{
		if (Main.dedServ) return;
		try {
			vanilla = typeof(BossBarLoader).Assembly.GetType("Terraria.ModLoader.Default.DefaultBossBarStyle");
			if (vanilla != null && typeof(BigProgressBarSystem).GetField("_currentBar",
				BindingFlags.NonPublic | BindingFlags.Instance)?.FieldType == typeof(IBigProgressBar)) {
				On_BigProgressBarSystem.Draw += DrawStandard;
				installed = true;
				if (PeTextureSource.Current != null) {
					var draw = typeof(BossBarLoader).GetMethod(nameof(BossBarLoader.DrawFancyBar_TML),
						new[] { typeof(SpriteBatch), typeof(BossBarDrawParams) });
					if (draw != null) hooks.Add(new Hook(draw,
						(Action<Action<SpriteBatch, BossBarDrawParams>, SpriteBatch, BossBarDrawParams>)DrawPocket));
				}
			}
		}
		catch (Exception e) {
			MobileControlsSession.Logger.Warn("Could not bind standard boss bar placement", e);
		}
		Bind("InfernumMode", new Version(2, 0, 1, 35), "InfernumMode.Content.BossBars.BossBarManager",
			"ActiveBossBars", "InfernumMode.Content.BossBars.BaseBossBar", true);
		Bind("CalamityMod", new Version(2, 2, 4), "CalamityMod.UI.BossHealthBarManager",
			"Bars", "CalamityMod.UI.BossHealthBarManager+BossHPUI", false);
	}

	public override void PostUpdateInput() => palette.Update();
	public override void OnWorldUnload() => palette.Dispose();

	private void DrawPocket(Action<SpriteBatch, BossBarDrawParams> next, SpriteBatch batch, BossBarDrawParams data)
	{
		if (fitting && batch == Main.spriteBatch) palette.Apply(ref data, MobileJoystickConfig.Instance.CompactPocketBossBar);
		next(batch, data);
	}

	public override void Unload()
	{
		if (installed) On_BigProgressBarSystem.Draw -= DrawStandard;
		installed = false;
		foreach (var hook in hooks) hook.Dispose();
		hooks.Clear();
		palette.Dispose();
		supported.Clear();
		obstacles.Clear();
	}

	// These providers suppress the standard draw and maintain their own lists.
	// Bind the exact row method once per load. No mod assembly is referenced at build time.
	private void Bind(string name, Version version, string styleName, string listName, string rowName, bool infernum)
	{
		try {
			if (!ModLoader.TryGetMod(name, out var mod) || mod.Version != version) return;
			Type style = mod.Code.GetType(styleName);
			Type row = mod.Code.GetType(rowName);
			if (style == null || row == null || !typeof(ModBossBarStyle).IsAssignableFrom(style)) return;
			var method = row.GetMethod("Draw", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic,
				null, new[] { typeof(SpriteBatch), typeof(int), typeof(int) }, null);
			if (method?.ReturnType != typeof(void) ||
				style.GetField(listName, BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic)?.GetValue(null)
					is not IList bars) return;
			var adapter = new StackAdapter(this, style, bars, infernum);
			hooks.Add(new Hook(method, (Action<Action<object, SpriteBatch, int, int>, object, SpriteBatch, int, int>)adapter.Draw));
		}
		catch (Exception e) {
			MobileControlsSession.Logger.Warn($"Leaving {name} boss bars at their original position", e);
		}
	}

	internal sealed class StackAdapter(MobileBossBarSystem owner, Type style, IList bars, bool infernum)
	{
		internal void Draw(Action<object, SpriteBatch, int, int> next, object row, SpriteBatch batch, int x, int y)
		{
			// A different anchor means an event or another mod moved this stack.
			if (BossBarLoader.CurrentStyle?.GetType() != style || x != Main.screenWidth - (infernum ? 220 : 420) ||
				!TryGroup(infernum, bars.Count, bars.IndexOf(row), x, y, out var size, out var center) ||
				!owner.TryProjection(batch, size, center, out var projection)) {
				next(row, batch, x, y);
				return;
			}
			using var state = new MobileItemDrawing(batch, projection);
			MobileItemDrawing.RestartWithTransform(batch, projection);
			next(row, batch, x, y);
		}
	}

	internal static bool TryGroup(bool infernum, int count, int index, int x, int y, out Point size, out Vector2 center)
	{
		size = default;
		center = default;
		if (count is < 1 or > 4 || index < 0 || index >= count) return false;
		int step = infernum ? 110 : 70;
		int span = step * (count - 1);
		int baseY = y + index * step;
		// Infernum anchors to the center, with phase plates above the frame.
		// Calamity anchors to the top left and puts extra text below its fill.
		size = new Point(infernum ? 352 : 400, (infernum ? 104 : 82) + span);
		center = new Vector2(infernum ? x : x + 200, baseY + (infernum ? -10 : 30) - span / 2f);
		return true;
	}

	private void DrawStandard(On_BigProgressBarSystem.orig_Draw next, BigProgressBarSystem system, SpriteBatch batch)
	{
		if (BossBarLoader.CurrentStyle?.GetType() != vanilla || CurrentBar(system) is not { } bar ||
			!IsStandard(bar.GetType()) || !TryProjection(batch, new Point(516, 70),
				Main.ScreenSize.ToVector2() * new Vector2(.5f, 1f) - new Vector2(0, 56), out var projection)) {
			next(system, batch);
			return;
		}
		// Keep BarCenter and the provider's local coordinates consistent across
		// PreDraw, vanilla fallback, shield/text, and PostDraw, even after a veto.
		using var state = new MobileItemDrawing(batch, projection);
		MobileItemDrawing.RestartWithTransform(batch, projection);
		fitting = true;
		try { next(system, batch); }
		finally { fitting = false; }
	}

	private bool IsStandard(Type type)
	{
		if (type.Assembly == typeof(BigProgressBarSystem).Assembly) return true;
		if (supported.TryGetValue(type, out bool ok)) return ok;
		return supported[type] = UsesStandardFrame(type);
	}

	internal static bool UsesStandardFrame(Type type)
	{
		if (!typeof(ModBossBar).IsAssignableFrom(type)) return false;
		// Both custom renderers deconstruct the standard draw parameters. Other
		// custom draw hooks can own an arbitrary viewport, so leave those alone.
		if (type.FullName is "FargowiltasSouls.Content.BossBars.MutantBossBar" or
			"NoxusBoss.Content.NPCs.Bosses.Avatar.SpecificEffectManagers.AvatarBossBar") return true;
		for (var t = type; t != typeof(ModBossBar); t = t.BaseType) {
			foreach (var method in t.GetMethods(BindingFlags.Public | BindingFlags.Instance | BindingFlags.DeclaredOnly))
				if (method.Name is nameof(ModBossBar.PreDraw) or nameof(ModBossBar.PostDraw)) return false;
		}
		return true;
	}

	private bool TryProjection(SpriteBatch batch, Point size, Vector2 center, out Matrix projection)
	{
		projection = default;
		if (MobileJoystickConfig.Instance is not { EnableMobileControls: true, FitBossBars: true } config ||
			!MobileJoystickInput.EnabledThisFrame || MobileJoystickInput.ControlsHidden ||
			MobileJoystickInput.AutoHiddenForKeyboardMouse || PlayerInput.UsingGamepad || Main.gameMenu ||
			Main.playerInventory || Main.mapFullscreen || Main.ingameOptionsWindow || Main.hideUI ||
			batch != Main.spriteBatch || batch == null || !MobileItemDrawing.Begun(batch)) return false;

		var layout = MobileJoystickInput.Layout;
		int w = PlayerInput.RealScreenWidth, h = PlayerInput.RealScreenHeight;
		if (w <= 0 || h <= 0 || layout.Buttons == null || layout.Sticks == null ||
			batch.GraphicsDevice.Viewport.Bounds != new Rectangle(0, 0, w, h)) return false;
		Matrix matrix = MobileItemDrawing.Transform(batch);
		if (matrix != Main.UIScaleMatrix && matrix != Matrix.Identity) return false;

		obstacles.Clear();
		for (int i = 0; i < layout.Sticks.Count; i++) {
			var stick = layout.Sticks[i];
			if (MobileJoystickInput.IsStickAvailable(stick))
				obstacles.Add(MobileBossBarLayout.Around(stick.Center, new Vector2(stick.Radius * 2.1f)));
		}
		foreach (var button in layout.Buttons) {
			if (!MobileJoystickInput.IsButtonAvailable(button) && !MobileKeyboardButton.IsDedicated(button)) continue;
			float expansion = 1;
			if (button.Launcher?.Type == "radialmenu" && MobileJoystickInput.LauncherState(button.Id) != null)
				expansion = button.Launcher.Number("expandedScale", 2.5f);
			obstacles.Add(MobileBossBarLayout.ButtonBounds(button, expansion));
		}
		foreach (var radial in MobileJoystickInput.ActiveRadials)
			obstacles.Add(MobileBossBarLayout.Around(radial.Button.Center, new Vector2(radial.OuterRadius * 2)));

		var screen = new MobileInventoryLayout(w, h, config.EdgePadding);
		Rectangle safe = screen.SafeViewport;
		safe.Inflate(-screen.SideInset, -screen.TopInset);
		if (!MobileBossBarLayout.TryFit(safe, size, config.BossBarWidth, matrix.M11,
			CollectionsMarshal.AsSpan(obstacles), out var placement, config.BossBarLift)) return false;
		projection = placement.Transform(center);
		return true;
	}
}
