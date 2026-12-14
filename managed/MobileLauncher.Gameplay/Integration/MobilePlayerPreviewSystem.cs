using System;
using System.Collections.Generic;
using System.IO;
using System.Reflection;
using System.Threading.Tasks;
using Microsoft.Xna.Framework;
using MonoMod.RuntimeDetour;
using Terraria;
using Terraria.IO;
using static MobileJoystick.PlayerPreviewStorage;

namespace MobileJoystick;

// Observes completed native operations only. Never invoke LoadPlayers, GetFileData or
// LoadPlayer independently: those routines can migrate/restore a save and run mod code.
internal sealed class MobilePlayerPreviewSystem : MobileSystem
{
    private readonly List<IDisposable> hooks = new();
    private readonly object gate = new();
    private readonly Dictionary<string, Request> pending = new(StringComparer.Ordinal);
    private readonly Dictionary<string, Stamp> completed = new(StringComparer.Ordinal);
    private sealed record Request(string Path, PlayerFileData File, long Modified, long TplrModified);
    private Request request;
    private PlayerPreviewCapture capture;
    private Task<Stamp> stamp;
    private Task publication;
    private Task<string> modStamp;
    private volatile bool observing;
    private volatile bool hasWork;
    private bool reported;
    private int updatesWithoutDraw;
    public override void Load()
    {
        if (Main.dedServ) return;
        observing = true;
        try {
            Bind(typeof(Main), "LoadPlayers", (Action<Action>)PlayersLoaded);
            Main.OnPreDraw += BeforeDraw;
        } catch (Exception e) {
            Unload();
            Report(e);
        }
    }

    private void Bind(Type type, string name, Delegate callback, params Type[] parameters)
    {
        var method = type.GetMethod(name, BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic,
            null, parameters, null) ?? throw new MissingMethodException(type.FullName, name);
        hooks.Add(new Hook(method, callback));
    }

    public override void Unload()
    {
        observing = false;
        Main.OnPreDraw -= BeforeDraw;
        for (int i = hooks.Count - 1; i >= 0; --i) hooks[i].Dispose();
        hooks.Clear();
        lock (gate) pending.Clear();
        completed.Clear();
        Reset();
    }

    private void PlayersLoaded(Action next)
    {
        next();
        try {
            if (Main.PlayerList != null)
                foreach (PlayerFileData file in Main.PlayerList) Queue(file);
        } catch (Exception e) { Report(e); }
    }

    private void Queue(PlayerFileData file)
    {
        if (file is not { IsCloudSave: false, ServerSideCharacter: false, Player: not null } ||
            string.IsNullOrWhiteSpace(file.Path) || !file.Path.EndsWith(".plr", StringComparison.OrdinalIgnoreCase)) return;
        string path = Path.GetFullPath(file.Path);
        if (!string.Equals(Path.GetFileName(Path.GetDirectoryName(path)), "Players", StringComparison.OrdinalIgnoreCase)) return;
        var companion = Path.ChangeExtension(path, ".tplr");
        var modified = new DateTimeOffset(File.GetLastWriteTimeUtc(path)).ToUnixTimeMilliseconds();
        var tplrModified = File.Exists(companion) ? new DateTimeOffset(File.GetLastWriteTimeUtc(companion)).ToUnixTimeMilliseconds() : 0L;
        lock (gate) {
            if (!observing) return;
            pending[path] = new Request(path, file, modified, tplrModified);
            hasWork = true;
        }
    }

    private void Reset()
    {
        capture = null;
        request = null;
        stamp = null;
        publication = null;
    }

    // Only inspect characters that tModLoader has already loaded at the menu.
    public override void PostUpdateInput()
    {
        if (!observing || !Main.gameMenu) return;
        // Some render paths omit OnPreDraw on the title screen. Keep the metadata pipeline
        // moving there too, on the main thread, without opening a draw pass during input.
        if (hasWork && (++updatesWithoutDraw >= 4 || (request == null && Main.menuMode == 0))) Process(null);
    }

    private void BeforeDraw(GameTime time)
    {
        updatesWithoutDraw = 0;
        Process(time);
    }

    private void Process(GameTime time)
    {
        if (!hasWork || !Program.IsMainThread) return;
        if (!Main.gameMenu || Main.menuMode is not (0 or 888)) return;
        try {
            if (publication != null) {
                if (!publication.IsCompleted) return;
                publication.GetAwaiter().GetResult();
                completed[request.Path] = stamp.Result;
                Reset();
            }
            if (request == null) {
                lock (gate) {
                    if (pending.Count == 0) { hasWork = false; return; }
                    foreach (var candidate in pending.Values) { request = candidate; break; }
                    pending.Remove(request.Path);
                }
                string path = request.Path;
                modStamp ??= Task.Run(() => ModStamp(path));
                stamp = Task.Run(() => ReadStamp(path));
                return;
            }
            if (!stamp.IsCompleted || !modStamp.IsCompleted) return;
            var mods = modStamp.GetAwaiter().GetResult();
            var tag = stamp.GetAwaiter().GetResult();
            if (tag.Modified != request.Modified || tag.TplrModified != request.TplrModified) { Reset(); return; }
            lock (gate) {
                if (pending.TryGetValue(request.Path, out var newer) &&
                    (newer.Modified != tag.Modified || newer.TplrModified != tag.TplrModified)) {
                    Reset(); return;
                }
            }
            if (completed.TryGetValue(request.Path, out var last) && last == tag) { Reset(); return; }
            if (request.File.Path == null || request.Path != Path.GetFullPath(request.File.Path)) { Reset(); return; }
            capture ??= new PlayerPreviewCapture(request.File, tag, request.File.Player.setBonus ?? "");
            if (!capture.Step(time)) return;
            string destination = request.Path;
            var result = capture.Result with { modsHash = mods };
            var pictures = capture.Pictures;
            publication = Task.Run(() => Publish(destination, tag, result, pictures, true));
        } catch (Exception e) { Reset(); Report(e); }
    }

    private void Report(Exception error)
    {
        if (reported) return;
        reported = true;
        MobileControlsSession.Logger.Warn("Player preview unavailable; game saves are unaffected", error);
    }
}
