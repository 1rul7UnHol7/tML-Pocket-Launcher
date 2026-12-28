using System;
using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using ReLogic.Content;
using Terraria;
using Terraria.GameContent;
using Terraria.GameContent.UI.Elements;
using Terraria.GameInput;
using Terraria.ModLoader;
using Terraria.Social;

namespace MobileJoystick;

internal sealed partial class MobileMultiplayerSystem
{
	private RasterizerState listClip;
	private void DrawMenu(On_Main.orig_DrawMenu orig, Main self, GameTime time)
	{
		orig(self, time);
		if (!Active) return;
		UpdateTextInput();
		layout = CurrentLayout();
		Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp,
			DepthStencilState.None, RasterizerState.CullCounterClockwise);
		try {
			if (page == Page.Browser) DrawBrowser();
			else if (page == Page.AddServer) DrawAddServer();
			else if (page == Page.Trust) DrawTrust();
			else if (page == Page.HostMethod) DrawHostMethods();
			else DrawHostOptions();
			if (notice.Length > 0) Label(notice, layout.Hint, .95f * layout.Scale, color: Color.LightGoldenrodYellow);
		} finally { Main.spriteBatch.End(); }
		MobileTitleEditor.AfterScreen(MobileInterfaceRegion.MultiplayerBrowser);
	}

	private void DrawBrowser()
	{
		DrawFrame(layout, false);
		var batch = Main.spriteBatch;
		var device = batch.GraphicsDevice;
		var priorClip = device.ScissorRectangle;
		batch.End();
		device.ScissorRectangle = Rectangle.Intersect(layout.List, device.Viewport.Bounds);
		listClip ??= new RasterizerState { ScissorTestEnable = true, CullMode = CullMode.None };
		batch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp, DepthStencilState.None, listClip);
		try {
			if (SteamOnline) {
				Header(layout.ListRow(-scroll, HeaderHeight), T("SteamFriends"), steamExpanded);
				if (steamExpanded && steamRooms.Rooms.Count == 0) Label(T("NoSteamLobbies"), SteamCard(0), layout.Scale);
				if (steamExpanded) for (int i = 0; i < steamRooms.Rooms.Count; i++) {
					Rectangle row = SteamCard(i);
					if (!row.Intersects(layout.List)) continue;
					Nine("MultiplayerRow", row, Color.White);
					Label(steamRooms.Rooms[i].Name, row, 1.12f * layout.Scale);
				}
			}
			Header(LocalHeader, T("Local"), localExpanded);
			if (localExpanded) {
				if (localServers.Rooms.Count == 0) Label(T("UseAddToJoinALocalTModLoaderSessionByIP"), LocalCard(0), layout.Scale);
				for (int i = 0; i < localServers.Rooms.Count; i++)
					if (LocalCard(i).Intersects(layout.List)) DrawRoom(LocalCard(i), localServers.Rooms[i]);
			}
			if (endpoints.Count > 0) Header(RemoteHeader, T("Remote"), remoteExpanded);
			if (remoteExpanded) for (int i = 0; i < endpoints.Count; i++) {
				Rectangle row = RemoteCard(i);
				if (!row.Intersects(layout.List)) continue;
				Nine("MultiplayerRow", row, Color.White);
				Icon("RemoteIcon", new Rectangle(row.X + S(9), row.Y + S(7), S(38), S(38)));
				Label($"{endpoints[i].Address}:{endpoints[i].Port}", new Rectangle(row.X + S(58), row.Y, row.Width - S(68), row.Height), 1.12f * layout.Scale, false);
			}
		} finally {
			batch.End(); device.ScissorRectangle = priorClip;
			batch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp, DepthStencilState.None, RasterizerState.CullCounterClockwise);
		}
		FooterButton(T("Back"), layout.Back, "Back");
		FooterButton(T("Add"), layout.Add, "AddServerIcon");
	}

	private void DrawRoom(Rectangle row, LocalServerBrowser.Room room)
	{
		Nine("MultiplayerRow", row, Color.White);
		Rectangle cell(int x, int y, int width, int height) => new(row.X + S(x), row.Y + S(y), S(width), S(height));
		string icon = "Images/UI/Icon" + (room.HardMode ? "Hallow" : "") + (room.Crimson ? "Crimson" : "Corruption");
		var backdrop = PcUiPalette.Active ? PcUiPalette.Backdrop * .8f : new Color(33, 45, 80, 190);
		Main.spriteBatch.Draw(TextureAssets.MagicPixel.Value, cell(9, 8, 70, 69), backdrop);
		DrawIcon(Main.Assets.Request<Texture2D>(icon, AssetRequestMode.ImmediateLoad).Value, cell(12, 11, 64, 63));
		Label($"{room.World}  ({room.Players}/{room.Capacity})", cell(90, 6, 385, 36), 1.17f * layout.Scale, false);
		Icon("LocalIcon", cell(479, 10, 28, 28));
		string difficulty = room.Mode switch { 0 => "UI.Normal", 1 => "UI.Expert", 2 => "UI.Master", 3 => "UI.Creative", _ => null };
		string size = room.Width switch { 4200 => T("Small"), 6400 => T("Medium"), 8400 => T("Large"), _ => room.Width.ToString() };
		void Detail(Rectangle bounds, string text) {
			Main.spriteBatch.Draw(TextureAssets.MagicPixel.Value, bounds, backdrop);
			Label(text, bounds, layout.Scale);
		}
		Detail(cell(88, 46, 110, 29), difficulty == null ? "—" : Terraria.Localization.Language.GetTextValue(difficulty));
		Detail(cell(202, 46, 133, 29), size);
		Detail(cell(339, 46, 173, 29), room.Host);
	}

	internal static void DrawFrame(MobileMultiplayerLayout geometry, bool host)
	{
		Nine("MultiplayerPanel", geometry.Panel, Color.White);
		Nine("MultiplayerTitle", geometry.Title, Color.White);
		Label(T("Multiplayer"), geometry.Title, 1.5f * geometry.Scale, display: true);
		DrawTab(geometry.JoinTab, T("Join"), "JoinIcon", !host, geometry.Scale);
		DrawTab(geometry.HostTab, T("Host"), "HostIcon", host, geometry.Scale);
		Color divider = PcUiPalette.Active ? PcUiPalette.Divider * .6f : new Color(29, 43, 80, 175);
		Main.spriteBatch.Draw(TextureAssets.MagicPixel.Value, geometry.At(369, 130, 542, 2), divider);
		Main.spriteBatch.Draw(TextureAssets.MagicPixel.Value, geometry.At(369, 473, 542, 2), divider);
	}

	private static void DrawTab(Rectangle bounds, string text, string icon, bool selected, float scale)
	{
		Nine("MultiplayerTab", bounds, selected ? Color.White : new Color(155, 170, 205, 210));
		Icon(icon, new Rectangle(bounds.X + (int)(5 * scale), bounds.Y + (int)(3 * scale), (int)(39 * scale), (int)(39 * scale)));
		Label(text, new Rectangle(bounds.X + (int)(48 * scale), bounds.Y, bounds.Width - (int)(55 * scale), bounds.Height), 1.2f * scale);
	}
	private void Header(Rectangle bounds, string text, bool expanded)
	{
		Icon(expanded ? "ExpandDown" : "ExpandUp", new Rectangle(bounds.X + S(5), bounds.Center.Y - S(11), S(22), S(22)));
		Label(text, new Rectangle(bounds.X + S(39), bounds.Y, bounds.Width - S(49), bounds.Height), 1.18f * layout.Scale, false);
	}

	private void DrawAddServer()
	{
		Nine("MultiplayerPanel", layout.FormPanel, Color.White);
		Nine("MultiplayerTitle", layout.FormTitle, Color.White);
		Label(T("AddServer"), layout.FormTitle, 1.5f * layout.Scale, display: true);
		Field(layout.Field(0), T("ServerAddress"), address.Length == 0 ? T("EnterServerAddress") : address);
		Field(layout.Field(1), T("Port"), port);
		Field(layout.Field(2), T("Password"), password.Length == 0 ? T("None") : new string('*', Math.Min(24, password.Length)));
		FooterButton(T("Back"), layout.FormBack, "Back");
		FooterButton(T("Add"), layout.FormAdd, "AddServerIcon", HasAddress);
	}

	private void DrawTrust()
	{
		Nine("MultiplayerPanel", layout.TrustPanel, Color.White);
		var text = layout.TrustText;
		Label(T("TrustServerMessage"), new Rectangle(text.X, text.Y + S(13), text.Width, S(42)), 1.12f * layout.Scale, false);
		Label(T("TrustServerQuestion"), new Rectangle(text.X, text.Y + S(55), text.Width, S(42)), 1.12f * layout.Scale, false);
		FooterButton(T("Cancel"), layout.TrustButton(0), "Back");
		FooterButton(T("Always"), layout.TrustButton(1), "EditorUndo");
		FooterButton(T("Add"), layout.TrustButton(2), "AddServerIcon");
	}

	private void DrawHostOptions()
	{
		Nine("MultiplayerPanel", layout.HostPanel, Color.White);
		Nine("MultiplayerTitle", layout.HostTitle, Color.White);
		Label(T("Host"), layout.HostTitle, 1.5f * layout.Scale, display: true);
		DrawWorldSummary();
		Rectangle row = layout.HostOption(0);
		Nine("MultiplayerRow", row, Color.White);
		Label(T("MaxPlayers"), new Rectangle(row.X + S(10), row.Y, S(240), row.Height), 1.2f * layout.Scale, false);
		Label($"{maximumPlayers}/8", new Rectangle(row.X + S(242), row.Y, S(62), row.Height), 1.2f * layout.Scale);
		Rectangle track = layout.Slider;
		Main.spriteBatch.Draw(TextureAssets.MagicPixel.Value, track, new Color(10, 15, 25));
		Main.spriteBatch.Draw(TextureAssets.MagicPixel.Value, new Rectangle(track.X + S(3), track.Y + S(4), track.Width - S(6), track.Height - S(8)), new Color(73, 78, 77));
		int knobX = track.X + (int)((maximumPlayers - 1) / 7f * track.Width);
		Icon("PlayerSliderKnob", new Rectangle(knobX - S(15), row.Y + S(5), S(30), S(38)));
		Toggle(layout.HostOption(1), T("InviteOnly"), inviteOnly, SocialAPI.Network != null);
		Field(layout.HostOption(2), T("Port"), hostPort);
		Field(layout.HostOption(3), T("Password"), hostPassword.Length == 0 ? T("None") : new string('*', Math.Min(24, hostPassword.Length)));
		FooterButton(T("Back"), layout.HostBack, "Back");
		FooterButton(T("ChooseHostMethod"), layout.HostStart, "Play");
	}

	private void DrawHostMethods()
	{
		Nine("MultiplayerPanel", layout.HostPanel, Color.White);
		Nine("MultiplayerTitle", layout.HostTitle, Color.White);
		Label(T("ChooseHostMethod"), layout.HostTitle, 1.5f * layout.Scale, display: true);
		DrawMethod(false, "DedicatedMethod", "DedicatedProcess", "DedicatedMods");
		DrawMethod(true, "IntegratedMethod", "IntegratedProcess", integratedAvailable ? "IntegratedExit" : "TheHostLauncherIsUnavailableInThisVersion");
		Label(T("HostClientCompatibility"), layout.MethodHint, layout.Scale);
		FooterButton(T("Back"), layout.HostBack, "Back");
		FooterButton(T("LaunchServer"), layout.HostStart, "Play");
	}

	private void DrawMethod(bool integrated, string title, string detail, string caution)
	{
		var card = layout.MethodCard(integrated);
		bool selected = integrated == integratedHost;
		Color tint = integrated && !integratedAvailable ? Color.Gray : Color.White;
		Nine("MultiplayerRow", card, tint);
		if (selected) Main.spriteBatch.Draw(TextureAssets.MagicPixel.Value,
			new Rectangle(card.Left + S(5), card.Top + S(9), S(4), card.Height - S(18)), Color.Gold);
		Rectangle line(int y, int height) => new(card.X + S(18), card.Y + S(y), card.Width - S(35), S(height));
		Label(T(title), line(6, 38), 1.25f * layout.Scale, false, selected ? Color.Gold : tint);
		Label(T(detail), line(47, 32), layout.Scale, false, tint);
		Label(T(caution), line(80, 32), layout.Scale, false, tint);
	}

	private UIWorldListItem summaryItem;
    private Terraria.IO.WorldFileData summaryData;
    private static readonly MethodInfo SummaryIcon = typeof(AWorldListItem).GetMethod("GetIcon", BindingFlags.Instance | BindingFlags.NonPublic);
    private void DrawWorldSummary()
	{
		var data = Main.ActiveWorldFileData;
		if (data == null) return;
		Rectangle area = layout.WorldSummary;
		if (summaryData != data) { summaryData = data; summaryItem = new UIWorldListItem(data, 0, true); }
		if (SummaryIcon?.Invoke(summaryItem, null) is Asset<Texture2D> icon) {
			Rectangle picture = new(area.X, area.Y, S(70), S(70));
			DrawIcon(icon.Value, picture);
		}
		Label(data.Name, new Rectangle(area.X + S(80), area.Y, area.Width - S(85), S(35)), 1.3f * layout.Scale, false);
		string difficulty = Terraria.Localization.Language.GetTextValue(data.GameMode switch { 1 => "UI.Expert", 2 => "UI.Master", 3 => "UI.Creative", _ => "UI.Normal" });
		Label(difficulty + "    " + data.WorldSizeName, new Rectangle(area.X + S(80), area.Y + S(42), area.Width - S(85), S(29)), layout.Scale, false,
			data.GameMode == 3 ? Main.creativeModeColor : Color.White);
	}

	private void Field(Rectangle row, string title, string value)
	{
		bool editing = saveEdit != null && row == (page == Page.AddServer ? layout.Field(editingField) : layout.HostOption(editingField));
		Nine("MultiplayerRow", row, editing ? new Color(155, 180, 255) : Color.White);
		Label(title, new Rectangle(row.X + S(10), row.Y, S(155), row.Height), 1.2f * layout.Scale, false);
		if (editing) {
			var area = new Rectangle(row.X + S(168), row.Y, row.Width - S(180), row.Height);
			var batch = Main.spriteBatch;
			var pixel = TextureAssets.MagicPixel.Value;
			batch.Draw(pixel, new Rectangle(area.X, row.Bottom - S(6), area.Width, S(2)), Color.LightSkyBlue);
			value = secretEdit ? new string('*', editText.Length) : editText;
			var font = FontAssets.MouseText.Value;
			float size = 1.15f * layout.Scale * MobileUiMetrics.FontScale;
			// Keep the insertion point and most recent characters readable for long addresses.
			while (value.Length > 0 && font.MeasureString(value).X * size > area.Width - S(10) - 8)
				value = value[(char.IsSurrogatePair(value, 0) ? 2 : 1)..];
			Label(value, area, 1.15f * layout.Scale, false);
			if ((Environment.TickCount64 - caretStart) % 1000 < 600) {
				int cursorX = area.X + (int)(font.MeasureString(value).X * size);
				batch.Draw(pixel, new Rectangle(cursorX, area.Center.Y - S(12), S(2), S(24)), Color.White);
			}
			Main.instance.DrawWindowsIMEPanel(new Vector2(row.Left, row.Bottom), layout.Scale);
			return;
		}
		float width = FontAssets.MouseText.Value.MeasureString(value).X * 1.15f * layout.Scale;
		int left = Math.Max(row.X + S(168), row.Right - S(12) - (int)width);
		Label(value, new Rectangle(left, row.Y, row.Right - S(10) - left, row.Height), 1.15f * layout.Scale, false);
	}
	private void Toggle(Rectangle row, string title, bool value, bool enabled = true)
	{
		Nine("MultiplayerRow", row, Color.White);
		Color tint = enabled ? Color.White : Color.White * .48f;
		Label(title, new Rectangle(row.X + S(10), row.Y, S(340), row.Height), 1.2f * layout.Scale, false, tint);
		foreach (bool on in new[] { false, true }) {
			Rectangle toggle = layout.Toggle(row, on);
			if (value == on) Nine(on ? "ToggleOn" : "ToggleOff", toggle, enabled ? Color.White : Color.White * .55f);
			Label(on ? T("On") : T("Off"), toggle, 1.05f * layout.Scale, color: value == on ? tint : Color.Gray);
		}
	}
	private void FooterButton(string text, Rectangle bounds, string icon, bool enabled = true)
	{
		Nine("MultiplayerButton", bounds, enabled ? Color.White : new Color(145, 150, 170));
		Rectangle picture = new(bounds.X + S(7), bounds.Y + S(5), S(36), S(36));
		if (icon == "Play") Icon("MobilePlay", picture, enabled ? Color.White : Color.White * .4f);
		else Icon(icon, picture, enabled ? Color.White : Color.White * .4f);
		Label(text, new Rectangle(bounds.X + S(48), bounds.Y, bounds.Width - S(56), bounds.Height), 1.2f * layout.Scale, color: enabled ? Color.White : Color.Gray);
	}
	private int S(float value) => Math.Max(1, (int)(value * layout.Scale));
	private static Texture2D Texture(string name) => UiTextureAssets.Request($"MobileJoystick/Assets/MobileMenu/{name}", AssetRequestMode.ImmediateLoad).Value;
	private static void Icon(string name, Rectangle bounds, Color? color = null) => DrawIcon(Texture(name), bounds, color);
	private static void DrawIcon(Texture2D tex, Rectangle bounds, Color? color = null)
	{
		float fit = Math.Min(bounds.Width / (float)tex.Width, bounds.Height / (float)tex.Height);
		Main.spriteBatch.Draw(tex, bounds.Center.ToVector2(), null, color ?? Color.White, 0, tex.Size() / 2, fit, SpriteEffects.None, 0);
	}
	private static void Nine(string name, Rectangle destination, Color tint)
	{
		float scale = Math.Min(PlayerInput.RealScreenWidth / 1280f, PlayerInput.RealScreenHeight / 576f);
		if (!ResourcePackUi.TryDrawPanel(Main.spriteBatch, name, destination, tint, scale))
			MobileMenuFrame.Draw(Main.spriteBatch, Texture(name), destination, tint, scale);
	}
	private static void Label(string text, Rectangle bounds, float size, bool center = true, Color? color = null, bool display = false)
	{
		if (display) size *= MobileUiMetrics.DisplayFontScale;
		var font = display ? FontAssets.DeathText.Value : FontAssets.MouseText.Value;
		float scale = Math.Min(size * MobileUiMetrics.FontScale, (bounds.Width - 8) / Math.Max(1, font.MeasureString(text).X));
		int top = int.MaxValue, bottom = int.MinValue;
		foreach (char c in text) if (!char.IsWhiteSpace(c) && font.SpriteCharacters.TryGetValue(c, out var glyph)) {
			top = Math.Min(top, glyph.Padding.Y); bottom = Math.Max(bottom, glyph.Padding.Y + glyph.Glyph.Height);
		}
		float middle = top == int.MaxValue ? font.LineSpacing / 2f : (top + bottom) / 2f;
		Utils.DrawBorderStringFourWay(Main.spriteBatch, font, text, center ? bounds.Center.X - font.MeasureString(text).X * scale / 2 : bounds.X,
			bounds.Center.Y - middle * scale, color ?? Color.White, Color.Black, Vector2.Zero, scale);
	}
}
