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
    internal readonly record struct Route(string Layer, string Mod, Terraria.UI.UIElement Root, string HandleId = null);
    internal readonly record struct Sample(Vector2 Point, Phase Phase, Terraria.UI.UIState Target, int BagIndex = -1, Vector2 BagPoint = default, object SilkyUi = null, bool Untargeted = false, Route Custom = default, SlotDrop Drop = null);

    // Never write a mod's backing array. Keep a short-lived destination identity,
    // then let the recipient process its ordinary click with the native cursor.
    internal sealed record SlotDrop(Vector2 Point, MobileExternalUiSystem.StorageHit? Native,
        MobileExternalUiSystem.DrawnCell? Cell, MobileExternalUiSystem.SilkySlotHit? Silky)
    {
        internal bool Valid() => MobileInventorySystem.Active && Main.playerInventory && !MobileInventorySystem.HasItemGesture
            && !Main.LocalPlayer.HasLockedInventory() && Main.LocalPlayer.itemTime == 0 && Main.LocalPlayer.itemAnimation == 0
            && (!Native.HasValue || MobileExternalUiSystem.StorageSlotAt(Point) is { } hit && hit.SameSlot(Native.Value)
                && ReferenceEquals(hit.Element, Native.Value.Element))
            && (!Cell.HasValue || MobileExternalUiSystem.CellAt(Point) == Cell)
            && (!Silky.HasValue || MobileExternalUiSystem.SilkySlotAt(Point) is { } view
                && ReferenceEquals(view.Ui, Silky.Value.Ui) && ReferenceEquals(view.Slot, Silky.Value.Slot));
    }
    private static SlotDrop destination;
    private static Item carried;
    private static int carriedStack, carriedPrefix, carriedType;
    private static void ContinueDrop()
    {
        if (Current is { Phase: Phase.Up, Drop: { } drop } && finger < 0 && edges.Count == 0
            && !Main.mouseItem.IsAir && drop.Valid()) {
            destination = drop;
            carried = Main.mouseItem;
            carriedStack = carried.stack; carriedType = carried.type; carriedPrefix = carried.prefix;
            var route = default(Route);
            var ui = drop.Silky?.Ui;
            var state = ui == null ? MobileExternalUiSystem.CapturePanel(drop.Point, out route) : null;
            if (state == null && ui == null && route.Layer == null) { destination = null; carried = null; return; }
            var tap = new Sample(drop.Point, Phase.Hover, state, SilkyUi: ui, Custom: route);
            edges.Enqueue(tap);
            edges.Enqueue(tap with { Phase = Phase.Down });
            edges.Enqueue(tap with { Phase = Phase.Up });
        }
    }
    private static Route custom;
    private static Vector2 lastHeldPoint;
    private static bool heldSampleSent, dragging;
    private static bool AllowFallback => MobileJoystickInput.AimOnlyMode || !MobileTrackpad.Enabled;
    private static MobileExternalUiSystem.StorageHit? storageStart;
    private static MobileExternalUiSystem.DrawnCell? drawnStart;
    private static MobileExternalUiSystem.SilkySlotHit? silkyStart;
    private static MobileExternalUiSystem.DrawnCell? pressedCell;
    private static Item drawCursor;
    private static int drawStack, drawType, drawPrefix;
    private static bool drawInBag;
    private static bool CanDrawDown(Sample sample) => drawInBag == Main.playerInventory && (!drawInBag ||
        ReferenceEquals(drawCursor, Main.mouseItem) && drawCursor.stack == drawStack && drawCursor.type == drawType && drawCursor.prefix == drawPrefix
        && (!pressedCell.HasValue || pressedCell == MobileExternalUiSystem.CellAt(sample.Point)));

    internal static Sample? ForState(Terraria.UI.UIState state)
    {
        if (state == null || !ReferenceEquals(Current?.Target, state) || Current?.Custom.Layer != null) return Current;
        return DrawEdge();
    }
    private static readonly MobileExternalUiSystem.ListGesture listGesture = new();
    private static bool scrollingList;
    private static Vector2 pressPoint;
    // Polling layers can draw zero or multiple times between updates. Retain a
    // missed down only for its owner, and consume it once on the next draw.
    private static Sample? pendingDraw;
    private static bool drewDown;
    internal static Sample? ForLayer(string layer) {
        if (Current is { Target: null, Custom.Layer: { } name } && name == layer) return DrawEdge();
        return Current;
    }
    private static Sample? DrawEdge()
    {
        if (pendingDraw is { } pending) {
            pendingDraw = null;
            drewDown = true;
            if (CanDrawDown(pending)) return pending;
            return pending with { Phase = Phase.Hover, Point = new Vector2(-10000f) };
        }
        if (Current is { Phase: Phase.Down } down && drewDown) return down with { Phase = Phase.Hold };
        return Current;
    }
    private static Terraria.UI.UIState target;
    private static object silkyUi;
    private static bool untargeted, claimedByUi;
    internal static void ClaimWorldTouch() => claimedByUi = true;
    private static Sample Pointer(Vector2 position, Phase phase) => new(position, phase, target, SilkyUi: silkyUi, Untargeted: untargeted, Custom: custom);
    private static readonly Queue<Sample> edges = new();
    private static int finger = -1;
    private static Vector2 point;
    // Cursor motion uses the live owner, never a delayed Hover/Down/Up from the UI queue.
    private static bool wandGesture;
    internal static Vector2? WandPoint { get; private set; }
    internal static bool StartsOutsideWand(int id) => wandGesture && untargeted && finger == id && !claimedByUi;
    private static void SampleWandPoint(Vector2 screen)
    {
        if (wandGesture && screen.X >= 0 && screen.X < PlayerInput.RealScreenWidth
            && screen.Y >= 0 && screen.Y < PlayerInput.RealScreenHeight) WandPoint = screen;
    }
    internal static Sample? Current { get; private set; }
    internal static Sample? Previous { get; private set; }
    internal static Sample? OverrideForDraw(Sample? value) { var old = Current; Current = value; return old; }
    internal static bool Busy => finger >= 0 || edges.Count != 0 || Current.HasValue;
    // Match PlayerInput.SetZoom_Scaled: quantize to a screen pixel BEFORE applying
    // the reciprocal. Draw, UIState.Update and GetElementAt must agree at slot edges.
    internal static Vector2 LocalPoint(Vector2 point, float scale) =>
        new((int)((int)point.X * (1f / scale)), (int)((int)point.Y * (1f / scale)));
    // An unregistered panel sees the ordinary pointer and does its own hit testing.
    // Only a known panel owns the gesture exclusively against world interaction.
    internal static bool Captured => claimedByUi || finger >= 0 && !untargeted || Current is { Untargeted: false }
        || edges.TryPeek(out var next) && !next.Untargeted;

    internal static void Reset()
    {
        finger = -1;
        wandGesture = false;
        WandPoint = null;
        target = null;
        silkyUi = null;
        custom = default;
        Current = Previous = pendingDraw = null;
        drawnStart = pressedCell = null;
        silkyStart = null;
        drawCursor = null;
        drewDown = false;
        untargeted = claimedByUi = false;
        storageStart = null;
        listGesture.Reset();
        scrollingList = false;
        destination = null; carried = null;
        edges.Clear();
    }

    private static bool Reserved(int id) => MobileExternalUiSystem.OwnsForeignScrollContact(id)
        || MobileNpcDialogSystem.OwnsContact(id) || MobileChatSystem.OwnsContact(id);

    internal static void Update()
    {
        if (Main.gameMenu || Main.hideUI || !Main.hasFocus || Main.mapFullscreen || Main.ingameOptionsWindow || Main.inFancyUI
            || MobileChatSystem.IsOpen || MobileTouchInput.UsingKeyboardMouse || PlayerInput.UsingGamepad
            || MobileJoystickConfig.Instance is not { EnableMobileControls: true, EnableTouchInput: true }) {
            Reset();
            return;
        }
        ContinueDrop();
        if (destination != null && edges.TryPeek(out var expected) && expected.Phase != Phase.Up &&
            (!ReferenceEquals(Main.mouseItem, carried) || carried.IsAir || carried.stack != carriedStack
                || carried.type != carriedType || carried.prefix != carriedPrefix || !destination.Valid())) {
            edges.Clear(); destination = null; carried = null;
        }
        Previous = Current;
        WandPoint = null;
        var touches = MobileTouchInput.GetState();
        if (finger >= 0 && untargeted && !AllowFallback) Cancel();
        if (finger >= 0) {
            bool found = false;
            foreach (var touch in touches) {
                if (touch.Id != finger) continue;
                found = true;
                point = MobileJoystickInput.ScaleTouchPosition(touch.Position);
                // A stationary finger can oscillate across a one-pixel button edge.
                // Never filter again after a real drag has started.
                if (!dragging && !untargeted && Vector2.DistanceSquared(point, pressPoint) < 16f) point = pressPoint;
                else dragging = true;
                if (touch.State == TouchLocationState.Invalid) Cancel();
                else {
                    SampleWandPoint(point);
                    bool lifted = touch.State == TouchLocationState.Released;
                    if (listGesture.Active) {
                        var decision = listGesture.Step(point, lifted, false);
                        scrollingList = decision == Phase.Up;
                        if (decision == Phase.Down) {
                            edges.Enqueue(Pointer(pressPoint, Phase.Down));
                            if (lifted && Math.Abs(point.X - pressPoint.X) < 6f) point = pressPoint;
                        }
                    }
                    if (lifted) Release(scrollingList ? new Vector2(-10000f) : point, scrollingList);
                }
                break;
            }
            if (!found) Cancel();
        }
        // A second finger can operate an identified window while the first aims in the scene.
        int panelFinger = -1;
        if (destination == null && (finger < 0 || untargeted && !claimedByUi)) {
            foreach (var touch in touches) {
                if (touch.State == TouchLocationState.Pressed)
                    MobileExternalUiSystem.TraceSilkyPress(MobileJoystickInput.ScaleTouchPosition(touch.Position), touch.Id);
                if (touch.Id == finger || touch.State != TouchLocationState.Pressed
                    || MobileJoystickInput.IsStickFinger(touch.Id) || MobileJoystickInput.ButtonOwnsContact(touch.Id)
                    || MobileInventorySystem.OwnsContact(touch.Id) || Reserved(touch.Id)) continue;
                if (!MobileExternalUiSystem.HitsModPopup(MobileJoystickInput.ScaleTouchPosition(MobileTouchInput.UiPress(touch)))) continue;
                panelFinger = touch.Id;
                if (finger >= 0) Cancel();
                break;
            }
        }
        if (finger < 0 && destination == null) {
            foreach (var touch in touches) {
                if (touch.State != TouchLocationState.Pressed || MobileJoystickInput.IsStickFinger(touch.Id)
                    || MobileJoystickInput.ButtonOwnsContact(touch.Id) || MobileInventorySystem.OwnsContact(touch.Id) || Reserved(touch.Id)) continue;
                var hit = MobileJoystickInput.ScaleTouchPosition(MobileTouchInput.UiPress(touch));
                bool knownPanel = touch.Id == panelFinger;
                if (!knownPanel && (panelFinger >= 0 || !AllowFallback || !MobileJoystickInput.EnabledThisFrame || Main.hideUI
                    || MobileExternalUiSystem.BlocksInventory(hit)
                    || Main.LocalPlayer.talkNPC >= 0 || MobileJoystickInput.StartsOnDirectControl(touch)
                    || MobileChatSystem.BlocksControl(hit) || MobileInventorySystem.BlocksControl(hit)
                    || MobileNativeInventorySlots.Contains(hit) || MobileMinimapSystem.TouchBounds().Contains(hit.ToPoint()))) continue;
                // Bound the delay of a burst of taps. Never clear an older gesture's pending up.
                if (edges.Count >= 12) break;
                untargeted = !knownPanel;
                heldSampleSent = dragging = false;
                custom = default;
                finger = touch.Id;
                pressPoint = point = hit;
                silkyUi = knownPanel ? MobileExternalUiSystem.FrontmostSilkyUi(hit) : null;
                if (knownPanel && silkyUi == null && !MobileExternalUiSystem.HitsForeignInterface(hit)) silkyUi = MobileExternalUiSystem.CreateWandUiAt(hit);
                target = knownPanel && silkyUi == null ? MobileExternalUiSystem.CapturePanel(hit, out custom) : null;
                // A hover over the previous menu center can block ordinary world input even
                // for a new press far outside the buttons. Track both routes to release.
                wandGesture = !Main.playerInventory && Main.LocalPlayer.talkNPC < 0 && (knownPanel
                    ? MobileExternalUiSystem.IsWandMenu(target) : MobileExternalUiSystem.WandMenuVisible);
                SampleWandPoint(hit);
                storageStart = knownPanel && silkyUi == null && Main.mouseItem.IsAir && MobileInventorySystem.Active ? MobileExternalUiSystem.StorageSlotAt(hit) : null;
                silkyStart = silkyUi != null && Main.mouseItem.IsAir && MobileInventorySystem.Active ? MobileExternalUiSystem.SilkySlotAt(hit) : null;
                drawnStart = knownPanel && !storageStart.HasValue && silkyUi == null && MobileInventorySystem.Active
                    && Main.mouseItem.IsAir && MobileExternalUiSystem.CellAt(hit) is { } cell
                    && cell.Mod is not ("RecipeBrowser" or "MagicStorage") ? cell : null;
                // Unknown panels need the real down edge before a world tap can finish on release.
                scrollingList = false;
                if (knownPanel) edges.Enqueue(Pointer(hit, Phase.Hover));
                if (target != null && !storageStart.HasValue && !drawnStart.HasValue && !wandGesture && !MobileInventorySystem.HasItemGesture)
                    listGesture.Begin(target, hit, false);
                if (!listGesture.Active) edges.Enqueue(Pointer(hit, Phase.Down));
                break;
            }
        }
        Current = edges.TryDequeue(out var edge) ? edge : finger < 0 ? null
            : scrollingList ? Pointer(new Vector2(-10000f), Phase.Hover)
            : listGesture.Active ? Pointer(pressPoint, Phase.Hover) : Pointer(point, Phase.Hold);
        if (destination != null && Current is { Phase: Phase.Up }) { destination = null; carried = null; }
        if (Current is { Phase: Phase.Hold } hold && finger >= 0 && edges.Count == 0) {
            heldSampleSent = true;
            lastHeldPoint = hold.Point;
        }
        if (Current == null || Current.Value.Phase is Phase.Hover or Phase.Down) claimedByUi = false;
        // Never delay an item click past its gesture or replay it on a new panel.
        drewDown = false;
        if (Current is { Phase: Phase.Down, SilkyUi: null, Untargeted: false } down && (down.Target != null || down.Custom.Layer != null)) {
            pendingDraw = down;
            drawInBag = Main.playerInventory;
            drawCursor = Main.mouseItem;
            drawStack = drawCursor.stack; drawType = drawCursor.type; drawPrefix = drawCursor.prefix;
            pressedCell = drawInBag ? MobileExternalUiSystem.CellAt(down.Point) : null;
        } else if (Current is not { Phase: Phase.Hold or Phase.Up } active || pendingDraw?.Custom != active.Custom
            || !ReferenceEquals(pendingDraw?.Target, active.Target) || active.Point.X < 0 || drawInBag != Main.playerInventory) {
            pendingDraw = null;
            drawCursor = null;
            pressedCell = null;
        }
        MobileExternalUiSystem.DispatchCreateWandTouch(Current);
    }

    private static void Release(Vector2 position, bool cancelled = false)
    {
        listGesture.Reset();
        scrollingList = false;
        bool fromSlot = storageStart.HasValue || drawnStart.HasValue || silkyStart.HasValue;
        int bag = !cancelled && fromSlot ? MobileInventorySystem.BagSlotAt(position) : -1;
        // No transfer is fabricated. The mod must first put an item on the native
        // cursor. Only accept the same visible owner, slot and context on release.
        SlotDrop drop = null;
        bool sameSource = !cancelled && fromSlot && (storageStart is { } original && MobileExternalUiSystem.StorageSlotAt(pressPoint) is { } hit
            && hit.SameSlot(original) || drawnStart.HasValue && drawnStart == MobileExternalUiSystem.CellAt(pressPoint)
            || silkyStart is { } start && MobileExternalUiSystem.SilkySlotAt(pressPoint) is { } end
            && ReferenceEquals(start.Ui, end.Ui) && ReferenceEquals(start.Slot, end.Slot));
        if (sameSource && bag < 0 && Vector2.DistanceSquared(position, pressPoint) >= 64f) {
            var native = MobileExternalUiSystem.StorageSlotAt(position);
            var cell = MobileExternalUiSystem.CellAt(position);
            var silky = MobileExternalUiSystem.SilkySlotAt(position);
            if (cell?.Mod is not ("RecipeBrowser" or "MagicStorage") && (native.HasValue || cell.HasValue || silky.HasValue)
                && !(native is { } n && storageStart is { } s && n.SameSlot(s))
                && !(cell.HasValue && cell == MobileExternalUiSystem.CellAt(pressPoint))
                && !(silky.HasValue && ReferenceEquals(silky.Value.Slot, silkyStart?.Slot)))
                drop = new(position, native, cell, silky);
        }
        if (sameSource && (bag >= 0 || drop != null))
            edges.Enqueue(Pointer(pressPoint, Phase.Up) with { BagIndex = bag, BagPoint = position, Drop = drop });
        else {
            // A slider often updates only while the button is held. Preserve its last motion
            // even when the finger lifted before the queued Down reached UpdateUI.
            if (!cancelled && !fromSlot && Vector2.DistanceSquared(position, heldSampleSent ? lastHeldPoint : pressPoint) >= (heldSampleSent ? 1f : 16f))
                edges.Enqueue(Pointer(position, Phase.Hold));
            edges.Enqueue(Pointer(position, Phase.Up));
        }
        wandGesture = false;
        custom = default;
        storageStart = null;
        drawnStart = null;
        silkyStart = null;
        target = null;
        silkyUi = null;
        finger = -1;
    }

    internal static void CompleteWithdrawal(Terraria.UI.UIState state)
    {
        if (Current is not { BagIndex: >= 0 } sample || !ReferenceEquals(sample.Target, state) || Main.mouseItem.IsAir) return;
        Current = sample with { BagIndex = -1 };
        MobileInventorySystem.FinishStorageWithdrawal(sample.BagIndex, sample.BagPoint);
    }

    private static void Cancel()
    {
        // Remove only the active contact's queued edges, retaining earlier completed taps.
        if (edges.Count > 0) {
            int keep = 0, index = 0;
            foreach (var sample in edges) { index++; if (sample.Phase == Phase.Up) keep = index; }
            int count = edges.Count;
            for (int i = 0; i < count; i++) {
                var sample = edges.Dequeue();
                if (i < keep) edges.Enqueue(sample);
            }
        }
        Release(new Vector2(-10000f), cancelled: true);
    }

    internal readonly struct PointerScope : IDisposable
    {
        private readonly bool active, left, release, trackClaim, wasMouseInterface, wasBlockMouse;
        private readonly bool trigger, oldTrigger, pressedTrigger, releasedTrigger;
        private readonly int inputX, inputY, x, y, lastX, lastY, originalX, originalY, originalLastX, originalLastY;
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

        // Sprite layers enter after SetZoom_UI/Unscaled. Keep raw polling, screen
        // caches and the two logical coordinates in the same space until End.
        internal readonly struct LayerCoordinates : IDisposable
        {
            private readonly bool active;
            private readonly Vector2 screen, last, input;
            private readonly Microsoft.Xna.Framework.Input.MouseState raw, mouse, oldMouse;

            internal LayerCoordinates(Vector2 offset, float factor, float pixels)
            {
                if (MobileMouseButtons.ScopedUiMouse is not { } scoped || !Program.IsMainThread) return;
                active = true;
                raw = scoped;
                mouse = PlayerInput.MouseInfo; oldMouse = PlayerInput.MouseInfoOld;
                input = new(PlayerInput.MouseX, PlayerInput.MouseY);
                screen = ScreenPosition; last = LastScreenPosition;
                var now = (screen - offset) / factor;
                var before = (last - offset) / factor;
                ScreenMouseX(null) = PlayerInput.MouseX = (int)now.X;
                ScreenMouseY(null) = PlayerInput.MouseY = (int)now.Y;
                LastScreenMouseX(null) = (int)before.X; LastScreenMouseY(null) = (int)before.Y;
                var local = LocalPoint(now, pixels); var prior = LocalPoint(before, pixels);
                Main.mouseX = (int)local.X; Main.mouseY = (int)local.Y;
                Main.lastMouseX = (int)prior.X; Main.lastMouseY = (int)prior.Y;
                var ratio = PlayerInput.RawMouseScale;
                var device = new Vector2(RawCoordinate(now.X, ratio.X), RawCoordinate(now.Y, ratio.Y));
                MobileMouseButtons.ScopedUiMouse = Move(raw, device);
                PlayerInput.MouseInfo = Move(mouse, now); PlayerInput.MouseInfoOld = Move(oldMouse, before);
            }

            private static Microsoft.Xna.Framework.Input.MouseState Move(Microsoft.Xna.Framework.Input.MouseState state, Vector2 position)
                => MobileMouseButtons.WithUiPointer(state, position, state.LeftButton == Microsoft.Xna.Framework.Input.ButtonState.Pressed);

            public void Dispose()
            {
                if (!active) return;
                MobileMouseButtons.ScopedUiMouse = raw;
                PlayerInput.MouseInfo = mouse; PlayerInput.MouseInfoOld = oldMouse;
                PlayerInput.MouseX = (int)input.X; PlayerInput.MouseY = (int)input.Y;
                ScreenMouseX(null) = (int)screen.X; ScreenMouseY(null) = (int)screen.Y;
                LastScreenMouseX(null) = (int)last.X; LastScreenMouseY(null) = (int)last.Y;
            }
        }

        internal PointerScope(bool enabled, float scale, Terraria.UI.UIState state = null, bool customPanel = false, bool silky = false, Route receiver = default)
            : this(enabled ? Current : null, scale, state, customPanel, silky, receiver) { }

        internal PointerScope(Sample? input, float scale, Terraria.UI.UIState state, bool customPanel = false, bool silky = false, Route receiver = default, bool syntheticClick = false)
        {
            if (!Program.IsMainThread || input is not { } sample || !float.IsFinite(scale) || scale <= 0f) return;
            bool Receives(Sample value) => syntheticClick || value.Untargeted || (customPanel
                ? value.Target == null && silky == (value.SilkyUi != null) && Matches(value.Custom, receiver)
                : state != null && ReferenceEquals(state, value.Target));
            bool receivesTouch = Receives(sample);
            bool down = receivesTouch && sample.Phase is (Phase.Down or Phase.Hold);
            var offscreen = new Vector2(-10000f);
            var screen = receivesTouch ? sample.Point : offscreen;
            mouse = PlayerInput.MouseInfo; oldMouse = PlayerInput.MouseInfoOld;
            var oldPoint = screen;
            bool oldDown = receivesTouch && sample.Phase is (Phase.Hold or Phase.Up);
            if (syntheticClick) { oldPoint = screen; }
            else if (receivesTouch && (Main.gameMenu || Main.inFancyUI)) {
                oldPoint = new Vector2(oldMouse.X, oldMouse.Y);
            } else if (receivesTouch && Previous is { } prior) {
                bool receivedPrevious = Receives(prior);
                oldPoint = receivedPrevious ? prior.Point : screen;
                oldDown = receivedPrevious && prior.Phase is (Phase.Down or Phase.Hold);
                if (sample.Phase == Phase.Hold && drewDown) oldDown = true;
            }

            // Nested draw scopes replace the layer's mapped mouse. Apply its inverse once
            // to both samples here so raw polling and Main see the same placed panel.
            if (receivesTouch && state != null && !syntheticClick && MobileSpriteLayerLayout.HasPlacedLayer(state)) {
                screen = MobileSpriteLayerLayout.NativeScreenPoint(state, screen);
                oldPoint = MobileSpriteLayerLayout.NativeScreenPoint(state, oldPoint);
            } else if (receivesTouch && customPanel && receiver.Layer == null && receiver.Mod != null && !syntheticClick
                && MobileSpriteLayerLayout.MapCustom(sample.Custom, ref screen, ref oldPoint, out bool unscaled) && unscaled) {
                // The layer's own draw already maps its pointer at SpriteBatch.Begin.
                scale = 1f;
            }
            x = Main.mouseX; y = Main.mouseY; left = Main.mouseLeft; release = Main.mouseLeftRelease;
            inputX = PlayerInput.MouseX; inputY = PlayerInput.MouseY;
            originalX = ScreenMouseX(null); originalY = ScreenMouseY(null);
            originalLastX = LastScreenMouseX(null); originalLastY = LastScreenMouseY(null);
            lastX = Main.lastMouseX; lastY = Main.lastMouseY;
            // A drag must measure two panel samples, including the first tick after capture.
            if (sample.Phase is Phase.Hover or Phase.Down) { oldPoint = screen; oldDown = false; }
            LastScreenMouseX(null) = (int)oldPoint.X; LastScreenMouseY(null) = (int)oldPoint.Y;
            var previousLocal = LocalPoint(oldPoint, scale);
            Main.lastMouseX = (int)previousLocal.X; Main.lastMouseY = (int)previousLocal.Y;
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
            PlayerInput.MouseX = (int)screen.X; PlayerInput.MouseY = (int)screen.Y;
            ScreenMouseX(null) = (int)screen.X; ScreenMouseY(null) = (int)screen.Y;
            var local = LocalPoint(screen, scale);
            Main.mouseX = receivesTouch ? (int)local.X : -10000;
            Main.mouseY = receivesTouch ? (int)local.Y : -10000;
            var triggers = PlayerInput.Triggers;
            trigger = triggers.Current.MouseLeft; oldTrigger = triggers.Old.MouseLeft;
            pressedTrigger = triggers.JustPressed.MouseLeft; releasedTrigger = triggers.JustReleased.MouseLeft;
            triggers.Current.MouseLeft = down; triggers.Old.MouseLeft = oldDown;
            triggers.JustPressed.MouseLeft = down && !oldDown;
            triggers.JustReleased.MouseLeft = !down && oldDown;
            Main.mouseLeft = down;
            Main.mouseLeftRelease = !receivesTouch || sample.Phase != Phase.Hold;
            active = true;
        }
        private static bool Matches(Route owner, Route receiver)
        {
            if (owner.Layer == null) return true;
            if (receiver.Root != null) return ReferenceEquals(receiver.Root, owner.Root) && receiver.Layer == owner.Layer;
            if (receiver.Layer != null) return receiver.Layer == owner.Layer;
            return receiver.Mod != null && receiver.Mod == owner.Mod;
        }

        private static float RawCoordinate(float screen, float scale) => float.IsFinite(scale) && scale > 0f
            ? MathF.Round(screen / scale) : screen;

        public void Dispose()
        {
            if (!active) return;
            var triggers = PlayerInput.Triggers;
            triggers.Current.MouseLeft = trigger; triggers.Old.MouseLeft = oldTrigger;
            triggers.JustPressed.MouseLeft = pressedTrigger; triggers.JustReleased.MouseLeft = releasedTrigger;
            MobileMouseButtons.ScopedUiMouse = outerUiMouse;
            PlayerInput.MouseInfo = mouse; PlayerInput.MouseInfoOld = oldMouse;
            PlayerInput.MouseX = inputX; PlayerInput.MouseY = inputY;
            ScreenMouseX(null) = originalX; ScreenMouseY(null) = originalY;
            LastScreenMouseX(null) = originalLastX; LastScreenMouseY(null) = originalLastY;
            Main.lastMouseX = lastX; Main.lastMouseY = lastY;
            Main.mouseX = x; Main.mouseY = y; Main.mouseLeft = left; Main.mouseLeftRelease = release;
            if (trackClaim && ((!wasBlockMouse && Main.blockMouse) || (!wasMouseInterface && Main.LocalPlayer.mouseInterface)))
                ClaimWorldTouch();
        }
    }
}
