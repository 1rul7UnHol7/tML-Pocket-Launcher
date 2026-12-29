using System;
using Newtonsoft.Json;
using Terraria;
using Terraria.GameContent;
using Terraria.ID;
using Terraria.ModLoader;
using static MobileJoystick.MobileAimCategory;

namespace MobileJoystick;

// Stable category numbers from VirtualControllerInputState. The embedded array
// is indexed by vanilla item ID. Later mobile IDs can overlap tML mod IDs.
internal enum MobileAimCategory : byte
{
	None = 0, Generic = 1, Axe = 2, Pickaxe = 3, Drill = 4, Chainsaw = 5, Broadsword = 6,
	MeleeStab = 7, MeleeSwing = 8, AutoSwing = 9, AutoProjectile = 10, AutoProjectileNoAim = 11,
	Spear = 12, Boomerang = 13, Flail = 14, AutoFlail = 15, Yoyo = 16, Bow = 17,
	AutoBow = 18, Repeater = 19, ManualGun = 20, AutomaticGun = 21, Hook = 22, Rocket = 23,
	AutoRocket = 24, Minion = 25, Sentry = 26, Throwing = 27, Magic = 28, AutoMagic = 29,
	ControlledMagic = 30, AutoControlledMagic = 31, Torch = 32, Hammer = 33, PlaceSingle = 34,
	PlaceMulti = 35, Wall = 36, HealingPotion = 37, ManaPotion = 38, BuffPotion = 39,
	Food = 40, Flask = 41, OtherPotion = 42, Seed = 43, FishingPole = 44, UseOnce = 45,
	NoAutoSwing = 46, NonFire = 47, Housing = 48, AutoStab = 49, MiscPlace = 50,
	MiscWall = 51, MiscBreak = 52, Instrument = 53, GolfClub = 54, Whip = 55, Glowstick = 56,
	AutoThrow = 57, DrillMount = 58, Critter = 59, Kite = 60
}

internal readonly record struct MobileAimDefaults(bool SmartCursor, bool AimAndUse, float DeadZone);

internal static class MobileAimCategories
{
	private static readonly byte[] Vanilla = JsonConvert.DeserializeObject<byte[]>(UiTextureAssets.ReadText("Assets/aim-categories.json"));

	internal static MobileAimDefaults Defaults(MobileAimCategory category) => category switch {
		Axe or Pickaxe or Drill or Chainsaw or MeleeStab or MeleeSwing or AutoSwing or AutoProjectile
			or AutoProjectileNoAim or Hammer or Wall or Whip or DrillMount => new(true, true, 0f),
		AutoFlail or Bow or AutoBow or Repeater or AutomaticGun or Rocket or AutoRocket or AutoMagic
			or AutoControlledMagic or FishingPole => new(false, true, .30f),
		Yoyo or ControlledMagic or Seed or UseOnce or GolfClub or AutoThrow => new(false, true, 0f),
		ManualGun or Minion or Sentry or Throwing => new(false, false, .30f),
		Hook => new(false, true, .425f),
		_ => new(false, false, 0f)
	};

	internal static MobileAimCategory ForPlayer(Player player)
	{
		if (Main.instance?.mouseNPCType >= 0) return Housing;
		if (player.mount is { Active: true, Type: MountID.Drill }) return DrillMount;
		return ForItem(player.HeldItem);
	}

	internal static MobileAimCategory ForItem(Item item)
	{
		if (item == null || item.IsAir) return Generic;
		if ((uint)item.type < Vanilla.Length && item.type < ItemID.Count) return (MobileAimCategory)Vanilla[item.type];

		// Classify unfamiliar items by behavior without binding to any mod assembly.
		ContentSamples.ProjectilesByType.TryGetValue(item.shoot, out var shot);
		if (shot?.aiStyle == ProjAIStyleID.Hook) return Hook;
		if (item.fishingPole > 0) return FishingPole;
		if (MobileJoystickInput.IsGridTool(item)) {
			if (item.pick > 0) return shot?.aiStyle == ProjAIStyleID.Drill ? Drill : Pickaxe;
			if (item.axe > 0) return shot?.aiStyle == ProjAIStyleID.Drill ? Chainsaw : Axe;
			return Hammer;
		}
		if (item.createWall > 0) return Wall;
		if (item.createTile >= 0 || item.tileWand >= 0) return PlaceMulti;
		if (shot?.sentry == true) return Sentry;
		if (shot?.minion == true) return Minion;
		if (shot?.aiStyle == ProjAIStyleID.Yoyo) return Yoyo;
		if (item.useAmmo == AmmoID.Arrow) return item.autoReuse ? AutoBow : Bow;
		if (item.useAmmo == AmmoID.Rocket) return item.autoReuse ? AutoRocket : Rocket;
		if (item.useAmmo == AmmoID.Bullet || item.CountsAsClass(DamageClass.Ranged))
			return item.autoReuse || item.channel ? AutomaticGun : ManualGun;
		if (item.CountsAsClass(DamageClass.Magic)) {
			if (item.channel) return item.autoReuse ? AutoControlledMagic : ControlledMagic;
			return item.autoReuse ? AutoMagic : Magic;
		}
		if (item.CountsAsClass(DamageClass.SummonMeleeSpeed)) return Whip;
		if (item.damage > 0) {
			if (item.consumable) return Throwing;
			if (item.shoot > 0 && (item.autoReuse || item.channel)) return AutoProjectile;
			return item.autoReuse ? AutoSwing : MeleeSwing;
		}
		return item.useStyle <= 0 ? NonFire : Generic;
	}
}
