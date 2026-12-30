package app.com.tmlpocket.feature.launcher

import app.com.tmlpocket.core.localization.LocalizedInputs
import app.com.tmlpocket.feature.installation.domain.TerrariaSource
import app.com.tmlpocket.feature.installation.platform.GameInstances
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject

internal const val PE_TEXTURES_UNAVAILABLE = "The game needs to load Terraria Mobile assets on first launch."

// A theme changes the artwork independently of the player's bindings.
internal enum class ClassicLayout(val source: String, val title: String, val description: String,
                                 val author: String = "tML Pocket Launcher") {
    PC("drawn", "PC layout", "Original PC interface and controls"),
    PE("pe", "PE layout", "Imported mobile interface and controls"),
    CALAMITY("calamity", "Calamity layout", "Original Calamity interface and controls"),
    FARGO("fargo", "Fargo layout", "Fargo interface and controls"),
    COMPACT("compact", "Compact layout", "Uses the original button artwork with two sticks and sixteen action buttons arranged for mobile play.",
        LocalizedInputs.compactLayoutAuthor);

    val filename = "classic-$source.zip"
    val id = UUID.nameUUIDFromBytes("control-layouts/$filename".toByteArray()).toString()

    fun pack() = ControlLayoutArchive.Pack(
        ControlLayoutArchive.Metadata(title, author, "1.0", description, textureSource = source),
        JSONObject().put("ControlLayout", 1),
    )

    // Compare artwork on a fixed factory layout, even when the active pack has been edited.
    fun preview() = pack().profile.put("textureSource", source)

    companion object {
        val retiredDefaultId = UUID.nameUUIDFromBytes("control-layouts/svg-dual-stick.zip".toByteArray()).toString()
        // Previously seeded archives remain on upgraded devices. Never offer them as imported packs.
        val compactPredecessors = setOf("5455188a-9162-3731-801d-a71107b44bf9", "2308a3fe-4528-3627-b0bf-19eda209d4cc")
        val retiredIds = compactPredecessors + setOf(
            retiredDefaultId, "b24ce372-6985-3df3-b1b4-d99a8d7cbf68",
            "3e8e9047-8e89-330d-bbce-0b57d4f6557b", "e80fc46b-7466-35a5-bfa2-947a4b3ce495",
            "1bd16ab0-b88d-3a75-919f-cb0646ea8329", "72d16386-3da4-35ba-9b44-bfe8725deeb0",
            "567dea0e-aec0-399d-817b-17bb37579e74", "0585494e-3def-3516-a63d-ff40b1c5256d",
        )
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
                active in compactPredecessors -> {
                    settings.backupRetiredLayout(live)
                    settings.applyPack(CompactArtwork.upgrade(live), COMPACT.id, COMPACT.source)
                    return true
                }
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
    private val selectedSource: () -> TerrariaSource?,
    private val savedTextureSource: () -> String?,
    private val hasPeTextures: () -> Boolean,
    private val bundledAssets: (String) -> InputStream? = { null },
) {
    private fun currentTextureSource() = savedTextureSource() ?: "drawn"

    private var bundledReady = false
    private val classic = ClassicLayout.entries.associateBy { it.id }
    private val bundledIds = classic.keys + RAL_PACK_ID

    @Synchronized fun list(settings: MobileControlsSettings): JSONObject {
        prepareBundled(settings)
        // Keep old drafts on disk for migration, but never expose the retired library entry.
        val files = directory.listFiles { file ->
            file.isFile && file.extension == "zip" && file.nameWithoutExtension !in ClassicLayout.retiredIds
        }.orEmpty()
        val packs = JSONArray()
        val active = activeId(settings.snapshot())
        val order = compareBy<File> {
            classic[it.nameWithoutExtension]?.ordinal
                ?: if (it.nameWithoutExtension == RAL_PACK_ID) ClassicLayout.entries.size else Int.MAX_VALUE
        }.thenByDescending { it.lastModified() }
        for (file in files.sortedWith(order)) {
            val metadata = ZipFile(file).use(ControlLayoutArchive::manifest)
            val id = file.nameWithoutExtension
            packs.put(metadata.json().put("id", id).put("createdAt", file.lastModified())
                .put("bundled", id in bundledIds)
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
            .put("textureSource", archived?.textureSource ?: currentTextureSource())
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
        // Switching between built-in themes keeps the current bindings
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
        require(id !in bundledIds) { "Built-in layouts cannot be deleted." }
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
        val pcDraft = draft(settings, ClassicLayout.PC.id)
        ClassicLayout.initializeDefault(
            settings, settings.snapshot(), edition, savedTextureSource(),
            hasLayoutHistory = { File(directory, "edits").listFiles().orEmpty().any { File(it, pcDraft.name).isFile } },
            savedPc = { pcDraft.takeIf(File::isFile)?.let { ControlLayoutArchive.read(it).profile } },
        )
        // Preserve inactive per-instance edits without reinstalling a retired archive.
        fun copyDraft(oldId: String, theme: ClassicLayout, convert: (JSONObject) -> JSONObject) {
            val target = draft(settings, theme.id)
            val old = draft(settings, oldId)
            if (!target.exists() && old.isFile) {
                write(target, theme.pack().copy(profile = convert(ControlLayoutArchive.read(old).profile)))
            }
        }
        copyDraft(ClassicLayout.retiredDefaultId, ClassicLayout.PC, ClassicLayout.Companion::migrateDefault)
        for (id in ClassicLayout.compactPredecessors)
            copyDraft(id, ClassicLayout.COMPACT, CompactArtwork::upgrade)
    }

    private fun seedBundled() {
        if (bundledReady) return
        for (theme in ClassicLayout.entries) {
            val file = File(directory, "${theme.id}.zip")
            if (!file.isFile) write(file, theme.pack())
        }
        val ralFile = File(directory, "$RAL_PACK_ID.zip")
        if (!ralFile.isFile) {
            bundledAssets(RAL_PACK_ASSET)?.use { input ->
                check(directory.isDirectory || directory.mkdirs())
                val temporary = File.createTempFile(".layout-", ".tmp", directory)
                try {
                    temporary.outputStream().use { ControlLayoutArchive.copyBounded(input, it, RalControlLayout.MAX_BYTES) }
                    Files.move(temporary.toPath(), ralFile.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                } finally { temporary.delete() }
            }
        }
        bundledReady = true
    }

    companion object {
        const val RAL_PACK_ASSET = "mobile-controls/ral-default.zip"
        val RAL_PACK_ID: String = UUID.nameUUIDFromBytes("control-layouts/ral-default.zip".toByteArray()).toString()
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
