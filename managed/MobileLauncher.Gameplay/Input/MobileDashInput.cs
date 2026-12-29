using System;
using System.Reflection;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

internal static class MobileDashInput
{
    private enum TapPhase { Idle, ReleaseBeforeFirst, First, ReleaseBeforeSecond, Second }
    private static TapPhase next;
    private static int direction;
    private static bool horizontalFrame, tapDown, watchVanillaStart;
    internal static string ModKeyThisFrame { get; private set; }

    internal static void Reset()
    {
        next = TapPhase.Idle;
        horizontalFrame = false;
        ModKeyThisFrame = null;
    }

    // After stick input is merged and before tML copies triggers into the local player.
    internal static void Update()
    {
        horizontalFrame = false;
        ModKeyThisFrame = null;
        bool pressed = MobileJoystickInput.WasActionPressed(MobileControlAction.Dash);
        if (!pressed && next == TapPhase.Idle) return;
        if (!MobileTouchInput.UsingTouch || !MobileJoystickInput.EnabledThisFrame || Main.gamePaused || Main.mapFullscreen || Main.playerInventory
            || Main.drawingPlayerChat || MobileJoystickInput.ControlsHidden) {
            Reset();
            return;
        }
        Player player = Main.LocalPlayer;
        if (player.talkNPC >= 0 || player.frozen || player.webbed || player.stoned || player.CCed) {
            Reset();
            return;
        }
        var triggers = PlayerInput.Triggers;
        if (next == TapPhase.Idle) {
            // Pick one route on the press edge. Never fire an extra direction tap after a hotkey.
            ModKeyThisFrame = FindModKey(player);
            if (ModKeyThisFrame != null) {
                MobileModKeybinds.Hold(ModKeyThisFrame);
                return;
            }
            float stick = MobileJoystickInput.JoystickVector.X;
            var current = triggers.Current;
            direction = Math.Abs(stick) > .25f ? Math.Sign(stick)
                : current.Right != current.Left ? (current.Right ? 1 : -1) : (player.direction < 0 ? -1 : 1);
            bool wasDown = direction < 0 ? triggers.Old.Left : triggers.Old.Right;
            next = wasDown ? TapPhase.ReleaseBeforeFirst : TapPhase.First;
        }
        // A recent real tap can make the first synthetic tap finish a vanilla double tap.
        // Stop there only when that tap started a vanilla dash. Other mods own their cooldowns.
        if (next == TapPhase.ReleaseBeforeSecond && watchVanillaStart && player.dashDelay < 0) {
            Reset();
            return;
        }
        if (next == TapPhase.First) watchVanillaStart = player.dashType > 0 && player.dashDelay == 0;
        tapDown = next is TapPhase.First or TapPhase.Second;
        horizontalFrame = true;
        next = next switch {
            TapPhase.ReleaseBeforeFirst => TapPhase.First,
            TapPhase.First => TapPhase.ReleaseBeforeSecond,
            TapPhase.ReleaseBeforeSecond => TapPhase.Second,
            _ => TapPhase.Idle
        };
    }

    internal static void ApplyHorizontalTriggers()
    {
        if (!horizontalFrame) return;
        SetTrigger(nameof(TriggersSet.Left), direction < 0 && tapDown);
        SetTrigger(nameof(TriggersSet.Right), direction > 0 && tapDown);
    }

    private static void SetTrigger(string key, bool down)
    {
        var triggers = PlayerInput.Triggers;
        bool old = triggers.Old.KeyStatus[key];
        triggers.Current.KeyStatus[key] = down;
        triggers.JustPressed.KeyStatus[key] = down && !old;
        triggers.JustReleased.KeyStatus[key] = !down && old;
    }

    // SetControls normally reapplies the held stick. Keep the intervening release frame visible.
    internal static bool HandlesHorizontalStick => horizontalFrame;

    private static string FindModKey(Player player)
    {
        var keys = PlayerInput.Triggers.Current.KeyStatus;
        string calamity = MobileCalamityUiSystem.DashKey;
        if (keys.ContainsKey(calamity) && MobileCalamityUiSystem.OwnsTouchDash(player)) return calamity;
        // Dedicated dash-key mods can also own vanilla shields and suppress their double-tap.
        string candidate = null;
        foreach (var key in keys.Keys) {
            int slash = key.IndexOf('/');
            if (slash < 0 || key == calamity) continue;
            // Match whole action names, not the mod name or unrelated keys like ToggleDash or DashSettings.
            if (!IsDashName(key[(slash + 1)..]) && !IsDashName(MobileModKeybinds.FunctionName(key))) continue;
            if (!OwnerHasDash(player, key[..slash])) continue;
            if (candidate != null) return null; // Ambiguous: use normal movement, or bind a specific mod key in the editor.
            candidate = key;
        }
        return candidate;
    }

    private static bool OwnerHasDash(Player player, string modName)
    {
        foreach (var component in player.ModPlayers) {
            if (component.Mod.Name == modName && (HasEquippedDash(component, "DashAccessoryEquipped")
                || HasEquippedDash(component, "HasDashEquipped") || HasEquippedDash(component, "HasCustomDash")))
                return true;
        }
        return false;
    }

    internal static bool HasEquippedDash(object owner, string name)
    {
        if (owner == null) return false;
        const BindingFlags flags = BindingFlags.Public | BindingFlags.Instance;
        Type type = owner.GetType();
        try {
            var field = type.GetField(name, flags);
            if (field?.FieldType == typeof(bool)) return field.GetValue(owner) is true;
            var property = type.GetProperty(name, flags, null, typeof(bool), Type.EmptyTypes, null);
            return property?.GetMethod != null && property.GetValue(owner) is true;
        } catch (TargetInvocationException) { return false; }
        catch (AmbiguousMatchException) { return false; }
    }

    private static bool IsDashName(string name)
    {
        string key = name.Replace(" ", "").Replace("_", "").ToLowerInvariant();
        return key is "dash" or "dashkey" or "dashhotkey" or "dashkeybind" or "dashdoubletapoverride" or "specialdash"
            || MobileControlsText.IsLegacyDash(key);
    }
}
