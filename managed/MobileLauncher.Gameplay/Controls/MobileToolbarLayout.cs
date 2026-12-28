using System;
using System.Collections.Generic;
using System.Linq;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

internal static class MobileToolbarLayout
{
	private static bool StockButton(MobileControlButton b) =>
		b.Launcher == null && (b.Appearance == null || b.Appearance.GameSurface) && string.IsNullOrEmpty(b.CustomTexture)
		&& MobileJoystickLayout.IsToolbarButton(b) && DefaultFace(b.Action, b.TextureName);

	internal static bool DefaultFace(MobileControlAction action, string name) =>
		MobileControlArtwork.UsesDefaultTexture(name, MobileJoystickLayout.GetDefaultTexture(action))
		|| action == MobileControlAction.Chat && MobileControlArtwork.UsesDefaultTexture(name, "Chat");

	internal static int ToolbarSlot(MobileControlAction action) => Array.IndexOf(ControlLayoutRules.Shared.Toolbar, action);

	// Derive shared edges from each layout, without changing the saved anchors.
	internal static void JoinFaces(MobileControlButton[] buttons)
	{
		Span<int> row = stackalloc int[4] { -1, -1, -1, -1 };
		for (int i = 0; i < buttons.Length; i++) {
			var button = buttons[i];
			if (!StockButton(button)) continue;
			int slot = ToolbarSlot(button.Action);
			if (slot >= 0) row[slot] = row[slot] == -1 ? i : -2;
			Rectangle r = button.Bounds;
			int left = r.Left, right = r.Right;
			bool joinLeft = false, joinRight = false;
			for (int j = 0; j < buttons.Length; j++) {
				if (i == j || !StockButton(buttons[j])) continue;
				Rectangle other = buttons[j].Bounds;
				if (Math.Abs(r.Top - other.Top) > 2 || Math.Abs(r.Bottom - other.Bottom) > 2) continue;
				int gap = Math.Min(r.Width, other.Width) * 2 / 5;
				if (other.Left - r.Right >= -2 && other.Left - r.Right <= gap) {
					right = (r.Right + other.Left) / 2;
					joinRight = true;
				}
				if (r.Left - other.Right >= -2 && r.Left - other.Right <= gap) {
					left = (other.Right + r.Left) / 2;
					joinLeft = true;
				}
			}
			buttons[i] = button with { ToolbarFace = new Rectangle(left, r.Y, right - left, r.Height),
				JoinLeft = joinLeft, JoinRight = joinRight };
		}

		// Older layouts can have gaps. Keep the outside edges and the centre seam
		// fixed, letting only the end caps absorb spacing between the four buttons.
		foreach (int index in row) if (index < 0) return;
		for (int i = 1; i < row.Length; i++) {
			var prev = buttons[row[i - 1]];
			var next = buttons[row[i]];
			if (!prev.JoinRight || !next.JoinLeft || prev.ToolbarFace.Right != next.ToolbarFace.Left ||
				prev.Bounds.Height != next.Bounds.Height || prev.Bounds.Top != next.Bounds.Top) return;
		}
		Rectangle first = buttons[row[0]].ToolbarFace, last = buttons[row[3]].ToolbarFace;
		int seam = buttons[row[1]].ToolbarFace.Right, side = first.Height;
		if (seam - side <= first.Left || seam + side >= last.Right) return;
		Span<int> edges = stackalloc int[5] { first.Left, seam - side, seam, seam + side, last.Right };
		for (int i = 0; i < row.Length; i++)
			buttons[row[i]] = buttons[row[i]] with { ToolbarFace = new Rectangle(edges[i], first.Top, edges[i + 1] - edges[i], side) };
	}

	internal static int? Slot(MobileCustomControl control)
	{
		if (control.Kind != MobileCustomControlKind.Button || control.Launcher != null) return null;
		int index = ToolbarSlot(control.Action);
		return index >= 0 && control.Id == "button-" + control.Action ? index - 1 : null;
	}

	// Snapshots store normalized centers but HUD sizes follow the live UI slider.
	// Recognize the generated row by its equal pitch and right inset, independently
	// of the viewport and UI scale used when saving. A moved slot breaks the group.
	internal static bool HasDefaultRow(MobileCustomPreset preset, int edgePadding)
	{
		var map = preset.Controls.Find(c => Slot(c) == 2);
		var style = preset.Controls.Find(c => Slot(c) == 1);
		if (map == null || style == null || map.Y > .1f) return false;
		float pitch = map.X - style.X;
		if (pitch <= 0 || pitch > .05f) return false;
		// Toolbar cells are 32 units wide, with an 8-unit inset at default padding.
		// Width and inset were rounded independently to device pixels.
		float inset = 1 - map.X - pitch * .5f;
		if (Math.Abs(inset - pitch * edgePadding / 72f) > .0015f) return false;
		bool chat = false;
		foreach (var control in preset.Controls) {
			if (Slot(control) is not int slot) continue;
			float expected = map.X - (2 - slot) * pitch;
			if (Math.Abs(control.X - expected) > .00001f || control.Y != map.Y || control.Size != map.Size) return false;
			if (slot == 0) chat = true;
		}
		return chat;
	}

	internal static MobileControlButton PerformanceButton(Rectangle bounds) =>
		new(MobileControlAction.PerformanceDisplay, "PhoneTealCircle", MobileHotbarLayout.ButtonCenter(bounds), bounds.Width * .5f);

	private static MobileControlAction Binding(MobileControlButton button) =>
		button.Launcher?.Type == "button" && button.Launcher.String("keycode") is string code
			&& code.StartsWith("ACTION_", StringComparison.Ordinal) && Enum.TryParse<MobileControlAction>(code.AsSpan(7), out var action)
			? action : button.Action;

	private static bool IsAnchor(MobileControlButton button, int width, int height) =>
		button.Center.X >= width * .5f && button.Center.Y < height * .25f &&
		Binding(button) is MobileControlAction.Chat or MobileControlAction.MapStyle or MobileControlAction.Map or MobileControlAction.PerformanceDisplay;

	internal static void AddMissingPerformanceButton(List<MobileControlButton> buttons, MobileJoystickConfig config, int width, int height)
	{
		if (buttons.Exists(b => Binding(b) == MobileControlAction.PerformanceDisplay)) return;
		var bounds = MobileJoystickLayout.GetToolbarButton(config, -1, width, height);
		var first = buttons.Where(b => IsAnchor(b, width, height)).Select(MobileControlGeometry.Bounds).OrderBy(b => b.Left).FirstOrDefault();
		if (first.Height > 0 && first.Left >= first.Height)
			bounds = new(first.Left - first.Height, first.Top, first.Height, first.Height);
		buttons.Add(PerformanceButton(bounds));
	}

	internal static MobileControlLayout AddMapOpacityButtons(MobileControlLayout layout, int width, int height)
	{
		var anchors = layout.Buttons.Where(b => IsAnchor(b, width, height))
			.OrderBy(b => b.Center.X).Take(2).ToArray();
		if (anchors.Length < 2) return layout;
		var buttons = new List<MobileControlButton>(layout.Buttons);
		var first = MobileControlGeometry.Bounds(anchors[0]);
		var second = MobileControlGeometry.Bounds(anchors[1]);
		int top = Math.Max(first.Bottom, second.Bottom);
		for (int i = 0; i < anchors.Length; i++) {
			var anchor = anchors[i];
			var action = i == 0 ? MobileControlAction.MapAlphaDown : MobileControlAction.MapAlphaUp;
			string symbol = i == 0 ? "−" : "+";
			if (buttons.Exists(b => Binding(b) == action)) continue;
			var box = i == 0 ? first : second;
			int left = i == 0 ? box.Left : Math.Max(first.Right, box.Left);
			var center = anchor.Center + new Vector2(left - box.Left, top - box.Top);
			var style = anchor.Launcher?.Clone();
			if (style != null) {
				style.Data["keycode"] = "ACTION_" + action;
				style.Data["name"] = symbol;
				style.Data.Remove("nativeTexture");
			}
			buttons.Add(new(action, MobileJoystickLayout.GetDefaultTexture(action), center, anchor.Radius, "overlay-" + action,
				launcher: style, dimensions: anchor.Dimensions, appearance: anchor.Appearance, name: symbol,
				showInInventory: anchor.ShowInInventory));
		}
		return new(layout.JoystickCenter, layout.JoystickRadius, layout.AttackCenter, layout.AttackRadius, buttons.ToArray(), layout.Scale, layout.Sticks);
	}
}
