using System;
using System.Collections.Generic;
using System.Linq;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.GameInput;
using Terraria.UI;

namespace MobileJoystick;

internal sealed class ExternalUiLayoutAdapter
{
	internal string Id { get; }
	private readonly string nameKey;
	internal string ModName { get; }
	internal bool UsesProfile { get; }
	internal Func<UIElement> NativeElement { get; set; }
	internal Action<Microsoft.Xna.Framework.Graphics.SpriteBatch, Rectangle> DrawPreview { get; set; }
	private readonly string displayName;
	internal string Name => displayName ?? MobileSettingsCatalog.Text(nameKey);
	internal Func<bool> IsVisible { get; }
	internal Func<Rectangle> GetBounds { get; }
	internal Action<Vector2> SetCenter { get; }
	internal Func<float> GetScale { get; private set; }
	internal Action<float> SetScale { get; private set; }
	internal Action Save { get; private set; }
	internal Action<bool> SetEditing { get; }
	private readonly Action reset;
	internal Vector2 DefaultCenter { get; set; }
	internal float DefaultScale { get; set; }
	internal bool CanScale => GetScale != null && SetScale != null;

	internal ExternalUiLayoutAdapter(string id, string nameKey, Func<bool> isVisible, Func<Rectangle> getBounds,
		Action<Vector2> setCenter, Func<float> getScale, Action<float> setScale, Action save, Action<bool> setEditing, Action reset,
		bool usesProfile, string displayName)
	{
		ModName = id.Split('.')[0];
		UsesProfile = usesProfile;
		this.displayName = displayName;
		Id = id; this.nameKey = nameKey; IsVisible = isVisible; GetBounds = getBounds;
		SetCenter = setCenter; GetScale = getScale; SetScale = setScale; Save = save; SetEditing = setEditing;
		this.reset = reset;
		DefaultCenter = Bounds.Center.ToVector2();
		DefaultScale = Scale;
	}

	internal Rectangle Bounds
	{
		get { try { return GetBounds(); } catch { return Rectangle.Empty; } }
	}

	internal bool Visible
	{
		get { try { return IsVisible() && !Bounds.IsEmpty; } catch { return false; } }
	}

	internal float Scale
	{
		get {
			if (!CanScale) return 1f;
			try { return Math.Clamp(GetScale(), .5f, 2f); } catch { return 1f; }
		}
	}

	internal void Move(Vector2 center, bool clampToScreen = true)
	{
		Rectangle bounds = Bounds;
		if (bounds.IsEmpty) return;
		Vector2 screen = new(Math.Max(1, PlayerInput.RealScreenWidth), Math.Max(1, PlayerInput.RealScreenHeight));
		Vector2 clamped = clampToScreen ? ExternalUiTransform.ClampCenter(center, bounds.Size(), screen) : center;
		try { SetCenter(clamped); } catch { }
	}

	internal void Resize(float scale)
	{
		if (CanScale) { try { SetScale(Math.Clamp(scale, .5f, 2f)); } catch { } }
	}

	// Some mods own position and size in their own config but have no zoom setting.
	// Save their native dimensions, then reapply the launcher's profile zoom.
	private ExternalUiElementScale nativeSizing;
	internal void BindScalableNativeElement(Func<UIElement> element)
	{
		NativeElement = element;
		nativeSizing = new();
		GetScale = () => ExternalUiLayoutRegistry.Layout(Id)?.Scale ?? 1f;
		SetScale = scale => {
			var draft = MobileMenuSystem.InterfaceLayoutDraft;
			if (draft == null) return;
			if (scale == 1f) draft.ExternalElements?.Remove(Id);
			else (draft.ExternalElements ??= new(StringComparer.Ordinal))[Id] = new MobileInterfaceRegionLayout { CenterX = .5f, CenterY = .5f, Scale = scale };
			MobileExternalUiSystem.InvalidateSavedLayoutOwners();
			ApplyNativeScale();
		};
		var saveNative = Save;
		Save = () => {
			nativeSizing.Restore();
			try { saveNative(); }
			finally { ApplyNativeScale(); }
		};
	}

	internal void ApplyNativeScale()
	{
		if (nativeSizing == null) return;
		var element = NativeElement();
		if (element?.Parent == null || MobileJoystickConfig.Instance?.EnableMobileControls != true
			|| MobileJoystickInput.UseNativeInterface) nativeSizing.Restore();
		else nativeSizing.Set(element, Scale);
	}

	internal void ClearNativeScale() => nativeSizing?.Restore();

	internal void RestoreDefault()
	{
		if (reset != null) { if (nativeSizing != null) Resize(1f); reset(); return; }
		Move(DefaultCenter);
		Resize(DefaultScale);
	}

	internal void CaptureDefault()
	{
		DefaultCenter = Bounds.Center.ToVector2();
		DefaultScale = Scale;
	}
}

internal static class ExternalUiLayoutRegistry
{
	private static readonly Dictionary<string, ExternalUiLayoutAdapter> adapters = new(StringComparer.OrdinalIgnoreCase);
	internal static IReadOnlyList<ExternalUiLayoutAdapter> Adapters => adapters.Values.OrderBy(adapter => adapter.Name, StringComparer.CurrentCultureIgnoreCase).ToArray();
	internal static IEnumerable<ExternalUiLayoutAdapter> Registered => adapters.Values;

	internal static bool Register(string id, string nameKey, Func<bool> isVisible, Func<Rectangle> getBounds,
		Action<Vector2> setCenter, Func<float> getScale, Action<float> setScale, Action save, Action<bool> setEditing, Action reset = null,
		bool usesProfile = false, string displayName = null)
	{
		if (string.IsNullOrWhiteSpace(id) || id.Length > 1024 || string.IsNullOrWhiteSpace(nameKey) || nameKey.Length > 128
			|| isVisible == null || getBounds == null || setCenter == null || save == null
			|| (getScale == null) != (setScale == null) || adapters.ContainsKey(id)) return false;
		var adapter = new ExternalUiLayoutAdapter(id, nameKey, isVisible, getBounds, setCenter, getScale, setScale, save, setEditing, reset, usesProfile, displayName);
		adapters.Add(id, adapter);
		return true;
	}

	internal static MobileInterfaceRegionLayout Layout(string id)
	{
		var profile = MobileMenuSystem.InterfaceLayoutDraft ?? MobileJoystickConfig.Instance?.InterfaceLayout;
		return profile?.ExternalElements?.TryGetValue(id, out var layout) == true ? layout : null;
	}

	internal static bool RegisterProfile(string id, string nameKey, Func<bool> visible, Func<Rectangle> bounds,
		Action apply, bool canScale, string displayName = null)
	{
		void Place(Vector2 center, float scale) {
			var draft = MobileMenuSystem.InterfaceLayoutDraft;
			if (draft == null || PlayerInput.RealScreenWidth <= 0 || PlayerInput.RealScreenHeight <= 0) return;
			(draft.ExternalElements ??= new(StringComparer.Ordinal))[id] = new MobileInterfaceRegionLayout {
				CenterX = Math.Clamp(center.X / PlayerInput.RealScreenWidth, 0f, 1f),
				CenterY = Math.Clamp(center.Y / PlayerInput.RealScreenHeight, 0f, 1f), Scale = scale
			};
			MobileExternalUiSystem.InvalidateSavedLayoutOwners();
			apply();
		}
		void Reset() {
			MobileMenuSystem.InterfaceLayoutDraft?.ExternalElements?.Remove(id);
			MobileExternalUiSystem.InvalidateSavedLayoutOwners();
			apply();
		}
		return Register(id, nameKey, visible, bounds, center => Place(center, Layout(id)?.Scale ?? 1f),
			canScale ? () => Layout(id)?.Scale ?? 1f : null, canScale ? scale => {
				var current = Layout(id);
				var box = bounds();
				// Keep the fractional anchor throughout the slider gesture. A rounded
				// bounding rectangle can grow by a pixel at either edge on every draw.
				Place(current != null ? new Vector2(current.CenterX * PlayerInput.RealScreenWidth, current.CenterY * PlayerInput.RealScreenHeight)
					: box.Location.ToVector2() + box.Size() * .5f, scale);
			} : null,
			() => { }, null, Reset, usesProfile: true, displayName: displayName);
	}

	internal static ExternalUiLayoutAdapter Find(string id)
		=> id != null && adapters.TryGetValue(id, out ExternalUiLayoutAdapter adapter) ? adapter : null;

	internal static void SetEditing(bool editing)
	{
		foreach (ExternalUiLayoutAdapter adapter in adapters.Values) {
			try { adapter.SetEditing?.Invoke(editing); } catch { }
		}
	}

	internal static void ApplyNativeScales()
	{
		foreach (var adapter in adapters.Values) adapter.ApplyNativeScale();
	}

	internal static void Remove(string id)
	{
		if (adapters.Remove(id, out var adapter)) adapter.ClearNativeScale();
	}
	internal static void Clear()
	{
		foreach (var adapter in adapters.Values) adapter.ClearNativeScale();
		adapters.Clear();
	}
}
