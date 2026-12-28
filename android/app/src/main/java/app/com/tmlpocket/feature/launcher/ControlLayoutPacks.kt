package app.com.tmlpocket.feature.launcher

import android.content.res.AssetManager
import app.com.tmlpocket.core.localization.LocalizedInputs
import app.com.tmlpocket.feature.installation.domain.TerrariaSource
import app.com.tmlpocket.feature.installation.platform.GameInstances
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

internal const val PE_TEXTURES_UNAVAILABLE = "The game needs to load Terraria Mobile assets on first launch."

// These are the original native themes, independent of the custom layout named
// Compact Calamity layout. Applying a theme preserves the player's actual layout.
internal enum class ClassicLayout(val source: String, val title: String, val description: String) {
    PC("drawn", "PC layout", "Original PC interface and controls"),
    PE("pe", "PE layout", "Imported mobile interface and controls"),
    CALAMITY("calamity", "Calamity layout", "Original Calamity interface and controls");

    val filename = "classic-$source.zip"
    val id = UUID.nameUUIDFromBytes("control-layouts/$filename".toByteArray()).toString()

    fun pack() = ControlLayoutArchive.Pack(
        ControlLayoutArchive.Metadata(title, "tML Pocket Launcher", "1.0", description, textureSource = source),
        JSONObject().put("ControlLayout", 1),
    )

    // Compare artwork on a fixed factory layout, even when the active pack has been edited.
    fun preview() = pack().profile.put("textureSource", source)

    companion object {
        val retiredDefaultId = UUID.nameUUIDFromBytes("control-layouts/svg-dual-stick.zip".toByteArray()).toString()
        // Previously seeded archives remain on upgraded devices. Never offer them as imported packs.
        val retiredIds = setOf(retiredDefaultId, "b24ce372-6985-3df3-b1b4-d99a8d7cbf68")
        private val retiredPresetNames = setOf("Default layout", "Tech layout", "SVG dual sticks") + LocalizedInputs.lines("retired-layouts.txt")

        private fun followsEdition(live: JSONObject, hasLayoutHistory: () -> Boolean): Boolean {
            if (live.has(MobileControlsSettings.AUTOMATIC_LAYOUT)) return live.optBoolean(MobileControlsSettings.AUTOMATIC_LAYOUT)
            // Previous releases seeded PC for all editions. Preserve manual switches and edited layouts.
            return live.optString(MobileControlsSettings.ACTIVE_PACK) == PC.id &&
                live.optString("ControlLayout") in setOf("1", "Advanced") && live.isNull("EditedAdvanced") && !hasLayoutHistory()
        }

        fun initializeDefault(
            settings: MobileControlsSettings,
            live: JSONObject,
            edition: TerrariaSource?,
            savedTexture: String?,
            hasLayoutHistory: () -> Boolean = { false },
            savedPc: () -> JSONObject? = { null },
        ): Boolean {
            // Listing packs before installation must not pin a desktop default.
            if (edition == null) return false
            val active = live.optString(MobileControlsSettings.ACTIVE_PACK)
            val target = entries.single { it.source == GameInstances.defaultControlTextureSource(edition) }
            val saved = entries.firstOrNull { it.source == savedTexture }
            val profile = when {
                active == retiredDefaultId -> migrateDefault(live)
                active in retiredIds -> {
                    settings.backupRetiredLayout(live)
                    savedPc() ?: target.pack().profile
                }
                active.isEmpty() && MobileControlsSettings.layoutOf(live).length() == 0 -> {
                    if (saved != null) {
                        settings.applyPack(saved.pack().profile, saved.id, saved.source)
                        return true
                    }
                    target.pack().profile
                }
                active == PC.id || active == PE.id -> {
                    if (!followsEdition(live, hasLayoutHistory)) return false
                    // The in-game picker writes the texture file independently of the launcher.
                    if (saved != null && saved.id != active) {
                        settings.applyPack(live, saved.id, saved.source)
                        return true
                    }
                    if (active == target.id && saved == target && live.optBoolean(MobileControlsSettings.AUTOMATIC_LAYOUT))
                        return false
                    live
                }
                else -> return false
            }
            settings.applyPack(profile, target.id, target.source, automatic = true)
            return true
        }

        fun migrateDefault(profile: JSONObject): JSONObject {
            val preset = profile.optJSONArray("CustomPresets")?.optJSONObject(0)
            if (preset?.optString("Name") in retiredPresetNames) preset?.put("Name", PC.title)
            if (!profile.has("ControlScale")) profile.put("ControlScale", 2.0)
            return profile
        }
    }
}

/** Shared library with a separate working copy for each instance that edits a pack. */
internal class ControlLayoutPacks(
    private val directory: File,
    private val assets: AssetManager,
    private val selectedSource: () -> TerrariaSource?,
    private val savedTextureSource: () -> String?,
    private val hasPeTextures: () -> Boolean,
) {
    private fun currentTextureSource() = savedTextureSource() ?: "drawn"

    private var bundledReady = false
    private val retiredMobileId = bundledId("builtin-1").toString()
    private val classic = ClassicLayout.entries.associateBy { it.id }
    // Only these two packs have legacy PNGs and appearance migrations.
    private val styledPacks = setOf("calamity-mobile.zip", "player-mobile.zip")
    private val styledPackIds = styledPacks.map { bundledId(it).toString() }.toSet()

    @Synchronized fun list(settings: MobileControlsSettings): JSONObject {
        prepareBundled(settings)
        // Keep old drafts on disk for migration, but never expose the retired library entry.
        val files = directory.listFiles { file ->
            file.isFile && file.extension == "zip" && file.nameWithoutExtension !in ClassicLayout.retiredIds
        }.orEmpty()
        val packs = JSONArray()
        val active = activeId(settings.snapshot())
        val order = compareBy<File> { classic[it.nameWithoutExtension]?.ordinal ?: Int.MAX_VALUE }
            .thenByDescending { it.lastModified() }
        for (file in files.sortedWith(order)) {
            val metadata = ZipFile(file).use(ControlLayoutArchive::manifest)
            val id = file.nameWithoutExtension
            packs.put(metadata.json().put("id", id).put("createdAt", file.lastModified())
                .put("bundled", id in classic || id in styledPackIds)
                .put("classic", id in classic)
                .put("sizeBytes", instanceArchive(settings, file).length()))
        }
        return JSONObject().put("packs", packs).put("activeId", active)
    }

    @Synchronized fun save(params: JSONObject, settings: MobileControlsSettings): JSONObject {
        val metadata = ControlLayoutArchive.metadata(params).copy(textureSource = currentTextureSource())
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
        classic[id]?.let { return it.preview() }
        val file = archive(id)
        val live = settings.read()
        val archived = if (activeId(live) == id) null else ControlLayoutArchive.read(instanceArchive(settings, file))
        val profile = archived?.profile ?: live
        // Send only the visible preset. Other presets may each contain embedded artwork.
        val slot = profile.optInt("ActiveCustomPresetIndex", 0)
        val preset = profile.optJSONArray("CustomPresets")?.optJSONObject(slot)
        val gameConfig = File(settings.userData, "config.json")
        val uiScale = runCatching {
            JSONObject(gameConfig.readText().removePrefix("\uFEFF")).optDouble("UIScale", 1.0)
        }.getOrDefault(1.0).takeIf { it.isFinite() } ?: 1.0
        return MobileControlsSettings.layoutOf(profile)
            .apply {
                put("HotbarStyle", live.hotbarOverride)
                put("InterfaceLayout", profile.activeInterfaceLayout())
                remove("InterfaceLayouts")
            }
            .put("textureSource", archived?.textureSource)
            .put("UIScale", uiScale.coerceIn(.5, 1.0))
            .put("ActiveCustomPresetIndex", 0)
            .put("CustomPresets", JSONArray().apply { if (preset != null) put(preset) })
    }

    @Synchronized fun apply(id: String, settings: MobileControlsSettings): JSONObject {
        val file = archive(id)
        val live = settings.snapshot()
        if (activeId(live) != id) {
            val next = resolvePack(settings, file, live)
            check(next.textureSource != "pe" || hasPeTextures()) { PE_TEXTURES_UNAVAILABLE }
            preserveActive(settings, live)
            settings.applyPack(next.profile, id, next.textureSource)
        } else if (live.optBoolean(MobileControlsSettings.AUTOMATIC_LAYOUT)) {
            settings.applyPack(live, id)
        }
        return list(settings)
    }

    private fun resolvePack(settings: MobileControlsSettings, file: File, live: JSONObject): ControlLayoutArchive.Pack {
        val source = instanceArchive(settings, file)
        val pack = ControlLayoutArchive.read(source)
        val theme = classic[file.nameWithoutExtension] ?: return pack
        val active = activeId(live)
        // Switching between the three original themes keeps the current bindings
        // and positions. A custom pack's embedded PNGs must not mask the native art.
        val profile = if (active in classic) live else pack.profile
        return pack.copy(metadata = pack.metadata.copy(textureSource = theme.source), profile = profile)
    }

    @Synchronized fun forExport(id: String, settings: MobileControlsSettings): File {
        val file = archive(id)
        val live = settings.snapshot()
        if (activeId(live) == id) {
            preserveActive(settings, live)
            return draft(settings, id)
        }
        val source = instanceArchive(settings, file)
        if (id in classic) {
            val pack = resolvePack(settings, file, live)
            // Sharing a theme preview must not overwrite another layout's instance draft.
            return File(directory, "exports/$id.zip").also { write(it, pack) }
        }
        // Pre-metadata ZIPs may contain other game settings. Migrate those
        // library entries before copying them to a document or sharing them.
        if (!ZipFile(source).use(ControlLayoutArchive::hasLegacyManifest)) return source
        return draft(settings, id).also { write(it, ControlLayoutArchive.read(source)) }
    }

    @Synchronized fun delete(id: String, settings: MobileControlsSettings): JSONObject {
        require(id !in classic) { "Built-in layouts cannot be deleted." }
        Files.delete(archive(id).toPath())
        File(directory, "edits/$id").listFiles()?.forEach { it.delete() }
        File(directory, "edits/$id").delete()
        return list(settings)
    }

    private fun archive(id: String): File {
        require(UUID.fromString(id).toString() == id && id !in ClassicLayout.retiredIds) { "Invalid layout pack ID." }
        return File(directory, "$id.zip").also { require(it.isFile) { "Layout pack not found." } }
    }

    private fun activeId(live: JSONObject): String? {
        val id = live.optString(MobileControlsSettings.ACTIVE_PACK)
        if (id in ClassicLayout.retiredIds) return null
        if (id in classic) {
            val source = currentTextureSource()
            return ClassicLayout.entries.firstOrNull { it.source == source }?.id ?: id
        }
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
        val edited = metadata.copy(textureSource = currentTextureSource())
        write(draft(settings, id), ControlLayoutArchive.Pack(edited, live))
    }

    @Synchronized fun prepareBundled(settings: MobileControlsSettings, edition: TerrariaSource? = selectedSource()) {
        seedBundled()
        val oldId = bundledId("pack_1781518072758.ralpack").toString()
        val live = settings.snapshot()
        val active = live.optString(MobileControlsSettings.ACTIVE_PACK)
        val pcDraft = draft(settings, ClassicLayout.PC.id)
        val initialized = ClassicLayout.initializeDefault(
            settings, live, edition, savedTextureSource(),
            hasLayoutHistory = { File(directory, "edits").listFiles().orEmpty().any { File(it, pcDraft.name).isFile } },
            savedPc = { pcDraft.takeIf(File::isFile)?.let { ControlLayoutArchive.read(it).profile } },
        )
        if (initialized) return
        // An instance using another pack may still have edits to the old default.
        val oldDraft = draft(settings, ClassicLayout.retiredDefaultId)
        if (oldDraft.isFile && !pcDraft.exists()) {
            val old = ControlLayoutArchive.read(oldDraft)
            write(pcDraft, ClassicLayout.PC.pack().copy(profile = ClassicLayout.migrateDefault(old.profile)))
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
        for (theme in ClassicLayout.entries) seed(theme.filename) { file -> write(file, theme.pack()) }
        for (name in assets.list("control-layouts").orEmpty().filter { it.endsWith(".ralpack") || it.endsWith(".zip") }) {
            seed(name) { file -> assets.open("control-layouts/$name").use { install(it, file) } }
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
