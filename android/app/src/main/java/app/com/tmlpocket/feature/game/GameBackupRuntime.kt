package app.com.tmlpocket.feature.game

import android.content.Context
import app.com.tmlpocket.feature.files.FileBrowserAccess
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.com.tmlpocket.core.platform.AndroidBridge
import app.com.tmlpocket.core.platform.NativeCoreClr
import app.com.tmlpocket.feature.installation.GameSaveSlots
import app.com.tmlpocket.feature.installation.GameStorage
import app.com.tmlpocket.feature.installation.SaveBackupRepository
import java.io.File
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import org.json.JSONObject

/** Pin the live data directory and slot store at launch, independently of launcher selection. */
internal object GameBackupRuntime {
    private class Session(val context: Context, val userData: File, root: File) {
        // The player capture, atlas renderer and backup finish independently.
        var player = false
        var maps = 0
        var backup = false
        fun progress(change: Session.() -> Unit) {
            main.post {
                if (this !== session) return@post
                change()
                AndroidBridge.saveProgress(player || maps > 0, backup)
            }
        }
        val slots = GameSaveSlots(userData, root)
        val archives = SaveBackupRepository(userData, root)
        val token = UUID.randomUUID().toString()
        @Volatile var available = false
    }
    private class Pending(val session: Session, val command: Int, val run: () -> Unit,
                          val finish: (Result<JSONObject>) -> Unit)

    private val previewWorker = Executors.newSingleThreadExecutor()
    fun refreshWorld(path: String): Int {
        val active = session ?: return -1
        val file = File(path)
        if (!file.extension.equals("wld", true) || !file.isAbsolute) return -1
        active.progress { maps++ }
        previewWorker.execute {
            try {
                require(file.parentFile?.canonicalFile == File(active.userData.canonicalFile, "Worlds"))
                app.com.tmlpocket.feature.installation.WorldPreviews.load(active.context.cacheDir, file) {
                    if (active !== session) throw CancellationException()
                }
            } catch (_: CancellationException) { }
            catch (e: Exception) { Log.w("WorldPreview", "Will rebuild preview when opened", e) }
            finally { active.progress { maps-- } }
        }
        return 0
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var session: Session? = null
    private var pending: Pending? = null

    fun attach(context: Context, userData: File) {
        session = Session(context.applicationContext, userData, File(GameStorage(context).root(), "backups"))
    }

    private fun settings(context: Context) = context.getSharedPreferences("game-save-backups", Context.MODE_PRIVATE)
    fun autoEnabled(context: Context) = settings(context).getBoolean("autoOnSaveAndQuit", false)
    fun setAutoEnabled(context: Context, enabled: Boolean) = check(settings(context).edit().putBoolean("autoOnSaveAndQuit", enabled).commit()) { "无法保存自动备份设置。" }

    fun request(activity: GameHostActivity, action: String, params: JSONObject, reply: (Result<JSONObject>) -> Unit) {
        val finish: (Result<JSONObject>) -> Unit = { result ->
            main.post { if (!activity.isFinishing && !activity.isDestroyed) reply(result) }
        }
        worker.execute {
            try {
                val current = checkNotNull(session) { "游戏存档尚未就绪，请稍后刷新。" }
                if (action != "list") check(params.getString("context") == current.token) { "游戏实例已切换，请刷新。" }
                when (action) {
                    "list" -> finish(Result.success(current.slots.list().put("context", current.token)
                        .put("available", current.available).put("enabled", autoEnabled(current.context))))
                    "setAuto" -> { setAutoEnabled(current.context, params.getBoolean("enabled")); finish(Result.success(JSONObject())) }
                    "delete" -> { current.slots.delete(params.getString("slot"), params.getString("expectedId")); finish(Result.success(JSONObject())) }
                    "create", "restore" -> {
                        val slot = params.getString("slot")
                        val id = params.getString("expectedId")
                        queue(current, if (action == "create") 1 else 2, finish) {
                            if (action == "create") current.slots.create(slot, id) else current.slots.restore(slot, id)
                        }
                    }
                    "import" -> {
                        val picked = activity.selectBackupLocation("backup-import") ?: throw CancellationException()
                        val files = FileBrowserAccess(activity).repository().selection("backup-import", picked.getJSONArray("files"))
                        queue(current, 2, finish) { current.archives.importSelection(files) }
                    }
                    "export" -> {
                        val picked = activity.selectBackupLocation("backup-export") ?: throw CancellationException()
                        val directory = FileBrowserAccess(activity).repository().exportDirectory(picked.getString("root"), picked.getString("path"))
                        var savedName = ""
                        queue(current, 1, { result -> finish(result.map { it.put("name", savedName) }) }) {
                            savedName = current.archives.exportToDirectory(directory).name
                        }
                    }
                    else -> error("未知存档操作")
                }
            } catch (failure: Exception) { finish(Result.failure(failure)) }
        }
    }

    private fun queue(current: Session, command: Int, finish: (Result<JSONObject>) -> Unit, run: () -> Unit) {
        val op = Pending(current, command, run, finish)
        synchronized(this) {
            check(current === session && current.available) { "请在本地世界或标题界面操作。" }
            check(pending == null) { "正在处理上一次存档操作。" }
            check(NativeCoreClr.nativeChangeBackupCommand(0, command)) { "游戏正在处理存档，请稍后再试。" }
            pending = op
        }
        // Cancel only a command still in the mailbox. An accepted world save can take minutes.
        main.postDelayed({ synchronized(this) {
            if (pending === op && NativeCoreClr.nativeChangeBackupCommand(command, 0)) {
                pending = null
                finish(Result.failure(IllegalStateException("游戏尚未响应，操作已取消。")))
            }
        } }, 10_000L)
    }

    /** Called under the game's save gate; never restore while a live world can overwrite it. */
    fun onGameEvent(event: Int): Int {
        val current = session ?: return -1
        try {
            when (event) {
                3, 4, 5 -> {
                    val operation = synchronized(this) { pending } ?: return -1
                    val result = runCatching {
                        check(operation.session === current) { "游戏实例已更改。" }
                        check(event == 3 && operation.command == 1 || event == 4 && operation.command == 2) {
                            "游戏未能安全完成存档操作，请刷新后重试。"
                        }
                        operation.run()
                        JSONObject()
                    }
                    synchronized(this) { if (pending === operation) pending = null }
                    operation.finish(result)
                    return if (result.isSuccess) 0 else -1
                }
                7 -> current.available = true
                8 -> current.available = false
                9 -> try { current.slots.saveAutomatic("exit") }
                     finally { current.progress { backup = false } }
                10 -> current.progress { player = true }
                11 -> current.progress { player = false }
                13 -> current.progress { maps++ }
                14 -> current.progress { maps-- }
                12 -> {
                    val auto = autoEnabled(current.context)
                    if (auto) current.progress { backup = true }
                    return if (auto) 1 else 0
                }
                else -> return -1
            }
            return 0
        } catch (failure: Exception) {
            Log.e("GameSaveSlots", "Save event $event failed", failure)
            AndroidBridge.showToast(failure.message ?: "存档备份失败。", 1)
            return -1
        }
    }
}
