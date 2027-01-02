using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace MobileLauncher.Stores.ModConfigs;

/// <summary>
/// Safely inspects a .tmod archive's compiled assembly metadata, .ctor IL field initializers,
/// and HJSON localization without loading or executing any mod code, producing the in-game
/// ModConfig schema (DisplayName, Scope, declaration-ordered Headers/Labels/Tooltips,
/// DefaultValues + C# initializers, Range/Slider/Increment, Enums with localized labels,
/// Color, and nested config objects) merged with any saved ModConfigs/*.json overrides on disk.
/// </summary>
internal static partial class TmodConfigInspector
{
    private const int MaxEntryBytes = 48 * 1024 * 1024;
    private static readonly Regex HjsonKeyValue = new(@"^\s*""?([A-Za-z0-9_.$@-]+)""?\s*:\s*(.*)$", RegexOptions.Compiled);
    private static readonly Regex BackingFieldRegex = new(@"^<(.+)>k__BackingField$", RegexOptions.Compiled);

    internal static JsonObject InspectMod(string tmodPath, string modConfigsDir, string? languageTag)
    {
        if (string.IsNullOrWhiteSpace(tmodPath) || !File.Exists(tmodPath))
            throw new FileNotFoundException("Mod .tmod file not found");

        var (modName, dllBytes, hjsonEntries) = ReadTmodPayload(tmodPath, languageTag);
        var localization = ParseHjsonFiles(hjsonEntries, modName);

        var configs = new JsonArray();
        var matchedFiles = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        if (dllBytes is { Length: > 64 })
        {
            var inspected = InspectAssemblyConfigs(dllBytes, modName, localization, modConfigsDir);
            foreach (var cfg in inspected)
            {
                var fn = cfg["fileName"]?.GetValue<string>();
                if (!string.IsNullOrEmpty(fn)) matchedFiles.Add(fn);
                configs.Add(cfg);
            }
        }

        // Also include any saved ModConfigs/<ModName>_*.json files on disk not covered by assembly scan.
        if (Directory.Exists(modConfigsDir))
        {
            foreach (var file in Directory.GetFiles(modConfigsDir, "*.json").OrderBy(f => f, StringComparer.OrdinalIgnoreCase))
            {
                var name = Path.GetFileName(file);
                var baseName = Path.GetFileNameWithoutExtension(name);
                var prefix = baseName.Split('_')[0];
                if (!prefix.Equals(modName, StringComparison.OrdinalIgnoreCase) &&
                    !baseName.Equals(modName, StringComparison.OrdinalIgnoreCase))
                    continue;
                if (!matchedFiles.Add(name)) continue;

                var (saved, rawFallback) = ReadConfig(file);
                var fields = new JsonArray();
                if (saved != null)
                {
                    foreach (var kv in saved)
                        fields.Add(FieldFromJsonValue(kv.Key, kv.Value));
                }
                configs.Add(new JsonObject
                {
                    ["className"] = baseName.Contains('_') ? baseName[(baseName.IndexOf('_') + 1)..] : baseName,
                    ["fileName"] = name,
                    ["displayName"] = Humanize(baseName.Contains('_') ? baseName[(baseName.IndexOf('_') + 1)..] : baseName),
                    ["scope"] = "ClientSide",
                    ["existsOnDisk"] = true,
                    ["fromAssembly"] = false,
                    ["fields"] = fields,
                    ["rawOnly"] = rawFallback != null,
                    ["rawJson"] = rawFallback ?? saved!.ToJsonString(new JsonSerializerOptions { WriteIndented = true })
                });
            }
        }

        return new JsonObject
        {
            ["modName"] = modName,
            ["configs"] = configs,
        };
    }
}
