using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using SteamKit2;
using SteamKit2.Internal;

namespace MobileLauncher.Stores.Workshop;

internal sealed record WorkshopQuery(uint AppId, string Sort, uint Page, uint PageSize, string? Search = null, string? Category = null, string? Version = null, string? Language = null, uint Days = 90);

internal static partial class WorkshopService
{
    private const long MaximumFileSize = 1024L * 1024 * 1024;
    private static readonly HashSet<uint> SupportedApps = [105600, 1281930];
    private static readonly Dictionary<string, uint> SortTypes = new(StringComparer.Ordinal)
    {
        ["popular"] = 3,
        ["highestRated"] = 0,
        ["newest"] = 1,
        ["updated"] = 19,
        ["subscriptions"] = 12,
        ["playtimeTrend"] = 13,
        ["averagePlaytimeTrend"] = 15,
        ["totalPlaytime"] = 14,
        ["averagePlaytime"] = 16,
        ["sessionsTrend"] = 17,
        ["totalSessions"] = 18,
    };

    private static readonly HashSet<uint> SupportedDayRanges = [0, 1, 7, 30, 90, 180, 365];

    internal static CPublishedFile_QueryFiles_Request BuildQueryRequest(WorkshopQuery query)
    {
        if (!SupportedApps.Contains(query.AppId)) throw new ArgumentOutOfRangeException(nameof(query.AppId), "Unsupported Steam Workshop app.");
        if (!SortTypes.TryGetValue(query.Sort, out var queryType)) throw new ArgumentException("Unsupported Workshop sort order.", nameof(query.Sort));
        if (query.Page is < 1 or > 100_000) throw new ArgumentOutOfRangeException(nameof(query.Page));
        if (query.PageSize is < 1 or > 30) throw new ArgumentOutOfRangeException(nameof(query.PageSize));
        if (!SupportedDayRanges.Contains(query.Days)) throw new ArgumentOutOfRangeException(nameof(query.Days));
        if (query.Search?.Length > 256) throw new ArgumentException("The search query is too long.", nameof(query.Search));
        if (query.Category?.Length > 128) throw new ArgumentException("The category tag is too long.", nameof(query.Category));
        if (query.Version is not null && (query.AppId != 1281930 || query.Version is not ("1.3" or "1.4.3" or "1.4.4" or "1.4.4-Transitive")))
            throw new ArgumentException("Unsupported tModLoader version tag.", nameof(query.Version));
        if (query.Language is not null && (query.AppId != 1281930 || !ModLanguages.Contains(query.Language)))
            throw new ArgumentException("Unsupported tModLoader language tag.", nameof(query.Language));

        var hasSearch = !string.IsNullOrWhiteSpace(query.Search);
        var request = new CPublishedFile_QueryFiles_Request
        {
            // Default text search uses RankedByTotalUniqueSubscriptions (12) across all time so popular real mods
            // (Calamity, Magic Storage, BetterZoom, etc.) always surface above 0-sub clones; explicit sorts are honored.
            query_type = (hasSearch && query.Sort == "popular") ? 12u : queryType,
            days = hasSearch ? 0u : query.Days,
            page = query.Page,
            numperpage = query.PageSize,
            creator_appid = query.AppId,
            appid = query.AppId,
            filetype = 0,
            return_vote_data = true,
            return_tags = true,
            return_kv_tags = true,
            return_previews = true,
            return_metadata = true,
            return_short_description = true,
            search_text = query.Search?.Trim() ?? ""
        };
        // Terraria publishes per-category tags. Match the union to keep paging and totals on Steam.
        string[]? categoryGroup = (query.AppId, query.Category) switch
        {
            (105600, "@terraria-packs") => ["From Terraria Mods", "Popular Culture", "Fun/Silly", "Music", "Language/Translations", "High Resolution", "Overhaul", "Tweaks", "Other Packs"],
            (105600, "@terraria-worlds") => ["Adventure Worlds", "Golf Worlds", "All Items Worlds", "Starter Worlds", "Journey Worlds", "Classic Worlds", "Expert Worlds", "Master Worlds", "Challenge Worlds", "Corruption Worlds", "Crimson Worlds", "Small Worlds", "Medium Worlds", "Large Worlds", "Other Worlds"],
            _ => null,
        };
        if (categoryGroup is not null)
        {
            request.match_all_tags = false;
            request.requiredtags.AddRange(categoryGroup);
        }
        else if (!string.IsNullOrWhiteSpace(query.Category)) request.requiredtags.Add(query.Category.Trim());
        if (query.Version is not null) request.requiredtags.Add(query.Version);
        if (query.Language is not null) request.requiredtags.Add(query.Language);
        return request;
    }

    private static readonly HashSet<string> ModLanguages = new(StringComparer.Ordinal)
    {
        "English", "German", "Italian", "French", "Spanish", "Russian", "Chinese", "Portuguese", "Polish"
    };

    private static readonly Regex StripColorForSearch = new(@"\[c/[0-9a-fA-F]{6,8}:([^\]]*)\]", RegexOptions.Compiled | RegexOptions.IgnoreCase);
    private static readonly Regex CompactNonWord = new(@"[\p{P}\p{Z}\s]+", RegexOptions.Compiled);

    private static double SearchRelevanceScore(PublishedFileDetails item, string term, string compactTerm, string[] tokens)
    {
        var rawTitle = StripColorForSearch.Replace(item.title ?? "", "$1").ToLowerInvariant().Trim();
        var compactTitle = CompactNonWord.Replace(rawTitle, "");
        var internalName = (item.kvtags?.FirstOrDefault(t => t.key.Equals("name", StringComparison.OrdinalIgnoreCase))?.value ?? "")
            .ToLowerInvariant().Trim();
        var compactInternal = CompactNonWord.Replace(internalName, "");

        double titleScore;
        if (rawTitle == term || (compactTerm.Length > 0 && (compactTitle == compactTerm || compactInternal == compactTerm)))
            titleScore = 50.0;
        else if (compactTerm.Length > 0 && (compactTitle.StartsWith(compactTerm, StringComparison.Ordinal) || rawTitle.StartsWith(term, StringComparison.Ordinal) || compactInternal.StartsWith(compactTerm, StringComparison.Ordinal)))
            titleScore = 40.0;
        else if (tokens.Length > 0 && tokens.All(tok => rawTitle.Contains(tok, StringComparison.Ordinal)))
            titleScore = 30.0;
        else if (compactTerm.Length > 0 && (compactTitle.Contains(compactTerm, StringComparison.Ordinal) || compactInternal.Contains(compactTerm, StringComparison.Ordinal)))
            titleScore = 20.0;
        else
            titleScore = 0.0;

        var subs = item.subscriptions;
        var votes = item.vote_data?.votes_up ?? 0;
        return titleScore + Math.Log(1.0 + subs) * 3.5 + Math.Log(1.0 + votes) * 1.5;
    }

    internal static async Task<JsonObject> QueryAsync(SteamClient client, WorkshopQuery query, CancellationToken ct)
    {
        var unified = client.GetHandler<SteamUnifiedMessages>() ?? throw new IOException("Steam Workshop is unavailable.");
        var service = unified.CreateService<PublishedFile>();
        var hasSearch = !string.IsNullOrWhiteSpace(query.Search);

        // On default page-1 search, merge RankedByTotalUniqueSubscriptions (12) + RankedByTextSearch (11)
        // so both flagship mods (Calamity, Magic Storage, BetterZoom) and exact-title niche mods appear accurately.
        if (hasSearch && query.Sort == "popular" && query.Page == 1)
        {
            var subReq = BuildQueryRequest(query with { PageSize = 30 });
            subReq.query_type = 12u;
            subReq.days = 0u;
            var textReq = BuildQueryRequest(query with { PageSize = 30 });
            textReq.query_type = 11u;
            textReq.days = 0u;

            var subTask = service.QueryFiles(subReq).ToTask().WaitAsync(ct);
            var textTask = service.QueryFiles(textReq).ToTask().WaitAsync(ct);
            await Task.WhenAll(subTask, textTask);
            var subResp = subTask.Result;
            var textResp = textTask.Result;
            if (subResp.Result != EResult.OK && textResp.Result != EResult.OK)
                throw new IOException($"Steam Workshop query failed: {subResp.Result}");

            var merged = new Dictionary<ulong, PublishedFileDetails>();
            if (subResp.Result == EResult.OK)
                foreach (var d in subResp.Body.publishedfiledetails)
                    merged.TryAdd(d.publishedfileid, d);
            if (textResp.Result == EResult.OK)
                foreach (var d in textResp.Body.publishedfiledetails)
                    merged.TryAdd(d.publishedfileid, d);

            var term = query.Search!.Trim().ToLowerInvariant();
            var compactTerm = CompactNonWord.Replace(term, "");
            var tokens = term.Split(' ', StringSplitOptions.RemoveEmptyEntries);
            var ranked = merged.Values
                .OrderByDescending(d => SearchRelevanceScore(d, term, compactTerm, tokens))
                .ThenByDescending(d => d.subscriptions)
                .ToList();

            var items = new JsonArray();
            foreach (var item in ranked)
                items.Add(MapItem(query.AppId, item));
            var total = Math.Max(
                subResp.Result == EResult.OK ? subResp.Body.total : 0u,
                textResp.Result == EResult.OK ? textResp.Body.total : 0u);
            return new JsonObject
            {
                ["appId"] = query.AppId,
                ["items"] = items,
                ["total"] = total,
                ["nextCursor"] = "*"
            };
        }

        var response = await service.QueryFiles(BuildQueryRequest(query)).ToTask().WaitAsync(ct);
        if (response.Result != EResult.OK) throw new IOException($"Steam Workshop query failed: {response.Result}");

        var outItems = new JsonArray();
        foreach (var item in response.Body.publishedfiledetails)
            outItems.Add(MapItem(query.AppId, item));
        return new JsonObject
        {
            ["appId"] = query.AppId,
            ["items"] = outItems,
            ["total"] = response.Body.total,
            ["nextCursor"] = string.IsNullOrEmpty(response.Body.next_cursor) ? "*" : response.Body.next_cursor
        };
    }

    internal static async Task<PublishedFileDetails?> FindModAsync(SteamClient client, string name, CancellationToken ct)
    {
        if (name.Length is < 1 or > 128) throw new ArgumentException("Invalid mod name.");
        var service = client.GetHandler<SteamUnifiedMessages>()!.CreateService<PublishedFile>();
        var request = new CPublishedFile_QueryFiles_Request {
            appid = 1281930, creator_appid = 1281930, page = 1, numperpage = 2,
            filetype = 0, return_details = true, return_kv_tags = true, return_metadata = true,
            return_previews = true, return_vote_data = true
        };
        request.required_kv_tags.Add(new() { key = "name", value = name });
        var response = await service.QueryFiles(request).ToTask().WaitAsync(ct);
        if (response.Result != EResult.OK) throw new IOException($"Steam Workshop query failed: {response.Result}");
        if (response.Body.total > 1 || response.Body.publishedfiledetails.Count != 1) return null;
        var item = response.Body.publishedfiledetails[0];
        if (item.publishedfileid != 0 && (item.consumer_appid == 0 || item.kvtags.Count == 0))
            item = await GetDetailsAsync(client, 1281930, item.publishedfileid, ct);
        return item.consumer_appid == 1281930 && item.publishedfileid != 0 && !item.banned &&
            item.kvtags.Any(tag => tag.key == "name" && tag.value == name) ? item : null;
    }

    internal static async Task<JsonObject> CheckModsAsync(SteamClient client, JsonArray mods, CancellationToken ct)
    {
        if (mods.Count is < 1 or > 8) throw new ArgumentException("Each batch can check between 1 and 8 mods.");
        var results = new JsonObject();
        var entries = mods.Select(m => m!.AsObject()).ToList();
        foreach (var mod in entries)
            results[mod["id"]!.GetValue<string>()] = null;

        using var gate = new SemaphoreSlim(4, 4);
        var tasks = entries.Select(async mod =>
        {
            var name = mod["id"]!.GetValue<string>();
            await gate.WaitAsync(ct);
            try
            {
                if (name.Length is < 1 or > 128) return (name, new JsonObject { ["status"] = "unmatched" });
                var bound = ulong.TryParse(mod["workshopId"]?.GetValue<string>(), out var sourceId) && sourceId != 0;
                // Unbound imports need an exact, unique match. Revalidate it when the update is downloaded.
                var item = bound ? await GetDetailsAsync(client, 1281930, sourceId, ct)
                    : await FindModAsync(client, name, ct);
                if (item == null || item.banned || !item.kvtags.Any(tag =>
                    tag.key.Equals("name", StringComparison.OrdinalIgnoreCase) &&
                    tag.value.Equals(name, StringComparison.OrdinalIgnoreCase)))
                    return (name, new JsonObject { ["status"] = "unmatched" });

                string? Tag(string key) => item.kvtags.FirstOrDefault(tag => tag.key.Equals(key, StringComparison.OrdinalIgnoreCase))?.value;
                var summary = Tag("versionsummary");
                const string marker = "[quote=GithubActions(Don't Modify)]Version Summary:";
                var description = item.file_description ?? "";
                var start = description.IndexOf(marker, StringComparison.OrdinalIgnoreCase);
                if (start >= 0) {
                    start += marker.Length;
                    var end = description.IndexOf("[/quote]", start, StringComparison.OrdinalIgnoreCase);
                    if (end > start) summary += ";" + description[start..end].Trim();
                }
                var latest = CompatibleModVersion(summary, Tag("modloaderversion"), Tag("version"), mod["loader"]?.GetValue<string>());
                var hasInstalled = Version.TryParse(mod["version"]?.GetValue<string>(), out var installed);
                var canUpdate = latest != null && hasInstalled && latest > installed;

                var extraPreviewUrl = item.previews?.FirstOrDefault(p => p.preview_type == 0 && !string.IsNullOrWhiteSpace(p.url) &&
                        !string.Equals(p.url, item.preview_url, StringComparison.OrdinalIgnoreCase))?.url;
                if (string.IsNullOrWhiteSpace(extraPreviewUrl) && !string.IsNullOrWhiteSpace(description))
                {
                    foreach (Match m in BbCodeImgRegex.Matches(description))
                    {
                        var imgUrl = m.Groups[1].Value.Trim();
                        if (imgUrl.StartsWith("https://", StringComparison.OrdinalIgnoreCase) &&
                            !string.Equals(imgUrl, item.preview_url, StringComparison.OrdinalIgnoreCase))
                        {
                            extraPreviewUrl = imgUrl;
                            break;
                        }
                    }
                }
                var bannerUrl = extraPreviewUrl ?? item.preview_url ?? "";
                var previewCount = (string.IsNullOrWhiteSpace(item.preview_url) ? 0 : 1) +
                    (item.previews?.Count(p => p.preview_type == 0 && !string.IsNullOrWhiteSpace(p.url) &&
                        !string.Equals(p.url, item.preview_url, StringComparison.OrdinalIgnoreCase)) ?? 0);
                if (previewCount <= 1 && !string.IsNullOrWhiteSpace(extraPreviewUrl)) previewCount = 2;

                var payload = new JsonObject
                {
                    ["id"] = item.publishedfileid.ToString(),
                    ["version"] = latest?.ToString() ?? Tag("version") ?? "",
                    ["status"] = latest == null || !hasInstalled ? "incompatible" : "checked",
                    ["bound"] = bound,
                    ["update"] = canUpdate,
                    ["previewUrl"] = item.preview_url ?? "",
                    ["bannerUrl"] = bannerUrl,
                    ["previewCount"] = previewCount,
                    ["commentCount"] = item.num_comments_public,
                    ["subscriptions"] = item.subscriptions,
                    ["votesUp"] = item.vote_data?.votes_up ?? 0,
                    ["modSide"] = Tag("modside") ?? "",
                };
                if (!bound && canUpdate)
                {
                    payload["localRevision"] = new JsonObject {
                        ["version"] = mod["version"]!.DeepClone(),
                        ["changed"] = mod["changed"]?.DeepClone(),
                        ["size"] = mod["size"]?.DeepClone()
                    };
                }
                return (name, payload);
            }
            catch (OperationCanceledException) { throw; }
            catch (Exception) { return (name, new JsonObject { ["status"] = "failed" }); }
            finally { gate.Release(); }
        }).ToArray();

        foreach (var (name, payload) in await Task.WhenAll(tasks))
            results[name] = payload;
        return results;
    }

    internal static Version? CompatibleModVersion(string? summary, string? loader, string? version, string? active)
    {
        static Version? Parse(string? value) => Version.TryParse(value?.Replace("tModLoader ", "").Trim().TrimStart('v'), out var parsed) ? parsed : null;
        var target = Parse(active);
        if (target == null) return null;
        // The same Terraria release stream spans many monthly tModLoader builds.
        static int Stream(Version v) => v < new Version(0, 12) ? 1 : v < new Version(2022, 10) ? 2
            : v < new Version(2023, 3, 85) ? 0 : 3;
        var stream = Stream(target);
        if (stream == 0) return null;
        var targetMonth = new Version(target.Major, target.Minor);
        var releases = (summary ?? "").Split(';').Append($"{loader}:{version}")
            .Select(pair => pair.Split(':'))
            .Where(parts => parts.Length == 2)
            .Select(parts => (Loader: Parse(parts[0]), Mod: Parse(parts[1])))
            .Where(pair => pair.Loader is { } built && Stream(built) == stream
                && new Version(built.Major, built.Minor) <= targetMonth && pair.Mod != null);
        return releases.OrderByDescending(pair => pair.Mod).FirstOrDefault().Mod;
    }

    internal static async Task<JsonObject> DetailsAsync(SteamClient client, uint appId, ulong publishedFileId, CancellationToken ct) =>
        MapItem(appId, await GetDetailsAsync(client, appId, publishedFileId, ct));

    private static async Task<PublishedFileDetails> GetDetailsAsync(SteamClient client, uint appId, ulong publishedFileId, CancellationToken ct)
    {
        if (!SupportedApps.Contains(appId)) throw new ArgumentOutOfRangeException(nameof(appId), "Unsupported Steam Workshop app.");
        if (publishedFileId == 0) throw new ArgumentOutOfRangeException(nameof(publishedFileId));
        var unified = client.GetHandler<SteamUnifiedMessages>() ?? throw new IOException("Steam Workshop is unavailable.");
        var service = unified.CreateService<PublishedFile>();
        var request = new CPublishedFile_GetDetails_Request
        {
            appid = appId,
            includeadditionalpreviews = true,
            includechildren = true,
            includekvtags = true,
            includemetadata = true,
            includevotes = true,
            short_description = false
        };
        request.publishedfileids.Add(publishedFileId);
        var response = await service.GetDetails(request).ToTask().WaitAsync(ct);
        if (response.Result != EResult.OK) throw new IOException($"Could not read Steam Workshop details: {response.Result}");
        var item = response.Body.publishedfiledetails.SingleOrDefault()
            ?? throw new IOException("Steam did not return this Workshop item.");
        if ((EResult)item.result != EResult.OK)
            throw new IOException($"Steam Workshop item unavailable: {(EResult)item.result}");
        if (item.consumer_appid != appId || item.publishedfileid != publishedFileId)
            throw new InvalidDataException("The Workshop item app ID does not match the request.");
        return item;
    }
}
