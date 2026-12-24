using System.Buffers.Binary;
using System.IO.Compression;
using System.Text;

namespace MobileLauncher.SaveCore;

// TagIO wire format, tML 1.4.4. Read plain tags without initializing ModType serializers.
// WorldIO places 0header first. Stop at its terminator instead of inflating tile data.
internal sealed class TagReader(Stream input, int budget, CancellationToken ct)
{
    private static readonly UTF8Encoding Utf8 = new(false, true);
    private int nodes = 500_000;
    private int left = budget;
    private int heap = 48 << 20;
    private readonly byte[] bytes = new byte[8];

    public static Dictionary<string, object> Read(string file, CancellationToken ct) => Open(file, false, ct);
    public static Dictionary<string, object> ReadWorldHeader(string file, CancellationToken ct) => Open(file, true, ct);

    private static Dictionary<string, object> Open(string path, bool header, CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        using var file = File.OpenRead(path);
        if (file.Length < 4 || file.Length > (header ? 512L : 16L) << 20) throw new InvalidDataException();
        var packed = file.ReadByte() == 31 && file.ReadByte() == 139;
        uint expected = 0;
        if (packed && !header) {
            file.Seek(-4, SeekOrigin.End);
            Span<byte> tail = stackalloc byte[4];
            file.ReadExactly(tail);
            expected = BinaryPrimitives.ReadUInt32LittleEndian(tail);
        }
        file.Position = 0;
        using var zip = packed ? new GZipStream(file, CompressionMode.Decompress, true) : null;
        using var buffer = new BufferedStream((Stream?)zip ?? file, 32768);
        int limit = (header ? 2 : 32) << 20;
        var reader = new TagReader(buffer, limit, ct);
        if (reader.Byte() != 10) throw new InvalidDataException();
        reader.Text();
        if (header && (reader.Byte() != 10 || reader.Text() != "0header")) throw new InvalidDataException("Missing world header");
        var tag = reader.Compound(0);
        if (!header && (buffer.ReadByte() != -1 || packed && expected != limit - reader.left)) throw new InvalidDataException();
        return tag;
    }

    private void Charge(int size)
    {
        if (size < 0 || size > heap) throw new InvalidDataException("Tag memory limit");
        heap -= size;
    }

    private void Take(Span<byte> target)
    {
        ct.ThrowIfCancellationRequested();
        if (target.Length > left) throw new InvalidDataException();
        left -= target.Length;
        input.ReadExactly(target);
    }
    private ReadOnlySpan<byte> Number(int size) { Take(bytes.AsSpan(0, size)); return bytes.AsSpan(0, size); }
    private byte Byte() => Number(1)[0];
    private int Int() => BinaryPrimitives.ReadInt32BigEndian(Number(4));
    private int Count(int max)
    {
        var n = Int();
        return n >= 0 && n <= max ? n : throw new InvalidDataException("Invalid tag length");
    }
    private string Text()
    {
        var size = BinaryPrimitives.ReadUInt16BigEndian(Number(2));
        Charge(32 + size * 3);
        var data = new byte[size];
        Take(data);
        return Utf8.GetString(data);
    }
    private Dictionary<string, object> Compound(int depth)
    {
        Charge(192);
        var values = new Dictionary<string, object>(StringComparer.Ordinal);
        for (var kind = Byte(); kind != 0; kind = Byte()) {
            Charge(96);
            if (!values.TryAdd(Text(), Value(kind, depth + 1))) throw new InvalidDataException("Duplicate tag");
        }
        return values;
    }
    private object Value(byte kind, int depth)
    {
        if (--nodes < 0 || depth > 48) throw new InvalidDataException("Tag complexity limit");
        Charge(32);
        switch (kind) {
            case 1: return Byte();
            case 2: return BinaryPrimitives.ReadInt16BigEndian(Number(2));
            case 3: return Int();
            case 4: return BinaryPrimitives.ReadInt64BigEndian(Number(8));
            case 5: return BinaryPrimitives.ReadSingleBigEndian(Number(4));
            case 6: return BinaryPrimitives.ReadDoubleBigEndian(Number(8));
            case 7:
                int size = Count(left); Charge(size);
                var raw = new byte[size]; Take(raw); return raw;
            case 8: return Text();
            case 9:
                byte type = Byte();
                int count = Count(Math.Min(nodes, left));
                if (type > 11 || type == 0 && count != 0) throw new InvalidDataException();
                Charge(count * 8);
                var list = new List<object>(count);
                for (int i = 0; i < count; i++) list.Add(Value(type, depth + 1));
                return list;
            case 10: return Compound(depth);
            case 11:
                int length = Count(left / 4); Charge(length * 4);
                var array = new int[length];
                for (int i = 0; i < length; i++) array[i] = Int();
                return array;
            default: throw new InvalidDataException("Unsupported tag kind");
        }
    }
}
