using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;

namespace MobileJoystick;

internal static partial class MobileControlRenderer
{
	internal static void Radial(SpriteBatch spriteBatch, Color color, MobileControlButton button, RadialPose pose, bool active)
	{
		bool potions = button.Action == MobileControlAction.QuickPotions;
		bool custom = button.Action == MobileControlAction.RadialMenu;
		Vector2 center = button.Center;
		var appearance = button.Appearance;
		bool gameSurface = appearance?.GameSurface != false;
		bool pe = gameSurface && UiTextureAssets.UseMobileTextures;
		bool pixel = gameSurface && RadialArtwork.Available;
		float radius = button.Radius;
		float diameter = pose.Diameter(radius * 2f, radius * (2 * RadialLayout.Expansion));
		Color tint = Color.White * (.92f * pose.Opacity);
		if (gameSurface && appearance != null) tint = LauncherControlArtwork.ArtworkTint(appearance, tint);
		if (pixel)
			RadialArtwork.Draw(spriteBatch, center, diameter, tint, pose, style: appearance, closedSize: radius * 2f);
		else if (pe)
			NativeControlTheme.PeRadial(spriteBatch, center, diameter, radius, tint, active && pose.Selected < 0);
		else if (!gameSurface)
			LauncherControlArtwork.DrawSurface(spriteBatch, appearance, center, radius * RadialLayout.Expansion, Color.White * pose.Opacity, false,
				pose.Diameter(1f, RadialLayout.Expansion) / RadialLayout.Expansion);
		else
			NativeControlTheme.Radial(spriteBatch, center, diameter / (2 * RadialLayout.Expansion), tint);

		for (int i = 0; i < 4; i++) {
			MobileControlAction? action = RadialLayout.Action(button, i);
			bool selected = pose.Selected == i;
			Vector2 iconPosition = RadialLayout.Position(button, i, pose.Travel);
			float scale = pose.IconScale * (selected ? 1.08f : 1f);
			float iconSize = radius * scale;
			Color ink = (selected ? Color.White : color) * pose.Symbols;
			if (pe && (!action.HasValue || selected)) {
				NativeControlTheme.DrawPeSector(spriteBatch, center, diameter, i,
					(action.HasValue ? Color.White : new Color(34, 34, 34)) * pose.Symbols);
				if (!action.HasValue) continue;
			}
			if (pose.Symbols <= 0) continue;
			if (action.HasValue && !gameSurface)
				LauncherControlArtwork.DrawSurface(spriteBatch, appearance, iconPosition, radius, ink, selected, scale);
			else if (!pixel && !pe && action.HasValue && selected)
				DefaultControlTextures.TryDrawDefault(spriteBatch, "PhoneYellowCircle", iconPosition, iconSize * 2f, ink);
			if (custom) {
				MobileControlAction bound = action ?? MobileControlAction.Unbound;
				if (!action.HasValue) ink *= .38f;
				bool modIcon = bound == MobileControlAction.ModKeybind && button.RadialModKeybinds?.Count > i &&
					ModKeybindArtwork.DrawRadialIcon(spriteBatch, button.RadialModKeybinds[i], iconPosition, iconSize, ink);
				if (bound == MobileControlAction.ModKeybind && button.CustomControl?.HideModKeybindLabel == true) continue;
				if (bound == MobileControlAction.KeyboardKey && button.RadialKeyboardKeys?.Count > i)
					MobileKeyboardBindings.DrawLabel(spriteBatch, button.RadialKeyboardKeys[i], iconPosition, iconSize * 1.5f, iconSize / 48f, ink);
				else if (bound == MobileControlAction.ModKeybind) {
					if (!modIcon && button.RadialModKeybinds?.Count > i)
						MobileModKeybinds.DrawLabel(spriteBatch, button.RadialModKeybinds[i], iconPosition, iconSize * 1.6f, iconSize / 44f, ink);
				}
				else if (bound is MobileControlAction.Heal or MobileControlAction.Mana or MobileControlAction.Buff)
					MobileControlArtwork.DrawPotionItemIcon(spriteBatch, bound, iconPosition, iconSize, ink);
				else if (!MobileControlArtwork.DrawActionIcon(spriteBatch, bound, iconPosition, iconSize, ink))
					NativeControlTheme.Legacy(spriteBatch, MobileJoystickLayout.GetDefaultTexture(bound), iconPosition, iconSize, ink);
				Vector2 numberPosition = Vector2.Lerp(center, iconPosition, .66f);
				Utils.DrawBorderString(spriteBatch, (i + 1).ToString(), numberPosition,
					(pixel ? new Color(255, 222, 158) : Color.White) * pose.Symbols, iconSize / 48f, .5f, .5f);
			}
			else if (potions && action.HasValue)
				MobileControlArtwork.DrawPotionItemIcon(spriteBatch, action.Value, iconPosition, iconSize * .95f, ink);
			else if (action.HasValue)
				MobileControlArtwork.DrawActionIcon(spriteBatch, action.Value, iconPosition, iconSize, ink);
		}
	}
}
