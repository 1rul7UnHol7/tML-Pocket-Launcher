package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.com.tmlpocket.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RailItemMotionTest {
    @Test fun mainDestinationsAndChildPageSelection() {
        val routes = listOf("home", "games", "mods", "manage", "controls", "settings")
        assertEquals(routes, mainRail.map { it.first })
        for (route in routes) assertEquals(route, mainRailRoute(route))
        assertEquals(R.drawable.launcher_wrench, routeIcon("manage"))
        for (route in listOf("versions", "installed-versions")) assertEquals("games", mainRailRoute(route))
        for (route in listOf("workshop", "workshop-resources", "mod-projects")) assertEquals("mods", mainRailRoute(route))
        for (route in listOf("textures", "packs")) assertEquals("manage", mainRailRoute(route))
        // The native player and world lists are owned by tModLoader, not launcher routes.
        for (route in listOf("players", "worlds")) assertTrue(route !in destinations)
        for (route in listOf("files", "backups", "logs", "storage")) assertEquals("settings", mainRailRoute(route))
    }

    @Test fun tapFeedbackRespectsPreferencesAndEndsAtRest() {
        assertTrue(railTapAnimationEnabled(motionEnabled = true, returningToGame = false))
        assertEquals(false, railTapAnimationEnabled(motionEnabled = false, returningToGame = false))
        assertEquals(false, railTapAnimationEnabled(motionEnabled = true, returningToGame = true))
    }

    @Test fun routeAtUsesPaintedSlotsDuringEntrance() {
        val slots = mainRail.mapIndexed { index, item ->
            item.first to Rect(0f, index * 100f, 60f, index * 100f + 100f)
        }.toMap()
        // At rest the painted slots are the layout slots.
        assertEquals("home", railRouteAt(Offset(30f, 50f), slots, clock = null, railHeight = 600))
        assertEquals("games", railRouteAt(Offset(30f, 150f), slots, clock = null, railHeight = 600))
        assertEquals(null, railRouteAt(Offset(90f, 50f), slots, clock = null, railHeight = 600))
        assertEquals("settings", railRouteAt(Offset(30f, 550f), slots, clock = 1f, railHeight = 600))
        // At the start of the entrance the first items are painted above the rail and the
        // last three below it. The later-painted item wins where two painted slots overlap.
        assertEquals("mods", railRouteAt(Offset(30f, -50f), slots, clock = 0f, railHeight = 600))
        assertEquals("settings", railRouteAt(Offset(30f, 650f), slots, clock = 0f, railHeight = 600))
    }

    @Test fun allSixSlotsArriveIn1500ms() {
        assertEquals(1500, RailEntranceMillis)
        for (index in mainRail.indices) {
            val start = 150 * index
            fun progress(ms: Int) = railItemFraction(ms.toFloat() / RailEntranceMillis, index)
            assertEquals(0f, progress(start), .0001f)
            assertEquals(.5f, progress(start + 375), .0001f)
            assertEquals(1f, progress(start + 750), .0001f)
            assertTrue(progress(start + 749) < 1f)
        }
    }

    @Test fun firstThreeTravelFromTopAndLastThreeFromBottomOnDifferentScreens() {
        for (height in listOf(300, 580, 900)) {
            for (index in mainRail.indices) {
                val top = height * index / 6f
                val slot = Rect(0f, top, 64f, top + height / 6f)
                val offset = railOffsetY(0f, index, slot, height)
                if (index < 3) assertEquals(0f, slot.bottom + offset, .001f)
                else assertEquals(height.toFloat(), slot.top + offset, .001f)
                assertTrue(abs(railOffsetY(.5f, index, slot, height)) < abs(offset))
                assertEquals(0f, railOffsetY(1f, index, slot, height), .001f)
            }
        }
    }
}
