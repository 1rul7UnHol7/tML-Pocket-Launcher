using System;
using System.Collections.Generic;
using System.Reflection;
using System.Runtime.CompilerServices;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria.GameContent.UI.Elements;
using Terraria.UI;

namespace MobileJoystick;

// Keep the actual tree in layout coordinates so Terraria's normal input dispatch,
// clipping and scroll handling continue to operate on its calculated dimensions.
internal sealed class ExternalUiElementScale
{
	// UIImageButton draws the base texture at its native size. Mods such as
	// Boss Checklist then draw color and border layers into the resized bounds.
	// Scale only the base draw, leaving the override and hit box in layout units.
	private static readonly ConditionalWeakTable<UIImageButton, Style> scaledImages = new();

	internal static void DrawImageButton(On_UIImageButton.orig_DrawSelf orig, UIImageButton button, SpriteBatch batch)
	{
		if (!scaledImages.TryGetValue(button, out var style)) { orig(button, batch); return; }
		var saved = MobileItemDrawing.Transform(batch);
		var transform = ImageTransform(button.GetDimensions().Position(), style.ImageFactor) * saved;
		MobileItemDrawing.RestartWithTransform(batch, transform);
		try { orig(button, batch); }
		finally { MobileItemDrawing.RestartWithTransform(batch, saved); }
	}

	internal static Matrix ImageTransform(Vector2 origin, float factor)
		=> Matrix.CreateScale(factor, factor, 1f) * Matrix.CreateTranslation(origin.X * (1 - factor), origin.Y * (1 - factor), 0f);

	private struct Metric
	{
		private float native, applied;
		private bool known;

		internal bool Set(ref float value, float factor)
		{
			// Mods can replace styles while a window is open. Adopt the new value
			// as the baseline, including when restoring a detached child.
			if (!known || value != applied) native = value;
			known = true;
			applied = native == float.MaxValue ? native : native * factor;
			if (value == applied) return false;
			value = applied;
			return true;
		}
	}

	private struct Dimension
	{
		private Metric pixels, percent;
		internal bool Set(ref StyleDimension value, float factor, bool scalePercent = false)
		{
			float px = value.Pixels, pct = value.Percent;
			bool changed = pixels.Set(ref px, factor);
			if (scalePercent) changed |= percent.Set(ref pct, factor);
			if (changed) value.Set(px, pct);
			return changed;
		}
	}

	private sealed class Style
	{
		private Dimension left, top, width, height, minWidth, minHeight, maxWidth, maxHeight;
		private Metric padLeft, padTop, padRight, padBottom, marginLeft, marginTop, marginRight, marginBottom, image, text;
		private readonly FieldInfo imageScale, textScale;
		internal int Seen;
		internal bool IsRoot;
		internal float ImageFactor = 1f;

		private static readonly FieldInfo nativeTextScale = typeof(UIText).GetField("_textScale", BindingFlags.Instance | BindingFlags.NonPublic);

		internal Style(UIElement element)
		{
			imageScale = FloatField(element, "ImageScale");
			textScale = element is UIText ? nativeTextScale : FloatField(element, "TextScale");
		}

		private static FieldInfo FloatField(UIElement element, string name)
		{
			var field = element.GetType().GetField(name, BindingFlags.Public | BindingFlags.Instance);
			return field?.FieldType == typeof(float) && !field.IsInitOnly ? field : null;
		}

		private static bool SetField(FieldInfo field, UIElement element, ref Metric metric, float factor)
		{
			if (field == null) return false;
			float value = (float)field.GetValue(element);
			if (!metric.Set(ref value, factor)) return false;
			field.SetValue(element, value);
			return true;
		}

		internal bool Apply(UIElement e, float factor)
		{
			bool changed = false;
			if (e is UIImageButton button && factor != ImageFactor) {
				ImageFactor = factor;
				if (factor == 1f) scaledImages.Remove(button);
				else scaledImages.AddOrUpdate(button, this);
			}
			if (!IsRoot) {
				changed |= left.Set(ref e.Left, factor);
				changed |= top.Set(ref e.Top, factor);
			}
			// Descendants already inherit the resized parent for percentages.
			changed |= width.Set(ref e.Width, factor, IsRoot);
			changed |= height.Set(ref e.Height, factor, IsRoot);
			if (e is not UIText label || label.IsWrapped) changed |= minWidth.Set(ref e.MinWidth, factor, IsRoot);
			if (e is not UIText) changed |= minHeight.Set(ref e.MinHeight, factor, IsRoot);
			changed |= maxWidth.Set(ref e.MaxWidth, factor, IsRoot);
			changed |= maxHeight.Set(ref e.MaxHeight, factor, IsRoot);
			changed |= padLeft.Set(ref e.PaddingLeft, factor);
			changed |= padRight.Set(ref e.PaddingRight, factor);
			changed |= padTop.Set(ref e.PaddingTop, factor);
			changed |= padBottom.Set(ref e.PaddingBottom, factor);
			changed |= marginLeft.Set(ref e.MarginLeft, factor);
			changed |= marginRight.Set(ref e.MarginRight, factor);
			changed |= marginTop.Set(ref e.MarginTop, factor);
			changed |= marginBottom.Set(ref e.MarginBottom, factor);
			changed |= SetField(imageScale, e, ref image, factor);
			changed |= SetField(textScale, e, ref text, factor);
			return changed;
		}
	}

	private readonly Dictionary<UIElement, Style> styles = new();
	private readonly List<UIElement> removed = new();
	private UIElement root;
	private int generation, visited;

	internal void Set(UIElement element, float scale)
	{
		if (element != root || scale == 1f) Restore();
		if (scale == 1f || element == null) return;
		root = element;
		generation++;
		visited = 0;
		bool changed = Visit(element, scale);
		if (visited != styles.Count) {
			foreach (var pair in styles) if (pair.Value.Seen != generation) removed.Add(pair.Key);
			foreach (var child in removed) {
				bool restored = styles[child].Apply(child, 1f);
				styles.Remove(child);
				if (restored && child.Parent != null) child.Recalculate();
			}
			removed.Clear();
		}
		if (changed) root.Recalculate();
	}

	private bool Visit(UIElement element, float scale)
	{
		if (!styles.TryGetValue(element, out var style)) styles.Add(element, style = new Style(element));
		style.IsRoot = element == root;
		style.Seen = generation;
		visited++;
		bool changed = style.Apply(element, scale);
		foreach (var child in element.Children) changed |= Visit(child, scale);
		return changed;
	}

	internal void Restore()
	{
		if (root == null) return;
		foreach (var pair in styles) pair.Value.Apply(pair.Key, 1f);
		root.Recalculate();
		styles.Clear();
		root = null;
	}
}
