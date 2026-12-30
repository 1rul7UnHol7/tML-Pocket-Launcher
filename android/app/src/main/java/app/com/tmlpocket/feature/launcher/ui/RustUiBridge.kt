package app.com.tmlpocket.feature.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import app.com.tmlpocket.feature.launcher.LauncherAppIcon
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import android.view.Surface
import androidx.core.content.ContextCompat
import app.com.tmlpocket.R
import app.com.tmlpocket.core.platform.loadNativeLibrary
import app.com.tmlpocket.feature.game.GameCrashReports
import app.com.tmlpocket.feature.launcher.launcherThemeStyle
import app.com.tmlpocket.feature.launcher.launcherThemeMode
import app.com.tmlpocket.feature.patches.PatchRepository
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.DateFormat
import java.util.Date
import kotlin.math.ceil

/**
 * Thin JNI bridge to `libtml_ui.so` (`tml-launcher-ui-rs` OpenGL ES 3.0 Liquid Glass UI engine).
 * Implements binary state protocol v8 covering 100% of Launcher screens (Home, Library, Settings,
 * Controls, Logs, Activity, News, Store, Workshop, Downloads, Mod Projects, First-Run Notice, Crash Report).
 */
internal object RustUiBridge {
    private const val TAG = "tMLRustUI"

    val isLoaded: Boolean = try {
        loadNativeLibrary("tml_ui")
        true
    } catch (error: UnsatisfiedLinkError) {
        Log.w(TAG, "libtml_ui.so unavailable; falling back to Compose UI", error)
        false
    }

    val supportedPages = setOf(
        "home",
        "games",
        "versions",
        "installed-versions",
        "instances",
        "manage",
        "packs",
        "players",
        "worlds",
        "textures",
        "backups",
        "files",
        "patches",
        "settings",
        "storage",
        "about",
        "controls",
        "logs",
        "activity",
        "news",
        "mods",
        "workshop",
        "workshop-resources",
        "steam",
        "gog",
        "downloads",
        "mod-projects",
    )

    @JvmStatic external fun nativeCreate(density: Float): Long
    @JvmStatic external fun nativeDestroy(handle: Long)
    @JvmStatic external fun nativeSetSurface(handle: Long, surface: Surface?): Boolean
    @JvmStatic external fun nativeResize(handle: Long, width: Int, height: Int, density: Float)
    @JvmStatic external fun nativeUploadIcon(handle: Long, iconId: Int, width: Int, height: Int, rgba: ByteArray)
    @JvmStatic external fun nativeUploadThumb(handle: Long, thumbId: Long, width: Int, height: Int, rgba: ByteArray)
    @JvmStatic external fun nativeSetState(handle: Long, stateBytes: ByteArray): Boolean
    @JvmStatic external fun nativeTouch(handle: Long, action: Int, x: Float, y: Float)
    @JvmStatic external fun nativeScroll(handle: Long, x: Float, y: Float, deltaY: Float)
    @JvmStatic external fun nativeBack(handle: Long): Boolean
    @JvmStatic external fun nativePrepareFrame(handle: Long, dtSecs: Float): Boolean
    @JvmStatic external fun nativeNeedsRedraw(handle: Long): Boolean
    @JvmStatic external fun nativeRenderFrame(handle: Long, rebuildLayout: Boolean)
    @JvmStatic external fun nativePollTextRequest(handle: Long): ByteArray?
    @JvmStatic external fun nativeUploadTextGlyph(
        handle: Long,
        hash: Long,
        fontPxQ: Int,
        bold: Boolean,
        maxWidthQ: Int,
        maxLines: Int,
        align: Int,
        width: Int,
        height: Int,
        alpha: ByteArray?,
    )
    @JvmStatic external fun nativePollAction(handle: Long): String?

    private data class IconResource(val id: Int, val resId: Int, val monochrome: Boolean, val sizePx: Int)

    private fun iconResources(density: Float): List<IconResource> {
        val ico = (32f * density).toInt().coerceIn(48, 96)
        val logo = (48f * density).toInt().coerceIn(64, 144)
        return listOf(
            IconResource(0, R.drawable.launcher_home, true, ico),
            IconResource(1, R.drawable.launcher_game, true, ico),
            IconResource(2, R.drawable.launcher_mod, true, ico),
            IconResource(3, R.drawable.launcher_wrench, true, ico),
            IconResource(4, R.drawable.launcher_sliders, true, ico),
            IconResource(5, R.drawable.launcher_settings, true, ico),
            IconResource(6, R.drawable.launcher_play, true, ico),
            IconResource(7, R.drawable.launcher_check, true, ico),
            IconResource(8, R.drawable.launcher_chevron, true, ico),
            IconResource(9, R.drawable.launcher_download, true, ico),
            IconResource(10, R.drawable.launcher_info, true, ico),
            IconResource(11, R.drawable.launcher_file, true, ico),
            IconResource(12, R.drawable.launcher_folder, true, ico),
            IconResource(13, R.drawable.launcher_patch, true, ico),
            IconResource(14, R.drawable.launcher_user, true, ico),
            IconResource(15, R.drawable.launcher_close, true, ico),
            IconResource(16, R.drawable.launcher_reset, true, ico),
            IconResource(17, R.drawable.launcher_wallpaper, true, ico),
            IconResource(19, R.drawable.launcher_terraria, false, logo),
            IconResource(20, R.drawable.launcher_tmodloader, false, logo),
            IconResource(21, R.drawable.library_steam_brand, true, logo),
            IconResource(22, R.drawable.library_gog_brand, true, logo),
            IconResource(23, R.drawable.library_terraria_mobile, false, logo),
            IconResource(24, R.drawable.launcher_plus, true, ico),
            IconResource(25, R.drawable.launcher_trash, true, ico),
            IconResource(26, R.drawable.launcher_search, true, ico),
            IconResource(27, R.drawable.library_lock, true, ico),
            IconResource(28, R.drawable.library_unlock, true, ico),
            IconResource(29, R.drawable.launcher_arrow, true, ico),
            IconResource(30, R.drawable.launcher_export, true, ico),
            IconResource(31, R.drawable.launcher_chart, true, ico),
            IconResource(32, R.drawable.launcher_joystick, true, ico),
            IconResource(33, R.drawable.launcher_layout, true, ico),
            IconResource(34, R.drawable.launcher_copy, true, ico),
            IconResource(35, R.drawable.launcher_pocket_launcher, false, logo),
            IconResource(36, R.drawable.steam_icon, true, logo),
            IconResource(37, R.drawable.steam_cloud_import, true, ico),
            IconResource(38, R.drawable.steam_lock, true, ico),
        )
    }

    fun uploadAllIcons(context: Context, handle: Long, density: Float, logoOnly: Boolean = false) {
        if (!isLoaded || handle == 0L) return
        for (item in iconResources(density)) {
            if (logoOnly && item.id != 35) continue
            runCatching {
                val bmp = if (item.monochrome) {
                    val d = ContextCompat.getDrawable(context, item.resId)?.mutate() ?: return@runCatching
                    val b = Bitmap.createBitmap(item.sizePx, item.sizePx, Bitmap.Config.ARGB_8888)
                    val c = Canvas(b)
                    d.setBounds(0, 0, item.sizePx, item.sizePx)
                    d.colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
                    d.draw(c)
                    b
                } else {
                    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                    val appIcon = item.id == 35
                    val drawable = if (appIcon) LauncherAppIcon.inAppDrawableRes(LauncherAppIcon.readSavedPreset(context)) else item.resId
                    val custom = if (appIcon) LauncherAppIcon.loadCustomBitmap(context) else null
                    // The launcher owns the cached bitmap. Only recycle our private copy.
                    val decoded = custom?.copy(Bitmap.Config.ARGB_8888, false)
                        ?: BitmapFactory.decodeResource(context.resources, drawable, opts) ?: return@runCatching
                    if (item.sizePx > 0 && (decoded.width > item.sizePx * 2 || decoded.height > item.sizePx * 2)) {
                        val scaled = Bitmap.createScaledBitmap(decoded, item.sizePx, item.sizePx, true)
                        if (scaled !== decoded) decoded.recycle()
                        scaled
                    } else {
                        decoded
                    }
                }
                try {
                    val rgba = bitmapToStraightRgba(bmp, item.monochrome)
                    nativeUploadIcon(handle, item.id, bmp.width, bmp.height, rgba)
                } finally {
                    bmp.recycle()
                }
            }.onFailure { Log.w(TAG, "Failed to upload icon ${item.id}", it) }
        }
    }

    internal fun bitmapToStraightRgba(bmp: Bitmap, pureWhiteAlpha: Boolean): ByteArray {
        val w = bmp.width
        val h = bmp.height
        val buf = ByteBuffer.allocate(w * h * 4)
        bmp.copyPixelsToBuffer(buf)
        val out = buf.array()
        var i = 0
        val n = out.size
        if (pureWhiteAlpha) {
            while (i + 3 < n) {
                val a = out[i + 3].toInt() and 0xFF
                if (a == 0) {
                    out[i] = 0
                    out[i + 1] = 0
                    out[i + 2] = 0
                } else {
                    out[i] = 0xFF.toByte()
                    out[i + 1] = 0xFF.toByte()
                    out[i + 2] = 0xFF.toByte()
                }
                i += 4
            }
        } else {
            while (i + 3 < n) {
                val a = out[i + 3].toInt() and 0xFF
                if (a in 1..254) {
                    out[i] = (((out[i].toInt() and 0xFF) * 255) / a).coerceAtMost(255).toByte()
                    out[i + 1] = (((out[i + 1].toInt() and 0xFF) * 255) / a).coerceAtMost(255).toByte()
                    out[i + 2] = (((out[i + 2].toInt() and 0xFF) * 255) / a).coerceAtMost(255).toByte()
                }
                i += 4
            }
        }
        return out
    }

    fun servicePendingTextRequests(handle: Long, paint: TextPaint, font: Typeface): Boolean {
        if (!isLoaded || handle == 0L) return false
        var uploadedAny = false
        while (true) {
            val req = nativePollTextRequest(handle) ?: break
            if (req.size < 23) break
            val bb = ByteBuffer.wrap(req).order(ByteOrder.LITTLE_ENDIAN)
            val hash = bb.long
            val fontPxQ = bb.short.toInt() and 0xFFFF
            val bold = bb.get().toInt() != 0
            val maxWidthQ = bb.short.toInt() and 0xFFFF
            val maxLines = bb.get().toInt() and 0xFF
            val align = bb.get().toInt() and 0xFF
            val fontPx = bb.float
            val textLen = bb.int
            if (textLen < 0 || 23 + textLen > req.size) continue
            val text = String(req, 23, textLen, Charsets.UTF_8)

            paint.reset()
            paint.flags = Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG
            paint.color = Color.WHITE
            paint.textSize = fontPx.coerceIn(8f, 220f)
            paint.typeface = if (bold) Typeface.create(font, Typeface.BOLD) else font

            val maxW = maxWidthQ.coerceIn(1, 4092)
            val layoutAlign = when (align) {
                1 -> Layout.Alignment.ALIGN_CENTER
                2 -> Layout.Alignment.ALIGN_OPPOSITE
                else -> Layout.Alignment.ALIGN_NORMAL
            }
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxW)
                .setAlignment(layoutAlign)
                .setMaxLines(maxLines.coerceIn(1, 32))
                .setEllipsize(TextUtils.TruncateAt.END)
                .setIncludePad(false)
                .build()

            var maxLineW = 0f
            for (line in 0 until layout.lineCount) {
                val lw = layout.getLineWidth(line)
                if (lw > maxLineW) maxLineW = lw
            }
            val bmpW = if (layout.lineCount <= 1 || (align == 0 && layout.getParagraphDirection(0) >= 0)) {
                ceil(maxLineW.toDouble()).toInt().coerceIn(1, maxW)
            } else {
                maxW.coerceAtLeast(1)
            }
            val bmpH = layout.height.coerceIn(1, 2048)

            val drawLayout = if (layout.lineCount <= 1 && align != 0 && bmpW < maxW) {
                StaticLayout.Builder.obtain(text, 0, text.length, paint, bmpW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setMaxLines(1)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setIncludePad(false)
                    .build()
            } else {
                layout
            }

            val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bmp)
                drawLayout.draw(canvas)
                val pixels = IntArray(bmpW * bmpH)
                bmp.getPixels(pixels, 0, bmpW, 0, 0, bmpW, bmpH)
                val alpha = ByteArray(pixels.size)
                for (i in pixels.indices) {
                    alpha[i] = (pixels[i] ushr 24).toByte()
                }
                nativeUploadTextGlyph(handle, hash, fontPxQ, bold, maxWidthQ, maxLines, align, bmpW, bmpH, alpha)
                uploadedAny = true
            } finally {
                bmp.recycle()
            }
        }
        return uploadedAny
    }

    private fun routeIconId(route: String): Int = when (route) {
        "home" -> 0
        "games", "versions", "instances" -> 1
        "mods", "workshop" -> 2
        "manage" -> 3
        "controls" -> 4
        "settings", "about" -> 5
        "downloads", "tasks", "browse" -> 9
        "logs", "news" -> 11
        "patches" -> 13
        "accounts", "steam", "gog" -> 14
        "activity" -> 16
        "workshop-resources" -> 17
        else -> 12
    }

    private fun railIndexFor(page: String): Int = when (mainRailRoute(page)) {
        "home" -> 0
        "games" -> 1
        "mods" -> 2
        "manage" -> 3
        "controls" -> 4
        "settings" -> 5
        else -> 0
    }

    private fun releaseChannelLabel(ui: LauncherUi, index: JSONObject, version: String): String {
        val release = index.optJSONObject(version.trim().trimStart('v', 'V')) ?: return ui.t("发行通道未知")
        val channel = ui.t(if (release.optBoolean("preview")) "预览版" else "稳定版")
        return listOf(channel, release.optString("published")).filter(String::isNotEmpty).joinToString(" · ")
    }

    private fun modSideLabel(mod: JSONObject): String = when (mod.optInt("side", -1)) {
        0 -> "Both"
        1 -> "Client"
        2 -> "Server"
        3 -> "NoSync"
        else -> mod.optString("side").takeIf { it.isNotBlank() && it.toIntOrNull() == null } ?: "Both"
    }

    internal class BinWriter(initialCap: Int = 4096) {
        private val out = ByteArrayOutputStream(initialCap)
        fun u8(v: Int) = out.write(v and 0xFF)
        fun bool(v: Boolean) = out.write(if (v) 1 else 0)
        fun i32(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }
        fun f32(v: Float) = i32(java.lang.Float.floatToRawIntBits(v))
        fun u64(v: Long) {
            for (shift in 0..56 step 8) out.write(((v ushr shift) and 0xFFL).toInt())
        }
        fun str(s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            i32(b.size)
            out.write(b)
        }
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    /**
     * Packs the complete launcher snapshot into binary protocol v8.
     */
    fun packState(
        context: Context,
        ui: LauncherUi,
        lib: RustLibraryState,
        cfg: RustSettingsState,
        store: RustStoreState,
        noticeAccepted: Boolean,
        pendingCrash: GameCrashReports.Report?,
        systemDark: Boolean,
        activeDownloadsCount: Int,
        localModal: String?,
        activeSearchKey: String = "",
    ): ByteArray {
        val state = ui.state
        val prefs = ui.preferences
        val page = ui.page
        val w = BinWriter()

        val skinCode = when (prefs.launcherThemeStyle) {
            "tml" -> 1
            "liquid" -> 0
            "aero" -> 3
            "abyss" -> 4
            else -> 2
        }
        val dark = when (prefs.launcherThemeMode) {
            "dark", "tml" -> true
            "light" -> false
            else -> systemDark
        }
        val screenMode = when {
            !noticeAccepted -> 22
            ui.runtimeDownloadScreenVisible || cfg.updateDownloadActive -> 1
            else -> when (page) {
                "games" -> 2
                "versions" -> 3
                "installed-versions" -> 4
                "instances" -> 5
                "manage" -> 6
                "packs" -> 7
                "players" -> 8
                "worlds" -> 9
                "textures" -> 10
                "backups" -> 11
                "files" -> 12
                "patches" -> 13
                "settings", "storage", "about" -> 14
                "gog" -> 24
                "steam" -> 23
                "controls" -> 15
                "logs" -> 16
                "activity" -> 17
                "news" -> 18
                "mods", "workshop", "workshop-resources" -> 19
                "downloads" -> 20
                "mod-projects" -> 21
                else -> 0
            }
        }

        // Priority-ordered modals
        var modalKind = 0
        var modalTitle = ""
        var modalBody = ""
        var modalCancel = ""
        var modalSecondary = ""
        var modalPrimary = ""

        if (screenMode != 1 && screenMode != 22) {
            val missingDepPrompt = store.pendingMissingDepInstall(ui)
            when {
                pendingCrash != null -> {
                    modalKind = 8
                    modalTitle = ui.t("游戏上次异常退出")
                    modalBody = pendingCrash.text.lines().take(28).joinToString("\n")
                    modalCancel = ui.t("关闭")
                    modalSecondary = ui.t("复制报告")
                    modalPrimary = ui.t("分享诊断包")
                }
                ui.launchError.isNotEmpty() -> {
                    modalKind = 4
                    modalTitle = ui.t("暂时无法启动")
                    modalBody = ui.t(ui.launchError)
                    modalCancel = ui.t("返回启动器")
                    modalSecondary = ui.t("查看日志")
                    modalPrimary = ui.t(
                        when {
                            ui.missingPe -> "前往 Google Play"
                            ui.launchError.contains("Steam") -> "前往 Steam"
                            else -> "重新尝试"
                        },
                    )
                }
                ui.showRuntimeSetupDialog -> modalKind = 1
                ui.perfFixesConflict != null -> {
                    val c = ui.perfFixesConflict!!
                    val modsLabel = c.modNames.joinToString("、")
                    modalKind = 2
                    modalTitle = ui.t("性能优化模组冲突")
                    modalBody = ui.t("检测到已启用「{mods}」模组，该模组与启动器内置的本地性能优化功能冲突。").replace("{mods}", modsLabel) +
                        "\n\n" +
                        ui.t("启动器已内置完整的 PerformanceFixes 优化项。同时启用该模组可能导致重复挂钩、崩溃或性能下降。建议禁用该模组后再启动，也可以选择仍然继续。")
                    modalCancel = ui.t("取消")
                    modalSecondary = ui.t("仍然继续")
                    modalPrimary = ui.t("禁用模组并启动")
                }
                ui.lowRamWarning != null -> {
                    val lw = ui.lowRamWarning!!
                    val msg = if (lw.names.isNotEmpty()) {
                        "当前设备内存约 {ramGb} GB，且已启用 {mods} 等大型模组，但尚未开启 ASTC 纹理压缩，加载过程容易被系统因内存不足终止。"
                    } else {
                        "当前设备内存约 {ramGb} GB，且已启用 {count} 个模组，但尚未开启 ASTC 纹理压缩，加载过程容易被系统因内存不足终止。"
                    }
                    modalKind = 3
                    modalTitle = ui.t("低内存设备启动提醒")
                    modalBody = ui.t("检测到约 {ramGb} GB 内存并启用了大型模组").replace("{ramGb}", lw.gb) +
                        "\n\n" +
                        ui.t(msg).replace("{ramGb}", lw.gb).replace("{count}", lw.count.toString())
                            .replace("{mods}", lw.names.joinToString("、"))
                    modalCancel = ui.t("取消")
                    modalSecondary = ui.t("仍然直接启动")
                    modalPrimary = ui.t("一键优化并启动")
                }
                localModal == "runtimeCheck" -> {
                    val missing = ui.t("未安装或校验未通过")
                    modalKind = 5
                    modalTitle = ui.t("运行环境检查")
                    modalBody = ui.t("根据设备中实际安装的资源检查。") + "\n\n" +
                        "Terraria: ${state.libraryString("terraria").ifBlank { missing }}\n" +
                        "tModLoader: ${state.libraryString("tml").ifBlank { missing }}\n" +
                        "${ui.t("Android 运行时")}: ${ui.t(ui.runtimeStatus)}\n" +
                        "${ui.t("启动")}: ${ui.t(if (state.optBoolean("ready")) "资源已就绪，启动时再次检查依赖" else "请先完成资源准备")}"
                    modalPrimary = ui.t("关闭")
                }
                localModal?.startsWith("runtimeCheckError:") == true -> {
                    modalKind = 5
                    modalTitle = ui.t("检查失败")
                    modalBody = ui.t(localModal.removePrefix("runtimeCheckError:"))
                    modalPrimary = ui.t("关闭")
                }
                localModal == "exit" -> {
                    modalKind = 6
                    modalTitle = ui.t("退出启动器")
                    modalBody = if (state.optBoolean("busy")) ui.t("关闭启动器会取消当前操作，请在下载与任务中先完成或取消。") else ""
                    modalCancel = ui.t("取消")
                    modalPrimary = if (!state.optBoolean("busy")) ui.t("退出") else ""
                }
                localModal == "help" -> {
                    modalKind = 7
                    modalTitle = ui.t("使用说明")
                    modalBody = ui.t(
                        when (page) {
                            "home", "games" -> "添加 Steam、GOG 或 Android 版资源"
                            "mods", "workshop" -> "导入游戏和模组前，请确认 Terraria、tModLoader 与模组的版本兼容。"
                            else -> "更新游戏、更换模组或清理应用数据前，请先备份角色和世界存档。"
                        },
                    )
                    modalPrimary = ui.t("关闭")
                }
                localModal?.startsWith("updateAvail:") == true -> {
                    val rest = localModal.removePrefix("updateAvail:")
                    val sep = rest.indexOf('\u001f')
                    val tag = if (sep >= 0) rest.substring(0, sep) else rest
                    val body = if (sep >= 0) rest.substring(sep + 1) else ""
                    modalKind = 5
                    modalTitle = "${ui.t("发现新版本")} · $tag"
                    modalBody = body
                    modalCancel = ui.t("稍后再说")
                    modalSecondary = "GitHub"
                    modalPrimary = ui.t("立即更新")
                }
                localModal?.startsWith("updateDownloadError:") == true -> {
                    modalKind = 5
                    modalTitle = ui.t("更新下载失败")
                    modalBody = ui.t(localModal.removePrefix("updateDownloadError:"))
                    modalCancel = ui.t("关闭")
                    modalSecondary = "GitHub"
                    modalPrimary = ui.t("重试下载")
                }
                localModal == "updatePermNeeded" -> {
                    modalKind = 5
                    modalTitle = ui.t("安装包已就绪")
                    modalBody = ui.t("请允许安装来自此启动器的应用，授予权限后将自动继续安装。")
                    modalCancel = ui.t("取消")
                    modalPrimary = ui.t("打开安装权限")
                }
                localModal?.startsWith("updateLatest:") == true -> {
                    modalKind = 5
                    modalTitle = ui.t("已是最新版本")
                    modalBody = localModal.removePrefix("updateLatest:")
                    modalPrimary = ui.t("关闭")
                }
                localModal?.startsWith("updateError:") == true -> {
                    modalKind = 5
                    modalTitle = ui.t("检查更新失败")
                    modalBody = ui.t(localModal.removePrefix("updateError:"))
                    modalPrimary = ui.t("关闭")
                }
                missingDepPrompt != null -> {
                    val deps = missingDepPrompt.second
                    modalKind = 9
                    modalTitle = ui.t("下载必需前置模组")
                    modalBody = deps.joinToString("\n") { dep ->
                        listOf(dep.optString("title", dep.optString("name")), dep.optString("requiredVersion"))
                            .filter(String::isNotBlank).joinToString(" · ")
                    }
                    modalCancel = ui.t("暂不下载")
                    modalPrimary = ui.t("一键下载")
                }
            }
        }

        // Top Bar Chrome
        val section = mainRailRoute(page)
        val manageSection = section == "manage"
        val modsSection = section == "mods"
        val pageTitle = ui.t(if (manageSection || modsSection) destinations[section].orEmpty() else destinations[page].orEmpty())
        val canGoBack = page !in mainRail.map { it.first }
        val topTabs: List<Triple<String, String, Boolean>> = when {
            page == "games" -> listOf(
                Triple("games.tab:terraria", "Terraria", ui.gameTab != "tml"),
                Triple("games.tab:tml", "tModLoader", ui.gameTab == "tml"),
            )
            modsSection -> listOf(
                Triple("nav:mods", ui.t("模组"), page == "mods" || page == "workshop"),
                Triple("nav:workshop-resources", ui.t("资源"), page == "workshop-resources"),
                Triple("nav:mod-projects", ui.t("开发模组"), page == "mod-projects"),
            )
            manageSection -> listOf(
                Triple("nav:manage", ui.t("模组管理"), page == "manage" || page == "textures"),
                Triple("nav:players", ui.t("角色管理"), page == "players"),
                Triple("nav:worlds", ui.t("地图管理"), page == "worlds"),
                Triple("nav:packs", ui.t("模组包"), page == "packs"),
            )
            else -> emptyList()
        }
        val topImportLabel = if (page in setOf("manage", "textures", "players", "worlds")) ui.t("导入") else ""
        val returnToGameLabel = if (ui.returnToGame != null) ui.t("返回游戏") else ""

        // Protocol v8 adds launcher save actions and read-only inspection.
        w.u8(8)
        w.u64(RustLibraryState.thumbHash("font:${prefs.optString("launcherFont", "system")}:${ui.launcherFontVersion}"))
        w.u8(skinCode)
        w.bool(dark)
        w.bool(prefs.optBoolean("motion", true))
        w.bool(prefs.optString("liquidVariant", "clear") != "regular")
        w.i32(prefs.optInt("liquidBlur", 18).coerceIn(0, 32))
        w.i32(prefs.optInt("liquidTransparency", 48).coerceIn(0, 100))
        w.i32(prefs.optInt("liquidHighlight", 65).coerceIn(0, 100))
        w.i32(prefs.optInt("glassFlowSpeed", 100).coerceIn(0, 200))
        w.i32(prefs.optInt("glassFlowFade", 0).coerceIn(0, 100))
        for (i in 0 until 4) {
            val c = prefs.optString("glassFlowColor$i").removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16) ?: 0
            w.i32(c)
        }

        w.u8(screenMode)
        w.u8(modalKind)

        // Shared App Chrome
        w.str(pageTitle)
        w.bool(canGoBack)
        w.u8(railIndexFor(page))
        w.u8(topTabs.size)
        for ((act, lbl, sel) in topTabs) {
            w.str(act)
            w.str(lbl)
            w.bool(sel)
        }
        w.str(topImportLabel)
        w.str(returnToGameLabel)
        w.str(ui.toast)
        w.str(ui.t("取消"))
        w.str(ui.t("关闭"))
        w.str(activeSearchKey)

        // Shared modal & runtime header
        val dlMajor = ui.runtimeDownloadingMajor
            ?: if (state.optString("operation") == "runtime.download11") "11" else "10"
        val prefDotnet = prefs.optString("dotnetRuntime", "10").toIntOrNull() ?: 10
        w.bool(state.optBoolean("busy"))
        w.bool(state.optBoolean("net10DownloadSupported"))
        w.bool(state.optBoolean("net11DownloadSupported"))
        w.bool(state.optBoolean("net10Installed"))
        w.bool(state.optBoolean("net11Installed"))
        w.u8(prefDotnet)
        w.u8(if (dlMajor == "11") 11 else 10)
        w.i32(if (cfg.updateDownloadActive) cfg.updateDownloadProgress else state.optInt("progress", -1))

        if (modalKind == 1) {
            w.str(ui.t("下载 .NET 运行时"))
            w.str(ui.t("首次运行需要下载 .NET 运行时，以运行 tModLoader、游戏本体及商店功能。请选择要下载的版本："))
            w.str(ui.t("体积更小、模组兼容性更稳妥，推荐大多数设备优先选择。"))
            w.str(ui.t("官方 Android ARM64 新一代 CoreCLR 运行时，适合尝鲜体验。"))
            w.str(ui.t("已安装"))
            w.str(ui.t("推荐"))
            w.str(ui.runtimeDownloadError?.let { ui.t(it) }.orEmpty())
            w.str(ui.t("稍后"))
            w.str(if (ui.runtimeDownloadError != null) ui.t("重试下载") else ui.t("下载 .NET {version}").replace("{version}", "10"))
            w.str(if (ui.runtimeDownloadError != null) ui.t("重试下载") else ui.t("下载 .NET {version}").replace("{version}", "11"))
        } else if (modalKind != 0) {
            w.str(modalTitle)
            w.str(modalBody)
            w.str(modalCancel)
            w.str(modalSecondary)
            w.str(modalPrimary)
        }

        // Screen-specific payload
        when (screenMode) {
            1 -> if (cfg.updateDownloadActive) {
                w.str(cfg.updateDownloadStatus)
                w.str(cfg.updateDownloadDetail)
                w.str(ui.t("取消下载"))
            } else {
                packDotnetDownload(w, ui, dlMajor)
            }
            0 -> packHome(w, ui, activeDownloadsCount)
            2 -> packGames(w, ui, lib)
            3 -> packCatalog(w, ui, lib, canCollapse = false)
            4 -> packInstalledVersions(w, ui, lib)
            5 -> packInstances(w, ui)
            6 -> packMods(w, ui, lib)
            7 -> packPacks(w, ui, lib)
            8, 9 -> packSaves(w, ui, lib, context, isPlayer = screenMode == 8)
            10 -> packTextures(w, ui, lib)
            11 -> packBackups(w, ui, lib)
            12 -> packFiles(w, ui)
            13 -> packPatches(w, ui, lib)
            14 -> RustSettingsPacker.packSettings(w, context, ui, lib, cfg)
            24 -> RustStorePacker.packGog(w, ui, store, context.resources.configuration.screenWidthDp)
            15 -> RustSettingsPacker.packControls(w, ui, cfg)
            16 -> RustSettingsPacker.packLogs(w, ui, cfg)
            17 -> RustSettingsPacker.packActivity(w, ui, cfg)
            18 -> RustSettingsPacker.packNews(w, ui, cfg)
            19 -> RustStorePacker.packWorkshop(w, ui, store)
            20 -> RustStorePacker.packDownloads(w, ui)
            21 -> RustStorePacker.packModProjects(w, context, ui, store)
            22 -> RustStorePacker.packNotice(w, ui, store)
            23 -> RustStorePacker.packSteam(w, ui, store, context.resources.configuration.screenWidthDp)
        }

        return w.toByteArray()
    }

    private fun packDotnetDownload(w: BinWriter, ui: LauncherUi, dlMajor: String) {
        val rawDlMsg = ui.state.optString("message")
        val defaultDlStatus = if (dlMajor == "11") "正在下载 .NET 11 运行时" else "正在下载 .NET 10 运行时"
        val dlStatus = ui.t(if (rawDlMsg.isBlank() || rawDlMsg == "正在处理…") defaultDlStatus else rawDlMsg)
        val dlSub = if (dlMajor == "11") ".NET 11 (11.0.0) · ~38 MB" else ".NET 10 (10.0.4) · ~21 MB"
        w.str(dlStatus)
        w.str(dlSub)
        w.str(ui.t("取消下载"))
    }

    private fun packHome(w: BinWriter, ui: LauncherUi, activeDownloadsCount: Int) {
        val state = ui.state
        val prefs = ui.preferences
        val tmlVersion = state.libraryString("tml")
        val terrariaVersion = state.libraryString("terraria")
        val peMismatch = state.optBoolean("peContentMismatch")
        val gameReady = state.optBoolean("ready")
        val terrariaReady = terrariaVersion.isNotBlank()
        val tmlReady = tmlVersion.isNotBlank() && !peMismatch
        val runtimeReady = state.optBoolean("runtime")
        val readyCount = (if (terrariaReady) 1 else 0) + (if (tmlReady) 1 else 0) + (if (runtimeReady) 1 else 0)
        val canPrepareAssets = !gameReady && tmlVersion.isNotEmpty() && !peMismatch &&
            terrariaVersion.isEmpty() && ui.terrariaResourceReady
        val missingRuntime = state.has("runtimeAvailability") && !ui.anyRuntimeInstalled && ui.canDownloadDotnetRuntime
        val perfConflict = evaluatePerfFixesConflict(state)
        val modsArr = state.optJSONArray("mods").objects()
        val source = state.libraryString("terrariaSource")
        val sourceName = when (source) {
            "android" -> ui.t("Android 版")
            "gog" -> "GOG"
            else -> "Steam"
        }
        val selectedInst = state.optJSONArray("instances").objects()
            .find { it.optString("id") == state.optString("activeInstance") }
        val rawInstName = selectedInst?.optString("name").orEmpty().ifBlank { "游戏实例" }
        val instName = if (rawInstName == "默认实例" || rawInstName == "游戏实例") ui.t(rawInstName) else rawInstName
        val playLabel = ui.t(
            when {
                gameReady -> "启动游戏"
                ui.isDownloadingDotnetRuntime -> "下载中"
                ui.needsRuntimeSetup -> "运行环境"
                else -> "准备游戏"
            },
        )
        val quickIds = prefs.optJSONArray("quickTools")?.libraryStrings() ?: listOf("mods", "browse", "controls", "storage")

        w.bool(state.optBoolean("storageGranted"))
        w.bool(gameReady)
        w.bool(state.optBoolean("launchBlocked", state.optBoolean("busy")))
        w.bool(terrariaReady)
        w.bool(tmlReady)
        w.bool(runtimeReady)
        w.bool(canPrepareAssets)
        w.bool(missingRuntime)
        w.bool(perfConflict != null)
        w.bool(ui.isDownloadingDotnetRuntime)
        w.bool(ui.needsRuntimeSetup)
        w.i32(modsArr.count { it.optBoolean("enabled") })
        w.i32(modsArr.size)
        w.i32(activeDownloadsCount)

        w.str(ui.t("工作台"))
        w.str(ui.t("配置概览"))
        w.str(ui.t("更新公告"))
        w.str(ui.t("授予文件访问权限后，将自动创建共享游戏目录和模组文件夹。"))
        w.str(ui.t("授予文件访问权限"))
        w.str(ui.t(if (ui.isDownloadingDotnetRuntime) ui.runtimeStatus else "尚未下载 .NET 运行时，请下载 .NET 10 或 .NET 11 以启动游戏和商店功能。"))
        w.str(ui.t(if (ui.isDownloadingDotnetRuntime) "查看进度" else "下载运行时"))
        w.str(
            if (perfConflict != null) {
                ui.t("⚠ 检测到已启用「{mods}」模组，会与启动器内置的本地性能优化冲突。")
                    .replace("{mods}", perfConflict.modNames.joinToString("、"))
            } else "",
        )
        w.str(ui.t("禁用模组"))
        w.str(ui.t("游戏准备"))
        w.str(ui.t("{ready} / {total} 已就绪").replace("{ready}", readyCount.toString()).replace("{total}", "3"))
        w.str(ui.t("Terraria"))
        w.str(terrariaVersion.takeIf { it.isNotBlank() }?.let { "$it · $sourceName" } ?: ui.t("添加 Steam、GOG 或 Android 版资源"))
        w.str(ui.t("tModLoader"))
        w.str(
            if (peMismatch) {
                ui.t("{version} 无法提供转换后的 PE 资源所需文件，请选择其他 tModLoader 版本。").replace("{version}", tmlVersion)
            } else {
                tmlVersion.ifBlank { ui.t("下载官方版本，或导入发行 ZIP") }
            },
        )
        w.str(ui.t("运行环境"))
        w.str(ui.t(ui.runtimeStatus))
        w.str(ui.t("常用工具"))
        w.str(ui.t("自定义"))

        val tools = quickIds.take(4)
        w.u8(tools.size)
        for (id in tools) {
            w.str(id)
            w.u8(routeIconId(id))
            w.str(ui.t(quickLabel(id)))
            w.str(ui.t(quickDetails[id].orEmpty()))
        }

        w.str(ui.t("配置概览"))
        w.str(tmlVersion.ifBlank { ui.t("尚未安装游戏版本") })
        w.str(ui.t("管理"))
        w.str(ui.t("启用模组"))
        w.str(ui.t("控制布局包"))
        w.str(ui.t("下载任务"))
        w.str(ui.t("Terraria 资源"))
        w.str(if (source.isBlank()) ui.t("添加游戏资源") else listOf(sourceName, terrariaVersion).filter { it.isNotBlank() }.joinToString(" · "))
        w.str(tmlVersion.ifBlank { ui.t("尚未安装") })
        w.str(instName)
        w.str(playLabel)
        w.str(if (state.isNull("error")) "" else ui.t(state.optString("error")))
    }

    private fun packGames(w: BinWriter, ui: LauncherUi, lib: RustLibraryState) {
        val state = ui.state
        val ready = !state.optBoolean("busy")
        val resourceReady = ui.terrariaResourceReady
        val installed = state.optJSONArray("installedTerraria").objects()
        val activePackage = state.libraryString("androidPackage")
        val inspection = lib.peInspection
        val packages = inspection?.optJSONArray("packages").objects()
        val compatible = packages.filter { it.optString("status") == "unity" }
        val detected = compatible.firstOrNull { it.optString("packageName") == activePackage } ?: compatible.firstOrNull() ?: packages.firstOrNull()
        val available = compatible.isNotEmpty() && inspection?.libraryString("targetTml").orEmpty().isNotEmpty()

        w.u8(if (ui.gameTab == "tml") 1 else 0)
        w.bool(lib.gamesCatalogExpanded)

        // 3 Editions: Steam, GOG, Android
        w.u8(3)
        val specs = listOf(
            Triple("steam", "Steam", 0x265a89),
            Triple("gog", "GOG", 0x63427c),
            Triple("android", ui.t("Android 版"), 0x246855),
        )
        specs.forEachIndexed { idx, (id, label, accent) ->
            val local = installed.find { it.optString("source") == id }
            val isAndroid = id == "android"
            val version = if (isAndroid) detected?.libraryString("version") else local?.libraryString("version")
            val versionPill = version?.takeIf { it.isNotBlank() }
                ?: ui.t(if (isAndroid && inspection == null) "未知版本" else "未安装")
            val manageLabel = ui.t(if (isAndroid || local != null) "管理" else "安装游戏")
            val priLabel: String
            val priEnabled: Boolean
            val secLabel: String
            val secEnabled: Boolean
            if (!isAndroid) {
                priLabel = ui.t("登录") + " " + label
                priEnabled = ready
                secLabel = ui.t("本地导入")
                secEnabled = resourceReady
            } else {
                val active = activePackage.isNotEmpty() && detected?.optString("packageName") == activePackage
                val multiple = compatible.size > 1
                priLabel = ui.t(when {
                    multiple -> "切换 Terraria 版本"
                    active -> "当前使用"
                    else -> "使用 Android 版"
                })
                priEnabled = resourceReady && available && (multiple || !active)
                secLabel = ui.t(when {
                    lib.peInspectFailed -> "安装包检查失败，请重新检测"
                    inspection == null -> "正在检查本机安装包…"
                    available -> if (detected?.optBoolean("prepared") == true) "Android 版资源已就绪" else "首次启动游戏时初始化资源"
                    packages.isEmpty() -> "本机未检测到支持的 Terraria 手机版。"
                    else -> "此 APK 未包含 Terraria PE 转换配置。"
                })
                secEnabled = true
            }
            w.str(id)
            w.str(label)
            w.str(versionPill)
            w.str(manageLabel)
            w.bool(ready || resourceReady)
            w.str(priLabel)
            w.bool(priEnabled)
            w.str(secLabel)
            w.bool(secEnabled)
            w.bool(isAndroid)
            w.bool(available)
            w.i32(accent)
            w.u8(21 + idx) // STEAM_BRAND=21, GOG_BRAND=22, TERRARIA_MOBILE=23
        }

        // tML Overview fields
        val tml = state.libraryString("tml")
        val availVers = state.optJSONArray("installedVersions").objects().filter { it.optBoolean("available") }
        w.str(ui.t("tModLoader 版本"))
        w.str(if (tml.isEmpty()) ui.t("尚未安装 tModLoader") else "tModLoader $tml")
        w.str(if (tml.isNotEmpty()) releaseChannelLabel(ui, lib.releaseInfo, tml) else "")
        w.bool(tml.isNotEmpty())
        w.bool(availVers.size > 1)
        w.str(ui.t("切换版本"))
        w.str(ui.t(if (tml.isEmpty()) "导入" else "版本管理"))
        w.str(ui.t("tModLoader 发行版本"))
        w.str(ui.t("展开下载"))

        if (lib.gamesCatalogExpanded) {
            packCatalog(w, ui, lib, canCollapse = true)
        }
    }

    private fun packCatalog(w: BinWriter, ui: LauncherUi, lib: RustLibraryState, canCollapse: Boolean) {
        val visible = lib.orderedCatalogReleases()
        val recommended = if (lib.catalogPinned) null else visible.firstOrNull { !it.first.optBoolean("preview") }?.first
        val activeTml = ui.state.libraryString("tml").trimStart('v', 'V')

        val summary = ui.t(
            if (lib.catalogHasMore) "{matches} 个匹配 · 已加载 {loaded} 个版本，可继续加载"
            else "{matches} 个匹配 · 已加载 {loaded} 个版本",
        ).replace("{matches}", visible.size.toString()).replace("{loaded}", lib.catalogEntries.size.toString())

        val sortLabel = when (lib.catalogSort) {
            "oldest" -> ui.t("发行较早优先")
            "name" -> ui.t("版本号")
            else -> ui.t("发行较新优先")
        }
        val sourceLabel = when (lib.catalogSource) {
            "gitee" -> "Gitee"
            "github" -> "GitHub"
            else -> ui.t("按地区自动")
        }

        w.str(ui.t("tModLoader 发行版本"))
        w.str(summary)
        w.str(lib.catalogQuery)
        w.u8(when (lib.catalogChannel) { "stable" -> 1; "preview" -> 2; else -> 0 })
        w.u8(when (lib.catalogSort) { "oldest" -> 1; "name" -> 2; else -> 0 })
        w.u8(when (lib.catalogSource) { "gitee" -> 1; "github" -> 2; else -> 0 })
        w.bool(lib.catalogLoading)
        w.bool(lib.catalogPinned)
        w.bool(lib.catalogHasMore)
        w.bool(ui.state.optBoolean("busy"))
        w.str(if (lib.catalogError.isNotEmpty()) ui.t(lib.catalogError) else "")
        w.str(ui.t("全部"))
        w.str(ui.t("稳定版"))
        w.str(ui.t("预览版"))
        w.str("${ui.t("排序")}: $sortLabel")
        w.str("${ui.t("来源")}: $sourceLabel")
        w.str(ui.t("版本管理"))
        w.str(ui.t("导入 ZIP"))
        w.str(ui.t("搜索游戏版本"))
        w.str(ui.t("加载更多"))
        w.str(ui.t("重试"))
        w.str(ui.t("下载并安装"))
        w.str(ui.t("没有匹配的版本"))
        w.str(ui.t("在线版本目录暂不可用，可下载以下兼容版本或导入 ZIP。"))
        w.str(ui.t("正在读取官方版本…"))
        w.str(ui.t("收起下载"))
        w.bool(canCollapse)

        val confirmMsg = ui.t("{size}官方发行包。独立安装并设为当前版本；同版本重新安装只替换该版本文件。保留模组与存档。").replace("{size}", "")
        w.i32(visible.size)
        for ((release, order) in visible) {
            val tag = release.optString("tag")
            val id = release.optString("id")
            val size = release.optLong("size")
            val provider = if (id.startsWith("gitee-")) "Gitee" else "GitHub"
            val preview = release.optBoolean("preview")
            val isCurrent = tag.trimStart('v', 'V') == activeTml && activeTml.isNotEmpty()
            val badge = ui.t(when {
                release === recommended -> "推荐稳定版"
                preview -> "预览版"
                else -> "稳定版"
            })
            val parts = mutableListOf(tag)
            order.published?.let { parts.add(it.toString().substringBefore('T')) }
            parts.add(provider)
            if (size > 0) parts.add(librarySize(size))
            if (isCurrent) parts.add(ui.t("当前版本"))

            w.str(id)
            w.str(tag)
            w.str(release.optString("name").ifBlank { "tModLoader $tag" })
            w.str(parts.joinToString(" · "))
            w.str(badge)
            w.bool(preview)
            w.bool(isCurrent)
            w.str(confirmMsg)
            val queue = ui.storeDownloads
            val task = queue?.matching("download", params("id" to id))
            val live = task?.let { queue.liveTask(it.id) }
            val percent = live?.optInt("progress", -1)?.takeIf { it >= 0 } ?: task?.savedProgress ?: -1
            w.str(when (task?.status) {
                "queued" -> ui.t("排队中")
                "paused" -> ui.t("已暂停")
                "running" -> if (percent >= 0) "${percent.coerceAtMost(100)}%" else ui.t("下载中")
                else -> ""
            })
            w.i32(percent.coerceIn(-1, 100))
        }
    }

    private fun packInstalledVersions(w: BinWriter, ui: LauncherUi, lib: RustLibraryState) {
        val versions = ui.state.optJSONArray("installedVersions").objects()
        val ready = !ui.state.optBoolean("busy")
        w.bool(ready)
        w.str(ui.t("tModLoader 发行版本"))
        w.str(ui.t("导入 ZIP"))
        w.str(ui.t("尚未安装 tModLoader"))
        w.str(ui.t("设为启动版本"))
        w.str(ui.t("已选为启动版本"))
        w.str(ui.t("卸载"))
        w.i32(versions.size)
        for (v in versions) {
            val active = v.optBoolean("active")
            val avail = v.optBoolean("available")
            val title = v.optString("version")
            val sub = releaseChannelLabel(ui, lib.releaseInfo, title) + " · " +
                ui.t(if (avail) "发行文件已校验" else "文件缺失或校验失败，请重新安装")
            val warn = ui.t(
                if (active) "仅删除此版本的发行文件，保留存档、模组和 Terraria 资源。卸载后自动选择其他可用版本；没有可用版本时需重新安装。"
                else "仅删除此版本的发行文件，保留存档、模组和 Terraria 资源。当前启动版本不受影响。",
            )
            w.str(v.optString("id"))
            w.str(title)
            w.str(sub)
            w.bool(active)
            w.bool(avail)
            w.str(ui.t("卸载 {version}？").replace("{version}", title))
            w.str(warn)
        }
    }

    private fun packInstances(w: BinWriter, ui: LauncherUi) {
        val state = ui.state
        val versions = state.optJSONArray("installedVersions").objects().associate { it.optString("id") to it.optString("version") }
        val entries = state.optJSONArray("instances").objects()
        w.bool(!state.optBoolean("busy"))
        w.str(ui.t("创建实例"))
        w.str(ui.t("存档备份"))
        w.str(ui.t("切换实例"))
        w.str(ui.t("重命名"))
        w.str(ui.t("归档实例"))
        w.str(ui.t("取消归档"))
        w.str(ui.t("删除实例"))
        w.str(ui.t("继续删除"))
        w.str(ui.t("将永久删除此实例的角色、世界、模组、设置及实例内备份。"))
        w.i32(entries.size)
        for (entry in entries) {
            val id = entry.optString("id")
            val title = entry.optString("name").let { if (id == "default") ui.t(it) else it }
            val active = entry.optBoolean("active")
            val archived = entry.optBoolean("archived")
            val detail = listOfNotNull(
                versions[entry.libraryString("versionId")] ?: state.libraryString("tml").takeIf { active && it.isNotEmpty() },
                ui.t("当前实例").takeIf { active },
                ui.t("已归档").takeIf { archived },
            ).joinToString(" · ")
            w.str(id)
            w.str(title)
            w.str(detail)
            w.bool(active)
            w.bool(archived)
            w.bool(entry.optBoolean("deleting"))
            w.bool(id == "default")
        }
    }

    private fun packMods(w: BinWriter, ui: LauncherUi, lib: RustLibraryState) {
        val mods = ui.state.optJSONArray("mods").objects()
        val ready = !ui.state.optBoolean("busy")
        val manageable = mods.filter { !it.optBoolean("builtin") && it.libraryString("error").isEmpty() }
        val matches = lib.modsMatches
        val updateCount = mods.count { matches[it.optString("id")]?.optBoolean("update") == true }
        val installCount = lib.pendingModUpdates(ui).size
        val terms = lib.modsQuery.trim().lowercase().split(Regex("\\s+")).filter(String::isNotBlank)

        val sorted = mods.filter { mod ->
            val id = mod.optString("id")
            val fOk = when (lib.modsFilter) {
                "on" -> mod.optBoolean("enabled")
                "off" -> !mod.optBoolean("enabled")
                "updates" -> matches[id]?.optBoolean("update") == true
                else -> true
            }
            if (!fOk) return@filter false
            if (terms.isEmpty()) return@filter true
            val hay = listOf(stripTerrariaAndBbCode(mod.optString("title")), mod.optString("author"), id, modSideLabel(mod))
                .joinToString(" ").lowercase()
            terms.all { hay.contains(it) }
        }.sortedWith(
            compareByDescending<JSONObject> {
                when (lib.modsSort) {
                    "size" -> it.optLong("size")
                    "enabled" -> if (it.optBoolean("enabled")) 1L else 0L
                    "updates" -> if (matches[it.optString("id")]?.optBoolean("update") == true) 1L else 0L
                    "updated" -> it.optLong("changed")
                    else -> 0L
                }
            }.thenBy(String.CASE_INSENSITIVE_ORDER) {
                stripTerrariaAndBbCode(it.optString("title")).ifBlank { it.optString("id") }
            },
        )

        val sortLabel = when (lib.modsSort) {
            "enabled" -> ui.t("已启用优先")
            "size" -> ui.t("体积")
            "updated" -> ui.t("最近更新")
            "updates" -> ui.t("可更新优先")
            else -> ui.t("名称")
        }
        val updLabel = when {
            lib.modsCheckingUpdates -> ui.t("正在检查")
            installCount > 0 -> "${ui.t("一键更新")} ($installCount)"
            else -> ui.t("检查更新")
        }

        w.bool(ready)
        w.bool(lib.modsCheckingUpdates)
        w.bool(!lib.modsCheckingUpdates && manageable.isNotEmpty())
        w.bool(ready && manageable.isNotEmpty())
        w.bool(updateCount > 0)
        w.i32(updateCount)
        w.bool(lib.modsCompact)
        w.str(lib.modsQuery)
        w.u8(when (lib.modsFilter) { "on" -> 1; "off" -> 2; "updates" -> 3; else -> 0 })
        w.u8(when (lib.modsSort) { "enabled" -> 1; "size" -> 2; "updated" -> 3; "updates" -> 4; else -> 0 })
        w.str(ui.t("模组"))
        w.str(ui.t("资源"))
        w.str(ui.t("搜索已安装模组"))
        w.str(ui.t("全部"))
        w.str(ui.t("已启用"))
        w.str(ui.t("已停用"))
        w.str(if (updateCount > 0) "${ui.t("可更新")} ($updateCount)" else ui.t("可更新"))
        w.str("${ui.t("排序")}: $sortLabel")
        w.str(updLabel)
        w.str(ui.t("全部启用"))
        w.str(ui.t("全部禁用"))
        w.str(ui.t(if (lib.modsCompact) "卡片视图" else "紧凑视图"))
        w.str(ui.t(if (mods.isEmpty()) "还没有本地模组" else "没有匹配的模组"))
        w.str(ui.t(if (mods.isEmpty()) "可在模组浏览器下载，或点击右上角导入本地 .tmod 文件。" else "试试其他关键词，或重置筛选。"))
        w.str(ui.t("重置筛选"))
        w.str(ui.t("配置"))
        w.str(ui.t("将启用当前实例中的所有本地模组。"))
        w.str(ui.t("将禁用当前实例中的所有本地模组。"))
        w.i32(mods.size)

        w.i32(sorted.size)
        for (mod in sorted) {
            val id = mod.optString("id")
            val title = stripTerrariaAndBbCode(mod.optString("title")).ifBlank { id }
            val author = mod.libraryString("author").ifEmpty { id }
            val ver = mod.libraryString("version").let { if (it.isNotBlank() && !it.startsWith("v", true)) "v$it" else it }
            val builtin = mod.optBoolean("builtin")
            val side = if (builtin) ui.t("内置") else modSideLabel(mod)
            val status = when (matches[id]?.optString("status")) {
                "failed" -> ui.t("工坊查询失败")
                "unmatched" -> ui.t("未匹配到唯一工坊项目")
                "incompatible" -> ui.t("无兼容版本")
                else -> ""
            }
            val meta = listOf(status, author, ver, side).filter(String::isNotBlank).joinToString(" · ")
            val match = matches[id]
            val updBadge = if (match?.optBoolean("update") == true && modUpdateTarget(mod, match, title) != null) "↑ ${match.optString("version")}" else ""

            w.str(id)
            w.str(title)
            w.str(meta)
            w.str(librarySize(mod.optLong("size")))
            w.str(updBadge)
            w.str(mod.libraryString("error"))
            w.bool(builtin)
            w.bool(mod.optBoolean("enabled"))
            w.u64(lib.modsThumbIds[id] ?: 0L)
        }
    }

    private fun packPacks(w: BinWriter, ui: LauncherUi, lib: RustLibraryState) {
        val state = ui.state
        val packs = state.optJSONArray("packs").objects()
        val modsOnDevice = state.optJSONArray("mods").objects().filter { it.isNull("error") || it.optString("error").isBlank() }
        val enabledMods = modsOnDevice.filter { it.optBoolean("enabled") && !it.optBoolean("builtin") }
        val ready = !state.optBoolean("busy")
        val q = lib.packsQuery.trim()
        val visible = packs.filter { q.isEmpty() || it.optString("name").contains(q, true) }
            .sortedWith(
                compareByDescending<JSONObject> { if (lib.packsSort == "size") it.optJSONArray("mods")?.length() ?: 0 else 0 }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.optString("name") },
            )

        w.bool(ready)
        w.bool(enabledMods.isNotEmpty())
        w.str(lib.packsQuery)
        w.u8(if (lib.packsSort == "size") 1 else 0)
        w.str(ui.t("模组包"))
        w.str(
            ui.t("{visible} 个匹配 · 共 {total} 个本地预设")
                .replace("{visible}", visible.size.toString())
                .replace("{total}", packs.size.toString()),
        )
        w.str(ui.t("搜索模组包"))
        w.str("${ui.t("排序")}: ${ui.t(if (lib.packsSort == "size") "模组数量" else "名称")}")
        w.str(ui.t("保存模组包"))
        w.str(ui.t("分享当前模组"))
        w.str(ui.t("输入分享码"))
        w.str(ui.t("导入 JSON"))
        w.str(ui.t("应用"))
        w.str(ui.t("分享码"))
        w.str(ui.t("导出"))
        w.str(ui.t("详情"))
        w.str(ui.t("删除清单"))
        w.str(ui.t(if (packs.isEmpty()) "还没有模组包" else "没有匹配的模组包"))
        w.str(ui.t(if (packs.isEmpty()) "把当前启用的模组清单保存为预设，可导出分享。" else "试试其他关键词，或重置筛选。"))
        w.str(ui.t("将替换当前启用清单并检查依赖；缺失模组时保留原清单。"))
        w.str(ui.t("仅删除此预设清单，已安装模组和存档保留。"))

        w.i32(visible.size)
        for (pack in visible) {
            val name = pack.optString("name")
            val modIds = pack.optJSONArray("mods").libraryStrings()
            w.str(name)
            w.str(ui.t("{count} 个模组 · 启用清单预设").replace("{count}", modIds.size.toString()))
            w.i32(modIds.size)
            w.str(modIds.joinToString("\n"))
        }
    }

    private fun packSaves(w: BinWriter, ui: LauncherUi, lib: RustLibraryState, context: Context, isPlayer: Boolean) {
        val state = ui.state
        val saves = lib.saves
        val ready = saves.target == (state.libraryString("activeInstance") to ui.page)
        val entries = saves.entries.takeIf { ready }.orEmpty()
        val detail = saves.detail.takeIf { ready }
        w.bool(isPlayer)
        w.bool(!saves.loading && !saves.favoritesUnavailable && !state.optBoolean("busy") && !state.optBoolean("gameRunning"))
        w.str(when {
            saves.error.isNotBlank() -> saves.error
            !ready -> ui.t("无法读取当前实例。")
            saves.loading -> ui.t(if (!isPlayer && detail != null) "正在读取地图…" else "正在读取存档…")
            saves.favoritesUnavailable -> ui.t("无法读取 favorites.json，存档暂时只读。修复文件后请刷新。")
            entries.isEmpty() -> ui.t(if (isPlayer) "当前实例没有角色存档。" else "当前实例没有世界存档。")
            else -> ""
        })
        w.bool(saves.error.isNotEmpty() || !ready)
        w.bool(saves.loading)
        w.bool(ui.language == "zh" && context.resources.configuration.fontScale <= 1.2f)
        w.str(saves.draft)
        val labels = listOf("背包", "猪猪存钱罐", "保险箱", "虚空袋", "护卫熔炉", "收藏", "已收藏", "重命名", "删除",
            "查看装备", "难度", "游戏时间", "创建日期", "种子", "大小", "地图", "离线预览",
            "使用该角色进入游戏，保存并退出后同步角色数据", "刷新", "物品详情", "暂无物品", "钱币", "弹药",
            "穿戴装备", "只读", "全图", "出生点", "单指拖动 · 双指缩放 · 双击放大", "确认删除",
            if (isPlayer) "确认删除角色？" else "确认删除世界？",
            if (isPlayer) "将永久删除角色及其关联存档，此操作无法撤销。" else "将永久删除世界及其关联存档，此操作无法撤销。",
            "模组数据不完整", "未读取到穿戴装备", "物品说明", "查看地图", "试穿翅膀", "恢复原样", "仅预览，不改存档",
            "试穿预览", "游戏快照", "未能生成翅膀预览", "试穿中，不改存档", "翅膀已显示", "翅膀已隐藏", "已装备，翅膀未显示",
            "尚无模组索引", "未识别到翅膀", "游戏全图配色", "离线估色 · 进入世界并保存退出后同步游戏配色",
            "无法读取地图，请检查存档。", "取消", "确定", if (isPlayer) "角色名称" else "世界名称",
            "套装奖励", "部分效果待同步。用此角色进入世界并保存退出后可更新。", "该物品没有额外说明。",
            "快捷栏", "槽位", "数量", "来源", "前缀", "防御力", "泰拉瑞亚原版", "翅膀", "已隐藏",
            "导入", "选择要导入的文件类型。", "导入模组", "本地 .tmod 文件，可多选", "导入材质", "Terraria 材质包 ZIP",
            "导入整合包", "启动器模组包清单 JSON", "导入存档", "角色、地图、ZIP 或文件夹",
            "选择文件", if (isPlayer) ".plr · .tplr · ZIP" else ".wld · .twld · ZIP", "选择文件夹",
            if (isPlayer) "角色管理" else "地图管理")
        w.i32(labels.size)
        labels.forEachIndexed { i, text ->
            w.str(if (i in 1..4) saves.containerNames.getOrNull(i - 1).orEmpty().ifBlank { ui.t(text) } else ui.t(text))
        }
        saves.art.forEach(w::u64)
        w.str(detail?.optString("file").orEmpty())
        w.str(detail?.libraryString("mapPath").orEmpty())
        w.i32(detail?.optInt("width") ?: 0)
        w.i32(detail?.optInt("height") ?: 0)
        w.bool(detail?.optBoolean("cached") == true)
        w.bool(detail?.optBoolean("catalog") == true)
        w.f32(detail?.optDouble("spawnX", 0.5)?.toFloat() ?: 0.5f)
        w.f32(detail?.optDouble("spawnY", 0.5)?.toFloat() ?: 0.5f)
        w.i32(saves.group)
        w.bool(detail?.optBoolean("horizontal") == true)
        w.bool(detail?.optBoolean("partial") == true)
        val groups = detail?.optJSONArray("groups")
        val banks = if (saves.group == 1) listOf(1, 2, 3, 4, 9, 10, 11) else listOf(saves.group)
        val contents = banks.flatMap { bank ->
            groups?.optJSONArray(bank).objects().sortedBy { it.optInt("slot") }
        }
        w.i32(contents.size)
        for (item in contents) {
            w.i32(item.optInt("slot"))
            w.u64(item.optLong("sprite"))
            w.i32(item.optInt("stack"))
            w.bool(item.optBoolean("favorite"))
            w.str(item.optString("name"))
            w.str(ui.t(item.libraryString("section")))
            w.str(ui.t(item.libraryString("location")))
            w.str(item.libraryString("tip"))
            w.str(item.libraryString("mod").takeUnless { it == "Terraria" }.orEmpty())
            w.str(item.libraryString("prefixName").ifBlank { item.optInt("prefix").takeIf { it > 0 }?.let { "#$it" }.orEmpty() })
            w.str(item.libraryString("bonus"))
            w.i32(item.optInt("id"))
            w.i32(item.optInt("defense"))
            w.bool(item.optBoolean("wing"))
            w.bool(item.optBoolean("hidden"))
            w.bool(item.optBoolean("pending"))
            w.i32(item.optInt("frames", 1))
        }
        w.i32(entries.size)
        for (entry in entries) {
            val mode = entry.optInt("mode", -1)
            val seconds = entry.optLong("seconds")
            val modes = if (isPlayer) listOf("经典", "中核", "硬核", "旅行") else listOf("经典", "专家", "大师", "旅行")
            w.str(entry.getString("file"))
            w.str(entry.optString("name"))
            w.bool(saves.selected == entry.optString("file"))
            w.bool(entry.optBoolean("favorite"))
            w.bool(!entry.optBoolean("unreadable"))
            for (key in listOf("canRename", "partial", "snapshot", "drawnWing", "female")) w.bool(entry.optBoolean(key))
            w.bool(entry.libraryString("difficulty") in setOf("复仇", "死亡"))
            for (key in listOf("wings", "trialWings")) {
                w.i32(entry.optInt(key))
                w.u64(entry.optLong(key + "Sprite"))
            }
            w.str(ui.t(entry.libraryString("difficulty").ifBlank { modes.getOrNull(mode) ?: "—" }))
            w.str(if (entry.optBoolean("unreadable")) "—" else if (isPlayer) String.format(java.util.Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
                else ui.t(when (entry.optInt("width")) { 4200 -> "小"; 6400 -> "中"; 8400 -> "大"; else -> "自定义" }))
            w.str(entry.libraryString(if (isPlayer) "hp" else "created").ifBlank { "—" })
            w.str(if (isPlayer) entry.libraryString("mp").ifBlank { "—" } else entry.libraryString("seed"))
            w.str(if (entry.optBoolean("unreadable")) ui.t(if (isPlayer) "无法读取角色存档" else "世界存档已损坏或格式不受支持。")
                else "${entry.optInt("width")} × ${entry.optInt("height")}")
            w.u64(entry.optLong("sprite"))
            for (layer in 0..25) w.u64(entry.optLong("layer$layer"))
            for (color in listOf("skinColor", "eyeColor", "hairColor", "shirt", "under", "pants", "shoes")) w.i32(entry.optInt(color))
        }
    }

    private fun packTextures(w: BinWriter, ui: LauncherUi, lib: RustLibraryState) {
        val ready = !lib.texturesLoading && !ui.state.optBoolean("busy")
        val q = lib.texturesQuery.trim()
        val visible = lib.texturesEntries.filter { entry ->
            q.isEmpty() || listOf("title", "author", "file").any { entry.optString(it).contains(q, true) }
        }
        w.bool(ready)
        w.bool(lib.texturesLoading)
        w.str(lib.texturesQuery)
        w.str(if (lib.texturesError.isNotEmpty()) ui.t(lib.texturesError) else "")
        w.str(ui.t("模组"))
        w.str(ui.t("资源"))
        w.str(ui.t("搜索本地资源"))
        w.str(ui.t("导入材质"))
        w.str(ui.t("刷新"))
        w.str(ui.t(if (lib.texturesEntries.isEmpty()) "还没有资源" else "没有匹配的资源"))
        w.str(ui.t("在游戏目录中"))
        w.str(ui.t("详情"))
        w.str(ui.t("删除"))
        w.str(ui.t("此材质包的本地文件将被永久删除。"))
        w.str(ui.t("无法读取材质包清单"))

        w.i32(visible.size)
        for (entry in visible) {
            val file = entry.optString("file")
            val summary = listOf(entry.libraryString("author"), entry.libraryString("version"), librarySize(entry.optLong("size", -1)))
                .filter(String::isNotBlank).joinToString(" · ")
            val desc = entry.libraryString("description").ifEmpty { ui.t("暂无描述") } + "\n\n$file"
            w.str(file)
            w.str(entry.optString("title").ifBlank { file })
            w.str(summary)
            w.str(desc)
            w.bool(entry.optBoolean("archived"))
            w.bool(entry.optBoolean("valid"))
            w.u64(lib.texturesThumbIds[file] ?: 0L)
        }
    }

    private fun packBackups(w: BinWriter, ui: LauncherUi, lib: RustLibraryState) {
        val ready = !lib.backupsLoading && !ui.state.optBoolean("busy")
        val df = DateFormat.getDateTimeInstance()
        w.bool(ready)
        w.bool(lib.backupsLoading)
        w.str(if (lib.backupsError.isNotEmpty()) ui.t(lib.backupsError) else "")
        w.str(ui.t("备份角色和世界"))
        w.str(ui.t("导入备份"))
        w.str(ui.t("刷新"))
        w.str(ui.t("还没有存档备份"))
        w.str(ui.t("恢复存档"))
        w.str(ui.t("导出"))
        w.str(ui.t("删除备份"))
        w.str(ui.t("恢复会替换当前角色和世界，并先备份当前存档。"))
        w.str(ui.t("确定删除这份备份？"))

        w.i32(lib.backupsEntries.size)
        for (entry in lib.backupsEntries) {
            w.str(entry.optString("id"))
            w.str(df.format(Date(entry.optLong("created"))))
            w.str(librarySize(entry.optLong("size")))
        }
    }

    private fun packFiles(w: BinWriter, ui: LauncherUi) {
        val kinds = listOf(
            "terraria-steam" to "Steam ZIP",
            "terraria-gog" to "GOG Linux .sh",
            "tml" to "tModLoader ZIP",
            "mod" to "游戏模组",
            "texture" to "材质包 · ZIP",
            "pack" to "模组包 · JSON",
            "patch" to "补丁 · JSON / CS / TMLPATCH",
            "backup-import" to "导入备份",
        )
        val notBusy = !ui.state.optBoolean("busy")
        val resReady = ui.terrariaResourceReady
        w.i32(kinds.size)
        for ((k, lbl) in kinds) {
            w.str(k)
            w.str(ui.t(lbl))
            w.bool(if (k.startsWith("terraria-")) resReady else notBusy)
        }
    }

    internal fun packPatches(w: BinWriter, ui: LauncherUi, lib: RustLibraryState) {
        val patches = ui.state.optJSONArray("patches").objects()
        val mods = ui.state.optJSONArray("mods") ?: JSONArray()
        val modCount = patches.count { it.optString("scope") == "mod" }
        val visible = patches.filter { it.optString("scope", "game") == ui.patchScope }
            .sortedWith(compareBy({ it.optString("scope") == "mod" && !PatchRepository.matchesMod(it, mods) }, { it.optString("targetMod") }))

        w.u8(if (ui.patchScope == "mod") 1 else 0)
        w.str("${ui.t("游戏本体")}  ${patches.size - modCount}")
        w.str("${ui.t("模组适配")}  $modCount")
        w.str(ui.t("导入补丁"))
        w.str(ui.t("设置"))
        w.str(ui.t("更改在下次启动生效"))
        w.str(ui.t(if (patches.isEmpty()) "正在读取补丁" else "此分类暂无补丁"))
        w.str(ui.t("内置适配随启动器更新。"))

        w.i32(visible.size)
        for (p in visible) {
            val id = p.optString("id")
            val builtin = p.optBoolean("builtin")
            val name = p.optString("name").let { if (builtin) ui.t(it) else it }
            val ver = p.libraryString("version")
            val title = if (ver.isNotEmpty()) "$name  $ver" else name
            val desc = p.libraryString("description").let { if (builtin) ui.t(it) else it }
            val modId = p.optString("targetMod")
            val metaParts = mutableListOf<String>()
            if (p.optString("scope") == "mod") {
                val tm = listOf(modId, p.optString("targetModVersion")).filter(String::isNotEmpty).joinToString(" ")
                val matched = PatchRepository.matchesMod(p, mods)
                metaParts.add("$tm · ${ui.t(if (matched) "目标模组已匹配" else "等待匹配的模组启用")}")
            }
            val targetVer = p.libraryString("targetVersion")
            if (targetVer.isNotEmpty()) metaParts.add(ui.t("适配 tML {version}").replace("{version}", targetVer))
            val statusBadge = ui.t(
                if (p.optBoolean("required")) {
                    if (modId.isEmpty()) "必需" else "自动适配"
                } else if (p.optBoolean("enabled")) {
                    "已启用"
                } else {
                    "已停用"
                },
            )
            w.str(id)
            w.str(title)
            w.str(desc)
            w.str(metaParts.joinToString(" · "))
            w.str(statusBadge)
            w.bool(p.optBoolean("enabled"))
            w.bool(p.optBoolean("required"))
            w.u64(if (modId.isNotEmpty()) lib.patchesThumbIds[modId] ?: 0L else 0L)
        }
    }
}
