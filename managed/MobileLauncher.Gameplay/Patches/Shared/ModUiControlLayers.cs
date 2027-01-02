using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.UI;

namespace MobileJoystick;

public sealed partial class MobileExternalUiSystem
{
    // Keep only identifiers for the picker. Opening the editor often closes the
    // inventory window, and we must not retain a mod's UI objects across reloads.
    private static readonly HashSet<ModUiTarget> knownWindows = new();
    private static readonly HashSet<ModUiTarget> knownLayers = new();
    private static readonly Dictionary<string, string> namedOwners = new(StringComparer.Ordinal);
    internal const string UnknownMod = "?";
    private static readonly Dictionary<ModUiTarget, int> modLayerIndices = new();
    private static readonly HashSet<string> drawnWindowLayers = new(StringComparer.Ordinal);
    private static readonly ControlLayerPlan controlLayers = new();
    private static readonly List<MobileControlButton> loweredButtons = new();
    private static readonly List<MobileControlStick> loweredSticks = new();

    private static void RememberWindow(ModUiTarget window)
    {
        if (window.Valid && knownWindows.Count < 1024) knownWindows.Add(window);
    }

    private static bool IsModUiLayer(GameInterfaceLayer layer) =>
        layer.ScaleType != InterfaceScaleType.Game && modLayers.Contains(layer)
        && !string.IsNullOrWhiteSpace(layer.Name);

    private static string LayerOwner(GameInterfaceLayer layer)
    {
        // Named wrappers are often recreated every frame. Cache only names that
        // include the actual owner, never ambiguous names such as "Panel".
        if (namedOwners.TryGetValue(layer.Name, out var cached)) return cached;
        string owner = MobileMenuSystem.GetLayerModName(layer) ?? UnknownMod;
        if (layer.Name.Length > owner.Length && layer.Name[owner.Length] == ':'
            && layer.Name.StartsWith(owner, StringComparison.Ordinal) && namedOwners.Count < 4096)
            namedOwners[layer.Name] = owner;
        return owner;
    }

    internal static HashSet<ModUiTarget> WindowChoices()
    {
        var choices = new HashSet<ModUiTarget>(knownWindows);
        choices.UnionWith(knownLayers);
        return choices;
    }

    internal static bool WasObserved(ModUiTarget target) => knownWindows.Contains(target);

    internal static void ResetControlLayers()
    {
        controlLayers.Clear();
        modLayerIndices.Clear();
        drawnWindowLayers.Clear();
        loweredButtons.Clear();
        loweredSticks.Clear();
    }

    // Inventory drop targets stay interactive even when the overlay is hidden.
    // Outside the inventory only inspect layers above explicitly lowered controls.
    internal static void RecordLowered(MobileControlButton button) => loweredButtons.Add(button);
    internal static void RecordLowered(MobileControlStick stick) => loweredSticks.Add(stick);

    internal static bool NeedsSpriteHits(GameInterfaceLayer layer) =>
        (Main.playerInventory || loweredButtons.Count != 0 || loweredSticks.Count != 0) && IsModUiLayer(layer)
        && silkyLayerType?.IsInstanceOfType(layer) != true && !drawnWindowLayers.Contains(layer.Name);

    internal static bool CoversLoweredControl(Vector2 point, int order)
    {
        foreach (var button in loweredButtons)
            if (button.Contains(point) && ControlOrder(button.Id, keyboard: MobileKeyboardButton.IsDedicated(button)) < order) return true;
        foreach (var stick in loweredSticks)
            if (Vector2.DistanceSquared(point, stick.Center) <= stick.Radius * stick.Radius && ControlOrder(stick.Id) < order) return true;
        return false;
    }

    internal static int ControlGap(string id) => controlLayers.GapFor(id);

    internal static int ControlOrder(string id, bool keyboard = false)
    {
        int fallback = !keyboard && MobileJoystickSystem.ControlsDrawnInLayer
            && layerOrder.TryGetValue(MobileJoystickSystem.ControlsLayerName, out int hud) ? hud : int.MaxValue;
        return controlLayers.OrderFor(id, fallback);
    }

    internal static bool CoversControl(Vector2 point, int order)
    {
        if (order == int.MaxValue) return false;
        if (Main.playerInventory && layerOrder.TryGetValue("Vanilla: Inventory", out int inventory)
            && inventory > order && (MobileInventorySystem.BlocksControl(point) || MobileNativeInventorySlots.Contains(point)))
            return true;
        return HasPanelAbove(point, order);
    }

    internal static IReadOnlyList<int> PlanControlLayers(List<GameInterfaceLayer> layers, bool defaultAboveAll)
    {
        ResetControlLayers();
        BeginControlCoverage();
        var config = MobileJoystickConfig.Instance;
        var controls = MobileJoystickLayout.GetCustomPreset(config)?.Controls;
        var priority = config?.PanelPriority ?? MobilePanelPriority.Smart;
        bool place = !Main.gameMenu && !Main.hideUI && !Main.mapFullscreen && !Main.ingameOptionsWindow
            && !Main.inFancyUI && !StargazingTouch.Active && Main.hasFocus
            && (MobileJoystickInput.EnabledThisFrame || MobileJoystickInput.InventoryGameplayControls || MobileJoystickInput.ShowNpcControls)
            && (priority == MobilePanelPriority.Panels || Main.playerInventory && priority == MobilePanelPriority.Smart
                || controls?.Exists(c => c.ModUiLayer != null) == true);

        // The interface lists have just been swapped. These are the last
        // completed window draws, before pause or an editor can obscure them.
        foreach (var panel in visibleRoots)
        {
            var owner = PanelOwner(panel.Root, panel.LayerName);
            if (owner != null) RememberWindow(new(owner, panel.LayerName, panel.Root.GetType().FullName));
            if (place && panel.Available) drawnWindowLayers.Add(panel.LayerName);
        }
        foreach (var panel in visibleLegacyBounds)
        {
            if (panel.ModName != null) RememberWindow(new(panel.ModName, panel.Name));
            if (place) drawnWindowLayers.Add(panel.Name);
        }
        if (place)
            foreach (var cell in previousCells) drawnWindowLayers.Add(cell.Layer);

        // UI-only bookkeeping layers can be registered ahead of the inventory
        // even when the actual window is drawn after it (e.g. Magic Storage).
        int inventory = place && Main.playerInventory ? layers.FindIndex(l => l.Name == "Vanilla: Inventory") : -1;
        for (int i = 0; i < layers.Count; i++)
        {
            var layer = layers[i];
            if (!IsModUiLayer(layer)) continue;
            if (silkyLayerType?.IsInstanceOfType(layer) == true)
            {
                if (silkyUi?.Invoke(layer) is not { } ui || silkyRoot?.Invoke(ui) is not { } root) continue;
                var target = new ModUiTarget(SilkyLayerModName(layer) ?? UnknownMod, layer.Name, root.GetType().FullName);
                RememberWindow(target);
                if (place && layer.Active && silkyEnabled?.Invoke(root) == true) controlLayers.Observe(i, target);
                continue;
            }
            // Register even sprite-only, temporarily closed or uneditable layers.
            // This list is independent of the layout editor's adapter registry.
            var raw = new ModUiTarget(LayerOwner(layer), layer.Name);
            if (knownLayers.Count < 4096 && raw.Valid) knownLayers.Add(raw);
            if (!place || !layer.Active) continue;
            modLayerIndices[raw] = i;
            modLayerIndices[new(null, layer.Name)] = i;
            // Keep early layers available as explicit targets, without letting
            // an invisible input hook put the whole HUD behind vanilla slots.
            controlLayers.Observe(i, raw, includeInAll: i >= inventory || drawnWindowLayers.Contains(layer.Name));
        }
        if (!place) return controlLayers.Gaps;
        foreach (var panel in visibleRoots)
        {
            if (!panel.Available) continue;
            string owner = PanelOwner(panel.Root, panel.LayerName);
            if (owner == null) continue;
            // Shared frameworks may register the layer on behalf of a consumer.
            if (modLayerIndices.TryGetValue(new(owner, panel.LayerName), out int index)
                || modLayerIndices.TryGetValue(new(null, panel.LayerName), out index))
                controlLayers.Observe(index, new ModUiTarget(owner, panel.LayerName, panel.Root.GetType().FullName));
        }
        controlLayers.SetPriority(priority, Main.playerInventory, inventory);
        if (controls != null)
            foreach (var control in controls)
                controlLayers.Place(control.Id, control.ModUiLayer, defaultAboveAll);
        return controlLayers.Gaps;
    }

}
