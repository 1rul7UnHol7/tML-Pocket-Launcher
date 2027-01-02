using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input;
using ReLogic.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.GameInput;

namespace MobileJoystick;

// Coordinates are relative to the currently drawn panels. A finger retains its original
// key or mouse region until release, including when another finger opens a game menu.
internal static partial class InputDeviceHud
{
	internal static bool KeyboardOpen { get; set; }
	internal static bool MouseOpen { get; set; }
	internal static Rectangle KeyboardBounds { get; private set; }
	internal static Rectangle MouseBounds { get; private set; }
	internal static bool MouseVisible => MouseOpen && !MouseBounds.IsEmpty && Available;
	internal static bool HasTargets => KeyboardOpen || MouseOpen;
	internal static bool Available => Main.hasFocus && !Main.dedServ && MobileJoystickConfig.Instance?.EnableMobileControls == true
		&& !PlayerInput.UsingGamepad && !MobileJoystickInput.AutoHiddenForKeyboardMouse;

	private readonly record struct Cap(Keys Key, string Label, float Units = 1f);
	private static Cap K(Keys key, string label = null, float size = 1) => new(key, label ?? key.ToString(), size);
	private static readonly Cap[][] Rows = {
		new[] { K(Keys.Escape,"Esc"), K(Keys.F1), K(Keys.F2), K(Keys.F3), K(Keys.F4), K(Keys.F5), K(Keys.F6), K(Keys.F7),
			K(Keys.F8), K(Keys.F9), K(Keys.F10), K(Keys.F11), K(Keys.F12), K(Keys.Delete,"Del") },
		new[] { K(Keys.OemTilde,"~"), K(Keys.D1,"1"), K(Keys.D2,"2"), K(Keys.D3,"3"), K(Keys.D4,"4"), K(Keys.D5,"5"),
			K(Keys.D6,"6"), K(Keys.D7,"7"), K(Keys.D8,"8"), K(Keys.D9,"9"), K(Keys.D0,"0"), K(Keys.OemMinus,"-"), K(Keys.OemPlus,"="), K(Keys.Back,"Back",2) },
		new[] { K(Keys.Tab,"Tab",1.5f), K(Keys.Q), K(Keys.W), K(Keys.E), K(Keys.R), K(Keys.T), K(Keys.Y), K(Keys.U),
			K(Keys.I), K(Keys.O), K(Keys.P), K(Keys.OemOpenBrackets,"["), K(Keys.OemCloseBrackets,"]"), K(Keys.OemPipe,"\\",1.5f) },
		new[] { K(Keys.CapsLock,"Caps",1.8f), K(Keys.A), K(Keys.S), K(Keys.D), K(Keys.F), K(Keys.G), K(Keys.H), K(Keys.J),
			K(Keys.K), K(Keys.L), K(Keys.OemSemicolon,";"), K(Keys.OemQuotes,"'"), K(Keys.Enter,"Enter",2.2f) },
		new[] { K(Keys.LeftShift,"Shift",2.2f), K(Keys.Z), K(Keys.X), K(Keys.C), K(Keys.V), K(Keys.B), K(Keys.N), K(Keys.M),
			K(Keys.OemComma,","), K(Keys.OemPeriod,"."), K(Keys.OemQuestion,"/"), K(Keys.RightShift,"Shift",1.8f), K(Keys.Up,"↑") },
		new[] { K(Keys.LeftControl,"Ctrl",1.5f), K(Keys.LeftAlt,"Alt",1.3f), K(Keys.Space,"Space",5.8f), K(Keys.RightAlt,"Alt",1.3f),
			K(Keys.RightControl,"Ctrl",1.5f), K(Keys.Left,"←"), K(Keys.Down,"↓"), K(Keys.Right,"→") },
	};
	private static readonly List<(Cap Cap, Rectangle Box)> caps = new();
	private static readonly Dictionary<string, Vector2> labelSizes = new(StringComparer.Ordinal);
	private static DynamicSpriteFont labelFont;
	private static Rectangle measuredKeyboard;
	private static readonly Color Accent = new(105, 205, 255), Ink = new(225, 237, 248), Deck = new Color(16, 24, 38) * .94f;
	private static readonly Color KeyFace = new(48, 63, 84), HomeFace = new(52, 83, 105);
	private readonly record struct PanelPalette(Color Deck, Color Face, Color Home, Color Ink, Color Accent, Color PressedInk);
	private static PanelPalette PaletteFor(InputPanelColor color, bool keyboard) => color switch {
		InputPanelColor.Transparent => FoilPalette,
		InputPanelColor.Rgb => new(RgbDeck, RgbFace, RgbHome, Ink, Accent, Deck),
		_ => new(Deck, KeyFace, HomeFace, Ink, Accent, keyboard ? Deck : Ink)
	};
	private enum Part { Frame, Key, Left, Right, Wheel, Pad, KeyboardTitle, MouseTitle }
	private struct Contact {
		public Part Part;
		public Keys Key;
		public Vector2 Last;
		public float WheelTravel;
		public bool Scrolled;
		public Point Grip;
		public Rectangle DragBox;
		public bool Dragged;
	}
	private static Rectangle viewport;
	private static readonly Dictionary<int, Contact> fingers = new();
	private static readonly List<int> stale = new();
	private static readonly HashSet<Keys> pressed = new();
	private static readonly List<Keys> newKeys = new();
	private static Vector2 motion;
	private static Vector2? pointer;
	private static int scroll;
	private static bool middleClick;
	private static int? wheelReading;
	private static int wheelDirection;
	private static long wheelFlashUntil;
	internal static bool CapturedThisSample { get; set; }
	internal static bool TouchLeftDown {
		get {
			foreach (var finger in fingers.Values) if (finger.Part == Part.Left) return true;
			return false;
		}
	}

	internal static void ResetContacts()
	{
		fingers.Clear(); pressed.Clear(); newKeys.Clear();
		scroll = 0; middleClick = false; motion = default; pointer = null;
		wheelReading = null; wheelFlashUntil = 0; CapturedThisSample = false;
		KeyboardBounds = MouseBounds = Rectangle.Empty;
	}

	private static Rectangle Header(Rectangle panel) => new(panel.X, panel.Y, panel.Width, Math.Max(1, panel.Height / 7));
	private static Rectangle Close(Rectangle panel) {
		int span = Math.Min(panel.Width / 3, Math.Max(Header(panel).Height, panel.Height / 6));
		return new(panel.Right - span, panel.Top, span, span);
	}
	private static Rectangle Section(Rectangle r, float x, float y, float w, float h)
		=> new(r.X + (int)(x * r.Width), r.Y + (int)(y * r.Height), Math.Max(1,(int)(w * r.Width)), Math.Max(1,(int)(h * r.Height)));
	private static Rectangle Wheel(Rectangle r) => Section(r,.40f,.19f,.20f,.32f);
	private static Vector2 Pixel(Vector2 normalized) => normalized * new Vector2(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
	internal static bool Hit(Vector2 normalized) {
		if (!Available) return false;
		Point point = Pixel(normalized).ToPoint();
		return KeyboardOpen && KeyboardBounds.Contains(point) || MouseOpen && MouseBounds.Contains(point);
	}

	internal static bool Consume(int id, TouchPhase state, Vector2 normalized)
	{
		bool owned = fingers.TryGetValue(id, out var contact);
		if (!owned && (state != TouchPhase.Pressed || !Hit(normalized))) return false;
		CapturedThisSample = true;
		Vector2 p = Pixel(normalized);
		if (!owned) {
			contact.Last = p;
			var point = p.ToPoint();
			if (KeyboardOpen && KeyboardBounds.Contains(point) && !(MouseOpen && MouseBounds.Contains(point))) {
				if (Close(KeyboardBounds).Contains(point)) KeyboardOpen = false;
				else if (Header(KeyboardBounds).Contains(point)) StartDrag(ref contact, Part.KeyboardTitle, KeyboardBounds, point);
				else foreach (var cap in caps) if (cap.Box.Contains(point)) {
					contact.Part = Part.Key; contact.Key = cap.Cap.Key;
					newKeys.Add(contact.Key);
					break;
				}
			} else {
				if (Close(MouseBounds).Contains(point)) MouseOpen = false;
				else if (Header(MouseBounds).Contains(point)) StartDrag(ref contact, Part.MouseTitle, MouseBounds, point);
				else contact.Part = MousePart(MouseBounds, point);
				if (contact.Part is Part.Pad or Part.Left or Part.Right or Part.Wheel)
					pointer ??= MobileMouseButtons.LastPointer;
			}
		}
		bool keyboardContact = contact.Part is Part.Key or Part.KeyboardTitle;
		if (!Available || (keyboardContact ? !KeyboardOpen : !MouseOpen))
			contact.Part = Part.Frame;
		if (contact.Part is Part.KeyboardTitle or Part.MouseTitle && !viewport.IsEmpty) {
			var box = contact.Part == Part.KeyboardTitle ? KeyboardBounds : MouseBounds;
			if (box.IsEmpty) box = contact.DragBox;
			box = MovePanel(box, (int)p.X - contact.Grip.X, (int)p.Y - contact.Grip.Y, viewport);
			contact.Dragged |= box != contact.DragBox;
			contact.DragBox = box;
			if (contact.Dragged && state == TouchPhase.Released) SavePlacement(contact);
		}
		Vector2 delta = p - contact.Last;
		if (contact.Part is Part.Pad or Part.Left or Part.Right) motion += delta;
		if (contact.Part == Part.Wheel) {
			float threshold = Math.Max(8f, MouseBounds.Height * .085f);
			contact.WheelTravel -= delta.Y;
			int steps = (int)(contact.WheelTravel / threshold);
			if (steps != 0) { scroll += steps; contact.Scrolled = true; contact.WheelTravel -= steps * threshold; }
			if (state == TouchPhase.Released && !contact.Scrolled) middleClick = true;
		}
		contact.Last = p;
		if (state == TouchPhase.Released) fingers.Remove(id);
		else fingers[id] = contact;
		return true;
	}

	private static void StartDrag(ref Contact contact, Part title, Rectangle box, Point point)
	{
		foreach (var other in fingers.Values) if (other.Part == title) return;
		contact.Part = title;
		contact.Grip = new Point(point.X - box.X, point.Y - box.Y);
		contact.DragBox = box;
	}

	private static void SavePlacement(Contact contact)
	{
		bool keyboard = contact.Part == Part.KeyboardTitle;
		var box = contact.DragBox;
		var config = MobileJoystickConfig.Instance;
		var saved = GetPlacement(config, keyboard);
		// A fitted panel can fill one axis. Keep its anchor on that axis for the next resize.
		var placement = saved with {
			X = viewport.Width > box.Width ? (float)(box.X - viewport.X) / (viewport.Width - box.Width) : saved.X,
			Y = viewport.Height > box.Height ? (float)(box.Y - viewport.Y) / (viewport.Height - box.Height) : saved.Y
		};
		if (keyboard) config.KeyboardPanelPlacement = placement;
		else config.MousePanelPlacement = placement;
		try { config.SaveFromMobileMenu(); }
		catch (Exception error) when (error is System.IO.IOException or UnauthorizedAccessException) {
			MobileControlsSession.Logger.Warn("Could not save input panel position", error);
		}
	}

	private static Part MousePart(Rectangle panel, Point p)
	{
		if (Wheel(panel).Contains(p)) return Part.Wheel;
		return p.Y >= panel.Y + panel.Height * .53f ? Part.Pad : p.X < panel.Center.X ? Part.Left : Part.Right;
	}

	internal static void FinishSample(HashSet<int> present)
	{
		pressed.Clear();
		if (fingers.Count == 0 && newKeys.Count == 0) return;
		stale.Clear();
		foreach (var (id, finger) in fingers) {
			if (!present.Contains(id)) stale.Add(id);
			else if (KeyboardOpen && finger.Part == Part.Key) pressed.Add(finger.Key);
		}
		foreach (int id in stale) fingers.Remove(id);
		if (newKeys.Count != 0) {
			if (Available && KeyboardOpen)
				MobileKeyboardBindings.SendTextPresses(newKeys, MergeKeys(Keyboard.GetState()));
			newKeys.Clear();
		}
	}

	internal static KeyboardState MergeKeys(KeyboardState physical)
		=> pressed.Count != 0 && KeyboardOpen && Available ? MobileKeyboardBindings.Merge(physical, pressed) : physical;

	internal static bool ReadPanelPointer(ref Vector2 position, out bool down)
	{
		down = TouchLeftDown;
		if (!MouseVisible || !CapturedThisSample || pointer is not Vector2 target) return false;
		position = PointerTarget(target);
		return true;
	}

	private static Vector2 PointerTarget(Vector2 start)
	{
		var config = MobileJoystickConfig.Instance;
		var preset = MobileJoystickLayout.GetCustomPreset(config);
		float panelPercent = (preset?.MousePanelSensitivity ?? 100) / 100f;
		float sensitivity = config.CursorSensitivity * (2f * panelPercent);
		return Vector2.Clamp(start + motion * sensitivity, Vector2.Zero,
			new(Math.Max(0, PlayerInput.RealScreenWidth - 1), Math.Max(0, PlayerInput.RealScreenHeight - 1)));
	}

	internal static MobileMouseButtons.Buttons ApplyMouse()
	{
		var buttons = MobileMouseButtons.Buttons.None;
		if (MouseVisible) {
			bool usingPanel = false;
			foreach (var finger in fingers.Values) {
				usingPanel |= finger.Part is Part.Left or Part.Right or Part.Wheel or Part.Pad;
				if (finger.Part == Part.Left) buttons |= MobileMouseButtons.Buttons.Left;
				if (finger.Part == Part.Right) buttons |= MobileMouseButtons.Buttons.Right;
			}
			if (middleClick) buttons |= MobileMouseButtons.Buttons.Middle;
			if (usingPanel || middleClick || scroll != 0 || motion != Vector2.Zero) {
				var target = PointerTarget(pointer ?? MobileMouseButtons.LastPointer);
				MobileMouseButtons.PositionPointer(target);
				if (MobileTrackpad.Enabled) MobileTrackpad.SetScreenPosition(target);
				else MobileDirectPointer.SetScreenPosition(target);
				pointer = target;
				MobileMouseButtons.Scroll(scroll);
			} else if (MobileTouchInput.UsingKeyboardMouse || MobileTouchInput.HasRawContacts && !CapturedThisSample) pointer = null;
			else if (pointer is Vector2 parked) MobileMouseButtons.PositionPointer(parked);
		} else pointer = null;
		middleClick = false; motion = default; scroll = 0;
		return buttons;
	}

	private static void LayoutKeys(Rectangle panel)
	{
		if (measuredKeyboard == panel) return;
		measuredKeyboard = panel;
		FillKeyLayout(panel, caps);
	}

	private static void FillKeyLayout(Rectangle panel, List<(Cap Cap, Rectangle Box)> keys)
	{
		keys.Clear();
		var body = Section(panel,.015f,.16f,.97f,.81f);
		int gap = Math.Max(1,body.Height / 100);
		for (int r = 0; r < Rows.Length; r++) {
			var row = Rows[r];
			float total = 0;
			foreach (var key in row) total += key.Units;
			int x = body.X, y = body.Y + r * body.Height / Rows.Length;
			float offset = 0;
			foreach (var key in row) {
				offset += key.Units;
				int right = body.X + (int)MathF.Round(offset * body.Width / total);
				keys.Add((key, new(x + gap, y + gap, Math.Max(1,right - x - 2 * gap),
					Math.Max(1,body.Y + (r + 1) * body.Height / Rows.Length - y - 2 * gap))));
				x = right;
			}
		}
	}

	private static bool CanDraw => HasTargets && Available && FontAssets.MouseText?.IsLoaded == true;
	private static Rectangle SafeViewport => new MobileInventoryLayout(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight).SafeViewport;

	internal static void Draw(SpriteBatch batch)
	{
		KeyboardBounds = MouseBounds = Rectangle.Empty;
		if (CanDraw && !MobileMenuSystem.PreviewingInputDeviceSize) {
			viewport = SafeViewport;
			if (viewport.Width > 0 && viewport.Height > 0) {
				batch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp,
					DepthStencilState.None, RasterizerState.CullCounterClockwise);
				try { DrawPanels(batch, viewport, MobileJoystickLayout.GetCustomPreset(MobileJoystickConfig.Instance), interactive: true); }
				finally { batch.End(); }
			}
		}
	}

	internal static void DrawEditorPreview(SpriteBatch batch)
	{
		if (!CanDraw || !MobileMenuSystem.PreviewingInputDeviceSize || MobileMenuSystem.TouchPreviewPreset is not { } preset) return;
		var safe = SafeViewport;
		if (safe.Width > 0 && safe.Height > 0) DrawPanels(batch, safe, preset, interactive: false);
	}

	private static void DrawPanels(SpriteBatch batch, Rectangle safe, MobileCustomPreset preset, bool interactive)
	{
		if (KeyboardOpen) {
			var panel = PlacePanel(safe, preset, keyboard: true);
			if (interactive) KeyboardBounds = panel;
			LayoutKeys(panel);
			float opacity = Math.Clamp(preset?.KeyboardPanelOpacity ?? 100, 0, 100) / 100f;
			if (opacity > 0f) DrawKeyboard(batch, panel, preset?.GetPanelColor(keyboard: true) ?? InputPanelColor.Black, opacity);
		}
		if (MouseOpen) {
			var panel = PlacePanel(safe, preset, keyboard: false);
			if (interactive) MouseBounds = panel;
			float opacity = Math.Clamp(preset?.MousePanelOpacity ?? 100, 0, 100) / 100f;
			DrawMouse(batch, panel, preset?.GetPanelColor(keyboard: false) ?? InputPanelColor.Black, opacity);
		}
	}

	private static MobileJoystickConfig.PanelPlacement GetPlacement(MobileJoystickConfig config, bool keyboard)
	{
		var saved = keyboard ? config?.KeyboardPanelPlacement : config?.MousePanelPlacement;
		return saved is { } pos && float.IsFinite(pos.X) && float.IsFinite(pos.Y) && float.IsFinite(pos.Scale)
			? pos : new MobileJoystickConfig.PanelPlacement(keyboard ? .5f : 1f, 1f, 1f);
	}

	internal static float GetPanelScale(MobileCustomPreset preset, bool keyboard)
	{
		float? scale = keyboard ? preset?.KeyboardPanelScale : preset?.MousePanelScale;
		return scale is float value && float.IsFinite(value)
			? Math.Clamp(value, MobileCustomControls.MinimumSize, MobileCustomControls.MaximumSize) : 1f;
	}

	private static Rectangle MovePanel(Rectangle panel, int x, int y, Rectangle safe)
	{
		panel.X = Math.Clamp(x, safe.Left, Math.Max(safe.Left, safe.Right - panel.Width));
		panel.Y = Math.Clamp(y, safe.Top, Math.Max(safe.Top, safe.Bottom - panel.Height));
		return panel;
	}

	private static Rectangle PlacePanel(Rectangle safe, MobileCustomPreset preset, bool keyboard)
	{
		var config = MobileJoystickConfig.Instance;
		float baseWidth = keyboard ? 565f : 119f, baseHeight = keyboard ? 242f : 171f;
		float unit = Math.Min(safe.Width / 1280f, safe.Height / 610f) * GetPanelScale(preset, keyboard);
		unit = Math.Min(unit, Math.Min(safe.Width / baseWidth, safe.Height / baseHeight));
		int width = Math.Clamp((int)MathF.Round(unit * baseWidth), 1, safe.Width);
		int height = Math.Clamp((int)MathF.Round(unit * baseHeight), 1, safe.Height);
		var placement = GetPlacement(config, keyboard);
		var box = new Rectangle(safe.X + (int)MathF.Round(Math.Clamp(placement.X, 0f, 1f) * (safe.Width - width)),
			safe.Y + (int)MathF.Round(Math.Clamp(placement.Y, 0f, 1f) * (safe.Height - height)), width, height);
		var title = keyboard ? Part.KeyboardTitle : Part.MouseTitle;
		foreach (var finger in fingers.Values)
			if (finger.Part == title) return MovePanel(box, finger.DragBox.X, finger.DragBox.Y, safe);
		return box;
	}

	private static void Label(SpriteBatch batch, Rectangle box, string text, Color color, float size = .72f, bool outline = false)
	{
		var font = FontAssets.MouseText.Value;
		if (font != labelFont) { labelSizes.Clear(); labelFont = font; }
		if (!labelSizes.TryGetValue(text, out Vector2 measured)) labelSizes[text] = measured = font.MeasureString(text);
		float scale = Math.Min(box.Width * .91f / Math.Max(1, measured.X), box.Height * size / Math.Max(1, measured.Y));
		var center = box.Center.ToVector2();
		if (outline) {
			var shadow = new Color(25, 25, 25) * (color.A / 255f * (.55f / .94f));
			batch.DrawString(font, text, center + new Vector2(1f, 0f), shadow, 0, measured * .5f, scale, SpriteEffects.None, 0);
			batch.DrawString(font, text, center + new Vector2(0f, 1f), shadow, 0, measured * .5f, scale, SpriteEffects.None, 0);
			batch.DrawString(font, text, center + new Vector2(1f, 1f), shadow, 0, measured * .5f, scale, SpriteEffects.None, 0);
		}
		batch.DrawString(font, text, center, color, 0, measured * .5f, scale, SpriteEffects.None, 0);
	}

	private static Rectangle GripLine(Rectangle panel, int line)
	{
		var head = Header(panel);
		int gripWidth = Math.Max(2, head.Height / 2);
		int stroke = Math.Max(1, head.Height / 14);
		int x = head.X + (head.Width - gripWidth) / 2;
		int y = head.Y + (head.Height - stroke) / 2;
		return new Rectangle(x, y + line * stroke * 2, gripWidth, stroke);
	}

	private static void DrawHeader(SpriteBatch batch, Rectangle panel, PanelPalette palette, InputPanelColor color, float opacity)
	{
		if (color != InputPanelColor.Rgb) for (int i = -1; i <= 1; i++)
			batch.Draw(TextureAssets.MagicPixel.Value, GripLine(panel, i), palette.Ink * (.6f * opacity));
		Label(batch, Close(panel), "×", (color == InputPanelColor.Transparent ? palette.Ink : palette.Accent) * opacity,
			outline: color == InputPanelColor.Transparent);
	}

	private static void DrawKeyboard(SpriteBatch batch, Rectangle panel, InputPanelColor color, float opacity)
	{
		var palette = PaletteFor(color, keyboard: true);
		bool transparent = color == InputPanelColor.Transparent;
		if (transparent) DrawFoil(batch, panel, keyboard: true, opacity);
		else batch.Draw(TextureAssets.MagicPixel.Value, panel, palette.Deck * opacity);
		DrawHeader(batch, panel, palette, color, opacity);
		var keyboard = Keyboard.GetState();
		foreach (var (cap, box) in caps) {
			bool wasd = cap.Key is Keys.W or Keys.A or Keys.S or Keys.D;
			Color face = wasd ? palette.Home : palette.Face;
			bool held = keyboard.IsKeyDown(cap.Key);
			DrawPanelKeycap(batch, box, (held ? palette.Accent : face) * opacity, transparent, pressed: held);
		}
		if (color == InputPanelColor.Rgb) DrawRgb(batch, panel, keyboard: true, opacity: opacity);
		foreach (var (cap, box) in caps)
			Label(batch, box, cap.Label, (keyboard.IsKeyDown(cap.Key) ? palette.PressedInk : palette.Ink) * opacity, outline: transparent);
	}

	private static Rectangle MouseButton(Rectangle box, bool right) => Section(box, right ? .52f : .07f, .18f, .41f, .33f);
	private static Rectangle PadLine(Rectangle box, int line) => Section(box, .37f, .68f + line * .04f, .26f, .009f);

	private static void DrawMouse(SpriteBatch batch, Rectangle box, InputPanelColor color, float opacity)
	{
		var state = Mouse.GetState();
		if (wheelReading.HasValue && wheelReading.Value != state.ScrollWheelValue) {
			wheelDirection = Math.Sign(unchecked(state.ScrollWheelValue - wheelReading.Value));
			wheelFlashUntil = Environment.TickCount64 + 220;
		}
		wheelReading = state.ScrollWheelValue;
		if (opacity == 0f) return;
		var palette = PaletteFor(color, keyboard: false);
		bool transparent = color == InputPanelColor.Transparent;
		if (transparent) DrawFoil(batch, box, keyboard: false, opacity);
		else NativeControlTheme.DrawKeycap(batch, box, palette.Deck * opacity, true);
		DrawHeader(batch, box, palette, color, opacity);
		var left = MouseButton(box, right: false);
		var right = MouseButton(box, right: true);
		bool leftDown = state.LeftButton == ButtonState.Pressed, rightDown = state.RightButton == ButtonState.Pressed;
		DrawPanelKeycap(batch, left, (leftDown ? palette.Accent : palette.Face) * opacity, transparent, pressed: leftDown);
		DrawPanelKeycap(batch, right, (rightDown ? palette.Accent : palette.Face) * opacity, transparent, pressed: rightDown);
		bool flash = Environment.TickCount64 < wheelFlashUntil;
		bool wheelActive = flash || state.MiddleButton == ButtonState.Pressed;
		var wheel = Wheel(box);
		DrawPanelKeycap(batch, wheel, (wheelActive ? palette.Accent : palette.Home) * opacity, transparent, round: true, pressed: wheelActive);
		if (color == InputPanelColor.Rgb) DrawRgb(batch, box, keyboard: false, opacity: opacity);
		else for (int i = 0; i < 3; i++) batch.Draw(TextureAssets.MagicPixel.Value, PadLine(box, i), palette.Ink * (.42f * opacity));
		Label(batch, left, "L", (leftDown ? palette.PressedInk : palette.Ink) * opacity, .43f, transparent);
		Label(batch, right, "R", (rightDown ? palette.PressedInk : palette.Ink) * opacity, .43f, transparent);
		Label(batch, wheel, flash ? (wheelDirection > 0 ? "↑" : "↓") : "≡", (wheelActive ? palette.PressedInk : palette.Ink) * opacity, outline: transparent);
	}
}
