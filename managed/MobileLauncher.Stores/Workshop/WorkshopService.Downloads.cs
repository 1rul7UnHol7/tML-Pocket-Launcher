using System.IO.Compression;
using System.Security.Cryptography;
using System.Text.Json.Nodes;
using MobileLauncher.Stores.Steam;
using SteamKit2;
using SteamKit2.CDN;

namespace MobileLauncher.Stores.Workshop;

internal static partial class WorkshopService
{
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
            progress("Loading Workshop item details…", -1);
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
                progress("Downloading Workshop files…", -1);
                if (detail.file_size > (ulong)MaximumFileSize)
                    throw new InvalidDataException("The Workshop file exceeds 1 GB.");
                transferred = await DownloadFileAsync(detail.file_url, file, (long)detail.file_size, progress, ct);
            }
            else if (detail.hcontent_file != 0)
            {
                progress("Fetching the Steam Workshop download manifest…", -1);
                transferred = await DownloadManifestContentAsync(client, appId, detail.hcontent_file, file, progress, ct);
            }
            else
                throw new IOException("This Workshop item has no downloadable content file.");
            File.WriteAllText(complete, transferred.ToString(System.Globalization.CultureInfo.InvariantCulture));
            ReportDownload(progress, transferred, transferred);
            progress("Download complete. Sending files to the installer for verification…", 95);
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
            var status = error.StatusCode is null ? "Network connection failed." : $"HTTP {(int)error.StatusCode.Value}";
            throw new IOException($"Workshop download failed ({status}). Check your connection and try again.", error);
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
        if (key.Result != EResult.OK) throw new IOException($"Steam Workshop depot access failed: {key.Result}");
        var code = await content.GetManifestRequestCode(depot, appId, manifestId).WaitAsync(ct);
        if (code == 0) throw new IOException("Steam denied access to the Workshop manifest.");
        var servers = await SteamCdnPool.CreateAsync(client, appId, ct);
        using var cdn = new Client(client);
        var manifest = await servers.FetchAsync(depot,
            (server, auth) => cdn.DownloadManifestAsync(depot, manifestId, code, server, key.DepotKey, cdnAuthToken: auth), ct);
        var files = manifest.Files?.Where(file => !file.Flags.HasFlag(EDepotFileFlag.Directory)).ToArray()
            ?? throw new InvalidDataException("The Steam Workshop manifest contains no files.");
        if (files.Length is 0 or > 20_000) throw new InvalidDataException("Invalid file count in the Steam Workshop manifest.");

        ulong total = 0;
        var paths = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var file in files)
        {
            var path = WorkshopArchivePath(file.FileName);
            if (!paths.Add(path) || !string.IsNullOrEmpty(file.LinkTarget))
                throw new InvalidDataException("The Steam Workshop manifest contains duplicate paths or links.");
            if (file.TotalSize > (ulong)MaximumFileSize - total)
                throw new InvalidDataException("The Workshop content exceeds 1 GB.");
            total += file.TotalSize;
        }
        if (total == 0) throw new InvalidDataException("The Steam Workshop manifest is empty.");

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
                    throw new InvalidDataException("Invalid Workshop file chunk range.");
                if (chunk.ChunkID is not { Length: 20 } digest)
                    throw new InvalidDataException("Invalid Workshop file chunk ID");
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
                throw new InvalidDataException("Workshop file SHA-1 verification failed.");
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
            throw new InvalidDataException("Workshop chunk verification failed");
        var pending = Path.Combine(cache, "pending");
        await File.WriteAllBytesAsync(pending, bytes, ct);
        File.Move(pending, path, true);
        return bytes;
    }

    internal static string WorkshopArchivePath(string path)
    {
        var relative = path.Replace('\\', '/');
        if (relative.Split('/').Any(part => part is "" or "." or ".." || part.Contains(':') || part.Any(char.IsControl)))
            throw new InvalidDataException("The Steam Workshop manifest contains an invalid path.");
        return relative;
    }

    private static void ReportDownload(Action<string, int> progress, long received, long? total)
    {
        static string Megabytes(long bytes) => (bytes / 1_000_000m).ToString(bytes is > 0 and < 10000 ? "0.00####" : "0.00", System.Globalization.CultureInfo.InvariantCulture);
        string size = total is > 0 ? $"{Megabytes(received)}/{Megabytes(total.Value)} MB" : $"{Megabytes(received)} MB";
        progress($"Downloading Workshop content · {size}", total is > 0 ? (int)(received * 90 / total.Value) : -1);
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
            throw new InvalidDataException("Steam returned an invalid Workshop file URL.");
        if (expectedSize < 0 || expectedSize > MaximumFileSize)
            throw new InvalidDataException("The Workshop file exceeds 1 GB.");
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
            if (!IsSteamContentUri(uri)) throw new InvalidDataException("Steam returned an unsupported UGC file URL.");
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
                var location = response.Headers.Location ?? throw new IOException("The Steam file redirect has no destination.");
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
                    throw new InvalidDataException("Invalid Workshop download resume range");
                declaredSize = total;
            }
            else if (response.StatusCode == System.Net.HttpStatusCode.OK)
            {
                offset = 0;
                declaredSize = length;
            }
            else throw new IOException("Invalid Workshop file response");
            if (declaredSize is > MaximumFileSize || (expectedSize > 0 && declaredSize.HasValue && declaredSize != expectedSize))
                throw new InvalidDataException("Invalid Workshop file length.");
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
                        throw new InvalidDataException("The Workshop file exceeds the length limit.");
                    await output.WriteAsync(buffer.AsMemory(0, count), ct);
                    ReportDownload(progress, received, declaredSize);
                }
                await output.FlushAsync(ct);
                if (received == 0 || (declaredSize.HasValue && received != declaredSize))
                    throw new InvalidDataException("The Workshop download is incomplete.");
                return received;
            }
        }
        throw new IOException("Too many redirects for the Steam file.");
    }

    private static bool IsSteamContentUri(Uri uri) => uri.Scheme == Uri.UriSchemeHttps && uri.IsDefaultPort && uri.UserInfo.Length == 0 &&
        (uri.Host == "steamusercontent.com" || uri.Host.EndsWith(".steamusercontent.com", StringComparison.OrdinalIgnoreCase) ||
         uri.Host == "steamcontent.com" || uri.Host.EndsWith(".steamcontent.com", StringComparison.OrdinalIgnoreCase) ||
         uri.Host is "steamuserimages-a.akamaihd.net" or "steamusercontent-a.akamaihd.net" or "steamcontent-a.akamaihd.net" or "steamcdn-a.akamaihd.net");
}
