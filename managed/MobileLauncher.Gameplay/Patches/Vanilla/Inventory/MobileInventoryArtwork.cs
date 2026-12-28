using System;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.ModLoader;
using Terraria.UI;

namespace MobileJoystick;

public partial class MobileInventorySystem
{
	internal static void DrawTextureSample(SpriteBatch batch, string key, Rectangle bounds)
		=> Instance.DrawGlyph(batch, key, bounds, Color.White, .76f);

	private static MobileInterfaceLayoutProfile TextureProfile =>
		(Main.ingameOptionsWindow ? MobileMenuSystem.InterfaceLayoutDraft : null) ?? MobileJoystickConfig.Instance?.InterfaceLayout;

	private static bool DrawMaterialOverride(SpriteBatch batch, string key, Rectangle bounds, Color tint, float fit = 1f)
		=> key != null && TextureProfile?.InventoryTextures?.TryGetValue(key, out var png) == true
			&& CustomControlTextures.Draw(batch, png, bounds.Center.ToVector2(), bounds.Size() * fit, tint, stretch: fit == 1f);

	private void InventoryGlyph(string name, Rectangle bounds, Color color, float fraction = .82f)
		=> DrawGlyph(Main.spriteBatch, name, bounds, color, fraction);

	private void DrawGlyph(SpriteBatch batch, string key, Rectangle bounds, Color tint, float fit)
	{
		bool hidden = key == "VisibilityOff";
		if (DrawMaterialOverride(batch, key, bounds, tint, fit)) {
			if (hidden) DrawVisibilitySlash(batch, bounds, tint, fit);
			return;
		}
		// The built-in hidden-eye glyph includes its own diagonal stroke.
		bool needsSlash = hidden && UiTextureAssets.UseMobileTextures;
		if (needsSlash) key = "VisibilityOn";
		// Older imports cropped a necklace for every accessory and a ring for the pet.
		// Read the actual 34px cell from the complete imported sheet when available.
		if (UiTextureAssets.UseMobileTextures && PeLayoutMetrics.EquipmentFrame(key) is { } frame
			&& OriginalTexture("EquipmentGlyphs") is { Width: 102, Height: 238 } sheet) {
			batch.Draw(sheet, bounds.Center.ToVector2(), frame, tint, 0f, frame.Size() * .5f,
				Math.Min(bounds.Width, bounds.Height) * fit / frame.Width, SpriteEffects.None, 0f);
			return;
		}
		Texture2D icon = key == "Defense" ? NativeDefenseShield : OriginalTexture(key);
		if (icon == null) return;
		if (key == "Defense" && UiTextureAssets.UseMobileTextures && icon.Width == 38 && icon.Height == 48) {
			// Legacy imports cut the last six columns off the right rim. Rebuild
			// just that rim from the left edge, keeping the original highlight.
			int side = Math.Max(1, (int)MathF.Round(Math.Min(bounds.Width, bounds.Height) * fit));
			int x = bounds.Center.X - side / 2, y = bounds.Center.Y - side / 2;
			int body = (int)MathF.Round(side * (32f / 38f));
			batch.Draw(icon, new Rectangle(x, y, body, side), new Rectangle(6, 6, 32, 38), tint);
			if (side > body) batch.Draw(icon, new Rectangle(x + body, y, side - body, side), new Rectangle(6, 6, 6, 38),
				tint, 0f, Vector2.Zero, SpriteEffects.FlipHorizontally, 0f);
			return;
		}
		float scale = Math.Min(bounds.Width, bounds.Height) * fit / Math.Max(icon.Width, icon.Height);
		batch.Draw(icon, bounds.Center.ToVector2(), null, tint, 0f, icon.Size() * .5f, scale, SpriteEffects.None, 0f);
		if (needsSlash) DrawVisibilitySlash(batch, bounds, tint, fit);
	}

	private static void DrawVisibilitySlash(SpriteBatch batch, Rectangle bounds, Color tint, float fit)
	{
		float size = Math.Min(bounds.Width, bounds.Height) * fit;
		float thickness = Math.Max(1f, size * .095f);
		Vector2 center = bounds.Center.ToVector2();
		Texture2D pixel = TextureAssets.MagicPixel.Value;
		Rectangle source = new(0, 0, 1, 1);
		Vector2 origin = new(.5f, .5f);
		batch.Draw(pixel, center, source, new Color(66, 16, 23) * (tint.A / 255f), -MathHelper.PiOver4,
			origin, new Vector2(size * .95f, thickness + 1f), SpriteEffects.None, 0f);
		batch.Draw(pixel, center, source, new Color(242, 53, 64) * (tint.A / 255f), -MathHelper.PiOver4,
			origin, new Vector2(size * .9f, thickness), SpriteEffects.None, 0f);
	}

	private void InventorySurface(Rectangle bounds, string material, Color color, Texture2D slotBackground = null)
	{
		RecordHitArea(bounds);
		DrawSurface(Main.spriteBatch, bounds, material, color, slotBackground);
	}

	private void DrawSurface(SpriteBatch batch, Rectangle bounds, string material, Color tint, Texture2D slotBackground)
	{
		if (DrawMaterialOverride(batch, material, bounds, tint)) return;
		Texture2D texture = slotBackground ?? OriginalTexture(material);
		if (texture != null) batch.Draw(texture, bounds, tint);
		else if (material == "ToolOutline") Border(bounds, tint);
		else batch.Draw(material is "SlotSelected" or "SlotFavoriteSelected" or "ToolSelected" or "TabSelected"
			? TextureAssets.InventoryBack14.Value : TextureAssets.InventoryBack.Value, bounds, tint);
	}

	private void InventoryFrame(Rectangle bounds, string material, Color color)
	{
		RecordHitArea(bounds);
		if (DrawMaterialOverride(Main.spriteBatch, material, bounds, color)) return;
		// Dim the stretched popup surfaces only. Individual slots and user PNGs keep their full colour.
		if (PcUiPalette.Active) {
			if (material == "Tool") color = color.MultiplyRGB(PcUiPalette.ToolPanelTint);
			else if (material == "Slot") color = color.MultiplyRGB(PcUiPalette.ItemDetailsTint);
		}
		MobileMenuFrame.Draw(Main.spriteBatch, OriginalTexture(material) ?? TextureAssets.InventoryBack.Value,
			bounds, color, layout.Scale, UiTextureAssets.UseMobileTextures ? 6 : 12);
	}

	private void InventoryButtonSurface(Rectangle bounds, string material, Color color, bool enabled = true)
	{
		InventorySurface(bounds, material, color);
		if (enabled && pointerDown && Hover(bounds)) InventorySurface(bounds, "ToolOutline", Color.White);
	}

	internal static void DrawMobileHotbarBackground(SpriteBatch batch, Rectangle bounds, bool selected, Item item)
	{
		string material = selected ? "SlotSelected" : item.IsAir ? "Slot" : "SlotOccupied";
		var background = ResourcePackUi.FromPack(selected ? TextureAssets.InventoryBack14 : TextureAssets.InventoryBack);
		bool pe = UiTextureAssets.UseMobileTextures;
		if (pe && material == "SlotOccupied" && TextureProfile?.InventoryTextures?.ContainsKey(material) != true)
			background ??= Instance.OriginalTexture("Slot");
		Instance.DrawSurface(batch, bounds, material, selected ? Color.White : Color.White * (pe ? .8f : .86f), background);
	}

	private bool DrawElement(InventoryElement element, Color tint, string material)
	{
		if (element.Id == null) return false;
		if (editorRendering) editorElements?.Add(new(element.Id, element.Bounds, material, element.Panel));
		else RecordHitArea(element.Bounds);
		return TextureProfile?.InventoryElementTextures?.TryGetValue(element.Id, out var png) == true
			&& CustomControlTextures.Draw(Main.spriteBatch, png, element.Bounds.Center.ToVector2(), element.Bounds.Size(), tint, stretch: true);
	}

	// Use the same native stack font, offsets and mod callbacks with the bag open or closed.
	internal static void DrawPeSlotItem(SpriteBatch batch, Item item, Rectangle bounds, Color tint)
	{
		float previous = Main.inventoryScale;
		try {
			SetSlotScale(bounds);
			MobileItemDrawing.DrawSlot(batch, ref item, ItemSlot.Context.ChatItem, bounds.TopLeft(), tint);
		}
		finally { Main.inventoryScale = previous; }
	}

	private void DrawPhoneSlot(Item item, int context, int index, InventoryElement element, bool locked = false, bool dragHighlight = false, bool dim = false, Texture2D selection = null)
	{
		Rectangle bounds = element;
		bool selected = dragHighlight || context == ItemSlot.Context.InventoryItem && index == selectedSlot && !dragging && !magicDragging && !ContainerSelectionValid && !HasSelectedMagicSlot
			|| context == ItemSlot.Context.ShopItem && index == selectedShopSlot;
		string material = SlotMaterial(item, context, selected);
		Color tint = locked ? Color.White * .22f : dim ? Color.White * .32f : selected ? Color.White : Color.White * (UiTextureAssets.UseMobileTextures ? .8f : .86f);
		if (!DrawElement(element, tint, material)) {
			var background = PackSlotBackground(context, index, material) ?? selection;
			if (selection != null && !locked && !dim) tint = Color.White;
			if (UiTextureAssets.UseMobileTextures && !selected && background == null && TextureProfile?.InventoryTextures?.ContainsKey(material) != true)
				background = material == "SlotOccupied" ? OriginalTexture("Slot") : PeSlotPalette.ForSlot(context, material);
			InventorySurface(bounds, material, tint, background);
		}
		if (!item.IsAir) {
			Color ink = locked ? Color.Gray : dim ? Color.White * .36f : Color.White;
			if (UiTextureAssets.UseMobileTextures) {
				DrawPeSlotItem(Main.spriteBatch, item, bounds, ink);
				return;
			}
			SetSlotScale(bounds);
			Main.inventoryScale *= .9f;
			// ChatItem runs native item/stack drawing and mod callbacks without
			// drawing a desktop background over the original phone frame.
			MobileItemDrawing.DrawSlot(Main.spriteBatch, ref item, ItemSlot.Context.ChatItem, bounds.TopLeft() + bounds.Size() * .05f, ink);
			return;
		}
		string placeholder = SlotPlaceholder(context, index);
		float fit = UiTextureAssets.UseMobileTextures ? placeholder switch {
			"EmptyCoin" => .32f, "EmptyAmmo" => .58f, "EmptyAccessory" => .6f, _ => .68f
		} : .68f;
		if (placeholder != null) InventoryGlyph(placeholder, bounds, Color.White * (locked || dim ? .12f : .3f), fit);
	}

	// The same mobile material can represent several different ItemSlot backgrounds.
	private static Texture2D PackSlotBackground(int context, int index, string material)
	{
		if (material == "SlotFavoriteSelected")
			return ResourcePackUi.FromPack(TextureAssets.InventoryBack17) ?? ResourcePackUi.FromPack(TextureAssets.InventoryBack14);
		if (material == "SlotSelected") return ResourcePackUi.FromPack(TextureAssets.InventoryBack14);
		if (context == ItemSlot.Context.InventoryItem) {
			if (material == "SlotFavorite") return ResourcePackUi.FromPack(TextureAssets.InventoryBack10);
			if (material == "SlotNew") return ResourcePackUi.FromPack(TextureAssets.InventoryBack15);
			if (index < 10 && ResourcePackUi.FromPack(TextureAssets.InventoryBack9) is { } hotbar) return hotbar;
		}
		return ResourcePackUi.FromPack(context switch {
			ItemSlot.Context.InventoryItem or ItemSlot.Context.InventoryCoin or ItemSlot.Context.InventoryAmmo => TextureAssets.InventoryBack,
			ItemSlot.Context.ChestItem => TextureAssets.InventoryBack5,
			ItemSlot.Context.BankItem or ItemSlot.Context.VoidItem => TextureAssets.InventoryBack2,
			ItemSlot.Context.TrashItem => TextureAssets.InventoryBack7,
			ItemSlot.Context.ShopItem => TextureAssets.InventoryBack6,
			ItemSlot.Context.EquipArmor or ItemSlot.Context.EquipAccessory or ItemSlot.Context.EquipArmorVanity
				or ItemSlot.Context.EquipAccessoryVanity or ItemSlot.Context.EquipDye => TextureAssets.InventoryBack13,
			ItemSlot.Context.EquipGrapple or ItemSlot.Context.EquipMount or ItemSlot.Context.EquipMinecart
				or ItemSlot.Context.EquipPet or ItemSlot.Context.EquipLight => TextureAssets.InventoryBack3,
			ItemSlot.Context.DisplayDollArmor or ItemSlot.Context.DisplayDollAccessory or ItemSlot.Context.HatRackHat => TextureAssets.InventoryBack8,
			ItemSlot.Context.DisplayDollDye or ItemSlot.Context.HatRackDye or ItemSlot.Context.EquipMiscDye => TextureAssets.InventoryBack12,
			_ => null
		});
	}

	private string SlotMaterial(Item item, int context, bool selected)
		=> selected ? context == ItemSlot.Context.ShopItem ? "SlotShop" : item.favorited ? "SlotFavoriteSelected" : "SlotSelected" : context switch {
			ItemSlot.Context.InventoryItem when item.favorited => "SlotFavorite",
			ItemSlot.Context.InventoryItem when item.newAndShiny && ItemSlot.Options.HighlightNewItems => "SlotNew",
			ItemSlot.Context.InventoryItem when !item.IsAir => "SlotOccupied",
			8 or 10 => LoadoutMaterial(Main.LocalPlayer.CurrentLoadoutIndex),
			16 or 17 or 18 or 19 or 20 => "SlotGreen",
			9 or 11 or 12 or 33 => "SlotTeal",
			3 or 4 or 32 => UiTextureAssets.UseMobileTextures ? "SlotPink" : "SlotPurple",
			ItemSlot.Context.ShopItem => "SlotShop",
			6 => "Tool",
			_ => "Slot"
		};

	private static string SlotPlaceholder(int context, int index)
		=> context switch {
			1 => "EmptyCoin", 2 => "EmptyAmmo",
			8 or ItemSlot.Context.DisplayDollArmor => index switch { 0 => "EmptyHead", 1 => "EmptyBody", _ => "EmptyLegs" },
			ItemSlot.Context.HatRackHat => "EmptyHead",
			ItemSlot.Context.DisplayDollAccessory => "EmptyAccessory",
			ItemSlot.Context.HatRackDye or ItemSlot.Context.DisplayDollDye => "EmptyDye",
			9 => index switch { 10 => "EmptyVanityHead", 11 => "EmptyVanityBody", _ => "EmptyVanityLegs" },
			10 => "EmptyAccessory", 11 => "EmptyVanityAccessory",
			12 or 33 => "EmptyDye", 16 => "EmptyGrapple", 17 => "EmptyMount",
			18 => "EmptyMinecart", 19 => "EmptyPet", 20 => "EmptyLightPet",
			6 => "Trash", _ => null
		};

	private bool NavigationButton(InventoryElement bounds, string glyph, string hint, bool active, Item itemIcon = null, bool allowDuringItemUse = false)
	{
		var face = active ? "TabSelected" : "Slot";
		bool pe = UiTextureAssets.UseMobileTextures && TextureProfile?.InventoryTextures?.ContainsKey(face) != true;
		if (pe) DrawPeTab(bounds, glyph, active);
		else InventoryButtonSurface(bounds, face, Color.White * .9f);
		if (!DrawElement(bounds, Color.White, glyph)) {
			if (itemIcon != null) MobileJoystickSystem.DrawButtonItemIcon(Main.spriteBatch, itemIcon, bounds.Bounds.Center.ToVector2(),
				Math.Min(bounds.Bounds.Width, bounds.Bounds.Height) * (pe ? .58f : .72f), Color.White);
			else if (pe && glyph == "Pvp" && TextureProfile?.InventoryTextures?.ContainsKey(glyph) != true
				&& UiTextureAssets.HasAsset("MobileMenu/PauseInvite") && UiTextureAssets.Request("MobileMenu/PauseInvite").Value is { Width: 32, Height: 32 } invite) {
				// The invite sprite also contains the profile shared by the two-player tab.
				var head = new Rectangle(0, 11, 18, 21);
				Main.spriteBatch.Draw(invite, ActionInset(bounds, 23, 21, 28, 28), head, Color.White * .94f);
				Main.spriteBatch.Draw(invite, ActionInset(bounds, 9, 15, 28, 28), head, Color.White);
			}
			else InventoryGlyph(glyph, bounds, Color.White, pe ? glyph switch {
				"Bag" => .65f, "House" => .6f, "Craft" => .93f, _ => .72f
			} : .72f);
			if (pe && active && glyph is ("Craft" or "Equipment")) {
				int dot = Math.Max(1, bounds.Bounds.Width / 20);
				for (int x = 0; x < (glyph == "Craft" && !craftingExpanded ? 1 : 3); x++)
					for (int y = 0; y < 3; y++)
						Main.spriteBatch.Draw(TextureAssets.MagicPixel.Value, new Rectangle(bounds.Bounds.Right - (3 + x * 2) * dot,
							bounds.Bounds.Bottom - (3 + y * 2) * dot, dot, dot), Color.White);
			}
		}
		Tooltip(bounds, hint);
		return Click(bounds, allowDuringItemUse);
	}

	private void DrawPeTab(Rectangle bounds, string glyph, bool active)
	{
		RecordHitArea(bounds);
		Color face = glyph switch {
			"Chest" => new Color(189, 93, 93),
			"Craft" or "Equipment" when rightPage == 2 => new Color(189, 93, 93),
			"Craft" or "Equipment" when rightPage == 0 => new Color(114, 94, 211),
			"Craft" or "Equipment" => new Color(106, 165, 72),
			_ => new Color(92, 103, 205)
		};
		int rim = Math.Max(1, bounds.Width / 20);
		var pixel = TextureAssets.MagicPixel.Value;
		Main.spriteBatch.Draw(pixel, bounds, face.MultiplyRGB(new Color(49, 49, 49)) * .88f);
		bounds.Inflate(-rim, -rim);
		Main.spriteBatch.Draw(pixel, bounds, active ? face : face.MultiplyRGB(new Color(119, 119, 119)) * .88f);
		if (active || pointerDown && Hover(bounds)) {
			Main.spriteBatch.Draw(pixel, new Rectangle(bounds.X, bounds.Y, bounds.Width, rim), Color.White * .2f);
			Main.spriteBatch.Draw(pixel, new Rectangle(bounds.X, bounds.Y + rim, rim, bounds.Height - rim), Color.White * .16f);
		}
	}

	private void DrawCraftCategoryGlyph(int category, Rectangle bounds, Color color)
		=> InventoryGlyph("Category" + category, bounds, color, .76f);

	// Terraria.Main.DrawDefenseCounter uses Extra_58 and the MouseText font.
	private Texture2D NativeDefenseShield => UiTextureAssets.Source != UiTextureSource.Pc
		? OriginalTexture("Defense") : ResourcePackUi.FromPack(TextureAssets.Extra[58]) ?? OriginalTexture("Defense");

	private void DrawLoadoutButton()
	{
		Player player = Main.LocalPlayer;
		var bounds = layout.LoadoutButton;
		InventoryButtonSurface(bounds, LoadoutMaterial(player.CurrentLoadoutIndex), Color.White * .86f);
		if (!DrawElement(bounds, Color.White, "Loadout")) DrawLoadoutIcon(bounds, player.CurrentLoadoutIndex);
		Tooltip(bounds, T("SwitchEquipmentLoadout") + " " + (player.CurrentLoadoutIndex + 1));
		if (Click(bounds)) {
			CancelInventoryGesture();
			loadoutOpen = true;
		}
		var defense = layout.Defense;
		if (!DrawElement(defense, Color.White, "Defense")) InventoryGlyph("Defense", defense, Color.White, 1f);
		// Centre the visible digits in the upper body, excluding the shield tip.
		int side = Math.Min(defense.Bounds.Width, defense.Bounds.Height);
		var center = defense.Bounds.Center;
		int half = Math.Max(1, (int)MathF.Round(side * .37f));
		var label = new Rectangle(center.X - half, center.Y - half - (int)MathF.Round(side * .045f), half * 2, half * 2);
		Text(player.statDefense.ToString(), label, side / Math.Max(.01f, (UiTextureAssets.UseMobileTextures ? 36f : 44f) * layout.Scale * panelTextScale));
	}
}
