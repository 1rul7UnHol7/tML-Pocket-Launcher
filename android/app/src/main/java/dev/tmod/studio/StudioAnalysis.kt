package dev.tmod.studio

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Binder
import android.os.IBinder
import android.os.Process
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import app.com.tmlpocket.core.platform.NativeCoreClr
import app.com.tmlpocket.core.runtime.AssetBootstrap
import app.com.tmlpocket.core.runtime.GameRuntime
import app.com.tmlpocket.feature.installation.GamePackageInstaller
import app.com.tmlpocket.feature.installation.GameStorage
import app.com.tmlpocket.feature.launcher.LauncherSettings
import app.com.tmlpocket.feature.mods.ModDevelopmentPack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private const val endpointName = "studio-language.sock"

class StudioAnalysisService : Service() {
    override fun onCreate() {
        super.onCreate()
        val endpoint = File(cacheDir, endpointName)
        File(cacheDir, "$endpointName.ready").delete()
        Thread(null, {
            try {
                val storage = GameStorage(this)
                val game = GamePackageInstaller(storage.packageRoot).compilerRoot(storage.instances().versionId())
                    ?: error("当前实例缺少 tModLoader")
                val preferredMajor = runCatching { LauncherSettings(this).read().optString("dotnetRuntime") }.getOrDefault("")
                val runtime = AssetBootstrap.requireInstalledRuntime(this, preferredMajor)
                val (dotnet, host) = AssetBootstrap.prepareLauncher(this, runtime)
                val pack = ModDevelopmentPack(filesDir)
                val framework = if (pack.installed) pack.references else File(dotnet, "shared/Microsoft.NETCore.App/${runtime.version}")
                System.loadLibrary("main")
                GameRuntime.loadAndroidCryptoProvider(dotnet.absolutePath, runtime)
                for ((name, value) in mapOf("TML_STUDIO_ANALYSIS" to "1", "DOTNET_ROOT" to dotnet.absolutePath,
                    "DOTNET_EnableDiagnostics" to "0", "TMPDIR" to cacheDir.absolutePath)) {
                    check(NativeCoreClr.nativeSetEnv(name, value) == 0)
                }
                val result = NativeCoreClr.nativeLaunch(File(host, "MobileLauncher.Host.dll").absolutePath,
                    arrayOf(game.absolutePath, framework.absolutePath, endpoint.absolutePath), dotnet.absolutePath)
                error("语言服务退出 ($result) ${NativeCoreClr.nativeLastError()}")
            } catch (failure: Throwable) {
                android.util.Log.w("StudioAnalysis", "启动语言服务失败", failure)
                File(cacheDir, "$endpointName.ready").writeText(failure.localizedMessage ?: "语言服务不可用")
            }
        }, "StudioAnalysis", GameRuntime.THREAD_STACK_BYTES).start()
    }
    override fun onBind(intent: Intent) = Binder()
    override fun onDestroy() {
        super.onDestroy()
        android.os.Handler(mainLooper).post { Process.killProcess(Process.myPid()) }
    }
}

internal data class BufferAnalysis(val path: String, val text: String, val cursor: Int,
    val issues: List<StudioIssue>, val suggestions: List<String>)

@Composable
internal fun AnalyzeBuffer(model: StudioModel) {
    val context = LocalContext.current.applicationContext
    var connected by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) { connected = true }
            override fun onServiceDisconnected(name: ComponentName) { connected = false; model.analysis = null }
        }
        val bound = context.bindService(Intent(context, StudioAnalysisService::class.java), connection, Context.BIND_AUTO_CREATE)
        onDispose { if (bound) context.unbindService(connection) }
    }
    var ready by remember(connected) { mutableStateOf(false) }
    LaunchedEffect(connected) {
        if (!connected) return@LaunchedEffect
        val signal = File(context.cacheDir, "$endpointName.ready")
        val status = withContext(Dispatchers.IO) {
            while (!signal.isFile) delay(150)
            signal.readText()
        }
        ready = status.isEmpty()
        if (!ready) model.message = "实时 C# 分析不可用 · $status"
    }
    val tab = model.active
    val text = tab?.value?.text
    val cursor = tab?.value?.selection?.end ?: 0
    LaunchedEffect(ready, tab, text, cursor) {
        if (!ready || tab == null || text == null || !tab.name.endsWith(".cs", true)) return@LaunchedEffect
        delay(250)
        try {
            val analysis = withContext(Dispatchers.IO) {
                LocalSocket().use { socket ->
                    socket.connect(LocalSocketAddress(File(context.cacheDir, endpointName).absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
                    socket.soTimeout = 12000
                    val request = JSONObject().put("text", text).put("cursor", cursor)
                    socket.outputStream.write((request.toString() + "\n").toByteArray())
                    socket.shutdownOutput()
                    val result = JSONObject(socket.inputStream.bufferedReader().use { it.readText() })
                    val issues = result.getJSONArray("issues")
                    val suggestions = result.getJSONArray("suggestions")
                    BufferAnalysis(tab.path, text, cursor, List(issues.length()) { index ->
                        val entry = issues.getJSONObject(index)
                        StudioIssue(tab.path, entry.getInt("line"), entry.getInt("column"), entry.getString("code"),
                            entry.getString("message"), false, entry.getInt("length"))
                    }, List(suggestions.length()) { suggestions.getString(it) })
                }
            }
            model.analysis = analysis
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (failure: Exception) { android.util.Log.w("StudioAnalysis", "读取分析结果失败", failure) }
    }
}
