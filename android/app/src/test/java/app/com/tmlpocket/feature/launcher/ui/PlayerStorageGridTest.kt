package app.com.tmlpocket.feature.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerStorageGridTest {
    private fun PlayerStorageGrid.rowSlots(row: Int) = (0 until columns).map { slotAt(row, it) }

    @Test fun allFourBanksWrapAfterEightAndKeepEmptyCells() {
        for (bank in 1..4) {
            val grid = PlayerStorageGrid(bank)
            assertEquals(40, grid.capacity)
            assertEquals(8, grid.columns)
            assertEquals(5, grid.rows)
            assertEquals((0..39).toList(), (0 until grid.rows).flatMap { grid.rowSlots(it) })
            val items = mapOf(7 to 6, 8 to 30, 13 to 5, 39 to 99)
            assertEquals(6, items[grid.slotAt(0, 7)])
            assertEquals(30, items[grid.slotAt(1, 0)])
            assertEquals(5, items[grid.slotAt(1, 5)])
            assertNull(items[grid.slotAt(1, 6)])
            assertEquals(99, items[grid.slotAt(4, 7)])
        }
    }

    @Test fun defaultBackpackFillsDownColumns() {
        val grid = PlayerStorageGrid(0)
        assertEquals(listOf(0, 5, 10, 15, 20, 25, 30, 35, 40, 45, null, null), grid.rowSlots(0))
        assertEquals(listOf(4, 9, 14, 19, 24, 29, 34, 39, 44, 49, 53, 57), grid.rowSlots(4))
        val items = mapOf(11 to 63, 24 to 1, 36 to 3100, 48 to 1293)
        assertEquals(63, items[grid.slotAt(1, 2)])
        assertNull(items[grid.slotAt(3, 4)])
        assertEquals(1, items[grid.slotAt(4, 4)])
        assertEquals(3100, items[grid.slotAt(1, 7)])
        assertEquals(1293, items[grid.slotAt(3, 9)])
    }

    @Test fun horizontalHotbarUsesFirstRow() {
        val grid = PlayerStorageGrid(0, horizontalHotbar = true)
        assertEquals((0..49).toList(), (0 until grid.rows).flatMap { grid.rowSlots(it).take(10) })
    }

    @Test fun bothDirectionsShowEachSlotOnceAndAlignSideStacksToBottom() {
        for (horizontal in listOf(false, true)) {
            val grid = PlayerStorageGrid(0, horizontal)
            assertEquals(50, grid.capacity)
            assertEquals(12, grid.columns)
            assertEquals(5, grid.rows)
            assertEquals(listOf(null, 50, 51, 52, 53), (0..4).map { grid.slotAt(it, 10) })
            assertEquals(listOf(null, 54, 55, 56, 57), (0..4).map { grid.slotAt(it, 11) })
            assertEquals((0..57).toList(), (0..4).flatMap { grid.rowSlots(it) }.filterNotNull().sorted())
        }
    }
}
