using System;
using System.Threading.Tasks;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Newtonsoft.Json;
using Terraria;
using Terraria.GameContent;

namespace MobileJoystick;

public partial class MobileMenuSystem
{
	private static readonly string[] inventoryTextureKeys = JsonConvert.DeserializeObject<string[]>(UiTextureAssets.ReadText("Assets/inventory-materials.json"));
	private bool inventoryTexturesOpen, inventoryTextureError;
	private int selectedInventoryTexture;
	private Task<string> inventoryTextureRequest;
	private string textureElementId;

	private void DrawInventoryTextures(SpriteBatch batch, int width, int height, float scale)
	{
		string key = inventoryTextureKeys[selectedInventoryTexture];
		var draft = interfaceEditor.Draft;
		if (inventoryTextureRequest?.IsCompleted == true) {
			try {
				var png = inventoryTextureRequest.GetAwaiter().GetResult();
				if (png != null) {
					if (!CustomControlTextures.CanLoad(png)) inventoryTextureError = true;
					else if (textureElementId != null) interfaceEditor.SetElementTexture(textureElementId, png);
					else interfaceEditor.SetInventoryTexture(key, png);
				}
			}
			catch (Exception error) {
				MobileControlsSession.Logger.Warn("Could not import an inventory texture", error);
				inventoryTextureError = true;
			}
			inventoryTextureRequest = null;
		}
		const int columns = 6, rows = 3, perPage = columns * rows;
		int pageIndex = selectedInventoryTexture / perPage;
		int pages = (inventoryTextureKeys.Length + perPage - 1) / perPage;
		int unit = Math.Max(1, (int)Math.Min(62 * scale, Math.Min(width / 7f, height / 5.7f)));
		int left = (width - columns * unit) / 2, top = (height - 5 * unit) / 2;
		bool ready = inventoryTextureRequest == null;
		var panel = new Rectangle(left - unit / 5, top - unit / 5, unit * columns + 2 * (unit / 5), unit * 5 + 2 * (unit / 5));
		batch.Draw(TextureAssets.MagicPixel.Value, new Rectangle(0, 0, width, height), Color.Black * .65f);
		batch.Draw(TextureAssets.MagicPixel.Value, panel, PcUiPalette.Active ? PcUiPalette.Panel : new Color(28, 34, 43));
		bool Button(int x, int y, int span, string label, bool enabled = true) {
			var r = new Rectangle(left + x * unit + 2, top + y * unit + 2, span * unit - 4, unit - 4);
			DrawEditorSurface(batch, r, false, enabled);
			Label(batch, label, r, .63f, true, enabled ? Color.White : Color.Gray);
			return ready && enabled && Hit(r);
		}
		if (textureElementId != null) {
			string label = inventoryTextureError ? T("InventoryPngLimits") : ElementName(selectedElement);
			Label(batch, label, new Rectangle(left, top, 6 * unit, unit), .75f, true);
			var sample = new Rectangle(left + 2 * unit, top + unit + unit / 2, 2 * unit, 2 * unit);
			bool hasOverride = draft.InventoryElementTextures?.ContainsKey(textureElementId) == true;
			if (!hasOverride || !CustomControlTextures.Draw(batch, draft.InventoryElementTextures[textureElementId], sample.Center.ToVector2(), new Vector2(sample.Width, sample.Height), Color.White))
				MobileInventorySystem.DrawTextureSample(batch, selectedElement.Material, sample);
			if (Button(0, 4, 2, T("ChooseInventoryPng"))) {
				inventoryTextureError = false;
				inventoryTextureRequest = InventoryPngPicker.Pick();
			}
			if (Button(2, 4, 2, T("ResetInventoryPng"), hasOverride)) {
				interfaceEditor.SetElementTexture(textureElementId, null);
				inventoryTextureError = false;
			}
			if (Button(4, 4, 2, T("Back"))) inventoryTexturesOpen = false;
			return;
		}
		Label(batch, inventoryTextureError ? T("InventoryPngLimits") : T("InvArt" + key), new Rectangle(left, top, 3 * unit, unit), .66f, true);
		if (Button(3, 0, 1, "‹", pageIndex > 0)) { selectedInventoryTexture = (pageIndex - 1) * perPage; inventoryTextureError = false; }
		Label(batch, $"{pageIndex + 1}/{pages}", new Rectangle(left + 4 * unit, top, unit, unit), .55f, true);
		if (Button(5, 0, 1, "›", pageIndex + 1 < pages)) { selectedInventoryTexture = (pageIndex + 1) * perPage; inventoryTextureError = false; }
		for (int cell = 0; cell < perPage; cell++) {
			int index = pageIndex * perPage + cell;
			if (index >= inventoryTextureKeys.Length) break;
			var rect = new Rectangle(left + cell % columns * unit + 2, top + (1 + cell / columns) * unit + 2, unit - 4, unit - 4);
			DrawEditorSurface(batch, rect, index == selectedInventoryTexture);
			MobileInventorySystem.DrawTextureSample(batch, inventoryTextureKeys[index], rect);
			if (ready && Hit(rect)) { selectedInventoryTexture = index; inventoryTextureError = false; }
		}
		if (Button(0, 4, 2, T("ChooseInventoryPng"))) {
			inventoryTextureError = false;
			inventoryTextureRequest = InventoryPngPicker.Pick();
		}
		if (Button(2, 4, 2, T("ResetInventoryPng"), draft.InventoryTextures?.ContainsKey(key) == true)) {
			interfaceEditor.SetInventoryTexture(key, null);
			inventoryTextureError = false;
		}
		if (Button(4, 4, 2, T("Back"))) inventoryTexturesOpen = false;
	}
}
