using Microsoft.Xna.Framework;

namespace MobileJoystick;

internal readonly struct MobileTouchContact
{
	public MobileTouchContact(int id, Vector2 position, TouchPhase state)
	{
		Id = id;
		Position = position;
		State = state;
	}

	public int Id { get; }

	public Vector2 Position { get; }

	public TouchPhase State { get; }

	public bool IsReleased => State == TouchPhase.Released || State == TouchPhase.Invalid;
}
