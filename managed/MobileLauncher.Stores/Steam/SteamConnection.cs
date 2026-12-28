using SteamKit2;
using SteamKit2.Discovery;

namespace MobileLauncher.Stores.Steam;

internal readonly record struct SteamRoute(ProtocolTypes Protocol, bool Bootstrap = false)
{
    public string Label => (Protocol == ProtocolTypes.Tcp ? "TCP" : "WebSocket") + (Bootstrap ? " · backup server" : "");
}

internal sealed class SteamConnectionException(string message, bool retryable = true) : IOException(message)
{
    public bool Retryable { get; } = retryable;
}

internal interface ISteamConnection : IDisposable
{
    SteamClient Client { get; }
    bool IsConnected { get; }
    event Action<SteamConnectionException>? Disconnected;
    Task ConnectAsync(CancellationToken ct);
    Task LogOnAnonymousAsync(CancellationToken ct);
}

/** A connection owns its callbacks/waiters; an old disconnect cannot fail a new attempt. */
internal sealed class SteamConnection : ISteamConnection, IDebugListener
{
    private readonly string identifier = "tml-" + Guid.NewGuid().ToString("N");
    private readonly SteamRoute route;
    private readonly SteamUser user;
    private readonly CallbackManager callbacks;
    private readonly CancellationTokenSource lifetime = new();
    private readonly TaskCompletionSource<bool> connected = new(TaskCreationOptions.RunContinuationsAsynchronously);
    private readonly TaskCompletionSource<SteamUser.LoggedOnCallback> loggedOn = new(TaskCreationOptions.RunContinuationsAsynchronously);
    private readonly List<IDisposable> subscriptions = [];
    private volatile string diagnostic = "Steam CM connection failed.";
    private SteamConnectionException? disconnectReason;
    private int disposed;
    public SteamClient Client { get; }
    public bool IsConnected => Client.IsConnected && disconnectReason == null;
    public event Action<SteamConnectionException>? Disconnected;

    public SteamConnection(SteamRoute route, Func<HttpClient>? httpClientFactory = null)
    {
        this.route = route;
        var provider = new MemoryServerListProvider();
        if (route.Bootstrap)
            provider.UpdateServerListAsync([
                ServerRecord.CreateWebSocketServer(SmartCMServerList.DefaultServerWebsocket),
                ServerRecord.CreateDnsSocketServer(SmartCMServerList.DefaultServerNetfilter)
            ]).GetAwaiter().GetResult();
        Client = new SteamClient(SteamConfiguration.Create(c => c
            .WithProtocolTypes(route.Protocol).WithConnectionTimeout(TimeSpan.FromSeconds(15))
            .WithDirectoryFetch(!route.Bootstrap).WithServerListProvider(provider)
            .WithHttpClientFactory(_ => httpClientFactory?.Invoke() ?? new HttpClient { Timeout = TimeSpan.FromSeconds(15) })), identifier);
        user = Client.GetHandler<SteamUser>()!;
        callbacks = new CallbackManager(Client);
        subscriptions.Add(callbacks.Subscribe<SteamClient.ConnectedCallback>(_ => connected.TrySetResult(true)));
        subscriptions.Add(callbacks.Subscribe<SteamUser.LoggedOnCallback>(c => loggedOn.TrySetResult(c)));
        subscriptions.Add(callbacks.Subscribe<SteamUser.LoggedOffCallback>(c =>
            OnLost(new SteamConnectionException($"Steam ended the session: {c.Result}", CanRetry(c.Result)))));
        subscriptions.Add(callbacks.Subscribe<SteamClient.DisconnectedCallback>(c =>
        {
            if (!c.UserInitiated) OnLost(new SteamConnectionException($"{route.Label}: {diagnostic}"));
        }));
        DebugLog.Enabled = true;
        DebugLog.AddListener(this);
        _ = Task.Run(() =>
        {
            try { while (!lifetime.IsCancellationRequested) callbacks.RunWaitCallbacks(TimeSpan.FromMilliseconds(100)); }
            catch (Exception) when (lifetime.IsCancellationRequested) { }
            catch (Exception) { OnLost(new SteamConnectionException("Steam callback processing failed.")); }
        });
    }

    private void OnLost(SteamConnectionException error)
    {
        if (Volatile.Read(ref disposed) != 0 || Interlocked.CompareExchange(ref disconnectReason, error, null) != null) return;
        connected.TrySetException(error);
        loggedOn.TrySetException(error);
        Disconnected?.Invoke(error);
    }

    public async Task ConnectAsync(CancellationToken ct)
    {
        Client.Connect();
        try { await connected.Task.WaitAsync(TimeSpan.FromSeconds(25), ct); }
        catch (TimeoutException) { throw new SteamConnectionException($"{route.Label}: connection or server lookup timed out"); }
    }

    public async Task LogOnAnonymousAsync(CancellationToken ct)
    {
        user.LogOnAnonymous();
        var result = await loggedOn.Task.WaitAsync(TimeSpan.FromSeconds(35), ct);
        if (result.Result != EResult.OK)
            throw new SteamConnectionException($"Anonymous Steam sign-in failed: {result.Result}", CanRetry(result.Result));
    }

    internal static bool CanRetry(EResult result) => result is EResult.NoConnection or EResult.ServiceUnavailable or
        EResult.TryAnotherCM or EResult.Timeout or EResult.Busy or EResult.RemoteDisconnect or EResult.ConnectFailed;

    public void WriteLine(string category, string msg)
    {
        if (!category.Contains(identifier, StringComparison.Ordinal)) return;
        diagnostic = ClassifyDiagnostic(msg) ?? diagnostic;
    }

    // Classify connection failures only. Never expose raw SteamKit logs: they can
    // contain exception URLs or other context that does not belong in the UI.
    internal static string? ClassifyDiagnostic(string message)
    {
        if (message.Contains("AuthenticationException", StringComparison.Ordinal) || message.Contains("SSL", StringComparison.OrdinalIgnoreCase) || message.Contains("certificate", StringComparison.OrdinalIgnoreCase)) return "TLS or certificate handshake failed.";
        if (message.Contains("No such host", StringComparison.OrdinalIgnoreCase) || message.Contains("NameResolution", StringComparison.OrdinalIgnoreCase)) return "DNS lookup failed.";
        if (message.Contains("timed out", StringComparison.OrdinalIgnoreCase) || message.Contains("TaskCanceledException", StringComparison.Ordinal)) return "Network request timed out.";
        if (message.Contains("WebSocketException", StringComparison.Ordinal)) return "WebSocket handshake or connection failed.";
        if (message.Contains("SocketException", StringComparison.Ordinal)) return "Network connection refused or interrupted.";
        if (message.Contains("Server record task", StringComparison.Ordinal)) return "Could not fetch the Steam server list.";
        return null;
    }

    public void Dispose()
    {
        if (Interlocked.Exchange(ref disposed, 1) != 0) return;
        DebugLog.RemoveListener(this);
        lifetime.Cancel();
        foreach (var subscription in subscriptions) subscription.Dispose();
        // SteamKit waits synchronously for server discovery during Disconnect.
        // Detach first, then clean up independently so a slow directory request
        // cannot block fallback or the session state lock.
        _ = Task.Run(() =>
        {
            try { Client.Disconnect(); }
            catch (Exception) { /* This retired client cannot affect the active session. */ }
        });
    }
}
