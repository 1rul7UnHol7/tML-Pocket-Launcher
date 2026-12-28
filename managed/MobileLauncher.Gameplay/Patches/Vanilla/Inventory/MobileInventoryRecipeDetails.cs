using System;
using System.Linq;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input;
using Terraria;
using Terraria.GameContent;
using Terraria.GameInput;
using Terraria.ID;
using Terraria.ModLoader;
using Terraria.UI;
using Terraria.UI.Chat;

namespace MobileJoystick;

public partial class MobileInventorySystem
{
	private bool recipeDetailsOpen, recipeDetailsDragging;
	private bool expandedTooltip, detailTap;
	private Vector2 detailPress;
	private InventoryGestureSlot? itemDetailsSource;
	private Item itemDetailsItem;
	private Rectangle recipeDetailsAnchor, recipeDetailsBounds;
	private float recipeDetailsScroll, recipeDetailsLastY, recipeDetailsMaxScroll;
	private ulong recipeDetailsExpires;
	private static readonly KeyboardState ShiftOnlyKeyState = new(Keys.LeftShift);
	private readonly List<TooltipLine> recipeDetailLines = new();
	private readonly List<Vector2> recipeDetailSizes = new();
	private readonly List<DrawableTooltipLine> recipeDetailDrawables = new();
	private readonly List<Item> recipeDetailMaterials = new();
	private readonly Item emptyHoverItem = new();
	private readonly RasterizerState recipeDetailsClip = new() { ScissorTestEnable = true, CullMode = CullMode.None };
	private bool recipeDetailCacheValid, detailHudButtonHeld;
	// Player stats and mod hooks can change tooltip lines without changing the item key.
	private const ulong DetailRefreshTicks = 15; // 250 ms at 60 UI ticks per second.
	private ulong cachedDetailTick;
	private bool cachedDetailIsItem, cachedDetailExpanded, cachedDetailGuideSession, cachedDetailGuideQuery, cachedDetailStaticName;
	private int cachedDetailRecipe = -1, cachedDetailType, cachedDetailStack, cachedDetailPrefix;
	private bool cachedDetailFavorited;
	private string cachedDetailSetBonus;
	private float cachedDetailScale, cachedDetailTextScale;
	private ReLogic.Graphics.DynamicSpriteFont cachedDetailFont;
	private Rectangle cachedDetailAnchor, cachedDetailContainerGrid;
	private float cachedDetailDesiredWidth, cachedDetailContentHeight;
	private int cachedDetailMaterialsPerRow;
	private Item cachedDetailItem;

	internal static KeyboardState WithLeftShift(KeyboardState previous)
	{
		if (previous == default) return ShiftOnlyKeyState;
		if (previous.IsKeyDown(Keys.LeftShift)) return previous;
		Keys[] pressed = previous.GetPressedKeys();
		var combined = new Keys[pressed.Length + 1];
		Array.Copy(pressed, combined, pressed.Length);
		combined[pressed.Length] = Keys.LeftShift;
		return new KeyboardState(combined);
	}

	private void CloseRecipeDetails()
	{
		itemDetailsSource = null;
		itemDetailsItem = null;
		cachedDetailItem = null;
		detailHudButtonHeld = false;
		recipeDetailCacheValid = false;
		recipeDetailsOpen = recipeDetailsDragging = false;
		recipeDetailsScroll = recipeDetailsMaxScroll = 0;
		recipeDetailLines.Clear();
		recipeDetailSizes.Clear();
		recipeDetailDrawables.Clear();
		recipeDetailMaterials.Clear();
	}

	private void OpenRecipeDetails(Rectangle anchor)
	{
		itemDetailsSource = null;
		itemDetailsItem = null;
		cachedDetailItem = null;
		detailHudButtonHeld = false;
		recipeDetailCacheValid = false;
		recipeDetailsOpen = true;
		drawnDetailBounds = Rectangle.Empty;
		expandedTooltip = true;
		detailTap = false;
		recipeDetailsAnchor = anchor;
		recipeDetailsScroll = 0;
		recipeDetailsDragging = false;
		recipeDetailsExpires = InventoryUiTick + 300;
	}

	// Detail bounds truncate to whole pixels. Ignore the matching fractional tail.
	private static float DetailOverflow(float contentHeight, int panelHeight) => Math.Max(0, (int)contentHeight - panelHeight);

	private void YieldItemDetailsToSlot()
	{
		// Use the last drawn cells, before the next frame clears them. Keep scrolling
		// and expandable mod tooltips interactive, even when they cover a slot.
		if (!recipeDetailsOpen || itemDetailsSource is not { } source || source.Item.ModItem != null
			|| recipeDetailsDragging || recipeDetailsMaxScroll > 0 || !recipeDetailsBounds.Contains(pointer.ToPoint())
			|| MobileShop || Main.InReforgeMenu || display.Owner != null || ModLoader.Mods is { Length: > 1 }) return;
		foreach (var slot in gestureSlots) {
			if (!slot.Bounds.Contains(pointer.ToPoint()) || slot.Locked) continue;
			CloseRecipeDetails();
			return;
		}
	}

	private void ReadItemDetailsPointer()
	{
		// Item details are handled before the crafting draw. Use the recipe page
		// already on screen to decide whether to leave this press for crafting.
		if (rightPage == 0 && display.Owner == null && !MobileShop && !Main.InReforgeMenu
			&& !guideSession && MobileInventoryNative.CanCraft)
		{
			if (pointerPressed && !used && !craftingCategoryOpen && layout.CraftAction.Contains(pointer.ToPoint())) {
				CloseRecipeDetails();
				return;
			}
			YieldDetailsToCraftRecipe();
		}
		ReadRecipeDetailsPointer();
	}

	private void ReadRecipeDetailsPointer()
	{
		if (!recipeDetailsOpen) return;
		if (recipeDetailsDragging || Hover(recipeDetailsBounds) || pointerDown && Hover(recipeDetailsAnchor))
			recipeDetailsExpires = InventoryUiTick + 300;
		if (InventoryUiTick >= recipeDetailsExpires) { CloseRecipeDetails(); return; }
		if (pointerPressed) {
			if (!itemDetailsSource.HasValue && (layout.CraftFilterButton.Contains(pointer.ToPoint())
				|| layout.CraftSearchButton.Contains(pointer.ToPoint())
				|| layout.CraftAction.Contains(pointer.ToPoint()))) { CloseRecipeDetails(); return; }
			if (!recipeDetailsBounds.Contains(pointer.ToPoint())) { CloseRecipeDetails(); return; }
			recipeDetailsDragging = true;
			detailTap = true;
			detailPress = pointer;
			recipeDetailsLastY = pointer.Y;
		}
		if (recipeDetailsDragging) {
			Vector2 current = pointerReleased ? pointerReleasePosition : pointer;
			if (Vector2.DistanceSquared(current, detailPress) > 64 * layout.Scale * layout.Scale) detailTap = false;
			if (detailTap && pointerReleased && !pointerCancelled && recipeDetailsBounds.Contains(current.ToPoint())) {
				expandedTooltip = !expandedTooltip;
				recipeDetailsScroll = 0;
			}
			else if (pointerDown || pointerReleased) recipeDetailsScroll += recipeDetailsLastY - current.Y;
			recipeDetailsExpires = InventoryUiTick + 300;
			recipeDetailsLastY = current.Y;
			used = true;
			if (!pointerDown) recipeDetailsDragging = false;
		}
		if (!Hover(recipeDetailsBounds)) return;
		Main.LocalPlayer.mouseInterface = true;
		PlayerInput.LockVanillaMouseScroll("MobileJoystick: Recipe details");
		if (inputVersion != recipeDetailsInputVersion && PlayerInput.ScrollWheelDelta != 0) {
			recipeDetailsScroll -= PlayerInput.ScrollWheelDelta / 120f * 36 * layout.Scale;
			recipeDetailsExpires = InventoryUiTick + 300;
		}
		recipeDetailsInputVersion = inputVersion;
	}
	private ulong recipeDetailsInputVersion;
	private void OpenItemDetails(InventoryGestureSlot source)
	{
		OpenRecipeDetails(source.Bounds);
		itemDetailsSource = source;
		itemDetailsItem = source.Item;
	}

	internal static void RouteItemDetailsInput()
	{
		var bag = Instance;
		bool hadHudButton = bag.detailHudButtonHeld;
		bag.detailHudButtonHeld = false;
		if (!Active || !Main.hasFocus || !bag.recipeDetailsOpen || bag.itemDetailsSource is not { } source || source.Item.IsAir
			|| !ReferenceEquals(source.Item, bag.itemDetailsItem) || bag.dragging || bag.pointerPressed) return;

		// Read the merged hardware and HUD samples after the virtual buttons are published.
		MouseState mouse = PlayerInput.MouseInfo, old = PlayerInput.MouseInfoOld;
		bool edge = mouse.MiddleButton != old.MiddleButton || mouse.RightButton != old.RightButton;
		bool wheel = PlayerInput.ScrollWheelDelta != 0;
		if (!wheel && !edge && mouse.MiddleButton == ButtonState.Released && mouse.RightButton == ButtonState.Released) return;
		if (SelectedItemRightHeld && (SelectedRightPointer is not { } right || !source.Bounds.Contains(right.ToPoint()))) return;
		bool hudButton = SelectedItemRightHeld || MobileJoystickInput.IsActionDown(MobileControlAction.MouseMiddle);
		bool hudWheel = wheel && (MobileJoystickInput.IsActionDown(MobileControlAction.PreviousHotbarSlot)
			|| MobileJoystickInput.IsActionDown(MobileControlAction.NextHotbarSlot));
		Point cursor = bag.pointer.ToPoint();
		bool targetSlot = hudButton || hadHudButton && edge;
		if (!targetSlot && !hudWheel && !source.Bounds.Contains(cursor) && !bag.recipeDetailsBounds.Contains(cursor)) return;

		bag.detailHudButtonHeld = hudButton;
		if (targetSlot && !SelectedItemRightHeld && !MobileWorldInteraction.UsesRightTrigger)
			MobileMouseButtons.PositionPointer(source.Bounds.Center.ToVector2());
		Main.HoverItem = source.Item;
		Main.hoverItemName = source.Item.HoverName;
		Main.LocalPlayer.mouseInterface = true;
		if (wheel) PlayerInput.LockVanillaMouseScroll("MobileJoystick: Item details");
		bag.recipeDetailsExpires = InventoryUiTick + 300;
		if (wheel || edge) bag.recipeDetailCacheValid = false;
	}

	internal static Item TouchRecipeItem()
	{
		if (!Active) return null;
		var bag = Instance;
		if (bag.itemDetailsSource is { } source && ReferenceEquals(source.Item, bag.itemDetailsItem))
			return source.Item;
		return bag.leftPage == 0 && (uint)bag.selectedSlot < 50 ? Main.LocalPlayer.inventory[bag.selectedSlot] : null;
	}

	private Rectangle ContainerDetailGrid(InventoryGestureSlot source)
	{
		// The touch rectangles include gutters. Bound the panel by the visible slot artwork.
		Rectangle grid = layout.Container(source.Index);
		foreach (var slot in gestureSlots) {
			if (ReferenceEquals(slot.Items, source.Items)) grid = Rectangle.Union(grid, layout.Container(slot.Index));
		}
		grid = Rectangle.Intersect(grid, layout.SafeViewport);
		// Individual controls can be moved into the grid in the layout editor.
		void AvoidAction(Rectangle action)
		{
			if (!grid.Intersects(action)) return;
			int above = Math.Max(0, action.Top - grid.Top);
			int below = Math.Max(0, grid.Bottom - action.Bottom);
			if (above >= below) grid.Height = above;
			else { grid.Y = action.Bottom; grid.Height = below; }
		}
		if (SplittingContainer) {
			AvoidAction(SplitPanel);
			AvoidAction(SplitTouchBounds);
			AvoidAction(SplitInput);
			AvoidAction(SplitOutput);
		}
		AvoidAction(layout.CraftAction);
		AvoidAction(layout.ContainerSplit);
		if (Main.LocalPlayer.chest >= 0 || Main.LocalPlayer.chest == -5) AvoidAction(layout.ContainerOption);
		foreach (var action in MobileInventoryLayout.ContainerActions) AvoidAction(layout.ContainerAction(action));
		return grid;
	}

	private Rectangle DetailsBounds(float width, float height, Rectangle containerGrid)
	{
		if (renderingHotbarDetails) return layout.HotbarDetails(recipeDetailsAnchor, hotbarDetailsGroup, width, height);
		if (!itemDetailsSource.HasValue) return layout.RecipeDetails(recipeDetailsAnchor, width, height);
		if (itemDetailsSource.Value.IsEquipment) return layout.EquipmentDetails(recipeDetailsAnchor, width, height);
		Rectangle panel = layout.ItemDetails(recipeDetailsAnchor, width, height);
		if (containerGrid.IsEmpty) return panel;

		// Use normal item detail dimensions, keeping the selected cell accessible on a second tap.
		int gap = Math.Max(1, (int)(6 * layout.Scale));
		int left = recipeDetailsAnchor.Left - gap - containerGrid.Left;
		int right = containerGrid.Right - recipeDetailsAnchor.Right - gap;
		panel.Width = Math.Min(panel.Width, Math.Clamp(Math.Max(left, right), 1, containerGrid.Width));
		panel.Height = Math.Min(panel.Height, containerGrid.Height);
		int x = left >= panel.Width || left >= right ? recipeDetailsAnchor.Left - gap - panel.Width : recipeDetailsAnchor.Right + gap;
		panel.X = Math.Clamp(x, containerGrid.Left, containerGrid.Right - panel.Width);
		panel.Y = Math.Clamp(recipeDetailsAnchor.Top, containerGrid.Top, containerGrid.Bottom - panel.Height);
		return panel;
	}

	private void BuildItemDetails(Item item)
	{
		KeyboardState previousKeys = Main.keyState;
		try {
			if (expandedTooltip) Main.keyState = WithLeftShift(previousKeys);
		int capacity = 30 + (item.ToolTip?.Lines ?? 0), count = 1, logo = -1, research = -1;
		string[] text = new string[capacity], names = new string[capacity];
		bool[] modifier = new bool[capacity], bad = new bool[capacity];
		Main.MouseText_DrawItemTooltip_GetLinesInfo(item, ref logo, ref research, item.knockBack,
			ref count, text, modifier, bad, names, out int prefixIndex);
		AppendShopPrice(item, ref count, text, names);
		recipeDetailLines.Clear();
		recipeDetailLines.AddRange(ItemLoader.ModifyTooltips(item, ref count, names, ref text, ref modifier, ref bad, ref logo, out _, prefixIndex));
		recipeDetailMaterials.Clear();
		}
		finally { Main.keyState = previousKeys; }
	}

	private Rectangle drawnDetailBounds;

	internal static Rectangle VisibleDetailBounds {
		get {
			var view = Main.playerInventory ? Instance : Instance.hotbarDetailsView;
			return view is { recipeDetailsOpen: true } && (Main.playerInventory ? Active : CanInspectHotbar)
				? view.drawnDetailBounds : Rectangle.Empty;
		}
	}

	private Rectangle DrawRecipeDetails()
	{
		bool itemDetails = itemDetailsSource.HasValue;
		if (!recipeDetailsOpen || (!itemDetails && selectedRecipe < 0) || craftingCategoryOpen || inventoryToolsOpen) return Rectangle.Empty;
		if (itemDetails && (itemDetailsSource.Value.Item.IsAir || !ReferenceEquals(itemDetailsSource.Value.Item, itemDetailsItem))) { CloseRecipeDetails(); return Rectangle.Empty; }
		Recipe recipe = itemDetails ? null : Main.recipe[selectedRecipe];
		Item sourceKeyItem = itemDetails ? itemDetailsSource.Value.Item : recipe.createItem;
		bool containerDetails = itemDetails && IsContainerSlot(itemDetailsSource.Value);
		Rectangle containerGrid = containerDetails ? ContainerDetailGrid(itemDetailsSource.Value) : Rectangle.Empty;
		if (containerDetails && (containerGrid.Width <= 0 || containerGrid.Height <= 0)) {
			recipeDetailsBounds = drawnDetailBounds = Rectangle.Empty;
			return Rectangle.Empty;
		}
		float scale = Main.UIScale;
		float padding = 8 * layout.Scale;
		float minLineHeight = 20 * layout.Scale;
		string setBonus = Main.LocalPlayer?.setBonus ?? string.Empty;
		var font = FontAssets.MouseText.Value;
		ulong now = InventoryUiTick;
		bool cacheHit = recipeDetailCacheValid
			&& now - cachedDetailTick < DetailRefreshTicks
			&& ReferenceEquals(cachedDetailFont, font)
			&& cachedDetailItem != null
			&& cachedDetailIsItem == itemDetails
			&& cachedDetailRecipe == (itemDetails ? -1 : selectedRecipe)
			&& cachedDetailType == sourceKeyItem.type
			&& cachedDetailStack == sourceKeyItem.stack
			&& cachedDetailPrefix == sourceKeyItem.prefix
			&& cachedDetailFavorited == sourceKeyItem.favorited
			&& cachedDetailExpanded == expandedTooltip
			&& cachedDetailGuideSession == guideSession
			&& cachedDetailGuideQuery == guideQuery
			&& cachedDetailScale == layout.Scale
			&& cachedDetailTextScale == scale
			&& cachedDetailAnchor == recipeDetailsAnchor && cachedDetailContainerGrid == containerGrid
			&& string.Equals(cachedDetailSetBonus, setBonus, StringComparison.Ordinal);

		if (!cacheHit) {
			// Terraria sets wornArmor, social, buy and tooltipContext on the hover clone.
			// Mod tooltips and vanilla's SetBonus line both depend on this slot context.
			if (itemDetailsSource is { } source)
				ItemSlot.MouseHover(source.Items, Math.Abs(source.Context), source.Index);
			else
				Main.HoverItem = recipe.createItem.Clone();
			cachedDetailItem = Main.HoverItem;
			BuildItemDetails(cachedDetailItem);
			cachedDetailStaticName = MobileCalamityUiSystem.UseStaticTooltipName(cachedDetailItem);
			if (recipe != null) foreach (Item required in recipe.requiredItem) {
				if (required.IsAir) continue;
				Item material = required.Clone();
				if (recipe.ProcessGroupsForText(required.type, out string name)) material.SetNameOverride(name);
				recipeDetailMaterials.Add(material);
			}
			if (recipe != null && guideSession && guideQuery) {
				var tooltipOwner = ModLoader.GetMod("ModLoader");
				foreach (int tile in recipe.requiredTile) {
					if (tile < 0) continue;
					string name = Lang.GetMapObjectName(Terraria.Map.MapHelper.TileToLookup(tile, 0));
					recipeDetailLines.Add(new TooltipLine(tooltipOwner, "GuideStation" + tile, MobileSettingsCatalog.Text("RequiredCraftingStation", name)));
				}
				foreach (Condition condition in recipe.Conditions)
					recipeDetailLines.Add(new TooltipLine(tooltipOwner, "GuideCondition", condition.Description.Value));
			}
			// GetStringSize applies its scale to line advances, but returns the final
			// glyph height in font units. Apply the batch's text scale once to both.
			float MeasureWidth(string text) => ChatManager.GetStringSize(font, text, Vector2.One).X * scale;
			float desiredWidth = 170 * layout.Scale;
			foreach (TooltipLine line in recipeDetailLines) {
				float lineWidth = containerDetails && line.Mod == "Terraria" && line.Name == "OneDropLogo"
					? TextureAssets.OneDropLogo.Value.Width * scale : MeasureWidth(line.Text);
				desiredWidth = Math.Max(desiredWidth, lineWidth + padding * 2);
			}
			desiredWidth = Math.Max(desiredWidth, Math.Min(8, recipeDetailMaterials.Count) * 36 * layout.Scale + padding * 2);
			Rectangle measurePanel = DetailsBounds(desiredWidth, 1, containerGrid);
			float contentWidth = Math.Max(1, measurePanel.Width - padding * 2), contentHeight = 0;
			recipeDetailSizes.Clear();
			foreach (TooltipLine line in recipeDetailLines) {
				line.Text = MobileTooltipText.Wrap(line.Text, contentWidth, MeasureWidth);
				Vector2 logical = ChatManager.GetStringSize(font, line.Text, Vector2.One);
				Vector2 size = new(logical.X * scale, MobileTooltipText.Height(line.Text, logical.Y, font.LineSpacing, scale));
				if (line.Mod == "Terraria" && line.Name == "OneDropLogo") size = TextureAssets.OneDropLogo.Value.Size() * scale;
				recipeDetailSizes.Add(size);
				contentHeight += Math.Max(size.Y, minLineHeight);
			}
			int materialsPerRow = Math.Max(1, (int)(contentWidth / (36 * layout.Scale)));
			int materialRows = (recipeDetailMaterials.Count + materialsPerRow - 1) / materialsPerRow;
			contentHeight += materialRows * 36 * layout.Scale;

			cachedDetailIsItem = itemDetails;
			cachedDetailRecipe = itemDetails ? -1 : selectedRecipe;
			cachedDetailType = sourceKeyItem.type;
			cachedDetailStack = sourceKeyItem.stack;
			cachedDetailPrefix = sourceKeyItem.prefix;
			cachedDetailFavorited = sourceKeyItem.favorited;
			cachedDetailExpanded = expandedTooltip;
			cachedDetailGuideSession = guideSession;
			cachedDetailGuideQuery = guideQuery;
			cachedDetailFont = font;
			cachedDetailScale = layout.Scale;
			cachedDetailTextScale = scale;
			cachedDetailAnchor = recipeDetailsAnchor;
			cachedDetailContainerGrid = containerGrid;
			cachedDetailSetBonus = setBonus;
			cachedDetailDesiredWidth = desiredWidth;
			cachedDetailContentHeight = contentHeight;
			cachedDetailMaterialsPerRow = materialsPerRow;
			cachedDetailTick = now;
			recipeDetailCacheValid = true;
		}

		Item item = cachedDetailItem;
		bool drawStaticItemName = cachedDetailStaticName;
		float opacity = now >= recipeDetailsExpires ? 0f : Math.Min(1f, (recipeDetailsExpires - now) / 60f);
		Main.HoverItem = item;
		Main.hoverItemName = item.HoverName;
		Main.rare = item.rare;
		float header = 0f;
		Rectangle panel = recipeDetailsBounds = DetailsBounds(cachedDetailDesiredWidth, cachedDetailContentHeight + padding * 2 + header, containerGrid);
		drawnDetailBounds = panel;
		bool equipment = itemDetailsSource is { IsEquipment: true };
		bool chestPanel = containerDetails && UiTextureAssets.UseMobileTextures;
		if (equipment || chestPanel) {
			RecordHitArea(panel);
			int edge = Math.Max(1, (int)MathF.Round(2 * layout.Scale));
			Color outline = chestPanel ? new Color(25, 8, 8) : PcUiPalette.Active ? PcUiPalette.Outline : new Color(8, 19, 18);
			Color surface = chestPanel ? new Color(67, 30, 30) : PcUiPalette.Active ? PcUiPalette.Panel : new Color(28, 58, 36);
			InfoPlate(panel, outline * (.78f * opacity), edge * 3);
			Rectangle fill = panel;
			fill.Inflate(-edge, -edge);
			InfoPlate(fill, surface * (.84f * opacity), edge * 2);
		}
		else InventoryFrame(panel, "Slot", (!UiTextureAssets.UseMobileTextures ? Color.White * .92f
			: new Color(72, 76, 106, 224)) * opacity);

		Rectangle oldClip = Main.instance.GraphicsDevice.ScissorRectangle;
		Main.spriteBatch.End();
		Rectangle textClip = Rectangle.Intersect(new Rectangle(panel.X, panel.Y + (int)header, panel.Width, Math.Max(1, panel.Height - (int)header)), Main.instance.GraphicsDevice.Viewport.Bounds);
		Main.instance.GraphicsDevice.ScissorRectangle = textClip;
		Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp,
			DepthStencilState.None, recipeDetailsClip, null, Main.UIScaleMatrix);
		KeyboardState tooltipPreviousKeys = Main.keyState;
		if (expandedTooltip) Main.keyState = WithLeftShift(tooltipPreviousKeys);
		try {
			// tML callbacks use logical UI coordinates. This also scales mods that draw
			// at Vector2.One or add fixed offsets for outlines, glyphs and particles.
			int originX = (int)MathF.Round(panel.X / scale), originY = (int)MathF.Round(panel.Y / scale);
			// Keep the measured text column in the mobile panel's clipping rectangle.
			// The hook still receives the logical panel origin and controls default drawing.
			int hookX = originX, hookY = originY;
			bool draw;
			legendHeight = 0;
			var previousView = MobileOverhaulLegendTooltip.View;
			try {
				MobileOverhaulLegendTooltip.View = this;
				using var itemDrawing = new MobileItemDrawing(Main.spriteBatch);
				draw = ItemLoader.PreDrawTooltip(item, recipeDetailLines.AsReadOnly(), ref hookX, ref hookY);
			} finally { MobileOverhaulLegendTooltip.View = previousView; }
			if (legendHeight == 0) {
				recipeDetailsMaxScroll = DetailOverflow(cachedDetailContentHeight + padding * 2 + header, panel.Height);
				recipeDetailsScroll = Math.Clamp(recipeDetailsScroll, 0, recipeDetailsMaxScroll);
			}
			float y = originY * scale + header + padding - recipeDetailsScroll;
			recipeDetailDrawables.Clear();
			for (int i = 0; i < recipeDetailLines.Count; i++) {
				TooltipLine tooltipLine = recipeDetailLines[i];
				int lineX = (equipment || chestPanel) && panel.Right <= recipeDetailsAnchor.Left
					? (int)MathF.Floor((panel.Right - padding - recipeDetailSizes[i].X) / scale)
					: originX + (int)MathF.Round(padding / scale);
				var drawable = new DrawableTooltipLine(tooltipLine, i, lineX,
					(int)MathF.Round(y / scale), RecipeDetailColor(tooltipLine, item));
				recipeDetailDrawables.Add(drawable);
				int offset = 0;
				bool useStaticName = drawStaticItemName && tooltipLine.Mod == "Terraria" && tooltipLine.Name == "ItemName";
				int defaultX = drawable.X;
				Vector2 defaultScale = drawable.BaseScale;
				bool drawLine;
				using (new MobileItemDrawing(Main.spriteBatch))
					drawLine = useStaticName || ItemLoader.PreDrawTooltipLine(item, drawable, ref offset);
				if (drawLine && draw && !drawable.OneDropLogo && drawable.Rotation == 0f && drawable.Origin == Vector2.Zero
					&& drawable.MaxWidth <= 0f && drawable.BaseScale.X > 0f
					&& (drawable.X != defaultX || drawable.BaseScale.X != defaultScale.X)) {
					// Wrapping happened before the hook. Compare the final text span and the scissor in pixels.
					float left = drawable.X * scale;
					float width = ChatManager.GetStringSize(drawable.Font, drawable.Text, drawable.BaseScale * scale).X;
					if (left < textClip.Left || left + width > textClip.Right) {
						float defaultLeft = defaultX * scale;
						float defaultWidth = ChatManager.GetStringSize(drawable.Font, drawable.Text, defaultScale * scale).X;
						if (defaultLeft >= textClip.Left && defaultLeft + defaultWidth <= textClip.Right) {
							drawable.X = defaultX;
							drawable.BaseScale = defaultScale;
						}
					}
				}
				if (drawLine && draw) {
					// Lines were wrapped to this column before the hook could shift them.
					int textLeft = originX + (int)MathF.Round(padding / scale);
					int textRight = (int)MathF.Floor((panel.Right - padding - recipeDetailSizes[i].X) / scale);
					drawable.X = Math.Clamp(drawable.X, textLeft, Math.Max(textLeft, textRight));
					using var textState = new MobileItemDrawing(Main.spriteBatch);
					Color color = (drawable.OverrideColor ?? drawable.Color) * opacity;
					if (drawable.OneDropLogo) Main.spriteBatch.Draw(TextureAssets.OneDropLogo.Value, new Vector2(drawable.X, drawable.Y), null,
						color, drawable.Rotation, drawable.Origin, drawable.BaseScale, SpriteEffects.None, 0);
					else ChatManager.DrawColorCodedStringWithShadow(Main.spriteBatch, drawable.Font, drawable.Text, new Vector2(drawable.X, drawable.Y),
						color, drawable.Rotation, drawable.Origin, drawable.BaseScale, drawable.MaxWidth, drawable.Spread);
				}
				using (new MobileItemDrawing(Main.spriteBatch))
					ItemLoader.PostDrawTooltipLine(item, drawable);
				y += Math.Max(recipeDetailSizes[i].Y, minLineHeight) + offset * scale;
			}
			using (new MobileItemDrawing(Main.spriteBatch))
				ItemLoader.PostDrawTooltip(item, recipeDetailDrawables.AsReadOnly());
			if (recipeDetailMaterials.Count > 0) {
				if (legendHeight > 0) y = panel.Top + legendHeight - recipeDetailsScroll;
				Main.spriteBatch.End();
				Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.PointClamp,
					DepthStencilState.None, recipeDetailsClip);
			}
			for (int i = 0; i < recipeDetailMaterials.Count; i++) {
				Item material = recipeDetailMaterials[i];
				int column = i % cachedDetailMaterialsPerRow, row = i / cachedDetailMaterialsPerRow;
				var r = new Rectangle((int)(panel.Right - padding - (column + 1) * 36 * layout.Scale),
					(int)(y + row * 36 * layout.Scale), Math.Max(1, (int)(34 * layout.Scale)), Math.Max(1, (int)(34 * layout.Scale)));
				MobileItemDrawing.DrawIcon(material, ItemSlot.Context.ChatItem, Main.spriteBatch,
					new Vector2(r.Center.X, r.Top + 13 * layout.Scale), layout.Scale, 26, Color.White * opacity);
				Utils.DrawBorderStringFourWay(Main.spriteBatch, FontAssets.ItemStack.Value, MobileJoystickSystem.FormatStack(material.stack),
					r.X + 5 * layout.Scale, r.Bottom - 15 * layout.Scale, Color.White * opacity, Color.Black * opacity, Vector2.Zero, .75f * layout.Scale);
			}
		}
		finally {
			Main.keyState = tooltipPreviousKeys;
			Main.spriteBatch.End();
			Main.instance.GraphicsDevice.ScissorRectangle = oldClip;
			Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.PointClamp,
				DepthStencilState.None, RasterizerState.CullCounterClockwise);
			// The anchored mobile tooltip replaces the desktop tooltip at the cursor.
			emptyHoverItem.TurnToAir();
			Main.HoverItem = emptyHoverItem;
			Main.hoverItemName = "";
		}
		if (recipeDetailsMaxScroll <= 0 || panel.Height <= 16 || panel.Width <= 4) return panel;
		var track = new Rectangle(panel.Left + 3, panel.Top + 8, Math.Min(panel.Width - 3, Math.Max(2, (int)(2 * layout.Scale))), panel.Height - 16);
		Main.spriteBatch.Draw(TextureAssets.MagicPixel.Value, track, Color.Black * (.45f * opacity));
		int thumb = Math.Min(track.Height, Math.Max(8, (int)(track.Height * track.Height / (track.Height + recipeDetailsMaxScroll))));
		Main.spriteBatch.Draw(TextureAssets.MagicPixel.Value,
			new Rectangle(track.X, track.Y + (int)((track.Height - thumb) * recipeDetailsScroll / recipeDetailsMaxScroll), track.Width, thumb),
			(PcUiPalette.Active ? PcUiPalette.Trim : Color.LightSlateGray) * opacity);
		return panel;
	}

	private static Color RecipeDetailColor(TooltipLine line, Item item)
	{
		if (line.Mod != "Terraria") return Color.White;
		if (line.Name == "JourneyResearch") return Colors.JourneyMode;
		if (line.IsModifier) return line.IsModifierBad ? new Color(190, 120, 120) : new Color(120, 190, 120);
		if (line.Name != "ItemName") return Color.White;
		if (item.master || item.rare == ItemRarityID.Master) return new Color(255, (int)(Main.masterColor * 200), 0);
		if (item.expert || item.rare == ItemRarityID.Expert) return Main.DiscoColor;
		if (item.rare >= ItemRarityID.Count) return RarityLoader.GetRarity(item.rare).RarityColor;
		return item.rare switch {
			-11 => new Color(255, 175, 0), -1 => new Color(130, 130, 130),
			1 => new Color(150, 150, 255), 2 => new Color(150, 255, 150), 3 => new Color(255, 200, 150),
			4 => new Color(255, 150, 150), 5 => new Color(255, 150, 255), 6 => new Color(210, 160, 255),
			7 => new Color(150, 255, 10), 8 => new Color(255, 255, 10), 9 => new Color(5, 200, 255),
			10 => new Color(255, 40, 100), 11 => new Color(180, 40, 255), _ => Color.White
		};
	}
}
