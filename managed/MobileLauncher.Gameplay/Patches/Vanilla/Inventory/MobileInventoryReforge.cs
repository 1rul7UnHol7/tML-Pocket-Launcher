using System;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.Audio;
using Terraria.GameInput;
using Terraria.ID;
using Terraria.ModLoader;
using Terraria.UI;

namespace MobileJoystick;

public partial class MobileInventorySystem
{
	private readonly Item[] reforgeSlot = { new Item() };
	private Type reforgeStateType, reforgePanelType;
	private UserInterface reforgeInterface;
	private UIElement externalReforgePanel;

	internal void RegisterReforgePanel(Type state, Type panel)
	{
		reforgeStateType = state;
		reforgePanelType = panel;
		reforgeInterface = null;
		externalReforgePanel = null;
	}

	private bool ExternalReforgeVisible => externalReforgePanel?.Parent is UIState state
		&& ReferenceEquals(reforgeInterface?.CurrentState, state);

	internal bool ReforgePageOpen => Main.InReforgeMenu || FargoReforgeVisible || MobileExternalUiSystem.HeroPrefixVisible;

	// Move the actual panel before native event dispatch. The mod still owns
	// its item, prefix list, prices, and all mouse events.
	internal void PlaceReforgePanel(UserInterface ui, float scale)
	{
		if (ui.CurrentState?.GetType() != reforgeStateType || reforgePanelType == null) return;
		if (!ExternalReforgeVisible || reforgeInterface != ui) {
			foreach (var child in ui.CurrentState.Children) {
				if (child.GetType() != reforgePanelType) continue;
				reforgeInterface = ui;
				externalReforgePanel = child;
				break;
			}
		}
		if (!ExternalReforgeVisible || reforgeInterface != ui) return;
		var panel = externalReforgePanel;
		var inventory = new MobileInventoryLayout(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight);
		var size = panel.GetOuterDimensions();
		var position = inventory.ReforgeWindowPosition(new Vector2(size.Width, size.Height), scale);
		if (panel.Left.Pixels == position.X && panel.Top.Pixels == position.Y) return;
		panel.Left.Set(position.X, 0);
		panel.Top.Set(position.Y, 0);
		panel.Recalculate();
	}

	private void CloseReforge()
	{
		Main.InReforgeMenu = false;
		reforgeInterface = null;
		externalReforgePanel = null;
		Main.LocalPlayer.dropItemCheck();
		reforgeSlot[0] = Main.reforgeItem;
		CancelInventoryGesture();
		Recipe.FindRecipes();
	}

	private bool DrawReforge()
	{
		InventoryButtonSurface(layout.ReforgeClose, "Tool", Color.White);
		if (!DrawElement(layout.ReforgeClose, Color.White, "Tool")) Text("×", layout.ReforgeClose, 1.55f);
		if (Click(layout.ReforgeClose)) {
			Main.LocalPlayer.SetTalkNPC(-1);
			CloseReforge();
			return false;
		}
		if (ExternalReforgeVisible) return false;

		panelTextScale = layout.PanelPlacement(MobileInterfaceRegion.Reforge).Scale;
		try { DrawReforgePanel(); }
		finally { panelTextScale = 1f; }
		return true;
	}

	private void DrawReforgePanel()
	{
		Rectangle panel = layout.ReforgePanel;
		int edge = Math.Max(1, (int)MathF.Round(layout.Scale * panelTextScale * 2));
		if (Hover(panel)) Main.LocalPlayer.mouseInterface = true;
		InfoFrame(panel, new Color(86, 106, 172), new Color(48, 62, 112) * .96f, edge);
		reforgeSlot[0] = Main.reforgeItem;
		Slot(reforgeSlot, ItemSlot.Context.PrefixItem, 0, layout.ReforgeSlot);
		Item item = reforgeSlot[0];
		if (!editorRendering) Main.reforgeItem = item;
		Player player = Main.LocalPlayer;
		int price = item.IsAir ? 0 : ReforgePrice(player, item);
		bool affordable = !item.IsAir && player.CanAfford(price);
		Rectangle name = layout.WithinRight(MobileInterfaceRegion.Reforge, 74, 22, 238, 36);
		Rectangle cost = layout.WithinRight(MobileInterfaceRegion.Reforge, 74, 58, 238, 34);
		Text(item.IsAir ? T("LayoutReforge") : item.HoverName, name, 1.05f);
		if (item.IsAir) Text(Lang.inter[20].Value, cost, .86f, new Color(190, 221, 255));
		else Text(Lang.inter[46].Value + " " + CoinPrice(Math.Max(1, price)), cost, .92f,
			affordable ? new Color(255, 222, 131) : new Color(255, 151, 138));

		Rectangle savings = layout.WithinRight(MobileInterfaceRegion.Reforge, 74, 104, 318, 40);
		InfoPlate(savings, new Color(30, 43, 83), edge * 2);
		long balance = ShopSavings(player);
		Text(Lang.inter[66].Value + " " + (balance == 0 ? "0 " + Lang.inter[18].Value : CoinPrice(balance)),
			savings, .85f, new Color(190, 221, 255));

		Rectangle action = layout.ReforgeAction;
		Color tint = affordable ? Color.White : new Color(167, 181, 206);
		bool pressed = affordable && pointerDown && Hover(action);
		InfoFrame(action, affordable ? new Color(130, 224, 218) : new Color(83, 106, 146),
			affordable ? pressed ? new Color(31, 95, 109) : new Color(41, 131, 137) : new Color(54, 72, 106), edge);
		if (!DrawElement(layout.ReforgeAction, tint, "Tool")) {
			MobileJoystickSystem.DrawItemIcon(Main.spriteBatch, ContentSamples.ItemsByType[ItemID.WoodenHammer],
				new Vector2(action.Left + action.Height * .62f, action.Center.Y), action.Height * .62f, tint);
			Rectangle label = action;
			label.Inflate(-action.Height, 0);
			Text(Lang.inter[19].Value, label, 1.1f, tint);
		}
		if (!affordable || !Click(action) || !ItemLoader.CanReforge(item) || !player.BuyItem(price)) return;
		ItemLoader.PreReforge(item);
		item.ResetPrefix();
		item.Prefix(-2);
		item.Center = player.Center;
		ItemLoader.PostReforge(item);
		PopupText.NewText(PopupTextContext.ItemReforge, item, item.stack, noStack: true);
		SoundEngine.PlaySound(SoundID.Item37);
	}

	private static int ReforgePrice(Player player, Item item)
	{
		int price = item.value * item.stack;
		bool discount = true;
		if (ItemLoader.ReforgePrice(item, ref price, ref discount)) {
			if (discount && player.discountAvailable) price = (int)(price * .8);
			price = (int)(price * player.currentShoppingSettings.PriceAdjustment) / 3;
		}
		return price;
	}
}
