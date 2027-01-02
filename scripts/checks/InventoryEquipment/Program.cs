using System.Collections;
using System.Reflection;
using System.Runtime.Loader;
using Microsoft.Xna.Framework;
using MobileJoystick;
using Terraria;
using Terraria.GameInput;
using Terraria.ID;
using Terraria.ModLoader;
using Terraria.ModLoader.Default;
using Terraria.UI;
using Game = Terraria.Main;

const BindingFlags flags = BindingFlags.Static | BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic;
string root = File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "source.txt")).Trim();
AssemblyLoadContext.Default.Resolving += (_, id) =>
{
    string path = Directory.EnumerateFiles(Path.Combine(root, "Libraries"), id.Name + ".dll", SearchOption.AllDirectories).FirstOrDefault();
    return path == null ? null : AssemblyLoadContext.Default.LoadFromAssemblyPath(Path.GetFullPath(path));
};
// Initialize the game item APIs without starting graphics, loading saves or installing hooks.
typeof(Game).Assembly.GetType("Terraria.Program").GetField("SavePath", flags).SetValue(null, Path.GetTempPath());
Game.dedServ = true;
Game.myPlayer = 0;
var player = Game.player[0] = new Player();
var modSlots = new ModAccessorySlotPlayer();
ContentInstance.Register(modSlots);
typeof(Player).GetField("modPlayers", flags).SetValue(player, new ModPlayer[] { modSlots });
Game.mouseItem = new Item();
Game.guideItem = new Item();
Recipe.maxRecipes = 0;
Lang.prefix[0] = Terraria.Localization.LocalizedText.Empty;

var bag = new MobileInventorySystem();
var type = bag.GetType();
var session = new MobileControlsSession();
typeof(MobileControlsSession).GetField("current", flags).SetValue(null, session);
var systems = (IDictionary)typeof(MobileControlsSession).GetField("instances", flags).GetValue(session);
systems.Add(type, bag);

// Drive the same press/release path as the inventory renderer, including a drag
// whose start and release both arrived before a draw.
var slotType = type.GetNestedType("InventoryGestureSlot", flags);
var slots = (IList)type.GetField("gestureSlots", flags).GetValue(bag);
object Get(string name) => type.GetField(name, flags).GetValue(bag);
void Set(string name, object value) => type.GetField(name, flags).SetValue(bag, value);
object Call(string name, params object[] args) => type.GetMethod(name, flags).Invoke(bag, args);
object Slot(int index, bool locked = false)
{
    var bounds = new Rectangle(index >= 10 ? 600 : 650, (index % 10) * 50, 48, 48);
    int context = index >= 10 ? ItemSlot.Context.EquipAccessoryVanity : ItemSlot.Context.EquipAccessory;
    var slot = Activator.CreateInstance(slotType, player.armor, context, index, bounds, locked);
    slots.Add(slot);
    return slot;
}
Item Accessory(int id, int wings = 0)
{
    var item = new Item { type = id, netID = id, stack = 1, maxStack = 1, accessory = true, wingSlot = wings };
    item.SetNameOverride("test accessory");
    return item;
}
void Check(bool condition, string name)
{
    if (!condition) throw new InvalidOperationException(name);
    Console.WriteLine("PASS " + name);
}
var layoutType = type.Assembly.GetType("MobileJoystick.MobileInventoryLayout");
Set("layout", Activator.CreateInstance(layoutType, 1280, 576, 18));
Vector2 Center(object slot) => ((Rectangle)slotType.GetProperty("Bounds").GetValue(slot)).Center.ToVector2();
void Gesture(object from, object to)
{
    Set("pointer", Center(from));
    Call("BeginInventoryDrag", from, 0);
    Set("pointerReleased", true);
    Set("pointerReleasePosition", Center(to));
    Call("DrawInventoryGesture", true);
    Set("pointerReleased", false);
}

var a = Slot(3);
var b = Slot(4);
var v = Slot(14);
var empty = Slot(5);
var locked = Slot(8, locked: true);
var wings = player.armor[3] = Accessory(ItemID.AngelWings, 1);
var boots = player.armor[4] = Accessory(ItemID.HermesBoots);
var gps = player.armor[14] = Accessory(ItemID.GPS);
Set("touchInput", true);
Set("pointer", Center(a));
Call("BeginInventoryDrag", a, 0);
Check((bool)Call("CanDropOnSlot", a, b), "occupied accessory accepts wings");
Call("OpenItemDetails", a);
Set("pointer", Center(b));
Call("UpdateDragDistance", Center(b));
Check((bool)Call("IsHighlightedDropSlot", b) && !(bool)Call("IsHighlightedDropSlot", a)
    && Get("itemDetailsItem") == null, "drag hides tooltip and highlights only the destination");
Check(player.armor[3] == wings && player.armor[4] == boots && Game.mouseItem.IsAir, "preview is read-only");
Call("CancelInventoryGesture");
Check(Get("dragSource") == null && player.armor[3] == wings && Game.mouseItem.IsAir, "interrupted drag cancels safely");

// Actual wing equipment also fires a graphics-client achievement. Exercise
// the native three-click transfer with an accessory that needs no client.
var shell = player.armor[3] = Accessory(ItemID.CelestialShell);
Gesture(a, b);
Check(player.armor[3].type == ItemID.HermesBoots && player.armor[4] == shell && Game.mouseItem.IsAir, "native accessory swap");
Check(Get("itemDetailsItem") == shell, "tooltip follows drag");
Gesture(b, a);
Gesture(a, b);
Check(Get("itemDetailsItem") == shell && player.armor[4] == shell && Game.mouseItem.IsAir, "continuous reordering");

Gesture(v, v);
Check(player.armor[14] == gps && Get("itemDetailsItem") == gps, "single tap inspects");
Gesture(v, v);
Check(player.armor[4] == gps && player.armor[14] == shell && Game.mouseItem.IsAir, "paired swap");
Check(Get("itemDetailsItem") == shell, "tooltip stays at tapped slot");

Gesture(v, empty);
Check(player.armor[14].IsAir && player.armor[5].type == ItemID.CelestialShell && Game.mouseItem.IsAir,
    "drag from vanity to empty functional cell");
Check(Get("itemDetailsItem") == player.armor[5] && Get("selectedEquipmentItem") == player.armor[5],
    "selection follows native transfer even if the item instance changes");
Gesture(empty, locked);
Check(player.armor[8].IsAir && player.armor[5].type == ItemID.CelestialShell && Game.mouseItem.IsAir, "locked target rejected");
player.itemAnimation = 1;
Gesture(empty, a);
Check(player.armor[3].type == ItemID.HermesBoots && player.armor[5].type == ItemID.CelestialShell, "no swapping during use");
player.itemAnimation = 0;

player.armor[3] = wings;
var otherWings = player.armor[14] = Accessory(ItemID.DemonWings, 2);
Check(!(bool)Call("CanDropOnSlot", v, b), "reject a second functional wing");
Check(!(bool)Call("CanDropOnSlot", b, v), "check the displaced item on the return leg");
Gesture(b, v);
Check(player.armor[4] == gps && player.armor[14] == otherWings && Game.mouseItem.IsAir, "rejected drop leaves both slots untouched");
Gesture(v, v);
Gesture(v, v);
Check(player.armor[4] == gps && player.armor[14] == otherWings && Game.mouseItem.IsAir, "rejected double tap never picks up the item");
player.armor[14] = Accessory(ItemID.CelestialShell);
Check(!(bool)Call("CanDropOnSlot", v, b), "reject a duplicate outside the drag pair");
player.armor[14] = Accessory(ItemID.WeatherRadio);
Gesture(v, v);
Set("lastItemTapMs", Environment.TickCount64 - 1000);
Gesture(v, v);
Check(player.armor[4] == gps && Game.mouseItem.IsAir, "two slow taps only inspect");
Set("touchInput", false);
Gesture(v, v);
Check(Game.mouseItem.IsAir, "mouse and touch cannot combine into a double tap");
Gesture(v, v);
Check(Game.mouseItem.type == ItemID.WeatherRadio && player.armor[14].IsAir, "mouse double click still picks up");
Game.mouseItem = new Item();
Set("touchInput", true);
player.armor[14] = new Item();
Gesture(b, b);
Gesture(b, b);
Check(player.armor[4].IsAir && player.armor[14] == gps && Get("itemDetailsItem") == gps, "functional double tap into empty vanity");

var bagSlot = Activator.CreateInstance(slotType, player.inventory, ItemSlot.Context.InventoryItem, 0, new Rectangle(50, 50, 48, 48), false);
slots.Add(bagSlot);
var originalArmor = player.armor.ToArray();
player.inventory[0] = Accessory(ItemID.Radar);
Gesture(bagSlot, bagSlot);
Set("lastItemTapMs", Environment.TickCount64 - 385);
Gesture(bagSlot, bagSlot);
Check(player.armor.Take(8).Any(item => item.type == ItemID.Radar) && Game.mouseItem.IsAir, "touch double tap equips within half a second");
originalArmor.CopyTo(player.armor, 0);
Item Stack(int id, int count) {
    var item = new Item { type = id, netID = id, stack = count, maxStack = 999 };
    item.SetNameOverride("test stack");
    return item;
}
var potion = player.inventory[0] = Stack(ItemID.IronskinPotion, 10);
Gesture(bagSlot, bagSlot);
Gesture(bagSlot, bagSlot);
Check(potion.stack == 9 && player.inventory[49].type == potion.type && player.inventory[49].stack == 1
    && Game.mouseItem.IsAir && !(bool)Get("pendingSelectedUse"), "split one potion without consuming or carrying it");
var wood = player.inventory[0] = Stack(ItemID.Wood, 99);
Gesture(bagSlot, bagSlot);
Set("lastItemTapMs", Environment.TickCount64 - 550);
Gesture(bagSlot, bagSlot);
Check(wood.stack == 99 && Game.mouseItem.IsAir, "slow bag taps inspect");
player.inventory[0] = Stack(ItemID.Wood, 20);
Gesture(bagSlot, bagSlot);
Check(player.inventory[0].stack == 20, "replacement in the same slot cancels the double tap");
player.itemAnimation = 1;
Gesture(bagSlot, bagSlot);
Check(player.inventory[0].stack == 20 && Game.mouseItem.IsAir, "no split during item use");
player.itemAnimation = 0;
for (int i = 1; i < 50; i++) player.inventory[i] = Stack(ItemID.DirtBlock, 1);
Gesture(bagSlot, bagSlot);
Gesture(bagSlot, bagSlot);
Check(player.inventory[0].stack == 20 && Game.mouseItem.IsAir, "full bag preserves original stack");
Set("touchInput", false);
Gesture(bagSlot, bagSlot);
Gesture(bagSlot, bagSlot);
Check(player.inventory[0].IsAir && Game.mouseItem.stack == 20, "mouse double click still picks up the whole stack");
Game.mouseItem = new Item();
Set("touchInput", true);
for (int i = 0; i < 50; i++) player.inventory[i] = new Item();
var sword = player.inventory[0] = Stack(ItemID.IronBroadsword, 1);
sword.maxStack = 1;
Gesture(bagSlot, bagSlot);
Gesture(bagSlot, bagSlot);
Check(player.inventory[0] == sword && Game.mouseItem.IsAir && Get("itemDetailsItem") == sword, "weapon double tap keeps details open");
var storage = player.bank.item;
player.chest = -2;
var bankSlot = Activator.CreateInstance(slotType, storage, ItemSlot.Context.BankItem, 0, new Rectangle(180, 50, 48, 48), false);
slots.Add(bankSlot);
storage[0] = Stack(ItemID.Wood, 10);
Gesture(bankSlot, bankSlot);
Gesture(bankSlot, bankSlot);
Check(storage[0].stack == 9 && player.inventory[49].stack == 1 && player.inventory[49].type == ItemID.Wood
    && Game.mouseItem.IsAir, "container split moves exactly one item to the bag");
Gesture(bankSlot, bankSlot);
player.chest = -1;
Gesture(bankSlot, bankSlot);
Check(storage[0].stack == 9 && player.inventory[48].IsAir, "closed storage cannot supply a stale double tap");
var coin = Activator.CreateInstance(slotType, player.inventory, ItemSlot.Context.InventoryCoin, 53, new Rectangle(245, 50, 48, 48), false);
var ammo = Activator.CreateInstance(slotType, player.inventory, ItemSlot.Context.InventoryAmmo, 57, new Rectangle(300, 50, 48, 48), false);
slots.Add(coin);
slots.Add(ammo);
player.inventory[53] = Stack(ItemID.CopperCoin, 10);
player.inventory[57] = Stack(ItemID.WoodenArrow, 10);
Gesture(coin, coin);
Gesture(coin, coin);
Check(player.inventory[53].stack == 9 && player.inventory[52].type == ItemID.CopperCoin && player.inventory[52].stack == 1,
    "coin double tap uses the next free coin cell");
Gesture(ammo, ammo);
Gesture(ammo, ammo);
Check(player.inventory[57].stack == 10 && player.inventory[48].IsAir && Game.mouseItem.IsAir,
    "ammo column double tap only inspects");
Set("pointer", Center(coin));
Set("recipeDetailsBounds", new Rectangle(236, 43, 100, 100));
Set("recipeDetailsMaxScroll", 40f);
Call("YieldItemDetailsToSlot");
Check(Get("itemDetailsItem") == player.inventory[57], "scrollable details keep their touch input");
Check((float)Call("DetailOverflow", 189.75f, 189) == 0f && (float)Call("DetailOverflow", 190.75f, 189) == 1f,
    "fractional layout rounding does not create a scroll bar");
Set("recipeDetailsMaxScroll", Call("DetailOverflow", 189.75f, 189));
Call("YieldItemDetailsToSlot");
Check(Get("itemDetailsItem") == null, "short item details yield to the covered cell");

// Simulate a mod with a restricted accessory pair. Both signed contexts
// must reach the mod's CanAcceptItem even if vanilla would accept the item.
var loader = new AccessorySlotLoader();
var loaders = (IDictionary)typeof(LoaderManager).GetField("loadersByType", flags).GetValue(null);
loaders[typeof(AccessorySlotLoader)] = loader;
var definitions = (IList)typeof(AccessorySlotLoader).BaseType.GetField("list", flags).GetValue(loader);
definitions.Add(new RestrictedSlot());
var slotIds = (IDictionary)typeof(ModAccessorySlotPlayer).GetField("slots", flags).GetValue(modSlots);
slotIds.Add("Test/Restricted", 0);
var extra = new[] { Accessory(ItemID.Radar), Accessory(ItemID.WeatherRadio) };
typeof(ModAccessorySlotPlayer).GetField("exAccessorySlot", flags).SetValue(modSlots, extra);
var modA = Activator.CreateInstance(slotType, extra, ItemSlot.Context.ModdedAccessorySlot, 0, new Rectangle(850, 200, 48, 48), false);
var modV = Activator.CreateInstance(slotType, extra, ItemSlot.Context.ModdedVanityAccessorySlot, 1, new Rectangle(800, 200, 48, 48), false);
slots.Add(modA);
slots.Add(modV);
Gesture(modV, modA);
Check(extra[0].type == ItemID.Radar && extra[1].type == ItemID.WeatherRadio && Game.mouseItem.IsAir, "mod slot rejection");
extra[1] = Accessory(ItemID.LifeformAnalyzer);
Gesture(modV, modA);
Check(extra[0].type == ItemID.LifeformAnalyzer && extra[1].type == ItemID.Radar && Game.mouseItem.IsAir, "mod slot swap");

void CheckReforge()
{
    var buffer = (Item[])Get("reforgeSlot");
    buffer[0] = Game.reforgeItem = new Item();
    var layout = new MobileInventoryLayout(1600, 720, 18);
    Set("layout", layout);
    slots.Clear();
    var source = Activator.CreateInstance(slotType, player.inventory, ItemSlot.Context.InventoryItem, 0, layout.Inventory(0).Bounds, false);
    var target = Activator.CreateInstance(slotType, buffer, ItemSlot.Context.PrefixItem, 0, layout.ReforgeSlot.Bounds, false);
    slots.Add(source);
    slots.Add(target);
    sword.damage = 10;
    player.inventory[0] = sword;
    Game.InReforgeMenu = true;
    Set("touchInput", false);
    Gesture(source, target);
    Check(buffer[0].type == sword.type && player.inventory[0].IsAir && Game.mouseItem.IsAir, "mouse drag to reforge");
    Set("touchInput", true);
    Gesture(target, source);
    Check(buffer[0].IsAir && player.inventory[0].type == sword.type && Game.mouseItem.IsAir, "touch drag back from reforge");
    Gesture(source, target);
    Check(buffer[0].type == sword.type && player.inventory[0].IsAir && Game.mouseItem.IsAir, "touch drag to reforge");
    player.inventory[0] = Stack(ItemID.Wood, 12);
    Gesture(source, target);
    Check(buffer[0].type == sword.type && player.inventory[0].stack == 12 && Game.mouseItem.IsAir, "invalid reforge preserves both slots");
    player.inventory[0] = Accessory(ItemID.Radar);
    Gesture(source, target);
    Check(buffer[0].type == ItemID.Radar && player.inventory[0].type == sword.type && Game.mouseItem.IsAir, "touch swap with occupied reforge");

    systems.Add(typeof(MobileMenuSystem), new MobileMenuSystem());
    systems.Add(typeof(MobileMinimapSystem), new MobileMinimapSystem());
    new MobileJoystickConfig().Apply();
    Game.screenWidth = 1600;
    Game.screenHeight = 720;
    Game.GameViewMatrix = new Terraria.Graphics.SpriteViewMatrix(null) { Zoom = Vector2.One };
    PlayerInput.CacheOriginalScreenDimensions();
    PlayerInput.Triggers.Initialize();
    Game.gameMenu = false;
    Game.playerInventory = Game.hasFocus = player.active = true;
    player.tileEntityAnchor.Clear();
    typeof(Player).GetProperty("talkNPC", flags).SetValue(player, 6);
    typeof(Game).GetProperty("npcShop", flags).SetValue(null, 0);
    var visible = (HashSet<Rectangle>)Get("visibleHitAreas");
    visible.Add(layout.Inventory(0).Bounds);
    visible.Add(layout.ReforgeSlot.Bounds);
    Set("touchInput", true);
    Gesture(source, source);
    Gesture(source, source);
    Check(MobileTouchInput.ConsumeRightClick() == Center(source) && MobileTouchInput.ConsumeRightClick() == null
        && Game.mouseItem.IsAir && player.inventory[0] == sword, "weapon double tap publishes exactly one SDL Mouse2 sample");
    Gesture(source, source);
    Gesture(source, source);
    player.inventory[0] = new Item();
    Check(MobileTouchInput.ConsumeRightClick() == null, "a replaced weapon cannot receive a stale right click");
    player.inventory[0] = sword;
    var touches = MobileTouchInput.GetState();
    typeof(MobileTouchInput).GetProperty("HasRawContacts", flags).SetValue(null, true);
    typeof(MobileControlsSession).GetField("ready", flags).SetValue(session, true);
    var updateUi = typeof(MobileControlsSession).GetMethod("UpdateModUI", flags)
        .CreateDelegate<Action<Action<GameTime>, GameTime>>(session);
    void Sample(TouchPhase phase, Vector2 position, TouchPhase? pad = null)
    {
        Game.dedServ = false;
        touches.Clear();
        touches.Add(new MobileTouchContact(17, position, phase));
        if (pad.HasValue) {
            var button = MobileJoystickInput.Layout.Buttons.Single(b => b.Launcher?.Type == "touchpad");
            touches.Add(new MobileTouchContact(18, button.Center, pad.Value));
        }
        var sample = MobileDirectPointer.Sample();
        Check(sample is { Pressed: false }, $"PE slot never publishes a second mouse press ({phase})");
        MobileJoystickInput.Update();
        bag.ReadPointer();
        Game.dedServ = true;
    }
    void StartDrag()
    {
        Sample(TouchPhase.Pressed, Center(source));
        Check((bool)Get("pointerPressed") && (bool)Get("touchInput"), "PE slot receives direct press");
        Call("BeginInventoryDrag", source, 0);
        Set("pointerPressed", false);
        Set("pendingPointerPress", null);
    }
    StartDrag();
    Sample(TouchPhase.Invalid, Center(target));
    Check((bool)Get("pointerCancelled") && Get("dragSource") == null && player.inventory[0].type == sword.type
        && buffer[0].type == ItemID.Radar && Game.mouseItem.IsAir, "cancelled reforge leaves both items in place");
    StartDrag();
    Game.blockMouse = false;
    updateUi(_ => Game.blockMouse = true, new GameTime());
    Game.blockMouse = false;
    Sample(TouchPhase.Moved, Center(target), TouchPhase.Pressed);
    Check(MobileDirectPointer.ScreenPosition == Center(target), "inventory hover tracks the owner, not the pad");
    Check(!(bool)Get("pointerCancelled") && (bool)Get("pointerDown") && !MobileJoystickInput.TouchpadActive
        && (Vector2)Get("pointer") == Center(target), "late UI claim and a pad finger keep the PE drag");
    Sample(TouchPhase.Released, Center(target), TouchPhase.Released);
    Check((bool)Get("pointerReleased") && (Vector2)Get("pointerReleasePosition") == Center(target)
        && !MobileJoystickInput.TouchpadLeft, "release keeps the finger position without an extra pad click");
    Call("DrawInventoryGesture", true);
    Set("pointerReleased", false);
    Check(buffer[0].type == sword.type && player.inventory[0].type == ItemID.Radar && Game.mouseItem.IsAir, "PE release reaches reforge");
    visible.Clear();
    touches.Clear();
    touches.Add(new MobileTouchContact(19, Center(source), TouchPhase.Pressed));
    Check(MobileDirectPointer.Sample() == (Center(source), true), "hidden PE slots release the native pointer");
    MobileDirectPointer.Reset();
    touches.Clear();
    visible.Add(layout.Inventory(0).Bounds);
    CheckModDrop(source, updateUi, point => {
        StartDrag();
        Sample(TouchPhase.Moved, point);
        Check(MobileDirectPointer.ScreenPosition == point && Game.mouseItem.IsAir, "drag hover follows the finger with no pickup");
        Sample(TouchPhase.Released, point);
        Check((bool)Get("pointerReleased") && (Vector2)Get("pointerReleasePosition") == point, "release uses the mod's screen coordinate");
        Call("DrawInventoryGesture", true);
        Set("pointerReleased", false);
        touches.Clear();
    });
}

void CheckModDrop(object source, Action<Action<GameTime>, GameTime> updateUi, Action<Vector2> drag)
{
    typeof(Terraria.Program).GetProperty("MainThread").SetValue(null, Thread.CurrentThread);
    MobileMouseButtons.ScopedUiMouse = new Microsoft.Xna.Framework.Input.MouseState();
    Game.mouseLeft = false;
    Game.mouseLeftRelease = true;
    const string layer = "Fixture: Reforge";
    var external = typeof(MobileExternalUiSystem);
    var roots = (IList)external.GetField("visibleRoots", flags).GetValue(null);
    var layers = (Dictionary<string, int>)external.GetField("layerOrder", flags).GetValue(null);
    var state = new UIState();
    var cell = new ReforgeTestSlot();
    cell.Left.Set(755, 0);
    cell.Top.Set(135, 0);
    cell.Width.Set(50, 0);
    cell.Height.Set(50, 0);
    state.Append(cell);
    var ui = new UserInterface();
    ui.Use();
    ui.SetState(state);
    ui.Recalculate();
    var root = external.GetNestedType("DrawnRoot", flags);
    layers.Add(layer, 1);
    roots.Add(Activator.CreateInstance(root, state, ui, true, layer));
    var point = new Vector2(780, 160);
    var elapsed = TimeSpan.FromMilliseconds(100);
    var clock = new GameTime(elapsed, elapsed);
    ui.Update(clock);
    void Release(int amount = 0)
    {
        Set("touchInput", true);
        Set("pointer", Center(source));
        Call("BeginInventoryDrag", source, amount);
        Set("pointerReleased", true);
        Set("pointerReleasePosition", point);
        Call("DrawInventoryGesture", true);
        Set("pointerReleased", false);
    }
    void Drop(Action<GameTime> update = null, Action draw = null, int amount = 0)
    {
        Release(amount);
        var receiver = new LegacyGameInterfaceLayer(layer, () => true, InterfaceScaleType.None);
        for (int frame = 0; frame < 2; ++frame) {
            updateUi(update ?? ui.Update, clock);
            if (draw != null) {
                using var pointer = bag.ExternalDrawPointer(receiver, 1f);
                draw();
            }
            bag.DrawInventoryForeground();
        }
    }
    void CheckControlCoverage()
    {
        var plan = (ControlLayerPlan)external.GetField("controlLayers", flags).GetValue(null);
        var advance = external.GetMethod("BeginControlCoverage", flags).CreateDelegate<Action>();
        plan.SetPriority(MobilePanelPriority.Smart, true, 0);
        var config = MobileJoystickConfig.Instance;
        const string key = "stick";
        float Draw(bool held = false) => MobileExternalUiSystem.ControlOpacity(key, point, new Vector2(21), held);
        try {
            Check(Draw(true) == 1f && !MobileExternalUiSystem.YieldsToPanel(key, point), "A held stick keeps its finger");
            for (int i = 1; i <= 4; ++i) {
                advance();
                Check(Draw() == 1f - i * .25f && MobileExternalUiSystem.YieldsToPanel(key, point),
                    "A large overlap blocks new contacts throughout the fade");
            }
            var edge = point + new Vector2(28, 0);
            Check(MobileExternalUiSystem.ControlOpacity("edge", edge, new Vector2(20), false) == 1f
                && MobileExternalUiSystem.CoversControl(point, 0) && !MobileExternalUiSystem.CoversControl(edge, 0),
                "A partial overlap leaves the exposed area usable");
            config.RestoreCoveredControls = false;
            cell.Remove();
            advance();
            Check(Draw() == 0, "Manual restore keeps the control hidden for the inventory session");
            config.RestoreCoveredControls = true;
            advance();
            Check(Draw() == 1 && !MobileExternalUiSystem.YieldsToPanel(key, point), "Closing the panel restores the control");
            config.PanelPriority = MobilePanelPriority.HideInInventory;
            Check(MobileJoystickInput.ControlsHidden, "Inventory-only suppression hides touch controls");
            config.PanelPriority = MobilePanelPriority.Smart;
            MobileJoystickInput.TemporarilyHidden = true;
            Check(MobileJoystickInput.ControlsHidden && !config.HideGameControls, "Temporary suppression never changes the profile");
        }
        finally {
            MobileJoystickInput.TemporarilyHidden = false;
            config.PanelPriority = MobilePanelPriority.Smart;
            config.RestoreCoveredControls = true;
            if (cell.Parent == null) state.Append(cell);
            ui.Recalculate();
            MobileExternalUiSystem.ClearControlCoverage();
            plan.Clear();
        }
    }
    void CheckSwaps()
    {
        CheckControlCoverage();
        Check(MobileExternalUiSystem.ReceiverAt(point)?.Element == cell, "hit the visible mod slot");
        var item = player.inventory[0] = Accessory(ItemID.Radar);
        drag(point);
        Check(bag.HasExternalDrop && cell.Presses == 0 && Game.mouseItem.IsAir, "release schedules one placement without invoking the mod");
        updateUi(ui.Update, clock);
        bag.DrawInventoryForeground();
        updateUi(ui.Update, clock);
        bag.DrawInventoryForeground();
        Check(cell.Item.type == ItemID.Radar && player.inventory[0].IsAir && Game.mouseItem.IsAir && cell.Presses == 1,
            "dispatch PE drop to native UIElement once");
        player.inventory[0] = Accessory(ItemID.GPS);
        Drop();
        Check(cell.Item.type == ItemID.GPS && player.inventory[0].type == ItemID.Radar && Game.mouseItem.IsAir && cell.Presses == 2,
            "return displaced mod item to the source");
        cell.Reject = true;
        Drop();
        Check(cell.Item.type == ItemID.GPS && player.inventory[0].type == item.type && Game.mouseItem.IsAir && cell.Presses == 3,
            "mod slot rejection preserves the source and cursor");
        cell.Reject = false;
    }
    void CheckSplitAndCancellation()
    {
        var plain = new UIElement();
        plain.Left.Set(860, 0);
        plain.Top.Set(135, 0);
        plain.Width.Set(50, 0);
        plain.Height.Set(50, 0);
        state.Append(plain);
        ui.Recalculate();
        point = new Vector2(880, 160);
        int clicks = 0;
        plain.OnLeftClick += (_, _) => {
            Check(!Game.mouseLeft && PlayerInput.Triggers.JustReleased.MouseLeft && Game.mouseItem.stack == 4,
                "plain control sees the real split stack on native release");
            Game.mouseItem.stack -= 3;
            clicks++;
        };
        player.inventory[0] = Stack(ItemID.Wood, 12);
        Set("splitSource", source);
        var splitPoint = ((MobileInventoryLayout)Get("layout")).SplitOutput.Bounds.Center.ToVector2();
        Check(MobileJoystickInput.PointerRoute(new MobileTouchContact(23, splitPoint, TouchPhase.Pressed)) == TouchPointerRoute.Control,
            "split output reserves its finger without sending a second native press");
        Set("splitSource", null);
        Drop(amount: 4);
        Check(clicks == 1 && player.inventory[0].stack == 9 && Game.mouseItem.IsAir,
            "unregistered UIElement accepts part of a split and returns the remainder");
        Release();
        plain.Remove();
        updateUi(ui.Update, clock);
        Check(!bag.HasExternalDrop && Game.mouseItem.IsAir && player.inventory[0].stack == 9 && clicks == 1,
            "detached target cancels before pickup");
        point = new Vector2(780, 160);
        Release();
        player.inventory[0] = Accessory(ItemID.Radar);
        updateUi(ui.Update, clock);
        Check(!bag.HasExternalDrop && Game.mouseItem.IsAir && cell.Presses == 3 && player.inventory[0].type == ItemID.Radar,
            "replacement source cannot be picked up by an earlier gesture");
        Release();
        var failure = new InvalidOperationException("Test mod callback failure");
        try { updateUi(_ => throw failure, clock); }
        catch (InvalidOperationException error) when (ReferenceEquals(error, failure)) { }
        Check(!bag.HasExternalDrop && Game.mouseItem.IsAir && !Game.mouseLeft && !PlayerInput.Triggers.Current.MouseLeft
            && player.inventory[0].type == ItemID.Radar, "failed mod update releases the mouse and restores the stack");
        Release();
        updateUi(_ => { }, clock);
        Game.hasFocus = false;
        updateUi(_ => { }, clock);
        Game.hasFocus = true;
        Check(!bag.HasExternalDrop && Game.mouseItem.IsAir && player.inventory[0].type == ItemID.Radar,
            "losing focus returns the carried item without another click");
    }
    void CheckMouseEdges()
    {
        Release();
        updateUi(_ => Check(Game.mouseLeft && Game.mouseLeftRelease && PlayerInput.Triggers.JustPressed.MouseLeft,
            "one destination down edge"), clock);
        updateUi(_ => Check(Game.mouseLeft && !Game.mouseLeftRelease && !PlayerInput.Triggers.JustPressed.MouseLeft,
            "catch-up updates hold without re-arming the press"), clock);
        var pollLayer = new LegacyGameInterfaceLayer(layer, () => true, InterfaceScaleType.None);
        using (bag.ExternalDrawPointer(pollLayer, 1.25f))
            Check(Game.mouseLeft && Game.mouseLeftRelease && Game.MouseScreen == MobileModPopupTouch.LocalPoint(point, 1.25f)
                && MobileMouseButtons.ScopedUiMouse?.LeftButton == Microsoft.Xna.Framework.Input.ButtonState.Pressed,
                "first draw still sees a down edge in the receiver's coordinates");
        using (bag.ExternalDrawPointer(pollLayer, 1.25f))
            Check(!Game.mouseLeft, "drawing the same layer twice cannot repeat the press");
        updateUi(_ => Check(!Game.mouseLeft && PlayerInput.Triggers.JustReleased.MouseLeft,
            "one destination release edge"), clock);
        bag.DrawInventoryForeground();
        Check(Game.mouseItem.IsAir && player.inventory[0].type == ItemID.Radar, "ignored drop restores the real item");
    }
    void CheckCustomLayer()
    {
        // No UIState or ItemSlot.Draw metadata. Only the mod's hover claim is available.
        var savedMouse = PlayerInput.MouseInfo;
        point = new Vector2(800, 360);
        PlayerInput.MouseInfo = MobileMouseButtons.WithUiPointer(default, point, false);
        Release();
        Check(Get("worldDrop") != null && !bag.HasExternalDrop, "world discard waits for later draw layers");
        var drawLayer = external.GetMethod("DrawInterfaceLayer", flags)
            .CreateDelegate<Func<On_GameInterfaceLayer.orig_Draw, GameInterfaceLayer, bool>>();
        var customLayer = new LegacyGameInterfaceLayer("Anonymous", () => true, InterfaceScaleType.None);
        MobileExternalUiSystem.IdentifyModLayers([customLayer]);
        layers.Add(customLayer.Name, 2);
        Game.blockMouse = false;
        drawLayer(_ => { Game.blockMouse = true; return true; }, customLayer);
        Game.blockMouse = false;
        bag.DrawInventoryForeground();
        Check(bag.HasExternalDrop && player.inventory[0].type == ItemID.Radar, "custom layer claims the release before world discard");
        updateUi(_ => Check(!Game.mouseLeft, "draw-only drop stays out of unrelated UI updates"), clock);
        drawLayer(_ => {
            Check(Game.mouseLeft && Game.mouseLeftRelease && Game.mouseItem.type == ItemID.Radar
                && Game.MouseScreen == point, "custom draw receives a native placement without registration");
            return true;
        }, customLayer);
        bag.DrawInventoryForeground();
        updateUi(_ => { }, clock);
        drawLayer(_ => {
            Check(!Game.mouseLeft && PlayerInput.Triggers.JustReleased.MouseLeft, "custom draw receives the paired release");
            return true;
        }, customLayer);
        bag.DrawInventoryForeground();
        MobileExternalUiSystem.IdentifyModLayers([]);
        layers.Remove(customLayer.Name);
        Check(!bag.HasExternalDrop && Game.mouseItem.IsAir && player.inventory[0].type == ItemID.Radar,
            "unaccepted custom drop returns to the bag");
        PlayerInput.MouseInfo = savedMouse;
    }
    void CheckRecipeRightClick()
    {
        var ingredient = new UIElement();
        ingredient.Left.Set(860, 0);
        ingredient.Top.Set(135, 0);
        ingredient.Width.Set(50, 0);
        ingredient.Height.Set(50, 0);
        state.Append(ingredient);
        ui.Recalculate();
        int clicks = 0, left = 0;
        ingredient.OnRightClick += (_, _) => clicks++;
        ingredient.OnLeftClick += (_, _) => left++;
        var touches = MobileTouchInput.GetState();
        var pos = new Vector2(880, 160);
        void Input(TouchPhase phase, bool expectLeft, bool expectRight)
        {
            touches.Clear();
            touches.Add(new MobileTouchContact(24, pos, phase));
            var sample = MobileDirectPointer.Sample();
            var right = MobileTouchInput.ConsumeRightClick();
            Check(sample == (pos, expectLeft) && right == (expectRight ? pos : (Vector2?)null),
                $"recipe slot {phase} left={expectLeft} right={expectRight}");
            if (right.HasValue) {
                player.controlUseTile = player.controlUseItem = true;
                MobileWorldInteraction.SetControls(player);
                Check(!player.controlUseTile && !player.controlUseItem, "UI right click cannot interact with the world");
            }
            Game.mouseX = (int)pos.X;
            Game.mouseY = (int)pos.Y;
            Game.mouseLeft = sample.Value.Pressed;
            Game.mouseRight = right.HasValue;
            ui.Update(clock);
        }
        Input(TouchPhase.Pressed, true, false);
        Input(TouchPhase.Released, false, false);
        Input(TouchPhase.Pressed, false, true);
        Input(TouchPhase.Moved, false, true);
        Input(TouchPhase.Released, false, false);
        Check(clicks == 1 && left == 1, "native UIElement receives one recipe right click on release");
        ingredient.OnLeftDoubleClick += (_, _) => { };
        for (int i = 0; i < 2; i++) {
            Input(TouchPhase.Pressed, true, false);
            Input(TouchPhase.Released, false, false);
        }
        Check(clicks == 1, "a native left double-click handler takes precedence");
        ingredient.Remove();
        var custom = new CustomRightSlot();
        custom.Left.Set(860, 0);
        custom.Top.Set(135, 0);
        custom.Width.Set(50, 0);
        custom.Height.Set(50, 0);
        state.Append(custom);
        ui.Recalculate();
        Input(TouchPhase.Pressed, true, false);
        Input(TouchPhase.Released, false, false);
        Input(TouchPhase.Pressed, false, true);
        Input(TouchPhase.Released, false, false);
        Check(custom.Clicks == 1, "overridden right click works without an event subscription");
        custom.Remove();
        var drawn = (IList)external.GetField("previousCells", flags).GetValue(null);
        drawn.Add(new MobileExternalUiSystem.DrawnCell(layer, null, new Rectangle(860, 135, 50, 50), 0, 4));
        try {
            Input(TouchPhase.Pressed, true, false);
            Input(TouchPhase.Released, false, false);
            Input(TouchPhase.Pressed, false, true);
            Input(TouchPhase.Released, false, false);
            Check(!MobileTouchInput.InventoryRightDown, "drawn slot without a UIElement releases Mouse2");
        } finally { drawn.Clear(); }
        touches.Clear();
        MobileDirectPointer.Reset();
    }
    void CheckWithdrawals()
    {
        point = new Vector2(780, 160);
        var touches = MobileTouchInput.GetState();
        void Withdraw(TouchPhase end)
        {
            touches.Clear();
            touches.Add(new MobileTouchContact(21, point, TouchPhase.Pressed));
            Check(MobileDirectPointer.Sample() == (point, true) && MobileDirectPointer.InterfaceActive, "mod owns the real mouse press");
            using (new MobileModPopupTouch.PointerScope(new MobileModPopupTouch.Sample(point, MobileModPopupTouch.Phase.Down, state),
                1f, state, syntheticClick: true))
                updateUi(ui.Update, clock);
            touches.Clear();
            touches.Add(new MobileTouchContact(21, Center(source), end));
            MobileDirectPointer.Sample();
            updateUi(ui.Update, clock);
            touches.Clear();
            MobileDirectPointer.Reset();
        }
        Withdraw(TouchPhase.Released);
        Check(Game.mouseItem.type == ItemID.GPS && player.inventory[0].type == ItemID.Radar, "occupied bag keeps native cursor item");
        (cell.Item, Game.mouseItem) = (Game.mouseItem, cell.Item);
        player.inventory[0] = new Item();
        Withdraw(TouchPhase.Invalid);
        Check(Game.mouseItem.type == ItemID.GPS && player.inventory[0].IsAir, "cancel never deposits a mod pickup");
        (cell.Item, Game.mouseItem) = (Game.mouseItem, cell.Item);
        Withdraw(TouchPhase.Released);
        Check(cell.Item.IsAir && Game.mouseItem.IsAir && player.inventory[0].type == ItemID.GPS && cell.Presses == 6,
            "native mod pickup returns to a visible PE slot with one press");
        // A draw-only UI can move the real item before the first UpdateUI.
        var earlyItem = player.inventory[0];
        player.inventory[0] = new Item();
        touches.Add(new MobileTouchContact(25, point, TouchPhase.Pressed));
        MobileDirectPointer.Sample();
        Game.mouseItem = earlyItem;
        updateUi(_ => { }, clock);
        touches.Clear();
        touches.Add(new MobileTouchContact(25, Center(source), TouchPhase.Released));
        MobileDirectPointer.Sample();
        updateUi(_ => { }, clock);
        Check(Game.mouseItem.IsAir && player.inventory[0].type == ItemID.GPS,
            "An early draw pickup returns on release without a second tap");
        touches.Clear();
        MobileDirectPointer.Reset();
    }
    try {
        CheckSwaps();
        CheckSplitAndCancellation();
        CheckMouseEdges();
        CheckCustomLayer();
        CheckWithdrawals();
        CheckRecipeRightClick();
        bag.RegisterReforgePanel(typeof(UIState), typeof(ReforgeTestSlot));
        bag.PlaceReforgePanel(ui, 1f);
        Check(cell.GetOuterDimensions().X > 800 && cell.GetOuterDimensions().Y < 50, "mod panel moves before hit testing");
        Check((bool)type.GetProperty("ExternalReforgeVisible", flags).GetValue(bag), "active panel replaces PE reforge");
        ui.SetState(null);
        Check(!(bool)type.GetProperty("ExternalReforgeVisible", flags).GetValue(bag), "inactive mod restores PE reforge");
        roots.Clear();
        FargoReforgeChecks.Run(bag, player, (target, draw) => { point = target; Drop(_ => { }, draw); }, state => {
            roots.Clear();
            ui.SetState(state);
            ui.Recalculate();
            roots.Add(Activator.CreateInstance(root, state, ui, true, layer));
            return ui;
        }, Check);
        roots.Clear();
        PrefixWindowChecks.Run(layer, player, (target, poll) => { point = target; Drop(_ => poll()); }, Check);
    } finally {
        MobileMouseButtons.ScopedUiMouse = null;
        roots.Clear();
        layers.Remove(layer);
    }
}
CheckReforge();

foreach (var (width, height) in new[] { (854, 384), (1280, 720), (2400, 1080), (1024, 768) })
{
    var layout = Activator.CreateInstance(layoutType, width, height, 18);
    var screen = new Rectangle(0, 0, width, height);
    var wanted = typeof(Game).GetField("_uiScaleWanted", flags);
    float previousScale = Game.UIScaleWanted;
    foreach (float scale in new[] { .5f, .9f, 1f, .5f })
    {
        wanted.SetValue(null, scale);
        var pe = new MobileInventoryLayout(width, height, 18);
        float ui = Math.Min(width / 900f, height / 600f) * scale;
        var size = new Vector2(280, 279);
        var window = pe.ReforgeWindowPosition(size, ui);
        Check(window.X > 0 && window.Y >= 0 && (window.Y + size.Y) * ui <= height &&
            Math.Abs((window.X + size.X) * ui - pe.ReforgePanel.Right) < 1 && window.Y * ui < height * .1f,
            $"HERO prefix and AutoReroll share the upper right anchor {width}x{height} at {scale}");
        Check(screen.Contains(pe.ReforgePanel) && pe.ReforgePanel.Contains(pe.ReforgeSlot.Bounds)
            && pe.ReforgePanel.Contains(pe.ReforgeAction.Bounds) && !pe.ReforgePanel.Intersects(pe.ReforgeClose.Bounds)
            && !pe.ReforgePanel.Intersects(pe.PlacedBounds(MobileInterfaceRegion.CoinAmmo))
            && pe.ReforgeSlot.Bounds.Bottom < pe.ReforgeAction.Bounds.Top && pe.ReforgePanel.Bottom < height * .5f,
            $"mobile reforge clear of bag and lower controls {width}x{height} at {scale}");
    }
    wanted.SetValue(null, previousScale);
    Rectangle Cell(string method, int index)
    {
        object cell = layoutType.GetMethod(method).Invoke(layout, new object[] { index });
        return (Rectangle)cell.GetType().GetProperty("Bounds").GetValue(cell);
    }
    var cells = Enumerable.Range(0, 50).Select(i => Cell("Inventory", i)).ToArray();
    Check(cells.Distinct().Count() == 50 && cells.All(c => screen.Contains(c))
        && cells[0].Y == cells[1].Y && cells[0].X < cells[1].X && cells[0].Y > cells[2].Y
        && cells[8].Y == cells[10].Y && cells[10].X > cells[15].X && cells[10].Y < cells[11].Y
        && cells[49].X > cells[1].X && cells[49].Y == cells[0].Y, $"mobile bag order {width}x{height}");
    var chest = Enumerable.Range(0, 40).Select(i => Cell("Container", i)).ToArray();
    var name = (Rectangle)layoutType.GetProperty("ContainerName").GetValue(layout);
    Check(chest.Distinct().Count() == 40 && chest[0].Y < chest[1].Y && chest[0].X > chest[5].X
        && screen.Contains(name) && name.Top >= chest.Max(cell => cell.Bottom) && chest.Select((cell, i) => screen.Contains(cell)
            && ((Rectangle)layoutType.GetMethod("ContainerHit").Invoke(layout, new object[] { i })).Contains(cell.Center)).All(hit => hit),
        $"mobile chest order and hit bounds {width}x{height}");
    foreach (int x in new[] { 40, width / 2, width - 100 })
    foreach (int y in new[] { 10, height / 3, height - 60 })
    {
        var anchor = new Rectangle(x, y, 48, 48);
        var panel = (Rectangle)layoutType.GetMethod("EquipmentDetails").Invoke(layout, new object[] { anchor, 900f, 800f });
        if (!screen.Contains(panel) || panel.Intersects(anchor) || panel.Width < 1 || panel.Height < 1)
            throw new InvalidOperationException($"Invalid equipment tooltip {panel} for slot {anchor} on {screen}");
    }
}
Console.WriteLine("PASS 36 tooltip anchors across four screen sizes");

sealed class RestrictedSlot : ModAccessorySlot
{
    public override bool CanAcceptItem(Item item, AccessorySlotType context) =>
        context != AccessorySlotType.FunctionalSlot || item.type != ItemID.WeatherRadio;
}

sealed class CustomRightSlot : UIElement
{
    internal int Clicks;
    public override void RightClick(UIMouseEvent evt) => Clicks++;
    public override void LeftClick(UIMouseEvent evt) { }
}

sealed class ReforgeTestSlot : UIElement
{
    public Item Item = new();
    public int Presses;
    public bool Reject;
    public override void LeftMouseDown(UIMouseEvent evt)
    {
        Presses++;
        if (!Reject) (Game.mouseItem, Item) = (Item, Game.mouseItem);
    }
}
