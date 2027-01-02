package app.com.tmlpocket.core.ui

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import androidx.compose.ui.text.font.FontFamily
import java.io.File
import java.io.IOException

/** Manages launcher typography presets and user-imported TTF / OTF custom fonts. */
internal object LauncherFont {
    class InvalidFile(val messageKey: String) : IOException(messageKey)

    private const val MAX_FONT_BYTES = 16L * 1024 * 1024

    private data class CachedTypeface(
        val modified: Long,
        val length: Long,
        val typeface: Typeface,
        val family: FontFamily,
    )

    @Volatile private var cachedCustom: CachedTypeface? = null

    fun custom(context: Context): File = File(context.noBackupFilesDir, "launcher-font")

    fun import(context: Context, uri: Uri) {
        val dest = custom(context)
        val temp = File.createTempFile("launcher-font-", ".tmp", dest.parentFile)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException()
            input.use { src ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(16384)
                    var size = 0L
                    while (true) {
                        val read = src.read(buffer)
                        if (read < 0) break
                        size += read
                        if (size > MAX_FONT_BYTES) throw InvalidFile("Font file cannot exceed 16 MiB")
                        out.write(buffer, 0, read)
                    }
                }
            }
            if (temp.length() < 12L) throw InvalidFile("Choose a valid TTF or OTF font file")
            val valid = runCatching {
                val tf = Typeface.createFromFile(temp)
                tf != null && tf != Typeface.DEFAULT
            }.getOrDefault(false)
            // On some OEMs Typeface.createFromFile succeeds even if equal to default; verify magic header too.
            val headerOk = runCatching {
                temp.inputStream().use { s ->
                    val h = ByteArray(4)
                    if (s.read(h) != 4) return@use false
                    // TrueType (00 01 00 00 / 'true'), OpenType ('OTTO'), TrueType Collection ('ttcf')
                    (h[0] == 0.toByte() && h[1] == 1.toByte() && h[2] == 0.toByte() && h[3] == 0.toByte()) ||
                        String(h, Charsets.US_ASCII) in setOf("OTTO", "true", "ttcf")
                }
            }.getOrDefault(false)
            if (!headerOk && !valid) throw InvalidFile("Choose a valid TTF or OTF font file")

            android.system.Os.rename(temp.path, dest.path)
            cachedCustom = null
        } finally {
            temp.delete()
        }
    }

    fun clear(context: Context): Boolean {
        cachedCustom = null
        val file = custom(context)
        return !file.exists() || file.delete()
    }

    fun resolve(context: Context, style: String): FontFamily = when (style) {
        "sans" -> FontFamily.SansSerif
        "serif" -> FontFamily.Serif
        "mono" -> FontFamily.Monospace
        "cursive" -> FontFamily.Cursive
        "custom" -> loadCustom(context)?.family ?: FontFamily.Default
        else -> FontFamily.Default
    }

    fun resolveTypeface(context: Context, style: String, bold: Boolean): Typeface {
        val base = when (style) {
            "sans" -> Typeface.SANS_SERIF
            "serif" -> Typeface.SERIF
            "mono" -> Typeface.MONOSPACE
            "cursive" -> Typeface.create("cursive", Typeface.NORMAL)
            "custom" -> loadCustom(context)?.typeface ?: Typeface.DEFAULT
            else -> Typeface.DEFAULT
        }
        return if (bold) Typeface.create(base, Typeface.BOLD) else base
    }

    private fun loadCustom(context: Context): CachedTypeface? {
        val file = custom(context).takeIf(File::isFile) ?: return null
        val mod = file.lastModified()
        val len = file.length()
        cachedCustom?.let { if (it.modified == mod && it.length == len) return it }
        return runCatching {
            val tf = Typeface.createFromFile(file) ?: return@runCatching null
            val entry = CachedTypeface(mod, len, tf, FontFamily(tf))
            cachedCustom = entry
            entry
        }.getOrNull()
    }
}
