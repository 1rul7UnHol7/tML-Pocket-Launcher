using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input;
using Terraria;
using Terraria.Audio;
using Terraria.GameContent;
using Terraria.GameInput;
using Terraria.ID;
using Terraria.ModLoader;
using ReLogic.Content;
using ReLogic.Graphics;

namespace MobileJoystick;

internal sealed class MobileTitleSettingsSystem : MobileSystem
{
	private static bool active;
	private static int category;
	private static float scroll;
	private static bool down, previousDown, pressed, released, scrolling;
	private static int touchId = -1;
	private static Vector2 pointer, pressPosition, previousPointer;
	private static List<MobileSetting> items = new();
	private static MobileMenuLayout layout;
	private static MobileSetting slider;
	private static MobileSetting dropdown;
	private static Rectangle sliderBounds;
	private static bool consumed;
	private static bool returningFromKeybinds, settingsDirty, modDirty;
	private static readonly RasterizerState rowsClip = new() { ScissorTestEnable = true, CullMode = CullMode.None };
	private static string T(string key) => MobileSettingsCatalog.Text(key);

	internal static bool Active => active && !Main.dedServ && Main.gameMenu && Main.menuMode == 0 && !MobileJoystickInput.UseNativeInterface;

	public override void OnWorldUnload() => Close();

	internal static void Open()
	{
		active = true;
		Main.menuMode = 0;
		category = 0;
		scroll = 0;
		slider = null;
		dropdown = null;
		items = CreateCategory(category);
		ResetInput(true);
		SoundEngine.PlaySound(SoundID.MenuOpen);
	}

	private static List<MobileSetting> CreateCategory(int index)
	{
		if (index == 10) return LauncherControlPackSettings.Create(() => SelectCategory(10));
		if (index == 8)
			return MobileSettingsCatalog.ModConfigs(config => config.Open(onClose: () => { Main.menuMode = 0; active = true; SelectCategory(8); ResetInput(true); }));
		List<MobileSetting> result = MobileSettingsCatalog.Create(index, OpenKeybindings, () => SelectCategory(8), () => SelectCategory(9), action => pendingDisplayChange = action, includeInterfaceLayoutEditor: false);
		// The touch editor is an in-world overlay and cannot run from the title screen.
		if (index == 5) result.RemoveAt(0);
		if (index == 1) result.Insert(0, new MobileSetting {
			LabelKey = "GameMainMenu", Kind = MobileSettingKind.Action,
			Activate = () => { SaveChanges(); Close(); MobileTitleEditor.Open(); }
		});
		return result;
	}

	private static void OpenKeybindings()
	{
		SaveChanges();
		returningFromKeybinds = true;
		Close();
		Main.menuMode = 888;
		Main.MenuUI.SetState(Main.ManageControlsMenu);
	}

	private static Action pendingDisplayChange;
	internal static void OpenLauncherControlPacks() => SelectCategory(10);
	private static void SelectCategory(int index) { category = index; items = CreateCategory(index); scroll = 0; slider = null; dropdown = null; }

	private static void Close()
	{
		active = false;
		slider = null;
		dropdown = null;
		ResetInput(true);
	}

	internal static bool HandleBack()
	{
		if (!Active) return false;
		if (dropdown != null) dropdown = null;
		else if (category >= 8) SelectCategory(category == 8 ? 7 : 4);
		else {
			SaveChanges();
			Close();
		}
		return true;
	}

	private static void ResetInput(bool wait)
	{
		down = previousDown = pressed = released = scrolling = false;
		touchId = -1;
		if (wait) pressPosition = pointer;
		previousPointer = pointer;
		consumed = false;
	}

	public override void PostUpdateInput()
	{
		if (MobileJoystickInput.UseNativeInterface) {
			returningFromKeybinds = false;
			if (active) {
				SaveChanges();
				Close();
				if (Main.gameMenu && Main.menuMode == 0) Main.menuMode = 11;
			}
			return;
		}
		// UIManageControls returns to the native controls settings menu (1127).
		if (returningFromKeybinds && Main.gameMenu && Main.menuMode is 1127 or 11) {
			returningFromKeybinds = false;
			Main.menuMode = 0;
			active = true;
			SelectCategory(category);
			ResetInput(true);
		}
		else if (returningFromKeybinds && (!Main.gameMenu || Main.menuMode != 888 || Main.MenuUI.CurrentState != Main.ManageControlsMenu)) returningFromKeybinds = false;
		if (!Active) {
			if (active && (!Main.gameMenu || Main.menuMode != 0)) Close();
			return;
		}
		if (MobileTitleEditor.Active) { ResetInput(true); return; }
		ReadPointer();
	}

	private static void ReadPointer()
	{
		down = MobileTouchInput.ReadUiPointer(ref touchId, ref pointer, out bool cancelled);
		if (cancelled) { down = previousDown = pressed = released = false; slider = null; scrolling = false; return; }
		bool justPressed = down && !previousDown;
		pressed |= justPressed;
		released |= !down && previousDown;
		if (justPressed) { pressPosition = pointer; scrolling = false; }
		previousDown = down;
	}

	internal static void DrawOverlay()
	{
		if (slider == null) layout = new MobileMenuLayout(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight, true);
		consumed = false;
		Main.LocalPlayer.mouseInterface = true;
		Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp,
			DepthStencilState.None, RasterizerState.CullCounterClockwise);
		try {
			MobileMenuFrame.DrawSettingsPanel(Main.spriteBatch, layout, .42f);
			Heading(MobileSettingsCatalog.Heading(category));
			DrawTabs();
			DrawRows();
			DrawFooter();
			if (dropdown != null) DrawDropdown();
		}
		finally {
			Main.spriteBatch.End();
			if (released) { slider = null; scrolling = false; }
			pressed = released = false;
			previousPointer = pointer;
		}
		Action displayChange = pendingDisplayChange;
		pendingDisplayChange = null;
		displayChange?.Invoke();
		if (slider == null) SaveChanges();
	}

	private static void DrawTabs()
	{
		for (int slot = 0; slot < MobileSettingsCatalog.VisibleCategories.Length; slot++) {
			int i = MobileSettingsCatalog.VisibleCategories[slot];
			Rectangle r = layout.Tab(slot);
			int activeTab = category == 8 ? 7 : category is 9 or 10 ? 4 : category;
			MobileMenuFrame.DrawTab(Main.spriteBatch, i, r, i == activeTab, layout.Scale);
			if (dropdown == null && !consumed && Hit(r)) {
				SelectCategory(i);
				consumed = true;
			}
		}
	}

	private static void DrawRows()
	{
		Rectangle viewport = category == 9 ? layout.Viewport : layout.ListViewport;
		float maximum = category == 9 ? 0 : Math.Max(0, items.Count * 52 - layout.ListHeight);
		if (viewport.Contains(pointer.ToPoint()) && slider == null && dropdown == null) {
			scroll -= PlayerInput.ScrollWheelDelta / 120f * 40;
			if (down && !pressed && viewport.Contains(pressPosition.ToPoint()) && Math.Abs(pointer.Y - pressPosition.Y) > 8 * layout.Scale) scrolling = true;
			if (scrolling && down) scroll -= (pointer.Y - previousPointer.Y) / layout.Scale;
		}
		scroll = MathHelper.Clamp(scroll, 0, maximum);
		if (slider != null && (down || released)) Change(slider, MathHelper.Lerp(slider.Min, slider.Max, MathHelper.Clamp((pointer.X - sliderBounds.X) / (float)Math.Max(1, sliderBounds.Width), 0, 1)));
		Main.spriteBatch.End();
		var device = Main.instance.GraphicsDevice;
		Rectangle old = device.ScissorRectangle;
		device.ScissorRectangle = Rectangle.Intersect(viewport, device.Viewport.Bounds);
		Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp, DepthStencilState.None, rowsClip);
		try {
			if (category == 9) MobileMenuFrame.CursorHeader(Main.spriteBatch, layout, items,
				(text, bounds) => Label(text, bounds, .78f), Change, pointer, pressed,
				ref consumed, ref slider, ref sliderBounds);
			for (int i = category == 9 ? 2 : 0; i < items.Count; i++) {
				Rectangle r = category == 9 ? layout.CursorAdjustmentRow(i - 2) : layout.Row(i, scroll);
				if (r.Intersects(viewport)) DrawRow(items[i], r);
			}
		}
		finally {
			Main.spriteBatch.End();
			device.ScissorRectangle = old;
			Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp, DepthStencilState.None, RasterizerState.CullCounterClockwise);
		}
		MobileMenuFrame.SettingsScroll(Main.spriteBatch, layout, items.Count, scroll, maximum, new Color(126, 151, 215));
	}

	private static void DrawRow(MobileSetting item, Rectangle r)
	{
		float s = layout.Scale;
		var viewport = category == 9 ? layout.Viewport : layout.ListViewport;
		bool canInput = dropdown == null && viewport.Contains(pointer.ToPoint()) && viewport.Contains(pressPosition.ToPoint());
		Label(item.Label, MobileMenuFrame.DrawSettingsRow(Main.spriteBatch, item, r, s), .9f, false);
		Rectangle control = new(r.Right - (int)(208 * s), r.Y + (int)(7 * s), (int)(197 * s), r.Height - (int)(14 * s));
		switch (item.Kind) {
			case MobileSettingKind.Toggle:
				bool on = item.Read() > .5f;
				MobileMenuFrame.ToggleBounds(r, s, out Rectangle off, out Rectangle yes);
				MobileMenuFrame.Toggle(Main.spriteBatch, off, yes, on, s);
				Label(T("Off"), MobileMenuFrame.ToggleLabel(off, !on, s), .7f, color: on && !UiTextureAssets.UseMobileTextures ? Color.Silver : Color.White);
				Label(T("On"), MobileMenuFrame.ToggleLabel(yes, on, s), .7f, color: !on && !UiTextureAssets.UseMobileTextures ? Color.Silver : Color.White);
				if (canInput && Hit(off)) Change(item, 0); if (canInput && Hit(yes)) Change(item, 1);
				break;
			case MobileSettingKind.Slider:
				Rectangle bar = MobileMenuFrame.SliderTrack(r, s);
				float fraction = MathHelper.Clamp((item.Read() - item.Min) / Math.Max(.0001f, item.Max - item.Min), 0, 1);
				MobileMenuFrame.Slider(Main.spriteBatch, Texture("PlayerSliderKnob"), bar, fraction, s, item);
				Label(item.Display?.Invoke() ?? "", MobileMenuFrame.DrawSliderValue(Main.spriteBatch, r, s), .8f,
					color: UiTextureAssets.UseMobileTextures ? Color.White : MobileMenuFrame.SettingsValue);
				Rectangle sliderHit = new(bar.X - (int)(12 * s), r.Y, bar.Width + (int)(24 * s), r.Height);
				if (canInput && !consumed && pressed && sliderHit.Contains(pointer.ToPoint())) { slider = item; sliderBounds = bar; consumed = true; Change(item, MathHelper.Lerp(item.Min, item.Max, MathHelper.Clamp((pointer.X - bar.X) / (float)Math.Max(1, bar.Width), 0, 1))); }
				break;
			case MobileSettingKind.CursorStyle:
				MobileMenuFrame.CursorStyleField(Main.spriteBatch, control, r, s, (MobileCursorStyle)(int)item.Read());
				if (canInput && Hit(r)) dropdown = item;
				break;
			case MobileSettingKind.Choice:
				Label(item.Choices[Math.Clamp((int)item.Read(), 0, item.Choices.Length - 1)],
					MobileMenuFrame.DrawChoiceField(Main.spriteBatch, control, r, s), .7f);
				if (canInput && Hit(control)) dropdown = item;
				break;
			case MobileSettingKind.Action:
				ButtonText(item.Display?.Invoke() ?? T("Edit3"), control, .68f);
				if (canInput && Hit(control)) item.Activate?.Invoke();
				break;
		}
	}

	private static void DrawFooter()
	{
		if (UiTextureAssets.UseMobileTextures) {
			Nine("PauseButton", layout.Back, Color.White, 8);
			Label(T("Back"), layout.Back, .9f);
		} else ButtonText(T("Back"), layout.Back, .8f);
		Main.spriteBatch.Draw(Texture("Back"), layout.At(22, 438, 25, 21), Color.White);
		if (dropdown == null && Hit(layout.Back)) { if (category >= 8) SelectCategory(category == 8 ? 7 : 4); else Close(); return; }
	}

	private static void DrawDropdown()
	{
		MobileSetting item = dropdown;
		MobileMenuFrame.DimSettings(Main.spriteBatch, layout);
		if (item.Kind == MobileSettingKind.CursorStyle) {
			var picked = MobileMenuFrame.CursorStylePicker(Main.spriteBatch, layout, (MobileCursorStyle)(int)item.Read(),
				bounds => Label(item.Label, bounds, .8f), Hit, out Rectangle picker);
			if (picked.HasValue) {
				Change(item, (int)picked.Value);
				dropdown = null;
			} else if (!consumed && released && !picker.Contains(pointer.ToPoint())) {
				dropdown = null;
				consumed = true;
			}
			return;
		}
		Rectangle panel = layout.DropdownPanel(item.Choices.Length, out float rowStep);
		Nine("CreationPopup", panel, Color.White, 12);
		Label(item.Label, new Rectangle(panel.X + 8, panel.Y + 4, panel.Width - 16, (int)(46 * layout.Scale)), .8f);
		for (int i = 0; i < item.Choices.Length; i++) {
			Rectangle r = new(panel.X + (int)(10 * layout.Scale), panel.Y + (int)((50 + i * rowStep) * layout.Scale), panel.Width - (int)(20 * layout.Scale), (int)((rowStep - 6) * layout.Scale));
			bool enabled = item.ChoiceEnabled?.Invoke(i) ?? true;
			var label = MobileMenuFrame.DrawSettingsOption(Main.spriteBatch, r, layout.Scale, (int)item.Read() == i, enabled);
			Label(item.Choices[i], label, .8f, color: enabled || UiTextureAssets.UseMobileTextures ? Color.White : Color.Silver);
			if (enabled && Hit(r)) { Change(item, i); dropdown = null; break; }
		}
		if (dropdown != null && !consumed && released && !panel.Contains(pointer.ToPoint())) { dropdown = null; consumed = true; }
	}

	private static void Change(MobileSetting item, float value)
	{
		if (Math.Abs(item.Read() - value) < .0001f) return;
		item.Write(value);
		if (item.ModSetting) modDirty = true;
		else settingsDirty = true;
	}

	private static void SaveChanges()
	{
		try {
			if (modDirty) { MobileJoystickConfig.Instance.SaveFromMobileMenu(); modDirty = false; }
			if (settingsDirty) {
				if (!Main.SaveSettings() || !PlayerInput.Save()) throw new System.IO.IOException("Terraria could not save settings or the input profile.");
				settingsDirty = false;
			}
		}
		catch (Exception ex) {
			MobileControlsSession.Logger.Error("Could not save mobile title settings", ex);
			modDirty = settingsDirty = false;
		}
	}

	private static bool Hit(Rectangle r)
	{
		if (consumed || !released || scrolling || slider != null || !r.Contains(pointer.ToPoint()) || !r.Contains(pressPosition.ToPoint())) return false;
		consumed = true;
		SoundEngine.PlaySound(SoundID.MenuTick);
		return true;
	}

	private static void Heading(string text)
	{
		Nine("Title", layout.Title, Color.White, 20);
		Label(text, MobileMenuFrame.SettingsHeadingText(Main.spriteBatch, layout), 1f, display: true);
	}
	private static void ButtonText(string text, Rectangle r, float size) { Nine("Button", r, r.Contains(pointer.ToPoint()) ? new Color(230, 238, 255) : Color.White, 8); Label(text, r, size); }
	private static void Label(string text, Rectangle r, float size, bool center = true, Color? color = null, bool display = false)
	{
		if (display) size *= MobileUiMetrics.DisplayFontScale;
		DynamicSpriteFont font = display ? FontAssets.DeathText.Value : FontAssets.MouseText.Value;
		float scale = Math.Min(size * MobileUiMetrics.FontScale * layout.Scale, (r.Width - 10 * layout.Scale) / Math.Max(1, font.MeasureString(text).X));
		int top = int.MaxValue, bottom = int.MinValue;
		foreach (char c in text) {
			if (char.IsWhiteSpace(c) || !font.SpriteCharacters.TryGetValue(c, out var glyph)) continue;
			top = Math.Min(top, glyph.Padding.Y);
			bottom = Math.Max(bottom, glyph.Padding.Y + glyph.Glyph.Height);
		}
		float middle = top == int.MaxValue ? font.LineSpacing / 2f : (top + bottom) / 2f;
		Vector2 pos = new(center ? r.Center.X - font.MeasureString(text).X * scale / 2 : r.X, r.Center.Y - middle * scale);
		pos = new Vector2(MathF.Round(pos.X), MathF.Round(pos.Y));
		Utils.DrawBorderStringFourWay(Main.spriteBatch, font, text, pos.X, pos.Y, color ?? Color.White, Color.Black, Vector2.Zero, scale);
	}
	private static Texture2D Texture(string name) => MobileMenuFrame.MenuTexture(name);
	private static void Nine(string name, Rectangle destination, Color tint, int border)
	{
		if (ResourcePackUi.TryDrawPanel(Main.spriteBatch, name, destination, tint, layout.Scale)) return;
		Texture2D tex = Texture(name); int src = Math.Min(border, Math.Min(tex.Width, tex.Height) / 2); int b = Math.Min(Math.Max(1, (int)(src * layout.Scale)), Math.Min(destination.Width, destination.Height) / 2);
		int[] sx = { 0, src, tex.Width - src, tex.Width }, sy = { 0, src, tex.Height - src, tex.Height }; int[] dx = { destination.Left, destination.Left + b, destination.Right - b, destination.Right }, dy = { destination.Top, destination.Top + b, destination.Bottom - b, destination.Bottom };
		for (int y = 0; y < 3; y++) for (int x = 0; x < 3; x++) if (dx[x + 1] > dx[x] && dy[y + 1] > dy[y]) Main.spriteBatch.Draw(tex, new Rectangle(dx[x], dy[y], dx[x + 1] - dx[x], dy[y + 1] - dy[y]), new Rectangle(sx[x], sy[y], sx[x + 1] - sx[x], sy[y + 1] - sy[y]), tint);
	}
}
