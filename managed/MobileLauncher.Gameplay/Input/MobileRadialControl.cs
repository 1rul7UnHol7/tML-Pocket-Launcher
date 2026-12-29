using Microsoft.Xna.Framework;

namespace MobileJoystick;

// Owns one contact until explicit release; a missing contact cancels the gesture.
internal sealed class MobileRadialControl
{
	public int ContactId { get; private set; } = int.MinValue;
	public bool Active => ContactId != int.MinValue;
	public MobileControlButton Button { get; private set; }
	public MobileControlAction? Selection { get; private set; }
	public int SelectedSlot { get; private set; } = -1;
	private MobileModKeybinds.RadialHold keyHold;
	public float OuterRadius => Button.Radius * RadialLayout.Expansion;

	public void Begin(MobileControlButton button, MobileTouchContact contact)
	{
		Button = button;
		keyHold = default;
		ContactId = contact.Id;
		Selection = null;
		SelectedSlot = -1;
	}

	public MobileControlAction? Update(MobileTouchContact contact, out int releasedSlot)
	{
		releasedSlot = -1;
		if (!Active || contact.Id != ContactId) return null;
		if (contact.State == TouchPhase.Invalid) { Reset(); return null; }
		SelectedSlot = RadialLayout.Select(Button, contact.Position - Button.Center);
		Selection = RadialLayout.Action(Button, SelectedSlot);
		if (contact.State != TouchPhase.Released) {
			if (Button.Action == MobileControlAction.RadialMenu) {
				bool bound = Selection == MobileControlAction.ModKeybind && Button.RadialModKeybinds?.Count > SelectedSlot;
				keyHold.Update(SelectedSlot, bound ? Button.RadialModKeybinds[SelectedSlot] : null, bound ? Button.CustomControl?.AdditionalKeys(SelectedSlot) : null);
			}
			return null;
		}
		releasedSlot = SelectedSlot;
		MobileControlAction? result = Button.Action is MobileControlAction.QuickPotions or MobileControlAction.RadialMenu ? Selection : null;
		Reset();
		return result;
	}

	public void Reset()
	{
		ContactId = int.MinValue;
		Selection = null;
		SelectedSlot = -1;
	}
}
