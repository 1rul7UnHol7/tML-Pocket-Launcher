using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace MobileLauncher.SaveCore;

internal static class ModResources
{
    private static readonly Lazy<string> TranslationMarker = new(() =>
    {
        using var reader = new StreamReader(typeof(ModResources).Assembly.GetManifestResourceStream("SaveCore.TranslationMarker")!);
        return reader.ReadToEnd().Trim();
    });

    private static readonly string[] Suffixes = ["", "_Head", "_Body", "_Legs", "_Arms", "_Back", "_Shoes",
        "_Waist", "_Neck", "_Face", "_Shield", "_Front", "_Wings_Real", "_Wings_Actual", "_Wings", "_Wings_Texture",
        "_Wing_Real", "_Wing_Actual", "_Wing", "_Wing_Texture"];
    private static readonly StringComparer Fold = StringComparer.OrdinalIgnoreCase;
    private static readonly SemaphoreSlim Gate = new(1, 1);

    internal static JsonObject Read(string data, string cacheDir, string[] keys, string language, CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        var rows = new JsonObject();
        var response = new JsonObject { ["schemaVersion"] = 1, ["items"] = rows };
        var requested = new Dictionary<string, List<string>>(Fold);
        foreach (var key in keys.Take(384).Distinct(Fold)) {
            if (key is not {Length: >= 3 and <= 257}) continue;
            int slash = key.IndexOf('/');
            if (slash <= 0 || !ModArchive.Identifier(key[..slash]) || !ModArchive.Identifier(key[(slash + 1)..])) continue;
            if (!requested.TryGetValue(key[..slash], out var group)) requested[key[..slash]] = group = [];
            group.Add(key);
        }
        if (requested.Count == 0) return response;
        Gate.Wait(ct);
        try {
            string root = Path.Combine(data, "Mods");
            if (!DirectoryOk(data) || !DirectoryOk(root)) return response;
            string config = Path.Combine(root, "enabled.json");
            byte[] initial = Enabled(config);
            var ids = JsonSerializer.Deserialize<string[]>(initial);
            if (ids is not { Length: > 0 and <= 4096 }) return response;
            var enabled = ids.Where(id => id != null && ModArchive.Identifier(id)).Distinct(Fold).ToArray();
            var needed = enabled.Where(requested.ContainsKey).ToHashSet(Fold);
            if (needed.Count == 0) return response;
            var files = Discover(root, enabled.ToHashSet(Fold), ct);
            var local = new ModLocalization(language, needed.SelectMany(id => requested[id]));
            var budget = new ModArchive.Budget();
            string? cache = CacheDirectory(cacheDir);
            // Target archives first, followed by enabled translation packs in stable enable-list order.
            foreach (var id in enabled.OrderByDescending(needed.Contains).ThenByDescending(TranslationCandidate)) {
                ct.ThrowIfCancellationRequested();
                if (!files.TryGetValue(id, out var file) || file == null) continue;
                bool target = needed.Contains(id);
                if (!target && (budget.TextBytes <= 0 || budget.TextFiles <= 0)) break;
                try {
                    using var pack = new ModArchive(file);
                    if (!Fold.Equals(pack.Id, id)) continue;
                    HashSet<string>? leaves = null;
                    if (target) {
                        leaves = new HashSet<string>(Fold);
                        foreach (string key in requested[id])
                            foreach (string suffix in Suffixes) leaves.Add(key[(id.Length + 1)..] + suffix);
                    }
                    pack.Index(leaves, budget, ct);
                    if (target) {
                        foreach (var key in requested[id]) {
                            ct.ThrowIfCancellationRequested();
                            var images = new JsonObject();
                            var row = new JsonObject { ["images"] = images };
                            foreach (string suffix in Suffixes) {
                                string leaf = key[(id.Length + 1)..] + suffix;
                                string slot = suffix.Length == 0 ? "icon" : suffix;
                                if (pack.Ambiguous(leaf)) { images[slot] = "ambiguous"; continue; }
                                if (cache == null || pack.Image(leaf) is not { } entry) continue;
                                int charge = Math.Max(entry.Size, entry.Packed);
                                if (charge > budget.ImageBytes) continue;
                                budget.ImageBytes -= charge;
                                try {
                                    var bytes = pack.Read(entry, ct);
                                    images[slot] = Publish(cache, bytes, Path.GetExtension(entry.Path).ToLowerInvariant());
                                } catch (Exception ex) when (ModArchive.BadFile(ex)) { /* Missing images do not hide text. */ }
                            }
                            rows[key] = row;
                        }
                    }
                    local.Collect(pack, budget, ct);
                    if (!pack.Stable) { rows.Clear(); return response; }
                } catch (Exception ex) when (ModArchive.BadFile(ex)) { /* Damaged or unsupported archive. */ }
            }
            foreach (var (key, row) in rows) {
                foreach (var field in new[] { "name", "tip", "bonus", "prefix" })
                    if (local.Get(key, field) is { } value) row![field] = value;
            }
            ct.ThrowIfCancellationRequested();
            if (!initial.AsSpan().SequenceEqual(Enabled(config))) rows.Clear();
        } catch (Exception ex) when (ModArchive.BadFile(ex) || ex is JsonException) { rows.Clear(); }
        finally { Gate.Release(); }
        return response;
    }

    private static bool TranslationCandidate(string id)
    {
        string name = id.ToLowerInvariant();
        return name.Contains("chinese") || name.Contains("translat") || name.Contains("localiz") ||
            name.Contains("zhcn") || name.Contains("zhhans") || name.Contains(TranslationMarker.Value, StringComparison.Ordinal) || name.EndsWith("cn", StringComparison.Ordinal);
    }

    private static byte[] Enabled(string path)
    {
        using var file = ModArchive.Open(path);
        if (file.Length is < 2 or > 262144) throw new InvalidDataException();
        var bytes = new byte[(int)file.Length];
        file.ReadExactly(bytes);
        return bytes;
    }

    private static Dictionary<string, string?> Discover(string root, HashSet<string> enabled, CancellationToken ct)
    {
        var matches = new Dictionary<string, string?>(Fold);
        foreach (var file in Directory.EnumerateFiles(root).Where(p => p.EndsWith(".tmod", StringComparison.OrdinalIgnoreCase)).Take(4096)) {
            ct.ThrowIfCancellationRequested();
            try {
                using var pack = new ModArchive(file);
                if (!enabled.Contains(pack.Id)) continue;
                // Renamed archives work. Duplicate IDs must not accidentally mix two versions.
                if (!matches.TryAdd(pack.Id, file)) matches[pack.Id] = null;
            } catch (Exception ex) when (ModArchive.BadFile(ex)) { }
        }
        return matches;
    }

    private static bool DirectoryOk(string path) => Directory.Exists(path) &&
        (File.GetAttributes(path) & FileAttributes.ReparsePoint) == 0;

    private static string? CacheDirectory(string cacheDir)
    {
        try {
            Directory.CreateDirectory(cacheDir);
            if (!DirectoryOk(cacheDir)) return null;
            var directory = Directory.CreateDirectory(Path.Combine(cacheDir, "mod-images"));
            if (!DirectoryOk(directory.FullName)) return null;
            long bytes = 0;
            int count = 0;
            foreach (var f in directory.EnumerateFiles().Take(8192).Where(f => f.LinkTarget == null)
                .OrderByDescending(f => f.LastWriteTimeUtc)) {
                var stem = Path.GetFileNameWithoutExtension(f.Name);
                if (stem.Length != 64 || !stem.All(char.IsAsciiHexDigit) || f.Extension is not (".rawimg" or ".png" or ".webp")) continue;
                bytes += f.Length;
                if (bytes > 48L << 20 || ++count > 4096) f.Delete();
            }
            return directory.FullName;
        } catch (Exception ex) when (ModArchive.BadFile(ex)) { return null; }
    }

    // File names derive only from the actual uncompressed bytes and a whitelisted type.
    private static string Publish(string cache, byte[] bytes, string ext)
    {
        if (ext == ".rawimg") {
            if (bytes.Length < 12 || BinaryPrimitives.ReadInt32LittleEndian(bytes) != 1) throw new InvalidDataException();
            int w = BinaryPrimitives.ReadInt32LittleEndian(bytes.AsSpan(4)), h = BinaryPrimitives.ReadInt32LittleEndian(bytes.AsSpan(8));
            if (w is < 1 or > 1024 || h is < 1 or > 4096 || 12 + 4 * w * h != bytes.Length) throw new InvalidDataException();
        } else if (ext == ".png") {
            if (bytes.Length < 24 || BinaryPrimitives.ReadUInt64BigEndian(bytes) != 0x89504e470d0a1a0aUL ||
                !bytes.AsSpan(12, 4).SequenceEqual("IHDR"u8)) throw new InvalidDataException();
            int w = BinaryPrimitives.ReadInt32BigEndian(bytes.AsSpan(16)), h = BinaryPrimitives.ReadInt32BigEndian(bytes.AsSpan(20));
            if (w is < 1 or > 1024 || h is < 1 or > 4096 || w * h > 1048576) throw new InvalidDataException();
        } else if (ext != ".webp" || bytes.Length < 16 || !bytes.AsSpan(0, 4).SequenceEqual("RIFF"u8) ||
            !bytes.AsSpan(8, 4).SequenceEqual("WEBP"u8)) throw new InvalidDataException();
        string key = Convert.ToHexStringLower(SHA256.HashData(bytes)) + ext;
        string path = Path.Combine(cache, key);
        var current = new FileInfo(path);
        if (current.LinkTarget != null) throw new InvalidDataException();
        if (current.Exists && current.Length == bytes.Length) {
            using var input = ModArchive.Open(path);
            if (Convert.ToHexStringLower(SHA256.HashData(input)) + ext == key) return key;
        }
        string temp = Path.Combine(cache, Guid.NewGuid().ToString("N") + ".tmp");
        var file = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None);
        try {
            using (file) file.Write(bytes);
            File.Move(temp, path, true);
        } finally { File.Delete(temp); }
        return key;
    }
}
