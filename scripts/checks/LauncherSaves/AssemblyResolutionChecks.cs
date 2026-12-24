using System.Reflection;
using System.Reflection.Emit;
using System.Runtime.CompilerServices;
using MobileLauncher.Bootstrap.Runtime;

internal static class AssemblyResolutionChecks
{
    public static void Run(DirectoryInfo game)
    {
        var compat = game.CreateSubdirectory("compat");
        var lookup = new GameAssemblyLookup(game.FullName, compat.FullName);
        var root = Write(game, "FNA", 1);
        Expect(lookup, "FNA", 1, root);

        // If the root hit had built the index, this later library would be missing.
        var libraries = game.CreateSubdirectory("Libraries");
        var exact = Write(libraries.CreateSubdirectory("new"), "FNA", 2);
        Write(libraries.CreateSubdirectory("old"), "FNA", 1);
        var preferred = Write(compat, "FNA", 3);
        Expect(lookup, "FNA", 2, exact);
        Expect(lookup, "FNA", 3, preferred);
        Expect(lookup, "FNA", 4, preferred);
        Expect(lookup, "FNA", 0, preferred);

        Write(game, "Library", 2, reference: true);
        Write(libraries.CreateSubdirectory("ref"), "Library", 2);
        var runtime = Write(libraries.CreateSubdirectory("runtime"), "Library", 1);
        var saves = new GameAssemblyLookup(game.FullName, skipRefDirectories: true);
        Expect(saves, "FNA", 2, exact);
        Expect(saves, "FNA", 4, root);
        Expect(saves, "Library", 2, runtime);
        Expect(saves, "Missing", 1, null);

        var signed = Request("FNA", 1);
        signed.SetPublicKeyToken([1, 2, 3, 4, 5, 6, 7, 8]);
        if (saves.FindAssemblyPath(signed) != null) throw new Exception("Accepted a mismatched public key token.");
        Console.WriteLine("Assembly resolution OK");
    }

    private static AssemblyName Request(string name, int major) =>
        new(name) { Version = new Version(major, 0, 0, 0) };

    private static void Expect(GameAssemblyLookup lookup, string name, int major, string? expected)
    {
        var actual = lookup.FindAssemblyPath(Request(name, major));
        if (actual != expected) throw new Exception($"Expected {expected} for {name} v{major}, got {actual}.");
    }

    private static string Write(DirectoryInfo directory, string name, int major, bool reference = false)
    {
        var builder = new PersistedAssemblyBuilder(Request(name, major), typeof(object).Assembly);
        builder.DefineDynamicModule(name);
        if (reference)
        {
            var constructor = typeof(ReferenceAssemblyAttribute).GetConstructor(Type.EmptyTypes)!;
            builder.SetCustomAttribute(new CustomAttributeBuilder(constructor, []));
        }
        var path = Path.Combine(directory.FullName, name + ".dll");
        builder.Save(path);
        return path;
    }
}
