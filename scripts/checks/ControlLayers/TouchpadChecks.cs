using Microsoft.Xna.Framework;
using MobileJoystick;
using static MobileJoystick.TouchPhase;
using static MobileJoystick.MobileMouseButtons.Buttons;
using System.Reflection;
using Game = Terraria.Main;
using Terraria.GameInput;
using Terraria;

internal static class TouchpadChecks
{
    internal static void CheckHud(MobileJoystickConfig config, Action<bool, string> check)
    {
        const BindingFlags hidden = BindingFlags.Static | BindingFlags.NonPublic;
        var type = typeof(MobileJoystickInput);
        var contacts = (List<MobileTouchContact>)MobileJoystickInput.ActiveContacts;
        var actions = (HashSet<MobileControlAction>)MobileJoystickInput.ActiveActions;
        var pressed = (HashSet<MobileControlAction>)type.GetField("PressedActions", hidden).GetValue(null);
        var barVisible = typeof(MobileJoystickSystem).GetProperty("MobileHotbarDrawn", hidden);
        var player = Game.LocalPlayer;
        Game.screenWidth = 1600;
        Game.screenHeight = 720;
        var originalMatrix = Game.GameViewMatrix;
        Game.GameViewMatrix = new Terraria.Graphics.SpriteViewMatrix(null) { Zoom = Vector2.One };
        PlayerInput.CacheOriginalScreenDimensions();
        Game.playerInventory = false;
        typeof(Terraria.Player).GetProperty("talkNPC").SetValue(player, -1);
        typeof(Game).GetProperty("npcShop").SetValue(null, 0);
        Game.mouseItem = new Terraria.Item();
        player.inventory = Enumerable.Range(0, 59).Select(_ => new Terraria.Item()).ToArray();
        var layout = MobileJoystickLayout.CreateControlsLayout(config, 1600, 720);
        type.GetProperty("Layout").SetValue(null, layout);
        barVisible.SetValue(null, true);
        var bar = MobileJoystickLayout.CreateHotbarLayout(config);
        var jump = layout.Buttons.First(b => b.Action == MobileControlAction.Jump);
        var pad = layout.Buttons.Single(b => b.Launcher?.Type == "touchpad");
        void Invoke(string method, params object[] args) => type.GetMethod(method, hidden).Invoke(null, args);
        void BeginFrame()
        {
            contacts.Clear();
            actions.Clear();
            pressed.Clear();
        }
        void PadFrame(TouchPhase? state)
        {
            BeginFrame();
            if (state.HasValue) contacts.Add(new MobileTouchContact(123, pad.Center, state.Value));
            Invoke("CaptureButtons");
            Invoke("PrepareLauncherControls");
            Invoke("UpdateLauncherControls");
            Invoke("UpdateHotbarSelection", config);
            Invoke("UpdateButtonActions");
            check(contacts.All(c => c.Id != 123) && MobileJoystickInput.TouchpadButtons == None,
                "The pad consumes its physical contact and does not duplicate a HUD click");
        }
        MobileMouseButtons.Buttons Frame(MobileMouseButtons.Buttons buttons, Vector2 point, bool cancel = false)
        {
            BeginFrame();
            Invoke("CaptureButtons");
            var mouse = MobileJoystickInput.RoutePadButtons(buttons, point, cancel);
            check(contacts.All(MobileJoystickInput.ContactBelongsToControl), "A pad control cannot also operate the world");
            Invoke("UpdateHotbarSelection", config);
            Invoke("UpdateButtonActions");
            return mouse;
        }
        try {
            MobileMouseButtons.PositionPointer(jump.Center);
            PadFrame(Pressed);
            check(contacts.Count == 0 && !MobileJoystickInput.IsActionDown(jump.Action), "Touching the pad waits for a gesture");
            PadFrame(Released);
            check(contacts.Single().State == Pressed && MobileJoystickInput.WasActionPressed(jump.Action),
                "A one-finger tap at the parked cursor presses jump");
            PadFrame(null);
            check(contacts.Single().State == Released && !MobileJoystickInput.IsActionDown(jump.Action),
                "The tap releases on the next frame");
            PadFrame(null);
            check(contacts.Count == 0 && !MobileJoystickInput.IsActionDown(jump.Action), "A tap cannot leave a stuck control");
            type.GetProperty("TouchpadPointer", hidden).SetValue(null, bar.GetSlot(4).Center.ToVector2());
            PadFrame(Pressed);
            PadFrame(Released);
            check(player.selectedItem == 4 && contacts.Single().State == Pressed, "A pad tap selects the parked slot");
            PadFrame(null);
            var key = new MobileLauncherControl { Data = MobileLauncherControl.Defaults("button") };
            key.Data["keycode"] = "ACTION_Jump";
            var custom = new MobileControlButton(MobileControlAction.LauncherControl, "", jump.Center, 24,
                "custom-jump", launcher: key, dimensions: new Vector2(48));
            var customLayout = new MobileControlLayout(default, 0, default, 0, [pad, custom], 1f);
            type.GetProperty("Layout").SetValue(null, customLayout);
            type.GetProperty("TouchpadPointer", hidden).SetValue(null, custom.Center);
            PadFrame(Pressed);
            PadFrame(Released);
            check(MobileJoystickInput.LauncherHeld(custom.Id) && MobileJoystickInput.IsActionDown(jump.Action)
                && contacts.Count == 0, "A custom launcher key receives the same tap and consumes its contact");
            PadFrame(null);
            check(!MobileJoystickInput.LauncherHeld(custom.Id) && !MobileJoystickInput.IsActionDown(jump.Action),
                "A custom launcher key releases after a single tap");
            type.GetProperty("Layout").SetValue(null, layout);
            MobileJoystickInput.ResetTouchpad();
            check(Frame(Left, jump.Center) == None && MobileJoystickInput.WasActionPressed(jump.Action),
                "A pad click operates the foreground button without sending a second click");
            check(Frame(Left, jump.Center) == None && MobileJoystickInput.IsActionDown(jump.Action)
                && contacts.Single().State == Moved, "Hold the same control");
            check(Frame(Left, bar.GetSlot(7).Center.ToVector2()) == None && player.selectedItem != 7,
                "The drag cannot transfer to a slot");
            check(Frame(None, jump.Center) == None && contacts.Single().State == Released
                && !MobileJoystickInput.IsActionDown(jump.Action), "Release the button once");
            for (int i = 0; i < 10; i++) {
                var point = bar.GetSlot(i).Center.ToVector2();
                check(Frame(Left, point) == None && player.selectedItem == i, $"Touchpad selects hotbar slot {i}");
                Frame(None, point);
            }
            check(Frame(Right, jump.Center) == Right && contacts.Count == 0, "Right click stays on the mouse path");
            check(Frame(Left, pad.Center) == Left && contacts.Count == 0, "The cursor cannot click its own pad");
            check(Frame(Left, jump.Center) == Left && !MobileJoystickInput.IsActionDown(jump.Action),
                "A mouse drag cannot turn into a HUD press");
            Frame(None, jump.Center);
            Game.playerInventory = true;
            var toggle = layout.Buttons.Single(b => b.Action == MobileControlAction.ToggleTouchpad);
            check(Frame(Left, toggle.Center) == None && MobileJoystickInput.WasActionPressed(toggle.Action),
                "The inventory overlay accepts the pad switch");
            Frame(None, toggle.Center, true);
            check(contacts.Single().State == Invalid, "A cancelled pad hold does not become a tap");
        } finally {
            Game.GameViewMatrix = originalMatrix;
            MobileMouseButtons.Reset();
            MobileJoystickInput.ResetTouchpad();
            barVisible.SetValue(null, false);
            contacts.Clear();
            actions.Clear();
            pressed.Clear();
        }
    }

    internal static void CheckLayout(MobileControlLayout layout, MobileJoystickConfig config, int w, int h, Action<bool, string> check)
    {
        var pad = layout.Buttons.Single(b => b.Launcher?.Type == "touchpad");
        var toggle = layout.Buttons.Single(b => b.Action == MobileControlAction.ToggleTouchpad);
        var face = LauncherControlArtwork.TouchpadFace(pad.Launcher, pad.Dimensions);
        check(face.Glyph == "TrackpadGlyph" && face.Opacity is > 0 and < 1
            && Math.Abs(face.Size - Math.Min(pad.Dimensions.X, pad.Dimensions.Y) * .38f) < .001f,
            "The pad uses the same centered theme glyph at every scale");
        var bag = new MobileInventoryLayout(w, h, config.EdgePadding, config.InterfaceLayout);
        foreach (var key in new[] { pad, toggle }) {
            var bounds = MobileControlGeometry.Bounds(key);
            string label = $"{key.Id} at {w}x{h}, UI {Terraria.Main.UIScaleWanted} scale {config.ControlScale}, {bounds}";
            check(key.ShowInInventory != false && key.Contains(key.Center) && new Rectangle(0, 0, w, h).Contains(bounds)
                && bounds.Bottom <= Math.Ceiling(h * .88), $"Visible above shortcuts: {label}");
            check(!bounds.Intersects(bag.PlacedBounds(MobileInterfaceRegion.InventoryLeftPanel))
                && !bounds.Intersects(MobileJoystickLayout.CreateHotbarLayout(config, w, h).Bounds)
                && !bounds.Intersects(bag.PlacedBounds(MobileInterfaceRegion.InventoryRightPanel)), $"Clear of inventory: {label}");
            check(!bounds.Intersects(bag.ReforgePanel) && !bounds.Intersects(bag.ReforgeClose.Bounds),
                $"Clear of reforge controls: {label}");
            check(!layout.Buttons.Any(b => b.Id != key.Id && MobileControlGeometry.Bounds(b).Intersects(bounds))
                && !layout.Sticks.Any(s => MobileControlGeometry.Bounds(s.Center, new(s.Radius)).Intersects(bounds)),
                $"Independent touch target: {label}");
        }
    }

    internal static void CheckPreset(Action<bool, string> check)
    {
        var style = new MobileLauncherControl { Data = MobileLauncherControl.Defaults("touchpad") };
        var size = new Vector2(400, 200);
        var paint = new RalControlStyle.SurfacePaint(style.Data, size, false);
        var center = new Vector2(.5f);
        check(paint.Sample(new Vector2(.75f, .5f), 1).A > paint.Sample(center, 1).A
            && paint.Sample(new Vector2(.55f, .5f), 1) == paint.Sample(center, 1),
            "The pad has a textured surface with a clear area under the glyph");
        style.Data["opacity"] = 0;
        paint = new RalControlStyle.SurfacePaint(style.Data, size, false);
        check(LauncherControlArtwork.TouchpadFace(style, size).Opacity == 0 && paint.Sample(new Vector2(.75f, .5f), 1).A == 0,
            "A transparent touchpad hides both grip and glyph");
        var moved = new MobileJoystickConfig { InterfaceLayout = new() };
        moved.InterfaceLayout.Set(MobileInterfaceRegion.InventoryLeftPanel, new() { CenterX = .5f, CenterY = .8f, Scale = .5f });
        CheckLayout(MobileJoystickLayout.CreateControlsLayout(moved, 2400, 1080), moved, 2400, 1080, check);
        var config = new MobileJoystickConfig { ControlLayout = MobileControlLayoutMode.Custom, ControlScale = 2f };
        var manual = new MobileCustomControl { Id = "manual", Kind = MobileCustomControlKind.Touchpad,
            Action = MobileControlAction.LauncherControl, Launcher = new() { Data = MobileLauncherControl.Defaults("touchpad") },
            X = .48875f, Y = .48184285f, Size = 1f };
        var preset = new MobileCustomPreset { Controls = new() { manual } };
        MobileControlLayout Layout() => MobileJoystickLayout.CreateControlsLayout(config, 2400, 1080, preset);
        var ui = typeof(Terraria.Main).GetField("_uiScaleWanted", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Static);
        float previous = Terraria.Main.UIScaleWanted;
        try {
            foreach (float value in new[] { .74f, .80f, .9f, 1f, .74f }) {
                ui.SetValue(null, value);
                var current = Layout();
                CheckLayout(current, config, 2400, 1080, check);
                var savedPad = current.Buttons.Single(b => b.Id == "manual");
                if (value == .74f) check(Math.Abs(savedPad.Center.Y - savedPad.Dimensions.Y / 2 - manual.Y * 1080) < .001f,
                    "Reducing the UI restores the saved position");
            }
        } finally { ui.SetValue(null, previous); }
        var layout = Layout();
        var pad = layout.Buttons.Single(b => b.Launcher?.Type == "touchpad");
        var button = layout.Buttons.Single(b => b.Action == MobileControlAction.ToggleTouchpad);
        check(!MobileControlGeometry.Bounds(pad).Intersects(MobileControlGeometry.Bounds(button))
            && preset.Controls.Count == 1 && manual.X == .48875f && manual.Y == .48184285f, "Keep an existing pad and add only a switch");
        manual.Launcher.Data["isVisible"] = false;
        check(!Layout().Buttons.Any(b => b.Launcher?.Type == "touchpad" || b.Action == MobileControlAction.ToggleTouchpad),
            "An authored hidden pad cannot create an unusable switch");
        manual.Launcher.Data["isVisible"] = true;
        MobileTouchpadLayout.Materialize(preset, layout.Buttons.Where(b => b.Id != null).ToDictionary(b => b.Id), config, 2400, 1080);
        preset = Newtonsoft.Json.JsonConvert.DeserializeObject<MobileCustomPreset>(
            Newtonsoft.Json.JsonConvert.SerializeObject(MobileCustomControls.Clone(preset)));
        check(preset.TouchpadLayoutEdited && Layout().Buttons.Single(b => b.Id == "manual").Center == pad.Center
            && Layout().Buttons.Single(b => b.Action == MobileControlAction.ToggleTouchpad).Center == button.Center,
            "Save the generated button without moving the pad");
        preset.Controls.RemoveAll(c => c.Action == MobileControlAction.ToggleTouchpad);
        check(!Layout().Buttons.Any(b => b.Action == MobileControlAction.ToggleTouchpad), "Keep deliberate editor deletions");
    }

    internal static void Run(Action<bool, string> check)
    {
        foreach (int side in new[] { 540, 720, 1080, 1440 })
        {
            Vector2 Travel(float fraction, long ms, float sensitivity = 1f) =>
                MobileJoystickInput.ScalePadMotion(new Vector2(side * fraction, 0), ms, side, sensitivity);
            check(Travel(0, 0) == Vector2.Zero && Math.Abs(Travel(.001f, 16).X / side - .00125f) < .00001f,
                "Stationary taps do not drift and fine movement stays precise");
            check(Travel(.02f, 16).X > side * .05f && Travel(.02f, 16, .5f) == Travel(.02f, 16) / 2,
                "Fast swipes cross the screen while preserving user sensitivity");
            check(Vector2.Distance(Travel(.01f, 20) * 2, Travel(.02f, 40)) < .001f,
                "Equivalent motion has the same gain at different frame rates");
            var pad = new LayoutTouchpadGesture();
            LayoutTouchpadGesture.SampleResult Frame(long ms, params MobileTouchContact[] fingers) =>
                pad.Sample([.. fingers], ms, side);
            MobileTouchContact A(TouchPhase phase, float y = 0) => new(17, new(80, 80 + y), phase);
            MobileTouchContact B(TouchPhase phase, float y = 0) => new(3, new(160, 80 + y), phase);

            check(Frame(0, A(Pressed)) == default && Frame(40, A(Released)).Buttons == Left, "One-finger left tap");
            check(Frame(60, A(Pressed)) == default, "The next tap cannot pre-press left");
            check(Frame(90, B(Pressed), A(Moved)) == default, "Staggered pair does not move the cursor");
            check(Frame(110, A(Moved, 1), B(Released)) == new LayoutTouchpadGesture.SampleResult(Vector2.Zero, Right),
                "Right click after left stays at the same pixel");
            check(Frame(120, A(Moved, 60)) == default && Frame(135, A(Released, 80)) == default,
                "A remaining finger cannot take over or duplicate the click");
            check(Frame(155, A(Pressed)) == default && Frame(180, A(Released)).Buttons == Left,
                "Immediately return to left after right");
            Frame(205, A(Pressed));
            check(Frame(225, A(Moved, 20)) == new LayoutTouchpadGesture.SampleResult(new(0, 20), Left),
                "Tap then slide keeps left drag");
            check(Frame(240, A(Moved, 20), B(Pressed)).Buttons == (Left | Right), "Add right to a left drag");
            check(Frame(265, B(Released), A(Moved, 20)).Buttons == Left, "Release right independently");
            check(Frame(285, A(Released, 20)) == default, "Release the left drag once");

            Frame(500, B(Pressed), A(Pressed));
            check(Frame(890, A(Moved), B(Moved)) == default, "Wait for both fingers to settle");
            check(Frame(900, B(Moved), A(Moved)).Buttons == Right, "Two-finger hold presses right");
            check(Frame(950, A(Moved, 50), B(Moved, 50)) == new LayoutTouchpadGesture.SampleResult(new(0, 50), Right),
                "Right drag never becomes wheel input");
            check(Frame(980, A(Released, 50), B(Released, 50)) == default, "Right drag does not click again");
            float step = side * .035f;
            Frame(1100, A(Pressed), B(Pressed));
            check(Frame(1130, B(Moved, step * .7f), A(Moved, step * .7f)) == default, "Keep a partial wheel notch");
            check(Frame(1600, A(Released, step * 1.2f), B(Released, step * 1.2f)) ==
                new LayoutTouchpadGesture.SampleResult(Vector2.Zero, None, 1), "Finish scroll on lift without a hold");
            Frame(1700, A(Pressed), B(Pressed));
            check(Frame(1750, B(Released, -step * 2.1f), A(Released, -step * 2.1f)).Wheel == -2,
                "A fast scroll may only have a release sample");
            Frame(1800, A(Pressed), B(Pressed));
            check(Frame(1850, B(Released, -step), A(Released, step)) == default, "A pinch never clicks");
            Frame(1900, A(Pressed), B(Pressed));
            check(Frame(1940, B(Invalid), A(Released)) == default, "Cancellation never clicks");
            Frame(2000, A(Pressed), B(Pressed));
            check(Frame(2030, A(Released)) == default, "A missing contact cannot finish a tap");
            Frame(2100, A(Pressed), B(Pressed));
            check(Frame(2150, A(Moved), B(Moved), new(8, Vector2.Zero, Pressed)) == default &&
                Frame(2170, A(Released), B(Released)) == default, "A third pad finger cancels the pair");
            Frame(2200, A(Pressed));
            check(Frame(2600, A(Moved)).Buttons == Left, "Stationary one-finger hold still presses left");
            pad.Reset();
            check(Frame(2700, A(Released)) == default, "A reset cannot complete a stale hold");
            Frame(2800, A(Pressed));
            check(Frame(2830, A(Moved, 30)) == new LayoutTouchpadGesture.SampleResult(new(0, 30), None),
                "Plain movement never holds a button");
            Frame(2850, A(Released, 30));
            Frame(2900, A(Pressed));
            Frame(3350, A(Moved));
            Frame(3390, B(Pressed), A(Moved));
            check(Frame(3420, A(Released), B(Moved)) == new LayoutTouchpadGesture.SampleResult(Vector2.Zero, Right),
                "Lifting the left finger first keeps right held without a cursor jump");
            check(Frame(3450, B(Moved, 30)) == new LayoutTouchpadGesture.SampleResult(new(0, 30), Right)
                && Frame(3500, B(Released, 30)) == default, "The remaining chord finger drags and releases right");
        }
    }
}
