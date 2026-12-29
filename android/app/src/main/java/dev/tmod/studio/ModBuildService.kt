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
import app.com.tmlpocket.core.platform.loadNativeLibrary
import app.com.tmlpocket.core.runtime.AssetBootstrap
import app.com.tmlpocket.core.runtime.GameRuntime
import app.com.tmlpocket.feature.installation.platform.GameStorage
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
        val root = storage.installer().compilerRoot(storage.instances().versionId())
            ?: error("Install tModLoader for this instance in the launcher first.")
        val save = storage.userData()
        val pack = ModDevelopmentPack(filesDir)
        check(pack.installed) { "Missing .NET 10 development pack" }
        val runtime = AssetBootstrap.requireComponentRuntime(this)
        val (dotnet, host) = AssetBootstrap.prepareLauncher(this, runtime)
        loadNativeLibrary("main")
        GameRuntime.loadAndroidCryptoProvider(dotnet.absolutePath, runtime)
        val env = mapOf("TML_STUDIO_BUILD" to "1", "DOTNET_ROOT" to dotnet.absolutePath,
            "HOME" to save.absolutePath, "TMPDIR" to cacheDir.absolutePath, "DOTNET_EnableDiagnostics" to "0",
            "DOTNET_TieredCompilation" to "0")
        for ((name, value) in env) check(NativeCoreClr.nativeSetEnv(name, value) == 0) { "Could not set $name" }
        val exit = NativeCoreClr.nativeLaunch(File(host, "MobileLauncher.Host.dll").absolutePath,
            arrayOf(root.absolutePath, save.absolutePath, source.absolutePath, pack.references.absolutePath, log.absolutePath),
            dotnet.absolutePath)
        check(exit == 0) {
            GameRuntime.componentFailure(this, runtime, exit) { it.ifBlank { "Compiler exit code $exit" } }
        }
        val artifact = File(save, "Mods/${source.name}.tmod")
        check(artifact.isFile && artifact.length() > 0) { "Output file not found: ${artifact.name}" }
    }
}

private val compilerLock = Mutex()

internal suspend fun runModBuild(context: Context, source: File): BuildReport {
    check(compilerLock.tryLock()) { "A mod is already building. Try again later." }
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
                "Could not start the build service"
            }
            try { finished.await() } finally { context.unbindService(connection) }
            stopped.await()
            withContext(Dispatchers.IO) { readBuildReport(source) }
        }
    } finally {
        compilerLock.unlock()
    }
}
