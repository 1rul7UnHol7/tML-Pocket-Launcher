using System;
using System.Collections.Generic;
using System.Reflection;
using System.Runtime.CompilerServices;
using Microsoft.Xna.Framework;
using Terraria;
using Terraria.ModLoader;
using Terraria.UI;

namespace MobileJoystick;

public sealed partial class MobileExternalUiSystem
{
	// Cache only type metadata. An empty cell may expose a null item, and a
	// virtualized grid can replace its entire backing store between frames.
	private sealed class SlotShape
	{
		internal readonly bool Matches;
		internal SlotShape(Type type)
		{
			const BindingFlags flags = BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.DeclaredOnly;
			for (; type != null && type != typeof(UIElement); type = type.BaseType) {
				if (type.Name.EndsWith("Slot", StringComparison.OrdinalIgnoreCase)
					|| Array.Exists(type.GetFields(flags), field => field.FieldType == typeof(Item))
					|| Array.Exists(type.GetProperties(flags), property => property.PropertyType == typeof(Item) && property.GetIndexParameters().Length == 0)) {
					Matches = true;
					break;
				}
			}
		}
	}

	private static readonly ConditionalWeakTable<Type, SlotShape> slotShapes = new();
	internal static bool LooksLikeSlot(UIElement element) => slotShapes.GetValue(element.GetType(), static type => new SlotShape(type)).Matches;

	// A cell drawn by a UIElement may only poll ItemSlot.Handle in DrawSelf. Never
	// retry a rejected event as a draw click. Choose one path before picking up.
	private static readonly string[] slotEvents = { "LeftMouseDown", "LeftClick", "LeftMouseUp" };
	private static readonly FieldInfo[] slotHandlers = Array.ConvertAll(slotEvents, name => typeof(UIElement).GetField("On" + name, Flags));
	internal static bool UsesSlotEvents(StorageHit hit)
	{
		if (hit.Rule != null) return true;
		for (var e = hit.Element; e != null; e = e.Parent) {
			for (int i = 0; i < slotEvents.Length; ++i) {
				if (slotHandlers[i] == null || slotHandlers[i].GetValue(e) != null ||
					e.GetType().GetMethod(slotEvents[i], Flags, [typeof(UIMouseEvent)])?.DeclaringType != typeof(UIElement)) return true;
			}
			if (e == hit.Root) break;
		}
		return false;
	}
	internal sealed record StorageRule(Type Slot, bool WholeBagStack, bool ReturnOverflow);
	private static readonly Dictionary<Type, StorageRule> storageRules = new();
	internal readonly record struct StorageHit(UIElement Root, UIState State, UIElement Element, UIElement Slot, Vector2 Point, float Scale, StorageRule Rule)
	{
		internal bool SameSlot(StorageHit other) => ReferenceEquals(Root, other.Root) && ReferenceEquals(State, other.State) && ReferenceEquals(Slot, other.Slot);
	}

	internal static bool HasBagStoragePanel => drawingRoots.Exists(IsBagStoragePanel) || visibleRoots.Exists(panel =>
		!finishedLayers.Contains(panel.LayerName) && layerOrder.ContainsKey(panel.LayerName) && IsBagStoragePanel(panel));
	private static bool IsBagStoragePanel(DrawnRoot panel) => storageRules.ContainsKey(panel.Root.GetType()) && panel.Available;

	private static void RegisterBagStorage(Type root, Type slot, bool wholeBagStack, bool returnOverflow)
	{
		if (root != null) storageRules[root] = new(slot, wholeBagStack, returnOverflow);
	}

	internal static StorageHit? StorageSlotAt(Vector2 screenPoint)
	{
		if (FrontmostPanel(screenPoint, out var hit, out var point) is not { } top) return null;
		if (CellAt(screenPoint) is { } drawn && drawn.Layer != top.LayerName) return null;
		var state = top.Interface?.CurrentState;
		if (state != null && (IsMagicStorageState(state) || ReferenceEquals(state, RecipeBrowserRoot))) return null;
		storageRules.TryGetValue(top.Root.GetType(), out var rule);
		for (var element = hit; element != null; element = element.Parent) {
			if (element.IgnoresMouseInteraction || IsViewportContainer(element, top.Root, top.Scale)) break;
			bool slot = rule == null ? LooksLikeSlot(element)
				: rule.Slot?.IsInstanceOfType(element) == true;
			if (slot) return new(top.Root, state, hit, element, point, top.Scale, rule);
			if (element == top.Root) break;
		}
		return null;
	}

	private sealed record ItemSearchTarget(Type Field, Type Bar, Action<UIElement, Item> SetItem);
	private static readonly Dictionary<Type, ItemSearchTarget> itemSearchTargets = new();

	private static UIElement ItemSearchFieldAt(Vector2 position, out DrawnRoot panel, out ItemSearchTarget target)
	{
		panel = default;
		target = null;
		if (itemSearchTargets.Count == 0 || FrontmostPanel(position, out var hit, out _) is not { } top
			|| !itemSearchTargets.TryGetValue(top.Root.GetType(), out target)) return null;
		panel = top;
		for (var element = hit; element != null; element = element.Parent)
			if (target.Field.IsInstanceOfType(element) && target.Bar.IsInstanceOfType(element.Parent)) return element;
		return null;
	}

	internal static Rectangle ItemSearchBounds(Vector2 position)
	{
		var field = ItemSearchFieldAt(position, out var top, out _);
		if (field == null) return Rectangle.Empty;
		var b = field.GetDimensions();
		return MobileSpriteLayerLayout.ScreenBounds(top.Root, ScreenBounds(b.X, b.Y, b.Width, b.Height, top.Scale));
	}

	internal static bool DropItemOnSearch(Vector2 position, Item item)
	{
		var field = ItemSearchFieldAt(position, out _, out var target);
		if (field == null) return false;
		target.SetItem(field.Parent, item);
		Main.LocalPlayer.mouseInterface = true;
		return true;
	}

}

public partial class MobileInventorySystem
{
	private uint pickupSequence;
	private Vector2 pickupStart;
	private MobileExternalUiSystem.StorageHit? pickupSource;
	private Item pickupItem;

	// Observe the native mouse press once. Never synthesize a second pickup.
	internal void BeginExternalPickup()
	{
		if (!MobileDirectPointer.HasContact || pickupSequence != MobileDirectPointer.Sequence) {
			pickupSource = null;
			pickupItem = null;
		}
		if (!MobileDirectPointer.Held || pickupSequence == MobileDirectPointer.Sequence) return;
		pickupSequence = MobileDirectPointer.Sequence;
		if (!MobileDirectPointer.InterfaceActive || !Active || !Main.hasFocus || !Main.mouseItem.IsAir) return;
		pickupStart = MobileDirectPointer.ContactPosition;
		pickupSource = MobileExternalUiSystem.StorageSlotAt(pickupStart);
	}

	internal void FinishExternalPickup()
	{
		if (pickupSource is not { } source) return;
		if (MobileDirectPointer.Held && Active && Main.hasFocus && !Main.mouseItem.IsAir) {
			pickupItem ??= Main.mouseItem;
			if (ReferenceEquals(pickupItem, Main.mouseItem)) return;
		}
		var item = pickupItem;
		pickupSource = null;
		pickupItem = null;
		var point = MobileDirectPointer.ContactPosition;
		if (item == null || !ReferenceEquals(item, Main.mouseItem) || item.IsAir || !Active || !Main.hasFocus
			|| !MobileDirectPointer.InterfaceActive || MobileDirectPointer.Held || MobileDirectPointer.Sequence != pickupSequence
			|| Main.mapFullscreen || Main.hideUI || Main.LocalPlayer.HasLockedInventory() || leftPage != 0
			|| dragSource.HasValue || splitSource.HasValue || inventoryToolsOpen || infoPanelOpen || loadoutOpen
			|| Vector2.DistanceSquared(point, pickupStart) < 64 * layout.Scale * layout.Scale
			|| !HitsGestureSlot(point) || MobileExternalUiSystem.BlocksInventory(point)
			|| MobileExternalUiSystem.StorageSlotAt(pickupStart) is not { } current || !source.SameSlot(current)) return;

		foreach (var target in gestureSlots) {
			if (!target.Bounds.Contains(point.ToPoint()) || !visibleHitAreas.Contains(target.Bounds)
				|| target.Locked || target.Context != ItemSlot.Context.InventoryItem
				|| !ReferenceEquals(target.Items, Main.LocalPlayer.inventory) || !target.Accepts(item)) continue;
			if (!target.Item.IsAir && (target.Item.type != item.type || target.Item.prefix != item.prefix
				|| target.Item.stack >= target.Item.maxStack || !ItemLoader.CanStack(target.Item, item))) return;
			ClickCursorSlot(target, point);
			return;
		}
	}

	private bool DropOnStorageSlot(Vector2 position)
	{
		var native = MobileExternalUiSystem.StorageSlotAt(position);
		var silky = native.HasValue ? null : MobileExternalUiSystem.SilkySlotAt(position);
		var legacy = native.HasValue || silky.HasValue ? null : MobileExternalUiSystem.LegacyItemSlotAt(position);
		if (!native.HasValue && !silky.HasValue && legacy == null) return QueueCellDrop(position);
		var target = native.GetValueOrDefault();
		if (native.HasValue && MobileExternalUiSystem.CellAt(position).HasValue && !MobileExternalUiSystem.UsesSlotEvents(target))
			return QueueCellDrop(position);
		if (MobileModPopupTouch.Busy || queuedDrop != null || Main.mapFullscreen || Main.ingameOptionsWindow || Main.inFancyUI) return true;
		var source = dragSource.Value;
		bool split = dragAmount > 0 && dragAmount < dragStack;
		if ((silky.HasValue || legacy != null) && (!ReferenceEquals(source.Items, Main.LocalPlayer.inventory) || (uint)source.Index >= 50
			|| source.Context != ItemSlot.Context.InventoryItem || Main.ingameOptionsWindow || Main.inFancyUI)) return true;
		if (legacy != null && split) return true;
		if (target.Rule is { } rule && (!ReferenceEquals(source.Items, Main.LocalPlayer.inventory)
			|| rule.WholeBagStack && (source.Context != ItemSlot.Context.InventoryItem || dragAmount != 0))) return true;
		if (!Main.hasFocus || !Active || Main.hideUI || Main.LocalPlayer.HasLockedInventory() || source.Locked || !Main.mouseItem.IsAir || Main.LocalPlayer.itemAnimation != 0 || Main.LocalPlayer.itemTime != 0
			|| !ReferenceEquals(source.Item, dragItem) || source.Item.IsAir || source.Item.stack != dragStack
			|| source.Item.type != dragType || source.Item.prefix != dragPrefix) return true;
		int x = Main.mouseX, y = Main.mouseY, cursor = Main.cursorOverride;
		bool left = Main.mouseLeft, release = Main.mouseLeftRelease;
		try {
			Main.cursorOverride = 0;
			if (split) Main.mouseItem = ItemLoader.TransferWithLimit(source.Item, dragAmount);
			else NativeTouchClick(() => ItemSlot.LeftClick(source.Items, source.Context, source.Index));
			if (Main.mouseItem.IsAir) return true;
			// A pickup callback can rebuild the grid. Do not dispatch to a detached cell.
			bool StillOverSlot() => MobileExternalUiSystem.StorageSlotAt(position) is { } hit
				&& target.SameSlot(hit) && ReferenceEquals(hit.Element, target.Element);
			if (legacy != null) {
				if (ReferenceEquals(MobileExternalUiSystem.LegacyItemSlotAt(position), legacy))
					legacy.Click(legacy.View, EventArgs.Empty);
			}
			else if (silky is { } slot) MobileExternalUiSystem.DispatchSilkyDrop(slot, position, split);
			else if (StillOverSlot() && !TryFargoReforgeDrop(target)) {
				using var viewport = new MobileUiScale.ViewportScope(target.Scale);
				var down = new MobileModPopupTouch.Sample(MobileSpriteLayerLayout.NativeScreenPoint(target.Root, position), MobileModPopupTouch.Phase.Down, target.State);
				var evt = new UIMouseEvent(target.Element, target.Point);
				using (new MobileModPopupTouch.PointerScope(down, target.Scale, target.State, syntheticClick: true))
					target.Element.LeftMouseDown(evt);
				// Match UserInterface.HandleClick: click while released, then notify
				// LastDown of mouse-up, even when the click rebuilt the element tree.
				using var up = new MobileModPopupTouch.PointerScope(down with { Phase = MobileModPopupTouch.Phase.Up },
					target.Scale, target.State, syntheticClick: true);
				try { if (StillOverSlot() && target.Element.ContainsPoint(target.Point)) target.Element.LeftClick(evt); }
				finally { target.Element.LeftMouseUp(evt); }
			}
		} finally {
			Main.mouseX = x; Main.mouseY = y;
			Main.mouseLeft = left; Main.mouseLeftRelease = release;
			try {
				Main.cursorOverride = 0;
				if (!Main.mouseItem.IsAir && source.Accepts(Main.mouseItem) && (source.Item.IsAir
					|| source.Item.type == Main.mouseItem.type && source.Item.prefix == Main.mouseItem.prefix && ItemLoader.CanStack(source.Item, Main.mouseItem)))
					NativeTouchClick(() => ItemSlot.LeftClick(source.Items, source.Context, source.Index));
				if (target.Rule?.ReturnOverflow == true && !Main.mouseItem.IsAir)
					Main.mouseItem = Main.LocalPlayer.GetItem(Main.myPlayer, Main.mouseItem, GetItemSettings.InventoryUIToInventorySettingsShowAsNew);
			} finally { Main.cursorOverride = cursor; }
		}
		Recipe.FindRecipes();
		return true;
	}
}
