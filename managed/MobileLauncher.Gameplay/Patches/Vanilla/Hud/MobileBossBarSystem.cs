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
using Terraria.GameContent;
using Terraria.GameContent.UI.BigProgressBar;
using Terraria.GameInput;
using Terraria.DataStructures;
using Terraria.ModLoader;

namespace MobileJoystick;

// Keep tML's tracker and every provider's drawing callbacks. Project the active bar
// around touch controls (or a locked HUD editor slot), and in Adaptive mode route
// each boss to the best available style (custom ModBossBar -> Infernum/Calamity -> Adaptive).
internal sealed class MobileBossBarSystem : MobileSystem
{
	private sealed record ModStyleProvider(Type StyleType, ModBossBarStyle Style, IList Bars, FieldInfo NpcIndexField,
		bool IsInfernum, FieldInfo PhaseInfosField, PropertyInfo CanUseCustomAIsProp, FieldInfo OneToManyField);

	private readonly List<Rectangle> obstacles = new(64);
	private readonly Dictionary<Type, bool> supported = new();
	private readonly Dictionary<Type, bool> customBarCache = new();
	private readonly List<Hook> hooks = new();
	private readonly MobileBossBarPalette palette = new();
	private readonly MobileBossBarRenderer renderer = new();
	private Type vanilla;
	private ModStyleProvider infernumProvider, calamityProvider;
	private Type adaptiveStyle;
	private bool installed, drawingStandard, adaptiveBarsOwned;
	private int activeNpcIndex = -1;
	private Rectangle lastBossBounds;
	private ulong lastBossFrame;

	[UnsafeAccessor(UnsafeAccessorKind.Field, Name = "_currentBar")]
	private static extern ref IBigProgressBar CurrentBar(BigProgressBarSystem system);

	[UnsafeAccessor(UnsafeAccessorKind.Field, Name = "_info")]
	private static extern ref BigProgressBarInfo CurrentInfo(BigProgressBarSystem system);

	public override void PostSetupContent()
	{
		if (Main.dedServ) return;
		try {
			vanilla = typeof(BossBarLoader).Assembly.GetType("Terraria.ModLoader.Default.DefaultBossBarStyle");
			bool hasFields = typeof(BigProgressBarSystem).GetField("_currentBar",
				BindingFlags.NonPublic | BindingFlags.Instance)?.FieldType == typeof(IBigProgressBar) &&
				typeof(BigProgressBarSystem).GetField("_info",
				BindingFlags.NonPublic | BindingFlags.Instance)?.FieldType == typeof(BigProgressBarInfo);
			if (vanilla != null && hasFields) {
				On_BigProgressBarSystem.Update += UpdateStandard;
				On_BigProgressBarSystem.Draw += DrawStandard;
				On_Main.DrawInvasionProgress += DrawInvasion;
				installed = true;
				var draw = typeof(BossBarLoader).GetMethod(nameof(BossBarLoader.DrawFancyBar_TML),
					new[] { typeof(SpriteBatch), typeof(BossBarDrawParams) });
				if (draw != null) hooks.Add(new Hook(draw,
					(Action<Action<SpriteBatch, BossBarDrawParams>, SpriteBatch, BossBarDrawParams>)DrawFancy));
			}
		}
		catch (Exception e) {
			MobileControlsSession.Logger.Warn("Could not bind standard boss bar placement", e);
		}
		infernumProvider = Bind("InfernumMode", new Version(2, 0, 1, 35), "InfernumMode.Content.BossBars.BossBarManager",
			"ActiveBossBars", "InfernumMode.Content.BossBars.BaseBossBar", true);
		calamityProvider = Bind("CalamityMod", new Version(2, 2, 4), "CalamityMod.UI.BossHealthBarManager",
			"Bars", "CalamityMod.UI.BossHealthBarManager+BossHPUI", false);
	}

	public override void PostUpdateInput() => palette.Update();

	public override void OnWorldUnload()
	{
		palette.Dispose();
		renderer.Reset();
		lastBossBounds = Rectangle.Empty;
		ClearAdaptiveBars();
	}

	public override void Unload()
	{
		if (installed) {
			On_BigProgressBarSystem.Update -= UpdateStandard;
			On_BigProgressBarSystem.Draw -= DrawStandard;
			On_Main.DrawInvasionProgress -= DrawInvasion;
		}
		installed = false;
		ClearAdaptiveBars();
		foreach (var hook in hooks) hook.Dispose();
		hooks.Clear();
		palette.Dispose();
		renderer.Reset();
		supported.Clear();
		customBarCache.Clear();
		obstacles.Clear();
		infernumProvider = calamityProvider = null;
		adaptiveStyle = null;
	}

	private ModStyleProvider ActiveModProvider => infernumProvider ?? calamityProvider;

	private bool AdaptiveRoutingEnabled =>
		!MobileJoystickInput.UseNativeInterface && BossBarLoader.CurrentStyle?.GetType() == vanilla &&
		MobileJoystickConfig.Instance is { EnableMobileControls: true, BossBarMode: MobileBossBarMode.Adaptive };

	private void ClearAdaptiveBars()
	{
		if (!adaptiveBarsOwned) return;
		try {
			infernumProvider?.Bars.Clear();
			calamityProvider?.Bars.Clear();
		}
		catch { }
		adaptiveBarsOwned = false;
	}

	private static ModBossBarStyle FindRegisteredStyle(Type styleType)
	{
		if (typeof(BossBarLoader).GetField("bossBarStyles", BindingFlags.Static | BindingFlags.NonPublic | BindingFlags.Public)
			?.GetValue(null) is not IList styles) return null;
		foreach (object item in styles)
			if (item is ModBossBarStyle style && style.GetType() == styleType) return style;
		return null;
	}

	// These providers suppress the standard draw and maintain their own lists.
	// Bind the exact row method once per load. No mod assembly is referenced at build time.
	private ModStyleProvider Bind(string name, Version version, string styleName, string listName, string rowName, bool infernum)
	{
		try {
			if (!ModLoader.TryGetMod(name, out var mod)) return null;
			if (mod.Version.Major != version.Major || mod.Version.Minor != version.Minor) {
				MobileControlsSession.Logger.Warn($"Skipping {name} {mod.Version} boss bar adapter (expected {version.Major}.{version.Minor}.x)");
				return null;
			}
			Type style = mod.Code.GetType(styleName);
			Type row = mod.Code.GetType(rowName);
			if (style == null || row == null || !typeof(ModBossBarStyle).IsAssignableFrom(style)) return null;
			var method = row.GetMethod("Draw", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic,
				null, new[] { typeof(SpriteBatch), typeof(int), typeof(int) }, null);
			if (method?.ReturnType != typeof(void) ||
				style.GetField(listName, BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic)?.GetValue(null)
					is not IList bars) return null;
			if (mod.Version != version)
				MobileControlsSession.Logger.Info($"Bound {name} {mod.Version} boss bar adapter (verified against {version})");
			var adapter = new StackAdapter(this, style, bars, infernum);
			hooks.Add(new Hook(method, (Action<Action<object, SpriteBatch, int, int>, object, SpriteBatch, int, int>)adapter.Draw));

			var registered = FindRegisteredStyle(style);
			var npcField = row.GetField("NPCIndex", BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic);
			if (registered == null || npcField?.FieldType != typeof(int)) return null;
			FieldInfo phaseField = infernum ? style.GetField("PhaseInfos", BindingFlags.Static | BindingFlags.NonPublic | BindingFlags.Public) : null;
			PropertyInfo customAiProp = infernum ? mod.GetType().GetProperty("CanUseCustomAIs", BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic) : null;
			Type calManager = infernum && ModLoader.TryGetMod("CalamityMod", out var calMod)
				? calMod.Code.GetType("CalamityMod.UI.BossHealthBarManager")
				: style;
			FieldInfo oneToManyField = calManager?.GetField("OneToMany", BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic);
			return new ModStyleProvider(style, registered, bars, npcField, infernum, phaseField, customAiProp, oneToManyField);
		}
		catch (Exception e) {
			MobileControlsSession.Logger.Warn($"Leaving {name} boss bars at their original position", e);
			return null;
		}
	}

	private bool HasCustomModBar(NPC npc)
	{
		if (npc == null || !npc.active || npc.BossBar is not ModBossBar modBar) return false;
		if (BossBarLoader.GetTexture(modBar) != BossBarLoader.VanillaBossBarTexture) return true;
		// Infernum/Calamity vanilla-style ModBossBars (e.g. BereftVassalBossBar, SlimeGodBossBar)
		// have no custom frame artwork; let their own BossBarManager handle them in Adaptive mode.
		if (modBar.Mod?.Name is "CalamityMod" or "InfernumMode") return false;
		Type type = modBar.GetType();
		if (customBarCache.TryGetValue(type, out bool custom)) return custom;
		return customBarCache[type] = DeclaresCustomDraw(type);
	}

	internal static bool DeclaresCustomDraw(Type type)
	{
		if (!typeof(ModBossBar).IsAssignableFrom(type)) return false;
		for (var t = type; t != typeof(ModBossBar); t = t.BaseType) {
			foreach (var method in t.GetMethods(BindingFlags.Public | BindingFlags.Instance | BindingFlags.DeclaredOnly))
				if (method.Name is nameof(ModBossBar.PreDraw) or nameof(ModBossBar.PostDraw)) return true;
		}
		return false;
	}

	private bool PrefersModProvider(NPC npc, ModStyleProvider provider)
	{
		if (npc == null || !npc.active || HasCustomModBar(npc)) return false;
		string modName = npc.ModNPC?.Mod?.Name;
		if (modName is "CalamityMod" or "InfernumMode") return true;
		if (provider.IsInfernum && provider.PhaseInfosField?.GetValue(null) is IDictionary phases &&
			phases.Contains(npc.type) && provider.CanUseCustomAIsProp?.GetValue(null) is true)
			return true;
		return false;
	}

	private static int RowNpcIndex(ModStyleProvider provider, object row)
		=> row != null && provider.NpcIndexField.GetValue(row) is int idx ? idx : -1;

	private void UpdateStandard(On_BigProgressBarSystem.orig_Update next, BigProgressBarSystem system)
	{
		var provider = ActiveModProvider;
		if (!AdaptiveRoutingEnabled || provider == null) {
			ClearAdaptiveBars();
			next(system);
			return;
		}
		next(system);
		bool anyPreferred = false;
		for (int i = 0; i < Main.maxNPCs; i++) {
			NPC npc = Main.npc[i];
			if (npc != null && npc.active && PrefersModProvider(npc, provider)) {
				anyPreferred = true;
				break;
			}
		}
		if (!anyPreferred && provider.Bars.Count == 0) {
			adaptiveBarsOwned = false;
			return;
		}
		try {
			provider.Style.Update(CurrentBar(system), ref CurrentInfo(system));
			// Prune any NPC that owns a custom ModBossBar (or shouldn't use this mod style)
			// so Mutant / Avatar / Nebuleus keep their own bars with zero double-drawing.
			for (int i = provider.Bars.Count - 1; i >= 0; i--) {
				int idx = RowNpcIndex(provider, provider.Bars[i]);
				if (idx < 0 || idx >= Main.maxNPCs) continue;
				NPC npc = Main.npc[idx];
				if (npc != null && npc.active && !PrefersModProvider(npc, provider))
					provider.Bars.RemoveAt(i);
			}
			adaptiveBarsOwned = provider.Bars.Count > 0;
		}
		catch (Exception e) {
			MobileControlsSession.Logger.Warn("Adaptive mod boss bar update failed; falling back to standard bar", e);
			ClearAdaptiveBars();
		}
	}

	private void DrawFancy(Action<SpriteBatch, BossBarDrawParams> next, SpriteBatch batch, BossBarDrawParams data)
	{
		var config = MobileJoystickConfig.Instance;
		if (drawingStandard && !MobileJoystickInput.UseNativeInterface && batch == Main.spriteBatch && config is { EnableMobileControls: true } &&
			config.BossBarMode is MobileBossBarMode.Adaptive or MobileBossBarMode.Compact &&
			data.BarColor == Color.White && data.BarTexture == BossBarLoader.VanillaBossBarTexture?.Value) {
			Color accent = palette.SampleColor(data.IconTexture, data.IconFrame);
			if (renderer.Draw(batch, data, config.BossBarMode, activeNpcIndex, accent)) return;
		}
		next(batch, data);
	}

	internal sealed class StackAdapter(MobileBossBarSystem owner, Type style, IList bars, bool infernum)
	{
		private int cachedCount, cachedX, cachedBaseY;
		private bool cachedOk;
		private Matrix cachedProjection;

		internal void Draw(Action<object, SpriteBatch, int, int> next, object row, SpriteBatch batch, int x, int y)
		{
			bool styleMatches = BossBarLoader.CurrentStyle?.GetType() == style || owner.adaptiveStyle == style;
			int baseX = Main.screenWidth - (infernum ? 220 : 420);
			// Accept both normal and event-shifted (-250) anchors; leave custom mod positions alone.
			if (!styleMatches || (x != baseX && x != baseX - 250) ||
				!TryGroup(infernum, bars.Count, bars.IndexOf(row), x, y, out var size, out var center)) {
				next(row, batch, x, y);
				return;
			}
			int index = bars.IndexOf(row);
			int step = infernum ? 110 : 70;
			int baseY = y + index * step;
			Matrix projection;
			bool ok;
			if (index > 0 && cachedCount == bars.Count && cachedX == x && cachedBaseY == baseY) {
				ok = cachedOk;
				projection = cachedProjection;
			}
			else {
				Point singleSize = new(infernum ? 352 : 400, infernum ? 104 : 82);
				ok = owner.TryProjection(batch, singleSize, size, center, out projection);
				cachedCount = bars.Count;
				cachedX = x;
				cachedBaseY = baseY;
				cachedOk = ok;
				cachedProjection = projection;
			}
			if (!ok) {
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

	private bool ProviderCoversNpc(ModStyleProvider provider, int npcIndex, NPC tracked)
	{
		if (provider == null || provider.Bars.Count == 0) return false;
		if (npcIndex >= 0) {
			for (int i = 0; i < provider.Bars.Count; i++)
				if (RowNpcIndex(provider, provider.Bars[i]) == npcIndex) return true;
		}
		if (tracked == null || !tracked.active) return false;
		// Suppress excluded/secondary parts (e.g. SlimeGodCore, Artemis, Ares arms, worm bodies)
		// whenever the active Calamity/Infernum provider is already drawing their boss stack.
		if (PrefersModProvider(tracked, provider)) return true;
		if (provider.OneToManyField?.GetValue(null) is Dictionary<int, int[]> oneToMany) {
			for (int i = 0; i < provider.Bars.Count; i++) {
				int idx = RowNpcIndex(provider, provider.Bars[i]);
				if (idx < 0 || idx >= Main.maxNPCs) continue;
				NPC barNpc = Main.npc[idx];
				if (barNpc != null && barNpc.active && oneToMany.TryGetValue(barNpc.type, out int[] group) &&
					Array.IndexOf(group, tracked.type) >= 0)
					return true;
			}
		}
		return false;
	}

	private void DrawStandard(On_BigProgressBarSystem.orig_Draw next, BigProgressBarSystem system, SpriteBatch batch)
	{
		var info = CurrentInfo(system);
		int npcIndex = info.npcIndexToAimAt;
		NPC tracked = npcIndex >= 0 && npcIndex < Main.maxNPCs ? Main.npc[npcIndex] : null;
		var provider = ActiveModProvider;
		bool drewAdaptiveMod = false;
		if (AdaptiveRoutingEnabled && provider != null && provider.Bars.Count > 0) {
			adaptiveStyle = provider.StyleType;
			try {
				provider.Style.Draw(batch, CurrentBar(system), info);
				drewAdaptiveMod = true;
			}
			catch (Exception e) {
				MobileControlsSession.Logger.Warn("Adaptive mod boss bar draw failed; falling back to standard bar", e);
				ClearAdaptiveBars();
			}
			finally { adaptiveStyle = null; }
		}

		// If the mod style already drew this NPC (or its multi-part boss group, e.g. Slime God / Exo Mechs / Moon Lord),
		// skip vanilla drawing so two boss bars are never shown for the same fight.
		if (drewAdaptiveMod && ProviderCoversNpc(provider, npcIndex, tracked)) return;

		bool standard = BossBarLoader.CurrentStyle?.GetType() == vanilla && CurrentBar(system) is { } bar && IsStandard(bar.GetType());
		if (!standard) {
			next(system, batch);
			return;
		}

		var mode = MobileJoystickConfig.Instance?.BossBarMode ?? MobileBossBarMode.Adaptive;
		bool customTracked = HasCustomModBar(tracked);
		MobileBossBarMode effectiveMode = customTracked ? MobileBossBarMode.Default : mode;
		Point size = StandardSourceSize(effectiveMode);
		Vector2 center = StandardSourceCenter(effectiveMode);

		activeNpcIndex = npcIndex;
		try {
			if (!TryProjection(batch, size, size, center, out var projection)) {
				drawingStandard = true;
				try { next(system, batch); }
				finally { drawingStandard = false; }
				return;
			}
			// Keep BarCenter and the provider's local coordinates consistent across
			// PreDraw, vanilla fallback, shield/text, and PostDraw, even after a veto.
			using var state = new MobileItemDrawing(batch, projection);
			MobileItemDrawing.RestartWithTransform(batch, projection);
			drawingStandard = true;
			try { next(system, batch); }
			finally { drawingStandard = false; }
		}
		finally { activeNpcIndex = -1; }
	}

	private static Point StandardSourceSize(MobileBossBarMode mode) => mode switch {
		MobileBossBarMode.Compact => new Point(430, 44),
		MobileBossBarMode.Adaptive => new Point(516, 98),
		_ => new Point(516, 70)
	};

	private static Vector2 StandardSourceCenter(MobileBossBarMode mode) => mode switch {
		MobileBossBarMode.Compact => Main.ScreenSize.ToVector2() * new Vector2(.5f, 1f) - new Vector2(0, 50),
		MobileBossBarMode.Adaptive => Main.ScreenSize.ToVector2() * new Vector2(.5f, 1f) - new Vector2(0, 66),
		_ => Main.ScreenSize.ToVector2() * new Vector2(.5f, 1f) - new Vector2(0, 56)
	};

	private bool IsStandard(Type type)
	{
		if (type.Assembly == typeof(BigProgressBarSystem).Assembly) return true;
		if (supported.TryGetValue(type, out bool ok)) return ok;
		return supported[type] = UsesStandardFrame(type);
	}

	internal static bool UsesStandardFrame(Type type)
	{
		if (!typeof(ModBossBar).IsAssignableFrom(type)) return false;
		// Verified custom renderers that draw a standard 456x22 frame centered at drawParams.BarCenter
		// without owning a full-screen RenderTarget (NamelessBossBar is intentionally excluded).
		if (type.FullName is
			"FargowiltasSouls.Content.BossBars.MutantBossBar" or
			"FargowiltasSouls.Content.BossBars.AbominationnBossBar" or
			"FargowiltasSouls.Content.BossBars.DevianttBossBar" or
			"FargowiltasSouls.Content.BossBars.BaronBossBar" or
			"FargowiltasSouls.Content.BossBars.TrojanSquirrelBossBar" or
			"NoxusBoss.Content.NPCs.Bosses.Avatar.SpecificEffectManagers.AvatarBossBar" or
			"NoxusBoss.Content.NPCs.Bosses.Draedon.SpecificEffectManagers.MarsBossBar") return true;
		return !DeclaresCustomDraw(type);
	}

	private static Point ActiveSingleSize(MobileBossBarMode mode)
	{
		string name = BossBarLoader.CurrentStyle?.GetType().FullName;
		if (name == "InfernumMode.Content.BossBars.BossBarManager") return new Point(352, 104);
		if (name == "CalamityMod.UI.BossHealthBarManager") return new Point(400, 82);
		return StandardSourceSize(mode);
	}

	private static Rectangle SafeViewport(int w, int h, int edgePadding)
	{
		var screen = new MobileInventoryLayout(w, h, edgePadding);
		Rectangle safe = screen.SafeViewport;
		safe.Inflate(-screen.SideInset, -screen.TopInset);
		return safe;
	}

	private static void CollectObstacles(List<Rectangle> list, MobileJoystickConfig config, int w, int h, bool includeActiveGestures)
	{
		list.Clear();
		var layout = includeActiveGestures
			? MobileJoystickInput.Layout
			: MobileJoystickLayout.CreateControlsLayout(config, w, h);
		if (layout.Sticks != null) {
			for (int i = 0; i < layout.Sticks.Count; i++) {
				var stick = layout.Sticks[i];
				if (!includeActiveGestures || MobileJoystickInput.IsStickAvailable(stick))
					list.Add(MobileBossBarLayout.Around(stick.Center, new Vector2(stick.Radius * 2.1f)));
			}
		}
		if (layout.Buttons != null) {
			foreach (var button in layout.Buttons) {
				if (includeActiveGestures && !MobileJoystickInput.IsButtonAvailable(button) && !MobileKeyboardButton.IsDedicated(button)) continue;
				float expansion = 1f;
				if (includeActiveGestures && button.Launcher?.Type == "radialmenu" && MobileJoystickInput.LauncherState(button.Id) != null)
					expansion = button.Launcher.Number("expandedScale", 2.5f);
				list.Add(MobileBossBarLayout.ButtonBounds(button, expansion));
			}
		}
		if (includeActiveGestures) {
			foreach (var radial in MobileJoystickInput.ActiveRadials)
				list.Add(MobileBossBarLayout.Around(radial.Button.Center, new Vector2(radial.OuterRadius * 2)));
		}
		var hotbar = MobileJoystickLayout.CreateHotbarLayout(config, w, h);
		if (hotbar.Bounds.Width > 0 && hotbar.Bounds.Height > 0)
			list.Add(hotbar.Bounds);
	}

	private static readonly List<Rectangle> editorObstacles = new(64);

	internal static Rectangle DefaultEditorBounds(int width, int height)
	{
		if (width <= 0 || height <= 0) return Rectangle.Empty;
		var config = MobileJoystickConfig.Instance ?? new MobileJoystickConfig();
		Point single = ActiveSingleSize(config.BossBarMode);
		Rectangle safe = SafeViewport(width, height, config.EdgePadding);
		CollectObstacles(editorObstacles, config, width, height, includeActiveGestures: false);
		float uiScale = Main.instance != null ? MobileUiScale.GameplayLayerScale : Math.Max(.5f, Main.UIScale);
		if (MobileBossBarLayout.TryFit(safe, single, config.BossBarWidth, uiScale,
			CollectionsMarshal.AsSpan(editorObstacles), out var placement, config.BossBarLift))
			return placement.Bounds;
		float scale = Math.Max(.55f, safe.Width * MobileBossBarLayout.Width(config.BossBarWidth) / single.X);
		int bw = Math.Clamp((int)MathF.Ceiling(single.X * scale), 1, Math.Max(1, safe.Width));
		int bh = Math.Clamp((int)MathF.Ceiling(single.Y * scale), 1, Math.Max(1, safe.Height));
		int gap = Math.Max(4, (int)MathF.Ceiling(safe.Height * .015f));
		int bottom = safe.Bottom - Math.Max(gap * 2, (int)MathF.Round(safe.Height * MobileBossBarLayout.Lift(config.BossBarLift)));
		return new Rectangle(safe.Center.X - bw / 2, Math.Max(safe.Top, bottom - bh), bw, bh);
	}

	internal static void DrawEditorPreview(SpriteBatch batch)
	{
		int w = PlayerInput.RealScreenWidth, h = PlayerInput.RealScreenHeight;
		if (w <= 0 || h <= 0) return;
		var defaults = DefaultEditorBounds(w, h);
		if (defaults.IsEmpty) return;
		var config = MobileJoystickConfig.Instance ?? new MobileJoystickConfig();
		var draft = MobileMenuSystem.InterfaceLayoutDraft ?? config.InterfaceLayout;
		var viewport = new Rectangle(0, 0, w, h);
		Rectangle bounds = draft?.Has(MobileInterfaceRegion.BossBar) == true
			? MobileInterfaceLayoutProfile.Transform(draft.Get(MobileInterfaceRegion.BossBar), defaults, defaults, viewport, viewport)
			: defaults;
		MobileMenuSystem.RecordHudRegion(MobileInterfaceRegion.BossBar, bounds);
		MobileBossBarRenderer.DrawEditorPreview(batch, bounds, config.BossBarMode);
	}

	private void DrawInvasion(On_Main.orig_DrawInvasionProgress next)
	{
		if (Main.invasionProgress == -1 || Main.invasionProgressMode == 0 ||
			(Main.invasionProgressAlpha <= 0f && Main.invasionProgressDisplayLeft <= 0) ||
			!TryInvasionProjection(Main.spriteBatch, out var projection)) {
			next();
			return;
		}
		var batch = Main.spriteBatch;
		using var state = new MobileItemDrawing(batch, projection);
		MobileItemDrawing.RestartWithTransform(batch, projection);
		next();
	}

	private bool TryInvasionProjection(SpriteBatch batch, out Matrix projection)
	{
		projection = default;
		if (MobileJoystickConfig.Instance is not { EnableMobileControls: true, FitBossBars: true } config ||
			!MobileJoystickInput.EnabledThisFrame || MobileJoystickInput.ControlsHidden ||
			MobileJoystickInput.UseNativeInterface || Main.gameMenu ||
			Main.playerInventory || Main.mapFullscreen || Main.ingameOptionsWindow || Main.hideUI ||
			batch != Main.spriteBatch || batch == null || !MobileItemDrawing.Begun(batch)) return false;

		var layout = MobileJoystickInput.Layout;
		int w = PlayerInput.RealScreenWidth, h = PlayerInput.RealScreenHeight;
		if (w <= 0 || h <= 0 || layout.Buttons == null || layout.Sticks == null ||
			batch.GraphicsDevice.Viewport.Bounds != new Rectangle(0, 0, w, h)) return false;
		Matrix matrix = MobileItemDrawing.Transform(batch);
		if (matrix != Main.UIScaleMatrix && matrix != Matrix.Identity) return false;

		Rectangle safe = SafeViewport(w, h, config.EdgePadding);
		CollectObstacles(obstacles, config, w, h, includeActiveGestures: true);
		if (!lastBossBounds.IsEmpty && Main.GameUpdateCount >= lastBossFrame && Main.GameUpdateCount - lastBossFrame <= 2)
			obstacles.Add(lastBossBounds);

		// Vanilla invasion widget draws a 200x45 progress box at (W-120, H-40) with a title banner above it.
		Point size = new(220, 96);
		Vector2 center = new(Main.screenWidth - 120f, Main.screenHeight - 64f);
		float maxRatio = Math.Clamp(size.X * Math.Max(.85f, matrix.M11) / Math.Max(1f, safe.Width), .16f, .24f);
		if (!MobileBossBarLayout.TryFit(safe, size, maxRatio, matrix.M11,
			CollectionsMarshal.AsSpan(obstacles), out var placement, config.BossBarLift)) return false;
		projection = placement.Transform(center);
		return true;
	}

	private bool TryProjection(SpriteBatch batch, Point singleSize, Point size, Vector2 center, out Matrix projection)
	{
		projection = default;
		if (MobileJoystickConfig.Instance is not { EnableMobileControls: true } config ||
			!MobileJoystickInput.EnabledThisFrame || MobileJoystickInput.ControlsHidden ||
			MobileJoystickInput.UseNativeInterface || Main.gameMenu ||
			Main.playerInventory || Main.mapFullscreen || Main.ingameOptionsWindow || Main.hideUI ||
			batch != Main.spriteBatch || batch == null || !MobileItemDrawing.Begun(batch)) return false;

		var profile = MobileMenuSystem.InterfaceLayoutDraft ?? config.InterfaceLayout;
		bool pinned = profile?.Has(MobileInterfaceRegion.BossBar) == true;
		if (!config.FitBossBars && !pinned) return false;

		var layout = MobileJoystickInput.Layout;
		int w = PlayerInput.RealScreenWidth, h = PlayerInput.RealScreenHeight;
		if (w <= 0 || h <= 0 || layout.Buttons == null || layout.Sticks == null ||
			batch.GraphicsDevice.Viewport.Bounds != new Rectangle(0, 0, w, h)) return false;
		Matrix matrix = MobileItemDrawing.Transform(batch);
		if (matrix != Main.UIScaleMatrix && matrix != Matrix.Identity) return false;

		Rectangle safe = SafeViewport(w, h, config.EdgePadding);
		if (pinned) {
			Rectangle defaults = DefaultEditorBounds(w, h);
			if (!MobileBossBarLayout.TryPin(new Rectangle(0, 0, w, h), safe, defaults, singleSize, size,
				profile.Get(MobileInterfaceRegion.BossBar), out var pinnedPlacement)) return false;
			lastBossBounds = pinnedPlacement.Bounds;
			lastBossFrame = Main.GameUpdateCount;
			projection = pinnedPlacement.Transform(center);
			return true;
		}

		CollectObstacles(obstacles, config, w, h, includeActiveGestures: true);
		if (!MobileBossBarLayout.TryFit(safe, size, config.BossBarWidth, matrix.M11,
			CollectionsMarshal.AsSpan(obstacles), out var placement, config.BossBarLift)) return false;
		lastBossBounds = placement.Bounds;
		lastBossFrame = Main.GameUpdateCount;
		projection = placement.Transform(center);
		return true;
	}
}
