using System;
using Microsoft.Xna.Framework;

namespace MobileJoystick;

internal readonly record struct InventoryElement(string Id, Rectangle Bounds, MobileInterfaceRegion? Panel = null)
{
	public static implicit operator Rectangle(InventoryElement element) => element.Bounds;
	public static implicit operator InventoryElement(Rectangle bounds) => new(null, bounds);
	public bool Contains(Point point) => Bounds.Contains(point);
}

// The closed hotbar and both open panels share an integer pitch. Reserve thirteen
// columns for the bag, nine for the opposite page and a gap on narrow screens.
internal readonly struct MobileInventoryGrid
{
	public readonly int Inset, Pitch, Margin;
	public int Size => Pitch - 2 * Margin;
	public float Scale => Pitch / 50f;
	public float Unit => Pitch / (float)PeLayoutMetrics.Pitch;

	public MobileInventoryGrid(int width, int height, int padding)
	{
		float resolution = MobileControlViewport.Resolution(width, height);
		Inset = (int)MathF.Round(Math.Clamp(padding - 18, 0, 78) * resolution);
		var grid = ControlLayoutRules.Shared.Hotbar;
		Pitch = Math.Max(1, (int)MathF.Min(MathF.Round(grid.GridPitch * resolution * MobileUiScale.SliderValue),
			MathF.Floor((width - 2 * Inset) / grid.GridColumns)));
		Margin = Math.Min((Pitch - 1) / 2, Math.Max(1, (int)MathF.Round(Pitch * PeLayoutMetrics.Border / (float)PeLayoutMetrics.Pitch)));
	}

	public Rectangle Cell(int column, int row) => new(Inset + column * Pitch + Margin, row * Pitch + Margin, Size, Size);

	public Rectangle Coin(bool ammo, int row, bool picking)
	{
		int x = ammo ? PeLayoutMetrics.AmmoX : PeLayoutMetrics.CoinX;
		int y = PeLayoutMetrics.CoinY + row * PeLayoutMetrics.CoinPitch;
		int w = PeLayoutMetrics.CoinSize, h = w;
		if (picking) {
			x += PeLayoutMetrics.CoinOffsetX - PeLayoutMetrics.CoinBorderX;
			y -= PeLayoutMetrics.CoinBorderY;
			w += 2 * PeLayoutMetrics.CoinBorderX;
			h += 2 * PeLayoutMetrics.CoinBorderY;
		}
		int left = (int)MathF.Round(x * Unit), top = (int)MathF.Round(y * Unit);
		return new(Inset + left, top, (int)MathF.Round((x + w) * Unit) - left, (int)MathF.Round((y + h) * Unit) - top);
	}
}

internal readonly struct MobileInventoryLayout
{
	// The inventory is redrawn every frame. Reuse the serialized IDs when resolving its geometry and artwork.
	private static string[] IndexedIds(string prefix, int count, int start = 0)
	{
		var ids = new string[count];
		for (int i = 0; i < ids.Length; i++) ids[i] = prefix + (start + i);
		return ids;
	}

	private static readonly string[] inventoryIds = IndexedIds("Inventory", 50);
	private static readonly string[] coinAmmoIds = IndexedIds("CoinAmmo", 8, 50);
	private static readonly string[] recipeIds = IndexedIds("Recipe", 40);
	private static readonly string[] containerIds = IndexedIds("Container", 40);
	private static readonly string[] shopIds = IndexedIds("ShopSlot", 40);
	private static readonly string[] housingIds = IndexedIds("Housing", 50);
	private static readonly string[][] gearIds = Array.ConvertAll(IndexedIds("Gear", 8), column => IndexedIds(column + "_", 5));
	private const int LeftPanelWidth = 670, RightPanelHeight = 400;
	public readonly float Scale;
	public readonly int Width;
	public readonly int Height;
	public readonly int SideInset;
	public readonly int TopInset;
	private readonly MobileInterfaceLayoutProfile profile;
	private readonly Rectangle viewport;
	private readonly MobileInventoryGrid grid;
	public Rectangle SafeViewport => viewport;
	public MobileInventoryLayout(int width, int height, int edgePadding = -1)
		: this(width, height, edgePadding, null) { }

	public MobileInventoryLayout(int width, int height, int edgePadding, MobileInterfaceLayoutProfile explicitProfile)
	{
		profile = explicitProfile ?? MobileJoystickConfig.Instance?.InterfaceLayout;
		Width = Math.Max(1, width);
		Height = Math.Max(1, height);
		viewport = new Rectangle(0, 0, Width, Height);
		int padding = edgePadding < 0 ? MobileJoystickConfig.Instance?.EdgePadding ?? 18 : edgePadding;
		grid = new MobileInventoryGrid(Width, Height, padding);
		SideInset = grid.Inset;
		TopInset = 0;
		Scale = grid.Scale;
	}
	public Rectangle At(float x, float y, float w = 48, float h = 48) => new(
		SideInset + (int)MathF.Round(x * Scale), TopInset + (int)MathF.Round(y * Scale),
		Math.Max(1, (int)MathF.Round(w * Scale)), Math.Max(1, (int)MathF.Round(h * Scale)));
	public Rectangle Right(float x, float y, float w = 48, float h = 48) => new(
		Width - SideInset - (int)MathF.Round((x + w) * Scale), TopInset + (int)MathF.Round(y * Scale),
		Math.Max(1, (int)MathF.Round(w * Scale)), Math.Max(1, (int)MathF.Round(h * Scale)));
	private Rectangle ElementBounds(string id, Rectangle inherited)
	{
		if (profile?.InventoryElements?.TryGetValue(id, out var entry) != true || entry == null)
			return inherited;
		return MobileInterfaceLayoutProfile.Transform(entry, inherited, inherited, viewport, SafeViewport);
	}

	private InventoryElement Element(string id, MobileInterfaceRegion region, Rectangle defaults, MobileInterfaceRegion? panel = null)
		=> PanelElement(id, ApplyRegion(region, defaults), panel ?? ParentPanel(region));

	private InventoryElement PanelElement(string id, Rectangle inherited, MobileInterfaceRegion? panel)
	{
		Rectangle bounds = ElementBounds(id, inherited);
		return new(id, panel.HasValue ? ApplyRegion(panel.Value, bounds) : bounds, panel);
	}

	private InventoryElement ElementAt(string id, MobileInterfaceRegion region, float x, float y, float w = 48, float h = 48)
		=> Element(id, region, At(x, y, w, h));

	private InventoryElement ElementRight(string id, MobileInterfaceRegion region, float x, float y, float w = 48, float h = 48)
		=> Element(id, region, Right(x, y, w, h));

	private Rectangle RightCell(int column, int row)
	{
		var cell = grid.Cell(column + 1, row);
		cell.X = Width - cell.Right;
		return cell;
	}
	public InventoryElement LeftTab(int index) => Element($"LeftTab{index}", MobileInterfaceRegion.InventoryActions,
		grid.Cell(0, index));
	public InventoryElement RightTab(int index, int row) => Element($"RightTab{index}", MobileInterfaceRegion.InventoryActions, RightTabDefault(row), MobileInterfaceRegion.InventoryRightPanel);
	public Rectangle RightTabDefault(int index) => RightCell(-1, index);
	public InventoryElement Armor(int slot, int kind) => Gear((slot < 3 || slot >= 8 ? 5 : 2) + 2 - kind,
		slot < 3 ? slot : slot >= 8 ? slot - 5 : slot - 3);
	public InventoryElement MiscEquipment(int slot, bool dye = false) => Gear(dye ? 0 : 1, slot);
	private Rectangle EquipmentTool(int column) => Right(378 - column * 50, ToolRowTop, 44, 44);
	public InventoryElement ModEquipmentButton => Element("ModEquipment", MobileInterfaceRegion.Equipment, EquipmentTool(3));
	private Rectangle InfoPhoneLocal => ElementBounds("InfoPhone", ApplyRegion(MobileInterfaceRegion.Equipment, EquipmentTool(0)));
	public InventoryElement InfoPhone => new("InfoPhone", ApplyRegion(MobileInterfaceRegion.InventoryRightPanel, InfoPhoneLocal), MobileInterfaceRegion.InventoryRightPanel);
	public InventoryElement LoadoutButton => Element("Loadout", MobileInterfaceRegion.Equipment, EquipmentTool(1));
	public InventoryElement Defense => Element("Defense", MobileInterfaceRegion.Equipment, EquipmentTool(2));
	public InventoryElement Inventory(int slot)
	{
		if (MobileJoystickConfig.Instance?.HotbarMode.Orientation == MobileHotbarOrientation.Horizontal)
			return Element(inventoryIds[slot], MobileInterfaceRegion.InventoryItems, InventoryCell(slot % 10, slot / 10));
		// Keep saved artwork and placements attached to the same physical cells.
		var (column, row) = slot < MobileHotbarLayout.SlotCount
			? MobileHotbarLayout.VerticalCell(slot) : (11 - slot / 5, slot % 5);
		return Element(inventoryIds[column * 5 + row], MobileInterfaceRegion.InventoryItems, InventoryCell(column, row));
	}
	public Rectangle InventoryDefault(int slot) => InventoryCell(slot / 5, slot % 5);
	private Rectangle InventoryCell(int column, int row) => grid.Cell(column + 1, row);
	private Rectangle CoinAmmoCell(bool ammo, int row) => grid.Coin(ammo, row, false);
	public InventoryElement CoinAmmo(int slot) => Element(coinAmmoIds[slot - 50], MobileInterfaceRegion.CoinAmmo,
		CoinAmmoCell(slot >= 54, (slot - 50) % 4));
	public Rectangle CoinAmmoLabel(bool ammo)
	{
		Rectangle label = CoinAmmoCell(ammo, 0);
		label.Height = Math.Max(1, (int)MathF.Round(20 * Scale));
		label.Y -= label.Height;
		return Apply(MobileInterfaceRegion.CoinAmmo, label);
	}
	public InventoryElement Gear(int column, int row) => Element(gearIds[column][row], MobileInterfaceRegion.Equipment, RightCell(7 - column, row));
	public InventoryElement Recipe(int index) => Element(recipeIds[index], MobileInterfaceRegion.Crafting, RightCell(index / 5, index % 5));
	// Craft, unequip and take share one editable position on the right.
	private Rectangle RightPrimary => Right(6, 254, 62, 62);
	private Rectangle LeftPrimary => At(6, 254, 62, 62);
	public InventoryElement CraftAction => Element("CraftAction", MobileInterfaceRegion.Crafting, RightPrimary);
	public InventoryElement EquipmentVisibility => ElementRight("EquipmentVisibility", MobileInterfaceRegion.Equipment, 78, ToolRowTop, 44, 44);
	public Rectangle CraftAt(float x, float y, float w = 48, float h = 48) => WithinRight(MobileInterfaceRegion.Crafting, x, y, w, h);
	public InventoryElement CraftFilterButton => ElementRight("CraftFilter", MobileInterfaceRegion.Crafting, 178, ToolRowTop, ToolSize, ToolSize);
	public InventoryElement CraftSearchButton => ElementRight("CraftSearch", MobileInterfaceRegion.Crafting, 78, ToolRowTop, ToolSize, ToolSize);
	public InventoryElement CraftCategoryButton(int index) => ElementRight($"CraftCategory{index}", MobileInterfaceRegion.Crafting,
		404 - index % 3 * 50, 54 + index / 3 * 50, 46, 46);
	public Rectangle CraftCategoryPanel => CraftAt(300, 50, 154, 204);
	public InventoryElement GuideClose => Element("GuideClose", MobileInterfaceRegion.Crafting, RightTabDefault(0));
	public InventoryElement GuideMode => ElementRight("GuideMode", MobileInterfaceRegion.Crafting, 76, 354, 218, 36);
	public Rectangle CraftSearchText => CraftAt(178, 312, 192, 32);
	public InventoryElement CraftClearSearch => ElementRight("CraftClearSearch", MobileInterfaceRegion.Crafting, 128, 306, ToolSize, ToolSize);
	public Rectangle RecipeDetails(Rectangle anchor, float desiredWidth, float desiredHeight)
		// Saved layouts can put either column anywhere. The default bag edge is
		// not an available-width boundary after the user has moved the slots.
		=> ItemDetails(anchor, desiredWidth, desiredHeight);
	public Rectangle Within(MobileInterfaceRegion region, float x, float y, float w = 48, float h = 48)
		=> Apply(region, At(x, y, w, h));
	public Rectangle WithinRight(MobileInterfaceRegion region, float x, float y, float w = 48, float h = 48)
		=> Apply(region, Right(x, y, w, h));
	// Fill downwards from the right while retaining the editor's row-major cell IDs.
	private const int ContainerColumns = 8, ContainerRows = 5, ContainerPitch = 50;
	private const int ContainerRight = 54, ToolSize = 44, ToolPitch = 52, ToolRowTop = 253;
	private static int ContainerCellTop(int slot) => 1 + slot % ContainerRows * ContainerPitch;
	private static string ContainerId(int slot) => containerIds[(slot % ContainerRows + 1) * ContainerColumns - 1 - slot / ContainerRows];
	public InventoryElement Container(int slot) => Element(ContainerId(slot), MobileInterfaceRegion.Container,
		RightCell(slot / ContainerRows, slot % ContainerRows));
	public Rectangle ContainerName => WithinRight(MobileInterfaceRegion.Container, 300, 299, 150, 24);
	// The numeric IDs are also the keys for saved chest button placements.
	internal enum ChestAction { Loot = 0, Restock = 2, Sort = 4 }
	internal static readonly ChestAction[] ContainerActions = Enum.GetValues<ChestAction>();
	private InventoryElement ContainerTool(string id, int column) => ElementRight(id, MobileInterfaceRegion.Container,
		378 - column * 50, ToolRowTop, ToolSize, ToolSize);
	public InventoryElement ContainerAction(ChestAction action) => action switch {
		ChestAction.Loot => ContainerTool("ContainerAction0", 0),
		ChestAction.Sort => ContainerTool("ContainerAction4", 3),
		ChestAction.Restock => ContainerTool("ContainerAction2", 1),
		_ => throw new ArgumentOutOfRangeException(nameof(action))
	};
	public InventoryElement ContainerOption => ContainerTool("ContainerOption", 2);
	public InventoryElement ContainerSplit {
		get {
			Rectangle take = CraftAction;
			Rectangle cell = Apply(MobileInterfaceRegion.Container, Right(ContainerRight, ToolRowTop, ToolSize, ToolSize));
			cell.X = Math.Max(0, take.Left - cell.Width - Math.Max(1, cell.Width * (ToolPitch - ToolSize) / ToolSize));
			cell.Y = take.Top;
			return PanelElement("ContainerSplit", cell, null);
		}
	}
	// Overlay the final five cells of the chest grid, above its action row.
	private const int SplitRight = 51;
	public Rectangle ContainerSplitPanel => Apply(MobileInterfaceRegion.Container, Right(SplitRight, ContainerCellTop(39), 248, 48));
	public InventoryElement ContainerSplitInput => ElementRight("ContainerSplitInput", MobileInterfaceRegion.Container, SplitRight + 202, ContainerCellTop(39) + 2, 44, 44);
	public InventoryElement ContainerSplitOutput => ElementRight("ContainerSplitOutput", MobileInterfaceRegion.Container, SplitRight + 2, ContainerCellTop(39) + 2, 44, 44);
	public InventoryElement ContainerSplitTrack => ElementRight("ContainerSplitTrack", MobileInterfaceRegion.Container, SplitRight + 54, ContainerCellTop(39) + 18, 140, 12);
	public InventoryElement ShopClose => Element("ShopClose", MobileInterfaceRegion.Shop, RightTabDefault(0));
	public Rectangle ShopArea => PlacedBounds(MobileInterfaceRegion.Shop);
	public InventoryElement ShopSlot(int slot) => Element(shopIds[slot], MobileInterfaceRegion.Shop,
		RightCell(slot / 5, slot % 5));
	public InventoryElement ShopBuy => Element("ShopBuy", MobileInterfaceRegion.Shop, RightPrimary);
	public InventoryElement ShopSell => Element("ShopSell", MobileInterfaceRegion.InventoryActions, LeftPrimary);

	// Fill the gutter between grid cells. Individually placed slots use their displayed bounds.
	internal Rectangle Pick(InventoryElement element, MobileInterfaceRegion region, int index = 0)
	{
		if (element.Id == null || profile?.InventoryElements?.ContainsKey(element.Id) == true) return element;
		if (region == MobileInterfaceRegion.CoinAmmo)
			return Apply(region, grid.Coin(index >= 54, (index - 50) % 4, true));
		// Derive the touch border from the displayed cell after any group scaling.
		var hit = element.Bounds;
		hit.Inflate((int)MathF.Round(hit.Width * grid.Margin / (float)grid.Size),
			(int)MathF.Round(hit.Height * grid.Margin / (float)grid.Size));
		return Rectangle.Intersect(viewport, hit);
	}

	public Rectangle ContainerHit(int slot)
	{
		if (profile?.InventoryElements?.ContainsKey(ContainerId(slot)) == true) return Container(slot);
		var cell = RightCell(slot / ContainerRows, slot % ContainerRows);
		cell.Inflate(grid.Margin, grid.Margin);
		return Apply(MobileInterfaceRegion.Container, cell);
	}
	public Rectangle ItemDetails(Rectangle anchor, float desiredWidth, float desiredHeight)
	{
		int padding = Math.Max(1, (int)(6 * Scale));
		int left = SideInset + padding, right = Width - SideInset - padding;
		int width = Math.Max(1, Math.Min((int)Math.Min(desiredWidth, 360 * Scale), right - left));
		int height = Math.Max(1, Math.Min((int)desiredHeight, Math.Min(Height - padding * 2, (int)(340 * Scale))));
		int x = anchor.Center.X < Width / 2 ? anchor.Right + padding : anchor.Left - padding - width;
		int y = Math.Clamp(anchor.Top, padding, Math.Max(padding, Height - padding - height));
		return new Rectangle(Math.Clamp(x, left, Math.Max(left, right - width)), y, width, height);
	}
	public Rectangle EquipmentDetails(Rectangle anchor, float desiredWidth, float desiredHeight)
	{
		int gap = Math.Max(1, (int)(6 * Scale));
		int inset = SideInset + gap;
		int left = anchor.Left - gap - inset, right = Width - inset - anchor.Right - gap;
		int width = Math.Max(1, (int)Math.Min(desiredWidth, Math.Min(500 * Scale, Math.Max(left, right))));
		int height = Math.Max(1, (int)Math.Min(desiredHeight, Math.Min(Height - 2 * gap, 340 * Scale)));
		int x = left >= right ? anchor.Left - gap - width : anchor.Right + gap;
		int y = Math.Clamp(anchor.Bottom - height / 2, gap, Math.Max(gap, Height - gap - height));
		return new Rectangle(Math.Clamp(x, inset, Math.Max(inset, Width - inset - width)), y, width, height);
	}
	public Rectangle HotbarDetails(Rectangle slot, Rectangle group, float desiredWidth, float desiredHeight)
	{
		int gap = Math.Max(1, (int)(6 * Scale));
		int left = Math.Min(SideInset + gap, Width / 4), right = Width - left;
		int top = Math.Min(gap, Height / 4), bottom = Height - top;
		int width = Math.Clamp((int)desiredWidth, 1, Math.Max(1, Math.Min((int)(360 * Scale), right - left)));
		int maxHeight = Math.Max(1, Math.Min((int)(340 * Scale), bottom - top));
		int spaceLeft = group.Left - gap - left, spaceRight = right - group.Right - gap;
		int spaceAbove = group.Top - gap - top, spaceBelow = bottom - group.Bottom - gap;
		int sideWidth = Math.Clamp(Math.Max(spaceLeft, spaceRight), 0, width);
		int verticalHeight = Math.Clamp(Math.Max(spaceAbove, spaceBelow), 0, maxHeight);
		// Choose the same column when measuring and drawing. Prefer the long edge of
		// the hotbar when both placements provide the same space for wrapped text.
		long sideArea = (long)sideWidth * maxHeight, verticalArea = (long)verticalHeight * width;
		bool beside = sideArea > verticalArea || sideArea == verticalArea && group.Height > group.Width;
		if (beside) width = Math.Max(1, sideWidth);
		else maxHeight = Math.Max(1, verticalHeight);
		int height = Math.Clamp((int)desiredHeight, 1, maxHeight);
		int x = beside ? (spaceRight >= spaceLeft ? group.Right + gap : group.Left - gap - width) : slot.Center.X - width / 2;
		int y = beside ? slot.Top : (spaceBelow >= spaceAbove ? group.Bottom + gap : group.Top - gap - height);
		return new Rectangle(Math.Clamp(x, left, Math.Max(left, right - width)), Math.Clamp(y, top, Math.Max(top, bottom - height)), width, height);
	}
	private Rectangle BagTool(int index)
	{
		if (index == 3) return grid.Cell(0, 4);
		int center = index == 9 ? 525 : (index + 1) * 50;
		return At(center - ToolSize / 2, ToolRowTop, ToolSize, ToolSize);
	}
	public InventoryElement LeftAction(int index) => Element($"LeftAction{index}", MobileInterfaceRegion.InventoryActions, BagTool(index));
	public InventoryElement BagDepositAll => Element("BagDepositAll", MobileInterfaceRegion.InventoryActions, BagTool(5));
	public InventoryElement Trash => Element("Trash", MobileInterfaceRegion.InventoryActions, BagTool(9));
	public InventoryElement SelectedAction => Element("SelectedAction", MobileInterfaceRegion.InventoryActions, LeftPrimary);
	public Rectangle LeftActionDefault(int index) => At(26 + index * 52, 260, 44, 44);
	public InventoryElement InfoPanel {
		get {
			Rectangle phone = InfoPhoneLocal, safe = SafeViewport;
			int cell = Math.Max(1, Math.Min(Math.Min(phone.Width, phone.Height), Math.Min(safe.Width, safe.Height) / 3));
			int width = Math.Min(cell * 3, safe.Width);
			int height = Math.Min(cell * 3, safe.Height);
			int gap = Math.Max(1, cell / 12);
			int x = Math.Clamp(phone.Center.X - cell / 2, safe.Left, safe.Right - width);
			int y = phone.Top - gap - height;
			if (y < safe.Top) y = phone.Bottom + gap;
			return PanelElement("InfoPanel", new Rectangle(x, Math.Clamp(y, safe.Top, safe.Bottom - height), width, height), MobileInterfaceRegion.InventoryRightPanel);
		}
	}
	public Rectangle DifficultyButton => MobileCalamityUiSystem.DifficultyBounds;
	public Rectangle InventoryTools => Apply(MobileInterfaceRegion.InventoryActions, At(404, 204, 156, 52));
	public Rectangle AccessoryTool(int index) => Within(MobileInterfaceRegion.InventoryActions,
		312 - index % 2 * 254, 164 - index / 2 * 40, 248, 38);
	public InventoryElement InventoryTool(int index) => ElementAt($"InventoryTool{index}", MobileInterfaceRegion.InventoryActions, 408 + index * 50, 208, 44, 44);
	public InventoryElement Housing(int cell) => Element(housingIds[cell], MobileInterfaceRegion.Housing, InventoryDefault(cell));
	public InventoryElement HousingPrevious => Element("HousingPrevious", MobileInterfaceRegion.Housing, LeftActionDefault(2));
	public InventoryElement HousingNext => Element("HousingNext", MobileInterfaceRegion.Housing, LeftActionDefault(4));
	public InventoryElement PvpToggle => ElementAt("PvpToggle", MobileInterfaceRegion.Pvp, 62, 28, 54, 60);
	public InventoryElement Team(int index) => ElementAt($"Team{index}", MobileInterfaceRegion.Pvp, 148 + index % 3 * 56, 28 + index / 3 * 56);
	public Rectangle ReforgePanel => WithinRight(MobileInterfaceRegion.Reforge, 58, 8, 350, 224);
	// Mod windows use UI units. Align their top-right corner with the PE panel.
	internal Vector2 ReforgeWindowPosition(Vector2 size, float uiScale)
	{
		var area = ReforgePanel;
		return new Vector2(Math.Max(0, area.Right / uiScale - size.X),
			Math.Clamp(area.Top / uiScale, 0, Math.Max(0, Height / uiScale - size.Y)));
	}
	public InventoryElement ReforgeSlot => ElementRight("ReforgeSlot", MobileInterfaceRegion.Reforge, 324, 24, 68, 68);
	public InventoryElement ReforgeAction => ElementRight("ReforgeAction", MobileInterfaceRegion.Reforge, 74, 156, 318, 60);
	public InventoryElement ReforgeClose => Element("ReforgeClose", MobileInterfaceRegion.Reforge, RightTabDefault(0));
	public InventoryElement SplitInput => ElementAt("SplitInput", MobileInterfaceRegion.StackSplit, 103, 203, 44, 44);
	public InventoryElement SplitOutput => ElementAt("SplitOutput", MobileInterfaceRegion.StackSplit, 303, 203, 44, 44);
	public InventoryElement SplitTrack {
		get {
			var track = At(154, 225, 142, 12);
			track.Y = grid.Cell(0, 4).Center.Y - track.Height / 2;
			return Element("SplitTrack", MobileInterfaceRegion.StackSplit, track);
		}
	}
	public Rectangle RightAction(int index) => ApplyRegion(MobileInterfaceRegion.InventoryRightPanel,
		ApplyRegion(MobileInterfaceRegion.InventoryActions, RightActionDefault(index)));
	public Rectangle RightActionDefault(int index) => Right(4 + index * 50, 260, 44, 44);
	public Rectangle RegionBounds(MobileInterfaceRegion region) => region switch {
		MobileInterfaceRegion.InventoryLeftPanel => At(0, 0, LeftPanelWidth, 355),
		MobileInterfaceRegion.InventoryRightPanel => Right(0, 0, 460, RightPanelHeight),
		MobileInterfaceRegion.InventoryItems => Rectangle.Union(InventoryCell(0, 0), InventoryCell(9, 4)),
		MobileInterfaceRegion.CoinAmmo => Rectangle.Union(grid.Coin(false, 0, true), grid.Coin(true, 3, true)),
		MobileInterfaceRegion.InventoryActions => new Rectangle(SideInset, TopInset, Width - 2 * SideInset,
			Math.Max(1, (int)MathF.Round(355 * Scale))),
		MobileInterfaceRegion.Equipment => Right(0, 0, 460, 355),
		MobileInterfaceRegion.Housing => At(51, 1, 498, 342),
		MobileInterfaceRegion.Pvp => At(62, 28, 246, 104),
		MobileInterfaceRegion.Container => Right(50, 0, 400, 323),
		MobileInterfaceRegion.Shop => Right(0, 0, 452, 322),
		MobileInterfaceRegion.Reforge => Right(0, 0, 408, 232),
		MobileInterfaceRegion.StackSplit => At(98, 197, 254, 56),
		MobileInterfaceRegion.Chat or MobileInterfaceRegion.Emotes => MobileChatLayout.DefaultBounds(region, Width, Height),
		MobileInterfaceRegion.PerformanceHud => MobilePerformanceHud.DefaultBounds(Width, Height),
		MobileInterfaceRegion.BossBar => MobileBossBarSystem.DefaultEditorBounds(Width, Height),
		MobileInterfaceRegion.Minimap => MobileJoystickLayout.DefaultMinimapBounds(MobileJoystickConfig.Instance, Width, Height),
		MobileInterfaceRegion.Life or MobileInterfaceRegion.Mana or MobileInterfaceRegion.Buffs or MobileInterfaceRegion.InfoDisplays => MobileResourceLayoutSystem.DefaultBounds(region, Width, Height),
		MobileInterfaceRegion.Crafting => Right(0, 0, 460, RightPanelHeight),
		_ => new Rectangle(0, 0, Width, Height)
	};

	public Rectangle PlacedBounds(MobileInterfaceRegion region) => Apply(region, RegionBounds(region));

	private static MobileInterfaceRegion? ParentPanel(MobileInterfaceRegion region) => region switch {
		MobileInterfaceRegion.InventoryItems or MobileInterfaceRegion.CoinAmmo or MobileInterfaceRegion.InventoryActions
			or MobileInterfaceRegion.Housing or MobileInterfaceRegion.Pvp or MobileInterfaceRegion.StackSplit => MobileInterfaceRegion.InventoryLeftPanel,
		MobileInterfaceRegion.Equipment or MobileInterfaceRegion.Crafting => MobileInterfaceRegion.InventoryRightPanel,
		_ => null
	};

	public Rectangle Apply(MobileInterfaceRegion region, Rectangle rectangle)
	{
		Rectangle bounds = ApplyRegion(region, rectangle);
		return ParentPanel(region) is { } panel ? ApplyRegion(panel, bounds) : bounds;
	}

	private Rectangle ApplyRegion(MobileInterfaceRegion region, Rectangle rectangle)
	{
		if (profile == null || !profile.Has(region)) return rectangle;
		return MobileInterfaceLayoutProfile.Transform(profile.Get(region), rectangle, RegionBounds(region), viewport, SafeViewport);
	}

	internal (Vector2 Center, float Scale) PanelPlacement(MobileInterfaceRegion panel)
	{
		var bounds = RegionBounds(panel);
		return profile?.Has(panel) == true
			? MobileInterfaceLayoutProfile.Placement(profile.Get(panel), bounds, viewport, SafeViewport)
			: (new Vector2(bounds.Center.X, bounds.Center.Y), 1f);
	}
}
