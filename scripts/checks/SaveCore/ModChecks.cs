using System.IO.Compression;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;
using MobileLauncher.SaveCore;

namespace SaveCoreTests;

internal static class ModChecks
{
    private static void Check(bool condition, string subject)
    {
        if (!condition) throw new InvalidOperationException("Mod resource check failed: " + subject);
    }

    public static void Run(string temp)
    {
        string data = Path.Combine(temp, "mod-cases"), cache = Path.Combine(data, "cache");
        string mods = Directory.CreateDirectory(Path.Combine(data, "Mods")).FullName;
        string config = Path.Combine(mods, "enabled.json");
        File.WriteAllText(config, "[\"LabMod\",\"Translation_CN\",\"OtherMod\",\"Broken\"]");
        var raw = new byte[12 + 4 * 40 * 56];
        raw[0] = 1; raw[4] = 40; raw[8] = 56; raw[15] = 255;
        var bogus = new byte[] { 1, 0, 0, 0, 255, 255, 255, 127, 1, 0, 0, 0 };
        string primary = Path.Combine(mods, "renamed.tmod");
        Pack(primary, "LabMod",
            ("Items/Hat_Head.rawimg", raw, true),
            ("Items/Hat.rawimg", raw, false),
            ("Items/Large.rawimg", bogus, false),
            ("Items/A/Twin.rawimg", raw, false), ("Items/B/Twin.rawimg", raw, false),
            ("../Items/Unsafe.rawimg", raw, false),
            ("Localization/en-US_Mods.LabMod.Items.hjson", "Hat.Tooltip: English"u8.ToArray(), false),
            ("Localization/zh-Hans_Mods.LabMod.Items.Armor.hjson", System.Text.Encoding.UTF8.GetBytes(LocaleFixtures.Get("ArmorData")), true));
        Pack(Path.Combine(mods, "translation.tmod"), "Translation_CN",
            ("Localization/zh-Hans/Mods.LabMod/Items.hjson", System.Text.Encoding.UTF8.GetBytes(LocaleFixtures.Get("ItemData")), true),
            ("Localization/zh-Hans.hjson", System.Text.Encoding.UTF8.GetBytes(LocaleFixtures.Get("PrefixData")), false));
        Pack(Path.Combine(mods, "other.tmod"), "OtherMod",
            ("Localization/en-US.hjson", "Mods.OtherMod.Items.Hat.DisplayName: Other"u8.ToArray(), false));
        File.WriteAllBytes(Path.Combine(mods, "broken.tmod"), "TMOD"u8.ToArray());
        var original = SHA256.HashData(File.ReadAllBytes(primary));
        JsonObject Read() => ModResources.Read(data, cache, ["LabMod/Hat", "LabMod/Bright", "OtherMod/Hat", "Broken/Hat",
            "LabMod/Twin", "LabMod/Large", "LabMod/Unsafe", "../Bad", "LabMod/Hat"], "zh-Hans", default)["items"]!.AsObject();
        var rows = Read();
        var hat = rows["LabMod/Hat"]!;
        Check(hat["name"]?.ToString() == LocaleFixtures.Get("LocalName") && hat["tip"]?.ToString() == LocaleFixtures.Get("Tooltip"), "translation overlay");
        Check(hat["bonus"]?.ToString() == LocaleFixtures.Get("Bonus") && rows["LabMod/Bright"]?["prefix"]?.ToString() == LocaleFixtures.Get("Bright"), "bonus and prefix");
        Check(rows["OtherMod/Hat"]?["name"]?.ToString() == "Other", "namespace separation");
        Check(rows["Broken/Hat"] == null && rows["../Bad"] == null, "invalid archive or key");
        Check(rows["LabMod/Twin"]?["images"]?["icon"]?.ToString() == "ambiguous", "duplicate leaf");
        Check(rows["LabMod/Large"]?["images"]?["icon"] == null && rows["LabMod/Unsafe"]?["images"]?["icon"] == null, "dimensions and paths");
        string key = Convert.ToHexStringLower(SHA256.HashData(raw)) + ".rawimg";
        Check(hat["images"]?["_Head"]?.ToString() == key && hat["images"]?["icon"]?.ToString() == key, "deflate and plain");
        string cached = Path.Combine(cache, "mod-images", key);
        Check(File.ReadAllBytes(cached).SequenceEqual(raw), "published bytes");
        File.WriteAllBytes(cached, new byte[raw.Length]);
        File.WriteAllText(config, "[\"LabMod\"]");
        var filtered = Read();
        Check(filtered["OtherMod/Hat"] == null && filtered["LabMod/Hat"]?["name"]?.ToString() == LocaleFixtures.Get("Hat") &&
            filtered["LabMod/Hat"]?["tip"]?.ToString() == "English", "disabled package, field fallback");
        Check(File.ReadAllBytes(cached).SequenceEqual(raw), "repair stale cache");
        Check(SHA256.HashData(File.ReadAllBytes(primary)).SequenceEqual(original), "read-only package");
        using var cts = new CancellationTokenSource();
        cts.Cancel();
        try { ModResources.Read(data, cache, ["LabMod/Hat"], "en", cts.Token); Check(false, "cancel"); }
        catch (OperationCanceledException) { }
    }

    private static void Pack(string path, string id, params (string Path, byte[] Data, bool Deflate)[] files)
    {
        using var payload = new MemoryStream();
        using var table = new BinaryWriter(payload, Encoding.UTF8, true);
        table.Write(id); table.Write("1.2.3"); table.Write(files.Length);
        var entries = new List<byte[]>();
        foreach (var entry in files) {
            byte[] stored = entry.Data;
            if (entry.Deflate) {
                using var stream = new MemoryStream();
                using (var deflate = new DeflateStream(stream, CompressionLevel.Optimal, true)) deflate.Write(entry.Data);
                if (stream.Length != entry.Data.Length) stored = stream.ToArray();
            }
            entries.Add(stored);
            table.Write(entry.Path); table.Write(entry.Data.Length); table.Write(stored.Length);
        }
        foreach (var stored in entries) table.Write(stored);
        var bytes = payload.ToArray();
        using var writer = new BinaryWriter(File.Create(path));
        writer.Write("TMOD"u8); writer.Write("2026.10.3.1"); writer.Write(SHA1.HashData(bytes));
        writer.Write(new byte[256]); writer.Write(bytes.Length); writer.Write(bytes);
    }
}
