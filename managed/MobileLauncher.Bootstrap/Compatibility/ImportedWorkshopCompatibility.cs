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
