using System.Reflection;
using System.Runtime.Loader;
using MobileLauncher.Bootstrap.Platform;
using MobileLauncher.Bootstrap.Runtime;
using MobileLauncher.Host;

if (Environment.GetEnvironmentVariable("TML_STUDIO_ANALYSIS") == "1" && args.Length == 3)
{
    using var resolver = new GameAssemblyResolver(args[0]);
    return EditorLanguage.Run(args[0], args[1], args[2]);
}

if (Environment.GetEnvironmentVariable("TML_STUDIO_BUILD") == "1" && args.Length == 5)
{
    using var compilerResolver = new GameAssemblyResolver(args[0], GameAssemblyResolver.BundledCompatibilityDirectory);
    return MobileLauncher.Bootstrap.Compatibility.EditorModBuild.Run(args[0], args[1], args[2], args[3], args[4]);
}

var gameRoot = Environment.GetEnvironmentVariable("TML_ANDROID_GAME_ROOT")
    ?? Directory.GetCurrentDirectory();
var cacheRoot = Environment.GetEnvironmentVariable("TML_ANDROID_CACHE")
    ?? Path.Combine(gameRoot, "cache");
var assemblyPath = Environment.GetEnvironmentVariable("TML_TMODLOADER_ASSEMBLY")
    ?? throw new InvalidOperationException("No imported tModLoader package was selected.");
var contentRoot = Environment.GetEnvironmentVariable("TML_ANDROID_CONTENT")
    ?? throw new InvalidOperationException("No imported Terraria Content directory was selected.");

Directory.CreateDirectory(cacheRoot);
RuntimeLogging.Initialize(gameRoot);
Environment.SetEnvironmentVariable("TML_ANDROID_FILES", gameRoot);

// The launcher ships its own Android detour libraries, independently of the game package.
var compatibilityRoot = GameAssemblyResolver.BundledCompatibilityDirectory;
Environment.SetEnvironmentVariable("MONOMOD_PATH", compatibilityRoot);
AssemblyLoadContext.Default.Resolving += (_, name) =>
{
    var path = Path.Combine(compatibilityRoot, name.Name + ".dll");
    return File.Exists(path) ? AssemblyLoadContext.Default.LoadFromAssemblyPath(path) : null;
};

var isAndroid = OperatingSystem.IsAndroid() ||
    !string.IsNullOrEmpty(Environment.GetEnvironmentVariable("ANDROID_ROOT"));
IAndroidBridge bridge = isAndroid && Environment.GetEnvironmentVariable("TML_DEDICATED_SERVER") != "1"
    ? new JniAndroidBridge(gameRoot, cacheRoot)
    : new NullAndroidBridge(gameRoot, cacheRoot);

if (bridge is JniAndroidBridge && int.TryParse(Environment.GetEnvironmentVariable("TML_ANDROID_SDK_INT"), out int sdk) && sdk >= 37)
{
    AppContext.SetData("MobileLauncher.RequestLocalNetwork", (Action)(() =>
    {
        const string permission = "android.permission.ACCESS_LOCAL_NETWORK";
        if (!bridge.HasPermission(permission)) bridge.RequestPermission(permission, 8888);
    }));
}

try
{
    if (!File.Exists(assemblyPath) || !Directory.Exists(Path.Combine(contentRoot, "Images")))
    {
        throw new InvalidOperationException("The imported tModLoader or Terraria package is incomplete.");
    }

    bridge.SetStartupStatus("Loading", "Starting tModLoader...", 34);
    return new MobileLauncher.Bootstrap.GameBootstrap(bridge).LaunchManagedGame(assemblyPath, args);
}
catch (Exception exception)
{
    Console.Error.WriteLine($"Imported tModLoader startup failed: {exception}");
    bridge.SetStartupStatus("Startup failed", exception.ToString(), 0);
    return 1;
}
