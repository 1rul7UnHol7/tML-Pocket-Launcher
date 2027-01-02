using System.IO.Compression;
using System.Text.Json.Nodes;
using System.Security.Cryptography;
using System.Text;
using MobileLauncher.Stores.Saves;

// dotnet run -c Release --project scripts/checks/LauncherSaves -- <tML folder> <sample.plr> <sample.wld>
if (args.Length != 3) throw new ArgumentException("Expected tModLoader directory, .plr and .wld fixtures.");
var scratch = Directory.CreateTempSubdirectory("launcher-saves-");
try
{
    AssemblyResolutionChecks.Run(scratch.CreateSubdirectory("resolution"));
    foreach (var player in new[] { true, false })
    {
        var source = Path.GetFullPath(args[player ? 1 : 2]);
        var stage = scratch.CreateSubdirectory(player ? "player-import" : "world-import");
        var root = scratch.CreateSubdirectory("instance");
        File.Copy(source, Path.Combine(stage.FullName, Path.GetFileName(source)));
        var sidecar = Path.ChangeExtension(source, player ? ".tplr" : ".twld");
        if (File.Exists(sidecar)) File.Copy(sidecar, Path.Combine(stage.FullName, Path.GetFileName(sidecar)));
        var request = new JsonObject {
            ["language"] = "zh", ["root"] = root.FullName, ["stage"] = stage.FullName, ["player"] = player,
            ["game"] = Path.GetFullPath(args[0])
        };
        if (player)
        {
            request["artStage"] = scratch.CreateSubdirectory("art").FullName;
            request["bank"] = 1;
        }
        JsonObject Call(string action)
        {
            request["action"] = action;
            return SaveService.Run(request);
        }
        JsonNode Single() => Call("list")["entries"]!.AsArray().Single()!.DeepClone();
        void MustReject(string action)
        {
            try { Call(action); }
            catch (IOException) { return; }
            throw new Exception($"Expected {action} to fail.");
        }

        if (player && OperatingSystem.IsWindows())
        {
            // Deny the staging copy before the plan is published.
            var failed = scratch.CreateSubdirectory("failed-import");
            request["root"] = failed.FullName;
            var locked = Path.Combine(stage.FullName, "locked.map");
            using (File.Open(locked, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                MustReject("import");
            var transaction = Path.Combine(failed.FullName, ".individual-save-transaction");
            if (!Directory.Exists(transaction) || File.Exists(Path.Combine(transaction, "plan")) ||
                Directory.Exists(Path.Combine(failed.FullName, "Players", Path.GetFileNameWithoutExtension(source))))
                throw new Exception("Map staging failure left an unexpected transaction or live folder.");
            File.Delete(locked);
            request["root"] = root.FullName;
        }
        Call("import");
        var entry = Single();
        if (entry["canRename"]?.GetValue<bool>() != true) throw new Exception("Missing rename action.");
        request["entry"] = entry;
        var detail = Call("details");
        var map = Path.Combine(stage.FullName, "map.rgba");
        if (player ? detail["groups"]!.AsArray().Count != 12 :
            new FileInfo(map).Length != 4L * detail["width"]!.GetValue<int>() * detail["height"]!.GetValue<int>())
            throw new Exception("Missing player storage or world map.");
        if (player && !Call("list")["containers"]![0]!.ToString().Contains(LocaleFixtures.Get("Pig"))) throw new Exception("Missing game item names.");
        if (player)
        {
            var banks = detail["groups"]!.AsArray();
            Console.WriteLine($"Storage and equipment counts: {string.Join(", ", banks.Select(b => b!.AsArray().Count))}");
            foreach (int i in new[] { 1, 2, 3, 4, 9, 10, 11 })
                if (banks[i]!.AsArray().Any(item => item!["location"] == null || item["section"] == null))
                    throw new Exception("Missing equipment group or slot.");
            if (banks[0]!.AsArray().Any(item => item!["slot"]!.GetValue<int>() >= 58))
                throw new Exception("Mouse item shown as inventory.");
            request["language"] = "en";
            if (Call("list")["containers"]![0]!.ToString() != "Piggy Bank") throw new Exception("Stale item language.");
            request["language"] = "zh";

            // Exercise the snapshot path even with a fresh character that has nothing equipped.
            string Hash(string file) => Convert.ToHexStringLower(SHA256.HashData(File.ReadAllBytes(file)));
            var preview = root.CreateSubdirectory(Path.Combine(".player-previews", Path.GetFileName(source)));
            var snapshot = new JsonObject {
                ["plrHash"] = Hash(source), ["tplrHash"] = File.Exists(sidecar) ? Hash(sidecar) : "",
                ["modsHash"] = Convert.ToHexStringLower(SHA256.HashData("\n"u8)), ["setBonus"] = "Example bonus",
                ["language"] = "zh-Hans",
                ["items"] = new JsonArray(
                    new JsonObject { ["slot"] = 0, ["bank"] = 5, ["stack"] = 1, ["id"] = 4111, ["name"] = "Example helm",
                        ["tip"] = "Example tooltip", ["mod"] = "Example mod" },
                    new JsonObject { ["slot"] = 3, ["bank"] = 5, ["stack"] = 1, ["id"] = 4112, ["name"] = "Example wings",
                        ["wing"] = true, ["hidden"] = true },
                    new JsonObject { ["slot"] = 39, ["bank"] = 3, ["stack"] = 8, ["id"] = 4113, ["name"] = "Void slot" })
            };
            var capture = Path.Combine(preview.FullName, "snapshot.json");
            File.WriteAllText(capture, snapshot.ToJsonString());
            var captured = Call("details")["groups"]!.AsArray();
            var armor = captured[1]!.AsArray().OfType<JsonObject>().Single(i => i["slot"]!.GetValue<int>() == 0);
            var wing = captured[1]!.AsArray().OfType<JsonObject>().Single(i => i["slot"]!.GetValue<int>() == 3);
            if (armor["bonus"]?.ToString() != "Example bonus" || armor["section"]?.ToString() != "Armor" ||
                wing["hidden"]?.GetValue<bool>() != true || wing["wing"]?.GetValue<bool>() != true ||
                !captured[8]!.AsArray().Any(i => i!["name"]?.ToString() == "Void slot"))
                throw new Exception("Incomplete equipment or wrong storage bank.");
            // Only the language changes. Keep the same save, mod fingerprint and capture on disk.
            var catalog = Path.Combine(preview.Parent!.FullName, "item-text.tsv");
            string Encode(string value) => Convert.ToBase64String(Encoding.UTF8.GetBytes(value));
            var inventory = banks[0]!.AsArray().OfType<JsonObject>().FirstOrDefault(i => i["id"] != null);
            var header = $"v1\t{snapshot["modsHash"]}";
            var row = $"\nTerraria/{inventory?["id"]}\t7\t{Encode("Catalog name")}\t{Encode("Catalog tip")}\n";
            File.WriteAllText(catalog, header + "\tZH_hans" + row);
            File.WriteAllText(Path.Combine(preview.Parent.FullName, "equipment.tsv"), header + "\n");
            void CheckPreview(bool localized)
            {
                var data = Call("details");
                var groups = data["groups"]!.AsArray();
                var head = groups[1]!.AsArray().OfType<JsonObject>().Single(i => i["slot"]!.GetValue<int>() == 0);
                var wings = groups[1]!.AsArray().OfType<JsonObject>().Single(i => i["slot"]!.GetValue<int>() == 3);
                if (data["snapshot"] == null || data["catalog"] == null || wings["hidden"]?.GetValue<bool>() != true ||
                    (head["name"]?.ToString() == "Example helm") != localized ||
                    (head["tip"]?.ToString() == "Example tooltip") != localized ||
                    (head["mod"]?.ToString() == "Example mod") != localized ||
                    (head["bonus"]?.ToString() == "Example bonus") != localized)
                    throw new Exception("Snapshot text or neutral equipment data did not follow the requested language.");
                if (inventory != null)
                {
                    var slot = groups[0]!.AsArray().OfType<JsonObject>().Single(i => i["slot"]!.ToString() == inventory["slot"]!.ToString());
                    if ((slot["name"]?.ToString() == "Catalog name") != localized ||
                        (slot["tip"]?.ToString() == "Catalog tip") != localized)
                        throw new Exception("Stale or missing catalog text.");
                }
            }
            CheckPreview(true);
            request["language"] = "en";
            CheckPreview(false);
            request["language"] = "zh";
            CheckPreview(true);
            snapshot.Remove("language");
            File.WriteAllText(capture, snapshot.ToJsonString());
            File.WriteAllText(catalog, header + row);
            CheckPreview(false);
            Console.WriteLine($"Preview language switch OK (catalog item tested: {inventory != null})");
            // A later request on the same instance must see changes to the enabled mods.
            var enabled = Path.Combine(root.CreateSubdirectory("Mods").FullName, "enabled.json");
            File.WriteAllText(enabled, "[]");
            if (Single()["snapshot"] != null) throw new Exception("Reused a mod fingerprint across requests.");
            File.Delete(enabled);
            if (Single()["snapshot"]?.GetValue<bool>() != true) throw new Exception("Snapshot did not recover after restoring mods.");
            // Mutate only the imported scratch copy. Preserve length and time to exercise
            // content-based invalidation on both the action response and the next list.
            var imported = Path.Combine(root.FullName, "Players", Path.GetFileName(source));
            var original = File.ReadAllBytes(imported);
            var modified = File.GetLastWriteTimeUtc(imported);
            File.WriteAllBytes(imported, new byte[original.Length]);
            File.SetLastWriteTimeUtc(imported, modified);
            var damaged = Call("favorite")["entries"]!.AsArray().Single()!;
            if (damaged["unreadable"]?.GetValue<bool>() != true || damaged["snapshot"] != null)
                throw new Exception("Reused a player summary after in-place damage.");
            File.WriteAllBytes(imported, original);
            File.SetLastWriteTimeUtc(imported, modified);
            var repaired = Call("favorite")["entries"]!.AsArray().Single()!;
            if (repaired["favorite"]!.GetValue<bool>() || repaired["snapshot"]?.GetValue<bool>() != true)
                throw new Exception("Failed to refresh a repaired player or favorite.");
            repaired["name"] = "changed by caller";
            if (Single()["name"]!.ToString() != entry["name"]!.ToString())
                throw new Exception("Response mutation changed the next summary.");
            var companion = Path.ChangeExtension(imported, ".tplr");
            var prior = File.Exists(companion) ? File.ReadAllBytes(companion) : null;
            File.WriteAllBytes(companion, [1, 2, 3]);
            var incomplete = Single();
            if (incomplete["partial"]?.GetValue<bool>() != true || incomplete["snapshot"] != null)
                throw new Exception("Stale player companion data.");
            if (prior == null) File.Delete(companion);
            else File.WriteAllBytes(companion, prior);
            if (Single()["snapshot"]?.GetValue<bool>() != true) throw new Exception("Companion repair was ignored.");
            snapshot["modsHash"] = "stale";
            File.WriteAllText(capture, snapshot.ToJsonString());
            if (Single()["snapshot"] != null) throw new Exception("Accepted stale snapshot.");
        }
        else
        {
            if (detail["spawnX"]!.GetValue<double>() is <= 0 or >= 1 ||
                detail["spawnY"]!.GetValue<double>() is <= 0 or >= 1) throw new Exception("Invalid spawn point.");
            Console.WriteLine($"Map {detail["width"]} × {detail["height"]}, partial={detail["partial"] ?? false}");
            File.Delete(map);
        }
        if (detail["partial"]?.GetValue<bool>() == true) throw new Exception("Unexpected incomplete mod data.");
        MustReject("import");
        request["name"] = LocaleFixtures.Get("PlayerName");
        Call("rename");
        MustReject("favorite"); // old stamp
        request["entry"] = Single();
        if (Call("details")["name"]!.ToString() != LocaleFixtures.Get("PlayerName")) throw new Exception("Rename failed.");
        Call("favorite");
        request["entries"] = new JsonArray(Single());
        MustReject("delete");
        // A broken favorites file must never be mistaken for a fresh, empty one.
        var stars = Path.Combine(root.FullName, "favorites.json");
        var valid = File.ReadAllBytes(stars);
        var group = player ? "Player" : "World";
        var live = Path.Combine(root.FullName, group + "s", Path.GetFileName(source));
        var beforeDamage = SHA256.HashData(File.ReadAllBytes(live));
        request["legacyStars"] = new JsonArray(live);
        foreach (var damaged in new[] { "{", "null", "[]", $"{{\"{group}\":[]}}",
            $"{{\"{group}\":null}}", $"{{\"{group}\":{{\"bad\":1}}}}",
            $"{{\"{group}\":{{\"bad\":null}}}}", $"{{\"{group}\":{{}},\"{group}\":{{}}}}" })
        {
            File.WriteAllText(stars, damaged);
            if (!player) File.Delete(map); // Each world detail request needs a fresh scratch map.
            var listing = Call("list");
            if (listing["favoritesUnavailable"]?.GetValue<bool>() != true || listing["migratedStars"] != null ||
                listing["entries"]!.AsArray().Single()!["name"]!.ToString() != LocaleFixtures.Get("PlayerName") ||
                Call("details")["name"]!.ToString() != LocaleFixtures.Get("PlayerName"))
                throw new Exception("Favorites damage hid a valid save or acknowledged a migration.");
            MustReject("favorite");
            MustReject("rename");
            MustReject("delete");
            if (File.ReadAllText(stars) != damaged || !SHA256.HashData(File.ReadAllBytes(live)).SequenceEqual(beforeDamage))
                throw new Exception("Damaged favorites or protected save changed.");
        }
        request.Remove("legacyStars");
        File.WriteAllBytes(stars, valid);
        if (!Single()["favorite"]!.GetValue<bool>()) throw new Exception("Favorites did not recover.");
        MustReject("delete");
        Console.WriteLine($"{group} favorites damage and recovery OK");
        Call("favorite");
        Call("delete");
        if (Call("list")["entries"]!.AsArray().Count != 0) throw new Exception("Delete failed.");
        var archiveStage = scratch.CreateSubdirectory(player ? "players-zip" : "worlds-zip");
        var family = player ? "Players" : "Worlds";
        var baseName = Path.GetFileNameWithoutExtension(source);
        var saved = Path.Combine(root.FullName, family, Path.GetFileName(source));
        using (var zip = ZipFile.Open(Path.Combine(archiveStage.FullName, "saves.zip"), ZipArchiveMode.Create))
        {
            zip.CreateEntryFromFile(source, $"backup/{family}/{Path.GetFileName(source)}");
            if (File.Exists(sidecar)) zip.CreateEntryFromFile(sidecar, $"backup/{family}/{Path.GetFileName(sidecar)}");
            if (player) zip.CreateEntry($"backup/Players/{baseName}/test.map");
        }
        request["stage"] = archiveStage.FullName;
        Call("import");
        if (!File.Exists(saved) || (player && !File.Exists(Path.Combine(root.FullName, family, baseName, "test.map"))))
            throw new Exception("Archive selection lost a save or map.");
        var before = SHA256.HashData(File.ReadAllBytes(saved));
        request["stage"] = stage.FullName;
        MustReject("import");
        if (!before.SequenceEqual(SHA256.HashData(File.ReadAllBytes(saved)))) throw new Exception("Overwrote existing save.");
        request["legacyStars"] = new JsonArray(saved, Path.Combine(scratch.FullName, "other", Path.GetFileName(source)));
        var migrated = Call("list");
        request.Remove("legacyStars");
        if (migrated["migratedStars"]!.AsArray().Count != 1 || Single()["favorite"]?.GetValue<bool>() != true)
            throw new Exception("Favorite migration was not scoped to this instance.");
        request["entry"] = Single();
        Call("favorite");
        request["entries"] = new JsonArray(Single());
        Call("delete");

        var nested = scratch.CreateSubdirectory(player ? "players-tree" : "worlds-tree");
        var child = nested.CreateSubdirectory(family);
        File.Copy(source, Path.Combine(child.FullName, Path.GetFileName(source)));
        request["stage"] = nested.FullName;
        Call("import");
        if (!File.Exists(saved)) throw new Exception("Folder selection lost the save.");
        Console.WriteLine(player ? "Players OK (files, ZIP, folder, favorites)" : "Worlds OK (files, ZIP, folder, favorites)");
    }
}
finally
{
    scratch.Delete(true);
}
