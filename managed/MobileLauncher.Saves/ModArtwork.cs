using System.Reflection;
using System.Text.Json.Nodes;
using Terraria.ModLoader.Core;

namespace MobileLauncher.Saves;

public static partial class Library
{
    // TmodFile opens the package as data. The launcher never instantiates mod classes.
    private sealed class ModArtwork(string root, string? stage)
    {
        private readonly Dictionary<string, string?> files = new(StringComparer.OrdinalIgnoreCase);
        private int remaining = 24 << 20;

        public void Resolve(JsonObject card, JsonArray groups, int bank)
        {
            if (stage == null) return;
            var requests = new List<(JsonObject target, string field, string mod, string name)>();
            // Resolve functional gear before vanity gear, including tML's extra slots.
            var vanity = groups[1]!.AsArray().OfType<JsonObject>().Where(i => i["slot"]!.GetValue<int>() >= 10)
                .Select(i => i["slot"]!.GetValue<int>() - 10).ToHashSet();
            var extraVanity = groups[10]!.AsArray().OfType<JsonObject>().Select(i => i["slot"]!.GetValue<int>()).ToHashSet();
            foreach (int slot in new[] { 1, 9, 10 })
            {
                foreach (var item in groups[slot]!.AsArray().OfType<JsonObject>())
                {
                    string? mod = item["mod"]?.ToString();
                    if (string.IsNullOrEmpty(mod)) continue;
                    int pos = item["slot"]!.GetValue<int>();
                    if (item["internalName"]?.ToString() is not { Length: > 0 } name) continue;
                    if (slot == 1 && pos % 10 <= 2)
                    {
                        if (vanity.Contains(pos)) continue;
                        string part = new[] { "Head", "Body", "Legs" }[pos % 10];
                        requests.Add((card, part + "Image", mod, name + "_" + part));
                        if (part == "Body") requests.Add((card, "ArmsImage", mod, name + "_Arms"));
                    }
                    else
                    {
                        requests.Add((item, "wingImage", mod, name + "_Wings"));
                        if (item["hidden"]?.GetValue<bool>() == true ||
                            (slot == 1 && vanity.Contains(pos)) || (slot == 9 && extraVanity.Contains(pos))) continue;
                        foreach (var layer in new[] { "Back", "Shoes", "Waist", "Neck", "Face", "Shield", "Front" })
                            requests.Add((card, layer + "Image", mod, name + "_" + layer));
                    }
                }
            }
            if (bank >= 0 && bank < groups.Count)
            {
                foreach (int i in bank == 1 ? new[] { 1, 2, 3, 4, 9, 10, 11 } : new[] { bank })
                foreach (var item in groups[i]!.AsArray().OfType<JsonObject>())
                    if (item["image"] == null && item["mod"] != null && item["internalName"] != null)
                        requests.Add((item, "image", item["mod"]!.ToString(), item["internalName"]!.ToString()));
            }
            foreach (var set in requests.GroupBy(r => r.mod, StringComparer.OrdinalIgnoreCase))
            {
                if (!SafeName(set.Key) || remaining <= 0) continue;
                try
                {
                    string directory = Path.Combine(root, "Mods");
                    string file = Path.Combine(directory, set.Key + ".tmod");
                    if (!File.Exists(file)) continue;
                    NoLink(directory);
                    NoLink(file);
                    var mod = (TmodFile)Activator.CreateInstance(typeof(TmodFile),
                        BindingFlags.Instance | BindingFlags.NonPublic | BindingFlags.Public, null, [file, null, null], null)!;
                    using var lease = mod.Open();
                    var images = mod.GetFileNames().Where(n => Path.GetExtension(n).ToLowerInvariant() is ".png" or ".rawimg" or ".webp")
                        .ToLookup(Path.GetFileNameWithoutExtension, StringComparer.OrdinalIgnoreCase);
                    foreach (var (target, field, _, name) in set)
                    {
                        string key = set.Key + "/" + name;
                        if (!files.TryGetValue(key, out var local))
                        {
                            string? asset = images[name].OrderByDescending(n => n.Contains("Items/", StringComparison.OrdinalIgnoreCase)).FirstOrDefault();
                            if (asset != null && remaining > 0)
                            {
                                using var input = mod.GetStream(asset);
                                using var bytes = new MemoryStream();
                                byte[] buffer = new byte[16384];
                                int count;
                                while ((count = input.Read(buffer)) > 0) {
                                    if (bytes.Length + count > Math.Min(remaining, 4 << 20)) throw new InvalidDataException();
                                    bytes.Write(buffer, 0, count);
                                }
                                local = Path.Combine(stage, Guid.NewGuid().ToString("N") + Path.GetExtension(asset));
                                File.WriteAllBytes(local, bytes.ToArray());
                                remaining -= (int)bytes.Length;
                            }
                            files[key] = local;
                        }
                        if (local != null) target[field] = local;
                    }
                }
                catch (Exception) { /* Missing package art uses the original text/icon fallback. */ }
            }
            foreach (var (target, field, _, name) in requests)
            {
                if (field != "wingImage" || target[field] == null) continue;
                target["wing"] = true;
                int slot = target["mod"]!.ToString().Equals("CalamityMod", StringComparison.OrdinalIgnoreCase) &&
                    name.Equals("WingsofRebirth_Wings", StringComparison.OrdinalIgnoreCase) ? -9 : -4;
                card["trialWingsImage"] = target[field]!.ToString();
                card["trialWings"] = slot;
                if (target["hidden"]?.GetValue<bool>() != true)
                {
                    card["wingsImage"] = target[field]!.ToString();
                    card["wings"] = slot;
                }
            }
        }
    }
}
