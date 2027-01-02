package app.com.tmlpocket.feature.patches

import app.com.tmlpocket.feature.mods.ModRepository
import app.com.tmlpocket.feature.mods.ModRepository.Companion.strings
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject
import app.com.tmlpocket.feature.installation.platform.GameStorage

class PatchRepository(private val context: android.content.Context) {
    private val directory = File(context.filesDir, "patches")
    private val instanceDirectory get() = File(directory, "instances/" + GameStorage(context).instances().activeId())
    internal val code get() = CodePatchStore(instanceDirectory)
    private val builtinSettings get() = File(instanceDirectory, ".builtin-settings")

    private val builtins by lazy {
        val files = listOf("patches/Game/manifest.json") + context.assets.list("patches/Mods").orEmpty().sorted().map { "patches/Mods/$it/manifest.json" }
        files.flatMap { file ->
            val entries = context.assets.open(file).bufferedReader().use { JSONArray(it.readText()) }
            List(entries.length()) { entries.getJSONObject(it) }
        } + context.assets.list("patches/BossEffects").orEmpty().sorted().map { folder ->
            val assets = "patches/BossEffects/$folder"
            val pack = context.assets.open("$assets/manifest.json").bufferedReader().use { JSONObject(it.readText()) }
            val feature = pack.getJSONArray("patches").getJSONObject(0)
            val versions = feature.getJSONArray("targetModVersions")
            val packageId = pack.getString("id")
            pack.put("id", "$packageId." + feature.getString("id"))
                .put("required", false).put("defaultEnabled", false)
                .put("settings", feature.getJSONArray("settings")).put("entryPoint", feature.getString("entryPoint"))
                .put("targetModVersions", versions).put("targetModVersion", versions.strings().joinToString(" / "))
                .put("assetDirectory", assets).put("importId", "code:$packageId:" + feature.getString("id"))
        }
    }

    private fun builtinState(): JSONObject {
        val settings = builtinSettings
        val saved = if (settings.isFile) settings else File(directory, ".builtin-settings")
        return if (saved.isFile) JSONObject(saved.readText()) else JSONObject()
    }

    fun legacyFrameRateCap(): Int =
        if (runCatching { builtinState().optBoolean("mobile-framerate") }.getOrDefault(false)) 120 else 60

    fun disabledGameplaySystems(): List<String> {
        val state = builtinState()
        return builtins.filter { it.has("gameplaySystem") && !enabled(it, state) }.map { it.getString("gameplaySystem") }
    }

    private fun enabled(patch: JSONObject, state: JSONObject): Boolean =
        patch.getBoolean("required") || state.optBoolean(patch.getString("id"), patch.optBoolean("defaultEnabled"))

    fun enabledBuiltinIds(): List<String> {
        val state = builtinState()
        return builtins.filter { !it.getBoolean("required") && !it.has("gameplaySystem") && !it.has("assetDirectory") && enabled(it, state) }.map { it.getString("id") }
    }

    fun codePlan(version: String): String {
        val state = builtinState()
        val options = builtinOptions()
        val instance = instanceDirectory
        val bundled = builtins.filter { it.has("assetDirectory") && enabled(it, state) }.map { patch ->
            val id = patch.getString("id")
            val root = File(instance, "bundled/$id")
            check(root.isDirectory || root.mkdirs())
            val dll = patch.getString("assembly")
            val temp = File.createTempFile("patch-", ".tmp", root)
            try {
                context.assets.open(patch.getString("assetDirectory") + "/" + dll).use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                }
                Files.move(temp.toPath(), File(root, dll).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
            JSONObject(patch.toString()).put("root", root.absolutePath).put("sources", JSONArray())
                .put("targetVersion", "").put("values", options.getJSONObject(id))
                .put("statusFile", File(root, "status.json").absolutePath)
        }
        return CodePatchStore(instance).plan(version, bundled)
    }

    private val optionFile get() = File(instanceDirectory, ".patch-options")

    private fun savedOptions(): JSONObject = optionFile.let { if (it.isFile) JSONObject(it.readText()) else JSONObject() }

    fun builtinOptions(): JSONObject {
        val saved = savedOptions()
        return JSONObject().also { result ->
            for (patch in builtins) {
                val schema = patch.optJSONArray("settings") ?: continue
                val id = patch.getString("id")
                val old = saved.optJSONObject(id)
                // Keep compatible overrides when a built-in schema changes in an app update.
                val values = JSONObject()
                for (i in 0 until schema.length()) {
                    val field = schema.getJSONObject(i)
                    val key = field.getString("key")
                    if (old?.has(key) == true) {
                        val override = JSONObject().put(key, old.get(key))
                        if (runCatching { PatchOptions.validate(JSONArray().put(field), override) }.isSuccess) values.put(key, old.get(key))
                    }
                }
                result.put(id, PatchOptions.validate(schema, values))
            }
        }
    }

    fun configure(id: String, revision: String, values: JSONObject) {
        if (id.startsWith("code:")) return code.configure(id, revision, values)
        val patch = builtins.single { it.getString("id") == id }
        val options = PatchOptions.validate(patch.getJSONArray("settings"), values)
        ModRepository.write(optionFile, savedOptions().put(id, options).toString())
    }

    private val argumentFile get() = File(instanceDirectory, ".argument-overrides")
    private fun argumentOverrides() = argumentFile.let { if (it.isFile) JSONObject(it.readText()) else JSONObject() }

    private fun argumentRevision(patch: JSONObject): String {
        val content = JSONObject(patch.toString()).apply { remove("enabled") }.toString()
        return java.security.MessageDigest.getInstance("SHA-256").digest(content.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    fun configureArguments(id: String, revision: String, args: JSONArray) {
        val patch = JSONObject(path(id).readText())
        require(revision == argumentRevision(patch)) { "Patch has changed" }
        validateArguments(args.strings())
        ModRepository.write(argumentFile, argumentOverrides().put(id, JSONObject()
            .put("revision", revision).put("args", args)).toString())
    }

    fun list(): JSONArray =
        JSONArray().also { result ->
            val state = builtinState()
            val options = builtinOptions()
            builtins.forEach { patch ->
                result.put(
                    JSONObject(patch.toString())
                        .put("builtin", true)
                        .put("launchArguments", JSONArray())
                        .put("values", options.optJSONObject(patch.getString("id")))
                        .put("enabled", enabled(patch, state))
                )
            }
            val overrides = argumentOverrides()
            directory
                .listFiles()
                ?.filter { it.extension == "json" }
                ?.sortedBy { it.name }
                ?.forEach { file ->
                    val patch = JSONObject(file.readText())
                    val revision = argumentRevision(patch)
                    val args = patch.getJSONArray("launchArguments")
                    patch.put("revision", revision).put("defaultArguments", args)
                    overrides.optJSONObject(patch.getString("id"))?.takeIf { it.optString("revision") == revision }
                        ?.let { patch.put("launchArguments", it.getJSONArray("args")) }
                    result.put(patch)
                }
            code.list().forEach { result.put(it) }
        }

    fun importFile(file: File, filename: String = file.name) {
        if (filename.endsWith(".cs", true) || filename.endsWith(".tmlpatch", true)) {
            code.import(file, filename)
            return
        }
        require(file.length() <= 64 * 1024) { "The patch manifest is too large." }
        val patch = JSONObject(file.readText())
        val id = patch.getString("id")
        require(builtins.none { it.getString("id") == id }) { "This built-in patch is managed by the launcher and cannot be overwritten." }
        require(patch.getInt("format") == 1 && id.matches(Regex("[a-zA-Z0-9_-]{1,80}"))) {
            "Unsupported patch manifest."
        }
        require(patch.getString("name").length in 1..100) { "The patch name is invalid." }
        val args = patch.getJSONArray("launchArguments").strings()
        validateArguments(args)
        val target = patch.optString("targetVersion")
        require(target.matches(Regex("[0-9.a-zA-Z_-]{0,80}"))) { "Invalid target version." }
        val scope = patch.optString("scope", "game")
        require(scope == "game" || scope == "mod") { "Unsupported patch manifest." }
        val mod = patch.optString("targetMod")
        val modVersion = patch.optString("targetModVersion")
        require(if (scope == "mod") mod.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,99}")) &&
            modVersion.matches(Regex("([0-9]+(\\.[0-9]+){1,3})?")) else mod.isEmpty() && modVersion.isEmpty()) { "Invalid target mod" }
        val clean =
            JSONObject()
                .put("format", 1)
                .put("scope", scope)
                .put("targetMod", mod)
                .put("targetModVersion", modVersion)
                .put("version", patch.optString("version").take(80))
                .put("id", id)
                .put("name", patch.getString("name"))
                .put("description", patch.optString("description").take(2000))
                .put("targetVersion", target)
                .put("launchArguments", JSONArray(args))
                .put("enabled", false)
        ModRepository.write(File(directory, "$id.json"), clean.toString(2))
    }

    fun toggle(id: String, enabled: Boolean, version: String?, revision: String = "") {
        if (id.startsWith("code:")) return code.toggle(id, enabled, revision)
        val builtin = builtins.firstOrNull { it.getString("id") == id }
        if (builtin != null) {
            require(!builtin.getBoolean("required") || enabled) { "Required compatibility patches cannot be disabled." }
            if (builtin.getBoolean("required")) return
            require(!enabled || matchesVersion(version, builtin.optString("targetVersion"))) {
                "This patch requires tModLoader ${builtin.optString("targetVersion")}"
            }
            ModRepository.write(builtinSettings, builtinState().put(id, enabled).toString(2))
            return
        }
        val file = path(id)
        val patch = JSONObject(file.readText())
        require(
            !enabled ||
                patch.optString("targetVersion").isBlank() ||
                version?.startsWith(patch.getString("targetVersion")) == true
        ) {
            "Install the tModLoader version this patch requires."
        }
        patch.put("enabled", enabled)
        ModRepository.write(file, patch.toString(2))
    }

    fun delete(id: String) {
        if (id.startsWith("code:")) return code.delete(id)
        require(builtins.none { it.getString("id") == id }) { "Built-in patches cannot be deleted. Optional features can be turned off." }
        check(path(id).delete()) { "Could not delete the patch." }
    }

    fun arguments(version: String, installedMods: () -> JSONArray): List<String> = buildList {
        val mods by lazy { installedMods() }
        val patches = list()
        for (i in 0 until patches.length()) {
            val patch = patches.getJSONObject(i)
            if (patch.optBoolean("codePatch") || !patch.optBoolean("enabled")) continue
            if (patch.optBoolean("builtin")) {
                require(patch.optBoolean("required") || matchesVersion(version, patch.optString("targetVersion"))) {
                    "Enabled patch ${patch.getString("name")} is incompatible with this version"
                }
                continue
            }
            if (patch.optString("scope") == "mod" && !matchesMod(patch, mods)) continue
            require(
                patch.optString("targetVersion").isBlank() ||
                    version.startsWith(patch.getString("targetVersion"))
            ) {
                "Enabled patch ${patch.getString("name")} is incompatible with this game version"
            }
            addAll(patch.getJSONArray("launchArguments").strings().also(::validateArguments))
        }
    }

    private fun path(id: String): File {
        require(id.matches(Regex("[a-zA-Z0-9_-]{1,80}"))) { "Invalid patch name." }
        return File(directory, "$id.json")
    }

    companion object {
        fun matchesMod(patch: JSONObject, mods: JSONArray): Boolean = (0 until mods.length()).any { index ->
            val mod = mods.getJSONObject(index)
            val version = patch.optString("targetModVersion")
            mod.optString("id") == patch.optString("targetMod") && mod.optBoolean("enabled") &&
                (version.isEmpty() || mod.optString("version") in version.split(" / "))
        }

        private fun matchesVersion(actual: String?, target: String): Boolean {
            if (target.isBlank()) return true
            val version = actual?.removePrefix("v")?.split('.')?.map { it.toIntOrNull() } ?: return false
            return target.split('/').any { candidate ->
                version == candidate.trim().split('.').map(String::toInt)
            }
        }

        fun validateArguments(args: List<String>) {
            require(args.size <= 64 && args.all { it.length <= 1024 && '\u0000' !in it }) {
                "A launch argument is too long or invalid."
            }
            require(
                args.none {
                    it.lowercase().substringBefore('=') in
                        setOf(
                            "-tmlsavedirectory",
                            "-savedirectory",
                            "-modpath",
                            "-config",
                            "-logfile",
                        )
                }
            ) {
                "The launcher data directory argument is managed by the system and cannot be overridden."
            }
        }
    }
}
