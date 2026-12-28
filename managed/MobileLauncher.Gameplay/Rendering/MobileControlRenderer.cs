using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;

namespace MobileJoystick;

// HUD and editor supply interaction state. Artwork never changes the layout used by input.
internal static partial class MobileControlRenderer
{
	internal static void Stick(SpriteBatch batch, MobileControlStick stick, Vector2 offset, Color color,
		bool active, bool selected = false, float jumpHintSize = 0)
	{
		if (stick.Role == MobileJoystickRole.Grapple || stick.Radius <= 0) return;
		if (UiTextureAssets.Source == UiTextureSource.Compact) stick = CompactControlArtwork.Style(stick);
		bool moving = stick.Role == MobileJoystickRole.Move;
		if (CustomControlTextures.Draw(batch, stick.CustomTexture, stick.Center + offset * stick.Radius * (moving ? .46f : 1f),
			new Vector2(stick.Radius * 2), LauncherControlArtwork.TextureTint(stick.Appearance, active ? Color.White : color))) return;
		if (stick.Appearance != null) {
			LauncherControlArtwork.DrawStyledStick(batch, stick.Appearance, stick.Center, stick.Radius, offset, color, active, stick.Role, stick.TextureName);
			return;
		}
		NativeControlTheme.Stick(batch, stick.Role, stick.Center, stick.Radius, offset, color, active, selected, stick.TextureName);
		if (moving && jumpHintSize > 0)
			NativeControlTheme.Legacy(batch, "MoveJumpHint", stick.Center - new Vector2(0, stick.Radius * .76f), jumpHintSize, color);
	}

	internal static void Button(SpriteBatch batch, MobileControlButton button, Color color, bool active,
		Vector2? drag = null, bool selected = false)
	{
		if (UiTextureAssets.Source == UiTextureSource.Compact) button = CompactControlArtwork.Style(button);
		if (button.Action == MobileControlAction.Grapple) {
			if (MobileControlArtwork.GrappleKnob(button, drag ?? Vector2.Zero) is { } knob) {
				NativeControlTheme.Legacy(batch, "PhoneGrapplePad", button.Center, button.Radius * 2f, NativeControlTheme.PadTint(color));
				button = knob;
			}
			else if (drag.HasValue)
				button = button with { Center = button.Center + drag.Value * button.Radius };
		}
		else if (button.Action == MobileControlAction.Interact && drag is { } offset) {
			var style = button.Launcher ?? button.Appearance;
			if (style == null && string.IsNullOrEmpty(button.CustomTexture)) {
				NativeControlTheme.Stick(batch, MobileJoystickRole.Aim, button.Center, button.Radius * 1.4f,
					offset * .46f, Color.White, true, itemOverride: MobileJoystickInput.GetPriorityRightClickOrHeldItem());
				return;
			}
			if (style is { GameArtwork: false })
				LauncherControlArtwork.DrawSurface(batch, style, button.Center, button.Radius * 1.4f, color, true);
			else NativeControlTheme.Legacy(batch, "PhoneGrapplePad", button.Center, button.Radius * 2.8f, color * .42f);
			button = button with {
				Center = button.Center + offset * button.Radius * .64f,
				Radius = button.Radius * .7f, Dimensions = button.Dimensions * .7f
			};
		}

		bool pressed = active || selected;
		if (LauncherControlArtwork.DrawModButton(batch, button, color, pressed)) return;
		if (button.Launcher != null) {
			LauncherControlArtwork.Draw(batch, button, color, selected || drag.HasValue);
			return;
		}
		if (LauncherControlArtwork.DrawGameButton(batch, button, color, pressed)) return;
		Color ink = pressed ? Color.White : color;
		if (!MobileControlArtwork.ShowLockedTarget(button.Action) && CustomControlTextures.Draw(batch,
			button.CustomTexture, button.Center, new Vector2(button.Radius * 2), LauncherControlArtwork.TextureTint(button.Appearance, ink))) return;
		if (button.Appearance != null) {
			LauncherControlArtwork.DrawStyledButton(batch, button, color, pressed);
			return;
		}
		if (MobileHudArtwork.DrawToolbar(batch, button, pressed)) return;
		if (button.Action == MobileControlAction.KeyboardKey) {
			NativeControlTheme.Legacy(batch, button.TextureName, button.Center, button.Radius * 2f, ink);
			LauncherControlArtwork.DrawFittedButtonLabel(batch, MobileKeyboardBindings.Label(button.KeyboardKey), button.Center,
				new Vector2(button.Radius * 2), ink);
			return;
		}
		var item = button.Action == MobileControlAction.Heal ? MobileControlArtwork.GetActionItem(button.Action) : null;
		if (button.Action == MobileControlAction.Heal && item == null && !selected) {
			color *= .45f;
			pressed = false;
		}
		if (!MobileControlArtwork.DrawButton(batch, button.Action, button.Center, button.Radius, color,
			pressed, item, button.TextureName))
			NativeControlTheme.Legacy(batch, button.TextureName, button.Center, button.Radius * 2f, ink);
	}
}
