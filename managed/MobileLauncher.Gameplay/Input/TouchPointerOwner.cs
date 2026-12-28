using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

internal enum TouchPointerRoute { Direct, Interface, Control, Reserved }

// SDL already separates down and up. This selector only assigns ownership.
// The widget under the mouse remains responsible for dispatching its events.
internal sealed class TouchPointerOwner
{
    private const int None = -1;
    internal static readonly Vector2 CancelPoint = new(-10000f);
    private readonly HashSet<int> interfaces = new();
    private int finger = None;
    private bool released;
    internal Vector2 Position { get; private set; }

    internal bool InterfaceActive => finger != None && interfaces.Contains(finger);
    internal bool Active => finger != None;
    internal uint Sequence { get; private set; }
    internal bool Held => Active && !released;
    internal bool OwnsInterface(int id) => interfaces.Contains(id);

    internal void ClaimInterface()
    {
        if (Held) interfaces.Add(finger);
    }

    internal void Reset()
    {
        finger = None;
        released = false;
        Position = default;
        interfaces.Clear();
    }

    internal (Vector2 Position, bool Pressed)? Sample(List<MobileTouchContact> contacts,
        Func<MobileTouchContact, TouchPointerRoute> classify)
    {
        if (released) {
            finger = None;
            released = false;
        }
        if (interfaces.Count != 0) {
            // HashSet.Remove supports removal during enumeration on this runtime.
            foreach (int id in interfaces)
                if (id != finger && !Contains(contacts, id)) interfaces.Remove(id);
        }

        MobileTouchContact? selected = null;
        foreach (var touch in contacts) {
            if (touch.Id == finger) {
                selected = touch;
                continue;
            }
            if (touch.State != TouchPhase.Pressed) continue;
            var route = classify(touch);
            if (route is TouchPointerRoute.Control or TouchPointerRoute.Reserved) continue;
            if (route == TouchPointerRoute.Interface) interfaces.Add(touch.Id);
            if (Active) continue;
            finger = touch.Id;
            Sequence++;
            selected = touch;
        }
        if (!Active) return null;
        released = selected is not { IsReleased: false };
        Position = selected is { } sample && sample.State != TouchPhase.Invalid
            ? sample.Position : CancelPoint;
        return (Position, !released);
    }

    private static bool Contains(List<MobileTouchContact> contacts, int id)
    {
        foreach (var contact in contacts)
            if (contact.Id == id) return true;
        return false;
    }
}
