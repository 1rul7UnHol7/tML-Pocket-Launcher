using System;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

internal readonly struct ControlPropertyLayout
{
    internal const int Width = 440, Header = 48;
    internal readonly int InventoryY, BindingY, DeleteY;
    internal int Height => Header + DeleteY + 48 + 42 + 8;

    internal ControlPropertyLayout(MobileCustomControl control, MobileControlAction? device, bool modName)
    {
        bool radial = control.Kind == MobileCustomControlKind.RadialMenu;
        int extra = device switch
        {
            MobileControlAction.KeyboardPanel => 144,
            MobileControlAction.MousePanel => 192,
            _ => 0
        };
        if (modName) extra += 48;
        if (modName || radial) extra += 48;
        InventoryY = 58 + extra;
        BindingY = InventoryY + 48;
        DeleteY = BindingY + (control.Launcher != null ? (control.Launcher.Type == "button" ? 48 : 0)
            : radial ? 176 : 48);
    }

    // Manual positions bypass this. Prefer the closest free space beside the
    // control, then avoid the toolbar as far as a small screen permits.
    internal static Rectangle Place(Rectangle screen, Rectangle control, Rectangle toolbar, int width, int height)
    {
        int left = control.Center.X < screen.Center.X ? control.Right : control.Left - width;
        int top = control.Center.Y - height / 2;
        Rectangle best = default;
        var score = (int.MaxValue, int.MaxValue, int.MaxValue);
        void Consider(int x, int y)
        {
            var rect = new Rectangle(Math.Clamp(x, screen.Left, screen.Right - width),
                Math.Clamp(y, screen.Top, screen.Bottom - height), width, height);
            var overlap = Rectangle.Intersect(rect, control);
            var tools = Rectangle.Intersect(rect, toolbar);
            var cost = (overlap.Width * overlap.Height, tools.Width * tools.Height,
                Math.Abs(rect.X - left) + Math.Abs(rect.Y - top));
            if (cost.CompareTo(score) >= 0) return;
            best = rect;
            score = cost;
        }

        Consider(left, top);
        if (score.Item1 == 0 && score.Item2 == 0) return best;
        Consider(control.Left - width, top);
        Consider(control.Right, top);
        Consider(control.Center.X - width / 2, control.Top - height);
        Consider(control.Center.X - width / 2, control.Bottom);
        Consider(left, toolbar.Bottom);
        Consider(left, toolbar.Top - height);
        Consider(toolbar.Left - width, top);
        Consider(toolbar.Right, top);
        return best;
    }
}
