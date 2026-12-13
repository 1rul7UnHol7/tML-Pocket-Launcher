package dev.tmod.studio

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import app.com.tmlpocket.core.platform.NativeCoreClr
import app.com.tmlpocket.core.runtime.AssetBootstrap
import app.com.tmlpocket.core.runtime.GameRuntime
import app.com.tmlpocket.feature.installation.GamePackageInstaller
import app.com.tmlpocket.feature.installation.GameStorage
import app.com.tmlpocket.feature.launcher.LauncherSettings
import app.com.tmlpocket.feature.mods.ModDevelopmentPack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import java.io.File

// Each invocation needs a fresh CoreCLR process, including a retry after a native crash.
class ModBuildService : Service() {
    private var started = false
    private val requests = Messenger(Handler(Looper.getMainLooper()) { message ->
        if (!started) {
            started = true
            val source = File(message.data.getString("source")!!).canonicalFile
            val job = requireNotNull(source.parentFile)
            require(job.parentFile == cacheDir.canonicalFile && job.name.startsWith("studio-build-"))
            val client = message.replyTo
            Thread(null, {
                try {
                    compile(source, File(job, ".build.log"))
                    File(job, ".success").createNewFile()
                } catch (failure: Throwable) {
                    File(job, ".failure").writeText(failure.localizedMessage ?: failure.toString())
                } finally {
                    runCatching { client.send(Message.obtain()) }
                }
            }, "StudioModBuild", GameRuntime.THREAD_STACK_BYTES).start()
        }
        true
    })
    override fun onBind(intent: Intent): IBinder = requests.binder

    override fun onDestroy() {
        super.onDestroy()
        Handler(Looper.getMainLooper()).post { Process.killProcess(Process.myPid()) }
    }

    private fun compile(source: File, log: File) {
        val storage = GameStorage(this)
        val root = GamePackageInstaller(storage.packageRoot).compilerRoot(storage.instances().versionId())
            ?: error("当前实例缺少 tModLoader，请先在启动器安装。")
        val save = storage.userData()
        val pack = ModDevelopmentPack(filesDir)
        check(pack.installed) { "缺少 .NET 10 开发包" }
        val preferredMajor = runCatching { LauncherSettings(this).read().optString("dotnetRuntime") }.getOrDefault("")
        val runtime = AssetBootstrap.requireInstalledRuntime(this, preferredMajor)
        val (dotnet, host) = AssetBootstrap.prepareLauncher(this, runtime)
        System.loadLibrary("main")
        GameRuntime.loadAndroidCryptoProvider(dotnet.absolutePath, runtime)
        val env = mapOf("TML_STUDIO_BUILD" to "1", "DOTNET_ROOT" to dotnet.absolutePath,
            "HOME" to save.absolutePath, "TMPDIR" to cacheDir.absolutePath, "DOTNET_EnableDiagnostics" to "0",
            "DOTNET_TieredCompilation" to "0")
        for ((name, value) in env) check(NativeCoreClr.nativeSetEnv(name, value) == 0) { "无法设置 $name" }
        val exit = NativeCoreClr.nativeLaunch(File(host, "MobileLauncher.Host.dll").absolutePath,
            arrayOf(root.absolutePath, save.absolutePath, source.absolutePath, pack.references.absolutePath, log.absolutePath),
            dotnet.absolutePath)
        check(exit == 0) { NativeCoreClr.nativeLastError().ifBlank { "编译器退出码 $exit" } }
        val artifact = File(save, "Mods/${source.name}.tmod")
        check(artifact.isFile && artifact.length() > 0) { "未找到输出文件 ${artifact.name}" }
    }
}

private val compilerLock = Mutex()

internal suspend fun runModBuild(context: Context, source: File): BuildReport {
    check(compilerLock.tryLock()) { "已有模组正在编译，请稍后重试" }
    try {
        // Finish the snapshot before releasing its files, even if the editor closes.
        return withContext(NonCancellable) {
            val finished = CompletableDeferred<Unit>()
            val stopped = CompletableDeferred<Unit>()
            val reply = Messenger(Handler(Looper.getMainLooper()) { finished.complete(Unit); true })
            fun disconnected() {
                stopped.complete(Unit)
                finished.complete(Unit)
            }
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    if (finished.isCompleted) return
                    try {
                        binder.linkToDeath({ disconnected() }, 0)
                        Messenger(binder).send(Message.obtain().apply {
                            data.putString("source", source.absolutePath)
                            replyTo = reply
                        })
                    } catch (error: android.os.RemoteException) {
                        disconnected()
                    }
                }
                override fun onServiceDisconnected(name: ComponentName) { disconnected() }
                override fun onBindingDied(name: ComponentName) { disconnected() }
                override fun onNullBinding(name: ComponentName) { disconnected() }
            }
            check(context.bindService(Intent(context, ModBuildService::class.java), connection, Context.BIND_AUTO_CREATE)) {
                "无法启动编译服务"
            }
            try { finished.await() } finally { context.unbindService(connection) }
            stopped.await()
            withContext(Dispatchers.IO) { readBuildReport(source) }
        }
    } finally {
        compilerLock.unlock()
    }
}
