package app.com.tmlpocket.feature.launcher.ui

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.File
import java.util.UUID

/** Only the selected document is copied. The private copy can be reopened for native playback. */
internal class WallpaperVideo(private val context: Context) {
    private val directory = File(context.noBackupFilesDir, "wallpaper")
    private val selected = context.getSharedPreferences("wallpaper-video", Context.MODE_PRIVATE)

    fun importDocument(uri: Uri) {
        require(uri.scheme == "content")
        directory.mkdirs()
        val next = File(directory, UUID.randomUUID().toString())
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                next.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= 512L * 1024 * 1024) { "Choose a video no larger than 512 MB." }
                        output.write(buffer, 0, count)
                    }
                }
            }
            require(next.length() > 0) { "The video file is empty. Choose another file." }
            val extractor = MediaExtractor()
            val hasVideoTrack = try {
                next.inputStream().use { stream ->
                    extractor.setDataSource(stream.fd, 0, next.length())
                    (0 until extractor.trackCount).any { track ->
                        extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
                    }
                }
            } finally { extractor.release() }
            require(hasVideoTrack) { "No video track found. Choose a local video file." }
            val metadata = MediaMetadataRetriever()
            val detected = try {
                runCatching {
                    next.inputStream().use { stream ->
                        metadata.setDataSource(stream.fd, 0, next.length())
                        metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                    }
                }.getOrNull()
            } finally { metadata.release() }
            val mime = listOf(detected, context.contentResolver.getType(uri)).firstOrNull {
                it != null && it.startsWith("video/") && it != "video/*"
            } ?: "application/octet-stream"
            synchronized(lock) {
                val old = selected.getString("file", null)
                check(selected.edit().putString("file", next.name).putString("mime", mime).commit())
                old?.let { File(directory, it).delete() }
            }
        } catch (error: Exception) {
            next.delete()
            throw error
        }
    }

    fun currentFile(): File? = synchronized(lock) {
        selected.getString("file", null)?.let { File(directory, it) }?.takeIf { it.isFile && it.length() > 0 }
    }

    fun remove() = synchronized(lock) {
        val old = selected.getString("file", null)
        check(selected.edit().clear().commit())
        old?.let { File(directory, it).delete() }
        true
    }

    companion object { private val lock = Any() }
}
