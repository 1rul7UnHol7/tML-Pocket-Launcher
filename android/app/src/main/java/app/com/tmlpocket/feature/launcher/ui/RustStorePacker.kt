package app.com.tmlpocket.feature.launcher.ui

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Protocol v4 binary packers for all Phase 4 screens:
 * Steam Workshop (`mods`/`workshop`/`workshop-resources`), Steam Account, GOG Account,
 * Downloads Manager, Mod Source Projects (`mod-projects`), and First-Run Notice.
 */
internal object RustStorePacker {

    private fun JSONObject.wsTag(prefix: String): String =
        optJSONArray("tags").storeStrings().firstOrNull { it.startsWith("$prefix:", true) }?.substringAfter(':').orEmpty()

    // -----------------------------------------------------------------------
    // 1. Steam Workshop Browser (Mods / Resource Packs / Worlds)
    // -----------------------------------------------------------------------

    fun packWorkshop(w: RustUiBridge.BinWriter, ui: LauncherUi, store: RustStoreState) {
        val isMod = store.wsAppId == RustStoreState.MODS_APP_ID
        val instance = ui.state.optString("activeInstance")
        val queue = ui.storeDownloads
        val completed = queue?.tasks.orEmpty().filter {
            it.instance == instance && it.method == "workshop.download" &&
                it.args.optInt("appId") == store.wsAppId && it.status == "completed"
        }
        val installedNames = if (!isMod) emptySet() else ui.state.optJSONArray("mods").objects()
            .filter { it.isNull("error") || it.optString("error").isEmpty() }
            .map { it.optString("id").lowercase(Locale.ROOT) }
            .filter(String::isNotBlank).toSet()
        val installedIds = if (isMod) {
            completed.filter { it.modId.lowercase(Locale.ROOT) in installedNames }
                .map { it.args.optString("id") }.filter(String::isNotBlank).toSet()
        } else {
            store.wsInstalledResourceIds
        }

        val visible = store.wsResults.filterNot {
            it.optString("id") in installedIds || (isMod && it.wsTag("name").lowercase(Locale.ROOT) in installedNames)
        }

        val activeFilters = (if (store.wsCategory.isNotBlank()) 1 else 0) +
            (if (store.wsVersion.isNotBlank()) 1 else 0) +
            (if (store.wsLanguage.isNotBlank()) 1 else 0)
        val filtersLabel = if (activeFilters > 0) "${ui.t("筛选")} · $activeFilters" else ui.t("筛选")
        val countText = when {
            store.wsLoading && visible.isEmpty() -> "…"
            store.wsError.isBlank() -> formatCompactCount(visible.size.toLong()) + if (store.wsHasMore) "+" else ""
            else -> ""
        }

        val sortLabel = ui.t(RustStoreState.workshopSorts.find { it.first == store.wsSort }?.second ?: "最热门")
        val daysLabel = ui.t(RustStoreState.workshopDays.find { it.first == store.wsDays }?.second ?: "3 个月")
        val filterChips = mutableListOf(
            Triple(sortLabel, "workshop.pick:sort", store.wsSort != "popular"),
            Triple(daysLabel, "workshop.pick:days", store.wsDays != "90"),
        )
        if (!isMod) {
            filterChips.add(Triple(ui.t(if (store.wsResourceType == "worlds") "世界" else "资源包"), "workshop.pick:resourceType", store.wsResourceType != "packs"))
        }
        filterChips.add(Triple(store.wsCategory.ifBlank { ui.t("全部内容") }, "workshop.pick:category", store.wsCategory.isNotBlank()))
        if (isMod) {
            filterChips.add(Triple(store.wsVersion.ifBlank { ui.t("全部版本") }, "workshop.pick:version", store.wsVersion.isNotBlank()))
            filterChips.add(Triple(store.wsLanguage.ifBlank { ui.t("全部语言") }, "workshop.pick:language", store.wsLanguage.isNotBlank()))
        }

        w.bool(isMod)
        w.bool(store.wsLoading)
        w.bool(store.wsHasMore)
        w.bool(store.wsFiltersOpen)
        w.str(store.wsSearch)
        w.str(countText)
        w.str(if (store.wsError.isNotEmpty()) ui.t(store.wsError) else "")
        w.str(ui.t("搜索名称或项目编号"))
        w.str(filtersLabel)
        w.str(if (activeFilters > 0) ui.t("重置") else "")
        w.str(ui.t("加载更多"))
        w.str(ui.t("重试"))
        w.str(ui.t("正在读取 Steam 创意工坊…"))
        w.str(ui.t("没有找到项目"))
        w.str(ui.t("试试其他关键词或分类。"))
        w.str(ui.t("模组、世界与资源包会先下载到暂存区，再按工坊内容类型校验并安装。匿名访问受 Steam 项目权限限制。"))

        w.i32(filterChips.size)
        for ((lbl, act, sel) in filterChips) {
            w.str(lbl)
            w.str(act)
            w.bool(sel)
            w.bool(true)
            w.i32(-1)
        }

        w.i32(visible.size)
        for (item in visible) {
            val id = item.optString("id")
            val rawName = item.optString("title").ifBlank { id }
            val name = stripTerrariaAndBbCode(rawName).ifBlank { id }
            val tags = item.optJSONArray("tags").storeStrings()
            val author = item.optString("author").ifBlank { item.wsTag("author") }
            val bannerUrl = item.optString("bannerUrl").ifBlank { item.optString("previewUrl") }
            val iconUrl = item.optString("previewUrl").ifBlank { bannerUrl }
            val comments = item.optLong("commentCount")
            val previews = item.optInt("previewCount")
            val modSide = item.optString("modSide").ifBlank { item.wsTag("modside") }

            val votesBadge = "★ ${formatCompactCount(item.optLong("votesUp"))}"
            val commentsBadge = if (comments > 0L) "💬 ${formatCompactCount(comments)}" else ""
            val rightBadge = when {
                previews > 1 -> "$previews ${ui.t("图")}"
                modSide.isNotBlank() -> modSide
                else -> tags.firstOrNull().orEmpty()
            }
            val subtitle = author.ifBlank { tags.take(3).joinToString(" · ").ifBlank { "ID $id" } }
            val footMeta = listOf("${formatCompactCount(item.optLong("subscriptions"))} ${ui.t("订阅")}", modSide)
                .filter(String::isNotBlank).joinToString(" · ")

            // Determine install button state for mods (and also allow 1-tap download for resources!)
            val dlTarget = params("appId" to store.wsAppId, "id" to id)
            val activeTask = queue?.matching("workshop.download", dlTarget)
            val live = activeTask?.let { queue.liveTask(it.id) }
            val livePct = live?.optInt("progress", -1)?.takeIf { it >= 0 } ?: activeTask?.savedProgress ?: -1
            val (instLabel, instAct, instState, instEnabled) = when {
                activeTask != null && activeTask.status == "running" ->
                    Quad(if (livePct >= 0) "$livePct%" else ui.t("下载中"), "nav:downloads", 1, true)
                activeTask != null && activeTask.status == "queued" ->
                    Quad(ui.t("排队中"), "nav:downloads", 1, true)
                activeTask != null && activeTask.status == "paused" ->
                    Quad(ui.t("继续"), "workshop.download:$id", 0, true)
                else ->
                    Quad(ui.t("下载"), "workshop.download:$id", 0, true)
            }

            w.str(id)
            w.str(name)
            w.str(subtitle)
            w.str(votesBadge)
            w.str(commentsBadge)
            w.str(rightBadge)
            w.str(footMeta)
            w.str(instLabel)
            w.str(instAct)
            w.u8(instState)
            w.bool(instEnabled)
            w.u64(store.wsThumbIds[bannerUrl] ?: 0L)
            w.u64(store.wsThumbIds[iconUrl] ?: 0L)
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    // -----------------------------------------------------------------------
    // 2. Steam Account & Terraria Library (via ScreenMode::Settings standalone)
    // -----------------------------------------------------------------------

    fun packSteam(w: RustUiBridge.BinWriter, ui: LauncherUi, store: RustStoreState) {
        val account = store.storeStatus?.optJSONObject("steam")
        val phase = account?.optString("phase") ?: "loading"
        val enabled = !store.steamPending && !ui.state.optBoolean("busy")

        // SettingsState header (standalone = true, no categories, no embedded patches)
        w.bool(true)
        w.str("")
        w.str("")
        w.i32(0)
        w.bool(false)

        val panels = mutableListOf<PanelSpec>()

        if (phase == "ready" && account != null) {
            val acctPanel = PanelSpec(title = "Steam")
            acctPanel.addAction(
                title = account.optString("account").ifBlank { "Steam" },
                detail = ui.t("已连接"),
                icon = 21,
                badge = ui.t(if (account.optBoolean("owned")) "拥有 Terraria" else "未拥有游戏"),
                buttons = listOf(BtnSpec(ui.t("退出登录"), "steam.logout", style = 3, enabled = enabled)),
            )
            acctPanel.addAction(
                title = ui.t("Steam 云存档与订阅导入"),
                detail = ui.t("从 Steam Cloud 单向导入世界/角色（覆盖前自动备份），或批量下载已订阅工坊模组。"),
                buttons = listOf(BtnSpec(ui.t("云导入"), "steam.cloudImport", style = 2, enabled = enabled)),
            )
            val errText = store.steamFailure.ifEmpty { store.storeConnectionError }
            if (errText.isNotEmpty()) acctPanel.addBanner(ui.t(errText), tone = 2)
            panels.add(acctPanel)

            // Terraria Library Card
            val details = store.steamDetails
            val libPanel = PanelSpec(title = ui.t("你的游戏库"))
            libPanel.addHero(
                icon = 19,
                thumbId = store.steamHeaderThumbId,
                title = details?.optString("name")?.ifBlank { "Terraria" } ?: "Terraria",
                subtitle = details?.optString("description")?.ifBlank { ui.t("从 Steam 下载已购 Terraria 的游戏资源。") }
                    ?: ui.t("从 Steam 下载已购 Terraria 的游戏资源。"),
                badge = ui.t(if (account.optBoolean("owned")) "拥有 Terraria" else "未拥有游戏"),
            )
            val kv = mutableListOf(
                ui.t("分支") to "Linux · public",
                ui.t("内容") to ui.t("游戏资源 Content"),
                ui.t("安装") to ui.t("下载后自动校验"),
            )
            details?.optString("releaseDate")?.takeIf(String::isNotBlank)?.let { kv.add(ui.t("发行日期") to it) }
            details?.optJSONArray("developers").storeStrings().takeIf { it.isNotEmpty() }?.let { kv.add(ui.t("开发商") to it.joinToString(", ")) }
            details?.optJSONArray("genres").storeStrings().takeIf { it.isNotEmpty() }?.let { kv.add(ui.t("类型") to it.joinToString(" · ")) }
            libPanel.addKv(kv)

            val existing = ui.storeDownloads?.matching("store.steam.download", JSONObject())
            val dlLabel = ui.t(if (existing != null) "查看下载进度" else "下载 Terraria 资源")
            val dlNote = ui.t(
                if (!ui.state.isNull("terraria")) "本机已有资源，重新下载将更新资源文件。模组与存档保留。"
                else "下载完成后会自动安装到启动器。模组与存档保留。",
            )
            libPanel.addAction(
                title = ui.t("Steam 游戏资源"),
                detail = dlNote,
                buttons = listOf(
                    BtnSpec(dlLabel, if (existing != null) "nav:downloads" else "steam.downloadTerraria", style = 1, enabled = account.optBoolean("owned") || existing != null),
                    BtnSpec(ui.t("刷新详情"), "steam.refreshDetails", enabled = !store.steamDetailsLoading),
                    BtnSpec(ui.t("查看下载"), "nav:downloads"),
                ),
            )
            if (store.steamDetailsError.isNotEmpty()) libPanel.addBanner(ui.t(store.steamDetailsError), tone = 2)
            if (details?.optBoolean("stale") == true) libPanel.addBanner(ui.t("Steam 暂时不可用，显示已缓存的详情。"))
            panels.add(libPanel)
        } else {
            val auth = phase in setOf("connecting", "reconnecting", "authenticating", "confirmation", "email", "device")
            val loginPanel = PanelSpec(
                title = if (phase in setOf("confirmation", "email", "device")) "STEAM GUARD" else "Steam · ${ui.t("账户登录")}",
                subtitle = ui.t("安全连接"),
            )
            val errText = store.steamFailure.ifEmpty { store.storeConnectionError }
            if (errText.isNotEmpty()) loginPanel.addBanner(ui.t(errText), tone = 2)
            val msg = account?.optString("message").orEmpty()
            if (msg.isNotBlank() && phase !in setOf("idle", "signedOut", "loading")) {
                loginPanel.addBanner(ui.t(msg), tone = if (phase == "error") 2 else 0)
            }
            when {
                phase == "loading" -> {
                    loginPanel.addBanner(ui.t("正在检查 Steam 连接状态…"))
                }
                phase == "email" || phase == "device" -> {
                    loginPanel.addAction(
                        title = ui.t(if (phase == "email") "查看你的电子邮箱" else "输入 Steam Guard 动态码"),
                        buttons = listOf(
                            BtnSpec(ui.t("输入验证码"), "prompt:steam.guard", style = 1, enabled = !store.steamPending),
                            BtnSpec(ui.t("取消登录"), "steam.logout", style = 3, enabled = enabled),
                        ),
                    )
                }
                auth -> {
                    loginPanel.addAction(
                        title = ui.t(if (phase == "confirmation") "在 Steam 手机应用中确认" else "正在连接 Steam…"),
                        buttons = listOf(BtnSpec(ui.t("取消登录"), "steam.logout", style = 3, enabled = enabled)),
                    )
                }
                account?.optBoolean("canReconnect") == true -> {
                    loginPanel.addAction(
                        title = account.optString("account"),
                        detail = ui.t("已保存加密会话令牌，可直接恢复连接。"),
                        icon = 21,
                        buttons = listOf(
                            BtnSpec(ui.t("恢复 Steam 连接"), "steam.reconnect", style = 1, enabled = enabled),
                            BtnSpec(ui.t("使用其他账户"), "steam.logout", enabled = enabled),
                        ),
                    )
                }
                else -> {
                    loginPanel.addAction(
                        title = ui.t("登录 Steam"),
                        detail = ui.t("输入 Steam 账户名与密码以验证 Terraria 所有权并下载游戏资源。"),
                        icon = 21,
                        buttons = listOf(
                            BtnSpec(ui.t("登录 Steam"), "prompt:steam.login", style = 1, enabled = enabled),
                            BtnSpec(ui.t("测试 Steam 连接"), "steam.probe", enabled = enabled),
                        ),
                    )
                }
            }
            loginPanel.addBanner(ui.t("密码不会保存，会话令牌在设备上加密保存。"))

            val diagText = account?.optString("diagnostics").orEmpty()
            if (store.steamProbe != null || diagText.isNotBlank()) {
                loginPanel.addAction(
                    title = ui.t("Steam 连接诊断"),
                    buttons = listOf(BtnSpec(ui.t(if (store.steamDiagOpen) "收起" else "展开"), "steam.toggleDiag", style = 2)),
                )
                if (store.steamDiagOpen) {
                    val probe = store.steamProbe
                    if (probe != null) {
                        val lines = buildList {
                            probe.optString("message").takeIf(String::isNotBlank)?.let { add(ui.t(it)) }
                            probe.optJSONArray("attempts").objects().forEach { a ->
                                val ok = a.optBoolean("ok")
                                add("${ui.t(a.optString("route"))} · ${ui.t(if (ok) "已连接" else a.optString("reason", "网络连接失败"))}")
                            }
                        }
                        loginPanel.addBanner(lines.joinToString("\n"))
                    } else if (diagText.isNotBlank()) {
                        loginPanel.addBanner(diagText)
                    }
                }
            }
            panels.add(loginPanel)
        }

        w.i32(panels.size)
        for (p in panels) p.writeTo(w)
    }

    // -----------------------------------------------------------------------
    // 3. GOG Account & Installers (via ScreenMode::Settings standalone)
    // -----------------------------------------------------------------------

    fun packGog(w: RustUiBridge.BinWriter, ui: LauncherUi, store: RustStoreState) {
        val account = store.gogAccount
        val ready = account?.optString("phase") == "ready"
        val owned = account?.optBoolean("owned") == true

        w.bool(true)
        w.str("")
        w.str("")
        w.i32(0)
        w.bool(false)

        val panel = PanelSpec(title = "GOG")
        if (store.gogError.isNotEmpty()) {
            panel.addBanner(ui.t(store.gogError), tone = 2, btnLabel = ui.t("打开 GOG 官方登录"), btnAction = "gog.authorize")
        }
        if (account == null && store.gogError.isEmpty()) {
            panel.addBanner(ui.t("正在准备商店连接…"))
        }
        if (account != null) {
            panel.addAction(
                title = account.optString("account").ifBlank { "GOG" },
                detail = ui.t(account.optString("message").ifBlank { "已连接" }),
                icon = 22,
                badge = if (ready) ui.t(if (owned) "拥有 Terraria" else "未拥有游戏") else "",
                buttons = if (ready || account.optString("phase") == "error") {
                    listOf(BtnSpec(ui.t("退出登录"), "gog.logout", style = 3, enabled = !store.gogPending && !ui.state.optBoolean("busy")))
                } else emptyList(),
            )
            if (ready && owned) {
                if (store.gogInstallers.isNotEmpty()) {
                    panel.addChips(
                        title = ui.t("Terraria Linux 资源版本"),
                        chips = store.gogInstallers.map { ins ->
                            val id = ins.optString("id")
                            val lbl = listOf(
                                ins.optString("version").ifBlank { ins.optString("name") },
                                ins.optString("language"),
                                "${(ins.optLong("size") + 1048575L) / 1048576L} MB",
                            ).filter(String::isNotBlank).joinToString(" · ")
                            Triple(lbl, "gog.selectInstaller:$id", id == store.gogSelectedInstallerId)
                        },
                    )
                }
                panel.addAction(
                    title = ui.t("下载游戏资源"),
                    detail = if (store.gogLoading) ui.t("正在读取可下载版本…") else "",
                    buttons = listOf(
                        BtnSpec(ui.t("下载 Terraria 资源"), "gog.download", style = 1, enabled = store.gogSelectedInstallerId.isNotBlank() && !store.gogPending),
                        BtnSpec(ui.t("读取可下载版本"), "gog.refreshInstallers", enabled = !store.gogLoading && !store.gogPending),
                    ),
                )
            }
        }
        panel.addBanner(ui.t("在独立的 GOG 官方页面完成授权；仅提取安装包中的游戏数据。密码不会保存；登录令牌由 Android Keystore 加密保存。"))

        w.i32(1)
        panel.writeTo(w)
    }

    // -----------------------------------------------------------------------
    // 4. Downloads Manager
    // -----------------------------------------------------------------------

    private val dlStatusLabels = mapOf(
        "queued" to "等待下载",
        "running" to "下载进行中",
        "paused" to "已暂停",
        "completed" to "安装完成",
        "failed" to "下载未完成",
        "cancelled" to "下载已取消",
    )

    fun packDownloads(w: RustUiBridge.BinWriter, ui: LauncherUi) {
        val queue = ui.storeDownloads
        val all = queue?.tasks?.toList().orEmpty()
        val ordered = all.filter { it.status == "running" } +
            all.filter { it.status == "queued" } +
            all.asReversed().filter { !it.active }

        w.u8(queue?.simultaneousDownloads ?: 3)
        w.bool(ordered.any { !it.active })
        w.str(ui.t("下载任务"))
        w.str(ui.t("同时下载数量"))
        w.str(ui.t("删除所有记录"))
        w.str(ui.t("清除已完成、失败、已取消和已暂停的记录？已安装文件会保留，正在下载和排队的任务会继续。"))
        w.str(ui.t("还没有下载任务"))
        w.str("${ui.t("浏览下载资源")}  →")

        w.i32(ordered.size)
        for (task in ordered) {
            val running = task.status == "running"
            val current = if (running) queue?.liveTask(task.id) else null
            val pct = current?.optInt("progress", -1)?.takeIf { it >= 0 }
                ?: if (task.status in setOf("paused", "failed", "running", "queued")) task.savedProgress else -1
            val msg = current?.optString("message").takeIf { !it.isNullOrBlank() } ?: task.message
            val ico = when {
                task.method == "workshop.download" && task.args.optInt("appId") == 105600 -> 17
                task.method == "workshop.download" -> 2
                task.resumable -> 20
                else -> 19
            }
            val sizeStr = if (task.downloadedBytes > 0) String.format(Locale.US, "%.2f MB", task.downloadedBytes / 1_000_000.0) else ""
            val btns = mutableListOf<BtnSpec>()
            val canCancel = task.status == "queued" || current?.optBoolean("canCancel") == true
            if (canCancel) {
                btns.add(BtnSpec(ui.t(if (task.resumable) "暂停" else "取消任务"), "downloads.cancel:${task.id}", style = 3, enabled = task.id !in (queue?.cancelling ?: emptyMap())))
            }
            if (!task.active) {
                if (task.status == "completed") {
                    val dest = when {
                        task.method == "download" -> "versions"
                        task.method != "workshop.download" -> "games"
                        task.args.optInt("appId") == 105600 -> "textures"
                        else -> "manage"
                    }
                    btns.add(BtnSpec(ui.t("查看已安装资源"), "nav:$dest", style = 1))
                } else {
                    btns.add(BtnSpec(ui.t(if (task.resumable) "继续下载" else "重新下载"), "downloads.retry:${task.id}", style = 1))
                    if (task.method == "store.steam.download") {
                        btns.add(BtnSpec(ui.t("管理 Steam 连接"), "nav:steam", style = 2))
                    }
                }
                btns.add(BtnSpec(ui.t("删除记录"), "downloads.remove:${task.id}"))
            }

            // Check if completed mod task has dependencies to inspect / download
            val mod = ui.state.optJSONArray("mods").objects().find {
                task.modId.isNotEmpty() && it.optString("id") == task.modId && task.instance == ui.state.optString("activeInstance")
            }
            if (mod != null) {
                val deps = mod.optJSONArray("dependencies").objects()
                val missingDeps = deps.filter { it.optString("status") in setOf("missing", "outdated") }
                if (missingDeps.isNotEmpty()) {
                    btns.add(BtnSpec("${ui.t("下载依赖")} (${missingDeps.size})", "downloads.deps:${task.modId}", style = 2))
                }
            }

            w.u64(task.id)
            w.u8(ico)
            w.str(ui.t(task.source))
            w.str(task.name)
            w.str(ui.t(dlStatusLabels[task.status] ?: task.status))
            w.str(sizeStr)
            w.str(if (msg.isNotBlank()) ui.t(msg) else "")
            w.i32(pct)
            w.bool(running)
            w.bool(task.status == "failed")
            w.bool(task.status == "completed")
            w.i32(btns.size)
            for (b in btns) {
                w.str(b.label); w.str(b.action); w.u8(b.style); w.bool(b.enabled)
            }
        }
    }

    // -----------------------------------------------------------------------
    // 5. Mod Source Projects (ModSources)
    // -----------------------------------------------------------------------

    fun packModProjects(w: RustUiBridge.BinWriter, context: Context, ui: LauncherUi, store: RustStoreState) {
        w.bool(store.modProjectsBusy)
        w.bool(File(context.filesDir, "editor-session.json").isFile)
        w.str(if (store.modProjectsError.isNotEmpty()) ui.t(store.modProjectsError) else "")
        w.str(ui.t("源码项目"))
        w.str(ui.t("当前实例 · ModSources"))
        w.str(ui.t("新建项目"))
        w.str(ui.t("导入源码目录"))
        w.str(ui.t("刷新"))
        w.str(ui.t("还没有源码项目，可新建或导入含 build.txt 的目录。"))
        w.str(ui.t("继续编辑旧版项目"))
        w.str(ui.t("正在读取项目…"))

        w.i32(store.modProjects.size)
        for (dir in store.modProjects) {
            w.str(dir.name)
            w.str("ModSources/${dir.name}")
            w.str(dir.absolutePath)
            w.u64(store.modProjectThumbIds[dir.absolutePath] ?: 0L)
        }
    }

    // -----------------------------------------------------------------------
    // 6. First-Run Legal Notice Screen
    // -----------------------------------------------------------------------

    fun packNotice(w: RustUiBridge.BinWriter, ui: LauncherUi, store: RustStoreState) {
        w.bool(store.noticeSaving)
        w.bool(store.noticeFailed)
        w.str(ui.t("使用前请阅读"))
        w.str(ui.t("无法保存同意状态，请重试。"))
        w.str(ui.t("退出启动器"))
        w.str(ui.t(if (store.noticeSaving) "正在保存…" else "同意并进入"))

        val sections = listOf(
            Triple(
                ui.t("法律声明"),
                listOf(
                    ui.t("该项目为社区工具，与 Re-Logic、tModLoader、Valve、GOG 无官方隶属关系。"),
                    ui.t("Terraria 及第三方素材和商标归各自权利人所有。请通过合法渠道取得游戏资源，并遵守相应的使用条款。"),
                    ui.t("启动器自有代码采用 GPL-3.0-only 许可，第三方组件适用各自的许可条款。"),
                ).joinToString("\n\n"),
                listOf(
                    ui.t("开源许可证") to "$projectSite/blob/HEAD/LICENSE",
                    ui.t("第三方声明") to "$projectSite/blob/HEAD/THIRD_PARTY_NOTICES.md",
                ),
            ),
            Triple(
                ui.t("使用注意事项"),
                listOf(
                    "• ${ui.t("导入游戏和模组前，请确认 Terraria、tModLoader 与模组的版本兼容。")}",
                    "• ${ui.t("更新游戏、更换模组或清理应用数据前，请先备份角色和世界存档。")}",
                ).joinToString("\n"),
                emptyList(),
            ),
            Triple(
                ui.t("如何反馈问题"),
                listOf(
                    "1. ${ui.t("在项目的 GitHub Issues 搜索是否已有同类问题。找不到时，创建一个新 Issue。")}",
                    "2. ${ui.t("写明手机型号、Android 版本、启动器和 tModLoader 版本，附上复现步骤、预期结果和实际结果。若问题与模组有关，请提供模组名称及版本。")}",
                    "3. ${ui.t("可从「设置 → 关于 → 诊断日志」查看并导出日志。分享前请移除账号、令牌等个人信息，并避免上传游戏资源文件。")}",
                ).joinToString("\n"),
                listOf(ui.t("查看 GitHub Issues") to "$projectSite/issues"),
            ),
        )
        w.i32(sections.size)
        for ((heading, body, links) in sections) {
            w.str(heading)
            w.str(body)
            w.i32(links.size)
            for ((lbl, url) in links) {
                w.str(lbl)
                w.str(url)
            }
        }
    }

    // ---- Compact SettingPanel serializer helpers for Steam & GOG ----

    private data class BtnSpec(val label: String, val action: String, val style: Int = 0, val enabled: Boolean = true)

    private class PanelSpec(val title: String, val subtitle: String = "") {
        private val blocks = mutableListOf<(RustUiBridge.BinWriter) -> Unit>()

        fun addBanner(text: String, tone: Int = 0, btnLabel: String = "", btnAction: String = "") {
            blocks.add { w -> w.u8(0); w.str(text); w.u8(tone); w.str(btnLabel); w.str(btnAction) }
        }

        fun addAction(title: String, detail: String = "", icon: Int = 255, badge: String = "", buttons: List<BtnSpec> = emptyList()) {
            blocks.add { w ->
                w.u8(1); w.str(title); w.str(detail); w.u8(icon); w.str(badge)
                w.i32(buttons.size)
                for (b in buttons) { w.str(b.label); w.str(b.action); w.u8(b.style); w.bool(b.enabled) }
            }
        }

        fun addChips(title: String, chips: List<Triple<String, String, Boolean>>) {
            blocks.add { w ->
                w.u8(3); w.str(title); w.str(""); w.str("")
                w.i32(chips.size)
                for ((lbl, act, sel) in chips) { w.str(lbl); w.str(act); w.bool(sel); w.bool(true); w.i32(-1) }
            }
        }

        fun addKv(pairs: List<Pair<String, String>>) {
            blocks.add { w ->
                w.u8(6); w.i32(pairs.size)
                for ((k, v) in pairs) { w.str(k); w.str(v) }
            }
        }

        fun addHero(icon: Int, thumbId: Long, title: String, subtitle: String, badge: String) {
            blocks.add { w -> w.u8(9); w.u8(icon); w.u64(thumbId); w.str(title); w.str(subtitle); w.str(badge) }
        }

        fun writeTo(w: RustUiBridge.BinWriter) {
            w.str(title); w.str(subtitle)
            w.bool(false); w.bool(true); w.str("")
            w.bool(false); w.bool(false); w.str(""); w.str("")
            w.i32(blocks.size)
            for (b in blocks) b(w)
        }
    }
}
