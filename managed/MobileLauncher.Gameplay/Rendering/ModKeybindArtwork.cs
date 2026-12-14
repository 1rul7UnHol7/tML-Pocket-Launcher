using System;
using System.Collections.Generic;
using System.Linq;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.ID;
using Terraria.ModLoader;

namespace MobileJoystick;

internal static class ModKeybindArtwork
{
	private static readonly Dictionary<string, ModItem[]> candidates = new(StringComparer.Ordinal);

	internal static void Unload() => candidates.Clear();

	internal static IReadOnlyList<ModItem> Candidates(string key)
	{
		string modName = key?.Split('/', 2).FirstOrDefault();
		if (string.IsNullOrWhiteSpace(modName)) return Array.Empty<ModItem>();
		if (candidates.TryGetValue(modName, out var cached)) return cached;
		var found = new List<ModItem>();
		for (int type = ItemID.Count; type < ItemLoader.ItemCount; type++) {
			var item = ItemLoader.GetItem(type);
			if (item?.Mod?.Name != modName) continue;
			string texture = item.Texture.Replace('\\', '/');
			if (texture.Contains("/Items/Weapons/", StringComparison.OrdinalIgnoreCase) ||
				texture.Contains("/Items/Armor/", StringComparison.OrdinalIgnoreCase) ||
				texture.Contains("/Items/Armors/", StringComparison.OrdinalIgnoreCase) ||
				texture.Contains("/Items/Vanity/", StringComparison.OrdinalIgnoreCase))
				found.Add(item);
		}
		cached = found.OrderBy(item => item.FullName, StringComparer.OrdinalIgnoreCase).ToArray();
		candidates[modName] = cached;
		return cached;
	}

	internal static bool Draw(SpriteBatch batch, string fullName, Vector2 center, Vector2 bounds, Color color)
	{
		if (string.IsNullOrEmpty(fullName)) return false;
		var item = Candidates(fullName).FirstOrDefault(candidate => candidate.FullName == fullName);
		if (item == null) return false;
		int type = item.Item.type;
		Main.instance.LoadItem(type);
		Texture2D texture = TextureAssets.Item[type].Value;
		Rectangle frame = texture.Frame();
		var animation = item.Item.type < Main.itemAnimations.Length ? Main.itemAnimations[item.Item.type] : null;
		if (animation != null) frame = animation.GetFrame(texture);
		float scale = Math.Min(bounds.X / frame.Width, bounds.Y / frame.Height);
		batch.Draw(texture, center, frame, color, 0f, new Vector2(frame.Width, frame.Height) * .5f,
			new Vector2(scale), SpriteEffects.None, 0f);
		return true;
	}
}
