using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input.Touch;

namespace MobileJoystick;

// One sample per pad, after all fingers have been assigned. The two-finger
// midpoint must not depend on which finger SDL happened to enumerate first.
internal sealed class LayoutTouchpadGesture
{
	private const int HoldMilliseconds = 400;
	private const int DragWindowMilliseconds = 280;
	private int? finger;
	private Vector2 start, previous;
	private long started, lastTap = -DragWindowMilliseconds - 1;
	private bool moving, dragging, scrolling;
	private float wheelRemainder;
	private (int, int)? pair;

	internal void Reset()
	{
		finger = null;
		pair = null;
		moving = dragging = scrolling = false;
		wheelRemainder = 0;
		lastTap = -DragWindowMilliseconds - 1;
	}

	internal (Vector2 Delta, bool Left, int Wheel) Sample(List<MobileTouchContact> contacts, long now, float shortSide)
	{
		MobileTouchContact? first = null, second = null, released = null;
		Vector2? finalA = null, finalB = null;
		foreach (var contact in contacts) {
			if (pair is { } ids && contact.State != TouchLocationState.Invalid) {
				if (contact.Id == ids.Item1) finalA = contact.Position;
				if (contact.Id == ids.Item2) finalB = contact.Position;
			}
			if (contact.IsReleased) {
				if (contact.Id == finger && contact.State == TouchLocationState.Released) released = contact;
			} else if (!first.HasValue) first = contact;
			else second ??= contact;
		}
		if (first is { } a && second is { } b) {
			var ids = a.Id < b.Id ? (a.Id, b.Id) : (b.Id, a.Id);
			var midpoint = (a.Position + b.Position) * .5f;
			if (ids != pair) {
				Reset();
				pair = ids;
				scrolling = true;
				previous = midpoint;
			}
			return (Vector2.Zero, false, Scroll(midpoint, shortSide));
		}
		if (scrolling) {
			// A short swipe can arrive as DOWN and UP with no intermediate move.
			int wheel = finalA.HasValue && finalB.HasValue ? Scroll((finalA.Value + finalB.Value) * .5f, shortSide) : 0;
			// Lifting one finger must not turn the other into a click or a jump.
			pair = null;
			if (first == null) Reset();
			return (Vector2.Zero, false, wheel);
		}

		float slop = Math.Max(4f, shortSide * .008f);
		bool tap = false;
		Vector2 delta = Vector2.Zero;
		if (released is { } up) {
			delta = Move(up.Position, slop);
			tap = !moving && !dragging && now - started < HoldMilliseconds;
			if (tap) lastTap = now;
			finger = null;
		}
		if (first is not { } touch) {
			if (finger.HasValue) Reset(); // Cancelled or lost contact.
			return (delta, tap, 0);
		}
		if (touch.Id != finger) {
			if (touch.State != TouchLocationState.Pressed) { Reset(); return default; }
			finger = touch.Id;
			start = previous = touch.Position;
			started = now;
			moving = false;
			dragging = now - lastTap <= DragWindowMilliseconds;
			lastTap = -DragWindowMilliseconds - 1;
		}
		delta += Move(touch.Position, slop);
		if (!moving && now - started >= HoldMilliseconds) dragging = true;
		return (delta, tap || dragging, 0);
	}

	private int Scroll(Vector2 midpoint, float shortSide)
	{
		wheelRemainder += midpoint.Y - previous.Y;
		previous = midpoint;
		float step = Math.Max(12f, shortSide * .035f);
		int wheel = (int)(wheelRemainder / step);
		wheelRemainder -= wheel * step;
		return wheel;
	}

	private Vector2 Move(Vector2 point, float slop)
	{
		moving |= Vector2.DistanceSquared(point, start) > slop * slop;
		if (!moving) return Vector2.Zero;
		Vector2 delta = point - previous;
		previous = point;
		return delta;
	}
}
