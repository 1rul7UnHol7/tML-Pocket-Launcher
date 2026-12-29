package app.com.tmlpocket.feature.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.system.Os
import app.com.tmlpocket.BuildConfig
import app.com.tmlpocket.R
import java.io.File
import java.io.IOException

/** Manages the TMLP Android home-screen icon preset (via activity-alias) and optional custom in-app icon. */
internal object LauncherAppIcon {
    class InvalidFile(val messageKey: String) : IOException(messageKey)

    const val PREVIEW = "preview"
    const val CLASSIC = "classic"

    private const val ALIAS_PREVIEW = "app.com.tmlpocket.feature.launcher.ui.MainActivityAliasPreview"
    private const val ALIAS_CLASSIC = "app.com.tmlpocket.feature.launcher.ui.MainActivityAliasClassic"
    private const val MAX_ICON_BYTES = 8L * 1024 * 1024
    private const val MAX_ICON_DIM = 512

    private data class CachedBitmap(
        val modified: Long,
        val length: Long,
        val bitmap: Bitmap,
    )

    @Volatile private var cachedCustom: CachedBitmap? = null

    fun defaultPreset(): String = if (BuildConfig.IS_PREVIEW) PREVIEW else CLASSIC

    fun resolvePreset(raw: String?): String = when (raw) {
        PREVIEW -> PREVIEW
        CLASSIC -> CLASSIC
        else -> defaultPreset()
    }

    private fun presetFile(context: Context): File = File(context.noBackupFilesDir, "launcher-icon-preset")

    fun readSavedPreset(context: Context): String = runCatching {
        val file = presetFile(context)
        if (file.isFile) {
            return resolvePreset(file.readText().trim())
        }
        val raw = LauncherSettings(context.applicationContext).read().optString("launcherIcon", "")
        resolvePreset(raw)
    }.getOrDefault(defaultPreset())

    fun inAppDrawableRes(preset: String): Int =
        if (resolvePreset(preset) == PREVIEW) R.drawable.launcher_pocket_launcher_preview
        else R.drawable.launcher_pocket_launcher

    fun foregroundDrawableRes(preset: String): Int =
        if (resolvePreset(preset) == PREVIEW) R.drawable.pocket_launcher_preview_foreground
        else R.drawable.pocket_launcher_foreground

    fun mipmapRes(preset: String): Int =
        if (resolvePreset(preset) == PREVIEW) R.mipmap.ic_launcher_preview
        else R.mipmap.ic_launcher_classic

    fun custom(context: Context): File = File(context.noBackupFilesDir, "launcher-icon.png")

    fun loadCustomBitmap(context: Context): Bitmap? {
        val file = custom(context)
        if (!file.isFile) {
            cachedCustom = null
            return null
        }
        val modified = file.lastModified()
        val length = file.length()
        cachedCustom?.let { cached ->
            if (cached.modified == modified && cached.length == length && !cached.bitmap.isRecycled) {
                return cached.bitmap
            }
        }
        val decoded = runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() ?: return null
        cachedCustom = CachedBitmap(modified, length, decoded)
        return decoded
    }

    fun importCustom(context: Context, uri: Uri) {
        val dest = custom(context)
        val rawTemp = File.createTempFile("launcher-icon-raw-", ".tmp", dest.parentFile)
        val outTemp = File.createTempFile("launcher-icon-out-", ".png", dest.parentFile)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException()
            input.use { src ->
                rawTemp.outputStream().use { out ->
                    val buffer = ByteArray(16384)
                    var size = 0L
                    while (true) {
                        val read = src.read(buffer)
                        if (read < 0) break
                        size += read
                        if (size > MAX_ICON_BYTES) throw InvalidFile("Icon file cannot exceed 8 MiB")
                        out.write(buffer, 0, read)
                    }
                }
            }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(rawTemp.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                throw InvalidFile("Choose a valid PNG, JPEG, or WebP image")
            }

            var sampleSize = 1
            while (bounds.outWidth / (sampleSize * 2) >= MAX_ICON_DIM && bounds.outHeight / (sampleSize * 2) >= MAX_ICON_DIM) {
                sampleSize *= 2
            }
            val decoded = BitmapFactory.decodeFile(rawTemp.path, BitmapFactory.Options().apply { inSampleSize = sampleSize })
                ?: throw InvalidFile("Choose a valid PNG, JPEG, or WebP image")

            val finalBitmap = try {
                val maxSide = maxOf(decoded.width, decoded.height)
                if (maxSide > MAX_ICON_DIM) {
                    val scale = MAX_ICON_DIM.toFloat() / maxSide
                    val w = (decoded.width * scale).toInt().coerceAtLeast(1)
                    val h = (decoded.height * scale).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(decoded, w, h, true)
                } else {
                    decoded
                }
            } finally {
                // Recycled below if a new scaled bitmap was allocated.
            }

            try {
                outTemp.outputStream().use { out ->
                    if (!finalBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        throw IOException("Failed to encode icon PNG")
                    }
                }
            } finally {
                if (finalBitmap !== decoded) finalBitmap.recycle()
                decoded.recycle()
            }

            Os.rename(outTemp.path, dest.path)
            cachedCustom = null
        } finally {
            rawTemp.delete()
            outTemp.delete()
        }
    }

    fun clearCustom(context: Context): Boolean {
        cachedCustom = null
        val file = custom(context)
        return !file.exists() || file.delete()
    }

    /** Switches Android launcher activity-alias so the home-screen / app-drawer icon updates. */
    fun applyLauncherAlias(context: Context, preset: String): Boolean {
        val target = resolvePreset(preset)
        runCatching { presetFile(context).writeText(target) }
        return runCatching {
            val pm = context.packageManager
            val pkg = context.packageName
            val enableName = if (target == PREVIEW) ALIAS_PREVIEW else ALIAS_CLASSIC
            val disableName = if (target == PREVIEW) ALIAS_CLASSIC else ALIAS_PREVIEW
            val enableComp = ComponentName(pkg, enableName)
            val disableComp = ComponentName(pkg, disableName)

            val enableState = pm.getComponentEnabledSetting(enableComp)
            val disableState = pm.getComponentEnabledSetting(disableComp)
            val alreadyDefaultMatch =
                enableState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT &&
                    disableState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT &&
                    target == defaultPreset()
            if (alreadyDefaultMatch ||
                (enableState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED &&
                    disableState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
            ) {
                return true
            }

            // Enable the target alias BEFORE disabling the old alias so the app never has 0 launcher entries.
            pm.setComponentEnabledSetting(
                enableComp,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
            pm.setComponentEnabledSetting(
                disableComp,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
            true
        }.getOrDefault(false)
    }
}
