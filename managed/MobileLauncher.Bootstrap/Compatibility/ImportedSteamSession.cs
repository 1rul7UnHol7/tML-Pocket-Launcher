using System.Reflection;
using MonoMod.Cil;
using MonoMod.RuntimeDetour;
using System.Runtime.InteropServices;

namespace MobileLauncher.Bootstrap.Compatibility;

/// <summary>One game process owns one Steamworks.NET client and its manual callback loop.</summary>
internal static class ImportedSteamSession
{
    private const BindingFlags Static = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static;
    private const uint Tml = 1281930;

    internal static bool Connect(Assembly game, List<IDisposable> hooks)
    {
        var directory = Environment.GetEnvironmentVariable("TML_STEAM_CLIENT");
        var api = Environment.GetEnvironmentVariable("TML_STEAM_API");
        if (string.IsNullOrEmpty(directory) || string.IsNullOrEmpty(api) ||
            Environment.GetEnvironmentVariable("SteamAppId") != "1281930" ||
            Environment.GetEnvironmentVariable("TML_DEDICATED_SERVER") == "1" ||
            RuntimeInformation.ProcessArchitecture != Architecture.Arm64)
            return false;

        var stage = "libraries";
        var initialized = false;
        MethodInfo? shutdown = null;
        var start = hooks.Count;
        try
        {
            // Process lifetime includes callbacks during game shutdown.
            NativeLibrary.Load(Path.Combine(directory, "libsteamclient.so"));
            var handle = NativeLibrary.Load(api);
            var sdk = Assembly.Load("Steamworks.NET");
            NativeLibrary.SetDllImportResolver(sdk, (name, _, _) => name == "steam_api" ? handle : IntPtr.Zero);
            Type TypeOf(string name) => sdk.GetType("Steamworks." + name, true)!;
            var steam = TypeOf("SteamAPI");
            var init = steam.GetMethod("Init", Static, Type.EmptyTypes)!;
            shutdown = steam.GetMethod("Shutdown", Static, Type.EmptyTypes)!;
            stage = "interface binding";
            BindLegacyInterfaces(handle, TypeOf("SteamClient"), TypeOf("CSteamAPIContext"), hooks);
            stage = "initialization";
            initialized = init.Invoke(null, null) is true;
            if (!initialized)
            {
                stage = "interface availability";
                throw new InvalidOperationException();
            }

            stage = "online user and application";
            var id = TypeOf("SteamUtils").GetMethod("GetAppID", Static)!.Invoke(null, null)!;
            var appId = (uint)id.GetType().GetField("m_AppId")!.GetValue(id)!;
            bool Subscribed(uint value) => TypeOf("SteamApps").GetMethod("BIsSubscribedApp", Static)!
                .Invoke(null, [Activator.CreateInstance(id.GetType(), value)]) is true;
            if (appId != Tml || TypeOf("SteamUser").GetMethod("BLoggedOn", Static)!.Invoke(null, null) is not true ||
                !Subscribed(Tml) || !Subscribed(105600))
                throw new InvalidOperationException();

            stage = "game integration";
            // The first call from CoreSocialModule consumes the initialization above. Calling Init
            // twice would leak a reference in Steamworks.NET manual dispatch.
            var claimed = 0;
            hooks.Add(new RuntimeMethodHook(init, (_, next) => Interlocked.Exchange(ref claimed, 1) == 0 ? true : next()));
            // Desktop migration looks for Terraria's separate cloud directory in the Linux filesystem.
            // Keep normal RemoteStorage calls without importing or rewriting legacy saves.
            var migrate = game.GetType("Terraria.Social.Steam.CoreSocialModule", true)!
                .GetMethod("PortFilesToCurrentStructure", Static, Type.EmptyTypes);
            if (migrate != null) hooks.Add(new RuntimeMethodHook(migrate, (_, _) => null));
            var setAppId = game.GetType("Terraria.ModLoader.Engine.Steam", true)!.GetMethod("SetAppId", Static)!;
            hooks.Add(new RuntimeMethodHook(setAppId, (args, next) => id.Equals(args[0]) ? null : next()));
            Console.WriteLine("[DeckSteam] Steamworks.NET online for tModLoader");
            return true;
        }
        catch (Exception error)
        {
            Console.WriteLine($"[DeckSteam] Offline at {stage}: {error.GetBaseException().GetType().Name}");
            while (hooks.Count > start)
            {
                hooks[^1].Dispose();
                hooks.RemoveAt(hooks.Count - 1);
            }
            if (initialized) shutdown?.Invoke(null, null);
            else if (stage == "interface availability" || stage == "initialization")
            {
                // A failed managed context can leave native SteamAPI initialized without a dispatcher.
                var native = Assembly.Load("Steamworks.NET").GetType("Steamworks.NativeMethods");
                native?.GetMethod("SteamAPI_Shutdown", Static)?.Invoke(null, null);
            }
            return false;
        }
    }

    // SDK 1.64 removed these two dedicated exports. Request the exact same versioned
    // interfaces through ISteamClient. Steamworks.NET still checks every returned pointer.
    private static void BindLegacyInterfaces(IntPtr api, Type client, Type context, List<IDisposable> hooks)
    {
        var generic = client.GetMethod("GetISteamGenericInterface", Static)!;
        var missing = new[] { "GetISteamGameSearch", "GetISteamMusicRemote" }
            .Where(name => !NativeLibrary.TryGetExport(api, "SteamAPI_ISteamClient_" + name, out _))
            .ToArray();
        if (missing.Length == 0) return;
        hooks.Add(new ILHook(context.GetMethod("Init", Static, Type.EmptyTypes)!, il =>
        {
            // SteamClient023 matches the method order of SDK 1.64's flat ISteamClient exports.
            // Keep the individual interfaces requested by the game's own bindings.
            foreach (var op in il.Body.Instructions)
                if (op.Operand is string version && version == "SteamClient021")
                    op.Operand = "SteamClient023";
                else if (op.Operand is Mono.Cecil.MethodReference target && target.DeclaringType.FullName == client.FullName &&
                    missing.Contains(target.Name) && target.Parameters.Count == 3)
                    op.Operand = il.Import(generic);
        }));
    }

    internal static void ReportModules(Assembly game)
    {
        var social = game.GetType("Terraria.Social.SocialAPI", true)!;
        bool Loaded(string field) => social.GetField(field, Static)?.GetValue(null) != null;
        Console.WriteLine($"[DeckSteam] Friends={Loaded("Friends")} Cloud={Loaded("Cloud")} Network={Loaded("Network")} SteamAchievements={Loaded("Achievements")}");
    }
}
