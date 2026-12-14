using System;

namespace MobileJoystick;

// Snap the unsnapped pointer position, independently on each axis. Keep a wider
// release band so a finger can travel along one guide without repeatedly losing it.
internal struct ControlSnapAxis
{
    private float raw, half, limit, distance;
    internal float Position { get; private set; }
    internal float? Guide { get; private set; }

    internal void Begin(float position, float halfSize, float length, float range)
    {
        raw = position;
        half = Math.Min(halfSize, length / 2);
        limit = length - half;
        if (Guide.HasValue && Position >= half && Position <= limit && Math.Abs(position - Position) < range * 1.8f) {
            distance = 0;
            return;
        }
        Position = raw;
        Guide = null;
        distance = range;
        Offer(half, 0);
        Offer(length / 2, length / 2);
        Offer(limit, length);
    }

    internal void Align(float center, float otherHalf, bool adjacent)
    {
        if (distance == 0) return;
        Offer(center, center);
        float start = center - otherHalf, end = center + otherHalf;
        // A one-pixel size difference should not pull two nearly equal buttons off-center.
        if (Math.Abs(otherHalf - half) > 2f) {
            Offer(start + half, start);
            Offer(end - half, end);
        }
        if (adjacent) {
            Offer(start - half, start);
            Offer(end + half, end);
        }
    }

    private void Offer(float target, float line)
    {
        float delta = Math.Abs(raw - target);
        if (target < half || target > limit || delta >= distance) return;
        Position = target;
        Guide = line;
        distance = delta;
    }
}
