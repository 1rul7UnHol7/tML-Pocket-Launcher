using System.Text.Json.Nodes;
using Terraria.IO;
using Terraria.Map;
using Terraria.ModLoader.IO;
using System.Buffers.Binary;
using System.IO.Compression;
using System.Security.Cryptography;

namespace MobileLauncher.Saves;

public static partial class Library
{
    private static int WorldVersion(string path)
    {
        using var reader = new BinaryReader(File.OpenRead(path));
        return reader.ReadInt32();
    }

    private static int[] Sections(BinaryReader reader)
    {
        if (reader.ReadInt32() != 279) throw new InvalidDataException("Unsupported world save version.");
        FileMetadata.Read(reader, FileType.World);
        if (reader.ReadInt16() != 11) throw new InvalidDataException();
        var offsets = new int[11];
        for (int i = 0; i < offsets.Length; i++)
        {
            offsets[i] = reader.ReadInt32();
            if (offsets[i] <= (i == 0 ? 70 : offsets[i - 1]) || offsets[i] >= reader.BaseStream.Length)
                throw new InvalidDataException();
        }
        return offsets;
    }

    // Change only the name fields and section offsets. Re-saving a loaded world would
    // discard content owned by mods that are not running in the launcher.
    private static byte[] RenameWorld(string path, string name)
    {
        using var reader = new BinaryReader(File.OpenRead(path));
        var stream = reader.BaseStream;
        if (stream.Length > 128 * 1024 * 1024) throw new InvalidDataException("World too large to rename safely.");
        var offsets = Sections(reader);
        stream.Position = offsets[0];
        var original = reader.ReadString();
        var start = (int)stream.Position;
        reader.ReadString();
        stream.Position += 24;
        int id = reader.ReadInt32();
        stream.Position = offsets[^1];
        if (!reader.ReadBoolean() || reader.ReadString() != original || reader.ReadInt32() != id || stream.Position != stream.Length)
            throw new InvalidDataException("World footer verification failed.");
        using var output = new MemoryStream((int)stream.Length + 512);
        using var writer = new BinaryWriter(output);
        stream.Position = 0;
        writer.Write(reader.ReadBytes(offsets[0]));
        writer.Write(name);
        int delta = (int)output.Position - start;
        stream.Position = start;
        var buffer = new byte[65536];
        while (stream.Position < offsets[^1])
        {
            int count = (int)Math.Min(buffer.Length, offsets[^1] - stream.Position);
            stream.ReadExactly(buffer, 0, count);
            writer.Write(buffer, 0, count);
        }
        writer.Write(true);
        writer.Write(name);
        writer.Write(id);
        output.Position = 30;
        for (int i = 1; i < offsets.Length; i++) writer.Write(offsets[i] + delta);
        return output.ToArray();
    }

    private static bool paletteReady;
    private const int Block = 512;

    // Each 512-pixel column is flushed as a sequence of RGBA tiles. Never send a whole
    // world through JSON or allocate Terraria's global tile grid in the store process.
    private static void MapPreview(string path, JsonObject result, string stage)
    {
        using var r = new BinaryReader(new BufferedStream(File.OpenRead(path), 65536));
        if (WorldVersion(path) != 279 || !WorldFile.LoadFileFormatHeader(r, out var frames, out var offsets) ||
            offsets.Length != 11 || r.BaseStream.Position != offsets[0] ||
            offsets[1] <= offsets[0] || offsets[2] <= offsets[1] || offsets[2] > r.BaseStream.Length)
            throw new InvalidDataException();
        int w = result["width"]!.GetValue<int>(), h = result["height"]!.GetValue<int>();
        if (w <= 0 || h <= 0 || w > 32768 || h > 8192 || (long)w * h > 40000000) throw new InvalidDataException();
        r.BaseStream.Position = offsets[0];
        r.ReadString();
        r.ReadString();
        r.BaseStream.Position += 8 + 16 + 7 * 4 + 4 + 8 + 8 + 1 + 17 * 4;
        result["spawnX"] = Math.Clamp((double)r.ReadInt32() / w, 0, 1);
        result["spawnY"] = Math.Clamp((double)r.ReadInt32() / h, 0, 1);
        int surface = Math.Clamp((int)r.ReadDouble(), 1, h), rock = (int)r.ReadDouble();
        using var output = new BinaryWriter(new FileStream(Path.Combine(stage, "map.rgba"), FileMode.CreateNew, FileAccess.Write));
        if (CachedMap(path, w, h, output))
        {
            result["cached"] = true;
            return;
        }
        output.BaseStream.Position = 0;
        output.BaseStream.SetLength(0);
        if (!paletteReady) { MapHelper.Initialize(); paletteReady = true; }
        var palette = new uint[frames.Length];
        for (int type = 0; type < Math.Min(frames.Length, (int)Terraria.ID.TileID.Count); type++)
        {
            int lookup = MapHelper.TileToLookup(type, 0);
            if (lookup <= 0) continue;
            var tile = MapTile.Create((ushort)lookup, 255, 0);
            var color = MapHelper.GetMapTileXnaColor(ref tile);
            palette[type] = color.PackedValue | 0xff000000;
        }
        var sky = new uint[h];
        for (int y = 0; y < h; y++)
        {
            float f = (31 * y / surface) / 31f;
            sky[y] = y < surface ? Rgba((int)(23 + 118 * f) << 16 | (int)(37 + 173 * f) << 8 | (int)(86 + 159 * f))
                : Rgba(y > h - 200 ? 0x491d28 : y < rock ? 0x312536 : 0x1b1923);
        }
        var mods = ModTiles(Path.ChangeExtension(path, ".twld"), w * h, result);
        var column = new uint[Block * h];
        r.BaseStream.Position = offsets[1];
        for (int x = 0; x < w; x++)
        {
            int width = Math.Min(Block, w - x / Block * Block);
            for (int y = 0; y < h;)
            {
                int a = r.ReadByte(), b = (a & 1) != 0 ? r.ReadByte() : 0, c = (b & 1) != 0 ? r.ReadByte() : 0;
                if ((c & 1) != 0) r.ReadByte();
                int tile = -1, wall = 0, liquid = (a >> 3) & 3, paint = 0;
                if ((a & 2) != 0)
                {
                    tile = (a & 32) == 0 ? r.ReadByte() : r.ReadUInt16();
                    if (tile >= frames.Length) throw new InvalidDataException();
                    if (frames[tile]) r.ReadInt32();
                    if ((c & 8) != 0) paint = r.ReadByte();
                }
                if ((a & 4) != 0)
                {
                    wall = r.ReadByte();
                    if ((c & 16) != 0) r.ReadByte();
                }
                if (liquid > 0 && r.ReadByte() == 0) liquid = 0;
                if ((c & 64) != 0) wall |= r.ReadByte() << 8;
                int end = y + 1 + ((a >> 6) switch { 0 => 0, 1 => r.ReadByte(), _ => r.ReadUInt16() });
                if (end > h) throw new InvalidDataException();
                uint color = tile >= 0 ? (palette[tile] == 0 ? 0xff807578 : palette[tile]) : liquid switch {
                    1 => (c & 128) != 0 ? 0xffe8a0ed : 0xffdf7434, 2 => 0xff2920fe, 3 => 0xff32a3e9,
                    _ => wall != 0 ? 0xff434944 : 0u
                };
                if (paint is >= 1 and <= 28) color = Rgba(PaintColors[paint <= 24 ? (paint - 1) % 12 : paint - 13]);
                for (; y < end; y++)
                {
                    var block = mods?[x * h + y] ?? 0;
                    column[y * width + x % Block] = block > 0 && (block >= 64 || (tile < 0 && liquid == 0))
                        ? Rgba(ModColors[block]) : color != 0 ? color : sky[y];
                }
            }
            if (x % Block == width - 1)
                output.Write(System.Runtime.InteropServices.MemoryMarshal.AsBytes(column.AsSpan(0, width * h)));
        }
        if (r.BaseStream.Position != offsets[2]) throw new InvalidDataException();
    }

    private static uint Rgba(int rgb) => 0xff000000 | (uint)((rgb >> 16) | (rgb & 0xff00) | ((rgb & 255) << 16));

    // The game's cached capture wins. These are the original launcher's offline swatches
    // for mod blocks whose actual MapEntry colors need a running mod.
    private static readonly int[] PaintColors = [
        0xd44d50,0xf29139,0xf9d64a,0xadce45,0x5cbc57,0x4fd493,0x56d5db,0x4188df,
        0x5e60d3,0x9a58d1,0xc05ed5,0xe7588c,0x2a2932,0xf9f5ef,0x9b99a5,0x9d6441
    ];
    private static readonly int[] ModColors = BuildColors();
    private static int[] BuildColors()
    {
        var table = new int[160];
        new[] { 0x233b51,0x425b70,0x303648,0x61473b,0x5e2332,0x174259,0x3a245d,0x4f5c36,
            0x253645,0x11202e,0x743930,0x7e5e23,0x342c50,0x4b4459,0x326057,0x344a5b }.CopyTo(table, 16);
        new[] { 0xc5e0ed,0x91a7ba,0x628d9c,0xffd85b,0xfa9e4e,0x5df8f8,0xee6388,0xa67652,
            0x18556e,0x26acc1,0x69ddd1,0x364959,0x1e2b40,0x90b04a,0xc6cc65,0x725eae,
            0xefa750,0xab3744,0x722335,0xf48854,0x9c5260,0xb05a9d,0xa579ec,0x4f9781,
            0xd8a4e5,0x62c1ad,0xe2be63,0xe09d76,0xb989bb,0x91aacd,0x93c663,0x8b72d1 }.CopyTo(table, 128);
        return table;
    }

    private static byte ModColor(string name, bool wall)
    {
        string n = name.ToLowerInvariant();
        int hash = 0;
        foreach (char ch in n) hash = unchecked(31 * hash + ch);
        bool Has(params string[] words) => words.Any(n.Contains);
        if (wall)
            return (byte)(Has("beam", "pillar") ? 17 : Has("laboratory", "plate") ? 16 : Has("rust") ? 19 :
                Has("brim") ? 20 : Has("navy", "eutroph") ? 21 : Has("astral") ? 22 : Has("sulphur") ? 23 :
                Has("abyss") ? 24 : Has("void") ? 25 : Has("hazard") ? 27 : 28 + (hash & 3));
        return (byte)(Has("chest", "hazard") ? 131 : Has("light", "screen", "terminal", "lumen") ? 133 :
            Has("turret", "factory", "station", "console") ? 134 : Has("rust", "aged") ? 135 : Has("pipe", "door") ? 130 :
            Has("plating", "panel") ? 128 : Has("lab", "plate") ? 129 : Has("navystone") ? 138 : Has("eutroph") ? 137 :
            Has("abyss") ? 139 : Has("void") ? 140 : Has("sulphur") ? (Has("sand") ? 142 : 141) : Has("kelp") ? 151 :
            Has("astral") ? (Has("grass", "ore") ? 144 : 143) : Has("brimstone") ? 145 : Has("scorch", "crag") ? 146 :
            Has("pyre") ? 147 : 152 + (hash & 7));
    }

    private static byte[]? ModTiles(string path, int cells, JsonObject result)
    {
        if (!File.Exists(path)) return null;
        try
        {
            using var input = File.OpenRead(path);
            var tiles = TagIO.FromStream(input).GetCompound("tiles");
            if (tiles.ContainsKey("data")) throw new InvalidDataException("Legacy tiles");
            byte[]? overlay = null;
            foreach (string kind in new[] { "wall", "tile" })
            {
                bool wall = kind == "wall";
                if (!tiles.ContainsKey(kind + "Data")) continue;
                var data = tiles.GetByteArray(kind + "Data");
                var names = tiles.GetList<TagCompound>(kind + "Map");
                if (names.Count == 0 || data.Length == 0) continue;
                var table = names.ToDictionary(t => (ushort)Convert.ToInt32(t["value"]),
                    t => (ModColor(t.GetString("name"), wall), !wall && t.GetBool("framed") ? 5 : 1));
                overlay ??= new byte[cells];
                int pos = 0;
                for (int i = 0; i < cells; i++)
                {
                    ushort id = BinaryPrimitives.ReadUInt16LittleEndian(data.AsSpan(pos));
                    pos += 2;
                    if (id == 0) continue;
                    var (color, skip) = table[id];
                    overlay[i] = color;
                    pos += skip;
                }
                if (pos != data.Length) throw new InvalidDataException();
            }
            return overlay;
        }
        catch (Exception) { result["partial"] = true; return null; }
    }

    // WMP1 previews predate the Rust launcher. Both world files must still match.
    private static bool CachedMap(string path, int width, int height, BinaryWriter output)
    {
        try
        {
            var folder = Path.Combine(Path.GetDirectoryName(Path.GetDirectoryName(path))!, ".world-previews");
            var cache = Path.Combine(folder, Path.GetFileName(path) + ".gz");
            if (!File.Exists(cache)) return false;
            NoLink(folder);
            NoLink(cache);
            using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            var buffer = new byte[65536];
            foreach (string file in new[] { path, Path.ChangeExtension(path, ".twld") }.Where(File.Exists))
            {
                using var part = File.OpenRead(file);
                hash.AppendData(System.Text.Encoding.UTF8.GetBytes($"{part.Length}:"));
                int n;
                while ((n = part.Read(buffer)) > 0) hash.AppendData(buffer, 0, n);
            }
            using var raw = File.OpenRead(cache);
            using var input = new GZipStream(raw, CompressionMode.Decompress);
            input.ReadExactly(buffer, 0, 44);
            if (!buffer.AsSpan(0, 4).SequenceEqual("WMP1"u8) ||
                !buffer.AsSpan(4, 32).SequenceEqual(hash.GetHashAndReset()) ||
                BinaryPrimitives.ReadInt32BigEndian(buffer.AsSpan(36)) != width ||
                BinaryPrimitives.ReadInt32BigEndian(buffer.AsSpan(40)) != height) return false;
            var rgba = new byte[4 * (buffer.Length / 3)];
            for (int remaining = width * height; remaining > 0;)
            {
                int count = Math.Min(remaining, buffer.Length / 3);
                input.ReadExactly(buffer, 0, count * 3);
                for (int i = 0; i < count; i++)
                {
                    buffer.AsSpan(i * 3, 3).CopyTo(rgba.AsSpan(i * 4));
                    rgba[i * 4 + 3] = 255;
                }
                output.Write(rgba, 0, count * 4);
                remaining -= count;
            }
            return input.ReadByte() == -1;
        }
        catch (Exception e) when (e is IOException or InvalidDataException or UnauthorizedAccessException) { return false; }
    }
}
