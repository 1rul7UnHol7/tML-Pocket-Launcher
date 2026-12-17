using System;
using System.Collections.Generic;
using System.Diagnostics;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

// One reversible timeline. The rim leads the symbols and settles after a small
// overshoot. Never apply these offsets to the hit test or to the dead zone.
internal readonly record struct RadialPose(float Phase, int Selected)
{
	internal static RadialPose Expanded => new(1f, -1);
	internal float Spread => Phase * (2.4f - 1.4f * Phase);
	internal float Travel => Phase * (2f - Phase);
	internal float Opacity => MathHelper.SmoothStep(0f, 1f, Math.Min(1f, Phase * 2.6f));
	internal float Symbols => MathHelper.SmoothStep(0f, 1f, Math.Clamp((Phase - .08f) * 2f, 0f, 1f));
	internal float IconScale => .55f + .45f * Travel;
	internal float Diameter(float closed, float open) => MathHelper.Lerp(closed, open, Spread);
}

// Visual state only. A closing wheel must never retain a touch or repeat an action.
internal static class RadialMotion
{
	internal readonly record struct Key(string Id, MobileControlAction Action, Vector2 Anchor);
	private sealed class Motion
	{
		internal double Time;
		internal float Amount;
		internal int Selected = -1;
	}

	private static readonly Dictionary<Key, Motion> motions = new();
	internal static void Clear() => motions.Clear();

	internal static Key Identity(MobileControlButton button)
		=> new(button.Id, button.Action, button.Id == null ? button.Center : default);

	internal static RadialPose Sample(MobileControlButton button, bool held, int selected, float durationMs = 160, double? started = null)
		=> Advance(Identity(button), held, selected, durationMs, Stopwatch.GetTimestamp() / (double)Stopwatch.Frequency, started);

	internal static RadialPose Advance(Key key, bool held, int selected, float durationMs, double now, double? started)
	{
		if (durationMs <= 0) {
			motions.Remove(key);
			return held ? new RadialPose(1f, selected) : default;
		}
		if (!motions.TryGetValue(key, out var motion)) {
			if (!held) return default;
			motions[key] = motion = new Motion { Time = started ?? now };
		}

		// Reverse from the current pose on re-press. Long custom open times
		// shouldn't leave the HUD obscured after a gesture has finished.
		float elapsedMs = (float)Math.Max(0, (now - motion.Time) * 1000);
		motion.Time = now;
		float closeMs = Math.Min(150f, durationMs * .75f);
		motion.Amount = Math.Clamp(motion.Amount + (held ? elapsedMs / durationMs : -elapsedMs / closeMs), 0f, 1f);
		if (held) motion.Selected = selected;
		if (!held && motion.Amount <= 0) motions.Remove(key);
		return new RadialPose(motion.Amount, motion.Selected);
	}
}
