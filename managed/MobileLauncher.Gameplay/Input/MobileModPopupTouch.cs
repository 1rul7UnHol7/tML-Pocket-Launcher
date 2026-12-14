using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input.Touch;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

// Advance once per mod UI update. All mod callbacks in that tick see the same edge.
internal static class MobileModPopupTouch
{
    internal enum Phase { Hover, Down, Hold, Up }
    internal readonly record struct Sample(Vector2 Point, Phase Phase, Terraria.UI.UIState Target, int BagIndex = -1, Vector2 BagPoint = default, object SilkyUi = null, bool Untargeted = false);
    private static MobileExternalUiSystem.StorageHit? storageStart;
    private static Vector2 pressPoint;
    private static Terraria.UI.UIState target;
    private static object silkyUi;
    private static bool untargeted, claimedByUi;
    internal static void ClaimWorldTouch() => claimedByUi = true;
    private static Sample Pointer(Vector2 position, Phase phase) => new(position, phase, target, SilkyUi: silkyUi, Untargeted: untargeted);
    private static readonly Queue<Sample> edges = new();
    private static int finger = -1;
    private static Vector2 point;
    internal static Sample? Current { get; private set; }
    internal static Sample? Previous { get; private set; }
    // An unregistered panel sees the ordinary pointer and does its own hit testing.
    // Only a known panel owns the gesture exclusively against world interaction.
    internal static bool Captured => claimedByUi || finger >= 0 && !untargeted || Current is { Untargeted: false }
        || edges.TryPeek(out var next) && !next.Untargeted;

    internal static void Reset()
    {
        finger = -1;
        target = null;
        silkyUi = null;
        Current = Previous = null;
        untargeted = claimedByUi = false;
        storageStart = null;
        edges.Clear();
    }

    internal static void Update()
    {
        if (Main.gameMenu || !Main.hasFocus || Main.mapFullscreen || Main.ingameOptionsWindow || Main.inFancyUI
            || MobileChatSystem.IsOpen || MobileTouchInput.UsingKeyboardMouse || PlayerInput.UsingGamepad
            || MobileJoystickConfig.Instance is not { EnableMobileControls: true, EnableTouchInput: true }) {
            Reset();
            return;
        }
        Previous = Current;
        var touches = MobileTouchInput.GetState();
        if (finger >= 0 && untargeted && !MobileJoystickInput.AimOnlyMode) Cancel();
        if (finger >= 0) {
            bool found = false;
            foreach (var touch in touches) {
                if (touch.Id != finger) continue;
                found = true;
                point = MobileJoystickInput.ScaleTouchPosition(touch.Position);
                if (touch.State == TouchLocationState.Released) Release(point);
                else if (touch.State == TouchLocationState.Invalid) Cancel();
                break;
            }
            if (!found) Cancel();
        }
        // A second finger can operate an identified window while the first aims in the scene.
        int panelFinger = -1;
        if (finger < 0 || untargeted && !claimedByUi) {
            foreach (var touch in touches) {
                if (touch.State == TouchLocationState.Pressed)
                    MobileExternalUiSystem.TraceSilkyPress(MobileJoystickInput.ScaleTouchPosition(touch.Position), touch.Id);
                if (touch.Id == finger || touch.State != TouchLocationState.Pressed
                    || MobileJoystickInput.IsStickFinger(touch.Id) || MobileJoystickInput.ButtonOwnsContact(touch.Id)
                    || MobileInventorySystem.OwnsContact(touch.Id)) continue;
                if (!MobileExternalUiSystem.HitsModPopup(MobileJoystickInput.ScaleTouchPosition(touch.Position))) continue;
                panelFinger = touch.Id;
                if (finger >= 0) Cancel();
                break;
            }
        }
        if (finger < 0) {
            foreach (var touch in touches) {
                if (touch.State != TouchLocationState.Pressed || MobileJoystickInput.IsStickFinger(touch.Id)
                    || MobileJoystickInput.ButtonOwnsContact(touch.Id) || MobileInventorySystem.OwnsContact(touch.Id)) continue;
                var hit = MobileJoystickInput.ScaleTouchPosition(touch.Position);
                bool knownPanel = touch.Id == panelFinger;
                if (!knownPanel && (panelFinger >= 0 || !MobileJoystickInput.AimOnlyMode || !MobileJoystickInput.EnabledThisFrame
                    || Main.LocalPlayer.talkNPC >= 0 || MobileJoystickInput.StartsOnDirectControl(touch)
                    || MobileChatSystem.BlocksControl(hit) || MobileInventorySystem.BlocksControl(hit)
                    || MobileNativeInventorySlots.Contains(hit) || MobileMinimapSystem.TouchBounds().Contains(hit.ToPoint()))) continue;
                untargeted = !knownPanel;
                finger = touch.Id;
                pressPoint = point = hit;
                silkyUi = MobileExternalUiSystem.FrontmostSilkyUi(hit);
                if (silkyUi == null && !MobileExternalUiSystem.HitsForeignInterface(hit)) silkyUi = MobileExternalUiSystem.CreateWandUiAt(hit);
                target = silkyUi == null ? MobileExternalUiSystem.FrontmostModState(hit) : null;
                storageStart = silkyUi == null && Main.mouseItem.IsAir && MobileInventorySystem.Active ? MobileExternalUiSystem.StorageSlotAt(hit) : null;
                if (storageStart is { } slot && !ReferenceEquals(slot.Root, MobileExternalUiSystem.FrontmostModRoot(hit))) storageStart = null;
                // Unknown panels need the real down edge before a world tap can finish on release.
                if (knownPanel) edges.Enqueue(Pointer(hit, Phase.Hover));
                edges.Enqueue(Pointer(hit, Phase.Down));
                break;
            }
        }
        Current = edges.TryDequeue(out var edge) ? edge : finger >= 0 ? Pointer(point, Phase.Hold) : null;
        if (Current == null || Current.Value.Phase is Phase.Hover or Phase.Down) claimedByUi = false;
        MobileExternalUiSystem.DispatchCreateWandTouch(Current);
    }

    private static void Release(Vector2 position)
    {
        int bag = storageStart.HasValue ? MobileInventorySystem.BagSlotAt(position) : -1;
        if (bag >= 0 && MobileExternalUiSystem.StorageSlotAt(pressPoint) is { } hit
            && ReferenceEquals(hit.Element, storageStart.Value.Element) && ReferenceEquals(hit.Root, storageStart.Value.Root))
            edges.Enqueue(new(pressPoint, Phase.Up, target, bag, position));
        else edges.Enqueue(Pointer(position, Phase.Up));
        storageStart = null;
        target = null;
        silkyUi = null;
        finger = -1;
    }

    internal static void CompleteWithdrawal(Terraria.UI.UIState state)
    {
        if (Current is not { BagIndex: >= 0 } sample || !ReferenceEquals(sample.Target, state)) return;
        Current = sample with { BagIndex = -1 };
        MobileInventorySystem.FinishStorageWithdrawal(sample.BagIndex, sample.BagPoint);
    }

    private static void Cancel()
    {
        edges.Clear();
        Release(new Vector2(-10000f));
    }

    internal readonly struct PointerScope : IDisposable
    {
        private readonly bool active, left, release, trackClaim, wasMouseInterface, wasBlockMouse;
        private readonly int x, y, lastX, lastY, originalX, originalY, originalLastX, originalLastY;
        private readonly Microsoft.Xna.Framework.Input.MouseState mouse, oldMouse;
        private readonly Microsoft.Xna.Framework.Input.MouseState? outerUiMouse;
        // SetZoom_UI and custom UI frameworks rebuild their logical pointer from these screen pixels.
        [System.Runtime.CompilerServices.UnsafeAccessor(System.Runtime.CompilerServices.UnsafeAccessorKind.StaticField, Name = "_originalMouseX")]
        private static extern ref int ScreenMouseX(PlayerInput unused);
        [System.Runtime.CompilerServices.UnsafeAccessor(System.Runtime.CompilerServices.UnsafeAccessorKind.StaticField, Name = "_originalMouseY")]
        private static extern ref int ScreenMouseY(PlayerInput unused);
        internal static Vector2 ScreenPosition => new(ScreenMouseX(null), ScreenMouseY(null));

        [System.Runtime.CompilerServices.UnsafeAccessor(System.Runtime.CompilerServices.UnsafeAccessorKind.StaticField, Name = "_originalLastMouseX")]
        private static extern ref int LastScreenMouseX(PlayerInput unused);
        [System.Runtime.CompilerServices.UnsafeAccessor(System.Runtime.CompilerServices.UnsafeAccessorKind.StaticField, Name = "_originalLastMouseY")]
        private static extern ref int LastScreenMouseY(PlayerInput unused);
        internal static Vector2 LastScreenPosition => new(LastScreenMouseX(null), LastScreenMouseY(null));

        internal PointerScope(bool enabled, float scale, Terraria.UI.UIState state = null, bool customPanel = false, bool silky = false)
            : this(enabled ? Current : null, scale, state, customPanel, silky) { }

        internal PointerScope(Sample? input, float scale, Terraria.UI.UIState state, bool customPanel = false, bool silky = false)
        {
            if (!Program.IsMainThread || input is not { } sample || !float.IsFinite(scale) || scale <= 0f) return;
            bool Receives(Sample value) => value.Untargeted || (customPanel ? value.Target == null && silky == (value.SilkyUi != null)
                : state != null && ReferenceEquals(state, value.Target));
            bool receivesTouch = Receives(sample);
            bool down = receivesTouch && sample.Phase is (Phase.Down or Phase.Hold);
            var offscreen = new Vector2(-10000f);
            var screen = receivesTouch ? sample.Point : offscreen;
            mouse = PlayerInput.MouseInfo; oldMouse = PlayerInput.MouseInfoOld;
            var oldPoint = screen;
            bool oldDown = receivesTouch && sample.Phase is (Phase.Hold or Phase.Up);
            if (receivesTouch && (Main.gameMenu || Main.inFancyUI)) {
                oldPoint = new Vector2(oldMouse.X, oldMouse.Y);
            } else if (receivesTouch && Previous is { } prior) {
                bool receivedPrevious = Receives(prior);
                oldPoint = receivedPrevious ? prior.Point : offscreen;
                oldDown = receivedPrevious && prior.Phase is (Phase.Down or Phase.Hold);
            }

            x = Main.mouseX; y = Main.mouseY; left = Main.mouseLeft; release = Main.mouseLeftRelease;
            originalX = ScreenMouseX(null); originalY = ScreenMouseY(null);
            originalLastX = LastScreenMouseX(null); originalLastY = LastScreenMouseY(null);
            lastX = Main.lastMouseX; lastY = Main.lastMouseY;
            // A drag must measure two panel samples, including the first tick after capture.
            if (sample.Phase is Phase.Hover or Phase.Down) oldPoint = screen;
            LastScreenMouseX(null) = (int)oldPoint.X; LastScreenMouseY(null) = (int)oldPoint.Y;
            Main.lastMouseX = (int)(oldPoint.X / scale); Main.lastMouseY = (int)(oldPoint.Y / scale);
            trackClaim = sample.Untargeted;
            wasMouseInterface = trackClaim && Main.LocalPlayer.mouseInterface;
            wasBlockMouse = Main.blockMouse;
            outerUiMouse = MobileMouseButtons.ScopedUiMouse;
            var rawScale = PlayerInput.RawMouseScale;
            var rawPoint = new Vector2(RawCoordinate(screen.X, rawScale.X), RawCoordinate(screen.Y, rawScale.Y));
            // Poll once before publishing the override. Nested scopes inherit the outer non-left buttons and wheel.
            var rawMouse = outerUiMouse ?? Microsoft.Xna.Framework.Input.Mouse.GetState();
            MobileMouseButtons.ScopedUiMouse = MobileMouseButtons.WithUiPointer(rawMouse, rawPoint, down);
            PlayerInput.MouseInfo = MobileMouseButtons.WithUiPointer(mouse, screen, down);
            PlayerInput.MouseInfoOld = MobileMouseButtons.WithUiPointer(oldMouse, oldPoint, oldDown);
            ScreenMouseX(null) = (int)screen.X; ScreenMouseY(null) = (int)screen.Y;
            Main.mouseX = receivesTouch ? (int)(screen.X / scale) : -10000;
            Main.mouseY = receivesTouch ? (int)(screen.Y / scale) : -10000;
            Main.mouseLeft = down;
            Main.mouseLeftRelease = !receivesTouch || sample.Phase != Phase.Hold;
            active = true;
        }
        private static float RawCoordinate(float screen, float scale) => float.IsFinite(scale) && scale > 0f
            ? MathF.Round(screen / scale) : screen;

        public void Dispose()
        {
            if (!active) return;
            MobileMouseButtons.ScopedUiMouse = outerUiMouse;
            PlayerInput.MouseInfo = mouse; PlayerInput.MouseInfoOld = oldMouse;
            ScreenMouseX(null) = originalX; ScreenMouseY(null) = originalY;
            LastScreenMouseX(null) = originalLastX; LastScreenMouseY(null) = originalLastY;
            Main.lastMouseX = lastX; Main.lastMouseY = lastY;
            Main.mouseX = x; Main.mouseY = y; Main.mouseLeft = left; Main.mouseLeftRelease = release;
            if (trackClaim && ((!wasBlockMouse && Main.blockMouse) || (!wasMouseInterface && Main.LocalPlayer.mouseInterface)))
                ClaimWorldTouch();
        }
    }
}
