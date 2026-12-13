package app.com.tmlpocket.core.runtime

import android.content.Context
import android.system.Os
import android.system.OsConstants
import app.com.tmlpocket.feature.installation.GamePackageInstaller
import app.com.tmlpocket.feature.installation.MobileTerrariaPackage
import app.com.tmlpocket.feature.installation.MobileTerrariaConverter
import app.com.tmlpocket.feature.installation.GameStorage
import app.com.tmlpocket.feature.mods.LegacyTouchMod
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.io.InterruptedIOException
import app.com.tmlpocket.feature.releases.TmlRelease
import app.com.tmlpocket.feature.releases.TmlReleaseClient
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONObject
import org.tukaani.xz.XZInputStream

object AssetBootstrap {
    private const val TAG = "tMLPocketCoreClr"
    private const val LAUNCHER_ASSET = "launcher"
    private const val VERIFIED_STAMP_FILE = ".verified-stamp.json"
    internal val cryptoLibraryMode = OsConstants.S_IRUSR or OsConstants.S_IXUSR

    private const val DOWNLOAD_REQUIRED_ANY = "请先下载 .NET 10 或 .NET 11 运行时"
    private const val DOWNLOAD_REQUIRED_NET10 = "请在设置 → 游戏与运行中下载 .NET 10 运行时"
    private const val DOWNLOAD_REQUIRED_NET11 = "请在设置 → 游戏与运行中下载 .NET 11 运行时"
    private const val NET10_ARCHIVE_SHA256 = "f55c646082af87bb5d84b1f8c984b48225ec690dd307405c51813f062a7e715c"
    private const val NET10_ARCHIVE_SIZE = 21_752_248L
    private const val NET10_ARCHIVE_COMMIT = "c9c26b8f7dee3f84995b8892f4a096cd325ff934"
    private val NET10_ARCHIVE_URLS = listOf(
        "https://raw.githubusercontent.com/FireworkSky/tML-Pocket-Launcher/$NET10_ARCHIVE_COMMIT/android/app/src/main/assets/runtime/dotnet.tar.xz",
        "https://raw.githubusercontent.com/Infer2/tML-Pocket-Launcher/$NET10_ARCHIVE_COMMIT/android/app/src/main/assets/runtime/dotnet.tar.xz",
    )

    private fun hasBundledArchive(context: Context, runtime: DotnetRuntime): Boolean =
        runCatching { context.assets.open(runtime.archive).close() }.isSuccess

    fun isRuntimeInstalledOnDisk(context: Context, runtime: DotnetRuntime): Boolean {
        val root = File(context.filesDir, runtime.assets)
        val stamp = readVerifiedStamp(root) ?: return false
        val sizes = stamp.optJSONObject("sizes") ?: return false
        if (sizes.length() == 0 || !sizes.has(runtime.cryptoLibrary)) return false
        val manifest = runCatching {
            JSONObject(context.assets.open("${runtime.assets}/file-sha256.json").bufferedReader().use { it.readText() })
        }.getOrNull()
        if (manifest != null && manifest.length() > 0) {
            return manifest.keys().asSequence().all { relative ->
                val expected = sizes.optLong(relative, -1L)
                expected >= 0L && File(root, relative).let { it.isFile && it.length() == expected }
            }
        }
        return filesMatchSizes(root, sizes, sizes)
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

    fun downloadNet10(context: Context, cancelled: () -> Boolean, progress: (String, Int) -> Unit) {
        val runtime = DotnetRuntime.NET10
        require(runtime in DotnetRuntime.supported)
        val archive = downloadNet10Archive(context, runtime, cancelled, progress)
        try {
            progress("正在安装 .NET 10 运行时", 100)
            withLauncherLock(context) {
                val text = context.assets.open("${runtime.assets}/file-sha256.json").bufferedReader().use { it.readText() }
                val manifest = JSONObject(text)
                val requiredFiles = manifest.keys().asSequence().toHashSet()
                val staging = createStagingDirectory(context.filesDir, "net10.staging", "无法创建运行时暂存目录")
                try {
                    val extractedDigests = extractTarXz(
                        input = archive.inputStream(),
                        targetRoot = staging,
                        stripPrefix = "dotnet/",
                        cryptoLibrary = runtime.cryptoLibrary,
                        markExecutables = true,
                        cancelled = cancelled,
                        includeOnly = requiredFiles,
                    )
                    check(runtimeManifestMatchesDigests(manifest, extractedDigests)) { "解压后的 .NET 运行时校验失败" }
                    val stagingCrypto = File(staging, runtime.cryptoLibrary)
                    installAndroidCrypto(context, stagingCrypto)
                    writeVerifiedStamp(staging, manifest, currentApkStamp(context), sha256(text.toByteArray(Charsets.UTF_8)), stagingCrypto)
                    check(File(staging, VERIFIED_STAMP_FILE).isFile)
                    if (cancelled()) throw InterruptedIOException("已取消")
                    replaceDirectory(staging, File(context.filesDir, runtime.assets))
                } finally {
                    deleteTreeBestEffort(staging)
                }
            }
        } finally {
            archive.delete()
        }
    }

    private fun downloadNet10Archive(
        context: Context,
        runtime: DotnetRuntime,
        cancelled: () -> Boolean,
        progress: (String, Int) -> Unit,
    ): File {
        val cacheDir = File(context.cacheDir, "dotnet-runtime-10-arm64")
        var lastError: Throwable? = null
        for ((index, url) in NET10_ARCHIVE_URLS.withIndex()) {
            val release = TmlRelease(
                id = 10L + index,
                tag = runtime.version,
                name = "dotnet-runtime-android-arm64",
                preview = false,
                downloadUrl = url,
                size = NET10_ARCHIVE_SIZE,
                digest = "sha256:$NET10_ARCHIVE_SHA256",
            )
            try {
                return TmlReleaseClient().download(release, cacheDir, cancelled) { done, total ->
                    progress("正在下载 .NET 10 运行时", if (total > 0) (100 * done / total).toInt() else -1)
                }
            } catch (error: TmlReleaseClient.DownloadException) {
                lastError = error
                if (error.reason == TmlReleaseClient.DownloadError.HTTP &&
                    error.httpStatus in setOf(404, 410) &&
                    index < NET10_ARCHIVE_URLS.lastIndex
                ) {
                    continue
                }
                throw error
            }
        }
        throw lastError ?: IllegalStateException("下载 .NET 10 运行时失败")
    }

    fun downloadNet11(context: Context, cancelled: () -> Boolean, progress: (String, Int) -> Unit) {
        val runtime = DotnetRuntime.NET11_ARM64
        require(runtime in DotnetRuntime.supported)
        val rid = "android-arm64"
        val digest = "9fc85212e1f348bb73dd05986be09436dcf8e610db37648e25cc6e96aae69683"
        val id = "microsoft.netcore.app.runtime.$rid"
        val url = "https://api.nuget.org/v3-flatcontainer/$id/${runtime.version}/$id.${runtime.version}.nupkg"
        val release = TmlRelease(11, runtime.version, id, false, url, -1, "sha256:$digest")
        val archive = TmlReleaseClient().download(release, File(context.cacheDir, id), cancelled) { done, total ->
            progress("正在下载 .NET 11 运行时", if (total > 0) (100 * done / total).toInt() else -1)
        }
        try {
            progress("正在安装 .NET 11 运行时", 100)
            withLauncherLock(context) {
                val text = context.assets.open("${runtime.assets}/file-sha256.json").bufferedReader().use { it.readText() }
                val manifest = JSONObject(text)
                val staging = createStagingDirectory(context.filesDir, "net11.staging", "无法创建运行时暂存目录")
                try {
                    ZipFile(archive).use { zip ->
                        for (relative in manifest.keys()) {
                            if (cancelled()) throw InterruptedIOException("已取消")
                            val file = File(staging, relative)
                            val entry = when {
                                '/' !in relative -> relative // Package license and notices.
                                relative.endsWith(".so") -> "runtimes/$rid/native/${file.name}"
                                else -> "runtimes/$rid/lib/net11.0/${file.name}"
                            }
                            file.parentFile?.mkdirs()
                            zip.getInputStream(requireNotNull(zip.getEntry(entry)) { "Missing $entry" }).use { input ->
                                file.outputStream().use { out ->
                                    if (relative == runtime.cryptoLibrary) Os.fchmod(out.fd, cryptoLibraryMode)
                                    input.copyTo(out)
                                }
                            }
                            if (relative.endsWith(".so") && relative != runtime.cryptoLibrary) {
                                check(file.setExecutable(true, true))
                            }
                        }
                    }
                    check(runtimeIsReady(staging, manifest)) { "解压后的 .NET 运行时校验失败" }
                    writeVerifiedStamp(staging, manifest, currentApkStamp(context), sha256(text.toByteArray()), File(staging, runtime.cryptoLibrary))
                    check(File(staging, VERIFIED_STAMP_FILE).isFile)
                    if (cancelled()) throw InterruptedIOException("已取消")
                    replaceDirectory(staging, File(context.filesDir, runtime.assets))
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
        val apkStamp = currentApkStamp(context)
        val runtimeManifestText = context.assets.open("${runtime.assets}/file-sha256.json").bufferedReader().use { it.readText() }
        val runtimeManifest = JSONObject(runtimeManifestText)
        val runtimeManifestDigest = sha256(runtimeManifestText.toByteArray(Charsets.UTF_8))
        val cryptoTarget = File(runtimeRoot, runtime.cryptoLibrary)

        if (runtimeMatchesStamp(runtimeRoot, runtimeManifest, apkStamp, runtimeManifestDigest, cryptoTarget)) {
            android.util.Log.i(TAG, "Runtime verified via stamp (${runtimeManifest.length()} files)")
        } else {
            val packagedCryptoDigest = if (runtime == DotnetRuntime.NET10) {
                runCatching { context.assets.open("runtime/${cryptoTarget.name}").use(::sha256) }.getOrNull()
            } else {
                null
            }
            if (!runtimeIsReady(runtimeRoot, runtimeManifest, runtime.cryptoLibrary, packagedCryptoDigest)) {
                check(hasBundledArchive(context, runtime)) {
                    when (runtime) {
                        DotnetRuntime.NET10 -> DOWNLOAD_REQUIRED_NET10
                        DotnetRuntime.NET11_ARM64 -> DOWNLOAD_REQUIRED_NET11
                        else -> DOWNLOAD_REQUIRED_ANY
                    }
                }
                val staging = createStagingDirectory(context.filesDir, "runtime.staging", "无法创建运行时暂存目录")
                try {
                    val extractedDigests = extractRuntime(context, staging, runtime)
                    check(runtimeManifestMatchesDigests(runtimeManifest, extractedDigests)) {
                        "解压后的 .NET 运行时校验失败"
                    }
                    replaceDirectory(staging, runtimeRoot)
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
                val staging = createStagingDirectory(context.filesDir, "launcher.staging", "无法创建启动器暂存目录")
                try {
                    val payloadStream = runCatching { context.assets.open("$LAUNCHER_ASSET/payload.tar.xz") }.getOrNull()
                    if (payloadStream != null && launcherFiles != null) {
                        val extractedDigests = extractTarXz(payloadStream, staging, stripPrefix = "", cryptoLibrary = null, markExecutables = false)
                        check(packagedManifest.optInt("formatVersion") == 3 && runtimeManifestMatchesDigests(launcherFiles, extractedDigests)) {
                            "启动器文件校验失败"
                        }
                    } else {
                        payloadStream?.close()
                        copyAssetTree(context, LAUNCHER_ASSET, staging)
                        check(launcherAssetsAreReady(staging, packagedManifest)) { "启动器文件校验失败" }
                    }
                    replaceDirectory(staging, launcherRoot)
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
            "启动器程序集不存在或路径无效"
        }
        return runtimeRoot to launcherRoot
    }

    fun prepare(context: Context, arguments: Array<String>, runtime: DotnetRuntime,
                textureProgress: (String, Int, Int) -> Boolean = { _, _, _ -> true }): PreparedGame {
        val storage = GameStorage(context)
        val installer = GamePackageInstaller(storage.packageRoot)
        val installed =
            installer.installation(storage.instances().versionId())
                ?: error("请先导入 Terraria 资源包和 tModLoader 发行包")
        val controlArt = MobileTerrariaPackage.requireLaunchArt(
            context, installed, installer
        )
        val textureCache = controlArt?.let {
            MobileTerrariaConverter.prepareTextureCache(context, installed.terrariaRoot, textureProgress)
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
            controlArtDirectory = controlArt?.absolutePath.orEmpty(),
            layoutArtDirectory = installer.layoutControlArt("pe")?.absolutePath.orEmpty(),
            userDataDirectory = userData.absolutePath,
        )
    }

    private fun runtimeIsReady(
        root: File,
        manifest: JSONObject,
        alternatePath: String? = null,
        alternateDigest: String? = null,
    ): Boolean {
        if (!root.isDirectory || manifest.length() == 0) return false
        return manifest.keys().asSequence().all { relative ->
            val file = File(root, relative)
            val actual = if (file.isFile) sha256(file) else null
            val expected = manifest.getString(relative)
            // NET10 replaces the shipped Android crypto library with a patched asset; accept either digest.
            val valid = actual != null && (
                actual.equals(expected, ignoreCase = true) ||
                    (alternatePath != null &&
                        alternateDigest != null &&
                        relative == alternatePath &&
                        actual.equals(alternateDigest, ignoreCase = true))
            )
            if (!valid) android.util.Log.w(TAG, "Runtime file missing or changed: $relative")
            valid
        }
    }

    private fun installAndroidCrypto(context: Context, target: File, precomputedDigest: String? = null) {
        val asset = "runtime/${target.name}"
        val packagedDigest = precomputedDigest ?: context.assets.open(asset).use(::sha256)
        if (target.isFile && sha256(target) == packagedDigest) return
        val pending = File.createTempFile(".android-crypto-", ".tmp", target.parentFile)
        try {
            pending.outputStream().use { output ->
                Os.fchmod(output.fd, cryptoLibraryMode)
                context.assets.open(asset).use { it.copyTo(output) }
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
    ): Boolean {
        if (!root.isDirectory || manifest.length() == 0 || !cryptoTarget.isFile) return false
        val stamp = readVerifiedStamp(root) ?: return false
        if (stamp.optString("apkStamp") != apkStamp || stamp.optString("manifestSha256") != manifestDigest) return false
        val cryptoSize = stamp.optLong("cryptoSize", -1L)
        if (cryptoSize <= 0L || cryptoTarget.length() != cryptoSize) return false
        return filesMatchSizes(root, manifest, stamp.optJSONObject("sizes") ?: return false)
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
        return filesMatchSizes(root, files, stamp.optJSONObject("sizes") ?: return false)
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

    private fun sha256(input: java.io.InputStream): String {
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
        includeOnly: Set<String>? = null,
    ): Map<String, String> {
        val rootCanonical = targetRoot.canonicalFile
        val rootPrefix = rootCanonical.path + File.separator
        val extractedDigests = HashMap<String, String>()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        val digest = MessageDigest.getInstance("SHA-256")
        TarArchiveInputStream(XZInputStream(BufferedInputStream(input))).use { tar ->
            while (true) {
                if (cancelled()) throw InterruptedIOException("已取消")
                val entry = tar.nextEntry ?: break
                val name = entry.name.removePrefix(stripPrefix).removePrefix("./")
                if (name.isEmpty()) continue
                val output = File(targetRoot, name)
                require(output.canonicalFile.path.startsWith(rootPrefix)) {
                    "archive contains an unsafe path: ${entry.name}"
                }
                if (entry.isDirectory) {
                    if (includeOnly == null) output.mkdirs()
                } else if (!entry.isSymbolicLink && !entry.isLink) {
                    if (includeOnly != null && name !in includeOnly) continue
                    output.parentFile?.mkdirs()
                    digest.reset()
                    FileOutputStream(output).use { stream ->
                        // Remove write permission before publishing any executable content.
                        if (cryptoLibrary != null && name == cryptoLibrary) Os.fchmod(stream.fd, cryptoLibraryMode)
                        BufferedOutputStream(stream).use { buffered ->
                            while (true) {
                                if (cancelled()) throw InterruptedIOException("已取消")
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
            error("$errorLabel（可用空间 ${freeMiB} MiB）")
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
            throw IllegalStateException("$errorLabel（可用空间 ${freeMiB} MiB）：${failure.message}", failure)
        }
    }

    private fun deleteTreeBestEffort(root: File) {
        runCatching {
            if (!root.exists()) return
            root.walkBottomUp().forEach { entry ->
                if (!entry.canWrite()) entry.setWritable(true, false)
                entry.delete()
            }
        }
    }

    private fun replaceDirectory(staging: File, target: File) {
        if (target.exists()) deleteTreeBestEffort(target)
        Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }
}
