using System;
using System.Collections.Generic;
using System.Linq;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria.GameContent;

namespace MobileJoystick;

public partial class MobileMenuSystem
{
	private readonly List<string> keyboardDraft = new();
	private string keyboardSummary = string.Empty;

	private void StartKeyboardDraft(string binding)
	{
		keyboardDraft.Clear();
		foreach (var id in KeyboardChord.Members(binding))
			if (Array.Exists(KeyboardPickerLayout.Caps, cap => cap.Id == id)) keyboardDraft.Add(id);
		UpdateKeyboardSummary();
	}

	private void UpdateKeyboardSummary()
	{
		keyboardSummary = string.Join(" + ", keyboardDraft.Take(3).Select(MobileKeyboardBindings.Label));
		if (keyboardDraft.Count > 3) keyboardSummary += " +" + (keyboardDraft.Count - 3);
	}

	private void DrawKeyboardPicker(SpriteBatch sb, int width, int height)
	{
		float unit = KeyboardPickerLayout.Scale(width, height);
		var previous = layout;
		layout = new MobileMenuLayout(previous, unit * 1.35f);
		try {
			Rectangle Fit(Rectangle r) => KeyboardPickerLayout.Fit(r, width, height, unit);
			sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(0, 0, width, height), Color.Black * .34f);
			DrawEditorPanel(sb, Fit(KeyboardPickerLayout.Header));
			DrawEditorPanel(sb, Fit(KeyboardPickerLayout.Footer));
			DrawEditorPanel(sb, Fit(KeyboardPickerLayout.Deck));
			for (int i = 0; i < 3; i++) {
				var tab = Fit(KeyboardPickerLayout.Slot(i, false));
				DrawEditorSurface(sb, tab, i == 2);
				Label(sb, T(i == 0 ? "BasicActions" : i == 1 ? "ModKeybinds" : "FullKeyboard"), tab, .75f, true, i == 2 ? Color.Gold : Color.White);
				if (Hit(tab)) { bindingCategory = (BindingCategory)i; bindingPage = 0; }
			}
			var normal = Texture(UiTextureAssets.UseMobileTextures ? "EditorSelected" : "EditorButton");
			var selected = Texture("EditorSelected");
			var teal = Texture("EditorActionTeal");
			var pressedFace = Texture("EditorPressed");
			foreach (var cap in KeyboardPickerLayout.Caps) {
				var box = Fit(cap.Box);
				if (Hit(box)) {
					if (!keyboardDraft.Remove(cap.Id)) keyboardDraft.Add(cap.Id);
					UpdateKeyboardSummary();
				}
				bool active = keyboardDraft.Contains(cap.Id);
				var face = EditorPressed(box) ? pressedFace : active && !UiTextureAssets.UseMobileTextures ? selected : cap.Alternate ? teal : normal;
				MobileMenuFrame.Draw(sb, face, box, active ? Color.White : new Color(220, 223, 238), layout.Scale, 8);
				if (active && (UiTextureAssets.UseMobileTextures || MobileInterfaceSkin.Active)) {
					int t = Math.Max(1, (int)MathF.Round(4 * unit));
					var pixel = TextureAssets.MagicPixel.Value;
					var gold = new Color(255, 211, 86);
					sb.Draw(pixel, new Rectangle(box.X + t, box.Y, box.Width - t * 2, t), gold);
					sb.Draw(pixel, new Rectangle(box.X + t, box.Bottom - t, box.Width - t * 2, t), gold);
					sb.Draw(pixel, new Rectangle(box.X, box.Y + t, t, box.Height - t * 2), gold);
					sb.Draw(pixel, new Rectangle(box.Right - t, box.Y + t, t, box.Height - t * 2), gold);
				}
				if (cap.Shift != null) {
					var upper = new Rectangle(box.X, box.Y, box.Width, box.Height * 2 / 5);
					Label(sb, cap.Shift, upper, .45f, true, Color.LightBlue);
					box.Y += upper.Height; box.Height -= upper.Height;
				}
				string text = cap.Text;
				if (text.Length == 1 && text[0] >= '←' && text[0] <= '↓' && !FontAssets.MouseText.Value.SpriteCharacters.ContainsKey(text[0])) text = cap.Id;
				Label(sb, text, box, text.Contains('\n') ? .52f : text.Length == 1 ? .85f : .7f, true);
			}
			var back = Fit(KeyboardPickerLayout.Slot(0, true));
			var apply = Fit(KeyboardPickerLayout.Slot(2, true));
			DrawEditorFooterButton(sb, back, "Back", T("Back"));
			DrawEditorFooterButton(sb, apply, "EditorApply", T("Apply"));
			if (keyboardSummary.Length > 0) Label(sb, keyboardSummary, Fit(KeyboardPickerLayout.Slot(1, true)), .68f, true, Color.Gold);
			if (Hit(back)) { selectedRadialSlot = -1; touchEditorView = pickerReturnView; }
			else if (Hit(apply)) {
				string binding = KeyboardChord.Encode(keyboardDraft);
				SetCustomBinding(binding.Length == 0 ? MobileControlAction.Unbound : MobileControlAction.KeyboardKey, binding);
			}
		} finally { layout = previous; }
	}
}
