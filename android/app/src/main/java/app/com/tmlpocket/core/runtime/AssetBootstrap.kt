package app.com.tmlpocket.core.runtime

import android.content.Context
import android.system.Os
import android.system.OsConstants
import app.com.tmlpocket.R
import app.com.tmlpocket.core.config.DotnetRuntime
import app.com.tmlpocket.feature.installation.conversion.MobileTerrariaConversion
import app.com.tmlpocket.feature.installation.platform.GameStorage
import app.com.tmlpocket.feature.installation.platform.MobileTerrariaPackage
import app.com.tmlpocket.feature.installation.domain.deleteTree
import app.com.tmlpocket.feature.mods.LegacyTouchMod
import app.com.tmlpocket.feature.releases.ResumableReleaseDownload
import app.com.tmlpocket.feature.releases.TmlRelease
import app.com.tmlpocket.feature.releases.TmlReleaseClient
import app.com.tmlpocket.feature.settings.LauncherSettings
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InterruptedIOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONObject
import org.tukaani.xz.XZInputStream

object AssetBootstrap {
    private const val TAG = "tMLPocketCoreClr"
    private const val LAUNCHER_ASSET = "launcher"
    private const val VERIFIED_STAMP_FILE = ".verified-stamp.json"
    // The APK stores the .NET 10 patch flat, while the installed file keeps its full manifest path.
    private val net10CryptoPath = DotnetRuntime.NET10.cryptoLibrary
    private val net10CryptoAsset = "${DotnetRuntime.NET10.assets}/${net10CryptoPath.substringAfterLast('/')}"
    internal val cryptoLibraryMode = OsConstants.S_IRUSR or OsConstants.S_IXUSR

    private const val DOWNLOAD_REQUIRED_ANY = "Please download the .NET 10 or .NET 11 runtime first"
    private const val DOWNLOAD_REQUIRED_NET10 = "Download .NET 10 in Settings → Game and runtime"
    private const val DOWNLOAD_REQUIRED_NET11 = "Download .NET 11 in Settings → Game and runtime"

    private fun hasBundledArchive(context: Context, runtime: DotnetRuntime): Boolean =
        runCatching { context.assets.open(runtime.archive).close() }.isSuccess

    fun isRuntimeInstalledOnDisk(context: Context, runtime: DotnetRuntime): Boolean {
        val root = File(context.filesDir, runtime.assets)
        val directory = AssetDirectory(root)
        // Discovery runs before prepareLauncher and must see an interrupted install after restart.
        if (directory.hasPrevious()) withLauncherLock(context) { directory.recover() }
        val manifest = runCatching {
            JSONObject(context.assets.open("${runtime.assets}/file-sha256.json").bufferedReader().use { it.readText() })
        }.getOrNull()
        if (manifest == null || manifest.length() == 0) return false
        return runtimeIsReady(root, manifest, packagedCryptoDigest(runtime, context.assets::open))
    }

    internal fun packagedCryptoDigest(runtime: DotnetRuntime, openAsset: (String) -> InputStream): String? {
        if (runtime != DotnetRuntime.NET10) return null
        return runCatching { openAsset(net10CryptoAsset).use(::sha256) }.getOrNull()
    }

    fun isRuntimeAvailable(context: Context, runtime: DotnetRuntime): Boolean =
        isRuntimeInstalledOnDisk(context, runtime) || hasBundledArchive(context, runtime)

    fun net10Installed(context: Context): Boolean = isRuntimeAvailable(context, DotnetRuntime.NET10)

    // Older APKs extracted the same signed-off files and recorded their sizes here.
    fun net11Installed(context: Context): Boolean = isRuntimeAvailable(context, DotnetRuntime.NET11_ARM64)

    fun anyRuntimeAvailable(context: Context): Boolean =
        DotnetRuntime.supported.any { isRuntimeAvailable(context, it) }

    fun resolveInstalledRuntime(context: Context, preferredMajor: String = ""): DotnetRuntime? =
        DotnetRuntime.resolveInstalled(preferredMajor) { isRuntimeAvailable(context, it) }

    fun requireInstalledRuntime(context: Context, preferredMajor: String = ""): DotnetRuntime =
        resolveInstalledRuntime(context, preferredMajor) ?: error(DOWNLOAD_REQUIRED_ANY)

    internal fun requireComponentRuntime(context: Context): DotnetRuntime {
        val settings = LauncherSettings(context)
        val preferences = settings.read()
        val choice = preferences.getString("componentRuntime")
        return DotnetRuntime.resolveComponent(choice, preferences.getString("dotnetRuntime"), DotnetRuntime.supported) {
            isRuntimeAvailable(context, it)
        } ?: error(
            if (choice == DotnetRuntime.FOLLOW_GAME) DOWNLOAD_REQUIRED_ANY
            else settings.localizedContext(preferences).getString(R.string.component_runtime_download, choice)
        )
    }

    fun downloadNet10(context: Context, cancelled: () -> Boolean, progress: (String, Int) -> Unit) {
        downloadRuntime(context, DotnetRuntime.NET10, cancelled, progress)
    }

    fun downloadNet11(context: Context, cancelled: () -> Boolean, progress: (String, Int) -> Unit) {
        downloadRuntime(context, DotnetRuntime.NET11_ARM64, cancelled, progress)
    }

    private fun downloadRuntime(
        context: Context,
        runtime: DotnetRuntime,
        cancelled: () -> Boolean,
        progress: (String, Int) -> Unit,
    ) {
        require(runtime in DotnetRuntime.supported && runtime.downloadable)
        val rid = "android-arm64"
        val id = "microsoft.netcore.app.runtime.$rid"
        val url = "https://api.nuget.org/v3-flatcontainer/$id/${runtime.version}/$id.${runtime.version}.nupkg"
        val cache = File(context.cacheDir, id)
        val client = TmlReleaseClient()
        val report = { done: Long, total: Long ->
            progress("Downloading .NET ${runtime.major} runtime", if (total > 0) (100 * done / total).toInt() else -1)
        }
        val archive = when (runtime) {
            DotnetRuntime.NET10 -> {
                // Complete local ZIP records in the 10.0.16 NuGet package, excluding static libraries.
                // SHA-256 covers the concatenation in this order, before any decompression.
                val ranges = listOf(
                    1_057_096L until 5_039_806L,
                    157_485_606L until 159_223_007L,
                    160_062_337L until 186_846_171L,
                    189_895_739L until 189_909_938L,
                )
                val digest = "79bdf3a6fa09a90499340568b52b935952594c360216c32432b1c28e94a1fd8d"
                val release = TmlRelease(10, runtime.version, id, false, url, -1, "sha256:$digest")
                ResumableReleaseDownload(release, "10-$digest", cache, client::connection, cancelled, report)
                    .downloadRanges(ranges, sourceSize = 189_958_723L)
            }
            DotnetRuntime.NET11_ARM64 -> {
                val digest = "9fc85212e1f348bb73dd05986be09436dcf8e610db37648e25cc6e96aae69683"
                val release = TmlRelease(11, runtime.version, id, false, url, -1, "sha256:$digest")
                client.download(release, cache, cancelled, report)
            }
            DotnetRuntime.NET11_ARM32 -> error("ARM32 uses the bundled runtime")
        }
        try {
            progress("Installing .NET ${runtime.major} runtime", 100)
            withLauncherLock(context) {
                val directory = AssetDirectory(File(context.filesDir, runtime.assets))
                directory.recover()
                val text = context.assets.open("${runtime.assets}/file-sha256.json").bufferedReader().use { it.readText() }
                val manifest = JSONObject(text)
                val staging = createStagingDirectory(context.filesDir, "net${runtime.major}.staging", "Could not create the runtime staging folder.")
                try {
                    val required = manifest.keys().asSequence().associateBy { relative ->
                        val name = relative.substringAfterLast('/')
                        when {
                            '/' !in relative -> relative // Package license and notices.
                            name.endsWith(".dll") || name.endsWith(".json") -> "runtimes/$rid/lib/net${runtime.major}.0/$name"
                            else -> "runtimes/$rid/native/$name"
                        }
                    }
                    // Ranged downloads contain local ZIP records without a central directory.
                    ZipInputStream(archive.inputStream().buffered()).use { zip ->
                        while (true) {
                            if (cancelled()) throw InterruptedIOException("Cancelled")
                            val entry = zip.nextEntry ?: break
                            val relative = required[entry.name] ?: continue
                            val file = File(staging, relative)
                            file.parentFile?.mkdirs()
                            file.outputStream().use { out ->
                                if (relative == runtime.cryptoLibrary) Os.fchmod(out.fd, cryptoLibraryMode)
                                zip.copyTo(out)
                            }
                            if (relative.endsWith(".so") && relative != runtime.cryptoLibrary) {
                                check(file.setExecutable(true, true))
                            }
                        }
                    }
                    check(runtimeIsReady(staging, manifest)) { "The extracted .NET runtime failed verification." }
                    val stagingCrypto = File(staging, runtime.cryptoLibrary)
                    if (runtime == DotnetRuntime.NET10) installAndroidCrypto(context, stagingCrypto)
                    writeVerifiedStamp(staging, manifest, currentApkStamp(context), sha256(text.toByteArray()), stagingCrypto)
                    check(File(staging, VERIFIED_STAMP_FILE).isFile)
                    if (cancelled()) throw InterruptedIOException("Cancelled")
                    directory.publish(staging)
                } finally {
                    deleteTreeBestEffort(staging)
                }
            }
        } finally {
            archive.delete()
        }
    }

    @Synchronized
    fun migrateTouchMod(userData: File) = LegacyTouchMod.migrate(userData)

    fun prepareLauncher(context: Context, runtime: DotnetRuntime): Pair<File, File> =
        withLauncherLock(context) { prepareLauncherAssets(context, runtime) }

    @Synchronized
    private fun <T> withLauncherLock(context: Context, action: () -> T): T {
        context.filesDir.mkdirs()
        return FileOutputStream(File(context.filesDir, "launcher-assets.lock"), true).channel.use { channel ->
            channel.lock().use { action() }
        }
    }

    private fun prepareLauncherAssets(context: Context, runtime: DotnetRuntime): Pair<File, File> {
        val runtimeRoot = File(context.filesDir, runtime.assets)
        val launcherRoot = File(context.filesDir, "launcher")
        val runtimeDirectory = AssetDirectory(runtimeRoot)
        val launcherDirectory = AssetDirectory(launcherRoot)
        runtimeDirectory.recover()
        launcherDirectory.recover()
        val apkStamp = currentApkStamp(context)
        val runtimeManifestText = context.assets.open("${runtime.assets}/file-sha256.json").bufferedReader().use { it.readText() }
        val runtimeManifest = JSONObject(runtimeManifestText)
        val runtimeManifestDigest = sha256(runtimeManifestText.toByteArray(Charsets.UTF_8))
        val cryptoTarget = File(runtimeRoot, runtime.cryptoLibrary)
        val packagedCryptoDigest = packagedCryptoDigest(runtime, context.assets::open)

        if (runtimeMatchesStamp(
                runtimeRoot,
                runtimeManifest,
                apkStamp,
                runtimeManifestDigest,
                cryptoTarget,
                packagedCryptoDigest,
            )) {
            android.util.Log.i(TAG, "Runtime verified via stamp (${runtimeManifest.length()} files)")
        } else {
            if (!runtimeIsReady(runtimeRoot, runtimeManifest, packagedCryptoDigest)) {
                check(hasBundledArchive(context, runtime)) {
                    when (runtime) {
                        DotnetRuntime.NET10 -> DOWNLOAD_REQUIRED_NET10
                        DotnetRuntime.NET11_ARM64 -> DOWNLOAD_REQUIRED_NET11
                        else -> DOWNLOAD_REQUIRED_ANY
                    }
                }
                val staging = createStagingDirectory(context.filesDir, "runtime.staging", "Could not create the runtime staging folder.")
                try {
                    val extractedDigests = extractRuntime(context, staging, runtime)
                    check(runtimeManifestMatchesDigests(runtimeManifest, extractedDigests)) {
                        "The extracted .NET runtime failed verification."
                    }
                    runtimeDirectory.publish(staging)
                } catch (failure: Throwable) {
                    deleteTreeBestEffort(staging)
                    throw failure
                }
            }
            android.util.Log.i(TAG, "Runtime integrity verified (${runtimeManifest.length()} files)")
            if (packagedCryptoDigest != null) installAndroidCrypto(context, cryptoTarget, packagedCryptoDigest)
            writeVerifiedStamp(runtimeRoot, runtimeManifest, apkStamp, runtimeManifestDigest, cryptoTarget)
        }
        val packagedManifestText =
            context.assets.open("$LAUNCHER_ASSET/manifest.json").bufferedReader().use {
                it.readText().removePrefix("\uFEFF")
            }
        val packagedManifest = JSONObject(packagedManifestText)
        val launcherManifestDigest = sha256(packagedManifestText.toByteArray(Charsets.UTF_8))
        val launcherFiles = packagedManifest.optJSONObject("files")
        if (launcherFiles == null || !launcherMatchesStamp(launcherRoot, packagedManifest, launcherFiles, apkStamp, launcherManifestDigest)) {
            if (!launcherAssetsAreReady(launcherRoot, packagedManifest)) {
                val staging = createStagingDirectory(context.filesDir, "launcher.staging", "Could not create the launcher staging folder.")
                try {
                    val payloadStream = runCatching { context.assets.open("$LAUNCHER_ASSET/payload.tar.xz") }.getOrNull()
                    if (payloadStream != null && launcherFiles != null) {
                        val extractedDigests = extractTarXz(payloadStream, staging, stripPrefix = "", cryptoLibrary = null, markExecutables = false)
                        check(packagedManifest.optInt("formatVersion") == 3 && runtimeManifestMatchesDigests(launcherFiles, extractedDigests)) {
                            "Launcher file verification failed."
                        }
                    } else {
                        payloadStream?.close()
                        copyAssetTree(context, LAUNCHER_ASSET, staging)
                        check(launcherAssetsAreReady(staging, packagedManifest)) { "Launcher file verification failed." }
                    }
                    launcherDirectory.publish(staging)
                } catch (failure: Throwable) {
                    deleteTreeBestEffort(staging)
                    throw failure
                }
            }
            if (launcherFiles != null) {
                writeVerifiedStamp(launcherRoot, launcherFiles, apkStamp, launcherManifestDigest, cryptoTarget = null)
            }
        }
        val assembly = File(launcherRoot, packagedManifest.getString("assembly"))
        check(assembly.canonicalFile.parentFile == launcherRoot.canonicalFile && assembly.isFile) {
            "The launcher assembly is missing or its path is invalid."
        }
        return runtimeRoot to launcherRoot
    }

    fun prepare(context: Context, arguments: Array<String>, runtime: DotnetRuntime,
                textureProgress: (String, Int, Int) -> Boolean = { _, _, _ -> true }): PreparedGame {
        val storage = GameStorage(context)
        val installer = storage.installer()
        val installed =
            installer.installation(storage.instances().versionId())
                ?: error("Import the Terraria assets and a tModLoader release first.")
        val controlArt = MobileTerrariaPackage.requireLaunchArt(
            context, installed, installer
        )
        val textureCache = controlArt?.let {
            MobileTerrariaConversion.prepareTextureCache(context, installed.terrariaRoot, textureProgress)
        }
        val (runtimeRoot, launcherRoot) = prepareLauncher(context, runtime)
        val assembly = File(launcherRoot, "MobileLauncher.Host.dll")
        val userData = storage.userData().apply { mkdirs() }
        migrateTouchMod(userData)
        return PreparedGame(
            assemblyPath = assembly.absolutePath,
            runtimeRoot = runtimeRoot.absolutePath,
            workingDirectory = installed.tmlRoot.absolutePath,
            arguments = arrayOf("-tmlsavedirectory", userData.absolutePath) + arguments,
            tmlVersion = installed.version,
            tmlAssembly = File(installed.tmlRoot, "tModLoader.dll").absolutePath,
            contentDirectory = installed.contentRoot.absolutePath,
            terrariaDirectory = installed.terrariaRoot.absolutePath,
            terrariaSource = installed.terrariaSource,
            textureCacheDirectory = textureCache?.absolutePath,
            layoutArtDirectory = installer.layoutControlArt("pe")?.absolutePath.orEmpty(),
            userDataDirectory = userData.absolutePath,
        )
    }

    private fun runtimeIsReady(
        root: File,
        manifest: JSONObject,
        packagedCryptoDigest: String? = null,
        requirePatchedCrypto: Boolean = false,
    ): Boolean {
        if (!root.isDirectory || manifest.length() == 0) return false
        return manifest.keys().asSequence().all { relative ->
            val valid = runtimeFileMatches(root, relative, manifest.getString(relative), packagedCryptoDigest, requirePatchedCrypto)
            if (!valid) android.util.Log.w(TAG, "Runtime file missing or changed: $relative")
            valid
        }
    }

    internal fun runtimeFileMatches(
        root: File,
        relative: String,
        expected: String,
        packagedCryptoDigest: String? = null,
        requirePatchedCrypto: Boolean = false,
    ): Boolean {
        val file = File(root, relative)
        if (!file.isFile) return false
        val actual = sha256(file)
        if (packagedCryptoDigest != null && relative == net10CryptoPath) {
            if (actual.equals(packagedCryptoDigest, ignoreCase = true)) return true
            if (requirePatchedCrypto) return false
        }
        return actual.equals(expected, ignoreCase = true)
    }

    private fun installAndroidCrypto(context: Context, target: File, precomputedDigest: String? = null) {
        val packagedDigest = precomputedDigest ?: context.assets.open(net10CryptoAsset).use(::sha256)
        if (target.isFile && sha256(target) == packagedDigest) return
        val pending = File.createTempFile(".android-crypto-", ".tmp", target.parentFile)
        try {
            pending.outputStream().use { output ->
                Os.fchmod(output.fd, cryptoLibraryMode)
                context.assets.open(net10CryptoAsset).use { it.copyTo(output) }
            }
            Files.move(pending.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
    }

    private fun currentApkStamp(context: Context): String = runCatching {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val versionCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        "$versionCode:${info.lastUpdateTime}"
    }.getOrDefault("unknown")

    private fun runtimeMatchesStamp(
        root: File,
        manifest: JSONObject,
        apkStamp: String,
        manifestDigest: String,
        cryptoTarget: File,
        packagedCryptoDigest: String?,
    ): Boolean {
        if (!root.isDirectory || manifest.length() == 0 || !cryptoTarget.isFile) return false
        val stamp = readVerifiedStamp(root) ?: return false
        if (stamp.optString("apkStamp") != apkStamp || stamp.optString("manifestSha256") != manifestDigest) return false
        // An original library is valid for discovery but must still go through patch installation.
        return runtimeIsReady(root, manifest, packagedCryptoDigest, requirePatchedCrypto = true)
    }

    private fun launcherMatchesStamp(
        root: File,
        manifest: JSONObject,
        files: JSONObject,
        apkStamp: String,
        manifestDigest: String,
    ): Boolean {
        if (manifest.optInt("formatVersion") != 3 || !root.isDirectory || files.length() == 0) return false
        val stamp = readVerifiedStamp(root) ?: return false
        if (stamp.optString("apkStamp") != apkStamp || stamp.optString("manifestSha256") != manifestDigest) return false
        return files.keys().asSequence().all { relative ->
            val file = File(root, relative)
            file.isFile && sha256(file).equals(files.getString(relative), ignoreCase = true)
        }
    }

    private fun filesMatchSizes(root: File, manifest: JSONObject, sizes: JSONObject): Boolean {
        if (sizes.length() != manifest.length()) return false
        return manifest.keys().asSequence().all { relative ->
            val expected = sizes.optLong(relative, -1L)
            if (expected < 0L) return@all false
            val file = File(root, relative)
            file.isFile && file.length() == expected
        }
    }

    private fun readVerifiedStamp(root: File): JSONObject? = runCatching {
        val file = File(root, VERIFIED_STAMP_FILE)
        if (!file.isFile) return null
        JSONObject(file.readText(Charsets.UTF_8))
    }.getOrNull()

    private fun writeVerifiedStamp(
        root: File,
        manifest: JSONObject,
        apkStamp: String,
        manifestDigest: String,
        cryptoTarget: File?,
    ) {
        runCatching {
            val sizes = JSONObject()
            manifest.keys().forEach { relative ->
                sizes.put(relative, File(root, relative).length())
            }
            val stamp = JSONObject()
                .put("apkStamp", apkStamp)
                .put("manifestSha256", manifestDigest)
                .put("sizes", sizes)
            if (cryptoTarget != null && cryptoTarget.isFile) {
                stamp.put("cryptoSize", cryptoTarget.length())
            }
            val tmp = File(root, "$VERIFIED_STAMP_FILE.tmp")
            val target = File(root, VERIFIED_STAMP_FILE)
            tmp.writeText(stamp.toString(), Charsets.UTF_8)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun launcherAssetsAreReady(root: File, manifest: JSONObject): Boolean {
        if (manifest.optInt("formatVersion") != 3) return false
        val files = manifest.optJSONObject("files") ?: return false
        val rootPrefix = root.canonicalPath + File.separator
        return files.length() > 0 &&
            files.keys().asSequence().all { relative ->
                val file = File(root, relative)
                file.canonicalPath.startsWith(rootPrefix) &&
                    file.isFile &&
                    sha256(file).equals(files.getString(relative), ignoreCase = true)
            }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun sha256(file: File): String = file.inputStream().use(::sha256)

    private fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun runtimeManifestMatchesDigests(
        manifest: JSONObject,
        extractedDigests: Map<String, String>,
    ): Boolean {
        if (manifest.length() == 0) return false
        return manifest.keys().asSequence().all { relative ->
            val actual = extractedDigests[relative]
            val expected = manifest.getString(relative)
            val valid = actual != null && actual.equals(expected, ignoreCase = true)
            if (!valid) android.util.Log.w(TAG, "Extracted runtime file missing or mismatched: $relative")
            valid
        }
    }

    private fun extractRuntime(
        context: Context,
        targetRoot: File,
        runtime: DotnetRuntime,
    ): Map<String, String> =
        extractTarXz(
            input = context.assets.open(runtime.archive),
            targetRoot = targetRoot,
            stripPrefix = "dotnet/",
            cryptoLibrary = runtime.cryptoLibrary,
            markExecutables = true,
        )

    internal fun extractTarXz(
        input: java.io.InputStream,
        targetRoot: File,
        stripPrefix: String,
        cryptoLibrary: String?,
        markExecutables: Boolean,
        cancelled: () -> Boolean = { false },
    ): Map<String, String> {
        val rootCanonical = targetRoot.canonicalFile
        val rootPrefix = rootCanonical.path + File.separator
        val extractedDigests = HashMap<String, String>()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        val digest = MessageDigest.getInstance("SHA-256")
        TarArchiveInputStream(XZInputStream(BufferedInputStream(input))).use { tar ->
            while (true) {
                if (cancelled()) throw InterruptedIOException("Cancelled")
                val entry = tar.nextEntry ?: break
                val name = entry.name.removePrefix(stripPrefix).removePrefix("./")
                if (name.isEmpty()) continue
                val output = File(targetRoot, name)
                require(output.canonicalFile.path.startsWith(rootPrefix)) {
                    "archive contains an unsafe path: ${entry.name}"
                }
                if (entry.isDirectory) {
                    output.mkdirs()
                } else if (!entry.isSymbolicLink && !entry.isLink) {
                    output.parentFile?.mkdirs()
                    digest.reset()
                    FileOutputStream(output).use { stream ->
                        // Remove write permission before publishing any executable content.
                        if (cryptoLibrary != null && name == cryptoLibrary) Os.fchmod(stream.fd, cryptoLibraryMode)
                        BufferedOutputStream(stream).use { buffered ->
                            while (true) {
                                if (cancelled()) throw InterruptedIOException("Cancelled")
                                val count = tar.read(buffer)
                                if (count < 0) break
                                digest.update(buffer, 0, count)
                                buffered.write(buffer, 0, count)
                            }
                        }
                    }
                    if (markExecutables && name != cryptoLibrary && (name == "dotnet" || name.endsWith(".so"))) {
                        require(output.setExecutable(true, false)) {
                            "failed to mark runtime file executable: ${output.absolutePath}"
                        }
                    }
                    extractedDigests[name] = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                }
            }
        }
        return extractedDigests
    }

    private fun copyAssetTree(context: Context, assetPath: String, target: File) {
        val children = context.assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                FileOutputStream(target).use { outputStream -> input.copyTo(outputStream) }
            }
            return
        }

        for (child in children) {
            copyAssetTree(context, "$assetPath/$child", File(target, child))
        }
    }

    private fun createStagingDirectory(parent: File, prefix: String, errorLabel: String): File {
        if (!parent.isDirectory && !parent.mkdirs()) {
            val freeMiB = parent.usableSpace / (1024L * 1024L)
            error("$errorLabel (${freeMiB} MiB free)")
        }
        // Best-effort cleanup of leftover staging dirs from interrupted runs without blocking fresh staging.
        parent.listFiles()?.forEach { child ->
            if (child.name == prefix || child.name.startsWith("$prefix.")) {
                deleteTreeBestEffort(child)
            }
        }
        return try {
            Files.createTempDirectory(parent.toPath(), "$prefix.").toFile()
        } catch (failure: Exception) {
            val freeMiB = parent.usableSpace / (1024L * 1024L)
            throw IllegalStateException("$errorLabel (${freeMiB} MiB free): ${failure.message}", failure)
        }
    }

    private fun deleteTreeBestEffort(root: File) {
        runCatching { deleteTree(root) }
    }
}
