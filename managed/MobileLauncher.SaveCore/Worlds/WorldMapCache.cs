using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;
using static MobileLauncher.SaveCore.WorldReader;

namespace MobileLauncher.SaveCore;

/// WMC1: magic, 32-byte source digest, big-endian width/height/modBlocks (-1 for partial),
/// 512x512 edge-clipped blocks in X,Y order (rows inside each), SHA256 of header + blocks.
/// A stable slot per canonical source path bounds disk use across repeated world saves.
internal static class WorldMapCache
{
    internal const int MaxCells = 40_000_000;
    private const int Block = 512, Prefix = 48;
    private static readonly SemaphoreSlim Gate = new(1, 1);

    internal static JsonObject Get(string primary, string? sidecar, string cacheDir, CancellationToken ct, string? modsHash)
    {
        Gate.Wait(ct);
        try
        {
            var dir = Directory.CreateDirectory(cacheDir);
            Require(!dir.Attributes.HasFlag(FileAttributes.ReparsePoint));
            var pathKey = SHA256.HashData(Encoding.UTF8.GetBytes(Path.GetFullPath(primary)));
            string name = "world-" + Convert.ToHexStringLower(pathKey) + ".wmc";
            string path = Path.Combine(dir.FullName, name);
            if (File.Exists(path)) RegularSize(path);
            byte[] source = Fingerprint(primary, sidecar, ct);
            var palette = WorldPalette.Load(primary, sidecar == null ? null : modsHash, ct);
            byte[] key = palette.Hash == null ? source : SHA256.HashData(source.Concat(palette.Hash).ToArray());
            var header = ReadHeader(primary);
            Require((long)header.Width * header.Height <= MaxCells);
            int cells = header.Width * header.Height;
            var prefix = new byte[Prefix];
            "WMC1"u8.CopyTo(prefix);
            key.CopyTo(prefix, 4);
            BinaryPrimitives.WriteInt32BigEndian(prefix.AsSpan(36), header.Width);
            BinaryPrimitives.WriteInt32BigEndian(prefix.AsSpan(40), header.Height);
            bool hit = Valid(path, cells, prefix, ct, out int count);
            if (!hit)
            {
                var pixels = WorldTerrain.Decode(primary, header, ct);
                count = 0;
                if (sidecar != null)
                {
                    try { count = new WorldOverlay(palette).Apply(sidecar, pixels, ct); }
                    catch (Exception ex) when (ex is InvalidDataException or IOException or OverflowException or ArgumentException)
                    {
                        // Never publish a partially painted overlay after a corrupt tile stream.
                        WorldTerrain.Decode(primary, header, ct, pixels);
                        count = -1;
                    }
                }
                BinaryPrimitives.WriteInt32BigEndian(prefix.AsSpan(44), count);
                string temp = Path.Combine(dir.FullName, $".wmc-{Guid.NewGuid():N}.tmp");
                var output = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None);
                try
                {
                    using (output) WriteBlocks(output, prefix, pixels, header, ct);
                    Require(Fingerprint(primary, sidecar, ct).AsSpan().SequenceEqual(source));
                    ct.ThrowIfCancellationRequested();
                    File.Move(temp, path, true);
                }
                finally { File.Delete(temp); }
            }
            ct.ThrowIfCancellationRequested();
            var result = header.Json();
            result["file"] = name;
            result["fingerprint"] = Convert.ToHexStringLower(key);
            if (palette.Hash != null)
            {
                var colors = new JsonArray();
                foreach (int rgb in palette.Colors) colors.Add(rgb);
                result["palette"] = colors;
                result["modsHash"] = modsHash;
                result["paletteHash"] = Convert.ToBase64String(palette.Hash);
            }
            result["modBlocks"] = Math.Max(0, count);
            result["partial"] = count < 0;
            result["cacheHit"] = hit;
            return result;
        }
        finally { Gate.Release(); }
    }

    private static byte[] Fingerprint(string primary, string? sidecar, CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        if (sidecar != null) CheckSidecar(primary, sidecar);
        using var digest = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        var buffer = new byte[65536];
        // Match WorldPreviews.fingerprint / WorldPreviewCapture, including size delimiters.
        void Append(string path)
        {
            long length = RegularSize(path);
            Require(length is > 0 and <= (512L << 20));
            digest.AppendData(Encoding.ASCII.GetBytes(FormattableString.Invariant($"{length}:")));
            using var stream = File.OpenRead(path);
            HashBytes(stream, digest, length, buffer, ct);
            Require(stream.Length == length);
        }
        Append(primary);
        if (sidecar != null) Append(sidecar);
        return digest.GetHashAndReset();
    }

    private static void HashBytes(Stream stream, IncrementalHash digest, long size, byte[] buffer, CancellationToken ct)
    {
        while (size > 0)
        {
            ct.ThrowIfCancellationRequested();
            int n = (int)Math.Min(size, buffer.Length);
            stream.ReadExactly(buffer, 0, n);
            digest.AppendData(buffer, 0, n);
            size -= n;
        }
    }

    private static bool Valid(string path, int cells, byte[] expected, CancellationToken ct, out int count)
    {
        count = 0;
        if (!File.Exists(path)) return false;
        try
        {
            using var input = File.OpenRead(path);
            if (input.Length != Prefix + cells + 32) return false;
            var prefix = new byte[Prefix];
            input.ReadExactly(prefix);
            if (!prefix.AsSpan(0, 44).SequenceEqual(expected.AsSpan(0, 44))) return false;
            count = BinaryPrimitives.ReadInt32BigEndian(prefix.AsSpan(44));
            // Partial output is useful for this request, but a transient sidecar read failure
            // must not suppress a later retry for the same revision.
            if (count < 0 || count > cells * 2) return false;
            using var digest = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            digest.AppendData(prefix);
            HashBytes(input, digest, cells, new byte[65536], ct);
            var checksum = new byte[32];
            input.ReadExactly(checksum);
            return checksum.AsSpan().SequenceEqual(digest.GetHashAndReset());
        }
        catch (IOException) { return false; }
    }

    private static void WriteBlocks(Stream output, byte[] prefix, byte[] pixels, Header h, CancellationToken ct)
    {
        using var digest = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        output.Write(prefix);
        digest.AppendData(prefix);
        var block = new byte[Block * Block];
        for (int left = 0; left < h.Width; left += Block)
        for (int top = 0; top < h.Height; top += Block)
        {
            ct.ThrowIfCancellationRequested();
            int width = Math.Min(Block, h.Width - left), height = Math.Min(Block, h.Height - top);
            for (int x = 0; x < width; x++)
            {
                int pos = (left + x) * h.Height + top;
                for (int y = 0; y < height; y++) block[y * width + x] = pixels[pos++];
            }
            digest.AppendData(block, 0, width * height);
            output.Write(block, 0, width * height);
        }
        output.Write(digest.GetHashAndReset());
    }
}
