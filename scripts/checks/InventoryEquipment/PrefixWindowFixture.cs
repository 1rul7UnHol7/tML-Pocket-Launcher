using System.Collections;
using System.Reflection;
using MobileJoystick;
using Terraria.ID;
using Game = Terraria.Main;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.ModLoader;

static class PrefixWindowChecks
{
    internal static void Run(string layer, Player player, Action<Vector2, Action> drop, Action<bool, string> check)
    {
        const BindingFlags flags = BindingFlags.Static | BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic;
        var external = typeof(MobileExternalUiSystem);
        Game.InReforgeMenu = false;
        var prefix = new PrefixWindowFixture();
        var mod = new PrefixFixtureMod();
        typeof(Mod).GetProperty("Code", flags).SetValue(mod, prefix.GetType().Assembly);
        Func<IEnumerable<(string, object)>> panels = () => new[] { ("Prefix", (object)prefix) };
        var api = external.GetMethod("RegisterLegacyView", flags).Invoke(null,
            new object[] { mod, typeof(PrefixViewFixture).FullName, layer, panels, null, null });
        external.GetMethod("LoadHeroPrefix", flags).Invoke(null, new[] { api, prefix.GetType() });
        void RecordPrefix()
        {
            ((IList)external.GetField("drawingLegacyBounds", flags).GetValue(null)).Clear();
            external.GetMethod("RecordLegacyLayer", flags).Invoke(null, new object[] { layer });
        }
        prefix.Update();
        var panel = new MobileInventoryLayout(1600, 720).ReforgePanel;
        check(MobileExternalUiSystem.HeroPrefixVisible && prefix.Position.X > 800 &&
            Math.Abs((prefix.Position.X + prefix.Width) * Game.UIScale - panel.Right) < 1 &&
            Math.Abs(prefix.Position.Y * Game.UIScale - panel.Top) < 1,
            "HERO toolbar opens on the PE reforge anchor without an NPC");
        RecordPrefix();
        var point = (prefix.itemSlot.DrawPosition + new Vector2(20)) * Game.UIScale;
        check(MobileExternalUiSystem.ReceiverAt(point) != null &&
            MobileExternalUiSystem.ReceiverAt(new Vector2(165, 305) * Game.UIScale) == null,
            "HERO slot moves with the window and releases the old hit area");
        drop(point, prefix.itemSlot.PollMouse);
        check(prefix.itemSlot.Item.type == ItemID.GPS && player.inventory[0].IsAir && Game.mouseItem.IsAir &&
            prefix.itemSlot.Presses == 1, "HERO prefix slot accepts one PE drop");
        player.inventory[0] = new Item { type = ItemID.Radar, netID = ItemID.Radar, stack = 1, maxStack = 1, accessory = true };
        drop(point, prefix.itemSlot.PollMouse);
        check(prefix.itemSlot.Item.type == ItemID.Radar && player.inventory[0].type == ItemID.GPS &&
            Game.mouseItem.IsAir && prefix.itemSlot.Presses == 2, "HERO returns the displaced item to the bag");
        var previous = MobileJoystickConfig.Instance.InterfaceLayout;
        var profile = new MobileInterfaceLayoutProfile { ExternalElements = new() };
        profile.ExternalElements["HEROsMod.Legacy/Prefix/PrefixWindowFixture"] = new() { CenterX = .5f, CenterY = .5f, Scale = .8f };
        MobileJoystickConfig.Instance.InterfaceLayout = profile;
        RecordPrefix();
        var edited = new Vector2(800, 360) + (new Vector2(35) - new Vector2(prefix.Width, prefix.Height) / 2) * (.8f * Game.UIScale);
        check(MobileExternalUiSystem.ReceiverAt(edited) != null && MobileExternalUiSystem.ReceiverAt(point) == null,
            "HERO saved position and scale override the reforge anchor");
        MobileJoystickConfig.Instance.InterfaceLayout = previous;
        prefix.Position = new Vector2(810, 105);
        prefix.Update();
        RecordPrefix();
        check(prefix.Position == new Vector2(810, 105) && MobileExternalUiSystem.ReceiverAt(point) == null,
            "HERO keeps a manual window drag");
        point = (prefix.itemSlot.DrawPosition + new Vector2(20)) * Game.UIScale;
        prefix.Visible = false;
        check(!MobileExternalUiSystem.HeroPrefixVisible && MobileExternalUiSystem.ReceiverAt(point) == null,
            "closing HERO immediately restores the regular inventory");
        var system = new MobileExternalUiSystem();
        system.OnWorldUnload();
        prefix = new PrefixWindowFixture();
        prefix.Update();
        check(MobileExternalUiSystem.HeroPrefixVisible && prefix.Position.X > 800, "HERO hooks survive world changes");
        external.GetMethod("UnloadForeignInterfaces", flags).Invoke(null, null);
        check(!MobileExternalUiSystem.HeroPrefixVisible && prefix.Position == new Vector2(130, 270), "HERO unload restores native placement");
    }
}

sealed class PrefixFixtureMod : Mod
{
    public override string Name => "HEROsMod";
}

class PrefixViewFixture
{
    public readonly List<PrefixViewFixture> children = new();
    public Vector2 Position { get; set; }
    public PrefixViewFixture Parent { get; init; }
    public Vector2 DrawPosition => Position + (Parent?.Position ?? Vector2.Zero);
    public Vector2 Origin => Vector2.Zero;
    public float Width { get; init; } = 44;
    public float Height { get; init; } = 44;
    public bool Visible { get; set; } = true;
    public bool OverridesMouse => true;
    public EventHandler onLeftClick;
    public void HandleMouseInput() { }
    public virtual void Update() { }
    public virtual void Draw(SpriteBatch batch) { }
}

sealed class PrefixWindowFixture : PrefixViewFixture
{
    public readonly PrefixSlotFixture itemSlot;
    public PrefixWindowFixture()
    {
        Position = new Vector2(130, 270);
        Width = 280;
        Height = 279;
        itemSlot = new PrefixSlotFixture { Parent = this, Position = new Vector2(15, 15) };
        children.Add(itemSlot);
    }

    [System.Runtime.CompilerServices.MethodImpl(System.Runtime.CompilerServices.MethodImplOptions.NoInlining)]
    public override void Update() => base.Update();
}

sealed class PrefixSlotFixture : PrefixViewFixture
{
    public bool functionalSlot = true;
    public Item Item = new();
    public int Presses;
    public void PollMouse()
    {
        var local = Main.MouseScreen - DrawPosition;
        if (Main.mouseLeft && Main.mouseLeftRelease && local.X >= 0 && local.Y >= 0 && local.X < Width && local.Y < Height)
            onLeftClick(this, EventArgs.Empty);
    }
    public PrefixSlotFixture()
    {
        onLeftClick = (_, _) => {
            Presses++;
            (Main.mouseItem, Item) = (Item, Main.mouseItem);
        };
    }
}
