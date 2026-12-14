package app.com.tmlpocket.feature.installation

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreviewCatalogTest {
    @get:Rule val tmp = TemporaryFolder()
    @Test fun stableItemNamesAndMatchingInstanceOnly() {
        val hash = "a".repeat(64)
        val cache = tmp.newFolder(".player-previews")
        cache.resolve("equipment.tsv").writeText("v1\t$hash\n" +
            "Terraria/2268\t3\t\t\nDemo/Orb\t11\tDemo/Art/Other\t\n" +
            "Another/Orb\t5\t\tAnother/Hidden/BackImage\nDemo/Wing\t0\t\tDemo/../invalid\n")
        val table = PreviewCatalog.read(tmp.root, hash)!!
        assertNull(PreviewCatalog.read(tmp.root, "b".repeat(64)))
        assertEquals(3, table.vanilla(2268))
        assertEquals(8, table.vanilla(75))
        val orb = OfflineItem(9, 0, 0, 1, 0, "Demo", "Orb")
        assertEquals(11, table[orb]?.frames)
        assertEquals("Demo/Art/Other", table[orb]?.icon)
        assertEquals("Another/Hidden/BackImage", table[orb.copy(mod = "Another")]?.wing)
        assertEquals(5, table[orb.copy(mod = "Another")]?.frames)
        assertNull(table[orb.copy(name = "Wing")])
    }
    @Test fun separatesArmorCosmeticsDyesAndEquipment() {
        assertEquals("盔甲" to "头部", OutfitFrames.label(5,0))
        assertEquals("时装" to "饰品 1", OutfitFrames.label(5,13))
        assertEquals("染料" to "饰品 1", OutfitFrames.label(6,3))
        assertEquals("其他装备" to "坐骑", OutfitFrames.label(7,3))
        assertEquals("其他装备染料" to "抓钩", OutfitFrames.label(8,4))
        assertEquals("模组染料" to "额外槽 2", OutfitFrames.label(11,1))
    }
    @Test fun nonWingVanityAndHiddenExtraSlotsDoNotDropWingCandidates() {
        val wing = OfflineItem(5, 4, 493, 1, 0)
        val vanity = wing.copy(slot = 14, id = 999)
        val extra = wing.copy(bank = 9, slot = 2, hidden = true)
        val player = OfflinePlayer("Hero",100,20,0,0,listOf(wing.copy(bank = 0)),listOf(wing,vanity,extra,wing.copy(bank=6)))
        assertEquals(listOf(vanity, wing), OutfitFrames.wingCandidates(player,false))
        val hidden = player.copy(hidden = 1 shl 4)
        assertEquals(listOf(vanity), OutfitFrames.wingCandidates(hidden,false))
        assertEquals(listOf(vanity, extra, wing), OutfitFrames.wingCandidates(hidden,true))
        assertEquals(listOf(vanity), OutfitFrames.wingCandidates(hidden,false))
    }
}
