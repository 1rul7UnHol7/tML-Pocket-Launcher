using System;
using System.Collections.Generic;
using System.Diagnostics;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.GameInput;
using Terraria.Graphics.Effects;
using Terraria.ModLoader;
using ReLogic.Content;
using Terraria.UI;

namespace MobileJoystick;

// Sample the scene before UI drawing so the lens cannot magnify itself.
internal sealed class MobilePrecisionMagnifier : MobileSystem
{
	private bool capturing, capturedScene, warned;
	private Texture2D fallback;
	private Color[] pixels;
	private Rectangle fallbackScreenSample, fallbackTextureSample;
	private Vector2 fallbackPoint;
	private (Vector2 Offset, Vector2 Zoom) fallbackGrid;
	private bool fallbackReady;
	private RasterizerState lensClip;
	private double nextReadback;
	private const float FrameFractionOfShortEdge = 225f / 1080f;
	private const float VisiblePlayerHeights = 3.6f;
	private static readonly float ScreenHeightCm = float.TryParse(Environment.GetEnvironmentVariable("TML_SCREEN_HEIGHT_CM"),
		System.Globalization.CultureInfo.InvariantCulture, out float cm) && float.IsFinite(cm) && cm >= 1f ? cm : 7f;
	private static double Now => Stopwatch.GetTimestamp() / (double)Stopwatch.Frequency;

	public override void Load()
	{
		if (!Main.dedServ) On_Main.DrawInterface += CaptureBeforeInterface;
	}

	public override void Unload()
	{
		if (!Main.dedServ) On_Main.DrawInterface -= CaptureBeforeInterface;
		SetCapture(false);
		lensClip?.Dispose();
		lensClip = null;
		fallback?.Dispose();
		fallback = null;
		pixels = null;
	}

	public override void PostUpdateInput() => SetCapture(MobileWorldInteraction.ShowMagnifier);
	public override void OnWorldUnload()
	{
		SetCapture(false);
		ResetReticleTracking();
	}

	private void SetCapture(bool enabled)
	{
		if (enabled == capturing) return;
		capturing = enabled;
		fallbackReady = false;
		nextReadback = 0;
		if (enabled) Filters.Scene.OnPostDraw += SceneCaptured;
		else { Filters.Scene.OnPostDraw -= SceneCaptured; capturedScene = false; }
	}
	private void SceneCaptured() => capturedScene = true;

	internal static Rectangle LensBounds(Vector2 finger, int width, int height)
	{
		int shortEdge = Math.Min(width, height);
		int size = Math.Max(1, (int)MathF.Round(shortEdge * FrameFractionOfShortEdge));
		float pixelsPerCm = height / ScreenHeightCm;
		int gap = Math.Max(1, (int)MathF.Round(.8f * pixelsPerCm));
		int x = (int)finger.X - size / 2;
		int y = (int)finger.Y - size - gap;
		if (y < 0) {
			// Near the top the mobile layout moves beside the touch, preferring the left.
			int sideGap = Math.Max(1, (int)MathF.Round(pixelsPerCm));
			x = finger.X >= size + sideGap ? (int)finger.X - size - sideGap : (int)finger.X + sideGap;
			y = (int)finger.Y - size / 2;
		}
		return new Rectangle(Math.Clamp(x, 0, width - size), Math.Clamp(y, 0, height - size), size, size);
	}

	internal static Rectangle SampleBounds(Vector2 point, int width, int height)
	{
		float playerScreenHeight = Main.LocalPlayer.height * Main.GameViewMatrix.Zoom.Y;
		int size = Math.Clamp((int)MathF.Ceiling(playerScreenHeight * VisiblePlayerHeights), 1, Math.Min(width, height));
		return new Rectangle(Math.Clamp((int)point.X - size / 2, 0, width - size),
			Math.Clamp((int)point.Y - size / 2, 0, height - size), size, size);
	}

	private static Rectangle LensInterior(Rectangle frame)
	{
		int border = Math.Min((frame.Width - 1) / 2, Math.Max(1, (int)MathF.Round(frame.Width * (4f / 225f))));
		frame.Inflate(-border, -border);
		return frame;
	}

	private static Rectangle ToTexture(Rectangle screen, int width, int height, int textureWidth, int textureHeight)
	{
		float sx = textureWidth / (float)width, sy = textureHeight / (float)height;
		int x = Math.Clamp((int)(screen.X * sx), 0, textureWidth - 1);
		int y = Math.Clamp((int)(screen.Y * sy), 0, textureHeight - 1);
		return new Rectangle(x, y, Math.Clamp((int)MathF.Round(screen.Right * sx) - x, 1, textureWidth - x),
			Math.Clamp((int)MathF.Round(screen.Bottom * sy) - y, 1, textureHeight - y));
	}

	private void CaptureBeforeInterface(On_Main.orig_DrawInterface orig, Main self, GameTime time)
	{
		// A new press resets the deadline. Motion must not force a GPU readback every frame.
		if (MobileWorldInteraction.ShowMagnifier && !capturedScene && Now >= nextReadback) {
			var device = self.GraphicsDevice;
			int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
			Vector2 point = MobileWorldInteraction.PrecisionPosition;
			var screenSample = SampleBounds(point, width, height);
			var source = ToTexture(screenSample, width, height, device.PresentationParameters.BackBufferWidth,
				device.PresentationParameters.BackBufferHeight);
			try {
				// Grow in blocks as zoom changes, but transfer and draw only the populated rectangle.
				if (fallback == null || fallback.IsDisposed || fallback.Width < source.Width || fallback.Height < source.Height) {
					fallback?.Dispose();
					fallback = new Texture2D(device, (source.Width + 31) & ~31, (source.Height + 31) & ~31);
					pixels = new Color[fallback.Width * fallback.Height];
				}
				int count = source.Width * source.Height;
				var region = new Rectangle(0, 0, source.Width, source.Height);
				device.GetBackBufferData(source, pixels, 0, count);
				fallback.SetData(0, region, pixels, 0, count);
				fallbackScreenSample = screenSample;
				fallbackTextureSample = region;
				fallbackPoint = point;
				fallbackGrid = PrecisionGridAt(point);
				fallbackReady = true;
			}
			catch (Exception error) when (error is InvalidOperationException or NotSupportedException) {
				fallbackReady = false;
				if (!warned) { MobileControlsSession.Logger.Warn("Touch magnifier capture unavailable: " + error.Message); warned = true; }
			}
			nextReadback = Now + .05;
		}
		orig(self, time);
		capturedScene = false;
	}

	private LegacyGameInterfaceLayer precisionLensLayer, zenithLockLayer;

	private static bool replacesLockLayer;

	private static bool DrawZenithLock()
	{
		if (LockedReticleTarget is { } target)
			DrawItemAim(Main.spriteBatch, MobileWorldInteraction.ToScreen(target.Center), MarkerScale, Vector2.One, Vector2.Zero);
		return true;
	}

	public override void ModifyInterfaceLayers(List<GameInterfaceLayer> layers)
	{
		// The native mouse layer can otherwise leave a second grid at its cached mouse position.
		if (MobileJoystickInput.EnabledThisFrame && MobileTouchInput.UsingTouch && !PlayerInput.UsingGamepad && !MobileTrackpad.Enabled
			&& (MobileJoystickInput.ShowTouchCrosshair || MobileJoystickInput.KeepPrecisionAim || MobileJoystickInput.AimOnlyWorld || MobileJoystickInput.HasButtonAimContact)) {
			var nativeGrid = layers.Find(layer => layer.Name == "Vanilla: Tile Grid Option");
			if (nativeGrid != null) nativeGrid.Active = false;
		}
		replacesLockLayer = false;
		if (MobileJoystickInput.DirectionalCursor || MobileWorldInteraction.ShowMagnifier
			|| MobileJoystickInput.EnabledThisFrame && !PlayerInput.UsingGamepad && !MobileTouchInput.UsingKeyboardMouse
				&& (MobileJoystickInput.ShowTouchCrosshair || MobileJoystickInput.KeepPrecisionAim || MobileJoystickInput.AimOnlyWorld)
				&& LockedReticleTarget == null) {
			var nativeLock = layers.Find(layer => layer.Name == "Vanilla: Gamepad Lock On");
			if (nativeLock != null) nativeLock.Active = false;
		} else if (LockedReticleTarget != null) {
			int nativeLock = layers.FindIndex(layer => layer.Name == "Vanilla: Gamepad Lock On" && layer.Active);
			if (nativeLock >= 0) {
				zenithLockLayer ??= new LegacyGameInterfaceLayer("MobileJoystick: Zenith Lock", DrawZenithLock, InterfaceScaleType.None);
				zenithLockLayer.Active = true;
				layers[nativeLock] = zenithLockLayer;
				replacesLockLayer = true;
			}
		}
		if (!MobileWorldInteraction.ShowMagnifier) return;
		int index = layers.FindIndex(layer => layer.Name == "Vanilla: Cursor");
		precisionLensLayer ??= new LegacyGameInterfaceLayer("MobileJoystick: Precision Lens", DrawLens, InterfaceScaleType.None);
		precisionLensLayer.Active = true;
		layers.Insert(index < 0 ? layers.Count : index, precisionLensLayer);
	}

	internal static bool UsesPrecisionGrid(Item item, bool smart) => !smart && MobileJoystickInput.GridAimItem(item);

	private static ulong gridFrame;
	private static float gridAlpha;
	private static float GridOpacity()
	{
		// The lens and HUD sample the same fade once per update.
		ulong now = Main.GameUpdateCount;
		if (now != gridFrame) {
			float target = .8f * MathHelper.Clamp(1f - Main.LocalPlayer.velocity.Length() / 6f, 0f, 1f);
			gridAlpha = now == gridFrame + 1 ? MathHelper.Lerp(gridAlpha, target, .2f) : target;
			gridFrame = now;
		}
		return gridAlpha;
	}
	internal static float MarkerScale => Math.Min(PlayerInput.RealScreenWidth / 1920f, PlayerInput.RealScreenHeight / 1080f);

	internal static bool UsesHeldItemStyle => MobileJoystickConfig.Instance?.CursorStyle == MobileCursorStyle.HeldItemFlame;
	private static bool CanReplaceLockMarker => UsesHeldItemStyle && MobileJoystickInput.CanUseWorldItem && !Main.playerInventory
		&& !Main.gameMenu && !Main.hideUI && Main.hasFocus && !Main.drawingPlayerChat && Main.LocalPlayer.talkNPC < 0
		&& !Main.LocalPlayer.dead && !Main.LocalPlayer.ghost && !MobileTouchInput.UsingKeyboardMouse && !InputDeviceHud.MouseVisible;
	private static NPC LockedReticleTarget => CanReplaceLockMarker && MobileJoystickInput.SmartCursorEnabled && MobileJoystickInput.FullWeaponCursor ? MobileTargetLock.ActiveTarget : null;

	private static NPC reticleTarget;
	private static Vector2 transitionStart, reticleWorld;
	private static float startRadius, currentRadius;
	private static double transitionTime, lastReticleTime = -1, firingSince;
	private static bool wasFiring;
	internal static Vector2? DrawnLockCursor { get; private set; }
	internal static Vector2? VisibleLockCursor => !MobileJoystickInput.DirectionalCursor && LockedReticleTarget != null ? DrawnLockCursor : null;
	internal static void BeginCursorFrame() => DrawnLockCursor = null;

	private static void ResetReticleTracking()
	{
		DrawnLockCursor = null;
		reticleTarget = null;
		lastReticleTime = -1;
		wasFiring = false;
	}

	private static void DrawItemAim(SpriteBatch batch, Vector2 point, float scale, Vector2 ratio, Vector2 offset, float fade = 1f)
	{
		var config = MobileJoystickConfig.Instance;
		var player = Main.LocalPlayer;
		var target = LockedReticleTarget;
		double now = Now;
		bool continuous = lastReticleTime >= 0 && now - lastReticleTime < .5;
		lastReticleTime = now;
		Vector2 world = MobileWorldInteraction.ToWorld(point);
		if (target != null) {
			if (target != reticleTarget || !continuous) {
				transitionStart = continuous ? reticleWorld : world;
				startRadius = continuous ? currentRadius : 0f;
				transitionTime = now;
			}
			float progress = MathHelper.SmoothStep(0f, 1f, Math.Clamp((float)((now - transitionTime) / .32), 0f, 1f));
			world = Vector2.Lerp(transitionStart, target.Center, progress);
			float radius = (target.Size * Main.GameViewMatrix.Zoom).Length() * .5f;
			currentRadius = MathHelper.Lerp(startRadius, radius, progress);
		} else currentRadius = 0f;
		reticleTarget = target;
		reticleWorld = world;
		bool red = target != null || MobileReticleHitFeedback.Active;
		bool firing = red || player.itemAnimation > 0 || player.channel || player.controlUseItem;
		if (firing && (!wasFiring || !continuous)) firingSince = now;
		wasFiring = firing;
		float rotation = firing ? (float)((now - firingSince) % 2.16 / 2.16) * MathHelper.TwoPi : 0f;
		Vector2 screen = target == null ? point : MobileJoystickInput.ClampItemCursor(MobileWorldInteraction.ToScreen(world));
		if (target != null && ratio == Vector2.One && offset == Vector2.Zero) DrawnLockCursor = screen;
		MobileHeldItemReticle.Draw(batch, screen * ratio + offset, CursorDiameter(config.AimReticleSize, scale) * 2.4f,
			false, red, currentRadius * Math.Max(ratio.X, ratio.Y), rotation, config.CursorOpacity * fade);
	}

	// Sample the same tick in the world, magnifier and menus. Never stack the host's cursorScale on top.
	private static MobileCursorPulse Pulse => new(Main.GameUpdateCount);

	private static void DrawCursorShape(SpriteBatch batch, Vector2 center, float diameter, bool ring, float fade = 1f)
	{
		var config = MobileJoystickConfig.Instance;
		if (UsesHeldItemStyle) {
			if (ring) MobileHeldItemReticle.Draw(batch, center, diameter, true, false, 0f, 0f, config.CursorOpacity * fade);
			else MobileFlameCross.Draw(batch, center, diameter, config.CursorOpacity);
			return;
		}
		Color fill = Main.mouseColor;
		Color border = Main.MouseBorderColor;
		if (!Main.gameMenu && Main.LocalPlayer.hasRainbowCursor) {
			// Match the four-second Empress hue cycle on every visible part of the cursor.
			fill = Main.hslToRgb(Main.GlobalTimeWrappedHourly * .25f % 1f, 1f, .5f);
			border = Color.FromNonPremultiplied(fill.R, fill.G, fill.B, border.A);
		} else {
			border = Color.FromNonPremultiplied(border.R, border.G, border.B, border.A);
		}
		float opacity = (config?.CursorOpacity ?? 1f) * fade;
		var style = config?.CursorStyle ?? MobileCursorStyle.Vanilla;
		// Keep subpixel strokes on a sample in the magnifier's point-filtered pass.
		if (diameter < 8f && (!ring || style != MobileCursorStyle.Vanilla))
			center = new Vector2(MathF.Floor(center.X) + .5f, MathF.Floor(center.Y) + .5f);
		NativeControlTheme.DrawCursorShape(batch, center, diameter, ring, style,
			fill * opacity, border * opacity);
	}

	internal static void DrawCursorStylePreview(SpriteBatch batch, Rectangle bounds, MobileCursorStyle style)
	{
		if (bounds.Width <= 0 || bounds.Height <= 0) return;
		Vector2 center = bounds.Location.ToVector2() + bounds.Size() * .5f;
		var pulse = Pulse;
		// Keep the two centers fixed even when their sprites expand.
		float baseSize = Math.Min(bounds.Height * .84f, bounds.Width * .4f);
		Vector2 offset = new(baseSize * .64f, 0f);
		float diameter = baseSize * pulse.Scale;
		if (style == MobileCursorStyle.HeldItemFlame) {
			MobileHeldItemReticle.Draw(batch, center - offset, diameter, true, false, 0f, 0f);
			MobileFlameCross.Draw(batch, center + offset, diameter * .78f);
		} else {
			Color fill = Color.White, border = new Color(27, 30, 38);
			NativeControlTheme.DrawCursorShape(batch, center - offset, diameter, true, style, fill, border);
			NativeControlTheme.DrawCursorShape(batch, center + offset, diameter, false, style, fill, border);
		}
	}

	internal static void DrawCursorPreview(SpriteBatch batch, Vector2 ringCenter, Vector2 crossCenter, float diameter)
	{
		diameter *= Pulse.Scale;
		DrawCursorShape(batch, ringCenter, diameter, ring: true);
		DrawCursorShape(batch, crossCenter, diameter, ring: false);
	}

	// Both world markers follow Terraria's cursor pulse around their aim point.
	// The configured size is the base diameter (44 = 56 pixels at 1080p).
	private static float CursorDiameter(float? size, float scale) =>
		(size ?? MobileJoystickConfig.DefaultCursorSize) * (56f / 44f) * scale * Pulse.Scale;

	internal static void MarkerBounds(bool ring, out Vector2 min, out Vector2 max)
	{
		var config = MobileJoystickConfig.Instance;
		float size = (ring ? config?.AimReticleSize : config?.AimCrosshairSize) ?? MobileJoystickConfig.DefaultCursorSize;
		// At the largest pulse include the 3px mask border, the flame tips, or the rotating item orbit.
		float extent = UsesHeldItemStyle ? (ring ? 1.4f : .75f) : 59f / 112f;
		float inset = MathF.Ceiling(size * (56f / 44f) * MarkerScale * 1.1f * extent);
		MobileStickMotion.Viewport(new Vector2(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight), inset, out min, out max);
	}

	internal static void DrawRing(SpriteBatch batch, Vector2 marker, float scale, float fade = 1f)
	{
		float diameter = CursorDiameter(MobileJoystickConfig.Instance?.AimReticleSize, scale);
		DrawCursorShape(batch, marker, diameter, ring: true, fade: fade);
	}

	// Scene touches and the aim stick share one marker policy. Only the image is
	// magnified; the marker retains a readable size inside the lens.
	internal static void DrawAimMarker(SpriteBatch batch, Vector2 point, float scale,
		Rectangle? lens = null, Rectangle? sampled = null, (Vector2 Offset, Vector2 Zoom)? sampledGrid = null)
	{
		Vector2 ratio = lens.HasValue ? lens.Value.Size() / sampled.Value.Size() : Vector2.One;
		Vector2 offset = lens.HasValue ? lens.Value.Location.ToVector2() - sampled.Value.Location.ToVector2() * ratio : Vector2.Zero;
		Vector2 marker = point * ratio + offset;
		if (MobileJoystickInput.SmartCursorEnabled) {
			float fade = lens.HasValue || LockedReticleTarget != null ? 1f : MobileJoystickInput.MarkerOpacity;
			if (UsesHeldItemStyle) {
				if (lens.HasValue || !replacesLockLayer || LockedReticleTarget == null)
					DrawItemAim(batch, point, scale, ratio, offset, fade);
			} else DrawRing(batch, marker, scale, fade);
		} else {
			if (UsesHeldItemStyle) ResetReticleTracking();
			DrawPrecisionCross(batch, point, marker, scale, ratio, sampledGrid);
		}
	}

	private static (Vector2 Offset, Vector2 Zoom) PrecisionGridAt(Vector2 point)
	{
		// Match the two mouse truncations and inverted gravity in SetPointer and SetZoom_MouseInWorld.
		Vector2 viewport = new(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		Vector2 middle = viewport * .5f;
		Vector2 local = (middle + (point.ToPoint().ToVector2() - middle) / Main.GameViewMatrix.Zoom.X).ToPoint().ToVector2();
		if (Main.LocalPlayer.gravDir == -1f) local.Y = viewport.Y - local.Y;
		Point tile = (Main.screenPosition + local).ToTileCoordinates();
		return (MobileWorldInteraction.ToScreen(tile.ToWorldCoordinates()) - point, Main.GameViewMatrix.Zoom);
	}

	internal static void DrawPrecisionCross(SpriteBatch batch, Vector2 point, Vector2 marker, float scale, Vector2 ratio,
		(Vector2 Offset, Vector2 Zoom)? sampledGrid = null)
	{
		if (Main.MouseShowBuildingGrid && UsesPrecisionGrid(Main.LocalPlayer.HeldItem, MobileJoystickInput.SmartCursorEnabled)) {
			var (offset, zoom) = sampledGrid ?? PrecisionGridAt(point);
			Texture2D grid = TextureAssets.CursorRadial.Value;
			float opacity = GridOpacity();
			if (opacity >= 1f / 255f) {
				batch.Draw(grid, marker + offset * ratio, null, Color.White * opacity,
					0f, grid.Size() * .5f, zoom * ratio, SpriteEffects.None, 0f);
			}
		}
		DrawWorldCross(batch, marker, scale);
	}

	internal static void DrawWorldCross(SpriteBatch batch, Vector2 marker, float scale)
	{
		float diameter = CursorDiameter(MobileJoystickConfig.Instance?.AimCrosshairSize, scale);
		DrawCursorShape(batch, marker, diameter, ring: false);
	}

	private bool DrawLens()
	{
		if (!MobileWorldInteraction.ShowMagnifier) return true;
		int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
		Vector2 point = MobileWorldInteraction.PrecisionPosition;
		Rectangle frame = LensBounds(point, width, height);
		Rectangle lens = LensInterior(frame);
		Texture2D texture = capturedScene ? Main.screenTarget : fallback;
		if (texture == null || texture.IsDisposed || (!capturedScene && !fallbackReady)) return true;
		Rectangle screenSample = capturedScene ? SampleBounds(point, width, height) : fallbackScreenSample;
		Rectangle sample = capturedScene ? ToTexture(screenSample, width, height, texture.Width, texture.Height)
			: fallbackTextureSample;
		var batch = Main.spriteBatch;
		var device = batch.GraphicsDevice;
		batch.Draw(TextureAssets.MagicPixel.Value, frame, Color.Black);
		batch.End();
		var previousClip = device.ScissorRectangle;
		lensClip ??= new RasterizerState { ScissorTestEnable = true, CullMode = CullMode.None };
		device.ScissorRectangle = lens;
		batch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.PointClamp, DepthStencilState.None, lensClip);
		try {
			batch.Draw(texture, lens, sample, Color.White);
			// The frame follows the finger, but aim and grid must describe the pixels inside it.
			DrawAimMarker(batch, capturedScene ? point : fallbackPoint, MarkerScale * .5f, lens, screenSample,
				capturedScene ? null : fallbackGrid);
		}
		finally {
			batch.End();
			device.ScissorRectangle = previousClip;
			// GameInterfaceLayer owns the surrounding batch lifetime.
			batch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp,
				DepthStencilState.None, RasterizerState.CullCounterClockwise);
		}
		return true;
	}
}
