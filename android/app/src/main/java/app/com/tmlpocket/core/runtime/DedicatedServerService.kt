package app.com.tmlpocket.core.runtime

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.os.ResultReceiver
import android.system.Os
import android.util.Log
import app.com.tmlpocket.core.platform.NativeCoreClr
import app.com.tmlpocket.core.platform.loadNativeLibrary
import app.com.tmlpocket.feature.settings.LauncherAppIcon
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.system.exitProcess

class DedicatedServerService : Service() {
    private var running = false

    override fun onBind(intent: Intent): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val reply = intent?.getParcelableExtra<ResultReceiver>("reply")
        val owner = intent?.extras?.getBinder("owner")
        val args = intent?.getStringArrayExtra("args")
        val environment = intent?.getBundleExtra("environment")
        if (running || owner == null || args == null || args.firstOrNull() != "-server" ||
            environment == null || !tryPromoteToForeground()
        ) {
            reply?.send(-1, null)
            if (!running) stopSelf(startId)
            return START_NOT_STICKY
        }
        running = true
        val thread = Thread(null, {
            val result = runCatching {
                environment.keySet().forEach { key -> Os.setenv(key, environment.getString(key)!!, true) }
                loadNativeLibrary("SDL3")
                loadNativeLibrary("SDL2_compat")
                loadNativeLibrary("FAudio_sdl3")
                loadNativeLibrary("FNA3D_sdl3")
                loadNativeLibrary("theorafile")
                loadNativeLibrary("main")
                System.load(requireNotNull(Os.getenv("TML_SERVER_CRYPTO")))
                check(NativeCoreClr.nativeChdir(requireNotNull(Os.getenv("TML_ANDROID_GAME_ROOT"))) == 0)
                // Before a client joins there is no socket disconnect to trigger tML's autoshutdown.
                owner.linkToDeath({ NativeCoreClr.nativeSetEnv("TML_SERVER_OWNER_EXITED", "1") }, 0)
                reply?.send(Process.myPid(), null)
                Log.i(TAG, "Launching dedicated server in process ${Process.myPid()}")
                val launchResult = NativeCoreClr.nativeLaunch(requireNotNull(Os.getenv("TML_SERVER_HOST")), args, requireNotNull(Os.getenv("DOTNET_ROOT")))
                if (launchResult != 0) {
                    val detail = NativeCoreClr.nativeLastError().ifBlank { "no native diagnostic available" }
                    Log.e(TAG, "Dedicated server runtime failed ($launchResult): $detail")
                }
                launchResult
            }.getOrElse {
                Log.e(TAG, "Dedicated server failed", it)
                reply?.send(-1, null)
                1
            }
            environment.getString("TML_SERVER_STARTUP_ID")?.let { id ->
                val marker = File(requireNotNull(environment.getString("TML_ANDROID_CACHE")), "host-$id")
                // Keep a bind failure for the waiting client even if this process exits first.
                runCatching {
                    if (!owner.isBinderAlive || (marker.exists() && marker.inputStream().use { it.read() } == 1)) {
                        marker.delete()
                    }
                }
            }
            stopSelf()
            exitProcess(result)
        }, "dedicated-server", GameRuntime.THREAD_STACK_BYTES)
        thread.start()
        return START_NOT_STICKY
    }

    private fun tryPromoteToForeground(): Boolean {
        return runCatching {
            val channelId = "dedicated-server"
            val title = "tML-Pocket Dedicated Server"
            if (Build.VERSION.SDK_INT >= 26) {
                val manager = checkNotNull(getSystemService(NotificationManager::class.java))
                val channel = NotificationChannel(channelId, title, NotificationManager.IMPORTANCE_LOW)
                manager.createNotificationChannel(channel)
            }
            val iconRes = LauncherAppIcon.mipmapRes(LauncherAppIcon.readSavedPreset(this))
            val builder = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(this, channelId)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }
            val notification = builder
                .setSmallIcon(iconRes)
                .setContentTitle(title)
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(FOREGROUND_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(FOREGROUND_NOTIFICATION_ID, notification)
            }
        }.onFailure {
            Log.e(TAG, "Cannot start dedicated server in the foreground", it)
        }.isSuccess
    }

    companion object {
        private const val TAG = "tMLPocketServer"
        private const val FOREGROUND_NOTIFICATION_ID = 2
        private val owner = Binder()

        fun launch(context: Context, arguments: String): Int {
            // Older bundled adapters passed a plain argument array.
            val spec = if (arguments.startsWith("{")) JSONObject(arguments) else null
            val json = spec?.getJSONArray("args") ?: JSONArray(arguments)
            val args = Array(json.length()) { json.getString(it) }
            val environment = Bundle()
            // NativeCoreClr sets libc's environment after ART has cached System.getenv().
            for (name in listOf("DOTNET_ROOT", "HOME", "TMPDIR", "XDG_DATA_HOME", "XDG_CONFIG_HOME",
                "XDG_CACHE_HOME", "TML_ANDROID", "TML_ANDROID_CACHE", "TML_ANDROID_GAME_ROOT",
                "TML_TMODLOADER_ASSEMBLY", "TML_ANDROID_CONTENT", "TML_ANDROID_TERRARIA_ROOT", "TML_PE_TEXTURE_CACHE",
                "TML_SERVER_HOST", "TML_SERVER_CRYPTO", "DOTNET_EnableDiagnostics",
                "DOTNET_gcConcurrent", "DOTNET_TieredCompilation",
                "DOTNET_GCDynamicAdaptationMode", "DOTNET_GCConserveMemory", "DOTNET_GCHighMemPercent",
                "TML_FAST_MOD_LOAD", "TML_PERF_MOD_LOAD", "TML_PERF_GC_TUNING")) {
                Os.getenv(name)?.let { environment.putString(name, it) }
            }
            // Keep :server memory conservative so :game and :server coexist without triggering Android LMKD.
            val conserve = environment.getString("DOTNET_GCConserveMemory")?.toIntOrNull() ?: 0
            if (conserve < 5) {
                environment.putString("DOTNET_GCConserveMemory", "5")
            }
            if (Process.is64Bit()) {
                val am = context.getSystemService(ActivityManager::class.java)
                val memInfo = ActivityManager.MemoryInfo()
                if (am != null) {
                    am.getMemoryInfo(memInfo)
                    if (memInfo.totalMem > 0L) {
                        val mib = 1024L * 1024L
                        val targetMiB = ((memInfo.totalMem * 25L / 100L) / mib).toInt().coerceIn(512, 3072)
                        val roundedMiB = ((targetMiB / 256) * 256).coerceAtLeast(512)
                        environment.putString("DOTNET_GCHeapHardLimit", (roundedMiB.toLong() * mib).toString(16))
                    }
                }
            }
            // CoreCLR reads this value in hexadecimal. The Java entry thread uses 8 MiB.
            environment.putString("DOTNET_Thread_DefaultStackSize", "100000")
            environment.putString("TML_DEDICATED_SERVER", "1")
            spec?.getString("id")?.let { id ->
                require(id.matches(Regex("[0-9a-f]{32}")))
                environment.putString("TML_SERVER_STARTUP_ID", id)
            }
            val ready = CountDownLatch(1)
            val pid = AtomicInteger(-1)
            val reply = object : ResultReceiver(null) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    pid.set(resultCode)
                    ready.countDown()
                }
            }
            val request = Intent(context, DedicatedServerService::class.java)
                .putExtra("args", args).putExtra("environment", environment).putExtra("reply", reply)
                .putExtras(Bundle().apply { putBinder("owner", owner) })
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(request)
            } else {
                context.startService(request)
            }
            if (!ready.await(20, TimeUnit.SECONDS)) {
                Log.w(TAG, "Timed out waiting for the server process to acknowledge startup")
                return -1
            }
            return pid.get()
        }
    }
}
