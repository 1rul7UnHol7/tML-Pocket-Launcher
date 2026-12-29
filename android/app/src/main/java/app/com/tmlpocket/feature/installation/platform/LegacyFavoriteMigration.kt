package app.com.tmlpocket.feature.installation.platform

import android.app.ActivityManager
import android.content.Context
import app.com.tmlpocket.feature.installation.domain.LegacyFavoriteFile
import app.com.tmlpocket.feature.installation.domain.SaveKind
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** All operations perform disk I/O. Keep launch and instance selection disabled during a mutation. */
internal class LegacyFavoriteMigration(context: Context, private val storage: GameStorage = GameStorage(context)) {
    private val app = context.applicationContext

    // Retire only this instance's old launcher stars after the game file is committed.
    fun migrateFavorites(data: File, kind: SaveKind) {
        val name = if (kind == SaveKind.PLAYER) "favorite_players" else "favorite_worlds"
        val prefs = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        val folder = File(data.canonicalFile, kind.folder)
        if (prefs.all.keys.none { File(it).parentFile == folder }) return
        mutate(data) { ready ->
            val keys = prefs.all.filter { (key, value) -> value == true && File(key).parentFile == folder }.keys
            val stars = keys.map(::File).filter {
                it.name.endsWith(".${kind.primary}", true) && Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS)
            }.associate { it.name to true }
            if (stars.isNotEmpty()) LegacyFavoriteFile(data).update(kind, stars, ready)
            val edit = prefs.edit()
            keys.forEach { edit.remove(it) }
            edit.commit()
        }
    }

    private fun checkReady(data: File) {
        val processes = app.getSystemService(ActivityManager::class.java)?.runningAppProcesses
        check(processes != null && processes.none {
            it.processName == "${app.packageName}:game" || it.processName == "${app.packageName}:server"
        }) { "Close the game and server before editing saves." }
        check(storage.userData() == data) { "The game instance changed. Refresh and try again." }
    }

    private fun backups(data: File) = androidSaveBackups(data, File(storage.root(), "backups/${storage.instances().activeId()}"))

    private fun <T> mutate(data: File, action: (() -> Unit) -> T): T {
        val ready = { checkReady(data) }
        ready()
        return backups(data).withSaveAccess { runCatching { ready(); action(ready) } }.getOrThrow()
    }
}
