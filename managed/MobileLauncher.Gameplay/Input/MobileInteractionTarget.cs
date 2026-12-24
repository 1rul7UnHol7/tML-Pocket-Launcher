using Microsoft.Xna.Framework;
using Terraria;
using Terraria.DataStructures;
using Terraria.ID;
using Terraria.ModLoader;

namespace MobileJoystick;

// Preview and native interaction share the logical aim, never the finger over a control.
internal static class MobileInteractionTarget
{
	private static Point tilePoint;
	private static int tileType = -1, itemType;
	private static ulong aimUpdate;
	private static Point aimPoint;
	private static Rectangle aimReach;
	private static bool aimCached;
	private static NPC aimedNpc;
	internal static bool HasAim => MobileJoystickInput.EnabledThisFrame && MobileJoystickInput.HasTouchAimPosition
		&& !Main.gameMenu && !Main.playerInventory && !Main.mapFullscreen && Main.LocalPlayer.talkNPC < 0
		&& !MobileChatSystem.IsOpen && !Main.ingameOptionsWindow && !Main.inFancyUI;

	internal static NPC NativeNpcTarget()
	{
		int index = Main.HasSmartInteractTarget ? Main.SmartInteractNPC : -1;
		if (index < 0 && Main.HoveringOverAnNPC) index = Main.instance.mouseNPCIndex;
		return index >= 0 && index < Main.maxNPCs && Main.npc[index] is { active: true } npc ? npc : null;
	}

	private static Rectangle ChatReach(Player player) => new((int)(player.Center.X - Player.tileRangeX * 16),
			(int)(player.Center.Y - Player.tileRangeY * 16), Player.tileRangeX * 32, Player.tileRangeY * 32);

	internal static Rectangle NpcHoverBounds(NPC npc)
	{
		Vector2 bottom = npc.Bottom + npc.netOffset;
		Rectangle bounds = new((int)bottom.X - npc.frame.Width / 2, (int)bottom.Y - npc.frame.Height, npc.frame.Width, npc.frame.Height);
		NPCLoader.ModifyHoverBoundingBox(npc, ref bounds);
		return bounds;
	}

	internal static NPC NpcAt(Vector2 world)
	{
		Player player = Main.LocalPlayer;
		if (player.dead || player.ownedProjectileCounts[ProjectileID.WireKite] > 0) return null;
		Rectangle reach = ChatReach(player);
		Point point = world.ToPoint();
		// NPC pre-draw, the reticle and the interaction button all ask for the same
		// target. Cache misses too: in combat there is usually nobody to talk to.
		if (aimCached && aimUpdate == Main.GameUpdateCount && point == aimPoint && reach == aimReach &&
			(aimedNpc == null || aimedNpc.active))
			return aimedNpc;
		aimedNpc = FindNpcAt(point, reach);
		aimUpdate = Main.GameUpdateCount;
		aimPoint = point;
		aimReach = reach;
		aimCached = true;
		return aimedNpc;
	}

	private static NPC FindNpcAt(Point point, Rectangle reach)
	{
		foreach (NPC npc in Main.ActiveNPCs) {
			if (!reach.Intersects(npc.Hitbox)) continue;
			if (CanHoverChat(npc) && NpcHoverBounds(npc).Contains(point) && NPCLoader.PreHoverInteract(npc, true)) return npc;
		}
		return null;
	}

	private static bool CanHoverChat(NPC npc) => npc.ShowNameOnHover
		&& (npc.shimmerTransparency == 0f || npc.CanApplyHunterPotionEffects())
		&& (NPCLoader.CanChat(npc) ?? (npc.townNPC || npc.type is 105 or 106 or 123 or 354 or 376 or 579 or 453 or 589));

	internal static void CaptureTile(Player player, Point point)
	{
		Reset();
		if (!WorldGen.InWorld(point.X, point.Y, 10) || !Main.tile[point.X, point.Y].HasTile
			|| !player.IsInTileInteractionRange(point.X, point.Y, TileReachCheckSettings.Simple)) return;
		tilePoint = point;
		tileType = Main.tile[point.X, point.Y].TileType;
		// Includes ModTile/GlobalTile.MouseOver icons from the single native interaction pass.
		itemType = player.cursorItemIconEnabled ? player.cursorItemIconID : 0;
	}

	internal static int ItemAtAim()
	{
		if (!HasAim) return 0;
		Point point = MobileWorldInteraction.ToWorld(MobileJoystickInput.TouchAimPosition).ToTileCoordinates();
		if (!WorldGen.InWorld(point.X, point.Y, 10) || !Main.tile[point.X, point.Y].HasTile
			|| !Main.LocalPlayer.IsInTileInteractionRange(point.X, point.Y, TileReachCheckSettings.Simple)) return 0;
		Tile tile = Main.tile[point.X, point.Y];
		if (point == tilePoint && tile.TileType == tileType && itemType > 0) return itemType;
		// Switches have no native cursor item; give them the same contextual preview.
		return tile.TileType switch { TileID.Switches => ItemID.Switch, TileID.Lever => ItemID.Lever, _ => 0 };
	}

	internal static void Reset() { tileType = -1; itemType = 0; aimCached = false; aimedNpc = null; }
}
