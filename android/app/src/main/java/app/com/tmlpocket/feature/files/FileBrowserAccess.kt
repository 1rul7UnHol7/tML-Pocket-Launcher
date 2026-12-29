package app.com.tmlpocket.feature.files

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.util.Base64
import app.com.tmlpocket.feature.installation.platform.hasSharedStorageAccess
import java.io.ByteArrayOutputStream
import org.json.JSONObject

internal class FileBrowserAccess(private val context: Context) {
    fun granted(): Boolean = hasSharedStorageAccess(context)

    fun requestPermission(activity: Activity, requestCode: Int) {
        if (granted()) return
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${activity.packageName}")))
            } catch (_: ActivityNotFoundException) {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            activity.requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE), requestCode)
        }
    }

    private fun availableRoots(): List<BrowserRoot> = buildList {
        context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)?.let {
            if (it.isDirectory || it.mkdirs()) add(BrowserRoot("launcher", "Launcher files", it))
        }
        if (granted()) {
            @Suppress("DEPRECATION") val primary = Environment.getExternalStorageDirectory()
            if (primary.isDirectory) add(BrowserRoot("storage", "Internal storage", primary, true))
            context.getExternalFilesDirs(null).filterNotNull().forEachIndexed { index, file ->
                if (Environment.isExternalStorageRemovable(file)) {
                    val volume = file.parentFile?.parentFile?.parentFile?.parentFile
                    if (volume?.isDirectory == true)
                        add(BrowserRoot("volume-$index", "External storage ${index + 1}", volume, true))
                }
            }
        }
    }

    fun repository() = FileBrowserRepository(availableRoots())

    fun status(): JSONObject =
        JSONObject()
            .put("granted", granted())
            .put("roots", repository().roots())
            .put("restricted", "Android protects Android/data and Android/obb. Place files for import in Download or Documents.")

    fun image(params: JSONObject): JSONObject {
        val file = repository().selection("image", org.json.JSONArray().put(params)).single()
        require(file.length() in 1..10L * 1024 * 1024) { "Select an image up to 10 MB" }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        require(
            options.outWidth in 1..16384 &&
                options.outHeight in 1..16384 &&
                options.outWidth.toLong() * options.outHeight <= 64_000_000
        ) {
            "The image is too large or has an invalid format"
        }
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1600) options
            .inSampleSize *= 2
        options.inJustDecodeBounds = false
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, options) ?: error("Could not decode the image")
        val bytes =
            try {
                ByteArrayOutputStream().use { output ->
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output)) { "Could not process the image" }
                    require(output.size() <= 1_500_000) { "The processed image is still too large. Select a smaller image" }
                    output.toByteArray()
                }
            } finally {
                bitmap.recycle()
            }
        return JSONObject()
            .put("data", "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP))
    }
}
