using System;
using System.Collections.Generic;
using System.Runtime.CompilerServices;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input.Touch;
using Terraria;
using Terraria.Audio;
using Terraria.GameContent;
using Terraria.GameContent.UI.Minimap;
using Terraria.ID;

namespace MobileJoystick;

public partial class MobileMinimapSystem
{
	// ImportedMobileUi skips the three separate hover textures. The frame still
	// contains the glyphs and vanilla's actions do not need the missing assets.
	[UnsafeAccessor(UnsafeAccessorKind.Method, Name = "ResetZoom")]
	private static extern void ResetZoom(MinimapFrame frame);
	[UnsafeAccessor(UnsafeAccessorKind.Method, Name = "ZoomOutButton")]
	private static extern void ZoomOut(MinimapFrame frame);
	[UnsafeAccessor(UnsafeAccessorKind.Method, Name = "ZoomInButton")]
	private static extern void ZoomIn(MinimapFrame frame);

	private enum MapKey { None, Reset, Minus, Plus }
	private readonly record struct KeyCenters(Vector2 Reset, Vector2 Minus, Vector2 Plus)
	{
		// MinimapFrameManager offsets plus half the hover texture dimensions
		// from pe_texture_layout. Some themes reverse the order or wrap a corner.
		internal static KeyCenters ForTheme(string theme) => theme switch {
			"Golden" => new(new(147, 256), new(127, 256), new(107, 256)),
			"Remix" => new(new(211, 245), new(185, 245), new(159, 245)),
			"Sticks" => new(new(159, 245), new(185, 245), new(211, 245)),
			"StoneGold" => new(new(233, 258), new(257, 230), new(257, 202)),
			"TwigLeaf" => new(new(216, 253), new(194, 253), new(172, 253)),
			"Leaf" => new(new(225, 256), new(201, 258), new(178, 257)),
			"Retro" => new(new(159, 245), new(185, 245), new(211, 245)),
			"Valkyrie" => new(new(160, 246), new(186, 246), new(212, 245)),
			_ => new(new(159, 249), new(185, 249), new(211, 249))
		};

		internal MapKey Hit(Vector2 point)
		{
			// Slightly enlarge the native 22-unit targets for touch, resolving
			// overlaps by distance rather than always favouring the same key.
			float best = float.MaxValue;
			MapKey result = MapKey.None;
			void Check(MapKey key, Vector2 center) {
				Vector2 delta = point - center;
				if (Math.Abs(delta.X) > 15 || Math.Abs(delta.Y) > 16 || delta.LengthSquared() >= best) return;
				best = delta.LengthSquared();
				result = key;
			}
			Check(MapKey.Reset, Reset);
			Check(MapKey.Minus, Minus);
			Check(MapKey.Plus, Plus);
			return result;
		}
	}

	private MinimapFrame drawnFrame;
	private KeyCenters keyCenters;
	private Vector2 buttonOrigin;
	private float buttonScale;
	private ulong buttonDrawTick;
	private int buttonFinger = int.MinValue;
	private MapKey heldKey;

	private void DrawButtonFeedback(MinimapFrame frame, SpriteBatch batch, bool native)
	{
		drawnFrame = frame;
		buttonDrawTick = Main.GameUpdateCount;
		buttonOrigin = frameBounds.Location.ToVector2();
		var texture = FrameTexture(frame).Value;
		var centers = KeyCenters.ForTheme(frame.ConfigKey);
		// The compact frame reverses the importer's nine-slice conversion.
		// A raw 272x180 texture is already in mobile coordinates.
		if (!native || texture.Width == FrameWidth && texture.Height == FrameHeight) {
			Point sourceSize = frame.ConfigKey switch {
				"Default" => new(256, 264), "Golden" => new(252, 268), "Leaf" => new(270, 270),
				"StoneGold" => new(270, 272), "TwigLeaf" => new(272, 270), _ => new(252, 256)
			};
			Vector2 Project(Vector2 p) {
				var edges = ProjectEdges(new Rectangle((int)p.X, (int)p.Y, 0, 0),
					sourceSize.X, sourceSize.Y, importedOpening, mobileOpening, true);
				return new(edges.X, edges.Y);
			}
			centers = new(Project(centers.Reset), Project(centers.Minus), Project(centers.Plus));
		}
		keyCenters = centers;
		if (heldKey == MapKey.None) return;
		var center = buttonOrigin + (heldKey == MapKey.Reset ? centers.Reset : heldKey == MapKey.Minus ? centers.Minus : centers.Plus);
		batch.Draw(TextureAssets.MagicPixel.Value, new Rectangle((int)center.X - 8, (int)center.Y - 8, 16, 16), Color.White * .28f);
	}

	private MapKey KeyAt(Vector2 position)
	{
		if (drawnFrame == null || buttonScale <= 0 || Main.GameUpdateCount - buttonDrawTick > 3
			|| !UseMobileMap || !Main.mapEnabled || Main.hideUI || !Main.hasFocus || MobileChatSystem.IsOpen
			|| MobileMenuSystem.EditingInterfaceLayout || MobileMenuSystem.EditingCustomControls
			|| MobileInventorySystem.Active && !MobileInventorySystem.MinimapVisible) return MapKey.None;
		return keyCenters.Hit(position / buttonScale - buttonOrigin);
	}

	internal static bool HitsButton(Vector2 point) => MobileControlsSession.Get<MobileMinimapSystem>().KeyAt(point) != MapKey.None;

	internal void ResetButtonTouch()
	{
		buttonFinger = int.MinValue;
		heldKey = MapKey.None;
	}

	internal bool ReadButtonTouches(List<MobileTouchContact> contacts)
	{
		bool consumed = false;
		if (buttonFinger != int.MinValue && !contacts.Exists(c => c.Id == buttonFinger)) ResetButtonTouch();
		for (int i = 0; i < contacts.Count; ++i) {
			var contact = contacts[i];
			bool pressed = contact.State == TouchLocationState.Pressed;
			if (pressed && buttonFinger == int.MinValue) {
				var key = KeyAt(contact.Position);
				if (key == MapKey.None || MobileJoystickInput.ButtonOwnsContact(contact.Id)
					|| MobileInventorySystem.OwnsContact(contact.Id) || MobileInventorySystem.BlocksControl(contact.Position)
					|| MobileNpcDialogSystem.ContainsPoint(contact.Position) || MobileExternalUiSystem.BlocksInventory(contact.Position)
					|| MobileChatSystem.BlocksControl(contact.Position) || MobileNativeInventorySlots.Contains(contact.Position)
					|| MobileInventorySystem.HotbarDetailsContains(contact.Position) || MobileNpcDialogSystem.OwnsContact(contact.Id)) continue;
				buttonFinger = contact.Id;
				heldKey = key;
				SoundEngine.PlaySound(SoundID.MenuTick);
			}
			if (contact.Id != buttonFinger) continue;
			// Reserve this finger until release even when it slides off the glyph.
			contacts.RemoveAt(i--);
			consumed = true;
			if (contact.IsReleased) { ResetButtonTouch(); continue; }
			if (KeyAt(contact.Position) != heldKey) heldKey = MapKey.None;
			switch (heldKey) {
				case MapKey.Reset when pressed: ResetZoom(drawnFrame); break;
				case MapKey.Minus: ZoomOut(drawnFrame); break;
				case MapKey.Plus: ZoomIn(drawnFrame); break;
			}
		}
		return consumed;
	}
}
