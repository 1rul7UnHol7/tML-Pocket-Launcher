using System.Buffers.Binary;
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;
using MobileLauncher.SaveCore;

namespace SaveCoreTests;

internal static class PlayerChecks
{
    private static void Check(bool value, string label)
    {
        if (!value) throw new InvalidOperationException("Player check failed: " + label);
    }

    public static void Run(string temp)
    {
        string dir = Directory.CreateDirectory(Path.Combine(temp, "player-cases")).FullName;
        string main = Path.Combine(dir, "Hero.plr"), side = Path.Combine(dir, "Hero.tplr");
        var name = new string(LocaleFixtures.Get("Wing")[0], 44); // two-byte .NET string length
        var encrypted = Primary(name);
        File.WriteAllBytes(main, encrypted);
        var original = PlayerReader.Read(main, null, CancellationToken.None);
        Check(original["playerSchema"]!.GetValue<int>() == 1 && original["name"]!.GetValue<string>() == name,
            "schema, UTF-8 length");
        Check(original["playTime"]!.GetValue<long>() == 130262 && original["difficulty"]!.GetValue<int>() == 2,
            "ticks and difficulty");
        foreach (var (key, expected) in new Dictionary<string, int> {
            ["hp"] = 600, ["mp"] = 320, ["currentHp"] = 432, ["currentMp"] = 121, ["hidden"] = 520,
            ["hair"] = 22, ["hairDye"] = 6, ["variant"] = 7, ["hideMisc"] = 3, ["voidVaultInfo"] = 5,
            ["hairColor"] = unchecked((int)0xff010203), ["shoeColor"] = unchecked((int)0xff131415)
        }) Check(original[key]!.GetValue<int>() == expected, key);
        static JsonNode At(JsonObject root, int bank, int slot) => root[bank < 5 ? "items" : "equipment"]!.AsArray()
            .Single(i => i!["bank"]!.GetValue<int>() == bank && i["slot"]!.GetValue<int>() == slot)!;
        Check(At(original, 0, 0)["favorite"]!.GetValue<bool>() && At(original, 0, 57)["stack"]!.GetValue<int>() == 9999,
            "backpack and ammo");
        int[] banks = [100, 200, 400, 300];
        for (var b = 1; b <= 4; b++) Check(At(original, b, 39)["id"]!.GetValue<int>() == banks[b - 1], "bank order");
        Check(At(original, 3, 39)["favorite"]!.GetValue<bool>() && At(original, 7, 4)["id"]!.GetValue<int>() == 804
            && At(original, 8, 4)["id"]!.GetValue<int>() == 904, "void favorites and misc pairs");

        JsonObject Read(byte[] tags)
        {
            File.WriteAllBytes(side, tags);
            var result = PlayerReader.Read(main, side, CancellationToken.None);
            Check(File.ReadAllBytes(main).SequenceEqual(encrypted) && File.ReadAllBytes(side).SequenceEqual(tags), "read only");
            return result;
        }
        var raw = Tags(t => {
            t.List("inventory", 3);
            t.Item("Apple", 0, 145);
            t.Item("Mouse", 58);
            t.Slot(57); t.End(); // explicit empty slot
            t.List("bank3", 1); t.Item("Forge", 39);
            t.List("bank4", 1); t.Item("Void", 39);
            t.List("armor", 1); t.Slot(5); t.Str("mod", "ModLoader"); t.Str("name", "UnloadedItem");
            t.Field(3, "stack"); t.Int(2); t.Field(10, "data"); t.Item("Wing"); t.End();
            t.List("miscEquips", 1); t.Slot(2); t.Str("mod", "Terraria"); t.Field(3, "id"); t.Int(912); t.End();
            t.Str("hair", "Demo/Style"); t.Str("hairDye", "Demo/Color");
            t.Str("usedModPack", LocaleFixtures.Get("ModPack")); t.List("usedMods", 2, 8); t.Text("Demo"); t.Text("Other");
            t.Field(10, "loadouts"); t.List("armor", 1); t.Item("Inactive", 5); t.End();
            t.List("modData", 1); t.Str("mod", "ModLoader"); t.Str("name", "ModAccessorySlotPlayer"); t.Field(10, "data");
            t.List("items", 2); t.Item("Accessory"); t.Item("Vanity");
            t.List("dyes", 1); t.Item("Dye"); t.List("visible", 1, 1); t.Byte(1); t.End(); t.End();
        });
        var zipped = Compress(raw);
        var merged = Read(zipped);
        Check(JsonNode.DeepEquals(merged, Read(raw)), "plain and compressed tags");
        Check(!merged["modDataError"]!.GetValue<bool>() && merged["hasModRecord"]!.GetValue<bool>() &&
            merged["usedMods"]![1]!.GetValue<string>() == "Other" && merged["usedModPack"]!.GetValue<string>() == LocaleFixtures.Get("ModPack"), "history");
        Check(merged["modHair"]!.GetValue<string>() == "Demo/Style" && merged["modHairDye"]!.GetValue<string>() == "Demo/Color", "mod hair");
        var apple = At(merged, 0, 0);
        Check(apple["name"]!.GetValue<string>() == "Apple" && apple["mod"]!.GetValue<string>() == "Demo"
            && apple["favorite"]!.GetValue<bool>() && apple["stack"]!.GetValue<int>() == 145
            && apple["prefixName"]!.GetValue<string>() == "Bright" && apple["prefixMod"]!.GetValue<string>() == "Demo", "mod item");
        Check(merged["items"]!.AsArray().Count == 5, "empty and transient slots");
        Check(At(merged, 3, 39)["name"]!.GetValue<string>() == "Void" && At(merged, 4, 39)["name"]!.GetValue<string>() == "Forge", "bank overlay");
        Check(At(merged, 5, 5)["name"]!.GetValue<string>() == "Wing" && At(merged, 5, 5)["stack"]!.GetValue<int>() == 2,
            "unloaded item and outer stack");
        Check(At(merged, 7, 2)["id"]!.GetValue<int>() == 912 && At(merged, 9, 0)["hidden"]!.GetValue<bool>()
            && At(merged, 10, 0)["name"]!.GetValue<string>() == "Vanity" && At(merged, 11, 0)["name"]!.GetValue<string>() == "Dye", "extra slots");

        Check(merged["loadouts"]!.AsArray().Count == 0 && original["loadouts"]!.AsArray().Count == 0,
            "no loadout records without indexed mod items");
        var loadoutPlayer = Read(Compress(Tags(t => {
            t.List("armor", 1); t.Item("Active", 5);
            t.Field(10, "loadouts");
            t.List("loadout0Armor", 1); t.Slot(2); t.Str("mod", "Terraria"); t.Field(3, "id"); t.Int(123); t.End();
            t.List("loadout1Armor", 2); t.Item("Spare", 5); t.Item("Vanity", 15);
            t.List("loadout1Dye", 1); t.Item("SpareDye", 5);
            t.List("loadout2Armor", 1); t.Item("Third", 5);
            t.End();
        })));
        var groups = loadoutPlayer["loadouts"]!.AsArray();
        Check(groups.Count == 2 && groups[0]!["index"]!.GetValue<int>() == 1 && groups[1]!["index"]!.GetValue<int>() == 2,
            "sparse loadout numbering and vanilla exclusion");
        Check(At(loadoutPlayer, 5, 5)["name"]!.GetValue<string>() == "Active" &&
            At(groups[0]!.AsObject(), 5, 5)["name"]!.GetValue<string>() == "Spare" &&
            At(groups[0]!.AsObject(), 5, 15)["name"]!.GetValue<string>() == "Vanity" &&
            At(groups[0]!.AsObject(), 6, 5)["name"]!.GetValue<string>() == "SpareDye" &&
            At(groups[1]!.AsObject(), 5, 5)["name"]!.GetValue<string>() == "Third", "distinct loadout and active slots");
        var brokenSet = Read(Tags(t => {
            t.List("armor", 1); t.Item("Active", 5); t.Field(10, "loadouts");
            t.List("loadout0Armor", 2); t.Item("First", 3); t.Item("Repeated", 3);
            t.List("loadout1Armor", 1); t.Item("Spare", 7); t.List("loadout1Dye", 1); t.Item("Outside", 10);
            t.List("loadout2Dye", 1); t.Item("Intact", 9); t.End();
        }));
        Check(brokenSet["loadouts"]!.AsArray().Count == 1 && brokenSet["loadouts"]![0]!["index"]!.GetValue<int>() == 2
            && At(brokenSet, 5, 5)["name"]!.GetValue<string>() == "Active", "malformed sets cannot affect active gear");

        original["modDataError"] = true;
        foreach (var invalid in new[] {
            zipped[..^5], raw[..^2],
            Tags(t => { t.List("inventory", 2); t.Item("First", 0); t.Item("Repeated", 0); }),
            Tags(t => { t.List("inventory", 1); t.Item("First", 0); t.List("armor", 1); t.Item("OutOfRange", 20); }),
            Tags(t => { t.List("inventory", 1); t.Item("First", 0); t.List("modData", 1); t.Str("mod", "ModLoader");
                t.Str("name", "ModAccessorySlotPlayer"); t.Field(10, "data"); t.List("items", 1); t.Item("Odd"); t.End(); t.End(); })
        }) Check(JsonNode.DeepEquals(original, Read(invalid)), "no partial overlay");
        try { PlayerReader.Read(main, side, new CancellationToken(true)); throw new Exception("Player read ignored cancellation"); }
        catch (OperationCanceledException) { }
        foreach (var invalid in new[] { Primary(name, 280), Primary("\n"), encrypted[..^1] }) {
            File.WriteAllBytes(main, invalid);
            try { PlayerReader.Read(main, null, CancellationToken.None); throw new Exception("Invalid primary accepted"); }
            catch (InvalidDataException) { }
        }
    }

    private static byte[] Primary(string name, int version = 279)
    {
        using var plain = new MemoryStream();
        using var w = new BinaryWriter(plain);
        void Byte(int n) => w.Write((byte)n);
        w.Write(version); w.Write("relogic"u8); Byte(3); w.Write(91); w.Write(1L); w.Write(name);
        Byte(2); w.Write(1_302_620_123_456L); w.Write(22); Byte(6); Byte(8); Byte(2); Byte(3); Byte(7);
        w.Write(432); w.Write(600); w.Write(121); w.Write(320);
        for (int i = 0; i < 11; i++) Byte(i % 2);
        w.Write(12000); w.Write(6); w.Write(8);
        for (int i = 1; i <= 21; i++) Byte(i);
        for (int i = 0; i < 20; i++) { w.Write(i == 5 ? 493 : 0); Byte(8); }
        for (int i = 0; i < 10; i++) { w.Write(i == 2 ? 1007 : 0); Byte(0); }
        for (int i = 0; i < 58; i++) {
            w.Write(i == 0 ? 1 : i == 57 ? 40 : 0); w.Write(i == 0 ? 1 : i == 57 ? 9999 : 0); Byte(3); w.Write(i == 0);
        }
        for (int i = 0; i < 5; i++) { w.Write(800 + i); Byte(0); w.Write(900 + i); Byte(0); }
        for (int b = 1; b <= 4; b++) for (int i = 0; i < 40; i++) {
            w.Write(i == 39 ? b * 100 : 0); w.Write(i == 39 ? 17 : 0); Byte(4); if (b == 4) w.Write(i == 39);
        }
        Byte(5); w.Write(12345);
        using var aes = Aes.Create();
        aes.Key = Encoding.Unicode.GetBytes("h3y_gUyZ");
        return aes.EncryptCbc(plain.ToArray(), aes.Key, PaddingMode.PKCS7);
    }

    private static byte[] Compress(byte[] bytes)
    {
        using var output = new MemoryStream();
        using (var gzip = new GZipStream(output, CompressionMode.Compress, true)) gzip.Write(bytes);
        return output.ToArray();
    }

    private static byte[] Tags(Action<TagWriter> body)
    {
        using var stream = new MemoryStream();
        var t = new TagWriter(stream);
        t.Field(10, ""); body(t); t.End();
        return stream.ToArray();
    }

    private sealed class TagWriter(Stream stream)
    {
        public void Byte(int n) => stream.WriteByte((byte)n);
        public void End() => Byte(0);
        public void Int(int n) { Span<byte> bytes = stackalloc byte[4]; BinaryPrimitives.WriteInt32BigEndian(bytes, n); stream.Write(bytes); }
        public void Text(string value) { var b = Encoding.UTF8.GetBytes(value); Byte(b.Length >> 8); Byte(b.Length); stream.Write(b); }
        public void Field(int kind, string key) { Byte(kind); Text(key); }
        public void List(string key, int count, int kind = 10) { Field(9, key); Byte(kind); Int(count); }
        public void Str(string key, string value) { Field(8, key); Text(value); }
        public void Slot(int n) { Field(2, "slot"); Byte(n >> 8); Byte(n); }
        public void Item(string name, int slot = -1, int stack = 1)
        {
            if (slot >= 0) Slot(slot);
            Str("mod", "Demo"); Str("name", name); Field(1, "fav"); Byte(1);
            if (stack > 1) { Field(3, "stack"); Int(stack); }
            Str("modPrefixMod", "Demo"); Str("modPrefixName", "Bright"); End();
        }
    }
}
