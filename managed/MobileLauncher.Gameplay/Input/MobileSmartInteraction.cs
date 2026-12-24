using Microsoft.Xna.Framework;
using Terraria;
using Terraria.DataStructures;
using Terraria.GameContent.ObjectInteractions;
using Terraria.ID;
using Terraria.ModLoader;

namespace MobileJoystick;

internal static partial class MobileWorldInteraction
{
	private enum SmartPress { None, Use, Tile, Entity }
	private static SmartPress smartPress;
	internal static Vector2? SmartPointer { get; private set; }
	internal static bool SmartUseLeft => smartPress == SmartPress.Use;
	private static bool SmartUseRight => smartPress is SmartPress.Tile or SmartPress.Entity;

	private static void ClearSmartPress()
	{
		smartPress = SmartPress.None;
		SmartPointer = null;
	}

	// Decide on the down edge. Opening a door or removing a switch while still
	// holding this finger must not also fire the weapon on the next update.
	private static void UpdateSmartPress()
	{
		if (!MobileJoystickInput.IsActionDown(MobileControlAction.SmartInteract)) {
			ClearSmartPress();
			return;
		}
		if (SmartUseRight) return;
		Vector2 cursor = MobileJoystickInput.SmartActionCursor;
		if (SmartUseLeft) { SmartPointer = SmartToolPoint() ?? cursor; return; }

		if (Main.SmartInteractShowingGenuine) {
			if ((uint)Main.SmartInteractNPC < Main.maxNPCs && Main.npc[Main.SmartInteractNPC] is { active: true } npc) {
				SmartPointer = ToScreen(npc.Center);
				smartPress = SmartPress.Entity;
				return;
			}
			if ((uint)Main.SmartInteractProj < Main.maxProjectiles && Main.projectile[Main.SmartInteractProj] is { active: true } projectile) {
				SmartPointer = ToScreen(projectile.Center);
				smartPress = SmartPress.Entity;
				return;
			}
			if (ReachableTile(Main.SmartInteractX, Main.SmartInteractY)) {
				SmartPointer = ToScreen(new Point(Main.SmartInteractX, Main.SmartInteractY).ToWorldCoordinates());
				smartPress = SmartPress.Tile;
				return;
			}
		}
		// SmartCursorShowing is the actual tool target. The preference alone
		// does not imply a lock, and a fake interaction highlight is not one.
		Vector2? locked = SmartToolPoint();
		SmartPointer = locked ?? cursor;
		Vector2 world = ToWorld(SmartPointer.Value);
		if (!locked.HasValue && (MobileInteractionTarget.NpcAt(world) != null || HasProjectileTarget(world))) {
			smartPress = SmartPress.Entity;
			return;
		}
		Point tile = world.ToTileCoordinates();
		smartPress = ReachableTile(tile.X, tile.Y) && InteractableTile(tile) ? SmartPress.Tile : SmartPress.Use;
	}

	private static Vector2? SmartToolPoint() => Main.SmartCursorShowing && WorldGen.InWorld(Main.SmartCursorX, Main.SmartCursorY, 10)
		? ToScreen(new Point(Main.SmartCursorX, Main.SmartCursorY).ToWorldCoordinates()) : null;

	private static bool ReachableTile(int x, int y) => WorldGen.InWorld(x, y, 10) && Main.tile[x, y].HasTile
		&& Main.LocalPlayer.IsInTileInteractionRange(x, y, TileReachCheckSettings.Simple);

	private static bool InteractableTile(Point tile)
	{
		// Modded containers and doors need not opt into smart highlighting.
		Tile target = Main.tile[tile.X, tile.Y];
		int type = target.TileType;
		if (TileID.Sets.BasicChest[type] || TileID.Sets.BasicDresser[type]
			|| TileLoader.OpenDoorID(target) >= 0 || TileLoader.CloseDoorID(target) >= 0) return true;
		// Use Terraria's own eligibility rules (including ModTile.HasSmartInteract)
		// on exactly one tile. Never call RightClick just to test the target.
		var scan = new SmartInteractScanSettings {
			player = Main.LocalPlayer, mousevec = tile.ToWorldCoordinates(),
			LX = tile.X, HX = tile.X, LY = tile.Y, HY = tile.Y, FullInteraction = true
		};
		var coords = Main.SmartInteractTileCoords;
		var selected = Main.SmartInteractTileCoordsSelected;
		int count = coords.Count, selectedCount = selected.Count;
		try {
			return new TileSmartInteractCandidateProvider().ProvideCandidate(scan, out _);
		}
		finally {
			// The candidate provider appends highlight coordinates even without
			// accepting the candidate. Keep the real smart cursor's overlay intact.
			coords.RemoveRange(count, coords.Count - count);
			selected.RemoveRange(selectedCount, selected.Count - selectedCount);
		}
	}
}
