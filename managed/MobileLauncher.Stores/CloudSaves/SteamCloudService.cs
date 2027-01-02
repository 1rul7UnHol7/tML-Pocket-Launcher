using System.IO.Compression;
using System.Net;
using System.Security.Cryptography;
using System.Text.Json.Nodes;
using MobileLauncher.Stores.Workshop;
using SteamKit2;
using SteamKit2.Internal;

namespace MobileLauncher.Stores.CloudSaves;

internal static class SteamCloudService
{
    private static readonly uint[] CloudApps = [105600, 1281930]; // Terraria + tModLoader
    private static readonly string[] WorldExts = [".wld", ".twld"];
    private static readonly string[] PlayerExts = [".plr", ".tplr"];

    internal static async Task<JsonObject> ListCloudAsync(SteamClient client, CancellationToken ct)
    {
        var steamId = client.SteamID?.ConvertToUInt64()
            ?? throw new InvalidOperationException("Sign in to Steam first");
        var unified = client.GetHandler<SteamUnifiedMessages>()
            ?? throw new IOException("Steam Unified service unavailable");
        var cloud = unified.CreateService<Cloud>();

        var worlds = new JsonArray();
        var players = new JsonArray();
        var diagnostics = new JsonArray();

        foreach (var appId in CloudApps)
        {
            var seen = new Dictionary<string, JsonObject>(StringComparer.OrdinalIgnoreCase);
            var appName = appId == 1281930 ? "tModLoader" : "Terraria";

            void TryAddFile(string filename, long size, ulong timestamp, string sha, string url)
            {
                if (string.IsNullOrWhiteSpace(filename)) return;
                var normalized = filename.Replace('\\', '/').TrimStart('/');
                var lower = normalized.ToLowerInvariant();
                var isWorld = WorldExts.Any(ext => lower.EndsWith(ext, StringComparison.Ordinal));
                var isPlayer = PlayerExts.Any(ext => lower.EndsWith(ext, StringComparison.Ordinal));
                if (!isWorld && !isPlayer) return;
                if (seen.TryGetValue(normalized, out var previous))
                {
                    if (!string.IsNullOrEmpty(url)) previous["url"] = url;
                    if (string.IsNullOrEmpty(previous["sha"]?.ToString())) previous["sha"] = sha;
                    return;
                }

                var entry = new JsonObject
                {
                    ["appId"] = appId,
                    ["appName"] = appName,
                    ["filename"] = filename,
                    ["fileSize"] = size,
                    ["timestamp"] = timestamp,
                    ["sha"] = sha,
                    ["url"] = url,
                    ["kind"] = isWorld ? "world" : "player",
                };
                seen[normalized] = entry;
                if (isWorld) worlds.Add(entry); else players.Add(entry);
            }

            // 1) Official Steam client CM RPC: GetAppFileChangelist (works reliably over CM sessions)
            var changelistOk = false;
            try
            {
                var clResp = await cloud.GetAppFileChangelist(new CCloud_GetAppFileChangelist_Request
                {
                    appid = appId,
                    synced_change_number = 0,
                }).ToTask().WaitAsync(ct);

                if (clResp.Result == EResult.OK)
                {
                    changelistOk = true;
                    var prefixes = clResp.Body.path_prefixes ?? [];
                    foreach (var file in clResp.Body.files ?? [])
                    {
                        if (file.persist_state != ECloudStoragePersistState.k_ECloudStoragePersistStatePersisted)
                            continue;
                        var rawName = file.file_name ?? "";
                        var prefix = file.path_prefix_index < prefixes.Count ? prefixes[(int)file.path_prefix_index] : "";
                        var fullName = string.IsNullOrEmpty(prefix) || rawName.StartsWith(prefix, StringComparison.OrdinalIgnoreCase)
                            ? rawName
                            : $"{prefix.TrimEnd('/', '\\')}/{rawName.TrimStart('/', '\\')}";
                        var sha = file.sha_file is { Length: > 0 } ? Convert.ToHexString(file.sha_file).ToLowerInvariant() : "";
                        TryAddFile(fullName, file.raw_file_size, file.time_stamp, sha, "");
                    }
                }
                else
                {
                    diagnostics.Add($"{appName} Cloud Changelist: {clResp.Result}");
                }
            }
            catch (OperationCanceledException) { throw; }
            catch (Exception ex)
            {
                diagnostics.Add($"{appName} Cloud Changelist: {ex.Message}");
            }

            // 2) Fallback / enrichment via EnumerateUserFiles (also supplies direct CDN URLs when allowed)
            try
            {
                uint startIndex = 0;
                for (var page = 0; page < 4; page++)
                {
                    ct.ThrowIfCancellationRequested();
                    var req = new CCloud_EnumerateUserFiles_Request
                    {
                        appid = appId,
                        extended_details = true,
                        count = 500,
                        start_index = startIndex,
                    };
                    var resp = await cloud.EnumerateUserFiles(req).ToTask().WaitAsync(ct);
                    if (resp.Result != EResult.OK)
                    {
                        if (!changelistOk) diagnostics.Add($"{appName} Cloud Enumerate: {resp.Result}");
                        break;
                    }
                    var files = resp.Body.files;
                    if (files == null || files.Count == 0) break;

                    foreach (var file in files)
                    {
                        TryAddFile(
                            file.filename ?? "",
                            file.file_size,
                            file.timestamp,
                            file.file_sha ?? "",
                            file.url ?? "");
                    }

                    startIndex += (uint)files.Count;
                    if (startIndex >= resp.Body.total_files) break;
                }
            }
            catch (OperationCanceledException) { throw; }
            catch (Exception ex)
            {
                if (!changelistOk) diagnostics.Add($"{appName} Cloud Enumerate: {ex.Message}");
            }
        }

        // Subscribed Workshop mods for tModLoader (AppID 1281930)
        // Steam's GetUserFiles expects type="mysubscriptions" (NOT "subscriptions").
        var subscribedMods = new JsonArray();
        var seenModIds = new HashSet<ulong>();
        var published = unified.CreateService<PublishedFile>();
        for (uint page = 1; page <= 6; page++)
        {
            ct.ThrowIfCancellationRequested();
            var subReq = new CPublishedFile_GetUserFiles_Request
            {
                steamid = steamId,
                appid = 1281930,
                creator_appid = 1281930,
                page = page,
                numperpage = 50,
                type = "mysubscriptions",
                sortmethod = "subscriptiondate",
                filetype = 0,
                return_short_description = true,
                return_tags = true,
                return_kv_tags = true,
                return_previews = true,
                return_metadata = true,
                return_vote_data = true,
            };
            var subResp = await published.GetUserFiles(subReq).ToTask().WaitAsync(ct);
            if (subResp.Result != EResult.OK)
            {
                diagnostics.Add($"Workshop Subscriptions: {subResp.Result}");
                break;
            }
            var details = subResp.Body.publishedfiledetails;
            if (details == null || details.Count == 0) break;

            foreach (var item in details)
            {
                if (item.publishedfileid == 0 || item.banned) continue;
                if (!seenModIds.Add(item.publishedfileid)) continue;
                subscribedMods.Add(WorkshopService.MapItem(1281930, item));
            }
            if (seenModIds.Count >= subResp.Body.total || details.Count < 50) break;
        }

        return new JsonObject
        {
            ["worlds"] = worlds,
            ["players"] = players,
            ["subscribedMods"] = subscribedMods,
            ["diagnostics"] = diagnostics,
        };
    }

    internal static async Task<JsonObject> DownloadCloudFileAsync(
        SteamClient client,
        uint appId,
        string filename,
        string destination,
        string? fallbackUrl,
        string? listedSha,
        bool preferCloudProxy,
        CancellationToken ct)
    {
        if (appId is not (105600 or 1281930))
            throw new ArgumentOutOfRangeException(nameof(appId), "Unsupported Steam Cloud app");
        if (string.IsNullOrWhiteSpace(filename) || filename.Length > 512)
            throw new ArgumentException("Invalid cloud save filename", nameof(filename));

        var unified = client.GetHandler<SteamUnifiedMessages>()
            ?? throw new IOException("Steam Unified service unavailable");
        var cloud = unified.CreateService<Cloud>();

        return await DownloadWithRoutesAsync(async (proxy, token) =>
        {
            // Stay in the global account realm. Steam issues a new URL and headers
            // for each route, so a signed storage URL is never rewritten or replayed.
            var resp = await cloud.ClientFileDownload(new CCloud_ClientFileDownload_Request
            {
                appid = appId, filename = filename, realm = 1, force_proxy = proxy,
            }).ToTask().WaitAsync(token);
            if (resp.Result != EResult.OK)
                throw new HttpRequestException($"Steam Cloud file request failed: {resp.Result}");
            return resp.Body;
        }, appId, filename, destination, fallbackUrl, listedSha, preferCloudProxy, ct);
    }

    internal static async Task<JsonObject> DownloadWithRoutesAsync(
        Func<bool, CancellationToken, Task<CCloud_ClientFileDownload_Response>> resolve,
        uint appId, string filename, string destination, string? fallbackUrl, string? listedSha,
        bool preferCloudProxy, CancellationToken ct, HttpMessageHandler? transport = null)
    {
        using var http = new HttpClient(transport ?? new SocketsHttpHandler
        {
            AutomaticDecompression = DecompressionMethods.All,
            ConnectTimeout = TimeSpan.FromSeconds(12),
            AllowAutoRedirect = false,
        }, disposeHandler: transport is null) { Timeout = Timeout.InfiniteTimeSpan };
        byte[]? listingDigest = listedSha is { Length: 40 } && listedSha.All(Uri.IsHexDigit)
            ? Convert.FromHexString(listedSha) : null;
        foreach (bool proxy in preferCloudProxy ? new[] { true, false } : new[] { false })
        {
            ct.ThrowIfCancellationRequested();
            try
            {
                using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
                timeout.CancelAfter(TimeSpan.FromSeconds(20));
                var body = await resolve(proxy, timeout.Token);
                if (body.is_explicit_delete) throw new FileNotFoundException("This Steam Cloud file was deleted");
                if (body.encrypted) throw new NotSupportedException("Cannot directly import a client-encrypted Steam Cloud file");
                var routeDigest = body.sha_file is { Length: 20 } ? body.sha_file : listingDigest;
                var scheme = body.use_https ? "https" : "http";
                if (string.IsNullOrWhiteSpace(body.url_host) || string.IsNullOrWhiteSpace(body.url_path) ||
                    !Uri.TryCreate($"{scheme}://{body.url_host}{(body.url_path.StartsWith('/') ? "" : "/")}{body.url_path}", UriKind.Absolute, out var uri))
                    throw new HttpRequestException("Steam Cloud returned no valid download URL");
                using var request = new HttpRequestMessage(HttpMethod.Get, uri);
                foreach (var h in body.request_headers)
                    if (!string.IsNullOrWhiteSpace(h.name)) request.Headers.TryAddWithoutValidation(h.name, h.value);
                return await DownloadAsync(http, request, appId, filename, destination,
                    body.file_size, body.raw_file_size, routeDigest, ct);
            }
            catch (Exception ex) when (!ct.IsCancellationRequested &&
                (ex is HttpRequestException or AsyncJobFailedException or OperationCanceledException or TimeoutException or InvalidDataException ||
                 ex is IOException and not FileNotFoundException))
            {
                if (proxy) continue;
                // Verify the listing URL with its own digest. Failed routes can describe a different revision.
                if (listingDigest == null || !Uri.TryCreate(fallbackUrl, UriKind.Absolute, out var fallback) ||
                    fallback.Scheme != Uri.UriSchemeHttps) throw;
                using var request = new HttpRequestMessage(HttpMethod.Get, fallback);
                return await DownloadAsync(http, request, appId, filename, destination, 0, 0, listingDigest, ct);
            }
        }
        throw new IOException("Steam Cloud returned no valid download URL");
    }

    private static async Task<JsonObject> DownloadAsync(HttpClient http, HttpRequestMessage request,
        uint appId, string filename, string destination, uint expectedFileSize, uint expectedRawSize,
        byte[]? expectedSha, CancellationToken cancellation)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellation);
        timeout.CancelAfter(TimeSpan.FromSeconds(20));
        var ct = timeout.Token;
        using var response = await http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, ct);
        response.EnsureSuccessStatusCode();
        if (response.Content.Headers.ContentType?.MediaType?.Equals("text/html", StringComparison.OrdinalIgnoreCase) == true)
            throw new InvalidDataException("Steam Cloud server returned no save");
        timeout.CancelAfter(TimeSpan.FromMinutes(3));

        Directory.CreateDirectory(Path.GetDirectoryName(destination)!);
        var tmpRaw = destination + ".raw.tmp";
        var tmpOut = destination + ".tmp";
        long written = 0;
        try
        {
            await using (var input = await response.Content.ReadAsStreamAsync(ct))
            await using (var output = new FileStream(tmpRaw, FileMode.Create, FileAccess.Write, FileShare.None, 64 * 1024, true))
            {
                var buf = new byte[64 * 1024];
                while (true)
                {
                    var n = await input.ReadAsync(buf, ct);
                    if (n == 0) break;
                    written += n;
                    if (written > 256L * 1024 * 1024)
                        throw new InvalidDataException("Cloud save exceeds 256 MB");
                    await output.WriteAsync(buf.AsMemory(0, n), ct);
                }
                await output.FlushAsync(ct);
            }

            // Steam Cloud often stores saves in a single-entry ZIP or GZip wrapper when file_size != raw_file_size.
            // Verify against expectedRawSize / SHA-1 before unwrapping so native GZip files (.twld/.tplr) are never double-decompressed.
            var finalSource = tmpRaw;
            var finalBytes = written;
            var rawMatchesSha = expectedSha != null && FileMatchesSha1(tmpRaw, expectedSha);
            var needsUnwrap = !rawMatchesSha &&
                ((expectedRawSize > 0 && expectedFileSize != expectedRawSize && written != expectedRawSize) ||
                 (expectedSha != null && written > 4));

            if (needsUnwrap && TryUnwrapSteamCloudArchive(tmpRaw, tmpOut, expectedRawSize, expectedSha, out var unwrappedBytes))
            {
                finalSource = tmpOut;
                finalBytes = unwrappedBytes;
            }

            ct.ThrowIfCancellationRequested();
            if (finalBytes == 0 || (expectedRawSize > 0 && finalBytes != expectedRawSize) ||
                (expectedSha != null && !rawMatchesSha && finalSource == tmpRaw))
                throw new InvalidDataException("Steam Cloud save verification failed");
            File.Move(finalSource, destination, true);
            return new JsonObject
            {
                ["appId"] = appId,
                ["filename"] = filename,
                ["path"] = destination,
                ["bytes"] = finalBytes,
            };
        }
        finally
        {
            try { if (File.Exists(tmpRaw)) File.Delete(tmpRaw); } catch { }
            try { if (File.Exists(tmpOut)) File.Delete(tmpOut); } catch { }
        }
    }

    private static bool FileMatchesSha1(string path, byte[] expectedSha)
    {
        using var fs = File.OpenRead(path);
        var actual = SHA1.HashData(fs);
        return CryptographicOperations.FixedTimeEquals(actual, expectedSha);
    }

    private static bool TryUnwrapSteamCloudArchive(
        string inputPath,
        string outputPath,
        uint expectedRawSize,
        byte[]? expectedSha,
        out long outBytes)
    {
        outBytes = 0;
        byte[] magic = new byte[4];
        using (var probe = File.OpenRead(inputPath))
        {
            if (probe.Read(magic, 0, 4) < 4) return false;
        }

        // A native .twld/.tplr may itself be gzip. Accept a wrapper only when
        // the inner file matches Steam's metadata, with the digest taking priority.
        bool Extract(Stream source, out long size)
        {
            size = 0;
            using (var dst = File.Create(outputPath))
            {
                var buf = new byte[64 * 1024];
                int n;
                while ((n = source.Read(buf, 0, buf.Length)) > 0)
                {
                    size += n;
                    if (size > 256L * 1024 * 1024) return false;
                    dst.Write(buf, 0, n);
                }
            }
            return expectedSha != null ? FileMatchesSha1(outputPath, expectedSha) :
                expectedRawSize > 0 && size == expectedRawSize;
        }

        try
        {
            if (magic is [0x50, 0x4B, 0x03, 0x04])
            {
                using var zip = ZipFile.OpenRead(inputPath);
                if (zip.Entries.Count != 1 || zip.Entries[0].Length > 256L * 1024 * 1024) return false;
                using var entry = zip.Entries[0].Open();
                return Extract(entry, out outBytes);
            }
            if (magic is [0x1F, 0x8B, ..])
            {
                using var src = File.OpenRead(inputPath);
                using var gz = new GZipStream(src, CompressionMode.Decompress);
                return Extract(gz, out outBytes);
            }
        }
        catch (InvalidDataException) { return false; }
        return false;
    }
}
