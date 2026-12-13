using System;
using System.Buffers.Binary;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

// Only detached strings, pixels and local file paths cross to the writer. No FNA objects,
// players or mod hooks are ever used off the game thread by the preview pipeline.
internal static class PlayerPreviewStorage
{
    internal sealed record Slot(int bank, int slot, int id, int stack, int prefix,
        string name, string mod, string tip, string icon, bool wing = false, bool hidden = false, int defense = 0);
    internal sealed record ItemText(string Key, int Defense, string Name, string Tip);
    internal sealed record Snapshot(string name, int hp, int mp, int difficulty, long playTime,
        long modified, long tplrModified, string plrHash, string tplrHash, string portrait,
        List<Slot> items, Dictionary<string, string> icons, Dictionary<string, string> labels,
        string modsHash = "", int poseVersion = 3, int visibleWing = 0, string setBonus = "", string language = "");
    internal sealed record Picture(int Width, int Height, Color[] Pixels);
    internal sealed record Stamp(long Modified, long TplrModified, string PlrHash, string TplrHash);

    private static string Hash(string path, long limit)
    {
        if ((File.GetAttributes(path) & FileAttributes.ReparsePoint) != 0) throw new IOException("Invalid player file");
        using var file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete);
        if (file.Length <= 0 || file.Length > limit) throw new InvalidDataException("Unsupported player file size");
        return Convert.ToHexStringLower(SHA256.HashData(file));
    }

    private static long Modified(string path) => new DateTimeOffset(File.GetLastWriteTimeUtc(path)).ToUnixTimeMilliseconds();

    internal static Stamp ReadStamp(string path)
    {
        var companion = Path.ChangeExtension(path, ".tplr");
        bool hasCompanion = File.Exists(companion);
        return new Stamp(Modified(path), hasCompanion ? Modified(companion) : 0,
            Hash(path, 16L << 20), hasCompanion ? Hash(companion, 64L << 20) : "");
    }

    // Same wire format as PlayerModStamp.kt. Hash the enabled list and the small
    // identifying headers, not the full texture packs. Called on the snapshot worker.
    internal static string ModStamp(string playerPath)
    {
        var root = Path.Combine(Path.GetDirectoryName(Path.GetDirectoryName(playerPath)), "Mods");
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

    private static string DirectoryFor(string playerPath)
    {
        string players = Path.GetDirectoryName(Path.GetFullPath(playerPath));
        if (!string.Equals(Path.GetFileName(players), "Players", StringComparison.OrdinalIgnoreCase) ||
            !string.Equals(Path.GetExtension(playerPath), ".plr", StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("Unexpected local player path");
        var cache = Path.Combine(Path.GetDirectoryName(players), ".player-previews");
        var dir = Path.Combine(cache, Path.GetFileName(playerPath));
        foreach (string path in new[] { cache, dir }) {
            var info = Directory.CreateDirectory(path);
            if ((info.Attributes & FileAttributes.ReparsePoint) != 0) throw new IOException("Invalid preview directory");
        }
        return dir;
    }

    private static Snapshot PreserveBonus(string file, Snapshot current)
    {
        // UICharacter.Update only applies visuals. A selection-only capture of the exact
        // same save must not erase a bonus previously observed while playing.
        try {
            var info = new FileInfo(file);
            if (!info.Exists || (info.Attributes & FileAttributes.ReparsePoint) != 0 || info.Length is <= 0 or > 2097152) return current;
            using var stream = info.OpenRead();
            using var json = JsonDocument.Parse(stream, new JsonDocumentOptions { MaxDepth = 8 });
            var root = json.RootElement;
            if (root.GetProperty("plrHash").GetString() == current.plrHash &&
                root.GetProperty("tplrHash").GetString() == current.tplrHash &&
                root.GetProperty("modsHash").GetString() == current.modsHash &&
                root.GetProperty("language").GetString() == current.language &&
                root.GetProperty("setBonus").GetString() is { Length: > 0 and <= 4096 } bonus)
                return current with { setBonus = bonus };
        } catch (Exception) { /* A damaged/older preview is disposable. */ }
        return current;
    }

    internal static void Publish(string path, Stamp expected, Snapshot snapshot, Dictionary<string, Picture> pictures, bool fromSelection)
    {
        if (ReadStamp(path) != expected) return;
        string dir = DirectoryFor(path);
        string manifest = Path.Combine(dir, "snapshot.json");
        if (fromSelection && string.IsNullOrEmpty(snapshot.setBonus)) snapshot = PreserveBonus(manifest, snapshot);
        foreach (var (name, picture) in pictures) {
            if (string.IsNullOrEmpty(name) || name != Path.GetFileName(name)) throw new InvalidDataException();
            string target = Path.Combine(dir, name);
            if (File.Exists(target)) continue; // content-addressed; a previous snapshot may still refer to it
            Atomic(target, output => WriteImage(output, picture));
        }
        if (ReadStamp(path) != expected) return;
        Atomic(manifest, output => JsonSerializer.Serialize(output, snapshot));
    }

    internal static void PublishCatalog(string players, string rows, string language, List<ItemText> items)
    {
        var folder = Path.TrimEndingDirectorySeparator(Path.GetFullPath(players));
        if (!string.Equals(Path.GetFileName(folder), "Players", StringComparison.OrdinalIgnoreCase)) return;
        var hash = ModStamp(Path.Combine(folder, "catalog.plr"));
        var cache = Directory.CreateDirectory(Path.Combine(Path.GetDirectoryName(folder), ".player-previews"));
        if ((cache.Attributes & FileAttributes.ReparsePoint) != 0) throw new IOException("Invalid catalog directory");
        if (rows != null) {
            var bytes = Encoding.UTF8.GetBytes("v1\t" + hash + "\n" + rows);
            if (bytes.Length <= 4194304) Atomic(Path.Combine(cache.FullName, "equipment.tsv"), stream => stream.Write(bytes));
        }
        if (items.Count == 0 || string.IsNullOrWhiteSpace(language) || language.IndexOfAny(['\r','\n','\t']) >= 0) return;
        // v1: stable key, decimal defense, UTF-8 name and tooltip (both Base64, no wrapping).
        // Stream each row to bound peak memory even for installations with many large mods.
        Atomic(Path.Combine(cache.FullName, "item-text.tsv"), stream => {
            static string Encode(string value) => Convert.ToBase64String(Encoding.UTF8.GetBytes(value));
            stream.Write(Encoding.UTF8.GetBytes($"v1\t{hash}\t{language}\n"));
            foreach (var row in items) {
                var line = FormattableString.Invariant($"{row.Key}\t{row.Defense}\t{Encode(row.Name)}\t{Encode(row.Tip)}\n");
                var bytes = Encoding.UTF8.GetBytes(line);
                if (stream.Position + bytes.Length > 16 * 1024 * 1024) break;
                stream.Write(bytes);
            }
        });
    }

    internal static void Atomic(string path, Action<Stream> write)
    {
        string temporary = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try {
            using (var stream = new FileStream(temporary, FileMode.CreateNew, FileAccess.Write, FileShare.None)) write(stream);
            File.Move(temporary, path, true);
        } finally { if (File.Exists(temporary)) File.Delete(temporary); }
    }

    // FNA uses premultiplied alpha. Encode straight RGBA as PNG without a graphics context
    // or a System.Drawing dependency (neither is available on an Android worker thread).
    private static void WriteImage(Stream output, Picture picture)
    {
        output.Write(new byte[] { 137, 80, 78, 71, 13, 10, 26, 10 });
        byte[] header = new byte[13];
        BinaryPrimitives.WriteInt32BigEndian(header, picture.Width);
        BinaryPrimitives.WriteInt32BigEndian(header.AsSpan(4), picture.Height);
        header[8] = 8;
        header[9] = 6;
        Chunk(output, "IHDR"u8, header);
        using var compressed = new MemoryStream();
        using (var deflate = new ZLibStream(compressed, CompressionLevel.Fastest, true)) {
            var row = new byte[1 + picture.Width * 4];
            for (int y = 0; y < picture.Height; y++) {
                int n = 1;
                for (int x = 0; x < picture.Width; x++) {
                    Color c = picture.Pixels[y * picture.Width + x];
                    int a = Math.Max((int)c.A, 1);
                    row[n++] = (byte)Math.Min(255, c.R * 255 / a);
                    row[n++] = (byte)Math.Min(255, c.G * 255 / a);
                    row[n++] = (byte)Math.Min(255, c.B * 255 / a);
                    row[n++] = c.A;
                }
                deflate.Write(row);
            }
        }
        Chunk(output, "IDAT"u8, compressed.GetBuffer().AsSpan(0, (int)compressed.Length));
        Chunk(output, "IEND"u8, ReadOnlySpan<byte>.Empty);
    }

    private static void Chunk(Stream output, ReadOnlySpan<byte> tag, ReadOnlySpan<byte> data)
    {
        Span<byte> word = stackalloc byte[4];
        BinaryPrimitives.WriteInt32BigEndian(word, data.Length);
        output.Write(word);
        output.Write(tag);
        output.Write(data);
        uint crc = 0xffffffff;
        UpdateCrc(ref crc, tag);
        UpdateCrc(ref crc, data);
        BinaryPrimitives.WriteUInt32BigEndian(word, ~crc);
        output.Write(word);
    }

    private static void UpdateCrc(ref uint crc, ReadOnlySpan<byte> bytes)
    {
        foreach (byte b in bytes) {
            crc ^= b;
            for (int i = 0; i < 8; i++) crc = (crc & 1) != 0 ? 0xedb88320U ^ (crc >> 1) : crc >> 1;
        }
    }
}
