using System.IO.Compression;
using System.IO.Hashing;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using MobileLauncher.Stores.Storage;

namespace MobileLauncher.Stores.Gog;

internal sealed class GogSession
{
    private static readonly JsonObject Client = JsonNode.Parse(typeof(GogSession).Assembly.GetManifestResourceStream("MobileLauncher.Stores.GogClient.json")!)!.AsObject();
    private readonly HttpClient http = new(new HttpClientHandler { AllowAutoRedirect = false }) { Timeout = TimeSpan.FromSeconds(60) };
    private readonly SemaphoreSlim sessionGate = new(1, 1);
    private string accessToken = "", refreshToken = "", account = "", product = "";
    private string userId = "", avatarUrl = "";
    private DateTimeOffset expires;
    private string Text(string key) => Client[key]!.GetValue<string>();
    public string AuthorizationUrl(string state) => "https://auth.gog.com/auth?client_id=" + Uri.EscapeDataString(Text("clientId")) +
        "&redirect_uri=" + Uri.EscapeDataString(Text("redirectUri")) + "&response_type=code&layout=default&brand=gog&state=" + Uri.EscapeDataString(state);

    public async Task<JsonObject> SnapshotAsync(bool credentials, CancellationToken ct)
    {
        await sessionGate.WaitAsync(ct);
        try { return SnapshotLocked(credentials); }
        finally { sessionGate.Release(); }
    }

    private JsonObject SnapshotLocked(bool credentials)
    {
        var result = new JsonObject
        {
            ["phase"] = accessToken.Length == 0 ? "signedOut" : "ready",
            ["account"] = account,
            ["userId"] = userId,
            ["avatarUrl"] = avatarUrl,
            ["owned"] = product.Length > 0,
            ["message"] = accessToken.Length == 0 ? "Signed out" : product.Length > 0 ? "You own Terraria and can download its assets" : "Signed in. Your library does not contain Terraria."
        };
        if (credentials && refreshToken.Length > 0) result["credentials"] = new JsonObject { ["refreshToken"] = refreshToken };
        return result;
    }

    public async Task<JsonObject> LoginAsync(string value, bool refresh, Action checkRequest, CancellationToken ct)
    {
        await sessionGate.WaitAsync(ct);
        try
        {
            checkRequest();
            await LoginLockedAsync(value, refresh, ct);
            return SnapshotLocked(true);
        }
        finally { sessionGate.Release(); }
    }

    private async Task LoginLockedAsync(string value, bool refresh, CancellationToken ct)
    {
        var query = new Dictionary<string, string>
        {
            ["client_id"] = Text("clientId"),
            ["client_secret"] = Text("clientSecret"),
            ["grant_type"] = refresh ? "refresh_token" : "authorization_code",
            [refresh ? "refresh_token" : "code"] = value,
            ["redirect_uri"] = Text("redirectUri")
        };
        using var content = new FormUrlEncodedContent(query);
        // GOG's installed-client token endpoint accepts query parameters, as in the reference.
        var token = await JsonAsync("https://auth.gog.com/token?" + await content.ReadAsStringAsync(ct), false, ct);
        var newAccess = token["access_token"]?.GetValue<string>() ?? throw new IOException("GOG did not return a sign-in token.");
        var newRefresh = token["refresh_token"]?.GetValue<string>() ?? (refresh ? value : "");
        if (string.IsNullOrWhiteSpace(newAccess) || string.IsNullOrWhiteSpace(newRefresh))
            throw new IOException("GOG returned an incomplete login token");
        var newExpiry = DateTimeOffset.UtcNow.AddSeconds(token["expires_in"]?.GetValue<int>() ?? 3600);
        try
        {
            accessToken = newAccess;
            refreshToken = newRefresh;
            expires = newExpiry;
            var user = await JsonAsync("https://embed.gog.com/userData.json", true, ct);
            account = user["username"]?.GetValue<string>() ?? "GOG";
            userId = (user["userId"] ?? user["userIdString"] ?? token["user_id"])?.ToString() ?? "";
            avatarUrl = AvatarAddress(user["avatar"] ?? user["avatarUrl"]);
            await CheckOwnedAsync(ct);
        }
        catch { ClearSessionLocked(); throw; }
    }

    private async Task EnsureTokenAsync(CancellationToken ct)
    {
        if (accessToken.Length == 0) throw new InvalidOperationException("Sign in to GOG first.");
        if (expires < DateTimeOffset.UtcNow.AddMinutes(1)) await LoginLockedAsync(refreshToken, true, ct);
    }

    private async Task CheckOwnedAsync(CancellationToken ct)
    {
        product = "";
        for (var page = 1; page <= 100; page++)
        {
            var library = await JsonAsync($"https://embed.gog.com/account/getFilteredProducts?mediaType=1&search=terraria&page={page}", true, ct);
            foreach (var game in library["products"]?.AsArray() ?? [])
                if (string.Equals(game?["title"]?.GetValue<string>(), "Terraria", StringComparison.OrdinalIgnoreCase))
                    product = game!["id"]!.ToString();
            if (page >= (library["totalPages"]?.GetValue<int>() ?? 1)) break;
        }
    }

    public async Task<JsonArray> InstallersAsync(CancellationToken ct)
    {
        await sessionGate.WaitAsync(ct);
        try { return await InstallersLockedAsync(ct); }
        finally { sessionGate.Release(); }
    }

    private async Task<JsonArray> InstallersLockedAsync(CancellationToken ct)
    {
        await EnsureTokenAsync(ct);
        await CheckOwnedAsync(ct);
        if (product.Length == 0) throw new InvalidOperationException("This GOG account does not own Terraria.");
        var details = await JsonAsync($"https://api.gog.com/products/{product}?expand=downloads", true, ct);
        var installers = new JsonArray();
        foreach (var item in details["downloads"]?["installers"]?.AsArray() ?? [])
        {
            if (item?["os"]?.GetValue<string>() != "linux") continue;
            var files = item["files"]?.AsArray();
            // Do not silently discard a second part of a multipart installer.
            if (files?.Count != 1) continue;
            installers.Add(new JsonObject
            {
                ["id"] = item["id"]!.ToString(),
                ["name"] = item["name"]?.ToString() ?? "Terraria Linux",
                ["version"] = item["version"]?.ToString() ?? "",
                ["language"] = item["language"]?.ToString() ?? "en",
                ["size"] = files[0]?["size"]?.DeepClone() ?? JsonValue.Create(0),
                ["downlink"] = files[0]?["downlink"]?.DeepClone()
            });
        }
        if (installers.Count == 0) throw new IOException("GOG did not return a downloadable single-file Linux installer.");
        return installers;
    }

    public async Task<string> DownloadAsync(string id, string root, Action<string, int> progress, CancellationToken ct)
    {
        JsonNode installer;
        string url;
        await sessionGate.WaitAsync(ct);
        try
        {
            var installers = await InstallersLockedAsync(ct);
            installer = installers.FirstOrDefault(n => n?["id"]?.ToString() == id) ?? throw new ArgumentException("The selected GOG version is no longer available. Refresh the list.");
            var downlinkUrl = installer["downlink"]?.GetValue<string>() ?? throw new IOException("GOG did not return a download link.");
            var link = await JsonAsync(downlinkUrl, true, ct);
            url = link["downlink"]?.GetValue<string>() ?? throw new IOException("GOG download authorization failed.");
        }
        finally { sessionGate.Release(); }
        var directory = Path.Combine(root, "gog-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(directory);
        var downloaded = directory + ".sh";
        var payload = directory + ".payload";
        try
        {
            await DownloadFileAsync(url, downloaded, installer["size"]?.GetValue<long>() ?? 0, progress, ct);
            progress("GOG: Extracting game assets…", 80);
            await ExtractInstallerAsync(downloaded, payload, directory, ct);
            await StoreFiles.PreserveVersionAsync(directory, installer["version"]?.ToString(), ct);
            progress("GOG: Assets extracted. Verifying…", 90);
            return await StoreFiles.PackageAsync(directory, ct);
        }
        finally
        {
            File.Delete(downloaded); File.Delete(payload); Directory.Delete(directory, true);
        }
    }

    private async Task DownloadFileAsync(string address, string path, long expected, Action<string, int> progress, CancellationToken ct)
    {
        using var response = await SendAsync(address, false, ct);
        var total = response.Content.Headers.ContentLength ?? expected;
        if (total is <= 0 or > 8L * 1024 * 1024 * 1024) throw new IOException("Invalid GOG download size.");
        await using var input = await response.Content.ReadAsStreamAsync(ct);
        await using var output = File.Create(path);
        var buffer = new byte[128 * 1024];
        long done = 0;
        while (true)
        {
            var count = await input.ReadAsync(buffer, ct);
            if (count == 0) break;
            done += count;
            if (done > total) throw new IOException("The GOG response exceeds the length in the manifest.");
            await output.WriteAsync(buffer.AsMemory(0, count), ct);
            progress($"GOG: Downloading assets {done / 1048576}/{total / 1048576} MB", (int)(done * 75 / total));
        }
        if (done != total || (expected > 0 && done != expected)) throw new IOException("The GOG download is incomplete. Try again.");
    }

    // GOG Linux makeself bundles contain an appended ZIP after the MojoSetup payload.
    public static async Task<string> ImportAsync(string root, string name, Action<string, int> progress, CancellationToken ct)
    {
        // The native picker copies input here; RPC cannot select arbitrary local files.
        if (Path.GetFileName(name) != name || !name.StartsWith("import-", StringComparison.Ordinal) || !name.EndsWith(".sh", StringComparison.Ordinal))
            throw new ArgumentException("Invalid GOG import path.");
        var input = Path.Combine(root, name);
        var size = new FileInfo(input).Length;
        if (size is <= 0 or > 8L * 1024 * 1024 * 1024) throw new InvalidDataException("Invalid GOG installer size.");
        var directory = Path.Combine(root, "gog-import-" + Guid.NewGuid().ToString("N"));
        var payload = directory + ".payload";
        Directory.CreateDirectory(directory);
        try
        {
            progress("GOG: Extracting the local installer…", 10);
            await ExtractInstallerAsync(input, payload, directory, ct);
            progress("GOG: Verifying assets…", 90);
            return await StoreFiles.PackageAsync(directory, ct);
        }
        finally { File.Delete(payload); Directory.Delete(directory, true); }
    }

    // Parse lengths as data; never invoke sh or execute anything in the installer.
    public static async Task ExtractInstallerAsync(string installer, string payload, string root, CancellationToken ct)
    {
        await using var source = File.OpenRead(installer);
        var header = new byte[Math.Min(source.Length, 1024 * 1024)];
        await source.ReadExactlyAsync(header, ct);
        var text = Encoding.Latin1.GetString(header);
        if (!(text.StartsWith("#!/bin/sh\n", StringComparison.Ordinal) || text.StartsWith("#!/bin/bash\n", StringComparison.Ordinal)))
            throw new InvalidDataException("Select a GOG Linux .sh offline installer. Renamed ZIP files cannot be imported.");
        var linesMatch = Regex.Match(text, @"head -n\s+(\d+)", RegexOptions.CultureInvariant);
        if (!linesMatch.Success) linesMatch = Regex.Match(text, @"(?m)^(?:SKIP|skip)=[""']?(\d+)");
        var sizeMatch = Regex.Match(text, @"(?m)^(?:filesizes|SIZE)=[""']?(\d+)");
        if (!linesMatch.Success || !sizeMatch.Success) throw new InvalidDataException("Unrecognized GOG Linux installer header.");
        var lineCount = int.Parse(linesMatch.Groups[1].Value);
        if (lineCount <= 0 || lineCount > header.Length) throw new InvalidDataException("Invalid line count in the GOG installer.");
        var offset = 0;
        for (var line = 0; line < lineCount; line++)
        {
            var next = Array.IndexOf(header, (byte)'\n', offset);
            if (next < 0) throw new InvalidDataException("The GOG installer header is incomplete.");
            offset = next + 1;
        }
        var start = checked(offset + long.Parse(sizeMatch.Groups[1].Value));
        if (start < offset || start >= source.Length) throw new InvalidDataException("Invalid data offset in the GOG installer.");
        source.Position = start;
        await using (var zipOutput = File.Create(payload)) await source.CopyToAsync(zipOutput, ct);
        using var zip = ZipFile.OpenRead(payload);
        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        long total = 0;
        foreach (var entry in zip.Entries)
        {
            ct.ThrowIfCancellationRequested();
            var path = StoreFiles.ContentPath(entry.FullName) ?? StoreFiles.VersionProbePath(entry.FullName);
            if (path == null || entry.FullName.EndsWith('/')) continue;
            if (path.StartsWith("_version/", StringComparison.Ordinal) &&
                entry.Length > (path.EndsWith("/gameinfo", StringComparison.Ordinal) ? 20480 : 64 * 1024 * 1024))
                throw new InvalidDataException("The GOG version information is too large.");
            if ((entry.ExternalAttributes >> 16 & 0xF000) == 0xA000) throw new InvalidDataException("The GOG assets contain symbolic links.");
            total = checked(total + entry.Length);
            if (total > 8L * 1024 * 1024 * 1024 || !seen.Add(path)) throw new InvalidDataException("The GOG assets are too large or contain duplicate paths.");
            var destination = StoreFiles.Target(root, path);
            await using var input = entry.Open();
            await using var output = File.Create(destination);
            var checksum = new Crc32();
            var buffer = new byte[128 * 1024];
            while (true)
            {
                var count = await input.ReadAsync(buffer, ct);
                if (count == 0) break;
                checksum.Append(buffer.AsSpan(0, count));
                await output.WriteAsync(buffer.AsMemory(0, count), ct);
                if (output.Length > entry.Length) throw new InvalidDataException("A GOG asset exceeds its declared length.");
            }
            if (output.Length != entry.Length) throw new InvalidDataException("GOG asset length verification failed.");
            if (checksum.GetCurrentHashAsUInt32() != entry.Crc32) throw new InvalidDataException("GOG asset CRC verification failed.");
        }
        await StoreFiles.PreserveVersionAsync(root, null, ct);
    }

    private async Task<JsonObject> JsonAsync(string url, bool auth, CancellationToken ct)
    {
        using var response = await SendAsync(url, auth, ct);
        var bytes = await response.Content.ReadAsByteArrayAsync(ct);
        if (bytes.Length > 16 * 1024 * 1024) throw new IOException("The GOG metadata exceeds the size limit.");
        return JsonNode.Parse(bytes)?.AsObject() ?? throw new IOException("GOG returned invalid data.");
    }

    private async Task<HttpResponseMessage> SendAsync(string address, bool auth, CancellationToken ct)
    {
        for (var redirects = 0; redirects < 10; redirects++)
        {
            var uri = new Uri(address);
            if (uri.Scheme != "https" || !(Allowed(uri.Host, "gog.com") || Allowed(uri.Host, "gog-statics.com") || Allowed(uri.Host, "gogcdn.net")))
                throw new IOException("GOG did not return an official HTTPS address.");
            using var request = new HttpRequestMessage(HttpMethod.Get, uri);
            // Never forward a bearer token to download CDNs or across origins.
            if (auth && uri.Host is "embed.gog.com" or "api.gog.com" or "auth.gog.com")
                request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", accessToken);
            request.Headers.UserAgent.ParseAdd("tModLoaderMobileLauncher/0.1.1");
            var response = await http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, ct);
            if ((int)response.StatusCode is >= 300 and < 400 && response.Headers.Location is { } location)
            {
                address = new Uri(uri, location).AbsoluteUri; response.Dispose(); continue;
            }
            if (!response.IsSuccessStatusCode)
            {
                var status = (int)response.StatusCode; response.Dispose();
                throw new IOException($"GOG request failed (HTTP {status}). Sign in again or try later.");
            }
            return response;
        }
        throw new IOException("Too many GOG redirects.");
    }
    private static bool Allowed(string host, string domain) => host == domain || host.EndsWith("." + domain, StringComparison.Ordinal);
    public async Task LogoutAsync(Action checkRequest, CancellationToken ct)
    {
        await sessionGate.WaitAsync(ct);
        try
        {
            checkRequest();
            ClearSessionLocked();
        }
        finally { sessionGate.Release(); }
    }

    internal static string AvatarAddress(JsonNode? avatar)
    {
        if (avatar is JsonObject images) avatar = images["medium"] ?? images["small"] ?? images["large"];
        if (avatar is not JsonValue value || !value.TryGetValue<string>(out var raw) || string.IsNullOrWhiteSpace(raw)) return "";
        var address = raw.Replace("{formatter}", "avm2");
        if (address.StartsWith("//")) address = "https:" + address;
        if (address.Length is 32 or 40 or 64 && address.All(Uri.IsHexDigit))
            return $"https://images.gog-statics.com/{address}_avm2.jpg";
        if (!Uri.TryCreate(address, UriKind.Absolute, out var uri) || uri.Scheme != "https" || !uri.IsDefaultPort ||
            uri.UserInfo.Length != 0 || uri.Host is not ("images.gog-statics.com" or "images.gog.com")) return "";
        return uri.AbsoluteUri;
    }

    private void ClearSessionLocked() { accessToken = ""; refreshToken = ""; account = ""; product = ""; userId = ""; avatarUrl = ""; }
}
