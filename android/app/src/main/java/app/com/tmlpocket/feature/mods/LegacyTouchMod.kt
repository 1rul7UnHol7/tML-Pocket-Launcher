package app.com.tmlpocket.feature.mods

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import org.json.JSONArray

internal object LegacyTouchMod {
    const val ID = "MobileJoystick"

    @Synchronized
    fun migrate(userData: File) {
        val mods = File(userData, "Mods")
        if (!mods.isDirectory) return
        require(!Files.isSymbolicLink(mods.toPath())) { "The mod directory cannot be a symbolic link." }
        val enabledFile = File(mods, "enabled.json")
        require(!Files.isSymbolicLink(enabledFile.toPath())) { "The mod manifest cannot be a symbolic link." }
        mods.listFiles().orEmpty().filter { file ->
            file.isFile && !Files.isSymbolicLink(file.toPath()) && file.extension.equals("tmod", true) &&
                (file.name.equals("$ID.tmod", true) || runCatching { TmodReader.read(file).name }.getOrNull() == ID)
        }.forEach { file ->
            val backup = File(mods, ".launcher-backup")
            require(!Files.isSymbolicLink(backup.toPath())) { "The mod backup directory cannot be a symbolic link." }
            check(backup.isDirectory || backup.mkdirs()) { "Could not create the mod backup directory." }
            val target = File(backup, "$ID-${UUID.randomUUID()}.tmod.bak")
            Files.move(file.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        if (!enabledFile.isFile) return
        val selected = try {
            JSONArray(enabledFile.readText())
        } catch (_: org.json.JSONException) {
            return // Preserve the original file for tML.
        }
        val remaining = (0 until selected.length()).map { selected.opt(it) as? String ?: return }.filter { it != ID }
        if (remaining.size != selected.length()) {
            ModRepository.write(enabledFile, JSONArray(remaining).toString(2))
        }
    }
}
