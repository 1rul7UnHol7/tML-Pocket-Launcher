using System;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

internal sealed class PerformanceHudDrag
{
    private Rectangle bounds;
    private bool circular;
    private Vector2 viewport, grabOffset;
    private Rectangle safeArea;
    private Vector2? anchor;
    private Vector3? savedLayout;
    internal int? Finger { get; private set; }

    internal Rectangle Place(Rectangle initial, int width, int height, Rectangle safe, Vector3? layout)
    {
        if (layout != savedLayout) {
            End();
            anchor = null;
            savedLayout = layout;
        }
        viewport = new Vector2(width, height);
        safeArea = safe;
        bounds = initial;
        Vector2 travel = AvailableTravel();
        Vector2 position = anchor.HasValue ? anchor.Value * travel : new Vector2(initial.X - safe.X, initial.Y - safe.Y);
        position = Vector2.Clamp(position, Vector2.Zero, travel);
        bounds.X = safe.X + (int)MathF.Round(position.X);
        bounds.Y = safe.Y + (int)MathF.Round(position.Y);
        return bounds;
    }

    private Vector2 AvailableTravel() => new(Math.Max(0, safeArea.Width - bounds.Width), Math.Max(0, safeArea.Height - bounds.Height));

    internal bool Hit(Vector2 normalized)
    {
        var p = normalized * viewport;
        if (!bounds.Contains((int)p.X, (int)p.Y)) return false;
        float radius = bounds.Width * .5f;
        return !circular || Vector2.DistanceSquared(p, new Vector2(bounds.Center.X, bounds.Center.Y)) <= radius * radius;
    }

    internal bool Consume(int id, TouchPhase state, Vector2 normalized, bool visible)
    {
        if (!visible) {
            End();
            return false;
        }
        Vector2 p = normalized * viewport;
        if (Finger != id) {
            if (Finger.HasValue || state != TouchPhase.Pressed || !Hit(normalized)) return false;
            Finger = id;
            grabOffset = p - new Vector2(bounds.X, bounds.Y);
        }
        if (state != TouchPhase.Invalid) {
            Vector2 travel = AvailableTravel();
            Vector2 position = Vector2.Clamp(p - grabOffset - new Vector2(safeArea.X, safeArea.Y), Vector2.Zero, travel);
            anchor = position / Vector2.Max(Vector2.One, travel);
        }
        if (state is TouchPhase.Released or TouchPhase.Invalid) End();
        return true;
    }

    internal void End() => Finger = null;
    internal void SetDisplayedBounds(Rectangle displayed, bool circle) { bounds = displayed; circular = circle; }
    internal void ResetAnchor() { End(); anchor = null; }
}
