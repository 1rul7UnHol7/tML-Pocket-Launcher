using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;
using MobileLauncher.Stores;

if (args.Length != 3) return 2;
var root = Path.GetFullPath(args[0]);
var secret = args[1];
var endpoint = args[2];
Directory.CreateDirectory(root);
var steam = new SteamSession();
var gog = new GogSession();
var gate = new SemaphoreSlim(1);
var saveGate = new SemaphoreSlim(1);
var transfers = new Dictionary<string, (CancellationTokenSource Source, bool LocalImport)>();
using var listener = new Socket(AddressFamily.Unix, SocketType.Stream, ProtocolType.Unspecified);
File.Delete(endpoint); // A stopped Android process can leave its filesystem socket behind.
listener.Bind(new UnixDomainSocketEndPoint(endpoint));
listener.Listen(8);
File.WriteAllText(endpoint + ".ready", "");
while (true)
{
    var socket = await listener.AcceptAsync();
    _ = HandleAsync(socket);
}

async Task HandleAsync(Socket socket)
{
    using (socket)
    {
        socket.ReceiveTimeout = 30000;
        using var stream = new NetworkStream(socket);
        using var reader = new StreamReader(stream, new UTF8Encoding(false), false, 8192, true);
        using var writer = new StreamWriter(stream, new UTF8Encoding(false), 8192, true) { AutoFlush = true };
        var entered = false;
        try
        {
            var line = await reader.ReadLineAsync().WaitAsync(TimeSpan.FromSeconds(15));
            if (line == null || line.Length > 100_000) return;
            var request = JsonNode.Parse(line)!.AsObject();
            var supplied = request["secret"]?.GetValue<string>() ?? "";
            if (!CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(secret), Encoding.UTF8.GetBytes(supplied))) return;
            var method = request["method"]!.GetValue<string>();
            var data = request["params"]?.AsObject() ?? [];
            if (method == "cancel")
            {
                bool found;
                lock (transfers)
                {
                    found = transfers.TryGetValue(data["transferId"]!.GetValue<string>(), out var target);
                    if (found) target.Source.Cancel();
                }
                await ReplyAsync(found);
                return;
            }
            var isTransfer = method is "steam.download" or "workshop.download" or "gog.download" or "gog.import";
            // The caller's timeout includes queueing. A probe uses its own connection, independent of account state.
            var budget = TimeSpan.FromSeconds(method == "steam.probe" ? 120 : 90);
            var deadline = Environment.TickCount64 + (long)budget.TotalMilliseconds;
            using var timeout = new CancellationTokenSource(budget);
            var ct = timeout.Token;
            void CheckRequest()
            {
                // One request per socket. Recheck after each wait, even if the timeout callback is delayed.
                ct.ThrowIfCancellationRequested();
                if (Environment.TickCount64 >= deadline || (socket.Poll(0, SelectMode.SelectRead) && socket.Available == 0))
                    throw new OperationCanceledException();
            }

            if (method == "saves.manage")
            {
                JsonObject saved;
                await saveGate.WaitAsync(ct);
                try
                {
                    // A buffered request can reach synchronous save work on the socket accept loop.
                    await Task.Yield();
                    CheckRequest();
                    saved = SaveService.Run(data);
                }
                finally { saveGate.Release(); }
                await ReplyAsync(saved);
                return;
            }

            if (!isTransfer && method is not ("steam.probe" or "steam.verify" or "steam.cloud.list" or "steam.cloud.download" or "workshop.query" or "workshop.details" or "workshop.checkMods" or "workshop.changeHistory" or "workshop.comments.get" or "workshop.comments.post" or "workshop.vote" or "mods.configSchema" or "gog.installers"))
            {
                await gate.WaitAsync(ct);
                entered = true;
                CheckRequest();
            }
            object? result;
            switch (method)
            {
                case "tml.resources": result = TmlResources.Read(data["assembly"]!.GetValue<string>()); break;
                case "mods.configSchema":
                    result = TmodConfigInspector.InspectMod(
                        data["tmodPath"]!.GetValue<string>(),
                        data["modConfigsDir"]!.GetValue<string>(),
                        data["language"]?.GetValue<string>());
                    break;
                case "profiles":
                    static object Profile(JsonObject snapshot, string idKey, string nameKey)
                    {
                        var phase = snapshot["phase"]?.ToString();
                        return new
                        {
                            phase,
                            id = phase == "ready" ? snapshot[idKey]?.ToString() ?? "" : "",
                            name = phase == "ready" ? snapshot[nameKey]?.ToString() ?? "" : "",
                            avatarUrl = phase == "ready" ? snapshot["avatarUrl"]?.ToString() ?? "" : ""
                        };
                    }
                    result = new { steam = Profile(steam.Snapshot(), "steamId", "displayName"), gog = Profile(await gog.SnapshotAsync(false, ct), "userId", "account") };
                    break;
                case "status": result = new { steam = steam.Snapshot(true), gog = await gog.SnapshotAsync(true, ct) }; break;
                case "steam.login": steam.Begin(data); result = steam.Snapshot(); break;
                case "steam.guard": steam.SubmitCode(data["code"]!.GetValue<string>()); result = steam.Snapshot(); break;
                case "steam.reconnect": steam.Reconnect(); result = steam.Snapshot(); break;
                case "steam.resume": steam.Resume(); result = steam.Snapshot(); break;
                case "steam.probe": result = await steam.ProbeAsync(ct); break;
                case "steam.verify": result = await steam.VerifyOwnershipAsync(ct); break;
                case "steam.logout": steam.Logout(); result = true; break;
                case "workshop.query":
                    result = await steam.WithWorkshopConnectionAsync((connection, token) => WorkshopService.QueryAsync(
                        connection.Client,
                        new WorkshopQuery(
                            data["appId"]!.GetValue<uint>(),
                            data["sort"]?.GetValue<string>() ?? "popular",
                            data["page"]?.GetValue<uint>() ?? 1,
                            data["pageSize"]?.GetValue<uint>() ?? 20,
                            data["search"]?.GetValue<string>(),
                            data["category"]?.GetValue<string>(),
                            data["version"]?.GetValue<string>(),
                            data["language"]?.GetValue<string>(),
                            data["days"]?.GetValue<uint>() ?? 90),
                        token), ct);
                    break;
                case "workshop.checkMods":
                    result = await steam.WithWorkshopConnectionAsync((connection, token) =>
                        WorkshopService.CheckModsAsync(connection.Client, data["mods"]!.AsArray(), token), ct);
                    break;
                case "workshop.details":
                    result = await steam.WithWorkshopConnectionAsync((connection, token) => WorkshopService.DetailsAsync(
                        connection.Client,
                        data["appId"]!.GetValue<uint>(),
                        ulong.Parse(data["id"]!.GetValue<string>()),
                        token), ct);
                    break;
                case "workshop.changeHistory":
                    result = await steam.WithWorkshopConnectionAsync((connection, token) => WorkshopService.GetChangeHistoryAsync(
                        connection.Client,
                        ulong.Parse(data["id"]!.GetValue<string>()),
                        data["count"]?.GetValue<uint>() ?? 20,
                        token), ct);
                    break;
                case "workshop.comments.get":
                    result = await WorkshopService.GetCommentsAsync(
                        ulong.Parse(data["creator"]!.GetValue<string>()),
                        ulong.Parse(data["id"]!.GetValue<string>()),
                        data["start"]?.GetValue<uint>() ?? 0,
                        data["count"]?.GetValue<uint>() ?? 15,
                        ct);
                    break;
                case "workshop.comments.post":
                    result = await steam.WithAuthenticatedConnectionAsync((connection, refreshTok, token) => WorkshopService.PostCommentAsync(
                        connection.Client,
                        refreshTok,
                        ulong.Parse(data["creator"]!.GetValue<string>()),
                        ulong.Parse(data["id"]!.GetValue<string>()),
                        data["comment"]!.GetValue<string>(),
                        token), ct);
                    break;
                case "workshop.vote":
                    result = await steam.WithAuthenticatedConnectionAsync((connection, _, token) => WorkshopService.VoteAsync(
                        connection.Client,
                        ulong.Parse(data["id"]!.GetValue<string>()),
                        data["voteUp"]!.GetValue<bool>(),
                        token), ct);
                    break;
                case "steam.cloud.list":
                    result = await steam.WithAuthenticatedConnectionAsync((connection, _, token) =>
                        SteamCloudService.ListCloudAsync(connection.Client, token), ct);
                    break;
                case "steam.cloud.download":
                    result = await steam.WithAuthenticatedConnectionAsync((connection, _, token) =>
                        SteamCloudService.DownloadCloudFileAsync(
                            connection.Client,
                            data["appId"]!.GetValue<uint>(),
                            data["filename"]!.GetValue<string>(),
                            data["destination"]!.GetValue<string>(),
                            data["url"]?.GetValue<string>(),
                            data["sha"]?.GetValue<string>(),
                            data["preferCloudProxy"]?.GetValue<bool>() == true,
                            token), ct);
                    break;
                case "gog.auth": result = new { url = gog.AuthorizationUrl(data["state"]!.GetValue<string>()) }; break;
                case "gog.login": result = await gog.LoginAsync(data["code"]!.GetValue<string>(), false, CheckRequest, ct); break;
                case "gog.restore": result = await gog.LoginAsync(data["refreshToken"]!.GetValue<string>(), true, CheckRequest, ct); break;
                case "gog.logout": await gog.LogoutAsync(CheckRequest, ct); result = true; break;
                case "gog.installers": result = await gog.InstallersAsync(ct); break;
                case "steam.download":
                case "workshop.download":
                case "gog.download":
                case "gog.import":
                    using (var task = new CancellationTokenSource(TimeSpan.FromHours(2)))
                    {
                        var transferId = request["transferId"]!.GetValue<string>();
                        lock (transfers)
                        {
                            var localImport = method == "gog.import";
                            var active = transfers.Values.Count(transfer => transfer.LocalImport == localImport);
                            if (active >= (localImport ? 1 : 5) || !transfers.TryAdd(transferId, (task, localImport)))
                                throw new InvalidOperationException("下载任务已存在或已达到同时下载上限");
                        }
                        var last = Environment.TickCount64;
                        void Progress(string text, int percent)
                        {
                            bool finalWorkshopBytes = method == "workshop.download" && percent == 90;
                            if (Environment.TickCount64 - last < 150 && percent != 100 && !finalWorkshopBytes) return;
                            last = Environment.TickCount64;
                            writer.WriteLine(new JsonObject { ["event"] = "progress", ["message"] = text, ["progress"] = percent }.ToJsonString());
                        }
                        try
                        {
                            if (method == "workshop.download")
                            {
                                result = await DownloadWorkshopAsync(data, Progress, task.Token);
                            }
                            else
                            {
                                var archive = method == "steam.download" ? await steam.DownloadAsync(root, Progress, task.Token, data["installedContent"]?.GetValue<string>())
                                    : method == "gog.import" ? await GogSession.ImportAsync(root, data["file"]!.GetValue<string>(), Progress, task.Token)
                                    : await gog.DownloadAsync(data["id"]!.ToString(), root, Progress, task.Token);
                                result = new { archive };
                            }
                        }
                        finally { lock (transfers) transfers.Remove(transferId); }
                    }
                    break;
                default: throw new ArgumentException("未知商店操作");
            }
            await ReplyAsync(result);
        }
        catch (Exception error)
        {
            var message = error switch
            {
                OperationCanceledException => "操作已取消或超时",
                IOException or InvalidDataException or InvalidOperationException or ArgumentException => error.Message,
                _ => "商店请求失败，请检查网络或重新登录"
            };
            // Never log token endpoint URLs, passwords, response bodies or credentials.
            try { await writer.WriteLineAsync(new JsonObject { ["ok"] = false, ["error"] = message }.ToJsonString()); }
            catch (IOException) { }
        }
        finally { if (entered) gate.Release(); }

        async Task ReplyAsync(object? result) => await writer.WriteLineAsync(new JsonObject
        {
            ["ok"] = true,
            ["data"] = System.Text.Json.JsonSerializer.SerializeToNode(result)
        }.ToJsonString());
    }
}

async Task<JsonObject> DownloadWorkshopAsync(JsonObject data, Action<string, int> progress, CancellationToken ct)
{
    return await steam.WithWorkshopConnectionAsync(async (connection, token) =>
    {
        var appId = data["appId"]!.GetValue<uint>();
        ulong id;
        if (data["localRevision"] is JsonObject)
        {
            if (appId != 1281930 || data["expectedVersion"] == null || data["expectedMod"] is not JsonValue expected ||
                !ulong.TryParse(data["id"]?.GetValue<string>(), out id) || id == 0)
                throw new ArgumentException("无效的本地模组更新请求");
            var match = await WorkshopService.FindModAsync(connection.Client, expected.GetValue<string>(), token);
            if (match?.publishedfileid != id) throw new IOException("工坊匹配已更改，请重新检查更新");
        }
        else if (appId == 1281930 && data["id"] == null && data["expectedMod"] is JsonValue dependency)
        {
            var name = dependency.GetValue<string>();
            var item = await WorkshopService.FindModAsync(connection.Client, name, token)
                ?? throw new IOException($"无法在工坊中唯一匹配依赖模组：{name}");
            id = item.publishedfileid;
        }
        else id = ulong.Parse(data["id"]!.GetValue<string>());
        var taskId = data["taskId"]!.GetValue<long>();
        if (taskId <= 0) throw new ArgumentException("无效的下载任务编号");
        var directory = Path.Combine(Path.GetDirectoryName(endpoint)!, "downloads", $"workshop-{taskId}");
        return await WorkshopService.DownloadAsync(connection.Client, appId, id, directory, progress, token);
    }, ct);
}
