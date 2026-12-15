using System.IO.Compression;
using System.Net;
using System.Security.Cryptography;
using MobileLauncher.Stores;
using SteamKit2.Internal;

var temp = Directory.CreateTempSubdirectory("cloud-routes-");
try
{
    foreach (var scenario in new[] { "cn", "global", "http", "timeout", "corrupt", "deleted", "encrypted", "cancel", "fallback", "gzip", "zip", "invalid" })
    {
        var dest = Path.Combine(temp.FullName, "example.plr");
        File.WriteAllText(dest, "original");
        var bytes = "test save data"u8.ToArray();
        var sha = SHA1.HashData(bytes);
        var routes = new List<bool>();
        var visited = new List<string>();
        using var cancel = new CancellationTokenSource();
        using var fake = new Transport(request =>
        {
            string host = request.RequestUri!.Host;
            visited.Add(host);
            if (host == "list.example" ? request.Headers.Contains("X-Route") :
                request.Headers.GetValues("X-Route").Single() != host)
                throw new Exception("Route header leaked");
            if (scenario == "cancel") { cancel.Cancel(); cancel.Token.ThrowIfCancellationRequested(); }
            if (host == "proxy.example" && scenario == "timeout") throw new TaskCanceledException();
            if (scenario == "fallback" && host != "list.example" || scenario == "http" && host == "proxy.example")
                return new HttpResponseMessage(HttpStatusCode.ServiceUnavailable);
            var content = scenario == "invalid" || scenario == "corrupt" && host == "proxy.example"
                ? new byte[bytes.Length] : bytes;
            if (scenario is "gzip" or "zip")
            {
                using var ms = new MemoryStream();
                if (scenario == "gzip") { using var gz = new GZipStream(ms, CompressionMode.Compress, true); gz.Write(bytes); }
                else
                {
                    using var zip = new ZipArchive(ms, ZipArchiveMode.Create, true);
                    using var entry = zip.CreateEntry("save").Open();
                    entry.Write(bytes);
                }
                content = ms.ToArray();
            }
            return new HttpResponseMessage(HttpStatusCode.OK) { Content = new ByteArrayContent(content) };
        });
        Task<CCloud_ClientFileDownload_Response> Resolve(bool proxy, CancellationToken ct)
        {
            routes.Add(proxy);
            var host = proxy ? "proxy.example" : "direct.example";
            var result = new CCloud_ClientFileDownload_Response
            {
                url_host = host, url_path = "/save", use_https = true, sha_file = sha,
                raw_file_size = (uint)bytes.Length, encrypted = scenario == "encrypted",
                is_explicit_delete = scenario == "deleted"
            };
            result.request_headers.Add(new() { name = "X-Route", value = host });
            return Task.FromResult(result);
        }
        var failed = false;
        try
        {
            await SteamCloudService.DownloadWithRoutesAsync(Resolve, 105600, "example.plr", dest,
                "https://list.example/file", Convert.ToHexString(sha), scenario != "global", cancel.Token, fake);
        }
        catch (Exception e) when ((scenario, e) is ("cancel", OperationCanceledException) or
            ("deleted", FileNotFoundException) or ("encrypted", NotSupportedException) or ("invalid", InvalidDataException))
        {
            failed = true;
        }
        bool[] expected = scenario switch {
            "global" => [false],
            "http" or "timeout" or "corrupt" or "fallback" or "invalid" => [true, false],
            _ => [true],
        };
        if (!routes.SequenceEqual(expected) || failed != (scenario is "deleted" or "encrypted" or "cancel" or "invalid") ||
            (failed ? File.ReadAllText(dest) != "original" : !File.ReadAllBytes(dest).SequenceEqual(bytes)) ||
            Directory.EnumerateFiles(temp.FullName, "*.tmp").Any() ||
            (scenario == "fallback" && visited.Last() != "list.example"))
            throw new Exception($"Failed: {scenario}");
        Console.WriteLine($"PASS {scenario}");
    }
}
finally { temp.Delete(true); }

sealed class Transport(Func<HttpRequestMessage, HttpResponseMessage> reply) : HttpMessageHandler
{
    protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken) =>
        Task.FromResult(reply(request));
}
