using System.Collections.Generic;
using Microsoft.Xna.Framework.Input.Touch;

namespace MobileJoystick;

// Called under MobileTouchInput's event lock. Only one state per raw finger can
// be published in a poll, but different fingers must still advance together.
internal sealed class TouchEdgeBuffer
{
    private const int Capacity = 64;
    private readonly List<TouchLocation> pending = new(Capacity);

    internal int Count => pending.Count;
    internal void Clear() => pending.Clear();

    internal bool Contains(int id)
    {
        foreach (var edge in pending)
            if (edge.Id == id) return true;
        return false;
    }

    internal void Record(TouchLocation edge)
    {
        if (pending.Count == Capacity) DiscardOldestTap();
        pending.Add(edge);
    }

    private void DiscardOldestTap()
    {
        // On overflow remove a complete unsampled tap, preserving releases
        // for fingers already held by the game, including interleaved ones.
        for (int i = 0; i < pending.Count; i++) {
            if (pending[i].State != TouchLocationState.Pressed) continue;
            for (int j = i + 1; j < pending.Count; j++) {
                if (pending[j].Id != pending[i].Id) continue;
                if (pending[j].State == TouchLocationState.Pressed) break;
                pending.RemoveAt(j);
                pending.RemoveAt(i);
                return;
            }
        }
        // Malformed stream with no complete pair.
        pending.RemoveAt(0);
    }

    internal void Sample(Dictionary<int, TouchLocation> sample, HashSet<int> queued)
    {
        int kept = 0;
        for (int i = 0; i < pending.Count; i++) {
            var edge = pending[i];
            if (sample.TryAdd(edge.Id, edge)) continue;
            queued.Add(edge.Id);
            pending[kept++] = edge;
        }
        pending.RemoveRange(kept, pending.Count - kept);
    }
}
