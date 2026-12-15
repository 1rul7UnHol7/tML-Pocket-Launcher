package app.com.tmlpocket.feature.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun wallpaperBitmap(version: Int, maxSide: Int): Bitmap? {
    val ctx = LocalContext.current
    return produceState<Bitmap?>(null, version, maxSide) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val uri =
                    ctx.getSharedPreferences(
                        "launcher-wallpaper",
                        Context.MODE_PRIVATE,
                    )
                        .getString("image", null)
                        ?.let(Uri::parse)
                fun openImage() =
                    if (uri != null)
                        ctx.contentResolver.openInputStream(uri)
                    else
                        File(ctx.noBackupFilesDir, "legacy-wallpaper-image")
                            .takeIf { it.isFile }
                            ?.inputStream()
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                openImage()?.use { BitmapFactory.decodeStream(it, null, options) }
                options.inJustDecodeBounds = false
                while (
                    maxOf(options.outWidth, options.outHeight) /
                        options.inSampleSize.coerceAtLeast(1) > maxSide
                ) options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
                openImage()?.use { BitmapFactory.decodeStream(it, null, options) }
            }.getOrNull()
        }
    }.value
}
