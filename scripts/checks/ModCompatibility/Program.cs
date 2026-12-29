using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input;
using MobileJoystick;
using MonoMod.RuntimeDetour;
using Terraria.GameInput;
using Terraria.GameContent.UI.BigProgressBar;
using Terraria.ModLoader;
using Microsoft.Xna.Framework.Graphics;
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

TestNativePointer();
MagicStorageSearch.CheckClicks(Check);
TestFargoSkillDragAndHitbox();
TestInnoVaultUniversalLayout();

void TestNativePointer()
{
    Game.hasFocus = true;
    Game.gameMenu = Game.playerInventory = false;
    Game.screenWidth = 1600;
    Game.screenHeight = 720;
    PlayerInput.CacheOriginalScreenDimensions();
    typeof(Terraria.Player).GetProperty("talkNPC").SetValue(Game.LocalPlayer, -1);
    var contacts = MobileTouchInput.GetState();
    var point = new Vector2(893, 161);
    var mode = typeof(MobileJoystickInput).GetField("aimStickMode", BindingFlags.Static | BindingFlags.NonPublic)!;
    var savedMode = mode.GetValue(null);
    var enabled = typeof(MobileJoystickInput).GetProperty("EnabledThisFrame")!;
    var previousEnabled = enabled.GetValue(null);
    var session = new MobileControlsSession();
    const BindingFlags hidden = BindingFlags.Instance | BindingFlags.NonPublic;
    typeof(MobileControlsSession).GetField("ready", hidden)!.SetValue(session, true);
    var updateUi = typeof(MobileControlsSession).GetMethod("UpdateModUI", hidden)!
        .CreateDelegate<Action<Action<GameTime>, GameTime>>(session);
    var poll = typeof(MobileMouseButtons).GetMethod("ReadMouse", BindingFlags.Static | BindingFlags.NonPublic)!
        .CreateDelegate<Func<Func<MouseState>, MouseState>>();
    enabled.SetValue(null, true);
    try {
        foreach (var aim in Enum.GetValues<AimStickMode>())
        foreach (float scale in new[] { 1f, 1.25f, 1.5f }) {
            mode.SetValue(null, aim);
            MobileDirectPointer.Reset();
            MobileItemDrawing.UiScaleUsed(null) = scale;
            var state = new UIState();
            var button = new UIElement();
            var local = MobileModPopupTouch.LocalPoint(point, scale);
            button.Left.Set(local.X - 10, 0);
            button.Top.Set(local.Y - 10, 0);
            button.Width.Set(21, 0);
            button.Height.Set(21, 0);
            state.Append(button);
            var ui = new UserInterface();
            ui.Use();
            ui.SetState(state);
            ui.Recalculate();
            int presses = 0, releases = 0, clicks = 0;
            button.OnLeftMouseDown += (_, _) => {
                Game.LocalPlayer.mouseInterface = true;
                presses++;
            };
            button.OnLeftMouseUp += (_, _) => releases++;
            button.OnLeftClick += (_, _) => clicks++;
            Game.mouseLeft = false;
            var dt = TimeSpan.FromMilliseconds(100);
            var clock = new GameTime(dt, dt);
            ui.Update(clock);
            foreach (var phase in new[] { TouchPhase.Pressed, TouchPhase.Moved, TouchPhase.Released }) {
                contacts.Clear();
                contacts.Add(new MobileTouchContact(82, point, phase));
                var sample = MobileDirectPointer.Sample();
                bool down = phase != TouchPhase.Released;
                Check(sample == (point, down), "An unregistered UIState receives the standard touch mouse");
                PlayerInput.MouseInfoOld = PlayerInput.MouseInfo;
                PlayerInput.MouseInfo = MobileMouseButtons.WithUiPointer(default, point, down);
                Game.mouseLeft = PlayerInput.Triggers.Current.MouseLeft = down;
                Game.mouseLeftRelease = phase != TouchPhase.Moved;
                PlayerInput.Triggers.JustPressed.MouseLeft = phase == TouchPhase.Pressed;
                Game.mouseX = (int)point.X;
                Game.mouseY = (int)point.Y;
                PlayerInput.CacheMousePositionForZoom();
                PlayerInput.SetZoom_UI();
                if (phase == TouchPhase.Pressed) {
                    Game.LocalPlayer.mouseInterface = false;
                    updateUi(ui.Update, clock);
                    Check(presses == 1 && MobileDirectPointer.InterfaceActive, "A native button claims the first down without registration");
                }
                Check(!MobileJoystickInput.CanUseWorldItem, "Interface ownership prevents world actions through release");
                MobileMouseButtons.BeginFrame();
                MobileWorldInteraction.UpdateInput();
                MobileJoystickInput.ApplyGameplayTriggers();
                MobileMouseButtons.SuppressWorldLeft();
                MobileMouseButtons.Apply(false, false);
                var raw = PlayerInput.MouseInfo;
                Check(poll(() => raw) == raw, "A polling widget observes the native snapshot");
                MobileMouseButtons.UpdateWorld((_, _) => {
                    Check(poll(() => raw).LeftButton == ButtonState.Released, "Raw weapon polling sees the world view");
                    Check(!Game.mouseLeft && PlayerInput.MouseInfo.LeftButton == ButtonState.Released
                        && !PlayerInput.Triggers.Current.MouseLeft && !PlayerInput.Triggers.JustPressed.MouseLeft,
                        "Weapon polling cannot use a panel tap");
                    Game.LocalPlayer.controlUseItem = Game.LocalPlayer.controlUseTile = true;
                    MobileWorldInteraction.SetControls(Game.LocalPlayer);
                    Check(!Game.LocalPlayer.controlUseItem && !Game.LocalPlayer.controlUseTile, "No use or interaction through a panel");
                }, null!, null!);
                Check(poll(() => raw) == raw, "Restore raw polling after simulation");
                if (phase == TouchPhase.Pressed) {
                    var failure = new InvalidOperationException("Simulated world callback");
                    try {
                        MobileMouseButtons.UpdateWorld((_, _) => throw failure, null!, null!);
                    } catch (InvalidOperationException caught) when (ReferenceEquals(failure, caught)) { }
                    Check(poll(() => raw) == raw && Game.mouseLeft, "Restore the pointer when a world callback throws");
                }
                Check(Game.mouseLeft == down && PlayerInput.Triggers.Current.MouseLeft == down
                    && PlayerInput.Triggers.JustPressed.MouseLeft == (phase == TouchPhase.Pressed)
                    && (PlayerInput.MouseInfo.LeftButton == ButtonState.Pressed) == down && Game.MouseScreen == local,
                    $"Preserve native pointer at {scale} in {aim} during {phase}");
                updateUi(ui.Update, clock);
                updateUi(ui.Update, clock);
                if (phase == TouchPhase.Pressed) {
                    Game.mouseLeftRelease = false;
                    updateUi(ui.Update, clock);
                    Check(!Game.mouseLeftRelease, "A later UI pass cannot re-arm a consumed button");
                }
            }
            Check(presses == 1 && releases == 1 && clicks == 1,
                $"Single UIState click at {scale} in {aim}, observed {presses}/{releases}/{clicks}");
            contacts.Clear();
            MobileDirectPointer.Reset();
            int rightDown = 0, rightUp = 0, rightClicks = 0;
            button.OnRightMouseDown += (_, _) => rightDown++;
            button.OnRightMouseUp += (_, _) => rightUp++;
            button.OnRightClick += (_, _) => rightClicks++;
            var pad = new LayoutTouchpadGesture();
            var buttons = typeof(MobileJoystickInput).GetProperty("TouchpadButtons", BindingFlags.Static | BindingFlags.NonPublic)!;
            MobileTouchContact Finger(int id, TouchPhase phase) => new(id, new Vector2(50 * id, 500), phase);
            void PadFrame(long ms, params MobileTouchContact[] fingers)
            {
                MobileMouseButtons.BeginFrame();
                var sample = pad.Sample([.. fingers], ms, 720);
                buttons.SetValue(null, sample.Buttons);
                PlayerInput.MouseInfoOld = PlayerInput.MouseInfo;
                // Supply the parked render point without requiring a world graphics device.
                bool fallbackLeft = ms == 130;
                PlayerInput.MouseInfo = MobileMouseButtons.WithUiPointer(default, point, fallbackLeft);
                PlayerInput.Triggers.Reset();
                Game.mouseLeft = PlayerInput.Triggers.Current.MouseLeft = PlayerInput.Triggers.JustPressed.MouseLeft = fallbackLeft;
                Game.mouseRight = false;
                Game.mouseLeftRelease = Game.mouseRightRelease = true;
                Game.mouseX = (int)point.X;
                Game.mouseY = (int)point.Y;
                PlayerInput.CacheMousePositionForZoom();
                MobileMouseButtons.Apply(false, false);
                PlayerInput.SetZoom_UI();
                var raw = PlayerInput.MouseInfo;
                bool right = sample.Buttons == MobileMouseButtons.Buttons.Right;
                Check(Game.MouseScreen == local && Game.mouseRight == right && PlayerInput.Triggers.Current.MouseRight == right
                    && (poll(() => raw).RightButton == ButtonState.Pressed) == right, "Right state and cursor agree across mouse readers");
                if (right) {
                    Check(!Game.mouseLeft && !PlayerInput.Triggers.Current.MouseLeft && !PlayerInput.Triggers.JustPressed.MouseLeft
                        && raw.LeftButton == ButtonState.Released,
                        "Two-finger click sends no left press");
                    Check(PlayerInput.Triggers.JustPressed.MouseRight == (ms == 130 || ms == 700),
                        "Exactly one right down per gesture");
                    MobileMouseButtons.UpdateWorld((_, _) => {
                        Check(!Game.mouseRight && !PlayerInput.Triggers.Current.MouseRight && !PlayerInput.Triggers.JustPressed.MouseRight
                            && PlayerInput.MouseInfo.RightButton == ButtonState.Released && poll(() => raw).RightButton == ButtonState.Released,
                            "A pad context click cannot trigger a weapon");
                        Game.LocalPlayer.controlUseItem = Game.LocalPlayer.controlUseTile = true;
                        MobileWorldInteraction.SetControls(Game.LocalPlayer);
                        Check(!Game.LocalPlayer.controlUseItem && !Game.LocalPlayer.controlUseTile, "No tile or item use from pad right");
                    }, null!, null!);
                    Check(Game.mouseRight && PlayerInput.Triggers.Current.MouseRight && poll(() => raw) == raw,
                        "World simulation restores the pad right button");
                }
                if (ms is 160 or 900) {
                    Check(PlayerInput.Triggers.JustReleased.MouseRight && !Game.mouseRight,
                        "Right release reaches the UI");
                    MobileMouseButtons.UpdateWorld((_, _) =>
                        Check(!PlayerInput.Triggers.JustReleased.MouseRight && PlayerInput.MouseInfoOld.RightButton == ButtonState.Released,
                            "A pad release cannot end a world attack"), null!, null!);
                    Check(PlayerInput.Triggers.JustReleased.MouseRight, "World simulation restores the release");
                }
                updateUi(ui.Update, clock);
                updateUi(ui.Update, clock);
            }
            PadFrame(0, Finger(1, TouchPhase.Pressed));
            PadFrame(40, Finger(1, TouchPhase.Released));
            PadFrame(70, Finger(1, TouchPhase.Pressed));
            PadFrame(100, Finger(1, TouchPhase.Moved), Finger(2, TouchPhase.Pressed));
            PadFrame(130, Finger(2, TouchPhase.Released), Finger(1, TouchPhase.Moved));
            PadFrame(160, Finger(1, TouchPhase.Released));
            Check(clicks == 2 && rightDown == 1 && rightUp == 1 && rightClicks == 1,
                $"Left selection then right details at {scale} in {aim}, observed {clicks}/{rightDown}/{rightUp}/{rightClicks}");
            PadFrame(300, Finger(1, TouchPhase.Pressed), Finger(2, TouchPhase.Pressed));
            PadFrame(700, Finger(2, TouchPhase.Moved), Finger(1, TouchPhase.Moved));
            PadFrame(800, Finger(1, TouchPhase.Moved), Finger(2, TouchPhase.Moved));
            PadFrame(900, Finger(1, TouchPhase.Released), Finger(2, TouchPhase.Released));
            Check(clicks == 2 && rightDown == 2 && rightUp == 2 && rightClicks == 2, "Right hold delivers a single click");
            MobileJoystickInput.ResetTouchpad();
        }
    } finally {
        Game.LocalPlayer.mouseInterface = false;
        mode.SetValue(null, savedMode);
        enabled.SetValue(null, previousEnabled);
        MobileItemDrawing.UiScaleUsed(null) = 1f;
        MobileJoystickInput.ResetTouchpad();
        contacts.Clear();
        MobileDirectPointer.Reset();
        MobileMouseButtons.Reset();
    }
}

void TestInnoVaultUniversalLayout()
{
    typeof(PlayerInput).GetField("_originalScreenWidth", BindingFlags.NonPublic | BindingFlags.Static)!.SetValue(null, 1280);
    typeof(PlayerInput).GetField("_originalScreenHeight", BindingFlags.NonPublic | BindingFlags.Static)!.SetValue(null, 720);
    Game.screenWidth = 1280;
    Game.screenHeight = 720;
    Game.gameMenu = Game.hideUI = Game.mapFullscreen = false;
    MobileItemDrawing.UiScaleUsed(null) = 1f;
    var configProp = typeof(MobileJoystickConfig).GetProperty(nameof(MobileJoystickConfig.Instance))!;
    var config = new MobileJoystickConfig { EnableMobileControls = true, InterfaceLayout = new MobileInterfaceLayoutProfile() };
    configProp.SetValue(null, config);
    var sessionType = typeof(MobileControlsSession);
    var sessionCurrentField = sessionType.GetField("current", BindingFlags.NonPublic | BindingFlags.Static)!;
    var testSession = (MobileControlsSession)System.Runtime.CompilerServices.RuntimeHelpers.GetUninitializedObject(sessionType);
    var menuSystem = new MobileMenuSystem();
    var instances = new Dictionary<Type, MobileSystem> { [typeof(MobileMenuSystem)] = menuSystem };
    sessionType.GetField("instances", BindingFlags.NonPublic | BindingFlags.Instance)!.SetValue(testSession, instances);
    sessionCurrentField.SetValue(null, testSession);
    var editor = (MobileInterfaceLayoutEditor)typeof(MobileMenuSystem).GetField("interfaceEditor", BindingFlags.NonPublic | BindingFlags.Instance)!.GetValue(menuSystem)!;
    Game.myPlayer = 0;
    var player = Game.player[0] = (Terraria.Player)System.Runtime.CompilerServices.RuntimeHelpers.GetUninitializedObject(typeof(Terraria.Player));
    PlayerInput.Triggers = new TriggersPack();
    PlayerInput.Triggers.Initialize();
    PlayerInput.RawMouseScale = Vector2.One;

    var extType = typeof(MobileExternalUiSystem);
    var flags = BindingFlags.NonPublic | BindingFlags.Static;
    var drawingLayerField = extType.GetField("drawingUiLayer", flags)!;
    var layerSampleField = extType.GetField("layerSample", flags)!;
    var observedFrameField = extType.GetField("observedFrame", flags)!;
    var nextFrame = extType.GetMethod("NextInnoVaultFrame", flags)!;
    var unload = extType.GetMethod("UnloadInnoVaultPanels", flags)!;
    var placedAt = extType.GetMethod("PlacedInnoVaultAt", flags)!;
    var handlesDict = (System.Collections.IDictionary)extType.GetField("innoVaultHandles", flags)!.GetValue(null)!;
    var ownersDict = (System.Collections.IDictionary)extType.GetField("innoVaultOwners", flags)!.GetValue(null)!;

    // 1. Bind synthetic InnoVault UIHandleLoader (2-arg Core method) and verify layer ownership detection.
    Check(MobileExternalUiSystem.BindInnoVault(fixture), "Bind synthetic InnoVault UIHandleLoader");
    var vaultLayer = new LegacyGameInterfaceLayer("UIHander: Vanilla: Mouse Text", () => { InnoVault.UIHandles.UIHandleLoader.RunDummy(); return true; }, InterfaceScaleType.UI);
    var otherLayer = new LegacyGameInterfaceLayer("OtherMod: HUD", () => true, InterfaceScaleType.UI);
    Check(MobileExternalUiSystem.IsInnoVaultLayer(vaultLayer), "Detect InnoVault shared UIHander layer");
    Check(!MobileExternalUiSystem.IsInnoVaultLayer(otherLayer), "Do not misclassify unrelated mod layers");
    MobileExternalUiSystem.CaptureLayerOrder([otherLayer, vaultLayer]);

    // 2. Seed synthetic owners (no ModLoader.Mods loaded in headless fixture) and exercise quad measurement, placement, scale & touch sync.
    ownersDict[typeof(TestOverhaulHud)] = "CalamityOverhaul";
    ownersDict[typeof(TestSecondHud)] = "CalamityOverhaul";
    ownersDict[typeof(TestFullScreenHud)] = "CalamityOverhaul";
    var hud = new TestOverhaulHud { Active = true };
    var hud2 = new TestSecondHud { Active = true };
    var modal = new TestFullScreenHud { Active = true, IsOpen = true };

    string hudId = "CalamityOverhaul.InnoVault/" + typeof(TestOverhaulHud).FullName;
    string hud2Id = "CalamityOverhaul.InnoVault/" + typeof(TestSecondHud).FullName;
    var stateType = extType.GetNestedType("InnoVaultHandleState", BindingFlags.NonPublic)!;
    var beginDraw = stateType.GetMethod("BeginDraw", BindingFlags.Instance | BindingFlags.NonPublic)!;
    var observeQuads = stateType.GetMethod("ObserveQuads", BindingFlags.Instance | BindingFlags.NonPublic)!;
    var finishDraw = stateType.GetMethod("Finish", BindingFlags.Instance | BindingFlags.NonPublic)!;
    var tryTransform = stateType.GetMethod("TryTransform", BindingFlags.Instance | BindingFlags.NonPublic)!;
    var boundsMethod = stateType.GetMethod("Bounds", BindingFlags.Instance | BindingFlags.NonPublic)!;
    var hitPlaced = stateType.GetMethod("HitPlaced", BindingFlags.Instance | BindingFlags.NonPublic)!;

    static Microsoft.Xna.Framework.Graphics.VertexPositionColorTexture[] MakeQuad(float x, float y, float w, float h, Color color) => [
        new(new Vector3(x, y, 0), color, Vector2.Zero),
        new(new Vector3(x + w, y, 0), color, Vector2.UnitX),
        new(new Vector3(x + w, y + h, 0), color, Vector2.One),
        new(new Vector3(x, y + h, 0), color, Vector2.UnitY),
    ];

    void FeedQuad(object state, float x, float y, float w, float h, Color color, Matrix transform)
    {
        var verts = MakeQuad(x, y, w, h, color);
        var spanType = typeof(ReadOnlySpan<Microsoft.Xna.Framework.Graphics.VertexPositionColorTexture>);
        var delegateType = typeof(MobileSpriteLayerLayout.QuadObserver);
        var observer = (MobileSpriteLayerLayout.QuadObserver)Delegate.CreateDelegate(delegateType, state, observeQuads);
        observer(verts, transform, new Rectangle(0, 0, 1280, 720));
    }

    // 3. Measure native bounds, ignore Color.Transparent quads, register profile adapter.
    observedFrameField.SetValue(null, 10);
    drawingLayerField.SetValue(null, vaultLayer.Name);
    var state = Activator.CreateInstance(stateType, BindingFlags.Instance | BindingFlags.NonPublic, null, [hudId, "CalamityOverhaul", nameof(TestOverhaulHud)], null)!;
    handlesDict[hudId] = state;
    beginDraw.Invoke(state, [false, 1f, Vector2.Zero]);
    FeedQuad(state, 0, 0, 1280, 720, Color.Transparent, Matrix.Identity);
    FeedQuad(state, 40, 580, 140, 100, Color.White, Matrix.Identity);
    finishDraw.Invoke(state, [vaultLayer.Name, false]);
    var adapter = ExternalUiLayoutRegistry.Find(hudId);
    Check(adapter != null && adapter.ModName == "CalamityOverhaul" && adapter.CanScale && adapter.Visible, "Register scalable InnoVault adapter under owning mod");
    Check(adapter.Bounds == new Rectangle(40, 580, 140, 100), $"Native bounds measured accurately: {adapter.Bounds}");

    // 4. Fullscreen-covering quads must never register as movable HUD widgets.
    var fsState = Activator.CreateInstance(stateType, BindingFlags.Instance | BindingFlags.NonPublic, null, ["CalamityOverhaul.InnoVault/Fullscreen", "CalamityOverhaul", "Fullscreen"], null)!;
    beginDraw.Invoke(fsState, [false, 1f, Vector2.Zero]);
    FeedQuad(fsState, 0, 0, 1280, 720, Color.Black, Matrix.Identity);
    finishDraw.Invoke(fsState, [vaultLayer.Name, false]);
    Check(ExternalUiLayoutRegistry.Find("CalamityOverhaul.InnoVault/Fullscreen") == null, "Exclude fullscreen overlays from layout registration");

    // 5. Saved placement transforms bounds, recovers exact native anchor, and supports quad hit-testing.
    config.InterfaceLayout.ExternalElements = new(StringComparer.Ordinal) {
        [hudId] = new MobileInterfaceRegionLayout { CenterX = 960f / 1280f, CenterY = 180f / 720f, Scale = 1.5f }
    };
    nextFrame.Invoke(null, null);
    Check(MobileExternalUiSystem.NeedsInnoVaultCapture, "Enable quad capture when an InnoVault layout is saved");
    object[] tArgs = [0f, Vector2.Zero];
    Check((bool)tryTransform.Invoke(state, tArgs)!, "Compute transform for saved InnoVault layout");
    float scale = (float)tArgs[0];
    Vector2 offset = (Vector2)tArgs[1];
    Check(MathF.Abs(scale - 1.5f) < .001f, $"Expected 1.5x scale, got {scale}");
    var placedBounds = (Rectangle)boundsMethod.Invoke(state, null)!;
    Check(placedBounds == new Rectangle(855, 105, 210, 150), $"Placed bounds mismatch: {placedBounds}");

    observedFrameField.SetValue(null, 11);
    var screenMatrix = Matrix.CreateScale(scale, scale, 1f) * Matrix.CreateTranslation(offset.X, offset.Y, 0f);
    beginDraw.Invoke(state, [true, scale, offset]);
    FeedQuad(state, 40, 580, 140, 100, Color.White, screenMatrix);
    finishDraw.Invoke(state, [vaultLayer.Name, false]);
    Check((bool)hitPlaced.Invoke(state, [new Vector2(960, 180)])!, "Hit-test inside placed quad");
    Check(!(bool)hitPlaced.Invoke(state, [new Vector2(110, 630)])!, "Do not hit-test old native position after moving");
    var routeObj = placedAt.Invoke(null, [new Vector2(960, 180), -1]);
    Check(routeObj is MobileModPopupTouch.Route r && r.Layer == vaultLayer.Name && r.Mod == "CalamityOverhaul" && r.HandleId == hudId,
        "Route placed InnoVault hits with exact HandleId");

    // 6. Tooltip expansion while hovered/captured must NOT shift the cached Native anchor.
    observedFrameField.SetValue(null, 12);
    beginDraw.Invoke(state, [true, scale, offset]);
    FeedQuad(state, 40, 580, 140, 100, Color.White, screenMatrix);
    FeedQuad(state, 40, 420, 260, 150, Color.White, screenMatrix); // simulated hover tooltip
    finishDraw.Invoke(state, [vaultLayer.Name, true]);
    Check((Rectangle)boundsMethod.Invoke(state, null)! == new Rectangle(855, 105, 210, 150), "Freeze native anchor while interacting so hover tooltips do not shift buttons");

    // 7. Pointer remapping + keyLeftPressState sync + handle isolation through the live UIHandleLoader hook!
    Game.mouseX = 960; Game.mouseY = 180;
    Game.lastMouseX = 960; Game.lastMouseY = 180;
    PlayerInput.MouseX = 960; PlayerInput.MouseY = 180;
    PlayerInput.Triggers.Current.MouseLeft = true;
    PlayerInput.Triggers.JustPressed.MouseLeft = true;
    PlayerInput.Triggers.JustReleased.MouseLeft = false;
    InnoVault.UIHandles.UIHandleLoader.keyLeftPressState = InnoVault.UIHandles.KeyPressState.None;
    var tapSample = new MobileModPopupTouch.Sample(new Vector2(960, 180), Down, null, Custom: new(vaultLayer.Name, "CalamityOverhaul", null, hudId));
    layerSampleField.SetValue(null, tapSample);
    MobileModPopupTouch.OverrideForDraw(tapSample);
    hud.ObservedMouse = default;
    hud.ObservedKey = InnoVault.UIHandles.KeyPressState.None;
    InnoVault.UIHandles.UIHandleLoader.InvokeCore(hud, 1f);
    Check(hud.ObservedMouse == new Vector2(110, 630), $"Expected inverse-mapped local mouse (110,630), got {hud.ObservedMouse}");
    Check(hud.ObservedInputMouse == new Vector2(110, 630), $"Expected inverse-mapped PlayerInput mouse (110,630), got {hud.ObservedInputMouse}");
    Check(hud.ObservedKey == InnoVault.UIHandles.KeyPressState.Pressed, $"Expected synced Pressed key state, got {hud.ObservedKey}");
    Check(Game.mouseX == 960 && Game.mouseY == 180 && PlayerInput.MouseX == 960 && InnoVault.UIHandles.UIHandleLoader.keyLeftPressState == InnoVault.UIHandles.KeyPressState.None,
        "Restore pointer and InnoVault key state after handle execution");

    // 8. A second UIHandle in the same layer must be masked when HandleId belongs to the first handle.
    hud2.ObservedMouse = default;
    hud2.ObservedKey = InnoVault.UIHandles.KeyPressState.Pressed;
    InnoVault.UIHandles.UIHandleLoader.InvokeCore(hud2, 1f);
    Check(hud2.ObservedMouse == new Vector2(-10000, -10000) && hud2.ObservedKey == InnoVault.UIHandles.KeyPressState.None,
        "Mask pointer and key state for non-targeted UIHandles in the same layer");

    // 9. When no touch is active (physical mouse / trackpad), leave keyLeftPressState untouched while still remapping coordinates.
    layerSampleField.SetValue(null, null);
    MobileModPopupTouch.OverrideForDraw(null);
    InnoVault.UIHandles.UIHandleLoader.keyLeftPressState = InnoVault.UIHandles.KeyPressState.Held;
    InnoVault.UIHandles.UIHandleLoader.InvokeCore(hud, 1f);
    Check(hud.ObservedMouse == new Vector2(110, 630) && hud.ObservedKey == InnoVault.UIHandles.KeyPressState.Held,
        "Preserve desktop/trackpad keyLeftPressState while remapping placed coordinates");

    // 10. IFullScreenUIHandle is excluded while open without breaking its Update/Draw.
    modal.Updated = false;
    InnoVault.UIHandles.UIHandleLoader.InvokeCore(modal, 1f);
    Check(modal.Updated && ExternalUiLayoutRegistry.Find("CalamityOverhaul.InnoVault/" + typeof(TestFullScreenHud).FullName) == null,
        "Allow open IFullScreenUIHandle to run normally without registering a layout box");

    // 11. Frontmost DrawOrder wins when two placed handles overlap in the same layer.
    var state2 = Activator.CreateInstance(stateType, BindingFlags.Instance | BindingFlags.NonPublic, null, [hud2Id, "CalamityOverhaul", nameof(TestSecondHud)], null)!;
    handlesDict[hud2Id] = state2;
    config.InterfaceLayout.ExternalElements[hud2Id] = new MobileInterfaceRegionLayout { CenterX = 960f / 1280f, CenterY = 180f / 720f, Scale = 1f };
    beginDraw.Invoke(state2, [false, 1f, Vector2.Zero]);
    FeedQuad(state2, 910, 130, 100, 100, Color.White, Matrix.Identity);
    finishDraw.Invoke(state2, [vaultLayer.Name, false]);
    beginDraw.Invoke(state2, [true, 1f, Vector2.Zero]);
    FeedQuad(state2, 910, 130, 100, 100, Color.White, Matrix.Identity);
    finishDraw.Invoke(state2, [vaultLayer.Name, false]);
    var frontRoute = placedAt.Invoke(null, [new Vector2(960, 180), -1]);
    Check(frontRoute is MobileModPopupTouch.Route fr && fr.HandleId == hud2Id, "Frontmost drawn InnoVault handle wins overlap hit-testing");

    // 12. Mod Layout Editor keeps InnoVault container layer visible, filters per-handle by SelectedModName, and masks pointer/keys!
    ownersDict[typeof(TestOtherModHud)] = "SomeOtherVaultMod";
    var otherHud = new TestOtherModHud { Active = true };
    editor.Open(config.InterfaceLayout);
    editor.SelectMod("CalamityOverhaul", "Calamity Overhaul");
    Check(!MobileMenuSystem.ShouldHideModLayer(vaultLayer), "Keep shared InnoVault layer visible while editing a consumer mod");
    otherHud.Updated = false;
    InnoVault.UIHandles.UIHandleLoader.InvokeCore(otherHud, 1f);
    Check(!otherHud.Updated, "Skip other mods' UIHandles in Mod Layout Editor");
    typeof(MobileMenuSystem).GetField("session", BindingFlags.NonPublic | BindingFlags.Instance)!.SetValue(menuSystem, true);
    Game.ingameOptionsWindow = true;
    InnoVault.UIHandles.UIHandleLoader.keyLeftPressState = InnoVault.UIHandles.KeyPressState.Pressed;
    Game.mouseX = 960; Game.mouseY = 180;
    hud.ObservedMouse = default; hud.ObservedKey = InnoVault.UIHandles.KeyPressState.Pressed;
    InnoVault.UIHandles.UIHandleLoader.InvokeCore(hud, 1f);
    Check(hud.ObservedMouse == new Vector2(-10000, -10000) && hud.ObservedKey == InnoVault.UIHandles.KeyPressState.None,
        "Mask mouse and InnoVault key state during Interface Layout Editor preview");
    Game.ingameOptionsWindow = false;
    editor.Close();

    // Clean up global test state.
    drawingLayerField.SetValue(null, null);
    layerSampleField.SetValue(null, null);
    MobileModPopupTouch.OverrideForDraw(null);
    unload.Invoke(null, null);
    ExternalUiLayoutRegistry.Clear();
    sessionCurrentField.SetValue(null, null);
    configProp.SetValue(null, null);
}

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
TestBossBars();
void TestBossBars()
{
    var screen = new Rectangle(0, 0, 2848, 1312);
    Point bar = new(352, 104);
    var buttons = new Rectangle[] {
        new(1340, 1138, 112, 112), new(1526, 1138, 112, 112),
        new(902, 978, 116, 116), new(1834, 978, 116, 116),
        new(420, 860, 320, 320), new(2106, 860, 320, 320)
    };
    var gray = new Color(160, 160, 160);
    Check(MobileBossBarPalette.Accent([gray, Color.Transparent]) == new Color(201, 92, 113), "Fallback color on neutral icons");
    var tint = MobileBossBarPalette.Accent([Color.Blue, Color.Blue, Color.Red, gray]);
    Check(tint.B > tint.R && tint.B > tint.G, "Dominant icon hue");
    var pixels = new Color[516 * 348];
    pixels[100] = Color.White;
    Check(!MobileBossBarPalette.Prepare(pixels, true) && pixels[100] == Color.White, "Do not modify unknown textures");
    pixels[145 * 516 + 32] = new Color(201, 92, 113);
    pixels[319 * 516 + 32] = new Color(111, 215, 189);
    Check(MobileBossBarPalette.Prepare(pixels, true) && pixels[100] == Color.Transparent &&
        pixels[319 * 516 + 32].A == 255, "Compact mode preserves the shield strip");
    Span<Color> compactStrip = stackalloc Color[44];
    MobileBossBarPalette.FillStrip(compactStrip, Color.CornflowerBlue, true);
    Check(compactStrip[0] == Color.Transparent && compactStrip[4 * 2].R > Color.CornflowerBlue.R &&
        compactStrip[10 * 2].A == 255 && compactStrip[18 * 2] == Color.Transparent,
        "Compact fill strip keeps top specular highlight inside the visible band");
    Check(MobileBossBarLayout.TryFit(screen, bar, .22f, 1, [], out var lifted, .2f) &&
        lifted.Bounds.Bottom <= 1050, "Manual bottom margin");
    var fhd = new Rectangle(70, 8, 2260, 1064);
    Check(MobileBossBarLayout.TryFit(fhd, new Point(516, 70), .18f, 1.62f, [], out var std18), "18% width fits");
    Check(MobileBossBarLayout.TryFit(fhd, new Point(516, 70), .24f, 1.62f, [], out var std24) &&
        std24.Bounds.Width > std18.Bounds.Width + 60,
        "Width slider visibly changes standard 516px bar width on 1080p phones");
    Check(MobileBossBarLayout.TryFit(fhd, new Point(352, 104 + 330), .22f, 1.62f, [], out var infernum4Fhd) &&
        MobileBossBarLayout.TryFit(screen, new Point(352, 104 + 330), .22f, 1.8f, [], out var infernum4Wide) &&
        fhd.Contains(infernum4Fhd.Bounds) && screen.Contains(infernum4Wide.Bounds),
        "4-bar Infernum stacks fit on 1080p and wide phones instead of bailing out");
    var pinnedSlot = new MobileInterfaceRegionLayout { CenterX = .5f, CenterY = .15f, Scale = 1.25f };
    var defaultSingle = new Rectangle(1110, 960, 500, 68);
    Check(MobileBossBarLayout.TryPin(new Rectangle(0, 0, 2400, 1080), fhd, defaultSingle, new Point(516, 70), new Point(516, 70), pinnedSlot, out var pinned1) &&
        Math.Abs(pinned1.Bounds.Center.X - 1200) <= 2 && Math.Abs(pinned1.Bounds.Center.Y - 162) <= 2 &&
        Math.Abs(pinned1.Bounds.Width - 625) <= 2,
        "HUD editor pinned placement locks center and scale");
    Check(MobileBossBarLayout.TryPin(new Rectangle(0, 0, 2400, 1080), fhd, defaultSingle, new Point(352, 104), new Point(352, 324),
        new MobileInterfaceRegionLayout { CenterX = .5f, CenterY = .8f, Scale = 1f }, out var pinnedStack) &&
        fhd.Contains(pinnedStack.Bounds),
        "HUD editor pinned multi-boss stack stays clamped inside safe viewport");
    Check(new MobileJoystickConfig() is { FitBossBars: true, BossBarWidth: .22f, BossBarMode: MobileBossBarMode.Adaptive },
        "Default mobile boss bar settings");
    var migrated = new MobileJoystickConfig { CompactPocketBossBar = true };
    migrated.NormalizeBossBar();
    Check(migrated.BossBarMode == MobileBossBarMode.Compact && !migrated.CompactPocketBossBar,
        "Legacy CompactPocketBossBar migrates cleanly to BossBarMode.Compact");
    var renderer = new MobileBossBarRenderer();
    Check(renderer.AdvanceTrail(1, 4, 1f, 1) == 1f, "Damage trail starts at current health");
    Check(renderer.AdvanceTrail(1, 4, .5f, 2) == 1f, "Damage trail holds briefly right after hit");
    Check(renderer.AdvanceTrail(1, 4, .5f, 12) == 1f, "Damage trail finishes hold window");
    float decayed = renderer.AdvanceTrail(1, 4, .5f, 22);
    Check(decayed < 1f && decayed > .5f, "Damage trail decays smoothly toward current health");
    Check(renderer.AdvanceTrail(2, 50, .8f, 23) == .8f, "Switching bosses snaps damage trail immediately");
    Check(!MobileBossBarSystem.DeclaresCustomDraw(typeof(FixtureBossBar)) &&
        MobileBossBarSystem.DeclaresCustomDraw(typeof(FixtureCustomBar)),
        "Detect custom ModBossBar PreDraw/PostDraw overrides for adaptive priority");
    Check(MobileBossBarLayout.TryFit(fhd, new Point(220, 96), .16f, 1.62f, [std24.Bounds], out var invFit) &&
        !invFit.Bounds.Intersects(std24.Bounds) && fhd.Contains(invFit.Bounds),
        "Invasion progress bar stacks cleanly clear of active boss bar");
    Check(MobileBossBarLayout.Width(float.NaN) == .22f && MobileBossBarLayout.Width(-1) == .16f &&
        MobileBossBarLayout.Width(3) == .4f, "Invalid boss width settings");
    Check(MobileBossBarLayout.TryFit(screen, bar, .22f, 1.8f, buttons, out var fit), "Recording fits");
    Check(fit.Bounds.Center.X == 1424 && Math.Abs(fit.Bounds.Width - 627) <= 1 && fit.Bounds.Bottom <= 1119,
        "A 22% Infernum frame sits above both bottom buttons");
    buttons[0].Inflate(24, 24);
    Check(MobileBossBarLayout.TryFit(screen, bar, .22f, 1.8f, buttons, out var raised) &&
        raised.Bounds.Bottom < fit.Bounds.Bottom, "An enlarged pad moves the bar up");
    var wide = new MobileControlButton(MobileControlAction.Inventory, "inventory", new Vector2(1424, 1080), 30,
        dimensions: new Vector2(320, 90));
    Check(MobileBossBarLayout.ButtonBounds(wide) == new Rectangle(1264, 1035, 320, 90), "Use rectangular buttons");
    Check(MobileBossBarLayout.ButtonBounds(wide, 2).Width == 640, "Expanded control geometry");
    Check(!MobileBossBarLayout.TryFit(screen, bar, .22f, 1, [screen], out _), "No room preserves native placement");
    Check(!MobileBossBarLayout.TryFit(default, bar, .22f, 1, [], out _), "No layout during resize");
    Check(!MobileBossBarLayout.TryFit(screen, bar, .22f, float.NaN, [], out _), "Bad projection");
    Check(!MobileBossBarSystem.TryGroup(true, 0, 0, 0, 0, out _, out _), "No phantom stack");
    Check(!MobileBossBarSystem.TryGroup(true, 4, 4, 0, 0, out _, out _), "Missing row stays with mod");
    foreach (bool infernum in new[] { true, false }) {
        for (int count = 1; count <= 4; count++) {
            int step = infernum ? 110 : 70;
            Check(MobileBossBarSystem.TryGroup(infernum, count, 0, 500, 800, out var size, out var center),
                "Recognized mod stack");
            for (int i = 0; i < count; i++) {
                Check(MobileBossBarSystem.TryGroup(infernum, count, i, 500, 800 - i * step, out var s, out var c) &&
                    size == s && c == center, "All rows use exactly the same transform");
            }
            foreach (var (w, h) in new[] { (854, 480), (1280, 720), (2048, 1536), (2400, 1080), (2848, 1312) }) {
                var safe = new Rectangle(20, 4, w - 40, h - 8);
                Rectangle pad = new(w / 2 - 30, h - 76, 60, 60);
                foreach (float zoom in new[] { .5f, .9f, 1.8f, 2f }) {
                    bool ok = MobileBossBarLayout.TryFit(safe, size, .22f, zoom, [pad], out var result);
                    Check(ok || count > 1, $"Single bar must fit {w}x{h} at {zoom} (Infernum={infernum})");
                    if (!ok) continue;
                    Check(safe.Contains(result.Bounds) && !pad.Intersects(result.Bounds) && result.Bounds.Top > h / 2,
                        "Keep entire stack below player, inside viewport and off controls");
                    Matrix transform = result.Transform(center);
                    Check(Vector2.Distance(Vector2.Transform(center, transform), new Vector2(result.Bounds.Center.X, result.Bounds.Center.Y)) < .01f,
                        "Map the provider's anchor to screen space exactly once");
                    Check(transform.M11 == transform.M22 && transform.M11 >= .5f, "Uniform readable scale");
                }
            }
        }
    }
    Check(MobileBossBarSystem.UsesStandardFrame(typeof(FixtureBossBar)), "Texture-only ModBossBar supported");
    Check(!MobileBossBarSystem.UsesStandardFrame(typeof(FixtureCustomBar)), "Independent drawing stays intact");
    var mobile = new MobileBossBarSystem();
    var row = new FixtureBossRow();
    var adapter = new MobileBossBarSystem.StackAdapter(mobile, BossBarLoader.CurrentStyle.GetType(), new[] { row }, true);
    using (var rowHook = new Hook(typeof(FixtureBossRow).GetMethod(nameof(FixtureBossRow.Draw))!,
        (Action<Action<object, SpriteBatch, int, int>, object, SpriteBatch, int, int>)adapter.Draw)) {
        row.Draw(null!, Game.screenWidth - 220, 123);
        Check(row.Draws == 1 && row.Y == 123, "Unusable batch calls the original mod row exactly once");
        row.Draw(null!, Game.screenWidth - 470, 456);
        Check(row.Draws == 2 && row.Y == 456, "An event-shifted row retains its position");
    }
    var system = new BigProgressBarSystem();
    var fake = new FixtureTracker();
    typeof(BigProgressBarSystem).GetField("_currentBar", BindingFlags.NonPublic | BindingFlags.Instance)!.SetValue(system, fake);
    for (int n = 0; n < 2; n++) {
        mobile.PostSetupContent();
        try {
            Check((bool)typeof(MobileBossBarSystem).GetField("installed", BindingFlags.NonPublic | BindingFlags.Instance)!.GetValue(mobile)!,
                "Register the tML draw hook on load");
            system.Draw(null!);
            Check(fake.Draws == n + 1, "Unrecognized provider invoked exactly once");
        }
        finally { mobile.Unload(); }
    }
}

Console.WriteLine($"Mod compatibility checks passed ({checks}).");

sealed class FixtureBossRow
{
    internal int Draws, Y;
    [System.Runtime.CompilerServices.MethodImpl(System.Runtime.CompilerServices.MethodImplOptions.NoInlining)]
    public void Draw(SpriteBatch batch, int x, int y) { Draws++; Y = y; }
}

sealed class FixtureTracker : IBigProgressBar
{
    internal int Draws;
    public bool ValidateAndCollectNecessaryInfo(ref BigProgressBarInfo info) => true;
    public void Draw(ref BigProgressBarInfo info, SpriteBatch batch) => Draws++;
}

sealed class FixtureBossBar : ModBossBar { }
sealed class FixtureCustomBar : ModBossBar
{
    public override bool PreDraw(SpriteBatch batch, Terraria.NPC npc, ref Terraria.DataStructures.BossBarDrawParams drawParams) => false;
}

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

namespace InnoVault.UIHandles
{
    public enum KeyPressState { None = 0, Pressed = 1, Released = 2, Held = 3 }

    public struct AnimatedFloat { public float Current; }

    public abstract class UIHandle
    {
        public virtual bool Active { get; set; }
        public virtual bool IsOpen { get; set; }
        public AnimatedFloat OpenProgress;
        public virtual void Update() { }
        public virtual void Draw(Microsoft.Xna.Framework.Graphics.SpriteBatch spriteBatch) { }
    }

    public static class UIHandleLoader
    {
        public static KeyPressState keyLeftPressState;
        public static KeyPressState keyRightPressState;
        public static KeyPressState keyMiddlePressState;
        public static void RunDummy() { }
        public static void InvokeCore(UIHandle handle, float frames) => UIHanderElementUpdateCore(handle, frames);

        private static void UIHanderElementUpdateCore(UIHandle hander, float frames)
        {
            if (!hander.Active) return;
            hander.Update();
            hander.Draw(null!);
        }
    }
}

interface IFullScreenUIHandle { }

sealed class TestOverhaulHud : InnoVault.UIHandles.UIHandle
{
    public Vector2 ObservedMouse, ObservedInputMouse;
    public InnoVault.UIHandles.KeyPressState ObservedKey;
    public override void Update()
    {
        ObservedMouse = new Vector2(Terraria.Main.mouseX, Terraria.Main.mouseY);
        ObservedInputMouse = new Vector2(PlayerInput.MouseX, PlayerInput.MouseY);
        ObservedKey = InnoVault.UIHandles.UIHandleLoader.keyLeftPressState;
    }
}

sealed class TestSecondHud : InnoVault.UIHandles.UIHandle
{
    public Vector2 ObservedMouse;
    public InnoVault.UIHandles.KeyPressState ObservedKey;
    public override void Update()
    {
        ObservedMouse = new Vector2(Terraria.Main.mouseX, Terraria.Main.mouseY);
        ObservedKey = InnoVault.UIHandles.UIHandleLoader.keyLeftPressState;
    }
}

sealed class TestFullScreenHud : InnoVault.UIHandles.UIHandle, IFullScreenUIHandle
{
    public bool Updated;
    public override void Update() => Updated = true;
}

sealed class TestOtherModHud : InnoVault.UIHandles.UIHandle
{
    public bool Updated;
    public override void Update() => Updated = true;
}
