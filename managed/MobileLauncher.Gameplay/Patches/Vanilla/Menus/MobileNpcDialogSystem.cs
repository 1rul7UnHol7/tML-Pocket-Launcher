using System;
using System.Collections.Generic;
using System.Globalization;
using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using MonoMod.RuntimeDetour;
using ReLogic.Content;
using ReLogic.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.GameInput;
using Terraria.ID;
using Terraria.ModLoader;
using Terraria.UI;

namespace MobileJoystick;

internal sealed class MobileNpcDialogSystem : MobileSystem
{
	private static MobileNpcDialogSystem instance;
	private ModDialogTouch modTouch;
	private int touchNpc = -1;
	private string primaryText = "", secondaryText = "";
	private int pendingAction = -1;
	private bool drawingNative;
	private readonly RasterizerState raster = new() { ScissorTestEnable = true, CullMode = CullMode.None };
	private bool down, previousDown, released;
	private int touchId = -1;
	private Vector2 pointer, pressPosition;
	private Rectangle panel, primary, secondary, close, happiness;
	private float scale;
	private Rectangle body, textBounds;
	private readonly List<string> bodyLines = new();
	private string wrappedText;
	private DynamicSpriteFont wrappedFont;
	private float bodyTextScale;
	private int wrappedWidth, lineHeight, visibleLines, firstLine, pressLine, dialogNpc = -1;
	private bool draggingBody;
	private int LastFirstLine => Math.Max(0, bodyLines.Count - visibleLines);

	private static string T(string key) => MobileSettingsCatalog.Text(key);
	private static bool DialogUiAvailable => UiTextureAssets.Available && MobileJoystickConfig.Instance?.EnableMobileControls == true
		&& !PlayerInput.UsingGamepad && !MobileJoystickInput.AutoHiddenForKeyboardMouse && !Main.gameMenu && !Main.playerInventory && !Main.editSign && !Main.editChest
		&& !string.IsNullOrEmpty(Main.npcChatText);
	internal static bool IsTalking => DialogUiAvailable && Main.LocalPlayer.talkNPC >= 0 && Main.LocalPlayer.talkNPC < Main.maxNPCs;
	// Signs share GUIChatDrawInner and Dialect's style selector, but use a separate owner key.
	internal static int ActiveOwner(Player player) => player == null ? -1
		: player.talkNPC >= 0 && player.talkNPC < Main.maxNPCs ? player.talkNPC
		: player.sign >= 0 ? -2 - player.sign : -1;
	private static int ModDialogOwner => DialogUiAvailable ? ActiveOwner(Main.LocalPlayer) : -1;

	public override void Load()
	{
		if (Main.dedServ) return;
		instance = this;
		// Mods load before the embedded UI. A chat replacement can skip DrawNPCChatButtons
		// entirely, so never clip or suppress its draw in order to discover its labels.
		if (ModLoader.HasMod("BetterDialogue") || ModLoader.HasMod("DialogueTweak") || HasChatHooks()) {
			modTouch = new ModDialogTouch();
			MobileControlsSession.Logger.Info("Keeping modded NPC dialogue and its native button dispatcher.");
			return;
		}
		On_Main.GUIChatDrawInner += DrawDialog;
		On_Main.DrawNPCChatButtons += NativeButtons;
	}

	internal static bool HasChatHooks()
	{
		const BindingFlags flags = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance | BindingFlags.Static;
		try {
			foreach (string name in new[] { "GUIChatDraw", "GUIChatDrawInner", "DrawNPCChatButtons" }) {
				var method = typeof(Main).GetMethod(name, flags);
				if (method == null) return true;
				var info = DetourManager.GetDetourInfo(method);
				using (info.WithLock()) {
					foreach (var hook in info.Detours)
						if (hook.IsApplied) return true;
					foreach (var hook in info.ILHooks)
						if (hook.IsApplied && hook.ManipulatorMethod?.DeclaringType?.Assembly.GetName().Name != "MobileLauncher.Patches")
							return true;
				}
			}
			return false;
		}
		catch (Exception error) {
			MobileControlsSession.Logger.Warn("Unable to inspect NPC chat hooks. Keeping native dialogue.", error);
			return true;
		}
	}

	public override void Unload()
	{
		instance = null;
		if (!Main.dedServ && modTouch == null) {
			On_Main.GUIChatDrawInner -= DrawDialog;
			On_Main.DrawNPCChatButtons -= NativeButtons;
		}
		raster.Dispose();
	}

	public override void PostUpdateInput()
	{
		if (Main.ingameOptionsWindow || !Main.hasFocus || Main.hideUI || Main.inFancyUI || Main.mapFullscreen) {
			ResetPointer();
			return;
		}
		if (modTouch != null) {
			int owner = ModDialogOwner;
			// Leave replaced or disabled layers to their own popup/input handlers.
			if (owner == -1 || !DirectTouch || !MobileExternalUiSystem.HasNpcDialogLayer) { ResetPointer(); return; }
			if (touchNpc != -1 && owner != touchNpc) ResetPointer();
			touchNpc = owner;
			bool cancelled = false;
			bool pressed = (touchId >= 0 || MobileTouchInput.HasRawContacts)
				&& MobileTouchInput.ReadUiPointer(ref touchId, ref pointer, out cancelled, AcceptsModPress);
			modTouch.Update(owner, pointer, pressed && touchId >= 0, cancelled);
			return;
		}
		if (!IsTalking) {
			ResetPointer();
			return;
		}
		int npc = Main.LocalPlayer.talkNPC;
		// A draw can build the new mobile panel before its first input tick.
		if (touchNpc >= 0 && npc != touchNpc) ResetPointer();
		touchNpc = npc;
		ReadPointer();
	}

	public override void OnWorldUnload() => ResetPointer();

	private void ResetPointer()
	{
		down = previousDown = released = draggingBody = false;
		touchId = touchNpc = pendingAction = dialogNpc = -1;
		primaryText = secondaryText = "";
		panel = Rectangle.Empty;
		modTouch?.Reset();
	}

	private static bool DirectTouch => !MobileTrackpad.Enabled && !MobileTouchInput.UsingKeyboardMouse && !InputDeviceHud.HasTargets && !MobileChatSystem.IsOpen
		&& MobileJoystickConfig.Instance?.EnableTouchInput == true;

	private static bool AcceptsModPress(Vector2 point) => !MobileJoystickInput.NpcHudCovers(point)
		&& !MobileJoystickInput.VisibleHotbarSlotAt(point) && !MobileInventorySystem.HotbarDetailsContains(point)
		&& !MobileResourceLayoutSystem.HitsBuff(point) && !MobileMinimapSystem.HitsButton(point)
		&& !MobileMinimapSystem.TouchBounds().Contains(point.ToPoint())
		&& !MobileExternalUiSystem.BlocksInventory(point) && !MobileChatSystem.BlocksControl(point);

	internal static bool ContainsPoint(Vector2 point) => instance != null && IsTalking && instance.panel.Contains(point.ToPoint());

	internal static bool OwnsContact(int id) => id >= 0 && instance?.touchId == id
		&& (instance.modTouch != null ? ModDialogOwner != -1 : IsTalking);

	internal static bool RoutesLayer(string name) => instance?.modTouch != null
		&& name is "Vanilla: NPC / Sign Dialog" or "Dialect: Dialogue Cycle Button"
		&& ModDialogOwner != -1 && DirectTouch && !Main.ingameOptionsWindow && Main.hasFocus && !Main.hideUI && !Main.inFancyUI && !Main.mapFullscreen;

	internal static bool DrawModLayer(On_GameInterfaceLayer.orig_Draw orig, GameInterfaceLayer layer)
	{
		var touch = instance.modTouch;
		bool selector = layer.Name == "Dialect: Dialogue Cycle Button";
		var player = Main.LocalPlayer;
		var sample = touch.Read(ActiveOwner(player), selector);
		using var input = new MobileModPopupTouch.PointerScope(sample,
			layer.ScaleType == InterfaceScaleType.UI ? MobileUiScale.GameplayLayerScale : 1f, null, syntheticClick: true);
		// Dialect checks the shared mouseInterface flag after its hit test. A different
		// finger on the HUD must not count as a hit on its style selector.
		bool wasOverUi = player.mouseInterface;
		if (selector) player.mouseInterface = false;
		try {
			bool result = orig(layer);
			if (selector && sample.Phase == MobileModPopupTouch.Phase.Down && !Main.mouseLeftRelease) touch.Consume();
			return result;
		}
		finally {
			if (selector) player.mouseInterface |= wasOverUi;
		}
	}

	private static bool AcceptsPress(Vector2 point) => ContainsPoint(point) && !MobileJoystickInput.NpcHudCovers(point);

	private void ReadPointer()
	{
		down = MobileTouchInput.ReadUiPointer(ref touchId, ref pointer, out bool cancelled, AcceptsPress);
		if (cancelled) { down = previousDown = released = false; pendingAction = -1; return; }
		released |= !down && previousDown;
		if (down && !previousDown) {
			pressPosition = pointer;
			pressLine = firstLine;
			draggingBody = body.Contains(pointer.ToPoint()) && AcceptsPress(pointer);
		}
		if (draggingBody && (down || previousDown)) {
			int moved = (int)MathF.Round((pressPosition.Y - pointer.Y) / Math.Max(1, lineHeight));
			firstLine = Math.Clamp(pressLine + moved, 0, LastFirstLine);
		}
		if (!down) {
			draggingBody = false;
			if (PlayerInput.ScrollWheelDelta != 0 && body.Contains(pointer.ToPoint()) && AcceptsPress(pointer))
				firstLine = Math.Clamp(firstLine - Math.Sign(PlayerInput.ScrollWheelDelta) * 3, 0, LastFirstLine);
		}
		previousDown = down;
	}

	// Keep native labels and dispatch, including every ModNPC/GlobalNPC hook.
	// Native drawing is clipped; our mobile panel replaces only its presentation.
	private void DrawDialog(On_Main.orig_GUIChatDrawInner orig, Main self)
	{
		if (!IsTalking) { orig(self); return; }
		if (touchNpc >= 0 && touchNpc != Main.LocalPlayer.talkNPC) ResetPointer();
		if (released) {
			BuildLayout();
			if (Hit(close)) pendingAction = 0;
			else if (!string.IsNullOrEmpty(primaryText) && Hit(primary)) pendingAction = 1;
			else if (!string.IsNullOrEmpty(secondaryText) && Hit(secondary)) pendingAction = 2;
			else if (happiness.Width > 0 && Hit(happiness)) pendingAction = 3;
		}
		int x = Main.mouseX, y = Main.mouseY;
		bool left = Main.mouseLeft, release = Main.mouseLeftRelease;
		Rectangle scissor = Main.instance.GraphicsDevice.ScissorRectangle;
		Main.spriteBatch.End();
		Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp,
			DepthStencilState.None, raster, null, Main.UIScaleMatrix);
		Main.instance.GraphicsDevice.ScissorRectangle = Rectangle.Empty;
		drawingNative = true;
		try {
			Main.mouseLeft = Main.mouseLeftRelease = false;
			orig(self);
		}
		finally {
			drawingNative = false;
			pendingAction = -1;
			Main.mouseX = x; Main.mouseY = y;
			Main.mouseLeft = left; Main.mouseLeftRelease = release;
			Main.spriteBatch.End();
			Main.instance.GraphicsDevice.ScissorRectangle = scissor;
			Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp,
				DepthStencilState.None, RasterizerState.CullCounterClockwise, null, Main.UIScaleMatrix);
		}
		DrawLayer();
		released = false;
	}

	private bool Hit(Rectangle bounds) => bounds.Contains(pointer.ToPoint()) && bounds.Contains(pressPosition.ToPoint());

	private void NativeButtons(On_Main.orig_DrawNPCChatButtons orig, int color, Color chatColor, int lines, string first, string second)
	{
		if (!drawingNative) { orig(color, chatColor, lines, first, second); return; }
		primaryText = first;
		secondaryText = second;
		Main.npcChatFocus1 = pendingAction == 0;
		Main.npcChatFocus2 = pendingAction == 1 && !string.IsNullOrEmpty(first);
		Main.npcChatFocus3 = pendingAction == 2 && !string.IsNullOrEmpty(second);
		Main.npcChatFocus4 = pendingAction == 3;
		// The native dispatcher also checks its dialogue rectangle.
		Main.mouseX = Main.screenWidth / 2;
		Main.mouseY = 110;
		Main.mouseLeft = Main.mouseLeftRelease = pendingAction >= 0;
	}

	private bool DrawLayer()
	{
		if (!IsTalking) return true;
		BuildLayout();
		MobileMenuSystem.RecordHudRegion(MobileInterfaceRegion.NpcDialog, panel);
		if ((down || released) && panel.Contains(pointer.ToPoint()) && !MobileJoystickInput.HasAnyControlTouch) {
			Main.LocalPlayer.mouseInterface = true;
			Main.LocalPlayer.controlUseItem = false;
			Main.LocalPlayer.controlUseTile = false;
		}
		Main.spriteBatch.End();
		Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.PointClamp, DepthStencilState.None, raster);
		try {
			Nine("Panel", panel, Color.White);
			NPC npc = Main.npc[Main.LocalPlayer.talkNPC];
			DrawNpcHead(npc);
			Label(npc.GivenOrTypeName, new Rectangle(panel.X + (int)(120 * scale), panel.Y + (int)(8 * scale), panel.Width - (int)(132 * scale), (int)(30 * scale)), 1.05f, false);
			Nine("PauseButton", body, new Color(150, 160, 200, 190));
			DrawBodyText();
			if (!string.IsNullOrEmpty(primaryText)) ActionButton(primaryText, primary, npc, false);
			if (!string.IsNullOrEmpty(secondaryText)) ActionButton(secondaryText, secondary, npc, true);
			Button("", close);
			DrawIcon(UiTextureAssets.Request("MobileJoystick/Assets/MobileHud/Close", AssetRequestMode.ImmediateLoad).Value, close);
			if (happiness.Width > 0) { Button("", happiness); DrawIcon(TextureAssets.EmoteMenuButton.Value, happiness, TextureAssets.EmoteMenuButton.Value.Frame(2, 1, 0)); }
		}
		finally {
			Main.spriteBatch.End();
			Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp, DepthStencilState.None, RasterizerState.CullCounterClockwise, null, Main.UIScaleMatrix);
		}
		return true;
	}

	private void BuildLayout()
	{
		scale = Math.Min(PlayerInput.RealScreenWidth / 1280f, PlayerInput.RealScreenHeight / 576f);
		int width = Math.Min((int)(550 * scale), (int)(PlayerInput.RealScreenWidth * .72f));
		var viewport = new Rectangle(0, 0, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		panel = new((viewport.Width - width) / 2, 0, width, (int)(276 * scale));
		var profile = MobileMenuSystem.InterfaceLayoutDraft ?? MobileJoystickConfig.Instance?.InterfaceLayout;
		var placement = profile?.Has(MobileInterfaceRegion.NpcDialog) == true ? profile.Get(MobileInterfaceRegion.NpcDialog) : null;
		if (placement != null) {
			panel = MobileInterfaceLayoutProfile.Transform(placement, panel, panel, viewport);
			scale *= panel.Width / (float)Math.Max(1, width);
		}
		int bodyWidth = panel.Width - (int)(132 * scale);
		int textWidth = Math.Max(1, bodyWidth - (int)(16 * scale));
		var font = FontAssets.MouseText.Value;
		UpdateBodyLines(Main.npcChatText, font, textWidth, .85f * scale);
		lineHeight = Math.Max(1, (int)MathF.Ceiling(font.LineSpacing * bodyTextScale));
		int verticalPadding = (int)(118 * scale) + (int)(10 * scale);
		int capacity = Math.Max(1, (panel.Height - verticalPadding) / lineHeight);
		int neededHeight = verticalPadding + Math.Min(bodyLines.Count, capacity) * lineHeight;
		panel.Height = Math.Min(panel.Height, Math.Max((int)(184 * scale), neededHeight));
		panel.Y = placement == null
			? Math.Max((int)(8 * scale), (viewport.Height - panel.Height) / 2 - (int)(60 * scale))
			: Math.Clamp((int)MathF.Round(placement.CenterY * viewport.Height - panel.Height * .5f), 0, Math.Max(0, viewport.Height - panel.Height));
		body = new(panel.X + (int)(120 * scale), panel.Y + (int)(42 * scale), bodyWidth, panel.Height - (int)(118 * scale));
		textBounds = new(body.X + (int)(8 * scale), body.Y + (int)(5 * scale), textWidth, body.Height - (int)(10 * scale));
		visibleLines = Math.Max(1, textBounds.Height / lineHeight);
		firstLine = Math.Clamp(firstLine, 0, LastFirstLine);
		int buttonHeight = (int)(44 * scale);
		int gap = (int)(8 * scale), y = panel.Bottom - buttonHeight - (int)(12 * scale);
		close = new(panel.X + (int)(12 * scale), y, buttonHeight, buttonHeight);
		happiness = string.IsNullOrEmpty(Main.LocalPlayer.currentShoppingSettings.HappinessReport)
			? Rectangle.Empty : new(close.Right + gap, y, buttonHeight, buttonHeight);
		int actionsLeft = panel.X + (int)(124 * scale);
		int buttonWidth = (panel.Right - (int)(12 * scale) - actionsLeft - gap) / 2;
		primary = string.IsNullOrEmpty(primaryText) ? Rectangle.Empty : new(panel.Right - (int)(12 * scale) - buttonWidth, y, buttonWidth, buttonHeight);
		secondary = string.IsNullOrEmpty(secondaryText) ? Rectangle.Empty : new(actionsLeft, y, buttonWidth, buttonHeight);
	}

	private void DrawNpcHead(NPC npc)
	{
		var bounds = new Rectangle(panel.X + (int)(12 * scale), panel.Y + (int)(12 * scale), (int)(96 * scale), (int)(96 * scale));
		Nine("PauseButton", bounds, Color.White * .7f);
		Vector2 center = bounds.Center.ToVector2();
		float size = 86 * scale;
		if (MobileInteractionArtwork.DrawNpc(Main.spriteBatch, npc, center, size, Color.White)) return;

		int type = npc.type;
		Rectangle frame = npc.frame;
		if ((uint)type >= (uint)TextureAssets.Npc.Length || frame.Width <= 0 || frame.Height <= 0) return;
		if (TextureAssets.Npc[type]?.IsLoaded != true) Main.instance.LoadNPC(type);
		var asset = TextureAssets.Npc[type];
		if (asset?.IsLoaded != true) return;
		Texture2D texture = asset.Value;
		if (!texture.Bounds.Contains(frame)) return;
		SpriteEffects flip = npc.spriteDirection == 1 ? SpriteEffects.FlipHorizontally : SpriteEffects.None;
		Main.spriteBatch.Draw(texture, center, frame, Color.White, 0f, frame.Size() * .5f,
			size / Math.Max(frame.Width, frame.Height), flip, 0f);
	}

	private void UpdateBodyLines(string text, DynamicSpriteFont font, int width, float textScale)
	{
		int npc = Main.LocalPlayer.talkNPC;
		if (dialogNpc != npc || wrappedText != text) {
			dialogNpc = npc;
			firstLine = 0;
			draggingBody = false;
		}
		if (wrappedText == text && wrappedFont == font && wrappedWidth == width && bodyTextScale == textScale) return;
		wrappedText = text;
		wrappedFont = font;
		wrappedWidth = width;
		bodyTextScale = textScale;
		bodyLines.Clear();
		foreach (string paragraph in text.Replace("\r\n", "\n").Replace('\r', '\n').Split('\n')) {
			var elements = StringInfo.GetTextElementEnumerator(paragraph);
			string line = "";
			while (elements.MoveNext()) {
				string element = elements.GetTextElement();
				string next = line + element;
				if (line.Length > 0 && font.MeasureString(next).X * textScale > width) {
					bodyLines.Add(line);
					line = element;
				}
				else line = next;
			}
			bodyLines.Add(line);
		}
	}

	private void DrawBodyText()
	{
		int count = Math.Min(visibleLines, bodyLines.Count - firstLine);
		for (int i = 0; i < count; i++) {
			string line = bodyLines[firstLine + i];
			if (line.Length > 0)
				Utils.DrawBorderStringFourWay(Main.spriteBatch, wrappedFont, line, textBounds.X, textBounds.Y + i * lineHeight,
					new Color(235, 240, 255), Color.Black, Vector2.Zero, bodyTextScale);
		}
		if (LastFirstLine > 0) {
			int thumbHeight = Math.Max((int)(6 * scale), (int)(textBounds.Height * (visibleLines / (float)bodyLines.Count)));
			int top = textBounds.Y + (int)((textBounds.Height - thumbHeight) * (firstLine / (float)LastFirstLine));
			Main.spriteBatch.Draw(TextureAssets.MagicPixel.Value, new Rectangle(textBounds.Right + (int)(2 * scale), top,
				Math.Max(1, (int)(2 * scale)), Math.Max(1, thumbHeight)), Color.White * .7f);
		}
	}

	private void Button(string text, Rectangle bounds)
	{
		Nine("PauseButton", bounds, bounds.Contains(pointer.ToPoint()) ? Color.White : new Color(210, 218, 242));
		Label(text, bounds, .72f);
	}

	private void DrawIcon(Texture2D texture, Rectangle bounds, Rectangle? source = null)
	{
		Rectangle frame = source ?? texture.Bounds;
		float fit = Math.Min(bounds.Width, bounds.Height) * .72f / Math.Max(frame.Width, frame.Height);
		Main.spriteBatch.Draw(texture, bounds.Center.ToVector2(), frame, Color.White, 0, frame.Size() * .5f, fit, SpriteEffects.None, 0);
	}

	private void ActionButton(string text, Rectangle bounds, NPC npc, bool second)
	{
		Button("", bounds);
		Vector2 center = new(bounds.Left + bounds.Height * .5f, bounds.Center.Y);
		if (npc.type == NPCID.Guide && !second) NativeControlTheme.Glyph(Main.spriteBatch, "Help", center, bounds.Height * .8f, Color.Gold);
		else MobileJoystickSystem.DrawItemIcon(Main.spriteBatch,
			ContentSamples.ItemsByType[npc.type == NPCID.Guide || npc.type == NPCID.GoblinTinkerer && second ? ItemID.WoodenHammer : ItemID.PiggyBank],
			center, bounds.Height * .8f, Color.White);
		Label(text, new Rectangle(bounds.Left + bounds.Height, bounds.Y, bounds.Width - bounds.Height, bounds.Height), .95f);
	}

	private static Texture2D Texture(string name) => UiTextureAssets.Request($"MobileJoystick/Assets/MobileMenu/{name}", AssetRequestMode.ImmediateLoad).Value;
	private void Nine(string name, Rectangle destination, Color tint)
	{
		Texture2D texture = Texture(name); int src = Math.Min(12, Math.Min(texture.Width, texture.Height) / 2); int border = Math.Min(Math.Max(1, (int)(src * scale * .65f)), Math.Min(destination.Width, destination.Height) / 2);
		int[] sx = { 0, src, texture.Width - src, texture.Width }, sy = { 0, src, texture.Height - src, texture.Height };
		int[] dx = { destination.Left, destination.Left + border, destination.Right - border, destination.Right }, dy = { destination.Top, destination.Top + border, destination.Bottom - border, destination.Bottom };
		for (int y = 0; y < 3; y++) for (int x = 0; x < 3; x++) if (dx[x + 1] > dx[x] && dy[y + 1] > dy[y])
			Main.spriteBatch.Draw(texture, new Rectangle(dx[x], dy[y], dx[x + 1] - dx[x], dy[y + 1] - dy[y]), new Rectangle(sx[x], sy[y], sx[x + 1] - sx[x], sy[y + 1] - sy[y]), tint);
	}
	private void Label(string text, Rectangle bounds, float size, bool center = true, Color? color = null)
	{
		DynamicSpriteFont font = FontAssets.MouseText.Value;
		float textScale = Math.Min(size * scale, (bounds.Width - 8 * scale) / Math.Max(1, font.MeasureString(text).X));
		Vector2 position = center ? new(bounds.Center.X - font.MeasureString(text).X * textScale / 2f, bounds.Center.Y - font.LineSpacing * textScale / 2f) : new(bounds.X, bounds.Center.Y - font.LineSpacing * textScale / 2f);
		Utils.DrawBorderStringFourWay(Main.spriteBatch, font, text, position.X, position.Y, color ?? Color.White, Color.Black, Vector2.Zero, textScale);
	}
}
