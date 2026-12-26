using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Linq;
using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input.Touch;
using Newtonsoft.Json;
using Terraria;
using Terraria.Audio;
using Terraria.GameInput;
using Terraria.ID;
using Terraria.ModLoader;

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
	TogglePointerMode,
	PerformanceDisplay,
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
	EditCurrentPage
}

internal readonly struct MobileControlButton
{
	public MobileControlButton(MobileControlAction action, string textureName, Vector2 center, float radius,
		string id = null, IReadOnlyList<MobileControlAction> radialActions = null, string modKeybind = null, IReadOnlyList<string> radialModKeybinds = null,
		MobileLauncherControl launcher = null, Vector2 dimensions = default, string keyboardKey = null, IReadOnlyList<string> radialKeyboardKeys = null,
		string customTexture = null, MobileLauncherControl appearance = null, string name = null, bool? showInInventory = null,
		MobileCustomControl customControl = null)
	{
		CustomControl = customControl;
		Action = action;
		TextureName = textureName;
		CustomTexture = customTexture;
		Appearance = appearance;
		Name = name;
		Center = center;
		Radius = radius;
		Id = id;
		ShowInInventory = showInInventory;
		RadialActions = radialActions;
		ModKeybind = modKeybind;
		RadialModKeybinds = radialModKeybinds;
		KeyboardKey = keyboardKey;
		RadialKeyboardKeys = radialKeyboardKeys;
		Launcher = launcher;
		Dimensions = dimensions;
		bool hasToggle = action == MobileControlAction.ToggleGameControls;
		if (!hasToggle && action == MobileControlAction.RadialMenu && radialActions != null) {
			for (int i = 0; i < radialActions.Count; i++) {
				if (radialActions[i] == MobileControlAction.ToggleGameControls) {
					hasToggle = true;
					break;
				}
			}
		}
		HasVisibilityToggle = hasToggle;
	}

	public bool HasVisibilityToggle { get; }

	public MobileControlAction Action { get; }

	public MobileCustomControl CustomControl { get; }
	public string TextureName { get; }
	public string CustomTexture { get; }
	public MobileLauncherControl Appearance { get; }
	public string Name { get; }

	public Vector2 Center { get; init; }

	public float Radius { get; init; }

	public string Id { get; }

	public bool? ShowInInventory { get; }
	public bool PartOfHotbar { get; init; }

	public IReadOnlyList<MobileControlAction> RadialActions { get; }

	public string ModKeybind { get; }
	public IReadOnlyList<string> RadialModKeybinds { get; }
	public string KeyboardKey { get; }
	public IReadOnlyList<string> RadialKeyboardKeys { get; }
	public MobileLauncherControl Launcher { get; }
	public Vector2 Dimensions { get; init; }

	internal Rectangle ToolbarFace { get; init; }
	internal bool JoinLeft { get; init; }
	internal bool JoinRight { get; init; }
	public Rectangle Bounds => new((int)(Center.X - Radius), (int)(Center.Y - Radius), (int)(Radius * 2f), (int)(Radius * 2f));

	public bool Contains(Vector2 point) => ToolbarFace.Width > 0 ? ToolbarFace.Contains(point.ToPoint())
		: Launcher != null ? Launcher.Contains(point, Center, Dimensions)
		: Appearance != null ? Appearance.Contains(point, Center, new Vector2(Radius * 2))
		: UiTextureAssets.UseCalamityTextures && string.IsNullOrEmpty(CustomTexture) || Action is MobileControlAction.Inventory or MobileControlAction.Chat or MobileControlAction.Map or MobileControlAction.MapStyle or MobileControlAction.PerformanceDisplay or MobileControlAction.EditCurrentPage
			or MobileControlAction.MapAlphaDown or MobileControlAction.MapAlphaUp
		? Bounds.Contains(point.ToPoint())
		: Vector2.DistanceSquared(point, Center) <= Radius * Radius;
}

internal readonly record struct MobileControlStick(string Id, MobileJoystickRole Role, Vector2 Center, float Radius, string TextureName = null, string CustomTexture = null, MobileLauncherControl Appearance = null, bool? ShowInInventory = null);

internal readonly struct MobileControlLayout
{
	public MobileControlLayout(Vector2 joystickCenter, float joystickRadius, Vector2 attackCenter, float attackRadius, MobileControlButton[] buttons, float scale, IReadOnlyList<MobileControlStick> sticks = null)
	{
		JoystickCenter = joystickCenter;
		JoystickRadius = joystickRadius;
		AttackCenter = attackCenter;
		AttackRadius = attackRadius;
		MobileHudArtwork.JoinToolbar(buttons);
		Buttons = buttons;
		Scale = scale;
		Sticks = sticks ?? new[] { new MobileControlStick(null, MobileJoystickRole.Move, joystickCenter, joystickRadius, "JoystickKnob"),
			new MobileControlStick(null, MobileJoystickRole.Aim, attackCenter, attackRadius, "AttackAimUse") };
	}

	public Vector2 JoystickCenter { get; }

	public float JoystickRadius { get; }

	public Vector2 AttackCenter { get; }

	public float AttackRadius { get; }

	public MobileControlButton[] Buttons { get; }

	public float Scale { get; }
	public IReadOnlyList<MobileControlStick> Sticks { get; }
}

internal readonly struct MobileTouchContact
{
	public MobileTouchContact(int id, Vector2 position, TouchLocationState state)
	{
		Id = id;
		Position = position;
		State = state;
	}

	public int Id { get; }

	public Vector2 Position { get; }

	public TouchLocationState State { get; }

	public bool IsReleased => State == TouchLocationState.Released || State == TouchLocationState.Invalid;
}

internal static partial class MobileJoystickInput
{
	private enum AimStickMode { LeftClick, RightClick }
	private static AimStickMode aimStickMode;
	internal static bool UseInteractSwapped { get; private set; }
	internal static MobileControlAction PrimaryButton => UseInteractSwapped ? MobileControlAction.Interact : MobileControlAction.UseItem;
	internal static MobileControlAction SecondaryButton => UseInteractSwapped ? MobileControlAction.UseItem : MobileControlAction.Interact;
	private const int AimDoubleTapMilliseconds = 280;
	private static long? pendingAimTap;
	private const int MouseContactId = -1000;
	private const int StatusTextFrames = 150;
	private const int HotbarInspectMilliseconds = 400;
	private static (int Finger, int Slot, Item Item, Vector2 Start, long Time)? hotbarPress;

	internal static event Action InputReset;
	internal static event Action<List<MobileTouchContact>> ReadModContacts;
	internal static void ConsumeModTouch()
	{
		HasAnyControlTouch = true;
		Main.mouseLeft = PlayerInput.Triggers.Current.MouseLeft = false;
		PlayerInput.Triggers.JustPressed.MouseLeft = false;
	}

	private static readonly List<MobileTouchContact> Contacts = new();
	private static readonly HashSet<int> touchFingerIds = new();
	private static readonly HashSet<int> currentTouchFingerIds = new();
	private static readonly HashSet<MobileControlAction> CurrentActions = new();
	private static readonly HashSet<MobileControlAction> PreviousActions = new();
	private static readonly HashSet<int> externalUiContacts = new();
	private static readonly HashSet<int> npcHudContacts = new();
	private static readonly Dictionary<int, MobileControlButton> buttonOwners = new();

	// Buttons are painted in layout order, after the sticks. Keep the original
	// button for the entire gesture, including its release outside the hitbox.
	private static MobileControlButton? TopButtonAt(Vector2 point, MobileControlLayout layout)
	{
		if (Main.hideUI || MobileInventorySystem.LoadoutPickerOpen || MobileInventorySystem.HotbarDetailsContains(point)
			|| MobileChatSystem.IsOpen && MobileChatSystem.BlocksControl(point)) return null;
		for (int i = layout.Buttons.Length - 1; i >= 0; i--) {
			var button = layout.Buttons[i];
			if (button.Contains(point) && IsButtonAvailable(button))
				return MobileExternalUiSystem.CoversControl(point) ? null : button;
		}
		return null;
	}

	private static bool ForegroundStickAt(Vector2 point, MobileControlLayout layout) =>
		!Main.hideUI && TouchesStick(point, layout) && !MobileInventorySystem.LoadoutPickerOpen
		&& !MobileInventorySystem.HotbarDetailsContains(point) && !MobileChatSystem.BlocksControl(point)
		&& !MobileExternalUiSystem.CoversControl(point);

	// Scrollbars poll before CaptureButtons. Hit-test the same DOWN point here,
	// then rely on the captured finger ID for the rest of the gesture.
	internal static bool StartsOnHudControl(TouchLocation touch)
	{
		var config = MobileJoystickConfig.Instance;
		if (touch.State != TouchLocationState.Pressed || !ShouldUseControls(config) || !config.EnableTouchInput) return false;
		var point = ScaleTouchPosition(MobileTouchInput.UiPress(touch));
		var layout = CreateLayout(config);
		return TopButtonAt(point, layout).HasValue || ForegroundStickAt(point, layout)
			|| MobileExternalUiSystem.HotbarAbovePanels(point);
	}

	internal static bool ButtonOwnsContact(int id) => buttonOwners.ContainsKey(id);
	private static bool IsCapturedButton(int id, MobileControlButton button) => buttonOwners.TryGetValue(id, out var owner)
		&& owner.Id == button.Id && owner.Action == button.Action && (owner.Id != null || owner.Center == button.Center);

	private static void CaptureButtons()
	{
		foreach (int id in buttonOwners.Keys)
			if (!HasContactId(id)) buttonOwners.Remove(id);
		foreach (var contact in Contacts) {
			if (contact.State != TouchLocationState.Pressed || MobileInventorySystem.OwnsContact(contact.Id)
				|| MobileNpcDialogSystem.OwnsContact(contact.Id) || MobileChatSystem.OwnsContact(contact.Id)) continue;
			buttonOwners.Remove(contact.Id);
			if (TopButtonAt(contact.Position, Layout) is { } button) buttonOwners[contact.Id] = button;
		}
	}
	internal static bool HasExternalUiTouch => externalUiContacts.Count != 0;
	private static readonly HashSet<MobileControlAction> PressedActions = new();

	private static int joystickFingerId = int.MinValue;
	private static int attackFingerId = int.MinValue;
	internal static bool IsStickFinger(int id) => id == joystickFingerId || id == attackFingerId;
	private static MobileControlStick activeMoveStick, activeAimStick;
	internal static MobileControlStick MoveStick => activeMoveStick.Radius > 0 ? activeMoveStick : new(null, MobileJoystickRole.Move, Layout.JoystickCenter, Layout.JoystickRadius);
	internal static MobileControlStick AimStick => activeAimStick.Radius > 0 ? activeAimStick : new(null, MobileJoystickRole.Aim, Layout.AttackCenter, Layout.AttackRadius);
	internal static bool IsMoveStickActive(MobileControlStick stick) => joystickFingerId != int.MinValue && activeMoveStick == stick;
	internal static bool IsAimStickActive(MobileControlStick stick) => attackFingerId != int.MinValue && activeAimStick == stick;
	private static Vector2 touchAimPosition;
	private static Vector2? previousAimOrigin;
	private static bool hasTouchAimPosition;
	private static int statusTextTime;
	private static bool mouseWasDown;
	private static bool waitForMouseRelease;
	private static bool gameplayUseWasDown;
	private static readonly Dictionary<int, MobileRadialControl> radialsByContact = new();
	// Keep released contacts reserved until all input handlers have finished this frame.
	private static readonly HashSet<int> radialContactsThisFrame = new();
	internal static Dictionary<int, MobileRadialControl>.ValueCollection ActiveRadials => radialsByContact.Values;
	private static bool IsRadialContact(int id) => radialsByContact.ContainsKey(id) || radialContactsThisFrame.Contains(id);

	public static MobileControlLayout Layout { get; private set; }

	public static Vector2 JoystickVector { get; private set; }
	internal static Vector2 MoveKnobOffset { get; private set; }
	internal static bool StickAiming => !ControlsHidden && AimStickHeld;

	public static bool AttackHeld { get; private set; }
	internal static bool AttackJustPressed { get; private set; }
	internal static bool SmartCursorToolUseHeld => AttackHeld && AimAndUseMode && SmartCursorEnabled && !MobileWorldInteraction.UsesRightTrigger
		&& Main.LocalPlayer.HeldItem is { IsAir: false } item && IsGridTool(item);

	// Resolve every sample from the live fingers, independent of their press order.
	// A parked cross is a fallback, never a reason to block a new directional drag.
	private static bool MainStickActive => StickAiming || launcherCursorActive;
	private static bool DirectAimActive => TouchpadPointer.HasValue || MainStickActive || MobileWorldInteraction.ScreenAimActive;
	// Movement borrows the cursor only while steering. It never owns a trigger
	// or changes the precision cursor that should return when movement stops.
	internal static bool MoveStickAiming => JoystickVector != Vector2.Zero && MobileJoystickConfig.Instance?.MoveStickAim == true
		&& !DirectAimActive && !Grapple.Dragging && !HasInteractDirection
		&& !ControlsHidden && CanUseWorldItem && !Main.playerInventory && Main.LocalPlayer.talkNPC < 0
		&& !MobileWorldInteraction.OwnsWorldPress && !MobileTrackpad.Enabled && !MobileTouchInput.UsingKeyboardMouse
		&& !(InputDeviceHud.MouseVisible && InputDeviceHud.CapturedThisSample)
		&& !HasExternalUiTouch && !MobileExternalUiSystem.BlocksWorldClickThrough && MobileTargetLock.ActiveTarget == null;
	private static bool MainAimActive => DirectAimActive || MoveStickAiming;
	private static Vector2 MainAimPosition => TouchpadPointer ?? (MainStickActive ? StickAimPosition
		: MobileWorldInteraction.ScreenAimActive ? MobileWorldInteraction.ScreenAimPosition : MoveStickAimPosition());
	internal static bool InteractOwnsCursor => !MainAimActive && InteractDragging;
	internal static bool GrappleOwnsCursor => !MainAimActive && !InteractHeld && Grapple.Dragging && Grapple.Direction != Vector2.Zero;
	internal static bool DirectionalCursor => InteractOwnsCursor || GrappleOwnsCursor;
	internal static Vector2 DirectionalPosition => InteractOwnsCursor ? InteractAimPosition : GrappleCursor;
	public static Vector2 TouchAimPosition => MainAimActive ? MainAimPosition
		: HasInteractAim ? InteractAimPosition : GrappleOwnsCursor ? GrappleCursor
		: MobileTrackpad.Enabled && !AimStickHeld ? MobileTrackpad.ScreenPosition : StickAimPosition;
	private static bool UseParkedAim => AimOnlyWorld || KeepPrecisionAim && !StickAiming && !launcherCursorActive
		|| MobileInventorySystem.AimOnlyWorldTouch && !AimStickHeld;
	private static Vector2 StickAimPosition => UseParkedAim ? AimOnlyCursor
		: AimStickHeld && LimitStickRange && activeStickOffset is { } offset ? StickRange(SmartCursorEnabled).Screen(offset)
		: ClampItemCursor(BaseTouchAimPosition);
	// Keep the marker animated while world readers get the current attack direction.
	private static MobileWeaponAim weaponAim;
	private static Vector2? weaponOffset;
	internal static Vector2? WeaponPointer {
		get {
			if (weaponOffset is not { } offset) return null;
			Vector2 point = MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter) + offset * Main.GameViewMatrix.Zoom.X;
			return LimitStickRange ? StickRange(SmartCursorEnabled).Clamp(point) : ClampItemCursor(point);
		}
	}
	private static Vector2 BaseTouchAimPosition => touchAimPosition
		+ (previousAimOrigin.HasValue ? MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter) - previousAimOrigin.Value : Vector2.Zero);

	public static bool HasTouchAimPosition => MainAimActive || GrappleOwnsCursor || UseParkedAim || HasInteractAim || hasTouchAimPosition;
	internal static bool HasExplicitTouchAim => MainAimActive || GrappleOwnsCursor || HasInteractAim;

	// Only a real pointer source may request a world marker. A button press or
	// an old smart-stick position is not a cursor, even on the release frame.
	internal static Vector2? WorldMarker {
		get {
			if (MainAimActive) return MainAimPosition;
			if (DirectionalCursor) return DirectionalPosition;
			return AimOnlyWorld || KeepPrecisionAim ? AimOnlyCursor : null;
		}
	}

	internal static bool HasButtonAimContact => interactContactThisFrame != int.MinValue || grappleContactThisFrame != int.MinValue
		|| IsActionDown(MobileControlAction.UseItem) || IsActionDown(MobileControlAction.SmartInteract);
	internal static bool ShowTouchCrosshair => MainAimActive || DirectionalCursor;

	public static bool HasAnyControlTouch { get; private set; }
	internal static bool ControlsHidden => MobileJoystickConfig.Instance?.HideGameControls == true;
	internal static bool AutoHiddenForKeyboardMouse => MobileTouchInput.UsingKeyboardMouse
		&& MobileJoystickConfig.Instance?.AutoHideControlsForKeyboardMouse == true
		&& !MobileMenuSystem.DrawingEditorHud;

	public static bool EnabledThisFrame { get; private set; }

	public static bool AimAndUseMode => !AimOnlyMode && !AimRightClickMode;
	internal static bool AimRightClickMode => !AimOnlyMode && ((aimStickMode == AimStickMode.RightClick) != UseInteractSwapped);
	internal static bool AimRightClickHeld => AttackHeld && AimRightClickMode;
	internal static string AimModeLabel => MobileSettingsCatalog.Text(AimOnlyMode ? "MouseAimOnly" : AimRightClickMode ? "MouseRightClick" : "MouseLeftClick");

	public static bool TargetLockEnabled { get; private set; }

	public static string StatusText { get; private set; } = string.Empty;

	public static float StatusTextOpacity => MathHelper.Clamp(statusTextTime / 30f, 0f, 1f);

	public static Vector2 AttackKnobOffset { get; private set; }

	public static IReadOnlyCollection<MobileControlAction> ActiveActions => CurrentActions;

	public static IReadOnlyList<MobileTouchContact> ActiveContacts => Contacts;

	public static bool IsActionDown(MobileControlAction action) => CurrentActions.Contains(action);
	internal static bool ItemUseControlHeld => MobileWorldInteraction.LeftControlHeld;
	internal static bool HasHeldOnlyMouseItem => !Main.mouseItem.IsAir
		&& !Main.playerInventory
		&& Main.myPlayer >= 0 && Main.myPlayer < Main.maxPlayers
		&& Main.LocalPlayer is { selectedItem: 58 } p
		&& p.inventory[58] is { IsAir: false } slot58
		&& slot58.type == Main.mouseItem.type
		&& Main.mouseItem.ModItem != null;
	internal static bool MouseItemBlocksWorld => !Main.mouseItem.IsAir && !HasHeldOnlyMouseItem;
	internal static bool CanUseWorldItem => EnabledThisFrame && !Main.mapFullscreen && !Main.ingameOptionsWindow
		&& !Main.inFancyUI && (!Main.drawingPlayerChat || MobileChatSystem.IsOpen)
		&& (!ShowNpcControls || !MouseItemBlocksWorld)
		&& (Main.playerInventory ? (InventoryGameplayControls || ShowNpcControls) && MobileInventorySystem.AllowsWorldItem : !MouseItemBlocksWorld);

	public static bool WasActionPressed(MobileControlAction action) => PressedActions.Contains(action);

	public static bool IsFingerOnJoystick(int fingerId) => joystickFingerId == fingerId;

	public static bool IsFingerOnAttack(int fingerId) => attackFingerId == fingerId;

	public static void Reset()
	{
		InputDeviceHud.KeyboardOpen = InputDeviceHud.MouseOpen = false;
		ResetLauncherControls();
		hotbarPress = null;
		parkedCursor = null;
		parkedStickOffset = null;
		precisionAimFinger = int.MinValue;
		gameplayUseWasDown = false;
		synthesizedWorldMouseLeft = false;
		mirroredWorldMouseLeft = false;
		lastHotbarSlot = -1;
		heldWheelDirection = 0;
		MobileMouseButtons.Reset();
		MobileDashInput.Reset();
		MobileWorldInteraction.Reset();
		ResetInteractAim();
		MobileModKeybinds.Reset();
		MobileKeyboardBindings.Reset();
		ResetMapInteraction();
		Grapple.Reset();
		pendingGrappleDirection = null;
		grappleContactThisFrame = int.MinValue;
		radialsByContact.Clear();
		radialContactsThisFrame.Clear();
		Contacts.Clear();
		touchFingerIds.Clear();
		currentTouchFingerIds.Clear();
		CurrentActions.Clear();
		PreviousActions.Clear();
		externalUiContacts.Clear();
		buttonOwners.Clear();
		npcHudContacts.Clear();
		PressedActions.Clear();
		joystickFingerId = attackFingerId = int.MinValue;
		activeMoveStick = activeAimStick = default;
		MoveKnobOffset = JoystickVector = AttackKnobOffset = Vector2.Zero;
		AttackHeld = AttackJustPressed = HasAnyControlTouch = EnabledThisFrame = false;
		TargetLockEnabled = false;
		otherSmartCursor = true;
		aimStickMode = AimStickMode.LeftClick;
		UseInteractSwapped = false;
		manualAimOnly = false;
		lastAimSetting = null;
		pendingAimTap = null;
		InputReset?.Invoke();
		StatusText = string.Empty;
		statusTextTime = 0;
		mouseWasDown = false;
		waitForMouseRelease = true;
		ResetTouchAim();
		MobileTargetLock.Reset();
	}

	private static readonly HashSet<MobileControlAction> lowerHudActions = new() {
		MobileControlAction.Jump, MobileControlAction.Grapple, MobileControlAction.Mount,
		MobileControlAction.TargetLockToggle, MobileControlAction.SmartCursor, MobileControlAction.Interact,
		MobileControlAction.AimModeToggle, MobileControlAction.UseItem, MobileControlAction.QuickPotions,
		MobileControlAction.Heal, MobileControlAction.Mana, MobileControlAction.Buff,
		MobileControlAction.Zoom, MobileControlAction.ZoomIn, MobileControlAction.ZoomOut
	};
	// Editable presets keep these slot IDs when players move or rebind a default button.
	private static readonly HashSet<string> lowerHudButtonIds = lowerHudActions
		.Select(action => "button-" + action).ToHashSet(StringComparer.Ordinal);

	private static bool DefaultInventoryButtonVisibility(string id, MobileControlAction action, bool mobileInventory,
		string modKeybind, MobileLauncherControl launcher, List<string> additional)
		=> MobileModKeybinds.ButtonKey(action, modKeybind, launcher) is string key && (InventoryModKey(key) || additional?.Exists(InventoryModKey) == true)
			|| action is MobileControlAction.EditCurrentPage || launcher?.String("keycode") == "ACTION_EditCurrentPage"
			|| action is MobileControlAction.PreviousHotbarSlot or MobileControlAction.NextHotbarSlot
			|| (id == null ? lowerHudActions.Contains(action) || action == MobileControlAction.Inventory && !mobileInventory
				: lowerHudButtonIds.Contains(id) || id == "button-Inventory" && !mobileInventory);

	private static bool InventoryModKey(string key) => key is "ImproveGame/MasterControl" or "ImproveGame/HugeInventory" or "RecipeBrowser/ToggleRecipeBrowser";

	private static bool DefaultInventoryStickVisibility(string id)
		=> id is null or "joystick-move" or "joystick-aim";

	internal static bool InventoryVisibilitySetting(MobileCustomControl control)
	{
		if (control.ShowInInventory is bool visible) return visible;
		if (control.Kind == MobileCustomControlKind.Joystick && control.Launcher == null && control.JoystickRole != MobileJoystickRole.Grapple)
			return DefaultInventoryStickVisibility(control.Id);
		return DefaultInventoryButtonVisibility(control.Id, control.Action, MobileInventorySystem.Enabled,
			control.Kind == MobileCustomControlKind.Button ? control.ModKeybind : null,
			control.Kind == MobileCustomControlKind.Button ? control.Launcher : null, control.AdditionalModKeybinds);
	}

	// A mod can suppress the hotbar layer without hiding the rest of the HUD.
	private static bool HotbarVisible => MobileJoystickSystem.MobileHotbarDrawn && !Main.playerInventory
		&& !Main.mapFullscreen && !Main.hideUI && !ControlsHidden;

	internal static bool ShowOnInventoryOverlay(MobileControlButton button)
		=> !ControlsHidden && !MobileKeyboardButton.IsDedicated(button)
			&& (!button.PartOfHotbar || HotbarVisible || Main.playerInventory && !MobileInventorySystem.Active && button.Action == MobileControlAction.Inventory)
			&& (button.Launcher?.Flag("isVisible", true) ?? true)
			&& (button.ShowInInventory ?? DefaultInventoryButtonVisibility(button.Id, button.Action, MobileInventorySystem.Active,
				button.ModKeybind, button.Launcher, button.CustomControl?.AdditionalModKeybinds));

	internal static bool IsButtonAvailable(MobileControlButton button)
	{
		if (MobileKeyboardButton.IsDedicated(button)) return false; // Drawn and captured above menus as well as gameplay.
		if (ControlsHidden && !IsControlVisibilityToggle(button)) return false;
		if (MobileJoystickConfig.Instance?.IsRalMode == true) {
			if (button.PartOfHotbar && !MobileMenuSystem.DrawingEditorHud) return false;
			if (button.Launcher != null && !button.Launcher.Flag("isVisible", true)) return false;
			if (Main.playerInventory && button.ShowInInventory == false) return false;
			return true;
		}
		if (InventoryGameplayControls || ShowNpcControls) return ShowOnInventoryOverlay(button);
		if (button.PartOfHotbar && !HotbarVisible && !MobileMenuSystem.DrawingEditorHud) return false;
		if (MobileChatSystem.BlocksControl(button.Center) && button.Action != MobileControlAction.Chat) return false;
		if (button.Launcher != null) return button.Launcher.Flag("isVisible", true) && !Main.mapFullscreen && !MobileInventorySystem.BlocksControl(button.Center);
		if (Main.mapFullscreen) return button.Action is MobileControlAction.Chat or MobileControlAction.Map or MobileControlAction.MapStyle
			or MobileControlAction.ZoomIn or MobileControlAction.ZoomOut;
		return !MobileInventorySystem.BlocksControl(button.Center);
	}

	internal static bool IsStickAvailable(MobileControlStick stick)
	{
		if (ControlsHidden || stick.Radius <= 0f) return false;
		if (MobileJoystickConfig.Instance?.IsRalMode == true)
			return !Main.playerInventory || stick.ShowInInventory != false;
		return !(InventoryGameplayControls || ShowNpcControls)
			|| (stick.ShowInInventory ?? DefaultInventoryStickVisibility(stick.Id));
	}

	private static bool IsControlVisibilityToggle(MobileControlButton button)
		=> button.HasVisibilityToggle || (button.Launcher != null && button.Launcher.HasVisibilityToggle);

	public static void Update()
	{
		bool previousAttackHeld = AttackHeld;
		bool previousRightHeld = AimRightClickHeld;
		int previousAttackFinger = attackFingerId;
		AttackJustPressed = false;
		if (statusTextTime > 0) {
			statusTextTime--;
		}

		MobileJoystickConfig config = MobileJoystickConfig.Instance;
		if (!Main.hasFocus) waitForMouseRelease = true;
		MobileTouchInput.RefreshInputMode();
		EnabledThisFrame = ShouldUseControls(config);
		if (!Main.hasFocus) externalUiContacts.Clear();
		MobileModKeybinds.BeginFrame();
		MobileKeyboardBindings.BeginFrame();
		PreviousActions.Clear();
		foreach (MobileControlAction action in CurrentActions) {
			PreviousActions.Add(action);
		}

		CurrentActions.Clear();
		PressedActions.Clear();
		Contacts.Clear();
		MoveKnobOffset = JoystickVector = Vector2.Zero;
		AttackHeld = false;
		AttackKnobOffset = Vector2.Zero;
		HasAnyControlTouch = false;
		radialContactsThisFrame.Clear();

		if (!EnabledThisFrame) {
			precisionAimFinger = int.MinValue;
			MobileResourceLayoutSystem.ResetBuffTouch();
			MobileControlsSession.Get<MobileMinimapSystem>().ResetButtonTouch();
			buttonOwners.Clear();
			heldWheelDirection = 0;
			hotbarPress = null;
			npcHudContacts.Clear();
			pendingAimTap = null;
			InputReset?.Invoke();
			ResetLauncherControls();
			MobileCalamityUiSystem.ReadInput(Array.Empty<MobileTouchContact>());
			ResetMapInteraction();
			ResetInteractAim();
			Grapple.Reset();
			pendingGrappleDirection = null;
			grappleContactThisFrame = int.MinValue;
			radialsByContact.Clear();
			if (Main.hasFocus && config?.EnableMobileControls == true && (MobileInventorySystem.Active || MobileChatSystem.Enabled && (MobileChatSystem.IsOpen || Main.drawingPlayerChat)) && !Main.gameMenu && !Main.dedServ && !Main.ingameOptionsWindow && !Main.inFancyUI)
				ReadTouchContacts(config);
			else {
				touchFingerIds.Clear();
				currentTouchFingerIds.Clear();
				mouseWasDown = false;
				waitForMouseRelease = !Main.hasFocus || PlayerInput.MouseInfo.LeftButton == Microsoft.Xna.Framework.Input.ButtonState.Pressed;
			}
			MobileChatSystem.UpdateInput();
			joystickFingerId = attackFingerId = int.MinValue;
			activeMoveStick = activeAimStick = default;
			ResetTouchAim();
			return;
		}

		if (lastAimSetting != config.AimMode) {
			lastAimSetting = config.AimMode;
			pendingAimTap = null;
			manualAimOnly = false;
			aimStickMode = AimStickMode.LeftClick;
		}
		Layout = CreateLayout(config);
		if (Main.myPlayer >= 0 && Main.myPlayer < Main.maxPlayers) {
			Player local = Main.LocalPlayer;
			if ((uint)local.selectedItem < 50) lastHotbarSlot = local.selectedItem;
			else if (HasHeldOnlyMouseItem && (uint)lastHotbarSlot < 50) local.oldSelectItem = lastHotbarSlot;
		}
		ReadTouchContacts(config);
		if (config.IsRalMode) {
			CaptureButtons();
			npcHudContacts.Clear();
			externalUiContacts.Clear();
			UpdateLauncherControls();
			UpdateRadialControls();
			UpdateGrappleControl();
			UpdateInteractAim();
			UpdateFingerAssignments();
			weaponOffset = null;
			if (AimStickHeld && attackFingerId != previousAttackFinger) weaponAim = default;
			UpdateAnalogControls();
			AttackJustPressed = AttackHeld && (!previousAttackHeld || attackFingerId != previousAttackFinger);
			UpdateButtonActions();
			JoinWeaponButtons();
			if (!AimStickHeld) ReleaseStickMotion(previousAttackFinger != int.MinValue);
			hotbarPress = null;
			ApplyImmediateActions();
			weaponAim = default;
			UpdateHeldZoom();
			return;
		}
		bool buffTouch = MobileResourceLayoutSystem.ReadBuffTouches(Contacts);
		CaptureButtons();
		bool minimapTouch = MobileControlsSession.Get<MobileMinimapSystem>().ReadButtonTouches(Contacts);
		foreach (var contact in Contacts) MobileExternalUiSystem.TraceStarsPress(contact);
		if (MobileInventorySystem.ReadHotbarDetailsContacts(Contacts) || buffTouch || minimapTouch) {
			HasAnyControlTouch = true;
			Main.mouseLeft = PlayerInput.Triggers.Current.MouseLeft = false;
			PlayerInput.Triggers.JustPressed.MouseLeft = false;
		}
		if (ShowNpcControls) {
			npcHudContacts.RemoveWhere(id => !Contacts.Exists(contact => contact.Id == id));
			foreach (var contact in Contacts) {
				if (contact.State == TouchLocationState.Pressed) npcHudContacts.Remove(contact.Id);
				if (MobileInventorySystem.OwnsContact(contact.Id) || MobileNpcDialogSystem.OwnsContact(contact.Id)) {
					npcHudContacts.Remove(contact.Id);
					continue;
				}
				if ((contact.State == TouchLocationState.Pressed && HitsHudControl(contact.Position, Layout)) || IsStickFinger(contact.Id)
					|| launcherGestures.ContainsKey(contact.Id) || IsRadialContact(contact.Id) || IsInteractContact(contact.Id) || IsGrappleContact(contact.Id))
					npcHudContacts.Add(contact.Id);
			}
		}
		else npcHudContacts.Clear();
		MobileChatSystem.UpdateInput();
		Contacts.RemoveAll(contact => MobileChatSystem.OwnsContact(contact.Id));
		externalUiContacts.RemoveWhere(id => id == MouseContactId ? !mouseWasDown : !currentTouchFingerIds.Contains(id));
		Contacts.RemoveAll(contact => {
			if (ButtonOwnsContact(contact.Id) || npcHudContacts.Contains(contact.Id) || IsStickFinger(contact.Id) || launcherGestures.ContainsKey(contact.Id) || MobileInventorySystem.OwnsContact(contact.Id))
				return false;
			if (externalUiContacts.Contains(contact.Id)) return true;
			if (contact.State == TouchLocationState.Pressed && ForegroundStickAt(contact.Position, Layout)) return false;
			if (MobileNativeInventorySlots.Contains(contact.Position)) {
				if (contact.State == TouchLocationState.Pressed) externalUiContacts.Add(contact.Id);
				return true;
			}
			bool overPanel = MobileExternalUiSystem.BlocksInventory(contact.Position);
			if (overPanel && MobileInventorySystem.Active && MobileCalamityUiSystem.IsMachineSlot(contact.Position)) return false;
			if (overPanel && contact.State == TouchLocationState.Pressed) externalUiContacts.Add(contact.Id);
			return overPanel;
		});
		MobileCalamityUiSystem.ReadInput(Contacts);
		Contacts.RemoveAll(contact => MobileCalamityUiSystem.OwnsContact(contact.Id));
		if (MobileCalamityUiSystem.Dragging) {
			Main.mouseLeft = PlayerInput.Triggers.Current.MouseLeft = false;
			PlayerInput.Triggers.JustPressed.MouseLeft = false;
		}
		ReadModContacts?.Invoke(Contacts);
		if (UpdateScreenPinch(config)) {
			HasAnyControlTouch = true;
			Main.mouseLeft = PlayerInput.Triggers.Current.MouseLeft = false;
			PlayerInput.Triggers.JustPressed.MouseLeft = false;
		}
		UpdateLauncherControls();
		UpdateRadialControls();
		UpdateGrappleControl();
		UpdateInteractAim();
		UpdateFingerAssignments();
		weaponOffset = null;
		if (AimStickHeld && attackFingerId != previousAttackFinger) weaponAim = default;
		UpdateAnalogControls();
		// Keep a started right-stick attack through a reversal across the player.
		// The 4.7-tile threshold still applies to the first press of every finger.
		if (previousRightHeld && AimRightClickMode && AimStickHeld && attackFingerId == previousAttackFinger
			&& FullWeaponCursor && CanUseWorldItem) AttackHeld = true;
		AttackJustPressed = AttackHeld && (!previousAttackHeld || attackFingerId != previousAttackFinger);
		UpdateButtonActions();
		JoinWeaponButtons();
		if (!AimStickHeld) ReleaseStickMotion(previousAttackFinger != int.MinValue);
		if (HotbarVisible) UpdateHotbarSelection(config);
		else hotbarPress = null;
		ApplyImmediateActions();
		if (!CanUseWorldItem || AimOnlyMode || ControlsHidden || Main.playerInventory || Main.LocalPlayer.talkNPC >= 0
			|| MobileTouchInput.UsingKeyboardMouse || HasExternalUiTouch || launcherCursorActive || TargetLockEnabled && MobileTargetLock.ActiveTarget != null
			|| !AimStickHeld && (HasButtonAimContact || DirectionalCursor || MoveStickAiming || MobileTrackpad.Enabled))
			weaponAim = default;
		else weaponOffset = weaponAim.Take(Main.LocalPlayer.HeldItem.type, AttackHeld);
		ResolveInteractTap();
		// Cache the logical aim before native world/UI zoom contexts restore the
		// input. A HUD contact's raw screen position is never the world aim.
		if ((!MobileTrackpad.Enabled && (HasAnyControlTouch || hasTouchAimPosition && Contacts.Count == 0 && MobileTouchInput.UsingTouch)
			|| MobileTrackpad.Enabled && (AttackHeld || HasExplicitTouchAim))
			&& !Main.playerInventory && !Main.mapFullscreen && Main.LocalPlayer.talkNPC < 0
			&& !HasExternalUiTouch && !MobileExternalUiSystem.BlocksInventory(new Vector2(Main.mouseX, Main.mouseY))) {
			if (!IsActionDown(MobileControlAction.PreviousHotbarSlot) && !IsActionDown(MobileControlAction.NextHotbarSlot))
				MobileJoystickPlayer.ApplyTouchAim();
			// World use is reconciled from its own contact in UpdateInput, after
			// this control pass. Never preserve the movement finger's mouse hold.
			Main.mouseLeft = PlayerInput.Triggers.Current.MouseLeft = false;
			PlayerInput.Triggers.JustPressed.MouseLeft = false;
		}
		UpdateHeldZoom();
		UpdateFullscreenMapGesture(Stopwatch.GetTimestamp());

		if (HasAnyControlTouch && !TouchpadLeft && Main.myPlayer >= 0 && Main.myPlayer < Main.maxPlayers) {
			Main.LocalPlayer.mouseInterface = true;
		}
	}

	public static bool ContactBelongsToControl(MobileTouchContact contact)
	{
		if (MobileInventorySystem.OwnsContact(contact.Id) || MobileNpcDialogSystem.OwnsContact(contact.Id)) return false;
		if (ButtonOwnsContact(contact.Id) || npcHudContacts.Contains(contact.Id)) return true;
		if (MobileChatSystem.OwnsContact(contact.Id)) return true;
		if (MobileCalamityUiSystem.OwnsContact(contact.Id)) return true;
		if (EnabledThisFrame && (IsGrappleContact(contact.Id) || IsInteractContact(contact.Id))) return true;
		if (EnabledThisFrame && IsRadialContact(contact.Id)) return true;
		if (!EnabledThisFrame) return false;
		if (joystickFingerId == contact.Id || attackFingerId == contact.Id) return true;
		if (contact.IsReleased || MobileNpcDialogSystem.ContainsPoint(contact.Position) || MobileInventorySystem.BlocksControl(contact.Position)
			|| MobileExternalUiSystem.BlocksInventory(contact.Position)) return false;
		return HitsDirectControl(contact, Layout);
	}

	internal static bool StartsOnDirectControl(TouchLocation touch, bool pointerControlsOnly = false, bool checkExistingOwners = true)
	{
		var config = MobileJoystickConfig.Instance;
		if (!ShouldUseControls(config) || !config.EnableTouchInput) return false;
		var point = touch.State == TouchLocationState.Pressed ? MobileTouchInput.UiPress(touch) : touch.Position;
		var contact = new MobileTouchContact(touch.Id, ScaleTouchPosition(point), touch.State);
		if (config.IsRalMode) {
			return HitsHudControl(contact.Position, CreateLayout(config), excludePassThrough: true);
		}
		// CreateWand receives this touch through its Silky control tree. Park the emulated world mouse.
		if (MobileExternalUiSystem.CreateWandUiAt(contact.Position) != null) return true;
		var layout = CreateLayout(config);
		if ((!Main.drawingPlayerChat || MobileChatSystem.IsOpen)
			&& (TopButtonAt(contact.Position, layout).HasValue || ForegroundStickAt(contact.Position, layout))) return true;
		if (MobileExternalUiSystem.HitsModPopup(contact.Position)) return false;
		if (checkExistingOwners && (MobileInventorySystem.OwnsContact(touch.Id) || MobileNpcDialogSystem.OwnsContact(touch.Id)
			|| MobileChatSystem.OwnsContact(touch.Id))) return false;
		if (MobileInventorySystem.HotbarDetailsContains(contact.Position)) return !pointerControlsOnly;
		if (ShowNpcControls && HitsHudControl(contact.Position, layout)) return true;
		return !MobileInventorySystem.BlocksControl(contact.Position) && !MobileNativeInventorySlots.Contains(contact.Position)
			&& !MobileChatSystem.BlocksControl(contact.Position) && !MobileNpcDialogSystem.ContainsPoint(contact.Position)
			&& !MobileExternalUiSystem.BlocksInventory(contact.Position) && HitsDirectControl(contact, layout);
	}

	internal static bool NpcHudCovers(Vector2 point) => ShowNpcControls && HitsHudControl(point, CreateLayout(MobileJoystickConfig.Instance));

	internal static bool PanelBlocksHudContact(MobileTouchContact contact) => MobileInventorySystem.OwnsContact(contact.Id)
		|| MobileNpcDialogSystem.OwnsContact(contact.Id) || !ButtonOwnsContact(contact.Id)
			&& (ShowNpcControls ? !npcHudContacts.Contains(contact.Id) : MobileInventorySystem.BlocksControl(contact.Position));

	private static bool HitsHudControl(Vector2 point, MobileControlLayout layout, bool excludePassThrough = false)
	{
		if (!excludePassThrough && MobileCalamityUiSystem.HitsInteractivePanel(point)) return false;
		// Sticks own the whole drag. Let their gameplay actions publish mouse buttons.
		if (TouchesStick(point, layout)) return true;
		foreach (MobileControlButton button in layout.Buttons) {
			if (excludePassThrough && button.Launcher?.Flag("isPassThrough") == true) continue;
			if (IsButtonAvailable(button) && button.Contains(point)) {
				return true;
			}
		}

		return false;
	}

	private static bool HitsDirectControl(MobileTouchContact contact, MobileControlLayout layout)
	{
		if (MobileMinimapSystem.HitsButton(contact.Position) || HitsHudControl(contact.Position, layout)) return true;
		return VisibleHotbarSlotAt(contact.Position);
	}

	internal static bool VisibleHotbarSlotAt(Vector2 point) => HotbarVisible && HitsHotbarSlot(
		MobileJoystickLayout.CreateHotbarLayout(MobileJoystickConfig.Instance), point.ToPoint());

	private static bool HitsHotbarSlot(MobileHotbarLayout hotbar, Point point)
	{
		for (int i = 0; i < MobileHotbarLayout.SlotCount; i++)
			if (hotbar.GetSlot(i).Contains(point)) return true;
		return false;
	}

	internal static bool InventoryGameplayControls => Main.playerInventory && Main.LocalPlayer.talkNPC < 0 && CanShowPanelControls;

	internal static bool ShowNpcControls => !Main.gameMenu && Main.hasFocus && Main.LocalPlayer.talkNPC >= 0
		&& CanShowPanelControls;

	private static bool CanShowPanelControls => !Main.gameMenu && !Main.hideUI
		&& !Main.mapFullscreen && !Main.ingameOptionsWindow && !Main.inFancyUI && !Main.editChest && !Main.editSign
		&& !Main.hairWindow && !Main.CreativeMenu.Enabled && !Main.LocalPlayer.creativeInterface
		&& (!Main.LocalPlayer.tileEntityAnchor.InUse || MobileInventorySystem.Active)
		&& !Main.LocalPlayer.dead && !Main.LocalPlayer.ghost && !PlayerInput.UsingGamepad && !AutoHiddenForKeyboardMouse
		&& !MobileMenuSystem.EditingInterfaceLayout && !MobileMenuSystem.EditingCustomControls
		&& MobileJoystickConfig.Instance?.EnableMobileControls == true;

	internal static bool ShouldUseControls(MobileJoystickConfig config)
	{
		if (config == null || !config.VirtualControlsEnabled || PlayerInput.UsingGamepad || StargazingTouch.Active || AutoHiddenForKeyboardMouse) {
			return false;
		}

		if (Main.dedServ || Main.gameMenu || !Main.hasFocus || Main.myPlayer < 0 || Main.myPlayer >= Main.maxPlayers) {
			return false;
		}

		Player player = Main.LocalPlayer;
		if (!player.active) {
			return false;
		}
		if (config.IsRalMode) {
			return true;
		}
		if (player.dead || player.ghost) {
			return false;
		}

		if ((player.talkNPC >= 0 ? !ShowNpcControls : Main.playerInventory && !InventoryGameplayControls)
			|| Main.editSign || Main.editChest || Main.ingameOptionsWindow || Main.inFancyUI) {
			return false;
		}

		return true;
	}

	internal static MobileControlLayout CreateLayout(MobileJoystickConfig config)
	{
		MobileControlLayout layout = Main.mapFullscreen && config?.IsRalMode != true ? CreateMapLayout(config)
			: MobileJoystickLayout.CreateControlsLayout(config, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		if (!ControlsHidden) return layout;
		MobileControlButton[] existing = layout.Buttons;
		for (int i = 0; i < existing.Length; i++) {
			if (IsControlVisibilityToggle(existing[i])) return layout;
		}
		MobileHotbarLayout hotbar = MobileJoystickLayout.CreateHotbarLayout(config);
		Rectangle restoreBounds = hotbar.SettingsButton;
		if (restoreBounds.IsEmpty) restoreBounds = hotbar.GetSlot(0);
		MobileControlButton restore = new(MobileControlAction.ToggleGameControls, "Settings", restoreBounds.Center.ToVector2(), restoreBounds.Width * .5f);
		var withRestore = new MobileControlButton[existing.Length + 1];
		Array.Copy(existing, withRestore, existing.Length);
		withRestore[existing.Length] = restore;
		return new MobileControlLayout(layout.JoystickCenter, layout.JoystickRadius, layout.AttackCenter, layout.AttackRadius,
			withRestore, layout.Scale, layout.Sticks);
	}

	private static void UpdateHotbarSelection(MobileJoystickConfig config)
	{
		var hotbar = MobileJoystickLayout.CreateHotbarLayout(config);
		Player player = Main.LocalPlayer;
		bool pressStillHeld = false;
		foreach (MobileTouchContact contact in Contacts) {
			if (contact.IsReleased || ButtonOwnsContact(contact.Id) || IsRadialContact(contact.Id) || IsGrappleContact(contact.Id) || IsInteractContact(contact.Id) || IsStickFinger(contact.Id)
				|| launcherGestures.ContainsKey(contact.Id) || MobileChatSystem.BlocksControl(contact.Position)
				|| ShowNpcControls && (npcHudContacts.Contains(contact.Id) || MobileNpcDialogSystem.OwnsContact(contact.Id) || MobileNpcDialogSystem.ContainsPoint(contact.Position))) continue;
			for (int i = 0; i < MobileHotbarLayout.SlotCount; i++) {
				Rectangle slot = hotbar.GetSlot(i);
				if (!slot.Contains(contact.Position.ToPoint())) continue;
				if (HasHeldOnlyMouseItem) {
					// Pre-select the post-suit hotbar slot without knocking HeldOnlyItem off slot 58.
					lastHotbarSlot = player.oldSelectItem = i;
					HasAnyControlTouch = true;
					break;
				}
				if (player.selectedItem != i || contact.State == TouchLocationState.Pressed)
					MobileInventorySystem.CloseHotbarDetails();
				player.selectedItem = i;
				lastHotbarSlot = i;
				HasAnyControlTouch = true;
				Item item = player.inventory[i];
				if (contact.State == TouchLocationState.Pressed) {
					hotbarPress = item.IsAir ? null : (contact.Id, i, item, contact.Position, Environment.TickCount64);
					pressStillHeld = hotbarPress.HasValue;
				}
				else if (hotbarPress is { } press && press.Finger == contact.Id && press.Slot == i
					&& ReferenceEquals(press.Item, item) && !item.IsAir) {
					float slop = Math.Max(4f, slot.Width * .16f);
					pressStillHeld = Vector2.DistanceSquared(press.Start, contact.Position) <= slop * slop;
					if (pressStillHeld && Environment.TickCount64 - press.Time >= HotbarInspectMilliseconds) {
						MobileInventorySystem.ShowHotbarDetails(i, slot);
						hotbarPress = null;
					}
				}
				break;
			}
		}
		if (!pressStillHeld || hotbarPress?.Slot != player.selectedItem) hotbarPress = null;
	}

	private static void ReadTouchContacts(MobileJoystickConfig config)
	{
		currentTouchFingerIds.Clear();
		if (config.EnableTouchInput) {
			bool trackpad = MobileTrackpad.Enabled;
			var controls = trackpad ? MobileTrackpad.ControlContacts : default;
			var touches = trackpad ? default : MobileTouchInput.GetState();
			int count = trackpad ? controls.Length : touches.Count;
			for (int i = 0; i < count; i++) {
				TouchLocation touch = trackpad ? controls[i] : touches[i];
				TouchLocationState state = touch.State;
				// Classify a press by its DOWN point. A fast swipe may already be over
				// a different HUD button when FNA publishes its first sample.
				Vector2 position = ScaleTouchPosition(state == TouchLocationState.Pressed
					? MobileTouchInput.UiPress(touch) : touch.Position);
				if (state is TouchLocationState.Pressed or TouchLocationState.Moved) {
					currentTouchFingerIds.Add(touch.Id);
					// A render-only poll may advance Pressed to Moved; catch-up
					// updates may also read the same Pressed sample more than once.
					state = touchFingerIds.Contains(touch.Id) ? TouchLocationState.Moved : TouchLocationState.Pressed;
				}
				Contacts.Add(new MobileTouchContact(touch.Id, position, state));
			}
		}
		touchFingerIds.Clear();
		touchFingerIds.UnionWith(currentTouchFingerIds);

		bool mouseLeft = Main.hasFocus && PlayerInput.MouseInfo.LeftButton == Microsoft.Xna.Framework.Input.ButtonState.Pressed;
		if (!mouseLeft) waitForMouseRelease = false;
		// The launcher maps a real touch to MouseInfo.LeftButton. Do not add it twice,
		// or let that synthetic hold become a fallback finger after touch-up.
		if (config.EnableTouchInput && MobileTouchInput.HasRawContacts && mouseLeft) waitForMouseRelease = true;
		bool fallbackDown = !MobileTrackpad.Enabled && !MobileTouchInput.UsingKeyboardMouse && config.EnableMouseFallback && mouseLeft && !waitForMouseRelease && Contacts.Count == 0;
		if (fallbackDown || mouseWasDown) {
			var mouse = PlayerInput.MouseInfo;
			var state = !fallbackDown ? TouchLocationState.Released : mouseWasDown ? TouchLocationState.Moved : TouchLocationState.Pressed;
			Vector2 position = new Vector2(mouse.X, mouse.Y);
			Contacts.Add(new MobileTouchContact(MouseContactId, position, state));
		}
		mouseWasDown = fallbackDown;
	}

	internal static Vector2 ScaleTouchPosition(Vector2 position)
	{
		float displayWidth = TouchPanel.DisplayWidth <= 0 ? PlayerInput.RealScreenWidth : TouchPanel.DisplayWidth;
		float displayHeight = TouchPanel.DisplayHeight <= 0 ? PlayerInput.RealScreenHeight : TouchPanel.DisplayHeight;
		if (displayWidth <= 0f || displayHeight <= 0f) {
			return position;
		}

		return new Vector2(position.X * PlayerInput.RealScreenWidth / displayWidth, position.Y * PlayerInput.RealScreenHeight / displayHeight);
	}

	private static void UpdateFingerAssignments()
	{
		if (ControlsHidden) {
			joystickFingerId = attackFingerId = int.MinValue;
			activeMoveStick = activeAimStick = default;
			MoveKnobOffset = JoystickVector = AttackKnobOffset = Vector2.Zero;
			AttackHeld = AttackJustPressed = false;
			ResetTouchAim();
			return;
		}
		bool joystickStillDown = false;
		bool attackStillDown = false;

		foreach (MobileTouchContact contact in Contacts) {
			if (contact.IsReleased || IsRadialContact(contact.Id) || IsGrappleContact(contact.Id) || IsInteractContact(contact.Id)
				|| MobileInventorySystem.OwnsContact(contact.Id) || MobileNpcDialogSystem.OwnsContact(contact.Id)) {
				continue;
			}

			if (contact.Id == joystickFingerId) {
				joystickStillDown = TryRefreshActiveStick(ref activeMoveStick) && IsStickAvailable(activeMoveStick);
			}

			if (contact.Id == attackFingerId) {
				attackStillDown = TryRefreshActiveStick(ref activeAimStick) && IsStickAvailable(activeAimStick);
			}
		}

		if (!joystickStillDown) {
			joystickFingerId = int.MinValue;
			activeMoveStick = default;
		}

		if (!attackStillDown) {
			gridAim = default;
			attackFingerId = int.MinValue;
			activeAimStick = default;
			ResetTouchAim(keepMotion: true);
		}

		foreach (MobileTouchContact contact in Contacts) {
			if (contact.IsReleased) {
				continue;
			}

			if (contact.State != TouchLocationState.Pressed || ButtonOwnsContact(contact.Id) || IsRadialContact(contact.Id) || IsGrappleContact(contact.Id) || IsInteractContact(contact.Id) || contact.Id == joystickFingerId || contact.Id == attackFingerId
				|| PanelBlocksHudContact(contact)) continue;

			foreach (MobileControlStick stick in Layout.Sticks) {
                if (!IsStickAvailable(stick) || Vector2.DistanceSquared(contact.Position, stick.Center) > stick.Radius * stick.Radius) continue;
                if (stick.Role == MobileJoystickRole.Move && joystickFingerId == int.MinValue) {
                    joystickFingerId = contact.Id;
                    activeMoveStick = stick;
                    HasAnyControlTouch = true;
                    break;
                }
                if (stick.Role == MobileJoystickRole.Aim && attackFingerId == int.MinValue) {
                    attackFingerId = contact.Id;
                    activeAimStick = stick;
                    // A press on the central knob recenters input for this drag
                    // only. A press farther out aims immediately.
                    Vector2 press = contact.Position - stick.Center;
                    float knob = stick.Radius * (24f / 73f);
                    aimPressOffset = LimitStickRange && press.LengthSquared() <= knob * knob ? press : Vector2.Zero;
                    HasAnyControlTouch = true;
                    break;
                }
            }
		}
	}

	private static bool TryRefreshActiveStick(ref MobileControlStick active)
	{
		if (Layout.Sticks == null) return false;
		foreach (MobileControlStick stick in Layout.Sticks) {
			if (active.Id != null ? stick.Id == active.Id : stick.Id == null && stick.Role == active.Role) {
				active = stick;
				return true;
			}
		}
		return false;
	}

	internal static Vector2 StickOffset(Vector2 delta, float radius)
	{
		Vector2 offset = delta / radius;
		return offset.LengthSquared() > 1f ? Vector2.Normalize(offset) : offset;
	}

	internal static bool PastStickThreshold(Vector2 offset, float threshold) => offset.LengthSquared() > threshold * threshold;

	private const float StickUseThreshold = .40f;

	private static bool LimitStickRange => MobileJoystickConfig.Instance?.LimitCursorRange == true;
	private static MobileStickRange StickRange(bool smart) => new(Main.LocalPlayer, smart,
		IsActionDown(MobileControlAction.AutoSelect) || PreviousActions.Contains(MobileControlAction.AutoSelect));

	private static Vector2 MoveStickAimPosition()
	{
		var config = MobileJoystickConfig.Instance;
		bool smart = SmartCursorEnabled;
		Vector2 axis = StickOffset(MoveKnobOffset * (smart ? config.CursorSensitivity : config.CrosshairSensitivity), 1f);
		Vector2 origin = MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter);
		if (config.LimitCursorRange) return StickRange(smart).DirectionTarget(origin, axis);
		CursorBounds(out var min, out var max);
		return MobileStickMotion.RayTarget(origin, axis * config.AimDistance * Main.GameViewMatrix.Zoom.X, min, max);
	}

	private static Vector2 aimPressOffset;
	private static Vector2? activeStickOffset;
	// World pixels, independent of the contact ID so a new press can turn mid-glide.
	private static Vector2 smartStickOffset;

	private static void ResetStickMotion()
	{
		gridAim = default;
		weaponAim = default;
		weaponOffset = null;
		smartStickOffset = Vector2.Zero;
		precisionAimFinger = int.MinValue;
	}

	// Publish after the world tap pass so a new finger, UI or lock always wins.
	internal static void PublishWeaponPointer()
	{
		if (!weaponOffset.HasValue) return;
		if (MobileWorldInteraction.ScreenAimActive || MobileWorldInteraction.OwnsWorldPress
			|| MobileWorldInteraction.UsesRightTrigger && !AimRightClickHeld
			|| MobileInventorySystem.WorldUseHeld || MobileExternalUiSystem.BlocksWorldClickThrough
			|| !AimStickHeld && (HasExplicitTouchAim || ItemUseControlHeld)) {
			weaponOffset = null;
			weaponAim = default;
			return;
		}
		if (WeaponPointer is { } point) MobileMouseButtons.PositionPointer(point);
	}

	private static void ReleaseStickMotion(bool releasedStickThisFrame)
	{
		if (AimOnlyMode || ControlsHidden || !CanUseWorldItem || launcherCursorActive || HasInteractAim || GrappleOwnsCursor
			|| MobileWorldInteraction.DirectUseHeld || MobileWorldInteraction.AimOnlyTouchHeld && !releasedStickThisFrame) {
			ResetStickMotion();
			return;
		}
		if (SmartCursorEnabled && !AimOnlyWorld) {
			if (smartStickOffset == Vector2.Zero || IsActionDown(PrimaryButton)) return;
			if (LimitStickRange) {
				if (!releasedStickThisFrame && !PreviousActions.Contains(PrimaryButton))
					smartStickOffset = MobileStickMotion.Truncate(smartStickOffset * (StickRange(true).WholeScreen ? .95f : .81f));
			} else smartStickOffset = MobileStickMotion.Recenter(smartStickOffset);
		} else smartStickOffset = Vector2.Zero;
		// Precision aim stays at the last displayed point. Only smart aim recenters.
	}

	// The native and styled pads draw the knob with different maximum travel.
	private static float AimKnobTravel => AimStick.Appearance is { GameSurface: false } && string.IsNullOrEmpty(AimStick.CustomTexture) ? .75f : .46f;

	private static Vector2 AdvanceStickCursor(Vector2 fingerDelta, Vector2 padCenter, float padRadius,
		Vector2 origin, out Vector2 target)
	{
		var config = MobileJoystickConfig.Instance;
		bool smart = SmartCursorEnabled;
		float sensitivity = smart ? config.CursorSensitivity : config.CrosshairSensitivity;
		Vector2 delta = MobileStickMotion.Displacement(fingerDelta, sensitivity);
		target = origin;
		if (AimOnlyMode) {
			// Relative movement across repeated drags. Neither a new press nor release moves the cross.
			Vector2 step = precisionAimFinger == attackFingerId ? delta - precisionAimAnchor : Vector2.Zero;
			precisionAimFinger = attackFingerId;
			precisionAimAnchor = delta;
			Vector2 point = AimOnlyCursor + step;
			if (!config.LimitCursorRange) return ClampItemCursor(point);
			var range = StickRange(false);
			point = range.Clamp(point);
			activeStickOffset = range.Offset(point);
			return point;
		}
		if (config.LimitCursorRange) {
			var range = StickRange(smart);
			Vector2 offset = smart ? smartStickOffset : activeStickOffset ?? parkedStickOffset ?? range.Offset(AimOnlyCursor);
			offset = range.Advance(offset, fingerDelta, padRadius, smart, sensitivity, out target);
			activeStickOffset = offset;
			smartStickOffset = smart ? offset : Vector2.Zero;
			return range.Screen(offset);
		}
		activeStickOffset = null;
		CursorBounds(out Vector2 min, out Vector2 max);
		float zoom = Main.GameViewMatrix.Zoom.X;
		Vector2 current = KeepPrecisionAim ? AimOnlyCursor
			: smart ? origin + smartStickOffset * zoom : hasTouchAimPosition ? BaseTouchAimPosition : origin;
		Vector2 size = new(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		bool grid = GridAimItem(Main.LocalPlayer.HeldItem);
		if (grid || HeldCategory is AimCategory.Tool or AimCategory.Placeable) {
			if (gridAim.HoldCenter(fingerDelta / padRadius, attackFingerId)) return current;
		} else gridAim = default;
		if (grid && KeepPrecisionAim) {
			target = MobileGridAim.Target(fingerDelta, padCenter, padRadius, config.CrosshairSensitivity, origin, size, min, max);
		} else {
			delta = MobileStickMotion.ExtendThrow(delta, fingerDelta, padCenter, padRadius, size, origin, min, max);
			target = smart ? MobileStickMotion.RayTarget(origin, delta, min, max) : Vector2.Clamp(origin + delta, min, max);
		}
		Vector2 next = Vector2.Clamp(MobileStickMotion.Follow(current, target), min, max);
		smartStickOffset = smart ? (next - origin) / zoom : Vector2.Zero;
		return next;
	}

	private static int precisionAimFinger = int.MinValue;
	private static Vector2 precisionAimAnchor;

	private static void UpdateAnalogControls()
	{
		foreach (var contact in Contacts) {
			if (contact.IsReleased) continue;
			Vector2 axis;
			if (contact.Id == joystickFingerId) {
				axis = (contact.Position - MoveStick.Center) / MoveStick.Radius;
				MoveKnobOffset = StickOffset(axis, 1f);
				bool move = PastStickThreshold(MoveKnobOffset, StickUseThreshold);
				JoystickVector = move ? Vector2.Normalize(MoveKnobOffset) * Math.Max(.65f, MoveKnobOffset.Length()) : Vector2.Zero;
				HasAnyControlTouch = true;
				continue;
			}
			if (contact.Id != attackFingerId) continue;
			Vector2 sample = MobileTouchInput.TryGetAimMotion(attackFingerId, out var latest) ? latest : contact.Position;
			Vector2 fingerDelta = sample - AimStick.Center;
			axis = fingerDelta / AimStick.Radius;
			float travel = AimKnobTravel;
			// RAL draws in pad-radius units; native textures draw in knob-travel units.
			AttackKnobOffset = StickOffset(axis, travel) * (travel == .75f ? travel : 1f);
			if (LimitStickRange) {
				fingerDelta -= aimPressOffset;
				axis = fingerDelta / AimStick.Radius;
			}
			HasAnyControlTouch = true;
			Vector2 origin = MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter);
			touchAimPosition = AdvanceStickCursor(fingerDelta, AimStick.Center, AimStick.Radius, origin, out var target);
			previousAimOrigin = origin;
			if (!AimOnlyMode) {
				if (FullWeaponCursor) {
					// The previous marker can still be on the opposite side during a reversal.
					// Fire depends on finger travel even if a short reach clips the target.
					var config = MobileJoystickConfig.Instance;
					Vector2 trigger = config.LimitCursorRange ? MobileStickMotion.Displacement(fingerDelta,
						SmartCursorEnabled ? config.CursorSensitivity : config.CrosshairSensitivity) : target - origin;
					float zoom = Main.GameViewMatrix.Zoom.X;
					AttackHeld = MobileStickMotion.BeyondFireRadius(trigger, zoom);
					if (AttackHeld) weaponAim.Set((target - origin) / zoom, Main.LocalPlayer.HeldItem.type);
				} else {
					float deadZone = NonWeaponUseDeadZone(Main.LocalPlayer.HeldItem);
					AttackHeld = axis.LengthSquared() >= deadZone * deadZone;
				}
			}
			hasTouchAimPosition = true;
			if (AimOnlyWorld || KeepPrecisionAim) {
				parkedCursor = touchAimPosition;
				parkedStickOffset = LimitStickRange ? activeStickOffset : null;
			}
		}
		if (!AimOnlyMode || !AimStickHeld) precisionAimFinger = int.MinValue;
	}

	// Launcher mouse controls use their own free cursor and sensitivity.
	private static void InitializeTouchAim(Vector2 contactPosition)
	{
		Vector2 origin = MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter);
		touchAimPosition = origin + (contactPosition - AimStick.Center) * MobileJoystickConfig.Instance.CursorSensitivity;
		previousAimOrigin = origin;
		hasTouchAimPosition = true;
	}

	private static void ResetTouchAim(bool keepMotion = false)
	{
		if (!keepMotion) ResetStickMotion();
		MobileInteractionTarget.Reset();
		activeStickOffset = null;
		touchAimPosition = Vector2.Zero;
		previousAimOrigin = null;
		hasTouchAimPosition = false;
	}

	private static void UpdateRadialControls()
	{
		foreach (MobileTouchContact contact in Contacts) {
			if (radialsByContact.TryGetValue(contact.Id, out var radial)) {
				radialContactsThisFrame.Add(contact.Id);
				var button = radial.Button;
				if (!IsButtonAvailable(button)) {
					radialsByContact.Remove(contact.Id);
					continue;
				}
				var committed = radial.Update(contact, out int slot);
				if (committed == MobileControlAction.ModKeybind && button.RadialModKeybinds?.Count > slot)
					MobileModKeybinds.Hold(button.RadialModKeybinds[slot], button.CustomControl?.AdditionalKeys(slot));
				if (committed == MobileControlAction.KeyboardKey && button.RadialKeyboardKeys?.Count > slot)
					MobileKeyboardBindings.Hold(button.RadialKeyboardKeys[slot]);
				if (committed.HasValue) CurrentActions.Add(committed.Value);
				if (!radial.Active) radialsByContact.Remove(contact.Id);
				else if (button.Action == MobileControlAction.Zoom && radial.Selection.HasValue)
					CurrentActions.Add(radial.Selection.Value);
				continue;
			}

			if (contact.State != TouchLocationState.Pressed || IsRadialContact(contact.Id) || IsGrappleContact(contact.Id) || IsInteractContact(contact.Id)
				|| contact.Id == joystickFingerId || contact.Id == attackFingerId
				|| PanelBlocksHudContact(contact)) continue;
			foreach (MobileControlButton button in Layout.Buttons) {
				if (button.Action is not (MobileControlAction.QuickPotions or MobileControlAction.Zoom or MobileControlAction.RadialMenu)
					|| !IsCapturedButton(contact.Id, button) || !IsButtonAvailable(button) || !button.Contains(contact.Position)) continue;
				radial = new MobileRadialControl();
				radial.Begin(button, contact);
				radialsByContact.Add(contact.Id, radial);
				radialContactsThisFrame.Add(contact.Id);
				break;
			}
		}
		// Missing contacts cancel silently. Dictionary.Remove preserves enumerators on .NET 10.
		foreach (int id in radialsByContact.Keys)
			if (!radialContactsThisFrame.Contains(id)) radialsByContact.Remove(id);
		if (radialContactsThisFrame.Count > 0) HasAnyControlTouch = true;
	}

	private static void UpdateButtonActions()
	{
		foreach (MobileTouchContact contact in Contacts) {
			// Held skill buttons must survive thumb drift, just like the item-use button.
			bool capturedUseButton = CanUseWorldItem && !Main.playerInventory && Main.LocalPlayer.talkNPC < 0
				&& buttonOwners.TryGetValue(contact.Id, out var owner) && (owner.Action is MobileControlAction.UseItem
					or MobileControlAction.SmartInteract or MobileControlAction.AutoSelect or MobileControlAction.SwapUseInteract
					|| owner.Action == MobileControlAction.ModKeybind && MobileModKeybinds.HoldableRadialKeys.Contains(owner.ModKeybind));
			if (contact.IsReleased || IsRadialContact(contact.Id) || IsGrappleContact(contact.Id) || IsInteractContact(contact.Id) || !capturedUseButton && PanelBlocksHudContact(contact)) {
				continue;
			}

			if (contact.Id == joystickFingerId || contact.Id == attackFingerId) {
				continue;
			}

			foreach (MobileControlButton button in Layout.Buttons) {
				if (button.Action is MobileControlAction.LauncherControl or MobileControlAction.Interact or MobileControlAction.QuickPotions or MobileControlAction.Zoom or MobileControlAction.RadialMenu or MobileControlAction.Unbound) continue;
				if (button.Action == MobileControlAction.Grapple) continue;
				if (button.Action == MobileControlAction.TogglePointerMode
					&& (contact.Id < 0 || contact.State != TouchLocationState.Pressed)) continue;
				// Closing the bag exposes this HUD button beneath the same contact.
				// A held or moved contact must not immediately open it again.
				if (button.Action is MobileControlAction.Inventory or MobileControlAction.Chat or MobileControlAction.Map or MobileControlAction.MapStyle
					or MobileControlAction.PerformanceDisplay or MobileControlAction.ToggleGameControls or MobileControlAction.EditCurrentPage
					&& contact.State != TouchLocationState.Pressed) continue;
				if (!IsCapturedButton(contact.Id, button) || !IsButtonAvailable(button) || !capturedUseButton && !button.Contains(contact.Position)) {
					continue;
				}

				// UseItem is a button only. Its finger never writes the aim stick's position.
				CurrentActions.Add(button.Action);
				if (button.Action == MobileControlAction.UseItem && contact.State == TouchLocationState.Pressed)
					PressedActions.Add(button.Action);
				// Carry an already-held button into a dialogue opened by this input frame.
				if (!ShowNpcControls) npcHudContacts.Add(contact.Id);
				if (button.Action == MobileControlAction.ModKeybind) MobileModKeybinds.Hold(button.ModKeybind, button.CustomControl?.AdditionalModKeybinds);
				if (button.Action == MobileControlAction.KeyboardKey) MobileKeyboardBindings.Hold(button.KeyboardKey);
				HasAnyControlTouch = true;
			}
		}

		foreach (MobileControlAction action in CurrentActions) {
			if (!PreviousActions.Contains(action)) {
				PressedActions.Add(action);
			}
		}
		if (IsActionDown(MobileControlAction.AutoSelect)) MobileKeyboardBindings.Hold("LeftShift");
		if (WasActionPressed(MobileControlAction.SwapUseInteract)) UseInteractSwapped = !UseInteractSwapped;
	}

    private static bool TouchesStick(MobileTouchContact contact)
        => TouchesStick(contact.Position, Layout);

    private static bool TouchesStick(Vector2 point, MobileControlLayout layout)
    {
        if (layout.Sticks == null) return false;
        foreach (var stick in layout.Sticks)
            if ((stick.Role is MobileJoystickRole.Move or MobileJoystickRole.Aim) && IsStickAvailable(stick)
                && Vector2.DistanceSquared(point, stick.Center) <= stick.Radius * stick.Radius) return true;
        return false;
    }

	private static bool TouchesAnyControl(MobileTouchContact contact)
	{
		if (launcherGestures.ContainsKey(contact.Id) || IsGrappleContact(contact.Id) || IsInteractContact(contact.Id)) return true;
		if (TouchesStick(contact)) return true;
		foreach (MobileControlButton button in Layout.Buttons)
			if (IsButtonAvailable(button) && button.Contains(contact.Position)) return true;
		return false;
	}

	private static bool synthesizedWorldMouseLeft;
	private static bool mirroredWorldMouseLeft;
	private static int lastHotbarSlot = -1;

    internal static void ClearSynthesizedWorldMouseLeft()
    {
        if (!synthesizedWorldMouseLeft) return;
        synthesizedWorldMouseLeft = false;
        Main.mouseLeft = false;
        Main.mouseLeftRelease = false;
    }

    internal static bool FreshPrimary => AttackJustPressed && AimAndUseMode || WasActionPressed(PrimaryButton)
        || WasActionPressed(MobileControlAction.SmartInteract) && MobileWorldInteraction.SmartUseLeft
        || WasActionPressed(MobileControlAction.MouseLeftAndRight);

    internal static void ApplyGameplayTriggers()
    {
        if (MobileJoystickConfig.Instance?.EnableMobileControls == true) {
            // Held projectiles (including InnoVault and Calamity holdout weapons) read
            // PlayerInput.Triggers or Main.mouseLeft during Player/Projectile updates.
            // Mirror Main.mouseLeft strictly during non-UI world use and clear it before UI passes.
            bool use = CanUseWorldItem && (!MobileWorldInteraction.UsesRightTrigger || MobileWorldInteraction.ControlMouseChord)
                && (MobileWorldInteraction.DirectUseHeld || MobileInventorySystem.WorldLeftUseHeld || ItemUseControlHeld);
            bool canMirrorMouseLeft = !Main.playerInventory && !Main.gameMenu && !Main.inFancyUI && !Main.mapFullscreen
                && (!Main.drawingPlayerChat || MobileChatSystem.IsOpen) && !HasExternalUiTouch
                && !MobileChatSystem.BlocksControl(new Vector2(Main.mouseX, Main.mouseY))
                && !MobileExternalUiSystem.BlocksInventory(new Vector2(Main.mouseX, Main.mouseY));
            if (use) {
                PlayerInput.Triggers.Current.MouseLeft = true;
                PlayerInput.Triggers.JustPressed.MouseLeft = !gameplayUseWasDown || FreshPrimary;
                PlayerInput.Triggers.JustReleased.MouseLeft = false;
                if (canMirrorMouseLeft) {
                    Main.mouseLeft = true;
                    Main.mouseLeftRelease = !gameplayUseWasDown || FreshPrimary;
                    synthesizedWorldMouseLeft = true;
                    mirroredWorldMouseLeft = true;
                }
            }
            else if (gameplayUseWasDown && !PlayerInput.Triggers.Current.MouseLeft) {
                PlayerInput.Triggers.JustReleased.MouseLeft = true;
                if (synthesizedWorldMouseLeft || mirroredWorldMouseLeft) {
                    Main.mouseLeft = false;
                    Main.mouseLeftRelease = true;
                    synthesizedWorldMouseLeft = false;
                    mirroredWorldMouseLeft = false;
                }
            }
            else {
                mirroredWorldMouseLeft = false;
                if (synthesizedWorldMouseLeft) ClearSynthesizedWorldMouseLeft();
            }
            gameplayUseWasDown = use;
        }
        else {
            gameplayUseWasDown = false;
            mirroredWorldMouseLeft = false;
            if (synthesizedWorldMouseLeft) ClearSynthesizedWorldMouseLeft();
        }
        if (!EnabledThisFrame || Main.mapFullscreen) return;
        // CopyInto and mod ProcessTriggers run before SetControls. Expose stick direction there too.
        if (!Main.drawingPlayerChat) {
            ApplyHeldTrigger("Left", JoystickVector.X < -.25f);
            ApplyHeldTrigger("Right", JoystickVector.X > .25f);
            ApplyHeldTrigger("Up", JoystickVector.Y < -.45f);
            ApplyHeldTrigger("Down", JoystickVector.Y > .45f);
        }
        if (MobileJoystickLayout.OverlayMapVisible) {
            ApplyHeldTrigger(nameof(TriggersSet.MapAlphaDown), IsActionDown(MobileControlAction.MapAlphaDown));
            ApplyHeldTrigger(nameof(TriggersSet.MapAlphaUp), IsActionDown(MobileControlAction.MapAlphaUp));
        }
        ApplyHeldTrigger(nameof(TriggersSet.SmartSelect), IsActionDown(MobileControlAction.AutoSelect));
        ApplyHeldTrigger("QuickHeal", IsActionDown(MobileControlAction.Heal));
        ApplyHeldTrigger("QuickMana", IsActionDown(MobileControlAction.Mana));
        ApplyHeldTrigger("QuickBuff", IsActionDown(MobileControlAction.Buff));
        bool mount = IsActionDown(MobileControlAction.Mount) || IsActionDown(MobileControlAction.QuickMount);
        PlayerInput.Triggers.Current.QuickMount |= mount;
        if (mount) {
            PlayerInput.Triggers.JustPressed.QuickMount = !PlayerInput.Triggers.Old.QuickMount;
            PlayerInput.Triggers.JustReleased.QuickMount = false;
        }
    }

    private static void ApplyHeldTrigger(string key, bool held)
    {
        if (!held) return;
        var triggers = PlayerInput.Triggers;
        triggers.Current.KeyStatus[key] = true;
        triggers.JustPressed.KeyStatus[key] = !triggers.Old.KeyStatus[key];
        triggers.JustReleased.KeyStatus[key] = false;
    }

	private static long nextWheelRepeat;
	private static int heldWheelDirection;

	internal static int SampleWheel(int direction, long now)
	{
		if (direction != heldWheelDirection) {
			heldWheelDirection = direction;
			nextWheelRepeat = now + 400;
			return direction;
		}
		if (direction == 0 || now < nextWheelRepeat) return 0;
		nextWheelRepeat = now + 100;
		return direction;
	}

	internal static void PressMapStyle() => ApplyHeldTrigger(nameof(TriggersSet.MapStyle), true);

	private static void ApplyImmediateActions()
	{
		Player player = Main.LocalPlayer;
		int direction = (IsActionDown(MobileControlAction.PreviousHotbarSlot) ? 1 : 0)
			- (IsActionDown(MobileControlAction.NextHotbarSlot) ? 1 : 0);
		if (direction != 0)
			MobileMouseButtons.PositionPointer(MobileTrackpad.WheelPointer);
		MobileMouseButtons.Scroll(SampleWheel(direction, Environment.TickCount64));
		if (WasActionPressed(MobileControlAction.ShowKeyboard)) MobileTextInputSystem.ShowKeyboard();
		if (WasActionPressed(MobileControlAction.KeyboardPanel)) InputDeviceHud.KeyboardOpen = !InputDeviceHud.KeyboardOpen;
		if (WasActionPressed(MobileControlAction.MousePanel)) InputDeviceHud.MouseOpen = !InputDeviceHud.MouseOpen;
		if (WasActionPressed(MobileControlAction.TogglePointerMode)) TogglePointerMode();
		if (WasActionPressed(MobileControlAction.PerformanceDisplay)) {
			MobilePerformanceHud.Cycle();
			SoundEngine.PlaySound(SoundID.MenuTick);
		}

		if (WasActionPressed(MobileControlAction.Inventory)) {
			player.ToggleInv();
			if (Main.playerInventory && MobileInventorySystem.Enabled) MobileInventorySystem.OpenedFromControl();
		}

		if (WasActionPressed(MobileControlAction.MapStyle)) {
			PressMapStyle();
		}
		else if (WasActionPressed(MobileControlAction.MapAlphaCycle)) {
			if (Main.mapFullscreen) { Main.mapFullscreen = false; Main.mapStyle = 1; }
			else Main.mapStyle = (Main.mapStyle + 1) % 3;
			SoundEngine.PlaySound(SoundID.MenuTick);
		}
		else if (WasActionPressed(MobileControlAction.Map)) {
			if (Main.mapFullscreen) {
				Main.mapFullscreen = false;
				SoundEngine.PlaySound(SoundID.MenuClose);
			}
			else {
				MobileChatSystem.Hide();
				player.TryOpeningFullscreenMap();
			}
		}

		if (WasActionPressed(MobileControlAction.Settings)) {
			IngameOptions.Open();
		}

		if (WasActionPressed(MobileControlAction.ToggleGameControls)) {
			MobileJoystickConfig.Instance.HideGameControls = !MobileJoystickConfig.Instance.HideGameControls;
			if (MobileJoystickConfig.Instance.HideGameControls) {
				MoveKnobOffset = JoystickVector = AttackKnobOffset = Vector2.Zero;
				AttackHeld = AttackJustPressed = false;
				MobileWorldInteraction.Reset();
				ResetTouchAim();
			}
			ShowStatusText(MobileSettingsCatalog.Text(MobileJoystickConfig.Instance.HideGameControls ? "GameControlsHidden" : "GameControlsShown"));
			SoundEngine.PlaySound(SoundID.MenuTick);
		}

		UpdateAimModeToggle(WasActionPressed(MobileControlAction.AimModeToggle));

		if (WasActionPressed(MobileControlAction.TargetLockToggle)) {
			TargetLockEnabled = !TargetLockEnabled;
			if (!TargetLockEnabled) MobileTargetLock.Release();
			ShowStatusText(MobileSettingsCatalog.Text(TargetLockEnabled ? "TargetLockEnabled" : "TargetLockDisabled"));

			SoundEngine.PlaySound(SoundID.MenuTick);
		}

		if (WasActionPressed(MobileControlAction.SmartCursor)) ToggleSmartCursor();

		if (WasActionPressed(MobileControlAction.Chat)) {
			MobileChatSystem.Toggle();
		}

		if (WasActionPressed(MobileControlAction.CycleUseProfile)) CycleTargetLockPriority();
		if (WasActionPressed(MobileControlAction.Loadout1)) player.TrySwitchingLoadout(0);
		if (WasActionPressed(MobileControlAction.Loadout2)) player.TrySwitchingLoadout(1);
		if (WasActionPressed(MobileControlAction.Loadout3)) player.TrySwitchingLoadout(2);
		if (WasActionPressed(MobileControlAction.SwitchLoadout)) player.TrySwitchingLoadout((player.CurrentLoadoutIndex + 1) % player.Loadouts.Length);
	}

	private static void ShowStatusText(string text)
	{
		StatusText = text;
		statusTextTime = StatusTextFrames;
	}

	private static void CycleTargetLockPriority()
	{
		var config = MobileJoystickConfig.Instance;
		var previous = config.TargetLockPriority;
		config.TargetLockPriority = previous == MobileTargetLockPriority.Nearest ? MobileTargetLockPriority.NearCursor : MobileTargetLockPriority.Nearest;
		try { config.SaveFromMobileMenu(); }
		catch (Exception error) when (error is System.IO.IOException or UnauthorizedAccessException) {
			config.TargetLockPriority = previous;
			MobileControlsSession.Logger.Warn("Unable to save target lock priority", error);
			ShowStatusText(MobileSettingsCatalog.Text("UnableToSaveSettings"));
			return;
		}
		ShowStatusText(MobileSettingsCatalog.Text(config.TargetLockPriority == MobileTargetLockPriority.Nearest ? "NearestTarget" : "TargetNearCursor"));
	}

	[DllImport("main", EntryPoint = "tml_pocket_bridge_sync_virtual_mouse")]
	private static extern int SyncVirtualMouse(int current);
	[DllImport("main", EntryPoint = "tml_pocket_bridge_publish_virtual_mouse")]
	private static extern void PublishVirtualMouse(int enabled);
	private static bool hasVirtualMouseBridge = true;

	internal static void PollVirtualMouseRequest()
	{
		if (!hasVirtualMouseBridge || MobileJoystickConfig.Instance is not { } config) return;
		int request;
		try { request = SyncVirtualMouse(config.ShowMouseCursor ? 1 : 0); }
		catch (Exception error) when (error is DllNotFoundException or EntryPointNotFoundException) {
			hasVirtualMouseBridge = false;
			return;
		}
		if (request < 0) return;
		SetPointerMode(request != 0);
		PublishVirtualMouse(MobileJoystickConfig.Instance.ShowMouseCursor ? 1 : 0);
	}

	private static void TogglePointerMode() => SetPointerMode(!MobileJoystickConfig.Instance.ShowMouseCursor);

	private static void SetPointerMode(bool enabled)
	{
		var config = MobileJoystickConfig.Instance;
		bool wasTrackpad = config.ShowMouseCursor;
		if (wasTrackpad == enabled) return;
		config.ShowMouseCursor = enabled;
		try { config.SaveFromMobileMenu(); }
		catch (Exception error) when (error is System.IO.IOException or UnauthorizedAccessException) {
			config.ShowMouseCursor = wasTrackpad;
			MobileControlsSession.Logger.Warn("Unable to save pointer mode", error);
			ShowStatusText(MobileSettingsCatalog.Text("UnableToSaveSettings"));
			return;
		}
		if (wasTrackpad) MobileTrackpad.SuppressDirectPointerUntilRelease();
		Main.mouseLeft = PlayerInput.Triggers.Current.MouseLeft = PlayerInput.Triggers.JustPressed.MouseLeft = false;
		ShowStatusText(MobileSettingsCatalog.Text(wasTrackpad ? "DirectTouchMode" : "TrackpadMode"));
		SoundEngine.PlaySound(SoundID.MenuTick);
	}

	private static void UpdateAimModeToggle(bool pressed)
	{
		long now = Environment.TickCount64;
		if (pendingAimTap is long first && now - first > AimDoubleTapMilliseconds) {
			pendingAimTap = null;
			aimStickMode = aimStickMode == AimStickMode.RightClick ? AimStickMode.LeftClick : AimStickMode.RightClick;
			ShowStatusText(AimModeLabel);
			SoundEngine.PlaySound(SoundID.MenuTick);
		}
		if (!pressed) return;
		if (!AimOnlyMode && pendingAimTap == null) {
			// Wait for a second press before committing a normal left/right switch.
			pendingAimTap = now;
			return;
		}
		pendingAimTap = null;
		// aimStickMode remembers the left/right selection while only aiming.
		if (!manualAimOnly) {
			// Switching modes during a short preview must not commit it as the resting cross.
			if (!DirectionalCursor && !MoveStickAiming && (DrawnCursor ?? (HasTouchAimPosition ? TouchAimPosition : null)) is { } cursor) {
				parkedCursor = cursor;
				parkedStickOffset = AimStickHeld && LimitStickRange ? StickRange(false).Offset(cursor) : null;
			}
			parkedCursor ??= MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter);
			MobileTargetLock.Suspend();
			AttackHeld = AttackJustPressed = false;
		}
		manualAimOnly = !manualAimOnly;
		ResetStickMotion();
		if (!manualAimOnly && KeepPrecisionAim) KeepAimOnlyCursorParked();
		ShowStatusText(AimModeLabel);
		SoundEngine.PlaySound(SoundID.MenuTick);
	}

	public static Item GetPriorityRightClickOrHeldItem()
	{
		if (Main.myPlayer < 0 || Main.myPlayer >= Main.maxPlayers) {
			return null;
		}

		Player player = Main.LocalPlayer;
		return player.HeldItem;
	}

	public static Item GetHeldItem()
	{
		if (Main.myPlayer < 0 || Main.myPlayer >= Main.maxPlayers) {
			return null;
		}

		return Main.LocalPlayer.HeldItem;
	}

}
