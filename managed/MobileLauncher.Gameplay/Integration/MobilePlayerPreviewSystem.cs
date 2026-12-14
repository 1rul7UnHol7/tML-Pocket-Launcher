using System;
using System.Collections.Generic;
using System.IO;
using System.Reflection;
using System.Threading.Tasks;
using Microsoft.Xna.Framework;
using MonoMod.RuntimeDetour;
using Terraria;
using Terraria.IO;
using Terraria.ModLoader.IO;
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
    private sealed record Request(string Path, PlayerFileData File, bool Saved, long Modified, long TplrModified, string SetBonus);
    private Request request;
    private PlayerPreviewCapture capture;
    private Task<Stamp> stamp;
    private Task publication;
    private Task<string> modStamp;
    private volatile bool observing;
    private volatile bool hasWork;
    private bool reported;
    private int updatesWithoutDraw;
    private bool showingProgress;
    private void Progress(bool active)
    {
        if (active == showingProgress) return;
        showingProgress = active;
        try { MobileSaveBackupSystem.PreviewStatus(active); }
        catch (Exception error) { Report(error); }
    }
    private sealed record WornSet(Player Owner, int Head, int Chest, int Legs, string Bonus)
    {
        internal bool Matches(Player player) => ReferenceEquals(Owner, player) && player.armor is { Length: >= 3 } armor &&
            armor[0]?.type == Head && armor[1]?.type == Chest && armor[2]?.type == Legs;
    }
    private volatile WornSet lastSet;

    public override void Load()
    {
        if (Main.dedServ) return;
        observing = true;
        try {
            Bind(typeof(Main), "LoadPlayers", (Action<Action>)PlayersLoaded);
            Bind(typeof(Player), "SavePlayerFile_Write", (Action<Action<PlayerFileData, byte[], TagCompound>, PlayerFileData, byte[], TagCompound>)Saved,
                typeof(PlayerFileData), typeof(byte[]), typeof(TagCompound));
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
        lastSet = null;
        Reset();
    }

    private void PlayersLoaded(Action next)
    {
        next();
        try {
            if (Main.PlayerList != null)
                foreach (PlayerFileData file in Main.PlayerList) Queue(file, false);
        } catch (Exception e) { Report(e); }
    }

    private void Saved(Action<PlayerFileData, byte[], TagCompound> next,
        PlayerFileData data, byte[] bytes, TagCompound modData)
    {
        next(data, bytes, modData);
        try {
            if (modData != null)
                foreach (var tag in modData.GetList<TagCompound>("modData"))
                    if (tag.ContainsKey("error")) return;
            Queue(data, true);
        } catch (Exception e) { Report(e); }
    }

    private void Queue(PlayerFileData file, bool saved)
    {
        if (file is not { IsCloudSave: false, ServerSideCharacter: false, Player: not null } ||
            string.IsNullOrWhiteSpace(file.Path) || !file.Path.EndsWith(".plr", StringComparison.OrdinalIgnoreCase)) return;
        string path = Path.GetFullPath(file.Path);
        if (!string.Equals(Path.GetFileName(Path.GetDirectoryName(path)), "Players", StringComparison.OrdinalIgnoreCase)) return;
        var companion = Path.ChangeExtension(path, ".tplr");
        var modified = new DateTimeOffset(File.GetLastWriteTimeUtc(path)).ToUnixTimeMilliseconds();
        var tplrModified = File.Exists(companion) ? new DateTimeOffset(File.GetLastWriteTimeUtc(companion)).ToUnixTimeMilliseconds() : 0L;
        // setBonus is reset by character selection. Capture the already computed string at the
        // completed write, before the menu reuses this Player. Never replay UpdateArmorSets.
        string bonus = saved ? file.Player.setBonus ?? "" : "";
        var observed = lastSet;
        if (saved && string.IsNullOrWhiteSpace(bonus) && observed != null && observed.Matches(file.Player))
            bonus = observed.Bonus;
        lock (gate) {
            if (!observing) return;
            if (!saved && pending.TryGetValue(path, out var prior) && prior.Saved &&
                prior.Modified == modified && prior.TplrModified == tplrModified) return;
            pending[path] = new Request(path, file, saved, modified, tplrModified, bonus);
            hasWork = true;
        }
    }

    private void Reset()
    {
        Progress(false);
        capture = null;
        request = null;
        stamp = null;
        publication = null;
    }

    // Autosaves only replace a pending request: no GPU readback, polling or extra I/O in a world.
    // Wait for the ordinary main/selection menu after quitting; never draw into an active scene.
    public override void PostUpdateInput()
    {
        if (!observing) return;
        if (!Main.gameMenu) {
            // Keep the previous simulated frame's bonus if saving clears transient effects.
            // Only three functional armor slots participate; never inspect vanity here.
            var player = Main.LocalPlayer;
            if (player is { active: true, dead: false } && player.armor is { Length: >= 3 } armor) {
                var previous = lastSet;
                string value = player.setBonus;
                if (string.IsNullOrWhiteSpace(value)) lastSet = null;
                else if (previous == null || previous.Bonus != value || !previous.Matches(player))
                    lastSet = new WornSet(player, armor[0]?.type ?? 0, armor[1]?.type ?? 0, armor[2]?.type ?? 0, value);
            }
            return;
        }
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
        if (!Main.gameMenu || Main.menuMode is not (0 or 888)) { Progress(false); return; }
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
                    foreach (var candidate in pending.Values)
                        if (request == null || candidate.Saved) { request = candidate; if (candidate.Saved) break; }
                    pending.Remove(request.Path);
                }
                Progress(request.Saved);
                string path = request.Path;
                modStamp ??= Task.Run(() => ModStamp(path));
                stamp = Task.Run(() => ReadStamp(path));
                return;
            }
            Progress(request.Saved);
            if (!stamp.IsCompleted || !modStamp.IsCompleted) return;
            var mods = modStamp.GetAwaiter().GetResult();
            var tag = stamp.GetAwaiter().GetResult();
            if (tag.Modified != request.Modified || tag.TplrModified != request.TplrModified) { Reset(); return; }
            lock (gate) {
                if (pending.TryGetValue(request.Path, out var newer) &&
                    (newer.Saved || !request.Saved || newer.Modified != tag.Modified || newer.TplrModified != tag.TplrModified)) {
                    Reset(); return;
                }
            }
            if (!request.Saved && completed.TryGetValue(request.Path, out var last) && last == tag) { Reset(); return; }
            if (request.File.Path == null || request.Path != Path.GetFullPath(request.File.Path)) { Reset(); return; }
            capture ??= new PlayerPreviewCapture(request.File, tag, request.SetBonus);
            if (!capture.Step(time)) return;
            string destination = request.Path;
            var result = capture.Result with { modsHash = mods };
            var pictures = capture.Pictures;
            bool fromSelection = !request.Saved;
            publication = Task.Run(() => Publish(destination, tag, result, pictures, fromSelection));
        } catch (Exception e) { Reset(); Report(e); }
    }

    private void Report(Exception error)
    {
        if (reported) return;
        reported = true;
        MobileControlsSession.Logger.Warn("Player preview unavailable; game saves are unaffected", error);
    }
}
