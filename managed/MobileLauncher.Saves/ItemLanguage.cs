using System.Text.RegularExpressions;
using Terraria;
using Terraria.Localization;

namespace MobileLauncher.Saves;

public static partial class Library
{
    private static string? loadedCulture;

    // Loading just the embedded item dictionary avoids starting the game or any mod callbacks.
    private static void LoadItemLanguage(string? language)
    {
        string culture = language switch {
            "zh" => "zh_Hans", "es" => "es_ES", "pt" => "pt_BR", "ru" => "ru_RU",
            "de" => "de_DE", "fr" => "fr_FR", "it" => "it_IT", "pl" => "pl_PL", _ => "en_US"
        };
        if (loadedCulture == culture) return;
        void Load(string locale)
        {
            using var stream = typeof(Main).Assembly.GetManifestResourceStream($"Terraria.Localization.Content.{locale}.Items.json");
            if (stream == null) return;
            using var reader = new StreamReader(stream);
            LanguageManager.Instance.LoadLanguageFromFileTextJson(reader.ReadToEnd(), true);
        }
        Load("en_US");
        if (culture != "en_US") Load(culture);
        loadedCulture = culture;
    }

    private static string ItemText(string key, string fallback = "")
    {
        if (!Language.Exists(key)) return fallback;
        var value = Language.GetTextValue(key);
        for (int i = 0; i < 4 && value.Contains("{$"); i++)
            value = Regex.Replace(value, @"\{\$([\w.]+)\}", m => Language.Exists(m.Groups[1].Value)
                ? Language.GetTextValue(m.Groups[1].Value) : "");
        return value.Trim();
    }
}
