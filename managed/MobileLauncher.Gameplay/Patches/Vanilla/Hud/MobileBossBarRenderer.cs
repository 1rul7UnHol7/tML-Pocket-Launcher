using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using ReLogic.Graphics;
using Terraria;
using Terraria.DataStructures;
using Terraria.GameContent;
using Terraria.GameContent.UI.BigProgressBar;
using Terraria.ModLoader;

namespace MobileJoystick;

// Renders the launcher's Adaptive and Compact boss bars using engine primitives
// and the active boss's own icon/health data (no bundled mockup artwork).
internal sealed class MobileBossBarRenderer
{
	private int trackedNpc = -1;
	private int trackedType = -1;
	private float trailRatio;
	private int trailHold;
	private ulong lastTrailUpdate;

	private int cachedLife = int.MinValue, cachedMax = int.MinValue;
	private string cachedHpText = "";
	private int cachedPercent = -1;
	private string cachedPercentText = "";
	private int cachedShieldPercent = -1;
	private string cachedShieldText = "";

	internal static readonly Color PanelBg = new Color(11, 16, 30) * .95f;
	internal static readonly Color IconBg = new Color(12, 16, 33) * .98f;
	internal static readonly Color BorderColor = new Color(58, 72, 102) * .9f;
	internal static readonly Color TrackBg = new Color(50, 58, 82) * .92f;
	internal static readonly Color AdaptiveTrackBg = new Color(10, 12, 25) * .76f;
	internal static readonly Color TrailGold = new(255, 199, 118);
	internal static readonly Color TipCream = new(255, 251, 204);
	internal static readonly Color ShieldCyan = new(65, 198, 255);
	internal static readonly Color ShieldText = new(162, 237, 255);
	internal static readonly Color NameTint = new(245, 246, 252);

	internal void Reset()
	{
		trackedNpc = -1;
		trackedType = -1;
		trailRatio = 0f;
		trailHold = 0;
		lastTrailUpdate = 0;
	}

	internal float AdvanceTrail(int npcIndex, int npcType, float ratio, ulong frame)
	{
		ratio = Math.Clamp(ratio, 0f, 1f);
		if (npcIndex != trackedNpc || npcType != trackedType) {
			trackedNpc = npcIndex;
			trackedType = npcType;
			trailRatio = ratio;
			trailHold = 0;
			lastTrailUpdate = frame;
			return trailRatio;
		}
		if (ratio >= trailRatio) {
			trailRatio = ratio;
			trailHold = 0;
			lastTrailUpdate = frame;
			return trailRatio;
		}
		if (frame == lastTrailUpdate) return trailRatio;
		ulong delta = frame > lastTrailUpdate ? Math.Min(frame - lastTrailUpdate, 10UL) : 1UL;
		lastTrailUpdate = frame;
		if (trailHold < 10) {
			trailHold += (int)delta;
		}
		else {
			trailRatio = Math.Max(ratio, trailRatio - .028f * delta);
		}
		return trailRatio;
	}

	private static string ResolveName(int npcIndex)
	{
		if (npcIndex < 0 || npcIndex >= Main.maxNPCs) return "";
		NPC npc = Main.npc[npcIndex];
		return npc != null && npc.active ? npc.GivenOrTypeName ?? "" : "";
	}

	private string FormatHp(int current, int max)
	{
		if (current != cachedLife || max != cachedMax) {
			cachedLife = current;
			cachedMax = max;
			cachedHpText = $"{current:N0} / {max:N0}";
		}
		return cachedHpText;
	}

	private string FormatPercent(float ratio)
	{
		int pct = Math.Clamp((int)MathF.Round(ratio * 100f), 0, 100);
		if (pct != cachedPercent) {
			cachedPercent = pct;
			cachedPercentText = $"{pct}%";
		}
		return cachedPercentText;
	}

	private string FormatShieldPercent(float ratio)
	{
		int pct = Math.Clamp((int)MathF.Round(ratio * 100f), 0, 100);
		if (pct != cachedShieldPercent) {
			cachedShieldPercent = pct;
			cachedShieldText = $"{pct}%";
		}
		return cachedShieldText;
	}

	internal bool Draw(SpriteBatch batch, BossBarDrawParams data, MobileBossBarMode mode, int npcIndex, Color accent)
	{
		if (mode == MobileBossBarMode.Default || !TextureAssets.MagicPixel.IsLoaded) return false;
		Texture2D pixel = TextureAssets.MagicPixel.Value;
		float lifeRatio = data.LifeMax > 0f ? Math.Clamp(data.Life / data.LifeMax, 0f, 1f) : 0f;
		float shieldRatio = data.ShieldMax > 0f ? Math.Clamp(data.Shield / data.ShieldMax, 0f, 1f) : 0f;
		int npcType = npcIndex >= 0 && npcIndex < Main.maxNPCs && Main.npc[npcIndex] != null ? Main.npc[npcIndex].type : -1;
		string name = ResolveName(npcIndex);
		float lag = AdvanceTrail(npcIndex, npcType, lifeRatio, Main.GameUpdateCount);

		if (mode == MobileBossBarMode.Compact) {
			DrawCompact(batch, pixel, data, name, lifeRatio, lag, shieldRatio, accent);
			return true;
		}
		DrawAdaptive(batch, pixel, data, name, lifeRatio, lag, shieldRatio, accent);
		return true;
	}

	private void DrawAdaptive(SpriteBatch batch, Texture2D pixel, BossBarDrawParams data, string name,
		float lifeRatio, float lagRatio, float shieldRatio, Color accent)
	{
		const int FillW = 456, FillH = 22;
		Rectangle fillArea = Utils.CenteredRectangle(data.BarCenter, new Vector2(FillW, FillH));
		Vector2 fillOrigin = fillArea.TopLeft();
		Vector2 frameOrigin = fillOrigin - new Vector2(32f, 24f);

		// Draw boss name above the bar.
		if (name.Length > 0 && FontAssets.MouseText.IsLoaded) {
			DrawFittedText(batch, FontAssets.MouseText.Value, name,
				new Vector2(data.BarCenter.X, frameOrigin.Y - 4f), 430f, 1.05f, NameTint, new Vector2(.5f, 1f));
		}

		Texture2D atlas = data.BarTexture;
		bool hasAtlas = atlas != null && !atlas.IsDisposed && atlas.Width == 516 && atlas.Height == 348;
		if (hasAtlas)
			batch.Draw(atlas, frameOrigin, atlas.Frame(1, 6, 0, 3), Color.White * .78f);

		// Interior track + damage lag trail + glossy accent fill.
		batch.Draw(pixel, fillArea, AdaptiveTrackBg);
		if (lagRatio > lifeRatio) {
			int lagW = Math.Clamp((int)MathF.Round(FillW * lagRatio), 0, FillW);
			if (lagW > 0) batch.Draw(pixel, new Rectangle(fillArea.X, fillArea.Y, lagW, FillH), TrailGold);
		}
		DrawGlossyStrip(batch, pixel, fillArea.X, fillArea.Y, FillW, FillH, lifeRatio, accent);

		if (hasAtlas)
			batch.Draw(atlas, frameOrigin, atlas.Frame(1, 6, 0, 0), Color.White);
		else
			DrawOutline(batch, pixel, fillArea, BorderColor);

		// Boss icon inside the standard housing.
		if (data.IconTexture is { IsDisposed: false } icon) {
			Rectangle iconFrame = data.IconFrame.Width > 0 && data.IconFrame.Height > 0
				? data.IconFrame : icon.Bounds;
			float fit = 28f / Math.Max(1f, Math.Max(iconFrame.Width, iconFrame.Height));
			Vector2 iconCenter = frameOrigin + new Vector2(17f, 34f);
			batch.Draw(icon, iconCenter, iconFrame, data.IconColor, 0f,
				iconFrame.Size() * .5f, Math.Min(data.IconScale, fit), SpriteEffects.None, 0f);
		}

		// Health text inside the bar.
		if (BigProgressBarSystem.ShowText && data.ShowText && FontAssets.ItemStack.IsLoaded) {
			string hp = FormatHp((int)data.Life, (int)data.LifeMax);
			DrawFittedText(batch, FontAssets.ItemStack.Value, hp,
				fillArea.Center.ToVector2() + data.TextOffset + new Vector2(0f, 1f), 390f, 1f, Color.White, new Vector2(.5f, .5f));
		}

		if (shieldRatio > 0f)
			DrawShieldSubBar(batch, pixel, new Vector2(data.BarCenter.X, fillArea.Bottom + 14f), shieldRatio);
	}

	private void DrawCompact(SpriteBatch batch, Texture2D pixel, BossBarDrawParams data, string name,
		float lifeRatio, float lagRatio, float shieldRatio, Color accent)
	{
		const int IconBox = 36, PanelW = 394, BarH = 36, TotalW = IconBox + PanelW;
		int left = (int)MathF.Round(data.BarCenter.X - TotalW * .5f);
		int top = (int)MathF.Round(data.BarCenter.Y - BarH * .5f);
		Rectangle iconRect = new(left, top, IconBox, BarH);
		Rectangle panelRect = new(left + IconBox, top, PanelW, BarH);

		batch.Draw(pixel, iconRect, IconBg);
		batch.Draw(pixel, panelRect, PanelBg);
		DrawOutline(batch, pixel, new Rectangle(left, top, TotalW, BarH), BorderColor);
		batch.Draw(pixel, new Rectangle(panelRect.X, top + 1, 1, BarH - 2), BorderColor * .75f);

		if (data.IconTexture is { IsDisposed: false } icon) {
			Rectangle iconFrame = data.IconFrame.Width > 0 && data.IconFrame.Height > 0
				? data.IconFrame : icon.Bounds;
			float fit = 26f / Math.Max(1f, Math.Max(iconFrame.Width, iconFrame.Height));
			batch.Draw(icon, iconRect.Center.ToVector2(), iconFrame, data.IconColor, 0f,
				iconFrame.Size() * .5f, fit, SpriteEffects.None, 0f);
		}

		if (FontAssets.ItemStack.IsLoaded) {
			var font = FontAssets.ItemStack.Value;
			if (name.Length > 0) {
				DrawFittedText(batch, font, name, new Vector2(panelRect.X + 8f, top + 12f),
					205f, .92f, NameTint, new Vector2(0f, .5f));
			}
			string rightText = BigProgressBarSystem.ShowText && data.ShowText
				? FormatHp((int)data.Life, (int)data.LifeMax)
				: FormatPercent(lifeRatio);
			DrawFittedText(batch, font, rightText, new Vector2(panelRect.Right - 8f, top + 12f),
				170f, .88f, new Color(255, 223, 142), new Vector2(1f, .5f));
		}

		const int TrackX = 6, TrackY = 24, TrackH = 7;
		int trackW = PanelW - TrackX * 2;
		Rectangle track = new(panelRect.X + TrackX, top + TrackY, trackW, TrackH);
		batch.Draw(pixel, track, TrackBg);
		if (lagRatio > lifeRatio) {
			int lagW = Math.Clamp((int)MathF.Round(trackW * lagRatio), 0, trackW);
			if (lagW > 0) batch.Draw(pixel, new Rectangle(track.X, track.Y, lagW, TrackH), TrailGold);
		}
		DrawGlossyStrip(batch, pixel, track.X, track.Y, trackW, TrackH, lifeRatio, accent);

		if (shieldRatio > 0f)
			DrawShieldSubBar(batch, pixel, new Vector2(data.BarCenter.X, top + BarH + 10f), shieldRatio);
	}

	private void DrawShieldSubBar(SpriteBatch batch, Texture2D pixel, Vector2 center, float shieldRatio)
	{
		const int W = 254, H = 10;
		Rectangle outer = new((int)MathF.Round(center.X - W * .5f), (int)MathF.Round(center.Y - H * .5f), W, H);
		batch.Draw(pixel, outer, new Color(12, 18, 39) * .92f);
		DrawOutline(batch, pixel, outer, BorderColor * .8f);
		DrawGlossyStrip(batch, pixel, outer.X + 3, outer.Y + 2, W - 6, H - 4, shieldRatio, ShieldCyan);
		if (FontAssets.ItemStack.IsLoaded) {
			DrawFittedText(batch, FontAssets.ItemStack.Value, FormatShieldPercent(shieldRatio),
				new Vector2(outer.Right + 6f, center.Y), 48f, .78f, ShieldText, new Vector2(0f, .5f));
		}
	}

	internal static void DrawGlossyStrip(SpriteBatch batch, Texture2D pixel, int x, int y, int width, int height, float ratio, Color accent)
	{
		int w = Math.Clamp((int)MathF.Round(width * ratio), 0, width);
		if (w <= 0 || height <= 0) return;
		batch.Draw(pixel, new Rectangle(x, y, w, height), accent);
		int sheen = Math.Max(1, height / 4);
		batch.Draw(pixel, new Rectangle(x, y, w, sheen), Color.White * .38f);
		int shade = Math.Max(1, height / 3);
		batch.Draw(pixel, new Rectangle(x, y + height - shade, w, shade), new Color(9, 7, 22) * .36f);
		int tip = Math.Min(2, w);
		batch.Draw(pixel, new Rectangle(x + w - tip, y, tip, height), TipCream);
	}

	internal static void DrawOutline(SpriteBatch batch, Texture2D pixel, Rectangle rect, Color color)
	{
		batch.Draw(pixel, new Rectangle(rect.X, rect.Y, rect.Width, 1), color);
		batch.Draw(pixel, new Rectangle(rect.X, rect.Bottom - 1, rect.Width, 1), color);
		batch.Draw(pixel, new Rectangle(rect.X, rect.Y, 1, rect.Height), color);
		batch.Draw(pixel, new Rectangle(rect.Right - 1, rect.Y, 1, rect.Height), color);
	}

	private static void DrawFittedText(SpriteBatch batch, DynamicSpriteFont font, string text, Vector2 position,
		float maxWidth, float maxScale, Color color, Vector2 anchor)
	{
		Vector2 measured = font.MeasureString(text);
		if (measured.X <= 0f || measured.Y <= 0f) return;
		float scale = Math.Min(maxScale, maxWidth / measured.X);
		Utils.DrawBorderStringFourWay(batch, font, text, position.X, position.Y, color, new Color(8, 10, 20),
			measured * anchor, scale);
	}

	internal static void DrawEditorPreview(SpriteBatch batch, Rectangle bounds, MobileBossBarMode mode)
	{
		if (!TextureAssets.MagicPixel.IsLoaded || bounds.IsEmpty) return;
		Texture2D pixel = TextureAssets.MagicPixel.Value;
		Color accent = new(235, 118, 86);

		if (mode == MobileBossBarMode.Compact) {
			float s = Math.Min(bounds.Width / 430f, bounds.Height / 36f);
			int w = Math.Max(20, (int)MathF.Round(430f * s));
			int h = Math.Max(12, (int)MathF.Round(36f * s));
			int x = bounds.Center.X - w / 2, y = bounds.Center.Y - h / 2;
			int iconW = Math.Max(10, (int)MathF.Round(36f * s));
			batch.Draw(pixel, new Rectangle(x, y, iconW, h), IconBg);
			batch.Draw(pixel, new Rectangle(x + iconW, y, w - iconW, h), PanelBg);
			DrawOutline(batch, pixel, new Rectangle(x, y, w, h), BorderColor);
			int pad = Math.Max(2, (int)MathF.Round(6f * s));
			int trackH = Math.Max(2, (int)MathF.Round(7f * s));
			Rectangle track = new(x + iconW + pad, y + h - pad - trackH, Math.Max(4, w - iconW - pad * 2), trackH);
			batch.Draw(pixel, track, TrackBg);
			DrawGlossyStrip(batch, pixel, track.X, track.Y, track.Width, track.Height, .72f, accent);
			if (FontAssets.ItemStack.IsLoaded && h >= 18) {
				DrawFittedText(batch, FontAssets.ItemStack.Value, "Boss",
					new Vector2(x + iconW + pad, y + (h - trackH) * .45f), Math.Max(16f, (w - iconW) * .5f), .85f * s, NameTint, new Vector2(0f, .5f));
				DrawFittedText(batch, FontAssets.ItemStack.Value, "72%",
					new Vector2(x + w - pad, y + (h - trackH) * .45f), Math.Max(16f, (w - iconW) * .35f), .8f * s, new Color(255, 223, 142), new Vector2(1f, .5f));
			}
			return;
		}

		var stock = BossBarLoader.VanillaBossBarTexture;
		bool hasAtlas = stock?.IsLoaded == true && stock.Value is { IsDisposed: false } tex && tex.Width == 516 && tex.Height == 348;
		float scale = Math.Min(bounds.Width / 516f, bounds.Height / (mode == MobileBossBarMode.Adaptive ? 84f : 58f));
		int dw = Math.Max(20, (int)MathF.Round(516f * scale));
		int dh = Math.Max(10, (int)MathF.Round(58f * scale));
		int topPad = mode == MobileBossBarMode.Adaptive ? (int)MathF.Round(18f * scale) : 0;
		Vector2 origin = new(bounds.Center.X - dw * .5f, bounds.Center.Y - (dh + topPad) * .5f + topPad);

		if (mode == MobileBossBarMode.Adaptive && FontAssets.MouseText.IsLoaded && dw >= 80) {
			DrawFittedText(batch, FontAssets.MouseText.Value, "Boss",
				new Vector2(bounds.Center.X, origin.Y - 2f), dw * .8f, Math.Max(.45f, scale), NameTint, new Vector2(.5f, 1f));
		}

		if (hasAtlas) {
			Texture2D atlas = stock.Value;
			batch.Draw(atlas, origin, atlas.Frame(1, 6, 0, 3), Color.White * .6f, 0f, Vector2.Zero, scale, SpriteEffects.None, 0f);
			if (mode == MobileBossBarMode.Adaptive) {
				Rectangle fill = new((int)MathF.Round(origin.X + 32f * scale), (int)MathF.Round(origin.Y + 24f * scale),
					Math.Max(2, (int)MathF.Round(456f * scale)), Math.Max(2, (int)MathF.Round(22f * scale)));
				batch.Draw(pixel, fill, AdaptiveTrackBg);
				DrawGlossyStrip(batch, pixel, fill.X, fill.Y, fill.Width, fill.Height, .72f, accent);
			}
			else {
				batch.Draw(atlas, origin + new Vector2(32f, 24f) * scale, new Rectangle(32, 2 * 58 + 24, 2, 22), Color.White,
					0f, Vector2.Zero, new Vector2(456f * .72f / 2f * scale, scale), SpriteEffects.None, 0f);
			}
			batch.Draw(atlas, origin, atlas.Frame(1, 6, 0, 0), Color.White, 0f, Vector2.Zero, scale, SpriteEffects.None, 0f);
		}
		else {
			batch.Draw(pixel, bounds, AdaptiveTrackBg);
			int pad = Math.Max(2, bounds.Height / 6);
			DrawGlossyStrip(batch, pixel, bounds.X + pad, bounds.Y + pad,
				Math.Max(2, bounds.Width - pad * 2), Math.Max(2, bounds.Height - pad * 2), .72f, accent);
			DrawOutline(batch, pixel, bounds, BorderColor);
		}
	}
}
