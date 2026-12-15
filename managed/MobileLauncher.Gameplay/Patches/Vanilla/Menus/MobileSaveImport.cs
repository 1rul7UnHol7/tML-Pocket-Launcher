using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using Terraria;
using Terraria.IO;

namespace MobileJoystick;

// Only the Android document picker runs off-thread. Loading a player runs mod hooks.
internal sealed class MobileSaveImport : IDisposable
{
	[DllImport("main", EntryPoint = "tml_pocket_bridge_pick_documents")]
	private static extern int PickDocuments([MarshalAs(UnmanagedType.LPUTF8Str)] string directory, int limitMiB);

	private readonly bool players;
	private readonly string directory;
	private readonly string stage;
	private readonly record struct Entry(string Source, string Target, bool Primary);

	internal MobileSaveImport(bool players)
	{
		this.players = players;
		directory = Path.GetFullPath(players ? Main.PlayerPath : Main.WorldPath);
		Directory.CreateDirectory(directory);
		stage = Path.Combine(directory, ".import-" + Guid.NewGuid().ToString("N"));
		Directory.CreateDirectory(stage);
	}

	internal int Pick() => PickDocuments(stage, 512);

	internal int Commit()
	{
		if (directory != Path.GetFullPath(players ? Main.PlayerPath : Main.WorldPath))
			throw new InvalidOperationException();
		string primary = players ? ".plr" : ".wld";
		string companion = players ? ".tplr" : ".twld";
		var inputs = Directory.GetFiles(stage);
		var owners = inputs.Where(path => path.EndsWith(primary, StringComparison.OrdinalIgnoreCase))
			.Select(Path.GetFileNameWithoutExtension).ToDictionary(n => n.Normalize(), n => n, StringComparer.OrdinalIgnoreCase);
		if (owners.Count == 0) throw new InvalidDataException();
		var suffixes = new[] { primary, companion, primary + ".bak", companion + ".bak", primary + ".bak2", companion + ".bak2" };
		string Suffix(string name) => suffixes.FirstOrDefault(s => name.EndsWith(s, StringComparison.OrdinalIgnoreCase));
		foreach (string path in Directory.EnumerateFileSystemEntries(directory)) {
			string name = Path.GetFileName(path);
			string suffix = Suffix(name);
			if ((suffix != null && owners.ContainsKey(name[..^suffix.Length].Normalize())) ||
				(players && owners.ContainsKey(name.Normalize()))) throw new IOException("Name conflict");
		}

		var plan = new List<Entry>();
		var targets = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
		foreach (string source in inputs) {
			string name = Path.GetFileName(source);
			if (name.StartsWith('.') || name.Any(char.IsControl) || name.IndexOfAny("/\\:<>\"|?*".ToCharArray()) >= 0 ||
				new FileInfo(source).Length == 0) throw new InvalidDataException();
			string suffix = Suffix(name);
			string target;
			if (suffix != null && owners.TryGetValue(name[..^suffix.Length].Normalize(), out var owner)) {
				if (string.IsNullOrWhiteSpace(owner) || owner.EndsWith('.') || owner.EndsWith(' ')) throw new InvalidDataException();
				target = Path.Combine(directory, owner + suffix);
			} else if (players && owners.Count == 1 && IsMap(name)) {
				target = Path.Combine(directory, owners.Values.Single(), name);
			} else throw new InvalidDataException();
			if (!targets.Add(target.Normalize())) throw new InvalidDataException();
			plan.Add(new(source, target, suffix == primary));
		}

		// Canonical extensions and matching stems let tML find the staged mod data on Android.
		string check = Directory.CreateDirectory(Path.Combine(stage, ".check")).FullName;
		for (int i = 0; i < plan.Count; i++) {
			var entry = plan[i];
			if (Path.GetDirectoryName(entry.Target) != directory) continue;
			string path = Path.Combine(check, Path.GetFileName(entry.Target));
			File.Move(entry.Source, path);
			plan[i] = entry with { Source = path };
		}
		foreach (var entry in plan.Where(e => e.Primary)) {
			if (players) {
				var data = Player.LoadPlayer(entry.Source, false);
				if (data?.Player == null || data.Player.loadStatus != 0 || data.customDataFail != null) throw new InvalidDataException();
			} else if (WorldFile.GetAllMetadata(entry.Source, false)?.IsValid != true) throw new InvalidDataException();
		}

		var moved = new Stack<string>();
		var created = new HashSet<string>();
		try {
			// Publish main files last. Never replace an existing save.
			foreach (var entry in plan.OrderBy(e => e.Primary)) {
				string parent = Path.GetDirectoryName(entry.Target);
				if (parent != directory && created.Add(parent)) {
					if (Directory.Exists(parent)) { created.Remove(parent); throw new IOException("Name conflict"); }
					Directory.CreateDirectory(parent);
				}
				File.Move(entry.Source, entry.Target);
				moved.Push(entry.Target);
			}
		} catch {
			foreach (string path in moved) File.Delete(path);
			foreach (string parent in created) if (Directory.Exists(parent)) Directory.Delete(parent);
			throw;
		}
		return owners.Count;
	}

	private static bool IsMap(string name)
	{
		if (name.EndsWith(".bak", StringComparison.OrdinalIgnoreCase) || name.EndsWith(".bak2", StringComparison.OrdinalIgnoreCase))
			name = Path.GetFileNameWithoutExtension(name);
		return name.EndsWith(".map", StringComparison.OrdinalIgnoreCase) || name.EndsWith(".tmap", StringComparison.OrdinalIgnoreCase);
	}

	public void Dispose()
	{
		try { Directory.Delete(stage, true); }
		catch (Exception e) { MobileControlsSession.Logger.Warn($"Could not clean import staging directory: {e.Message}"); }
	}
}
