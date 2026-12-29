using System.Text;
using System.Text.Json.Nodes;

namespace MobileLauncher.SaveCore;

/// Read-only Terraria 1.4.4 directory and world header. Rename validation remains in WorldFile.kt.
internal static class WorldReader
{
    internal sealed record Header(string Name, string Seed, int Version, int Mode, long? Created,
        int Width, int Height, int SpawnX, int SpawnY, double Surface, double Rock, bool Crimson,
        int Start, int End, int Types, byte[] Important, bool CanRename)
    {
        internal JsonObject Json() => new()
        {
            ["name"] = Name, ["seed"] = Seed, ["version"] = Version, ["mode"] = Mode,
            ["created"] = Created, ["width"] = Width, ["height"] = Height,
            ["spawnX"] = SpawnX, ["spawnY"] = SpawnY, ["surface"] = Surface, ["rock"] = Rock,
            ["crimson"] = Crimson, ["tilesStart"] = Start, ["tilesEnd"] = End,
            ["types"] = Types, ["important"] = Convert.ToBase64String(Important), ["canRename"] = CanRename
        };
    }

    internal static JsonObject Read(string primary, string? sidecar, CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        var result = ReadHeader(primary).Json();
        if (sidecar is not null)
        {
            try
            {
                CheckSidecar(primary, sidecar);
                var tag = TagReader.ReadWorldHeader(sidecar, ct);
                if (tag.TryGetValue("usedMods", out var used) && used is List<object> list)
                {
                    var mods = new JsonArray();
                    foreach (var value in list)
                    {
                        ct.ThrowIfCancellationRequested();
                        if (value is string { Length: > 0 and <= 256 } name) mods.Add(name);
                        else result["partial"] = true;
                        if (mods.Count >= 4096) { result["partial"] = true; break; }
                    }
                    result["usedMods"] = mods;
                }
                if (tag.GetValueOrDefault("usedModPack") is string { Length: <= 512 } pack)
                    result["usedModPack"] = pack;
                if (tag.GetValueOrDefault("generatedWithMods") is Dictionary<string, object> generated)
                {
                    var versions = new JsonObject();
                    foreach (var (key, value) in generated)
                    {
                        ct.ThrowIfCancellationRequested();
                        if (key.Length is > 0 and <= 256 && value is string { Length: <= 128 } version)
                            versions[key] = version;
                        else result["partial"] = true;
                        if (versions.Count >= 4096) { result["partial"] = true; break; }
                    }
                    result["generatedWithMods"] = versions;
                }
                if (tag.GetValueOrDefault("modHeaders") is Dictionary<string, object> headers &&
                    headers.GetValueOrDefault("CalamityMod/WorldSelectionDifficultySystem") is Dictionary<string, object> flags)
                {
                    if (flags.GetValueOrDefault("DeathMode") is byte death && death == 1) result["difficulty"] = "Death";
                    else if (flags.GetValueOrDefault("RevengeanceMode") is byte revenge && revenge == 1) result["difficulty"] = "Revengeance";
                }
            }
            catch (Exception ex) when (ex is IOException or InvalidDataException or ArgumentException or UnauthorizedAccessException or OverflowException or FormatException)
            {
                // Broken or legacy sidecars must not make the vanilla world disappear.
                result["partial"] = true;
            }
        }
        ct.ThrowIfCancellationRequested();
        return result;
    }

    internal static JsonObject Map(string primary, string? sidecar, string cacheDir, CancellationToken ct)
        => WorldMapCache.Get(primary, sidecar, cacheDir, ct, null);

    internal static JsonObject Map(string primary, string? sidecar, string cacheDir, CancellationToken ct, string? modsHash)
        => WorldMapCache.Get(primary, sidecar, cacheDir, ct, modsHash);

    internal static void CheckSidecar(string primary, string sidecar)
    {
        Require(string.Equals(Path.GetExtension(sidecar), ".twld", StringComparison.OrdinalIgnoreCase));
        Require(Path.ChangeExtension(Path.GetFullPath(primary), null) == Path.ChangeExtension(Path.GetFullPath(sidecar), null));
        Require(RegularSize(sidecar) is > 0 and <= WorldOverlay.MaxBytes);
    }

    internal static long RegularSize(string path)
    {
        var info = new FileInfo(path);
        Require(info.Exists && (info.Attributes & (FileAttributes.Directory | FileAttributes.ReparsePoint | FileAttributes.Device)) == 0);
        Require(info.Directory is { Exists: true } dir && !dir.Attributes.HasFlag(FileAttributes.ReparsePoint));
        return info.Length;
    }

    internal static void Require(bool ok)
    {
        if (!ok) throw new InvalidDataException("Invalid or unsupported world data.");
    }

    internal static Header ReadHeader(string primary)
    {
        Require(string.Equals(Path.GetExtension(primary), ".wld", StringComparison.OrdinalIgnoreCase));
        Require(RegularSize(primary) is >= 32 and <= int.MaxValue);
        using var file = File.OpenRead(primary);
        int size = checked((int)file.Length);
        using var r = new BinaryReader(file);
        int version = r.ReadInt32();
        Require(version is >= 269 and <= 279 && r.ReadBytes(7).AsSpan().SequenceEqual("relogic"u8) && r.ReadByte() == 2);
        file.Position += 12;
        int count = r.ReadInt16();
        Require(count is >= 3 and <= 64);
        var sections = new int[count];
        for (int i = 0; i < count; i++) sections[i] = r.ReadInt32();
        int types = r.ReadInt16();
        Require(types > 0 && sections[0] == file.Position + (types + 7) / 8 && sections[0] < sections[1]
                && sections[1] < sections[2] && sections[2] <= size);
        byte[] important = r.ReadBytes((types + 7) / 8);
        Require(file.Position == sections[0]);
        string name = Text(r);
        Require(!string.IsNullOrWhiteSpace(name) && !name.Any(char.IsControl));
        int nameBytes = (int)file.Position - sections[0];
        string seed = Text(r);
        file.Position += 24; // generator version and GUID
        int id = r.ReadInt32();
        file.Position += 16;
        int height = r.ReadInt32(), width = r.ReadInt32(), mode = r.ReadInt32();
        Require(width is > 0 and <= 32767 && height is > 0 and <= 32767);
        for (int i = 0; i < 8; i++) Require(r.ReadByte() <= 1);
        long ticks = r.ReadInt64() & 0x3fff_ffff_ffff_ffffL;
        long? created = ticks > 0 && ticks <= DateTime.MaxValue.Ticks ? ticks / 10000 - 62135596800000L : null;
        file.Position += 69;
        int spawnX = r.ReadInt32(), spawnY = r.ReadInt32();
        double surface = r.ReadDouble(), rock = r.ReadDouble();
        Require(double.IsFinite(surface) && double.IsFinite(rock));
        file.Position += 23;
        byte crimson = r.ReadByte();
        Require(crimson <= 1 && file.Position <= sections[1]);
        bool valid = version == 279 && count == 11 && (long)size - sections[^1] == nameBytes + 5;
        for (int i = 1; valid && i < count; i++) valid = sections[i] > sections[i - 1];
        if (valid)
        {
            file.Position = sections[0];
            var encoded = r.ReadBytes(nameBytes);
            file.Position = sections[^1];
            valid = r.ReadByte() == 1 && r.ReadBytes(nameBytes).AsSpan().SequenceEqual(encoded) && r.ReadInt32() == id;
        }
        return new(name, seed, version, mode, created, width, height, spawnX, spawnY, surface, rock,
            crimson == 1, sections[1], sections[2], types, important, valid);
    }

    private static string Text(BinaryReader r)
    {
        int count = r.ReadByte();
        if (count >= 128)
        {
            int hi = r.ReadByte();
            Require(hi is >= 1 and <= 32);
            count = (count & 127) | hi << 7;
        }
        Require(count <= 4096);
        var bytes = r.ReadBytes(count);
        Require(bytes.Length == count);
        return new UTF8Encoding(false, true).GetString(bytes);
    }
}
