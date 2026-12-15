package app.com.tmlpocket.feature.installation

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LegacySaveRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val files get() = LegacySaveRecovery(tmp.root)

    @Test fun rollsBackInterruptedImportsAndDeletesBeforeReuse() {
        val folder = tmp.newFolder("Worlds")
        val main = File(folder, "Land.wld").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val sidecar = File(folder, "Land.twld").apply { writeText("companion") }
        val txn = tmp.newFolder(".individual-save-transaction")
        File(txn, "plan").writeText("delete\nWorlds${File.separator}Land.wld\nWorlds${File.separator}Land.twld\n")
        Files.move(main.toPath(), File(txn, "0").toPath())
        files.recover()
        assertArrayEquals(byteArrayOf(1, 2, 3), main.readBytes())
        assertEquals("companion", sidecar.readText())
        assertTrue(txn.mkdir())
        File(txn, "plan").writeText("import\nWorlds${File.separator}Land.twld\nWorlds${File.separator}Land.wld\n")
        Files.move(main.toPath(), File(txn, "1").toPath())
        files.recover()
        assertFalse(main.exists())
        assertFalse(sidecar.exists())
        assertFalse(txn.exists())
    }
}
