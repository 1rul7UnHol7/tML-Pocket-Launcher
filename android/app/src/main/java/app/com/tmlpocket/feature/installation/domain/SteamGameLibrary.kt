package app.com.tmlpocket.feature.installation.domain

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.UUID
import java.util.concurrent.CancellationException
import org.json.JSONObject

/** Read only the embedded client's Linux depots. No path comes from Steam metadata. */
internal class SteamGameLibrary(private val storage: File) {
    private enum class Game(val app: String, val folder: String, val depot: String, val kind: PackageKind) {
        TML(TML_APP, TML_FOLDER, TML_DEPOT, PackageKind.TMODLOADER),
        TERRARIA("105600", "Terraria", "105602", PackageKind.TERRARIA_STEAM),
    }

    private data class Install(val directory: File, val build: String, val bytes: Long)

    private fun locate(game: Game): Install? {
        var apps = storage
        for (part in listOf("steam-online", "Steam", "steamapps")) {
            apps = File(apps, part)
            if (!Files.isDirectory(apps.toPath(), NOFOLLOW_LINKS)) return null
        }
        val common = File(apps, "common")
        val root = File(common, game.folder)
        val downloading = File(apps, "downloading")
        if (!Files.isDirectory(common.toPath(), NOFOLLOW_LINKS) ||
            !Files.isDirectory(root.toPath(), NOFOLLOW_LINKS) ||
            Files.isSymbolicLink(downloading.toPath()) ||
            !Files.notExists(File(downloading, game.app).toPath(), NOFOLLOW_LINKS)) return null
        val acf = File(apps, "appmanifest_" + game.app + ".acf")
        if (!Files.isRegularFile(acf.toPath(), NOFOLLOW_LINKS)) return null
        val length = acf.length()
        if (length !in 1..262144L) return null
        val bytes = ByteArray(length.toInt())
        java.io.DataInputStream(Files.newInputStream(acf.toPath(), NOFOLLOW_LINKS)).use {
            it.readFully(bytes)
            if (it.read() != -1) return null
        }
        val fields = readFields(bytes.toString(Charsets.UTF_8), game.depot) ?: return null
        val build = fields["buildid"] ?: return null
        val size = fields["size"]?.toLongOrNull() ?: return null
        // A paused Workshop transfer can coexist with a fully installed base game (4 + 512).
        if (fields["appid"] != game.app || fields["installdir"] != game.folder ||
            fields["StateFlags"] !in setOf("4", "516") || (build.toLongOrNull() ?: 0) <= 0 ||
            fields["TargetBuildID"] !in listOf(null, "0", build) ||
            fields["manifest"]?.toULongOrNull()?.let { it > 0uL } != true ||
            size !in 1..(4L shl 30) || fields["SizeOnDisk"]?.toLongOrNull() != size) return null
        return Install(root, build, size)
    }

    private fun readFields(text: String, depot: String): Map<String, String>? {
        val fields = mutableMapOf<String, String>()
        val sections = mutableListOf<String>()
        var pending: String? = null
        var ended = false
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (ended || line.length > 4096) return null
            when {
                line == "{" -> {
                    if (sections.size >= 12) return null
                    sections.add(pending ?: return null)
                    pending = null
                }
                pending != null -> return null
                line == "}" -> {
                    if (sections.isEmpty()) return null
                    sections.removeAt(sections.lastIndex)
                    ended = sections.isEmpty()
                }
                else -> {
                    val match = field.matchEntire(line) ?: return null
                    val key = match.groupValues[1]
                    if (match.groups[2] == null) {
                        if (sections.isEmpty() && key != "AppState") return null
                        pending = key
                        continue
                    }
                    if (sections.isEmpty()) return null
                    val wanted = sections.size == 1 && key in required ||
                        sections.size == 3 && sections[1] == "InstalledDepots" &&
                        sections[2] == depot && (key == "manifest" || key == "size")
                    if (wanted && fields.put(key, match.groupValues[2]) != null) return null
                }
            }
        }
        return fields.takeIf { ended }
    }

    private fun validate(
        game: Game, install: Install, cache: PackageStatusCache<PackageLayout>?, cancelled: () -> Boolean,
    ): PackageLayout? {
        val root = install.directory
        fun scan(inputs: PackageStatusCache.Inputs?) =
            validatePackage(game.kind, root, inputs, cancelled) { files ->
                validateDepot(game, install, files, cancelled)
            }
        val layout = cache?.get(root) { scan(it) } ?: scan(null)
        return layout.takeIf { it.root == root && it.content == File(root, "Content") && locate(game) == install }
            ?.copy(fromSteamLibrary = true)
    }

    private fun validateDepot(game: Game, install: Install, files: List<File>, cancelled: () -> Boolean) {
        val root = install.directory
        val runtimeLog = File(root, "dotnet-runtime.log")
        val logs = File(root, "tModLoader-Logs").toPath()
        var bytes = 0L
        for ((index, file) in files.withIndex()) {
            if (index % 128 == 0) checkCancelled(cancelled)
            if (file.isDirectory) continue
            check(file.isFile) { "Invalid Steam file" }
            if (game == Game.TML && (file == runtimeLog || file.toPath().startsWith(logs))) continue
            bytes = Math.addExact(bytes, file.length())
        }
        // The Steam client may generate installscript.vdf in addition to the Linux depot.
        val script = File(root, "installscript.vdf")
        check(bytes == install.bytes || game == Game.TERRARIA && script.isFile && bytes - script.length() == install.bytes) {
            "Incomplete Steam depot"
        }
        if (game == Game.TERRARIA) {
            check(File(root, "Terraria.exe").length() > 0 && File(root, "Content/Images/Item_1.xnb").length() > 0) {
                "Missing Terraria game files"
            }
        }
    }

    fun resolve(kind: PackageKind, record: JSONObject, cache: PackageStatusCache<PackageLayout>?): PackageLayout? {
        val game = Game.entries.firstOrNull { it.kind == kind } ?: return null
        val install = locate(game) ?: return null
        if (record.optString(BUILD) != install.build) return null
        return validate(game, install, cache) { false }?.takeIf { it.version == record.optString("version") }
    }

    private fun hasLocalRelease(catalog: TmlVersionCatalog, inventory: PackageInventory, version: String): Boolean {
        val expected = TmlVersionCatalog.normalizedVersion(version)
        return catalog.records.any { (id, record) ->
            val tag = catalog.downloadedTag(id) ?: return@any false
            TmlVersionCatalog.normalizedVersion(tag) == expected &&
                runCatching { inventory.versionLayout(id, record) }.getOrNull() != null
        }
    }

    /** The caller publishes both records with one atomic write under the installation lock. */
    fun discover(state: JSONObject, inventory: PackageInventory, cancelled: () -> Boolean): Boolean {
        var changed = false
        val catalog = TmlVersionCatalog(state)
        val tml = catalog.records.entries.firstOrNull { it.value.has(BUILD) }
        for (game in Game.entries) {
            checkCancelled(cancelled)
            val old = when (game) {
                Game.TML -> tml?.value
                Game.TERRARIA -> terrariaPackage(state, TerrariaSource.STEAM)?.let { state.getJSONObject(it.name) }
            }
            if (old != null && !old.has(BUILD)) continue
            val record = try {
                val install = locate(game) ?: continue
                if (old?.optString(BUILD) == install.build) continue
                val layout = validate(game, install, null, cancelled) ?: continue
                // A copy made for Steam must not create a second selector entry for the same release.
                if (game == Game.TML && tml == null && hasLocalRelease(catalog, inventory, layout.version)) continue
                JSONObject().put(BUILD, install.build).put("version", layout.version)
                    .put("root", "").put("content", "Content")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // An unreadable or changing depot must not block other installations.
                continue
            }
            when (game) {
                Game.TML -> {
                    val id = tml?.key ?: UUID.randomUUID().toString()
                    catalog.records[id] = record
                    if (catalog.activeId == null) catalog.activeId = id
                    catalog.persist()
                }
                Game.TERRARIA -> {
                    if (!state.has("_terrariaSource") && TerrariaSource.entries.none { terrariaPackage(state, it) != null }) {
                        state.put("_terrariaSource", TerrariaSource.STEAM.id)
                    }
                    state.put(game.kind.name, record.put("source", TerrariaSource.STEAM.id))
                }
            }
            changed = true
        }
        return changed
    }

    companion object {
        const val BUILD = "deckBuild"
        const val TML_APP = "1281930"
        const val TML_FOLDER = "tModLoader"
        const val TML_DEPOT = "1281933"
        private val field = Regex(""""([^"]+)"(?:\s+"(.*)")?""")
        private val required = setOf("appid", "installdir", "StateFlags", "buildid", "SizeOnDisk", "TargetBuildID")
    }
}
