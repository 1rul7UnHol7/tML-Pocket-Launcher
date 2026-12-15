using System.Reflection;
using System.Runtime.Loader;
using System.Text.Json.Nodes;

namespace MobileLauncher.Stores;

// A collectible context keeps Terraria statics separate from the store host and other instances.
// No SDL entry point, mod assembly or game loop is started.
internal sealed class SaveService : AssemblyLoadContext
{
    private readonly string game;
    private readonly Dictionary<string, string> libraries;
    private readonly Func<JsonObject, JsonObject> manage;
    private static SaveService? active;
    private readonly string key;

    private SaveService(string game, string key) : base(isCollectible: true)
    {
        this.game = game;
        this.key = key;
        libraries = Directory.EnumerateFiles(Path.Combine(game, "Libraries"), "*.dll", SearchOption.AllDirectories)
            .Where(p => !p.Contains("/ref/") && !p.Contains("\\ref\\"))
            .GroupBy(Path.GetFileNameWithoutExtension, StringComparer.OrdinalIgnoreCase)
            .ToDictionary(g => g.Key!, g => g.First(), StringComparer.OrdinalIgnoreCase);
        var worker = LoadFromAssemblyPath(Path.Combine(AppContext.BaseDirectory, "MobileLauncher.Saves.dll"));
        manage = worker.GetType("MobileLauncher.Saves.Library", true)!.GetMethod("Run")!
            .CreateDelegate<Func<JsonObject, JsonObject>>();
    }

    protected override Assembly? Load(AssemblyName name)
    {
        if (name.Name == "tModLoader") return LoadFromAssemblyPath(Path.Combine(game, "tModLoader.dll"));
        if (name.Name is null || name.Name.StartsWith("System.") || name.Name == "System") return null;
        return libraries.TryGetValue(name.Name, out var path) ? LoadFromAssemblyPath(path) : null;
    }

    // Program serializes save requests through its gate.
    internal static JsonObject Run(JsonObject request)
    {
        var game = request["game"]!.GetValue<string>();
        var dll = new FileInfo(Path.Combine(game, "tModLoader.dll"));
        var key = $"{dll.FullName}|{dll.Length}|{dll.LastWriteTimeUtc.Ticks}|{request["root"]}";
        if (active?.key != key)
        {
            active?.Unload();
            active = null;
            active = new SaveService(game, key);
        }
        return active.manage(request);
    }
}
