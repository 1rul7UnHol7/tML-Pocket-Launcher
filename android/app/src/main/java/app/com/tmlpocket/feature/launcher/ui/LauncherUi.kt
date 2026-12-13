package app.com.tmlpocket.feature.launcher.ui

import app.com.tmlpocket.feature.launcher.LauncherStrings
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal fun params(vararg pairs: Pair<String, Any?>) = JSONObject().apply {
    pairs.forEach { (key, value) -> put(key, value) }
}

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

internal data class SessionEntry(val text: String, val kind: String, val time: Long)

internal enum class GuidedSetupStage {
    Idle,
    ChooseTml,
    DownloadingTml,
    CheckingPe,
    ManualAssets,
}

internal interface ControlUi {
    fun t(source: String): String
    fun run(block: suspend () -> Unit)
}

internal class LauncherUi(
    private val activity: ComponentActivity,
    initial: JSONObject,
    private val dispatch: suspend (String, JSONObject) -> Any,
) : ControlUi {
    var state by mutableStateOf(initial)
    val terrariaResourceReady get() = state.optBoolean("terrariaResourceReady")
    fun operationRunning(name: String) = state.optBoolean("operationBusy") && state.optString("operation") == name
    var loadingBackgroundVersion by mutableIntStateOf(0)
    var loadingArtworkVersion by mutableIntStateOf(0)
    var loadingAudioVersion by mutableIntStateOf(0)
    var launcherFontVersion by mutableIntStateOf(0)
    var launcherIconVersion by mutableIntStateOf(0)
    var wallpaperVersion by mutableIntStateOf(0)
    var updateCheck by mutableIntStateOf(0)
    val history = mutableStateListOf<SessionEntry>()
    private var previousMessage = ""
    fun record(text: String, kind: String) {
        if (text.isBlank() || text == history.lastOrNull()?.text) return
        if (history.size >= 50) history.removeAt(0)
        history.add(SessionEntry(text, kind, System.currentTimeMillis()))
    }
    fun applySnapshot(snapshot: JSONObject) {
        state = snapshot
        if (launching && !handoff && !snapshot.isNull("launchStage") && snapshot.optBoolean("busy")) {
            val stageName = snapshot.optString("launchStage")
            launchStage = if (stageName == "controls") 1 else if (stageName == "handoff") 2 else 0
            val stagePercent = when (stageName) {
                "resources" -> 10
                "ownership" -> 14
                "controls" -> 18
                "handoff" -> 22
                else -> 8
            }
            launchProgressPercent = maxOf(launchProgressPercent, stagePercent)
            launchDetail = snapshot.optString("launchMessage").ifBlank { snapshot.optString("message") }
        }
        val message = snapshot.optString("message")
        if (message != previousMessage && !snapshot.isNull("message")) {
            record(message, if (snapshot.optBoolean("busy")) "任务" else "提示")
        }
        previousMessage = message
    }
    var gameTab by mutableStateOf("terraria")
    var guidedSetupStage by mutableStateOf(GuidedSetupStage.Idle)
    val guidedSetupActive get() = guidedSetupStage != GuidedSetupStage.Idle

    fun goHome() {
        while (pages.size > 1) pages.removeAt(pages.lastIndex)
    }

    val needsRuntimeSetup get() = state.has("runtimeAvailability") && !state.optBoolean("runtime") &&
        state.libraryString("tml").isNotEmpty() && state.libraryString("terraria").isNotEmpty() &&
        !state.optBoolean("peContentMismatch")
    val runtimeStatus get() = when {
        !state.has("runtimeAvailability") -> "正在检查运行时…"
        state.optBoolean("runtime") -> ".NET " + state.optString("effectiveRuntime")
        else -> "运行时资产缺失"
    }

    fun startGuidedSetup() {
        val tml = state.libraryString("tml")
        val mismatch = state.optBoolean("peContentMismatch")
        when {
            tml.isEmpty() || mismatch -> chooseGuidedTml()
            state.libraryString("terraria").isEmpty() -> advanceGuidedSetupToAssets()
            needsRuntimeSetup -> {
                guidedSetupStage = GuidedSetupStage.Idle
                settingSection = "性能与运行"
                navigate("settings")
                notify(runtimeStatus)
            }
            else -> {
                guidedSetupStage = GuidedSetupStage.Idle
                goHome()
            }
        }
    }

    fun chooseGuidedTml() {
        guidedSetupStage = GuidedSetupStage.ChooseTml
        navigate("versions")
    }

    fun onGuidedTmlReady() {
        if (guidedSetupStage != GuidedSetupStage.ChooseTml && guidedSetupStage != GuidedSetupStage.DownloadingTml) return
        if (state.libraryString("terraria").isNotEmpty() && !state.optBoolean("peContentMismatch")) {
            guidedSetupStage = GuidedSetupStage.Idle
            goHome()
            notify(if (state.optBoolean("ready")) "游戏准备完成，可以开始游玩！" else runtimeStatus)
        } else {
            advanceGuidedSetupToAssets()
        }
    }

    fun advanceGuidedSetupToAssets() {
        guidedSetupStage = GuidedSetupStage.CheckingPe
        gameTab = "terraria"
        navigate("games")
        run {
            try {
                val inspection = request("terraria.mobile.inspect") as JSONObject
                if (guidedSetupStage != GuidedSetupStage.CheckingPe) return@run
                val packages = inspection.optJSONArray("packages").objects()
                val compatible = packages.filter { it.optString("status") == "unity" }
                val detected = compatible.singleOrNull()
                if (detected != null && inspection.libraryString("targetTml").isNotEmpty()) {
                    startGuidedAndroidSetup(detected)
                } else {
                    guidedSetupStage = GuidedSetupStage.ManualAssets
                    if (compatible.isEmpty()) notify("未检测到兼容的 Terraria PE，请选择 Steam、GOG 或本地导入游戏资源。")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (guidedSetupStage == GuidedSetupStage.CheckingPe) {
                    guidedSetupStage = GuidedSetupStage.ManualAssets
                }
            }
        }
    }

    fun startGuidedAndroidSetup(pkg: JSONObject) {
        guidedSetupStage = GuidedSetupStage.ManualAssets
        run {
            request("terraria.mobile.use", params("packageName" to pkg.getString("packageName")))
            if (guidedSetupStage == GuidedSetupStage.ManualAssets) {
                guidedSetupStage = GuidedSetupStage.Idle
                goHome()
            }
        }
    }

    fun cancelGuidedSetup() {
        guidedSetupStage = GuidedSetupStage.Idle
    }
    var patchScope by mutableStateOf("game")
    var settingSection by mutableStateOf("性能与运行")
    val launchHistory = mutableStateListOf<String>()
    private var currentDetail by mutableStateOf("")
    var launchDetail: String
        get() = currentDetail
        set(value) {
            currentDetail = value
            if (value.isNotBlank() && launchHistory.lastOrNull() != value) {
                if (launchHistory.size >= 50) launchHistory.removeAt(0)
                launchHistory.add(value)
            }
            if (handoff && value.isNotBlank()) launchStage = 3
        }
    var launchStage by mutableIntStateOf(0)
    var launchProgressPercent by mutableIntStateOf(0)
    var modLoad by mutableStateOf<ModLoadSnapshot?>(null)
    var launchModsDir by mutableStateOf("")
    var handoff by mutableStateOf(false)
    var launchError by mutableStateOf("")
    var lastLaunch = JSONObject()
    fun finishLaunch() {
        launching = false
        launchProgressPercent = 0
        modLoad = null
        launchModsDir = ""
        missingPe = false
        handoff = false
        launchError = ""
    }

    var launching by mutableStateOf(false)
    var missingPe by mutableStateOf(false)
    var returnToGame by mutableStateOf<(() -> Unit)?>(null)
    val pages = mutableStateListOf("home")
    val page get() = pages.last()
    val preferences get() = state.optJSONObject("preferences") ?: JSONObject()
    val language get() = when (val choice = preferences.optString("language", "system")) {
        "system" -> activity.resources.configuration.locales[0].language
        else -> choice.substringBefore('-')
    }
    private val strings = LauncherStrings(activity.resources)
    override fun t(source: String): String = strings.translate(language, source)
    var toast by mutableStateOf("")
        private set
    private var toastTimer: Job? = null
    fun notify(message: String, kind: String = "提示") {
        record(message, kind)
        toast = t(message)
        toastTimer?.cancel()
        toastTimer = activity.lifecycleScope.launch {
            delay(3000)
            toast = ""
        }
    }
    fun navigate(page: String) {
        if (guidedSetupStage == GuidedSetupStage.ChooseTml && page != "versions" && page != "installed-versions") {
            cancelGuidedSetup()
        } else if (guidedSetupStage == GuidedSetupStage.ManualAssets && page == "home") {
            cancelGuidedSetup()
        }
        if (page == this.page) return
        if (resourceRail.any { it.first == this.page } && resourceRail.any { it.first == page }) {
            pages[pages.lastIndex] = page
            return
        }
        val index = pages.indexOf(page)
        if (index >= 0) while (pages.lastIndex > index) pages.removeAt(pages.lastIndex)
        else pages.add(page)
    }
    fun back() {
        if (pages.size > 1) pages.removeAt(pages.lastIndex)
    }
    suspend fun request(method: String, params: JSONObject = JSONObject()): Any = dispatch(method, params)
    var lowRamWarning by mutableStateOf<LowRamWarning?>(null)
    private var lowRamDismissed = false
    fun proceedAfterWarning(optimize: Boolean) {
        val warning = lowRamWarning ?: return
        lowRamWarning = null
        lowRamDismissed = true
        run {
            if (optimize) {
                try {
                    enableLowMemory()
                    notify("已开启低内存优化，正在启动…")
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { notify("低内存设置保存失败，将继续启动") }
            }
            action("launch", warning.args)
        }
    }
    suspend fun enableLowMemory() {
        val patch = params("textureMemorySaving" to true, "managedMemoryMode" to "aggressive")
        val currentRenderer = preferences.optString("rendererPlugin", "native").ifBlank { "native" }
        if (currentRenderer !in setOf("native", "vulkan")) {
            patch.put("rendererPlugin", "native")
        }
        request("settings.save", params("preferences" to patch))
    }
    fun action(method: String, params: JSONObject = JSONObject()) = run {
        if (method == "launch") {
            if (launching || state.optBoolean("launchBlocked", state.optBoolean("busy"))) return@run
            if (!lowRamDismissed && !params.has("editor")) {
                lowRamWarning = evaluateLowRam(activity, state, params)
                if (lowRamWarning != null) return@run
            }
            lastLaunch = JSONObject(params.toString())
            launchHistory.clear()
            launchError = ""
            launchStage = 0
            launchProgressPercent = 5
            handoff = false
            missingPe = false
            launchDetail = "正在检查游戏资源…"
            launching = true
            try {
                val result = request(method, params) as? JSONObject
                if (!launching) return@run
                missingPe = result?.optBoolean("missingTerrariaPe") == true
                if (missingPe) {
                    launchError = "本机未检测到支持的 Terraria 手机版。"
                    launchDetail = launchError
                    launching = false
                } else {
                    launchStage = 2
                    launchProgressPercent = maxOf(launchProgressPercent, 22)
                    launchDetail = "正在进入游戏…"
                    handoff = true
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                launchError = failure.localizedMessage ?: failure.javaClass.simpleName
                launchDetail = launchError
                launching = false
            }
        } else request(method, params)
    }
    override fun run(block: suspend () -> Unit) {
        activity.lifecycleScope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { notify(failure.localizedMessage ?: failure.javaClass.simpleName) }
        }
    }
    fun save(key: String, value: Any) = action("settings.save", params("preferences" to params(key to value)))
    fun open(url: String) = action("openExternal", params("url" to url))
}
