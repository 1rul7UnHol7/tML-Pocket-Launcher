using System.Reflection;
using System.Runtime.CompilerServices;
using MobileJoystick;
using MonoMod.RuntimeDetour;
using Terraria;
using Terraria.ID;
using Terraria.GameInput;
using Terraria.Localization;
using Terraria.ModLoader;

internal static class HotkeyChecks
{
    private sealed class Owner : Mod
    {
        internal string Id;
        public override string Name => Id;
    }

    private sealed class Icon : ModItem
    {
        internal string Id;
        public override string Name => Id;
    }

    internal static void TestIcons(Action<bool, string> check)
    {
        // Exercise the real matcher with interleaved tML item IDs and no game assets.
        var owners = Enumerable.Range(0, 12).Select(i => {
            var mod = (Owner)RuntimeHelpers.GetUninitializedObject(typeof(Owner));
            mod.Id = "Owner" + i;
            return mod;
        }).ToArray();
        var items = new List<Icon>();
        var modProperty = typeof(ModType).GetProperty(nameof(ModType.Mod))!;
        for (int i = 0; i < 12000; i++) {
            var item = (Icon)RuntimeHelpers.GetUninitializedObject(typeof(Icon));
            modProperty.SetValue(item, owners[i % owners.Length]);
            item.Id = (i / owners.Length) switch {
                0 => "Rocket", 1 => "Other", 2 => "Ice_Bolt", 3 => "IceBolt", _ => "Item" + i
            };
            items.Add(item);
        }

        int reads = 0, labels = 0;
        using var countHook = new Hook(typeof(ItemLoader).GetProperty(nameof(ItemLoader.ItemCount))!.GetMethod!,
            (Func<int>)(() => ItemID.Count + items.Count));
        using var itemHook = new Hook(typeof(ItemLoader).GetMethod(nameof(ItemLoader.GetItem), [typeof(int)])!,
            (Func<int, ModItem>)(id => { reads++; return items[id - ItemID.Count]; }));
        using var nameHook = new Hook(typeof(Lang).GetMethod(nameof(Lang.GetItemNameValue), [typeof(int)])!,
            (Func<int, string>)(id => { labels++; return id == ItemID.Count ? "Snow Storm" : ""; }));
        ModTypeLookup<ModItem>.Register(items[12]);
        check(ModKeybindArtwork.Resolve("Owner0/Rocket", ModKeybindArtwork.None) == null, "Explicitly disabled icon");
        check(ModKeybindArtwork.Resolve("Owner0/Rocket", "Owner0/Other") == items[12] && reads == 0,
            "A valid manual choice bypasses the registry scan");
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < 4; i++)
                check(ModKeybindArtwork.Resolve($"Owner{i}/Rocket", "") == items[i], "Match only the requested owner");
            Console.WriteLine($"[Icons] {(pass == 0 ? "cold" : "repeat")}: registry reads={reads}, localized names={labels}");
            check(reads == (pass == 0 ? items.Count : 0) && labels == (pass == 0 ? 4000 : 0), "Index once; localize only requested owners");
            reads = labels = 0;
        }
        check(ModKeybindArtwork.Resolve("Owner1/Rocket", "Owner0/Other") == items[1], "Ignore cross-owner overrides");
        check(ModKeybindArtwork.Resolve("Owner0/IceBolt", "") == null, "Tied icons fall back to text");
        check(ModKeybindArtwork.Resolve("Owner0/SnowStorm", "") == items[0], "Match localized item text");
        var choices = ModKeybindArtwork.Choices("Owner0/Rocket");
        Console.WriteLine($"[Icons] choices={choices.Length}, first={choices[0]?.Name}, second={choices[1]?.Name}");
        check(choices.Length == 1000 && choices[0] == items[0] && choices[1] == items[36], "Automatic choice first, then ordinal names");
        var manager = LanguageManager.Instance;
        var active = typeof(LanguageManager).GetProperty(nameof(LanguageManager.ActiveCulture))!;
        var original = Language.ActiveCulture;
        active.SetValue(manager, GameCulture.FromCultureName(GameCulture.CultureName.French));
        Console.WriteLine($"[Icons] culture reload: registry reads={reads}, localized names={labels}");
        check(ModKeybindArtwork.Resolve("Owner0/Rocket", "") == items[0] && labels == 1000 && reads == items.Count,
            "A new culture only rebuilds localized candidates");
        active.SetValue(manager, original);
        ModKeybindArtwork.Unload();
        reads = 0;
        items[0].Id = "Replacement";
        check(ModKeybindArtwork.Resolve("Owner0/Rocket", "") == null && reads == items.Count, "Do not keep an unloaded catalog");
        ModKeybindArtwork.Unload();
    }

    internal static void TestWheel(Action<bool, string> check)
    {
        var triggers = PlayerInput.Triggers = new TriggersPack();
        string[] first = ["ModA/Rage", "ModB/Dash", "ModC/Other", "ModD/Four"];
        foreach (string key in first) triggers.Current.KeyStatus[key] = false;
        MobileModKeybinds.Reset();
        var before = MobileModKeybinds.WheelSlots.ToArray();
        int revision = MobileModKeybinds.WheelSignature;
        check(before.Length == 4 && before[0] == "ModA/Rage" && before[1] == "ModB/Dash", "Choose the first wheel slots");
        check(MobileModKeybinds.WheelSignature == revision, "Stable wheel registration stays cached");
        triggers.Current.KeyStatus.Remove("ModA/Rage");
        triggers.Current.KeyStatus["ModX/Rage"] = false;
        var after = MobileModKeybinds.WheelSlots.ToArray();
        Console.WriteLine($"[Wheel] revision {revision}->{MobileModKeybinds.WheelSignature}: {string.Join(',', before)} -> {string.Join(',', after)}");
        check(after.Length == 4 && after[0] == "ModX/Rage" && !after.Contains("ModA/Rage"), "Same-count replacement refreshes the wheel");
        check(MobileModKeybinds.WheelSignature != revision, "Same-count replacement invalidates layout signatures");
        MobileModKeybinds.Hold("ModX/Rage");
        check(MobileModKeybinds.IsHeld("ModX/Rage") && !MobileModKeybinds.IsHeld("ModA/Rage"), "Input dispatch follows the replacement");
        MobileModKeybinds.Reset();
    }
}
