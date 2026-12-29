package app.com.tmlpocket.feature.stores.deck

import android.content.Context
import android.net.ConnectivityManager
import app.com.tmlpocket.R
import app.com.tmlpocket.core.platform.regionalReleaseSource
import app.com.tmlpocket.feature.settings.LauncherSettings
import app.com.tmlpocket.feature.releases.TmlReleaseClient.DownloadError
import app.com.tmlpocket.feature.releases.TmlReleaseClient.DownloadException
import java.io.IOException

internal class DeckMaintenance(private val context: Context) {
    private val storage = context.noBackupFilesDir
    private val disk = DeckStorage(storage, context.cacheDir)
    private val transaction = SteamClientTransaction(storage.resolve("steam-online/Steam"))

    enum class Task(val network: Boolean = false) {
        INSPECT, CHECK(true), UPDATE(true), REPAIR(true), ROLLBACK, CACHE, RUNTIME, BACKUP
    }

    data class Result(val usage: DeckStorage.Usage, val update: SteamManifest?, val onlineInstalled: Boolean)

    fun run(task: Task, update: SteamManifest?, report: (Long, Long) -> Unit): Result = withDeckLock(storage) {
        if (task.network && LauncherSettings(context).read().optBoolean("wifiOnly") &&
            context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered != false) {
            throw MeteredDeckNetwork()
        }
        val download by lazy {
            DeckDownload(storage, source = SteamTransfers(context.regionalReleaseSource()), progress = report)
        }
        var available: SteamManifest? = null
        when (task) {
            Task.INSPECT -> Unit
            Task.CHECK -> {
                val latest = download.latest()
                if (latest.version.toLong() > (transaction.version()?.toLongOrNull() ?: 0)) available = latest
            }
            Task.UPDATE -> download.update(requireNotNull(update))
            Task.REPAIR -> download.repair()
            Task.ROLLBACK -> transaction.rollback()
            Task.CACHE -> disk.clearDownloads()
            Task.RUNTIME -> disk.removeRuntime()
            Task.BACKUP -> disk.clearBackup()
        }
        Result(disk.usage(), available, SteamOnlineInstall.ready(SteamOnlineInstall.directory(storage)))
    }
}

private class MeteredDeckNetwork : IOException()

internal fun Context.deckFailure(error: Exception): String = when (error) {
    is DeckGraphicsFailure -> getString(R.string.deck_graphics_failed)
    is DeckBusy -> getString(R.string.deck_busy)
    is MeteredDeckNetwork -> getString(R.string.deck_wifi)
    is SteamVersionUnavailable -> getString(R.string.deck_no_manifest)
    is DeckSpaceRequired -> getString(R.string.deck_space)
    is DownloadException -> getString(when (error.reason) {
        DownloadError.STORAGE -> R.string.deck_storage_failure
        DownloadError.DIGEST, DownloadError.VALIDATION -> R.string.deck_invalid
        else -> R.string.deck_network
    })
    is java.net.SocketTimeoutException, is java.net.UnknownHostException, is java.net.ConnectException ->
        getString(R.string.deck_network)
    is java.nio.file.FileSystemException -> getString(R.string.deck_storage_failure)
    else -> getString(R.string.deck_error)
}

internal fun Context.deckProgress(sample: DeckProgress.Sample): String {
    val text = getString(R.string.deck_progress, sample.done shr 20, sample.total shr 20)
    if (sample.bytesPerSecond <= 0 || sample.done == sample.total) return text
    return text + "\n" + getString(R.string.deck_rate, sample.bytesPerSecond / 1048576.0, sample.secondsLeft)
}
