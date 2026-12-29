using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Terraria;

namespace MobileJoystick;

public sealed partial class MobileExternalUiSystem
{
    // Built-in controls can have no ID. A moved control must not inherit the
    // hidden state of a different layout. Keep only the last two draws.
    private readonly record struct ControlKey(string Id, Vector2 Center);
    private static Dictionary<ControlKey, float> previousCoverage = new(), coverage = new();

    private static void BeginControlCoverage()
    {
        (coverage, previousCoverage) = (previousCoverage, coverage);
        coverage.Clear();
        if (!Main.playerInventory) previousCoverage.Clear();
    }

    internal static void ClearControlCoverage()
    {
        previousCoverage.Clear();
        coverage.Clear();
    }

    internal static bool YieldsToPanel(string id, Vector2 center) =>
        Main.playerInventory && coverage.ContainsKey(new(id, center));

    internal static float ControlOpacity(MobileControlButton button)
    {
        if (button.Action == MobileControlAction.ToggleGameControls) return 1f;
        Vector2 half = button.Dimensions == default ? new Vector2(button.Radius) : button.Dimensions * .5f;
        return ControlOpacity(button.Id, button.Center, half, MobileJoystickInput.Captured(button));
    }

    internal static float ControlOpacity(string id, Vector2 center, Vector2 half, bool held)
    {
        var config = MobileJoystickConfig.Instance;
        if (!Main.playerInventory || config?.PanelPriority != MobilePanelPriority.Smart || !config.HideCoveredControls
            || !controlLayers.FollowsPriority(id) || ControlGap(id) == ControlLayerPlan.Default || held) return 1f;

        var key = new ControlKey(id, center);
        bool hidden = previousCoverage.TryGetValue(key, out float previous);
        int order = ControlOrder(id);
        // The pass sits below the windows. Use the last complete panel geometry
        // here, just as for a DOWN before the next draw. A clipped edge alone
        // should not disable the exposed area of a stick.
        bool covered = hidden && !config.RestoreCoveredControls;
        if (!covered && CoversControl(center, order)) {
            Vector2 dx = new(half.X * .65f, 0), dy = new(0, half.Y * .65f);
            int hits = (CoversControl(center + dx, order) ? 1 : 0) + (CoversControl(center - dx, order) ? 1 : 0)
                + (CoversControl(center + dy, order) ? 1 : 0) + (CoversControl(center - dy, order) ? 1 : 0);
            covered = hits >= 3;
        }
        if (!covered) return 1f;
        float opacity = Math.Max(0f, (hidden ? previous : 1f) - .25f);
        coverage[key] = opacity;
        return opacity;
    }
}
