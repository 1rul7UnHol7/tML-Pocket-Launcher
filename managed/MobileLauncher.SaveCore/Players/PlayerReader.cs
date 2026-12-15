using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;
using Tag = System.Collections.Generic.Dictionary<string, object>;

namespace MobileLauncher.SaveCore;

/// <summary>Read-only preview of local Terraria 279 characters. No game types or mod callbacks.</summary>
internal static class PlayerReader
{
    private static readonly byte[] PlayerKey = Encoding.Unicode.GetBytes("h3y_gUyZ");
    private static readonly UTF8Encoding StrictUtf8 = new(false, true);
    // The launcher's bank numbers deliberately put the Void Vault before the Forge.
    private static readonly (string Key, int Size)[] Containers = [
        ("inventory", 58), ("bank", 40), ("bank2", 40), ("bank4", 40), ("bank3", 40),
        ("armor", 20), ("dye", 10), ("miscEquips", 5), ("miscDyes", 5)
    ];

    private sealed record Item(int Bank, int Slot, int Id, int Stack, int Prefix, bool Favorite = false,
        string Mod = "", string Name = "", string PrefixMod = "", string PrefixName = "", bool Hidden = false)
    {
        public JsonObject ToJson() => new() {
            ["bank"] = Bank, ["slot"] = Slot, ["id"] = Id, ["stack"] = Stack,
            ["prefix"] = Prefix, ["favorite"] = Favorite, ["mod"] = Mod, ["name"] = Name,
            ["prefixMod"] = PrefixMod, ["prefixName"] = PrefixName, ["hidden"] = Hidden
        };
    }

    internal static JsonObject Read(string primary, string? sidecar, CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        var slots = new Dictionary<(int Bank, int Slot), Item>();
        var player = DecodePrimary(primary, slots, ct);
        if (sidecar != null) {
            try {
                // Never publish an incomplete overlay, even if the last extra slot is invalid.
                ValidateFile(sidecar, ".tplr", 16 << 20);
                var root = TagReader.Read(sidecar, ct);
                var merged = new Dictionary<(int Bank, int Slot), Item>(slots);
                Merge(root, merged, ct);
                var usedMods = new JsonArray();
                foreach (var mod in ListField(root, "usedMods")) {
                    if (mod is string s && !string.IsNullOrWhiteSpace(s) && s.Length <= 256) usedMods.Add(s);
                }
                player["loadouts"] = LoadoutRecords(root, ct);
                player["usedMods"] = usedMods;
                player["usedModPack"] = Text(root, "usedModPack");
                player["hasModRecord"] = root.ContainsKey("usedMods") || root.ContainsKey("usedModPack");
                player["modHair"] = Text(root, "hair");
                player["modHairDye"] = Text(root, "hairDye");
                slots = merged;
            }
            catch (Exception error) when (error is IOException or InvalidDataException or ArgumentException
                or UnauthorizedAccessException or OverflowException or FormatException) {
                player["modDataError"] = true;
            }
        }
        ct.ThrowIfCancellationRequested();
        var items = new JsonArray();
        var equipment = new JsonArray();
        IEnumerable<Item> ordered = slots.Values;
        if (sidecar != null && !player["modDataError"]!.GetValue<bool>())
            ordered = ordered.OrderBy(i => i.Bank).ThenBy(i => i.Slot);
        foreach (var item in ordered) {
            ct.ThrowIfCancellationRequested();
            (item.Bank < 5 ? items : equipment).Add(item.ToJson());
        }
        player["items"] = items;
        player["equipment"] = equipment;
        return player;
    }

    private static void Require(bool valid)
    {
        if (!valid) throw new InvalidDataException("Invalid or unsupported character save.");
    }

    private static int ValidateFile(string path, string extension, int limit)
    {
        var file = new FileInfo(path);
        Require(file.Extension.Equals(extension, StringComparison.OrdinalIgnoreCase) &&
            !string.IsNullOrWhiteSpace(Path.GetFileNameWithoutExtension(file.Name)) &&
            file.Directory is { } dir && (dir.Attributes & FileAttributes.ReparsePoint) == 0 &&
            (file.Attributes & (FileAttributes.Directory | FileAttributes.ReparsePoint)) == 0 &&
            file.Length > 0 && file.Length <= limit);
        return (int)file.Length;
    }

    private static JsonObject DecodePrimary(string path, Dictionary<(int, int), Item> slots, CancellationToken ct)
    {
        int size = ValidateFile(path, ".plr", 4 << 20);
        Require(size >= 32 && size % 16 == 0);
        var bytes = new byte[size];
        using (var input = File.OpenRead(path)) {
            input.ReadExactly(bytes);
            Require(input.ReadByte() == -1);
        }
        ct.ThrowIfCancellationRequested();
        using var aes = Aes.Create();
        aes.Key = PlayerKey;
        using var plain = new MemoryStream(aes.DecryptCbc(bytes, PlayerKey, PaddingMode.PKCS7), writable: false);
        using var r = new BinaryReader(plain);
        int U8() => r.ReadByte();
        bool Flag() => U8() switch { 0 => false, 1 => true, _ => throw new InvalidDataException("Invalid player flag.") };
        int Rgb() => unchecked((int)0xff000000) | (U8() << 16) | (U8() << 8) | U8();
        Require(r.ReadInt32() == 279 && r.ReadBytes(7).AsSpan().SequenceEqual("relogic"u8) && U8() == 3);
        plain.Position = 24; // revision and file flags
        int length = U8();
        if (length >= 128) {
            int high = U8();
            Require(high is >= 1 and <= 8);
            length = (length & 127) | (high << 7);
        }
        Require(length is >= 1 and <= 1024 && length <= plain.Length - plain.Position);
        string name = StrictUtf8.GetString(r.ReadBytes(length));
        Require(!string.IsNullOrWhiteSpace(name) && !name.Any(char.IsControl));
        int difficulty = U8();
        long ticks = r.ReadInt64();
        int hair = r.ReadInt32();
        Require(difficulty <= 3 && ticks >= 0 && hair is >= 0 and <= 65535);
        int hairDye = U8(), hidden = r.ReadUInt16(), hideMisc = U8(), variant = U8();
        int currentHp = r.ReadInt32(), hp = r.ReadInt32(), currentMp = r.ReadInt32(), mp = r.ReadInt32();
        Require(hp > 0 && mp >= 0);
        for (int i = 0; i < 11; i++) Flag();
        plain.Position += 12; // tax money and two death counters
        var player = new JsonObject {
            ["playerSchema"] = 1, ["name"] = name, ["difficulty"] = difficulty,
            ["playTime"] = ticks / TimeSpan.TicksPerSecond, ["hp"] = hp, ["mp"] = mp,
            ["currentHp"] = currentHp, ["currentMp"] = currentMp, ["hair"] = hair,
            ["hairDye"] = hairDye, ["hidden"] = hidden, ["hideMisc"] = hideMisc, ["variant"] = variant,
            ["hairColor"] = Rgb(), ["skinColor"] = Rgb(), ["eyeColor"] = Rgb(), ["shirtColor"] = Rgb(),
            ["underShirtColor"] = Rgb(), ["pantsColor"] = Rgb(), ["shoeColor"] = Rgb(),
            ["modHair"] = "", ["modHairDye"] = "", ["modDataError"] = false,
            ["usedMods"] = new JsonArray(), ["usedModPack"] = "", ["hasModRecord"] = false,
            ["loadouts"] = new JsonArray()
        };
        void Equip(int bank, int slot)
        {
            int id = r.ReadInt32(), prefix = U8();
            if (id > 0) slots.Add((bank, slot), new Item(bank, slot, id, 1, prefix));
        }
        void Inventory(int bank, bool favorites)
        {
            for (int slot = 0; slot < Containers[bank].Size; ++slot) {
                int id = r.ReadInt32(), stack = r.ReadInt32(), prefix = U8();
                bool favorite = favorites && Flag();
                if (id > 0 && stack > 0) slots.Add((bank, slot), new Item(bank, slot, id, stack, prefix, favorite));
            }
        }
        for (int i = 0; i < 20; i++) Equip(5, i);
        for (int i = 0; i < 10; i++) Equip(6, i);
        Inventory(0, true);
        for (int i = 0; i < 5; i++) { Equip(7, i); Equip(8, i); }
        Inventory(1, false);
        Inventory(2, false);
        Inventory(4, false);
        Inventory(3, true);
        player["voidVaultInfo"] = U8();
        return player;
    }

    private static string Text(Tag tag, string key) => tag.GetValueOrDefault(key) is string s &&
        s.Length <= 2048 && Encoding.UTF8.GetByteCount(s) <= 2048 ? s : "";

    private static int Number(object? value, int fallback = 0) => value switch {
        byte b => b, short s => s, int i => i, _ => fallback
    };

    private static List<object> ListField(Tag tag, string key)
    {
        if (!tag.TryGetValue(key, out var raw)) return [];
        if (raw is List<object> list && list.Count <= 4096) return list;
        throw new InvalidDataException("Invalid character list.");
    }

    private static Tag Compound(object value) => value as Tag ?? throw new InvalidDataException("Expected a compound.");

    private static Item? ReadItem(Tag outer, int bank, int slot, bool hidden = false)
    {
        var original = outer;
        while (Text(original, "mod") == "ModLoader" && Text(original, "name") is "UnloadedItem" or "MysteryItem") {
            if (original.GetValueOrDefault("data") is not Tag data) break;
            original = data;
        }
        string mod = Text(original, "mod");
        if (mod == "Terraria") mod = "";
        int id = mod.Length == 0 ? Number(original.GetValueOrDefault("id")) : 0;
        string name = Text(original, "name");
        int stack = Number(outer.GetValueOrDefault("stack"), 1);
        if (stack <= 0 || (mod.Length == 0 && id <= 0)) return null;
        Require(mod.Length == 0 || (mod.Length <= 256 && name.Length <= 512 && !string.IsNullOrWhiteSpace(name)));
        string PrefixField(string key) => Text(outer, key) is { Length: > 0 } value ? value : Text(original, key);
        return new Item(bank, slot, id, stack,
            Number(outer.GetValueOrDefault("prefix"), Number(original.GetValueOrDefault("prefix"))),
            Number(outer.GetValueOrDefault("fav")) != 0, mod, name,
            PrefixField("modPrefixMod"), PrefixField("modPrefixName"), hidden);
    }

    // PlayerIO.SaveLoadouts writes sparse extension records, never a complete set of gear.
    // Use the original loadout index even when the preceding sets have no modded items.
    private static JsonArray LoadoutRecords(Tag root, CancellationToken ct)
    {
        var result = new JsonArray();
        if (root.GetValueOrDefault("loadouts") is not Tag sets) return result;
        for (int index = 0; index < 3; index++) {
            var rows = new JsonArray();
            try {
                for (int bank = 5; bank <= 6; bank++) {
                    string field = $"loadout{index}" + (bank == 5 ? "Armor" : "Dye");
                    int size = Containers[bank].Size;
                    var entries = ListField(sets, field);
                    Require(entries.Count <= size);
                    var seen = new bool[size];
                    foreach (var raw in entries) {
                        ct.ThrowIfCancellationRequested();
                        var entry = Compound(raw);
                        int slot = Number(entry.GetValueOrDefault("slot"), -1);
                        Require(slot >= 0 && slot < size && !seen[slot]);
                        seen[slot] = true;
                        var item = ReadItem(entry, bank, slot);
                        if (item != null && item.Mod.Length > 0) rows.Add(item.ToJson());
                    }
                }
            } catch (InvalidDataException) {
                // A broken optional set must never displace active inventory or other valid sets.
                continue;
            }
            if (rows.Count > 0) result.Add(new JsonObject { ["index"] = index, ["equipment"] = rows });
        }
        return result;
    }

    private static void Merge(Tag root, Dictionary<(int, int), Item> slots, CancellationToken ct)
    {
        for (int bank = 0; bank < Containers.Length; ++bank) {
            var (key, size) = Containers[bank];
            var seen = new bool[size];
            foreach (var raw in ListField(root, key)) {
                ct.ThrowIfCancellationRequested();
                var entry = Compound(raw);
                int slot = Number(entry.GetValueOrDefault("slot"), -1);
                if (bank == 0 && slot == 58) continue; // transient mouse slot
                Require(slot >= 0 && slot < size && !seen[slot]);
                seen[slot] = true;
                if (ReadItem(entry, bank, slot) is { } item) slots[(bank, slot)] = item;
                else slots.Remove((bank, slot));
            }
        }
        // Only this known mod player owns extra equipment. Ignore unrelated nested item lists.
        foreach (var raw in ListField(root, "modData")) {
            ct.ThrowIfCancellationRequested();
            var entry = Compound(raw);
            if (Text(entry, "mod") != "ModLoader" || Text(entry, "name") != "ModAccessorySlotPlayer" ||
                entry.GetValueOrDefault("data") is not Tag data) continue;
            var items = ListField(data, "items");
            var dyes = ListField(data, "dyes");
            var visible = ListField(data, "visible");
            int count = items.Count / 2;
            Require(count <= 256 && items.Count == count * 2 && dyes.Count <= count && visible.Count <= count);
            for (int slot = 0; slot < count; ++slot) {
                bool hide = slot < visible.Count && Number(visible[slot]) == 1;
                if (ReadItem(Compound(items[slot]), 9, slot, hide) is { } accessory) slots[(9, slot)] = accessory;
                if (ReadItem(Compound(items[slot + count]), 10, slot) is { } vanity) slots[(10, slot)] = vanity;
                if (slot < dyes.Count && ReadItem(Compound(dyes[slot]), 11, slot) is { } dye) slots[(11, slot)] = dye;
            }
        }
    }
}
