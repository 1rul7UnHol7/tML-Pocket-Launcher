package app.com.tmlpocket.feature.launcher.requests

import app.com.tmlpocket.feature.files.FileBrowserAccess
import app.com.tmlpocket.feature.installation.domain.SaveBackupRepository
import java.io.File
import org.json.JSONObject

internal fun runBackup(
    name: String,
    params: JSONObject,
    backups: SaveBackupRepository,
    fileBrowser: FileBrowserAccess,
    cancelled: () -> Boolean,
): Any? = when (name) {
    "backups.list" -> backups.list()
    "backups.create" -> backups.create(cancelled)
    "backups.delete" -> { backups.delete(params.getString("id")); true }
    "backups.restore" -> backups.restore(params.getString("id"), cancelled)
    "backups.import" -> {
        val selected = fileBrowser.repository().selection("backup-import", params.getJSONArray("files"))
        val count = backups.importSelection(selected, cancelled)
        JSONObject().put("files", count)
    }
    "backups.exportCurrent" -> {
        val directory = fileBrowser.repository().exportDirectory(params.getString("root"), params.getString("path"))
        val saved = backups.exportToDirectory(directory, cancelled)
        JSONObject().put("name", saved.name).put("path", saved.absolutePath)
    }
    "backups.export" -> {
        val destination = fileBrowser.repository().resolve(params.getString("root"), params.getString("path"), true)
        val filename = params.getString("name")
        require(filename.length in 1..128 && filename.endsWith(".zip", true) &&
            filename.none { it.code < 32 || it in "\\/:*?\"<>|" } && !filename.startsWith('.') && !filename.endsWith(' ')) { "Enter a valid ZIP file name." }
        val target = File(destination, filename)
        val source = backups.archive(params.getString("id"))
        java.nio.file.Files.newOutputStream(target.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW).use { output ->
            try {
                source.inputStream().use { input ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        check(!cancelled()) { "Export canceled." }
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            } catch (failure: Throwable) { target.delete(); throw failure }
        }
        true
    }
    else -> error("Unknown launcher action: $name")
}
