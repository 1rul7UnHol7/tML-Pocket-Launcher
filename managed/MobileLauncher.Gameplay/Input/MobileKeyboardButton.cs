using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

internal static class MobileKeyboardButton
{
    private static readonly List<MobileControlButton> buttons = new();
    private static bool IsVisible(MobileControlButton button) => !Main.playerInventory
        || (button.ShowInInventory ?? (!MobileJoystickInput.InventoryGameplayControls || MobileChatSystem.IsOpen || Main.drawingPlayerChat));

    internal static bool IsDedicated(MobileControlButton button) =>
        button.Action == MobileControlAction.ShowKeyboard ||
        button.Launcher?.Type == "button" && button.Launcher.String("keycode") == "ACTION_ShowKeyboard";

    internal static bool Hit(Vector2 normalized) {
        Vector2 point = normalized * new Vector2(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
        foreach (var button in buttons)
            if (IsVisible(button) && button.Contains(point) && !MobileExternalUiSystem.YieldsToPanel(button.Id, button.Center)
                && !MobileExternalUiSystem.CoversControl(point, MobileExternalUiSystem.ControlOrder(button.Id, keyboard: true))) return true;
        return false;
    }

    internal static void Clear() => buttons.Clear();

    private static bool prepared;
    internal static void BeginFrame() => prepared = false;

    private static void Prepare() {
        if (prepared) return;
        prepared = true;
        buttons.Clear();
        var config = MobileJoystickConfig.Instance;
        if (config?.VirtualControlsEnabled != true || MobileJoystickInput.ControlsHidden ||
            MobileJoystickInput.UseNativeInterface || !Main.hasFocus || MobileMenuSystem.UsesDirectEditorTouch) return;
        var preset = MobileJoystickLayout.GetCustomPreset(config);
        if (preset?.Controls == null) return;
        int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
        if (width <= 0 || height <= 0) return;
        foreach (var control in preset.Controls) {
            if (control.Kind != MobileCustomControlKind.Button) continue;
            var launcher = control.Launcher;
            if (launcher != null ? launcher.String("keycode") != "ACTION_ShowKeyboard" || !launcher.Flag("isVisible", true)
                : control.Action != MobileControlAction.ShowKeyboard) continue;
            Vector2 dimensions = MobileJoystickLayout.GetCustomControlDimensions(control, config, width, height);
            Vector2 center = MobileJoystickLayout.GetCustomControlCenter(control, width, height, dimensions);
            var button = new MobileControlButton(MobileControlAction.ShowKeyboard, control.TextureName,
                center, System.Math.Max(dimensions.X, dimensions.Y) * .5f, control.Id, launcher: launcher, dimensions: dimensions,
                customTexture: control.CustomTexture, appearance: control.Appearance, showInInventory: control.ShowInInventory, customControl: control);
            if (IsVisible(button)) buttons.Add(button);
        }
    }

    internal static void Draw(SpriteBatch batch) {
        Prepare();
        if (buttons.Count == 0) return;
        batch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp,
            DepthStencilState.None, RasterizerState.CullCounterClockwise);
        try { DrawGroup(batch, ControlLayerPlan.Default); }
        finally { batch.End(); }
    }

    internal static void DrawGroup(SpriteBatch batch, int gap) {
        Prepare();
        if (buttons.Count == 0) return;
        foreach (var button in buttons) {
            if (MobileExternalUiSystem.ControlGap(button.Id) != gap) continue;
            if (gap != ControlLayerPlan.Default) MobileExternalUiSystem.RecordLowered(button);
            float opacity = MobileExternalUiSystem.ControlOpacity(button);
            if (opacity == 0) continue;
            Color color = Color.White * (MobileJoystickConfig.Instance.Opacity * opacity);
            if (button.Launcher != null) LauncherControlArtwork.Draw(batch, button, color);
            else if (!LauncherControlArtwork.DrawGameButton(batch, button, color, false) && !CustomControlTextures.Draw(batch, button.CustomTexture, button.Center, new Vector2(button.Radius * 2), LauncherControlArtwork.TextureTint(button.Appearance, color)))
                MobileControlArtwork.DrawButton(batch, button.Action, button.Center, button.Radius, color, textureName: button.TextureName);
        }
    }
}
