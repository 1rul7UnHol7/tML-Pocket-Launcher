package app.com.tmlpocket.feature.launcher

import android.content.res.AssetManager
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject

/** Shared library with a separate working copy for each instance that edits a pack. */
internal class ControlLayoutPacks(private val directory: File, private val assets: AssetManager) {
    private var bundledReady = false
    private val retiredMobileId = bundledId("builtin-1").toString()
    private val defaultPackId = bundledId("svg-dual-stick.zip").toString()
    private val styledPacks = setOf("calamity-mobile.zip", "player-mobile.zip")
    private val styledPackIds = styledPacks.map { bundledId(it).toString() }.toSet()
    private val extraBundledPacks = setOf("compact-small-screen.zip", "low-end-boss-combat.zip", "ral-default.zip")
    private val extraBundledPackIds = extraBundledPacks.map { bundledId(it).toString() }.toSet()
    private val defaultLayoutName = "默认布局"
    private val previousDefaultNames = setOf("SVG 双摇杆", "科技风布局")

    @Synchronized fun list(settings: MobileControlsSettings): JSONObject {
        prepareBundled(settings)
        val files = directory.listFiles { file -> file.isFile && file.extension == "zip" }.orEmpty()
        val packs = JSONArray()
        val active = activeId(settings.snapshot())
        for (file in files.sortedByDescending { it.lastModified() }) {
            val metadata = ZipFile(file).use(ControlLayoutArchive::manifest)
            val id = file.nameWithoutExtension
            packs.put(metadata.json().put("id", id).put("createdAt", file.lastModified())
                .put("bundled", id == defaultPackId || id in styledPackIds || id in extraBundledPackIds)
                .put("sizeBytes", instanceArchive(settings, file).length()))
        }
        return JSONObject().put("packs", packs).put("activeId", active)
    }

    @Synchronized fun save(params: JSONObject, settings: MobileControlsSettings): JSONObject {
        val metadata = ControlLayoutArchive.metadata(params)
        val live = settings.snapshot()
        preserveActive(settings, live)
        val id = UUID.randomUUID().toString()
        val file = File(directory, "$id.zip")
        write(file, ControlLayoutArchive.Pack(metadata, live))
        try {
            settings.applyPack(live, id)
        } catch (failure: Exception) {
            file.delete()
            throw failure
        }
        return list(settings).put("selectedId", id)
    }

    @Synchronized fun import(input: InputStream, settings: MobileControlsSettings, filename: String = ""): JSONObject {
        val id = UUID.randomUUID().toString()
        val file = File(directory, "$id.zip")
        if (filename.endsWith(".json", ignoreCase = true)) write(file, RalControlLayout.readLayout(input, filename))
        else install(input, file)
        return list(settings).put("selectedId", id)
    }

    @Synchronized fun preview(id: String, settings: MobileControlsSettings): JSONObject {
        val file = archive(id)
        val live = settings.read()
        val profile = if (activeId(live) == id) live else ControlLayoutArchive.read(instanceArchive(settings, file)).profile
        // Send only the visible preset. Other presets may each contain embedded artwork.
        val slot = profile.optInt("ActiveCustomPresetIndex", 0)
        val preset = profile.optJSONArray("CustomPresets")?.optJSONObject(slot)
        val gameConfig = File(settings.userData, "config.json")
        val uiScale = runCatching {
            JSONObject(gameConfig.readText().removePrefix("\uFEFF")).optDouble("UIScale", 1.0)
        }.getOrDefault(1.0).takeIf { it.isFinite() } ?: 1.0
        val defaultPack = id == defaultPackId
        val controlScale = profile.optDouble("ControlScale", if (defaultPack) 2.0 else 1.8)
        return MobileControlsSettings.layoutOf(profile)
            .apply {
                put("InterfaceLayout", profile.activeInterfaceLayout())
                remove("InterfaceLayouts")
            }
            .put("ControlScale", controlScale.coerceIn(.6, if (defaultPack) 2.5 else 2.0))
            .put("UIScale", uiScale.coerceIn(.5, 1.0))
            .put("ActiveCustomPresetIndex", 0)
            .put("CustomPresets", JSONArray().apply { if (preset != null) put(preset) })
    }

    @Synchronized fun apply(id: String, settings: MobileControlsSettings): JSONObject {
        val file = archive(id)
        val live = settings.snapshot()
        if (activeId(live) != id) {
            val next = ControlLayoutArchive.read(instanceArchive(settings, file))
            preserveActive(settings, live)
            settings.applyPack(next.profile, id)
        }
        return list(settings)
    }

    @Synchronized fun forExport(id: String, settings: MobileControlsSettings): File {
        val file = archive(id)
        val live = settings.snapshot()
        if (activeId(live) == id) {
            preserveActive(settings, live)
            return draft(settings, id)
        }
        val source = instanceArchive(settings, file)
        // Pre-metadata ZIPs may contain other game settings. Migrate those
        // library entries before copying them to a document or sharing them.
        if (!ZipFile(source).use(ControlLayoutArchive::hasLegacyManifest)) return source
        return draft(settings, id).also { write(it, ControlLayoutArchive.read(source)) }
    }

    @Synchronized fun delete(id: String, settings: MobileControlsSettings): JSONObject {
        Files.delete(archive(id).toPath())
        File(directory, "edits/$id").listFiles()?.forEach { it.delete() }
        File(directory, "edits/$id").delete()
        return list(settings)
    }

    private fun archive(id: String): File {
        require(UUID.fromString(id).toString() == id) { "布局包编号无效" }
        return File(directory, "$id.zip").also { require(it.isFile) { "布局包不存在" } }
    }

    private fun activeId(live: JSONObject): String? {
        val id = live.optString(MobileControlsSettings.ACTIVE_PACK)
        return id.takeIf { runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false) &&
            File(directory, "$it.zip").isFile }
    }

    private fun draft(settings: MobileControlsSettings, id: String): File {
        val instance = UUID.nameUUIDFromBytes(settings.userData.canonicalPath.toByteArray())
        return File(directory, "edits/$id/$instance.zip")
    }

    private fun instanceArchive(settings: MobileControlsSettings, original: File): File =
        draft(settings, original.nameWithoutExtension).takeIf(File::isFile) ?: original

    private fun preserveActive(settings: MobileControlsSettings, live: JSONObject) {
        val id = activeId(live) ?: return
        val metadata = ZipFile(archive(id)).use(ControlLayoutArchive::manifest)
        write(draft(settings, id), ControlLayoutArchive.Pack(metadata, live))
    }

    @Synchronized fun prepareBundled(settings: MobileControlsSettings) {
        seedBundled()
        val oldId = bundledId("pack_1781518072758.ralpack").toString()
        val live = settings.snapshot()
        val active = live.optString(MobileControlsSettings.ACTIVE_PACK)
        if (active.isEmpty() && MobileControlsSettings.layoutOf(live).length() == 0) {
            val file = File(directory, "$defaultPackId.zip")
            if (file.isFile) settings.applyPack(ControlLayoutArchive.read(file).profile, defaultPackId)
            return
        }
        if (active == defaultPackId && renameSvgPreset(live)) {
            settings.applyPack(live, active)
            return
        }
        if (active == retiredMobileId) {
            settings.clearActivePack(live)
            return
        }
        val replacementId = when (active) {
            oldId -> bundledId("calamity-mobile.zip").toString()
            in styledPackIds -> active
            else -> return
        }
        val replacement = File(directory, "$replacementId.zip")
        if (!replacement.isFile) return
        val instance = UUID.nameUUIDFromBytes(settings.userData.canonicalPath.toByteArray())
        val marker = File(directory, ".styled-$replacementId-$instance")
        val uiMarker = File(directory, ".ui-1.2-$replacementId-$instance")
        val appearanceMarker = File(directory, ".appearance-1.3-$replacementId-$instance")
        if (active != oldId && marker.exists() && uiMarker.exists() && appearanceMarker.exists()) return
        if (active == oldId || !marker.exists() && live.optString("ControlLayout", "1").lowercase() in setOf("1", "advanced")) {
            val styled = ControlLayoutArchive.read(replacement).profile
            val next = MobileControlsSettings.layoutOf(live).apply {
                val hasLayout = has("ControlLayout") || has("CustomPresets")
                styled.keys().forEach { key ->
                    val selection = key in setOf("ControlLayout", "ActiveCustomPresetIndex", "CustomPresets")
                    if (!has(key) && key !in setOf("InterfaceLayout", "InterfaceLayouts") && !(selection && hasLayout)) put(key, styled.get(key))
                }
                addInterfaceStyle(this, styled)
            }
            settings.applyPack(next, replacementId)
        } else if (!uiMarker.exists() && !live.optJSONObject("InterfaceLayout").hasStyle()) {
            val next = MobileControlsSettings.layoutOf(live)
            addInterfaceStyle(next, ControlLayoutArchive.read(replacement).profile)
            settings.applyPack(next, replacementId)
        }
        if (!appearanceMarker.exists()) {
            val current = settings.snapshot()
            val name = styledPacks.first { bundledId(it).toString() == replacementId }
            if (migrateAppearance(current, ControlLayoutArchive.read(replacement).profile, name))
                settings.applyPack(current, replacementId)
            appearanceMarker.createNewFile()
        }
        marker.createNewFile()
        uiMarker.createNewFile()
    }

    private fun JSONObject?.hasStyle() = this?.has("Style") == true

    private fun addInterfaceStyle(profile: JSONObject, source: JSONObject) {
        val layout = profile.optJSONObject("InterfaceLayout") ?: JSONObject()
            .put("FormatVersion", 1).put("Regions", JSONObject())
        if (!layout.hasStyle()) layout.put("Style", source.getJSONObject("InterfaceLayout").getString("Style"))
        profile.put("InterfaceLayout", layout)
    }

    private fun renameSvgPreset(profile: JSONObject): Boolean {
        val preset = profile.optJSONArray("CustomPresets")?.optJSONObject(0) ?: return false
        if (preset.optString("Name") !in previousDefaultNames) return false
        preset.put("Name", defaultLayoutName)
        return true
    }

    private val legacyTextures by lazy {
        assets.open("legacy-control-textures.json").bufferedReader().use { JSONObject(it.readText()) }
    }

    // Match the old built-in artwork by content so replacements, deleted buttons and custom positions survive.
    private fun migrateAppearance(profile: JSONObject, reference: JSONObject, assetName: String): Boolean {
        val hashes = legacyTextures.getJSONObject(assetName.removeSuffix(".zip"))
        val templates = reference.getJSONArray("CustomPresets").getJSONObject(0).getJSONArray("Controls")
        val styles = (0 until templates.length()).associate { i ->
            val button = templates.getJSONObject(i)
            hashes.getString(button.getString("Id")) to button.getJSONObject("Appearance")
        }
        val digest = MessageDigest.getInstance("SHA-256")
        var changed = false
        val presets = profile.optJSONArray("CustomPresets") ?: return false
        for (i in 0 until presets.length()) {
            val controls = presets.optJSONObject(i)?.optJSONArray("Controls") ?: continue
            for (j in 0 until controls.length()) {
                val control = controls.getJSONObject(j)
                val uri = control.optString("CustomTexture")
                if (!uri.startsWith("data:image/png;base64,") || !control.isNull("Appearance")) continue
                val bytes = runCatching { Base64.getDecoder().decode(uri.substringAfter(',')) }.getOrNull() ?: continue
                val hash = digest.digest(bytes).joinToString("") { "%02x".format(it) }
                val style = styles[hash] ?: continue
                if (control.isNull("Launcher")) control.put("Appearance", JSONObject(style.toString()))
                else if (control.optJSONObject("Launcher")?.optJSONObject("Data")?.optBoolean("paintOverTexture") != true) continue
                control.remove("CustomTexture")
                changed = true
            }
        }
        return changed
    }

    private fun seedBundled() {
        if (bundledReady) return
        for (name in assets.list("control-layouts").orEmpty().filter { it.endsWith(".ralpack") || it.endsWith(".zip") }) {
            seed(name) { file -> assets.open("control-layouts/$name").use { install(it, file) } }
            if (name == "svg-dual-stick.zip") {
                val original = File(directory, "$defaultPackId.zip")
                val drafts = File(directory, "edits/$defaultPackId").listFiles().orEmpty().filter { it.extension == "zip" }
                for (file in listOf(original) + drafts) {
                    if (!file.isFile || ZipFile(file).use(ControlLayoutArchive::manifest).name !in previousDefaultNames) continue
                    val pack = ControlLayoutArchive.read(file)
                    renameSvgPreset(pack.profile)
                    write(file, pack.copy(metadata = pack.metadata.copy(name = defaultLayoutName)))
                }
            }
            if (name in styledPacks) {
                val id = bundledId(name)
                val original = File(directory, "$id.zip")
                if (!original.isFile) continue
                val drafts = File(directory, "edits/$id").listFiles().orEmpty().filter { it.extension == "zip" }
                for (file in listOf(original) + drafts) {
                    val version = ZipFile(file).use(ControlLayoutArchive::manifest).layoutVersion
                    if (version !in setOf("1.0.0", "1.1.0", "1.2.0")) continue
                    val previous = ControlLayoutArchive.read(file)
                    val updated = if (file == original) {
                        assets.open("control-layouts/$name").use { install(it, original) }
                        continue
                    } else ControlLayoutArchive.read(original)
                    if (version == "1.0.0" && previous.profile.optString("ControlLayout", "1").lowercase() in setOf("1", "advanced")) {
                        updated.profile.keys().forEach { key -> if (key !in setOf("InterfaceLayout", "InterfaceLayouts")) previous.profile.put(key, updated.profile.get(key)) }
                    }
                    migrateAppearance(previous.profile, updated.profile, name)
                    addInterfaceStyle(previous.profile, updated.profile)
                    write(file, previous.copy(metadata = updated.metadata))
                }
            }
        }
        Files.deleteIfExists(File(directory, "${bundledId("builtin-0")}.zip").toPath())
        Files.deleteIfExists(File(directory, "${bundledId("pack_1781518072758.ralpack")}.zip").toPath())
        Files.deleteIfExists(File(directory, "${bundledId("keyboard-terraria.ralpack")}.zip").toPath())
        Files.deleteIfExists(File(directory, "$retiredMobileId.zip").toPath())
        bundledReady = true
    }

    private fun bundledId(name: String) = UUID.nameUUIDFromBytes("control-layouts/$name".toByteArray())

    private fun seed(name: String, create: (File) -> Unit) {
        val id = bundledId(name)
        val marker = File(directory, ".seeded-$id")
        if (marker.exists()) return
        val file = File(directory, "$id.zip")
        if (!file.exists()) create(file)
        marker.createNewFile()
    }

    private fun install(input: InputStream, file: File) {
        check(directory.isDirectory || directory.mkdirs())
        val source = File.createTempFile(".import-", ".tmp", directory)
        try {
            source.outputStream().use { ControlLayoutArchive.copyBounded(input, it, RalControlLayout.MAX_BYTES) }
            val native = ZipFile(source).use { it.getEntry("profile.json") != null }
            val pack = if (native) ControlLayoutArchive.read(source) else RalControlLayout.read(source)
            write(file, pack)
        } finally { source.delete() }
    }

    private fun write(file: File, pack: ControlLayoutArchive.Pack) {
        val parent = requireNotNull(file.parentFile)
        check(parent.isDirectory || parent.mkdirs())
        val temporary = File.createTempFile(".layout-", ".tmp", parent)
        try {
            ControlLayoutArchive.write(temporary, pack)
            Files.move(temporary.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally { temporary.delete() }
    }
}
