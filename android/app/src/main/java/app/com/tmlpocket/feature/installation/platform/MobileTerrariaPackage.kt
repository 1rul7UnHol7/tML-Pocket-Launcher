package app.com.tmlpocket.feature.installation.platform

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.installation.domain.GamePackageInstaller
import app.com.tmlpocket.feature.installation.domain.InstalledGame
import app.com.tmlpocket.feature.installation.domain.MobileContent
import app.com.tmlpocket.feature.installation.domain.MobilePackage
import app.com.tmlpocket.feature.installation.domain.MobileTerrariaChannel
import app.com.tmlpocket.feature.installation.domain.TerrariaSource
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal object MobileTerrariaPackage {
    const val DATA = "assets/bin/Data/"
    const val TARGET_TML = "2026.09.3.1"

    fun requireLaunchArt(context: Context, game: InstalledGame, installer: GamePackageInstaller): File? {
        if (game.terrariaSource != TerrariaSource.ANDROID) return null
        val info = requireInstalled(context, installer.mobileTerrariaPackageName())
        // The last component tracks converter changes. Full-XNB imports remain usable
        // until the actual source APK changes or the user explicitly reimports them.
        game.mobileApk?.let { imported ->
            check(imported.substringBeforeLast(':') == fingerprint(info).substringBeforeLast(':')) {
                "The Android edition was updated. Select it again on the Games page."
            }
        }
        return checkNotNull(completeControlArt(context, game.terrariaRoot)) {
            context.getString(R.string.mobile_art_unavailable)
        }
    }

    fun completeControlArt(context: Context, terrariaRoot: File): File? =
        MobileContent.convertedControlArt(terrariaRoot)?.takeIf { hasControlSprites(context, it) }

    internal fun hasControlSprites(context: Context, root: File): Boolean {
        if (!root.isDirectory) return false
        val recipes = context.assets.open("mobile-controls/control-sprites.json").bufferedReader().use {
            JSONObject(it.readText()).getJSONObject("assets")
        }
        // Only allow gaps recorded by the converter, never silently accept a damaged import.
        val missing = MobileContent.excluded(root)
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
                .put("prepared", isCurrent(context, installer, fingerprint(info)))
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

    fun installedPackages(context: Context): List<MobilePackage> =
        MobileTerrariaChannel.entries.mapNotNull { channel ->
            readInstalled(context, channel.packageName)?.let { info ->
                MobilePackage(info.packageName, info.versionName.orEmpty().ifBlank { info.longVersionCode.toString() }, fingerprint(info))
            }
        }

    fun isCurrent(context: Context, installer: GamePackageInstaller, fingerprint: String): Boolean =
        installer.mobileTerrariaIsCurrent(fingerprint, TARGET_TML) { root ->
            completeControlArt(context, root) != null && MobileConversionProfile.isCurrentProfile(context, root, fingerprint)
        }

    class NotInstalled : IllegalStateException("No supported Terraria mobile edition was found on this device.")

    fun requireInstalled(context: Context, packageName: String? = null): PackageInfo {
        val name = packageName ?: MobileTerrariaChannel.GOOGLE_PLAY.packageName
        require(MobileTerrariaChannel.entries.any { it.packageName == name }) {
            "Select a supported Android edition of Terraria."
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
