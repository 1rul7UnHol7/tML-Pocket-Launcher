using System;

namespace MobileJoystick;

// Position and momentum are in columns. Advance once per UI tick even if the
// inventory is drawn more than once, and stop immediately on a new touch.
internal struct PeRecipeScroll
{
	private float momentum, origin, previous;
	private ulong tick;
	internal float Position { get; private set; }
	internal bool Dragging { get; private set; }

	internal void Begin(float offset, ulong now)
	{
		this = default;
		Position = origin = offset;
		tick = now;
	}

	internal void Drag(float delta, int limit, ulong now)
	{
		if (!Dragging && Math.Abs(delta) * PeLayoutMetrics.Pitch <= PeLayoutMetrics.DragThreshold) {
			previous = delta;
			tick = now;
			return;
		}
		Dragging = true;
		float elapsed = now - tick;
		momentum = momentum * MathF.Pow(PeLayoutMetrics.Damping, elapsed)
			+ (delta - previous) * PeLayoutMetrics.Momentum / Math.Max(1f, elapsed);
		previous = delta;
		tick = now;
		Position = Math.Clamp(origin + delta, -.99f, limit + .99f);
	}

	internal void Release() => Dragging = false;

	internal void Advance(int limit, ulong now)
	{
		if (Dragging || tick == now) return;
		int steps = (int)Math.Min(60UL, now - tick);
		tick = now;
		for (int i = 0; i < steps; i++) {
			momentum *= PeLayoutMetrics.Damping;
			if (Math.Abs(momentum) * PeLayoutMetrics.Pitch < .001f) momentum = 0;
			Position += momentum;
			float edge = Math.Clamp(Position, 0f, limit);
			if (Position == edge) continue;
			momentum *= PeLayoutMetrics.EdgeDamping;
			float overshoot = Math.Clamp(Position - edge, -.99f, .99f);
			Position = Math.Abs(overshoot) * PeLayoutMetrics.Pitch < .01f
				? edge : edge + overshoot * (1f - PeLayoutMetrics.EdgeReturn);
		}
	}
}
