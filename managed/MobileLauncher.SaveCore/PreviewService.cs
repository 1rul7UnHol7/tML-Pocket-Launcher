using System.Text.Json.Nodes;

namespace MobileLauncher.SaveCore;

// Called only after the local launcher host has authenticated the request.
public sealed class PreviewService(string privateRoot, string cacheRoot)
{
    private readonly SemaphoreSlim maps = new(1);
    private readonly SemaphoreSlim small = new(2);
    private readonly Dictionary<string, CancellationTokenSource> jobs = new();

    public bool Cancel(string id)
    {
        lock (jobs) {
            if (!jobs.TryGetValue(id, out var job)) return false;
            job.Cancel();
            return true;
        }
    }

    public async Task<JsonObject> RunAsync(string method, JsonObject args, string id)
    {
        if (args["schemaVersion"]?.GetValue<int>() != 1 || !Guid.TryParseExact(id, "D", out _)) throw new InvalidDataException();
        var gate = method == "preview.v1.map" ? maps : small;
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(gate == maps ? 110 : 30));
        lock (jobs) {
            if (jobs.Count >= 32 || !jobs.TryAdd(id, timeout)) throw new InvalidOperationException("Too many preview tasks");
        }
        try {
            await gate.WaitAsync(timeout.Token);
            try {
                var result = await Task.Run(() => Run(method, args, timeout.Token), timeout.Token);
                timeout.Token.ThrowIfCancellationRequested();
                result["requestId"] = id;
                result["schemaVersion"] = 1;
                result["instanceId"] = args["instanceId"]!.GetValue<string>();
                return result;
            } finally { gate.Release(); }
        } finally { lock (jobs) jobs.Remove(id); }
    }

    private static string DirectoryAt(string path)
    {
        var a = File.GetAttributes(path);
        if ((a & (FileAttributes.Directory | FileAttributes.ReparsePoint)) != FileAttributes.Directory) throw new InvalidDataException();
        return path;
    }

    private string Instance(JsonObject args)
    {
        // Android resolves the active instance, supplies the shared *base* only after checking storage permission.
        string root = privateRoot;
        if (args["sharedBase"] is JsonValue value) {
            string path = value.GetValue<string>();
            if (!Path.IsPathFullyQualified(path) || Path.GetFullPath(path) != path || Path.GetFileName(path) != "tML Pocket Launcher" ||
                !File.Exists(Path.Combine(path, ".tml-pocket-storage"))) throw new InvalidDataException();
            root = DirectoryAt(path);
        }
        string id = args["instanceId"]!.GetValue<string>();
        if (id != "default") {
            if (!Guid.TryParseExact(id,"D",out _)) throw new InvalidDataException();
            root = DirectoryAt(Path.Combine(DirectoryAt(Path.Combine(root, "instances")), id));
        }
        return DirectoryAt(Path.Combine(root, "userdata"));
    }

    private static (long Length,long Ticks)? Stamp(string file, long max, bool optional)
    {
        try {
            var a = File.GetAttributes(file);
            if ((a & (FileAttributes.ReparsePoint | FileAttributes.Directory)) != 0) throw new InvalidDataException();
            var info = new FileInfo(file);
            if (info.Length < 1 || info.Length > max) throw new InvalidDataException();
            return (info.Length, info.LastWriteTimeUtc.Ticks);
        } catch (FileNotFoundException) when (optional) { return null; }
    }

    private JsonObject Run(string method, JsonObject args, CancellationToken ct)
    {
        string data = Instance(args);
        string cache = Path.Combine(cacheRoot, "savecore-v1");
        if (method is "preview.v1.resources" or "preview.v1.map") DirectoryAt(Directory.CreateDirectory(cache).FullName);
        if (method == "preview.v1.resources") {
            var keys = args["keys"]!.AsArray();
            var language = args["language"]!.GetValue<string>();
            if (keys.Count > 384 || language.Length > 32) throw new InvalidDataException();
            return ModResources.Read(data, cache, keys.Select(k => k!.GetValue<string>()).ToArray(), language, ct);
        }
        bool player = method == "preview.v1.player";
        if (!player && method is not ("preview.v1.world" or "preview.v1.map")) throw new InvalidDataException();
        string name = args["entryId"]!.GetValue<string>();
        if (name.Length is < 5 or > 255 || name.IndexOfAny(['/', '\\', '\0']) >= 0 ||
            !name.EndsWith(player ? ".plr" : ".wld", StringComparison.OrdinalIgnoreCase)) throw new InvalidDataException();
        string folder = DirectoryAt(Path.Combine(data, player ? "Players" : "Worlds"));
        string primary = Path.Combine(folder, name);
        string companion = Path.ChangeExtension(primary,player ? ".tplr" : ".twld");
        var max = (player ? 16L : 512L) << 20;
        var file = Stamp(primary, max, false);
        var side = Stamp(companion, max, true);
        var extra = side == null ? null : companion;
        var result = player ? PlayerReader.Read(primary, extra, ct) : method == "preview.v1.world"
            ? WorldReader.Read(primary, extra, ct) : WorldReader.Map(primary, extra, cache, ct, args["modsHash"]?.GetValue<string>());
        if (file != Stamp(primary, max, false) || side != Stamp(companion, max, true)) throw new IOException("Save changed");
        return result;
    }
}
