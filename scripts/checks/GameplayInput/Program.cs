using MobileJoystick;
using ReLogic.Graphics;

// Run after scripts/build/prepare-game-references.ps1 with dotnet run -c Release --project scripts/checks/GameplayInput.
TestChat();
Console.WriteLine("Gameplay input checks passed.");

static void Require(bool condition, string reason)
{
    if (!condition) throw new Exception(reason);
}

static void TestChat()
{
    string draft = File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "Fixtures", "draft.txt")).TrimEnd();
    DynamicSpriteFont MakeFont(float width)
    {
        var font = new DynamicSpriteFont(0, 12, '?');
        foreach (char c in draft + "|?")
            font.SpriteCharacters[c] = new(null, default, default, new(0, width, 0));
        return font;
    }
    var cache = new ChatInputText();
    foreach (var font in new[] { MakeFont(2), MakeFont(4) })
    foreach (float scale in new[] { 1f, 1.5f })
    foreach (int width in Enumerable.Range(1, 50))
    foreach (bool caret in new[] { true, false })
    {
        var text = caret ? draft + "|" : draft;
        var expected = System.Globalization.StringInfo.ParseCombiningCharacters(text)
            .Select(i => text[i..]).FirstOrDefault(s => font.MeasureString(s).X * scale <= width) ?? text[^1..];
        Require(cache.Fit(font, draft, caret, scale, width) == expected, "Wrong draft suffix");
    }
    var current = MakeFont(2);
    var longText = new string('x', 500);
    var plain = cache.Fit(current, longText, false, 1, 40);
    var caretText = cache.Fit(current, longText, true, 1, 40);
    Require(ReferenceEquals(plain, cache.Fit(current, longText, false, 1, 40)), "Repeated plain clipping");
    Require(ReferenceEquals(caretText, cache.Fit(current, longText, true, 1, 40)), "Repeated cursor clipping");
    Require(cache.Fit(current, "🌙", false, 1, 1) == "🌙", "Split final grapheme");
    cache.Clear();
    Require(cache.Fit(current, "", false, 1, 2) == "", "Empty draft");
}
