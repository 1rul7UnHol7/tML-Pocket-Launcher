using System;
using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.GameInput;

namespace MobileJoystick;

// Each title screen reports its geometry after it draws its real content.
// The overlay draws only selection handles and the editing toolbar.
internal static class MobileTitleEditor
{
	[DllImport("main", EntryPoint = "tml_pocket_bridge_take_title_editor")]
	private static extern int TakeRequest(int available);
	private static MobileInterfaceLayoutProfile draft;
	private static MobileInterfaceRegion? visible, selected;
	private static int menuMode, touch = -1;
	private static bool wasDown, waitForRelease, dragging, resizing, saveFailed;
	private static Vector2 pointer, start, originalCenter;
	private static float originalScale;
	private static int toolPressed = -1;
	internal static bool Active => draft != null;
	internal static MobileInterfaceLayoutProfile Draft => draft;
	private static string T(string key) => MobileSettingsCatalog.Text(key);

	internal static void Open()
	{
		if (MobileJoystickConfig.Instance == null || !Main.gameMenu) return;
		draft = MobileJoystickConfig.Instance.InterfaceLayout?.Clone() ?? new MobileInterfaceLayoutProfile();
		selected = null;
		waitForRelease = true;
		wasDown = dragging = resizing = saveFailed = false;
		touch = toolPressed = -1;
	}

	internal static bool Close()
	{
		if (!Active) return false;
		draft = null;
		selected = null;
		return true;
	}

	internal static void Unload()
	{
		Close();
		visible = null;
		TakeRequest(0);
	}

	internal static void Update()
	{
		bool available = Main.gameMenu && Main.hasFocus && visible.HasValue && Main.menuMode == menuMode &&
			!PlayerInput.WritingText && !MobileJoystickInput.UseNativeInterface;
		if (TakeRequest(available && !Active ? 1 : 0) != 0) Open();
		if (!Active) return;
		if (!Main.gameMenu || Main.menuMode != menuMode) { Close(); return; }
		bool down = MobileTouchInput.ReadUiPointer(ref touch, ref pointer, out bool cancelled);
		if (cancelled || !Main.hasFocus) { waitForRelease = true; dragging = false; toolPressed = -1; }
		if (waitForRelease) { waitForRelease = down; wasDown = down; return; }
		int w = PlayerInput.RealScreenWidth, h = PlayerInput.RealScreenHeight;
		if (down && !wasDown) {
			start = pointer;
			toolPressed = ToolAt(pointer.ToPoint(), w, h);
			if (toolPressed < 0 && visible is {} scene) {
				if (IsTitle(scene)) {
					selected = null;
					for (int i = MobileTitleLayout.Regions.Length - 1; i >= 0; i--) {
						var id = MobileTitleLayout.Regions[i];
						if (Bounds(id,w,h).Contains(pointer.ToPoint())) { selected = id; break; }
					}
				} else selected = Bounds(scene,w,h).Contains(pointer.ToPoint()) ? scene : null;
				if (selected is {} region) {
					var bounds = Bounds(region,w,h);
					dragging = true;
					resizing = Handle(bounds).Contains(pointer.ToPoint());
					originalCenter = bounds.Center.ToVector2();
					originalScale = region == MobileInterfaceRegion.SettingsMenu
						? bounds.Width / (float)Math.Max(1, DefaultBounds(region, w, h).Width) : draft.Get(region).Scale;
				}
			}
		}
		if (dragging && (down || wasDown) && selected is {} target) {
			var delta = pointer - start;
			var center = resizing ? originalCenter : originalCenter + delta;
			var defaults = DefaultBounds(target,w,h);
			float scale = resizing ? originalScale + 2 * Vector2.Dot(delta, defaults.Size()) / Math.Max(1, defaults.Size().LengthSquared()) : originalScale;
			if (delta.LengthSquared() >= 1)
				draft.Set(target, new MobileInterfaceRegionLayout { CenterX = center.X / w, CenterY = center.Y / h, Scale = scale });
		}
		if (!down && wasDown) {
			if (toolPressed >= 0 && ToolAt(pointer.ToPoint(), w, h) == toolPressed) {
				if (toolPressed == 0 && selected is {} region) draft.Reset(region);
				if (toolPressed == 1) Close();
				if (toolPressed == 2) Save();
				if (toolPressed >= 3 && selected is {} id) {
					var bounds = Bounds(id, w, h);
					draft.Set(id, new MobileInterfaceRegionLayout {
						CenterX = bounds.Center.X / (float)w, CenterY = bounds.Center.Y / (float)h,
						Scale = draft.Get(id).Scale + (toolPressed == 3 ? -.1f : .1f)
					});
				}
			}
			dragging = false;
			toolPressed = -1;
		}
		wasDown = down;
	}

	private static void Save()
	{
		var config = MobileJoystickConfig.Instance;
		var previous = config.InterfaceOverride;
		try { config.InterfaceLayout = draft; config.SaveFromMobileMenu(); Close(); }
		catch (Exception error) {
			config.InterfaceLayout = previous;
			saveFailed = true;
			MobileControlsSession.Logger.Error("Could not save title menu layout", error);
		}
	}

	internal static void BeginFrame() => visible = null;
	private static bool IsTitle(MobileInterfaceRegion region) => Array.IndexOf(MobileTitleLayout.Regions, region) >= 0;

	private static Rectangle DefaultBounds(MobileInterfaceRegion id, int w, int h)
	{
		if (id == MobileInterfaceRegion.SettingsMenu) return new MobileMenuLayout(w, h, true, editing: true).VisibleBounds;
		return IsTitle(id) ? ToPixels(MobileTitleLayout.DefaultBounds(id, Main.screenWidth, Main.screenHeight), w, h)
			: MobileMenuPanelGeometry.DefaultBounds(id,w,h);
	}

	private static Rectangle ToPixels(Rectangle rect, int w, int h)
	{
		float sx = w / (float)Math.Max(1, Main.screenWidth), sy = h / (float)Math.Max(1, Main.screenHeight);
		return new((int)Math.Round(rect.X * sx), (int)Math.Round(rect.Y * sy), (int)Math.Round(rect.Width * sx), (int)Math.Round(rect.Height * sy));
	}

	private static Rectangle Bounds(MobileInterfaceRegion region,int w,int h)
	{
		if (IsTitle(region)) return ToPixels(MobileTitleLayout.Bounds(region,Main.screenWidth,Main.screenHeight,draft),w,h);
		if (region == MobileInterfaceRegion.SettingsMenu) return new MobileMenuLayout(w, h, true).VisibleBounds;
		var design = MobileMenuPanelGeometry.Design(region);
		var (scale,x,y) = MobileMenuPanelGeometry.Canvas(region,w,h);
		return new((int)(x + design.X * scale), (int)(y + design.Y * scale), (int)(design.Width * scale), (int)(design.Height * scale));
	}

	private static Rectangle Handle(Rectangle bounds) {
		int size = Math.Max(6, Math.Min(bounds.Height / 2, PlayerInput.RealScreenHeight / 23));
		return new(bounds.Right - size, bounds.Bottom - size, size, size);
	}

	private static Rectangle Tool(int i, int w, int h) {
		int height = Math.Max(22, h / 14), width = Math.Min(w / 4, height * 3);
		if (i >= 3) return new(5 + (i - 3) * (height + 4), 5, height, height);
		return new(w - (3-i) * (width + 4) - 5, 5, width, height);
	}
	private static int ToolAt(Point point,int w,int h) {
		for (int i=0; i<(selected.HasValue ? 5 : 3); i++) if (Tool(i,w,h).Contains(point)) return i;
		return -1;
	}

	internal static void AfterScreen(MobileInterfaceRegion scene)
	{
		visible = scene;
		menuMode = Main.menuMode;
		if (!Active) return;
		if (!IsTitle(scene)) selected = scene;
		int w = PlayerInput.RealScreenWidth, h = PlayerInput.RealScreenHeight;
		var batch = Main.spriteBatch;
		batch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp, DepthStencilState.None, RasterizerState.CullNone);
		try {
			var pixel = TextureAssets.MagicPixel.Value;
			if (selected is {} id) {
				var rect = Bounds(id,w,h);
				int edge = Math.Max(1, h / 300);
				var tint = PcUiPalette.Active ? PcUiPalette.Focus : new Color(120,211,239);
				batch.Draw(pixel,new Rectangle(rect.X,rect.Y,rect.Width,edge),tint);
				batch.Draw(pixel,new Rectangle(rect.X,rect.Bottom-edge,rect.Width,edge),tint);
				batch.Draw(pixel,new Rectangle(rect.X,rect.Y,edge,rect.Height),tint);
				batch.Draw(pixel,new Rectangle(rect.Right-edge,rect.Y,edge,rect.Height),tint);
				batch.Draw(pixel,Handle(rect),tint);
			}
			for (int i=0; i<(selected.HasValue ? 5 : 3); i++) {
				var rect = Tool(i,w,h);
				batch.Draw(pixel,rect,PcUiPalette.Active ? PcUiPalette.Button * .92f : new Color(28,38,50,235));
				string label = i == 3 ? "−" : i == 4 ? "+" : T(i == 0 ? "ResetRegion" : i == 1 ? "Discard" : "Apply");
				var font = FontAssets.MouseText.Value;
				var size = font.MeasureString(label);
				float scale = Math.Min(rect.Height * .72f / Math.Max(1,size.Y), rect.Width * .88f / Math.Max(1,size.X));
				Utils.DrawBorderString(batch,label,rect.Center.ToVector2(),Color.White,scale,.5f,.5f);
			}
			if (saveFailed) Utils.DrawBorderString(batch,T("InterfaceLayoutCouldNotBeSavedCheckFilePermissionsAndRetry"),new Vector2(w/2f,h*.82f),Color.OrangeRed,.8f,.5f);
		} finally { batch.End(); }
	}
}
