using static MobileLauncher.SaveCore.WorldReader;

namespace MobileLauncher.SaveCore;

/// One byte per cell in column order. Palette indices match WorldAtlas on Android.
internal static class WorldTerrain
{
    internal static byte[] Decode(string file, Header h, CancellationToken ct, byte[]? reuse = null)
    {
        ct.ThrowIfCancellationRequested();
        Require((long)h.Width * h.Height <= WorldMapCache.MaxCells);
        var pixels = reuse ?? new byte[h.Width * h.Height];
        var background = new byte[h.Height];
        int surface = (int)Math.Clamp(h.Surface, 1, h.Height);
        for (int y = 0; y < h.Height; y++)
            background[y] = (byte)(y < surface ? 32 + 31 * y / surface : y > h.Height - 200 ? 3 : y < h.Rock ? 1 : 0);
        var palette = new byte[h.Types];
        for (int i = 0; i < palette.Length; i++) palette[i] = (byte)Tile(i);
        using var stream = new FileStream(file, FileMode.Open, FileAccess.Read, FileShare.Read, 65536, FileOptions.SequentialScan);
        stream.Position = h.Start;
        using var r = new BinaryReader(stream);
        for (int x = 0; x < h.Width; x++)
        {
            ct.ThrowIfCancellationRequested();
            int y = 0;
            while (y < h.Height)
            {
                int a = r.ReadByte();
                int b = (a & 1) != 0 ? r.ReadByte() : 0;
                int c = (b & 1) != 0 ? r.ReadByte() : 0;
                if ((c & 1) != 0) r.ReadByte(); // coating flags
                int color = -1;
                if ((a & 2) != 0)
                {
                    int id = (a & 32) == 0 ? r.ReadByte() : r.ReadUInt16();
                    Require(id < h.Types);
                    if ((h.Important[id / 8] & (1 << (id % 8))) != 0) r.ReadUInt32();
                    color = palette[id];
                    if ((c & 8) != 0)
                    {
                        int paint = r.ReadByte();
                        if (paint is >= 1 and <= 28) color = 160 + (paint <= 24 ? (paint - 1) % 12 : paint - 13);
                    }
                }
                int wall = 0;
                if ((a & 4) != 0)
                {
                    wall = r.ReadByte();
                    if ((c & 16) != 0) r.ReadByte();
                }
                int liquid = (a >> 3) & 3;
                if (liquid != 0 && r.ReadByte() != 0 && color < 0) color = (c & 128) != 0 ? 115 : 111 + liquid;
                if ((c & 64) != 0) wall |= r.ReadByte() << 8;
                if (color < 0 && wall != 0) color = Wall(wall);
                int run = 1 + ((a >> 6) switch { 0 => 0, 1 => r.ReadByte(), _ => r.ReadUInt16() });
                Require(run <= h.Height - y && stream.Position <= h.End);
                var dst = pixels.AsSpan(x * h.Height + y, run);
                if (color < 0) background.AsSpan(y, run).CopyTo(dst);
                else dst.Fill((byte)color);
                y += run;
            }
        }
        Require(stream.Position == h.End);
        return pixels;
    }

    private static int Tile(int id) => id switch
    {
        0 => 64, 1 => 65, 2 or 477 => 66,
        3 or 24 or 61 or 71 or 73 or 74 or 82 or 83 or 84 or 110 or 113 or 201 or 205 => 67,
        5 or 72 or 323 or >= 583 and <= 589 => 68,
        23 or 25 or 32 or 112 or 398 or 400 => 69, 26 or 31 or 117 or 116 or 163 or 402 or 403 => 70,
        199 or 203 or 234 or 352 or 399 or 401 => 71, 200 or 204 => 72,
        59 => 74, 60 or 70 or 661 => 75, 52 or 62 or 69 or 115 or 382 => 76,
        53 or 123 => 77, 396 or 397 or 404 => 78, 225 or 229 => 79,
        147 or 189 or 460 => 80, 161 or 162 or 224 => 81, 164 => 82, 196 => 83,
        109 => 84, 211 => 85, 37 or 58 => 86, 56 or 57 => 87, 368 => 88, 75 or 76 => 89,
        51 or 54 => 98, 4 or 33 or 34 or 42 or 49 or 93 or 95 or 100 or 149 or 215 => 100, 21 or 467 => 101,
        10 or 11 or 14 or 15 or 16 or 17 or 18 or 19 or 30 or 124 or 158 or 191 or 192 or 213 or 214 or 321 => 96,
        6 or 7 or 166 => 116, 8 or 167 or 168 => 117, 9 or 169 => 118, 22 or 107 or 221 => 120,
        12 or 108 => 121, 111 or 222 => 122, >= 63 and <= 68 or 178 => 123,
        48 or 232 => 126, 41 => 109, 43 => 103, 44 => 116, 45 => 102,
        39 or 156 or 157 => 103, 38 => 99, 40 => 97, >= 118 and <= 122 => 105,
        176 or 177 => 110, 190 => 104, 226 => 108, 383 => 127,
        _ => 96 + ((id * 37) & 15)
    };

    private static int Wall(int id) => id switch
    {
        1 => 5, 2 or 16 or 59 or >= 64 and <= 68 => 4, 4 or 27 or 86 or 87 => 6,
        3 or 69 or 81 => 7, 83 or 151 => 8, 40 or 71 or 100 => 9, 15 or 54 or >= 60 and <= 63 => 10,
        187 or 216 or 304 => 11, 88 or 90 => 12, 7 or 8 or 9 or >= 94 and <= 99 => 13,
        _ => 5 + id % 11
    };

    internal static byte ModColor(string itemName, bool wall)
    {
        string n = itemName.ToLowerInvariant();
        int hash = 0;
        foreach (char ch in n) hash = unchecked(hash * 31 + ch); // Kotlin String.hashCode
        bool Has(string part) => n.Contains(part, StringComparison.Ordinal);
        if (wall)
        {
            if (Has("beam") || Has("pillar")) return 17;
            if (Has("laboratory") || Has("plate")) return 16;
            if (Has("rust")) return 19;
            if (Has("brim")) return 20;
            if (Has("navy") || Has("eutroph")) return 21;
            if (Has("astral")) return 22;
            if (Has("sulphur")) return 23;
            if (Has("abyss")) return 24;
            if (Has("void")) return 25;
            if (Has("hazard")) return 27;
            return (byte)(28 + (hash & 3));
        }
        if (Has("chest") || Has("hazard")) return 131;
        if (Has("light") || Has("screen") || Has("terminal") || Has("lumen")) return 133;
        if (Has("turret") || Has("factory") || Has("station") || Has("console")) return 134;
        if (Has("rust") || Has("aged")) return 135;
        if (Has("pipe") || Has("door")) return 130;
        if (Has("plating") || Has("panel")) return 128;
        if (Has("lab") || Has("plate")) return 129;
        if (Has("navystone")) return 138;
        if (Has("eutroph")) return 137;
        if (Has("abyss")) return 139;
        if (Has("void")) return 140;
        if (Has("sulphur")) return (byte)(Has("sand") ? 142 : 141);
        if (Has("kelp")) return 151;
        if (Has("astral")) return (byte)(Has("grass") || Has("ore") ? 144 : 143);
        if (Has("brimstone")) return 145;
        if (Has("scorch") || Has("crag")) return 146;
        if (Has("pyre")) return 147;
        return (byte)(152 + (hash & 7));
    }
}
