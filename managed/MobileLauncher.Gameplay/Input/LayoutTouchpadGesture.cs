using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Buttons = MobileJoystick.MobileMouseButtons.Buttons;

namespace MobileJoystick;

// Only contacts captured by the same pad participate. Taps click at the
// parked cursor, never at the position of either finger on the pad.
internal sealed class LayoutTouchpadGesture
{
	internal readonly record struct SampleResult(Vector2 Delta, Buttons Buttons, int Wheel = 0);
	private enum Phase { Idle, Single, LeftDrag, Pair, Scroll, RightDrag, Chord, ChordRight, Drain }
	private const int HoldMilliseconds = 400;
	private const int DragWindowMilliseconds = 280;
	private Phase phase;
	private int primary, secondary;
	private Vector2 start, otherStart, previous;
	private long started, lastTap = -DragWindowMilliseconds - 1;
	private bool moving, dragCandidate;
	private float wheelRemainder;

	internal void Reset()
	{
		phase = Phase.Idle;
		moving = dragCandidate = false;
		wheelRemainder = 0;
		lastTap = -DragWindowMilliseconds - 1;
	}

	internal SampleResult Sample(List<MobileTouchContact> contacts, long now, float shortSide)
	{
		if (contacts.Count == 0) {
			if (phase != Phase.Idle) Reset();
			return default;
		}
		if (phase == Phase.Drain || contacts.Count > 2) return Finish(contacts);
		foreach (var contact in contacts)
			if (contact.State == TouchPhase.Invalid) return Finish(contacts);

		var a = contacts[0];
		var b = contacts.Count == 2 ? contacts[1] : default;
		if (phase == Phase.Idle) {
			if (a.State != TouchPhase.Pressed) return Finish(contacts);
			phase = Phase.Single;
			primary = a.Id;
			start = previous = a.Position;
			started = now;
			dragCandidate = now - lastTap <= DragWindowMilliseconds;
			lastTap = -DragWindowMilliseconds - 1;
		}
		if (contacts.Count == 2 && b.Id == primary) (a, b) = (b, a);
		if (a.Id != primary) return Finish(contacts);
		if (phase == Phase.ChordRight) {
			if (contacts.Count != 1 || a.IsReleased) return Finish(contacts);
			return new(Move(a.Position), Buttons.Right);
		}

		float slop = Math.Max(4f, shortSide * .008f);
		if (phase is Phase.Single or Phase.LeftDrag) {
			if (contacts.Count == 1) return Single(a, now, slop);
			if (a.IsReleased || b.State != TouchPhase.Pressed) return Finish(contacts);
			secondary = b.Id;
			if (phase == Phase.LeftDrag) {
				phase = Phase.Chord;
			} else {
				phase = Phase.Pair;
				start = a.Position;
				otherStart = b.Position;
				previous = (start + otherStart) * .5f;
				started = now;
			}
		}
		if (contacts.Count != 2 || b.Id != secondary) return Finish(contacts);
		if (phase == Phase.Chord) {
			// A deliberate left hold is already published. The second finger
			// adds right without starting a scroll or interrupting the drag.
			if (a.IsReleased) {
				if (b.IsReleased) return Finish(contacts);
				phase = Phase.ChordRight;
				primary = b.Id;
				previous = b.Position;
				return new(Vector2.Zero, Buttons.Right);
			}
			if (b.IsReleased) phase = Phase.LeftDrag;
			return new(Move(a.Position), b.IsReleased ? Buttons.Left : Buttons.Left | Buttons.Right);
		}
		return Pair(contacts, a, b, now, slop, shortSide);
	}

	private SampleResult Single(MobileTouchContact touch, long now, float slop)
	{
		moving |= Vector2.DistanceSquared(touch.Position, start) > slop * slop;
		var delta = moving ? Move(touch.Position) : Vector2.Zero;
		if (touch.IsReleased) {
			bool tap = !moving && phase == Phase.Single;
			Reset();
			if (tap) lastTap = now;
			return new(delta, tap ? Buttons.Left : Buttons.None);
		}
		// Do not press on the second DOWN of a double tap. It may be the
		// first finger of a two-finger click immediately after a left click.
		if (moving ? dragCandidate : now - started >= HoldMilliseconds) phase = Phase.LeftDrag;
		return new(delta, phase == Phase.LeftDrag ? Buttons.Left : Buttons.None);
	}

	private SampleResult Pair(List<MobileTouchContact> contacts, MobileTouchContact a, MobileTouchContact b,
		long now, float slop, float shortSide)
	{
		var midpoint = (a.Position + b.Position) * .5f;
		bool ending = a.IsReleased || b.IsReleased;
		if (phase == Phase.Pair) {
			// Opposing motion can have a stationary midpoint. It still cancels a tap.
			if (Vector2.DistanceSquared(a.Position, start) > slop * slop
				|| Vector2.DistanceSquared(b.Position, otherStart) > slop * slop)
				phase = Phase.Scroll;
			else if (!ending && now - started >= HoldMilliseconds)
				phase = Phase.RightDrag;
		}

		SampleResult result = phase switch {
			Phase.Scroll => new(Vector2.Zero, Buttons.None, Scroll(midpoint, shortSide)),
			Phase.RightDrag => new(Move(midpoint), ending ? Buttons.None : Buttons.Right),
			_ => new(Vector2.Zero, ending ? Buttons.Right : Buttons.None)
		};
		if (ending) Finish(contacts);
		return result;
	}

	private SampleResult Finish(List<MobileTouchContact> contacts)
	{
		Reset();
		foreach (var contact in contacts)
			if (!contact.IsReleased) phase = Phase.Drain;
		return default;
	}

	private int Scroll(Vector2 midpoint, float shortSide)
	{
		wheelRemainder += Move(midpoint).Y;
		float step = Math.Max(12f, shortSide * .035f);
		int wheel = (int)(wheelRemainder / step);
		wheelRemainder -= wheel * step;
		return wheel;
	}

	private Vector2 Move(Vector2 point)
	{
		Vector2 delta = point - previous;
		previous = point;
		return delta;
	}
}
