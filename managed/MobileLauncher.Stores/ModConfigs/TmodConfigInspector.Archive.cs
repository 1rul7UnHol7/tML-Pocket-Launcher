using System.IO.Compression;
using System.Text;

namespace MobileLauncher.Stores.ModConfigs;

internal static partial class TmodConfigInspector
{
    private static (string ModName, byte[]? DllBytes, List<(string Path, string Text)> Hjson) ReadTmodPayload(string tmodPath, string? langTag)
    {
        using var fs = File.OpenRead(tmodPath);
        using var br = new BinaryReader(fs, Encoding.UTF8, leaveOpen: false);

        var magic = br.ReadBytes(4);
        if (Encoding.ASCII.GetString(magic) != "TMOD")
            throw new InvalidDataException("Invalid .tmod header");
        _ = br.ReadString(); // loader version
        fs.Seek(20 + 256, SeekOrigin.Current); // sha1 + sig
        var dataLength = br.ReadInt32();
        if (dataLength < 0) throw new InvalidDataException("Invalid .tmod size");
        var modName = br.ReadString();
        _ = br.ReadString(); // mod version
        var count = br.ReadInt32();
        if (count is < 1 or > 150_000) throw new InvalidDataException("Invalid .tmod file table");

        var entries = new List<(string Name, int Unpacked, int Packed, long Offset)>(count);
        long offset = 0;
        for (int i = 0; i < count; i++)
        {
            var name = br.ReadString();
            var unpacked = br.ReadInt32();
            var packed = br.ReadInt32();
            entries.Add((name, unpacked, packed, offset));
            offset += packed;
        }
        var dataStart = fs.Position;

        byte[]? dllBytes = null;
        var dllTarget = modName + ".dll";
        var dllEntry = entries.FirstOrDefault(e => e.Name.Equals(dllTarget, StringComparison.OrdinalIgnoreCase))
            is { Unpacked: > 0 } exact
            ? exact
            : entries.FirstOrDefault(e => e.Name.EndsWith(".dll", StringComparison.OrdinalIgnoreCase) && !e.Name.Contains('/'));
        if (dllEntry.Unpacked > 0 && dllEntry.Unpacked <= MaxEntryBytes && dllEntry.Packed <= MaxEntryBytes)
            dllBytes = ExtractEntry(fs, dataStart, dllEntry.Offset, dllEntry.Unpacked, dllEntry.Packed);

        var wantedCulture = MapLocaleToTmlCulture(langTag);
        var hjsonList = new List<(string Path, string Text)>();

        void CollectCulture(string prefix)
        {
            foreach (var e in entries)
            {
                if (!e.Name.EndsWith(".hjson", StringComparison.OrdinalIgnoreCase)) continue;
                var normalized = e.Name.Replace('\\', '/');
                var file = Path.GetFileName(normalized);
                var inCultureFolder = normalized.Contains($"/{prefix}/", StringComparison.OrdinalIgnoreCase)
                    || normalized.StartsWith($"{prefix}/", StringComparison.OrdinalIgnoreCase);
                var startsWithCulture = file.StartsWith(prefix, StringComparison.OrdinalIgnoreCase);
                if (!inCultureFolder && !startsWithCulture) continue;
                if (e.Unpacked is <= 0 or > 4 * 1024 * 1024) continue;
                try
                {
                    var raw = ExtractEntry(fs, dataStart, e.Offset, e.Unpacked, e.Packed);
                    hjsonList.Add((normalized, Encoding.UTF8.GetString(raw)));
                }
                catch { /* skip malformed localization file */ }
            }
        }

        CollectCulture("en-US");
        if (!string.IsNullOrEmpty(wantedCulture) && !wantedCulture.Equals("en-US", StringComparison.OrdinalIgnoreCase))
            CollectCulture(wantedCulture);

        return (modName, dllBytes, hjsonList);
    }

    private static byte[] ExtractEntry(FileStream fs, long dataStart, long offset, int unpacked, int packed)
    {
        fs.Seek(dataStart + offset, SeekOrigin.Begin);
        var raw = new byte[packed];
        fs.ReadExactly(raw, 0, packed);
        if (unpacked == packed) return raw;
        using var ms = new MemoryStream(raw);
        using var deflate = new DeflateStream(ms, CompressionMode.Decompress);
        var output = new byte[unpacked];
        var total = 0;
        while (total < unpacked)
        {
            var n = deflate.Read(output, total, unpacked - total);
            if (n <= 0) break;
            total += n;
        }
        return output;
    }

    private static string MapLocaleToTmlCulture(string? lang)
    {
        var l = (lang ?? "").Trim().ToLowerInvariant();
        if (l.StartsWith("zh")) return "zh-Hans";
        if (l.StartsWith("ru")) return "ru-RU";
        if (l.StartsWith("es")) return "es-ES";
        if (l.StartsWith("pt")) return "pt-BR";
        if (l.StartsWith("fr")) return "fr-FR";
        if (l.StartsWith("de")) return "de-DE";
        if (l.StartsWith("it")) return "it-IT";
        if (l.StartsWith("pl")) return "pl-PL";
        return "en-US";
    }
}
