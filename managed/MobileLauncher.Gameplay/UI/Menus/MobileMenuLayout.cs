using System;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

internal readonly struct MobileMenuLayout
{
	public readonly float Scale;
	public readonly Rectangle Panel;
	public readonly bool Settings;

	public MobileMenuLayout(int width, int height, bool settings, int pauseRows = 6, bool editing = false, bool editorTools = false)
	{
		Settings = settings;
		if (editorTools) {
			Scale = MobileUiScale.EditorPixels(width, height);
			int w = (int)(536 * Scale), h = (int)(480 * Scale);
			Panel = new Rectangle((width - w) / 2, (height - h) / 2 + (int)(10 * Scale), w, h);
			return;
		}

		int panelWidth = settings ? 536 : 336;
		int panelHeight = settings ? 480 : 20 + 60 * Math.Max(6, pauseRows);
		int titleOverhang = settings ? 28 : 0;
		float maxScreenFraction = settings ? .92f : .75f;
		float maxScale = maxScreenFraction * Math.Min(width / (float)panelWidth, height / (float)(panelHeight + titleOverhang));
		var region = settings ? MobileInterfaceRegion.SettingsMenu : MobileInterfaceRegion.PauseMenu;
		var profile = MobileTitleEditor.Draft ?? MobileMenuSystem.InterfaceLayoutDraft ?? MobileJoystickConfig.Instance?.InterfaceLayout;
		var entry = editing || profile?.Has(region) != true ? null : profile.Get(region);
		// At the former 120% preference both menus reached this screen fit.
		Scale = maxScale * Math.Min(1f, entry?.Scale ?? 1f);
		int wPixels = (int)(panelWidth * Scale), hPixels = (int)(panelHeight * Scale);
		int titlePixels = (int)(titleOverhang * Scale);
		int groupHeight = hPixels + titlePixels;
		int x = (int)MathF.Round((entry?.CenterX ?? .5f) * width - wPixels * .5f);
		int y = (int)MathF.Round((entry?.CenterY ?? .5f) * height - groupHeight * .5f);
		int verticalMargin = settings ? (int)(height * (1f - maxScreenFraction) / 2f) : 0;
		Panel = new Rectangle(Math.Clamp(x, 0, width - wPixels),
			Math.Clamp(y, verticalMargin, height - verticalMargin - groupHeight) + titlePixels, wPixels, hPixels);
	}

	internal MobileMenuLayout(MobileMenuLayout original, float scale)
	{
		Panel = original.Panel;
		Settings = original.Settings;
		Scale = scale;
	}

	public Rectangle At(float x, float y, float width, float height) => new(
		Panel.X + (int)(x * Scale), Panel.Y + (int)(y * Scale),
		Math.Max(1, (int)(width * Scale)), Math.Max(1, (int)(height * Scale)));
	public Rectangle Title => At(Settings ? 113 : 34, -28, Settings ? 310 : 260, 44);
	public Rectangle VisibleBounds => Settings ? Rectangle.Union(Panel, Title) : Panel;
	public Rectangle DropdownPanel(int choices, out float rowStep)
	{
		rowStep = Math.Min(44f, (480f - 64f) / Math.Max(1, choices));
		float height = 64f + choices * rowStep;
		return At(113, (480f - height) / 2f, 310, height);
	}
	public Rectangle Tab(int index)
	{
		// Seven tabs, with a wider break between display/audio and input/mods.
		if (!UiTextureAssets.UseMobileTextures) return At(14 + index * 72 + (index >= 4 ? 8 : 0), 24, 68, 46);
		// Split the settings and input groups, covering the full width without rounding gaps.
		int count = MobileSettingsCatalog.VisibleCategories.Length;
		int gap = index >= 4 ? 10 : 0;
		int left = Panel.X + (int)((10 + gap + index * 506f / count) * Scale);
		int right = Panel.X + (int)((10 + gap + (index + 1) * 506f / count) * Scale);
		return new Rectangle(left, Panel.Y + (int)(22 * Scale), Math.Max(1, right - left), Math.Max(1, (int)(46 * Scale)));
	}
	// Six complete rows. The cursor page uses its own pinned colour preview.
	public int ListHeight => 6 * 52;
	public int ListTop => UiTextureAssets.UseMobileTextures ? 84 : 92;
	public Rectangle ListViewport => At(12, ListTop, 512, ListHeight);
	public Rectangle Viewport => At(12, 84, 512, 326);
	public Rectangle Row(int index, float scroll) => At(12, ListTop + index * 52 - scroll, 502, 46);
	public Rectangle CursorAdjustmentRow(int index) => At(12, 170 + index * 48, 502, 44);
	public Rectangle Back => At(12, 426, 174, 42);
	public Rectangle PauseButton(int index) => At(12, 12 + index * 60, 312, 54);
}
