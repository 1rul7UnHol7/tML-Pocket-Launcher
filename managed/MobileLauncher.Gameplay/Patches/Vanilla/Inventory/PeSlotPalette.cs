using System.Collections.Generic;
using System.IO;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.UI;

namespace MobileJoystick;

internal enum PeSlotFace { Chest, ChestTab, Dye, Vanity, Green, EquipmentSelected, RecipeSelected, BagSplit, ChestSplit }

// The imported 3251BC48 face and the other flat slots share the same two-color mask.
// Use the local import so existing installations need no atlas conversion or GPU readback.
internal static class PeSlotPalette
{
	private static readonly Dictionary<PeSlotFace, Texture2D> cache = new();

	internal static Texture2D ForSlot(int context, string material) => context switch {
		ItemSlot.Context.ChestItem or ItemSlot.Context.BankItem or ItemSlot.Context.VoidItem => Get(PeSlotFace.Chest),
		ItemSlot.Context.EquipArmorVanity or ItemSlot.Context.EquipAccessoryVanity => Get(PeSlotFace.Vanity),
		ItemSlot.Context.EquipDye or ItemSlot.Context.EquipMiscDye => Get(PeSlotFace.Dye),
		_ when material == "SlotGreen" => Get(PeSlotFace.Green),
		_ => null
	};

	internal static (Color Face, Color Border) Colors(PeSlotFace id) => id switch {
		PeSlotFace.Chest => (new Color(104, 52, 52), new Color(37, 24, 19)),
		PeSlotFace.ChestTab => (new Color(141, 57, 57), new Color(50, 29, 21)),
		PeSlotFace.Dye => (new Color(45, 85, 105), new Color(19, 30, 39)),
		PeSlotFace.Vanity => (new Color(46, 106, 98), new Color(19, 35, 37)),
		PeSlotFace.Green => (new Color(50, 106, 46), new Color(19, 37, 22)),
		PeSlotFace.EquipmentSelected => (new Color(82, 142, 60), new Color(20, 38, 19)),
		PeSlotFace.RecipeSelected => (new Color(83, 68, 173), new Color(26, 20, 60)),
		PeSlotFace.BagSplit => (Color.FromNonPremultiplied(45, 48, 74, 219), Color.FromNonPremultiplied(18, 21, 48, 231)),
		_ => (Color.FromNonPremultiplied(74, 45, 45, 219), Color.FromNonPremultiplied(48, 18, 18, 231))
	};

	internal static Texture2D Get(PeSlotFace id)
	{
		if (!UiTextureAssets.UseMobileTextures) return null;
		if (cache.TryGetValue(id, out var texture)) return texture;
		using var stream = UiTextureAssets.OpenDrawing("MobileInventory/Slot");
		if (stream == null || stream.Length != 12 + 52 * 52 * 4) return cache[id] = null;
		using var reader = new BinaryReader(stream);
		if (reader.ReadInt32() != 1 || reader.ReadInt32() != 52 || reader.ReadInt32() != 52) return cache[id] = null;
		var (face, border) = Colors(id);
		var pixels = new Color[52 * 52];
		for (int i = 0; i < pixels.Length; i++) {
			uint rgba = reader.ReadUInt32();
			if (rgba >> 24 == 0) continue;
			if (rgba != 0xff97413f && rgba != 0xff261212) return cache[id] = null;
			pixels[i] = rgba == 0xff97413f ? face : border;
		}
		texture = new Texture2D(Main.instance.GraphicsDevice, 52, 52);
		texture.SetData(pixels);
		return cache[id] = texture;
	}

	internal static void Clear()
	{
		foreach (var texture in cache.Values) texture?.Dispose();
		cache.Clear();
	}
}
