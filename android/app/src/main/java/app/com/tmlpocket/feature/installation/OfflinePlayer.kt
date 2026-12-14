package app.com.tmlpocket.feature.installation

/** Bank 0 = inventory (0..49 items, 50..53 money, 54..57 ammo), 1 = piggy,
 * 2 = safe, 3 = void, 4 = forge, 5 = armour (10..19 vanity), 6 = dyes,
 * 7 = misc equipment, 8 = misc dyes, 9/10/11 = extra mod accessories/vanity/dyes.
 * Empty slots are omitted.
 * A mod item is identified by (mod, name), never by its session-specific runtime ID. */
internal data class OfflineItem(
    val bank: Int,
    val slot: Int,
    val id: Int,
    val stack: Int,
    val prefix: Int,
    val mod: String = "",
    val name: String = "",
    val favorite: Boolean = false,
    val prefixMod: String = "",
    val prefixName: String = "",
    val hidden: Boolean = false,
)

internal data class OfflinePlayer(
    val name: String,
    val hp: Int,
    val mp: Int,
    val difficulty: Int,
    val playTime: Long,
    val items: List<OfflineItem>,
    val equipment: List<OfflineItem>,
    val hair: Int = 0,
    val variant: Int = 0,
    val hairDye: Int = 0,
    val hidden: Int = 0,
    val hairColor: Int = -1,
    val skinColor: Int = -1,
    val eyeColor: Int = -1,
    val shirtColor: Int = -1,
    val underShirtColor: Int = -1,
    val pantsColor: Int = -1,
    val shoeColor: Int = -1,
    val modDataError: Boolean = false,
    val currentHp: Int = hp,
    val currentMp: Int = mp,
    val hideMisc: Int = 0,
    val voidVaultInfo: Int = 0,
    val modHair: String = "",
    val modHairDye: String = "",
)
