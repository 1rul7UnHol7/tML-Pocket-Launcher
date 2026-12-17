using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.Audio;
using Terraria.ID;

namespace MobileJoystick;

internal readonly struct LoadoutPickerLayout
{
	public readonly Rectangle Panel;
	private readonly int side, gap, inset;

	public LoadoutPickerLayout(Rectangle anchor, Rectangle viewport)
	{
		side = Math.Max(1, Math.Min(Math.Min(anchor.Width, anchor.Height), Math.Min(viewport.Width / 4, viewport.Height / 2)));
		gap = Math.Max(1, side / 14);
		inset = Math.Max(1, side / 8);
		int width = 3 * side + 2 * gap + 2 * inset, height = side + 2 * inset;
		int x = anchor.Center.X - width / 2 + (side + gap) / 2;
		int y = anchor.Top - height;
		if (y < viewport.Top) y = anchor.Bottom;
		Panel = new Rectangle(Math.Clamp(x, viewport.Left, Math.Max(viewport.Left, viewport.Right - width)),
			Math.Clamp(y, viewport.Top, Math.Max(viewport.Top, viewport.Bottom - height)), width, height);
	}

	public Rectangle Option(int index) => new(Panel.X + inset + index * (side + gap), Panel.Y + inset, side, side);

	public int Hit(Point point)
	{
		for (int i = 0; i < 3; i++) if (Option(i).Contains(point)) return i;
		return -1;
	}
}

public partial class MobileInventorySystem
{
	private bool loadoutOpen;
	private Texture2D loadoutIcons;
	private LoadoutPickerLayout LoadoutPicker => new(layout.LoadoutButton.Bounds, layout.SafeViewport);
	private static string LoadoutMaterial(int index) => index switch {
		1 => UiTextureAssets.UseMobileTextures ? "SlotNew" : "SlotPurple",
		2 => "SlotPink",
		_ => "SlotGreen"
	};

	private void SelectLoadout(Point point)
	{
		var picker = LoadoutPicker;
		int index = picker.Hit(point);
		ConsumeNativeClick();
		if (index < 0 && picker.Panel.Contains(point)) return;
		loadoutOpen = false;
		var player = Main.LocalPlayer;
		if ((uint)index >= player.Loadouts.Length) return;
		if (index != player.CurrentLoadoutIndex) player.TrySwitchingLoadout(index);
		SoundEngine.PlaySound(SoundID.MenuTick);
	}

	private void DrawLoadoutPicker()
	{
		var picker = LoadoutPicker;
		InventoryFrame(picker.Panel, "Tool", (UiTextureAssets.UseMobileTextures ? new Color(95, 115, 127) : Color.White) * .96f);
		for (int i = 0; i < Math.Min(3, Main.LocalPlayer.Loadouts.Length); i++) {
			var cell = picker.Option(i);
			InventorySurface(cell, "Tool", Color.White);
			DrawLoadoutIcon(cell, i);
		}
		var anchor = layout.LoadoutButton.Bounds;
		int h = Math.Max(1, anchor.Height * 3 / 5);
		int w = Math.Min(layout.Width, anchor.Width * 4);
		int left = Math.Clamp(picker.Panel.Right - w * 3 / 4, 0, layout.Width - w);
		int y = Math.Max(picker.Panel.Bottom, anchor.Bottom) + h / 12;
		if (y + h <= layout.Height) Text(T("InvArtLoadout"), new Rectangle(left, y, w, h), 1f);
	}

	private void DrawLoadoutIcon(Rectangle bounds, int index)
	{
		if (DrawMaterialOverride(Main.spriteBatch, "Loadout", bounds, Color.White, .78f)) return;
		if (!UiTextureAssets.UseMobileTextures) {
			InventoryGlyph("Loadout", bounds, LoadoutColor(index), .78f);
			Text((index + 1).ToString(), new Rectangle(bounds.Right - bounds.Width / 3, bounds.Y,
				bounds.Width / 3, bounds.Height / 3), .55f);
			return;
		}
		// The imported Loadout sprite is an empty torso-slot placeholder. Keep
		// the three numbered suits together in one small point-aligned atlas.
		if (loadoutIcons == null || loadoutIcons.IsDisposed) loadoutIcons = CreateLoadoutIcons();
		float scale = Math.Min(bounds.Width, bounds.Height) / 30f;
		Main.spriteBatch.Draw(loadoutIcons, bounds.Center.ToVector2(), new Rectangle(index * 24, 0, 24, 20),
			Color.White, 0f, new Vector2(10, 10), scale, SpriteEffects.None, 0f);
	}

	private static Color LoadoutColor(int index) => index switch {
		1 => new Color(81, 151, 242), 2 => new Color(220, 103, 151), _ => new Color(90, 207, 101)
	};

	private static Texture2D CreateLoadoutIcons()
	{
		const int width = 72, height = 20;
		Color[] pixels = new Color[width * height];
		string[] suit = {
			"......####......", ".....#++oo#.....", "....#+**+oo#....", "....#+**+oo#....",
			"....#o++ood#....", ".....#oodd#.....", "....##dddd##....", "....#++oo+o#....",
			"....#o+oo+o#....", "....#do++od#....", "....#oooooo#....", "....#dooodd#....",
			"....#+ddddo#....", "....#+o##od#....", "....#oo##od#....", ".....##..##....."
		};
		string[][] arms = {
			new[] { ".####", "#*++o", "#o+od", ".#ood", "..#do", "...##" },
			new[] { "..###", "##++o", "#oood", "#dddd", ".####" },
			new[] { "...##", "..#+o", ".#+oo", "#+ood", "#ood#", ".###." }
		};
		for (int i = 0; i < 3; i++) {
			int origin = i * 24;
			Color mid = LoadoutColor(i);
			Color ink = Color.Lerp(mid, Color.Black, .77f);
			void Put(int x, int y, char token)
			{
				if (token == '.') return;
				pixels[origin + x + y * width] = token switch {
					'#' => ink, 'd' => Color.Lerp(mid, Color.Black, .4f),
					'+' => Color.Lerp(mid, Color.White, .42f), '*' => Color.Lerp(mid, Color.White, .75f), _ => mid
				};
			}
			for (int y = 0; y < suit.Length; y++)
				for (int x = 0; x < suit[y].Length; x++) Put(x + 2, y + 2, suit[y][x]);
			for (int y = 0; y < arms[i].Length; y++)
				for (int x = 0; x < arms[i][y].Length; x++) {
					Put(2 + x, 6 + 2 * i + y, arms[i][y][x]);
					Put(17 - x, 6 + 2 * i + y, arms[i][y][x]);
				}
			for (int y = 0; y < 7; y++)
				for (int x = 0; x < 3 + 2 * i; x++)
					pixels[origin + 18 - i * 2 + x + (2 + y) * width] =
						y is >= 1 and <= 4 && x % 2 == 1 ? Color.White : new Color(32, 32, 41);
		}
		var texture = new Texture2D(Main.instance.GraphicsDevice, width, height);
		texture.SetData(pixels);
		return texture;
	}
}
