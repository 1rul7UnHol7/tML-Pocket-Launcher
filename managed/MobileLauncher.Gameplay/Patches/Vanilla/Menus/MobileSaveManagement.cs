using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Runtime.CompilerServices;
using System.Threading.Tasks;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameContent.UI.Elements;
using Terraria.GameContent.UI.States;
using Terraria.IO;
using Terraria.UI;

namespace MobileJoystick;

public partial class MobileSelectionSystem
{
	private readonly HashSet<string> marked = new(StringComparer.Ordinal);
	private bool managing, confirming;
	private readonly Dictionary<string, (long Size, DateTime Modified)> confirmedFiles = new();
	private static (long, DateTime) Stamp(string path)
	{
		var info = new FileInfo(path);
		if (!info.Exists || info.LinkTarget != null) throw new IOException();
		return (info.Length, info.LastWriteTimeUtc);
	}
	private readonly Dictionary<string, string> details = new();
	private string saveStatus;
	private MobileSaveImport importing;
	private Task<int> picker;

	// tML's erase methods are non-public. They also remove mod data and reload the
	// list, so resolve the current index by path immediately before each call.
	[UnsafeAccessor(UnsafeAccessorKind.StaticMethod, Name = "ErasePlayer")]
	private static extern void ErasePlayer(Main type, int index);
	[UnsafeAccessor(UnsafeAccessorKind.StaticMethod, Name = "EraseWorld")]
	private static extern void EraseWorld(Main type, int index);

	private static FileData Data(UIElement item) => item is UICharacterListItem p ? p.Data : ((UIWorldListItem)item).Data;
	private static bool CanMark(FileData file) => !file.IsCloudSave && !file.IsFavorite && !string.IsNullOrEmpty(file.Path);
	private Rectangle ManageButton => layout.At(570, 484, 138, 46);
	private Rectangle Tool(int index) => layout.At(379 + index * 106, 484, 98, 46);
	private IEnumerable<UIElement> VisibleItems => confirming ? items.Where(i => marked.Contains(Data(i).Path)) : items;

	private void ResetManagement()
	{
		if (inspection != null) CloseInspection();
		managing = confirming = false;
		confirmedFiles.Clear();
		details.Clear();
		marked.Clear();
		saveStatus = null;
		if (importing != null && picker != null) {
			var pending = importing;
			_ = picker.ContinueWith(t => { _ = t.Exception; pending.Dispose(); }, TaskScheduler.Default);
			importing = null;
			picker = null;
		}
	}

	private void RefreshSaves()
	{
		confirmedFiles.Clear();
		details.Clear();
		marked.Clear();
		confirming = false;
		scroll = 0;
		previews.Clear();
		state.OnActivate();
		RefreshItems();
	}

	private void FinishImport()
	{
		if (picker?.IsCompleted != true) return;
		try {
			int count = picker.GetAwaiter().GetResult();
			if (count < 0) throw new IOException();
			saveStatus = count == 0 ? null : MobileSettingsCatalog.Text("SavesImported", importing.Commit());
			if (count > 0) RefreshSaves();
		} catch (Exception e) {
			MobileControlsSession.Logger.Warn($"Save import failed: {e}");
			saveStatus = T("SavesImportFailed");
		} finally {
			importing.Dispose();
			importing = null;
			picker = null;
			CancelPress();
		}
	}

	private void DeleteMarked()
	{
		int removed = 0;
		try {
			foreach (string path in marked) {
				if (Stamp(path) != confirmedFiles[path]) throw new IOException("Save changed after confirmation");
				if (state is UICharacterSelect) {
					int index = Main.PlayerList.FindIndex(p => p.Path == path && CanMark(p));
					if (index < 0) throw new InvalidOperationException();
					ErasePlayer(null, index);
				} else {
					int index = Main.WorldList.FindIndex(w => w.Path == path && CanMark(w));
					if (index < 0) throw new InvalidOperationException();
					EraseWorld(null, index);
				}
				if (File.Exists(path)) throw new IOException();
				removed++;
			}
			saveStatus = MobileSettingsCatalog.Text("SavesDeleted", removed);
		} catch (Exception e) {
			MobileControlsSession.Logger.Warn($"Save deletion failed: {e}");
			saveStatus = MobileSettingsCatalog.Text("SavesDeleteFailed", removed);
		} finally { RefreshSaves(); }
	}

	private void BackFromManagement()
	{
		if (confirming) confirming = false;
		else ResetManagement();
		scroll = 0;
		RefreshItems();
		CancelPress();
	}

	private void Manage(int action, UIElement item)
	{
		saveStatus = null;
		switch (action) {
			case 10:
				managing = true;
				scroll = 0;
				RefreshItems();
				break;
			case 11: BackFromManagement(); break;
			case 12:
				try {
					importing = new MobileSaveImport(state is UICharacterSelect);
					picker = Task.Run(importing.Pick);
				} catch (Exception e) {
					importing?.Dispose();
					importing = null;
					MobileControlsSession.Logger.Warn($"Could not start import: {e}");
					saveStatus = T("SavesImportFailed");
				}
				break;
			case 13: RefreshSaves(); break;
			case 14:
				var available = items.Select(Data).Where(CanMark).Select(d => d.Path).ToArray();
				if (marked.SetEquals(available)) marked.Clear();
				else marked.UnionWith(available);
				break;
			case 15:
				if (marked.Count == 0) break;
				if (confirming) DeleteMarked();
				else {
					try {
						confirmedFiles.Clear();
						foreach (string path in marked) confirmedFiles.Add(path, Stamp(path));
						confirming = true;
						scroll = 0;
						RefreshItems();
					} catch (Exception e) when (e is IOException or UnauthorizedAccessException) {
						saveStatus = MobileSettingsCatalog.Text("SavesDeleteFailed", 0);
						RefreshSaves();
					}
				}
				break;
			case 16:
				var file = Data(item);
				if (CanMark(file) && !marked.Add(file.Path)) marked.Remove(file.Path);
				break;
		}
		CancelPress();
	}

	private void DrawManagement()
	{
		string title = confirming ? MobileSettingsCatalog.Text("SavesConfirm", marked.Count)
			: picker != null ? T("SavesPicking") : saveStatus ?? (state is UICharacterSelect ? T("ManagePlayers") : T("ManageWorlds"));
		Label(title, layout.Title, 1.1f, display: true);
		if (confirming) {
			Button(T("Cancel"), layout.Back, 1.1f);
			Button(T("SavesDelete"), layout.New, 1.1f);
			return;
		}
		Button(T("Back"), Tool(0), 1f);
		Button(T("SavesImport"), Tool(1), 1f);
		Button(T("SavesRefresh"), Tool(2), 1f);
		Button(T(marked.Count != 0 && items.Select(Data).Where(CanMark).All(d => marked.Contains(d.Path))
			? "SavesClear" : "SavesAll"), Tool(3), 1f);
		Button($"{T("SavesDelete")} ({marked.Count})", Tool(4), 1f);
	}

	private void DrawMark(UIElement item, Rectangle card)
	{
		FileData file = Data(item);
		var r = layout.CardAt(card, 96, 50, 415, 26);
		Nine("Stat", r, Color.White);
		if (!details.TryGetValue(file.Path, out string text)) {
			text = Path.GetFileName(file.Path);
			try {
				if (!file.IsCloudSave && new FileInfo(file.Path) is { Exists: true } f)
					text += $"  ·  {f.Length / 1024d:N1} KB  ·  {f.LastWriteTime:g}";
			} catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
			details[file.Path] = text;
		}
		Label(text, r, .85f, true);
		if (CanMark(file)) Label(marked.Contains(file.Path) ? "[X]" : "[ ]", layout.CardAt(card, 476, 5, 40, 32), 1f);
	}
}
