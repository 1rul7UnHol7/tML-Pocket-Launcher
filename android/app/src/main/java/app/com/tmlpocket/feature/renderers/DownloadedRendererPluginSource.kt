package app.com.tmlpocket.feature.renderers

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.ZipFile
import org.json.JSONObject

/**
 * Discovers renderer plugin APKs downloaded inside the launcher's private storage
 * (`filesDir/renderer-packages/`) without requiring a separate Android APK installation.
 */
class DownloadedRendererPluginPackageSource(
    private val context: Context,
    val packagesDirectory: File = File(context.filesDir, PACKAGES_DIR_NAME),
    private val stagedDirectory: File = File(context.filesDir, "renderers"),
) : RendererPluginPackageSource {

    override fun queryInstalled(): List<InstalledRendererPackage> {
        return downloadedApkEntries()
            .groupBy { it.first.packageName }
            .values
            .mapNotNull { entries ->
                entries.maxWithOrNull(compareBy<Pair<InstalledRendererPackage, File>> { it.first.versionCode }
                    .thenBy { it.second.name })?.first
            }
    }

    fun downloadedPackageFiles(): Map<String, File> {
        return downloadedApkEntries()
            .groupBy { it.first.packageName }
            .mapValues { (_, entries) ->
                entries.maxWithOrNull(compareBy<Pair<InstalledRendererPackage, File>> { it.first.versionCode }
                    .thenBy { it.second.name })!!.second
            }
    }

    private fun downloadedApkEntries(): List<Pair<InstalledRendererPackage, File>> =
        packagesDirectory.listFiles { file ->
            file.isFile && file.name.endsWith(".apk", ignoreCase = true) && !file.name.startsWith(".")
        }.orEmpty().mapNotNull { apk ->
            runCatching { inspectApk(apk)?.let { it to apk } }.getOrNull()
        }

    fun deletePackage(packageName: String): Boolean {
        var deleted = false
        val files = packagesDirectory.listFiles { file ->
            file.isFile && file.name.endsWith(".apk", ignoreCase = true)
        }.orEmpty()
        for (apk in files) {
            val pkg = runCatching { inspectApk(apk)?.packageName }.getOrNull()
            if (pkg == packageName && apk.delete()) {
                deleted = true
            }
        }
        val staged = File(stagedDirectory, packageName)
        if (staged.exists()) {
            staged.deleteRecursively()
        }
        return deleted
    }

    private fun inspectApk(apk: File): InstalledRendererPackage? {
        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getPackageArchiveInfo(
                    apk.absolutePath,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)
            }
        }.getOrNull()

        val packageName = pkgInfo?.packageName?.takeIf { it.isNotBlank() }
            ?: inferPackageNameFromManifest(apk)
            ?: return null
        val versionName = pkgInfo?.versionName ?: "1.0.0"
        val versionCode = pkgInfo?.longVersionCode ?: 1L

        return InstalledRendererPackage(
            packageName = packageName,
            versionName = versionName,
            versionCode = versionCode,
            openAsset = { assetPath -> openZipAsset(apk, assetPath) },
        )
    }

    private fun inferPackageNameFromManifest(apk: File): String? = runCatching {
        openZipAsset(apk, AndroidRendererPluginPackageSource.DESCRIPTOR_ASSET)
            .bufferedReader().use { reader ->
                val json = JSONObject(reader.readText())
                val first = json.optJSONArray("renderers")?.optJSONObject(0)
                val id = first?.optString("id")?.takeIf { it.isNotBlank() } ?: return@use null
                "dev.tml.renderer.$id"
            }
    }.getOrNull()

    companion object {
        const val PACKAGES_DIR_NAME = "renderer-packages"

        fun openZipAsset(apk: File, assetPath: String): InputStream {
            val normalized = if (assetPath.startsWith("assets/")) assetPath else "assets/$assetPath"
            val zip = ZipFile(apk)
            val entry = zip.getEntry(normalized)
            if (entry == null) {
                zip.close()
                throw FileNotFoundException("Asset '$normalized' not found in ${apk.name}")
            }
            val raw = try {
                zip.getInputStream(entry)
            } catch (error: Throwable) {
                zip.close()
                throw error
            }
            return object : FilterInputStream(raw) {
                override fun close() {
                    try {
                        super.close()
                    } finally {
                        zip.close()
                    }
                }
            }
        }
    }
}

/**
 * Combines separately installed renderer plugin APKs with APKs downloaded inside the launcher.
 * When both provide the same package name, the newer versionCode wins (ties prefer external APK).
 */
class CombinedRendererPluginPackageSource(
    private val external: AndroidRendererPluginPackageSource,
    private val downloaded: DownloadedRendererPluginPackageSource,
) : RendererPluginPackageSource {

    constructor(context: Context) : this(
        AndroidRendererPluginPackageSource(context),
        DownloadedRendererPluginPackageSource(context),
    )

    override fun queryInstalled(): List<InstalledRendererPackage> {
        val merged = linkedMapOf<String, InstalledRendererPackage>()
        for (pkg in external.queryInstalled()) {
            merged[pkg.packageName] = pkg
        }
        for (pkg in downloaded.queryInstalled()) {
            val existing = merged[pkg.packageName]
            if (existing == null || pkg.versionCode > existing.versionCode) {
                merged[pkg.packageName] = pkg
            }
        }
        return merged.values.toList()
    }
}
