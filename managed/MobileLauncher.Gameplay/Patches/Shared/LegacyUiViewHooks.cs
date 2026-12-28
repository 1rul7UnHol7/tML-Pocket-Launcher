using System;
using System.Collections.Generic;
using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using MonoMod.RuntimeDetour;

namespace MobileJoystick;

public sealed partial class MobileExternalUiSystem
{
	private static readonly Dictionary<Type, bool> legacyHookTypes = new();
	private static readonly Dictionary<RuntimeMethodHandle, Hook> legacyMethods = new();
	private static bool inLegacyDraw, inLegacyInput;

	private static bool InstallLegacyViewHooks(Type type, Type baseView)
	{
		if (legacyHookTypes.TryGetValue(type, out bool available)) return available;
		try {
			HookViewMethod(type.GetMethod("Draw", Flags, null, [typeof(SpriteBatch)], null), draw: true);
			HookViewMethod(type.GetMethod("Update", Flags, null, Type.EmptyTypes, null), draw: false);
			// Root.Update dispatches this method recursively on each child independently of child.Update.
			HookViewMethod(baseView.GetMethod("HandleMouseInput", Flags, null, Type.EmptyTypes, null), draw: false);
			return legacyHookTypes[type] = true;
		} catch (Exception error) {
			MobileControlsSession.Logger.Warn($"Could not bind {type.FullName} UI transform", error);
			return legacyHookTypes[type] = false;
		}
	}

	private static void HookViewMethod(MethodInfo method, bool draw)
	{
		if (method == null || method.IsStatic || method.ReturnType != typeof(void)) throw new MissingMethodException("UIKit view method");
		if (legacyMethods.ContainsKey(method.MethodHandle)) return;
		Type receiver = method.DeclaringType;
		Type original = draw ? typeof(Action<,>).MakeGenericType(receiver, typeof(SpriteBatch)) : typeof(Action<>).MakeGenericType(receiver);
		Type handler = draw ? typeof(Action<,,>).MakeGenericType(original, receiver, typeof(SpriteBatch)) : typeof(Action<,>).MakeGenericType(original, receiver);
		var wrapper = typeof(MobileExternalUiSystem).GetMethod(draw ? nameof(DrawLegacyView) : nameof(InputLegacyView), Flags);
		legacyMethods.Add(method.MethodHandle, new Hook(method, wrapper.MakeGenericMethod(receiver).CreateDelegate(handler)));
	}

	private static bool TryLegacyTransform(object view, out LegacyUiTransform transform)
	{
		transform = LegacyUiTransform.Identity;
		heroPrefix?.Place(view);
		if (legacyByView.TryGetValue(view, out var panel)) return panel.TryTransform(out transform);
		if (IsHeroHotbar(view) && legacyHookTypes.TryGetValue(view.GetType(), out bool ready) && ready
			&& TryGetHeroBarScale(view, out Vector2 pivot, out float scale) && scale != 1f) {
			var mapping = ExternalUiTransform.Around(pivot, scale);
			transform = new(mapping.Scale, mapping.Offset);
			return true;
		}
		return false;
	}

	private static void DrawLegacyView<T>(Action<T, SpriteBatch> next, T view, SpriteBatch batch) where T : class
	{
		if (inLegacyDraw || drawingUiLayer == null || !TryLegacyTransform(view, out var transform)) { next(view, batch); return; }
		inLegacyDraw = true;
		try {
			using var draw = transform.BeginDraw(batch);
			using var pointer = transform.MapPointer();
			next(view, batch);
		} finally { inLegacyDraw = false; }
	}

	private static void InputLegacyView<T>(Action<T> next, T view) where T : class
	{
		if (inLegacyInput || inLegacyDraw || !TryLegacyTransform(view, out var transform)) { next(view); return; }
		inLegacyInput = true;
		try {
			using var pointer = transform.MapPointer();
			next(view);
		} finally { inLegacyInput = false; }
	}

	private static void UnloadLegacyViewHooks()
	{
		foreach (var hook in legacyMethods.Values) hook.Dispose();
		legacyMethods.Clear(); legacyHookTypes.Clear();
		LegacyUiTransform.Unload();
	}
}
