using System;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Threading;
using Terraria;
using Terraria.IO;

namespace MobileJoystick;

/// <summary>
/// Fork-only prototype: saves the active single-player world and player when Android backgrounds the game.
/// The lifecycle request is polled on the managed game thread, then the files are written on a worker.
/// </summary>
internal static class MobileBackgroundSave
{
    private const string Tag = "[BackgroundSave]";
    private static readonly object PendingLock = new();
    private static int running;
    private static int pending;
    private static bool bridgeUnavailable;
    private static PlayerFileData pendingPlayer;

    [DllImport("main", EntryPoint = "tml_pocket_bridge_take_background_save_request")]
    private static extern int TakeRequest();

    [DllImport("main", EntryPoint = "tml_pocket_bridge_publish_background_save_started")]
    private static extern void PublishStarted();

    internal static void Poll()
    {
        if (bridgeUnavailable) return;
        int request;
        try { request = TakeRequest(); }
        catch (Exception error) when (error is DllNotFoundException or EntryPointNotFoundException) {
            bridgeUnavailable = true;
            Console.WriteLine($"{Tag} native bridge unavailable: {error.Message}");
            return;
        }
        if (request == 0) return;

        string skip = null;
        PlayerFileData playerFile = null;
        if (Main.dedServ) skip = "dedicated server";
        else if (Main.gameMenu) skip = "not in a world";
        else if (!Main.autoSave) skip = "Autosave disabled in game settings";
        else if (Main.netMode != 0) skip = $"netMode={Main.netMode}";
        else if (Main.ActivePlayerFileData == null) skip = "no active player file";
        else if (Main.player == null || Main.myPlayer < 0 || Main.myPlayer >= Main.player.Length) skip = "player unavailable";
        else playerFile = Main.ActivePlayerFileData;

        if (skip != null) {
            Console.WriteLine($"{Tag} skipped: {skip}");
            PublishStartedSafe();
            return;
        }

        lock (PendingLock) pendingPlayer = playerFile;
        if (Interlocked.CompareExchange(ref running, 1, 0) == 0) StartWorker();
        else {
            Interlocked.Exchange(ref pending, 1);
            Console.WriteLine($"{Tag} queued behind active save");
        }

        Console.WriteLine($"{Tag} accepted lifecycle request");
        PublishStartedSafe();
    }

    private static void PublishStartedSafe()
    {
        try { PublishStarted(); }
        catch (Exception error) when (error is DllNotFoundException or EntryPointNotFoundException) {
            bridgeUnavailable = true;
            Console.WriteLine($"{Tag} native bridge unavailable: {error.Message}");
        }
    }

    private static void StartWorker()
    {
        var worker = new Thread(WorkerLoop) {
            IsBackground = true,
            Name = "MobileBackgroundSave",
        };
        worker.Start();
    }

    private static void WorkerLoop()
    {
        while (true) {
            Interlocked.Exchange(ref pending, 0);
            PlayerFileData playerFile;
            lock (PendingLock) {
                playerFile = pendingPlayer;
                pendingPlayer = null;
            }
            SaveOnce(playerFile);
            Interlocked.Exchange(ref running, 0);
            if (Volatile.Read(ref pending) == 0) return;
            if (Interlocked.CompareExchange(ref running, 1, 0) != 0) return;
        }
    }

    private static void SaveOnce(PlayerFileData playerFile)
    {
        var total = Stopwatch.StartNew();
        try {
            Console.WriteLine($"{Tag} worker start");
            if (playerFile != null) {
                var playerWatch = Stopwatch.StartNew();
                Console.WriteLine($"{Tag} saving player");
                Player.SavePlayer(playerFile, false);
                Console.WriteLine($"{Tag} player saved in {playerWatch.ElapsedMilliseconds}ms");
            }
            else {
                Console.WriteLine($"{Tag} skipped player save: no captured player file");
            }

            var worldWatch = Stopwatch.StartNew();
            Console.WriteLine($"{Tag} saving world");
            WorldFile.SaveWorld();
            Console.WriteLine($"{Tag} world saved in {worldWatch.ElapsedMilliseconds}ms");
            Console.WriteLine($"{Tag} complete in {total.ElapsedMilliseconds}ms");
        }
        catch (Exception error) {
            Console.WriteLine($"{Tag} failed after {total.ElapsedMilliseconds}ms: {error}");
        }
    }
}
