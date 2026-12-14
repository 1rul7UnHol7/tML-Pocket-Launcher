package app.com.tmlpocket.feature.installation

/** Source sheet geometry for the offline standing pose, in unscaled texture pixels. */
internal object OutfitFrames {
    fun standingHeight(height: Int): Int? = when {
        // Player_0_{0,1,2} and many helmets omit the last two padding rows (40 x 1118).
        // The stride is still 56, including for the shorter 14-frame hair sheets.
        height >= 1120 && height % 20 == 0 -> height / 20
        height >= 110 && (height % 56 == 0 || height % 56 == 54) -> 56
        height in 1..256 -> height
        else -> null
    }

    fun wingHeight(height: Int, slot: Int?): Int? {
        // PlayerDrawLayers.DrawPlayer_09_Wings uses different vertical frame counts.
        val rows = when (slot) {
            22, 43, 44 -> 7
            34, 39, 45 -> 6
            40 -> 14
            else -> 4
        }
        return when {
            height >= 124 && height % rows == 0 -> height / rows
            height in 1..256 -> height
            else -> null
        }
    }

    /** Custom wing atlases need not follow the vanilla four-frame layout. */
    fun wingPitch(width: Int, height: Int, slot: Int?, item: OfflineItem, pixels: () -> IntArray): Int? {
        if (slot != null) return wingHeight(height, slot)
        if (item.mod.equals("CalamityMod", true) && item.name.equals("WingsofRebirth", true) &&
            height % 9 == 0 && height / 9 in width / 2..width * 2) return height / 9
        if (height >= width * 3 / 2) {
            val pitch = PreviewItemFrame.height(width, height, 0, pixels)
            if (pitch < height && pitch >= width / 3) return pitch
        }
        return wingHeight(height, null)
    }

    fun limit(bank: Int) = when (bank) { 5 -> 20; 6 -> 10; 7, 8 -> 5; 9, 10, 11 -> 256; else -> 0 }
    private val body = listOf("头部", "上身", "腿部")
    private val misc = listOf("宠物", "光宠", "矿车", "坐骑", "抓钩")
    fun label(bank: Int, slot: Int): Pair<String, String> {
        require(slot in 0 until limit(bank))
        val position = slot % 10
        val area = body.getOrNull(position) ?: "饰品 ${position - 2}"
        return when (bank) {
            5 -> (if (slot >= 10) "时装" else if (slot < 3) "盔甲" else "饰品") to area
            6 -> "染料" to area
            7 -> "其他装备" to misc[slot]
            8 -> "其他装备染料" to misc[slot]
            9 -> "模组饰品" to "额外槽 ${slot + 1}"
            10 -> "模组时装" to "额外槽 ${slot + 1}"
            else -> "模组染料" to "额外槽 ${slot + 1}"
        }
    }

    fun hidden(player: OfflinePlayer, item: OfflineItem) = when (item.bank) {
        5 -> item.slot in 3..9 && player.hidden and (1 shl item.slot) != 0
        7 -> item.slot in 0..1 && player.hideMisc and (1 shl item.slot) != 0
        9 -> item.hidden
        else -> false
    }

    // A non-wing vanity accessory should not prevent looking up the wing layer.
    fun wingCandidates(player: OfflinePlayer, includeHidden: Boolean): List<OfflineItem> =
        player.equipment.filter { it.stack > 0 &&
            (it.bank in 9..10 || (it.bank == 5 && (it.slot in 3..9 || it.slot in 13..19))) &&
            (includeHidden || !hidden(player, it)) }
            .sortedBy { it.bank == 10 || (it.bank == 5 && it.slot >= 13) }.asReversed()

    // Vanity visuals are applied after functional ones across *all* slots, including
    // modded slots. The hide bit belongs to the functional accessory, never its vanity.
    fun accessories(player: OfflinePlayer): List<OfflineItem> {
        val equipped = player.equipment.filter { it.stack > 0 }
        val armor = equipped.filter { it.bank == 5 }.associateBy { it.slot }
        val normal = (3..9).mapNotNull { slot ->
            armor[slot + 10] ?: armor[slot]?.takeIf { player.hidden and (1 shl slot) == 0 }
        }
        val extra = equipped.filter { it.bank in 9..10 && !it.hidden }.groupBy { it.slot }
            .values.take(24).map { pair -> pair.maxBy { it.bank } }
        return (normal + extra).sortedBy { it.bank == 10 || (it.bank == 5 && it.slot >= 13) }
    }
}
