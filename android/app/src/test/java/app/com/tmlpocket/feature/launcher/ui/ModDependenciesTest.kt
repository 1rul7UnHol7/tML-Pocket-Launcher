package app.com.tmlpocket.feature.launcher.ui

import org.junit.Assert.*
import org.junit.Test

class ModDependenciesTest {
    @Test fun mergesIdsAndReferencesAndKeepsHighestMinimum() {
        val child = WorkshopDependency("LibraryMod", "Library Mod", "123")
        val deps = mergeDependencies(listOf(child), " librarymod@1.10, LibraryMod@1.2,Other,Main, ", "main")
        assertEquals(listOf(child.copy(minimumVersion = "1.10"), WorkshopDependency("Other")), deps)
        assertFalse(deps.first().satisfiedBy("1.9"))
        assertTrue(deps.first().satisfiedBy("1.10.0"))
        assertFalse(deps.last().satisfiedBy(null))
        assertTrue(deps.last().satisfiedBy("0.1"))
    }

    @Test fun keepsDistinctIdsWhenDetailsAreUnavailable() {
        val children = listOf(WorkshopDependency("", "123", "123"), WorkshopDependency("", "456", "456"))
        assertEquals(children, mergeDependencies(children, "", "Main"))
        assertTrue(mergeDependencies(emptyList(), "  ,  ", "Main").isEmpty())
    }
}
