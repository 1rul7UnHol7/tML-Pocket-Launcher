using Microsoft.Xna.Framework;
using MobileJoystick;

static void Near(Vector2 actual, Vector2 expected, string operation)
{
	if (!float.IsFinite(actual.X + actual.Y) || Vector2.Distance(actual, expected) > .002f)
		throw new Exception($"{operation}: got {actual}, expected {expected}");
}

var native = new Rectangle(149, 961, 2101, 145);
var origin = new Vector2(native.X, native.Y);
var size = new Vector2(native.Width, native.Height);
var pivot = origin + size * .5f;
var point = new Vector2(1200.5f, 951f); // HERO's arrow extends above its parent.
var previous = new Vector2(1193, 947);
int cases = 0;
foreach (var screen in new[] { new Vector2(2400, 1080), new Vector2(1365, 767), new Vector2(1080, 2400) })
foreach (var scale in new[] { .5f, .75f, 1f, 1.15f, 2f })
foreach (var units in new[] { 1f, 1.5f, 1.8f })
{
	var layout = new MobileInterfaceRegionLayout { CenterX = .42f, CenterY = .35f, Scale = scale };
	var map = ExternalUiTransform.ForLayout(layout, native, screen);
	var placed = map.Place(point);
	Near(Vector2.Transform(point, map.Matrix), placed, "draw matrix");
	Near(map.Inverse(placed), point, "hit test");
	Near(map.Inverse(placed) - map.Inverse(map.Place(previous)), point - previous, "drag delta");
	Near(map.InPixels(units).Inverse(placed * units), point * units, "UI scale");
	Near(map.Place(pivot), new Vector2(Math.Min(screen.X * .5f, Math.Max(screen.X * .42f, native.Width * scale * .5f)),
		screen.Y * .35f), "viewport clamp");
	var bounds = map.Bounds(native);
	var topLeft = map.Place(origin);
	var bottomRight = map.Place(origin + size);
	if (bounds.Left != MathF.Floor(topLeft.X) || bounds.Top != MathF.Floor(topLeft.Y)
		|| bounds.Right != MathF.Ceiling(bottomRight.X) || bounds.Bottom != MathF.Ceiling(bottomRight.Y))
		throw new Exception("Editor bounds do not enclose the drawn panel");
	var reflowed = ExternalUiTransform.ForLayout(layout, pivot, size * scale, screen, reflowed: true);
	Near(reflowed.Place(pivot + (point - pivot) * scale), placed, "no double scaling after reflow");
	Near(ExternalUiTransform.Around(pivot, scale).Place(pivot), pivot, "fixed scale anchor");
	cases++;
}
Near(ExternalUiTransform.ForLayout(new(), native, new Vector2(2400, 1080)).Place(point), point, "unset layout");
Console.WriteLine($"PASS {cases} viewport, scale and input combinations plus unset layout");
