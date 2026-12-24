using System;
using System.Runtime.CompilerServices;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using ReLogic.Content;
using Terraria.GameContent;
using MonoMod.Cil;
using Terraria;
using Terraria.GameContent.UI.Minimap;
using Terraria.GameInput;
using Terraria.ModLoader;

namespace MobileJoystick;

// Keep vanilla minimap artwork and map layers while adapting its mobile viewport.
public partial class MobileMinimapSystem : MobileSystem
{
	internal const int FrameWidth = 272, FrameHeight = 180;
	private bool viewportHookApplied;
	private Rectangle frameBounds;
	private Rectangle mobileOpening, importedOpening;

	// Only the framed HUD map uses this selection. Fullscreen and overlay maps have their own transforms.
	private static MinimapFrame NativeFrame => MobileJoystickConfig.Instance?.LargeMinimap == true
		&& Main.MinimapFrameManagerInstance is { } manager ? ActiveFrameField?.GetValue(manager) as MinimapFrame : null;

	internal static Point LogicalFrameSize {
		get {
			if (NativeFrame is not { } frame) return new(FrameWidth, FrameHeight);
			Texture2D texture = FrameTexture(frame).Value;
			return new(texture.Width, texture.Height);
		}
	}

	// The standard mobile frames include transparent padding around the decorative rim.
	internal static Rectangle VisibleFrame(Rectangle frame)
	{
		if (NativeFrame is { } native) {
			var texture = FrameTexture(native).Value;
			var system = MobileControlsSession.Get<MobileMinimapSystem>();
			var visible = system.apertures.GetValue(texture, MeasureTexture).Visible;
			float pixels = frame.Width / (float)texture.Width;
			int left = (int)MathF.Round(visible.Left * pixels), top = (int)MathF.Round(visible.Top * pixels);
			return new Rectangle(frame.X + left, frame.Y + top,
				(int)MathF.Round(visible.Right * pixels) - left, (int)MathF.Round(visible.Bottom * pixels) - top);
		}
		if (Main.MinimapFrameManagerInstance?.ActiveSelectionKeyName is "Leaf" or "Sticks" or "StoneGold" or "TwigLeaf" or "Valkyrie") return frame;
		int xInset = (int)MathF.Round(frame.Width * (6f / FrameWidth));
		int yInset = (int)MathF.Round(frame.Height * (4f / FrameHeight));
		frame.Inflate(-xInset, -yInset);
		return frame;
	}

	// Layout stays active while menus suspend gameplay input.
	private bool UseMobileMap => viewportHookApplied && !Main.gameMenu && !Main.mapFullscreen && Main.mapStyle == 1
		&& !PlayerInput.UsingGamepad && !MobileJoystickInput.AutoHiddenForKeyboardMouse
		&& MobileJoystickConfig.Instance is { EnableMobileControls: true, UseMobileMinimap: true };

	internal static Rectangle TouchBounds()
	{
		if (!Main.mapEnabled || Main.mapStyle != 1 || Main.mapFullscreen || Main.hideUI || Main.gameMenu
			|| MobileInventorySystem.Active && !MobileInventorySystem.MinimapVisible) return Rectangle.Empty;

		return HudBounds(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight, visibleFrame: false);
	}

	internal static bool HasVanillaMinimap => Main.mapEnabled && Main.mapStyle == 1 && !Main.mapFullscreen
		&& !MobileControlsSession.Get<MobileMinimapSystem>().UseMobileMap;

	internal static Rectangle VisibleHudBounds(int width, int height) => HudBounds(width, height, visibleFrame: true);

	private static Rectangle HudBounds(int width, int height, bool visibleFrame)
	{
		if (MobileControlsSession.Get<MobileMinimapSystem>().UseMobileMap) {
			Rectangle frame = MobileJoystickLayout.GetMinimapBounds(MobileJoystickConfig.Instance, width, height);
			return visibleFrame ? VisibleFrame(frame) : frame;
		}

		// Vanilla keeps its last drawn viewport in map coordinates.
		float scale = Main.UIScale * Main.MapScale;
		return new Rectangle((int)MathF.Round(Main.miniMapX * scale), (int)MathF.Round(Main.miniMapY * scale),
			(int)MathF.Round(Main.miniMapWidth * scale), (int)MathF.Round(Main.miniMapHeight * scale));
	}

	// ActiveSelection is declared on the generic SelectionHolder base.
	private static readonly System.Reflection.FieldInfo ActiveFrameField = typeof(MinimapFrameManager).BaseType?.GetField(
		"ActiveSelection", System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Public);

	[UnsafeAccessor(UnsafeAccessorKind.Field, Name = "_frameTexture")]
	private static extern ref Asset<Texture2D> FrameTexture(MinimapFrame frame);

	[UnsafeAccessor(UnsafeAccessorKind.Field, Name = "_frameOffset")]
	private static extern ref Vector2 FrameOffset(MinimapFrame frame);

	public override void Load()
	{
		if (Main.dedServ) {
			return;
		}

		IL_Main.DrawMap += ModifyMinimapViewport;
		On_Main.DrawMap += DrawMap;
		On_Main.DoDraw_UpdateCameraPosition += UpdateMapCamera;
		On_Main.DrawMapFullscreenBackground += DrawFullscreenBackground;
		On_MinimapFrame.Update += UpdateFrame;
		On_MinimapFrame.DrawBackground += DrawBackground;
		On_MinimapFrame.DrawForeground += DrawForeground;
	}

	public override void Unload()
	{
		if (!Main.dedServ) {
			IL_Main.DrawMap -= ModifyMinimapViewport;
			On_Main.DrawMap -= DrawMap;
			On_Main.DoDraw_UpdateCameraPosition -= UpdateMapCamera;
			On_Main.DrawMapFullscreenBackground -= DrawFullscreenBackground;
			On_MinimapFrame.Update -= UpdateFrame;
			On_MinimapFrame.DrawBackground -= DrawBackground;
			On_MinimapFrame.DrawForeground -= DrawForeground;
		}
		viewportHookApplied = false;
		mobileMapWasDrawn = false;
	}

	private bool mobileMapWasDrawn;

	public override void OnWorldUnload()
	{
		mobileMapWasDrawn = false;
		drawnFrame = null;
		ResetButtonTouch();
	}

	private void UpdateMapCamera(On_Main.orig_DoDraw_UpdateCameraPosition orig)
	{
		orig();
		if (!mobileMapWasDrawn || Main.mapFullscreen) return;
		mobileMapWasDrawn = false;
		// A map teleport or the camera snap on the first world frame can arm the splash fade.
		if (!Main.gameMenu && !Main.LocalPlayer.dead && Main.BlackFadeIn > 0) Main.BlackFadeIn = 0;
	}

	private void DrawMap(On_Main.orig_DrawMap orig, Main self, GameTime time)
	{
		// IngameOptions also calls DrawMap directly, bypassing interface layers.
		if (MobileMenuSystem.IsPauseMenuOpen || MobileChatSystem.IsOpen) return;
		if (!UseMobileFullscreen) { orig(self, time); return; }
		mobileMapWasDrawn = true;
		DrawFullscreenMapInput(orig, self, time);
		if (Main.mapFullscreen) DrawFullscreenControls();
	}

	private static void DrawFullscreenMapInput(On_Main.orig_DrawMap orig, Main self, GameTime time)
	{
		bool left = Main.mouseLeft, leftRelease = Main.mouseLeftRelease;
		int x = Main.mouseX, y = Main.mouseY, rawX = 0, rawY = 0;
		Vector2? press = MobileJoystickInput.ConsumeMapTap();
		bool inject = press.HasValue && Main.hasFocus;
		try {
			Main.mouseLeft = Main.mouseLeftRelease = inject;
			if (inject) {
				PlayerInput.SetZoom_Unscaled();
				rawX = Main.mouseX; rawY = Main.mouseY;
				Main.mouseX = (int)press.Value.X; Main.mouseY = (int)press.Value.Y;
				PlayerInput.CacheMousePositionForZoom();
			}
			orig(self, time);
		}
		finally {
			if (inject) {
				Main.mouseX = rawX; Main.mouseY = rawY;
				PlayerInput.CacheMousePositionForZoom();
			}
			Main.mouseLeft = left; Main.mouseLeftRelease = leftRelease;
			Main.mouseX = x; Main.mouseY = y;
		}
	}

	private void ModifyMinimapViewport(ILContext il)
	{
		RemoveDesktopMapClose(il);
		ILCursor cursor = new(il);
		// The second assignment follows vanilla's map-scale conversion. Override all
		// four viewport fields here, before any tile ranges or icon bounds are read.
		if (!cursor.TryGotoNext(MoveType.After, instruction => instruction.MatchStsfld<Main>(nameof(Main.miniMapY)))
			|| !cursor.TryGotoNext(MoveType.After, instruction => instruction.MatchStsfld<Main>(nameof(Main.miniMapY)))) {
			MobileControlsSession.Logger.Warn("Mobile minimap viewport hook unavailable; retaining the vanilla minimap.");
			return;
		}
		var scaleCursor = new ILCursor(il);
		if (!scaleCursor.TryGotoNext(MoveType.After, instruction => instruction.MatchLdsfld<Main>(nameof(Main.MapScale)))) {
			MobileControlsSession.Logger.Warn("Mobile minimap draw scale hook unavailable; retaining the vanilla minimap.");
			return;
		}
		// Match the terrain tile draw after the framed map's DrawTo call. Other map
		// layers, including icons and the foreground frame, keep their own draws.
		var terrain = new ILCursor(il);
		if (terrain.TryGotoNext(MoveType.After, i => i.MatchCallvirt<MinimapFrameManager>("DrawTo"))
			&& terrain.TryGotoNext(MoveType.After, i => i.MatchLdfld<Main>("mapTarget"))
			&& terrain.TryGotoNext(i => i.MatchCallvirt<SpriteBatch>(nameof(SpriteBatch.Draw))
				&& i.Operand is Mono.Cecil.MethodReference m && m.Parameters.Count == 9
				&& m.Parameters[1].ParameterType.FullName == typeof(Vector2).FullName
				&& m.Parameters[6].ParameterType.FullName == typeof(float).FullName)) {
			terrain.Remove();
			terrain.EmitDelegate<Action<SpriteBatch, Texture2D, Vector2, Rectangle?, Color, float, Vector2, float, SpriteEffects, float>>(DrawTerrainTile);
		}
		scaleCursor.EmitDelegate<Func<float, float>>(EffectiveMapScale);
		cursor.EmitDelegate<Action>(ApplyViewport);
		viewportHookApplied = true;
	}

	private void ApplyViewport()
	{
		if (!UseMobileMap) {
			return;
		}
		Rectangle aperture = ActiveFrameField?.GetValue(Main.MinimapFrameManagerInstance) is MinimapFrame frame
			? SelectOpening(FrameTexture(frame).Value, MobileJoystickConfig.Instance.LargeMinimap) : mobileOpening;
		Main.miniMapX = frameBounds.X + aperture.X;
		Main.miniMapY = frameBounds.Y + aperture.Y;
		Main.miniMapWidth = aperture.Width;
		Main.miniMapHeight = aperture.Height;
	}

	private float EffectiveMapScale(float vanilla)
	{
		activeBands = null;
		if (!UseMobileMap) return vanilla;
		Rectangle bounds = MobileJoystickLayout.GetMinimapBounds(MobileJoystickConfig.Instance,
			PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		MobileMenuSystem.RecordHudRegion(MobileInterfaceRegion.Minimap, bounds);
		Point size = LogicalFrameSize;
		float pixelsPerUnit = bounds.Width / (float)size.X;
		buttonScale = pixelsPerUnit;
		frameBounds = new Rectangle((int)MathF.Round(bounds.X / pixelsPerUnit), (int)MathF.Round(bounds.Y / pixelsPerUnit), size.X, size.Y);
		(mobileOpening, importedOpening) = FrameOpenings(Main.MinimapFrameManagerInstance.ActiveSelectionKeyName);
		return pixelsPerUnit / Main.UIScale;
	}

	// The importer fits the PE frame into a desktop XNB in nine slices. Map those
	// slices back onto the original frame so each theme keeps its own margins.
	private static (Rectangle mobile, Rectangle imported) FrameOpenings(string theme) => theme switch {
		"Golden"    => (new(18, 16, 236, 146), new(8, 8, 236, 236)),
		"Leaf"      => (new(26, 22, 220, 138), new(22, 22, 224, 228)),
		"Remix" or "Retro" => (new(20, 18, 232, 142), new(10, 10, 232, 232)),
		"Sticks"    => (new(22, 20, 228, 140), new(12, 12, 228, 230)),
		"StoneGold" => (new(18, 16, 236, 144), new(12, 12, 236, 236)),
		"TwigLeaf"  => (new(20, 20, 232, 132), new(32, 20, 214, 222)),
		"Valkyrie"  => (new(20, 24, 232, 136), new(10, 16, 232, 226)),
		_           => (new(20, 18, 232, 142), new(8, 14, 232, 232))
	};

	private void DrawBackground(On_MinimapFrame.orig_DrawBackground orig, MinimapFrame frame, SpriteBatch batch)
	{
		if (!UseMobileMap) { orig(frame, batch); return; }
		var pixel = TextureAssets.MagicPixel.Value;
		var color = Color.Black * Main.mapMinimapAlpha;
		if (activeBands != null) {
			foreach (var band in activeBands) {
				batch.Draw(pixel, new Vector2(frameBounds.X + band.X, frameBounds.Y + band.Y), null, color, 0f, Vector2.Zero,
					new Vector2((band.Z - band.X) / pixel.Width, (band.W - band.Y) / pixel.Height), SpriteEffects.None, 0f);
			}
		} else batch.Draw(pixel, new Rectangle(Main.miniMapX, Main.miniMapY, Main.miniMapWidth, Main.miniMapHeight), color);
	}

	private void DrawForeground(On_MinimapFrame.orig_DrawForeground orig, MinimapFrame frame, SpriteBatch batch)
	{
		if (!UseMobileMap) { orig(frame, batch); return; }
		bool native = NativeFrame != null;
		if (native) orig(frame, batch);
		else DrawMobileFrame(frame, batch);
		DrawButtonFeedback(frame, batch, native);
	}

	private void DrawMobileFrame(MinimapFrame frame, SpriteBatch batch)
	{
		Texture2D texture = FrameTexture(frame).Value;
		if (!DrawsSliced(texture)) {
			batch.Draw(texture, frameBounds, Color.White);
			return;
		}
		ReadOnlySpan<int> srcX = stackalloc int[] { 0, importedOpening.Left, importedOpening.Right, texture.Width };
		ReadOnlySpan<int> srcY = stackalloc int[] { 0, importedOpening.Top, importedOpening.Bottom, texture.Height };
		ReadOnlySpan<int> dstX = stackalloc int[] { 0, mobileOpening.Left, mobileOpening.Right, FrameWidth };
		ReadOnlySpan<int> dstY = stackalloc int[] { 0, mobileOpening.Top, mobileOpening.Bottom, FrameHeight };
		for (int y = 0; y < 3; y++) {
			for (int x = 0; x < 3; x++) {
				var source = new Rectangle(srcX[x], srcY[y], srcX[x + 1] - srcX[x], srcY[y + 1] - srcY[y]);
				var target = new Rectangle(frameBounds.X + dstX[x], frameBounds.Y + dstY[y], dstX[x + 1] - dstX[x], dstY[y + 1] - dstY[y]);
				batch.Draw(texture, target, source, Color.White);
			}
		}
	}

	private void UpdateFrame(On_MinimapFrame.orig_Update orig, MinimapFrame self)
	{
		// The mobile minimap uses the HUD toolbar and touch gestures.
		if (!UseMobileMap) { orig(self); return; }
		if (NativeFrame != null) {
			// DrawTo derives the frame position from the viewport. Keep the old HUD
			// anchor (and native button hitboxes) when the artwork's opening is inset.
			self.MinimapPosition = frameBounds.Location.ToVector2() - FrameOffset(self);
			orig(self);
		}
	}

}
