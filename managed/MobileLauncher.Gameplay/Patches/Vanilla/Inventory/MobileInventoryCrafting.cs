using System;
using System.Collections.Generic;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Terraria;
using Terraria.GameContent;
using Terraria.GameContent.Creative;
using Terraria.GameContent.UI.States;
using Terraria.GameInput;
using Terraria.Localization;
using Terraria.UI;

namespace MobileJoystick;

public partial class MobileInventorySystem
{
	private bool craftingExpanded;
	private int CraftPageSize => craftingExpanded ? PeLayoutMetrics.Expanded : PeLayoutMetrics.Collapsed;
	private readonly List<int> craftingRecipes = new();
	private readonly IItemEntryFilter[] craftingFilters = {
		new ItemFilters.Vanity(), new ItemFilters.Furniture(), new ItemFilters.MiscAccessories(),
		new ItemFilters.Consumables(), new ItemFilters.Materials(), new ItemFilters.Tools(),
		new ItemFilters.BuildingBlock(), null, new ItemFilters.Accessories(), null,
		new ItemFilters.Weapon(), new ItemFilters.Armor()
	};
	private int craftingCategory = 9, selectedRecipe = -1;
	private string craftingSearch = "";
	private bool craftingCategoryOpen;
	private bool recipeTouch, recipeScrolled;
	private Vector2 recipePress;
	private int pressedRecipe;
	private float recipeScrollFraction;
	private PeRecipeScroll recipeScroll;
	private const int RecipeStride = PeLayoutMetrics.RecipeRows;
	private int LastRecipeStart => Math.Max(0, (craftingRecipes.Count - CraftPageSize + RecipeStride - 1) / RecipeStride) * RecipeStride;
	private int cachedCraftNumAvailable = -1, cachedCraftCategory = -1, cachedCraftGuideHash = -1;
	private static int recipeRefreshGeneration;
	private int cachedCraftGeneration;
	private int[] cachedCraftSource;
	private ulong cachedCraftAvailableHash, cachedCraftHashTick;
	private string cachedCraftSearch;
	private GameCulture cachedCraftSearchCulture;
	private bool cachedCraftGuideSession, cachedCraftGuideQuery, cachedCraftGuideAir;

	private static string CraftCategoryName(int index) => index switch {
		0 => T("Vanity"), 1 => T("Furniture"), 2 => T("Equipment"),
		3 => T("Consumables"), 4 => T("Materials"), 5 => T("Tools"),
		6 => T("Blocks"), 7 => T("Other"), 8 => T("Accessories"),
		9 => T("All"), 10 => T("Weapons"), _ => T("Armor")
	};

	private bool MatchesCraftCategory(Item item) => MatchesItemCategory(item, craftingCategory);

	private bool MatchesItemCategory(Item item, int category)
	{
		if (category == 9) return true;
		if (category != 7) return craftingFilters[category].FitsFilter(item);
		// Unlike the research menu, crafting also includes items without a research cap.
		foreach (var filter in craftingFilters) if (filter != null && filter.FitsFilter(item)) return false;
		return true;
	}

	private static void TrackRecipeRefresh(On_Recipe.orig_FindRecipes orig, bool canDelayCheck)
	{
		orig(canDelayCheck);
		// Delayed requests call FindRecipes(false) when the game actually updates the list.
		if (!canDelayCheck) recipeRefreshGeneration++;
	}

	private void RefreshCraftingRecipes()
	{
		bool guideAir = guideSession && guideQuery && guideSlot[0].IsAir;
		int numAvailable = Main.numAvailableRecipes;
		GameCulture searchCulture = craftingSearch.Length == 0 ? null : Language.ActiveCulture;
		int guideHash = guideSession && guideQuery && !guideAir ? (guideSlot[0].type * 397) ^ guideSlot[0].stack : 0;
		bool dirty = numAvailable != cachedCraftNumAvailable
			|| craftingCategory != cachedCraftCategory
			|| !string.Equals(craftingSearch, cachedCraftSearch, StringComparison.Ordinal)
			|| searchCulture != cachedCraftSearchCulture
			|| guideSession != cachedCraftGuideSession
			|| guideQuery != cachedCraftGuideQuery
			|| guideAir != cachedCraftGuideAir
			|| guideHash != cachedCraftGuideHash;

		// A refresh can return identical IDs. Keep the current gesture and filtered list in that case.
		// Also check on interaction and every 250 ms for mods that edit the array outside FindRecipes.
		ulong now = InventoryUiTick;
		if (!guideAir && (dirty || cachedCraftGeneration != recipeRefreshGeneration
			|| !ReferenceEquals(cachedCraftSource, Main.availableRecipe)
			|| pointerPressed || pointerReleased || now - cachedCraftHashTick >= 15)) {
			ulong availableHash = 14695981039346656037UL;
			for (int i = 0; i < numAvailable; i++) {
				availableHash ^= (uint)Main.availableRecipe[i];
				availableHash *= 1099511628211UL;
			}
			dirty |= availableHash != cachedCraftAvailableHash;
			cachedCraftAvailableHash = availableHash;
			cachedCraftGeneration = recipeRefreshGeneration;
			cachedCraftSource = Main.availableRecipe;
			cachedCraftHashTick = now;
		}

		if (dirty) {
			EndRecipeTouch();
			cachedCraftNumAvailable = numAvailable;
			cachedCraftCategory = craftingCategory;
			cachedCraftSearch = craftingSearch;
			cachedCraftSearchCulture = searchCulture;
			cachedCraftGuideSession = guideSession;
			cachedCraftGuideQuery = guideQuery;
			cachedCraftGuideAir = guideAir;
			cachedCraftGuideHash = guideHash;

			craftingRecipes.Clear();
			if (guideAir) { selectedRecipe = -1; return; }
			for (int i = 0; i < numAvailable; i++) {
				int id = Main.availableRecipe[i];
				Item item = Main.recipe[id].createItem;
				if (MatchesCraftCategory(item) && (craftingSearch.Length == 0
					|| item.Name.Contains(craftingSearch, StringComparison.CurrentCultureIgnoreCase))) craftingRecipes.Add(id);
			}
			if (!craftingRecipes.Contains(selectedRecipe)) {
				selectedRecipe = craftingRecipes.Count == 0 ? -1 : craftingRecipes[0];
				CloseRecipeDetails();
			}
		}
		else if (guideAir) {
			selectedRecipe = -1;
			return;
		}
		recipeStart = Math.Clamp(recipeStart, 0, LastRecipeStart);
	}

	private void DrawCrafting()
	{
		if (guideSession) {
			DrawGuideMode();
			if (!guideSession) return;
		}
		if (!MobileInventoryNative.CanCraft) {
			if (!itemDetailsSource.HasValue) ReadRecipeDetailsPointer();
			Text(T("CraftingIsProvidedByTheNativeInterface"), layout.CraftAt(54, 204, 250, 44), .7f);
			return;
		}
		if (craftingCategoryOpen && pointerPressed && !used) {
			for (int i = 0; i < 12; i++) if (Click(layout.CraftCategoryButton(i))) {
				craftingCategory = i;
				recipeStart = 0;
				craftingCategoryOpen = false;
				break;
			}
			if (!used && !layout.CraftFilterButton.Contains(pointer.ToPoint())) {
				craftingCategoryOpen = false;
				used = true;
			}
		}
		RefreshCraftingRecipes();
		if (!itemDetailsSource.HasValue) {
			YieldDetailsToCraftRecipe();
			ReadRecipeDetailsPointer();
		}
		DrawRecipeGrid();
		if (IconButton(layout.CraftFilterButton, "Category" + craftingCategory, CraftCategoryName(craftingCategory), craftingCategoryOpen)) {
			craftingCategoryOpen = !craftingCategoryOpen;
			repeatingOutput = null;
		}
		if (IconButton(layout.CraftSearchButton, "Search", T("Search"), craftingSearch.Length > 0)) OpenCraftingSearch();
		if (craftingSearch.Length > 0) {
			Text(craftingSearch, layout.CraftSearchText, .7f);
			if (TextButton(layout.CraftClearSearch, "×")) { craftingSearch = ""; recipeStart = 0; }
		}
		if (craftingRecipes.Count == 0 && !(guideSession && guideQuery && guideSlot[0].IsAir)) Text(T("NoMatchingRecipes"), layout.CraftAt(78, 108, 344, 44), .75f);
		if (guideSession && guideQuery) DrawGuideQuerySlot();
		else DrawCraftAction();
		if (!itemDetailsSource.HasValue) DrawRecipeDetails();
		if (!craftingCategoryOpen) return;
		InventoryFrame(layout.CraftCategoryPanel, "Tool", Color.White);
		for (int i = 0; i < 12; i++) {
			var r = layout.CraftCategoryButton(i);
			InventoryButtonSurface(r, "Tool", Color.White);
			if (!DrawElement(r, Color.White, "Category" + i)) DrawCraftCategoryGlyph(i, r, Color.White);
			Tooltip(r, CraftCategoryName(i));
		}
	}

	private void EndRecipeTouch()
	{
		recipeScroll = default;
		if (recipeScrollFraction >= .5f) recipeStart = Math.Min(LastRecipeStart, recipeStart + RecipeStride);
		recipeTouch = recipeScrolled = false;
		recipeScrollFraction = 0;
	}

	private void UpdateRecipeScroll(int pitch)
	{
		ulong now = InventoryUiTick;
		int limit = LastRecipeStart / RecipeStride;
		if (recipeTouch) {
			float delta = ((pointerReleased ? pointerReleasePosition : pointer).X - recipePress.X) / pitch;
			recipeScroll.Drag(delta, limit, now);
			recipeScrolled = recipeScroll.Dragging;
		} else {
			if (recipeScroll.Position == 0 && recipeStart != 0) recipeScroll.Begin(recipeStart / RecipeStride, now);
			recipeScroll.Advance(limit, now);
		}
		int start = Math.Clamp((int)recipeScroll.Position, 0, limit);
		recipeStart = start * RecipeStride;
		recipeScrollFraction = recipeScroll.Position - start;
	}

	private int RecipeAt(Vector2 point, Rectangle grid, int pitch)
	{
		if (!grid.Contains(point.ToPoint())) return -1;
		int shift = (int)MathF.Round(pitch * recipeScrollFraction);
		for (int i = 0; i < CraftPageSize + (shift > 0 ? RecipeStride : 0) && recipeStart + i < craftingRecipes.Count; i++) {
			int wrapped = i >= CraftPageSize ? i - RecipeStride : i;
			var hit = layout.Pick(layout.Recipe(wrapped), MobileInterfaceRegion.Crafting);
			int offset = shift - (wrapped == i ? 0 : pitch);
			hit.Offset(offset, 0);
			if (hit.Contains(point.ToPoint())) return i;
		}
		return -1;
	}

	private (Rectangle Grid, int Pitch) RecipeGeometry()
	{
		Rectangle first = layout.Recipe(0), next = layout.Recipe(RecipeStride);
		int pitch = Math.Max(1, first.X - next.X);
		Rectangle grid = Rectangle.Union(first, layout.Recipe(CraftPageSize - 1));
		// A player's layout can position individual cells outside the default grid.
		for (int i = 1; i < CraftPageSize - 1; i++) grid = Rectangle.Union(grid, layout.Recipe(i));
		return (grid, pitch);
	}

	private void DrawRecipeGrid()
	{
		var (grid, pitch) = RecipeGeometry();
		if (!recipeTouch && touchInput && pointerPressed && !used && !craftingCategoryOpen && Hover(grid)) {
			int cell = RecipeAt(pointer, grid, pitch);
			pressedRecipe = cell < 0 ? -1 : craftingRecipes[recipeStart + cell];
			recipeScroll.Begin(recipeStart / RecipeStride + recipeScrollFraction, InventoryUiTick);
			recipeTouch = true;
			recipePress = pointer;
			ConsumeNativeClick();
		}
		if (!editorRendering) UpdateRecipeScroll(pitch);
		if (!touchInput && Hover(grid) && PlayerInput.ScrollWheelDeltaForUI != 0) {
			EndRecipeTouch();
			recipeStart = Math.Clamp(recipeStart - Math.Sign(PlayerInput.ScrollWheelDeltaForUI) * RecipeStride, 0, LastRecipeStart);
		}
		if (recipeTouch) {
			used = true;
			if (pointerReleased || !pointerDown) {
				if (pointerReleased && !recipeScrolled && pressedRecipe >= 0) {
					int cell = RecipeAt(pointerReleasePosition, grid, pitch);
					if (cell >= 0 && craftingRecipes[recipeStart + cell] == pressedRecipe) {
						Rectangle anchor = layout.Recipe(cell >= CraftPageSize ? cell - RecipeStride : cell);
						anchor.X += (int)MathF.Round(recipeScrollFraction * pitch) - (cell >= CraftPageSize ? pitch : 0);
						SelectCraftRecipe(pressedRecipe, Rectangle.Intersect(grid, anchor));
					}
				}
				if (pointerReleased) {
					recipeScroll.Release();
					recipeTouch = recipeScrolled = false;
				} else EndRecipeTouch();
			}
		}
		int shift = (int)MathF.Round(pitch * recipeScrollFraction);
		bool clipping = shift != 0;
		var graphics = Main.instance.GraphicsDevice;
		Rectangle oldClip = graphics.ScissorRectangle;
		if (clipping) {
			Main.spriteBatch.End();
			graphics.ScissorRectangle = Rectangle.Intersect(grid, graphics.Viewport.Bounds);
			Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp, DepthStencilState.None, recipeDetailsClip);
		}
		try {
			int count = CraftPageSize + (shift > 0 ? RecipeStride : 0);
			for (int cell = 0; cell < count; cell++) {
				bool extra = cell >= CraftPageSize;
				var element = layout.Recipe(extra ? cell - RecipeStride : cell);
				Rectangle r = element;
				int delta = shift - (extra ? pitch : 0);
				r.Offset(delta, 0);
				element = element with { Bounds = r };
				int index = recipeStart + cell;
				if (index >= craftingRecipes.Count) {
					if (!DrawElement(element, Color.White * .24f, "Slot")) InventorySurface(r, "Slot", Color.White * .24f);
					InventoryGlyph("CraftEmpty", r, Color.White * .18f, .68f);
					continue;
				}
				int id = craftingRecipes[index];
				Item item = Main.recipe[id].createItem;
				string material = id == selectedRecipe ? "SlotSelected" : "SlotPurple";
				var selectedFace = id == selectedRecipe ? PeSlotPalette.Get(PeSlotFace.RecipeSelected) : null;
				if (!DrawElement(element, Color.White * .86f, material))
					InventorySurface(r, material, selectedFace != null ? Color.White : Color.White * .86f, selectedFace);
				SetSlotScale(r);
				MobileItemDrawing.DrawSlot(Main.spriteBatch, ref item, ItemSlot.Context.ChatItem, r.TopLeft());
				if (!Hover(Rectangle.Intersect(grid, r)) || craftingCategoryOpen || recipeScrolled) continue;
				// SDL keeps the pointer at the last touch after a swipe. Only a real
				// mouse should open a desktop tooltip over the recipe grid.
				if (MobileTouchInput.UsingKeyboardMouse) {
					Main.HoverItem = item.Clone();
					Main.hoverItemName = item.Name;
				}
				Main.LocalPlayer.mouseInterface = true;
				if (!touchInput && Click(r)) SelectCraftRecipe(id, r);
			}
		}
		finally {
			if (clipping) {
				Main.spriteBatch.End();
				graphics.ScissorRectangle = oldClip;
				Main.spriteBatch.Begin(SpriteSortMode.Deferred, BlendState.AlphaBlend, SamplerState.LinearClamp, DepthStencilState.None, RasterizerState.CullCounterClockwise);
			}
		}
		RecordHitArea(grid);
	}

	private void SelectCraftRecipe(int id, Rectangle cell)
	{
		selectedRecipe = id;
		OpenRecipeDetails(cell);
		Main.focusRecipe = Array.IndexOf(Main.availableRecipe, id, 0, Main.numAvailableRecipes);
		repeatingOutput = null;
	}

	private void YieldDetailsToCraftRecipe()
	{
		// Only a new press on a populated recipe cell can bypass the panel.
		if (!recipeDetailsOpen || recipeDetailsDragging || !pointerPressed || used
			|| craftingCategoryOpen || !Hover(recipeDetailsBounds)) return;
		var (grid, pitch) = RecipeGeometry();
		if (RecipeAt(pointer, grid, pitch) >= 0) CloseRecipeDetails();
	}

	private void ToggleCraftingSize()
	{
		EndRecipeTouch();
		CloseRecipeDetails();
		craftingExpanded = !craftingExpanded;
		craftingCategoryOpen = false;
		repeatingOutput = null;
		recipeStart = Math.Max(0, craftingRecipes.IndexOf(selectedRecipe)) / CraftPageSize * CraftPageSize;
	}

	private void DrawCraftAction()
	{
		var button = layout.CraftAction;
		Rectangle r = button;
		Recipe recipe = selectedRecipe >= 0 ? Main.recipe[selectedRecipe] : null;
		Item output = recipe?.createItem;
		bool enabled = output != null && Main.guideItem.IsAir && MobileInventoryNative.CanReceiveCraftOutput(output);
		InventoryButtonSurface(r, "SlotPurple", enabled ? Color.White * .86f : Color.White * .3f, enabled);
		if (editorRendering) editorElements?.Add(new(button.Id, r, "SlotPurple", button.Panel));
		if (UiTextureAssets.UseMobileTextures) {
			Color tint = enabled ? Color.White : Color.Gray;
			Rectangle icon = ActionInset(r, 10, 4, 42, 42);
			if (output is { IsAir: false })
				MobileItemDrawing.DrawIcon(output, ItemSlot.Context.InventoryItem, Main.spriteBatch,
					icon.Center.ToVector2(), icon.Width / 52f, 32f, tint);
			Text(T("Craft"), ActionInset(r, 0, 42, 62, 20), .8f, tint);
		}
		else MobileJoystickSystem.DrawButtonItemIcon(Main.spriteBatch, output, r.Center.ToVector2(),
			Math.Min(r.Width, r.Height) * .72f, enabled ? Color.White : Color.Gray);
		if (Hover(r)) Main.LocalPlayer.mouseInterface = true;
		Item result = enabled && !craftingCategoryOpen ? output : null;
		if (!TakeTransactionPress(result, r, crafting: true)) return;
		int available = Array.IndexOf(Main.availableRecipe, selectedRecipe, 0, Main.numAvailableRecipes);
		if (available < 0) return;
		Main.focusRecipe = available;
		MobileInventoryNative.CraftSelectedRecipe(recipe);
	}

	private void OpenCraftingSearch()
	{
		craftingCategoryOpen = false;
		CancelInventoryGesture();
		void Return() {
			IngameFancyUI.Close();
			Main.playerInventory = true;
			nativeView = false;
			OpenedFromControl();
		}
		IngameFancyUI.OpenUIState(new UIVirtualKeyboard(T("Search"), craftingSearch, text => {
			craftingSearch = text.Trim();
			recipeStart = 0;
			Return();
		}, Return, allowEmpty: true));
	}
}
