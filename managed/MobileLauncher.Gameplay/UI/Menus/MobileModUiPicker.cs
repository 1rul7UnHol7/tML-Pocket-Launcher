using System;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria.GameContent;
using Terraria.ModLoader;
using Terraria.UI.Chat;

namespace MobileJoystick;

public partial class MobileMenuSystem
{
	private readonly record struct ModChoice(string Name, string DisplayName, bool Loaded);
	private const int ModsPerPage = 10;
	private ModChoice[] modChoices;
	private int modPickerPage;
	private bool ModUiPickerOpen => modChoices != null;

	private static string ModDisplayName(Mod mod)
	{
		string display = string.Concat(ChatManager.ParseMessage(mod.DisplayName ?? mod.Name, Color.White).Select(snippet => snippet.Text)).Trim();
		return string.IsNullOrWhiteSpace(display) ? mod.Name : display;
	}

	private void OpenModUiPicker()
	{
		var choices = new Dictionary<string, ModChoice>(StringComparer.OrdinalIgnoreCase);
		foreach (var mod in ModLoader.Mods) {
			if (mod.Name == "ModLoader") continue;
			choices[mod.Name] = new ModChoice(mod.Name, ModDisplayName(mod), true);
		}
		// Read tML's in-memory discovery result so opening the picker never scans storage.
		var organizer = typeof(ModLoader).Assembly.GetType("Terraria.ModLoader.Core.ModOrganizer");
		var catalog = organizer?.GetProperty("AllFoundMods", BindingFlags.NonPublic | BindingFlags.Static);
		if (catalog?.GetValue(null) is Array installed) {
			var localType = installed.GetType().GetElementType();
			var nameProperty = localType?.GetProperty("Name");
			var displayField = localType?.GetField("DisplayNameClean");
			foreach (var local in installed) {
				if (local == null || nameProperty?.GetValue(local) is not string name || choices.ContainsKey(name)) continue;
				choices[name] = new ModChoice(name, displayField?.GetValue(local) as string ?? name, false);
			}
		}
		modChoices = choices.Values.OrderByDescending(choice => choice.Loaded)
			.ThenBy(choice => choice.DisplayName, StringComparer.CurrentCultureIgnoreCase)
			.ThenBy(choice => choice.Name, StringComparer.OrdinalIgnoreCase).ToArray();
		int selected = Array.FindIndex(modChoices, choice => choice.Name == interfaceEditor.SelectedModName);
		modPickerPage = Math.Max(0, selected) / ModsPerPage;
		interfaceRegionDragging = interfaceRegionSizing = false;
		ClearInterfaceControlSelection();
	}

	private void CloseModUiPicker() => modChoices = null;

	private void DrawModUiPicker(SpriteBatch batch, int width, int height, float scale)
	{
		int pages = Math.Max(1, (modChoices.Length + ModsPerPage - 1) / ModsPerPage);
		int first = modPickerPage * ModsPerPage;
		int count = Math.Min(ModsPerPage, modChoices.Length - first);
		int columns = modChoices.Length > ModsPerPage / 2 ? 2 : 1;
		int rows = Math.Max(1, (Math.Min(ModsPerPage, modChoices.Length) + columns - 1) / columns);
		int rowHeight = Math.Max(1, Math.Min((int)(52 * scale), height / (rows + 3)));
		int margin = Math.Max(1, (int)(4 * scale));
		int panelWidth = Math.Min(width - 2 * margin, (int)((columns == 2 ? 640 : 400) * scale));
		int panelHeight = (rows + 2) * rowHeight + 2 * margin;
		var panel = new Rectangle((width - panelWidth) / 2, (height - panelHeight) / 2, panelWidth, panelHeight);
		Rectangle Cell(int column, int row, int cells) {
			int cellWidth = (panel.Width - 2 * margin) / cells;
			return new Rectangle(panel.X + margin + column * cellWidth + margin, panel.Y + margin + row * rowHeight + margin,
				cellWidth - 2 * margin, rowHeight - 2 * margin);
		}

		batch.Draw(TextureAssets.MagicPixel.Value, new Rectangle(0, 0, width, height), Color.Black * .65f);
		DrawEditorPanel(batch, panel);
		string heading = T("InstalledModList");
		if (pages > 1) heading += $"  {modPickerPage + 1}/{pages}";
		Label(batch, heading, Cell(0, 0, 1), .8f, true, display: true);
		if (count == 0) Label(batch, T("NoInstalledMods"), Cell(0, 1, 1), .7f, true);
		for (int i = 0; i < count; i++) {
			var choice = modChoices[first + i];
			Rectangle button = Cell(i % columns, 1 + i / columns, columns);
			DrawEditorSurface(batch, button, choice.Name == interfaceEditor.SelectedModName, choice.Loaded);
			string label = choice.Loaded ? choice.DisplayName : $"{choice.DisplayName} · {T("ModUiNotLoaded")}";
			Label(batch, label, button, .72f, true, choice.Loaded ? Color.White : Color.LightGray);
			if (!choice.Loaded || !Hit(button)) continue;
			interfaceEditor.SelectMod(choice.Name, choice.DisplayName);
			pauseEditorView = false;
			CloseModUiPicker();
			return;
		}

		int footer = rows + 1;
		if (pages > 1) {
			for (int direction = -1; direction <= 1; direction += 2) {
				var button = Cell(direction < 0 ? 0 : 2, footer, 3);
				int target = modPickerPage + direction;
				bool enabled = target >= 0 && target < pages;
				DrawEditorSurface(batch, button, false, enabled);
				Label(batch, T(direction < 0 ? "InventoryPreviousPage" : "InventoryNextPage"), button, .64f, true, enabled ? Color.White : Color.Gray);
				if (enabled && Hit(button)) modPickerPage = target;
			}
		}
		var back = pages > 1 ? Cell(1, footer, 3) : Cell(0, footer, 1);
		DrawEditorFooterButton(batch, back, "Back", T("Back"));
		if (Hit(back)) CloseModUiPicker();
	}
}
