package app.com.tmlpocket.feature.installation

import android.content.Context
import android.os.Looper
import android.system.Os
import android.system.OsConstants
import app.com.tmlpocket.R
import app.com.tmlpocket.core.platform.loadNativeLibrary
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject

internal object MobileTerrariaConverter {
    private const val INSTALL = 1
    private const val WARM_TEXTURES = 2
    private const val CACHE_SCHEMA = "rawimg-lz4-1"
    private const val REIMPORT = "请在游戏页重新选择 Android 版以刷新资源"
    private val assetPath = Regex("""(?:Images|Sounds|Fonts)/(?:[\w. -]+/)*[\w. -]+\.xnb""")
    private val legacySplash = Regex("""Images/logo_[1-8]\.xnb""")

    private external fun convertNative(
        workspace: String,
        output: String,
        progress: MobileTerrariaPackage.Progress,
        mode: Int,
    ): String

    @Synchronized
    fun convertInstalled(
        context: Context,
        destination: File,
        packageName: String,
        progress: MobileTerrariaPackage.Progress,
    ): JSONObject {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Run conversion on a worker thread" }
        val info = MobileTerrariaPackage.requireInstalled(context, packageName)
        val archives = MobileTerrariaPackage.archives(info)
        val parent = checkNotNull(destination.parentFile)
        val outputParent = parent.canonicalFile.toPath()
        val privateRoot = context.filesDir.canonicalFile.toPath()
        require(outputParent.startsWith(privateRoot)) {
            "Conversion output must be in the launcher storage directory"
        }
        check(parent.isDirectory || parent.mkdirs()) { "Could not create the conversion directory" }
        require(!destination.exists()) { "Conversion output already exists" }

        val workspace = Files.createTempDirectory(parent.toPath(), ".conversion-").toFile()
        try {
            check(workspace.usableSpace >= 2L * 1024 * 1024 * 1024) { "本机转换需要至少 2 GiB 可用空间" }
            val profileTextures = prepareInventory(context, workspace)
            for ((id, name) in mapOf(R.raw.pe_music_settings to "TerrariaMusic.xgs", R.raw.pe_music_cues to "Sound Bank.xsb")) {
                context.resources.openRawResource(id).use { copyBounded(it, File(workspace, name), MAX_PROFILE_ENTRY) }
            }
            extractUnity(archives, workspace, listOf("data.unity3d", "resources.resource"), progress)
            val controlSprites = prepareControlRecipes(context, workspace)
            val staged = File(workspace, "result")
            loadNativeLibrary("terraria_converter")
            val report = JSONObject(convertNative(workspace.absolutePath, staged.absolutePath, progress, INSTALL))
            check(report.getBoolean("complete"))
            val art = File(staged, MobileTerrariaPackage.CONTROL_ART_DIRECTORY)
            val missing = controlSprites.filter { !File(art, "$it.rawimg").isFile }
            check(report.getInt("control_sprites") == controlSprites.size - missing.size)
            // Keep the source extraction pristine. PE-only substitutes live in the app cache.
            report.put("missing_control_sprites", JSONArray(missing))
            MobileUiTextures.write(context, staged, profileTextures.generated)
            report.put("tml_textures", JSONArray(profileTextures.tml))
            report.put("generated_ui_textures", JSONArray(profileTextures.generated.keys))
            report.put("texture_cache_schema", CACHE_SCHEMA)
            report.put("texture_profile", profileDigest(context))
            report.put("source_apk", MobileTerrariaPackage.fingerprint(info))
            report.put("required_files", report.getInt("required_files") + profileTextures.generated.size)
            report.getJSONObject("converted").let { converted ->
                converted.put("Images", converted.optInt("Images") + profileTextures.generated.size)
            }
            File(staged, "conversion-report.json").writeText(report.toString())
            check(MobileTerrariaPackage.fingerprint(MobileTerrariaPackage.requireInstalled(context, packageName)) ==
                MobileTerrariaPackage.fingerprint(info)) { "准备期间 Android 版已更新，请重试" }
            File(staged, "${MobileTerrariaPackage.CONTROL_ART_DIRECTORY}/revision")
                .writeText(MobileTerrariaPackage.CONTROL_ART_REVISION)
            check(progress.update("verify", 1, 1)) { "Mobile Terraria conversion cancelled" }
            Files.move(staged.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return report
        } finally {
            workspace.deleteRecursively()
        }
    }

    /** A committed directory is immutable and the native converter only writes into staging. */
    fun prepareTextureCache(context: Context, terrariaRoot: File, progress: MobileTerrariaPackage.Progress): File? {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Prepare textures on a worker thread" }
        val report = JSONObject(File(terrariaRoot, "conversion-report.json").readText())
        if (!report.has("texture_cache_schema")) {
            check(hasTexture(File(terrariaRoot, "Content"), "Images/Item_1.xnb")) { REIMPORT }
            return null
        }
        val profile = profileDigest(context)
        check(report.getString("texture_cache_schema") == CACHE_SCHEMA &&
            report.getString("texture_profile") == profile) { REIMPORT }
        val fingerprint = report.getString("source_apk")
        val packageName = fingerprint.substringBefore(':')
        fun source() = MobileTerrariaPackage.requireInstalled(context, packageName).also {
            check(MobileTerrariaPackage.fingerprint(it) == fingerprint) { REIMPORT }
        }
        val key = sha256("$CACHE_SCHEMA\n$profile\n$fingerprint".toByteArray())
        return withCacheLock(context) { cache ->
            val info = source()
            val destination = File(cache, key)
            // Only one PE edition can be installed at once. An interrupted staging directory
            // can also survive a process death immediately after publishing a complete pack.
            clearCacheDirectories(cache, keep = destination)
            if (cacheReady(destination)) {
                android.util.Log.i("TerrariaPE", "Reusing texture cache $key")
                return@withCacheLock destination
            }
            if (destination.exists()) check(destination.deleteRecursively())
            val workspace = Files.createTempDirectory(cache.toPath(), ".warm-").toFile()
            try {
                prepareInventory(context, workspace)
                extractUnity(MobileTerrariaPackage.archives(info), workspace, listOf("data.unity3d"), progress)
                val staged = File(workspace, "result")
                loadNativeLibrary("terraria_converter")
                val result = JSONObject(convertNative(workspace.absolutePath, staged.absolutePath, progress, WARM_TEXTURES))
                check(result.getBoolean("complete")) { "Terraria PE 贴图缓存不完整" }
                val pack = File(staged, "textures.bin")
                val index = File(staged, "textures.tsv")
                verifyIndex(workspace, index, pack)
                val stamp = File(staged, "ready.json")
                stamp.writeText(JSONObject().put("bytes", pack.length()).put("index", sha256(index.readBytes())).toString())
                listOf(pack, index, stamp, staged).forEach(::sync)
                source()
                Files.move(staged.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
                sync(cache)
                android.util.Log.i("TerrariaPE", "Prepared texture cache $key")
                destination
            } finally {
                workspace.deleteRecursively()
            }
        }
    }

    fun clearTextureCache(context: Context) = withCacheLock(context) { clearCacheDirectories(it) }

    @Synchronized
    private fun <T> withCacheLock(context: Context, action: (File) -> T): T {
        val root = File(context.noBackupFilesDir, "pe-textures")
        check(root.isDirectory || root.mkdirs() || root.isDirectory)
        return RandomAccessFile(File(root, "lock"), "rw").use { file ->
            file.channel.lock().use { action(root) }
        }
    }

    private fun clearCacheDirectories(root: File, keep: File? = null) {
        root.listFiles().orEmpty().filter { it.isDirectory && it != keep }.forEach { check(it.deleteRecursively()) }
    }

    private fun sync(file: File) {
        val descriptor = Os.open(file.absolutePath, OsConstants.O_RDONLY, 0)
        try {
            Os.fsync(descriptor)
        } finally {
            Os.close(descriptor)
        }
    }

    private fun verifyIndex(workspace: File, index: File, pack: File) {
        val remaining = File(workspace, "inventory.tsv").useLines { lines ->
            lines.filter { it.startsWith("Images/") }.associate { line ->
                val (name, width, height) = line.split('\t')
                name.removeSuffix(".xnb") to (12L + 4L * width.toInt() * height.toInt())
            }.toMutableMap()
        }
        check(remaining.isNotEmpty())
        var end = 0L
        index.forEachLine { line ->
            val fields = line.split('\t')
            check(fields.size == 4)
            val (name, offset, stored, raw) = fields
            val rawBytes = raw.toLong()
            val storedBytes = stored.toLong()
            check(remaining.remove(name) == rawBytes && offset.toLong() == end && storedBytes in 1..rawBytes) {
                "无效的 PE 贴图索引：$name"
            }
            end = Math.addExact(end, storedBytes)
        }
        check(remaining.isEmpty() && pack.isFile && end == pack.length()) { "Terraria PE 贴图缓存不完整" }
    }

    private fun cacheReady(directory: File): Boolean = runCatching {
        val stamp = JSONObject(File(directory, "ready.json").readText())
        val bytes = stamp.getLong("bytes")
        bytes > 0 && File(directory, "textures.bin").length() == bytes &&
            sha256(File(directory, "textures.tsv").readBytes()) == stamp.getString("index")
    }.getOrDefault(false)

    private fun profileDigest(context: Context): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (id in listOf(R.raw.pe_texture_layout, R.raw.pe_conversion_inventory)) {
            context.resources.openRawResource(id).use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
        }
        return hex(digest.digest())
    }

    private fun sha256(bytes: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    fun isCurrentProfile(context: Context, root: File, fingerprint: String): Boolean {
        val report = JSONObject(File(root, "conversion-report.json").readText())
        return matchesProfile(context, report, fingerprint)
    }

    fun needsProfileRefresh(context: Context, root: File, fingerprint: String): Boolean {
        val report = JSONObject(File(root, "conversion-report.json").readText())
        return report.has("texture_cache_schema") && !matchesProfile(context, report, fingerprint)
    }

    private fun matchesProfile(context: Context, report: JSONObject, fingerprint: String) =
            report.optString("source_apk") == fingerprint &&
            report.optString("texture_cache_schema") == CACHE_SCHEMA &&
            report.optString("texture_profile") == profileDigest(context)

    private fun extractUnity(
        archives: List<File>,
        workspace: File,
        names: List<String>,
        progress: MobileTerrariaPackage.Progress,
    ) {
        val pending = names.toMutableSet()
        for (archive in archives) {
            ZipFile(archive).use { zip ->
                for (name in names) {
                    if (name !in pending) continue
                    val entry = zip.getEntry(MobileTerrariaPackage.DATA + name) ?: continue
                    require(!entry.isDirectory && entry.size in 1..MAX_UNITY_ENTRY) { "无效的 Unity 资源大小" }
                    zip.getInputStream(entry).use { input ->
                        copyBounded(input, File(workspace, name), entry.size) {
                            if (!progress.update("extract", names.indexOf(name), names.size)) {
                                throw CancellationException("Android 资源转换已取消")
                            }
                        }
                    }
                    pending.remove(name)
                }
            }
            if (pending.isEmpty()) break
        }
        check(pending.isEmpty()) { "安装包缺少 Unity 资源文件" }
    }

    private fun prepareControlRecipes(context: Context, workspace: File): List<String> {
        val recipes = context.assets.open("mobile-controls/control-sprites.json").bufferedReader().use {
            JSONObject(it.readText()).getJSONObject("assets")
        }
        val names = recipes.keys().asSequence().toList()
        DataOutputStream(File(workspace, "control-recipes").outputStream().buffered()).use { output ->
            fun number(value: Int) = output.writeInt(Integer.reverseBytes(value))
            fun coordinates(objectValue: JSONObject, key: String, size: Int, absent: Int = 0) {
                val array = objectValue.optJSONArray(key)
                check(array == null || array.length() == size)
                repeat(size) { number(array?.getInt(it) ?: absent) }
            }

            number(1)
            number(names.size)
            for (name in names) {
                val recipe = recipes.getJSONObject(name)
                val layers = recipe.optJSONArray("layers") ?: JSONArray().put(recipe)
                val palette = recipe.optJSONArray("palette")
                output.write(name.toByteArray(Charsets.US_ASCII))
                output.writeByte(0)
                coordinates(recipe, "size", 2)
                val flags = (if (recipe.optBoolean("flip_y")) 1 else 0) or
                    (if (palette != null) 2 else 0) or
                    (if (recipe.optBoolean("gold_contour")) 4 else 0) or
                    (if (recipe.optBoolean("iris")) 8 else 0)
                output.writeByte(flags)
                output.writeByte(layers.length())
                repeat(layers.length()) {
                    val layer = layers.getJSONObject(it)
                    number(layer.getString("sprite").toUInt(16).toInt())
                    coordinates(layer, "crop", 4)
                    coordinates(layer, "frame", 2)
                    coordinates(layer, "at", 2, -1)
                }
                if (palette != null) {
                    check(palette.length() == 2)
                    repeat(2) { index ->
                        val color = palette.getJSONArray(index)
                        check(color.length() == 4)
                        repeat(4) { output.writeByte(color.getInt(it)) }
                    }
                }
            }
        }
        return names
    }

    private data class ProfileTextures(
        val tml: List<String>,
        val generated: Map<String, Pair<Int, Int>>,
    )

    private fun prepareInventory(context: Context, workspace: File): ProfileTextures {
        val inventory = sortedMapOf<String, Pair<Int, Int>>()
        val tmlTextures = mutableListOf<String>()
        val generated = sortedMapOf<String, Pair<Int, Int>>()
        context.resources.openRawResource(R.raw.pe_texture_layout).bufferedReader().useLines { lines ->
            val rows = lines.iterator()
            val header = rows.next().removePrefix("\uFEFF").split('\t')
            val path = header.indexOf("Path")
            val width = header.indexOf("Width")
            val height = header.indexOf("Height")
            require(minOf(path, width, height) >= 0) { "无效的贴图资源清单" }
            for (line in rows) {
                if (line.isBlank()) continue
                val fields = line.split('\t')
                val name = fields[path] + ".xnb"
                checkPath(name, "Images/")
                if (legacySplash.matches(name) ||
                    name.startsWith("Images/UI/Minimap/") && "/MinimapButton_" in name) continue
                val size = fields[width].toInt() to fields[height].toInt()
                require(size.first > 0 && size.second > 0)
                inventory[name] = size
            }
        }
        val metadata = context.resources.openRawResource(R.raw.pe_conversion_inventory).bufferedReader().use {
            JSONObject(it.readText())
        }
        inventory["Images/UI/ModPackLocation.xnb"] = 14 to 14
        val assets = metadata.getJSONArray("soundsAndFonts")
        repeat(assets.length()) { index ->
            val name = assets.getString(index)
            checkPath(name, if (name.startsWith("Sounds/")) "Sounds/" else "Fonts/")
            inventory[name] = 0 to 0
        }
        metadata.getJSONArray("tmlTextures").let { textures ->
            for (index in 0 until textures.length()) {
                val name = textures.getString(index)
                checkPath(name, "Images/")
                require(inventory.remove(name) != null) { "Invalid tModLoader texture in profile: $name" }
                tmlTextures.add(name)
            }
        }
        metadata.getJSONArray("uiTextures").let { textures ->
            for (index in 0 until textures.length()) {
                val name = textures.getString(index)
                checkPath(name, "Images/UI/")
                generated[name] = requireNotNull(inventory.remove(name)) { "Invalid generated UI texture: $name" }
            }
        }
        require(inventory.isNotEmpty()) { "资源清单为空" }
        File(workspace, "inventory.tsv").bufferedWriter().use { writer ->
            for ((name, size) in inventory) writer.write("$name\t${size.first}\t${size.second}\n")
        }
        return ProfileTextures(tmlTextures, generated)
    }

    fun hasTmlTextures(terrariaRoot: File, tmlContent: File): Boolean {
        if (MobileTerrariaPackage.shaders.any { !hasTexture(tmlContent, it) }) return false
        val report = JSONObject(File(terrariaRoot, "conversion-report.json").readText())
        val textures = report.optJSONArray("tml_textures") ?: return true
        return (0 until textures.length()).all { index ->
            val name = textures.getString(index)
            checkPath(name, "Images/")
            hasTexture(tmlContent, name)
        }
    }

    private fun hasTexture(content: File, name: String): Boolean =
        File(content, name).let { it.isFile && it.length() > 10 }

    private fun checkPath(name: String, prefix: String) {
        require(name.startsWith(prefix) && assetPath.matches(name) &&
            name.split('/').none { it == "." || it == ".." }) { "无效的资源路径：$name" }
    }

    private fun copyBounded(input: InputStream, file: File, limit: Long, progress: () -> Unit = {}) {
        file.parentFile?.mkdirs()
        file.outputStream().use { output ->
            val buffer = ByteArray(256 * 1024)
            var size = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                size += count
                check(size <= limit) { "资源文件超出大小限制" }
                progress()
                output.write(buffer, 0, count)
            }
        }
    }

    private const val MAX_UNITY_ENTRY = 1024L * 1024 * 1024
    private const val MAX_PROFILE_ENTRY = 64L * 1024 * 1024
}
