using System.Reflection;
using Microsoft.Xna.Framework;
using MobileJoystick;
using Terraria;
using Terraria.GameInput;
using Terraria.ID;
using Terraria.UI;
using Game = Terraria.Main;

namespace Fargowiltas.Common.Systems
{
    sealed class AutoReforgeUI : UIState
    {
        public UIElement BackPanel;
        public ReforgeItemSlot ItemSlotPanel;

        public void Open()
        {
            RemoveAllChildren();
            BackPanel = new UIElement();
            BackPanel.Left.Set(0, .1f);
            BackPanel.Top.Set(0, .5f);
            BackPanel.Width.Set(0, .2f * Game.UIScale);
            BackPanel.Height.Set(0, .2f * Game.UIScale);
            Append(BackPanel);
            ItemSlotPanel = new ReforgeItemSlot();
            ItemSlotPanel.Left.Set(6, .1f);
            ItemSlotPanel.Top.Set(6, .5f);
            ItemSlotPanel.Width.Set(52, 0);
            ItemSlotPanel.Height.Set(52, 0);
            Append(ItemSlotPanel);
        }
    }

    sealed class ReforgeItemSlot : UIElement
    {
        public int Presses;
        public Item Item = new();
        public void HandleItem()
        {
            if (!ContainsPoint(Game.MouseScreen) || !Game.mouseLeft || !Game.mouseLeftRelease) return;
            Presses++;
            if (Game.mouseItem.accessory) (Item, Game.mouseItem) = (Game.mouseItem, Item);
        }
    }
}

static class FargoReforgeChecks
{
    internal static void Run(MobileInventorySystem bag, Player player, Action<Vector2, Action> drop,
        Func<UIState, UserInterface> attach, Action<bool, string> check)
    {
        var state = new Fargowiltas.Common.Systems.AutoReforgeUI();
        var place = typeof(MobileInventorySystem).GetMethod("PlaceFargo", BindingFlags.Instance | BindingFlags.NonPublic)
            .CreateDelegate<Func<UserInterface, bool>>(bag);
        Game.InReforgeMenu = false;
        state.Open();
        var ui = attach(state);
        var original = state.ItemSlotPanel.GetDimensions().Center();
        check(!bag.BindFargoLayout(null, null) && !place(ui) && !bag.ReforgePageOpen, "absent Mutant leaves the inventory alone");
        check(bag.BindFargoLayout(null, state.GetType().Assembly) && place(ui) && bag.ReforgePageOpen && !Game.InReforgeMenu,
            "Mutant alone opens a reforge page without the vanilla flag");
        var panel = state.BackPanel.GetOuterDimensions();
        var point = state.ItemSlotPanel.GetDimensions().Center();
        var anchor = new MobileInventoryLayout(1600, 720).ReforgePanel;
        check(Math.Abs((panel.X + panel.Width) * Game.UIScale - anchor.Right) < 1 && panel.Y >= 70
            && panel.Y < original.Y && point == panel.Position() + new Vector2(32),
            "Mutant panel and sibling slot share the upper right anchor and reserve savings space");
        check(MobileExternalUiSystem.ReceiverAt(point)?.Element == state.ItemSlotPanel
            && MobileExternalUiSystem.ReceiverAt(original) == null, "Mutant moves the slot hit area");
        drop(point, state.ItemSlotPanel.HandleItem);
        check(state.ItemSlotPanel.Presses == 1 && state.ItemSlotPanel.Item.type == ItemID.GPS
            && player.inventory[0].IsAir && Game.mouseItem.IsAir, "Mutant receives one native item drop");
        player.inventory[0] = new Item { type = ItemID.Wood, netID = ItemID.Wood, stack = 12, maxStack = 999 };
        drop(point, state.ItemSlotPanel.HandleItem);
        check(state.ItemSlotPanel.Presses == 2 && state.ItemSlotPanel.Item.type == ItemID.GPS
            && player.inventory[0].stack == 12 && Game.mouseItem.IsAir, "Mutant rejection restores the source");
        player.inventory[0] = new Item { type = ItemID.Radar, netID = ItemID.Radar, stack = 1, maxStack = 1, accessory = true };
        drop(point, state.ItemSlotPanel.HandleItem);
        check(state.ItemSlotPanel.Presses == 3 && state.ItemSlotPanel.Item.type == ItemID.Radar
            && player.inventory[0].type == ItemID.GPS && Game.mouseItem.IsAir, "Mutant returns the displaced item");
        ui.SetState(null);
        check(!bag.ReforgePageOpen, "closing Mutant releases the right page");
        state.Open();
        ui = attach(state);
        check(place(ui) && place(ui) && state.ItemSlotPanel.GetDimensions().Center() == point,
            "Mutant rebuilds its sibling slot on reopen without drift");
        var previous = (Game.screenWidth, Game.screenHeight);
        var wanted = typeof(Game).GetField("_uiScaleWanted", BindingFlags.Static | BindingFlags.NonPublic);
        float preference = Game.UIScaleWanted;
        try {
            foreach (var (width, height) in new[] { (854, 384), (1280, 720), (2400, 1080), (1024, 768) })
            foreach (float slider in new[] { .5f, .9f, 1f })
            {
                Game.screenWidth = width;
                Game.screenHeight = height;
                PlayerInput.CacheOriginalScreenDimensions();
                wanted.SetValue(null, slider);
                float scale = Math.Min(width / 900f, height / 600f) * slider;
                using var viewport = new MobileUiScale.ViewportScope(scale, setInput: false);
                ui.Recalculate();
                state.Open();
                bool placed = place(ui);
                var layout = new MobileInventoryLayout(width, height);
                var bounds = state.BackPanel.GetOuterDimensions();
                var center = state.ItemSlotPanel.GetDimensions().Center();
                check(placed && bag.ReforgePageOpen && bounds.X * scale > layout.Inventory(9).Bounds.Right
                    && Math.Abs((bounds.X + bounds.Width) * scale - layout.ReforgePanel.Right) < 1
                    && Math.Abs((bounds.Y - 70) * scale - layout.ReforgePanel.Top) < 1
                    && (bounds.Y + bounds.Height) * scale <= height && bounds.Height >= 58 && bounds.Width >= 58
                    && Vector2.Distance(center, bounds.Position() + new Vector2(32)) < .01f
                    && ui.CurrentState.GetElementAt(center) == state.ItemSlotPanel,
                    $"Mutant panel and slot on first frame {width}x{height} at {slider}");
            }
        } finally {
            wanted.SetValue(null, preference);
            (Game.screenWidth, Game.screenHeight) = previous;
            PlayerInput.CacheOriginalScreenDimensions();
            ui.Recalculate();
        }
        bag.UnloadFargoInventory();
        check(!bag.ReforgePageOpen && !place(ui) && state.ItemSlotPanel.GetDimensions().Center() == original,
            "Mutant unload restores the native anchor and releases the slot");
        ui.SetState(null);
    }
}
