using System.Buffers.Binary;
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text;
using MobileLauncher.SaveCore;

namespace SaveCoreTests;

internal static class WorldChecks
{
    private static void Check(bool ok, string reason)
    {
        if (!ok) throw new InvalidOperationException("World checks: " + reason);
    }

    public static void Run(string temp)
    {
        string root = Directory.CreateDirectory(Path.Combine(temp, "world-checks")).FullName;
        string world = Path.Combine(root, "Lab.wld"), mod = Path.Combine(root, "Lab.twld");
        var ct = CancellationToken.None;
        // [0,0] long tile id, frame, paint; [0,1] foreground; [0,2] air.
        // [1,0] high wall id with paint; [1,1] shimmer; [1,2] water.
        byte[] terrain = [0x23, 1, 9, 0, 44, 1, 1, 0, 1, 0, 2, 2, 1, 0, 5, 1, 80, 48, 2, 1, 9, 1, 128, 1, 8, 100];
        World(world, 2, 3, terrain);
        Sidecar(mod, legacy: false);
        var original = File.ReadAllBytes(world);
        var originalTags = File.ReadAllBytes(mod);
        var info = WorldReader.Read(world, mod, ct);
        Check(info["name"]!.GetValue<string>() == LocaleFixtures.Get("WorldName") && info["seed"]!.GetValue<string>() == "00039", "name and seed");
        Check(info["canRename"]!.GetValue<bool>() && info["created"]!.GetValue<long>() == 1700000000123L, "footer and date");
        Check(info["difficulty"]!.GetValue<string>() == "Death" && info["usedMods"]![0]!.GetValue<string>() == "LabMod", "difficulty and mods");
        Check(info["generatedWithMods"]!["LabMod"]!.GetValue<string>() == "1.2.3" && info["usedModPack"]!.GetValue<string>() == LocaleFixtures.Get("ModPack"), "versions");
        var map = WorldReader.Map(world, mod, root, ct);
        string name = map["file"]!.GetValue<string>();
        Check(Path.GetFileName(name) == name && !map["cacheHit"]!.GetValue<bool>(), "cache result");
        string cache = Path.Combine(root, name);
        byte[] bytes = File.ReadAllBytes(cache);
        Check(bytes.Length == 86 && bytes.AsSpan(0, 4).SequenceEqual("WMC1"u8), "cache length and magic");
        Check(SHA256.HashData(bytes.AsSpan(0, 54)).AsSpan().SequenceEqual(bytes.AsSpan(54)), "SHA256");
        Check(bytes.AsSpan(48, 6).SequenceEqual(new byte[] { 161, 11, 65, 115, 133, 112 }), "orientation, foreground, overlay");
        Check(WorldReader.Map(world, mod, root, ct)["cacheHit"]!.GetValue<bool>(), "reuse");
        bytes[49] ^= 1;
        File.WriteAllBytes(cache, bytes);
        Check(!WorldReader.Map(world, mod, root, ct)["cacheHit"]!.GetValue<bool>(), "repair damaged cache");
        Check(original.SequenceEqual(File.ReadAllBytes(world)) && originalTags.SequenceEqual(File.ReadAllBytes(mod)), "read only");

        string stamp = new string('a', 64);
        var palette = Path.Combine(Directory.CreateDirectory(Path.Combine(temp, ".world-previews")).FullName, "palette.tsv");
        File.WriteAllText(palette, $"v1\t{stamp}\nTLabMod/Light\t123456\nWLabMod/Rust\t223344\n");
        var colored = WorldReader.Map(world, mod, root, ct, stamp);
        Check(!colored["cacheHit"]!.GetValue<bool>() && colored["palette"]![0]!.GetValue<int>() == 0x123456, "registered map colors");
        Check(File.ReadAllBytes(cache)[52] == 176, "mod color slot");
        Check(WorldReader.Map(world, mod, root, ct, stamp)["cacheHit"]!.GetValue<bool>(), "palette cache hit");
        File.WriteAllText(palette, $"v1\t{stamp}\nTLabMod/Light\t555555\n");
        Check(!WorldReader.Map(world, mod, root, ct, stamp)["cacheHit"]!.GetValue<bool>(), "palette content invalidation");
        Check(!WorldReader.Map(world, mod, root, ct, new string('b', 64))["cacheHit"]!.GetValue<bool>() && File.ReadAllBytes(cache)[52] == 133, "changed mods fallback");
        Sidecar(mod, legacy: true);
        Check(!WorldReader.Map(world, mod, root, ct)["cacheHit"]!.GetValue<bool>(), "sidecar invalidation");
        Check(File.ReadAllBytes(cache).AsSpan(48, 6).SequenceEqual(new byte[] { 161, 133, 65, 115, 133, 112 }), "legacy run across column");
        Sidecar(mod, legacy: false, bad: true);
        Check(WorldReader.Map(world, mod, root, ct)["partial"]!.GetValue<bool>(), "bad map reports partial");
        Check(File.ReadAllBytes(cache).AsSpan(48, 6).SequenceEqual(new byte[] { 161, 11, 65, 115, 3, 112 }), "discard partial overlay");

        File.WriteAllBytes(mod, originalTags[..^4]);
        Check(WorldReader.Map(world, mod, root, ct)["partial"]!.GetValue<bool>(), "truncated gzip");
        File.WriteAllBytes(mod, new byte[] { 10, 0, 0, 0 });
        var missingHeader = WorldReader.Read(world, mod, ct);
        Check(missingHeader["partial"]!.GetValue<bool>() && missingHeader["name"]!.GetValue<string>() == LocaleFixtures.Get("WorldName"), "vanilla header survives");
        // Four edge-clipped blocks with explicit corner markers. Skip the original sidecar.
        using var encoded = new MemoryStream();
        for (int x = 0; x < 513; x++)
        {
            encoded.Write(new byte[] { 130, (byte)(x == 512 ? 2 : 1), 255, 1 });
            encoded.Write(new byte[] { 2, 0 });
        }
        World(world, 513, 513, encoded.ToArray());
        WorldReader.Map(world, null, root, ct);
        bytes = File.ReadAllBytes(cache);
        Check(bytes[48 + 512 * 512] == 64 && bytes[48 + 512 * 513] == 66 && bytes[^33] == 64, "edge chunks");
        World(world, 1, 1, [64, 1]);
        try { WorldReader.Map(world, null, root, ct); throw new InvalidOperationException("Accepted invalid repeat"); }
        catch (InvalidDataException) { }
        try { WorldReader.Map(world, null, root, new CancellationToken(true)); throw new InvalidOperationException("Cancellation ignored"); }
        catch (OperationCanceledException) { }
        Check(!Directory.EnumerateFiles(root, ".wmc-*.tmp").Any(), "no temporary files");
    }

    private static void World(string file, int width, int height, byte[] terrain)
    {
        using var w = new BinaryWriter(File.Create(file));
        var positions = new int[11];
        void Mark(int i) => positions[i] = (int)w.BaseStream.Position;
        w.Write(279); w.Write("relogic"u8); w.Write((byte)2); w.Write(new byte[12]);
        w.Write((short)11); w.Write(new byte[44]); w.Write((short)301);
        byte[] flags = new byte[38]; flags[37] = 16; w.Write(flags);
        Mark(0); w.Write(LocaleFixtures.Get("WorldName")); w.Write("00039"); w.Write(new byte[24]); w.Write(42); w.Write(new byte[16]);
        w.Write(height); w.Write(width); w.Write(1); w.Write(new byte[8]);
        w.Write(long.MinValue | (621355968000000000L + 1700000000123L * 10000L));
        w.Write(new byte[69]); w.Write(1); w.Write(1); w.Write(1.0); w.Write(2.0); w.Write(new byte[23]); w.Write(true);
        Mark(1); w.Write(terrain);
        for (int i = 2; i < 10; i++) { Mark(i); w.Write(0); }
        Mark(10); w.Write(true); w.Write(LocaleFixtures.Get("WorldName")); w.Write(42);
        w.BaseStream.Position = 26;
        foreach (int pos in positions) w.Write(pos);
    }

    private static void Sidecar(string file, bool legacy, bool bad = false)
    {
        using var raw = File.Create(file);
        using var gzip = legacy ? null : new GZipStream(raw, CompressionLevel.Fastest, true);
        using var w = new BinaryWriter((Stream?)gzip ?? raw);
        void Byte(int i) => w.Write((byte)i);
        void Count(int i) => w.Write(BinaryPrimitives.ReverseEndianness(i));
        void Text(string text) { byte[] b = Encoding.UTF8.GetBytes(text); w.Write(BinaryPrimitives.ReverseEndianness((short)b.Length)); w.Write(b); }
        void Field(int kind, string key) { Byte(kind); Text(key); }
        void Bytes(string key, byte[] data) { Field(7, key); Count(data.Length); w.Write(data); }
        void Entry(bool wall)
        {
            Field(9, wall ? "wallMap" : "tileMap"); Byte(10); Count(1);
            Field(2, "value"); Byte(wall ? 2 : 128); Byte(1);
            Field(8, "mod"); Text("LabMod"); Field(8, "name"); Text(wall ? "Rust" : "Light");
            if (!wall) { Field(1, "framed"); Byte(1); }
            Byte(0);
        }
        Field(10, ""); Field(10, "0header");
        Field(9, "usedMods"); Byte(8); Count(1); Text("LabMod");
        Field(8, "usedModPack"); Text(LocaleFixtures.Get("ModPack"));
        Field(10, "generatedWithMods"); Field(8, "LabMod"); Text("1.2.3"); Byte(0);
        Field(10, "modHeaders"); Field(10, "CalamityMod/WorldSelectionDifficultySystem");
        Field(1, "RevengeanceMode"); Byte(1); Field(1, "DeathMode"); Byte(1);
        Byte(0); Byte(0); Byte(0);
        Bytes("ignored", new byte[70000]); Field(10, "tiles");
        if (legacy) Bytes("data", [2, 65, 1, 128, 1, 2, 1, 2]);
        else
        {
            Bytes("tileData", [0,0, 0,0, 1,128,7,1,0,2,0, 0,0, 0,0, 0,0]);
            Bytes("wallData", [0,0, 1,2,0, 1,2,0, 0,0, 0,0, (byte)(bad ? 2 : 1),2,0]);
        }
        Entry(false); Entry(true);
        Byte(0); Byte(0);
    }
}
