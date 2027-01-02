using System;
using System.Collections.Generic;
using System.Linq;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.ModLoader;
using PickerLayout = MobileJoystick.ControlLayerPickerLayout;

namespace MobileJoystick;

public partial class MobileMenuSystem
{
    private ControlLayerPicker layerPicker;
    private bool choosingLayerMod, editingLayerSearch;
    private readonly Dictionary<string, string> layerModNames = new(StringComparer.Ordinal);

    private string LayerModLabel(string id)
    {
        if (id == MobileExternalUiSystem.UnknownMod) return T("ModLayerUnknown");
        if (layerModNames.TryGetValue(id, out string name)) return name;
        return layerModNames[id] = ModLoader.TryGetMod(id, out var mod) ? ModDisplayName(mod) : id;
    }

    private static string WindowLabel(ModUiTarget target)
    {
        if (target.Window == "MagicStorage.UI.States.CraftingUIState") return T("ModLayerCrafting");
        if (target.Window == "MagicStorage.UI.States.StorageUIState") return T("ModLayerStorage");
        if (target.Window != null)
        {
            string name = target.Window[(Math.Max(target.Window.LastIndexOf('.'), target.Window.LastIndexOf('+')) + 1)..];
            if (name.EndsWith("UIState", StringComparison.Ordinal) && name.Length > 7) return name[..^7];
            if (name is not ("UIState" or "UIElement")) return name;
        }
        string prefix = target.Mod + ":";
        string layer = target.Layer.StartsWith(prefix, StringComparison.OrdinalIgnoreCase)
            ? target.Layer[prefix.Length..].Trim() : target.Layer;
        return layer.Length > 0 ? layer : target.Layer;
    }

    private static string PropertyControlName(MobileCustomControl control)
    {
        if (!string.IsNullOrWhiteSpace(control.Name)) return control.Name;
        if (control.Kind == MobileCustomControlKind.Joystick)
            return T("Joystick") + " · " + JoystickRoleLabel(control.JoystickRole);
        if (control.Kind != MobileCustomControlKind.Button) return T(control.Kind.ToString());
        var (action, key) = EditorBinding(control, -1);
        return action == MobileControlAction.LauncherControl ? key
            : CustomBindingLabel(action, key, key, control.AdditionalModKeybinds);
    }

    // Leave room for the identifying suffix of long class names and mod IDs.
    private void LayerLabel(SpriteBatch sb, string text, Rectangle area, float font, Color color)
    {
        text = text.Replace('\n', ' ').Replace('\r', ' ');
        var face = FontAssets.MouseText.Value;
        float limit = (area.Width / layout.Scale - 10) / (font * MobileUiMetrics.FontScale * 1.45f);
        if (text.Length > 8 && face.MeasureString(text).X > limit)
        {
            int left = 0, right = text.Length - 1;
            string Shorten(int n)
            {
                int end = n / 3, start = n - end;
                if (start > 0 && char.IsHighSurrogate(text[start - 1])) start--;
                if (end > 0 && char.IsLowSurrogate(text[^end])) end--;
                return text[..start] + "..." + text[^end..];
            }
            while (left < right)
            {
                int mid = (left + right + 1) / 2;
                if (face.MeasureString(Shorten(mid)).X <= limit) left = mid;
                else right = mid - 1;
            }
            text = Shorten(left);
        }
        Label(sb, text, area, font, color: color);
    }

    private bool DrawPropertyHeader(SpriteBatch sb, Rectangle panel, MobileCustomControl control)
    {
        for (int i = 0; i < 6; i++)
            sb.Draw(TextureAssets.MagicPixel.Value, PropertyAt(panel, 19 + i % 2 * 8, 17 + i / 2 * 8, 4, 4), InterfaceMuted);
        LayerLabel(sb, PropertyControlName(control), PropertyAt(panel, 45, 5, 297, 46), .72f, InterfaceGold);
        var close = PropertyAt(panel, 346, 7, 84, 40);
        DrawEditorSurface(sb, close);
        Label(sb, T("Close"), close, .61f, true);
        if (!Hit(close)) return false;
        FinishModName(true);
        selectedControlId = null;
        propertyPosition = null;
        return true;
    }

    private static string DirectionLabel(ModUiLayerPreference choice) =>
        T(choice == null ? "ModLayerDefault" : choice.Above ? "ModLayerAbove" : "ModLayerBelow");

    private string TargetLabel(ModUiLayerPreference choice) => choice?.Target is { } target
        ? LayerModLabel(target.Mod) + " / " + WindowLabel(target)
        : T(choice == null ? "ModLayerDefaultHint" : "ModLayerAll");

    private void FinishLayerSearch()
    {
        if (!editingLayerSearch) return;
        editingLayerSearch = false;
        CloseName(nameSession);
    }

    private void CloseLayerPicker()
    {
        if (editingLayerSearch) { FinishLayerSearch(); return; }
        if (choosingLayerMod) { choosingLayerMod = false; return; }
        DismissLayerPicker();
    }

    private void DismissLayerPicker()
    {
        FinishLayerSearch();
        layerPicker = null;
        choosingLayerMod = false;
    }

    private void OpenInterfaceLayerPicker(MobileCustomControl control)
    {
        if (control == null) return;
        var choices = MobileExternalUiSystem.WindowChoices();
        if (control.ModUiLayer?.Target is { } saved) choices.Add(saved);
        layerPicker = new ControlLayerPicker(choices.Select(t => new ControlLayerPicker.WindowRow(
            t, WindowLabel(t), LayerModLabel(t.Mod), MobileExternalUiSystem.WasObserved(t))), control.ModUiLayer);
        choosingLayerMod = false;
    }

    private void DrawLayerSearch(SpriteBatch sb, PickerLayout box)
    {
        if (editingLayerSearch)
        {
            int state = PollInlineText(out string value);
            if (state != 0) layerPicker.Search(value);
            if (state == 2) FinishLayerSearch();
        }
        int x = box.Split ? 500 : 255;
        int width = box.Width - x - 14;
        var search = box.At(x, 12, width - 50, 44);
        var field = box.At(x + 10, 12, width - 70, 44);
        var clear = box.At(box.Width - 60, 12, 46, 44);
        string query = layerPicker.Query;
        bool empty = query.Length == 0;
        DrawEditorSurface(sb, search, editingLayerSearch);
        if (empty && !editingLayerSearch)
            Label(sb, T("ModLayerSearch"), field, .58f, color: InterfaceMuted);
        else
            Label(sb, query, field, .62f, right: true, selection: editingLayerSearch ? (nameStart, nameEnd) : null);
        DrawEditorSurface(sb, clear, false, !empty);
        Label(sb, "×", clear, .85f, true, empty ? InterfaceMuted * .55f : Color.White);
        if (!empty && Hit(clear))
        {
            FinishLayerSearch();
            layerPicker.Search("");
        }
        if (!editingLayerSearch && Hit(search))
            editingLayerSearch = OpenInlineText(field, query, T("ModLayerSearch"));
    }

    private bool LayerButton(SpriteBatch sb, Rectangle bounds, string label, bool selected)
    {
        DrawEditorSurface(sb, bounds, selected);
        if (selected)
        {
            int bar = Math.Max(1, (int)(3 * layout.Scale));
            sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(bounds.X + bar, bounds.Y + bar * 2,
                bar, bounds.Height - bar * 4), InterfaceAccent);
        }
        Label(sb, label, bounds, .66f, true, selected ? InterfaceAccent : Color.White);
        return Hit(bounds);
    }

    private void DrawLayerPresets(SpriteBatch sb, PickerLayout box)
    {
        int w = (box.Width - 44) / 3;
        for (int i = 0; i < 3; i++)
        {
            bool above = i == 1;
            bool active = i == 0 ? layerPicker.Draft == null
                : layerPicker.Draft is { Target: null } global && global.Above == above;
            string label = i == 0 ? T("ModLayerDefault") : T(above ? "ModLayerAllAbove" : "ModLayerAllBelow");
            if (LayerButton(sb, box.At(14 + (w + 8) * i, 64, w, 46), label, active))
                layerPicker.Choose(i == 0 ? null : new(above));
        }
    }

    private void DrawLayerPager(SpriteBatch sb, PickerLayout box, bool mods)
    {
        int x = mods ? 14 : box.WindowX, w = mods ? box.ModWidth : box.WindowWidth;
        int pages = layerPicker.Pages(mods);
        if (pages == 1) return;
        int page = mods ? layerPicker.ModPage : layerPicker.WindowPage;
        int buttonWidth = Math.Min(124, (w - 84) / 2);
        for (int step = -1; step <= 1; step += 2)
        {
            bool enabled = page + step >= 0 && page + step < pages;
            var button = box.At(step < 0 ? x : x + w - buttonWidth, 431, buttonWidth, 42);
            DrawEditorSurface(sb, button, false, enabled);
            Label(sb, step < 0 ? "<" : ">", button, .72f, true, enabled ? Color.White : Color.Gray);
            if (enabled && Hit(button)) layerPicker.TurnPage(mods, step);
        }
        Label(sb, $"{page + 1} / {pages}", box.At(x + buttonWidth, 431, w - 2 * buttonWidth, 42), .58f, true, InterfaceMuted);
    }

    private void DrawLayerMods(SpriteBatch sb, PickerLayout box)
    {
        int w = box.ModWidth;
        if (LayerButton(sb, box.At(14, 116, w, 42), T("ModLayerAllMods") + $"  ({layerPicker.Mods.Length})", layerPicker.Filter == null))
        {
            layerPicker.SelectMod(null);
            choosingLayerMod = false;
        }
        int first = layerPicker.ModPage * ControlLayerPicker.Rows;
        for (int i = 0; i < ControlLayerPicker.Rows && first + i < layerPicker.Mods.Length; i++)
        {
            var mod = layerPicker.Mods[first + i];
            int y = PickerLayout.Top + i * PickerLayout.Step;
            var row = box.At(14, y, w, PickerLayout.RowHeight);
            bool selected = layerPicker.Filter == mod.Id;
            DrawEditorSurface(sb, row, selected);
            LayerLabel(sb, mod.Name, box.At(26, y, w - 63, PickerLayout.RowHeight), .61f, selected ? InterfaceAccent : Color.White);
            Label(sb, mod.Count.ToString(), box.At(14 + w - 52, y, 40, PickerLayout.RowHeight), .54f,
                color: selected ? InterfaceAccent : InterfaceMuted, right: true);
            if (Hit(row))
            {
                layerPicker.SelectMod(mod.Id);
                choosingLayerMod = false;
            }
        }
        DrawLayerPager(sb, box, true);
    }

    private void DrawLayerWindows(SpriteBatch sb, PickerLayout box)
    {
        int x = box.WindowX, w = box.WindowWidth;
        if (!box.Split)
        {
            var filter = box.At(x, 116, 270, 42);
            DrawEditorSurface(sb, filter, layerPicker.Filter != null);
            string label = layerPicker.Filter == null ? T("ModLayerAllMods") : LayerModLabel(layerPicker.Filter);
            LayerLabel(sb, label, box.At(x + 12, 116, 210, 42), .63f, Color.White);
            DrawEditorDropdownArrow(sb, filter);
            if (Hit(filter)) choosingLayerMod = true;
        }
        int inset = box.Split ? 8 : 284;
        Label(sb, T("ModLayerWindows") + $"  ({layerPicker.Windows.Length})", box.At(x + inset, 116, w - inset, 42), .66f, color: InterfaceGold);
        int first = layerPicker.WindowPage * ControlLayerPicker.Rows;
        for (int i = 0; i < ControlLayerPicker.Rows && first + i < layerPicker.Windows.Length; i++)
        {
            var entry = layerPicker.Windows[first + i];
            var target = entry.Target;
            int y = PickerLayout.Top + i * PickerLayout.Step;
            bool current = layerPicker.Draft?.Target == target;
            var row = box.At(x, y, w - 206, PickerLayout.RowHeight);
            DrawEditorSurface(sb, row, current);
            LayerLabel(sb, entry.Name, box.At(x + 12, y + 1, w - 224, 25), .63f, current ? InterfaceAccent : Color.White);
            string detail = entry.ModName;
            if (target.Window == null) detail += " · " + T("ModLayerGroup");
            else if (layerPicker.Filter != null) detail = target.Layer;
            LayerLabel(sb, detail, box.At(x + 12, y + 25, w - 224, 21), .48f, InterfaceMuted);
            if (Hit(row)) layerPicker.SelectWindow(target);
            for (int j = 0; j < 2; j++)
            {
                bool above = j == 0;
                var button = box.At(x + w - 200 + j * 103, y, 97, PickerLayout.RowHeight);
                if (LayerButton(sb, button, T(above ? "ModLayerAbove" : "ModLayerBelow"), current && layerPicker.Draft.Above == above))
                    layerPicker.Choose(new(above, target));
            }
        }
        if (layerPicker.Pages(false) == 1 && layerPicker.MatchCount > 0)
            Label(sb, T("ModLayerHint"), box.At(x + 4, 431, w - 8, 42), .52f, true, InterfaceMuted);
        else DrawLayerPager(sb, box, false);
    }

    private void HandleLayerSwipe(PickerLayout box)
    {
        if (!released || consumed) return;
        Vector2 delta = clickReleasePosition - clickPressPosition;
        if (Math.Abs(delta.Y) < 32 * box.Scale || Math.Abs(delta.Y) < Math.Abs(delta.X)) return;
        Point start = clickPressPosition.ToPoint();
        bool mods = (box.Split || choosingLayerMod) && box.List(true).Contains(start);
        if (!mods && (choosingLayerMod || !box.List(false).Contains(start))) return;
        layerPicker.TurnPage(mods, delta.Y < 0 ? 1 : -1);
        consumed = true;
    }

    private void DrawModUiLayerPicker(SpriteBatch sb, int width, int height)
    {
        MobileCustomControl control = interfaceEditor.Control(interfaceControlId);
        if (control == null || layerPicker == null) { DismissLayerPicker(); return; }
        var box = new PickerLayout(width, height, layout.Scale);
        if (box.Split) choosingLayerMod = false;
        var oldLayout = layout;
        layout = new MobileMenuLayout(oldLayout, box.Scale);
        try
        {
            HandleLayerSwipe(box);
            sb.Draw(TextureAssets.MagicPixel.Value, new Rectangle(0, 0, width, height), Color.Black * .55f);
            DrawEditorPanel(sb, box.Panel);
            int w = box.Width;
            Label(sb, T(choosingLayerMod ? "ModLayerFilter" : "ModUiLayer"),
                box.At(20, box.Split ? 10 : 4, 223, box.Split ? 46 : 29), .77f, color: InterfaceGold);
            LayerLabel(sb, PropertyControlName(control), box.Split ? box.At(244, 10, 248, 46) : box.At(20, 32, 224, 25), .60f, Color.White);
            DrawLayerSearch(sb, box);
            DrawLayerPresets(sb, box);
            if (box.Split)
                sb.Draw(TextureAssets.MagicPixel.Value, box.At(297, 118, 2, 354), InterfaceMuted * .38f);
            bool showModsOnly = choosingLayerMod;
            if (box.Split || showModsOnly) DrawLayerMods(sb, box);
            if (!showModsOnly) DrawLayerWindows(sb, box);
            if (layerPicker.MatchCount == 0)
                Label(sb, T(string.IsNullOrWhiteSpace(layerPicker.Query) ? "ModLayerEmpty" : "ModLayerNoMatches"),
                    box.At(box.WindowX, 248, box.WindowWidth, 58), .65f, true, InterfaceMuted);

            sb.Draw(TextureAssets.MagicPixel.Value, box.At(16, 480, w - 32, 2), InterfaceMuted * .42f);
            var choice = layerPicker.Draft;
            Label(sb, DirectionLabel(choice), box.At(20, 486, w - 310, 26), .64f, color: InterfaceAccent);
            LayerLabel(sb, TargetLabel(choice), box.At(20, 512, w - 310, 25), .56f, Color.White);
            var cancel = box.At(w - 280, 488, 128, 46);
            var apply = box.At(w - 144, 488, 130, 46);
            DrawEditorFooterButton(sb, cancel, "Back", T(choosingLayerMod ? "Back" : "Cancel"));
            DrawEditorFooterButton(sb, apply, "EditorApply", T("Apply"));
            if (Hit(apply))
            {
                interfaceEditor.SetControlLayer(control.Id, layerPicker.Draft);
                DismissLayerPicker();
            }
            else if (Hit(cancel) || (released && !consumed && !box.Panel.Contains(clickPressPosition.ToPoint())
                && !box.Panel.Contains(clickReleasePosition.ToPoint())))
            {
                if (choosingLayerMod) choosingLayerMod = false;
                else DismissLayerPicker();
                consumed = true;
            }
        }
        finally { layout = oldLayout; }
    }
}
