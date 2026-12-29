using System;
using System.Collections.Generic;

namespace MobileJoystick;

// Persist identities, not frame-specific indices. Some mods reuse a layer for
// several UIStates, and Silky can give completely different windows the same name.
public readonly record struct ModUiTarget(string Mod, string Layer, string Window = null)
{
    internal bool Valid => !string.IsNullOrWhiteSpace(Mod) && Mod.Length <= 256
        && !string.IsNullOrWhiteSpace(Layer) && Layer.Length <= 1024
        && (Window == null || !string.IsNullOrWhiteSpace(Window) && Window.Length <= 1024);
}

// A missing preference follows the shared priority. A missing target means all mods.
public sealed record ModUiLayerPreference(bool Above, ModUiTarget? Target = null);

internal sealed class ControlLayerPlan
{
    internal const int Default = -1;
    private readonly Dictionary<ModUiTarget, (int First, int Last)> targets = new();
    private readonly Dictionary<string, int> placements = new(StringComparer.Ordinal);
    private readonly List<int> gaps = new();
    private int first, last, automatic;

    internal ControlLayerPlan() => Clear();
    internal IReadOnlyList<int> Gaps => gaps;

    internal void Clear()
    {
        targets.Clear();
        placements.Clear();
        gaps.Clear();
        automatic = Default;
        first = int.MaxValue;
        last = -1;
    }

    internal void Observe(int index, ModUiTarget target, bool includeInAll = true)
    {
        if (includeInAll)
        {
            first = Math.Min(first, index);
            last = Math.Max(last, index);
        }
        targets[target] = targets.TryGetValue(target, out var span)
            ? (Math.Min(span.First, index), Math.Max(span.Last, index)) : (index, index);
    }

    internal void SetPriority(MobilePanelPriority priority, bool inInventory, int inventoryIndex)
    {
        // Outside the inventory, smart mode preserves the combat HUD.
        if (priority != MobilePanelPriority.Panels && !(inInventory && priority == MobilePanelPriority.Smart)) return;
        int gap = inInventory && inventoryIndex >= 0 ? Math.Min(first, inventoryIndex) : first;
        if (gap != int.MaxValue) automatic = AddGap(gap);
    }

    private int AddGap(int gap)
    {
        int position = gaps.BinarySearch(gap);
        if (position < 0) gaps.Insert(~position, gap);
        return gap;
    }

    internal bool FollowsPriority(string id) => id == null || !placements.ContainsKey(id);

    internal void Place(string id, ModUiLayerPreference preference, bool defaultAboveAll)
    {
        if (preference == null || string.IsNullOrEmpty(id)) return;
        (int First, int Last) span = (first, last);
        if (preference.Target is { } target)
        {
            if (!targets.TryGetValue(target, out span)) return;
        }
        else if (preference.Above && defaultAboveAll)
        {
            placements[id] = Default;
            return;
        }
        else if (last < 0) return;

        // The same gap may be both above one window and below the next.
        int gap = preference.Above ? span.Last + 1 : span.First;
        placements[id] = AddGap(gap);
    }

    internal int GapFor(string id) => id != null && placements.TryGetValue(id, out int gap) ? gap : automatic;

    internal int OrderFor(string id, int defaultOrder)
    {
        int gap = GapFor(id);
        // Earlier inserted passes shift the original layer indices.
        return gap == Default ? defaultOrder : gap + gaps.BinarySearch(gap);
    }
}
