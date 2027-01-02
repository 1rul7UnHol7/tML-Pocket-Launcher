using System;
using System.Collections.Generic;
using Newtonsoft.Json.Linq;
using Terraria.Localization;

namespace MobileJoystick;

internal static class MobileControlsText
{
    private static readonly Lazy<JObject> English = new(() => Load("en-US"));
    private static readonly Lazy<JObject> Chinese = new(() => Load("zh-Hans"));
    private static readonly Lazy<JObject> Russian = new(() => Load("ru-RU"));
    private static readonly Lazy<JObject> Spanish = new(() => Load("es-ES"));
    private static readonly Lazy<JObject> Portuguese = new(() => Load("pt-BR"));

    private static JObject Load(string culture) => JObject.Parse(Hjson.HjsonValue.Parse(
        UiTextureAssets.ReadText($"Localization/{culture}_Mods.MobileJoystick.hjson")).ToString()).Value<JObject>("UI");

    internal static string LegacyName(string key) => Chinese.Value.Value<string>(key);

    private static readonly Lazy<HashSet<string>> DashNames = new(() =>
        new HashSet<string>(LegacyName("LegacyDashAliases").Split('|'), StringComparer.Ordinal));

    internal static bool IsLegacyDash(string name) => DashNames.Value.Contains(name);

    private static readonly Lazy<HashSet<string>> TouchNames = new(() =>
    {
        var names = new HashSet<string>(StringComparer.Ordinal);
        foreach (var catalog in new[] { English, Chinese, Russian, Spanish, Portuguese })
            names.Add(catalog.Value.Value<string>("Touch"));
        return names;
    });

    internal static bool IsTouchName(string name) => TouchNames.Value.Contains(name);

    internal static string Get(string key, params object[] arguments) =>
        Format(Language.ActiveCulture?.Name, key, arguments);

    internal static string Format(string culture, string key, params object[] arguments)
    {
        var catalog = culture switch
        {
            "zh-Hans" => Chinese,
            "ru-RU" => Russian,
            "es-ES" => Spanish,
            "pt-BR" => Portuguese,
            _ => English
        };
        string value = catalog.Value.Value<string>(key) ?? English.Value.Value<string>(key) ?? key;
        return arguments.Length == 0 ? value : string.Format(value, arguments);
    }
}
