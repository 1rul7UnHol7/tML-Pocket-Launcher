package app.com.tmlpocket.feature.launcher

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/** Imports and plays custom MP3 / MP4 / OGG / M4A / WAV background music during loading. */
internal object LoadingAudio {
    class InvalidFile(val messageKey: String) : IOException(messageKey)

    private const val MAX_AUDIO_BYTES = 64L * 1024 * 1024

    fun custom(context: Context): File = File(context.noBackupFilesDir, "launch-audio")

    fun import(context: Context, uri: Uri) {
        val dest = custom(context)
        val temp = File.createTempFile("launch-audio-", ".tmp", dest.parentFile)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException()
            input.use { src ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(32768)
                    var size = 0L
                    while (true) {
                        val read = src.read(buffer)
                        if (read < 0) break
                        size += read
                        if (size > MAX_AUDIO_BYTES) throw InvalidFile("Audio file must be 64 MiB or smaller")
                        out.write(buffer, 0, read)
                    }
                }
            }
            // Validate playable audio track (works for MP3, MP4 video audio tracks, OGG, M4A, WAV, etc.)
            val hasAudio = MediaMetadataRetriever().let { retriever ->
                try {
                    FileInputStream(temp).use { retriever.setDataSource(it.fd) }
                    val flag = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                    val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    flag == "yes" && duration > 0L
                } catch (_: Exception) {
                    false
                } finally {
                    runCatching { retriever.release() }
                }
            }
            if (!hasAudio) throw InvalidFile("Choose an MP3, MP4, OGG, M4A, or WAV file with an audio track")

            val probe = MediaPlayer()
            try {
                FileInputStream(temp).use { probe.setDataSource(it.fd) }
                probe.prepare()
            } catch (_: Exception) {
                throw InvalidFile("Could not decode this audio file")
            } finally {
                runCatching { probe.release() }
            }

            android.system.Os.rename(temp.path, dest.path)
        } finally {
            temp.delete()
        }
    }
}

/** Lightweight MediaPlayer wrapper with clean pause/resume and smooth fade-out release. */
internal class LoadingMusicPlayer(
    context: Context,
    initialVolume: Float,
    private val startPositionMs: Int = 0,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var currentVolume = initialVolume.coerceIn(0f, 1f)
    private var prepared = false
    private var paused = false
    private var fading = false
    private var released = false

    val isFading: Boolean
        get() = fading

    fun currentPositionMs(): Int =
        if (prepared && !released) runCatching { player?.currentPosition ?: 0 }.getOrDefault(0) else 0

    init {
        val file = LoadingAudio.custom(context).takeIf(File::isFile)
        if (file != null && currentVolume > 0.001f) {
            val mp = MediaPlayer()
            try {
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                FileInputStream(file).use { mp.setDataSource(it.fd) }
                mp.isLooping = true
                mp.setOnPreparedListener {
                    prepared = true
                    if (!released && !fading) {
                        runCatching { it.setVolume(currentVolume, currentVolume) }
                        if (startPositionMs > 0) {
                            runCatching { it.seekTo(startPositionMs) }
                        }
                        if (!paused) {
                            runCatching { it.start() }
                                .onFailure { err -> android.util.Log.w("tMLPocketAudio", "Loading music start failed", err) }
                        }
                    }
                }
                mp.setOnErrorListener { _, what, extra ->
                    android.util.Log.w("tMLPocketAudio", "Loading music MediaPlayer error what=$what extra=$extra")
                    releaseNow()
                    true
                }
                mp.prepareAsync()
                player = mp
            } catch (err: Exception) {
                android.util.Log.w("tMLPocketAudio", "Loading music init failed", err)
                runCatching { mp.release() }
            }
        }
    }

    fun setVolume(volume: Float) {
        currentVolume = volume.coerceIn(0f, 1f)
        if (prepared && !fading && !released) {
            runCatching { player?.setVolume(currentVolume, currentVolume) }
        }
    }

    fun pause() {
        if (released || fading) return
        paused = true
        if (prepared) {
            runCatching { if (player?.isPlaying == true) player?.pause() }
        }
    }

    fun resume() {
        if (released || fading) return
        paused = false
        if (prepared) {
            runCatching {
                player?.setVolume(currentVolume, currentVolume)
                if (player?.isPlaying == false) player?.start()
            }
        }
    }

    fun fadeOutAndRelease(durationMs: Long = 360L) {
        if (released || fading) return
        val mp = player ?: run {
            released = true
            return
        }
        if (!prepared) {
            releaseNow()
            return
        }
        fading = true
        val startVol = currentVolume
        val steps = 12
        val intervalMs = (durationMs / steps).coerceAtLeast(16L)
        var step = 0
        val tick = object : Runnable {
            override fun run() {
                if (released) return
                step++
                val remaining = (1f - step.toFloat() / steps).coerceAtLeast(0f)
                val v = startVol * remaining * remaining
                runCatching { mp.setVolume(v, v) }
                if (step >= steps) {
                    releaseNow()
                } else {
                    handler.postDelayed(this, intervalMs)
                }
            }
        }
        handler.post(tick)
    }

    fun releaseNow() {
        if (released) return
        released = true
        val wasPrepared = prepared
        prepared = false
        handler.removeCallbacksAndMessages(null)
        val mp = player
        player = null
        if (mp != null) {
            if (wasPrepared) runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
    }
}
