using System.Reflection;
using MagicStorage.UI.Input;
using MagicStorage.UI.States;
using Microsoft.Xna.Framework;
using MobileJoystick;
using MonoMod.RuntimeDetour;
using Terraria.ModLoader;
using Terraria.UI;

internal static class MagicStorageSearch
{
    private sealed class StorageMod : Mod { public override string Name => "MagicStorage"; }

    internal static void CheckClicks(Action<bool, string> check)
    {
        const BindingFlags hidden = BindingFlags.NonPublic | BindingFlags.Static;
        var mods = (IDictionary<string, Mod>)typeof(ModLoader).GetField("modsByName", hidden)!.GetValue(null)!;
        var mod = new StorageMod();
        typeof(Mod).GetProperty(nameof(Mod.Code))!.SetValue(mod, typeof(StorageMod).Assembly);
        var record = typeof(MobileExternalUiSystem).GetMethod("RecordInterface", hidden)!
            .CreateDelegate<Action<UserInterface, UIState>>();
        int requests = 0;
        // Stop at the Android boundary. The game still dispatches the real bubbling UI click.
        using var keyboard = new Hook(typeof(MobileTextInputSystem).GetMethod("FocusNativeField", hidden)!,
            (Action<Rectangle>)(_ => requests++));
        var current = typeof(MobileControlsSession).GetField("current", hidden)!;
        var previous = current.GetValue(null);
        var session = new MobileControlsSession();
        var instances = typeof(MobileControlsSession).GetField("instances", BindingFlags.NonPublic | BindingFlags.Instance)!;
        ((Dictionary<Type, MobileSystem>)instances.GetValue(session)!).Add(typeof(MobileMenuSystem), new MobileMenuSystem());
        var system = new MobileExternalUiSystem();
        foreach (var state in new BaseStorageUI[] { new StorageUIState(), new CraftingUIState() }) {
            var ui = new UserInterface();
            var search = new NewUISearchBar();
            var other = new UIElement();
            state.Append(search);
            state.Append(other);
            void Tap(UIElement target) => target.LeftClick(new UIMouseEvent(target, Vector2.Zero));
            requests = 0;
            mods.Add(mod.Name, mod);
            try {
                current.SetValue(null, session);
                system.PostSetupContent();
                record(ui, state);
                Tap(other);
                check(requests == 0, "Other Magic Storage controls do not open the keyboard");
                Tap(search);
                check(requests == 1, $"{state.GetType().Name} search requests the keyboard on tap");
                system.OnWorldUnload();
                Tap(search);
                check(requests == 1, "Leaving the world detaches Magic Storage search");
                record(ui, state);
                Tap(search);
                check(requests == 2, "Reopening Magic Storage binds the search field once");
            }
            finally {
                current.SetValue(null, previous);
                mods.Remove(mod.Name);
                system.Unload();
            }
            Tap(search);
            check(requests == 2, "Unloading Magic Storage removes its keyboard handler");
        }
        requests = 0;
        try {
            system.PostSetupContent();
            var state = new StorageUIState();
            var search = new NewUISearchBar();
            state.Append(search);
            record(new UserInterface(), state);
            search.LeftClick(new UIMouseEvent(search, Vector2.Zero));
            check(requests == 0, "Reloading without Magic Storage leaves the search adapter inactive");
        }
        finally { system.Unload(); }
    }
}

namespace MagicStorage.UI.States
{
    internal abstract class BaseStorageUI : UIState { }
    internal sealed class StorageUIState : BaseStorageUI { }
    internal sealed class CraftingUIState : BaseStorageUI { }
}

namespace MagicStorage.UI.Input
{
    internal sealed class NewUISearchBar : UIElement { }
}
