internal static class LocaleFixtures
{
    private static readonly Dictionary<string, string> Values = System.Text.Json.JsonSerializer.Deserialize<Dictionary<string, string>>(
        File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "Fixtures", "zh-CN.json")))!;

    internal static string Get(string key) => Values[key];
}
