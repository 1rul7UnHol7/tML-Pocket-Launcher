package app.com.tmlpocket.feature.stores

import android.content.Context
import java.io.File
import org.json.JSONObject

internal class StoreRepository(private val context: Context) {
    private val credentials = StoreCredentials(context)
    private val restoreLock = Any()
    @Volatile private var attemptedRestore = false

    fun request(
        method: String,
        params: JSONObject,
        cancelled: () -> Boolean = { false },
        progress: (String, Int) -> Unit = { _, _ -> },
    ): Any {
        // A guest opening Home should not have to start the managed store runtime.
        if (method == "profiles" && !attemptedRestore && !credentials.hasSavedAccount()) {
            return JSONObject().apply {
                put("gog", JSONObject().put("phase", "signedOut"))
            }
        }
        if (method == "status" || method == "profiles") {
            synchronized(restoreLock) {
                if (!attemptedRestore) {
                    attemptedRestore = true
                    credentials.read("gog")?.let {
                        runCatching { sanitize(StoreRuntime.request(context, "gog.restore", it)) }
                    }
                }
            }
        }
        val result = StoreRuntime.request(context, method, params, cancelled, progress)
        if (method == "gog.logout") credentials.clear("gog")
        return sanitize(result)
    }

    private fun sanitize(value: Any): Any {
        if (value is JSONObject) {
            value.optJSONObject("gog")?.let {
                it.optJSONObject("credentials")?.let { token -> credentials.save("gog", token) }
                it.remove("credentials")
            }
            // A direct GOG login response also contains a private refresh token.
            value.optJSONObject("credentials")?.let { credentials.save("gog", it) }
            value.remove("credentials")
        }
        return value
    }

    fun downloadedArchive(result: Any): File {
        val path = (result as JSONObject).getString("archive")
        val root = File(context.cacheDir, "store-downloads").canonicalFile
        val file = File(path).canonicalFile
        require(file.parentFile == root && file.extension == "zip" && file.isFile) { "Invalid store download path." }
        return file
    }

    fun importGog(file: File, cancelled: () -> Boolean, progress: (String, Int) -> Unit): File {
        val root = File(context.cacheDir, "store-downloads").apply { mkdirs() }
        val input = File(root, "import-${java.util.UUID.randomUUID()}.sh")
        java.nio.file.Files.move(file.toPath(), input.toPath())
        return try {
            downloadedArchive(
                request("gog.import", JSONObject().put("file", input.name), cancelled, progress)
            )
        } finally {
            input.delete()
        }
    }
}
