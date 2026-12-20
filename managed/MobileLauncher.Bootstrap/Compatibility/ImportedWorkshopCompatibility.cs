using System.Reflection;
using Mono.Cecil;
using Mono.Cecil.Cil;
using MonoMod.Cil;
using MonoMod.RuntimeDetour;

namespace MobileLauncher.Bootstrap.Compatibility;

/// <summary>Keeps tML's local workshop metadata without loading the desktop Steam API.</summary>
internal static class ImportedWorkshopCompatibility
{
    private const BindingFlags Flags = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static;

    internal static void InstallModSync(Assembly game, List<IDisposable> hooks)
    {
        var explain = game.GetType("Terraria.ModLoader.ModNet")?.GetMethod("MakeDownloadModExplanation", Flags);
        var state = game.GetType("Terraria.Social.Steam.WorkshopHelper+WorkshopSearchReturnState");
        if (explain == null || state?.IsEnum != true || !Enum.TryParse(state, "SearchFailed", out var failed))
            return;

        hooks.Add(new ILHook(explain, il =>
        {
            var cursor = new ILCursor(il);
            if (!cursor.TryGotoNext(i => i.OpCode == OpCodes.Call && i.Operand is MethodReference method &&
                method.FullName ==
                    "Terraria.Social.Steam.WorkshopHelper/WorkshopSearchReturnState " +
                    "Terraria.Social.Steam.WorkshopHelper/QueryHelper/AQueryInstance::TryGetModDownloadItem(" +
                    "System.String,Terraria.ModLoader.UI.ModBrowser.ModDownloadItem&)"))
                return;

            // The download prompt maps a failed lookup to UnableToVerify and asks the
            // player whether to accept the server's file. No desktop Steam client is available.
            cursor.Remove();
            cursor.Emit(OpCodes.Ldnull);
            cursor.Emit(OpCodes.Stind_Ref); // out item = null
            cursor.Emit(OpCodes.Pop);       // mod name
            cursor.Emit(OpCodes.Ldc_I4, Convert.ToInt32(failed));
        }));
    }

    /// <summary>
    /// Prevents Steamworks.NET client/server probe P/Invokes from hitting missing libsteam_api.so
    /// when desktop Steam is disabled on Android; mods see uninitialized Steamworks as on desktop SocialMode.None.
    /// </summary>
    internal static void InstallSteamworksGuards(List<IDisposable> hooks)
    {
        Assembly? steamworks = null;
        try
        {
            steamworks = AppDomain.CurrentDomain.GetAssemblies()
                .FirstOrDefault(a => string.Equals(a.GetName().Name, "Steamworks.NET", StringComparison.OrdinalIgnoreCase))
                ?? Assembly.Load("Steamworks.NET");
        }
        catch
        {
            return;
        }

        if (steamworks == null) return;

        var targets = new (string TypeName, string MethodName)[]
        {
            ("Steamworks.SteamAPI", "IsSteamRunning"),
            ("Steamworks.SteamAPI", "Init"),
            ("Steamworks.SteamAPI", "InitSafe"),
            ("Steamworks.SteamAPI", "GetHSteamUser"),
            ("Steamworks.SteamAPI", "GetHSteamPipe"),
            ("Steamworks.SteamGameServer", "GetHSteamUser"),
            ("Steamworks.SteamGameServer", "GetHSteamPipe"),
        };

        int guarded = 0;
        foreach (var (typeName, methodName) in targets)
        {
            var method = steamworks.GetType(typeName)?.GetMethod(methodName, Flags, null, Type.EmptyTypes, null);
            if (method == null || method.ReturnType == typeof(void)) continue;
            try
            {
                hooks.Add(new ILHook(method, il =>
                {
                    var cursor = new ILCursor(il);
                    if (method.ReturnType == typeof(bool))
                    {
                        cursor.Emit(OpCodes.Ldc_I4_0);
                        cursor.Emit(OpCodes.Ret);
                        return;
                    }
                    if (method.ReturnType.IsValueType)
                    {
                        var local = new VariableDefinition(il.Import(method.ReturnType));
                        il.Body.Variables.Add(local);
                        il.Body.InitLocals = true;
                        cursor.Emit(OpCodes.Ldloca, local);
                        cursor.Emit(OpCodes.Initobj, il.Import(method.ReturnType));
                        cursor.Emit(OpCodes.Ldloc, local);
                        cursor.Emit(OpCodes.Ret);
                    }
                }));
                guarded++;
            }
            catch (Exception ex)
            {
                Console.WriteLine($"[ImportedGame] Optional Steamworks guard skipped for {typeName}.{methodName}: {ex.Message}");
            }
        }
        if (guarded > 0)
            Console.WriteLine($"[ImportedGame] Guarded {guarded} Steamworks.NET native probe(s) (no desktop Steam).");
    }

    internal static void Initialize(Type workshop)
    {
        foreach (var name in new[] { "SteamClient", "SteamAvailable" })
        {
            var property = workshop.GetProperty(name, Flags)
                ?? throw new NotSupportedException($"This tML version is missing {workshop.FullName}.{name}.");
            property.SetValue(null, false);
        }
        var tags = workshop.GetMethod("InitializeModTags", Flags, null, Type.EmptyTypes, null)
            ?? throw new NotSupportedException($"This tML version is missing workshop tag initialization.");
        tags.Invoke(null, null);
        Console.WriteLine("[ImportedGame] Workshop downloads are managed by the launcher; desktop Steam API is disabled.");
    }
}
