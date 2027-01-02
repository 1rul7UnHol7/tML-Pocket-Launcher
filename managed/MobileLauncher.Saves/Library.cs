using System.Reflection;
using System.Text.Json.Nodes;
using Terraria;
using Terraria.IO;
using Terraria.ID;
using Terraria.Localization;
using Terraria.ModLoader.IO;

namespace MobileLauncher.Saves;

public static partial class Library
{
    public static JsonObject Run(JsonObject request)
    {
        string root = request["root"]!.GetValue<string>();
        typeof(Terraria.Program).GetField("SavePath", BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic)!
            .SetValue(null, root);
        Main.player[Main.myPlayer] ??= new Player();
        if (request["player"]!.GetValue<bool>()) LoadItemLanguage(request["language"]?.ToString());
        return Execute(request, root);
    }

    // Load the vanilla stream separately. Invoking mod callbacks for an unloaded mod fails
    // in PlayerIO.LoadModData. Read its item tags as data, without executing mod code.
    private delegate void Deserialize(PlayerFileData data, Player player, BinaryReader input, int release, ref bool named);
    private const BindingFlags Static = BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic;
    private static readonly Deserialize ReadPlayer = typeof(Player).GetMethod("Deserialize", Static,
        [typeof(PlayerFileData), typeof(Player), typeof(BinaryReader), typeof(int), typeof(bool).MakeByRefType()])!
        .CreateDelegate<Deserialize>();

    private static byte[] PlayerBytes(string path, string? rename = null)
    {
        using var aes = System.Security.Cryptography.Aes.Create();
        var key = (byte[])typeof(Player).GetField("ENCRYPTION_KEY", Static)!.GetValue(null)!;
        aes.Key = key;
        var bytes = aes.DecryptCbc(File.ReadAllBytes(path), key);
        if (rename == null) return bytes;
        using var input = new BinaryReader(new MemoryStream(bytes));
        if (input.ReadInt32() != 279) throw new InvalidDataException("This player version cannot be renamed.");
        FileMetadata.Read(input, FileType.Player);
        using var output = new MemoryStream();
        output.Write(bytes, 0, (int)input.BaseStream.Position);
        input.ReadString();
        using var writer = new BinaryWriter(output);
        writer.Write(rename);
        input.BaseStream.CopyTo(output);
        return aes.EncryptCbc(output.ToArray(), key);
    }

    private static JsonObject Inspect(string path, bool player, bool details, Lazy<string>? modStamp = null,
        ModArtwork? artwork = null, int selectedBank = -1, JsonArray? listGear = null)
    {
        if (!player)
        {
            var w = WorldFile.GetAllMetadata(path, false);
            if (w?.IsValid != true) throw new InvalidDataException("World save is damaged or unsupported.");
            var world = new JsonObject {
                ["canRename"] = w.Metadata != null && WorldVersion(path) == 279, ["name"] = w.Name, ["seed"] = w.SeedText, ["mode"] = w.GameMode,
                ["icon"] = "UI/Icon" + (w.IsHardMode ? "Hallow" : "") +
                    (w.ZenithWorld ? "Everything" : w.DrunkWorld ? "CorruptionCrimson" :
                        (w.HasCorruption ? "Corruption" : "Crimson") +
                        (w.ForTheWorthy ? "FTW" : w.NotTheBees ? "NotTheBees" : w.Anniversary ? "Anniversary" :
                         w.DontStarve ? "DontStarve" : w.RemixWorld ? "Remix" : w.NoTrapsWorld ? "Traps" : "")),
                ["width"] = w.WorldSizeX, ["height"] = w.WorldSizeY, ["hardmode"] = w.IsHardMode,
                ["crimson"] = !w.HasCorruption, ["created"] = w.CreationTime.ToString("yyyy/M/d")
            };
            var modWorld = Path.ChangeExtension(path, ".twld");
            if (File.Exists(modWorld))
            {
                try
                {
                    // tML places the small mod headers first. Do not inflate the tile arrays.
                    using var raw = File.OpenRead(modWorld);
                    using var gzip = new System.IO.Compression.GZipStream(raw, System.IO.Compression.CompressionMode.Decompress);
                    using var reader = new BinaryReader(gzip);
                    if (reader.ReadByte() == 10 && reader.ReadUInt16() == 0)
                    {
                        var header = TagIO.ReadTag(reader, out var key) as TagCompound;
                        if (key == "0header" && header != null)
                        {
                            var flags = header.GetCompound("modHeaders").GetCompound("CalamityMod/WorldSelectionDifficultySystem");
                            if (flags.GetBool("DeathMode")) world["difficulty"] = "Death";
                            else if (flags.GetBool("RevengeanceMode")) world["difficulty"] = "Revengeance";
                        }
                    }
                }
                catch (Exception) { world["partial"] = true; }
            }
            return world;
        }
        if (new FileInfo(path).Length > 32 * 1024 * 1024) throw new InvalidDataException();
        var data = new PlayerFileData(path, false);
        var p = new Player();
        using var input = new BinaryReader(new MemoryStream(PlayerBytes(path)));
        int version = input.ReadInt32();
        if (version is < 135 or > 279) throw new InvalidDataException("Unsupported player save version.");
        data.Metadata = FileMetadata.Read(input, FileType.Player);
        bool named = false;
        ReadPlayer(data, p, input, version, ref named);
        if (!named || string.IsNullOrWhiteSpace(p.name)) throw new InvalidDataException("Cannot read the player save.");
        static int Rgb(Microsoft.Xna.Framework.Color color) => color.R << 16 | color.G << 8 | color.B;
        var result = new JsonObject {
            ["canRename"] = version == 279, ["female"] = !p.Male, ["variant"] = p.skinVariant, ["hair"] = p.hair, ["skinColor"] = Rgb(p.skinColor),
            ["hairColor"] = Rgb(p.hairColor), ["eyeColor"] = Rgb(p.eyeColor),
            ["name"] = p.name, ["mode"] = p.difficulty, ["hp"] = p.statLifeMax, ["mp"] = p.statManaMax,
            ["seconds"] = (long)data.GetPlayTime().TotalSeconds,
            ["shirt"] = Rgb(p.shirtColor), ["under"] = Rgb(p.underShirtColor),
            ["pants"] = Rgb(p.pantsColor), ["shoes"] = Rgb(p.shoeColor)
        };
        var visible = Enumerable.Range(0, 10).Select(i => p.armor[i + 10]?.type > 0 ? p.armor[i + 10] : p.armor[i]).ToArray();
        result["head"] = (int)(visible[0]?.headSlot ?? -1);
        result["body"] = (int)(visible[1]?.bodySlot ?? -1);
        result["legs"] = (int)(visible[2]?.legSlot ?? -1);
        // Vanity wings win over functional wings. A hidden accessory is still available to try on.
        var wingSlots = Enumerable.Range(3, 7).Reverse().ToArray();
        int Wings(bool includeHidden) => wingSlots.Select(i => p.armor[i + 10])
            .Concat(wingSlots.Where(i => includeHidden || !p.hideVisibleAccessory[i]).Select(i => p.armor[i]))
            .FirstOrDefault(item => item?.wingSlot > 0)?.wingSlot ?? -1;
        result["wings"] = Wings(false);
        result["trialWings"] = Wings(true);
        var groups = listGear ?? new JsonArray();
        var sidecar = Path.ChangeExtension(path, ".tplr");
        TagCompound? tags = null;
        if (File.Exists(sidecar))
        {
            try
            {
                if (new FileInfo(sidecar).Length > 64L << 20) throw new InvalidDataException();
                using var stream = File.OpenRead(sidecar);
                tags = TagIO.FromStream(stream);
            }
            catch (Exception) { result["partial"] = true; }
        }
        // Only the list's modded equipment and the details view need item groups.
        if (!details && (listGear == null || tags == null)) return result;
        JsonObject? Tagged(TagCompound tag, int slot)
        {
            var original = tag;
            for (int depth = 0; depth < 8 && original.GetString("mod") == "ModLoader" &&
                original.GetString("name") is "UnloadedItem" or "MysteryItem"; depth++)
                original = original.GetCompound("data");
            var mod = original.GetString("mod");
            int id = original.GetInt("id");
            var name = original.GetString("name");
            var item = new JsonObject { ["slot"] = slot, ["stack"] = Math.Max(1, tag.GetInt("stack")),
                ["favorite"] = tag.GetBool("fav"), ["prefix"] = tag.GetByte("prefix"),
                ["prefixName"] = tag.GetString("modPrefixName") };
            if (mod is "" or "Terraria")
            {
                if (id <= 0 || id >= ItemID.Count) return null;
                var vanilla = new Item(id);
                string key = ItemID.Search.GetName(id);
                item["name"] = ItemText("ItemName." + key, key);
                item["tip"] = ItemText("ItemTooltip." + key);
                item["id"] = id;
                item["defense"] = vanilla.defense;
                item["wing"] = vanilla.wingSlot > 0;
            }
            else
            {
                if (string.IsNullOrWhiteSpace(name)) return null;
                item["mod"] = mod;
                item["internalName"] = name;
                item["name"] = name;
                item["pending"] = true;
            }
            return item;
        }
        void Add(string key, Item[] items)
        {
            var slots = new SortedDictionary<int, JsonObject>();
            for (int i = 0; i < items.Length; i++)
            {
                var item = items[i];
                if (item?.type > 0 && item.stack > 0 && (key != "inventory" || i < 58))
                {
                    var name = ItemID.Search.GetName(item.type);
                    slots[i] = new JsonObject {
                        ["slot"] = i, ["id"] = item.type, ["stack"] = item.stack,
                        ["name"] = ItemText("ItemName." + name, name), ["tip"] = ItemText("ItemTooltip." + name),
                        ["prefix"] = item.prefix, ["defense"] = item.defense, ["favorite"] = item.favorited,
                        ["wing"] = item.wingSlot > 0
                    };
                }
            }
            try
            {
                if (tags != null && tags.ContainsKey(key))
                    foreach (var tag in tags.GetList<TagCompound>(key))
                    {
                        int i = Convert.ToInt32(tag["slot"]);
                        if (i < 0 || i >= items.Length || (key == "inventory" && i >= 58)) continue;
                        if (Tagged(tag, i) is { } modded) slots[i] = modded;
                        else slots.Remove(i);
                    }
            }
            catch (Exception) { result["partial"] = true; }
            foreach (var (slot, item) in slots)
            {
                if (key == "armor") item["hidden"] = slot is >= 3 and <= 9 && p.hideVisibleAccessory[slot];
                if (key == "miscEquips") item["hidden"] = slot < 2 && p.hideMisc[slot];
            }
            groups.Add(new JsonArray(slots.Values.ToArray()));
        }
        Add("inventory", p.inventory);
        Add("armor", p.armor);
        Add("dye", p.dye);
        Add("miscEquips", p.miscEquips);
        Add("miscDyes", p.miscDyes);
        Add("bank", p.bank.item);
        Add("bank2", p.bank2.item);
        Add("bank3", p.bank3.item);
        Add("bank4", p.bank4.item);
        JsonArray extra = [], vanity = [], dyes = [];
        try
        {
            var dataTag = tags?.GetList<TagCompound>("modData").FirstOrDefault(t =>
                t.GetString("mod") == "ModLoader" && t.GetString("name") == "ModAccessorySlotPlayer")?.GetCompound("data");
            if (dataTag != null)
            {
                var items = dataTag.GetList<TagCompound>("items");
                var colors = dataTag.GetList<TagCompound>("dyes");
                var hidden = dataTag.GetList<bool>("visible");
                int count = items.Count / 2;
                if (count > 256 || count * 2 != items.Count) throw new InvalidDataException();
                for (int i = 0; i < count; i++)
                {
                    if (Tagged(items[i], i) is { } accessory)
                    {
                        accessory["hidden"] = i < hidden.Count && hidden[i];
                        extra.Add(accessory);
                    }
                    if (Tagged(items[i + count], i) is { } social) vanity.Add(social);
                    if (i < colors.Count && Tagged(colors[i], i) is { } dye) dyes.Add(dye);
                }
            }
        }
        catch (Exception) { result["partial"] = true; }
        groups.Add(extra);
        groups.Add(vanity);
        groups.Add(dyes);
        if (!details) return result;
        ArgumentNullException.ThrowIfNull(modStamp);
        artwork?.Resolve(result, groups, selectedBank);
        ReadCatalog(path, result, groups, modStamp);
        MergeSnapshot(path, result, groups, modStamp);
        foreach (int bank in new[] { 1, 2, 3, 4, 9, 10, 11 })
        foreach (var item in groups[bank]!.AsArray().OfType<JsonObject>())
        {
            int slot = item["slot"]!.GetValue<int>(), pos = slot % 10;
            item["section"] = bank switch {
                1 => slot >= 10 ? "Vanity" : slot < 3 ? "Armor" : "Accessories", 2 => "Dyes",
                3 => "Misc. equipment", 4 => "Misc. equipment dyes", 9 => "Mod accessories", 10 => "Mod vanity items", _ => "Mod dyes"
            };
            item["location"] = bank switch {
                3 or 4 => new[] { "Pet", "Light pet", "Minecart", "Mount", "Grappling hook" }[slot],
                >= 9 => $"Extra slot {slot + 1}",
                _ => pos switch { 0 => "Head", 1 => "Torso", 2 => "Legs", _ => $"Accessory {pos - 2}" }
            };
        }
        result["groups"] = groups;
        return result;
    }
}
