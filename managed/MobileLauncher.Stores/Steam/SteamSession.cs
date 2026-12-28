using SteamKit2;

namespace MobileLauncher.Stores.Steam;

internal sealed class SteamSession
{
    private static readonly SteamRoute[] Routes = [new(ProtocolTypes.WebSocket), new(ProtocolTypes.Tcp),
        new(ProtocolTypes.WebSocket, true), new(ProtocolTypes.Tcp, true)];
    private SteamRoute workshopRoute = new(ProtocolTypes.WebSocket, true);
    private readonly object sync = new();
    private readonly SemaphoreSlim workshopConnectionGate = new(1, 1);
    private ISteamConnection? workshopConnection;
    private SteamRoute? workshopConnectionRoute;
    private static bool IsTransient(Exception error) => error is SteamConnectionException { Retryable: true } or TimeoutException or HttpRequestException or System.Net.Sockets.SocketException;

    internal async Task<T> WithWorkshopConnectionAsync<T>(
        Func<ISteamConnection, CancellationToken, Task<T>> operation,
        CancellationToken ct)
    {
        var excludedRoutes = new HashSet<SteamRoute>();
        Exception? lastFailure = null;
        for (var index = 0; index < Routes.Length; index++)
        {
            ct.ThrowIfCancellationRequested();
            var (anonymous, route) = await GetAnonymousWorkshopConnectionAsync(excludedRoutes, ct);
            try
            {
                var result = await operation(anonymous, ct);
                lock (sync)
                {
                    if (!ReferenceEquals(workshopConnection, anonymous) || !anonymous.IsConnected)
                        throw new SteamConnectionException("Anonymous Steam Workshop connection lost");
                }
                return result;
            }
            catch (Exception failure) when (IsTransient(failure) && !ct.IsCancellationRequested)
            {
                lastFailure = failure;
                excludedRoutes.Add(route);
                RetireWorkshopConnection(anonymous);
            }
        }
        throw new IOException("Anonymous Workshop access failed. Check your connection and try again.", lastFailure);
    }

    private async Task<(ISteamConnection Connection, SteamRoute Route)> GetAnonymousWorkshopConnectionAsync(
        HashSet<SteamRoute> excludedRoutes,
        CancellationToken ct)
    {
        await workshopConnectionGate.WaitAsync(ct);
        try
        {
            ISteamConnection? retired;
            SteamRoute preferred;
            lock (sync)
            {
                if (workshopConnection is { IsConnected: true } active &&
                    workshopConnectionRoute is { } activeRoute && !excludedRoutes.Contains(activeRoute))
                    return (active, activeRoute);
                retired = ClearWorkshopConnectionLocked();
                preferred = workshopRoute;
            }
            retired?.Dispose();

            Exception? lastFailure = null;
            foreach (var route in Routes.Prepend(preferred).Distinct().Where(route => !excludedRoutes.Contains(route)))
            {
                ct.ThrowIfCancellationRequested();
                var current = new SteamConnection(route);
                current.Disconnected += _ => RetireWorkshopConnection(current);
                try
                {
                    await current.ConnectAsync(ct);
                    await current.LogOnAnonymousAsync(ct);
                    lock (sync)
                    {
                        if (!current.IsConnected)
                            throw new SteamConnectionException("Anonymous Steam Workshop connection lost");
                        workshopConnection = current;
                        workshopConnectionRoute = route;
                        workshopRoute = route;
                    }
                    return (current, route);
                }
                catch (Exception failure) when (IsTransient(failure) && !ct.IsCancellationRequested)
                {
                    lastFailure = failure;
                    current.Dispose();
                }
                catch
                {
                    current.Dispose();
                    throw;
                }
            }
            throw new IOException("Anonymous Workshop access failed. Check your connection and try again.", lastFailure);
        }
        finally
        {
            workshopConnectionGate.Release();
        }
    }

    private ISteamConnection? ClearWorkshopConnectionLocked()
    {
        var retired = workshopConnection;
        workshopConnection = null;
        workshopConnectionRoute = null;
        return retired;
    }

    private void RetireWorkshopConnection(ISteamConnection current)
    {
        var retired = false;
        lock (sync)
        {
            if (ReferenceEquals(workshopConnection, current))
            {
                ClearWorkshopConnectionLocked();
                retired = true;
            }
        }
        if (retired) current.Dispose();
    }
}
