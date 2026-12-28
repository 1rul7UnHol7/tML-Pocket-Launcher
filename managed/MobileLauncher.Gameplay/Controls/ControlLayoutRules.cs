using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Newtonsoft.Json;

namespace MobileJoystick;

// Read once per process. File order is also the hit-test order for overlapping buttons.
internal sealed record ControlLayoutRules(float ClusterHalfWidth, float OuterMargin, float Pitch,
	float ButtonDiameter, float StickDiameter, float AutomaticScale, float FreeScale, float HudScale, float HudRatio,
	HotbarRules Hotbar, float GrappleFace, float HotbarFace,
	Dictionary<string, string> Textures, MobileControlAction[] Toolbar, float ToolbarSize, float ToolbarInset, TouchpadRules Touchpad,
	ControlTemplate Simple, ControlTemplate Advanced)
{
	internal static readonly ControlLayoutRules Shared =
		JsonConvert.DeserializeObject<ControlLayoutRules>(UiTextureAssets.ReadText("control-layout.json"));

	internal float Unit(float scale) => scale * (ButtonDiameter / Pitch);
	internal float Diameter(MobileCustomControlKind kind) => kind == MobileCustomControlKind.Joystick ? StickDiameter : ButtonDiameter;
	internal ControlTemplate Template(bool advanced) => advanced ? Advanced : Simple;
}

internal sealed record HotbarRules(float Slot, float Gap, float Side, float Top, float LeftMargin,
	float FitWidth, float FitHeight, float VerticalFitWidth, float GridPitch, float GridColumns);

internal sealed record TouchpadRules(float Gap, float Toggle, float Width, float MinimumWidth,
	float MinimumHeight, float[] Bottoms, float[] Heights, float CenterPenalty, float FallbackTop,
	string Glyph, float GlyphSize, float GlyphOpacity, float FullInkAt, float DotPitch, float DotSize, float DotOpacity)
{
	internal float Ink(float opacity) => MathHelper.Clamp(opacity / FullInkAt, 0, 1);
}

internal sealed record StickAnchor(float X, float Y, float MinWidth, float Radius, float Top, float Bottom, float Clearance);

internal sealed record ControlTemplate(StickAnchor Move, StickAnchor Aim, ControlSlot Wheel, ControlSlot[] Buttons);

internal sealed record ControlSlot(MobileControlAction Action, bool Left, float X, float Y, float Diameter)
{
	internal Vector2 Center(Vector2 move, Vector2 aim, float unit) => (Left ? move : aim) + new Vector2(X, Y) * unit;
}
