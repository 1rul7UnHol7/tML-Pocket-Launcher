package app.com.tmlpocket.feature.installation

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlayerModStampTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun stamp() = PlayerModStamp.read(tmp.root)

    @Test fun togglingModsAndReplacingAPackageInvalidatesTheSavedPortrait() {
        val dir = tmp.newFolder("Mods")
        val cfg = File(dir, "enabled.json").apply { writeText("[\"TestMod\"]") }
        val pack = File(dir, "样本.tmod").apply { writeBytes(ByteArray(384)) }
        val initial = stamp()
        cfg.writeText("[]")
        assertNotEquals(initial, stamp())
        cfg.writeText("[\"TestMod\"]")
        assertEquals(initial, stamp())
        val previousTime = pack.lastModified()
        pack.writeBytes(ByteArray(384) { 42 })
        assertTrue(pack.setLastModified(previousTime))
        assertNotEquals(initial, stamp())
    }

    @Test fun unrelatedFilesAndFolderCreationDoNotInvalidateAnEmptyModSet() {
        val before = stamp()
        val dir = tmp.newFolder("Mods")
        File(dir, "readme.txt").writeText("Not a mod")
        assertEquals(before, stamp())
    }
}
