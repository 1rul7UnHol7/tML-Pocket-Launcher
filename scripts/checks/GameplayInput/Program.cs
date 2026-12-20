using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input.Touch;
using MobileJoystick;
using MobileLauncher.Bootstrap.Compatibility;
using MobileLauncher.Bootstrap.Platform;
using ReLogic.Graphics;
using static Microsoft.Xna.Framework.Input.Touch.TouchLocationState;

// Run after scripts/build/prepare-game-references.ps1 with dotnet run -c Release --project scripts/checks/GameplayInput.
TestTouchEdges();
TestChat();
await TestPump();
Console.WriteLine("Gameplay input checks passed.");

static void Require(bool condition, string reason)
{
    if (!condition) throw new Exception(reason);
}

static void TestTouchEdges()
{
    var buffer = new TouchEdgeBuffer();
    var sample = new Dictionary<int, TouchLocation>();
    var queued = new HashSet<int>();
    void Poll()
    {
        sample.Clear();
        queued.Clear();
        buffer.Sample(sample, queued);
    }
    void Record(int id, TouchLocationState state, float x) => buffer.Record(new(id, state, new(x, 0)));

    Record(0, Pressed, 1);
    Record(-7, Pressed, 10);
    Record(0, Released, 2);
    Record(0, Pressed, 3);
    Record(-7, Invalid, 11);
    Record(0, Released, 4);
    for (int x = 1; x <= 4; x++)
    {
        Poll();
        Require(sample[0].Position.X == x && sample[0].State == (x % 2 == 1 ? Pressed : Released), "Tap order");
        Require(queued.Contains(0) == (x < 4), "Reused ID must not borrow a later motion");
        if (x == 1) Require(sample[-7].State == Pressed, "Concurrent press");
        if (x == 2) Require(sample[-7].State == Invalid, "Concurrent cancellation");
    }
    Require(buffer.Count == 0, "Replayed edge");

    Record(4, Released, 0);
    for (int i = 0; i < 100; i++)
    {
        Record(1, Pressed, i);
        Record(1, Released, i);
        Require(buffer.Count <= 64, "Unbounded backlog");
    }
    Poll();
    Require(sample[4].State == Released && sample[1].State == Pressed, "Overflow orphaned a contact");
    buffer.Clear();
    Poll();
    Require(sample.Count == 0 && queued.Count == 0, "Reset retained a tap");

    var menu = new SingleTouchMouse();
    menu.SetMenuPage(0, null);
    menu.Record(1, Pressed, Vector2.One, false);
    menu.Record(1, Released, Vector2.One, false);
    Require(menu.Sample(true, 1).Value.Pressed && menu.Sample(true, 1).Value.Pressed, "Title draw gate");
    Require(!menu.Sample(true, 2).Value.Pressed, "Title release");
    menu.Record(1, Pressed, Vector2.Zero, false);
    menu.SetMenuPage(2, null);
    Require(menu.Sample(true)?.Pressed != true, "Press crossed a page boundary");
}

static void TestChat()
{
    const string draft = "ab🌙e\u0301中xyz";
    static DynamicSpriteFont MakeFont(float width)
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

static async Task TestPump()
{
    var bridge = DispatchProxy.Create<IAndroidBridge, TestBridge>();
    var fake = (TestBridge)bridge;
    using (var proxy = AndroidPlatformServiceProxy.TryConfigure(typeof(Program).Assembly, bridge))
    {
        var services = (ReLogic.OS.IAndroidPlatformServices)proxy;
        var text = new System.Text.StringBuilder();
        services.AddImeTextListener(c => text.Append(c));
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(5));
        while (text.Length < 2)
        {
            await Task.Delay(10, timeout.Token);
            services.PumpImeEvents();
        }
        Require(text.ToString() == "ok" && fake.Attempts >= 3, "Event pump lost IME text after retry");
    }
    int attempts = fake.Attempts;
    await Task.Delay(100);
    Require(fake.Attempts == attempts, "Pump continued after disposal");
}
public class TestBridge : DispatchProxy
{
    public int Attempts;
    public readonly AndroidEventQueue Queue = new();

    protected override object Invoke(MethodInfo method, object[] args)
    {
        if (method.Name == "get_Events") return Queue;
        if (method.Name != "PumpEvents") throw new NotSupportedException(method.Name);
        int n = Interlocked.Increment(ref Attempts);
        if (n <= 2) throw new IOException("Injected bridge interruption");
        if (n == 3)
        {
            Queue.Enqueue(new AndroidInputEvent(AndroidInputEventKind.Text, Text: "ok"));
        }
        return null;
    }
}

namespace ReLogic.OS
{
    public interface IAndroidPlatformServices
    {
        void AddImeTextListener(Action<char> listener);
        bool PumpImeEvents();
    }

    public static class AndroidPlatformServices
    {
        public static void Configure(IAndroidPlatformServices services) { }
    }
}
