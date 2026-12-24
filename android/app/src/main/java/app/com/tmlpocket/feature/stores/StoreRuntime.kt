package app.com.tmlpocket.feature.stores

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import app.com.tmlpocket.R
import app.com.tmlpocket.core.platform.NativeCoreClr
import app.com.tmlpocket.core.platform.loadNativeLibrary
import app.com.tmlpocket.core.runtime.AssetBootstrap
import app.com.tmlpocket.core.runtime.DotnetRuntime
import app.com.tmlpocket.core.runtime.GameRuntime
import app.com.tmlpocket.feature.launcher.LauncherSettings
import java.io.File
import java.io.IOException
import java.util.UUID
import org.json.JSONObject

/** One managed host in the launcher process; SDL/CoreCLR game uses the :game process. */
internal object StoreRuntime {
    private val secret = UUID.randomUUID().toString() + UUID.randomUUID().toString()
    private var address: LocalSocketAddress? = null
    private var startedRuntime: DotnetRuntime? = null
    @Volatile private var failure: String? = null

    @Synchronized
    private fun ensureStarted(context: Context): LocalSocketAddress {
        address?.let { return it }
        val storeRuntime = AssetBootstrap.requireComponentRuntime(context)
        startedRuntime?.let { previous ->
            if (previous == storeRuntime) failure?.let { throw IOException(it) }
            throw IOException(LauncherSettings(context).localizedContext().getString(R.string.component_runtime_restart))
        }
        val endpoint = File(context.filesDir, "stores.sock")
        val ready = File(endpoint.absolutePath + ".ready")
        java.nio.file.Files.deleteIfExists(ready.toPath())
        startedRuntime = storeRuntime
        Thread(
                {
                    try {
                        val (runtime, launcher) = AssetBootstrap.prepareLauncher(context, storeRuntime)
                        loadNativeLibrary("main")
                        GameRuntime.loadAndroidCryptoProvider(runtime.absolutePath, storeRuntime)
                        for ((name, value) in
                            mapOf(
                                "HOME" to context.filesDir.absolutePath,
                                "TMPDIR" to context.cacheDir.absolutePath,
                                "DOTNET_SYSTEM_GLOBALIZATION_INVARIANT" to "1",
                                // tML initializes GameCulture for offline world and item metadata.
                                "DOTNET_SYSTEM_GLOBALIZATION_PREDEFINED_CULTURES_ONLY" to "0",
                            )) {
                            check(NativeCoreClr.nativeSetEnv(name, value) == 0)
                        }
                        val root = File(context.cacheDir, "store-downloads").apply { mkdirs() }
                        val result =
                            NativeCoreClr.nativeLaunch(
                                File(launcher, "Stores/MobileLauncher.Stores.dll").absolutePath,
                                arrayOf(root.absolutePath, secret, endpoint.absolutePath),
                                runtime.absolutePath,
                            )
                        failure = GameRuntime.componentFailure(context, storeRuntime, result) {
                            "商店运行时已退出（$result）：$it"
                        }
                    } catch (error: Throwable) {
                        failure = "商店运行时启动失败：${error.message}"
                    }
                },
                "managed-stores",
            )
            .apply {
                isDaemon = true
                start()
            }
        val deadline = SystemClock.elapsedRealtime() + 90_000
        while (SystemClock.elapsedRealtime() < deadline) {
            failure?.let { throw IOException(it) }
            if (ready.exists()) {
                ready.delete()
                return LocalSocketAddress(endpoint.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM)
                    .also { address = it }
            }
            Thread.sleep(80)
        }
        throw IOException("商店运行时准备超时，请重新打开启动器")
    }

    fun request(
        context: Context,
        method: String,
        params: JSONObject = JSONObject(),
        cancelled: () -> Boolean = { false },
        progress: (String, Int) -> Unit = { _, _ -> },
    ): Any {
        val endpoint = ensureStarted(context.applicationContext)
        val transferId = if (method in setOf("steam.download", "gog.download", "workshop.download", "gog.import"))
            UUID.randomUUID().toString() else null
        if (cancelled()) throw java.io.InterruptedIOException("操作已取消")
        LocalSocket().use { socket ->
            socket.connect(endpoint)
            val output = socket.outputStream.bufferedWriter(Charsets.UTF_8)
            output.write(
                JSONObject()
                    .put("secret", secret)
                    .put("method", method)
                    .put("transferId", transferId)
                    .put("params", params)
                    .toString()
            )
            output.newLine()
            output.flush()
            val input = socket.inputStream
            val poll = arrayOf(StructPollfd().apply {
                fd = socket.fileDescriptor
                events = OsConstants.POLLIN.toShort()
            })
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            val partial = java.io.ByteArrayOutputStream()
            val responseLimit = 2_000_000
            val deadline =
                SystemClock.elapsedRealtime() +
                    if (method.endsWith("download") || method == "gog.import") 7_500_000
                    else 120_000
            var cancelSent = false
            while (SystemClock.elapsedRealtime() < deadline) {
                if (cancelled() && !cancelSent) {
                    if (transferId == null) throw java.io.InterruptedIOException("操作已取消")
                    cancelSent = request(context, "cancel", JSONObject().put("transferId", transferId)) == true
                }
                val readyCount = try {
                    Os.poll(poll, 1000)
                } catch (e: ErrnoException) {
                    if (e.errno == OsConstants.EINTR) continue
                    throw e
                }
                if (readyCount == 0) continue
                val count = input.read(buffer)
                if (count < 0) throw IOException("商店连接已关闭，请重试")
                for (index in 0 until count) {
                    val byte = buffer[index].toInt()
                    if (byte != 10) {
                        partial.write(byte)
                        require(partial.size() <= responseLimit) { "运行时返回的数据过大" }
                        continue
                    }
                    val line = partial.toString("UTF-8")
                    partial.reset()
                    val response = JSONObject(line)
                    if (response.optString("event") == "progress") {
                        progress(response.optString("message"), response.optInt("progress", -1))
                    } else {
                        check(response.optBoolean("ok")) { response.optString("error", "商店操作失败") }
                        return response.opt("data") ?: true
                    }
                }
            }
            throw IOException("商店请求超时，请重试")
        }
    }
}
