using System;
using System.Collections.Specialized;
using System.ComponentModel;
using System.IO;
using System.Linq;
using Microsoft.Xna.Framework;
using Newtonsoft.Json.Linq;

namespace MobileJoystick;

// Keep the launcher schema intact, including fields added by newer pack authors.
// Launcher positions store the unrotated top-left corner. Width and height use screen height.
public sealed class MobileLauncherControl
{
	private static long nextRenderId;
	internal readonly long RenderId = System.Threading.Interlocked.Increment(ref nextRenderId);
	internal long SurfaceRevision { get; private set; }
	private const int BitType = 1 << 0;
	private const int BitShape = 1 << 1;
	private const int BitCornerSide = 1 << 2;
	private const int BitKeycode = 1 << 3;
	private const int BitMode = 1 << 4;
	private const int BitWidth = 1 << 5;
	private const int BitHeight = 1 << 6;
	private const int BitRotation = 1 << 7;
	private const int BitCornerRadius = 1 << 8;
	private const int BitGameArtwork = 1 << 9;
	private const int BitCustomShape = 1 << 10;
	private const int BitIsVisible = 1 << 11;
	private const int BitIsToggle = 1 << 12;
	private const int BitIsPassThrough = 1 << 13;

	private JObject data = new();
	private JObject cachedData;
	private bool cacheValid;
	private int cachedPresent;
	private string cachedType = "button";
	private string cachedShape = "";
	private string cachedCornerSide = "";
	private string cachedKeycode = "";
	private string cachedMode = "";
	private float cachedWidth = .2f;
	private float cachedHeight = .2f;
	private float cachedRotation;
	private float cachedRotCos = 1f;
	private float cachedRotSin;
	private float cachedCornerRadius = 8f;
	private bool cachedGameArtwork;
	private bool cachedCustomShape;
	private bool cachedIsVisible = true;
	private bool cachedIsToggle;
	private bool cachedIsPassThrough;
	private Vector2[] cachedPolygon;
	private bool hasVisibilityToggleValid;
	private bool hasVisibilityToggle;

	internal void InvalidateSurface()
	{
		SurfaceRevision++;
		InvalidateCache();
	}

	internal void InvalidateCache()
	{
		cacheValid = false;
		hasVisibilityToggleValid = false;
	}

	private void OnDataPropertyChanged(object sender, PropertyChangedEventArgs e) => InvalidateCache();
	private void OnDataCollectionChanged(object sender, NotifyCollectionChangedEventArgs e) => InvalidateCache();

	private void WatchData(JObject next)
	{
		if (ReferenceEquals(cachedData, next)) return;
		if (cachedData != null) {
			cachedData.PropertyChanged -= OnDataPropertyChanged;
			cachedData.CollectionChanged -= OnDataCollectionChanged;
		}
		cachedData = next;
		if (next != null) {
			next.PropertyChanged += OnDataPropertyChanged;
			next.CollectionChanged += OnDataCollectionChanged;
		}
	}

	private void EnsureCache()
	{
		JObject current = data;
		if (cacheValid && ReferenceEquals(cachedData, current)) return;
		WatchData(current);
		cacheValid = true;
		if (current == null) {
			cachedPresent = 0;
			cachedType = "button";
			cachedShape = cachedCornerSide = cachedKeycode = cachedMode = "";
			cachedWidth = cachedHeight = .2f;
			cachedRotation = cachedRotSin = 0f;
			cachedRotCos = 1f;
			cachedCornerRadius = 8f;
			cachedGameArtwork = cachedCustomShape = cachedIsToggle = cachedIsPassThrough = false;
			cachedIsVisible = true;
			cachedPolygon = null;
			return;
		}
		int present = 0;
		if (HasNonNull(current, "type")) present |= BitType;
		if (HasNonNull(current, "shape")) present |= BitShape;
		if (HasNonNull(current, "cornerSide")) present |= BitCornerSide;
		if (HasNonNull(current, "keycode")) present |= BitKeycode;
		if (HasNonNull(current, "mode")) present |= BitMode;
		if (HasNonNull(current, "width")) present |= BitWidth;
		if (HasNonNull(current, "height")) present |= BitHeight;
		if (HasNonNull(current, "rotation")) present |= BitRotation;
		if (HasNonNull(current, "cornerRadius")) present |= BitCornerRadius;
		if (HasNonNull(current, "gameArtwork")) present |= BitGameArtwork;
		if (HasNonNull(current, "customShape")) present |= BitCustomShape;
		if (HasNonNull(current, "isVisible")) present |= BitIsVisible;
		if (HasNonNull(current, "isToggle")) present |= BitIsToggle;
		if (HasNonNull(current, "isPassThrough")) present |= BitIsPassThrough;
		cachedPresent = present;
		cachedType = current.Value<string>("type") ?? "button";
		cachedShape = current.Value<string>("shape") ?? "";
		cachedCornerSide = current.Value<string>("cornerSide") ?? "";
		cachedKeycode = current.Value<string>("keycode") ?? "";
		cachedMode = current.Value<string>("mode") ?? "";
		cachedWidth = current.Value<float?>("width") ?? .2f;
		cachedHeight = current.Value<float?>("height") ?? .2f;
		cachedRotation = current.Value<float?>("rotation") ?? 0f;
		float rad = -MathHelper.ToRadians(cachedRotation);
		cachedRotCos = MathF.Cos(rad);
		cachedRotSin = MathF.Sin(rad);
		cachedCornerRadius = current.Value<float?>("cornerRadius") ?? 8f;
		cachedGameArtwork = current.Value<bool?>("gameArtwork") ?? false;
		cachedCustomShape = current.Value<bool?>("customShape") ?? false;
		cachedIsVisible = current.Value<bool?>("isVisible") ?? true;
		cachedIsToggle = current.Value<bool?>("isToggle") ?? false;
		cachedIsPassThrough = current.Value<bool?>("isPassThrough") ?? false;
		if (cachedShape == "POLYGON" && current["polygonPoints"] is JArray points && points.Count >= 3) {
			var poly = new Vector2[points.Count];
			for (int i = 0; i < points.Count; i++) {
				poly[i] = new Vector2(points[i].Value<float>("x"), points[i].Value<float>("y"));
			}
			cachedPolygon = poly;
		} else {
			cachedPolygon = null;
		}
	}

	internal bool HasVisibilityToggle
	{
		get {
			if (!hasVisibilityToggleValid || !ReferenceEquals(cachedData, data)) {
				EnsureCache();
				hasVisibilityToggle = LauncherControlBindings.HasKey(data, "ACTION_ToggleGameControls");
				hasVisibilityToggleValid = true;
			}
			return hasVisibilityToggle;
		}
	}

	internal bool GameArtwork { get { EnsureCache(); return cachedGameArtwork; } }
	internal bool GameSurface { get { EnsureCache(); return cachedGameArtwork && !cachedCustomShape; } }
	public JObject Data
	{
		get => data;
		set {
			if (ReferenceEquals(data, value)) return;
			if (cachedData != null && ReferenceEquals(cachedData, data)) WatchData(null);
			data = value;
			InvalidateCache();
		}
	}
	public MobileLauncherControl Clone() => new() { Data = (JObject)data?.DeepClone() };
	internal string Type { get { EnsureCache(); return cachedType; } }
	private static bool HasNonNull(JObject obj, string key) =>
		obj[key] is { Type: not JTokenType.Null };

	internal float Number(string key, float fallback = 0)
	{
		EnsureCache();
		return key switch {
			"width" => (cachedPresent & BitWidth) != 0 ? cachedWidth : fallback,
			"height" => (cachedPresent & BitHeight) != 0 ? cachedHeight : fallback,
			"rotation" => (cachedPresent & BitRotation) != 0 ? cachedRotation : fallback,
			"cornerRadius" => (cachedPresent & BitCornerRadius) != 0 ? cachedCornerRadius : fallback,
			_ => data?.Value<float?>(key) ?? fallback
		};
	}
	internal string String(string key, string fallback = "")
	{
		EnsureCache();
		return key switch {
			"type" => (cachedPresent & BitType) != 0 ? cachedType : fallback,
			"shape" => (cachedPresent & BitShape) != 0 ? cachedShape : fallback,
			"cornerSide" => (cachedPresent & BitCornerSide) != 0 ? cachedCornerSide : fallback,
			"keycode" => (cachedPresent & BitKeycode) != 0 ? cachedKeycode : fallback,
			"mode" => (cachedPresent & BitMode) != 0 ? cachedMode : fallback,
			_ => data?.Value<string>(key) ?? fallback
		};
	}
	internal bool Flag(string key, bool fallback = false)
	{
		EnsureCache();
		return key switch {
			"gameArtwork" => (cachedPresent & BitGameArtwork) != 0 ? cachedGameArtwork : fallback,
			"customShape" => (cachedPresent & BitCustomShape) != 0 ? cachedCustomShape : fallback,
			"isVisible" => (cachedPresent & BitIsVisible) != 0 ? cachedIsVisible : fallback,
			"isToggle" => (cachedPresent & BitIsToggle) != 0 ? cachedIsToggle : fallback,
			"isPassThrough" => (cachedPresent & BitIsPassThrough) != 0 ? cachedIsPassThrough : fallback,
			_ => data?.Value<bool?>(key) ?? fallback
		};
	}
	internal Vector2 Dimensions(float unit) { EnsureCache(); return new Vector2(cachedWidth, cachedHeight) * unit; }
	internal Vector2 Local(Vector2 point, Vector2 center)
	{
		EnsureCache();
		float dx = point.X - center.X;
		float dy = point.Y - center.Y;
		return new Vector2(dx * cachedRotCos - dy * cachedRotSin, dx * cachedRotSin + dy * cachedRotCos);
	}
	internal bool Contains(Vector2 point, Vector2 center, Vector2 dimensions)
	{
		EnsureCache();
		Vector2 local = Local(point, center);
		Vector2 uv = local / dimensions + new Vector2(.5f);
		if (uv.X < 0 || uv.Y < 0 || uv.X > 1 || uv.Y > 1) return false;
		if (cachedGameArtwork && cachedType == "button" && cachedShape == "CIRCLE")
			return Vector2.DistanceSquared(uv, new Vector2(.5f)) <= .25f;
		if (cachedShape == "CIRCLE" || cachedType is "joystick" or "radialmenu")
			return local.LengthSquared() <= MathF.Pow(Math.Min(dimensions.X, dimensions.Y) / 2, 2);
		if (cachedShape == "RECTANGLE" && !GameSurface) {
			float radius = RalControlStyle.CornerRadius(cachedCornerSide, local,
				Math.Min(cachedCornerRadius, Math.Min(dimensions.X, dimensions.Y) * .5f));
			Vector2 q = Vector2.Max(Vector2.Zero, new Vector2(Math.Abs(local.X), Math.Abs(local.Y)) - dimensions * .5f + new Vector2(radius));
			return q.LengthSquared() <= radius * radius;
		}
		if (cachedShape == "POLYGON" && cachedPolygon is { Length: >= 3 } points) {
			bool inside = false;
			for (int i = 0, j = points.Length - 1; i < points.Length; j = i++) {
				float ax = points[i].X, ay = points[i].Y;
				float bx = points[j].X, by = points[j].Y;
				if ((ay > uv.Y) != (by > uv.Y) && uv.X < (bx - ax) * (uv.Y - ay) / (by - ay) + ax) inside = !inside;
			}
			return inside;
		}
		return true;
	}
	internal static MobileCustomControlKind Kind(string type) => type switch {
		"button" => MobileCustomControlKind.Button, "joystick" => MobileCustomControlKind.Joystick,
		"radialmenu" => MobileCustomControlKind.RadialMenu, "touchpad" => MobileCustomControlKind.Touchpad,
		_ => throw new InvalidDataException("Unknown control type: " + type)
	};
	internal static JObject Defaults(string type)
	{
		var data = new JObject {
			["type"] = type, ["name"] = type, ["width"] = .16, ["height"] = .16,
			["rotation"] = 0, ["opacity"] = .35, ["borderOpacity"] = .5, ["textOpacity"] = .9,
			["textColor"] = -1, ["bgColor"] = unchecked((int)0xFF2A2A2A), ["strokeColor"] = unchecked((int)0xFFAAAAAA),
			["strokeWidth"] = 1.5, ["cornerRadius"] = 8, ["isVisible"] = true, ["isPassThrough"] = false, ["isSizeRatioLocked"] = true, ["multitouch"] = true
		};
		switch (type) {
			case "touchpad": data["width"] = .45; data["height"] = .32; data["shape"] = "RECTANGLE";
				data["isSizeRatioLocked"] = false; break;
			case "button": data["mode"] = "KEYBOARD"; data["keycode"] = "UNKNOWN"; data["isToggle"] = false;
				data["shape"] = "RECTANGLE"; data["polygonPoints"] = new JArray(); break;
			case "joystick": data["mode"] = "KEYBOARD"; data["joystickKeys"] = new JArray("KEYBOARD_W", "KEYBOARD_D", "KEYBOARD_S", "KEYBOARD_A");
				data["stickKnobSize"] = .4; data["stickOpacity"] = .7; break;
			case "radialmenu": data["sectorCount"] = 8; data["expandedScale"] = 2.5; data["deadZoneRatio"] = .3;
				data["expandDuration"] = 150; data["showDividers"] = true; data["dividerColor"] = 0x66FFFFFF;
				data["selectedColor"] = unchecked((int)0x99FFFFFF);
				data["sectors"] = new JArray(Enumerable.Range(1, 8).Select(i => new JObject { ["keycode"] = "KEYBOARD_" + i, ["label"] = i.ToString() })); break;
		}
		return data;
	}
	internal static void FillDefaults(JObject data)
	{
		JObject defaults = Defaults(data.Value<string>("type") ?? "button");
		Merge(data, defaults);
		if (data.Value<string>("type") == "radialmenu" && data["sectors"] is JArray sectors) {
			int count = data.Value<int?>("sectorCount") ?? 8;
			while (sectors.Count < Math.Min(12, count)) sectors.Add(new JObject { ["keycode"] = "UNKNOWN", ["label"] = "" });
			foreach (JObject sector in sectors.OfType<JObject>()) Merge(sector, new JObject { ["keycode"] = "UNKNOWN", ["label"] = "" });
		}
	}
	private static void Merge(JObject target, JObject defaults)
	{
		foreach (JProperty property in defaults.Properties()) {
			if (target[property.Name] == null) target[property.Name] = property.Value.DeepClone();
			else if (target[property.Name] is JObject child && property.Value is JObject template) Merge(child, template);
		}
	}
	internal static bool SupportsMode(JObject data)
		=> data?["mode"] == null || data.Value<string>("mode") == "KEYBOARD"
			|| data.Value<string>("type") == "joystick" && data.Value<string>("mode") == "MOUSE";
	internal static void Validate(JObject data)
	{
		if (data == null) throw new InvalidDataException("Missing control data");
		Kind(data.Value<string>("type"));
		data.Remove("isRightStick");
		data.Remove("texture");
		data.Remove("useTextureAlphaHitTest");
		void ClearPointerBinding(JObject source)
		{
			if (LauncherControlBindings.RemovedPointerBinding(source.Value<string>("keycode")))
				source["keycode"] = "UNKNOWN";
		}
		ClearPointerBinding(data);
		if (data["sectors"] is JArray oldSectors)
			foreach (JObject sector in oldSectors.OfType<JObject>()) {
				sector.Remove("iconPath");
				ClearPointerBinding(sector);
			}
		if (data["joystickKeys"] is JArray oldKeys)
			for (int index = 0; index < oldKeys.Count; index++)
				if (oldKeys[index].Type == JTokenType.String && LauncherControlBindings.RemovedPointerBinding(oldKeys[index].Value<string>()))
					oldKeys[index] = "UNKNOWN";
		if (LauncherControlBindings.ControlKeys(data).Any(LauncherControlBindings.RemovedBinding))
			throw new InvalidDataException("Unsupported control binding");
		FillDefaults(data);
		void Types(JObject value, JObject template) {
			foreach (JProperty property in template.Properties()) {
				JToken actual = value[property.Name];
				if (property.Value.Type is JTokenType.Float or JTokenType.Integer) {
					if (actual?.Type is not (JTokenType.Float or JTokenType.Integer)) throw new InvalidDataException("Expected number: " + property.Name);
				}
				else if (actual?.Type != property.Value.Type) throw new InvalidDataException("Invalid field type: " + property.Name);
				if (actual is JObject child && property.Value is JObject defaults) Types(child, defaults);
			}
		}
		Types(data, Defaults(data.Value<string>("type")));
		foreach (JValue value in data.Descendants().OfType<JValue>()) {
			if (value.Type is JTokenType.Float or JTokenType.Integer && !double.IsFinite(value.Value<double>())) throw new InvalidDataException("Non-finite number: " + value.Path);
			if (value.Type == JTokenType.String && value.Value<string>().Length > 4096) throw new InvalidDataException("Control text too long");
		}
		void Range(string key, double min, double max) {
			double value = data.Value<double>(key);
			if (data[key].Type is not (JTokenType.Float or JTokenType.Integer) || value < min || value > max) throw new InvalidDataException("Invalid " + key);
		}
		Range("width", .005, 3); Range("height", .005, 3); Range("rotation", -3600, 3600);
		foreach (string key in new[] { "opacity", "borderOpacity", "textOpacity" }) Range(key, 0, 1);
		Range("strokeWidth", 0, 100); Range("cornerRadius", 0, 500);
		foreach (string color in new[] { "textColor", "bgColor", "strokeColor", "activeColor", "dividerColor", "selectedColor" }) {
			if (data[color] != null && (data[color].Type != JTokenType.Integer || data.Value<long>(color) < int.MinValue || data.Value<long>(color) > uint.MaxValue)) throw new InvalidDataException("Invalid ARGB: " + color);
		}
		void OneOf(string field, params string[] options) { if (data[field] != null && !options.Contains(data.Value<string>(field))) throw new InvalidDataException("Invalid " + field); }
		if (!SupportsMode(data)) throw new InvalidDataException("Unsupported control mode: " + data.Value<string>("mode"));
		OneOf("shape", "RECTANGLE", "CIRCLE", "POLYGON");
		OneOf("cornerSide", "ALL", "LEFT", "RIGHT", "TOP", "BOTTOM");
		foreach (string key in new[] { "isVisible", "isPassThrough", "isSizeRatioLocked" }) if (data[key].Type != JTokenType.Boolean) throw new InvalidDataException("Invalid " + key);
		if (data.Value<string>("type") == "radialmenu") {
			Range("sectorCount", 4, 12); Range("expandedScale", 1, 8); Range("deadZoneRatio", 0, 1); Range("expandDuration", 0, 3000);
			if (data["sectorCount"].Type != JTokenType.Integer) throw new InvalidDataException("Sector count must be an integer");
			if (data["sectors"] is not JArray sectors || sectors.Count > 12 || sectors.Any(s => s is not JObject)) throw new InvalidDataException("Invalid sectors");
			foreach (JObject sector in sectors) Types(sector, new JObject { ["keycode"] = "", ["label"] = "" });
		}
		if (data.Value<string>("type") == "joystick") {
			Range("stickKnobSize", .05, 1); Range("stickOpacity", 0, 1);
			if (data["joystickKeys"] is not JArray keys || keys.Any(k => k.Type != JTokenType.String)
				|| data.Value<string>("mode") == "KEYBOARD" && keys.Count != 4) throw new InvalidDataException("Expected four joystick keys");
		}
		if (data["polygonPoints"] is JArray points && (points.Count > 64 || points.Any(p => p is not JObject || p.Value<double?>("x") is not >= 0 or > 1 || p.Value<double?>("y") is not >= 0 or > 1))) throw new InvalidDataException("Invalid polygon");
	}
}
