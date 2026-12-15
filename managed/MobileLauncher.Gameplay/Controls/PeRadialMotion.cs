using System;
using System.Collections.Generic;
using System.Diagnostics;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

// Visual state only. A closing wheel must never retain a touch or repeat an action.
internal static class PeRadialMotion
{
	internal readonly record struct Key(string Id, MobileControlAction Action, Vector2 Anchor);
	private sealed class Motion
	{
		internal double Time;
		internal float Amount;
		internal bool Opening;
	}

	private static readonly Dictionary<Key, Motion> motions = new();
	internal static void Clear() => motions.Clear();

	internal static Key Identity(MobileControlButton button)
		=> new(button.Id, button.Action, button.Id == null ? button.Center : default);

	internal static float Sample(MobileControlButton button, bool held)
	{
		var key = Identity(button);
		double now = Stopwatch.GetTimestamp() / (double)Stopwatch.Frequency;
		if (!motions.TryGetValue(key, out var motion)) {
			if (!held) return 0;
			motions[key] = motion = new Motion { Time = now, Opening = true };
		}

		// The reference spans about eight 60 Hz intervals in either direction.
		const float duration = 8f / 60f;
		float elapsed = (float)(now - motion.Time);
		motion.Time = now;
		motion.Amount = Math.Clamp(motion.Amount + (motion.Opening ? elapsed : -elapsed) / duration, 0f, 1f);
		motion.Opening = held;
		if (!held && motion.Amount <= 0) motions.Remove(key);
		float t = motion.Amount;
		return t * t * (3f - 2f * t);
	}
}
