using System;
using System.Collections.Generic;
using System.Reflection;
using System.Reflection.Emit;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Mono.Cecil;
using Mono.Cecil.Cil;
using MonoMod.Cil;
using MonoMod.RuntimeDetour;
using Terraria;
using Terraria.GameInput;
using Terraria.UI;
using CecilOpCodes = Mono.Cecil.Cil.OpCodes;
using EmitOpCodes = System.Reflection.Emit.OpCodes;

namespace MobileJoystick;

// Measure the actual sorted quads, including glyphs, for the whole-layer editor.
// Native UIState hit testing uses the inverse of the last completed placement.
internal static class MobileSpriteLayerLayout
{
	private const string LayerKey = ".SpriteLayer/";
	private static readonly Dictionary<(string Mod, string Layer), LayerState> layers = new();
	private static readonly FieldInfo vertices = typeof(SpriteBatch).GetField("vertexInfo", BindingFlags.Instance | BindingFlags.NonPublic);
	private static Func<SpriteBatch, Array> getVertexInfo;
	private static Hook uploadHook;
	private static ILHook immediateHook;
	private static bool immediateUnavailable;
	private static bool unavailable, discover, hasLayouts;
	private static int frame;
	[ThreadStatic] private static LayerState active;
	[ThreadStatic] private static QuadObserver externalObserver;
	internal static bool HasActiveLayer;

	internal delegate void QuadObserver(ReadOnlySpan<VertexPositionColorTexture> vertices, Matrix transform, Rectangle viewport);

	internal static bool EnsureQuadCapture(bool includeImmediate)
	{
		if (!EnableCapture()) return false;
		if (includeImmediate) EnableImmediateCapture();
		return true;
	}

	internal static QuadObserver SetQuadObserver(QuadObserver observer)
	{
		var previous = externalObserver;
		externalObserver = observer;
		return previous;
	}

	internal static bool IsLayerAdapter(string id) => id?.Contains(LayerKey, StringComparison.Ordinal) == true;

	internal static void NextFrame()
	{
		frame++;
		discover = MobileMenuSystem.DrawingModLayout;
		hasLayouts = false;
		var profile = MobileMenuSystem.InterfaceLayoutDraft ?? MobileJoystickConfig.Instance?.InterfaceLayout;
		if (profile?.ExternalElements != null) {
			foreach (var id in profile.ExternalElements.Keys) {
				if (!IsLayerAdapter(id)) continue;
				hasLayouts = true;
				break;
			}
		}
		if (!discover && !hasLayouts && !MobileExternalUiSystem.NeedsInnoVaultCapture && uploadHook != null) {
			immediateHook?.Dispose();
			immediateHook = null;
			uploadHook.Dispose();
			uploadHook = null;
		}
	}

	private delegate int Upload(SpriteBatch batch, int start, int count);

	internal static Func<SpriteBatch, Array> BuildVertexInfoGetter(FieldInfo field)
	{
		if (field == null) throw new ArgumentNullException(nameof(field));
		// SpriteBatch.vertexInfo has private nested element type VertexPositionColorTexture4[], so
		// emit a one-time DynamicMethod instead of [UnsafeAccessor] (which requires exact field type).
		var dm = new DynamicMethod(
			"MobileSpriteLayerLayout_GetVertexInfo",
			typeof(Array),
			new[] { typeof(SpriteBatch) },
			typeof(SpriteBatch),
			skipVisibility: true);
		ILGenerator il = dm.GetILGenerator();
		il.Emit(EmitOpCodes.Ldarg_0);
		il.Emit(EmitOpCodes.Ldfld, field);
		il.Emit(EmitOpCodes.Ret);
		return dm.CreateDelegate<Func<SpriteBatch, Array>>();
	}

	private static bool EnableCapture()
	{
		if (uploadHook != null) return true;
		if (unavailable) return false;
		try {
			// FNA's private quad is four consecutive position/color/UV vertices.
			// Validate the layout before using a span over the managed array.
			Type quad = vertices?.FieldType.GetElementType();
			if (quad == null || Marshal.SizeOf(quad) != 96 || Unsafe.SizeOf<VertexPositionColorTexture>() != 24)
				throw new NotSupportedException("Unknown SpriteBatch vertex layout");
			for (int i = 0; i < 4; i++) {
				if (Marshal.OffsetOf(quad, "Position" + i).ToInt32() != i * 24 || Marshal.OffsetOf(quad, "Color" + i).ToInt32() != i * 24 + 12)
					throw new NotSupportedException("Unknown SpriteBatch quad offsets");
			}
			getVertexInfo ??= BuildVertexInfoGetter(vertices);
			var method = typeof(SpriteBatch).GetMethod("UpdateVertexBuffer", BindingFlags.Instance | BindingFlags.NonPublic,
				null, new[] { typeof(int), typeof(int) }, null);
			if (method?.ReturnType != typeof(int)) throw new MissingMethodException("SpriteBatch.UpdateVertexBuffer");
			uploadHook = new Hook(method, (Func<Upload, SpriteBatch, int, int, int>)UploadBatch);
			return true;
		}
		catch (Exception error) {
			unavailable = true;
			MobileControlsSession.Logger.Warn("Could not capture sprite layer geometry", error);
			return false;
		}
	}

	// On renderers without NoOverwrite, FNA's Immediate branch writes its
	// single quad directly to the GPU instead of calling UpdateVertexBuffer.
	private static bool EnableImmediateCapture()
	{
		if (immediateHook != null) return true;
		if (immediateUnavailable) return false;
		try {
			var method = typeof(SpriteBatch).GetMethod("PushSprite", BindingFlags.Instance | BindingFlags.NonPublic);
			immediateHook = new ILHook(method, il => {
				var cursor = new ILCursor(il);
				if (!cursor.TryGotoNext(MoveType.Before, i => i.Operand is MethodReference call
					&& call.Name == "SetDataPointerEXT" && call.DeclaringType.Namespace == typeof(SpriteBatch).Namespace))
					throw new MissingMethodException("SpriteBatch.PushSprite immediate upload");
				cursor.Emit(CecilOpCodes.Ldarg_0);
				cursor.EmitDelegate<Action<SpriteBatch>>(batch => {
					if (externalObserver != null || active != null)
						CaptureBatch(batch, 0, 1);
				});
			});
			return true;
		}
		catch (Exception error) {
			immediateUnavailable = true;
			MobileControlsSession.Logger.Warn("Could not capture immediate sprite layer geometry", error);
			return false;
		}
	}

	internal static Scope Begin(GameInterfaceLayer layer)
	{
		LayerState previous = active;
		active = null;
		HasActiveLayer = false;
		if ((!discover && !hasLayouts) || !layer.Active || layer.ScaleType == InterfaceScaleType.Game || Main.gameMenu
			|| MobileJoystickConfig.Instance?.EnableMobileControls != true) return new Scope(previous, null);
		string owner = MobileMenuSystem.GetLayerModName(layer);
		if (owner == null || string.IsNullOrWhiteSpace(layer.Name)) return new Scope(previous, null);
		if (!layers.TryGetValue((owner, layer.Name), out var state)) {
			state = new LayerState(owner, layer.Name);
			layers.Add((owner, layer.Name), state);
		}
		var layout = ExternalUiLayoutRegistry.Layout(state.Id);
		if ((!discover && layout == null) || !EnableCapture()) return new Scope(previous, null);
		// A duplicated layer name has no stable per-instance identity across reloads.
		if (state.Seen == frame) {
			state.Ambiguous = true;
			state.LastVisible = -1;
		}
		if (state.Ambiguous) return new Scope(previous, null);
		state.Start(layout, layer.ScaleType);
		active = state;
		HasActiveLayer = true;
		return new Scope(previous, state);
	}

	internal readonly struct Scope : IDisposable
	{
		private readonly LayerState previous, current;
		internal Scope(LayerState previous, LayerState current) { this.previous = previous; this.current = current; }
		internal void Complete() => current?.Finish();
		public void Dispose() { current?.RestorePointer(); active = previous; HasActiveLayer = previous != null; }
	}

	internal static void PreferElementAdapter() => active?.Skip();

	private sealed class StateBinding
	{
		internal LayerState Layer;
		internal int Frame = -1;
	}
	private static readonly ConditionalWeakTable<UIState, StateBinding> stateBindings = new();

	internal static void ObserveState(UIState state)
	{
		if (!discover && !hasLayouts) return;
		if (active != null) active.hasState = true;
		var binding = stateBindings.GetOrCreateValue(state);
		// One state has only one input coordinate space, even when the second
		// draw is an unedited layer. Remember this conflict before the next draw.
		if (binding.Frame == frame && binding.Layer != active) {
			binding.Layer?.MarkAmbiguous();
			active?.MarkAmbiguous();
			binding.Layer = null;
		} else binding.Layer = active;
		binding.Frame = frame;
	}

	internal static void ObservePanel(UIElement root, string id)
	{
		if (active == null) return;
		if (root is not UIState || ExternalUiLayoutRegistry.Layout(id) != null) active.Skip();
		else active.PanelIds.Add(id);
	}

	private static LayerState PlacedLayer(UIElement root)
	{
		if (root is not UIState state || !stateBindings.TryGetValue(state, out var binding) || binding.Layer is not { } layer
			|| binding.Frame < frame - 1 || !layer.DrewPlaced
			// ObserveState advances the binding before Finish updates LastVisible.
			// Use this layer's live transform throughout that draw, including ItemSlot.Draw.
			|| binding.Frame != layer.LastVisible && !(binding.Frame == frame && ReferenceEquals(active, layer))
			|| MobileJoystickConfig.Instance?.EnableMobileControls != true || ExternalUiLayoutRegistry.Layout(layer.Id) == null) return null;
		return layer;
	}

	internal static Vector2 NativeScreenPoint(UIElement root, Vector2 screen)
		=> PlacedLayer(root) is { } layer ? layer.Inverse(screen) : screen;

	internal static bool HasPlacedLayer(UIElement root) => PlacedLayer(root) != null;

	internal static Rectangle ScreenBounds(UIElement root, Rectangle native) => PlacedLayer(root)?.Forward(native) ?? native;

	// Directly drawn layers have no UIState. Only use the last visible, edited
	// layer and the actual quads, not the empty space between panel buttons.
	internal static MobileModPopupTouch.Route? SpriteAt(Vector2 screen, Dictionary<string, int> order, HashSet<string> finished)
	{
		if (!hasLayouts || Main.gameMenu || Main.hideUI || Main.mapFullscreen || MobileMenuSystem.DrawingEditorScene) return null;
		MobileModPopupTouch.Route? found = null;
		int highest = -1;
		foreach (var (key, layer) in layers) {
			if (!layer.DrewPlaced || layer.LastVisible != frame && (layer.LastVisible != frame - 1 || finished.Contains(key.Layer))
				|| !order.TryGetValue(key.Layer, out int z) || z <= highest || ExternalUiLayoutRegistry.Layout(layer.Id) == null
				|| !layer.HitSprite(screen)) continue;
			found = new(key.Layer, key.Mod, null);
			highest = z;
		}
		return found;
	}

	internal static void RestoreActivePointer() => active?.RestorePointer();
	internal static Rectangle ActiveBounds(Rectangle rect) => active is { DrewPlaced: true } layer ? layer.Forward(rect) : rect;

	internal static bool MapCustom(MobileModPopupTouch.Route route, ref Vector2 current, ref Vector2 previous, out bool unscaled)
	{
		unscaled = false;
		if (!hasLayouts || route.Mod == null || route.Layer == null || !layers.TryGetValue((route.Mod, route.Layer), out var layer)
			|| !layer.DrewPlaced || layer.LastVisible < frame - 1 || ExternalUiLayoutRegistry.Layout(layer.Id) == null) return false;
		unscaled = layer.Unscaled;
		current = layer.Inverse(current); previous = layer.Inverse(previous);
		return true;
	}

	internal static void UpdateInterface(On_UserInterface.orig_Update next, UserInterface ui, GameTime time)
	{
		var layer = PlacedLayer(ui.CurrentState);
		// Touch scopes already transformed both the current and previous samples.
		if (layer == null || active != null || MobileModPopupTouch.Current.HasValue) { next(ui, time); return; }
		layer.MapPointer();
		try { next(ui, time); }
		finally { layer.RestorePointer(); }
	}

	// GameInterfaceLayer has called SetZoom_UI/Unscaled by its first Begin.
	// Main.mouseX/Y now use the same coordinates as this layer's DrawSelf.
	internal static void BatchBeginning(SpriteBatch batch, SpriteSortMode sort, RasterizerState rasterizer, Effect effect)
	{
		if (active == null || batch != Main.spriteBatch) return;
		if (effect != null || rasterizer?.ScissorTestEnable == true || sort == SpriteSortMode.Immediate && !EnableImmediateCapture()) active.Skip();
		else active.MapPointer();
	}

	private static int UploadBatch(Upload next, SpriteBatch batch, int start, int count)
	{
		if (externalObserver != null || active != null)
			CaptureBatch(batch, start, count);
		return next(batch, start, count);
	}

	private static void CaptureBatch(SpriteBatch batch, int start, int count)
	{
		var observer = externalObserver;
		if ((observer != null || active != null && !active.Skipped) && batch == Main.spriteBatch && count > 0) {
			GraphicsDevice device = batch.GraphicsDevice;
			Rectangle view = device.Viewport.Bounds;
			if (device.GetRenderTargetsNoAllocEXT(null) != 0 || view.X != 0 || view.Y != 0 || view.Width != PlayerInput.RealScreenWidth
				|| view.Height != PlayerInput.RealScreenHeight) {
				if (observer == null) active.Skip();
			}
			else if ((getVertexInfo?.Invoke(batch)) is Array data && start >= 0 && start <= data.Length - count) {
				ref byte first = ref MemoryMarshal.GetArrayDataReference(data);
				var all = MemoryMarshal.CreateSpan(ref Unsafe.As<byte, VertexPositionColorTexture>(ref first), checked(data.Length * 4));
				var slice = all.Slice(start * 4, count * 4);
				var transform = MobileItemDrawing.Transform(batch);
				if (observer != null) observer(slice, transform, view);
				else active.Submit(slice, transform, view);
			}
		}
	}

	internal static void Unload()
	{
		immediateHook?.Dispose();
		immediateHook = null;
		immediateUnavailable = false;
		uploadHook?.Dispose();
		uploadHook = null;
		unavailable = discover = hasLayouts = false;
		active = null;
		externalObserver = null;
		HasActiveLayer = false;
		stateBindings.Clear();
		layers.Clear();
	}

	internal sealed class LayerState
	{
		internal readonly string Id;
		internal readonly HashSet<string> PanelIds = new(StringComparer.Ordinal);
		internal bool DrewPlaced => placed && !Skipped && !Ambiguous;
		internal Vector2 Inverse(Vector2 screen) => (screen - offset) / scale;
		internal Rectangle Forward(Rectangle bounds)
		{
			int x = (int)MathF.Floor(bounds.Left * scale + offset.X), y = (int)MathF.Floor(bounds.Top * scale + offset.Y);
			return new Rectangle(x, y, (int)MathF.Ceiling(bounds.Right * scale + offset.X) - x, (int)MathF.Ceiling(bounds.Bottom * scale + offset.Y) - y);
		}
		private readonly string owner, name;
		internal bool Ambiguous, Skipped;
		internal int LastVisible = -1, Seen = -1;
		private Rectangle native, measured;
		private bool registered, pointerMapped, placed;
		private int mouseX, mouseY, lastMouseX, lastMouseY;
		private MobileModPopupTouch.PointerScope.LayerCoordinates layerCoordinates;
		private bool usesUiScale;
		internal bool Unscaled => !usesUiScale;
		private readonly List<Rectangle> quads = new();
		internal bool HitSprite(Vector2 point) {
			if (!DrewPlaced || hasState || quads.Count == 0) return false;
			var p = Inverse(point);
			var pixel = new Point((int)MathF.Floor(p.X), (int)MathF.Floor(p.Y));
			for (int i = quads.Count - 1; i >= 0; i--) if (quads[i].Contains(pixel)) return true;
			return false;
		}
		internal bool hasState;
		private float scale;
		private Vector2 offset;

		internal LayerState(string owner, string name)
		{
			this.owner = owner;
			this.name = name;
			Id = owner + LayerKey + name;
			if (Id.Length > 128) Id = owner + LayerKey + Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(name)), 0, 12);
		}

		internal void Start(MobileInterfaceRegionLayout layout, InterfaceScaleType scaleType)
		{
			Seen = frame;
			PanelIds.Clear();
			hasState = false; quads.Clear();
			measured = Rectangle.Empty;
			Skipped = pointerMapped = false;
			usesUiScale = scaleType == InterfaceScaleType.UI;
			// Pin the input transform while dragging. A tooltip or a moving child can
			// change the measured bounds every draw and move the panel under the finger.
			bool continuous = layout != null && !native.IsEmpty && LastVisible == frame - 1;
			if (continuous && placed && scale == layout.Scale && MobileModPopupTouch.Captured && !MobileMenuSystem.DrawingEditorScene) return;
			placed = continuous;
			scale = placed ? layout.Scale : 1f;
			offset = placed ? Center(layout) - native.Center.ToVector2() * scale : Vector2.Zero;
		}

		private Vector2 Center(MobileInterfaceRegionLayout layout) {
			var screen = new Vector2(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
			var half = Vector2.Min(screen, native.Size() * layout.Scale) * .5f;
			return Vector2.Clamp(new Vector2(layout.CenterX, layout.CenterY) * screen, half, screen - half);
		}

		internal void MapPointer()
		{
			if (!placed || Skipped || pointerMapped) return;
			float pixels = usesUiScale ? Main.UIScale : 1f;
			if (pixels <= 0f) return;
			pointerMapped = true;
			mouseX = Main.mouseX; mouseY = Main.mouseY;
			lastMouseX = Main.lastMouseX; lastMouseY = Main.lastMouseY;
			Vector2 shift = offset / pixels;
			Main.mouseX = (int)MathF.Round((mouseX - shift.X) / scale);
			Main.mouseY = (int)MathF.Round((mouseY - shift.Y) / scale);
			Main.lastMouseX = (int)MathF.Round((lastMouseX - shift.X) / scale);
			Main.lastMouseY = (int)MathF.Round((lastMouseY - shift.Y) / scale);
			layerCoordinates = new(offset, scale, pixels);
		}

		internal void RestorePointer()
		{
			if (!pointerMapped) return;
			layerCoordinates.Dispose();
			layerCoordinates = default;
			Main.mouseX = mouseX; Main.mouseY = mouseY;
			Main.lastMouseX = lastMouseX; Main.lastMouseY = lastMouseY;
			pointerMapped = false;
		}

		internal void Skip() { Skipped = true; RestorePointer(); }
		internal void MarkAmbiguous() { Ambiguous = true; LastVisible = -1; Skip(); }

		internal void Submit(Span<VertexPositionColorTexture> vertices, Matrix transform, Rectangle screen)
		{
			// Only affine screen-space transforms of XY can be inverted for layout.
			float determinant = transform.M11 * transform.M22 - transform.M12 * transform.M21;
			if (!float.IsFinite(determinant) || Math.Abs(determinant) < .000001f || transform.M14 != 0f || transform.M24 != 0f
				|| transform.M34 != 0f || transform.M44 != 1f || transform.M31 != 0f || transform.M32 != 0f) { Skip(); return; }
			// Uniform scaling about a screen point remains uniform in the batch's XY space.
			Vector2 translation = offset + (scale - 1f) * new Vector2(transform.M41, transform.M42);
			Vector2 localOffset = new((translation.X * transform.M22 - translation.Y * transform.M21) / determinant,
				(translation.Y * transform.M11 - translation.X * transform.M12) / determinant);
			for (int i = 0; i < vertices.Length; i += 4) {
				if (vertices[i].Color == Color.Transparent) continue;
				Vector2 min = new(float.PositiveInfinity), max = new(float.NegativeInfinity);
				for (int j = i; j < i + 4; j++) {
					ref var position = ref vertices[j].Position;
					var point = Vector2.Transform(new Vector2(position.X, position.Y), transform);
					min = Vector2.Min(min, point); max = Vector2.Max(max, point);
					if (placed) { position.X = position.X * scale + localOffset.X; position.Y = position.Y * scale + localOffset.Y; }
				}
				min = Vector2.Max(min, Vector2.Zero);
				max = Vector2.Min(max, screen.Size());
				if (!(max.X > min.X && max.Y > min.Y)) continue;
				int left = (int)MathF.Floor(min.X), top = (int)MathF.Floor(min.Y);
				var bounds = new Rectangle(left, top, (int)MathF.Ceiling(max.X) - left, (int)MathF.Ceiling(max.Y) - top);
				if (placed && !hasState && quads.Count < 2048) quads.Add(bounds);
				measured = measured.IsEmpty ? bounds : Rectangle.Union(measured, bounds);
			}
		}

		internal void Finish()
		{
			LastVisible = -1;
			if (Skipped || Ambiguous || measured.IsEmpty || measured.Width >= PlayerInput.RealScreenWidth - 2 && measured.Height >= PlayerInput.RealScreenHeight - 2) return;
			foreach (var adapter in ExternalUiLayoutRegistry.Registered) {
				if (adapter.ModName == owner && adapter.DrawPreview == null && !PanelIds.Contains(adapter.Id) && !IsLayerAdapter(adapter.Id) && adapter.Visible && measured.Intersects(adapter.Bounds)) return;
			}
			native = measured;
			LastVisible = frame;
			if (!registered) registered = ExternalUiLayoutRegistry.RegisterProfile(Id, "ModUI", () => LastVisible == frame,
				Bounds, () => { }, canScale: true, displayName: name);
		}

		private Rectangle Bounds()
		{
			if (native.IsEmpty || ExternalUiLayoutRegistry.Layout(Id) is not { } layout) return native;
			Vector2 size = new(native.Width * layout.Scale, native.Height * layout.Scale);
			Vector2 corner = Center(layout) - size * .5f;
			return new Rectangle((int)MathF.Round(corner.X), (int)MathF.Round(corner.Y), Math.Max(1, (int)MathF.Round(size.X)), Math.Max(1, (int)MathF.Round(size.Y)));
		}
	}
}
