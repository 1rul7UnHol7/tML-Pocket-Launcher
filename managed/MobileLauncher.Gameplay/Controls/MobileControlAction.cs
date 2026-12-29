using System;
using Newtonsoft.Json;

namespace MobileJoystick;

// An unknown action in an imported layout must not invalidate the entire profile.
internal sealed class ControlActionReader : JsonConverter<MobileControlAction>
{
	public override bool CanWrite => false;

	public override MobileControlAction ReadJson(JsonReader reader, Type type, MobileControlAction existing, bool hasExisting, JsonSerializer serializer)
	{
		if (reader.TokenType is not (JsonToken.Integer or JsonToken.String))
			throw new JsonSerializationException("Expected a control action name or ID.");
		return Enum.TryParse<MobileControlAction>(reader.Value.ToString(), true, out var action) && Enum.IsDefined(action)
			? action : MobileControlAction.Unbound;
	}

	public override void WriteJson(JsonWriter writer, MobileControlAction value, JsonSerializer serializer)
		=> throw new NotSupportedException();
}

[JsonConverter(typeof(ControlActionReader))]
public enum MobileControlAction
{
	Jump,
	Grapple,
	Heal,
	Mana,
	Buff,
	Mount,
	SmartInteract,
	SmartCursor,
	AimModeToggle,
	TargetLockToggle,
	Interact,
	UseItem,
	Inventory,
	Map,
	MapStyle,
	Settings,
	Chat,
	ZoomIn,
	ZoomOut,
	QuickPotions,
	Zoom,
	RadialMenu,
	Unbound = 22,
	SwapUseInteract,
	CycleUseProfile,
	QuickMount,
	AutoSelect,
	Loadout1,
	Loadout2,
	Loadout3,
	SwitchLoadout,
	ModKeybind,
	LauncherControl,
	KeyboardKey,
	ToggleGameControls,
	MapAlphaCycle,
	// Keep the serialized IDs of later actions stable after retiring action 36.
	PerformanceDisplay = 37,
	ShowKeyboard,
	PreviousHotbarSlot,
	NextHotbarSlot,
	MouseMiddle,
	MouseLeftAndRight,
	MapAlphaDown,
	MapAlphaUp,
	Dash,
	KeyboardPanel,
	MousePanel,
	EditCurrentPage,
	ToggleTouchpad
}
