using System;
using System.Buffers;
using System.Buffers.Binary;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using Microsoft.Win32.SafeHandles;
using ReLogic.Content;

namespace MobileJoystick;

internal sealed class PeTextureCache : IDisposable
{
    private readonly record struct Entry(long Offset, int StoredLength, int RawLength);
    private readonly Dictionary<string, Entry> entries = new(StringComparer.Ordinal);
    private readonly SafeFileHandle file;

    // The largest texture in the current conversion profile is 16 MiB before its rawimg header.
    private const int MaxRawLength = 64 * 1024 * 1024 + 12;

    internal PeTextureCache(string directory)
    {
        file = File.OpenHandle(Path.Combine(directory, "textures.bin"), FileMode.Open, FileAccess.Read,
            FileShare.Read, FileOptions.RandomAccess);
        try
        {
            long fileLength = RandomAccess.GetLength(file);
            foreach (var line in File.ReadLines(Path.Combine(directory, "textures.tsv")))
            {
                string[] fields = line.Split('\t');
                if (fields.Length != 4 || !fields[0].StartsWith("Images/", StringComparison.Ordinal)
                    || !long.TryParse(fields[1], NumberStyles.None, CultureInfo.InvariantCulture, out long offset)
                    || !int.TryParse(fields[2], NumberStyles.None, CultureInfo.InvariantCulture, out int stored)
                    || !int.TryParse(fields[3], NumberStyles.None, CultureInfo.InvariantCulture, out int raw)
                    || raw < 16 || raw > MaxRawLength || stored < 1 || stored > raw || offset > fileLength - stored
                    || !entries.TryAdd(AssetPathHelper.CleanPath(fields[0]), new Entry(offset, stored, raw)))
                    throw new InvalidDataException($"Invalid PE texture index entry {fields[0]}.");
            }
            if (entries.Count == 0)
                throw new InvalidDataException("Empty PE texture index.");
        }
        catch
        {
            file.Dispose();
            throw;
        }
    }

    internal IEnumerable<string> Names => entries.Keys;
    internal int GetRawLength(string name) => entries.TryGetValue(name, out var entry) ? entry.RawLength : 0;

    private sealed class PooledMemoryStream : MemoryStream
    {
        private byte[] rented;

        internal PooledMemoryStream(byte[] buffer, int length)
            : base(buffer, 0, length, writable: false, publiclyVisible: true)
        {
            rented = buffer;
        }

        protected override void Dispose(bool disposing)
        {
            base.Dispose(disposing);
            byte[] buffer = Interlocked.Exchange(ref rented, null);
            if (buffer != null)
                ArrayPool<byte>.Shared.Return(buffer);
        }
    }

    internal Stream Open(string name)
    {
        var entry = entries[name];
        byte[] raw = ArrayPool<byte>.Shared.Rent(entry.RawLength);
        try
        {
            if (entry.StoredLength == entry.RawLength)
                ReadExactly(raw.AsSpan(0, entry.RawLength), entry.Offset);
            else
            {
                var compressed = ArrayPool<byte>.Shared.Rent(entry.StoredLength);
                try
                {
                    ReadExactly(compressed.AsSpan(0, entry.StoredLength), entry.Offset);
                    if (DecodeLz4(compressed, entry.StoredLength, raw, entry.RawLength) != entry.RawLength)
                        throw new InvalidDataException($"Invalid compressed PE texture {name}.");
                }
                finally
                {
                    ArrayPool<byte>.Shared.Return(compressed);
                }
            }

            int version = BinaryPrimitives.ReadInt32LittleEndian(raw);
            int width = BinaryPrimitives.ReadInt32LittleEndian(raw.AsSpan(4));
            int height = BinaryPrimitives.ReadInt32LittleEndian(raw.AsSpan(8));
            if (version != 1 || width <= 0 || height <= 0 || (long)width * height != (entry.RawLength - 12L) / 4
                || (entry.RawLength - 12) % 4 != 0)
                throw new InvalidDataException($"Invalid rawimg dimensions or version for {name}.");
            return new PooledMemoryStream(raw, entry.RawLength);
        }
        catch
        {
            ArrayPool<byte>.Shared.Return(raw);
            throw;
        }
    }

    private void ReadExactly(Span<byte> buffer, long offset)
    {
        while (!buffer.IsEmpty)
        {
            int read = RandomAccess.Read(file, buffer, offset);
            if (read == 0)
                throw new EndOfStreamException("Truncated PE texture cache.");
            buffer = buffer[read..];
            offset += read;
        }
    }

    [DllImport("terraria_converter", EntryPoint = "tml_pe_decode_lz4", CallingConvention = CallingConvention.Cdecl)]
    private static extern int DecodeLz4([In] byte[] source, int sourceLength, [Out] byte[] destination, int destinationLength);

    public void Dispose() => file.Dispose();
}
