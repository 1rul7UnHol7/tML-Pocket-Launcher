package app.com.tmlpocket.feature.files

import app.com.tmlpocket.feature.installation.domain.SaveBackupRepository
import java.io.File
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

class BackupPickerTest {
    @Test
    fun importsMixedSelectionsAndRejectsInvalidRoots() {
        val sandbox = Files.createTempDirectory("backup-picker-check-").toFile()
        try {
            val shared = File(sandbox, "storage").apply { mkdir() }
            val picker = FileBrowserRepository(listOf(BrowserRoot("storage", "Internal", shared, true)))
            fun item(path: String, directory: Boolean = false) = JSONObject().put("root", "storage").put("path", path).put("directory", directory)
            val players = File(shared, "first/Players").apply { mkdirs() }
            val worlds = File(shared, "second/Worlds").apply { mkdirs() }
            File(players, "Ada.plr").writeText("player")
            File(worlds, "Test.wld").writeText("world")
            val game = File(sandbox, "game")
            val repository = SaveBackupRepository(game, File(sandbox, "backups")) { check(Files.isDirectory(it)) }
            val both = JSONArray().put(item("first/Players", true)).put(item("second/Worlds", true))
            check(repository.importSelection(picker.selection("backup-import", both)) == 2)
            check(File(game, "Players/Ada.plr").readText() == "player" && File(game, "Worlds/Test.wld").readText() == "world")
            val zip = repository.exportToDirectory(picker.resolve("storage", "", true))
            val renamed = File(shared, "test.backup"); check(zip.renameTo(renamed))
            val alternate = File(shared, "new/Players").apply { mkdirs() }; File(alternate, "New.plr").writeText("new")
            val mixed = JSONArray().put(item(renamed.name)).put(item("new/Players", true))
            check(repository.importSelection(picker.selection("backup-import", mixed)) == 3)
            check(runCatching { picker.selection("mod", both) }.isFailure)
            check(runCatching { picker.selection("backup-import", JSONArray().put(item("", true))) }.isFailure)

        } finally { sandbox.deleteRecursively() }
    }
}
