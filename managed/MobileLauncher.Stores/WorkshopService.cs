using System.IO.Compression;
using System.Net;
using System.Security.Cryptography;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using SteamKit2;
using SteamKit2.CDN;
using SteamKit2.Internal;

namespace MobileLauncher.Stores;

internal sealed record WorkshopQuery(uint AppId, string Sort, uint Page, uint PageSize, string? Search = null, string? Category = null, string? Version = null, string? Language = null, uint Days = 90);

internal static class WorkshopService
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
        if (!SupportedApps.Contains(query.AppId)) throw new ArgumentOutOfRangeException(nameof(query.AppId), "不支持的 Steam 工坊应用");
        if (!SortTypes.TryGetValue(query.Sort, out var queryType)) throw new ArgumentException("不支持的工坊排序方式", nameof(query.Sort));
        if (query.Page is < 1 or > 100_000) throw new ArgumentOutOfRangeException(nameof(query.Page));
        if (query.PageSize is < 1 or > 30) throw new ArgumentOutOfRangeException(nameof(query.PageSize));
        if (!SupportedDayRanges.Contains(query.Days)) throw new ArgumentOutOfRangeException(nameof(query.Days));
        if (query.Search?.Length > 256) throw new ArgumentException("搜索文字过长", nameof(query.Search));
        if (query.Category?.Length > 128) throw new ArgumentException("分类标签过长", nameof(query.Category));
        if (query.Version is not null && (query.AppId != 1281930 || query.Version is not ("1.3" or "1.4.3" or "1.4.4" or "1.4.4-Transitive")))
            throw new ArgumentException("不支持的 tModLoader 版本标签", nameof(query.Version));
        if (query.Language is not null && (query.AppId != 1281930 || !ModLanguages.Contains(query.Language)))
            throw new ArgumentException("不支持的 tModLoader 语言标签", nameof(query.Language));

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
        var unified = client.GetHandler<SteamUnifiedMessages>() ?? throw new IOException("Steam Workshop 服务不可用");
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
                throw new IOException($"Steam 工坊查询失败：{subResp.Result}");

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
        if (response.Result != EResult.OK) throw new IOException($"Steam 工坊查询失败：{response.Result}");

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
        if (name.Length is < 1 or > 128) throw new ArgumentException("无效的模组名称");
        var service = client.GetHandler<SteamUnifiedMessages>()!.CreateService<PublishedFile>();
        var request = new CPublishedFile_QueryFiles_Request {
            appid = 1281930, creator_appid = 1281930, page = 1, numperpage = 2,
            filetype = 0, return_details = true, return_kv_tags = true, return_metadata = true,
            return_previews = true, return_vote_data = true
        };
        request.required_kv_tags.Add(new() { key = "name", value = name });
        var response = await service.QueryFiles(request).ToTask().WaitAsync(ct);
        if (response.Result != EResult.OK) throw new IOException($"Steam 工坊查询失败：{response.Result}");
        if (response.Body.total > 1 || response.Body.publishedfiledetails.Count != 1) return null;
        var item = response.Body.publishedfiledetails[0];
        if (item.publishedfileid != 0 && (item.consumer_appid == 0 || item.kvtags.Count == 0))
            item = await GetDetailsAsync(client, 1281930, item.publishedfileid, ct);
        return item.consumer_appid == 1281930 && item.publishedfileid != 0 && !item.banned &&
            item.kvtags.Any(tag => tag.key == "name" && tag.value == name) ? item : null;
    }

    internal static async Task<JsonObject> CheckModsAsync(SteamClient client, JsonArray mods, CancellationToken ct)
    {
        if (mods.Count is < 1 or > 8) throw new ArgumentException("每批可检查 1–8 个模组");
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
        if (!SupportedApps.Contains(appId)) throw new ArgumentOutOfRangeException(nameof(appId), "不支持的 Steam 工坊应用");
        if (publishedFileId == 0) throw new ArgumentOutOfRangeException(nameof(publishedFileId));
        var unified = client.GetHandler<SteamUnifiedMessages>() ?? throw new IOException("Steam Workshop 服务不可用");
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
        if (response.Result != EResult.OK) throw new IOException($"Steam 工坊详情读取失败：{response.Result}");
        var item = response.Body.publishedfiledetails.SingleOrDefault()
            ?? throw new IOException("Steam 没有返回该工坊项目");
        if ((EResult)item.result != EResult.OK)
            throw new IOException($"Steam 工坊项目不可用：{(EResult)item.result}");
        if (item.consumer_appid != appId || item.publishedfileid != publishedFileId)
            throw new InvalidDataException("工坊项目应用编号与请求不一致");
        return item;
    }

    internal static async Task<JsonObject> DownloadAsync(
        SteamClient client,
        uint appId,
        ulong publishedFileId,
        string directory,
        Action<string, int> progress,
        CancellationToken ct)
    {
        Directory.CreateDirectory(directory);
        using var lease = new FileStream(Path.Combine(directory, "active.lock"), FileMode.OpenOrCreate, FileAccess.Write, FileShare.None);
        var payload = Path.Combine(directory, "payload");
        var identity = Path.Combine(directory, "revision");
        var file = Path.Combine(payload, "content.bin");
        try
        {
            progress("正在读取工坊项目详情…", -1);
            var detail = await GetDetailsAsync(client, appId, publishedFileId, ct);
            var resource = string.IsNullOrWhiteSpace(detail.file_url) ? "manifest" : new Uri(detail.file_url).GetLeftPart(UriPartial.Path);
            var revision = $"{appId}/{publishedFileId}/{detail.hcontent_file}/{detail.time_updated}/{detail.file_size}/{resource}";
            if (!File.Exists(identity) || File.ReadAllText(identity) != revision)
            {
                if (Directory.Exists(payload)) Directory.Delete(payload, true);
                File.WriteAllText(identity, revision);
            }
            Directory.CreateDirectory(payload);
            var complete = Path.Combine(payload, "complete");
            long transferred;
            if (File.Exists(file) && File.Exists(complete) && long.TryParse(File.ReadAllText(complete), out var size) && size > 0)
                transferred = size;
            else if (!string.IsNullOrWhiteSpace(detail.file_url))
            {
                progress("正在下载工坊文件…", -1);
                if (detail.file_size > (ulong)MaximumFileSize)
                    throw new InvalidDataException("工坊文件超过 1 GB");
                transferred = await DownloadFileAsync(detail.file_url, file, (long)detail.file_size, progress, ct);
            }
            else if (detail.hcontent_file != 0)
            {
                progress("正在获取 Steam 工坊下载清单…", -1);
                transferred = await DownloadManifestContentAsync(client, appId, detail.hcontent_file, file, progress, ct);
            }
            else
                throw new IOException("Steam 工坊项目没有可下载的内容文件");
            File.WriteAllText(complete, transferred.ToString(System.Globalization.CultureInfo.InvariantCulture));
            ReportDownload(progress, transferred, transferred);
            progress("下载完成，正在交给安装器校验…", 95);
            return new JsonObject
            {
                ["appId"] = appId,
                ["id"] = publishedFileId.ToString(),
                ["downloadedBytes"] = transferred,
                ["directory"] = directory,
                ["file"] = file,
                ["fileName"] = detail.filename ?? ""
            };
        }
        catch (HttpRequestException error)
        {
            var status = error.StatusCode is null ? "网络连接失败" : $"HTTP {(int)error.StatusCode.Value}";
            throw new IOException($"工坊文件下载失败：{status}。请检查网络后重试。", error);
        }
    }

    private static async Task<long> DownloadManifestContentAsync(
        SteamClient client, uint appId, ulong manifestId, string destination,
        Action<string, int> progress, CancellationToken ct)
    {
        var apps = client.GetHandler<SteamApps>()!;
        var access = await apps.PICSGetAccessTokens(appId, null).ToTask().WaitAsync(ct);
        var product = await apps.PICSGetProductInfo(
            new SteamApps.PICSRequest(appId, access.AppTokens.GetValueOrDefault(appId)), null).ToTask().WaitAsync(ct);
        var info = product.Results?.SelectMany(result => result.Apps).FirstOrDefault(pair => pair.Key == appId).Value;
        var depot = info?.KeyValues["depots"]["workshopdepot"].AsUnsignedInteger() ?? 0;
        if (depot == 0) depot = appId;

        var content = client.GetHandler<SteamContent>()!;
        var key = await apps.GetDepotDecryptionKey(depot, appId).ToTask().WaitAsync(ct);
        if (key.Result != EResult.OK) throw new IOException($"Steam 工坊资源库访问失败：{key.Result}");
        var code = await content.GetManifestRequestCode(depot, appId, manifestId).WaitAsync(ct);
        if (code == 0) throw new IOException("Steam 未授予工坊清单访问权限");
        var servers = await SteamCdnPool.CreateAsync(client, appId, ct);
        using var cdn = new Client(client);
        var manifest = await servers.FetchAsync(depot,
            (server, auth) => cdn.DownloadManifestAsync(depot, manifestId, code, server, key.DepotKey, cdnAuthToken: auth), ct);
        var files = manifest.Files?.Where(file => !file.Flags.HasFlag(EDepotFileFlag.Directory)).ToArray()
            ?? throw new InvalidDataException("Steam 工坊清单没有文件");
        if (files.Length is 0 or > 20_000) throw new InvalidDataException("Steam 工坊清单文件数量无效");

        ulong total = 0;
        var paths = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var file in files)
        {
            var path = WorkshopArchivePath(file.FileName);
            if (!paths.Add(path) || !string.IsNullOrEmpty(file.LinkTarget))
                throw new InvalidDataException("Steam 工坊清单存在重复路径或链接");
            if (file.TotalSize > (ulong)MaximumFileSize - total)
                throw new InvalidDataException("工坊内容超过 1 GB");
            total += file.TotalSize;
        }
        if (total == 0) throw new InvalidDataException("Steam 工坊清单没有内容");

        ulong downloaded = 0;
        var cache = Path.Combine(Path.GetDirectoryName(destination)!, "chunks");
        Directory.CreateDirectory(cache);
        File.Delete(destination); // The ZIP is rebuilt locally; verified chunks survive interruption.
        using var archive = ZipFile.Open(destination, ZipArchiveMode.Create);
        foreach (var file in files)
        {
            ct.ThrowIfCancellationRequested();
            using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA1);
            await using var output = archive.CreateEntry(WorkshopArchivePath(file.FileName), CompressionLevel.NoCompression).Open();
            ulong offset = 0;
            foreach (var chunk in file.Chunks.OrderBy(chunk => chunk.Offset))
            {
                ct.ThrowIfCancellationRequested();
                if (chunk.Offset != offset || chunk.UncompressedLength is 0 or > 16 * 1024 * 1024 ||
                    chunk.UncompressedLength > file.TotalSize - offset)
                    throw new InvalidDataException("工坊文件分块范围无效");
                if (chunk.ChunkID is not { Length: 20 } digest)
                    throw new InvalidDataException("工坊文件分块标识无效");
                var bytes = await ReadChunkAsync(cache, digest, checked((int)chunk.UncompressedLength),
                    buffer => servers.FetchAsync(depot,
                        (server, auth) => cdn.DownloadDepotChunkAsync(depot, chunk, server, buffer, key.DepotKey, cdnAuthToken: auth), ct), ct);
                var count = bytes.Length;
                await output.WriteAsync(bytes, ct);
                hash.AppendData(bytes);
                offset += (uint)count;
                downloaded += (uint)count;
                ReportDownload(progress, (long)downloaded, (long)total);
            }
            if (offset != file.TotalSize || !CryptographicOperations.FixedTimeEquals(hash.GetHashAndReset(), file.FileHash))
                throw new InvalidDataException("工坊文件 SHA-1 校验失败");
        }
        return (long)downloaded;
    }

    internal static async Task<byte[]> ReadChunkAsync(string cache, byte[] digest, int length,
        Func<byte[], Task<int>> fetch, CancellationToken ct)
    {
        var path = Path.Combine(cache, Convert.ToHexString(digest));
        var cached = new FileInfo(path);
        if (cached.Exists && cached.Length == length)
        {
            var saved = await File.ReadAllBytesAsync(path, ct);
            if (SHA1.HashData(saved).AsSpan().SequenceEqual(digest)) return saved;
        }
        var bytes = new byte[length];
        if (await fetch(bytes) != length || !SHA1.HashData(bytes).AsSpan().SequenceEqual(digest))
            throw new InvalidDataException("工坊文件分块校验失败");
        var pending = Path.Combine(cache, "pending");
        await File.WriteAllBytesAsync(pending, bytes, ct);
        File.Move(pending, path, true);
        return bytes;
    }

    internal static string WorkshopArchivePath(string path)
    {
        var relative = path.Replace('\\', '/');
        if (relative.Split('/').Any(part => part is "" or "." or ".." || part.Contains(':') || part.Any(char.IsControl)))
            throw new InvalidDataException("Steam 工坊清单包含无效路径");
        return relative;
    }

    private static void ReportDownload(Action<string, int> progress, long received, long? total)
    {
        static string Megabytes(long bytes) => (bytes / 1_000_000m).ToString(bytes is > 0 and < 10000 ? "0.00####" : "0.00", System.Globalization.CultureInfo.InvariantCulture);
        string size = total is > 0 ? $"{Megabytes(received)}/{Megabytes(total.Value)} MB" : $"{Megabytes(received)} MB";
        progress($"正在下载工坊内容 · {size}", total is > 0 ? (int)(received * 90 / total.Value) : -1);
    }

    private static async Task<long> DownloadFileAsync(
        string address,
        string destination,
        long expectedSize,
        Action<string, int> progress,
        CancellationToken ct)
    {
        var handler = new SocketsHttpHandler { AllowAutoRedirect = false, ConnectTimeout = TimeSpan.FromSeconds(20) };
        using var client = new HttpClient(handler) { Timeout = TimeSpan.FromMinutes(5) };
        if (!Uri.TryCreate(address, UriKind.Absolute, out var uri))
            throw new InvalidDataException("Steam 返回了无效的工坊文件地址");
        if (expectedSize < 0 || expectedSize > MaximumFileSize)
            throw new InvalidDataException("工坊文件超过 1 GB");
        return await DownloadHttpAsync(client, uri, destination, expectedSize, progress, ct);
    }

    internal static async Task<long> DownloadHttpAsync(HttpClient client, Uri uri, string destination,
        long expectedSize, Action<string, int> progress, CancellationToken ct)
    {
        var validatorFile = destination + ".etag";
        long offset = File.Exists(destination) ? new FileInfo(destination).Length : 0;
        var validator = File.Exists(validatorFile) ? File.ReadAllText(validatorFile) : "";
        if (!System.Net.Http.Headers.RangeConditionHeaderValue.TryParse(validator, out var condition) ||
            offset > MaximumFileSize || (expectedSize > 0 && offset > expectedSize)) offset = 0;
        for (var redirect = 0; redirect <= 5; redirect++)
        {
            if (!IsSteamContentUri(uri)) throw new InvalidDataException("Steam 返回了不受支持的 UGC 文件地址");
            using var request = new HttpRequestMessage(HttpMethod.Get, uri);
            if (offset > 0)
            {
                request.Headers.Range = new System.Net.Http.Headers.RangeHeaderValue(offset, null);
                request.Headers.IfRange = condition;
            }
            using var response = await client.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, ct);
            if (offset > 0 && response.StatusCode == System.Net.HttpStatusCode.RequestedRangeNotSatisfiable)
            {
                offset = 0;
                redirect--;
                continue;
            }
            if ((int)response.StatusCode is >= 300 and < 400)
            {
                var location = response.Headers.Location ?? throw new IOException("Steam 文件重定向地址缺失");
                uri = new Uri(uri, location);
                continue;
            }
            response.EnsureSuccessStatusCode();
            var length = response.Content.Headers.ContentLength;
            long? declaredSize;
            if (response.StatusCode == System.Net.HttpStatusCode.PartialContent)
            {
                var range = response.Content.Headers.ContentRange;
                if (offset == 0 || range?.Unit != "bytes" || range.From != offset || range.Length is not long total ||
                    total <= offset || range.To != total - 1 || (length.HasValue && length != total - offset) ||
                    (condition?.EntityTag is { } tag && response.Headers.ETag is { } actual && !tag.Equals(actual)))
                    throw new InvalidDataException("工坊文件续传范围无效");
                declaredSize = total;
            }
            else if (response.StatusCode == System.Net.HttpStatusCode.OK)
            {
                offset = 0;
                declaredSize = length;
            }
            else throw new IOException("工坊文件响应无效");
            if (declaredSize is > MaximumFileSize || (expectedSize > 0 && declaredSize.HasValue && declaredSize != expectedSize))
                throw new InvalidDataException("工坊文件长度无效");
            if (expectedSize > 0) declaredSize = expectedSize;
            await using (var input = await response.Content.ReadAsStreamAsync(ct))
            await using (var output = new FileStream(destination, offset > 0 ? FileMode.Append : FileMode.Create, FileAccess.Write, FileShare.None, 64 * 1024, true))
            {
                if (offset == 0)
                {
                    var nextValidator = response.Headers.ETag is { IsWeak: false } etag ? etag.ToString() :
                        response.Content.Headers.LastModified?.ToString("R") ?? "";
                    File.WriteAllText(validatorFile, nextValidator);
                }
                var buffer = new byte[64 * 1024];
                long received = offset;
                ReportDownload(progress, received, declaredSize);
                while (true)
                {
                    ct.ThrowIfCancellationRequested();
                    var count = await input.ReadAsync(buffer, ct);
                    if (count == 0) break;
                    received = checked(received + count);
                    if (received > MaximumFileSize || received > declaredSize)
                        throw new InvalidDataException("工坊文件超过允许的长度");
                    await output.WriteAsync(buffer.AsMemory(0, count), ct);
                    ReportDownload(progress, received, declaredSize);
                }
                await output.FlushAsync(ct);
                if (received == 0 || (declaredSize.HasValue && received != declaredSize))
                    throw new InvalidDataException("工坊文件下载不完整");
                return received;
            }
        }
        throw new IOException("Steam 文件重定向次数过多");
    }

    private static bool IsSteamContentUri(Uri uri) => uri.Scheme == Uri.UriSchemeHttps && uri.IsDefaultPort && uri.UserInfo.Length == 0 &&
        (uri.Host == "steamusercontent.com" || uri.Host.EndsWith(".steamusercontent.com", StringComparison.OrdinalIgnoreCase) ||
         uri.Host == "steamcontent.com" || uri.Host.EndsWith(".steamcontent.com", StringComparison.OrdinalIgnoreCase) ||
         uri.Host is "steamuserimages-a.akamaihd.net" or "steamusercontent-a.akamaihd.net" or "steamcontent-a.akamaihd.net" or "steamcdn-a.akamaihd.net");

    private static readonly Regex BbCodeImgRegex = new(@"\[img\](https?://[^\s\[\]""'<>]+)\[/img\]", RegexOptions.IgnoreCase | RegexOptions.Compiled);
    private static readonly Regex CommentBlockRegex = new(@"<div[^>]*class=""commentthread_comment\b[^""]*""[^>]*>(.*?)(?=<div[^>]*class=""commentthread_comment\b|$)", RegexOptions.Singleline | RegexOptions.IgnoreCase | RegexOptions.Compiled);
    private static readonly Regex AuthorNameRegex = new(@"class=""hoverunderline commentthread_author_link""[^>]*>\s*(?:<bdi>)?(.*?)(?:</bdi>)?\s*</a>", RegexOptions.Singleline | RegexOptions.IgnoreCase | RegexOptions.Compiled);
    private static readonly Regex TimestampRegex = new(@"class=""commentthread_comment_timestamp""[^>]*>(.*?)</span>", RegexOptions.Singleline | RegexOptions.IgnoreCase | RegexOptions.Compiled);
    private static readonly Regex AvatarRegex = new(@"class=""commentthread_comment_avatar"".*?<img[^>]*src=""([^""]+)""", RegexOptions.Singleline | RegexOptions.IgnoreCase | RegexOptions.Compiled);
    private static readonly Regex CommentTextRegex = new(@"class=""commentthread_comment_text""[^>]*>(.*?)</div>", RegexOptions.Singleline | RegexOptions.IgnoreCase | RegexOptions.Compiled);
    private static readonly Regex BrTagRegex = new(@"<br\s*/?>", RegexOptions.IgnoreCase | RegexOptions.Compiled);
    private static readonly Regex HtmlTagRegex = new(@"<[^>]+>", RegexOptions.Compiled);

    private static readonly HashSet<string> VersionTagSet = new(StringComparer.OrdinalIgnoreCase)
        { "1.3", "1.4.3", "1.4.4", "1.4.4-Transitive" };
    private static readonly HashSet<string> SideTagSet = new(StringComparer.OrdinalIgnoreCase)
        { "Both", "Client", "Server", "NoSync" };
    private static readonly HashSet<string> LanguageTagSet = new(StringComparer.OrdinalIgnoreCase)
    {
        "English", "German", "Italian", "French", "Spanish", "Russian", "Chinese",
        "Simplified Chinese", "Traditional Chinese", "Portuguese", "Brazilian Portuguese", "Polish", "Japanese", "Korean"
    };

    internal static async Task<JsonObject> GetChangeHistoryAsync(SteamClient client, ulong publishedFileId, uint count, CancellationToken ct)
    {
        if (publishedFileId == 0) throw new ArgumentOutOfRangeException(nameof(publishedFileId));
        var unified = client.GetHandler<SteamUnifiedMessages>() ?? throw new IOException("Steam Workshop 服务不可用");
        var service = unified.CreateService<PublishedFile>();
        var req = new CPublishedFile_GetChangeHistory_Request
        {
            publishedfileid = publishedFileId,
            total_only = false,
            startindex = 0,
            count = Math.Clamp(count, 1u, 30u),
        };
        var resp = await service.GetChangeHistory(req).ToTask().WaitAsync(ct);
        if (resp.Result != EResult.OK) throw new IOException($"Steam 更新日志读取失败：{resp.Result}");

        var changes = new JsonArray();
        foreach (var entry in resp.Body.changes ?? [])
        {
            changes.Add(new JsonObject
            {
                ["timestamp"] = entry.timestamp,
                ["description"] = entry.change_description ?? "",
            });
        }
        return new JsonObject
        {
            ["id"] = publishedFileId.ToString(),
            ["total"] = resp.Body.total,
            ["changes"] = changes,
        };
    }

    internal static async Task<JsonObject> VoteAsync(SteamClient client, ulong publishedFileId, bool voteUp, CancellationToken ct)
    {
        if (publishedFileId == 0) throw new ArgumentOutOfRangeException(nameof(publishedFileId));
        var unified = client.GetHandler<SteamUnifiedMessages>() ?? throw new IOException("Steam Workshop 服务不可用");
        var service = unified.CreateService<PublishedFile>();
        var resp = await service.Vote(new CPublishedFile_Vote_Request
        {
            publishedfileid = publishedFileId,
            vote_up = voteUp,
        }).ToTask().WaitAsync(ct);
        if (resp.Result != EResult.OK) throw new IOException($"Steam 投票失败：{resp.Result}");
        return new JsonObject { ["ok"] = true, ["voteUp"] = voteUp };
    }

    internal static async Task<JsonObject> GetCommentsAsync(ulong creatorSteamId64, ulong publishedFileId, uint start, uint count, CancellationToken ct)
    {
        if (creatorSteamId64 == 0 || publishedFileId == 0)
            throw new ArgumentException("缺少工坊作者或项目编号");
        var safeCount = Math.Clamp(count, 1u, 30u);
        var url = $"https://steamcommunity.com/comment/PublishedFile_Public/render/{creatorSteamId64}/{publishedFileId}/?start={start}&count={safeCount}";
        using var http = new HttpClient { Timeout = TimeSpan.FromSeconds(20) };
        http.DefaultRequestHeaders.TryAddWithoutValidation("User-Agent", "tML-Pocket-Launcher");
        using var resp = await http.GetAsync(url, ct);
        resp.EnsureSuccessStatusCode();
        var raw = await resp.Content.ReadAsStringAsync(ct);
        var json = JsonNode.Parse(raw)?.AsObject() ?? throw new IOException("Steam 评论数据解析失败");
        if (json["success"]?.GetValue<bool>() != true)
            throw new IOException(json["error"]?.GetValue<string>() ?? "无法读取 Steam 评论");

        var total = json["total_count"]?.GetValue<int>() ?? 0;
        var html = json["comments_html"]?.GetValue<string>() ?? "";
        var comments = ParseCommentsHtml(html);
        return new JsonObject
        {
            ["total"] = total,
            ["start"] = start,
            ["count"] = safeCount,
            ["comments"] = comments,
        };
    }

    internal static async Task<JsonObject> PostCommentAsync(
        SteamClient client,
        string refreshToken,
        ulong creatorSteamId64,
        ulong publishedFileId,
        string text,
        CancellationToken ct)
    {
        var trimmed = text?.Trim() ?? "";
        if (trimmed.Length is 0 or > 1000) throw new ArgumentException("评论内容需为 1–1000 个字符");
        var steamId64 = client.SteamID?.ConvertToUInt64()
            ?? throw new InvalidOperationException("请先登录 Steam 账户");
        var unified = client.GetHandler<SteamUnifiedMessages>()
            ?? throw new IOException("Steam 认证服务不可用");
        var auth = unified.CreateService<Authentication>();
        var tokenResp = await auth.GenerateAccessTokenForApp(new CAuthentication_AccessToken_GenerateForApp_Request
        {
            refresh_token = refreshToken,
            steamid = steamId64,
        }).ToTask().WaitAsync(ct);
        if (tokenResp.Result != EResult.OK || string.IsNullOrWhiteSpace(tokenResp.Body.access_token))
            throw new IOException($"无法获取 Steam 社区令牌：{tokenResp.Result}");

        var sessionId = Convert.ToHexString(RandomNumberGenerator.GetBytes(12)).ToLowerInvariant();
        var loginCookie = $"{steamId64}%7C%7C{Uri.EscapeDataString(tokenResp.Body.access_token)}";
        var url = $"https://steamcommunity.com/comment/PublishedFile_Public/post/{creatorSteamId64}/{publishedFileId}/";

        using var handler = new HttpClientHandler { UseCookies = false };
        using var http = new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(20) };
        using var req = new HttpRequestMessage(HttpMethod.Post, url);
        req.Headers.TryAddWithoutValidation("Cookie", $"sessionid={sessionId}; steamLoginSecure={loginCookie}");
        req.Headers.TryAddWithoutValidation("Referer", $"https://steamcommunity.com/sharedfiles/filedetails/?id={publishedFileId}");
        req.Headers.TryAddWithoutValidation("Origin", "https://steamcommunity.com");
        req.Headers.TryAddWithoutValidation("User-Agent", "tML-Pocket-Launcher");
        req.Content = new FormUrlEncodedContent(new Dictionary<string, string>
        {
            ["comment"] = trimmed,
            ["count"] = "15",
            ["sessionid"] = sessionId,
            ["feature2"] = "-1",
        });

        using var resp = await http.SendAsync(req, ct);
        var raw = await resp.Content.ReadAsStringAsync(ct);
        JsonObject? json = null;
        try { json = JsonNode.Parse(raw)?.AsObject(); } catch { }
        if (json == null)
            throw new IOException($"Steam 评论提交失败（HTTP {(int)resp.StatusCode}）");
        if (json["success"]?.GetValue<bool>() != true)
        {
            var err = json["error"]?.GetValue<string>();
            throw new IOException(string.IsNullOrWhiteSpace(err) ? "Steam 拒绝发表评论（可能受限于账户权限或频率限制）" : err);
        }
        var total = json["total_count"]?.GetValue<int>() ?? 0;
        var html = json["comments_html"]?.GetValue<string>() ?? "";
        return new JsonObject
        {
            ["ok"] = true,
            ["total"] = total,
            ["comments"] = ParseCommentsHtml(html),
        };
    }

    private static JsonArray ParseCommentsHtml(string html)
    {
        var list = new JsonArray();
        foreach (Match block in CommentBlockRegex.Matches(html))
        {
            var inner = block.Groups[1].Value;
            var authorMatch = AuthorNameRegex.Match(inner);
            var timeMatch = TimestampRegex.Match(inner);
            var textMatch = CommentTextRegex.Match(inner);
            if (!textMatch.Success) continue;

            var avatarMatch = AvatarRegex.Match(inner);
            var isCreator = inner.Contains("commentthread_author_badge", StringComparison.OrdinalIgnoreCase)
                || inner.Contains("workshop_author_badge", StringComparison.OrdinalIgnoreCase)
                || inner.Contains("commentthread_comment_author_icon", StringComparison.OrdinalIgnoreCase);

            var rawText = BrTagRegex.Replace(textMatch.Groups[1].Value, "\n");
            var cleanText = WebUtility.HtmlDecode(HtmlTagRegex.Replace(rawText, "")).Trim();
            var author = authorMatch.Success
                ? WebUtility.HtmlDecode(HtmlTagRegex.Replace(authorMatch.Groups[1].Value, "")).Trim()
                : "Steam User";
            var time = timeMatch.Success
                ? WebUtility.HtmlDecode(HtmlTagRegex.Replace(timeMatch.Groups[1].Value, "")).Trim()
                : "";

            list.Add(new JsonObject
            {
                ["author"] = author,
                ["timestamp"] = time,
                ["isCreator"] = isCreator,
                ["avatar"] = avatarMatch.Success ? WebUtility.HtmlDecode(avatarMatch.Groups[1].Value) : "",
                ["text"] = cleanText,
            });
        }
        return list;
    }

    internal static JsonObject MapItem(uint appId, PublishedFileDetails item)
    {
        var tags = new JsonArray();
        var tmlVersions = new JsonArray();
        var languages = new JsonArray();
        var features = new JsonArray();
        string? modSideFromTag = null;
        foreach (var tag in item.tags ?? [])
        {
            var t = tag.tag?.Trim();
            if (string.IsNullOrWhiteSpace(t)) continue;
            tags.Add(t);
            if (VersionTagSet.Contains(t)) tmlVersions.Add(t);
            else if (LanguageTagSet.Contains(t)) languages.Add(t);
            else if (SideTagSet.Contains(t)) modSideFromTag ??= t;
            else features.Add(t);
        }
        var kvTags = new JsonObject();
        foreach (var tag in item.kvtags ?? [])
            if (!string.IsNullOrWhiteSpace(tag.key)) kvTags[tag.key] = tag.value;

        var modSide = kvTags["modside"]?.GetValue<string>() ?? modSideFromTag ?? "";

        var previews = new JsonArray();
        var seenPreviewUrls = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        if (!string.IsNullOrWhiteSpace(item.preview_url) && seenPreviewUrls.Add(item.preview_url))
        {
            previews.Add(new JsonObject
            {
                ["type"] = "image",
                ["url"] = item.preview_url,
                ["filename"] = item.title ?? "",
            });
        }
        var hasExtraImages = false;
        foreach (var p in item.previews ?? [])
        {
            if (p.preview_type == 0 && !string.IsNullOrWhiteSpace(p.url) && seenPreviewUrls.Add(p.url))
            {
                hasExtraImages = true;
                previews.Add(new JsonObject
                {
                    ["type"] = "image",
                    ["url"] = p.url,
                    ["filename"] = p.filename ?? "",
                });
            }
            else if (p.preview_type == 1 && !string.IsNullOrWhiteSpace(p.youtubevideoid))
            {
                var ytThumb = $"https://img.youtube.com/vi/{p.youtubevideoid}/hqdefault.jpg";
                if (seenPreviewUrls.Add(ytThumb))
                {
                    previews.Add(new JsonObject
                    {
                        ["type"] = "youtube",
                        ["youtubeId"] = p.youtubevideoid,
                        ["url"] = ytThumb,
                        ["filename"] = p.filename ?? "YouTube",
                    });
                }
            }
        }
        if (!hasExtraImages && !string.IsNullOrWhiteSpace(item.file_description))
        {
            foreach (Match m in BbCodeImgRegex.Matches(item.file_description))
            {
                var imgUrl = m.Groups[1].Value.Trim();
                if (imgUrl.StartsWith("https://", StringComparison.OrdinalIgnoreCase) && seenPreviewUrls.Add(imgUrl))
                {
                    previews.Add(new JsonObject
                    {
                        ["type"] = "image",
                        ["url"] = imgUrl,
                        ["filename"] = "",
                    });
                    if (previews.Count >= 12) break;
                }
            }
        }

        var dependencyIds = new JsonArray();
        if (appId == 1281930)
            foreach (var id in item.children.Select(child => child.publishedfileid)
                .Where(id => id != 0 && id != item.publishedfileid).Distinct().Take(100))
                dependencyIds.Add(id.ToString());
        var bannerUrl = previews
            .OfType<JsonObject>()
            .FirstOrDefault(p => p["type"]?.GetValue<string>() == "image" &&
                !string.Equals(p["url"]?.GetValue<string>(), item.preview_url, StringComparison.OrdinalIgnoreCase))
            ?["url"]?.GetValue<string>() ?? item.preview_url ?? "";
        var author = kvTags["author"]?.GetValue<string>() ?? "";
        return new JsonObject
        {
            ["appId"] = appId,
            ["id"] = item.publishedfileid.ToString(),
            ["title"] = item.title ?? "",
            ["author"] = author,
            ["description"] = string.IsNullOrWhiteSpace(item.short_description) ? item.file_description ?? "" : item.short_description,
            ["fullDescription"] = item.file_description ?? item.short_description ?? "",
            ["creator"] = item.creator.ToString(),
            ["previewUrl"] = item.preview_url ?? "",
            ["bannerUrl"] = bannerUrl,
            ["previewCount"] = previews.Count,
            ["previews"] = previews,
            ["fileName"] = item.filename ?? "",
            ["fileSize"] = item.file_size,
            ["contentHandle"] = item.hcontent_file.ToString(),
            ["subscriptions"] = item.subscriptions,
            ["favorited"] = item.favorited,
            ["views"] = item.views,
            ["commentCount"] = item.num_comments_public,
            ["votesUp"] = item.vote_data?.votes_up ?? 0,
            ["votesDown"] = item.vote_data?.votes_down ?? 0,
            ["timeCreated"] = item.time_created,
            ["timeUpdated"] = item.time_updated,
            ["modSide"] = modSide,
            ["tmlVersions"] = tmlVersions,
            ["languages"] = languages,
            ["features"] = features,
            ["tags"] = tags,
            ["keyValues"] = kvTags,
            ["dependencyIds"] = dependencyIds
        };
    }
}
