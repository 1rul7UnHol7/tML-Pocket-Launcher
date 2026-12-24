using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;

namespace MobileJoystick;

public partial class MobileJoystickSystem
{
	private readonly Dictionary<RadialMotion.Key, MobileRadialControl> drawnRadials = new();
	private readonly List<(MobileControlButton Button, RadialPose Pose)> expandedMenus = new();

	private void DrawRadialControl(SpriteBatch spriteBatch, Color color, MobileRadialControl radial, RadialPose pose)
	{
		var button = radial.Button;
		bool potions = button.Action == MobileControlAction.QuickPotions;
		bool custom = button.Action == MobileControlAction.RadialMenu;
		Vector2 center = button.Center;
		var appearance = button.Appearance;
		bool gameSurface = appearance?.GameSurface != false;
		bool pe = gameSurface && UiTextureAssets.UseMobileTextures;
		bool pixel = gameSurface && RadialArtwork.Available;
		float radius = button.Radius;
		float diameter = pose.Diameter(radius * 2f, radius * 5.6f);
		Color tint = Color.White * (.92f * pose.Opacity);
		if (gameSurface && appearance != null) tint = LauncherControlArtwork.ArtworkTint(appearance, tint);
		if (pixel)
			RadialArtwork.Draw(spriteBatch, center, diameter, tint, pose, style: appearance, closedSize: radius * 2f);
		else if (pe)
			NativeControlTheme.PeRadial(spriteBatch, center, diameter, radius, tint, radial.Active && pose.Selected < 0);
		else if (!gameSurface)
			LauncherControlArtwork.DrawSurface(spriteBatch, appearance, center, radial.OuterRadius, Color.White * pose.Opacity, false,
				pose.Diameter(radius, radial.OuterRadius) / radial.OuterRadius);
		else
			NativeControlTheme.Radial(spriteBatch, center, diameter / 5.6f, tint);

		float distance = MathHelper.Lerp(radius * .5f, pixel ? radius * RadialArtwork.FourWayOrbit : radial.OuterRadius * .75f, pose.Travel);
		for (int i = 0; i < 4; i++) {
			MobileControlAction? action = custom
				? button.RadialActions != null && i < button.RadialActions.Count && button.RadialActions[i] != MobileControlAction.Unbound
					? button.RadialActions[i] : null
				: i switch {
					0 => potions ? MobileControlAction.Heal : null,
					1 => potions ? MobileControlAction.Mana : MobileControlAction.ZoomIn,
					2 => potions ? MobileControlAction.Buff : null,
					_ => potions ? null : MobileControlAction.ZoomOut
				};
			bool selected = pose.Selected == i;
			Vector2 direction = LauncherControlArtwork.Direction(i, 4);
			Vector2 iconPosition = center + direction * distance;
			float scale = pose.IconScale * (selected && pixel ? 1.08f : 1f);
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
					DrawTexture(spriteBatch, MobileJoystickLayout.GetDefaultTexture(bound), iconPosition, iconSize, ink);
				Vector2 numberPosition = center + direction * distance * (pixel ? .66f : .6f);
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
