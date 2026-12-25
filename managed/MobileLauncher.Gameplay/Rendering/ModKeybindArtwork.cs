using System;
using System.Collections.Generic;
using System.Linq;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.ID;
using Terraria.Localization;
using Terraria.ModLoader;

namespace MobileJoystick;

internal static class ModKeybindArtwork
{
    internal const string None = "-";
    private sealed record Candidate(ModItem Item, string Id, string Name);
    private static readonly Dictionary<string, Candidate[]> catalogs = new(StringComparer.Ordinal);
    private static Dictionary<string, List<(ModItem Item, int Type)>> ownerIndex;
    private static int ownerIndexItemCount = -1;
    private static readonly Dictionary<string, ModItem> matches = new(StringComparer.Ordinal);
    private static readonly Dictionary<string, ModItem> manual = new(StringComparer.Ordinal);
    private static GameCulture culture;

    internal static void Unload()
    {
        catalogs.Clear();
        ownerIndex = null;
        ownerIndexItemCount = -1;
        matches.Clear();
        manual.Clear();
        culture = null;
    }

    private static Candidate[] Catalog(string mod)
    {
        if (catalogs.TryGetValue(mod, out var cached)) return cached;
        EnsureOwnerIndex();
        var entries = new List<Candidate>();
        if (ownerIndex.TryGetValue(mod, out var items)) {
            foreach (var (item, type) in items) {
                entries.Add(new(item, ModIconMatch.Normalize(item.Name), ModIconMatch.Normalize(Lang.GetItemNameValue(type))));
            }
        }
        return catalogs[mod] = entries.OrderBy(e => e.Item.Name, StringComparer.OrdinalIgnoreCase).ToArray();
    }

    private static void EnsureOwnerIndex()
    {
        int itemCount = ItemLoader.ItemCount;
        if (ownerIndex != null && ownerIndexItemCount == itemCount) return;
        var index = new Dictionary<string, List<(ModItem Item, int Type)>>(StringComparer.Ordinal);
        for (int type = ItemID.Count; type < itemCount; type++) {
            var item = ItemLoader.GetItem(type);
            string mod = item?.Mod?.Name;
            if (string.IsNullOrEmpty(mod)) continue;
            if (!index.TryGetValue(mod, out var items)) index[mod] = items = new();
            items.Add((item, type));
        }
        ownerIndex = index;
        ownerIndexItemCount = itemCount;
        catalogs.Clear();
        matches.Clear();
        manual.Clear();
    }

    private static ModItem Find(string key)
    {
        int slash = key.IndexOf('/');
        string mod = key[..slash];
        string id = ModIconMatch.Normalize(key[(slash + 1)..]);
        string label = ModIconMatch.Normalize(MobileModKeybinds.FunctionName(key));
        ModItem best = null;
        int highest = 0;
        foreach (var entry in Catalog(mod)) {
            int score = Math.Max(ModIconMatch.Score(id, entry.Id), ModIconMatch.Score(label, entry.Name));
            if (score == 0 || score < highest) continue;
            best = score == highest ? null : entry.Item;
            highest = score;
        }
        return best;
    }

    internal static ModItem Resolve(string key, string selection)
    {
        int slash = key?.IndexOf('/') ?? -1;
        if (selection == None || slash <= 0 || slash == key.Length - 1) return null;
        if (culture != Language.ActiveCulture) {
            Unload();
            culture = Language.ActiveCulture;
        }
        // Saved layouts may contain an item for a previous binding, or a different mod.
        if (!string.IsNullOrEmpty(selection) && selection.IndexOf('/') == slash &&
            selection.AsSpan(0, slash).SequenceEqual(key.AsSpan(0, slash))) {
            if (!manual.TryGetValue(selection, out var chosen)) {
                ModContent.TryFind<ModItem>(selection, out chosen);
                manual[selection] = chosen;
            }
            if (chosen != null && chosen.Mod.Name.AsSpan().SequenceEqual(key.AsSpan(0, slash))) return chosen;
        }
        if (!matches.TryGetValue(key, out var match)) matches[key] = match = Find(key);
        return match;
    }

    internal static ModItem[] Choices(string key)
    {
        int slash = key?.IndexOf('/') ?? -1;
        if (slash <= 0 || slash == key.Length - 1) return Array.Empty<ModItem>();
        var automatic = Resolve(key, "");
        return Catalog(key[..slash]).OrderByDescending(e => e.Item == automatic).Select(e => e.Item).ToArray();
    }

    internal static bool DrawRadialIcon(SpriteBatch batch, string key, Vector2 center, float size, Color color) =>
        Draw(batch, Resolve(key, ""), center, new Vector2(size), color);

    internal static bool Draw(SpriteBatch batch, ModItem item, Vector2 center, Vector2 bounds, Color color)
    {
        if (item == null || bounds.X <= 0 || bounds.Y <= 0) return false;
        int type = item.Type;
        Main.instance.LoadItem(type);
        Texture2D texture = TextureAssets.Item[type].Value;
        if (texture == null || texture.IsDisposed) return false;
        var animation = type < Main.itemAnimations.Length ? Main.itemAnimations[type] : null;
        Rectangle frame = animation?.GetFrame(texture) ?? texture.Frame();
        float scale = Math.Min(bounds.X / frame.Width, bounds.Y / frame.Height);
        batch.Draw(texture, center, frame, color, 0f, new Vector2(frame.Width, frame.Height) * .5f,
            new Vector2(scale), SpriteEffects.None, 0f);
        return true;
    }
}
