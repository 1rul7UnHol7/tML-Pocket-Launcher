using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

internal static partial class MobileJoystickInput
{
    private static int interactFingerId = int.MinValue, interactContactThisFrame = int.MinValue;
    private static MobileControlButton interactButton;
    private static Vector2? drawnCursor, interactTapPosition;
    private static bool drawnInInventory;
    internal static Vector2? DrawnCursor {
        get => drawnInInventory == Main.playerInventory ? drawnCursor : null;
        set { drawnInInventory = Main.playerInventory; drawnCursor = value; }
    }
    private static Vector2 interactStart;
    private static float interactPreviewRadius;
    private static bool interactDragging, interactCommitted, interactHoldInWorld, interactStartedInBag;
    // Only defer when a stationary tap has a contextual interaction to preserve.
    // A combat press must reach mod input on DOWN, even during an item animation.
    private const int WeaponSwipeWindowMs = 85;
    private static bool StartWeaponPressNow()
    {
        Player player = Main.LocalPlayer;
        if (MainAimActive || MobileWorldInteraction.LeftControlHeld || player.itemAnimation > 0
            || player.itemTime > 0 || player.channel || player.heldProj >= 0) return true;
        return !MobileInteractionArtwork.HasTarget && !Main.HasSmartInteractTarget
            && !player.cursorItemIconEnabled && !Main.HasInteractibleObjectThatIsNotATile;
    }
    private static bool awaitingWeaponDirection, weaponHold;
    private static long weaponHoldAt;
    // A fast swipe may be committed on up. A held weapon stays in alternate use
    // even when the finger returns to the center or starts moving after the delay.
    internal static bool WorldRightCombat => !UseInteractSwapped && WorldInteractHeld && !PlaceButtonUsesLeft
        && (interactDragging || !interactCommitted && weaponHold);
    internal static bool WorldNpcButtonHeld => WorldSecondaryHeld && !WorldRightCombat
        && MobileInteractionTarget.NpcAt(MobileWorldInteraction.ToWorld(TouchAimPosition)) != null;
    private static int inventoryRepeatCountdown;
    internal static bool InventoryInteractRepeat { get; private set; }
    internal static bool InventoryInteractRepeated { get; set; }
    private const int InventoryHoldDelay = 20, InventoryRepeatDelay = 7;
    private static bool CanHoldInteractInWorld => CanUseWorldItem && !Main.playerInventory && Main.LocalPlayer.talkNPC < 0;
    internal static Vector2 InteractKnobOffset { get; private set; }
    internal static bool IsInteractStick(MobileControlButton button) => InteractHeld
        && button.Action == MobileControlAction.Interact && IsCapturedButton(interactFingerId, button)
        && (InteractDragging || !MobileInteractionArtwork.HasTarget);
    internal static bool InteractHeld => interactFingerId != int.MinValue;
    internal static bool InteractDragging => InteractHeld && interactDragging;
    internal static bool WorldInteractHeld => interactHoldInWorld && !awaitingWeaponDirection && (InteractHeld || interactCommitted);
    internal static bool WorldSecondaryHeld => UseInteractSwapped
        ? CanHoldInteractInWorld && IsActionDown(SecondaryButton) : WorldInteractHeld && !PlaceButtonUsesLeft;
    private static bool HasInteractDirection => interactDragging && (InteractHeld || interactCommitted);
    internal static bool HasInteractAim => HasInteractDirection
        || (WorldInteractHeld || IsActionDown(SecondaryButton)) && interactTapPosition.HasValue;
    internal static Vector2? InventoryRightCursor => HasInteractAim ? InteractAimPosition : interactTapPosition;
    private static bool IsInteractContact(int id) => id == interactFingerId || id == interactContactThisFrame;

    private static void ResetInteractAim()
    {
        interactTapPosition = DrawnCursor = null;
        interactFingerId = interactContactThisFrame = int.MinValue;
        interactDragging = interactCommitted = interactHoldInWorld = interactStartedInBag = false;
        awaitingWeaponDirection = weaponHold = false;
        InventoryInteractRepeat = InventoryInteractRepeated = false;
        InteractKnobOffset = Vector2.Zero;
    }

    private static void SampleInteractDrag(MobileTouchContact contact)
    {
        // Use the same origin for crossing the threshold and steering. A swipe
        // starting on the left rim can already point right before crossing center.
        Vector2 sample = interactHoldInWorld && !contact.IsReleased && MobileTouchInput.TryGetAimMotion(contact.Id, out var latest)
            ? latest : contact.Position;
        Vector2 delta = sample - interactStart;
        float radius = System.Math.Max(1f, interactButton.Radius);
        float threshold = System.Math.Max(4f, radius * .2f);
        bool outside = delta.LengthSquared() >= threshold * threshold;
        // Once steering, crossing the center must not aim at the player's feet.
        // Resume as soon as the finger leaves the dead zone in any direction.
        if (!outside && (interactHoldInWorld || !interactDragging)) return;
        interactDragging = true;
        InteractKnobOffset = StickOffset(delta, radius);
    }

    private static void UpdateInteractAim()
    {
        interactContactThisFrame = int.MinValue;
        interactCommitted = InventoryInteractRepeat = false;
        if (!InteractHeld) {
            interactDragging = false;
            interactTapPosition = null;
        }
        if (InteractHeld) {
            bool found = false;
            foreach (MobileTouchContact contact in Contacts) {
                if (contact.Id != interactFingerId) continue;
                found = true;
                interactContactThisFrame = contact.Id;
                if (contact.State == TouchPhase.Invalid || !IsButtonAvailable(interactButton) || (MouseItemBlocksWorld && !MobileInventorySystem.Active)
                    || interactHoldInWorld && !CanHoldInteractInWorld || interactStartedInBag && !MobileInventorySystem.Active) {
                    interactFingerId = int.MinValue;
                    break;
                }
                SampleInteractDrag(contact);
                if (contact.IsReleased) {
                    interactFingerId = int.MinValue;
                    // A fast swipe may have only down and up samples. Publish its
                    // final position once, but never replay an already active hold.
                    if (awaitingWeaponDirection) {
                        interactCommitted = true;
                        awaitingWeaponDirection = false;
                    }
                    else if (!interactHoldInWorld && !InventoryInteractRepeated) {
                        interactCommitted = true;
                        CurrentActions.Add(MobileControlAction.Interact);
                    }
                }
                else if (interactStartedInBag && !UseInteractSwapped && !interactDragging && --inventoryRepeatCountdown == 0) {
                    InventoryInteractRepeat = true;
                    inventoryRepeatCountdown = InventoryRepeatDelay;
                }
                break;
            }
            if (!found) ResetInteractAim();
        }
        if (!InteractHeld && (interactContactThisFrame == int.MinValue || interactHoldInWorld && !interactCommitted)) {
            foreach (MobileTouchContact contact in Contacts) {
                if (contact.State != TouchPhase.Pressed || IsGrappleContact(contact.Id) || IsRadialContact(contact.Id)
                    || contact.Id == joystickFingerId || contact.Id == attackFingerId || (MouseItemBlocksWorld && !MobileInventorySystem.Active)
                    || PanelBlocksHudContact(contact)) continue;
                foreach (MobileControlButton button in Layout.Buttons) {
                    if (button.Action != MobileControlAction.Interact || !IsButtonAvailable(button)
                        || !IsCapturedButton(contact.Id, button) || !button.Contains(contact.Position)) continue;
                    interactFingerId = interactContactThisFrame = contact.Id;
                    interactButton = button;
                    interactStart = contact.Position;
                    // Choose once so opening a panel cannot turn this hold into a release click.
                    interactHoldInWorld = CanHoldInteractInWorld;
                    if (interactHoldInWorld) interactPreviewRadius = GrapplePadRadius(button.Radius);
                    interactStartedInBag = MobileInventorySystem.Active;
                    InventoryInteractRepeated = false;
                    inventoryRepeatCountdown = InventoryHoldDelay;
                    // The HUD finger can hide the native cursor before its release.
                    interactTapPosition = DrawnCursor;
                    interactDragging = false;
                    InteractKnobOffset = Vector2.Zero;
                    awaitingWeaponDirection = interactHoldInWorld && !PlaceButtonUsesLeft && !UseInteractSwapped;
                    weaponHold = awaitingWeaponDirection && FullWeaponCursor;
                    if (awaitingWeaponDirection) {
                        if (weaponHold && StartWeaponPressNow()) awaitingWeaponDirection = false;
                        else weaponHoldAt = System.Environment.TickCount64 + WeaponSwipeWindowMs;
                        SampleInteractDrag(contact);
                    }
                    if (weaponHold && !awaitingWeaponDirection) PressedActions.Add(MobileControlAction.Interact);
                    break;
                }
                if (InteractHeld) break;
            }
        }
        if (awaitingWeaponDirection && (!InteractHeld || interactDragging
            || weaponHold && (MainAimActive || System.Environment.TickCount64 >= weaponHoldAt))) awaitingWeaponDirection = false;
        if (!InteractHeld && !interactCommitted) {
            interactDragging = false;
            InteractKnobOffset = Vector2.Zero;
        }
        if (WorldInteractHeld) CurrentActions.Add(PlaceButtonUsesLeft && !UseInteractSwapped ? MobileControlAction.UseItem : MobileControlAction.Interact);
        if (interactContactThisFrame != int.MinValue) HasAnyControlTouch = true;
    }

    // The aim stick and UseItem are sampled after the interaction finger. Join
    // them in this same update even if a contextual tap was waiting for a swipe.
    private static void JoinWeaponButtons()
    {
        if (!awaitingWeaponDirection || !weaponHold || !InteractHeld
            || !(AttackHeld && AimAndUseMode || IsActionDown(PrimaryButton))) return;
        awaitingWeaponDirection = false;
        CurrentActions.Add(MobileControlAction.Interact);
        PressedActions.Add(MobileControlAction.Interact);
    }

    // Sample the cursor independently of HasInteractAim: the HUD finger is not a cursor.
    private static Vector2? VisibleCursor()
    {
        if (MainAimActive) return MainAimPoint;
        if (MobilePrecisionMagnifier.VisibleLockCursor is { } locked) return locked;
        if (WorldMarker is { } marker) return marker;
        Vector2 panel = default;
        if (InputDeviceHud.ReadPanelPointer(ref panel, out _)) return panel;
        if (MobileTrackpad.Enabled) return MobileTrackpad.ScreenPosition;
        return Main.playerInventory && !WasActionPressed(MobileControlAction.SmartCursor) ? DrawnCursor : null;
    }

    // Resting aim is independent from a contextual tap on the interact button.
    private static Vector2 RestingWorldCursor => SmartCursorEnabled
        ? MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter) : AimOnlyCursor;

    private static Vector2 MainAimPoint => MobilePrecisionMagnifier.VisibleLockCursor ?? WeaponPointer ?? MainAimPosition;
    internal static Vector2 RightControlCursor => MainAimActive ? MainAimPoint
        : HasInteractAim ? InteractAimPosition : VisibleCursor() ?? RestingWorldCursor;
    internal static Vector2 SmartActionCursor => VisibleCursor() ?? DrawnCursor
        ?? (HasTouchAimPosition ? TouchAimPosition : MobileMouseButtons.LastPointer);

    private static void ResolveInteractTap()
    {
        if (HasInteractDirection) return;
        if (!InteractHeld && !interactCommitted && !IsActionDown(SecondaryButton)) return;
        Vector2? cursor = VisibleCursor();
        if (Main.playerInventory) interactTapPosition = cursor ?? interactTapPosition;
        else if (!cursor.HasValue && interactCommitted && !UseInteractSwapped && MobileInteractionTarget.RestingChest() is { } tile)
            interactTapPosition = MobileWorldInteraction.ToScreen(tile.ToWorldCoordinates());
        else interactTapPosition = cursor ?? RestingWorldCursor;
    }

    internal static Vector2 InteractAimPosition => MainAimActive ? MainAimPoint
        : interactDragging
            ? interactHoldInWorld ? WorldInteractCursor()
                : ClampItemCursor(MobileWorldInteraction.ToScreen(Main.LocalPlayer.MountedCenter) + InteractKnobOffset * CharacterAimRadius)
            : interactTapPosition.Value;

    private static Vector2 WorldInteractCursor() => DirectionPreview(InteractKnobOffset, interactPreviewRadius);

    internal static float CharacterAimRadius => 80f * MobileJoystickLayout.GetControlScale(
        MobileJoystickConfig.Instance, PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
}
