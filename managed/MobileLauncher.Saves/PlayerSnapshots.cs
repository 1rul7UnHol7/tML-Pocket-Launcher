using System.Security.Cryptography;
using System.Text.Json.Nodes;
using System.Text;

namespace MobileLauncher.Saves;

public static partial class Library
{
    private static string Hash(string path, long limit)
    {
        if ((File.GetAttributes(path) & FileAttributes.ReparsePoint) != 0) throw new IOException("Invalid player file");
        using var file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete);
        if (file.Length <= 0 || file.Length > limit) throw new InvalidDataException("Unsupported player file size");
        return Convert.ToHexStringLower(SHA256.HashData(file));
    }

    private static long Modified(string path) => new DateTimeOffset(File.GetLastWriteTimeUtc(path)).ToUnixTimeMilliseconds();

    private static string ModStamp(string instanceRoot)
    {
        var root = Path.Combine(instanceRoot, "Mods");
        var enabled = Path.Combine(root, "enabled.json");
        var rows = new List<string>();
        if (Directory.Exists(root)) {
            if ((File.GetAttributes(root) & FileAttributes.ReparsePoint) != 0) throw new IOException("Invalid mod directory");
            foreach (var file in Directory.EnumerateFiles(root)) {
                if (!file.EndsWith(".tmod", StringComparison.OrdinalIgnoreCase)) continue;
                if (rows.Count >= 4096 || (File.GetAttributes(file) & FileAttributes.ReparsePoint) != 0)
                    throw new IOException("Invalid mod metadata");
                using var input = File.OpenRead(file);
                byte[] header = new byte[(int)Math.Min(input.Length, 128)];
                input.ReadExactly(header);
                var hash = Convert.ToHexStringLower(SHA256.HashData(header));
                rows.Add(FormattableString.Invariant($"{Path.GetFileName(file)}\0{input.Length}\0{Modified(file)}\0{hash}\n"));
            }
        }
        rows.Sort(StringComparer.Ordinal);
        string key = (File.Exists(enabled) ? Hash(enabled, 262144) : "") + "\n" + string.Concat(rows);
        return Convert.ToHexStringLower(SHA256.HashData(System.Text.Encoding.UTF8.GetBytes(key)));
    }

    // Captures store GameCulture.Name (e.g. zh-Hans), while embedded item resources use zh_Hans.
    private static bool MatchesItemLanguage(string? language) =>
        !string.IsNullOrEmpty(language) &&
        string.Equals(language.Replace('-', '_'), loadedCulture, StringComparison.OrdinalIgnoreCase);

    // Old game-generated equipment and tooltip indexes are usable without loading mod assemblies.
    private static void ReadCatalog(string path, JsonObject card, JsonArray groups, Lazy<string> modStamp)
    {
        string dir = Path.Combine(Path.GetDirectoryName(Path.GetDirectoryName(path))!, ".player-previews");
        if (!Directory.Exists(dir)) return;
        try
        {
            NoLink(dir);
            var items = groups.OfType<JsonArray>().SelectMany(g => g.OfType<JsonObject>())
                .ToLookup(v => v["mod"] == null ? $"Terraria/{v["id"]}" : $"{v["mod"]}/{v["name"]}",
                    StringComparer.OrdinalIgnoreCase);
            foreach (bool equipment in new[] { true, false })
            {
                string file = Path.Combine(dir, equipment ? "equipment.tsv" : "item-text.tsv");
                if (!File.Exists(file)) continue;
                NoLink(file);
                if (new FileInfo(file).Length > (equipment ? 4 : 32) * 1024 * 1024) continue;
                using var reader = File.OpenText(file);
                var header = reader.ReadLine()?.Split('\t');
                if (header == null || header.Length < 2 || header[0] != "v1" || header[1] != modStamp.Value) continue;
                if (equipment) card["catalog"] = true;
                bool localized = header.Length >= 3 && MatchesItemLanguage(header[2]);
                for (int i = 0; i < 60000 && reader.ReadLine() is { } line; i++)
                {
                    if (line.Length > 32768) continue;
                    var fields = line.Split('\t', 4);
                    if (fields.Length != 4 || !int.TryParse(fields[1], out int value)) continue;
                    foreach (var item in items[fields[0]])
                    {
                        if (equipment)
                        {
                            if (fields[3].Length > 0) item["wing"] = true;
                            if (value is > 1 and <= 4096) item["frames"] = value;
                        }
                        else
                        {
                            item["defense"] = value;
                            if (!localized) continue;
                            string Decode(string field) => Encoding.UTF8.GetString(Convert.FromBase64String(field));
                            string name = Decode(fields[2]), tip = Decode(fields[3]);
                            if (name.Length is > 0 and <= 256) item["name"] = name;
                            if (tip.Length is > 0 and <= 4096) { item["tip"] = tip; item["pending"] = false; }
                        }
                    }
                }
            }
        }
        catch (Exception) { /* Optional preview data cannot invalidate the save. */ }
    }

    // Only consume existing captures. Loading a preview never starts a game or writes a save.
    private static void MergeSnapshot(string path, JsonObject card, JsonArray? groups, Lazy<string> modStamp,
        PlayerRevision? current = null)
    {
        try
        {
            string cache = Path.Combine(Path.GetDirectoryName(Path.GetDirectoryName(path))!, ".player-previews");
            string folder = Path.Combine(cache, Path.GetFileName(path));
            string file = Path.Combine(folder, "snapshot.json");
            if (!File.Exists(file)) return;
            NoLink(cache);
            NoLink(folder);
            NoLink(file);
            if (new FileInfo(file).Length is <= 0 or > 2097152) return;
            var snap = JsonNode.Parse(File.ReadAllBytes(file))!.AsObject();
            string companion = Path.ChangeExtension(path, ".tplr");
            // List requests already hashed both files for this row during this request.
            if (snap["plrHash"]?.ToString() != (current?.Primary ?? Hash(path, 16L << 20)) ||
                snap["tplrHash"]?.ToString() != (current?.Sidecar ?? (File.Exists(companion) ? Hash(companion, 64L << 20) : "")) ||
                snap["modsHash"]?.ToString() != modStamp.Value || snap["items"] is not JsonArray { Count: <= 320 } items) return;
            string? Image(JsonNode? value)
            {
                string name = value?.ToString() ?? "";
                if (!SafeName(name) || !name.EndsWith(".png", StringComparison.OrdinalIgnoreCase)) return null;
                string image = Path.Combine(folder, name);
                NoLink(image);
                return File.Exists(image) && new FileInfo(image).Length is > 0 and <= 4194304 ? image : null;
            }
            card["snapshot"] = true;
            if (snap["poseVersion"]?.GetValue<int>() >= 2 &&
                (snap["visibleWing"]?.GetValue<int>() > 0 || card["wings"]!.GetValue<int>() <= 0))
                card["portrait"] = Image(snap["portrait"]);
            card["drawnWing"] = snap["visibleWing"]?.GetValue<int>() > 0;
            if (groups == null) return;
            bool localized = MatchesItemLanguage(snap["language"]?.ToString());
            string[] fields = localized
                ? ["name", "tip", "mod", "id", "defense", "wing", "hidden", "prefix", "stack"]
                : ["id", "defense", "wing", "hidden", "prefix", "stack"];
            int[] banks = [0, 5, 6, 8, 7, 1, 2, 3, 4];
            foreach (var item in items.OfType<JsonObject>())
            {
                int bank = item["bank"]!.GetValue<int>(), slot = item["slot"]!.GetValue<int>();
                if (bank < 0 || bank >= banks.Length || slot < 0 ||
                    slot >= (bank switch { 0 => 58, < 5 => 40, 5 => 20, 6 => 10, _ => 5 }) ||
                    item["stack"]!.GetValue<int>() <= 0) continue;
                var group = groups[banks[bank]]!.AsArray();
                var target = group.OfType<JsonObject>().FirstOrDefault(v => v["slot"]!.GetValue<int>() == slot);
                if (target == null)
                {
                    // A capture-only item has no fresh localized name to fall back to.
                    target = new JsonObject { ["slot"] = slot };
                    if (!localized)
                    {
                        target["name"] = $"#{item["id"]}";
                        target["pending"] = true;
                    }
                    group.Add(target);
                }
                foreach (string key in fields)
                    if (item[key] is { } field && field.ToString().Length > 0) target[key] = field.DeepClone();
                if (Image(item["icon"]) is { } icon)
                {
                    target["image"] = icon;
                    target["frames"] = 1; // A captured icon has already been cropped from its sheet.
                }
                if (!localized) continue;
                if (item["tip"]?.ToString().Length > 0) target["pending"] = false;
                if (bank == 5 && slot < 3) target["bonus"] = snap["setBonus"]?.ToString();
            }
        }
        catch (Exception) { /* An invalid or stale preview must not hide a valid player. */ }
    }
}
