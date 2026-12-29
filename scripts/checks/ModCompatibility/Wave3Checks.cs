using System.Reflection;
using System.Runtime.CompilerServices;
using Microsoft.Xna.Framework;
using MobileJoystick;
using MonoMod.RuntimeDetour;
using Newtonsoft.Json.Linq;
using Terraria;
using Terraria.GameContent.UI.Elements;
using Terraria.UI;

internal static class Wave3Checks
{
    private sealed class ScaledWidget : UIElement
    {
        public float ImageScale = 1.5f;
        public float TextScale = 2.0f;
    }

    internal static void Run(Action<bool, string> check)
    {
        TestResolveZeroAlloc(check);
        TestLauncherControlCache(check);
        TestActionItemCacheAndAutopause(check);
        TestExternalUiElementScaleAccessors(check);
        TestLayerOrderClearAndRecapture(check);
        TestSavedLayoutOwnersSameCountReplacement(check);
    }

    private static void TestResolveZeroAlloc(Action<bool, string> check)
    {
        var bindings = new Dictionary<string, List<string>>(StringComparer.Ordinal) {
            ["Jump"] = new() { "Space" },
            ["MouseLeft"] = new() { "Mouse1" },
            ["ModA/Primary"] = new() { "mouse1" },
            ["ModB/Secondary"] = new() { "Mouse2", "Q" }
        };
        var results = new List<string>(4);
        LauncherControlBindings.ResolveInto("Mouse1", bindings, results);
        check(results.Count == 2 && results.Contains("MouseLeft") && results.Contains("ModA/Primary"),
            "ResolveInto matches case-insensitively across all bindings");

        long before = GC.GetAllocatedBytesForCurrentThread();
        for (int i = 0; i < 500; i++) {
            LauncherControlBindings.ResolveInto("Mouse1", bindings, results);
        }
        long allocated = GC.GetAllocatedBytesForCurrentThread() - before;
        check(allocated == 0, $"ResolveInto must allocate 0 bytes on repeated calls (got {allocated})");

        var toggleControl = new JObject {
            ["type"] = "radialmenu",
            ["sectors"] = new JArray(
                new JObject { ["keycode"] = "ACTION_Jump" },
                new JObject { ["keycode"] = "ACTION_ToggleGameControls" })
        };
        var noToggleControl = new JObject {
            ["type"] = "joystick",
            ["joystickKeys"] = new JArray("KEYBOARD_W", "KEYBOARD_D", "KEYBOARD_S", "KEYBOARD_A")
        };
        check(LauncherControlBindings.HasKey(toggleControl, "ACTION_ToggleGameControls"),
            "HasKey detects nested sector keycode");
        check(!LauncherControlBindings.HasKey(noToggleControl, "ACTION_ToggleGameControls"),
            "HasKey returns false when toggle key absent");
        check(LauncherControlBindings.HasKey(noToggleControl, "KEYBOARD_D"),
            "HasKey detects joystickKeys entry");

        var button = new MobileControlButton(MobileControlAction.Jump, "Jump", Vector2.Zero, 24f,
            launcher: new MobileLauncherControl { Data = toggleControl });
        check(button.Launcher.HasVisibilityToggle, "Cached launcher HasVisibilityToggle detects sector toggle");
        toggleControl["sectors"]![1]!["keycode"] = "ACTION_Chat";
        button.Launcher.InvalidateCache();
        check(!button.Launcher.HasVisibilityToggle, "InvalidateCache updates HasVisibilityToggle after mutation");
    }

    private static void TestLauncherControlCache(Action<bool, string> check)
    {
        var control = new MobileLauncherControl {
            Data = new JObject {
                ["type"] = "button",
                ["shape"] = "POLYGON",
                ["width"] = 0.25f,
                ["height"] = 0.5f,
                ["rotation"] = 90f,
                ["isVisible"] = true,
                ["polygonPoints"] = new JArray(
                    new JObject { ["x"] = 0f, ["y"] = 0f },
                    new JObject { ["x"] = 1f, ["y"] = 0f },
                    new JObject { ["x"] = 0f, ["y"] = 1f })
            }
        };

        check(control.Dimensions(100f) == new Vector2(25f, 50f), "Cached Dimensions returns expected vector");
        Vector2 local = control.Local(new Vector2(10f, 0f), Vector2.Zero);
        check(MathF.Abs(local.X) < 0.01f && MathF.Abs(local.Y + 10f) < 0.01f,
            "Cached cos/sin rotation matches Matrix.CreateRotationZ(-90 deg)");
        // With rotation=90°, delta=(+30,-30) rotates by -90° to (-30,-30) => uv=(0.2,0.2) inside triangle (0,0)-(1,0)-(0,1).
        check(control.Contains(new Vector2(80f, 20f), new Vector2(50f, 50f), new Vector2(100f, 100f)),
            "Cached polygon hit test accepts point inside rotated triangle");
        // delta=(-30,+30) rotates by -90° to (+30,+30) => uv=(0.8,0.8) outside triangle.
        check(!control.Contains(new Vector2(20f, 80f), new Vector2(50f, 50f), new Vector2(100f, 100f)),
            "Cached polygon hit test rejects point outside rotated triangle");

        // In-place mutation + explicit InvalidateCache must refresh cached values.
        control.Data["width"] = 0.4f;
        control.Data["isVisible"] = false;
        control.Data["rotation"] = 0f;
        control.InvalidateCache();
        check(control.Dimensions(100f) == new Vector2(40f, 50f), "InvalidateCache refreshes width");
        check(!control.Flag("isVisible", true), "InvalidateCache refreshes isVisible");
        check(control.Local(new Vector2(10f, 0f), Vector2.Zero) == new Vector2(10f, 0f),
            "InvalidateCache refreshes rotation trig");

        // Replacing Data reference must automatically invalidate cache.
        control.Data = new JObject { ["type"] = "button", ["width"] = 0.1f, ["height"] = 0.2f };
        check(control.Dimensions(100f) == new Vector2(10f, 20f), "Data setter invalidates cache automatically");
    }

    private static void TestActionItemCacheAndAutopause(Action<bool, string> check)
    {
        bool savedMenu = Main.gameMenu;
        bool savedPaused = Main.gamePaused;
        int savedMyPlayer = Main.myPlayer;
        uint savedTick = Main.GameUpdateCount;
        Player[] savedPlayers = Main.player;
        int healCalls = 0, grappleCalls = 0, manaCalls = 0;

        using var healHook = new Hook(
            typeof(Player).GetMethod(nameof(Player.QuickHeal_GetItemToUse), BindingFlags.Public | BindingFlags.Instance)!,
            (Func<Player, Item>)(_ => { healCalls++; return new Item(); }));
        using var grappleHook = new Hook(
            typeof(Player).GetMethod(nameof(Player.QuickGrapple_GetItemToUse), BindingFlags.Public | BindingFlags.Instance)!,
            (Func<Player, Item>)(_ => { grappleCalls++; return new Item(); }));
        using var manaHook = new Hook(
            typeof(Player).GetMethod(nameof(Player.QuickMana_GetItemToUse), BindingFlags.Public | BindingFlags.Instance)!,
            (Func<Player, Item>)(_ => { manaCalls++; return new Item(); }));

        uint fakeTick = 100;
        using var tickHook = new Hook(
            typeof(Main).GetProperty(nameof(Main.GameUpdateCount), BindingFlags.Public | BindingFlags.Static)!.GetGetMethod()!,
            (Func<uint>)(() => fakeTick));
        void SetTick(uint value) => fakeTick = value;

        try {
            Main.player = new Player[256];
            Main.player[0] = new Player();
            Main.myPlayer = 0;
            Main.gameMenu = false;
            Main.gamePaused = false;
            SetTick(100);
            MobileControlArtwork.ClearCache();

            var h1 = MobileControlArtwork.GetActionItem(MobileControlAction.Heal);
            var h2 = MobileControlArtwork.GetActionItem(MobileControlAction.Heal);
            var g1 = MobileControlArtwork.GetActionItem(MobileControlAction.Grapple);
            var g2 = MobileControlArtwork.GetActionItem(MobileControlAction.Grapple);
            var m1 = MobileControlArtwork.GetActionItem(MobileControlAction.Mana);
            var m2 = MobileControlArtwork.GetActionItem(MobileControlAction.Mana);
            check(healCalls == 1 && grappleCalls == 1 && manaCalls == 1,
                "GetActionItem caches Grapple/Heal/Mana within the same unpaused tick");
            check(ReferenceEquals(h1, h2) && ReferenceEquals(g1, g2) && ReferenceEquals(m1, m2),
                "GetActionItem returns identical cached Item references within a tick");

            // Next tick invalidates cache.
            SetTick(101);
            _ = MobileControlArtwork.GetActionItem(MobileControlAction.Heal);
            check(healCalls == 2, "GetActionItem refreshes on the next simulation tick");

            // Autopause bypasses cache even within the same tick.
            Main.gamePaused = true;
            _ = MobileControlArtwork.GetActionItem(MobileControlAction.Heal);
            _ = MobileControlArtwork.GetActionItem(MobileControlAction.Heal);
            check(healCalls == 4, "GetActionItem bypasses cache while Main.gamePaused == true");

            // ClearCache forces fresh lookup when unpaused again.
            Main.gamePaused = false;
            MobileControlArtwork.ClearCache();
            _ = MobileControlArtwork.GetActionItem(MobileControlAction.Heal);
            check(healCalls == 5, "ClearCache invalidates cached action items");
        }
        finally {
            MobileControlArtwork.ClearCache();
            Main.gameMenu = savedMenu;
            Main.gamePaused = savedPaused;
            Main.myPlayer = savedMyPlayer;
            SetTick(savedTick);
            Main.player = savedPlayers;
        }
    }

    private static void TestExternalUiElementScaleAccessors(Action<bool, string> check)
    {
        using var recalcHook = new Hook(
            typeof(UIText).GetMethod(nameof(UIText.Recalculate), BindingFlags.Public | BindingFlags.Instance)!,
            (Action<UIText>)(_ => { }));
        var widget = new ScaledWidget();
        var text = (UIText)RuntimeHelpers.GetUninitializedObject(typeof(UIText));
        var elementsField = typeof(UIElement).GetField("Elements", BindingFlags.Instance | BindingFlags.NonPublic)!;
        elementsField.SetValue(text, new List<UIElement>());
        var textScaleField = typeof(UIText).GetField("_textScale", BindingFlags.Instance | BindingFlags.NonPublic)!;
        textScaleField.SetValue(text, 1.25f);
        widget.Append(text);
        var scaler = new ExternalUiElementScale();

        scaler.Set(widget, 2.0f);
        check(MathF.Abs(widget.ImageScale - 3.0f) < 0.001f, "Compiled getter/setter scales public ImageScale");
        check(MathF.Abs(widget.TextScale - 4.0f) < 0.001f, "Compiled getter/setter scales public TextScale");
        check(MathF.Abs((float)textScaleField.GetValue(text)! - 2.5f) < 0.001f,
            "UnsafeAccessor scales UIText._textScale");

        scaler.Restore();
        check(MathF.Abs(widget.ImageScale - 1.5f) < 0.001f, "Restore reverts public ImageScale");
        check(MathF.Abs(widget.TextScale - 2.0f) < 0.001f, "Restore reverts public TextScale");
        check(MathF.Abs((float)textScaleField.GetValue(text)! - 1.25f) < 0.001f,
            "Restore reverts UIText._textScale");

        // Ensure accessor cache does not strongly pin collectible mod Types.
        var cacheField = typeof(ExternalUiElementScale).GetField("typeAccessors", BindingFlags.Static | BindingFlags.NonPublic);
        check(cacheField != null && cacheField.FieldType.IsGenericType
            && cacheField.FieldType.GetGenericTypeDefinition() == typeof(ConditionalWeakTable<,>)
            && cacheField.FieldType.GetGenericArguments()[0] == typeof(Type),
            "ExternalUiElementScale caches accessors in ConditionalWeakTable<Type, ...>");
    }

    private static void TestLayerOrderClearAndRecapture(Action<bool, string> check)
    {
        var dialogLayer = new LegacyGameInterfaceLayer("Vanilla: NPC / Sign Dialog", () => true);
        var layers = new List<GameInterfaceLayer> { dialogLayer };
        var clearMethod = typeof(MobileExternalUiSystem).GetMethod("ClearForeignInterfaces", BindingFlags.Static | BindingFlags.NonPublic)!;
        var captureMethod = typeof(MobileExternalUiSystem).GetMethod("CaptureLayerOrder", BindingFlags.Static | BindingFlags.NonPublic)!;
        try {
            captureMethod.Invoke(null, [layers]);
            check(MobileExternalUiSystem.HasNpcDialogLayer, "CaptureLayerOrder records active NPC dialog layer");
            clearMethod.Invoke(null, null);
            check(!MobileExternalUiSystem.HasNpcDialogLayer, "ClearForeignInterfaces clears layerOrder");
            // Re-enter with the exact same List<GameInterfaceLayer> element refs/Active/Name.
            captureMethod.Invoke(null, [layers]);
            check(MobileExternalUiSystem.HasNpcDialogLayer,
                "CaptureLayerOrder must rebuild layerOrder after ClearForeignInterfaces even with identical layer refs");
        }
        finally {
            clearMethod.Invoke(null, null);
        }
    }

    private static void TestSavedLayoutOwnersSameCountReplacement(Action<bool, string> check)
    {
        var refreshMethod = typeof(MobileExternalUiSystem).GetMethod("RefreshSavedLayoutOwners", BindingFlags.Static | BindingFlags.NonPublic)!;
        var ownersField = typeof(MobileExternalUiSystem).GetField("savedLayoutOwners", BindingFlags.Static | BindingFlags.NonPublic)!;
        var owners = (HashSet<string>)ownersField.GetValue(null)!;
        var profile = new MobileInterfaceLayoutProfile {
            ExternalElements = new Dictionary<string, MobileInterfaceRegionLayout>(StringComparer.Ordinal) {
                ["ModA.UI.Panel/Box"] = new MobileInterfaceRegionLayout { CenterX = 0.5f, CenterY = 0.5f, Scale = 1.2f }
            }
        };
        using var draftHook = new Hook(
            typeof(MobileMenuSystem).GetProperty("InterfaceLayoutDraft", BindingFlags.Static | BindingFlags.NonPublic)!.GetGetMethod(true)!,
            (Func<MobileInterfaceLayoutProfile>)(() => profile));
        try {
            MobileExternalUiSystem.InvalidateSavedLayoutOwners();
            refreshMethod.Invoke(null, null);
            check(owners.Contains("ModA") && !owners.Contains("ModB"), "Initial savedLayoutOwners includes ModA");

            // Same profile, same Version, same ExternalElements reference, same Count (1 -> 1):
            profile.ExternalElements.Remove("ModA.UI.Panel/Box");
            profile.ExternalElements["ModB.Legacy/Root"] = new MobileInterfaceRegionLayout { CenterX = 0.4f, CenterY = 0.6f, Scale = 1.1f };
            MobileExternalUiSystem.InvalidateSavedLayoutOwners();
            refreshMethod.Invoke(null, null);
            check(!owners.Contains("ModA") && owners.Contains("ModB"),
                "InvalidateSavedLayoutOwners refreshes same-count ExternalElements owner replacement");
        }
        finally {
            MobileExternalUiSystem.InvalidateSavedLayoutOwners();
        }
    }
}
