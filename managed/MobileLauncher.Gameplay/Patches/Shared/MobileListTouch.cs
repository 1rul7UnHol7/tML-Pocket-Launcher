using System;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameContent.UI.Elements;
using Terraria.ModLoader.UI.Elements;
using Terraria.UI;
using Phase = MobileJoystick.MobileModPopupTouch.Phase;
using Sample = MobileJoystick.MobileModPopupTouch.Sample;

namespace MobileJoystick;

public sealed partial class MobileExternalUiSystem
{
    // Both UIList and UIGrid draw their inner container at -_scrollbar.ViewPosition.
    // Move only the innermost scrollable list. A global wheel would also reach the hotbar.
    private static readonly Func<object, UIScrollbar> listBar = CompileFieldGetter<UIScrollbar>(typeof(UIList).GetField("_scrollbar", Flags));
    private static readonly Func<object, UIScrollbar> gridBar = CompileFieldGetter<UIScrollbar>(typeof(UIGrid).GetField("_scrollbar", Flags));
    private static UIScrollbar BarFor(UIElement e) => e is UIList ? listBar?.Invoke(e) : e is UIGrid ? gridBar?.Invoke(e) : null;

    internal sealed class ListGesture
    {
        private UIState owner;
        private UIElement list, button;
        private UIScrollbar bar;
        private Vector2 start, last;
        private float scale;
        private int waits;
        private bool scrolling;
        internal bool Active => owner != null;
        internal void Reset() { owner = null; list = button = null; bar = null; scrolling = false; waits = 0; }

        internal void Begin(UIState state, Vector2 screen, bool page)
        {
            Reset();
            if (state == null || Main.mouseItem is { IsAir: false } || HandlesPanelScroll.Exists(handles => handles(state))) return;
            if (page) {
                // Page touches arrive before UserInterface.Update fits the title list.
                using var menu = Main.gameMenu && ReferenceEquals(Main.MenuUI?.CurrentState, state)
                    ? new MobileModMenuLayout(Main.MenuUI) : default;
                scale = menu.Active ? menu.Scale : MobileUiScale.CurrentScale;
                if (!(scale > 0f) || !float.IsFinite(scale)) return;
                var point = MobileModPopupTouch.LocalPoint(screen, scale);
                using var scope = new MobileUiScale.ViewportScope(scale, setInput: false);
                using var pointer = new HitPosition(point);
                button = state.GetElementAt(point);
            } else {
                if (FrontmostPanel(screen, out var hit, out _) is not { } panel || !ReferenceEquals(panel.Root, state)) return;
                button = hit;
                scale = panel.Scale;
            }
            for (var e = button; e != null && e != state; e = e.Parent) {
                if (e is UIScrollbar || LooksLikeSlot(e)) break;
                if (BarFor(e) is not { } candidate || !TryReadUiScrollbarMetrics(candidate, out _, out _, out _, out _, false)) continue;
                owner = state; list = e; bar = candidate; start = last = screen;
                return;
            }
            Reset();
        }

        // A tap releases a queued down/up. Horizontal motion and a deliberate
        // long hold hand the gesture over to native sliders and draggable rows.
        internal Phase Step(Vector2 screen, bool released, bool page)
        {
            var delta = screen - start;
            var threshold = Math.Clamp(8f * scale, 6f, 18f);
            if (!scrolling && Math.Abs(delta.Y) >= threshold && Math.Abs(delta.Y) > Math.Abs(delta.X)) scrolling = true;
            UIElement root = list;
            while (root?.Parent != null) root = root.Parent;
            bool valid = ReferenceEquals(root, owner) && ReferenceEquals(BarFor(list), bar)
                && (page || ReferenceEquals(InputInterfaceFor(owner)?.CurrentState, owner) && DrawnUnscaled(owner).HasValue);
            if (!valid || screen.X < 0 || screen.Y < 0) { Reset(); return Phase.Up; }
            if (scrolling) {
                var a = page ? last : MobileSpriteLayerLayout.NativeScreenPoint(owner, last);
                var b = page ? screen : MobileSpriteLayerLayout.NativeScreenPoint(owner, screen);
                bar.ViewPosition += (a.Y - b.Y) / scale;
                last = screen;
                if (released) Reset();
                return Phase.Up;
            }
            if (!released && Math.Abs(delta.X) < threshold && ++waits < 7) return Phase.Hover;
            var local = MobileModPopupTouch.LocalPoint(page ? start : MobileSpriteLayerLayout.NativeScreenPoint(owner, start), scale);
            using var scope = new MobileUiScale.ViewportScope(scale, setInput: false);
            using var pointer = new HitPosition(local);
            bool same = ReferenceEquals(owner.GetElementAt(local), button);
            Reset();
            return same ? Phase.Down : Phase.Up;
        }
    }

    private static readonly ListGesture pageList = new();
    private static Sample? pendingPageUp;
    private static Vector2 pageStart;
    internal static void ClearPageGesture() { pageList.Reset(); pendingPageUp = null; }
    internal static bool TakePageUp(UIState page, out Sample sample)
    {
        sample = pendingPageUp.GetValueOrDefault();
        pendingPageUp = null;
        return sample.Phase == Phase.Up && ReferenceEquals(page, sample.Target);
    }
    internal static Sample FilterPage(Sample sample)
    {
        if (sample.Phase == Phase.Down) {
            pageStart = sample.Point;
            pageList.Begin(sample.Target, pageStart, true);
            return pageList.Active ? sample with { Phase = Phase.Hover } : sample;
        }
        if (!pageList.Active) return sample;
        bool release = sample.Phase == Phase.Up;
        var result = pageList.Step(sample.Point, release, true);
        if (result == Phase.Down) {
            if (release) pendingPageUp = sample with { Point = pageStart };
            return sample with { Point = pageStart, Phase = Phase.Down };
        }
        return sample with { Point = result == Phase.Hover ? pageStart : new Vector2(-10000f), Phase = Phase.Hover };
    }
}
