package app.com.tmlpocket.feature.installation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OutfitFramesTest {
    @Test fun standingIncludesFaceEyesAndHelmetsWithoutTrailingPadding() {
        for (height in listOf(1118, 1120, 784, 56)) assertEquals(56, OutfitFrames.standingHeight(height))
        assertNull(OutfitFrames.standingHeight(1117))
    }

    @Test fun vanillaWingSheetsUseTheirOwnEquipSlotAndFrameCount() {
        // item ID, sheet height, frame height
        for ((id, sheet, expected) in listOf(
            Triple(492, 248, 62), Triple(1866, 210, 30), Triple(3228, 168, 42),
            Triple(3582, 372, 62), Triple(3928, 372, 62), Triple(4730, 1204, 86),
            Triple(4754, 420, 60), Triple(4823, 434, 62), Triple(4954, 192, 32)
        )) assertEquals(expected, OutfitFrames.wingHeight(sheet, VanillaEquipSlots.wings.getValue(id)))
        assertEquals(62, OutfitFrames.wingHeight(248, null))
        assertEquals(48, OutfitFrames.wingHeight(192, null))
        assertNull(OutfitFrames.wingHeight(333, null))
    }

    @Test fun vanityWinsAcrossSlotsWithoutInheritingFunctionalHideFlags() {
        val wings = OfflineItem(5, 9, 492, 1, 0)
        val vanity = wings.copy(slot = 13, id = 493)
        val extra = wings.copy(bank = 9, slot = 0)
        val player = OfflinePlayer("A", 100, 20, 0, 0, emptyList(), listOf(
            wings, vanity, extra, extra.copy(slot = 1, hidden = true), wings.copy(slot = 3),
            wings.copy(slot = 5), wings.copy(bank = 6), wings.copy(slot = 18, stack = 0)
        ), hidden = (1 shl 3) or (1 shl 9))
        assertEquals(listOf(wings.copy(slot = 5), extra, vanity), OutfitFrames.accessories(player))
        val extraVanity = extra.copy(bank = 10)
        assertEquals(listOf(extraVanity), OutfitFrames.accessories(player.copy(equipment = listOf(extra, extraVanity))))
    }
}
