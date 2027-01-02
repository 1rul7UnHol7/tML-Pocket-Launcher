using System;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Mono.Cecil;
using Mono.Cecil.Cil;
using MonoMod.Cil;
using MonoMod.RuntimeDetour;
using ReLogic.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.GameInput;

namespace MobileJoystick;

public class MobileTitleSystem : MobileSystem
{
	private delegate void PositionEntry(int slot, Vector2 size, int centerX, int top, int spacing, int[] xOffsets, int[] yOffsets, float[] scales);

	private bool titleFrame;
	private bool titleEditable;
	private readonly List<ILHook> titleChromeHooks = new();
	internal static uint CompletedDraws { get; private set; }
	public override void PostUpdateInput() => MobileTitleEditor.Update();

	public override void Load()
	{
		if (Main.dedServ) return;
		IL_Main.DrawMenu += PatchTitle;
		On_Main.DrawMenu += DrawMenu;
		InstallTitleChromeHooks();
	}

	public override void Unload()
	{
		if (Main.dedServ) return;
		MobileTitleEditor.Unload();
		IL_Main.DrawMenu -= PatchTitle;
		On_Main.DrawMenu -= DrawMenu;
		for (int i = titleChromeHooks.Count - 1; i >= 0; i--) titleChromeHooks[i].Dispose();
		titleChromeHooks.Clear();
	}

	private void InstallTitleChromeHooks()
	{
		const BindingFlags flags = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance;
		var methods = typeof(Main).GetMethods(flags).Where(method => method.ReturnType == typeof(void)).ToArray();
		var socialMethods = methods.Where(method => method.Name.StartsWith("Draw", StringComparison.OrdinalIgnoreCase)
			&& method.Name.Contains("SocialMedia", StringComparison.OrdinalIgnoreCase)).ToArray();
		if (socialMethods.Length == 0)
			MobileControlsSession.Logger.Warn("Title social link draw methods were not found for this tModLoader version.");
		foreach (var method in socialMethods) InstallTitleChromeHook(method, SkipTitleChrome);

		var newsMethods = methods.Where(method => method.Name.Equals("HandleNews", StringComparison.OrdinalIgnoreCase)
			|| method.Name.StartsWith("DrawLatestNews", StringComparison.OrdinalIgnoreCase)).ToArray();
		foreach (var method in newsMethods) InstallTitleChromeHook(method, SkipTitleChrome);

		var versionMethods = methods.Where(method => method.Name.Equals("DrawVersionNumber", StringComparison.OrdinalIgnoreCase)).ToArray();
		if (versionMethods.Length == 0)
			MobileControlsSession.Logger.Warn("Title version draw method was not found for this tModLoader version.");
		foreach (var method in versionMethods) InstallTitleChromeHook(method, DrawLauncherVersionBlock);
	}

	private void InstallTitleChromeHook(MethodInfo method, ILContext.Manipulator patch)
	{
		try { titleChromeHooks.Add(new ILHook(method, patch)); }
		catch (Exception error)
		{
			MobileControlsSession.Logger.Warn($"Title screen adjustment skipped for {method.Name}: {error.GetType().Name}");
		}
	}

	private static void SkipTitleChrome(ILContext il)
	{
		var cursor = new ILCursor(il);
		cursor.Emit(OpCodes.Ret);
	}

	private static void DrawLauncherVersionBlock(ILContext il)
	{
		var cursor = new ILCursor(il);
		cursor.EmitDelegate<Action>(DrawLauncherVersions);
		cursor.Emit(OpCodes.Ret);
	}

	private static void DrawLauncherVersions()
	{
		if (!Main.gameMenu || Main.spriteBatch == null) return;

		string launcherVersion = Environment.GetEnvironmentVariable("TML_LAUNCHER_VERSION") ?? "";
		int separator = launcherVersion.IndexOf(':');
		if (separator >= 0) launcherVersion = launcherVersion[..separator];
		launcherVersion = launcherVersion.Trim().TrimStart('v', 'V');
		string launcherName = launcherVersion.Length == 0
			? "tML Pocket Launcher"
			: $"tML Pocket Launcher v{launcherVersion}";

		Type loader = typeof(Main).Assembly.GetType("Terraria.ModLoader.ModLoader", false);
		string loaderVersion = loader == null ? "" : ReadStaticText(loader, "versionedName");
		if (string.IsNullOrWhiteSpace(loaderVersion)) loaderVersion = "tModLoader";
		string terrariaVersion = ReadStaticText(typeof(Main), "versionNumber");

		string text = launcherName + Environment.NewLine + loaderVersion;
		if (!string.IsNullOrWhiteSpace(terrariaVersion))
			text += Environment.NewLine + Environment.NewLine + "Terraria " + terrariaVersion;

		var font = FontAssets.MouseText.Value;
		Vector2 size = font.MeasureString(text);
		var position = new Vector2(10f, Math.Max(0f, Main.screenHeight - size.Y - 2f));
		Main.spriteBatch.DrawString(font, text, position, Color.White * 0.65f, 0f, Vector2.Zero, 1f, SpriteEffects.None, 0f);

		const string supportText = "ifdian.net/a/FireworkSky";
		Vector2 supportSize = font.MeasureString(supportText);
		var supportPosition = new Vector2(10f, Math.Max(0f, position.Y - supportSize.Y - 5f));
		var supportBounds = new Rectangle((int)supportPosition.X, (int)supportPosition.Y,
			(int)Math.Ceiling(supportSize.X), (int)Math.Ceiling(supportSize.Y));
		bool supportHovered = supportBounds.Contains(Main.mouseX, Main.mouseY);
		Main.spriteBatch.DrawString(font, supportText, supportPosition,
			supportHovered ? Color.LightSkyBlue * 0.9f : Color.White * 0.65f,
			0f, Vector2.Zero, 1f, SpriteEffects.None, 0f);
		if (supportHovered && Main.mouseLeft && Main.mouseLeftRelease)
		{
			Main.mouseLeftRelease = false;
			Utils.OpenToURL("https://ifdian.net/a/FireworkSky");
		}
	}

	private static string ReadStaticText(Type type, string name)
	{
		const BindingFlags flags = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static;
		try
		{
			object value = type.GetField(name, flags)?.GetValue(null);
			if (value != null) return value.ToString();
			var property = type.GetProperty(name, flags);
			if (property?.GetMethod?.IsStatic == true) return property.GetValue(null)?.ToString() ?? "";
		}
		catch (Exception error)
		{
			MobileControlsSession.Logger.Debug($"Could not read {type.FullName}.{name}: {error.GetType().Name}");
		}
		return "";
	}

	private void PatchTitle(ILContext il)
	{
		var cursor = new ILCursor(il);
		if (!cursor.TryGotoNext(MoveType.Before, i => i.Operand is MethodReference method
			&& method.DeclaringType.FullName == "Terraria.ModLoader.UI.Interface" && method.Name == "AddMenuButtons")
			|| cursor.Prev?.Operand is not VariableDefinition count || count.VariableType.FullName != "System.Int32"
			|| !cursor.TryGotoNext(MoveType.After, i => i.MatchLdcI4(-1), i => i.MatchStfld<Main>("selectedMenu"))) {
			MobileControlsSession.Logger.Warn("Mobile title settings hook unavailable.");
			return;
		}

		cursor.Emit(OpCodes.Ldloc, count);
		cursor.EmitDelegate<Func<int, int>>(value => {
			if (!titleFrame || Main.menuMode != 0) return value;
			if (MobileTitleSettingsSystem.Active) return 0;
			titleEditable = value == MobileTitleLayout.Regions.Length && MobileJoystickConfig.Instance?.EnableMobileControls == true
				&& !MobileJoystickInput.UseNativeInterface;
			return value;
		});
		cursor.Emit(OpCodes.Stloc, count);

		// The game uses the same offsets and scales for text, hit testing and gamepad navigation.
		// Identify them from its menu position calculation, independently of local numbering.
		var geometry = new ILCursor(cursor);
		int centerX = -1, top = -1, spacing = -1, xs = -1, ys = -1, scales = -1, slot = -1, size = -1;
		if (!geometry.TryGotoNext(MoveType.After,
			i => i.Operand is FieldReference f && f.Name == "MenuItemPositions",
			i => i.MatchLdloc(out centerX), i => i.MatchLdloc(out xs), i => i.MatchLdloc(out slot), i => i.MatchLdelemI4(),
			i => i.MatchAdd(), i => i.MatchConvR4(), i => i.MatchLdloc(out top), i => i.MatchLdloc(out spacing),
			i => i.MatchLdloc(slot), i => i.MatchMul(), i => i.MatchAdd(), i => i.MatchConvR4(),
			i => i.MatchLdloc(out size), i => i.MatchLdfld<Vector2>("Y"), i => i.MatchLdloc(out scales),
			i => i.MatchLdloc(slot), i => i.MatchLdelemR4(), i => i.MatchMul(), i => i.MatchAdd(), i => i.MatchLdloc(out ys))
			|| !geometry.TryGotoPrev(MoveType.After,
				i => i.Operand is MethodReference method && method.Name == "MeasureString", i => i.MatchStloc(size))) {
			MobileControlsSession.Logger.Warn("Native title geometry unavailable; title editing disabled.");
			return;
		}
		foreach (int local in new[] { slot, size, centerX, top, spacing, xs, ys, scales })
			geometry.Emit(OpCodes.Ldloc, il.Body.Variables[local]);
		geometry.EmitDelegate<PositionEntry>(ApplyEntryLayout);
		// Vanilla multiplies the right half of the hit box by the entry scale twice.
		// For edited slots the measured width already includes the saved scale.
		if (geometry.TryGotoNext(MoveType.After,
			i => i.MatchLdfld<Vector2>("X"), i => i.MatchLdcR4(.5f), i => i.MatchMul(),
			i => i.MatchLdloc(scales), i => i.MatchLdloc(slot), i => i.MatchLdelemR4())) {
			geometry.Emit(OpCodes.Ldloc, il.Body.Variables[slot]);
			geometry.EmitDelegate<Func<float, int, float>>((scale, index) =>
				titleEditable && (uint)index < MobileTitleLayout.Regions.Length
				&& (MobileTitleEditor.Draft ?? MobileJoystickConfig.Instance?.InterfaceLayout)?.Has(MobileTitleLayout.Regions[index]) == true
					? 1f : scale);
		}
		geometryAvailable = true;
	}

	private bool geometryAvailable;

	private void ApplyEntryLayout(int slot, Vector2 size, int centerX, int top, int spacing, int[] xOffsets, int[] yOffsets, float[] scales)
	{
		if (!titleEditable || slot < 0 || slot >= MobileTitleLayout.Regions.Length) return;
		var region = MobileTitleLayout.Regions[slot];
		var profile = MobileTitleEditor.Draft ?? MobileJoystickConfig.Instance?.InterfaceLayout;
		bool customized = profile?.Has(region) == true;
		if (!MobileTitleEditor.Active && !customized) return;
		int width = Math.Max(1, (int)MathF.Round(size.X * scales[slot]));
		int height = Math.Max(1, (int)MathF.Round(50 * scales[slot])); // Native menu hit height.
		var defaults = new Rectangle(centerX + xOffsets[slot] - width / 2, top + spacing * slot + yOffsets[slot], width, height);
		MobileTitleLayout.RecordBounds(slot, defaults, Main.screenWidth, Main.screenHeight);
		if (!customized) return;
		var bounds = MobileTitleLayout.Bounds(region, Main.screenWidth, Main.screenHeight, profile);
		xOffsets[slot] += bounds.Center.X - defaults.Center.X;
		yOffsets[slot] += bounds.Top - defaults.Top;
		scales[slot] *= bounds.Width / (float)defaults.Width;
	}

	private void DrawMenu(On_Main.orig_DrawMenu orig, Main main, GameTime time)
	{
		MobileTitleEditor.BeginFrame();
		titleEditable = false;
		titleFrame = Main.gameMenu && Main.menuMode == 0;
		bool fromTitle = titleFrame && !MobileTitleSettingsSystem.Active;
		if (fromTitle && MobileTitleEditor.Active) {
			bool pressed = Main.mouseLeft;
			Main.mouseLeft = false;
			try { orig(main, time); }
			finally { Main.mouseLeft = pressed; }
		} else orig(main, time);
		if (titleFrame) CompletedDraws++;
		if (!MobileMenuSystem.PreferOriginalSettings && UiTextureAssets.Available && fromTitle && Main.gameMenu && Main.menuMode == 11
			&& MobileJoystickConfig.Instance?.EnableMobileControls == true && !MobileJoystickInput.UseNativeInterface)
			MobileTitleSettingsSystem.Open();
		if (MobileTitleSettingsSystem.Active) {
			MobileTitleSettingsSystem.DrawOverlay();
			if (MobileTitleSettingsSystem.Active) MobileTitleEditor.AfterScreen(MobileInterfaceRegion.SettingsMenu);
		} else if (geometryAvailable && titleEditable && Main.gameMenu && Main.menuMode == 0) {
			MobileTitleEditor.AfterScreen(MobileInterfaceRegion.TitleSinglePlayer);
		}
	}
}
