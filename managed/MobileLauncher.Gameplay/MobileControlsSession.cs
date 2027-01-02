using System;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Threading;
using System.Threading.Tasks;
using log4net;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using MonoMod.Cil;
using MonoMod.RuntimeDetour;
using Terraria;
using Terraria.ModLoader;
using Terraria.UI;

namespace MobileJoystick;

public abstract class MobileSystem
{
    public virtual void Load() { }
    public virtual void Unload() { }
    public virtual void PostSetupContent() { }
    public virtual void PostAddRecipes() { }
    public virtual void OnWorldUnload() { }
    public virtual void PostUpdateInput() { }
    public virtual void ModifyInterfaceLayers(List<GameInterfaceLayer> layers) { }
    public virtual void ModifyScreenPosition() { }
}

public sealed class MobileControlsSession : IDisposable
{
    private delegate void LoadContent(CancellationToken cancellation);
    private delegate void LoadHook(LoadContent next, CancellationToken cancellation);
    private delegate bool UnloadMods();
    private delegate bool UnloadHook(UnloadMods next);
    private delegate bool DrawNpc(NPC npc, SpriteBatch batch, Vector2 screenPosition, Color color);
    private delegate bool DrawNpcHook(DrawNpc next, NPC npc, SpriteBatch batch, Vector2 screenPosition, Color color);
    private static MobileControlsSession current;
    private readonly Dictionary<Type, MobileSystem> instances = new();
    private readonly List<MobileSystem> loaded = new();
    private readonly List<IDisposable> hooks = new();
    private volatile bool ready;
    private readonly bool publishAndroidInventory = OperatingSystem.IsAndroid() ||
        !string.IsNullOrEmpty(Environment.GetEnvironmentVariable("ANDROID_ROOT"));
    private bool inventoryWorldActive;
    private bool publishedInventoryOpen;
    private static ILog logger;
    internal static ILog Logger => logger ??= LogManager.GetLogger("MobileControls");

    internal static T Get<T>() where T : MobileSystem => (T)current.instances[typeof(T)];
    internal static bool TryGet<T>(out T system) where T : MobileSystem
    {
        if (current != null && current.instances.TryGetValue(typeof(T), out var found)) {
            system = (T)found;
            return true;
        }
        system = null;
        return false;
    }

    public static IDisposable Initialize()
    {
        var session = new MobileControlsSession();
        try
        {
            current = session;
            session.Install();
            Console.WriteLine("[MobileControls] Embedded patch hooks installed.");
            return session;
        }
        catch
        {
            session.Dispose();
            throw;
        }
    }

    private const string SdlInputKey = "MobileLauncher.SdlPointerInput";

    private void Install()
    {
        var textureDirectory = Environment.GetEnvironmentVariable("TML_PE_TEXTURE_CACHE");
        if (!string.IsNullOrEmpty(textureDirectory))
            PeTextureSource.Install(textureDirectory, hooks);

        // The touch patch asks for this sample even before mod content finishes loading.
        AppContext.SetData(SdlInputKey, (Func<bool, (bool UseHardware, (Vector2 Position, bool Pressed)? Touch)>)MobileTouchInput.SamplePointer);
        AppContext.SetData("MobileLauncher.PointerDeviceActive", (Func<bool>)(() =>
            MobileTouchInput.UsingKeyboardMouse || InputDeviceHud.MouseVisible || MobileTrackpad.Enabled
            || MobileJoystickConfig.Instance is { ControlMode: not MobileControlMode.Mobile }));
        AppContext.SetData("MobileLauncher.TouchRightClick", (Func<Vector2?>)MobileTouchInput.ConsumeRightClick);
        hooks.Add(MobileItemDrawing.HookBatchBegin());
        // Install before the first LoadSettings, ahead of mod and mobile UI initialization.
        hooks.Add(new ILHook(typeof(Main).GetMethod("TryPickingDefaultUIScale", BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static), MobileUiScale.PickDefault));
        hooks.Add(new ILHook(typeof(Main).GetMethod("LoadSettings", BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance), MobileUiScale.LoadPreference));
        Hook(typeof(ModContent), "Load", (LoadHook)AfterLoad, typeof(CancellationToken));
        Hook(typeof(ModLoader), "Unload", (UnloadHook)BeforeUnload);
        var updateUI = typeof(SystemLoader).GetMethod(nameof(SystemLoader.UpdateUI), [typeof(GameTime)]);
        hooks.Add(new ILHook(updateUI, il => {
            var cursor = new MonoMod.Cil.ILCursor(il);
            if (!cursor.TryGotoNext(i => i.Operand is Mono.Cecil.MethodReference m && m.Name == nameof(ModSystem.UpdateUI)
                && m.DeclaringType.FullName == typeof(ModSystem).FullName)) {
                Logger.Warn("Could not bind the mod UI layout owner");
                return;
            }
            cursor.Remove();
            cursor.EmitDelegate<Action<ModSystem, GameTime>>(MobileExternalUiSystem.UpdateModSystem);
        }));
        Hook(typeof(SystemLoader), "UpdateUI", (Action<Action<GameTime>, GameTime>)UpdateModUI, typeof(GameTime));
        Hook(typeof(SystemLoader), "PostUpdateInput", (Action<Action>)PostInput);
        Hook(typeof(SystemLoader), "ModifyInterfaceLayers",
            (Action<Action<List<GameInterfaceLayer>>, List<GameInterfaceLayer>>)ModifyLayers, typeof(List<GameInterfaceLayer>));
        Hook(typeof(SystemLoader), "ModifyScreenPosition", (Action<Action>)(next => After(next, system => system.ModifyScreenPosition())));
        Hook(typeof(SystemLoader), "OnWorldLoad", (Action<Action>)WorldLoaded);
        Hook(typeof(SystemLoader), "OnWorldUnload", (Action<Action>)WorldUnloading);
        Hook(typeof(PlayerLoader), "SetControls", (Action<Action<Player>, Player>)SetControls, typeof(Player));
        Hook(typeof(NPCLoader), "PreDraw", (DrawNpcHook)PreDraw, typeof(NPC), typeof(SpriteBatch), typeof(Vector2), typeof(Color));
    }

    private void Hook(Type owner, string name, Delegate handler, params Type[] parameters)
    {
        var method = owner.GetMethod(name, BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic, null, parameters, null)
            ?? throw new MissingMethodException(owner.FullName, name);
        hooks.Add(new Hook(method, handler));
    }

    private void AfterLoad(LoadContent next, CancellationToken cancellation)
    {
        Console.WriteLine("[MobileControls] Waiting for tModLoader content loading.");
        next(cancellation);
        if (Main.dedServ || cancellation.IsCancellationRequested) return;
        Console.WriteLine("[MobileControls] Initializing embedded systems on the game thread.");
        OnGameThread(() =>
        {
            try
            {
                var disabled = (Environment.GetEnvironmentVariable("TML_DISABLED_GAMEPLAY_SYSTEMS") ?? "")
                    .Split(',', StringSplitOptions.RemoveEmptyEntries).ToHashSet(StringComparer.Ordinal);
                var types = typeof(MobileSystem).Assembly.GetTypes().Where(type => !type.IsAbstract && type.IsSubclassOf(typeof(MobileSystem)) && !disabled.Contains(type.FullName))
                    .OrderBy(type => type == typeof(MobileJoystickSystem) ? 0 : type == typeof(MobileMenuSystem) ? 2 : 1)
                    .ThenBy(type => type.Name, StringComparer.Ordinal);
                foreach (var type in types)
                    instances.Add(type, (MobileSystem)Activator.CreateInstance(type, nonPublic: true));
                MobileJoystickConfig.Load();
                foreach (var system in instances.Values)
                {
                    loaded.Add(system);
                    Logger.Debug($"Loading {system.GetType().Name}");
                    system.Load();
                }
                foreach (var system in loaded) system.PostSetupContent();
                foreach (var system in loaded) system.PostAddRecipes();
                if (MobileJoystickConfig.Instance?.EnableMobileControls == true) MobileInteractionHighlight.PrepareEffect();
                ready = true;
                Console.WriteLine($"[MobileControls] Embedded patch active ({loaded.Count} systems).");
            }
            catch (Exception error)
            {
                Logger.Error("Mobile controls initialization failed", error);
                Release();
                throw;
            }
        });
    }

    private bool BeforeUnload(UnloadMods next)
    {
        Stop();
        bool result = next();
        Logger.Debug($"tModLoader content unload returned {result}");
        return result;
    }

    private void PostInput(Action next)
    {
        // Publish HUD buttons and gestures before mods poll the ordinary mouse state.
        if (ready) {
            MobileJoystickInput.PollVirtualMouseRequest();
            if (TryGet<MobileNpcDialogSystem>(out var npcDialog)) npcDialog.PostUpdateInput();
            if (TryGet<MobileExternalUiSystem>(out var externalUi)) externalUi.PostUpdateInput();
            if (TryGet<MobileJoystickSystem>(out var joystick)) joystick.PostUpdateInput();
            if (TryGet<MobileAssignedKeybinds>(out var keybinds)) keybinds.PostUpdateInput();
        }
        if (ready) MobileMouseButtons.PollModInput(next);
        else next();
        if (ready) {
            foreach (var system in loaded)
                if (system is not (MobileJoystickSystem or MobileAssignedKeybinds or MobileNpcDialogSystem or MobileExternalUiSystem)) system.PostUpdateInput();
        }
    }

    private void UpdateModUI(Action<GameTime> next, GameTime time)
    {
        MobileBackgroundSave.Poll();
        if (!ready) { next(time); return; }
        using var input = new MobileUiScale.ModScope(true);
        TryGet<MobileInventorySystem>(out var bag);
        if (bag?.HasExternalDrop == true) {
            bag.UpdateExternalDrop(next, time);
            return;
        }
        bool wasBlocked = Main.blockMouse;
        bool observe = !Main.gameMenu && !MobileDirectPointer.InterfaceActive
            && (MobileDirectPointer.HasContact || bag?.WatchingDrag == true);
        bool wasOverUi = observe && Main.LocalPlayer.mouseInterface;
        bag?.BeginExternalPickup();
        using (new MobileMenuSystem.EditorSceneScope(Main.ingameOptionsWindow && MobileMenuSystem.EditingInterfaceLayout))
            next(time);
        // An unregistered widget may claim the ordinary pointer during UpdateUI.
        // Keep its drag out of subsequent world updates without reissuing the press.
        if (observe && !Main.gameMenu && ((!wasBlocked && Main.blockMouse) || (!wasOverUi && Main.LocalPlayer.mouseInterface))) {
            if (MobileDirectPointer.HasContact) MobileDirectPointer.ClaimInterface();
            else bag.ObserveDragClaim(null);
        }
        bag?.FinishExternalPickup();
    }

    private void ModifyLayers(Action<List<GameInterfaceLayer>> next, List<GameInterfaceLayer> layers)
    {
        if (!ready) { next(layers); return; }
        MobileExternalUiSystem.RememberBaseLayers(layers);
        using (new MobileMenuSystem.EditorSceneScope(Main.ingameOptionsWindow && MobileMenuSystem.EditingInterfaceLayout))
            next(layers);
        MobileExternalUiSystem.IdentifyModLayers(layers);
        foreach (var system in loaded) system.ModifyInterfaceLayers(layers);
        Get<MobileJoystickSystem>().PlaceModUiControls(layers);
        MobileExternalUiSystem.CaptureLayerOrder(layers);
        PublishInventoryOpen(inventoryWorldActive && !Main.gameMenu && Main.playerInventory);
    }

    private void WorldLoaded(Action next)
    {
        next();
        if (ready) inventoryWorldActive = true;
    }

    private void WorldUnloading(Action next)
    {
        ClearInventoryState();
        After(next, system => system.OnWorldUnload());
    }

    private void ClearInventoryState()
    {
        inventoryWorldActive = false;
        PublishInventoryOpen(false);
    }

    private void PublishInventoryOpen(bool open)
    {
        if (!publishAndroidInventory || open == publishedInventoryOpen) return;
        SetInventoryOpen(open ? 1 : 0);
        publishedInventoryOpen = open;
    }

    [DllImport("main", EntryPoint = "tml_pocket_bridge_set_inventory_open")]
    private static extern void SetInventoryOpen(int open);

    private void After(Action next, Action<MobileSystem> run)
    {
        next();
        if (ready)
            foreach (var system in loaded) run(system);
    }

    private void SetControls(Action<Player> next, Player player)
    {
        next(player);
        if (ready) MobileJoystickPlayer.SetControls(player);
    }

    private bool PreDraw(DrawNpc next, NPC npc, SpriteBatch batch, Vector2 screenPosition, Color color) =>
        next(npc, batch, screenPosition, color) && (!ready || MobileInteractionHighlight.PreDraw(npc, batch, screenPosition, color));

    private static void OnGameThread(Action action)
    {
        if (Program.IsMainThread) action();
        else
        {
            var result = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
            Main.QueueMainThreadAction(() =>
            {
                try { action(); result.SetResult(); }
                catch (Exception error) { result.SetException(error); }
            });
            result.Task.GetAwaiter().GetResult();
        }
    }

    private void Release()
    {
        ClearInventoryState();
        for (int index = loaded.Count - 1; index >= 0; index--)
        {
            try { loaded[index].Unload(); }
            catch (Exception error) { Logger.Warn($"Could not unload {loaded[index].GetType().Name}", error); }
        }
        loaded.Clear();
        instances.Clear();
        ExternalUiLayoutRegistry.Clear();
        MobileInteractionHighlight.Unload();
    }

    private void Stop()
    {
        ready = false;
        if (loaded.Count > 0) OnGameThread(Release);
    }

    public void Dispose()
    {
        AppContext.SetData(SdlInputKey, null);
        AppContext.SetData("MobileLauncher.PointerDeviceActive", null);
        AppContext.SetData("MobileLauncher.TouchRightClick", null);
        Stop();
        for (int index = hooks.Count - 1; index >= 0; index--) hooks[index].Dispose();
        hooks.Clear();
        current = null;
    }
}
