package app.com.tmlpocket.feature.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.content.ContextCompat
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.installation.conversion.LauncherSpriteSource
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.DocumentsContract
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Android transport only. tML owns the data model and Rust renders the library. */
internal class RustSaveState(
    private val context: Context,
    private val scope: CoroutineScope,
    private val upload: (Long, Int, Int, ByteArray) -> Unit,
) {
    private val serial = Mutex()
    private var revision = 0L
    var target by mutableStateOf<Pair<String, String>?>(null)
        private set
    var entries by mutableStateOf<List<JSONObject>>(emptyList())
        private set
    var favoritesUnavailable by mutableStateOf(false)
        private set
    var selected by mutableStateOf("")
    var art by mutableStateOf(List(13) { 0L })
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
        private set
    var detail by mutableStateOf<JSONObject?>(null)
        private set
    var group by mutableStateOf(0)
    var draft by mutableStateOf("")
    var containerNames by mutableStateOf<List<String>>(emptyList())
        private set
    private var mapFolder: File? = null

    fun visit(page: String, ui: LauncherUi) {
        val instance = ui.state.libraryString("activeInstance")
        val next = if (page in setOf("players", "worlds") && instance.isNotBlank()) instance to page else null
        if (target == next && (next == null || ((loading || detail != null) && !ui.state.optBoolean("gameRunning")))) return
        if (next != target) selected = ""
        target = next
        revision++
        entries = emptyList()
        favoritesUnavailable = false
        loading = false
        error = ""
        closeDetails()
        if (next == null) return
        if (ui.state.optBoolean("gameRunning")) error = ui.t("Close the game and server before managing saves.")
        else run(ui, "list")
    }

    fun closeDetails() {
        detail = null
        if (loading) {
            revision++
            loading = false
        }
        mapFolder?.deleteRecursively()
        mapFolder = null
        draft = ""
        error = ""
    }

    fun importMenu(chooseSource: Boolean = false) {
        if (loading) return
        group = if (chooseSource) -4 else -3
        detail = params("file" to "@import")
    }

    fun show(ui: LauncherUi, entry: JSONObject, bank: Int) {
        if (loading) return
        selected = entry.getString("file")
        group = bank
        if (bank < 0) {
            draft = entry.getString("name")
            detail = entry
        } else run(ui, "details", entry)
    }

    fun run(ui: LauncherUi, action: String, entry: JSONObject? = null, name: String = "", uris: List<Uri> = emptyList(), tree: Uri? = null) {
        val key = target ?: return
        if (loading || key != (ui.state.libraryString("activeInstance") to ui.page)) return
        closeDetails()
        val current = ++revision
        val args = params("action" to action, "instance" to key.first, "player" to (key.second == "players"))
        val identity = entry?.let { params("file" to it.getString("file"), "stamp" to it.getString("stamp")) }
        if (entry != null) args.put("entry", identity)
        if (action == "rename") args.put("name", name)
        if (action == "delete") {
            if (entry == null || entry.optBoolean("favorite")) return
            args.put("entries", JSONArray().put(identity))
        }
        loading = true
        if (action == "details") detail = entry
        scope.launch {
            var stage: File? = null
            var artStage: File? = null
            try {
                serial.withLock {
                    if (current != revision) return@withLock
                    if (action == "import") {
                        val folder = Files.createTempDirectory(context.cacheDir.toPath(), "save-import-").toFile()
                        stage = folder
                        withContext(Dispatchers.IO) { stageDocuments(folder, uris, tree) }
                        if (current != revision) return@withLock
                        args.put("stage", folder.absolutePath)
                    }
                    if (action == "details" && key.second == "worlds") {
                        stage = Files.createTempDirectory(context.cacheDir.toPath(), "save-map-").toFile()
                        args.put("stage", stage!!.absolutePath)
                    }
                    if (key.second == "players") {
                        val folder = Files.createTempDirectory(context.cacheDir.toPath(), "save-art-").toFile()
                        artStage = folder
                        args.put("artStage", folder.absolutePath).put("bank", if (action == "details") group else -1)
                    }
                    val response = ui.request("saves.manage", args) as JSONObject
                    if (revision != current) return@withLock
                    prepareArtwork(response, current)
                    if (revision != current) return@withLock
                    if (action == "details") {
                        if (stage != null) {
                            mapFolder = stage
                            response.put("mapPath", File(stage, "map.rgba").absolutePath)
                            stage = null
                        }
                        detail = response.put("file", entry!!.getString("file"))
                    } else {
                        entries = response.getJSONArray("entries").objects()
                        favoritesUnavailable = response.optBoolean("favoritesUnavailable")
                        containerNames = response.optJSONArray("containers").libraryStrings()
                        if (action == "import") ui.notify(ui.t("Saves imported."))
                        if (action == "rename" || action == "delete") {
                            ui.notify(ui.t(if (action == "rename") "Renamed" else "Saves deleted") + " · 1")
                        }
                        if (entries.none { it.optString("file") == selected }) selected = ""
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (current == revision) error = ui.t(when {
                    action != "details" -> e.localizedMessage ?: "Couldn’t read the current instance."
                    key.second == "worlds" -> "Couldn’t read the map. Check the save file."
                    else -> "Couldn’t read items"
                })
            } finally {
                if (current == revision) loading = false
                withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                    stage?.deleteRecursively()
                    artStage?.deleteRecursively()
                }
            }
        }
    }

    private suspend fun prepareArtwork(response: JSONObject, current: Long) {
        if (response.has("spawnX")) return
        val root = response.libraryString("artRoot").takeIf { it.isNotBlank() }?.let(::File)
        val textures = withContext(Dispatchers.IO) {
            LauncherSpriteSource.Textures(root, LauncherSpriteSource.textureCache(root, context.noBackupFilesDir))
        }
        val ids = mutableMapOf<String, Long>()
        suspend fun uploadBitmap(id: Long, decode: () -> Bitmap?): Long {
            if (current != revision) return 0L
            // Keep bitmap ownership on the worker, including cancellation during conversion.
            val pixels = withContext(Dispatchers.IO) {
                val bitmap = decode() ?: return@withContext null
                try {
                    Triple(bitmap.width, bitmap.height, RustUiBridge.bitmapToStraightRgba(bitmap, false))
                } finally { bitmap.recycle() }
            } ?: return 0L
            if (current != revision) return 0L
            upload(id, pixels.first, pixels.second, pixels.third)
            return id
        }
        suspend fun image(path: String): Long {
            if (path.isBlank() || current != revision) return 0L
            ids[path]?.let { return it }
            val id = 0x5350000000000000L or (RustLibraryState.thumbHash("save:cached:$path") and 0x0000ffffffffffffL)
            return uploadBitmap(id) {
                if (path.endsWith(".rawimg", true)) return@uploadBitmap textures.rawImage(File(path))
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, options)
                if (options.outWidth in 1..1024 && options.outHeight in 1..2048) BitmapFactory.decodeFile(path) else null
            }.also { if (it != 0L) ids[path] = it }
        }
        suspend fun sprite(path: String): Long {
            ids[path]?.let { return it }
            if (current != revision || ids.size >= 140) return 0L
            val id = 0x5350000000000000L or (RustLibraryState.thumbHash("save:$root:$path") and 0x0000ffffffffffffL)
            return uploadBitmap(id) {
                // The bridge only decodes source textures. Rust selects standing frames and layers.
                val layer = path.startsWith("Player_") || path.startsWith("Armor") || path.startsWith("Female_Body_")
                val rows = when {
                    path.startsWith("Wings_") || path.startsWith("Item_") -> 2048
                    layer -> 224
                    else -> 192
                }
                textures.load("Images/$path", 512, rows, path.startsWith("UI/Icon"))
            }.also { ids[path] = it }
        }
        if (response.has("entries")) {
            val icons = listOf(R.drawable.player_island, R.drawable.player_bag, R.drawable.player_star_off,
                R.drawable.player_star_on, R.drawable.player_rename, R.drawable.player_delete, R.drawable.world_map).map { res ->
                uploadBitmap(RustLibraryState.thumbHash("save:res:$res")) {
                    val drawable = ContextCompat.getDrawable(context, res)!!.mutate()
                    val bitmap = Bitmap.createBitmap(if (res == R.drawable.player_island) 156 else 64,
                        if (res == R.drawable.player_island) 34 else 64, Bitmap.Config.ARGB_8888)
                    drawable.setBounds(0, 0, bitmap.width, bitmap.height)
                    drawable.draw(Canvas(bitmap))
                    bitmap
                }
            }
            val shared = icons + listOf("Heart", "Mana", "Item_87", "Item_346", "Item_4131", "Item_3813").map { sprite(it) }
            if (current != revision) return
            art = shared
        }
        val rows = response.optJSONArray("entries").objects()
        for ((index, entry) in rows.withIndex()) {
            if (current != revision) return
            // Show the first screen while the remaining artwork loads. Never publish a row
            // that is still being mutated, or replace an existing list during a refresh.
            if (index == 8 && entries.isEmpty()) entries = rows.take(index)
            if (entry.optBoolean("unreadable")) continue
            if (entry.has("icon")) entry.put("sprite", sprite(entry.getString("icon")))
            else {
                entry.put("sprite", image(entry.libraryString("portrait")))
                for (key in listOf("wings", "trialWings")) {
                    val slot = entry.optInt(key)
                    val modded = image(entry.libraryString(key + "Image"))
                    if (modded != 0L) entry.put(key + "Sprite", modded)
                    else if (slot > 0) entry.put(key + "Sprite", sprite("Wings_$slot"))
                }
                val variant = entry.optInt("variant")
                for (layer in 0..13) {
                    val id = sprite("Player_${variant}_$layer")
                    entry.put("layer$layer", if (id == 0L && variant != 0) sprite("Player_0_$layer") else id)
                }
                entry.put("layer14", sprite("Player_Hair_${entry.optInt("hair") + 1}"))
                for ((index, name) in listOf("head", "body", "legs").withIndex()) {
                    val slot = entry.optInt(name)
                    val modded = image(entry.libraryString(name.replaceFirstChar { it.uppercaseChar() } + "Image"))
                    if (modded != 0L) entry.put("layer${15 + index}", modded)
                    else if (slot > 0) {
                        val path = listOf("Armor_Head_", "Armor/Armor_", "Armor_Legs_")[index]
                        val id = sprite(path + slot)
                        val fallback = if (id == 0L && index == 1 && entry.optBoolean("female")) sprite("Female_Body_$slot") else id
                        entry.put("layer${15 + index}", if (fallback == 0L && index == 1) sprite("Armor_Body_$slot") else fallback)
                    }
                }
                val overlays = listOf("Back", "Shoes", "Arms", "Waist", "Neck", "Face", "Shield", "Front")
                for ((index, layer) in overlays.withIndex()) {
                    val id = image(entry.libraryString(layer + "Image"))
                    if (id != 0L) entry.put("layer${18 + index}", id)
                }
                if (!entry.has("ArmsImage") && !entry.has("BodyImage") && entry.optInt("body") > 0) {
                    entry.put("layer20", sprite("Armor_Arm_${entry.optInt("body")}"))
                }
            }
        }
        val groups = response.optJSONArray("groups") ?: return
        for (i in if (group == 1) listOf(1, 2, 3, 4, 9, 10, 11) else listOf(group)) {
            for (item in groups.optJSONArray(i).objects()) {
                if (current != revision) return
                val cached = image(item.libraryString("image"))
                item.put("sprite", if (cached != 0L || !item.has("id")) cached else sprite("Item_${item.getInt("id")}"))
            }
        }
    }

    private fun stageDocuments(folder: File, uris: List<Uri>, tree: Uri?) {
        require(uris.size in 1..100 || tree != null)
        val resolver = context.contentResolver
        var remaining = 512L shl 20
        var count = 0
        fun child(parent: File, name: String): File {
            require(++count <= 5000 && name.isNotBlank() && !name.startsWith('.') && '/' !in name && '\\' !in name)
            return File(parent, name)
        }
        fun copy(uri: Uri, file: File) {
            require(file.createNewFile()) { "A file with the same name is already selected." }
            resolver.openInputStream(uri)!!.use { input ->
                file.outputStream().use { output ->
                    val bytes = ByteArray(65536)
                    while (true) {
                        val count = input.read(bytes)
                        if (count == -1) break
                        remaining -= count
                        require(remaining >= 0) { "Saves exceed 512 MB in total." }
                        output.write(bytes, 0, count)
                    }
                }
            }
        }
        for (uri in uris) {
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: error("Cannot read filename.")
            copy(uri, child(folder, name))
        }
        if (tree == null) return
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        fun visit(id: String, parent: File, depth: Int) {
            require(depth <= 10)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
            checkNotNull(resolver.query(children, columns, null, null, null)).use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1) ?: continue
                    if (name.startsWith('.')) continue
                    val file = child(parent, name)
                    val next = cursor.getString(0)
                    if (cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        require(file.mkdir())
                        visit(next, file, depth + 1)
                    } else copy(DocumentsContract.buildDocumentUriUsingTree(tree, next), file)
                }
            }
        }
        val root = File(folder, "selection")
        require(root.mkdir())
        visit(DocumentsContract.getTreeDocumentId(tree), root, 0)
    }
}
