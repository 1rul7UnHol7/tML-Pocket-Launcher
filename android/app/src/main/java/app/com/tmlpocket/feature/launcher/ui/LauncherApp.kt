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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.BuildConfig
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.game.GameCrashReports
import app.com.tmlpocket.feature.launcher.LauncherSettings
import app.com.tmlpocket.feature.launcher.LoadingArtwork
import app.com.tmlpocket.feature.releases.PreviewKeyManager
import kotlinx.coroutines.delay
import org.json.JSONArray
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
internal fun LauncherApp(
    ui: LauncherUi,
    accepted: Boolean,
    crash: GameCrashReports.Report?,
    rustOwnsScreen: Boolean = false,
    lib: RustLibraryState? = null,
    cfg: RustSettingsState? = null,
    store: RustStoreState? = null,
) {
    val context = LocalContext.current
    val gateTick = PreviewGateState.gateVersion
    var previewGateChecking by rememberSaveable {
        mutableStateOf(BuildConfig.IS_PREVIEW && PreviewKeyManager.hasStoredKey(context))
    }
    var previewGateNotice by rememberSaveable { mutableStateOf<String?>(null) }
    var previewUnlocked by remember(gateTick) {
        mutableStateOf(!BuildConfig.IS_PREVIEW || PreviewKeyManager.isUnlocked(context))
    }

    // Preview builds always verify a saved key with the Worker before exposing any launcher UI.
    // A cold offline start therefore stays on the gate instead of trusting a cached token.
    LaunchedEffect(gateTick) {
        if (!BuildConfig.IS_PREVIEW || PreviewKeyManager.isUnlocked(context)) {
            previewGateChecking = false
            return@LaunchedEffect
        }
        if (!PreviewKeyManager.hasStoredKey(context)) {
            previewGateChecking = false
            return@LaunchedEffect
        }
        previewGateChecking = true
        when (val result = PreviewKeyManager.validateStored(context)) {
            is PreviewKeyManager.VerifyResult.Valid -> {
                previewGateNotice = null
                previewUnlocked = true
                PreviewGateState.notifyChanged()
            }
            is PreviewKeyManager.VerifyResult.Invalid -> {
                previewGateNotice = result.reason
                previewUnlocked = false
            }
        }
        previewGateChecking = false
    }

    // Keep a running preview session honest: the Worker is re-checked every five minutes, and a
    // revoked/invalid answer immediately sends the whole launcher back to the locked gate.
    LaunchedEffect(previewUnlocked) {
        if (!BuildConfig.IS_PREVIEW || !previewUnlocked) return@LaunchedEffect
        while (true) {
            delay(5 * 60 * 1000L)
            val result = PreviewKeyManager.validateStored(context)
            if (result is PreviewKeyManager.VerifyResult.Invalid && !result.keepStoredKey) {
                previewGateNotice = result.reason
                PreviewGateState.notifyChanged()
                break
            }
        }
    }

    LauncherTheme(ui.preferences, ui.launcherFontVersion) {
        if (BuildConfig.IS_PREVIEW && previewGateChecking) {
            Surface(Modifier.fillMaxSize()) {
                PreviewKeyCheckingScreen(ui)
            }
            return@LauncherTheme
        }
        if (BuildConfig.IS_PREVIEW && !previewUnlocked) {
            Surface(Modifier.fillMaxSize()) {
                PreviewKeyGateScreen(ui, initialNotice = previewGateNotice) {
                    previewGateNotice = null
                    previewUnlocked = true
                    PreviewGateState.notifyChanged()
                }
            }
            return@LauncherTheme
        }
        val hasTransientOverlay = ui.rustOverlayCustomize ||
            lib?.hasComposeOverlay == true ||
            cfg?.hasComposeOverlay == true ||
            store?.hasComposeOverlay == true
        val launchingScreen = ui.launching && ui.launchError.isEmpty()
        Surface(
            Modifier.fillMaxSize(),
            color = if (rustOwnsScreen || (hasTransientOverlay && !launchingScreen)) Color.Transparent else MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
        ) {
            if (!accepted) {
                if (!rustOwnsScreen) NoticeScreen(ui, true)
            } else {
                LaunchedEffect(ui) { if (!ui.state.has("appVersion") && !ui.state.optBoolean("busy")) ui.action("state") }
                StoreDownloadHost(ui, suppressDialogs = true) {
                    val storeDownloads = LocalStoreDownloads.current
                    SideEffect { ui.storeDownloads = storeDownloads }
                    val activeStoreTasks = storeDownloads.tasks.count { it.active }
                    LaunchedEffect(activeStoreTasks) { ui.activeStoreDownloadCount = activeStoreTasks }
                    when {
                        rustOwnsScreen -> {
                            // 100% Native Rust OpenGL ES 3.0 engine owns the screen; keep Compose surface dormant.
                        }
                        launchingScreen -> {
                            GameLoadingScreen(ui)
                        }
                        hasTransientOverlay -> {
                            // Render transient dialogs/pickers/sheets over the paused Rust OpenGL backdrop.
                            RustTransientOverlays(ui, lib, cfg, store)
                        }
                        !RustUiBridge.isLoaded -> {
                            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                                Text(ui.t("启动器图形引擎 (libtml_ui.so) 未加载。"), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RustTransientOverlays(
    ui: LauncherUi,
    lib: RustLibraryState?,
    cfg: RustSettingsState?,
    store: RustStoreState?,
) {
    if (ui.rustOverlayCustomize) {
        ShortcutPicker(ui) { ui.rustOverlayCustomize = false }
    }
    if (lib != null) {

    // 1. Top-bar Import chooser sheet (mod / texture / pack)
    if (lib.overlayImportMenu) {
        LauncherImportScreen({ lib.overlayImportMenu = false }) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val padding = if (maxWidth < 500.dp) 24.dp else 29.dp
                val columns = ((maxWidth - padding * 2 + 8.dp) / 153.dp).toInt().coerceIn(1, 3)
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(padding)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(ui.t("导入"), Modifier.weight(1f), fontSize = 21.sp, fontWeight = FontWeight.Bold)
                        IconButton(onClick = { lib.overlayImportMenu = false }, modifier = Modifier.size(40.dp)) {
                            Icon(painterResource(R.drawable.launcher_close), ui.t("关闭"), Modifier.size(16.dp))
                        }
                    }
                    Text(
                        ui.t("选择要导入的文件类型。"),
                        Modifier.padding(top = 15.dp, bottom = 3.dp),
                        fontSize = 12.sp,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val options = listOf(
                        Triple("mod", "导入模组", "本地 .tmod 文件，可多选"),
                        Triple("texture", "导入材质", "Terraria 材质包 ZIP"),
                        Triple("pack", "导入整合包", "启动器模组包清单 JSON"),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        options.chunked(columns).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { (id, title, detail) ->
                                    LauncherButton(
                                        onClick = {
                                            lib.overlayImportMenu = false
                                            lib.overlayImportKind = id
                                        },
                                        modifier = Modifier.weight(1f),
                                        cornerRadius = 20.dp,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                    ) {
                                        Icon(painterResource(R.drawable.launcher_folder), null, Modifier.size(20.dp))
                                        Column(
                                            Modifier.weight(1f).heightIn(min = 56.dp).padding(start = 5.dp),
                                            verticalArrangement = Arrangement.Center,
                                        ) {
                                            Text(ui.t(title), fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                                            Text(ui.t(detail), fontSize = 11.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
    }

    // 2. Full-screen File Import Picker
    lib.overlayImportKind?.let { kind ->
        LibraryImportPicker(ui, kind, { lib.overlayImportKind = null }) {
            when (kind) {
                "terraria-steam" -> lib.overlaySteamImported = true
                "tml" -> if (ui.guidedSetupStage == GuidedSetupStage.ChooseTml) ui.onGuidedTmlReady()
                "backup-import" -> lib.loadBackups(ui)
                "texture" -> lib.loadTextures(ui)
                "mod" -> lib.ensureModIcons(ui)
            }
        }
    }

    // 3. Steam resource imported follow-up dialog
    if (lib.overlaySteamImported) {
        LauncherAlertDialog(
            onDismissRequest = { lib.overlaySteamImported = false },
            title = { Text(ui.t("Steam 资源已导入")) },
            text = { Text(ui.t("启动前需要登录拥有 Terraria 的 Steam 账户。每次启动都会在线验证游戏所有权。")) },
            confirmButton = {
                Button(onClick = {
                    lib.overlaySteamImported = false
                    ui.navigate("steam")
                }) { Text(ui.t("前往 Steam")) }
            },
            dismissButton = { TextButton(onClick = { lib.overlaySteamImported = false }) { Text(ui.t("关闭")) } },
        )
    }

    // 4. Adaptive Mod Detail Sheet (Overview, Workshop Comments, Changelogs, Config Editor & 2-tap Delete)
    lib.overlayModDetail?.let { activeTarget ->
        val mods = ui.state.optJSONArray("mods").objects()
        val freshLocal = mods.find { it.optString("id") == activeTarget.localMod?.optString("id") } ?: activeTarget.localMod
        ModDetailSheet(
            ui = ui,
            target = activeTarget.copy(localMod = freshLocal, updateMatch = lib.modsMatches[freshLocal?.optString("id")]),
            onToggleEnabled = { modId, next ->
                ui.run {
                    ui.libraryCall {
                        val res = ui.request("mods.enable", params("ids" to JSONArray(listOf(modId)), "enabled" to next))
                        lib.overlayMissingDeps = (res as? JSONObject)?.optJSONObject("missingDependencies")
                    }
                }
            },
            onDeleted = { lib.overlayModDetail = null },
            onClose = { lib.overlayModDetail = null },
        )
    }

    // 5. Missing Mod Dependencies dialog (with 1-click Workshop download)
    lib.overlayMissingDeps?.let { missing ->
        LauncherAlertDialog(
            onDismissRequest = { lib.overlayMissingDeps = null },
            title = { Text(ui.t("缺少必需模组")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(ui.t("下载以下依赖后，再次启用模组。"))
                    missing.keys().forEach { name ->
                        LibraryDependency(
                            ui,
                            params("name" to name, "title" to name, "requiredVersion" to missing.optString(name), "status" to "missing"),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { lib.overlayMissingDeps = null }) { Text(ui.t("关闭")) } },
        )
    }

    // 6. Confirm bulk mod updates dialog
    if (lib.overlayConfirmModUpdates) {
        val pending = lib.pendingModUpdates(ui)
        val queue = LocalStoreDownloads.current
        val instance = ui.state.optString("activeInstance")
        if (pending.isEmpty()) {
            LaunchedEffect(Unit) { lib.overlayConfirmModUpdates = false }
        } else {
            LauncherAlertDialog(
                onDismissRequest = { lib.overlayConfirmModUpdates = false },
                title = { Text(ui.t("更新全部模组？")) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(ui.t("将下载并安装以下 {count} 个模组的兼容更新。").replace("{count}", pending.size.toString()))
                        pending.forEach { (title, target) -> Text("$title · ${target.optString("expectedVersion")}") }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        if (instance == ui.state.optString("activeInstance")) {
                            lib.overlayConfirmModUpdates = false
                            queue.enqueueModUpdates(pending)
                        }
                    }) { Text(ui.t("确认更新")) }
                },
                dismissButton = { TextButton(onClick = { lib.overlayConfirmModUpdates = false }) { Text(ui.t("取消")) } },
            )
        }
    }

    // 7. Share Mod Pack QR / Code dialog & Import Share Code dialog
    lib.overlaySharePack?.let { pack ->
        SharePackDialog(ui, pack) { lib.overlaySharePack = null }
    }
    if (lib.overlayImportShareCode) {
        val installedIds = ui.state.optJSONArray("mods").objects()
            .filter { it.isNull("error") || it.optString("error").isBlank() }
            .map { it.optString("id").lowercase() }
            .toSet()
        ImportShareCodeDialog(ui, installedIds) { lib.overlayImportShareCode = false }
    }

    // 8. Export Mod Pack JSON & Export Backup ZIP via LibraryFilePicker
    lib.overlayExportPack?.let { pack ->
        val filename = pack.optString("name").map { if (it in "\\/:*?\"<>|") '_' else it }.joinToString("").take(80) + ".json"
        LibraryFilePicker(ui, "export", { lib.overlayExportPack = null }, filename) { _, destination ->
            ui.request("files.export", destination.put("text", pack.getJSONArray("mods").toString(2)))
            ui.notify(ui.t("模组包已保存。"))
        }
    }
    lib.overlayExportBackup?.let { backup ->
        LibraryFilePicker(ui, "backup-export", { lib.overlayExportBackup = null }, backup.optString("name") + ".zip") { _, destination ->
            ui.request("backups.export", destination.put("id", backup.getString("id")))
            ui.notify(ui.t("存档备份已导出。"))
        }
    }

    // 9. Patch Settings Dialog (including Performance Fixes / Engine Effects / Touch settings)
    lib.overlayPatchId?.let { patchId ->
        val patch = ui.state.optJSONArray("patches").objects().firstOrNull { it.optString("id") == patchId }
        if (patch != null) {
            key(ui.state.optString("activeInstance"), patchId, patch.optString("revision")) {
                PatchSettingsDialog(ui, patch) { lib.overlayPatchId = null }
            }
        } else {
            LaunchedEffect(patchId) { lib.overlayPatchId = null }
        }
    }

    // 10. Terraria Edition Manage Dialog (Steam / GOG / Android PE)
    lib.overlayEditionManage?.let { source ->
        RustEditionManageDialog(ui, lib, source) { lib.overlayEditionManage = null }
    }
    } // end if (lib != null)

    // ---- Phase 3 Transient Overlays (Settings / Controls / About) ----
    if (cfg != null) {
        if (cfg.overlayRendererPlugins) {
            RendererPluginsSheet(ui, ui.state.optJSONArray("rendererPlugins").objects()) {
                cfg.overlayRendererPlugins = false
            }
        }
        if (cfg.overlayTurnipDrivers) {
            TurnipDriversSheet(ui, ui.state.optJSONArray("turnipDriverCatalog").objects()) {
                cfg.overlayTurnipDrivers = false
            }
        }
        if (cfg.overlayCustomResolution) {
            RustCustomResolutionDialog(ui) { cfg.overlayCustomResolution = false }
        }
        cfg.appearanceSheet?.let { sheet -> AppearanceSheet(ui, sheet) { cfg.appearanceSheet = null } }
        cfg.overlaySpritesheetBg?.let { isBg ->
            val ctx = LocalContext.current
            val ver = if (isBg) ui.loadingBackgroundVersion else ui.loadingArtworkVersion
            val info = remember(ver, isBg) { LoadingArtwork.inspect(ctx, isBg) }
            if (info.kind == LoadingArtwork.ArtworkKind.STATIC_OR_SPRITESHEET) {
                SpritesheetSettingsDialog(
                    ui = ui,
                    background = isBg,
                    info = info,
                    version = ver,
                    onDismiss = { cfg.overlaySpritesheetBg = null },
                    onSaved = {
                        if (isBg) ui.loadingBackgroundVersion++ else ui.loadingArtworkVersion++
                        cfg.overlaySpritesheetBg = null
                    },
                )
            } else {
                LaunchedEffect(Unit) { cfg.overlaySpritesheetBg = null }
            }
        }
        if (cfg.overlayTintDialog) {
            TintDialog(ui, glass = false) { cfg.overlayTintDialog = false }
        }
        if (cfg.overlayFlowSettings) {
            FlowSettingsDialog(ui) { cfg.overlayFlowSettings = false }
        }
        if (cfg.overlayControlNew) {
            LauncherPopup({ cfg.overlayControlNew = false }) {
                Box(Modifier.padding(20.dp)) {
                    NewControlPack(ui, !cfg.controlBusy && !ui.state.optBoolean("busy"), { cfg.overlayControlNew = false }) { args ->
                        cfg.overlayControlNew = false
                        cfg.runControlPackAction(ui, "save", args)
                    }
                }
            }
        }
        cfg.overlayControlFileMode?.let { mode ->
            val exporting = mode == "export"
            val packs = cfg.controlListing?.optJSONArray("packs").objects()
            val selName = packs.find { it.optString("id") == cfg.controlSelectedId }?.optString("name").orEmpty()
            LauncherImportScreen({ if (!cfg.controlBusy) cfg.overlayControlFileMode = null }) {
                Box(Modifier.padding(16.dp)) {
                    PackFilePane(ui, exporting, selName, cfg.controlBusy, { cfg.overlayControlFileMode = null }) { args ->
                        cfg.overlayControlFileMode = null
                        if (exporting) cfg.runControlPackAction(ui, "export", args.put("id", cfg.controlSelectedId))
                        else cfg.runControlPackAction(ui, "import", args)
                    }
                }
            }
        }
        if (cfg.overlayNotice) {
            LauncherAlertDialog(
                onDismissRequest = { cfg.overlayNotice = false },
                title = { Text(ui.t("法律声明、注意事项与问题反馈")) },
                text = { NoticeScreen(ui, false) },
                confirmButton = { TextButton(onClick = { cfg.overlayNotice = false }) { Text(ui.t("关闭")) } },
            )
        }
        if (cfg.overlayChannelReleases) {
            val ctx = LocalContext.current
            val gateTick = PreviewGateState.gateVersion
            val unlocked = remember(gateTick) { PreviewKeyManager.isUnlocked(ctx) }
            ReleasesAndLogsSheet(
                ui = ui,
                initialTab = if (BuildConfig.IS_PREVIEW && unlocked) "preview" else "stable",
                previewUnlocked = unlocked,
                onRequestUnlock = { cfg.overlayPreviewUnlock = true },
                onClose = { cfg.overlayChannelReleases = false },
            )
        }
        if (cfg.overlayPreviewUnlock) {
            UnlockPreviewDialog(
                ui = ui,
                onDismiss = { cfg.overlayPreviewUnlock = false },
                onUnlocked = {
                    cfg.overlayPreviewUnlock = false
                    PreviewGateState.notifyChanged()
                },
            )
        }
        cfg.overlayCrashUploadFile?.let { zipFile ->
            if (BuildConfig.IS_PREVIEW) {
                val ctx = LocalContext.current
                PreviewCrashUploadSheet(
                    ui = ui,
                    zipFile = zipFile,
                    onShareFile = { file ->
                        val uri = androidx.core.content.FileProvider.getUriForFile(
                            ctx,
                            "${ctx.packageName}.controlpacks",
                            file,
                        )
                        ctx.startActivity(GameCrashReports.shareIntent(uri, ctx.getString(R.string.share)))
                    },
                    onDismiss = { cfg.overlayCrashUploadFile = null },
                )
            } else {
                LaunchedEffect(zipFile) { cfg.overlayCrashUploadFile = null }
            }
        }
    }

    // ---- Phase 4 Transient Overlays (Steam Cloud Import) ----
    if (store != null) {
        if (store.overlaySteamCloudImport) {
            SteamCloudImportSheet(ui) { store.overlaySteamCloudImport = false }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RustCustomResolutionDialog(ui: LauncherUi, onDismiss: () -> Unit) {
    val p = ui.preferences
    val savedW = p.optInt("customResolutionWidth")
        .takeIf { it in LauncherSettings.MIN_CUSTOM_RESOLUTION_WIDTH..LauncherSettings.MAX_CUSTOM_RESOLUTION_WIDTH }
        ?: LauncherSettings.DEFAULT_CUSTOM_RESOLUTION_WIDTH
    val savedH = p.optInt("customResolutionHeight")
        .takeIf { it in LauncherSettings.MIN_CUSTOM_RESOLUTION_HEIGHT..LauncherSettings.MAX_CUSTOM_RESOLUTION_HEIGHT }
        ?: LauncherSettings.DEFAULT_CUSTOM_RESOLUTION_HEIGHT
    var draftW by rememberSaveable { mutableStateOf(savedW.toString()) }
    var draftH by rememberSaveable { mutableStateOf(savedH.toString()) }
    var saving by remember { mutableStateOf(false) }
    val pw = draftW.trim().toIntOrNull()
    val ph = draftH.trim().toIntOrNull()
    val valid = pw != null && ph != null &&
        pw in LauncherSettings.MIN_CUSTOM_RESOLUTION_WIDTH..LauncherSettings.MAX_CUSTOM_RESOLUTION_WIDTH &&
        ph in LauncherSettings.MIN_CUSTOM_RESOLUTION_HEIGHT..LauncherSettings.MAX_CUSTOM_RESOLUTION_HEIGHT &&
        pw >= ph
    val presets = listOf(640 to 480, 800 to 600, 854 to 480, 960 to 540, 1280 to 720, 1600 to 900, 1920 to 1080)
    LauncherAlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(ui.t("自定义分辨率")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(ui.t("宽度 640–3840，高度 480–2160（横屏，宽度 ≥ 高度）。下次启动生效。"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(draftW, { draftW = it.filter(Char::isDigit).take(4) }, Modifier.weight(1f), singleLine = true, label = { Text(ui.t("宽度")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Text("×", fontSize = 16.sp)
                    OutlinedTextField(draftH, { draftH = it.filter(Char::isDigit).take(4) }, Modifier.weight(1f), singleLine = true, label = { Text(ui.t("高度")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((w0, h0) in presets) {
                        LauncherButton(onClick = { draftW = w0.toString(); draftH = h0.toString() }) { Text("${w0}×${h0}", fontSize = 11.sp) }
                    }
                }
                if (!valid) Text(ui.t("请输入有效的横屏分辨率（640×480 到 3840×2160，且宽度 ≥ 高度）。"), fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { if (!saving) onDismiss() }) { Text(ui.t("取消")) } },
        confirmButton = {
            LauncherButton(
                onClick = {
                    if (!valid) return@LauncherButton
                    saving = true
                    ui.run {
                        try {
                            ui.request(
                                "settings.save",
                                params(
                                    "preferences" to params(
                                        "customResolutionEnabled" to true,
                                        "customResolutionWidth" to pw,
                                        "customResolutionHeight" to ph,
                                        "fixed1080p" to false,
                                    ),
                                ),
                            )
                            onDismiss()
                        } finally {
                            saving = false
                        }
                    }
                },
                enabled = valid && !saving,
                highlighted = true,
            ) { Text(ui.t("保存")) }
        },
    )
}

@Composable
private fun RustEditionManageDialog(
    ui: LauncherUi,
    lib: RustLibraryState,
    source: String,
    onDismiss: () -> Unit,
) {
    val installed = ui.state.optJSONArray("installedTerraria").objects()
    val current = installed.find { it.optString("source") == source }
    val label = when (source) {
        "steam" -> "Steam"
        "gog" -> "GOG"
        else -> ui.t("Android 版")
    }
    val ready = !ui.state.optBoolean("busy")
    val resourceReady = ui.terrariaResourceReady
    val activePackage = ui.state.libraryString("androidPackage")
    val inspection = lib.peInspection
    val packages = inspection?.optJSONArray("packages").objects()
    val compatible = packages.filter { it.optString("status") == "unity" }
    val detected = compatible.firstOrNull { it.optString("packageName") == activePackage } ?: compatible.firstOrNull() ?: packages.firstOrNull()
    var packageName by rememberSaveable(source) { mutableStateOf("") }
    val selected = packages.find { it.optString("packageName") == packageName } ?: detected
    val available = compatible.isNotEmpty() && inspection?.libraryString("targetTml").orEmpty().isNotEmpty()

    LauncherAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (current != null) {
                    Text(current.optString("version"))
                    if (current.optBoolean("hasPeTextures")) Text(ui.t("带 PE 纹理"))
                    if (current.optBoolean("active")) Text(ui.t("当前使用"))
                    else if (source != "android") {
                        LibraryButton(ui.t("使用此版本"), ready) {
                            ui.action("terraria.select", params("source" to source))
                            onDismiss()
                        }
                    }
                    LibraryConfirm(ui, "卸载", label, ui.t("删除此版本的游戏资源。存档和模组会保留。"), ready) {
                        ui.action("terraria.uninstall", params("source" to source))
                        onDismiss()
                    }
                }
                if (source != "android") {
                    LibraryButton(ui.t("本地导入"), resourceReady) {
                        onDismiss()
                        lib.overlayImportKind = "terraria-$source"
                    }
                    LibraryButton(ui.t("登录并下载"), ready) {
                        onDismiss()
                        ui.navigate(source)
                    }
                } else {
                    if (packages.size > 1) {
                        LibraryChoice(
                            ui.t("切换 Terraria 版本"),
                            selected?.optString("packageName").orEmpty(),
                            packages.map {
                                it.getString("packageName") to (
                                    ui.t(if (it.optString("channel") == "google-play-jp") "日版" else "国际版") +
                                        " · " + it.getString("version")
                                    )
                            },
                        ) { packageName = it }
                    }
                    if (selected != null) {
                        Text(
                            ui.t("已检测到 Terraria {version}，共 {count} 个 APK。")
                                .replace("{version}", selected.optString("version"))
                                .replace("{count}", selected.optInt("apkCount").toString()),
                        )
                    } else {
                        Text(ui.t("本机未检测到支持的 Terraria 手机版。"))
                    }
                    LibraryButton(ui.t("重新检测"), ready && !lib.peInspectLoading) { lib.refreshPeInspection(ui) }
                    if (packages.isEmpty()) {
                        LibraryButton(ui.t("前往 Google Play")) { ui.action("terraria.mobile.openStore") }
                    } else if (selected != null) {
                        LibraryButton(
                            ui.t("使用 Android 版"),
                            resourceReady && available && selected.optString("status") == "unity" && selected.optString("packageName") != activePackage,
                        ) {
                            onDismiss()
                            if (ui.guidedSetupActive) ui.startGuidedAndroidSetup(selected)
                            else ui.action("terraria.mobile.use", params("packageName" to selected.getString("packageName")))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(ui.t("关闭")) } },
    )
}
