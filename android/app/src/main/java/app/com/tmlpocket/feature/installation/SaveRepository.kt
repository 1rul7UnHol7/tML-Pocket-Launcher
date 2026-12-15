package app.com.tmlpocket.feature.installation

import android.app.ActivityManager
import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** All operations perform disk I/O. Keep launch and instance selection disabled during a mutation. */
internal class SaveRepository(context: Context, private val storage: GameStorage = GameStorage(context)) {
    private val app = context.applicationContext

    fun list(kind: SaveKind): List<SaveEntry> = SaveFiles(storage.userData()).list(kind)

    fun importSelection(selected: List<File>, cancelled: () -> Boolean): Int {
        val data = storage.userData()
        checkReady(data)
        val individual = selected.filter { it.isFile && SaveKind.forFile(it.name) != null }
        if (individual.isEmpty()) return backups(data).importSelection(selected, cancelled)
        require(individual.size == selected.size) { "请将单独的存档文件与 ZIP 或文件夹分开导入。" }
        val documents = individual.map { file ->
            SaveDocument(file.name, file.length()) { Files.newInputStream(file.toPath(), NOFOLLOW_LINKS) }
        }
        return mutate(data) { files, ready ->
            files.importSelection(documents, cancelled, ready)
            documents.size
        }
    }

    fun importDocuments(kind: SaveKind, docs: List<SaveDocument>): Int {
        val data = storage.userData()
        checkReady(data)
        return mutate(data) { files, ready ->
            files.importFiles(kind, docs, ready)
        }
    }

    fun renamePlayer(entry: SaveEntry, newName: String) = mutate(storage.userData()) { files, ready ->
        require(entry.kind == SaveKind.PLAYER && entry in files.list(SaveKind.PLAYER)) { "存档已更改，请刷新后重新确认。" }
        PlayerDataReader.rename(entry.file, newName, ready)
    }

    fun renameWorld(entry: SaveEntry, newName: String) = mutate(storage.userData()) { files, ready ->
        require(entry.kind == SaveKind.WORLD && entry in files.list(SaveKind.WORLD)) { "存档已更改，请刷新后重新确认。" }
        WorldFile.rename(entry.file, newName, ready)
    }

    // Retire only this instance's old launcher stars after the game file is committed.
    fun migrateFavorites(data: File, kind: SaveKind) {
        val name = if (kind == SaveKind.PLAYER) "favorite_players" else "favorite_worlds"
        val prefs = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        val folder = File(data.canonicalFile, kind.folder)
        if (prefs.all.keys.none { File(it).parentFile == folder }) return
        mutate(data) { files, ready ->
            val keys = prefs.all.filter { (key, value) -> value == true && File(key).parentFile == folder }.keys
            val stars = files.list(kind).filter { it.file.absolutePath in keys }.associate { it.fileName to true }
            if (stars.isNotEmpty()) SaveFavorites(data).update(kind, stars, ready)
            val edit = prefs.edit()
            keys.forEach { edit.remove(it) }
            edit.commit()
        }
    }

    fun setFavorite(entry: SaveEntry, favorite: Boolean): Set<String> {
        val data = storage.userData()
        return mutate(data) { files, ready ->
            require(entry in files.list(entry.kind)) { "存档已更改，请刷新后重新确认。" }
            SaveFavorites(data).update(entry.kind, mapOf(entry.fileName to favorite), ready)
        }
    }

    fun deleteConfirmed(entries: List<SaveEntry>) {
        val data = storage.userData()
        mutate(data) { files, ready ->
            SaveFavorites(data).checkDeletable(entries)
            files.deleteConfirmed(entries, ready)
        }
    }

    private fun checkReady(data: File) {
        val processes = app.getSystemService(ActivityManager::class.java)?.runningAppProcesses
        check(processes != null && processes.none {
            it.processName == "${app.packageName}:game" || it.processName == "${app.packageName}:server"
        }) { "请先关闭游戏和服务器，再修改存档。" }
        check(storage.userData() == data) { "当前游戏实例已更改，请刷新后重试。" }
    }

    private fun backups(data: File) = SaveBackupRepository(data, File(storage.root(), "backups/${storage.instances().activeId()}"))

    private fun <T> mutate(data: File, action: (SaveFiles, () -> Unit) -> T): T {
        val ready = { checkReady(data) }
        ready()
        return backups(data).withSaveAccess { path -> runCatching { ready(); action(SaveFiles(path.toFile()), ready) } }.getOrThrow()
    }
}
