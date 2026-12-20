namespace MobileJoystick;

// Keep the 54-tick size cycle independent of color and the user's opacity setting.
internal readonly struct MobileCursorPulse
{
	internal readonly float Scale;

	internal MobileCursorPulse(ulong tick)
	{
		int phase = (int)(tick % 54);
		float level = phase < 27 ? .6f + phase * .015f : 1f - (phase - 27) * .015f;
		Scale = .8f + level * .3f;
	}
}
