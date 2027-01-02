using System;
using Mono.Cecil.Cil;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using MonoMod.Cil;
using Terraria;
using Terraria.GameContent;
using Terraria.GameContent.UI.ResourceSets;
using Terraria.GameInput;
using Terraria.ModLoader;

namespace MobileJoystick;

// Reserve space for the toolbar while keeping vanilla resource styles and overlays.
public partial class MobileResourceLayoutSystem : MobileSystem
{
	private const float MeterScale = 1.10f * 1.20f * 1.20f;
	private const int StarsPerRow = 2, StarColumnPitch = 32, ClassicStarPitch = 28;
	private const float HeartScale = .75f * MeterScale, StarScale = .78f * MeterScale, BuffScale = 1f;
	private const float InfoScale = 1.06f;
	private const int InfoRowHeight = 24, InfoIconSize = 16, InfoLabelGap = 6;
	private const float BuffHoverMultiplier = 1.125f; // A 32-unit icon grows to 36 within its 38-unit cell.
	private static bool drawingHudBuffs, drawingHudInfo;
	private static bool HudLayoutEnabled => MobileJoystickInput.EnabledThisFrame || MobileMenuSystem.DrawingEditorHud;
	private static bool ReserveToolbar => !MobileJoystickInput.ControlsHidden
		&& (HudLayoutEnabled || MobileChatSystem.IsOpen && MobileJoystickConfig.Instance.ShowTopButtons);

	public override void Load()
	{
		if (Main.dedServ) {
			return;
		}
		On_FancyClassicPlayerResourcesDisplaySet.DrawLifeBar += DrawFancyLife;
		IL_FancyClassicPlayerResourcesDisplaySet.DrawLifeBar += ArrangeFancyHearts;
		On_FancyClassicPlayerResourcesDisplaySet.DrawManaBar += DrawFancyMana;
		IL_FancyClassicPlayerResourcesDisplaySet.DrawManaBar += WrapFancyStars;
		IL_ClassicPlayerResourcesDisplaySet.DrawMana += WrapClassicStars;
		On_ClassicPlayerResourcesDisplaySet.DrawLife += DrawClassicLife;
		On_ClassicPlayerResourcesDisplaySet.DrawMana += DrawClassicMana;
		On_ClassicPlayerResourcesDisplaySet.TryToHover += HoverClassic;
		IL_HorizontalBarsPlayerResourcesDisplaySet.Draw += FindHorizontalBars;
		On_HorizontalBarsPlayerResourcesDisplaySet.Draw += DrawBars;
		On_Main.DrawInterface_Resources_Buffs += DrawHudBuffs;
		On_Main.DrawInterface_28_InfoAccs += DrawInfoAccs;
		On_Main.DrawBuffIcon += DrawBuffIcon;
		On_Player.DelBuff += TraceTableBuff;
		IL_Main.DrawBuffIcon += ScaleBuffContents;
		On_Main.GetInfoAccIconPosition += PositionInfoIcon;
		IL_Main.DrawInfoAccs += AlignInfoLabel;
	}

	public override void Unload()
	{
		if (Main.dedServ) {
			return;
		}
		On_FancyClassicPlayerResourcesDisplaySet.DrawLifeBar -= DrawFancyLife;
		IL_FancyClassicPlayerResourcesDisplaySet.DrawLifeBar -= ArrangeFancyHearts;
		On_FancyClassicPlayerResourcesDisplaySet.DrawManaBar -= DrawFancyMana;
		IL_FancyClassicPlayerResourcesDisplaySet.DrawManaBar -= WrapFancyStars;
		IL_ClassicPlayerResourcesDisplaySet.DrawMana -= WrapClassicStars;
		On_ClassicPlayerResourcesDisplaySet.DrawLife -= DrawClassicLife;
		On_ClassicPlayerResourcesDisplaySet.DrawMana -= DrawClassicMana;
		On_ClassicPlayerResourcesDisplaySet.TryToHover -= HoverClassic;
		On_HorizontalBarsPlayerResourcesDisplaySet.Draw -= DrawBars;
		IL_HorizontalBarsPlayerResourcesDisplaySet.Draw -= FindHorizontalBars;
		horizontalHookAvailable = false;
		On_Main.DrawInterface_Resources_Buffs -= DrawHudBuffs;
		On_Main.DrawInterface_28_InfoAccs -= DrawInfoAccs;
		On_Main.DrawBuffIcon -= DrawBuffIcon;
		On_Player.DelBuff -= TraceTableBuff;
		IL_Main.DrawBuffIcon -= ScaleBuffContents;
		On_Main.GetInfoAccIconPosition -= PositionInfoIcon;
		IL_Main.DrawInfoAccs -= AlignInfoLabel;
		infoAlignmentAvailable = false;
		drawingHudBuffs = false;
	}

	private readonly record struct ToolbarKey(MobileJoystickConfig Config, int Width, int Height, bool Overlay, float UiScaleWanted,
		float ControlScale, int EdgePadding, MobileControlLayoutMode Mode, bool ShowTopButtons, MobileHotbarMode Hotbar,
		MobileInterfaceLayoutProfile Profile, int ProfileVersion, MobileCustomPreset Preset, int PresetControlCount, float ToolbarY);
	private static bool hasCachedToolbar;
	private static ToolbarKey cachedToolbarKey;
	private readonly record struct ToolbarGeometry(Rectangle Bounds, Rectangle TopRow, Rectangle AlphaDown, Rectangle AlphaUp);
	private static ToolbarGeometry cachedToolbar;

	private static Rectangle Toolbar(int width, int height) => GetToolbar(width, height).Bounds;

	private static ToolbarGeometry GetToolbar(int width, int height)
	{
		var config = MobileJoystickConfig.Instance;
		bool overlay = MobileJoystickLayout.OverlayMapVisible;
		var profile = MobileMenuSystem.InterfaceLayoutDraft ?? config?.InterfaceLayout;
		var preset = MobileJoystickLayout.GetCustomPreset(config);
		var key = new ToolbarKey(config, width, height, overlay, Main.UIScaleWanted, config?.ControlScale ?? 1.8f,
			config?.EdgePadding ?? 18, config?.ControlLayout ?? default, config?.ShowTopButtons ?? false,
			config?.HotbarMode ?? default, profile, profile?.Version ?? 0,
			preset, preset?.Controls?.Count ?? 0, ToolbarCenterY(width, height));
		if (hasCachedToolbar && key.Equals(cachedToolbarKey) && !MobileMenuSystem.DrawingEditorHud && !MobileMenuSystem.EditingCustomControls) {
			return cachedToolbar;
		}
		Rectangle bounds = Rectangle.Empty, topRow = Rectangle.Empty, down = Rectangle.Empty, up = Rectangle.Empty;
		foreach (var button in MobileJoystickLayout.CreateControlsLayout(config, width, height).Buttons) {
			if (!MobileJoystickLayout.IsToolbarButton(button) || button.Center.X < width * .5f || button.Center.Y >= height * .25f) continue;
			var box = MobileControlGeometry.Bounds(button);
			bounds = bounds.IsEmpty ? box : Rectangle.Union(bounds, box);
			if (button.Action == MobileControlAction.MapAlphaDown) down = box;
			else if (button.Action == MobileControlAction.MapAlphaUp) up = box;
			else topRow = topRow.IsEmpty ? box : Rectangle.Union(topRow, box);
		}
		cachedToolbarKey = key;
		hasCachedToolbar = true;
		return cachedToolbar = new(bounds, topRow, down, up);
	}

	private static float RegionPixels(MobileInterfaceRegion region, int width, int height)
	{
		float ui = MobileUiScale.StatusPixels(width, height);
		if (region == MobileInterfaceRegion.InfoDisplays) {
			int rows = Math.Max(1, MobileInventorySystem.VisibleWorldInfoCount);
			return Math.Min(ui * InfoScale, height / (rows * (float)InfoRowHeight));
		}
		return ui * (region switch {
			MobileInterfaceRegion.Buffs => BuffScale,
			MobileInterfaceRegion.Mana when Main.ResourceSetsManager?.ActiveSet is not HorizontalBarsPlayerResourcesDisplaySet => StarScale,
			_ => HeartScale // The horizontal resource set stacks both meters on one grid.
		});
	}

	private static float LifeOffset(int width, Rectangle toolbar, float ui)
		=> toolbar.IsEmpty ? 0f : Math.Min(0f, 36f - (width - toolbar.Left) / ui);

	// The nearest free position can be at the intersection of edges from two different obstacles.
	// Include the screen edges, and prefer the least overlap if the requested size cannot fit.
	private static Rectangle FitHud(Rectangle box, ReadOnlySpan<Rectangle> obstacles, int width, int height, int gap,
		int insetX = 0, int insetY = 0)
	{
		int maxX = Math.Max(insetX, width - insetX - box.Width), maxY = Math.Max(insetY, height - insetY - box.Height);
		Span<int> xs = stackalloc int[3 + 2 * obstacles.Length], ys = stackalloc int[xs.Length];
		xs[0] = Math.Clamp(box.X, insetX, maxX); ys[0] = Math.Clamp(box.Y, insetY, maxY);
		xs[1] = insetX; ys[1] = insetY; xs[2] = maxX; ys[2] = maxY;
		int count = 3;
		foreach (var obstacle in obstacles) {
			if (obstacle.IsEmpty) continue;
			xs[count] = Math.Clamp(obstacle.Left - gap - box.Width, insetX, maxX);
			ys[count++] = Math.Clamp(obstacle.Top - gap - box.Height, insetY, maxY);
			xs[count] = Math.Clamp(obstacle.Right + gap, insetX, maxX);
			ys[count++] = Math.Clamp(obstacle.Bottom + gap, insetY, maxY);
		}
		var best = box;
		long minOverlap = long.MaxValue, minDistance = long.MaxValue;
		foreach (int x in xs[..count]) {
			foreach (int y in ys[..count]) {
				var candidate = new Rectangle(x, y, box.Width, box.Height);
				long dx = x - box.X, dy = y - box.Y, distance = dx * dx + dy * dy;
				if (minOverlap == 0 && distance >= minDistance) continue;
				long overlap = 0;
				foreach (var obstacle in obstacles) {
					if (obstacle.IsEmpty) continue;
					var padded = obstacle;
					padded.Inflate(gap, gap);
					var intersection = Rectangle.Intersect(candidate, padded);
					overlap += (long)intersection.Width * intersection.Height;
				}
				// The clamped anchor is the first and closest candidate.
				if (overlap == 0 && x == xs[0] && y == ys[0]) return candidate;
				if (overlap > minOverlap || overlap == minOverlap && distance >= minDistance) continue;
				best = candidate;
				minOverlap = overlap;
				minDistance = distance;
			}
		}
		return best;
	}

	// Lift the heart artwork slightly, keeping space for styles with a title at y=6.
	private static int LifeLift => Main.ResourceSetsManager?.ActiveSet is FancyClassicPlayerResourcesDisplaySet { ConfigKey: "New" }
		? -2 : 4;

	internal static float ToolbarCenterY(int width, int height)
	{
		var player = Main.LocalPlayer;
		bool twoRows = player is { statLifeMax: >= 20 } && new PlayerStatsSnapshot(player).AmountOfLifeHearts > 10;
		float center = Main.ResourceSetsManager?.ActiveSet switch {
			ClassicPlayerResourcesDisplaySet => twoRows ? 45 : 32, // Includes the life label above the hearts.
			HorizontalBarsPlayerResourcesDisplaySet => 30,
			FancyClassicPlayerResourcesDisplaySet { ConfigKey: "NewWithText" } => twoRows ? 45 : 31,
			_ => twoRows ? 44 : 30 // Fancy heart centers are at y=30 and y=58.
		};
		return (center - LifeLift) * RegionPixels(MobileInterfaceRegion.Life, width, height);
	}

	private const int BuffPitchX = 38, BuffPitchY = 50;
	private static int BuffSlots => Math.Max(1, Array.FindLastIndex(Main.LocalPlayer.buffType, type => type > 0) + 1);

	private static Rectangle MapObstacle(int width, int height)
	{
		if (!Main.mapEnabled || Main.mapStyle != 1 || Main.mapFullscreen) return Rectangle.Empty;
		return MobileMinimapSystem.VisibleHudBounds(width, height);
	}

	private static (Point origin, int columns) BuffGrid(int width, int height)
	{
		var hotbar = MobileJoystickLayout.CreateHotbarLayout(MobileJoystickConfig.Instance, width, height);
		float ui = RegionPixels(MobileInterfaceRegion.Buffs, width, height);
		int left = (int)MathF.Ceiling((hotbar.GetSlot(9).Right + 10f * hotbar.Scale) / ui);
		int top = (int)(6f * hotbar.Scale / ui);
		int columns = Math.Clamp(((int)(width * .6f / ui) - left) / BuffPitchX, 1, 10);
		if (Main.playerInventory) return (new(left, top), columns);

		int slots = BuffSlots;
		int maxRows = Math.Max(1, (int)(height / (BuffPitchY * ui)));
		if (columns < Math.Min(slots, 3) || columns * maxRows < slots) {
			// A horizontal or moved hotbar can consume the entire first row.
			left = (int)MathF.Ceiling(hotbar.GetSlot(0).Left / ui);
			top = (int)MathF.Ceiling(hotbar.Bounds.Bottom / ui) + 3;
			int columnsNeeded = (slots + maxRows - 1) / maxRows;
			columns = Math.Clamp(Math.Max(10, columnsNeeded), 1, Math.Max(1, (int)(width / (BuffPitchX * ui))));
		}
		var layout = new MobileInventoryLayout(width, height, -1, MobileMenuSystem.InterfaceLayoutDraft);
		Rectangle box = new((int)MathF.Round(left * ui), (int)MathF.Round(top * ui),
			(int)MathF.Ceiling(Math.Min(slots, columns) * BuffPitchX * ui), (int)MathF.Ceiling(((slots + columns - 1) / columns) * BuffPitchY * ui));
		var fit = FitHud(box, [hotbar.Bounds, Toolbar(width, height), layout.PlacedBounds(MobileInterfaceRegion.Life),
			layout.PlacedBounds(MobileInterfaceRegion.Mana), MapObstacle(width, height)], width, height, (int)MathF.Ceiling(2 * ui));
		return (new((int)MathF.Round(fit.X / ui), (int)MathF.Round(fit.Y / ui)), columns);
	}

	internal static Rectangle DefaultBounds(MobileInterfaceRegion region, int width, int height)
	{
		if (region == MobileInterfaceRegion.Buffs) {
			var (origin, columns) = BuffGrid(width, height);
			int slots = BuffSlots;
			float ui = RegionPixels(region, width, height);
			return new((int)MathF.Round(origin.X * ui), (int)MathF.Round(origin.Y * ui),
				Math.Max(1, (int)MathF.Round(Math.Min(slots, columns) * BuffPitchX * ui)),
				Math.Max(1, (int)MathF.Round(((slots + columns - 1) / columns) * BuffPitchY * ui)));
		}
		if (region == MobileInterfaceRegion.InfoDisplays) return InfoLayout(width, height).Bounds;
		return ResolveMeter(region, width, height).Bounds;
	}

	// Map drawing, hit testing and dependent HUD layers all need the same meter positions.
	private readonly record struct MeterGeometry(Rectangle Bounds, Point Shift);
	private readonly record struct MeterKey(int Width, int Height, bool Inventory, float Ui,
		MobileInterfaceLayoutProfile Profile, int ProfileVersion, bool VanillaMap, Rectangle Map, bool OverlayVisible,
		string ActiveSetKey, int LifeMax, int LifeMax2, int ManaMax, int ManaMax2,
		MobileHotbarMode Hotbar, int EdgePadding, float ControlScale, bool ShowTopButtons, bool HorizontalHook);
	private static MeterKey? meterKey;
	private static MeterGeometry? cachedLife, cachedMana;
	private static ReLogic.Content.Asset<Texture2D> fancyHeartSingle, fancyHeartRight, fancyHeartLeft;

	private static MeterGeometry ResolveMeter(MobileInterfaceRegion region, int width, int height)
	{
		bool vanillaMap = MobileMinimapSystem.HasVanillaMinimap;
		var config = MobileJoystickConfig.Instance;
		var profile = MobileMenuSystem.InterfaceLayoutDraft ?? config?.InterfaceLayout;
		var player = Main.LocalPlayer;
		string setKey = Main.ResourceSetsManager?.ActiveSetKeyName ?? string.Empty;
		var key = new MeterKey(width, height, Main.playerInventory, MobileUiScale.SliderValue,
			profile, profile?.Version ?? 0, vanillaMap, vanillaMap ? MapObstacle(width, height) : Rectangle.Empty,
			MobileJoystickLayout.OverlayMapVisible, setKey,
			player?.statLifeMax ?? 0, player?.statLifeMax2 ?? 0, player?.statManaMax ?? 0, player?.statManaMax2 ?? 0,
			config?.HotbarMode ?? default, config?.EdgePadding ?? 18,
			config?.ControlScale ?? 1.8f, config?.ShowTopButtons ?? false, horizontalHookAvailable);
		ref var cached = ref (region == MobileInterfaceRegion.Life ? ref cachedLife : ref cachedMana);
		if (meterKey != key || MobileMenuSystem.DrawingEditorHud || MobileMenuSystem.EditingCustomControls) {
			meterKey = key;
			cachedLife = cachedMana = null;
		} else if (cached is { } known) return known;
		Rectangle bounds = MeterBounds(region, width, height);
		Point shift = MeterShift(region, bounds, width, height);
		bounds.Offset(shift.X, shift.Y);
		var result = new MeterGeometry(bounds, shift);
		cached = result;
		return result;
	}

	private static Point MeterShift(MobileInterfaceRegion region, Rectangle bounds, int width, int height)
	{
		if (Main.playerInventory) return Point.Zero;
		var toolbar = GetToolbar(width, height);
		var hotbar = MobileJoystickLayout.CreateHotbarLayout(MobileJoystickConfig.Instance, width, height).Bounds;
		Rectangle life = Rectangle.Empty;
		if (Main.ResourceSetsManager?.ActiveSet is HorizontalBarsPlayerResourcesDisplaySet && horizontalHookAvailable) {
			var other = region == MobileInterfaceRegion.Life ? MobileInterfaceRegion.Mana : MobileInterfaceRegion.Life;
			bounds = Rectangle.Union(bounds, MeterBounds(other, width, height));
		} else if (region == MobileInterfaceRegion.Mana) {
			var layout = new MobileInventoryLayout(width, height, -1, MobileMenuSystem.InterfaceLayoutDraft);
			life = layout.PlacedBounds(MobileInterfaceRegion.Life);
		}
		// With vanilla map artwork, the map stays put; move the meters around its viewport.
		var map = MobileMinimapSystem.HasVanillaMinimap ? MapObstacle(width, height) : Rectangle.Empty;
		var fit = FitHud(bounds, [toolbar.TopRow, toolbar.AlphaDown, toolbar.AlphaUp, hotbar, life, map], width, height, 0);
		return new(fit.X - bounds.X, fit.Y - bounds.Y);
	}

	private static Rectangle MeterBounds(MobileInterfaceRegion region, int width, int height)
	{
		float ui = RegionPixels(region, width, height);
		Rectangle Pixels(float x, float y, float w, float h) => new((int)MathF.Round(x * ui), (int)MathF.Round(y * ui),
			Math.Max(1, (int)MathF.Round(w * ui)), Math.Max(1, (int)MathF.Round(h * ui)));
		Rectangle toolbar = GetToolbar(width, height).TopRow;
		if (Main.ResourceSetsManager?.ActiveSet is HorizontalBarsPlayerResourcesDisplaySet) {
			bool mana = region == MobileInterfaceRegion.Mana && horizontalHookAvailable;
			return Pixels(width / ui - 316 + LifeOffset(width, toolbar, ui), mana ? 39 - LifeLift : 0, 278, (horizontalHookAvailable ? 48 : 88) - (mana ? 0 : LifeLift));
		}
		if (region == MobileInterfaceRegion.Life) {
			var owner = Main.LocalPlayer;
			int hearts = owner is { statLifeMax: >= 20 } ? Math.Max(1, new PlayerStatsSnapshot(owner).AmountOfLifeHearts) : 1;
			int bottom = 32 + Terraria.GameContent.TextureAssets.Heart.Height() + (hearts > 10 ? 26 : 0);
			if (Main.ResourceSetsManager?.ActiveSet is FancyClassicPlayerResourcesDisplaySet fancy) {
				const string folder = "Images/UI/PlayerResourceSets/FancyClassic/Heart_";
				int rowTop = 15 + (fancy.ConfigKey == "NewWithText" ? 6 : 0) + (hearts > 10 ? 28 : 0);
				bool single = hearts == 1 || hearts == 11;
				var endAsset = single
					? (fancyHeartSingle ??= Main.Assets.Request<Texture2D>(folder + "Single_Fancy"))
					: (fancyHeartRight ??= Main.Assets.Request<Texture2D>(folder + "Right_Fancy"));
				int endHeight = endAsset.Height() - 4;
				int rowHeight = single ? endHeight : Math.Max(endHeight, (fancyHeartLeft ??= Main.Assets.Request<Texture2D>(folder + "Left")).Height());
				bottom = rowTop + rowHeight;
			}
			return Pixels(width / ui - 310 + LifeOffset(width, toolbar, ui), 0, 274, bottom - LifeLift);
		}
		// The classic title sits 24 units above the first star. Fancy panels start at the anchor.
		bool classic = Main.ResourceSetsManager?.ActiveSet is ClassicPlayerResourcesDisplaySet;
		var player = Main.LocalPlayer;
		int count = player is { statLifeMax: >= 20 } ? Math.Max(1, new PlayerStatsSnapshot(player).AmountOfManaStars) : 1;
		int rows = StarRows(count), secondColumn = count > 1 ? StarColumnPitch : 0;
		float starTop = ManaTop(toolbar, ui, classic);
		if (Main.ResourceSetsManager?.ActiveSet is FancyClassicPlayerResourcesDisplaySet) {
			Vector2 right = FancyStarColumnSize(rows);
			Vector2 left = count % StarsPerRow == 0 ? right : FancyStarColumnSize(count / StarsPerRow);
			return Pixels(width / ui - 40 - ManaInset - secondColumn, starTop,
				Math.Max(right.X + secondColumn, left.X), Math.Max(right.Y, left.Y));
		}
		int inset = 40 + secondColumn, titleHeight = classic ? 24 : 0;
		if (classic && Terraria.GameContent.FontAssets.MouseText?.IsLoaded == true) {
			float labelWidth = Terraria.GameContent.FontAssets.MouseText.Value.MeasureString(Lang.inter[2].Value).X;
			inset = Math.Max(inset, Math.Max(50, (int)labelWidth + 5));
		}
		return Pixels(width / ui - inset, starTop - titleHeight, inset - 4, titleHeight + rows * ClassicStarPitch);
	}

	private static Vector2 FancyStarColumnSize(int rows)
	{
		const string folder = "Images/UI/PlayerResourceSets/FancyClassic/Star_";
		if (rows == 0) return Vector2.Zero;
		if (rows == 1) return Main.Assets.Request<Texture2D>(folder + "Single").Size();
		Vector2 top = Main.Assets.Request<Texture2D>(folder + "A").Size();
		Vector2 bottom = Main.Assets.Request<Texture2D>(folder + "C").Size();
		Vector2 middle = rows > 2 ? Main.Assets.Request<Texture2D>(folder + "B").Size() : Vector2.Zero;
		return new(Math.Max(top.X, Math.Max(middle.X, bottom.X)), top.Y + (rows - 2) * middle.Y + bottom.Y);
	}

	internal static Rectangle PlaceMinimap(Rectangle map, int width, int height, int gap)
	{
		if (!ReserveToolbar) return map;
		var layout = new MobileInventoryLayout(width, height, -1, MobileMenuSystem.InterfaceLayoutDraft);
		Rectangle life = layout.PlacedBounds(MobileInterfaceRegion.Life);
		Rectangle mana = layout.PlacedBounds(MobileInterfaceRegion.Mana);
		Rectangle toolbar = Toolbar(width, height);
		bool bars = Main.ResourceSetsManager?.ActiveSet is HorizontalBarsPlayerResourcesDisplaySet;
		Rectangle hotbar = Main.playerInventory ? Rectangle.Empty : MobileJoystickLayout.CreateHotbarLayout(MobileJoystickConfig.Instance, width, height).Bounds;
		return AlignMinimap(map, MobileMinimapSystem.VisibleFrame(map), width, height, gap, bars, life, mana, toolbar, hotbar);
	}

	private static Rectangle AlignMinimap(Rectangle map, Rectangle frame, int width, int height, int gap, bool bars,
		Rectangle life, Rectangle mana, Rectangle toolbar, Rectangle hotbar)
	{
		int insetX = frame.X - map.X, insetY = frame.Y - map.Y;
		int sideGap = MobileJoystickConfig.Instance is { LargeMinimap: false }
			? (int)MathF.Round(gap * (24f / 19f)) : gap;
		int right = bars ? width - sideGap : mana.Left - sideGap;
		frame.X = right - frame.Width;
		frame.Y = (bars ? Math.Max(life.Bottom, mana.Bottom) : life.Bottom) + gap;
		if (frame.Left < toolbar.Right && toolbar.Left < frame.Right) frame.Y = Math.Max(frame.Y, toolbar.Bottom + gap);
		Rectangle fit = FitHud(frame, [life, mana, toolbar, hotbar], width, height, gap, insetX, insetY);
		map.X = fit.X - insetX;
		map.Y = fit.Y - insetY;
		return map;
	}

	private readonly record struct Placement(float Scale, Vector2 Offset)
	{
		internal Point SourcePoint(int x, int y) => ((new Vector2(x, y) - Offset) / Scale).ToPoint();
	}

	private static Placement Place(MobileInterfaceRegion region, Vector2 offset, float scale = 1f)
	{
		var profile = MobileMenuSystem.InterfaceLayoutDraft ?? MobileJoystickConfig.Instance?.InterfaceLayout;
		if (profile?.Has(region) != true) return new(scale, offset);
		int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
		Rectangle source = DefaultBounds(region, width, height);
		var safe = new MobileInventoryLayout(width, height).SafeViewport;
		Rectangle placed = MobileInterfaceLayoutProfile.Transform(profile.Get(region), source, source, new(0, 0, width, height), safe);
		float factor = placed.Width / (float)source.Width;
		return new(scale * factor, offset * factor + (placed.TopLeft() - source.TopLeft() * factor) / Main.UIScale);
	}

	private static void BeginPlacement(Placement placement, int mouseX, int mouseY, SamplerState sampler = null)
	{
		Main.spriteBatch.End();
		Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, sampler ?? SamplerState.PointClamp,
			DepthStencilState.None, RasterizerState.CullCounterClockwise, null,
			Matrix.CreateScale(placement.Scale) * Matrix.CreateTranslation(placement.Offset.X, placement.Offset.Y, 0f) * Main.UIScaleMatrix);
		Point mouse = placement.SourcePoint(mouseX, mouseY);
		Main.mouseX = mouse.X;
		Main.mouseY = mouse.Y;
	}

	private readonly ref struct PlacementScope
	{
		private readonly SpriteBatch batch;
		private readonly int mouseX, mouseY, lastX, lastY;
		private readonly bool active;

		internal PlacementScope(Placement placement, bool force = false, SamplerState sampler = null)
		{
			if (!force && placement.Scale == 1f && placement.Offset == Vector2.Zero) {
				batch = null; mouseX = 0; mouseY = 0; active = false;
				return;
			}
			batch = Main.spriteBatch;
			mouseX = Main.mouseX; mouseY = Main.mouseY;
			lastX = Main.lastMouseX; lastY = Main.lastMouseY;
			active = true;
			BeginPlacement(placement, mouseX, mouseY, sampler);
			var prior = placement.SourcePoint(lastX, lastY);
			Main.lastMouseX = prior.X; Main.lastMouseY = prior.Y;
		}

		public void Dispose()
		{
			if (!active) return;
			Main.mouseX = mouseX;
			Main.mouseY = mouseY;
			Main.lastMouseX = lastX; Main.lastMouseY = lastY;
			batch.End();
			batch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp,
				DepthStencilState.None, RasterizerState.CullCounterClockwise, null, Main.UIScaleMatrix);
		}
	}

	private static int ManaInset => Main.ResourceSetsManager?.ActiveSet is FancyClassicPlayerResourcesDisplaySet ? 7 : 0;

	private static float ManaTop(Rectangle toolbar, float ui, bool classic) => toolbar.Bottom / ui + (classic ? 30 : ManaInset > 0 ? 2 : 8);

	private static Placement ResourcePlacement(MobileInterfaceRegion region, float top = 0f)
	{
		if (!ReserveToolbar) return new(1f, Vector2.Zero);
		MobileMenuSystem.RecordHudRegion(region);
		int width = PlayerInput.RealScreenWidth;
		Rectangle toolbar = GetToolbar(width, PlayerInput.RealScreenHeight).TopRow;
		float ui = RegionPixels(region, width, PlayerInput.RealScreenHeight);
		Vector2 offset = region == MobileInterfaceRegion.Life ? new(LifeOffset(width, toolbar, ui), -LifeLift)
			: new(-ManaInset, ManaTop(toolbar, ui, Main.ResourceSetsManager?.ActiveSet is ClassicPlayerResourcesDisplaySet) - top);
		return PlaceRightHud(region, width, offset);
	}

	// Vanilla right-aligns these elements in its capped UI coordinate space.
	// Compensate around the right edge when converting to mobile layout units.
	private static Placement PlaceRightHud(MobileInterfaceRegion region, int width, Vector2 offset)
	{
		int height = PlayerInput.RealScreenHeight;
		float factor = RegionPixels(region, width, height) / Main.UIScale;
		Point shift = ResolveMeter(region, width, height).Shift;
		return Place(region, offset * factor + new Vector2(width * (1f - factor) + shift.X, shift.Y) / Main.UIScale, factor);
	}

	private static void DrawFancyLife(On_FancyClassicPlayerResourcesDisplaySet.orig_DrawLifeBar orig,
		FancyClassicPlayerResourcesDisplaySet self, SpriteBatch spriteBatch)
	{
		using var _ = new PlacementScope(ResourcePlacement(MobileInterfaceRegion.Life));
		orig(self, spriteBatch);
	}

	private static void DrawFancyMana(On_FancyClassicPlayerResourcesDisplaySet.orig_DrawManaBar orig,
		FancyClassicPlayerResourcesDisplaySet self, SpriteBatch spriteBatch)
	{
		using var _ = new PlacementScope(ResourcePlacement(MobileInterfaceRegion.Mana, 22f));
		orig(self, spriteBatch);
	}

	private static void DrawClassicLife(On_ClassicPlayerResourcesDisplaySet.orig_DrawLife orig, ClassicPlayerResourcesDisplaySet self)
	{
		using var _ = new PlacementScope(ResourcePlacement(MobileInterfaceRegion.Life));
		orig(self);
	}

	private static void DrawClassicMana(On_ClassicPlayerResourcesDisplaySet.orig_DrawMana orig, ClassicPlayerResourcesDisplaySet self)
	{
		using var _ = new PlacementScope(ResourcePlacement(MobileInterfaceRegion.Mana, 30f));
		orig(self);
	}

	private delegate void DrawResourcePass(ref ResourceDrawSettings settings, SpriteBatch batch, ref bool hovered);

	private static void ArrangeFancyHearts(ILContext il)
	{
		var cursor = new ILCursor(il);
		while (cursor.TryGotoNext(i => i.MatchCall(typeof(ResourceDrawSettings), nameof(ResourceDrawSettings.Draw)))) {
			cursor.Remove();
			cursor.EmitDelegate<DrawResourcePass>(DrawFancyHeartRow);
		}
	}

	private static void DrawFancyHeartRow(ref ResourceDrawSettings settings, SpriteBatch batch, ref bool hovered)
	{
		if (!ReserveToolbar || settings.ElementCount == 0) {
			settings.Draw(batch, ref hovered);
			return;
		}

		const int columns = 10;
		const string folder = "Images/UI/PlayerResourceSets/FancyClassic/Heart_";
		float pitch = Main.Assets.Request<Texture2D>(folder + "Middle").Width();
		var row = settings;
		if (row.OffsetSpriteAnchorByTexturePercentile.X != 0f) {
			// Heart fills are center-anchored. Keep the original life index and pulse.
			row.TopLeftAnchor.X += (columns - 1) * pitch;
			row.OffsetPerDraw.X *= -1;
			row.OffsetPerDrawByTexturePercentile.X *= -1;
		} else {
			// Pick end caps by their visual position while mods still receive the logical heart index.
			row.TopLeftAnchor.X += (columns - row.ElementCount) * pitch;
			float leftWidth = Main.Assets.Request<Texture2D>(folder + "Left").Width();
			var panel = row.GetTextureMethod;
			row.OffsetPerDrawByTexturePercentile = Vector2.Zero;
			row.GetTextureMethod = (int index, int first, int last, out ReLogic.Content.Asset<Texture2D> texture,
				out Vector2 offset, out float scale, out Rectangle? source) => {
				int column = last - index;
				panel(first + column, first, last, out texture, out offset, out scale, out source);
				if (column > 0) offset.X += leftWidth + (column - 1) * pitch;
			};
		}
		row.Draw(batch, ref hovered);
	}

	private static void WrapFancyStars(ILContext il)
	{
		// Both the frame and the animated fill go through ResourceDrawSettings.Draw.
		var cursor = new ILCursor(il);
		while (cursor.TryGotoNext(i => i.MatchCall(typeof(ResourceDrawSettings), nameof(ResourceDrawSettings.Draw)))) {
			cursor.Remove();
			cursor.EmitDelegate<DrawResourcePass>(DrawFancyStarGrid);
		}
	}

	private static int StarRows(int count) => count / StarsPerRow + count % StarsPerRow;

	private static void DrawFancyStarGrid(ref ResourceDrawSettings settings, SpriteBatch batch, ref bool hovered)
	{
		if (settings.ElementCount <= 1 || !ReserveToolbar) {
			settings.Draw(batch, ref hovered);
			return;
		}
		var grid = settings;
		var getTexture = settings.GetTextureMethod;
		float rightY = 0f, leftY = 0f;
		float step = settings.OffsetPerDraw.Y, textureStep = settings.OffsetPerDrawByTexturePercentile.Y;
		grid.OffsetPerDraw = grid.OffsetPerDrawByTexturePercentile = Vector2.Zero;
		grid.GetTextureMethod = (int index, int first, int last, out ReLogic.Content.Asset<Texture2D> texture,
			out Vector2 offset, out float scale, out Rectangle? source) => {
			int column = (index - first) % StarsPerRow;
			int columnFirst = first + column;
			int columnLast = last - (last - columnFirst) % StarsPerRow;
			getTexture(index, columnFirst, columnLast, out texture, out offset, out scale, out source);
			ref float y = ref (column == 0 ? ref rightY : ref leftY);
			offset += new Vector2(-column * StarColumnPitch, y);
			// Panels advance by their frame height. Fills advance by their frame height minus two.
			y += step + (source?.Height ?? texture.Height()) * textureStep;
		};
		grid.Draw(batch, ref hovered);
	}

	private static void WrapClassicStars(ILContext il)
	{
		var cursor = new ILCursor(il);
		if (!cursor.TryGotoNext(i => i.MatchCall(typeof(ResourceOverlayLoader), nameof(ResourceOverlayLoader.DrawResource)))) return;
		cursor.EmitDelegate<Func<ResourceOverlayDrawContext, ResourceOverlayDrawContext>>(context => {
			if (ReserveToolbar) {
				int index = context.resourceNumber;
				context.position += new Vector2(-(index % StarsPerRow) * StarColumnPitch,
					(index / StarsPerRow - index) * ClassicStarPitch);
			}
			return context;
		});
	}

	private static bool horizontalHookAvailable, placingHorizontalBars;
	private static Placement horizontalLife, horizontalMana;
	private static Point horizontalMouse;

	private static void FindHorizontalBars(ILContext il)
	{
		// Vanilla emits both meters in one method and draws the optional mana
		// label before either bar. Switch placement at each of these boundaries.
		var text = new ILCursor(il);
		var bars = new ILCursor(il);
		if (!text.TryGotoNext(i => i.MatchCall(typeof(HorizontalBarsPlayerResourcesDisplaySet), "DrawManaText"))
			|| !bars.TryGotoNext(MoveType.After, i => i.MatchCall(typeof(ResourceOverlayLoader), nameof(ResourceOverlayLoader.PostDrawResourceDisplay)))) {
			MobileControlsSession.Logger.Warn("Horizontal resource bars will move as a group with Life.");
			return;
		}
		text.EmitDelegate<Action>(() => SetHorizontalPlacement(horizontalMana));
		text.Index++;
		text.EmitDelegate<Action>(() => SetHorizontalPlacement(horizontalLife));
		bars.EmitDelegate<Action>(() => SetHorizontalPlacement(horizontalMana));
		horizontalHookAvailable = true;
	}

	private static void SetHorizontalPlacement(Placement placement)
	{
		if (placingHorizontalBars) BeginPlacement(placement, horizontalMouse.X, horizontalMouse.Y);
	}

	private static void DrawBars(On_HorizontalBarsPlayerResourcesDisplaySet.orig_Draw orig, HorizontalBarsPlayerResourcesDisplaySet self)
	{
		var life = ResourcePlacement(MobileInterfaceRegion.Life);
		if (horizontalHookAvailable && ReserveToolbar) MobileMenuSystem.RecordHudRegion(MobileInterfaceRegion.Mana);
		var profile = MobileMenuSystem.InterfaceLayoutDraft ?? MobileJoystickConfig.Instance?.InterfaceLayout;
		if (!horizontalHookAvailable || !ReserveToolbar || profile == null
			|| !profile.Has(MobileInterfaceRegion.Life) && !profile.Has(MobileInterfaceRegion.Mana)) {
			using var _ = new PlacementScope(life);
			orig(self);
			return;
		}
		int width = PlayerInput.RealScreenWidth;
		int height = PlayerInput.RealScreenHeight;
		float x = LifeOffset(width, GetToolbar(width, height).TopRow, RegionPixels(MobileInterfaceRegion.Life, width, height));
		horizontalLife = life;
		horizontalMana = PlaceRightHud(MobileInterfaceRegion.Mana, width, new(x, -LifeLift));
		horizontalMouse = new(Main.mouseX, Main.mouseY);
		placingHorizontalBars = true;
		try {
			using var _ = new PlacementScope(life, force: true);
			orig(self);
		}
		finally { placingHorizontalBars = false; }
	}

	private static bool infoAlignmentAvailable;
	private static int infoRowsBesideMap;
	private static Rectangle lastInfoBounds;
	private static ulong lastInfoDraw;
	internal static Rectangle VisibleInfoBounds => Main.GameUpdateCount - lastInfoDraw <= 1 ? lastInfoBounds : Rectangle.Empty;
	private static Point infoBelowMap;
	private readonly record struct InfoGeometry(Rectangle Bounds, Point FirstIcon, int FirstRows, Point NextOffset);

	private static InfoGeometry InfoLayout(int width, int height)
	{
		int rows = Math.Max(1, MobileInventorySystem.VisibleWorldInfoCount);
		float ui = RegionPixels(MobileInterfaceRegion.InfoDisplays, width, height);
		// Reserve the widest vanilla label (Russian), its icon and four units of text ascent.
		int columnWidth = Math.Max(1, (int)MathF.Ceiling((265 + InfoLabelGap + InfoIconSize) * ui));
		int RowHeight(int count) => Math.Max(1, (int)MathF.Ceiling(count * InfoRowHeight * ui));
		int gap = Math.Max(1, (int)MathF.Ceiling(4 * ui));
		var profile = MobileMenuSystem.InterfaceLayoutDraft ?? MobileJoystickConfig.Instance?.InterfaceLayout;
		var layout = new MobileInventoryLayout(width, height, -1, profile);
		Rectangle map = MapObstacle(width, height), toolbar = Toolbar(width, height);
		Rectangle life = layout.PlacedBounds(MobileInterfaceRegion.Life), mana = layout.PlacedBounds(MobileInterfaceRegion.Mana);
		Rectangle hotbar = MobileJoystickLayout.CreateHotbarLayout(MobileJoystickConfig.Instance, width, height).Bounds;
		Rectangle buffs = Main.LocalPlayer.buffType[0] > 0 ? layout.PlacedBounds(MobileInterfaceRegion.Buffs) : Rectangle.Empty;
		ReadOnlySpan<Rectangle> obstacles = [toolbar, life, mana, hotbar, buffs, map];
		int right = !map.IsEmpty ? map.Left - gap : width - gap;
		int top = !map.IsEmpty ? map.Top : Math.Max(life.Bottom, toolbar.Bottom) + gap;
		int firstRows = rows;
		if (!map.IsEmpty && profile?.Has(MobileInterfaceRegion.InfoDisplays) != true) {
			// Keep one extra readout directly below the stack on the left before wrapping under the map.
			int fullRows = (int)MathF.Floor(map.Height / (InfoRowHeight * ui));
			int screenRows = Math.Max(1, (int)MathF.Floor((height - top) / (InfoRowHeight * ui)));
			firstRows = Math.Clamp(fullRows + 1, 1, Math.Min(rows, screenRows));
		}
		Rectangle first = FitHud(new(right - columnWidth, top, columnWidth, RowHeight(firstRows)), obstacles, width, height, gap);
		Point icon = new(first.Right - (int)MathF.Ceiling(InfoIconSize * ui), first.Top + gap);
		if (firstRows == rows) return new(first, icon, firstRows, Point.Zero);
		Rectangle next = FitHud(new(map.Right - columnWidth, map.Bottom + gap, columnWidth, RowHeight(rows - firstRows)),
			[toolbar, life, mana, hotbar, buffs, map, first], width, height, gap);
		Point offset = new((int)MathF.Round((next.Right - first.Right) / ui), (int)MathF.Round((next.Top - first.Top) / ui));
		return new(Rectangle.Union(first, next), icon, firstRows, offset);
	}

	private static Point InfoRowOffset(int row) => row < infoRowsBesideMap
		? new Point(0, row * InfoRowHeight)
		: new Point(infoBelowMap.X, infoBelowMap.Y + (row - infoRowsBesideMap) * InfoRowHeight);

	private static void PositionInfoIcon(On_Main.orig_GetInfoAccIconPosition orig, int row, int startX, out int x, out int y)
	{
		if (!drawingHudInfo) {
			orig(row, startX, out x, out y);
			return;
		}
		// DrawInfoAccs adds 126 and a resolution-dependent row offset after this call.
		// Place both the icon and its vanilla hover target in group-local coordinates.
		Point offset = InfoRowOffset(row);
		x = offset.X;
		int vanillaPitch = Main.screenHeight < 650 ? 20 : 22;
		y = offset.Y - 126 - row * vanillaPitch;
	}

	private static void AlignInfoLabel(ILContext il)
	{
		var cursor = new ILCursor(il);
		int size = -1, scale = -1;
		if (!cursor.TryGotoNext(MoveType.After, i => i.Operand is Mono.Cecil.MethodReference m && m.Name == "MeasureString",
			i => i.MatchStloc(out size)) || !cursor.TryGotoNext(i => i.MatchLdloc(out scale), i => i.MatchLdcI4(0), i => i.MatchLdcR4(0f),
			i => i.Operand is Mono.Cecil.MethodReference m && m.Name == "DrawString" && m.Parameters[^3].ParameterType.FullName == typeof(Vector2).FullName)) {
			MobileControlsSession.Logger.Warn("Mobile information label alignment unavailable.");
			return;
		}
		// Right-align vanilla's text and outline passes to the left of the icon.
		// The original draw position is 20 units to the right of the icon.
		cursor.Emit(OpCodes.Ldloc, il.Body.Variables[size]);
		cursor.Emit(OpCodes.Ldloc, il.Body.Variables[scale]);
		cursor.EmitDelegate<Func<Vector2, Vector2, Vector2, Vector2>>((origin, measured, glyphScale) => {
			if (drawingHudInfo) origin.X += measured.X + (20 + InfoLabelGap) / glyphScale.X;
			return origin;
		});
		infoAlignmentAvailable = true;

		// Brighten vanilla's inactive readout before InfoDisplay mods apply their own colors.
		var inactive = new ILCursor(il);
		int colorLocal = -1;
		if (inactive.TryGotoNext(MoveType.After, i => i.MatchLdloca(out colorLocal),
			i => i.MatchLdcI4(100), i => i.MatchLdcI4(100), i => i.MatchLdcI4(100),
			i => i.MatchLdsfld<Main>(nameof(Main.mouseTextColor)), i => i.MatchCall<Color>(".ctor"))) {
			inactive.Emit(OpCodes.Ldloc, il.Body.Variables[colorLocal]);
			inactive.EmitDelegate<Func<Color, Color>>(original => drawingHudInfo ? new Color(210, 210, 210) : original);
			inactive.Emit(OpCodes.Stloc, il.Body.Variables[colorLocal]);
		}
		else MobileControlsSession.Logger.Warn("Mobile inactive readout color unavailable.");
	}

	private static void ScaleBuffContents(ILContext il)
	{
		var icon = new ILCursor(il);
		if (icon.TryGotoNext(i => i.MatchLdcR4(1f), i => i.MatchLdcI4(0), i => i.MatchLdcR4(0f),
			i => i.MatchCallvirt(typeof(SpriteBatch), nameof(SpriteBatch.Draw)))) {
			icon.Index++;
			icon.Emit(Mono.Cecil.Cil.OpCodes.Ldarg_1);
			icon.Emit(Mono.Cecil.Cil.OpCodes.Ldarg_2);
			icon.Emit(Mono.Cecil.Cil.OpCodes.Ldarg_3);
			icon.EmitDelegate<Func<float, int, int, int, float>>((scale, slot, x, y) => {
				if (!drawingHudBuffs) return scale;
				var texture = Terraria.GameContent.TextureAssets.Buff[Main.LocalPlayer.buffType[slot]];
				return new Rectangle(x, y, texture.Width(), texture.Height()).Contains(Main.mouseX, Main.mouseY)
					? scale * BuffHoverMultiplier : scale;
			});
		}
		// Use the mobile grid scale for countdown glyphs so the timer grows with the icon.
		var cursor = new ILCursor(il);
		if (cursor.TryGotoNext(i => i.MatchLdcR4(.8f), i => i.MatchLdcI4(0), i => i.MatchLdcR4(0f),
			i => i.Operand is Mono.Cecil.MethodReference method && method.Name == "DrawString")) {
			cursor.Index++;
			cursor.EmitDelegate<Func<float, float>>(scale => drawingHudBuffs ? 1f : scale);
		}
	}

	private static void DrawInfoAccs(On_Main.orig_DrawInterface_28_InfoAccs orig, Main self)
	{
		if (!HudLayoutEnabled || Main.playerInventory || !Main.CanShowInfoAccs || !infoAlignmentAvailable || !MobileInventorySystem.HasVisibleWorldInfo) {
			orig(self);
			return;
		}
		const MobileInterfaceRegion region = MobileInterfaceRegion.InfoDisplays;
		int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
		InfoGeometry info = InfoLayout(width, height);
		Rectangle source = info.Bounds;
		var profile = MobileMenuSystem.InterfaceLayoutDraft ?? MobileJoystickConfig.Instance?.InterfaceLayout;
		Rectangle viewport = new(0, 0, width, height);
		Rectangle placed = profile?.Has(region) == true
			? MobileInterfaceLayoutProfile.Transform(profile.Get(region), source, source, viewport, new MobileInventoryLayout(width, height).SafeViewport)
			: source;
		if (MobileMenuSystem.DrawingEditorHud && MobileInventorySystem.HasVisibleWorldInfo)
			MobileMenuSystem.RecordHudRegion(region, placed);
		lastInfoBounds = placed;
		lastInfoDraw = Main.GameUpdateCount;
		float textScale = placed.Width / (float)source.Width;
		float scale = RegionPixels(region, width, height) * textScale;
		Vector2 icon = placed.TopLeft() + (info.FirstIcon.ToVector2() - source.TopLeft()) * textScale;
		infoRowsBesideMap = info.FirstRows;
		infoBelowMap = info.NextOffset;
		using var placement = new PlacementScope(new Placement(scale / Main.UIScale, icon / Main.UIScale),
			force: true, sampler: SamplerState.LinearClamp);
		drawingHudInfo = true;
		try { orig(self); }
		finally { drawingHudInfo = false; }
	}

	private static void HoverClassic(On_ClassicPlayerResourcesDisplaySet.orig_TryToHover orig, ClassicPlayerResourcesDisplaySet self)
	{
		if (!ReserveToolbar) {
			orig(self);
			return;
		}
		PlayerStatsSnapshot snapshot = new(Main.LocalPlayer);
		int heartCount = snapshot.AmountOfLifeHearts;
		Rectangle life = new(Main.screenWidth - 300, 32, 26 * Math.Min(10, heartCount),
			Terraria.GameContent.TextureAssets.Heart.Height() + (heartCount > 10 ? 26 : 0));
		Point manaMouse = ResourcePlacement(MobileInterfaceRegion.Mana, 30f).SourcePoint(Main.mouseX, Main.mouseY);
		int manaCount = snapshot.AmountOfManaStars;
		Rectangle rightStars = new(Main.screenWidth - 38, 30, 24, ClassicStarPitch * StarRows(manaCount));
		Rectangle leftStars = new(rightStars.X - StarColumnPitch, 30, 24, ClassicStarPitch * (manaCount / StarsPerRow));
		if (life.Contains(ResourcePlacement(MobileInterfaceRegion.Life).SourcePoint(Main.mouseX, Main.mouseY))
			&& ResourceOverlayLoader.DisplayHoverText(snapshot, self, true)) CommonResourceBarMethods.DrawLifeMouseOver();
		if ((rightStars.Contains(manaMouse) || leftStars.Contains(manaMouse))
			&& ResourceOverlayLoader.DisplayHoverText(snapshot, self, false)) CommonResourceBarMethods.DrawManaMouseOver();
	}

	private static (Point origin, int columns) currentBuffGrid;
	private static Point BuffIconPosition(int slot)
	{
		var (origin, columns) = currentBuffGrid;
		return new Point(origin.X + slot % columns * BuffPitchX, origin.Y + slot / columns * BuffPitchY);
	}

	private static void DrawHudBuffs(On_Main.orig_DrawInterface_Resources_Buffs orig, Main self)
	{
		if (Main.mapFullscreen) return;
		if (!HudLayoutEnabled) { orig(self); return; }
		drawingHudBuffs = true;
		try {
			int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
			currentBuffGrid = BuffGrid(width, height);
			float scale = RegionPixels(MobileInterfaceRegion.Buffs, width, height) / Main.UIScale;
			var placement = Place(MobileInterfaceRegion.Buffs, Vector2.Zero, scale);
			buffPlacement = placement;
			buffDrawTick = Main.GameUpdateCount;
			drawnBuffs.Clear();
			using var _ = new PlacementScope(placement);
			if (MobileWorldInteraction.UsesRightTrigger || MobileWorldInteraction.MaskWorldClickInUi
				|| MobileTouchInput.UsingTouch && MobileJoystickConfig.Instance?.EnableTouchInput == true
				&& !MobileTrackpad.Enabled && !(InputDeviceHud.MouseVisible && InputDeviceHud.CapturedThisSample)
				&& !MobileMenuSystem.DrawingEditorHud)
				DrawTouchBuffs(orig, self);
			else {
				pendingBuffClick = 0;
				orig(self);
			}
		}
		finally { drawingHudBuffs = false; }
	}

	private static int DrawBuffIcon(On_Main.orig_DrawBuffIcon orig, int drawBuffText, int buffSlotOnPlayer, int x, int y)
	{
		if (drawingHudBuffs) {
			MobileMenuSystem.RecordHudRegion(MobileInterfaceRegion.Buffs);
			var position = BuffIconPosition(buffSlotOnPlayer);
			x = position.X;
			y = position.Y;
			int type = Main.LocalPlayer.buffType[buffSlotOnPlayer];
			var rect = new Rectangle(x, y, 32, 32);
			drawnBuffs.Add((type, rect));
			MatchBuffClick(ref drawingBuffClick, type, position);
			if (type == inspectedBuff && Environment.TickCount64 < inspectUntil) {
				Main.spriteBatch.Draw(TextureAssets.MagicPixel.Value, new Rectangle(x, y + 32, 32, 2), Color.Gold);
				if (!Main.mouseLeft && !Main.mouseRight) drawBuffText = buffSlotOnPlayer;
			}
		}
		return orig(drawBuffText, buffSlotOnPlayer, x, y);
	}
}
