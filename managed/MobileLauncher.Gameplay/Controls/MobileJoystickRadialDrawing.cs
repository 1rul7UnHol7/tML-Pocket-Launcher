using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;

namespace MobileJoystick;

public partial class MobileJoystickSystem
{
	private readonly System.Collections.Generic.Dictionary<PeRadialMotion.Key, MobileRadialControl> peRadials = new();

	private void DrawRadialControl(SpriteBatch spriteBatch, Color color, MobileRadialControl radial, float? motion = null)
	{
		bool potions = radial.Button.Action == MobileControlAction.QuickPotions;
		bool custom = radial.Button.Action == MobileControlAction.RadialMenu;
		Vector2 center = radial.Button.Center;
		float radius = radial.OuterRadius;
		var appearance = radial.Button.Appearance;
		Color highlight = Color.White;
		float diameter = 0f;
		float iconRadius = radial.Button.Radius;
		if (motion is float progress) {
			diameter = iconRadius * MathHelper.Lerp(2.8f, 5.6f, progress);
			// Icons start at their collapsed offsets and travel independently of the ring.
			radius = MathHelper.Lerp(iconRadius * .5f / .75f, radius, progress);
			Color tint = Color.White * .9f;
			if (appearance != null) tint = LauncherControlArtwork.ArtworkTint(appearance, tint);
			NativeControlTheme.PeRadial(spriteBatch, center, diameter, iconRadius, tint,
				radial.Active && radial.SelectedSlot < 0);
		}
		else if (appearance?.GameSurface == true)
			MobileControlArtwork.DrawRadialFrame(spriteBatch, center, radial.Button.Radius, LauncherControlArtwork.ArtworkTint(appearance, Color.White * .9f));
		else if (appearance != null) LauncherControlArtwork.DrawSurface(spriteBatch, appearance, center, radius, Color.White, false);
		else MobileControlArtwork.DrawRadialFrame(spriteBatch, center, radial.Button.Radius, Color.White * .9f);
		for (int i = 0; i < 4; i++) {
			MobileControlAction? action = custom
				? radial.Button.RadialActions != null && i < radial.Button.RadialActions.Count && radial.Button.RadialActions[i] != MobileControlAction.Unbound
					? radial.Button.RadialActions[i] : null
				: i switch {
					0 => potions ? MobileControlAction.Heal : null,
					1 => potions ? MobileControlAction.Mana : MobileControlAction.ZoomIn,
					2 => potions ? MobileControlAction.Buff : null,
					_ => potions ? null : MobileControlAction.ZoomOut
				};
			Vector2 iconPosition = center + new Vector2((float)Math.Sin(i * MathHelper.PiOver2), -(float)Math.Cos(i * MathHelper.PiOver2)) * radius * 0.75f;
			if (motion.HasValue && (!action.HasValue || radial.SelectedSlot == i)) {
				NativeControlTheme.DrawPeSector(spriteBatch, center, diameter, i,
					action.HasValue ? highlight : new Color(34, 34, 34));
				if (!action.HasValue) continue;
			}
			if (action.HasValue && appearance is { GameSurface: false })
				LauncherControlArtwork.DrawSurface(spriteBatch, appearance, iconPosition, iconRadius, radial.SelectedSlot == i ? highlight : color, radial.SelectedSlot == i);
			else if (!motion.HasValue && action.HasValue && radial.SelectedSlot == i)
				DefaultControlTextures.TryDrawDefault(spriteBatch, "PhoneYellowCircle", iconPosition, iconRadius * 2f, highlight);
			if (custom) {
				MobileControlAction bound = action ?? MobileControlAction.Unbound;
				bool modIcon = bound == MobileControlAction.ModKeybind && radial.Button.RadialModKeybinds?.Count > i &&
					ModKeybindArtwork.DrawRadialIcon(spriteBatch, radial.Button.RadialModKeybinds[i], iconPosition, iconRadius, color);
				if (bound == MobileControlAction.ModKeybind && radial.Button.CustomControl?.HideModKeybindLabel == true) continue;
				if (bound == MobileControlAction.KeyboardKey && radial.Button.RadialKeyboardKeys?.Count > i)
					MobileKeyboardBindings.DrawLabel(spriteBatch, radial.Button.RadialKeyboardKeys[i], iconPosition, iconRadius * 1.5f, iconRadius / 48f, color);
				else if (bound == MobileControlAction.ModKeybind) {
					if (!modIcon && radial.Button.RadialModKeybinds?.Count > i)
						MobileModKeybinds.DrawLabel(spriteBatch, radial.Button.RadialModKeybinds[i], iconPosition, iconRadius * 1.6f, iconRadius / 44f, color);
				}
				else if (bound is MobileControlAction.Heal or MobileControlAction.Mana or MobileControlAction.Buff)
					MobileControlArtwork.DrawPotionItemIcon(spriteBatch, bound, iconPosition, iconRadius, color);
				else if (!MobileControlArtwork.DrawActionIcon(spriteBatch, bound, iconPosition, iconRadius, color))
					DrawTexture(spriteBatch, MobileJoystickLayout.GetDefaultTexture(bound), iconPosition, iconRadius, color);
				Vector2 numberPosition = center + (iconPosition - center) * .6f;
				Utils.DrawBorderString(spriteBatch, (i + 1).ToString(), numberPosition, highlight,
					iconRadius / 48f, 0.5f, 0.5f);
			}
			else if (potions && action.HasValue) {
				MobileControlArtwork.DrawPotionItemIcon(spriteBatch, action.Value, iconPosition, iconRadius * 0.95f,
					radial.SelectedSlot == i ? highlight : color);
			}
			else if (action.HasValue) MobileControlArtwork.DrawActionIcon(spriteBatch, action.Value, iconPosition, iconRadius, color);
		}
	}

}
