using Microsoft.Xna.Framework;
using MobileJoystick;
using Newtonsoft.Json.Linq;
using Game = Terraria.Main;

internal static class LayoutParityChecks
{
    internal static void Run(Action<bool, string> check)
    {
        var slider = typeof(Game).GetField("_uiScaleWanted", System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Static);
        float previous = Game.UIScaleWanted;
        try {
            var cases = JArray.Parse(File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "Fixtures", "control-bounds.json")));
            foreach (var scenario in cases) {
                int width = (int)scenario["width"];
                slider.SetValue(null, (float)scenario["slider"]);
                var config = scenario["profile"].ToObject<MobileJoystickConfig>();
                var view = MobileJoystickLayout.CreateControlsLayout(config, width, 1080);
                var expected = (JObject)scenario["bounds"];
                check(Math.Abs(MobileResourceLayoutSystem.ToolbarCenterY(width, 1080) - (float)scenario["meterY"]) < .01f,
                    "Use the same life meter anchor in both runtimes");
                void Compare(string id, Vector2 center, Vector2 size)
                {
                    var values = expected[id].ToObject<float[]>();
                    check(Vector2.Distance(center, new(values[0], values[1])) < .01f
                        && Vector2.Distance(size, new(values[2], values[3])) < .01f,
                        $"Shared preview geometry for {id} at {width} with {Game.UIScaleWanted}");
                    expected.Remove(id);
                }
                foreach (var stick in view.Sticks)
                    Compare(stick.Id ?? "joystick-" + stick.Role.ToString().ToLowerInvariant(), stick.Center, new(stick.Radius * 2));
                foreach (var button in view.Buttons)
                    Compare(button.Id ?? "button-" + button.Action, button.Center,
                        button.Launcher == null ? new(button.Radius * 2) : button.Dimensions);
                check(expected.Count == 0, "Every preview control is present in gameplay");
            }
        } finally { slider.SetValue(null, previous); }

        var actions = new[] { MobileControlAction.Jump, MobileControlAction.Heal, MobileControlAction.Mount, MobileControlAction.Buff };
        var wheel = new MobileControlButton(MobileControlAction.RadialMenu, "", new(300, 270), 44, radialActions: actions);
        for (int slot = 0; slot < 4; slot++) {
            var icon = RadialLayout.Position(wheel, slot);
            var gesture = new MobileRadialControl();
            gesture.Begin(wheel, new(1, wheel.Center, TouchPhase.Pressed));
            var action = gesture.Update(new(1, icon, TouchPhase.Released), out int released);
            check(released == slot && action == actions[slot] && RadialLayout.EditorTarget(wheel, slot).Contains((int)icon.X, (int)icon.Y),
                $"Editor and gameplay agree on radial slot {slot}");
        }
        check(RadialLayout.Select(wheel, Vector2.Zero) == -1, "Returning to the center cancels the wheel");
    }
}
