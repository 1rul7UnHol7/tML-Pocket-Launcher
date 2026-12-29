using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace MobileLauncher.Saves;

public static partial class Library
{
    private static bool SafeName(string name) => !string.IsNullOrWhiteSpace(name) && !name.StartsWith('.') &&
        !name.EndsWith(' ') && !name.EndsWith('.') && !name.Any(char.IsControl) &&
        name.IndexOfAny("/\\:<>\"|?*".ToCharArray()) < 0 && Encoding.UTF8.GetByteCount(name) <= 255;

    private static void NoLink(string path)
    {
        if (new FileInfo(path).LinkTarget != null || new DirectoryInfo(path).LinkTarget != null)
            throw new IOException("The save folder or file contains a link.");
    }

    private static string Stamp(string path)
    {
        var info = new FileInfo(path);
        return $"{info.Length}:{info.LastWriteTimeUtc.Ticks}";
    }

    // Only a missing file means there are no favorites. Unreadable metadata must not
    // authorize deletion, accept a migration or get overwritten with an empty table.
    private static JsonObject? ReadFavorites(string path)
    {
        try
        {
            var options = new JsonDocumentOptions { AllowDuplicateProperties = false };
            if (JsonNode.Parse(File.ReadAllText(path), documentOptions: options) is not JsonObject favorites)
                return null;
            foreach (var group in new[] { "Player", "World" })
            {
                if (!favorites.TryGetPropertyValue(group, out var node)) continue;
                if (node is not JsonObject flags ||
                    flags.Any(pair => pair.Value is not JsonValue value || !value.TryGetValue<bool>(out _)))
                    return null;
            }
            return favorites;
        }
        catch (FileNotFoundException) { return new JsonObject(); }
        catch (DirectoryNotFoundException) { return new JsonObject(); }
        catch (Exception ex) when (ex is JsonException or IOException or UnauthorizedAccessException)
        {
            return null;
        }
    }

    private static JsonObject Execute(JsonObject request, string root)
    {
        bool player = request["player"]!.GetValue<bool>();
        string folder = player ? "Players" : "Worlds", group = player ? "Player" : "World";
        string ext = player ? ".plr" : ".wld", companion = ".t" + ext[1..];
        string dir = Path.Combine(root, folder);
        NoLink(root);
        NoLink(dir);
        var stars = Path.Combine(root, "favorites.json");
        NoLink(stars);
        var action = request["action"]!.GetValue<string>();
        var favorites = action == "details" ? null : ReadFavorites(stars);
        var flags = favorites?[group]?.AsObject() ?? new JsonObject();
        bool Starred(string file) => flags[file]?.GetValue<bool>() == true;
        string Checked(JsonNode? entry)
        {
            var file = entry!["file"]!.GetValue<string>();
            if (!SafeName(file) || !file.EndsWith(ext, StringComparison.OrdinalIgnoreCase)) throw new InvalidDataException();
            var path = Path.Combine(dir, file);
            NoLink(path);
            NoLink(Path.ChangeExtension(path, companion));
            if (Stamp(path) != entry["stamp"]!.GetValue<string>()) throw new IOException("Save modified. Refresh and try again.");
            return path;
        }
        var migrated = new JsonArray();
        if (favorites != null && action == "list" && request["legacyStars"] is JsonArray legacy)
        {
            foreach (string path in legacy.Select(n => n!.ToString()))
            {
                var file = Path.GetFileName(path);
                if (Path.GetDirectoryName(path) != dir || !SafeName(file) ||
                    !file.EndsWith(ext, StringComparison.OrdinalIgnoreCase) || !File.Exists(path)) continue;
                NoLink(path);
                flags[file] = true;
                migrated.Add(path);
            }
            if (migrated.Count > 0)
            {
                if (favorites[group] == null) favorites[group] = flags;
                AtomicWrite(stars, Encoding.UTF8.GetBytes(favorites.ToJsonString()));
            }
        }
        var artwork = player && request["artStage"] != null ? new ModArtwork(root, request["artStage"]!.ToString()) : null;
        // Captures share one mod set for this request. A later request must see mod changes.
        var modStamp = player ? new Lazy<string>(() => ModStamp(root)) : null;
        if (action == "details")
        {
            var path = Checked(request["entry"]);
            var detail = Inspect(path, player, true, modStamp, artwork, request["bank"]?.GetValue<int>() ?? -1);
            if (!player) MapPreview(path, detail, request["stage"]!.GetValue<string>());
            return detail;
        }
        if (favorites == null && action is "favorite" or "delete" or "rename")
            throw new IOException("Cannot read favorites.json. Saves are read-only. Repair the file and refresh.");
        if (action == "favorite")
        {
            string file = Path.GetFileName(Checked(request["entry"]));
            if (favorites![group] == null) favorites[group] = flags;
            flags[file] = !Starred(file);
            AtomicWrite(stars, Encoding.UTF8.GetBytes(favorites.ToJsonString()));
        }
        else if (action == "rename")
        {
            string name = request["name"]!.GetValue<string>().Trim();
            if (!SafeName(name) || name.Length > (player ? 20 : 40)) throw new ArgumentException("Invalid save name or name too long.");
            var path = Checked(request["entry"]);
            if (Inspect(path, player, false)["name"]!.ToString() != name)
            {
                var bytes = player ? PlayerBytes(path, name) : RenameWorld(path, name);
                AtomicWrite(path, bytes, temp => {
                    if (Inspect(temp, player, false)["name"]!.ToString() != name) throw new InvalidDataException("Rename verification failed.");
                    Checked(request["entry"]);
                });
            }
        }
        else if (action == "delete")
        {
            var paths = new List<string>();
            foreach (var entry in request["entries"]!.AsArray())
            {
                var path = Checked(entry);
                if (Starred(Path.GetFileName(path))) throw new IOException("Remove the save from favorites before deleting it.");
                string stem = Path.GetFileNameWithoutExtension(path);
                foreach (var file in Directory.EnumerateFiles(dir))
                    if (Suffixes(ext, companion).Any(s => Path.GetFileName(file).Equals(stem + s, StringComparison.Ordinal)))
                        paths.Add(file);
                var maps = Path.Combine(dir, stem);
                if (player && SafeName(stem) && Directory.Exists(maps))
                {
                    NoLink(maps);
                    paths.AddRange(Directory.EnumerateFiles(maps).Where(p => Suffixes(".map", ".tmap")
                        .Any(s => p.EndsWith(s, StringComparison.OrdinalIgnoreCase))));
                }
                if (!paths.Contains(path)) paths.Add(path);
            }
            Transact(root, paths.Distinct().Select(p => (p, p)).ToList(), false);
        }
        else if (action == "import")
        {
            var stage = request["stage"]!.GetValue<string>();
            var files = ImportFiles(stage, ext, companion, player);
            var main = files.Where(p => p.EndsWith(ext, StringComparison.OrdinalIgnoreCase)).ToArray();
            if (main.Length == 0) throw new IOException($"Select a {ext} save and its companion files.");
            Directory.CreateDirectory(dir);
            var plan = new List<(string, string)>();
            var taken = Directory.GetFileSystemEntries(dir).Select(p => Path.GetFileName(p).Normalize())
                .ToHashSet(StringComparer.OrdinalIgnoreCase);
            foreach (var source in files.OrderBy(p => main.Contains(p)))
            {
                NoLink(source);
                var file = Path.GetFileName(source);
                if (!SafeName(file)) throw new InvalidDataException();
                var suffix = Suffixes(ext, companion).FirstOrDefault(s => file.EndsWith(s, StringComparison.OrdinalIgnoreCase));
                string target;
                if (suffix != null)
                {
                    var stem = main.Select(Path.GetFileNameWithoutExtension).SingleOrDefault(n =>
                        string.Equals(n, file[..^suffix.Length], StringComparison.OrdinalIgnoreCase));
                    if (stem == null || !SafeName(stem)) throw new IOException("Missing primary save for a companion file.");
                    target = Path.Combine(dir, stem + suffix);
                }
                else if (player && Suffixes(".map", ".tmap").Any(s => file.EndsWith(s, StringComparison.OrdinalIgnoreCase)))
                {
                    var parent = Path.GetFileName(Path.GetDirectoryName(source));
                    var owner = main.Select(Path.GetFileNameWithoutExtension)
                        .SingleOrDefault(n => string.Equals(n, parent, StringComparison.OrdinalIgnoreCase));
                    if (owner == null && main.Length == 1 && Path.GetDirectoryName(source) == stage)
                        owner = Path.GetFileNameWithoutExtension(main[0]);
                    if (owner == null) throw new IOException("Missing player save for the map.");
                    if (!SafeName(owner)) throw new InvalidDataException();
                    var maps = Path.Combine(dir, owner);
                    NoLink(maps);
                    if (Directory.Exists(maps)) throw new IOException("Player map folder already exists.");
                    target = Path.Combine(maps, file);
                }
                else throw new IOException("Select saves of one type and their companion files.");
                if (!taken.Add(Path.GetRelativePath(dir, target).Normalize())) throw new IOException("A save with this name already exists. Nothing was overwritten.");
                if (main.Contains(source)) Inspect(source, player, false);
                plan.Add((source, target));
            }
            Transact(root, plan, true);
        }
        else if (action != "list") throw new ArgumentException("Unknown save operation.");

        var entries = new JsonArray();
        var summaries = new Dictionary<string, PlayerSummary>();
        if (Directory.Exists(dir))
        foreach (var path in Directory.EnumerateFiles(dir).Where(p => p.EndsWith(ext, StringComparison.OrdinalIgnoreCase))
                     .OrderByDescending(p => Starred(Path.GetFileName(p))).ThenByDescending(File.GetLastWriteTimeUtc))
        {
            var file = Path.GetFileName(path);
            if (!SafeName(file) || !SafeName(Path.GetFileNameWithoutExtension(file))) continue;
            NoLink(path);
            NoLink(Path.ChangeExtension(path, companion));
            JsonObject entry;
            try
            {
                entry = player ? PlayerListEntry(path, modStamp!, artwork, summaries) : Inspect(path, false, false);
            }
            catch (Exception ex)
            {
                var cause = ex.GetBaseException();
                entry = new JsonObject { ["name"] = Path.GetFileNameWithoutExtension(file), ["unreadable"] = true,
                    ["failure"] = cause.GetType().Name };
            }
            entry["file"] = file;
            entry["stamp"] = Stamp(path);
            entry["favorite"] = Starred(file);
            entry["size"] = new FileInfo(path).Length;
            entry["modified"] = new DateTimeOffset(File.GetLastWriteTimeUtc(path)).ToUnixTimeMilliseconds();
            entries.Add(entry);
        }
        if (player) previousSummaries = summaries;
        var result = new JsonObject { ["entries"] = entries };
        if (favorites == null) result["favoritesUnavailable"] = true;
        if (migrated.Count > 0) result["migratedStars"] = migrated;
        if (player)
        {
            var names = new JsonArray();
            foreach (int id in new[] { 87, 346, 4131, 3813 })
                names.Add(ItemText("ItemName." + Terraria.ID.ItemID.Search.GetName(id)));
            result["containers"] = names;
        }
        return result;
    }

    private static IEnumerable<string> Suffixes(string first, string second) =>
        from ext in new[] { first, second } from suffix in new[] { "", ".bak", ".bak2" } select ext + suffix;

    private static void AtomicWrite(string path, byte[] bytes, Action<string>? check = null)
    {
        var temp = Path.Combine(Path.GetDirectoryName(path)!, $".{Guid.NewGuid():N}{Path.GetExtension(path)}");
        try
        {
            File.WriteAllBytes(temp, bytes);
            check?.Invoke(temp);
            File.Move(temp, path, true);
        }
        finally { File.Delete(temp); }
    }

    // LegacySaveRecovery reads this journal under the shared instance lock. Publish the
    // plan before creating character map folders. Renaming the transaction commits the batch.
    private static void Transact(string root, List<(string source, string target)> plan, bool import)
    {
        if (plan.Count is < 1 or > 100000) throw new InvalidDataException();
        string stage = Path.Combine(root, ".individual-save-transaction");
        string done = Path.Combine(root, ".individual-save-complete");
        if (Directory.Exists(stage) || Directory.Exists(done)) throw new IOException("Refresh saves and try again.");
        Directory.CreateDirectory(stage);
        string Slot(int i) => Path.Combine(stage, i.ToString());
        for (int i = 0; i < plan.Count; i++)
        {
            var (source, target) = plan[i];
            NoLink(source);
            NoLink(target);
            if (!SafeName(Path.GetFileName(target))) throw new InvalidDataException();
            if (import) File.Copy(source, Slot(i));
        }
        File.WriteAllLines(Path.Combine(stage, "pending"), new[] { import ? "import" : "delete" }
            .Concat(plan.Select(p => Path.GetRelativePath(root, p.target))));
        File.Move(Path.Combine(stage, "pending"), Path.Combine(stage, "plan"));
        for (int i = 0; i < plan.Count; i++)
        {
            if (import)
            {
                var parent = Path.GetDirectoryName(plan[i].target)!;
                NoLink(parent);
                Directory.CreateDirectory(parent);
                File.Move(Slot(i), plan[i].target);
            }
            else File.Move(plan[i].source, Slot(i));
        }
        Directory.Move(stage, done);
        try { Directory.Delete(done, true); } catch (IOException) { /* recovered on next access */ }
    }
}
