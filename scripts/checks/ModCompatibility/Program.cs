using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input;
using MobileJoystick;
using MonoMod.RuntimeDetour;
using Terraria.GameInput;
using Terraria.UI;
using static MobileJoystick.MobileModPopupTouch.Phase;
using Game = Terraria.Main;

// These fixtures use the game references and synthetic UI types only. No Workshop code runs.
int checks = 0;
void Check(bool ok, string reason)
{
    if (!ok) throw new Exception(reason);
    checks++;
}

var touch = new ModDialogTouch();
var press = new Vector2(123, 234);
var move = new Vector2(150, 250);
touch.Update(1, press, true, false);
touch.Update(1, move, false, false);
Check(touch.Read(1, true) is { Phase: Down, Point: var p } && p == press, "Style selector sees the press");
Check(touch.Read(1, false).Phase == Down, "Quick tap survives a skipped draw");
Check(touch.Read(1, false).Phase == Up, "One release follows the delayed press");
Check(touch.Read(1, false).Phase == Hover, "Repeated draws cannot click twice");
touch.Update(1, press, true, false);
touch.Read(1, true);
touch.Consume();
Check(touch.Read(1, false).Phase == Hover, "Selector cannot click through");
touch.Update(1, press, false, false);
touch.Update(1, press, true, false);
Check(touch.Read(1, false).Phase == Down, "New press after style change");
touch.Update(1, move, true, false);
Check(touch.Read(1, false) is { Phase: Hold, Point: var held } && held == move, "Held motion stays with the chat");
touch.Update(1, move, false, true);
Check(touch.Read(1, false).Phase == Hover, "Cancel never clicks");
touch.Update(1, press, true, false);
Check(touch.Read(2, false).Phase == Hover, "Different NPC cannot inherit a click");
touch.Reset();
Check(touch.Read(1, false).Phase == Hover, "World unload discards pending touches");

Terraria.Program.SavePath = AppContext.BaseDirectory;
typeof(Terraria.Program).GetProperty("MainThread").SetValue(null, Thread.CurrentThread);
int pendingBuff = 44;
Terraria.Main.mouseLeft = false;
Terraria.Main.mouseX = Terraria.Main.mouseY = -10000;
MobileResourceLayoutSystem.MatchBuffClick(ref pendingBuff, 12, new Point(80, 0));
Check(!Terraria.Main.mouseLeft && Terraria.Main.mouseX == -10000 && pendingBuff == 44, "Hidden buff cannot target its former slot");
MobileResourceLayoutSystem.MatchBuffClick(ref pendingBuff, 44, new Point(40, 8));
Check(Terraria.Main.mouseLeft && Terraria.Main.mouseX == 56 && Terraria.Main.mouseY == 24 && pendingBuff == 0,
    "Use the visible buff position after a mod compacts the list");
Terraria.Main.mouseLeft = false;
MobileResourceLayoutSystem.MatchBuffClick(ref pendingBuff, 44, new Point(0, 0));
Check(!Terraria.Main.mouseLeft, "A buff tap is delivered only once");

Check(!MobileNpcDialogSystem.HasChatHooks(), "Unmodified chat keeps mobile controls");
var chat = typeof(Terraria.Main).GetMethod("GUIChatDrawInner", BindingFlags.NonPublic | BindingFlags.Instance)!;
using (var hook = new Hook(chat, (Action<Terraria.Main>)(_ => { })))
    Check(MobileNpcDialogSystem.HasChatHooks(), "Native chat replacement owns its buttons");
Check(!MobileNpcDialogSystem.HasChatHooks(), "Unloading the replacement restores mobile chat");
using (var hook = new ILHook(chat, _ => { }))
    Check(MobileNpcDialogSystem.HasChatHooks(), "IL chat edits also keep native rendering");

var fixture = Assembly.GetExecutingAssembly();
Check(MobileInventorySystem.BindSkillMenu(null, fixture) == null, "Mutant without Souls has no skill shortcut");
Check(MobileInventorySystem.BindSkillMenu(fixture, null) == null, "An incomplete mod pair fails safely");
var shortcut = MobileInventorySystem.BindSkillMenu(fixture, fixture);
Check(shortcut != null, "Resolve the new skill menu");
shortcut();
Check(Fargowiltas.Content.UI.CombinedUI.Opened == typeof(FargowiltasSouls.Content.UI.ActiveSkills.ActiveSkillUI),
    "Use the mod's generic combined-menu action");
Check(!FargoMultiplayerGuard.ValidStaticSender(-1, 256), "A broadcast sentinel is not a sender");
Check(!FargoMultiplayerGuard.ValidStaticSender(255, 256), "Reserved player index");
Check(!FargoMultiplayerGuard.ValidStaticSender(2, 2), "Short player array");
Check(FargoMultiplayerGuard.ValidStaticSender(0, 1) && FargoMultiplayerGuard.ValidStaticSender(254, 256), "Valid senders");

const string spirit = "Redemption/SpiritWalkerKey";
const string skill = "FargowiltasSouls/ActiveSkill2";
var triggers = PlayerInput.Triggers = new TriggersPack();
foreach (var set in new[] { triggers.Current, triggers.Old, triggers.JustPressed, triggers.JustReleased })
    foreach (var key in new[] { spirit, skill, "Redemption/SkipDialogueKey" }) set.KeyStatus[key] = false;
var hold = new MobileModKeybinds.RadialHold();
string[] additional = [skill, "Redemption/SkipDialogueKey"];
hold.Update(0, spirit, additional);
Check(!MobileModKeybinds.IsHeld(spirit), "Passing over a sector does not trigger it");
Thread.Sleep(260);
for (int i = 0; i < 62; i++) {
    MobileModKeybinds.BeginFrame();
    triggers.Reset();
    if (i < 61) hold.Update(0, spirit, additional);
    MobileModKeybinds.Apply();
    foreach (var key in new[] { spirit, skill }) {
        Check(triggers.Current.KeyStatus[key] == (i < 61), "Held for an entire Spirit Walker charge");
        Check(triggers.JustPressed.KeyStatus[key] == (i == 0), "One press");
        Check(triggers.JustReleased.KeyStatus[key] == (i == 61), "One release");
    }
    Check(!triggers.Current.KeyStatus["Redemption/SkipDialogueKey"], "A tap-only action cannot trigger during dwell");
}
MobileModKeybinds.Reset();
TestDialogueLayers();

void TestDialogueLayers()
{
    // SetZoom_UI rebuilds the game's logical mouse from its screen cache inside layer.Draw.
    // Exercise that path without a graphics device, SDL polling or an installed mod.
    Game.myPlayer = 0;
    var player = Game.player[0] = (Terraria.Player)System.Runtime.CompilerServices.RuntimeHelpers.GetUninitializedObject(typeof(Terraria.Player));
    typeof(Terraria.Player).GetProperty("talkNPC").SetValue(player, 6);
    PlayerInput.Triggers = new TriggersPack();
    PlayerInput.Triggers.Initialize();
    PlayerInput.RawMouseScale = Vector2.One;
    MobileMouseButtons.ScopedUiMouse = new MouseState();
    var system = new MobileNpcDialogSystem();
    var input = new ModDialogTouch();
    var instance = typeof(MobileNpcDialogSystem).GetField("instance", BindingFlags.NonPublic | BindingFlags.Static);
    typeof(MobileNpcDialogSystem).GetField("modTouch", BindingFlags.NonPublic | BindingFlags.Instance).SetValue(system, input);
    instance.SetValue(null, system);
    Game.mouseX = 37;
    Game.mouseY = 49;
    Game.mouseLeft = Game.mouseLeftRelease = false;
    var selector = new GameInterfaceLayer("Dialect: Dialogue Cycle Button", InterfaceScaleType.UI);
    var chatLayer = new GameInterfaceLayer("Vanilla: NPC / Sign Dialog", InterfaceScaleType.UI);
    chatLayer.Active = true;
    MobileExternalUiSystem.CaptureLayerOrder([selector, chatLayer]);
    Check(MobileExternalUiSystem.HasNpcDialogLayer, "Chat is available for a direct tap");
    chatLayer.Active = false;
    MobileExternalUiSystem.CaptureLayerOrder([selector, chatLayer]);
    Check(!MobileExternalUiSystem.HasNpcDialogLayer, "Disabled chat cannot take panel input");
    chatLayer.Active = true;
    MobileExternalUiSystem.CaptureLayerOrder([selector]);
    Check(!MobileExternalUiSystem.HasNpcDialogLayer, "Replaced chat cannot take panel input");
    foreach (float scale in new[] { .5f, .75f, .9f, 1f, 1.2f, 1.8f, 2f }) {
        MobileItemDrawing.UiScaleUsed(null) = scale;
        foreach (bool hitSelector in new[] { false, true }) {
            var point = new Vector2(432.6f, 287.3f);
            input.Update(6, point, true, false);
            input.Update(6, point, false, false);
            int clicks = 0;
            player.mouseInterface = true;
            bool Draw(GameInterfaceLayer layer)
            {
                PlayerInput.SetZoom_UI();
                if (!Game.mouseLeft || !Game.mouseLeftRelease) return true;
                Check(Game.MouseScreen == MobileModPopupTouch.LocalPoint(point, scale), "Chat scale");
                Check(PlayerInput.MouseInfo.LeftButton == ButtonState.Pressed && PlayerInput.Triggers.JustPressed.MouseLeft, "Input edge");
                if (layer == selector) {
                    Check(!player.mouseInterface, "Selector must ignore another finger on the HUD");
                    if (!hitSelector) return true;
                }
                clicks++;
                Game.mouseLeftRelease = false;
                player.mouseInterface = true;
                return true;
            }
            for (int i = 0; i < 3; i++) {
                MobileNpcDialogSystem.DrawModLayer(Draw, selector);
                MobileNpcDialogSystem.DrawModLayer(Draw, chatLayer);
            }
            Check(clicks == 1, "Exactly one click per tap across both dialogue layers");
            Check(Game.mouseX == 37 && Game.mouseY == 49 && !Game.mouseLeft && !Game.mouseLeftRelease && player.mouseInterface,
                "World pointer and HUD claim restored");
            Check(!PlayerInput.Triggers.JustPressed.MouseLeft && PlayerInput.MouseInfo.LeftButton == ButtonState.Released,
                "Mouse snapshot and triggers restored");
        }
    }
    // Reading a sign uses a negative owner key distinct from NPC slots and -1.
    typeof(Terraria.Player).GetProperty("talkNPC").SetValue(player, -1);
    player.sign = 3;
    int signOwner = MobileNpcDialogSystem.ActiveOwner(player);
    Check(signOwner == -5, "Signs use a dedicated mod-dialogue owner key");
    MobileItemDrawing.UiScaleUsed(null) = 1f;
    input.Update(signOwner, new Vector2(210, 140), true, false);
    input.Update(signOwner, new Vector2(210, 140), false, false);
    int signClicks = 0;
    MobileNpcDialogSystem.DrawModLayer(_ => { if (Game.mouseLeft && Game.mouseLeftRelease) signClicks++; return true; }, chatLayer);
    Check(signClicks == 1, "Reading a sign delivers one click through modded chat");
    player.sign = -1;
    Check(MobileNpcDialogSystem.ActiveOwner(player) == -1, "Closed sign has no dialogue owner");
    instance.SetValue(null, null);
    MobileMouseButtons.ScopedUiMouse = null;
}

TestFargoSkillDragAndHitbox();

void TestFargoSkillDragAndHitbox()
{
    typeof(PlayerInput).GetField("_originalScreenWidth", BindingFlags.NonPublic | BindingFlags.Static)!.SetValue(null, 1280);
    typeof(PlayerInput).GetField("_originalScreenHeight", BindingFlags.NonPublic | BindingFlags.Static)!.SetValue(null, 720);
    Game.screenWidth = 1280;
    Game.screenHeight = 720;
    var inventory = new MobileInventorySystem();
    Check(inventory.BindFargoLayout(fixture, fixture), "Bind ActiveSkillUI and UIDragablePanel fixtures");
    var state = new FargowiltasSouls.Content.UI.ActiveSkills.ActiveSkillUI();
    state.DragArea = new UIElement();
    state.DragArea.Width.Set(400, 0);
    state.DragArea.Height.Set(460, 0);
    state.BackPanel = new Fargowiltas.Content.UI.UIDragablePanel { dragging = true };
    state.BackPanel.Width.Set(300, 0);
    state.BackPanel.Height.Set(360, 0);
    state.BackPanel.HAlign = state.BackPanel.VAlign = 0.5f;
    state.BackPanel.Left.Set(42, 0);
    state.BackPanel.Top.Set(-18, 0);
    state.Append(state.DragArea);
    state.DragArea.Append(state.BackPanel);
    var ui = new UserInterface();
    ui.Use();
    ui.SetState(state);
    ui.Recalculate();
    inventory.ClearPanelDrag(state.BackPanel);
    Check(!state.BackPanel.dragging, "UIDragablePanel dragging flag is cleared on mobile");
    var skillPlaceField = typeof(MobileInventorySystem).GetField("skillPlace", BindingFlags.NonPublic | BindingFlags.Instance)!;
    object skillPlace = skillPlaceField.GetValue(inventory)!;
    var placeType = skillPlace.GetType();
    placeType.GetMethod("Move")!.Invoke(skillPlace, [ui, state.DragArea, new Vector2(100, 80), state.BackPanel]);
    state.BackPanel.Left.Set(0, 0);
    state.BackPanel.Top.Set(0, 0);
    state.BackPanel.Recalculate();
    var dragRect = state.DragArea.GetDimensions();
    var backRect = state.BackPanel.GetDimensions();
    Check(backRect.Width == 300f && backRect.Height == 360f,
        $"BackPanel dimensions unexpected: drag=({dragRect.X},{dragRect.Y},{dragRect.Width},{dragRect.Height}) back=({backRect.X},{backRect.Y},{backRect.Width},{backRect.Height})");
    var hit = placeType.GetMethod("Hit")!;
    Check(!(bool)hit.Invoke(skillPlace, [new Vector2(110, 90)])!, "Transparent 50-unit DragArea border must not block inventory taps");
    Check((bool)hit.Invoke(skillPlace, [new Vector2(200, 200)])!, "Inner BackPanel still receives touch hit-testing");
}

foreach (var (w, h) in new[] { (1280, 576), (960, 540), (1920, 1080), (2400, 1080), (1280, 720), (800, 600), (854, 480) }) {
    var screen = new Rectangle(0, 0, w, h);
    foreach (float slider in new[] { .5f, .9f, 1f }) {
        float scale = Math.Min(w / 900f, h / 600f) * slider;
        foreach (float fraction in new[] { .15f, .45f, .5f, .65f, .85f }) {
            var row = new Rectangle((int)(w * fraction - 54 * scale), 4, (int)(108 * scale), (int)(48 * scale));
            var tabs = MobileInventorySystem.CombinedMenuPosition(screen, row, 50 * scale, 236 * scale, scale, true);
            var tree = MobileInventorySystem.CombinedMenuPosition(screen, row, h * .8f, h * .6f, scale, false);
            Check(tree.X >= -.01f && tree.X + h * .8f <= w + .01f, "Tree fits horizontally");
            Check(tree.X >= tabs.X + 50 * scale || tree.X + h * .8f <= tabs.X, "Tree leaves the other tabs accessible");
            foreach (var (width, height) in new[] { (650, 380), (350, 590), (450, 600), (400, 460), (659, 460) }) {
                var page = MobileInventorySystem.CombinedMenuPosition(screen, row, width * scale, height * scale, scale, false);
                Check(page.X >= -0.01f && page.X + width * scale <= w + .01f, "Inventory page fits horizontally");
                Check(page.X >= tabs.X + 50 * scale || page.X + width * scale <= tabs.X, "Tab strip remains usable");
            }
        }
    }
}
Console.WriteLine($"Mod compatibility checks passed ({checks}).");

namespace Fargowiltas.Content.UI
{
    public class UIDragablePanel : UIElement
    {
        public bool dragging;
    }

    public class CombinedUI : UIState
    {
        public static Type Opened;
        public static void ToggleUI(UIState state) => throw new Exception("Wrong overload");
        public static void ToggleUI<T>() where T : UIState => Opened = typeof(T);
    }
}

namespace FargowiltasSouls.Content.UI.ActiveSkills
{
    public class ActiveSkillUI : UIState
    {
        public UIElement DragArea;
        public Fargowiltas.Content.UI.UIDragablePanel BackPanel;
    }
}
