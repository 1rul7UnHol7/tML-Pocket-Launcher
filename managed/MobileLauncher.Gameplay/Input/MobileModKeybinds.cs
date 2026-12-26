using System;
using System.Collections.Generic;
using System.Linq;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.GameInput;
using Terraria.Localization;

namespace MobileJoystick;

internal static class MobileModKeybinds
{
    private static readonly HashSet<string> current = new(StringComparer.Ordinal);
    private static readonly HashSet<string> previous = new(StringComparer.Ordinal);
    internal static readonly HashSet<string> HoldableRadialKeys = new(StringComparer.Ordinal) {
        "CalamityOverhaul/Onikiri_SakuraFlight", "CalamityOverhaul/Kikasa_DomainMutate",
        "CalamityOverhaul/Kikasa_TideControl", "CalamityOverhaul/RadialWheel_Key",
        // Returnal dispatches separate press/hold/release callbacks. Spirit Walker
        // requires over 60 consecutive ticks and cannot activate from a release pulse.
        "FargowiltasSouls/ActiveSkill1", "FargowiltasSouls/ActiveSkill2", "FargowiltasSouls/ActiveSkill3",
        "FargowiltasSouls/PrecisionSeal", "Redemption/SpiritWalkerKey"
    };

    // These are world actions even when selected from a touch wheel. Keep the
    // release frame for skills that distinguish a tap from a long press.
    internal static bool OverhaulWorldInput => HasSkill(current) || HasSkill(previous);
    private static bool HasSkill(HashSet<string> keys)
    {
        foreach (var key in keys) {
            if (key is "CalamityOverhaul/Legend_Domain" or "CalamityOverhaul/Legend_Teleport"
                or "CalamityOverhaul/Legend_Restart" or "CalamityOverhaul/HackTime_Toggle"
                or "CalamityOverhaul/CyberBanish_Key" or "CalamityOverhaul/CyberFreeze_Key"
                or "CalamityOverhaul/CyberwareSkill_Key" or "CalamityOverhaul/Accessory_Skills"
                || key.StartsWith("CalamityOverhaul/Onikiri_", StringComparison.Ordinal)
                || key.StartsWith("CalamityOverhaul/Kikasa_", StringComparison.Ordinal)
                || key.StartsWith("CalamityOverhaul/Halibut_", StringComparison.Ordinal)) return true;
        }
        return false;
    }

    internal struct RadialHold
    {
        private int lastSlot;
        private long started;
        internal void Update(int slot, string primary, IReadOnlyList<string> additional)
        {
            // A brief pass over a sector still leaves the release gesture free to choose another key.
            long now = Environment.TickCount64;
            if (started == 0 || slot != lastSlot) { lastSlot = slot; started = now; return; }
            if (slot < 0 || now - started < 250 || HoldableRadialKeys.Count == 0) return;
            if (HoldableRadialKeys.Contains(primary)) Hold(primary);
            if (additional != null) foreach (var key in additional)
                if (HoldableRadialKeys.Contains(key)) Hold(key);
        }
    }
    private static bool handledRecipeQuery;
    private static int cachedKeyCount = -1;
    private static string[] cachedModKeys = Array.Empty<string>();
    private static string cachedWheelCulture;
    private static int wheelRevision;
    private static string[] cachedWheelSlots = Array.Empty<string>();
    private static readonly string[] WheelPriorityTerms = {
        "Rage",
        "Adrenaline",
        "Dash",
        "Normality",
        "Rod of Harmony",
        "RodofHarmony",
        "Discord",
        "Armor Set Bonus",
        "SetBonus",
        "BossLog",
        "RecipeBrowser"
    };

    private static IEnumerable<string> ModKeys(Dictionary<string, bool>.KeyCollection keys) => keys.Where(key => key.Contains('/'));
    internal static string[] Registered => ModKeys(PlayerInput.Triggers.Current.KeyStatus.Keys)
        .OrderBy(key => key, StringComparer.Ordinal).ToArray();

    internal static IReadOnlyList<string> WheelSlots
    {
        get {
            RefreshWheel();
            return cachedWheelSlots;
        }
    }

    internal static int WheelRevision
    {
        get {
            RefreshWheel();
            return wheelRevision;
        }
    }

    private static bool SameModKeys(Dictionary<string, bool>.KeyCollection keys)
    {
        // Keep registration order separate from the sorted selection order. An exact
        // match is already known to be a mod key, so only unmatched names need a scan.
        string[] expected = cachedModKeys;
        int next = 0;
        foreach (string key in keys) {
            if (next < expected.Length && key == expected[next]) {
                next++;
                continue;
            }
            if (key.Contains('/')) return false;
        }
        return next == expected.Length;
    }

    private static void RefreshWheel()
    {
        var status = PlayerInput.Triggers.Current.KeyStatus;
        int count = status.Count;
        string culture = Language.ActiveCulture?.Name;
        if (count == cachedKeyCount && culture == cachedWheelCulture && SameModKeys(status.Keys)) return;
        string[] names = ModKeys(status.Keys).ToArray();
        cachedWheelSlots = SelectWheelSlots(names);
        cachedModKeys = names;
        cachedKeyCount = count;
        cachedWheelCulture = culture;
        wheelRevision++;
    }

    // Keep the captured selection predicate off the repeated layout/input read path.
    private static string[] SelectWheelSlots(string[] names)
    {
        if (names.Length == 0) return Array.Empty<string>();
        var registered = (string[])names.Clone();
        Array.Sort(registered, StringComparer.Ordinal);
        var chosen = new List<string>(4);
        foreach (string term in WheelPriorityTerms) {
            if (chosen.Count >= 4) break;
            string match = registered.FirstOrDefault(key =>
                !chosen.Contains(key) &&
                (key.Contains(term, StringComparison.OrdinalIgnoreCase) ||
                 DisplayNameOnly(key).Contains(term, StringComparison.OrdinalIgnoreCase)));
            if (match != null) chosen.Add(match);
        }
        for (int i = 0; i < registered.Length && chosen.Count < 4; i++) {
            if (!chosen.Contains(registered[i])) chosen.Add(registered[i]);
        }
        return chosen.ToArray();
    }

    internal static int WheelSignature => WheelRevision;

    private static string DisplayNameOnly(string key)
    {
        if (string.IsNullOrEmpty(key)) return string.Empty;
        string[] parts = key.Split('/', 2);
        if (parts.Length != 2) return key;
        string localization = $"Mods.{parts[0]}.Keybinds.{parts[1]}.DisplayName";
        return Language.Exists(localization) ? Language.GetTextValue(localization) : parts[1];
    }

    internal static string ShortLabel(string key)
    {
        string name = DisplayNameOnly(key).Trim();
        if (string.IsNullOrEmpty(name)) return "Mod";
        if (name.Contains("Rage", StringComparison.OrdinalIgnoreCase)) return "Rage";
        if (name.Contains("Adrenaline", StringComparison.OrdinalIgnoreCase)) return "Adren";
        if (name.Contains("Normality", StringComparison.OrdinalIgnoreCase)) return "Reloc";
        if (name.Contains("Harmony", StringComparison.OrdinalIgnoreCase)) return "RoH";
        if (name.Contains("Dash", StringComparison.OrdinalIgnoreCase)) return "Dash";
        return name.Length <= 8 ? name : name[..7].TrimEnd() + ".";
    }

    internal static void DrawLabel(SpriteBatch batch, string key, Vector2 center, float width, float scale, Color color)
    {
        string label = ShortLabel(key);
        scale = Math.Min(scale, width / Math.Max(1f, FontAssets.MouseText.Value.MeasureString(label).X));
        Utils.DrawBorderString(batch, label, center, color, scale, .5f, .5f);
    }

    internal static string Label(string key)
    {
        if (string.IsNullOrEmpty(key)) return MobileSettingsCatalog.Text("ModKeybind");
        int slash = key.IndexOf('/');
        return slash < 0 ? key : key[..slash] + ": " + FunctionName(key);
    }

    internal static bool IsModTrigger(string code) => code?.StartsWith("TRIGGER_", StringComparison.Ordinal) == true && code.Contains('/');

    internal static string ButtonKey(MobileControlAction action, string key, MobileLauncherControl launcher)
    {
        if (launcher != null) {
            if (launcher.Type != "button") return null;
            string binding = launcher.String("keycode");
            if (IsModTrigger(binding)) return binding[8..];
        }
        return action == MobileControlAction.ModKeybind ? key ?? "" : null;
    }

    internal static string FunctionName(string key)
    {
        if (string.IsNullOrEmpty(key)) return MobileSettingsCatalog.Text("ModKeybind");
        string[] parts = key.Split('/', 2);
        if (parts.Length != 2) return key;
        string localization = $"Mods.{parts[0]}.Keybinds.{parts[1]}.DisplayName";
        string name = Language.Exists(localization) ? Language.GetTextValue(localization) : parts[1];
        return name;
    }

    internal static void BeginFrame() { previous.Clear(); previous.UnionWith(current); current.Clear(); }
    internal static void Hold(string key)
    {
        if (!string.IsNullOrEmpty(key) && PlayerInput.Triggers.Current.KeyStatus.ContainsKey(key)) current.Add(key);
    }

    internal static void Hold(string primary, IReadOnlyList<string> additional)
    {
        Hold(primary);
        if (additional == null) return;
        for (int i = 0; i < additional.Count; i++) {
            string key = additional[i];
            if (key?.Contains('/') == true) Hold(key);
        }
    }

    internal static bool IsHeld(string key) => !string.IsNullOrEmpty(key) && current.Contains(key);

    internal static bool WasTouchPressed(string key) => current.Contains(key) && !previous.Contains(key);

    // Runs before Player.Update/ProcessTriggers, with native keyboard input intact.
    internal static void Apply()
    {
        if (current.Count == 0 && previous.Count == 0) return;
        var triggers = PlayerInput.Triggers;
        const string query = "RecipeBrowser/QueryHoveredItem";
        if (!current.Contains(query)) handledRecipeQuery = false;
        else if (!previous.Contains(query)) handledRecipeQuery = MobileExternalUiSystem.QueryHighlightedRecipe();
        foreach (string key in current) {
            if (key == query && handledRecipeQuery) continue;
            ApplyKey(triggers, key, heldNow: true);
        }
        foreach (string key in previous)
            if (!current.Contains(key)) ApplyKey(triggers, key, heldNow: false);
    }

    private static void ApplyKey(TriggersPack triggers, string key, bool heldNow)
    {
        if (!triggers.Current.KeyStatus.TryGetValue(key, out bool physical)) return;
        bool down = physical || heldNow;
        bool old = triggers.Old.KeyStatus.TryGetValue(key, out bool value) && value;
        triggers.Current.KeyStatus[key] = down;
        triggers.JustPressed.KeyStatus[key] = down && !old;
        triggers.JustReleased.KeyStatus[key] = !down && old;
    }

    internal static void Reset() {
        handledRecipeQuery = false;
        current.Clear();
        previous.Clear();
        cachedKeyCount = -1;
        cachedModKeys = Array.Empty<string>();
        cachedWheelCulture = null;
        unchecked { wheelRevision++; }
        cachedWheelSlots = Array.Empty<string>();
    }
}
