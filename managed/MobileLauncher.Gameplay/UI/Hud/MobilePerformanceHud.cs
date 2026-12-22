using System;
using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using ReLogic.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.GameInput;

namespace MobileJoystick;

internal static class MobilePerformanceHud
{
	[DllImport("main", EntryPoint = "tml_pocket_bridge_recent_process_pss_kib")]
	private static extern int RecentProcessPssKiB();

	private enum Style { Off, Circle, Strip, StripGraph }
	private static Style style;
	private const int GraphSamples = 256;
	private const float GraphMaxMs = 50f;
	private const float StripHeight = 45f;
	private const float GraphHeight = 54f;
	private static readonly Color Accent = new(92, 196, 255);
	private static readonly Color Surface = new Color(14, 22, 33) * .92f;
	private static readonly Color GraphSurface = new Color(9, 15, 24) * .94f;
	private static readonly Color Warn = new(255, 158, 66);
	private static readonly Color Slow = new(255, 78, 78);
	private static readonly float[] graphHistory = new float[GraphSamples];
	private static readonly string[] labels = { "FPS", "ms", "1% LOW", "RAM · MiB", "P95 · ms", "MAX · ms", "GC · MiB", "RES" };
	private static readonly string[] values = new string[labels.Length];
	private static readonly Vector2[] valueSizes = new Vector2[labels.Length], labelSizes = new Vector2[labels.Length];
	private static long nextRefresh;
	private static DynamicSpriteFont measuredFont;
	private static int sampledDetail = -1;
	internal static readonly PerformanceHudDrag Drag = new();
	private static ulong lastDraw;
	private static bool hasBounds;
	private static Rectangle measuredDefault;
	private static Point measuredViewport;
	private static Point cachedSafeViewportSize;
	private static Rectangle cachedSafeViewport;
	private static bool ShowInWorld => Visible && !Main.gameMenu && !Main.hideUI && Main.hasFocus
		&& (!Main.ingameOptionsWindow || MobileMenuSystem.DrawingEditorHud) && !Main.inFancyUI && !Main.playerInventory && !Main.mapFullscreen
		&& !Main.drawingPlayerChat && !MobileChatSystem.IsOpen && !Main.editSign && !Main.editChest
		&& Main.LocalPlayer.talkNPC < 0 && MobileJoystickConfig.Instance?.EnableMobileControls == true;
	internal static bool CanGrab => hasBounds && ShowInWorld && Main.GameUpdateCount - lastDraw <= 2;

	internal static Rectangle DefaultBounds(int width, int height)
	{
		if (hasBounds && measuredViewport == new Point(width, height)) return measuredDefault;
		float scale = Math.Min(width / 1280f, height / 576f);
		int size = Math.Max(1, (int)MathF.Round(64 * scale));
		return new Rectangle((width - size) / 2, (int)MathF.Round(8 * scale), size, size);
	}

	internal static void ClearBounds()
	{
		hasBounds = false;
		Drag.End();
	}

	internal static bool Visible => style != Style.Off;
	private static bool IsStrip => style is Style.Strip or Style.StripGraph;

	internal static void Cycle()
	{
		style = style switch { Style.Off => Style.Circle, Style.Circle => Style.Strip, Style.Strip => Style.StripGraph, _ => Style.Off };
		ClearBounds();
		Drag.ResetAnchor();
		nextRefresh = 0;
	}

	internal static void Draw(SpriteBatch batch)
	{
		if (!ShowInWorld || !FontAssets.MouseText.IsLoaded) {
			ClearBounds();
			return;
		}

		int w = PlayerInput.RealScreenWidth, h = PlayerInput.RealScreenHeight;
		if (cachedSafeViewportSize.X != w || cachedSafeViewportSize.Y != h) {
			cachedSafeViewport = new MobileInventoryLayout(w, h).SafeViewport;
			cachedSafeViewportSize = new Point(w, h);
		}
		var safe = cachedSafeViewport;
		if (safe.Width <= 0 || safe.Height <= 0) { ClearBounds(); return; }
		var config = MobileJoystickConfig.Instance;
		int detail = Math.Clamp(config.PerformanceHudDetail, 0, 2);
		var font = FontAssets.MouseText.Value;
		long now = Environment.TickCount64;
		if (now >= nextRefresh || detail != sampledDetail || measuredFont != font) {
			Refresh(font, detail);
			sampledDetail = detail;
			measuredFont = font;
			nextRefresh = now + 250;
		}

		bool circle = style == Style.Circle;
		bool graph = style == Style.StripGraph;
		int count = detail switch { 0 => 1, 1 => 4, _ => labels.Length };
		int height = circle ? 66 + 16 * detail : graph ? (int)(StripHeight + GraphHeight) : 45;
		int width = circle ? height : 72 * count + (detail == 2 ? 26 : 0);
		if (graph) width = Math.Max(width, 240);
		var entry = (MobileMenuSystem.InterfaceLayoutDraft ?? config.InterfaceLayout)?.Get(MobileInterfaceRegion.PerformanceHud);
		bool edited = entry != null && float.IsFinite(entry.CenterX) && float.IsFinite(entry.CenterY);
		float scale = MathHelper.Clamp(h / 720f, .75f, 1.5f);
		Rectangle SizeAt(float factor) {
			factor = Math.Min(factor, Math.Min((float)safe.Width / width, (float)safe.Height / height));
			return new Rectangle(0, 0, Math.Clamp((int)MathF.Round(width * factor), 1, safe.Width),
				Math.Clamp((int)MathF.Round(height * factor), 1, safe.Height));
		}
		measuredDefault = SizeAt(scale);
		measuredDefault.X = safe.Center.X - measuredDefault.Width / 2;
		measuredDefault.Y = safe.Top + (int)(4 * scale);
		measuredViewport = new Point(w, h);
		var desired = SizeAt(scale * (edited ? entry.Scale : 1f));
		desired.X = edited ? (int)(entry.CenterX * w) - desired.Width / 2 : safe.Center.X - desired.Width / 2;
		desired.Y = edited ? (int)(entry.CenterY * h) - desired.Height / 2 : measuredDefault.Y;
		var bounds = Drag.Place(desired, w, h, safe, edited ? new Vector3(entry.CenterX, entry.CenterY, entry.Scale) : null);
		Drag.SetDisplayedBounds(bounds, circle);
		if (!edited) measuredDefault = bounds;
		MobileMenuSystem.RecordHudRegion(MobileInterfaceRegion.PerformanceHud, bounds);
		lastDraw = Main.GameUpdateCount;
		hasBounds = true;

		if (circle) DrawCircle(batch, font, bounds, detail);
		else DrawStrip(batch, font, bounds, count, graph);
	}

	private static void CenterText(SpriteBatch batch, DynamicSpriteFont font, string text, Vector2 size,
		float x, float y, float maxWidth, float maxHeight, Color color)
	{
		float scale = Math.Min(maxWidth / Math.Max(1, size.X), maxHeight / Math.Max(1, size.Y));
		batch.DrawString(font, text, new Vector2(x, y), color, 0, size * .5f, scale, SpriteEffects.None, 0);
	}

	private static readonly string[] circleExtras = new string[2];
	private static readonly Vector2[] extraSizes = new Vector2[2];

	private static void DrawCircle(SpriteBatch batch, DynamicSpriteFont font, Rectangle box, int detail)
	{
		Vector2 center = box.Center.ToVector2();
		float d = box.Width;
		NativeControlTheme.DrawMask(batch, "Disc", center, d, Accent);
		NativeControlTheme.DrawMask(batch, "Disc", center, d * .94f, new Color(16, 26, 39));
		float row = detail switch { 0 => .49f, 1 => .39f, _ => .33f };
		CenterText(batch, font, values[0], valueSizes[0], center.X, box.Y + d * row, d * .75f, d * .39f, Color.White);
		CenterText(batch, font, labels[0], labelSizes[0], center.X, box.Y + d * (row + .21f), d * .55f, d * .16f, Accent);
		for (int i = 0; i < detail; i++)
			CenterText(batch, font, circleExtras[i], extraSizes[i], center.X, box.Y + d * (row + .38f + .13f * i),
				d * (i == 0 ? .8f : .66f), d * .15f, Color.White);
	}

	private static void DrawStrip(SpriteBatch batch, DynamicSpriteFont font, Rectangle box, int count, bool graph)
	{
		var pixel = TextureAssets.MagicPixel.Value;
		Rectangle strip = box;
		Rectangle plot = default;
		if (graph) {
			int stripHeight = Math.Max(1, (int)MathF.Round(box.Height * StripHeight / (StripHeight + GraphHeight)));
			strip = new Rectangle(box.X, box.Y, box.Width, stripHeight);
			plot = new Rectangle(box.X, box.Y + stripHeight, box.Width, box.Height - stripHeight);
			batch.Draw(pixel, plot, GraphSurface);
		}
		batch.Draw(pixel, strip, Surface);
		batch.Draw(pixel, new Rectangle(strip.X, strip.Y, strip.Width, Math.Max(1, strip.Height / 22)), Accent);
		float unit = strip.Width / (count == labels.Length ? count + 26f / 72 : count);
		for (int i = 0; i < count; i++) {
			float x = strip.Left + unit * i;
			float cell = i + 1 == count ? strip.Right - x : unit;
			if (i > 0) batch.Draw(pixel, new Rectangle((int)x, strip.Y + strip.Height / 5, 1, strip.Height * 3 / 5), Color.White * .25f);
			CenterText(batch, font, labels[i], labelSizes[i], x + cell / 2, strip.Y + strip.Height * .31f,
				cell * .9f, strip.Height * .32f, Accent);
			CenterText(batch, font, values[i], valueSizes[i], x + cell / 2, strip.Y + strip.Height * .7f,
				cell * .92f, strip.Height * .48f, Color.White);
		}
		if (graph) DrawGraph(batch, plot);
	}

	private static void DrawGraph(SpriteBatch batch, Rectangle box)
	{
		if (box.Width < 4 || box.Height < 8) return;
		var pixel = TextureAssets.MagicPixel.Value;
		batch.Draw(pixel, new Rectangle(box.X, box.Y, box.Width, 1), Color.White * .18f);
		int padTop = Math.Max(2, box.Height / 10);
		int padBottom = Math.Max(1, box.Height / 14);
		int plotTop = box.Y + padTop;
		int plotBottom = box.Bottom - padBottom;
		if (plotBottom <= plotTop) return;
		int plotHeight = plotBottom - plotTop;
		int guide30 = plotBottom - (int)MathF.Round((float)(1000.0 / 30.0) / GraphMaxMs * plotHeight);
		if (guide30 >= plotTop && guide30 < plotBottom)
			batch.Draw(pixel, new Rectangle(box.X, guide30, box.Width, 1), Warn * .14f);
		batch.Draw(pixel, new Rectangle(box.X, plotBottom, box.Width, 1), Color.White * .12f);

		var read = AppContext.GetData("MobileLauncher.FrameHistory") as Func<float[], int>;
		int samples = read?.Invoke(graphHistory) ?? 0;
		if (samples <= 0) return;
		int columns = Math.Max(1, box.Width - 2);
		int steps = Math.Min(columns, GraphSamples);
		int left = box.X + 1;
		int rightEdge = box.Right - 1;
		int lineHeight = Math.Max(1, (int)MathF.Round(box.Height / 34f));
		int lineWidth = Math.Max(1, lineHeight);
		int previousY = plotBottom;
		bool hasPrevious = false;
		for (int step = 0; step < steps; step++) {
			int slotStart = step * GraphSamples / steps;
			int slotEnd = (step + 1) * GraphSamples / steps;
			if (slotEnd <= slotStart) slotEnd = slotStart + 1;
			float worst = 0f;
			for (int slot = slotStart; slot < slotEnd; slot++) {
				int index = samples - GraphSamples + slot;
				if (index < 0 || index >= samples) continue;
				float ms = graphHistory[index];
				if (float.IsFinite(ms) && ms > worst) worst = ms;
			}
			if (worst <= 0f) {
				hasPrevious = false;
				continue;
			}
			float clamped = Math.Min(worst, GraphMaxMs);
			int y = plotBottom - Math.Max(1, (int)MathF.Round(clamped / GraphMaxMs * plotHeight));
			y = Math.Clamp(y, plotTop, plotBottom);
			var color = FrameColor(worst);
			int x = left + step * columns / steps;
			int nextX = left + (step + 1) * columns / steps;
			int availWidth = rightEdge - x;
			if (availWidth <= 0) break;
			int stepWidth = Math.Clamp(nextX - x, 1, availWidth);
			int fillTop = y + Math.Max(1, lineHeight / 2);
			if (fillTop < plotBottom)
				batch.Draw(pixel, new Rectangle(x, fillTop, stepWidth, plotBottom - fillTop), color * .16f);
			int half = lineHeight / 2;
			int halfUp = (lineHeight + 1) / 2;
			if (hasPrevious && previousY != y && stepWidth > lineWidth) {
				int vTop = Math.Max(plotTop, Math.Min(previousY, y) - half);
				int vBottom = Math.Min(plotBottom, Math.Max(previousY, y) + halfUp);
				if (vBottom > vTop)
					batch.Draw(pixel, new Rectangle(x, vTop, Math.Min(lineWidth, availWidth), vBottom - vTop), color);
				int hTop = Math.Max(plotTop, y - half);
				int hBottom = Math.Min(plotBottom, y + halfUp);
				if (hBottom > hTop)
					batch.Draw(pixel, new Rectangle(x, hTop, stepWidth, hBottom - hTop), color);
			} else {
				int top = Math.Max(plotTop, (hasPrevious ? Math.Min(previousY, y) : y) - half);
				int bottom = Math.Min(plotBottom, (hasPrevious ? Math.Max(previousY, y) : y) + halfUp);
				if (bottom > top)
					batch.Draw(pixel, new Rectangle(x, top, Math.Min(Math.Max(stepWidth, lineWidth), availWidth), bottom - top), color);
			}
			previousY = y;
			hasPrevious = true;
		}
	}

	private static Color FrameColor(float ms)
	{
		const float warnStart = 25f;
		const float warnEnd = 1000f / 30f;
		if (ms <= warnStart) return Accent;
		if (ms <= warnEnd) return Color.Lerp(Accent, Warn, (ms - warnStart) / (warnEnd - warnStart));
		return Color.Lerp(Warn, Slow, MathHelper.Clamp((ms - warnEnd) / (GraphMaxMs - warnEnd), 0f, 1f));
	}

	private static void Refresh(DynamicSpriteFont font, int detail)
	{
		var read = AppContext.GetData("MobileLauncher.FrameStatistics")
			as Func<(double Fps, double MeanMs, double LowFps, double P95Ms, double WorstMs)>;
		var sample = read?.Invoke() ?? default;
		string Time(double ms) => sample.Fps > 0 ? ms.ToString("F1") : "—";
		values[0] = sample.Fps > 0 ? sample.Fps.ToString("F0") : "—";
		values[1] = Time(sample.MeanMs);
		values[2] = sample.LowFps > 0 ? sample.LowFps.ToString("F0") : "—";
		if ((detail > 0 && IsStrip) || detail == 2) {
			int pss = RecentProcessPssKiB();
			values[3] = pss > 0 ? ((pss + 512L) / 1024).ToString() : "—";
		}
		if (detail == 2 && IsStrip) {
			values[4] = Time(sample.P95Ms);
			values[5] = Time(sample.WorstMs);
			values[6] = (GC.GetGCMemoryInfo().TotalCommittedBytes / (1024L * 1024)).ToString();
			values[7] = $"{PlayerInput.RealScreenWidth}×{PlayerInput.RealScreenHeight}";
		}
		if (style == Style.Circle) {
			circleExtras[0] = $"{values[1]} ms";
			circleExtras[1] = $"{values[3]} MiB";
			for (int i = 0; i < detail; i++) extraSizes[i] = font.MeasureString(circleExtras[i]);
		}
		for (int i = 0; i < labels.Length; i++) {
			if (values[i] != null) valueSizes[i] = font.MeasureString(values[i]);
			if (measuredFont != font) labelSizes[i] = font.MeasureString(labels[i]);
		}
	}
}
