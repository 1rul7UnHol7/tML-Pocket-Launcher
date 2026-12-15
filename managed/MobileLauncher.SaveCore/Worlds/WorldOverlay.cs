using System.IO.Compression;
using System.Text;
using static MobileLauncher.SaveCore.WorldReader;

namespace MobileLauncher.SaveCore;

internal sealed class WorldPalette
{
    internal readonly Dictionary<string, byte> Indices = new(StringComparer.Ordinal);
    internal readonly List<int> Colors = new();
    internal byte[]? Hash;

    internal static WorldPalette Load(string primary, string? stamp, CancellationToken ct)
    {
        if (stamp is not { Length: 64 } || !stamp.All(char.IsAsciiHexDigit)) return new();
        try
        {
            var root = Directory.GetParent(primary)?.Parent;
            if (root == null) return new();
            string path = Path.Combine(root.FullName, ".world-previews", "palette.tsv");
            if (!File.Exists(path) || RegularSize(path) > 4194304) return new();
            using var input = File.OpenRead(path);
            Require(input.Length <= 4194304);
            var raw = new byte[(int)input.Length];
            input.ReadExactly(raw);
            using var reader = new StringReader(new UTF8Encoding(false, true).GetString(raw));
            if (reader.ReadLine() != "v1\t" + stamp) return new();
            var result = new WorldPalette();
            while (reader.ReadLine() is string row)
            {
                ct.ThrowIfCancellationRequested();
                int tab = row.IndexOf('\t');
                Require(tab is > 2 and <= 513 && row.Length == tab + 7 && row[0] is 'T' or 'W');
                int rgb = Convert.ToInt32(row[(tab + 1)..], 16);
                int idx = result.Colors.IndexOf(rgb);
                if (idx < 0)
                {
                    if (result.Colors.Count < 80) { idx = result.Colors.Count; result.Colors.Add(rgb); }
                    else
                    {
                        int best = int.MaxValue;
                        for (int i = 0; i < result.Colors.Count; i++)
                        {
                            int other = result.Colors[i];
                            int r = (rgb >> 16) - (other >> 16), g = ((rgb >> 8) & 255) - ((other >> 8) & 255), b = (rgb & 255) - (other & 255);
                            int dist = r*r + g*g + b*b;
                            if (dist < best) { best = dist; idx = i; }
                        }
                    }
                }
                Require(result.Indices.Count < 65536 && result.Indices.TryAdd(row[..tab], (byte)(176 + idx)));
            }
            if (result.Colors.Count > 0) result.Hash = System.Security.Cryptography.SHA256.HashData(raw);
            return result;
        }
        catch (Exception e) when (e is IOException or InvalidDataException or FormatException or ArgumentException or UnauthorizedAccessException or OverflowException) { return new(); }
    }
}

/// TWLD uses big-endian tags but little-endian tile streams. A full TagCompound would
/// retain unrelated mod payloads and both byte arrays. Index offsets first, then replay.
internal sealed class WorldOverlay(WorldPalette palette)
{
    internal const int MaxBytes = 384 << 20;
    private readonly record struct Entry(byte Color, bool Framed);
    private readonly Entry[] tiles = new Entry[65536], walls = new Entry[65536];
    private readonly List<(string Key, int Start, int Count)> ranges = new(2);
    private int nameBudget = 2 << 20;

    internal int Apply(string path, byte[] pixels, CancellationToken ct)
    {
        using (var r = new Cursor(path, ct))
        {
            Require(r.Byte() == 10);
            r.String();
            bool found = false;
            while (r.Field(out var key, out var kind))
            {
                if (key != "tiles") { r.SkipTag(kind); continue; }
                Require(!found && kind == 10);
                found = true;
                Index(r);
            }
            Require(found && r.AtEnd());
        }
        using var data = new Cursor(path, ct);
        int changed = 0;
        foreach (var (key, start, count) in ranges)
        {
            data.Skip(start - data.Position);
            data.Limit = start + count;
            if (key == "data") changed += Legacy(data, pixels, ct);
            else
            {
                bool wall = key == "wallData";
                Require(count >= 2 * pixels.Length && count <= (wall ? 3 : 7) * pixels.Length);
                var table = wall ? walls : tiles;
                for (int i = 0; i < pixels.Length; i++)
                {
                    int id = data.LittleShort();
                    if (id == 0) continue;
                    var entry = table[id];
                    Require(entry.Color != 0);
                    data.Skip(entry.Framed && !wall ? 5 : 1);
                    if (wall && pixels[i] >= 64) continue;
                    pixels[i] = entry.Color;
                    changed++;
                }
            }
            Require(data.Position == data.Limit);
            data.Limit = MaxBytes;
        }
        ct.ThrowIfCancellationRequested();
        return changed;
    }

    private void Index(Cursor r)
    {
        var seen = new HashSet<string>();
        while (r.Field(out var key, out var kind))
        {
            switch (key)
            {
                case "tileMap": case "wallMap":
                    Require(seen.Add(key) && kind == 9 && r.Byte() == 10);
                    int count = r.Int();
                    Require(count is >= 0 and <= 65535);
                    for (int i = 0; i < count; i++) ReadEntry(r, key == "wallMap");
                    break;
                case "tileData": case "wallData": case "data":
                    Require(seen.Add(key) && kind == 7);
                    int size = r.Int();
                    ranges.Add((key, r.Position, size));
                    r.Skip(size);
                    break;
                default: r.SkipTag(kind); break;
            }
        }
        Require(seen.Contains("data") ? ranges.Count == 1 : seen.Contains("tileData") && seen.Contains("wallData"));
    }

    private void ReadEntry(Cursor r, bool wall)
    {
        int id = 0;
        string name = "", mod = "";
        bool framed = false;
        while (r.Field(out var key, out var kind))
        {
            switch (key)
            {
                case "mod": Require(kind == 8); mod = r.String(); break;
                case "name": Require(kind == 8); name = r.String(); break;
                case "framed": Require(kind == 1); framed = r.Byte() != 0; break;
                case "value": Require(kind is 2 or 3); id = kind == 2 ? r.Short() : r.Int(); break;
                default: r.SkipTag(kind); break;
            }
        }
        var table = wall ? walls : tiles;
        nameBudget -= name.Length + mod.Length;
        Require(nameBudget >= 0 && id is > 0 and <= 65535 && table[id].Color == 0 &&
                !string.IsNullOrWhiteSpace(name) && !string.IsNullOrWhiteSpace(mod));
        table[id] = new Entry(palette.Indices.TryGetValue((wall ? "W" : "T") + mod + "/" + name, out var color)
            ? color : WorldTerrain.ModColor(name, wall), framed);
    }

    private int Legacy(Cursor r, byte[] pixels, CancellationToken ct)
    {
        int i = 0, changed = 0;
        bool next = false;
        while (i < pixels.Length)
        {
            ct.ThrowIfCancellationRequested();
            if (!next)
            {
                int skip;
                do
                {
                    skip = r.Byte();
                    i += skip;
                    Require(i <= pixels.Length);
                    if (i == pixels.Length) return changed;
                } while (skip == 255);
            }
            int flags = r.Byte();
            Require((flags & 17) != 0);
            byte tile = 0, wall = 0;
            if ((flags & 1) != 0)
            {
                var t = tiles[r.LittleShort()];
                tile = t.Color;
                Require(tile != 0);
                if (t.Framed) r.Skip(2 + ((flags >> 1) & 1) + ((flags >> 2) & 1));
                if ((flags & 8) != 0) r.Skip(1);
            }
            if ((flags & 16) != 0)
            {
                wall = walls[r.LittleShort()].Color;
                Require(wall != 0);
                if ((flags & 32) != 0) r.Skip(1);
            }
            int end = i + 1 + ((flags & 64) == 0 ? 0 : r.Byte());
            Require(end <= pixels.Length);
            for (; i < end; i++)
            {
                if (wall != 0 && pixels[i] < 64) { pixels[i] = wall; changed++; }
                if (tile != 0) { pixels[i] = tile; changed++; }
            }
            next = (flags & 128) != 0;
        }
        return changed;
    }

    private sealed class Cursor : IDisposable
    {
        private static readonly UTF8Encoding Utf8 = new(false, true);
        private readonly CancellationToken ct;
        private readonly Stream input;
        private readonly uint? expectedLength;
        private readonly byte[] buffer = new byte[65536];
        private int pos, end, nodes = 4_000_000;
        internal int Position { get; private set; }
        internal int Limit = MaxBytes;

        internal Cursor(string file, CancellationToken ct)
        {
            this.ct = ct;
            ct.ThrowIfCancellationRequested();
            var raw = File.OpenRead(file);
            try
            {
                bool compressed = raw.ReadByte() == 31 && raw.ReadByte() == 139;
                if (compressed)
                {
                    Require(raw.Length >= 18);
                    raw.Position = raw.Length - 4;
                    Span<byte> tail = stackalloc byte[4];
                    raw.ReadExactly(tail);
                    expectedLength = System.Buffers.Binary.BinaryPrimitives.ReadUInt32LittleEndian(tail);
                }
                raw.Position = 0;
                input = compressed ? new GZipStream(raw, CompressionMode.Decompress) : raw;
            }
            catch { raw.Dispose(); throw; }
        }

        public void Dispose() => input.Dispose();
        internal bool AtEnd() => pos == end && input.ReadByte() == -1 &&
            (expectedLength == null || expectedLength == (uint)Position);
        private void Refill()
        {
            ct.ThrowIfCancellationRequested();
            pos = 0;
            end = input.Read(buffer);
            Require(end > 0);
        }
        internal int Byte()
        {
            if (pos == end) Refill();
            Require(Position < Limit);
            Position++;
            return buffer[pos++];
        }
        internal int LittleShort() => Byte() | Byte() << 8;
        internal int Short() => (Byte() << 8) | Byte();
        internal int Int() => (Short() << 16) | Short();
        internal void Skip(int size)
        {
            Require(size >= 0 && size <= Limit - Position);
            Position += size;
            while (size > 0)
            {
                if (pos == end) Refill();
                int n = Math.Min(end - pos, size);
                pos += n;
                size -= n;
            }
        }
        private int StringSize()
        {
            int count = Short();
            Require(count <= 32767);
            return count;
        }
        internal string String()
        {
            int count = StringSize();
            if (count > 1024) { Skip(count); return ""; }
            if (count > end - pos)
            {
                var text = new byte[count];
                for (int i = 0; i < count; i++) text[i] = (byte)Byte();
                return Utf8.GetString(text);
            }
            string result = Utf8.GetString(buffer, pos, count);
            Skip(count);
            return result;
        }
        internal bool Field(out string name, out int kind)
        {
            kind = Byte();
            if (kind == 0) { name = ""; return false; }
            Require(--nodes >= 0);
            name = String();
            return true;
        }
        private static int Unit(int kind) => kind switch { 1 => 1, 2 => 2, 3 or 5 => 4, _ => 8 };
        internal void SkipTag(int kind, int depth = 0)
        {
            Require(depth < 48);
            switch (kind)
            {
                case >= 1 and <= 6: Skip(Unit(kind)); break;
                case 7: Skip(Int()); break;
                case 8: Skip(StringSize()); break;
                case 9:
                    int type = Byte(), count = Int();
                    Require(count >= 0 && (type is >= 1 and <= 11 || type == 0 && count == 0));
                    if (type is >= 1 and <= 6) Skip(checked(count * Unit(type)));
                    else
                    {
                        Require(count <= nodes);
                        nodes -= count;
                        for (int i = 0; i < count; i++) SkipTag(type, depth + 1);
                    }
                    break;
                case 10:
                    int tag;
                    while ((tag = Byte()) != 0)
                    {
                        Require(--nodes >= 0);
                        Skip(StringSize());
                        SkipTag(tag, depth + 1);
                    }
                    break;
                case 11: Skip(checked(Int() * 4)); break;
                default: throw new InvalidDataException("Invalid world tag.");
            }
        }
    }
}
