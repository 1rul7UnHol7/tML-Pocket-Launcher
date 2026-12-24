using System;
using System.Collections.Generic;
using System.Diagnostics;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input.Touch;
using Terraria;
using Terraria.GameInput;

namespace MobileJoystick;

internal static partial class MobileJoystickInput
{
	internal const int MapLongPressMilliseconds = 360;
	private const float MapClickSlopSquared = 12 * 12;
	private static int mapContact = int.MinValue;
	private static Vector2 mapLastPosition, mapStartPosition;
	private static long mapPressStarted;
	private static bool mapPressCanClick;
	private static bool mapGestureWasOpen;
	private static (int, int, int, int, int, int) mapGestureDimensions;
	private static float mapPinchDistance;
	private static Vector2 mapPinchCenter;
	private static int mapPinchFirst = int.MinValue, mapPinchSecond = int.MinValue;
	private static int screenPinchFirst = int.MinValue, screenPinchSecond = int.MinValue;
	private static float screenPinchDistance;
	// Input updates can produce several presses before DrawMap runs, or none between draws.
	private static readonly Queue<Vector2> pendingMapTaps = new();
	private static Vector2? pendingMapRightClick;

	internal static void QueueMapPress(Vector2 position, bool longPress)
	{
		if (longPress) pendingMapRightClick = position;
		else pendingMapTaps.Enqueue(position);
	}

	internal static Vector2? ConsumeMapTap() => pendingMapTaps.TryDequeue(out var tap) ? tap : null;

	// The touch adapter takes this once per mouse input update, before Terraria resolves Mouse2.
	internal static Vector2? ConsumeMapRightClick()
	{
		Vector2? position = pendingMapRightClick;
		pendingMapRightClick = null;
		return Main.hasFocus && MobileMinimapSystem.UseMobileFullscreen && !MobileChatSystem.IsOpen
			&& !MobileMenuSystem.IsPauseMenuOpen ? position : null;
	}

	internal static MobileControlLayout CreateMapLayout(MobileJoystickConfig config)
	{
		int width = PlayerInput.RealScreenWidth, height = PlayerInput.RealScreenHeight;
		float scale = MobileJoystickLayout.GetHudScale(width, height);
		var buttons = new MobileControlButton[3];
		for (int i = 0; i < 3; i++) {
			Rectangle r = MobileJoystickLayout.GetToolbarButton(config, i, width, height);
			buttons[i] = new(i == 0 ? MobileControlAction.Chat : i == 1 ? MobileControlAction.MapStyle : MobileControlAction.Map,
				i == 0 ? "Chat" : i == 1 ? "MapStyle" : "Map", MobileHotbarLayout.ButtonCenter(r), r.Width * .5f);
		}
		return new(Vector2.Zero, 0, Vector2.Zero, 0, buttons, scale);
	}

	private static void ResetMapInteraction()
	{
		ResetFullscreenMapGesture();
		ResetScreenPinch();
	}

	private static void ResetScreenPinch()
	{
		screenPinchFirst = screenPinchSecond = int.MinValue;
		screenPinchDistance = 0;
	}

	private static bool UpdateScreenPinch(MobileJoystickConfig config)
	{
		IReadOnlyList<MobileTouchContact> touches = MobileTrackpad.Enabled ? MobileTrackpad.PinchContacts : Contacts;
		bool enabled = config?.EnablePinchZoom == true && !Main.mapFullscreen && !Main.playerInventory
			&& !MobileChatSystem.IsOpen && Main.LocalPlayer.talkNPC < 0;
		if (screenPinchFirst != int.MinValue) {
			MobileTouchContact? first = null, second = null;
			foreach (MobileTouchContact contact in touches) {
				if (contact.Id == screenPinchFirst && !contact.IsReleased) first = contact;
				if (contact.Id == screenPinchSecond && !contact.IsReleased) second = contact;
			}
			bool hasActiveFinger = first.HasValue || second.HasValue;
			if (enabled && first.HasValue && second.HasValue) {
				float distance = Vector2.Distance(first.Value.Position, second.Value.Position);
				if (screenPinchDistance > 1f && distance > 1f)
					Main.GameZoomTarget = MathHelper.Clamp(Main.GameZoomTarget * distance / screenPinchDistance, 1f, 2f);
				screenPinchDistance = distance;
			}
			else screenPinchDistance = 0f;
			bool consumed = Contacts.RemoveAll(contact => contact.Id == screenPinchFirst || contact.Id == screenPinchSecond) > 0;
			if (!hasActiveFinger) ResetScreenPinch();
			return consumed;
		}
		if (!enabled || touches.Count < 2) return false;
		MobileTouchContact? firstContact = null, secondContact = null;
		MobileHotbarLayout hotbar = MobileJoystickLayout.CreateHotbarLayout(config);
		Rectangle minimap = MobileMinimapSystem.TouchBounds();
		foreach (MobileTouchContact contact in touches) {
			Point point = contact.Position.ToPoint();
			if (contact.Id < 0 || contact.IsReleased || ButtonOwnsContact(contact.Id) || IsRadialContact(contact.Id) || minimap.Contains(point)
				|| MobileInventorySystem.OwnsContact(contact.Id) || MobileInventorySystem.BlocksControl(contact.Position)
				|| MobileExternalUiSystem.BlocksInventory(contact.Position) || contact.Id == joystickFingerId
				|| contact.Id == attackFingerId || TouchesAnyControl(contact)) continue;
			if (HotbarVisible && HitsHotbarSlot(hotbar, point)) continue;
			if (!firstContact.HasValue) firstContact = contact;
			else { secondContact = contact; break; }
		}
		if (!firstContact.HasValue || !secondContact.HasValue) return false;
		screenPinchFirst = firstContact.Value.Id;
		screenPinchSecond = secondContact.Value.Id;
		screenPinchDistance = Vector2.Distance(firstContact.Value.Position, secondContact.Value.Position);
		Contacts.RemoveAll(contact => contact.Id == screenPinchFirst || contact.Id == screenPinchSecond);
		return true;
	}

	private static void ResetFullscreenMapGesture()
	{
		mapContact = int.MinValue;
		mapGestureWasOpen = false;
		pendingMapTaps.Clear();
		pendingMapRightClick = null;
		MobileTrackpad.CancelMapPress();
		mapPinchDistance = 0; mapPinchFirst = mapPinchSecond = int.MinValue;
	}
	private static void UpdateHeldZoom()
	{
		// Recover from broken zoom-mod configs (e.g. BetterZoom [0 - 0]) that clamp zoom to 0%.
		if (!float.IsFinite(Main.GameZoomTarget) || Main.GameZoomTarget < 0.1f)
			Main.GameZoomTarget = 1f;
		if (Main.mapFullscreen) return;
		int direction = (IsActionDown(MobileControlAction.ZoomIn) ? 1 : 0) - (IsActionDown(MobileControlAction.ZoomOut) ? 1 : 0);
		// Let Terraria and zoom mods apply their own speed and bounds.
		PlayerInput.Triggers.Current.ViewZoomIn |= direction > 0;
		PlayerInput.Triggers.Current.ViewZoomOut |= direction < 0;
	}

	private static void UpdateFullscreenMapGesture(long timestamp)
	{
		if (!Main.mapFullscreen || !Main.hasFocus || MobileChatSystem.IsOpen) { ResetFullscreenMapGesture(); return; }
		var dimensions = (TouchPanel.DisplayWidth, TouchPanel.DisplayHeight,
			PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight, Main.screenWidth, Main.screenHeight);
		// Do not compare drag or pinch samples taken in different coordinate spaces.
		if (!mapGestureWasOpen || dimensions != mapGestureDimensions) {
			ResetFullscreenMapGesture();
			mapGestureWasOpen = true;
			mapGestureDimensions = dimensions;
			return;
		}
		MobileTouchContact? first = null, second = null;
		// Include fingers claimed by UI handlers before this pass when checking for a second touch.
		int activeContacts = currentTouchFingerIds.Count + (mouseWasDown ? 1 : 0);
		IReadOnlyList<MobileTouchContact> touches = MobileTrackpad.Enabled ? MobileTrackpad.PinchContacts : Contacts;
		foreach (var contact in touches) {
			if (contact.IsReleased) continue;
			if (ButtonOwnsContact(contact.Id) || TouchesMapButton(contact.Position)) continue;
			if (!first.HasValue) first = contact;
			else { second = contact; break; }
		}
		if (first.HasValue && second.HasValue) {
			float distance = Vector2.Distance(first.Value.Position, second.Value.Position);
			Vector2 center = (first.Value.Position + second.Value.Position) * .5f;
			if (mapPinchDistance > 1 && distance > 1 && first.Value.Id == mapPinchFirst && second.Value.Id == mapPinchSecond) {
				float before = Main.mapFullscreenScale;
				float minimum = Main.screenWidth / (float)Math.Max(1, Main.maxTilesX) * .599f;
				Main.mapFullscreenScale = MathHelper.Clamp(before * distance / mapPinchDistance, minimum, 31.18f);
				Vector2 middle = new(Main.screenWidth * .5f, Main.screenHeight * .5f);
				Main.mapFullscreenPos += (mapPinchCenter - middle) / before - (center - middle) / Main.mapFullscreenScale;
			}
			mapPinchDistance = distance; mapPinchCenter = center;
			mapPinchFirst = first.Value.Id; mapPinchSecond = second.Value.Id;
			mapContact = int.MinValue; HasAnyControlTouch = true;
			return;
		}
		mapPinchDistance = 0; mapPinchFirst = mapPinchSecond = int.MinValue;
		if (MobileTrackpad.Enabled) {
			mapContact = int.MinValue;
			return;
		}
		// Finish the tracked contact first. Its release and the next press can share a sample.
		if (mapContact != int.MinValue) {
			int previousContact = mapContact;
			mapContact = int.MinValue;
			foreach (var contact in Contacts) {
				if (contact.Id != previousContact || contact.State == TouchLocationState.Invalid) continue;
				mapPressCanClick &= activeContacts <= 1 && !TouchesMapButton(contact.Position)
					&& Vector2.DistanceSquared(contact.Position, mapStartPosition) < MapClickSlopSquared;
				bool longPress = Stopwatch.GetElapsedTime(mapPressStarted, timestamp).TotalMilliseconds >= MapLongPressMilliseconds;
				if (mapPressCanClick && (longPress || contact.IsReleased)) {
					QueueMapPress(contact.Position, longPress);
					mapPressCanClick = false;
				}
				HasAnyControlTouch = true;
				if (contact.IsReleased) break;
				mapContact = previousContact;
				Main.mapFullscreenPos -= (contact.Position - mapLastPosition) / Math.Max(.001f, Main.mapFullscreenScale);
				mapLastPosition = contact.Position;
				return;
			}
		}
		if (activeContacts != 1) return;
		foreach (var contact in Contacts) {
			if (contact.State != TouchLocationState.Pressed || TouchesMapButton(contact.Position)) continue;
			mapContact = contact.Id;
			mapLastPosition = mapStartPosition = contact.Position;
			mapPressStarted = timestamp;
			mapPressCanClick = true;
			HasAnyControlTouch = true;
			break;
		}
	}

	internal static bool CanPressMapFromTrackpad(Vector2 touchPosition)
		=> mapGestureWasOpen && Main.mapFullscreen && !MobileChatSystem.IsOpen
			&& !TouchesMapButton(ScaleTouchPosition(touchPosition)) && !TouchesMapButton(MobileTrackpad.ScreenPosition);

	private static bool TouchesMapButton(Vector2 position)
	{
		foreach (var button in Layout.Buttons) if (button.Contains(position)) return true;
		return false;
	}
}
