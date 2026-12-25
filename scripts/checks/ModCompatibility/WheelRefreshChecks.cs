using System.Reflection;
using MobileJoystick;
using Mono.Cecil;
using MonoMod.Cil;
using MonoMod.RuntimeDetour;
using Terraria.GameInput;
using Terraria.Localization;

internal static class WheelRefreshChecks
{
    internal static void Run(Action<bool, string> check)
    {
        var savedTriggers = PlayerInput.Triggers;
        var culture = typeof(LanguageManager).GetProperty(nameof(LanguageManager.ActiveCulture))!;
        var originalCulture = Language.ActiveCulture;
        const BindingFlags flags = BindingFlags.NonPublic | BindingFlags.Static;
        var validation = typeof(MobileModKeybinds).GetMethod("SameModKeys", flags)!;
        int visits = 0, scans = 0, hashes = 0, comparisons = 0;

        // Count only the production validation loop in this test process, not dictionary
        // writes, localization, sorting or test-side checks of the result.
        void CountValidation(ILContext il)
        {
            var c = new ILCursor(il);
            while (c.TryGotoNext(MoveType.After, i => i.Operand is MethodReference { Name: "get_Current" or "Contains" or "GetHashCode" or "op_Equality" }))
            {
                var method = (MethodReference)c.Prev.Operand;
                if (method.Name == "get_Current" && method.DeclaringType.Name == "Enumerator")
                    c.EmitDelegate<Action>(() => visits++);
                if (method.Name == "Contains" && method.DeclaringType.FullName == "System.String")
                    c.EmitDelegate<Action>(() => scans++);
                if (method.Name == "GetHashCode") c.EmitDelegate<Action>(() => hashes++);
                if (method.Name == "op_Equality" && method.DeclaringType.FullName == "System.String")
                    c.EmitDelegate<Action>(() => comparisons++);
            }
        }

        try
        {
            var pack = PlayerInput.Triggers = new TriggersPack();
            var keys = pack.Current.KeyStatus;
            keys.Clear();
            for (int i = 0; i < 64; i++) keys.Add($"Builtin{i}", false);
            string[] priority = ["OwnerZ/Rage", "OwnerA/Adrenaline", "OwnerC/Dash", "OwnerD/Normality"];
            foreach (var key in priority) keys.Add(key, false);
            for (int i = 251; i >= 0; --i) keys.Add($"LargeExampleMod{i % 12}/AbilityNumber{i:D3}", false);
            MobileModKeybinds.Reset();
            _ = MobileModKeybinds.WheelSlots;
            MobileModKeybinds.Reset();
            long start = GC.GetAllocatedBytesForCurrentThread();
            var slots = MobileModKeybinds.WheelSlots;
            long cold = GC.GetAllocatedBytesForCurrentThread() - start;
            int revision = MobileModKeybinds.WheelRevision;
            check(slots.SequenceEqual(priority), "The wheel follows skill priority, not registration or sort order.");

            void Poll(int iterations)
            {
                for (int i = 0; i < iterations; i++) {
                    keys[priority[2]] = (i & 1) != 0;
                    if (MobileModKeybinds.WheelSignature != revision || MobileModKeybinds.WheelRevision != revision)
                        throw new InvalidOperationException("Changing pressed states must leave the wheel intact.");
                }
            }
            Poll(120);
            // No probes attached for allocation measurements. Measure the same number of
            // reads again with the IL counters active to separate the two costs.
            start = GC.GetAllocatedBytesForCurrentThread();
            Poll(120);
            long warm = GC.GetAllocatedBytesForCurrentThread() - start;
            Console.WriteLine($"[Wheel] Uninstrumented bytes: initial selection={cold}, 240 warm reads={warm}");
            check(warm == 0, "Reading an unchanged wheel must not allocate a selection closure.");
            using (var probe = new ILHook(validation, CountValidation)) {
                foreach (int iterations in new[] { 60, 120 }) {
                    visits = scans = hashes = comparisons = 0;
                    Poll(iterations);
                    Console.WriteLine($"[Wheel] {iterations * 2} reads: visits={visits}, slash scans={scans}, hashes={hashes}, comparisons={comparisons}");
                    check(hashes == 0 && scans == iterations * 2 * 64 && comparisons == visits,
                        "Validate names exactly and scan only the unmatched built-in names for a slash.");
                    check(visits == iterations * 2 * keys.Count && ReferenceEquals(slots, MobileModKeybinds.WheelSlots),
                        "All current registrations must be checked without replacing the slots.");
                }
            }

            keys.Remove("Builtin0"); keys.Add("BuiltinReplacement", false);
            check(MobileModKeybinds.WheelRevision == revision, "Same-count changes to non-mod names do not change the wheel.");
            keys.Remove(priority[2]); keys.Add(new string(priority[2].AsSpan()), false);
            check(MobileModKeybinds.WheelRevision == revision, "Identical text in another string object does not invalidate the wheel.");
            CheckReplacement(pack, priority[2], check);
            check(MobileModKeybinds.WheelSignature == ++revision, "A same-count change increments the revision exactly once.");
            keys.Remove("LargeExampleMod0/AbilityNumber000"); keys.Add("BuiltinExtra", false);
            check(MobileModKeybinds.WheelRevision == ++revision, "Removing even the last unselected mod trigger invalidates the registration set.");
            keys.Remove("BuiltinExtra"); keys.Add("Last/NewAbility", false);
            check(MobileModKeybinds.WheelRevision == ++revision, "Adding a mod trigger in a former non-mod slot refreshes the wheel.");
            var alternate = originalCulture?.Name == "fr-FR" ? GameCulture.CultureName.English : GameCulture.CultureName.French;
            culture.SetValue(LanguageManager.Instance, GameCulture.FromCultureName(alternate));
            check(MobileModKeybinds.WheelRevision == ++revision && MobileModKeybinds.WheelSignature == revision,
                "Culture changes refresh once even with identical keys.");
            keys.Clear();
            check(MobileModKeybinds.WheelSlots.Count == 0 && MobileModKeybinds.WheelRevision == ++revision,
                "An empty registration set cannot retain old slots.");
            string[] mixed = ["Z/Other", "Jump", "Z/Dash", "M/Spell", "A/Dash", "B/Action", "Up"];
            foreach (string key in mixed) keys.Add(key, false);
            string[] expected = ["A/Dash", "B/Action", "M/Spell", "Z/Dash"];
            check(MobileModKeybinds.WheelSlots.SequenceEqual(expected) && MobileModKeybinds.WheelRevision == ++revision,
                "Ordinal priority ties and fallback order ignore unrelated built-in keys.");
            keys.Clear();
            foreach (string key in mixed.Reverse()) keys.Add(key, false);
            check(MobileModKeybinds.WheelRevision == ++revision && MobileModKeybinds.WheelSlots.SequenceEqual(expected),
                "Reordering the key table refreshes once but preserves the sorted selection.");
            MobileModKeybinds.Reset();
            check(MobileModKeybinds.WheelRevision == 1 && MobileModKeybinds.WheelSlots.SequenceEqual(expected),
                "A reset must select from the current registration table again.");
        }
        finally
        {
            MobileModKeybinds.Reset();
            PlayerInput.Triggers = savedTriggers;
            culture.SetValue(LanguageManager.Instance, originalCulture);
        }
    }

    private static void CheckReplacement(TriggersPack pack, string oldKey, Action<bool, string> check)
    {
        const string next = "Replacement/Dash";
        var profile = new PlayerInputProfile("WheelCheck");
        var keyboard = profile.InputModes[InputMode.Keyboard] = new KeyConfiguration();
        var oldBindings = keyboard.KeyStatus[oldKey] = new();
        var newBindings = keyboard.KeyStatus[next] = new();
        var config = new MobileJoystickConfig { ControlLayout = MobileControlLayoutMode.Simple };
        var assigned = new MobileAssignedKeybinds();
        var sync = typeof(MobileAssignedKeybinds).GetMethod("SyncLayout", BindingFlags.Instance | BindingFlags.NonPublic)!
            .CreateDelegate<Action<MobileJoystickConfig, PlayerInputProfile, string>>(assigned);
        try {
            sync(config, profile, "en-US");
            check(oldBindings is ["Touch"] && newBindings.Count == 0, "Publish the original wheel selection.");
            pack.Current.KeyStatus.Remove(oldKey);
            pack.Current.KeyStatus.Add(next, false);
            sync(config, profile, "en-US");
            check(oldBindings.Count == 0 && newBindings is ["Touch"] && MobileModKeybinds.WheelSlots[2] == next,
                "A same-count replacement must move the published touch binding immediately.");
            MobileModKeybinds.BeginFrame();
            MobileModKeybinds.Hold(MobileModKeybinds.WheelSlots[2]);
            MobileModKeybinds.Apply();
            check(pack.Current.KeyStatus[next] && pack.JustPressed.KeyStatus[next] && !pack.Current.KeyStatus.ContainsKey(oldKey),
                "Only the replacement key receives the touch press.");
            pack.Old.KeyStatus[next] = true;
            pack.Current.KeyStatus[next] = false;
            MobileModKeybinds.BeginFrame();
            MobileModKeybinds.Apply();
            check(!pack.JustPressed.KeyStatus[next] && pack.JustReleased.KeyStatus[next], "The replacement receives the release.");
        }
        finally { assigned.Unload(); }
        check(newBindings.Count == 0, "Unloading removes published touch bindings.");
    }
}
