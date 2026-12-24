using System.IO.Compression;
using System.Text;

namespace MobileLauncher.SaveCore;

// A request-scoped view of the TMOD table. Never expand a package to disk or load its assembly.
internal sealed class ModArchive : IDisposable
{
    internal const int MaxEntry = 4 * 1024 * 1024 + 12;
    internal static readonly UTF8Encoding Utf8 = new(false, true);
    internal static bool Identifier(string s) => s.Length is > 0 and <= 128 && s.All(c => c == '_' || char.IsLetterOrDigit(c));
    internal static bool BadFile(Exception ex) => ex is IOException or InvalidDataException or UnauthorizedAccessException
        or ArgumentException or FormatException or OverflowException or NotSupportedException;
    internal readonly record struct Entry(string Path, long Offset, int Size, int Packed);
    internal sealed class Budget
    {
        internal int Rows = 400_000, TableBytes = 48 << 20, TextBytes = 16 << 20, TextFiles = 768, ImageBytes = 24 << 20;
    }

    private readonly FileStream input;
    private readonly BinaryReader reader;
    private readonly DateTime modified;
    private readonly long length;
    private long start;
    internal string Id { get; }
    internal readonly List<Entry> Texts = [];
    private readonly Dictionary<string, (int Score, Entry? Match)> images = new(StringComparer.OrdinalIgnoreCase);

    internal static FileStream Open(string path)
    {
        if ((File.GetAttributes(path) & (FileAttributes.Directory | FileAttributes.ReparsePoint | FileAttributes.Device)) != 0)
            throw new InvalidDataException();
        return new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete);
    }

    internal ModArchive(string path)
    {
        modified = File.GetLastWriteTimeUtc(path);
        input = Open(path);
        reader = new BinaryReader(input, Utf8);
        try {
            length = input.Length;
            if (reader.ReadUInt32() != 0x444f4d54 || !Version.TryParse(Text(), out var loader) || loader < new Version(0, 11))
                throw new InvalidDataException();
            input.Position += 20 + 256;
            if (reader.ReadInt32() != length - input.Position) throw new InvalidDataException();
            Id = Text();
            if (!Identifier(Id)) throw new InvalidDataException();
        } catch { reader.Dispose(); throw; }
    }

    private string Text()
    {
        int n = reader.Read7BitEncodedInt();
        if (n is < 0 or > 4096 || input.Position + n > 16 << 20) throw new InvalidDataException();
        var bytes = new byte[n];
        input.ReadExactly(bytes);
        return Utf8.GetString(bytes);
    }

    // Keep only requested leaves and localization entries. Equal-ranked duplicate names are ambiguous.
    internal void Index(HashSet<string>? leaves, Budget budget, CancellationToken ct)
    {
        if (!Version.TryParse(Text(), out _)) throw new InvalidDataException();
        int count = reader.ReadInt32();
        if (count is < 0 or > 100_000 || count > budget.Rows) throw new InvalidDataException();
        budget.Rows -= count;
        long offset = 0;
        for (int i = 0; i < count; ++i) {
            if ((i & 127) == 0) ct.ThrowIfCancellationRequested();
            var before = input.Position;
            var path = Text().Replace('\\', '/');
            int size = reader.ReadInt32(), packed = reader.ReadInt32();
            budget.TableBytes -= (int)(input.Position - before);
            if (budget.TableBytes < 0 || size < 0 || packed < 0 || offset + packed > length) throw new InvalidDataException();
            var entry = new Entry(path, offset, size, packed);
            offset += packed;
            if (size is 0 or > MaxEntry || packed is 0 or > MaxEntry || path.Length > 512 || path.Contains(':') ||
                path.Any(char.IsControl) || path.Split('/').Any(p => p is "" or "." or "..")) continue;
            string ext = Path.GetExtension(path).ToLowerInvariant();
            if (ext == ".hjson" && Texts.Count < 2048) Texts.Add(entry);
            if (leaves == null || ext is not (".rawimg" or ".png" or ".webp")) continue;
            string leaf = Path.GetFileNameWithoutExtension(path);
            if (!leaves.Contains(leaf)) continue;
            int score = (('/' + path).Contains("/Items/", StringComparison.OrdinalIgnoreCase) ? 4 : 0) + (ext == ".rawimg" ? 1 : 0);
            if (!images.TryGetValue(leaf, out var previous) || score > previous.Score) images[leaf] = (score, entry);
            else if (score == previous.Score) images[leaf] = (score, null);
        }
        start = input.Position;
        if (start + offset != length) throw new InvalidDataException();
    }

    internal Entry? Image(string leaf) => images.GetValueOrDefault(leaf).Match;
    internal bool Ambiguous(string leaf) => images.TryGetValue(leaf, out var result) && result.Match == null;
    internal bool Stable => new FileInfo(input.Name) is { Exists: true, LinkTarget: null } info &&
        info.Length == length && info.LastWriteTimeUtc == modified;

    internal byte[] Read(Entry entry, CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        input.Position = start + entry.Offset;
        var compressed = new byte[entry.Packed];
        input.ReadExactly(compressed);
        if (entry.Packed == entry.Size) return compressed;
        // Ionic.Zlib.DeflateStream in tML uses raw DEFLATE. A bounded stream prevents reading the next entry.
        using var packed = new MemoryStream(compressed, writable: false);
        using var inflate = new DeflateStream(packed, CompressionMode.Decompress);
        var bytes = new byte[entry.Size];
        for (int done = 0; done < bytes.Length;) {
            ct.ThrowIfCancellationRequested();
            int n = inflate.Read(bytes, done, Math.Min(32768, bytes.Length - done));
            if (n == 0) throw new InvalidDataException();
            done += n;
        }
        if (inflate.ReadByte() != -1) throw new InvalidDataException();
        return bytes;
    }
    public void Dispose() => reader.Dispose();
}
