using System;
using System.Collections.Generic;
using Newtonsoft.Json.Linq;

namespace MobileJoystick;

// Use the shared theme for drawing only. The input layout and editor
// keep the original controls even when the user changes themes mid-session.
internal static class CompactControlArtwork
{
    private static readonly Dictionary<MobileControlAction, MobileLauncherControl> Buttons = new();
    private static readonly Dictionary<MobileJoystickRole, MobileLauncherControl> Sticks = new();

    static CompactControlArtwork()
    {
        var art = JObject.Parse(UiTextureAssets.ReadText("compact-art.json"));
        var styles = new Dictionary<string, MobileLauncherControl>();
        foreach (var pair in (JObject)art["styles"])
            styles.Add(pair.Key, new MobileLauncherControl { Data = (JObject)pair.Value });
        foreach (var pair in (JObject)art["sticks"])
            Sticks.Add(Enum.Parse<MobileJoystickRole>(pair.Key), styles[(string)pair.Value]);
        foreach (var pair in (JObject)art["buttons"])
            Buttons.Add(Enum.Parse<MobileControlAction>(pair.Key), styles[(string)pair.Value]);
    }

    internal static MobileControlStick Style(MobileControlStick stick)
    {
        if (stick.Appearance != null || !string.IsNullOrEmpty(stick.CustomTexture)
            || !Sticks.TryGetValue(stick.Role, out var style)
            || !NativeControlTheme.UsesDefaultKnob(stick.Role, stick.TextureName)) return stick;
        return stick with { Appearance = style };
    }

    internal static MobileControlButton Style(MobileControlButton button)
    {
        if (button.Launcher != null || button.Appearance != null || !string.IsNullOrEmpty(button.CustomTexture)
            || !Buttons.TryGetValue(button.Action, out var style)) return button;
        string texture = button.TextureName;
        if (texture == "HeldItem" && button.Action is MobileControlAction.Interact or MobileControlAction.UseItem
            || texture == "Chat" && button.Action == MobileControlAction.Chat
            || MobileControlArtwork.UsesDefaultTexture(texture, MobileJoystickLayout.GetDefaultTexture(button.Action)))
            return button with { Appearance = style };
        return button;
    }
}
