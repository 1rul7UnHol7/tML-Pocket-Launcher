using System;
using System.Collections.Generic;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Threading;
using Mono.Cecil;
using MonoMod.Cil;
using MonoMod.RuntimeDetour;
using Terraria;
using Terraria.ID;
using Terraria.IO;
using Terraria.Map;
using Terraria.ModLoader;
using Terraria.ModLoader.IO;
using Terraria.Social.Steam;

namespace MobileJoystick;

internal sealed class MobileSaveBackupSystem : MobileSystem
{
    private enum BackupEvent { Create = 3, Restore, CommandFailed, Available = 7, Unavailable, SavedAndQuit, PreviewStart, PreviewEnd, MenuRefresh, MapStart, MapEnd }
    private System.Threading.Tasks.Task automatic;

    internal static void PreviewStatus(bool active) => Notify(active ? BackupEvent.PreviewStart : BackupEvent.PreviewEnd);
    private enum Location { Unknown, Title, World, Unavailable }

    [DllImport("main", EntryPoint = "tml_pocket_backup_event")]
    private static extern int Send(BackupEvent value);
    [DllImport("main", EntryPoint = "tml_pocket_backup_command")]
    private static extern int TakeCommand();

    private readonly List<IDisposable> hooks = new();
    private int pendingAutosaves;
    private Func<WorldFileData, Dictionary<string, string>> worldSaveErrors;
    // Ordinary game saves keep their native locking relative to one another. Only a
    // launcher transaction takes exclusive access; its nested native saves are reentrant.
    private readonly ReaderWriterLockSlim writers = new(LockRecursionPolicy.SupportsRecursion);
    private volatile bool enabled;
    private volatile bool entered;
    private volatile bool restoreOnExit;
    private int quitWorkers;
    private int exitResult;
    private string pendingWorld;
    [DllImport("main", EntryPoint = "tml_pocket_world_preview")]
    private static extern int RefreshWorld([MarshalAs(UnmanagedType.LPWStr)] string path, int length);
    private Location published;
    private long nextPoll;

    // The native save routines have several silent early returns (including busy files).
    // Only real writes during this particular call attest to a completed save.
    [ThreadStatic] private static SaveReceipt receipt;
    private sealed class SaveReceipt
    {
        internal readonly PlayerFileData Player = Main.ActivePlayerFileData;
        internal readonly WorldFileData World = Main.ActiveWorldFileData;
        internal bool PlayerWritten, WorldWritten, CaptureMap, MapCaptured;
        internal bool MapWritten = !Main.mapEnabled;
        internal bool Complete => PlayerWritten && WorldWritten && MapWritten;
    }

    public override void Load()
    {
        if (Main.dedServ) return;
        try {
            var errors = typeof(WorldFileData).GetProperty("ModSaveErrors", BindingFlags.Instance | BindingFlags.NonPublic | BindingFlags.Public)
                ?? throw new MissingMemberException(typeof(WorldFileData).FullName, "ModSaveErrors");
            worldSaveErrors = errors.GetGetMethod(true).CreateDelegate<Func<WorldFileData, Dictionary<string, string>>>();
            Bind(typeof(WorldGen), "FinishPlayWorld", (Action<Action>)FinishPlayWorld);
            Bind(typeof(WorldGen), "SaveAndQuitCallBack", (Action<Action<object>, object>)AfterQuit, typeof(object));
            Bind(typeof(Player), "SavePlayer", (Action<Action<PlayerFileData, bool>, PlayerFileData, bool>)SavePlayer, typeof(PlayerFileData), typeof(bool));
            Bind(typeof(WorldFile), "SaveWorld", (Action<Action<bool, bool>, bool, bool>)SaveWorld, typeof(bool), typeof(bool));
            Bind(typeof(MapHelper), "SaveMap", (Action<Action>)SaveMap);
            Bind(typeof(MapHelper), "InternalSaveMap", (Action<Action>)MapWritten);
            Bind(typeof(Player), "SavePlayerFile_Write", (Action<Action<PlayerFileData, byte[], TagCompound>, PlayerFileData, byte[], TagCompound>)PlayerWritten,
                typeof(PlayerFileData), typeof(byte[]), typeof(TagCompound));
            Bind(typeof(Player).Assembly.GetType("Terraria.ModLoader.IO.WorldIO", true), "Save", (Action<Action<string, bool>, string, bool>)WorldWritten,
                typeof(string), typeof(bool));
            TrackAutosaves("saveAndPlay");
            TrackAutosaves("saveToonWhilePlaying");
            enabled = true;
        } catch (Exception error) {
            Unload();
            MobileControlsSession.Logger.Error("Could not install save-backup hooks", error);
        }
    }

    private void Bind(Type type, string name, Delegate hook, params Type[] parameters)
    {
        var method = type.GetMethod(name, BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic, null, parameters, null)
            ?? throw new MissingMethodException(type.FullName, name);
        hooks.Add(new Hook(method, hook));
    }

    // Count work from enqueue to completion, including the interval before a thread-pool
    // worker starts. A late autosave must never write old in-memory data after a restore.
    private void TrackAutosaves(string method)
    {
        var target = typeof(WorldGen).GetMethod(method, BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static, null, Type.EmptyTypes, null)
            ?? throw new MissingMethodException(typeof(WorldGen).FullName, method);
        hooks.Add(new ILHook(target, il => {
            var cursor = new ILCursor(il);
            if (!cursor.TryGotoNext(i => i.Operand is MethodReference m && m.DeclaringType.FullName == typeof(ThreadPool).FullName &&
                m.Name == nameof(ThreadPool.QueueUserWorkItem) && m.Parameters.Count == 2 && m.Parameters[0].ParameterType.FullName == typeof(WaitCallback).FullName))
                throw new InvalidOperationException($"Could not track queued saves in {method}");
            cursor.Remove();
            cursor.EmitDelegate<Func<WaitCallback, object, bool>>(QueueAutosave);
        }));
    }

    private bool QueueAutosave(WaitCallback work, object state)
    {
        Interlocked.Increment(ref pendingAutosaves);
        bool queued = false;
        try {
            queued = ThreadPool.QueueUserWorkItem(value => {
                try { work(value); }
                finally { Interlocked.Decrement(ref pendingAutosaves); }
            }, state);
            return queued;
        } finally { if (!queued) Interlocked.Decrement(ref pendingAutosaves); }
    }

    public override void Unload()
    {
        if (enabled) Notify(restoreOnExit ? BackupEvent.CommandFailed : BackupEvent.Unavailable);
        enabled = false;
        for (int i = hooks.Count - 1; i >= 0; i--) hooks[i].Dispose();
        hooks.Clear();
    }

    private void FinishPlayWorld(Action next)
    {
        next();
        entered = true;
    }

    public override void OnWorldUnload() => entered = false;

    private static bool LocalFiles => Main.netMode == NetmodeID.SinglePlayer && !Main.ServerSideCharacter &&
        Main.ActivePlayerFileData is { IsCloudSave: false, ServerSideCharacter: false } player && !string.IsNullOrEmpty(player.Path) &&
        Main.ActiveWorldFileData is { IsCloudSave: false } world && !string.IsNullOrEmpty(world.Path);

    private Location CurrentLocation()
    {
        if (Volatile.Read(ref quitWorkers) != 0 || restoreOnExit || WorldGen.generatingWorld) return Location.Unavailable;
        if (Main.gameMenu) return Main.menuMode == 0 && !entered ? Location.Title : Location.Unavailable;
        return entered && LocalFiles && Main.LocalPlayer.active ? Location.World : Location.Unavailable;
    }

    // All JNI filesystem transactions run synchronously here, on the game thread. A worker
    // may need the game thread to finish its save. Never wait here while it owns the gate.
    public override void PostUpdateInput()
    {
        if (!enabled || !Program.IsMainThread || automatic is { IsCompleted: false } ||
            Volatile.Read(ref pendingAutosaves) != 0 || Volatile.Read(ref quitWorkers) != 0) return;
        if (!writers.TryEnterWriteLock(0)) return;
        try {
            // Save callbacks can finish one or more frames before the title screen appears.
            // Only enqueue the completed local world, once, regardless of automatic backup settings.
            if (CurrentLocation() == Location.Title && Interlocked.Exchange(ref pendingWorld, null) is string path) {
                try {
                    if (RefreshWorld(path, path.Length) < 0) MobileControlsSession.Logger.Warn("World preview unavailable");
                } catch (Exception error) { MobileControlsSession.Logger.Warn("Could not refresh world preview", error); }
            }
            var completed = (BackupEvent)Interlocked.Exchange(ref exitResult, 0);
            if (completed != 0) {
                restoreOnExit = false;
                // A custom quit callback can redirect to another screen or load a world.
                if (completed == BackupEvent.Restore && CurrentLocation() != Location.Title) completed = BackupEvent.CommandFailed;
                published = Location.Unknown;
                if (completed == BackupEvent.SavedAndQuit) {
                    if (CurrentLocation() == Location.Title && Send(BackupEvent.MenuRefresh) == 1) {
                        // Keep the native save gate around the whole archive, on one worker thread.
                        // The title screen can render and service player captures while it runs.
                        automatic = System.Threading.Tasks.Task.Run(() => {
                            writers.EnterWriteLock();
                            try { Notify(BackupEvent.SavedAndQuit); }
                            catch (Exception error) { MobileControlsSession.Logger.Warn("Automatic backup failed", error); }
                            finally { writers.ExitWriteLock(); }
                        });
                        return;
                    }
                } else Notify(completed);
            }
            Location location = CurrentLocation();
            if (location != published) {
                published = location;
                Notify(location == Location.Unavailable ? BackupEvent.Unavailable : BackupEvent.Available);
            }
            long now = Environment.TickCount64;
            if (now < nextPoll) return;
            nextPoll = now + 100;
            int command = TakeCommand();
            if (command != 0) Execute(command, location);
        } catch (Exception error) when (error is EntryPointNotFoundException or DllNotFoundException) {
            enabled = false;
            MobileControlsSession.Logger.Error("Save-backup bridge unavailable", error);
        } finally { writers.ExitWriteLock(); }
    }

    private void Execute(int command, Location location)
    {
        try {
            if (command is not (1 or 2) || location is not (Location.World or Location.Title)) {
                Notify(BackupEvent.CommandFailed);
                return;
            }
            if (location == Location.Title) {
                Notify(command == 1 ? BackupEvent.Create : BackupEvent.Restore);
                return;
            }
            if (command == 1) {
                if (WorldGen.IsGeneratingHardMode) { Notify(BackupEvent.CommandFailed); return; }
                var save = new SaveReceipt();
                receipt = save;
                try {
                    Player.SavePlayer(save.Player);
                    WorldFile.CacheSaveTime();
                    WorldFile.SaveWorld();
                } finally { receipt = null; }
                Notify(save.Complete ? BackupEvent.Create : BackupEvent.CommandFailed);
            } else {
                restoreOnExit = true;
                SteamedWraps.StopPlaytimeTracking();
                SystemLoader.PreSaveAndQuit();
                Main.menuMode = 10;
                Main.gameMenu = true;
                WorldGen.SaveAndQuit();
            }
        } catch (Exception error) {
            restoreOnExit = false;
            MobileControlsSession.Logger.Error("Could not prepare the save-backup request", error);
            Notify(BackupEvent.CommandFailed);
        }
    }

    private void AfterQuit(Action<object> next, object state)
    {
        Interlocked.Increment(ref quitWorkers);
        bool restore = restoreOnExit;
        var result = BackupEvent.CommandFailed;
        try {
            var save = entered && LocalFiles ? new SaveReceipt { CaptureMap = !restore } : null;
            receipt = save;
            next(state);
            if (!restore && save is { WorldWritten: true, PlayerWritten: true, MapCaptured: false })
                Interlocked.Exchange(ref pendingWorld, save.World.Path);
            if (save?.Complete == true) result = restore ? BackupEvent.Restore : BackupEvent.SavedAndQuit;
        } finally {
            receipt = null;
            if (restore || result == BackupEvent.SavedAndQuit) Volatile.Write(ref exitResult, (int)result);
            Interlocked.Decrement(ref quitWorkers);
        }
    }

    private void SavePlayer(Action<PlayerFileData, bool> next, PlayerFileData data, bool skipMap)
    {
        writers.EnterReadLock();
        try { next(data, skipMap); }
        finally { writers.ExitReadLock(); }
    }

    private void SaveWorld(Action<bool, bool> next, bool cloud, bool resetTime)
    {
        writers.EnterReadLock();
        try { next(cloud, resetTime); }
        finally { writers.ExitReadLock(); }
        // Only the successful local quit write, while the world and mod options are still live.
        if (cloud || receipt is not { CaptureMap: true, WorldWritten: true, PlayerWritten: true } save) return;
        save.CaptureMap = false;
        try {
            Notify(BackupEvent.MapStart);
            try {
                WorldPreviewCapture.Publish(save.World);
                save.MapCaptured = true;
            } finally { Notify(BackupEvent.MapEnd); }
        } catch (Exception error) {
            MobileControlsSession.Logger.Warn("Full map preview unavailable; game saves are unaffected", error);
        }
    }

    private void SaveMap(Action next)
    {
        writers.EnterReadLock();
        try { next(); }
        finally { writers.ExitReadLock(); }
    }

    private static void PlayerWritten(Action<PlayerFileData, byte[], TagCompound> next, PlayerFileData data, byte[] bytes, TagCompound tag)
    {
        next(data, bytes, tag);
        if (receipt == null || receipt.Player != data) return;
        foreach (TagCompound mod in tag.GetList<TagCompound>("modData"))
            if (mod.ContainsKey("error")) return;
        receipt.PlayerWritten = true;
    }

    private void WorldWritten(Action<string, bool> next, string path, bool cloud)
    {
        next(path, cloud);
        if (receipt != null && !cloud && receipt.World.Path == path && worldSaveErrors(receipt.World).Count == 0)
            receipt.WorldWritten = true;
    }

    private static void MapWritten(Action next) { next(); if (receipt != null) receipt.MapWritten = true; }

    private static void Notify(BackupEvent value)
    {
        if (Send(value) < 0) MobileControlsSession.Logger.Warn($"Native save-backup event {value} failed");
    }
}
