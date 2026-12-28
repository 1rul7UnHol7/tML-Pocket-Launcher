using System;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

// Scoped overrides for explicit item transfers, dialogue and editor previews.
// Ordinary panel input is the engine mouse and never enters a replay queue.
internal static class MobileModPopupTouch
{
    internal enum Phase { Hover, Down, Hold, Up }
    internal readonly record struct Route(string Layer, string Mod, Terraria.UI.UIElement Root, string HandleId = null)
    {
        internal LegacyUiButton Button { get; init; }
    }
    internal readonly record struct Sample(Vector2 Point, Phase Phase, Terraria.UI.UIState Target,
        object SilkyUi = null, Route Custom = default);

    internal static Sample? Current { get; private set; }
    internal static Sample? Previous { get; private set; }

    internal static void OverrideForDraw(Sample? value)
    {
        Previous = value.HasValue ? Current : null;
        Current = value;
    }

    internal static bool Busy => Current.HasValue || MobileDirectPointer.InterfaceActive;
    internal static bool Captured => Busy;
    internal static void Reset() => Current = Previous = null;

    // Match PlayerInput.SetZoom_Scaled: quantize to a screen pixel BEFORE applying
    // the reciprocal. Draw, UIState.Update and GetElementAt must agree at slot edges.
    internal static Vector2 LocalPoint(Vector2 point, float scale) =>
        new((int)((int)point.X * (1f / scale)), (int)((int)point.Y * (1f / scale)));
    internal readonly struct PointerScope : IDisposable
    {
        private readonly bool active, left, release;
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

        // Only the receiving panel sees native coordinates. Restore all input surfaces
        // together, even when a mod restarts SpriteBatch or throws during its callback.
        internal readonly struct LayerCoordinates : IDisposable
        {
            private readonly bool active;
            private readonly Vector2 screen, last, input;
            private readonly int x, y, lastX, lastY;
            private readonly Microsoft.Xna.Framework.Input.MouseState? raw;
            private readonly Microsoft.Xna.Framework.Input.MouseState mouse, oldMouse;

            internal LayerCoordinates(ExternalUiTransform transform, float pixels, Vector2? hitTest = null)
            {
                if (!Program.IsMainThread || (!hitTest.HasValue && transform == ExternalUiTransform.Identity) || !(pixels > 0f)
                    || !float.IsFinite(pixels) || !(transform.Scale > 0f) || !float.IsFinite(transform.Scale)) return;
                active = true;
                x = Main.mouseX; y = Main.mouseY;
                lastX = Main.lastMouseX; lastY = Main.lastMouseY;
                raw = MobileMouseButtons.ScopedUiMouse;
                mouse = PlayerInput.MouseInfo; oldMouse = PlayerInput.MouseInfoOld;
                input = new(PlayerInput.MouseX, PlayerInput.MouseY);
                screen = ScreenPosition; last = LastScreenPosition;
                // A touch scope has already published exact screen samples. Without
                // one, mods can also drive Main.mouseX/Y directly (e.g. a trackpad).
                var current = raw.HasValue || LocalPoint(screen, pixels) == new Vector2(x, y)
                    ? screen : new Vector2(x, y) * pixels;
                var previous = raw.HasValue || LocalPoint(last, pixels) == new Vector2(lastX, lastY)
                    ? last : new Vector2(lastX, lastY) * pixels;
                var now = transform.Inverse(hitTest ?? current);
                var before = transform.Inverse(hitTest ?? previous);
                ScreenMouseX(null) = PlayerInput.MouseX = (int)now.X;
                ScreenMouseY(null) = PlayerInput.MouseY = (int)now.Y;
                LastScreenMouseX(null) = (int)before.X; LastScreenMouseY(null) = (int)before.Y;
                var local = LocalPoint(now, pixels); var prior = LocalPoint(before, pixels);
                Main.mouseX = (int)local.X; Main.mouseY = (int)local.Y;
                Main.lastMouseX = (int)prior.X; Main.lastMouseY = (int)prior.Y;
                var ratio = PlayerInput.RawMouseScale;
                var device = new Vector2(RawCoordinate(now.X, ratio.X), RawCoordinate(now.Y, ratio.Y));
                MobileMouseButtons.ScopedUiMouse = Move(raw ?? mouse, device);
                PlayerInput.MouseInfo = Move(mouse, now); PlayerInput.MouseInfoOld = Move(oldMouse, before);
            }

            private static Microsoft.Xna.Framework.Input.MouseState Move(Microsoft.Xna.Framework.Input.MouseState state, Vector2 position)
                => MobileMouseButtons.WithUiPointer(state, position, state.LeftButton == Microsoft.Xna.Framework.Input.ButtonState.Pressed);

            public void Dispose()
            {
                if (!active) return;
                Main.mouseX = x; Main.mouseY = y;
                Main.lastMouseX = lastX; Main.lastMouseY = lastY;
                MobileMouseButtons.ScopedUiMouse = raw;
                PlayerInput.MouseInfo = mouse; PlayerInput.MouseInfoOld = oldMouse;
                PlayerInput.MouseX = (int)input.X; PlayerInput.MouseY = (int)input.Y;
                ScreenMouseX(null) = (int)screen.X; ScreenMouseY(null) = (int)screen.Y;
                LastScreenMouseX(null) = (int)last.X; LastScreenMouseY(null) = (int)last.Y;
            }
        }

        internal PointerScope(bool enabled, float scale, Terraria.UI.UIState state = null, bool customPanel = false, bool silky = false, Route receiver = default)
            : this(enabled ? Current : null, scale, state, customPanel, silky, receiver) { }

        // A preview has no input owner. Keep polling mods off the editor's drag
        // even when they use Mouse.GetState instead of Main.mouseLeft.
        internal static PointerScope Preview() => new(new Sample(new Vector2(-10000f), Phase.Hover, null), 1f, null);

        internal PointerScope(Sample? input, float scale, Terraria.UI.UIState state, bool customPanel = false, bool silky = false, Route receiver = default, bool syntheticClick = false)
        {
            if (!Program.IsMainThread || input is not { } sample || !float.IsFinite(scale) || scale <= 0f) return;
            // A directly dispatched button must not also click via the layer's Mouse.GetState poll.
            bool Receives(Sample value) => value.Custom.Button == null && (syntheticClick || (customPanel
                ? value.Target == null && silky == (value.SilkyUi != null) && Matches(value.Custom, receiver)
                : state != null && ReferenceEquals(state, value.Target)));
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
        }
    }
}
