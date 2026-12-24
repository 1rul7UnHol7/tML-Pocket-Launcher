using Microsoft.Xna.Framework;
using Phase = MobileJoystick.MobileModPopupTouch.Phase;

namespace MobileJoystick;

// Chat buttons poll during Draw. Fast-forward can run multiple input ticks between draws,
// while interpolation can draw repeatedly without polling input again.
internal sealed class ModDialogTouch
{
    private int npc = -1;
    private bool held, pending, sent, consumed;
    private Vector2 origin, point;

    internal void Reset()
    {
        npc = -1;
        held = pending = sent = consumed = false;
    }

    internal void Update(int owner, Vector2 position, bool down, bool cancelled)
    {
        if (owner != npc || cancelled) Reset();
        if (cancelled) return;
        npc = owner;
        if (down && !held) {
            origin = position;
            pending = true;
            sent = consumed = false;
        }
        held = down;
        point = position;
    }

    // Dialect's style selector precedes the chat layer. An unhandled press still belongs
    // to the chat buttons, but switching styles must never also click a button underneath.
    internal MobileModPopupTouch.Sample Read(int owner, bool selector)
    {
        if (owner == npc && !consumed) {
            if (pending) {
                if (!selector) { pending = false; sent = true; }
                return new(origin, Phase.Down, null);
            }
            if (sent) {
                if (held) return new(point, Phase.Hold, null);
                if (!selector) sent = false;
                return new(point, Phase.Up, null);
            }
        }
        return new(new Vector2(-10000f), Phase.Hover, null);
    }

    internal void Consume() => consumed = true;
}
