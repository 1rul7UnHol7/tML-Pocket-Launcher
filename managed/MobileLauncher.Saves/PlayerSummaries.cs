using System.Text.Json;
using System.Text.Json.Nodes;

namespace MobileLauncher.Saves;

public static partial class Library
{
    // SaveService serializes requests and replaces this assembly context on runtime or instance
    // changes. Retain only the previous list's base cards, never a Player, snapshot or staged path.
    private sealed record PlayerRevision(string? Culture, bool WithArt, string Primary, string Sidecar);
    private sealed record PlayerSummary(PlayerRevision Revision, JsonObject Card, byte[]? Gear);
    private static Dictionary<string, PlayerSummary> previousSummaries = new();

    private static PlayerRevision? ReadRevision(string path, bool withArt)
    {
        try
        {
            var companion = Path.ChangeExtension(path, ".tplr");
            // A restored timestamp must not hide an edited player. Avoid an extra large-file
            // read for unusually big mod saves; those take the ordinary inspection path.
            var primary = Hash(path, 2L << 20);
            var sidecar = File.Exists(companion) ? Hash(companion, 2L << 20) : "";
            return new PlayerRevision(loadedCulture, withArt, primary, sidecar);
        }
        catch (Exception) { return null; }
    }

    private static JsonObject PlayerListEntry(string path, Lazy<string> modStamp, ModArtwork? artwork,
        Dictionary<string, PlayerSummary> next)
    {
        var revision = next.Count < 256 ? ReadRevision(path, artwork != null) : null;
        JsonObject card;
        JsonArray? gear;
        if (revision != null && previousSummaries.TryGetValue(path, out var saved) && saved.Revision == revision)
        {
            card = saved.Card.DeepClone().AsObject();
            gear = saved.Gear == null ? null : JsonNode.Parse(saved.Gear)!.AsArray();
            next[path] = saved;
        }
        else
        {
            gear = artwork == null ? null : new JsonArray();
            card = Inspect(path, true, false, listGear: gear);
            if (revision != null && card["partial"] == null)
            {
                // Only armor and extra accessory slots participate in list artwork. Resolve
                // mutates the items, so keep a bounded, independent copy before resolving.
                byte[]? bytes = null;
                if (gear is { Count: > 0 })
                {
                    for (int i = 0; i < gear.Count; i++)
                        if (i is not (1 or 9 or 10)) gear[i] = null;
                    bytes = JsonSerializer.SerializeToUtf8Bytes(gear);
                }
                if (bytes == null || bytes.Length <= 8192)
                    next[path] = new PlayerSummary(revision, card.DeepClone().AsObject(), bytes);
            }
        }

        if (gear is { Count: > 0 }) artwork?.Resolve(card, gear, -1);
        MergeSnapshot(path, card, null, modStamp, revision);
        return card;
    }
}
