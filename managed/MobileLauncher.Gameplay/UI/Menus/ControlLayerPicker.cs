using System;
using System.Collections.Generic;
using System.Linq;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

// Keep the list stable while the game is paused. Only Apply copies Draft to the control.
internal sealed class ControlLayerPicker
{
    internal const int Rows = 5;
    internal readonly record struct ModRow(string Id, string Name, int Count);
    internal readonly record struct WindowRow(ModUiTarget Target, string Name, string ModName, bool Observed)
    {
        internal bool Matches(string query) => Name.Contains(query, StringComparison.OrdinalIgnoreCase)
            || ModName.Contains(query, StringComparison.OrdinalIgnoreCase)
            || Target.Mod.Contains(query, StringComparison.OrdinalIgnoreCase)
            || Target.Layer.Contains(query, StringComparison.OrdinalIgnoreCase)
            || Target.Window?.Contains(query, StringComparison.OrdinalIgnoreCase) == true;
    }

    private readonly WindowRow[] all;
    private WindowRow[] matches;
    internal ModRow[] Mods { get; private set; }
    internal WindowRow[] Windows { get; private set; }
    internal string Query { get; private set; }
    internal string Filter { get; private set; }
    internal int ModPage { get; private set; }
    internal int WindowPage { get; private set; }
    internal ModUiLayerPreference Draft { get; private set; }
    internal int MatchCount => matches.Length;

    internal ControlLayerPicker(IEnumerable<WindowRow> entries, ModUiLayerPreference saved)
    {
        Draft = saved;
        all = entries.OrderByDescending(row => row.Observed)
            .ThenBy(row => row.ModName, StringComparer.CurrentCultureIgnoreCase)
            .ThenBy(row => row.Name, StringComparer.CurrentCultureIgnoreCase)
            .ThenBy(row => row.Target.Layer, StringComparer.Ordinal)
            .ThenBy(row => row.Target.Window, StringComparer.Ordinal).ToArray();
        Search("");
        if (saved?.Target is { } target && Mods.Any(m => m.Id == target.Mod))
        {
            SelectMod(target.Mod);
            ModPage = Array.FindIndex(Mods, m => m.Id == target.Mod) / Rows;
            WindowPage = Math.Max(0, Array.FindIndex(Windows, row => row.Target == target)) / Rows;
        }
    }

    internal void Search(string value)
    {
        if (Query == value) return;
        Query = value;
        string query = value.Trim();
        matches = query.Length == 0 ? all : all.Where(row => row.Matches(query)).ToArray();
        Mods = matches.GroupBy(row => row.Target.Mod)
            .Select(group => new ModRow(group.Key, group.First().ModName, group.Count()))
            .OrderBy(row => row.Name, StringComparer.CurrentCultureIgnoreCase).ToArray();
        ModPage = 0;
        SelectMod(null);
    }

    internal void SelectMod(string mod)
    {
        Filter = mod;
        Windows = mod == null ? matches : matches.Where(row => row.Target.Mod == mod).ToArray();
        WindowPage = 0;
    }

    internal int Pages(bool mods) => Math.Max(1, ((mods ? Mods.Length : Windows.Length) + Rows - 1) / Rows);
    internal void TurnPage(bool mods, int delta)
    {
        if (mods) ModPage = Math.Clamp(ModPage + delta, 0, Pages(true) - 1);
        else WindowPage = Math.Clamp(WindowPage + delta, 0, Pages(false) - 1);
    }

    internal void Choose(ModUiLayerPreference preference) => Draft = preference;
    internal void SelectWindow(ModUiTarget target) => Draft = new(Draft?.Above ?? false, target);
}

internal readonly struct ControlLayerPickerLayout
{
    internal const int Height = 546, Top = 164, Step = 53, RowHeight = 48;
    internal readonly bool Split;
    internal readonly float Scale;
    internal readonly Rectangle Panel;
    internal readonly int Width;
    internal int ModWidth => Split ? 278 : Width - 28;
    internal int WindowX => Split ? 304 : 14;
    internal int WindowWidth => Width - WindowX - 14;

    internal ControlLayerPickerLayout(int width, int height, float scale)
    {
        Split = width >= height * 1.45f;
        Width = Split ? 900 : 610;
        float fit = Math.Min(Math.Max(1, width - 12) / (float)Width, Math.Max(1, height - 12) / (float)Height);
        Scale = Math.Min(fit, Math.Max(scale * 1.2f, fit * .72f));
        int w = (int)(Width * Scale), h = (int)(Height * Scale);
        Panel = new Rectangle((width - w) / 2, (height - h) / 2, w, h);
    }

    internal Rectangle At(int x, int y, int w, int h) => new(
        Panel.X + (int)(x * Scale), Panel.Y + (int)(y * Scale),
        Math.Max(1, (int)(w * Scale)), Math.Max(1, (int)(h * Scale)));

    internal Rectangle List(bool mods) => At(mods ? 14 : WindowX, Top, mods ? ModWidth : WindowWidth, Step * ControlLayerPicker.Rows);
}
