using Microsoft.Xna.Framework;

namespace MobileJoystick;

// Measure the drag from this finger's press so an off-center tap still counts as a tap.
internal sealed class MobileGrappleControl
{
	internal int ContactId { get; private set; } = int.MinValue;
	internal bool Active => ContactId != int.MinValue;
	internal MobileControlButton Button { get; private set; }
	internal Vector2 Direction { get; private set; }
	internal Vector2 KnobOffset { get; private set; }
	private Vector2 pressPosition;
	internal bool Dragging { get; private set; }

	internal void Begin(MobileControlButton button, MobileTouchContact contact)
	{
		Button = button;
		ContactId = contact.Id;
		pressPosition = contact.Position;
		Dragging = false;
		Direction = Vector2.Zero;
		KnobOffset = Vector2.Zero;
	}

	internal Vector2? Update(MobileTouchContact contact, out bool tap)
	{
		tap = false;
		if (!Active || contact.Id != ContactId) return null;
		if (contact.State == TouchPhase.Invalid) { Reset(); return null; }
		Vector2 delta = contact.Position - pressPosition;
		float radius = System.Math.Max(1f, Button.Radius);
		float dragThreshold = System.Math.Max(4f, radius * .2f);
		Dragging |= delta.LengthSquared() >= dragThreshold * dragThreshold;
		if (Dragging) {
			// Detect taps relative to the press, but aim the axis from the pad center.
			Vector2 axis = contact.Position - Button.Center;
			KnobOffset = axis.LengthSquared() < dragThreshold * dragThreshold ? Vector2.Zero : MobileJoystickInput.StickOffset(axis, radius);
			Direction = KnobOffset == Vector2.Zero ? Vector2.Zero : Vector2.Normalize(KnobOffset);
		}
		if (contact.State != TouchPhase.Released) return null;
		tap = !Dragging;
		Vector2? result = tap || Direction != Vector2.Zero ? Direction : null;
		Reset();
		return result;
	}

	internal void Reset()
	{
		ContactId = int.MinValue;
		Dragging = false;
		Direction = KnobOffset = Vector2.Zero;
	}
}
