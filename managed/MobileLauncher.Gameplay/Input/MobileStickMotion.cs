using System;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

// Advance once per fixed 60 Hz input update. Rendering and world use share the result.
internal static class MobileStickMotion
{
	// Fixed tile distance, independent of the live hitbox. ToScreen uses Zoom.X on both axes.
	private const float FireRadiusWorld = 4.7f * 16f;

	// Preserve facing on vertical aim, including a pixel of touch jitter.
	internal static int Facing(float dx, int previous) => dx > 1f ? 1 : dx < -1f ? -1 : previous;

	internal static bool BeyondFireRadius(Vector2 screenOffset, float worldZoom)
	{
		float radius = FireRadiusWorld * worldZoom;
		return screenOffset.LengthSquared() > radius * radius;
	}

	// Use raw finger travel even past the visual knob rim, regardless of the held item.
	internal static Vector2 Displacement(Vector2 fingerDelta, float sensitivity) =>
		fingerDelta * (3f * sensitivity);

	internal static Vector2 Truncate(Vector2 value) => new((int)value.X, (int)value.Y);

	internal static Vector2 TouchAxis(Vector2 finger, float radius) =>
		Truncate(finger / radius * 1000f + new Vector2(.0005f)) / 1000f;

	// A pad near the bottom-right screen corner has less travel to the right and down.
	// Preserve fine motion near its center, then reach every edge before the finger runs out of room.
	internal static Vector2 ExtendThrow(Vector2 delta, Vector2 finger, Vector2 pad, float radius,
		Vector2 size, Vector2 origin, Vector2 min, Vector2 max)
	{
		float distance = finger.Length();
		if (distance < .001f) return delta;
		Vector2 direction = finger / distance;
		Vector2 ray = direction * size.Length();
		float available = Vector2.Distance(pad, RayTarget(pad, ray, Vector2.Zero, size - Vector2.One));
		float end = Math.Max(1f, Math.Min(radius * 2.5f, available * .92f));
		float start = Math.Min(radius, end * .5f);
		if (distance <= start) return delta;
		float reach = Vector2.Distance(origin, RayTarget(origin, ray, min, max));
		float fraction = Math.Min(1f, (distance - start) / (end - start));
		float extra = Math.Max(0f, reach - delta.Length() * end / distance);
		return delta + direction * (extra * fraction * fraction);
	}

	internal static Vector2 Follow(Vector2 current, Vector2 target)
	{
		// GUIVirtualInputController.UpdateCursorMovement retains 50% of a large
		// error, increasing to 85% inside the last 0.3 units.
		Vector2 error = current - target;
		float distance = error.Length();
		if (distance < .01f) return target;
		float retained = .85f - .35f * Math.Min(1f, distance / .3f);
		return target + error * retained;
	}

	// Clip a smart cursor along the input ray so it still points in the finger's
	// direction when the requested position falls outside the usable rectangle.
	internal static Vector2 RayTarget(Vector2 origin, Vector2 delta, Vector2 min, Vector2 max)
	{
		origin = Vector2.Clamp(origin, min, max);
		float fraction = 1f;
		if (delta.X > 0) fraction = Math.Min(fraction, (max.X - origin.X) / delta.X);
		else if (delta.X < 0) fraction = Math.Min(fraction, (min.X - origin.X) / delta.X);
		if (delta.Y > 0) fraction = Math.Min(fraction, (max.Y - origin.Y) / delta.Y);
		else if (delta.Y < 0) fraction = Math.Min(fraction, (min.Y - origin.Y) / delta.Y);
		return Vector2.Clamp(origin + delta * fraction, min, max);
	}

	// Reserve the maximum sprite extent so a parked cursor never moves with its pulse.
	internal static void Viewport(Vector2 size, float inset, out Vector2 min, out Vector2 max)
	{
		Vector2 last = Vector2.Max(Vector2.Zero, size - Vector2.One);
		min = Vector2.Min(new Vector2(inset), last * .5f);
		max = last - min;
	}

	internal static Vector2 Recenter(Vector2 offset)
	{
		offset *= .90f;
		return offset.LengthSquared() < .25f ? Vector2.Zero : offset;
	}
}

// Some holdouts sample the mouse after button-up. Retain just the last aiming
// vector for that wind-up, never the trigger, HUD marker or a physical touch.
internal struct MobileWeaponAim
{
	private const int ReleaseTicks = 18;
	private int ticks, itemType;
	private Vector2 offset;

	internal void Set(Vector2 direction, int type)
	{
		offset = direction;
		itemType = type;
		ticks = ReleaseTicks;
	}

	internal Vector2? Take(int type, bool held)
	{
		if (type != itemType || ticks == 0) {
			this = default;
			return null;
		}
		if (!held) ticks--;
		return offset;
	}
}
