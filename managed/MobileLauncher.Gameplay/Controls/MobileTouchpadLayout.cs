using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

// Keep the pad below the open inventory even when the bag is closed. Its
// position must not change between the two halves of a click or drag.
internal static class MobileTouchpadLayout
{
	internal const string PadId = "touchpad-default", ToggleId = "button-ToggleTouchpad";
	private static TouchpadRules Rules => ControlLayoutRules.Shared.Touchpad;
	private static readonly MobileLauncherControl surface = CreateSurface();

	private static MobileLauncherControl CreateSurface()
	{
		var data = MobileLauncherControl.Defaults("touchpad");
		data["name"] = "";
		data["opacity"] = .18f;
		data["borderOpacity"] = .55f;
		data["cornerRadius"] = 14;
		return new() { Data = data };
	}

	internal static MobileControlLayout Complete(MobileControlLayout layout, MobileJoystickConfig config,
		MobileCustomPreset preset, int width, int height)
	{
		if (config?.IsRalMode == true) return layout;
		bool pad = !Array.Exists(layout.Buttons, b => b.Launcher?.Type == "touchpad");
		bool toggle = !Array.Exists(layout.Buttons, b => b.Action == MobileControlAction.ToggleTouchpad
			|| b.Launcher?.String("keycode") == "ACTION_ToggleTouchpad");
		float unit = 1080 * MobileControlViewport.Resolution(width, height);
		float gap = unit * Rules.Gap, side = toggle ? Rules.Toggle * unit : 0;
		var bag = new MobileInventoryLayout(width, height, config?.EdgePadding ?? 18, MobileMenuSystem.InterfaceLayoutDraft ?? config?.InterfaceLayout);
		var leftPanel = bag.PlacedBounds(MobileInterfaceRegion.InventoryLeftPanel);
		var rightPanel = bag.PlacedBounds(MobileInterfaceRegion.InventoryRightPanel);
		var bar = MobileJoystickLayout.CreateHotbarLayout(config, width, height, true, null, null, preset).Bounds;
		if (!pad) FitSavedPads(layout, leftPanel, rightPanel, bar, height, unit, gap);
		if (preset is { UseMobileLayoutPositions: false }) {
			// Do not replace author-hidden controls or undo deliberate editor removals.
			if (preset.TouchpadLayoutEdited) return layout;
			if (pad && preset.Controls.Exists(c => c.Launcher?.Type == "touchpad")) return layout;
		}
		if (!pad && !toggle) return layout;

		var occupied = new List<Rectangle> { leftPanel, rightPanel, bar };
		foreach (var b in layout.Buttons) occupied.Add(MobileControlGeometry.Bounds(b));
		foreach (var stick in layout.Sticks) occupied.Add(MobileControlGeometry.Bounds(stick.Center, new(stick.Radius)));
		occupied.Sort((a, b) => a.Left.CompareTo(b.Left));

		float extra = side + (pad && toggle ? gap : 0);
		var box = FindSpace(occupied, width, height, unit, gap, pad, extra);
		var buttons = new List<MobileControlButton>(layout.Buttons);
		if (pad) {
			var size = new Vector2(box.Width - extra, box.Height);
			buttons.Add(new(MobileControlAction.LauncherControl, "", new Vector2(box.Left, box.Top) + size / 2,
				Math.Max(size.X, size.Y) / 2, PadId, launcher: surface, dimensions: size, showInInventory: true));
		}
		if (toggle) {
			const MobileControlAction action = MobileControlAction.ToggleTouchpad;
			buttons.Add(new(action, MobileJoystickLayout.GetDefaultTexture(action),
				new(box.Left + box.Width - side / 2, box.Top + box.Height / 2), side / 2, ToggleId, showInInventory: true));
		}
		return new(layout.JoystickCenter, layout.JoystickRadius, layout.AttackCenter, layout.AttackRadius,
			buttons.ToArray(), layout.Scale, layout.Sticks);
	}

	// Adjust only the current frame's geometry. A smaller UI restores the
	// authored position and height, even after the user saves other edits.
	private static void FitSavedPads(MobileControlLayout layout, Rectangle left, Rectangle right, Rectangle bar,
		int height, float unit, float gap)
	{
		for (int i = 0; i < layout.Buttons.Length; i++) {
			var key = layout.Buttons[i];
			if (key.Launcher?.Type != "touchpad" || key.ShowInInventory == false || key.Launcher.Number("rotation") != 0) continue;
			var bounds = MobileControlGeometry.Bounds(key);
			if (!bounds.Intersects(left) && !bounds.Intersects(right) && !bounds.Intersects(bar)) continue;
			float top = bounds.Top, bottom = height * Rules.Bottoms[0];
			void Avoid(Rectangle area)
			{
				if (area.Left >= bounds.Right || area.Right <= bounds.Left || area.Bottom <= bounds.Top) return;
				if (area.Top < bounds.Bottom) top = Math.Max(top, area.Bottom + gap);
				else bottom = Math.Min(bottom, area.Top - gap);
			}
			Avoid(left);
			Avoid(right);
			Avoid(bar);
			for (int j = 0; j < layout.Buttons.Length; j++)
				if (j != i) Avoid(MobileControlGeometry.Bounds(layout.Buttons[j]));
			foreach (var stick in layout.Sticks) Avoid(MobileControlGeometry.Bounds(stick.Center, new(stick.Radius)));
			float h = Math.Min(key.Dimensions.Y, bottom - top);
			if (h < Math.Min(key.Dimensions.Y, Rules.MinimumHeight * unit)) continue;
			layout.Buttons[i] = key with {
				Center = new(key.Center.X, top + h / 2), Dimensions = new(key.Dimensions.X, h),
				Radius = Math.Max(key.Dimensions.X, h) / 2
			};
		}
	}

	// Scan the free intervals in each horizontal band, preferring the largest
	// pad near the middle. Leave the bottom strip for mod shortcuts.
	private static (float Left, float Top, float Width, float Height) FindSpace(
		List<Rectangle> occupied, int width, int height, float unit, float gap, bool pad, float extra)
	{
		float desired = (pad ? Rules.Width * unit : 0) + extra;
		float best = float.NegativeInfinity;
		(float, float, float, float) result = default;
		foreach (float bottom in Rules.Bottoms) {
			foreach (float fraction in Rules.Heights) {
				float h = pad ? fraction * unit : extra;
				float y = bottom * height - h, left = gap;
				void Consider(float end)
				{
					float w = Math.Min(desired, end - left);
					if (w < extra + (pad ? unit * Rules.MinimumWidth : 0)) return;
					float x = Math.Clamp((width - w) / 2, left, Math.Max(left, end - w));
					float score = w + h - Math.Abs(x + w / 2 - width / 2f) * Rules.CenterPenalty - Math.Abs(bottom - Rules.Bottoms[0]) * unit;
					if (score <= best) return;
					best = score;
					result = (x, y, w, h);
				}
				foreach (var r in occupied) {
					if (r.Bottom + gap <= y || r.Top - gap >= y + h) continue;
					Consider(r.Left - gap);
					left = Math.Max(left, r.Right + gap);
				}
				Consider(width - gap);
				if (!pad) break;
			}
		}
		if (float.IsFinite(best)) return result;
		// An imported full-screen control may leave no free rectangle.
		return ((width - desired) / 2, height * Rules.FallbackTop, desired, Rules.Heights[1] * unit);
	}

	internal static void Materialize(MobileCustomPreset preset, Dictionary<string, MobileControlButton> controls,
		MobileJoystickConfig config, int width, int height)
	{
		if (preset.TouchpadLayoutEdited) return;
		if (controls.TryGetValue(PadId, out var pad) && ReferenceEquals(pad.Launcher, surface)) {
			var copy = EditablePad(pad, config, width, height);
			int index = preset.Controls.FindIndex(c => c.Id == PadId);
			if (index < 0) preset.Controls.Add(copy);
			else preset.Controls[index] = copy;
		}
		if (controls.TryGetValue(ToggleId, out var button) && !preset.Controls.Exists(c => c.Id == ToggleId))
			preset.Controls.Add(new() {
				Id = ToggleId, Action = button.Action, Kind = MobileCustomControlKind.Button, TextureName = button.TextureName,
				X = button.Center.X / width, Y = button.Center.Y / height, ShowInInventory = true,
				Size = button.Radius / (ControlLayoutRules.Shared.ButtonDiameter * .5f * MobileJoystickLayout.GetControlScale(config, width, height))
			});
		preset.TouchpadLayoutEdited = true;
	}

	internal static MobileCustomControl EditablePad(MobileControlButton pad, MobileJoystickConfig config, int width, int height)
	{
		var control = new MobileCustomControl { Kind = MobileCustomControlKind.Touchpad, Action = MobileControlAction.LauncherControl,
			Id = pad.Id, Launcher = pad.Launcher.Clone(), ShowInInventory = true };
		float unit = MobileJoystickLayout.LauncherDimensionUnit(control, config, width, height);
		control.Launcher.Data["width"] = pad.Dimensions.X / unit;
		control.Launcher.Data["height"] = pad.Dimensions.Y / unit;
		control.X = (pad.Center.X - pad.Dimensions.X / 2) / width;
		control.Y = (pad.Center.Y - pad.Dimensions.Y / 2) / height;
		return control;
	}
}
