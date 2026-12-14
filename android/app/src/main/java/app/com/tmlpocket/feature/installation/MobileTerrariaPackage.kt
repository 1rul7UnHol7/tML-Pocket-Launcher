package app.com.tmlpocket.feature.installation

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import app.com.tmlpocket.R
import java.io.File
import org.json.JSONObject
import org.json.JSONArray

internal object MobileTerrariaPackage {
    const val DATA = "assets/bin/Data/"
    const val TARGET_TML = "2026.09.3.1"
    val shaders = listOf("PixelShader.xnb", "ScreenShader.xnb", "TileShader.xnb")
    const val CONTROL_ART_DIRECTORY = "mobile-controls"
    const val CONTROL_ART_REVISION = "1"

    fun convertedControlArt(terrariaRoot: File): File? {
        val art = File(terrariaRoot, CONTROL_ART_DIRECTORY)
        val revision = File(art, "revision")
        return art.takeIf { revision.isFile && revision.readText() == CONTROL_ART_REVISION }
    }

    fun requireLaunchArt(context: Context, game: InstalledGame, installer: GamePackageInstaller): File? {
        if (game.terrariaSource != TerrariaSource.ANDROID) return null
        val info = requireInstalled(context, installer.mobileTerrariaPackageName())
        // The last component tracks converter changes. Full-XNB imports remain usable
        // until the actual source APK changes or the user explicitly reimports them.
        game.mobileApk?.let { imported ->
            check(imported.substringBeforeLast(':') == fingerprint(info).substringBeforeLast(':')) {
                "Android 版已更新，请在游戏页重新选择该版本"
            }
        }
        return checkNotNull(completeControlArt(context, game.terrariaRoot)) {
            context.getString(R.string.mobile_art_unavailable)
        }
    }

    fun completeControlArt(context: Context, terrariaRoot: File): File? =
        convertedControlArt(terrariaRoot)?.takeIf { hasControlSprites(context, it) }

    internal fun hasControlSprites(context: Context, root: File): Boolean {
        if (!root.isDirectory) return false
        val recipes = context.assets.open("mobile-controls/control-sprites.json").bufferedReader().use {
            JSONObject(it.readText()).getJSONObject("assets")
        }
        // Only allow gaps recorded by the converter, never silently accept a damaged import.
        val missing = PeInterfaceArt.excluded(root)
        return recipes.keys().asSequence().all { name ->
            File(root, "$name.rawimg").length() > 12 || name in missing || recipes.getJSONObject(name).optBoolean("optional")
        }
    }

    fun interface Progress {
        fun update(stage: String, current: Int, total: Int): Boolean
    }

    fun inspect(context: Context, installer: GamePackageInstaller): JSONObject {
        val packages = MobileTerrariaChannel.entries.mapNotNull { channel ->
            val info = readInstalled(context, channel.packageName) ?: return@mapNotNull null
            JSONObject()
                .put("status", "unity")
                .put("packageName", info.packageName)
                .put("channel", channel.id)
                .put("version", info.versionName.orEmpty().ifBlank { info.longVersionCode.toString() })
                .put("prepared", installer.mobileTerrariaIsCurrent(context, fingerprint(info), TARGET_TML))
                .put("apkCount", 1 + info.applicationInfo?.splitSourceDirs.orEmpty().size)
        }
        val selected = packages.firstOrNull()
        return (selected?.let { JSONObject(it.toString()) }
            ?: JSONObject().put("status", "not-installed"))
            .put("packages", JSONArray(packages))
    }

    // Refresh installed content on the next explicit conversion after changing output rules.
    private const val CONVERTER_REVISION = 12

    fun fingerprint(info: PackageInfo): String =
        "${info.packageName}:${info.longVersionCode}:${info.lastUpdateTime}:$CONVERTER_REVISION"

    fun installedPackages(context: Context): List<PackageInfo> =
        MobileTerrariaChannel.entries.mapNotNull { readInstalled(context, it.packageName) }

    class NotInstalled : IllegalStateException("本机未检测到支持的 Terraria 手机版。")

    fun requireInstalled(context: Context, packageName: String? = null): PackageInfo {
        val name = packageName ?: MobileTerrariaChannel.GOOGLE_PLAY.packageName
        require(MobileTerrariaChannel.entries.any { it.packageName == name }) {
            "请选择受支持的 Android 版 Terraria"
        }
        return readInstalled(context, name) ?: throw NotInstalled()
    }

    @Suppress("DEPRECATION")
    private fun readInstalled(context: Context, packageName: String): PackageInfo? = try {
        context.packageManager.getPackageInfo(packageName, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    fun archives(info: PackageInfo): List<File> {
        val application = checkNotNull(info.applicationInfo)
        return (listOf(application.sourceDir) + application.splitSourceDirs.orEmpty()).map(::File)
    }

}
