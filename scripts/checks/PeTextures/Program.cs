using MobileJoystick;
using ReLogic.Content;

var scratch = Directory.CreateTempSubdirectory("pe-texture-check-");
try
{
    var root = scratch.CreateSubdirectory("content");
    var images = root.CreateSubdirectory("Images");
    byte[] Pixel(int color) => [1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, (byte)color, 0, 0, 255];
    File.WriteAllBytes(Path.Combine(images.FullName, "Shared.rawimg"), Pixel(1));
    File.WriteAllBytes(Path.Combine(images.FullName, "Loose.rawimg"), Pixel(2));
    File.WriteAllBytes(Path.Combine(images.FullName, "Other.xnb"), [3]);
    File.WriteAllBytes(Path.Combine(scratch.FullName, "textures.bin"), [..Pixel(4), ..Pixel(5), ..Pixel(6)]);
    File.WriteAllLines(Path.Combine(scratch.FullName, "textures.tsv"),
        ["Images/Shared\t0\t16\t16", "Images/Packed\t16\t16\t16", "Images/Other\t32\t16\t16"]);
    using var cache = new PeTextureCache(scratch.FullName);
    var second = scratch.CreateSubdirectory("second");
    File.WriteAllBytes(Path.Combine(second.CreateSubdirectory("Images").FullName, "Shared.rawimg"), Pixel(7));
    File.WriteAllBytes(Path.Combine(images.FullName, "Other.rawimg"), Pixel(8));
    var source = new PeTextureSource([root.FullName, second.FullName], cache);

    void Check(string asset, string extension, byte[] expected, int warmupBytes)
    {
        string name = AssetPathHelper.CleanPath("Images/" + asset);
        if (source.GetExtension(name) != extension) throw new Exception($"Wrong extension for {asset}.");
        PeTextureWarmup.Last = null;
        using var stream = source.OpenStream(name + extension);
        using var copy = new MemoryStream();
        stream.CopyTo(copy);
        if (!copy.ToArray().SequenceEqual(expected)) throw new Exception($"Wrong source for {asset}.");
        if (source.GetRawLength(name) != warmupBytes || source.GetRawLength("Images/" + asset) != warmupBytes ||
            PeTextureWarmup.Last != (warmupBytes == 0 ? null : name))
            throw new Exception($"Warmup disagrees with the registered source for {asset}.");
        Console.WriteLine($"PASS {asset}");
    }

    Check("Packed", ".rawimg", Pixel(5), 16);
    Check("Other", ".xnb", [3], 0);
    Check("Shared", ".rawimg", Pixel(1), 0);
    Check("Loose", ".rawimg", Pixel(2), 0);
}
finally
{
    scratch.Delete(true);
}

namespace MobileJoystick
{
    // Observe warmup without starting the game or scheduling graphics requests.
    internal static class PeTextureWarmup
    {
        internal static string Last;
        internal static void Record(string name) => Last = name;
    }
}
