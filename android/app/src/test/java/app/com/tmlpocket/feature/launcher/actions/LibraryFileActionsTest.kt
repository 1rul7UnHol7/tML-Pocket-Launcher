package app.com.tmlpocket.feature.launcher.actions

import app.com.tmlpocket.feature.launcher.ui.importKinds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryFileActionsTest {
    @Test fun localImportsExcludeSteamAndRejectStaleActions() {
        val kinds = importKinds.map { it.first }
        assertEquals(listOf("terraria-gog"), kinds.filter { it.startsWith("terraria") })
        assertNull(libraryImportKind("import:terraria-steam"))
        assertNull(libraryImportKind("import:terraria"))
        for (kind in kinds + "vulkan-driver") assertEquals(kind, libraryImportKind("import:$kind"))
    }
}
