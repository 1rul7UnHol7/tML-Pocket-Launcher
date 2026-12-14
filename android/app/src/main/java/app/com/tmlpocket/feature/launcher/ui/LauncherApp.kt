package app.com.tmlpocket.feature.launcher.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import app.com.tmlpocket.BuildConfig
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.game.GameCrashReports
import app.com.tmlpocket.feature.releases.PreviewKeyManager
import org.json.JSONObject

internal val destinations = linkedMapOf(
    "home" to "首页", "games" to "游戏", "instances" to "游戏实例", "versions" to "tModLoader 版本", "installed-versions" to "版本管理",
    "mods" to "模组", "manage" to "管理", "players" to "角色管理", "worlds" to "地图管理", "packs" to "模组包", "mod-projects" to "开发模组", "textures" to "资源包", "patches" to "游戏补丁",
    "steam" to "Steam", "gog" to "GOG", "workshop" to "模组浏览器", "workshop-resources" to "创意工坊资源",
    "downloads" to "下载任务", "controls" to "控制布局包", "files" to "文件浏览器", "backups" to "存档备份",
    "settings" to "设置", "storage" to "游戏目录", "logs" to "诊断日志", "activity" to "操作记录",
    "news" to "公告", "about" to "关于",
)
internal val quickRoutes = mapOf("mods" to "manage", "browse" to "mods", "tasks" to "downloads", "accounts" to "steam")
internal fun quickLabel(id: String) = when (id) {
    "mods" -> "模组管理"
    "browse" -> "下载模组"
    "accounts" -> "商店账户"
    else -> destinations[quickRoutes[id] ?: id].orEmpty()
}

@Composable
internal fun LauncherApp(ui: LauncherUi, accepted: Boolean, crash: GameCrashReports.Report?, playIntro: Boolean = false, startAngle: Float = 0f) {
    val context = LocalContext.current
    val gateTick = PreviewGateState.gateVersion
    var previewUnlocked by remember(gateTick) {
        mutableStateOf(!BuildConfig.IS_PREVIEW || PreviewKeyManager.isUnlocked(context))
    }
    LauncherTheme(ui.preferences, ui.launcherFontVersion) {
        if (BuildConfig.IS_PREVIEW && !previewUnlocked) {
            Surface(Modifier.fillMaxSize()) {
                PreviewKeyGateScreen(ui) { previewUnlocked = true }
            }
        } else {
            LauncherIntro(playIntro && ui.returnToGame == null, startAngle) { fading ->
                LauncherContent(ui, accepted, crash, fading)
            }
        }
    }
}

@Composable
private fun LauncherContent(ui: LauncherUi, accepted: Boolean, crash: GameCrashReports.Report?, fading: Boolean) {
    Surface(Modifier.fillMaxSize()) {
        if (!accepted) {
            NoticeScreen(ui, true)
        } else {
            LaunchedEffect(ui) { if (!ui.state.has("appVersion") && !ui.state.optBoolean("busy")) ui.action("state") }
            val workspace = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            StoreDownloadHost(ui) {
                if (ui.launching && ui.launchError.isEmpty()) {
                    GameLoadingScreen(ui)
                } else if (ui.runtimeDownloadScreenVisible) {
                    DotnetRuntimeDownloadScreen(ui)
                } else {
                    workspace.SaveableStateProvider("launcher") { LauncherTutorialHost(ui) { LauncherWindow(ui) } }
                    if (ui.launchError.isNotEmpty()) {
                        LaunchErrorDialog(ui)
                    } else if (!fading) {
                        if (ui.showRuntimeSetupDialog) DotnetRuntimeSetupDialog(ui)
                        LauncherUpdateDialog(ui)
                        if (crash != null) key(crash.session) { CrashReportDialog(ui, crash) }
                        ui.perfFixesConflict?.let { PerfFixesConflictDialog(ui, it) }
                        ui.lowRamWarning?.let { LowRamDialog(ui, it) }
                    }
                }
            }
        }
    }
}

