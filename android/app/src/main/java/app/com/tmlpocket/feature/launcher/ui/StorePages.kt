package app.com.tmlpocket.feature.launcher.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

internal fun JSONArray?.storeStrings(): List<String> =
    if (this == null) emptyList() else List(length()) { optString(it) }.filter(String::isNotBlank)

private val workshopImages =
    object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

@Composable
internal fun StoreImage(
    address: String,
    description: String?,
    modifier: Modifier,
    placeholder: @Composable () -> Unit = {},
) = StoreImage(address, description, modifier, ContentScale.Crop, placeholder)

@Composable
internal fun StoreImage(
    address: String,
    description: String?,
    modifier: Modifier,
    contentScale: ContentScale,
    placeholder: @Composable () -> Unit = {},
) {
    key(address) {
        val bitmap by produceState<Bitmap?>(null, address) {
            if (address.isNotEmpty()) {
                value = withContext(Dispatchers.IO) {
                    workshopImages.get(address) ?: runCatching {
                        val bytes =
                            if (address.startsWith("data:image/jpeg;base64,") && address.length <= 200_000) {
                                Base64.decode(address.substringAfter(','), Base64.DEFAULT)
                            } else {
                                SteamWorkshopPreview.load(address) ?: return@runCatching null
                            }
                        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                        if (options.outWidth !in 1..16384 || options.outHeight !in 1..16384) {
                            return@runCatching null
                        }
                        options.inJustDecodeBounds = false
                        options.inSampleSize = 1
                        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 960) {
                            options.inSampleSize *= 2
                        }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.also {
                            workshopImages.put(address, it)
                        }
                    }.getOrNull()
                }
            }
        }
        if (bitmap == null) placeholder()
        bitmap?.let {
            Image(it.asImageBitmap(), description, modifier, contentScale = contentScale)
        }
    }
}
