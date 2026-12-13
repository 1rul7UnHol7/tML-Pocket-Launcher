package app.com.tmlpocket.feature.installation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest
import org.json.JSONObject

internal data class PlayerCardData(
    val entry: SaveEntry, val name: String, val hp: Int, val mp: Int, val difficulty: Int,
    val seconds: Long, val image: Bitmap?, val partial: Boolean, val readable: Boolean,
    val offline: OfflinePlayer?, val snapshot: JSONObject?, val folder: File,
    val fromGame: Boolean, val hasCatalog: Boolean, val drawnWing: Boolean,
)

internal data class WornItem(val group: String, val label: String, val hidden: Boolean, val wing: Boolean, val item: StorageItem)

internal data class StorageItem(
    val slot: Int, val name: String, val amount: Int, val source: String, val tip: String,
    val icon: Bitmap?, val prefix: String, val id: Int, val favorite: Boolean,
    val defense: Int, val pending: Boolean, val bonus: String = "", val bonusPreview: Boolean = false,
)

internal object PlayerFiles {
    private val parsed = object : LruCache<String, OfflinePlayer>(12) {}
    private fun hash(file: File, max: Long): String {
        require(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() in 1..max)
        val md = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).use { input ->
            val buffer = ByteArray(16384)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n == -1) break
                total += n
                require(total <= max)
                md.update(buffer, 0, n)
            }
        }
        return md.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    }

    fun fingerprint(file: File): Pair<String,String> {
        val companion = File(file.parentFile, file.nameWithoutExtension + ".tplr")
        val primary = hash(file, 16L shl 20)
        return primary to if (Files.exists(companion.toPath(), NOFOLLOW_LINKS)) hash(companion, 64L shl 20) else ""
    }

    fun read(file: File, key: Pair<String,String>): OfflinePlayer {
        val id = "${file.absolutePath}:${key.first}:${key.second}"
        parsed.get(id)?.let { return it }
        val value = PlayerDataReader.read(file)
        check(key == fingerprint(file)) { "存档已更改，请刷新后重试。" }
        parsed.put(id, value)
        return value
    }

    // Warm a small number of saves off the UI thread; each page load still revalidates both files.
    fun warm(data: File) {
        SaveFiles(data).list(SaveKind.PLAYER).take(4).forEach { entry ->
            if (Thread.currentThread().isInterrupted) return
            try { read(entry.file, fingerprint(entry.file)) } catch (_: Exception) { }
        }
    }
}

/** One instance per visible library revision. Never share mod textures or slots across instances. */
internal class PlayerLibrary(context: Context, val data: File, installed: InstalledGame?, private val language: String) {
    private val content = installed?.contentRoot
    private val cache = SavePreviewReader.textureCache(content, context.noBackupFilesDir)
    private val textures = SavePreviewReader.Textures(content, cache)
    private val catalog by lazy { PreviewCatalog.read(data, modsHash) }
    private val gameText by lazy { GameItemText.read(data, modsHash) }
    private val outfit by lazy { PlayerOutfit(data, content, cache, catalog) }
    private val vanilla by lazy { VanillaItemText(context, installed?.tmlRoot, language) }
    private val cacheDir = File(data, ".player-previews")
    private val modsHash by lazy { runCatching { PlayerModStamp.read(data) }.getOrNull() }
    private val bitmaps = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val keys = listOf("heart", "mana", "pig", "safe", "void", "forge")
    private val storage = listOf(87, 346, 4131, 3813)
    private fun validFolder(dir: File): Boolean = Files.isDirectory(cacheDir.toPath(), NOFOLLOW_LINKS) &&
        Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS) && dir.parentFile == cacheDir

    private fun image(folder: File, name: String, max: Int): Bitmap? {
        if (name.length !in 5..180 || !name.endsWith(".png",true) || '/' in name || '\\' in name || !validFolder(folder)) return null
        val f = File(folder,name)
        return try {
            if (!Files.isRegularFile(f.toPath(), NOFOLLOW_LINKS) || f.length() !in 1..4_194_304) return null
            bitmaps.get(f.path)?.let { return it }
            val bytes = ByteArray(f.length().toInt())
            java.io.DataInputStream(Files.newInputStream(f.toPath(), NOFOLLOW_LINKS)).use { it.readFully(bytes) }
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,o)
            require(o.outWidth in 1..max && o.outHeight in 1..max)
            BitmapFactory.decodeByteArray(bytes,0,bytes.size)?.also { bitmaps.put(f.path,it) }
        } catch (_: Exception) { null }
    }

    private fun snapshot(dir: File, key: Pair<String,String>): JSONObject? {
        if (!validFolder(dir)) return null
        val file = File(dir,"snapshot.json")
        return try {
            require(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() in 1..2_097_152)
            val bytes = ByteArray(file.length().toInt())
            java.io.DataInputStream(Files.newInputStream(file.toPath(), NOFOLLOW_LINKS)).use { it.readFully(bytes) }
            val json = JSONObject(bytes.toString(Charsets.UTF_8))
            require(json.optString("plrHash").equals(key.first,true) && json.optString("tplrHash").equals(key.second,true))
            require(json.getString("modsHash") == modsHash)
            require(json.getJSONArray("items").length() <= 320 && json.getString("name").length in 1..128)
            json
        } catch (_: Exception) { null }
    }

    fun load(entry: SaveEntry): PlayerCardData {
        val dir = File(cacheDir,entry.fileName)
        val key = runCatching { PlayerFiles.fingerprint(entry.file) }.getOrNull()
        val snap = key?.let { snapshot(dir,it) }
        val player = runCatching { if (key == null) PlayerDataReader.read(entry.file) else PlayerFiles.read(entry.file,key) }.getOrNull()
        val fallback = if (snap == null && player == null) runCatching { SavePreviewReader.read(entry.file,content,cache) }.getOrNull() else null
        val captured = snap?.takeIf { it.optInt("poseVersion") >= 2 }?.let { image(dir,it.optString("portrait"),1024) }
        val liveWing = captured != null && snap.optInt("visibleWing") > 0
        val pose = if (captured == null || (!liveWing && player != null && OutfitFrames.wingCandidates(player, false).any(outfit::isWing)))
            player?.let { outfit.render(it) } else null
        val appearance = pose?.image?.takeIf { pose.wing != null } ?: captured ?: pose?.image ?: fallback?.icon
        return PlayerCardData(entry, snap?.optString("name") ?: player?.name ?: fallback?.name ?: entry.name,
            snap?.optInt("hp",player?.hp ?: -1) ?: player?.hp ?: -1, snap?.optInt("mp",player?.mp ?: -1) ?: player?.mp ?: -1,
            snap?.optInt("difficulty",player?.difficulty ?: -1) ?: player?.difficulty ?: -1,
            snap?.optLong("playTime",player?.playTime ?: -1) ?: player?.playTime ?: -1, appearance,
            player?.modDataError == true, snap != null || player != null, player, snap, dir,
            captured != null && appearance === captured, catalog != null, liveWing || pose?.wing != null)
    }

    private fun texture(name: String): Bitmap? {
        bitmaps.get(name)?.let { return it }
        val art = textures.load("Images/$name", 512, 2048) ?: return null
        val id = name.removePrefix("Item_").toIntOrNull() ?: 0
        val height = PreviewItemFrame.height(art.width, art.height, catalog?.vanilla(id) ?: PreviewItemFrame.vanilla(id)) {
            IntArray(art.width * art.height).also { art.getPixels(it, 0, art.width, 0, 0, art.width, art.height) }
        }
        val frame = Bitmap.createBitmap(art, 0, 0, art.width, height)
        if (frame !== art) art.recycle()
        return frame.also { bitmaps.put(name,it) }
    }
    fun controls(card: PlayerCardData): List<Bitmap?> = keys.mapIndexed { index, key ->
        val name = if (index < 2) listOf("Heart","Mana")[index] else "Item_${storage[index-2]}"
        texture(name) ?: image(card.folder,card.snapshot?.optJSONObject("icons")?.optString(key).orEmpty(),512)
    }
    fun labels(card: PlayerCardData): List<String> = storage.mapIndexed { i,id ->
        card.snapshot?.optJSONObject("labels")?.optString(keys[i+2]).orEmpty().take(64).ifBlank { vanilla.name(id) }
    }

    fun showWings(card: PlayerCardData): Bitmap? {
        val player = card.offline ?: return null
        return outfit.render(player, includeHiddenWings = true)?.takeIf { it.wing != null }?.image
    }

    fun equipment(card: PlayerCardData): List<WornItem> {
        val player = card.offline
        val worn = player?.equipment.orEmpty().associateBy { it.bank to it.slot }
        val snapshot = card.snapshot?.optJSONArray("items")
        val live = mutableMapOf<Pair<Int,Int>,JSONObject>()
        if (snapshot != null) for (i in 0 until snapshot.length()) {
            val item = snapshot.optJSONObject(i) ?: continue
            val bank = item.optInt("bank", -1)
            val slot = item.optInt("slot", -1)
            if (bank in 5..8 && slot in 0 until OutfitFrames.limit(bank) && item.optInt("stack") > 0)
                live[bank to slot] = item
        }
        // The game's computed bonus belongs to functional armor, never to vanity slots.
        // Offline a localized SetBonus describes a potential effect only, not activation.
        val activeBonus = card.snapshot?.optString("setBonus").orEmpty().trim()
        return (worn.keys + live.keys).sortedWith(compareBy({ it.first }, { it.second })).map { key ->
            val (bank, slot) = key
            val item = worn[key]
            val s = live[key]
            val (group, label) = OutfitFrames.label(bank, slot)
            val hidden = if (player != null && item != null) OutfitFrames.hidden(player, item) else s?.optBoolean("hidden") == true
            val wing = s?.optBoolean("wing") == true || (item != null && outfit.isWing(item))
            val details = describe(card, slot, item, s)
            val armor = bank == 5 && slot in 0..2
            val preview = if (armor && activeBonus.isEmpty() && item != null && item.mod.isNotBlank())
                outfit.bonusText(item, language) else ""
            WornItem(group, label, hidden, wing, if (armor && (activeBonus.isNotEmpty() || preview.isNotEmpty())) {
                val value = PreviewItemText.detail(activeBonus, "", preview, vanilla::common)
                details.copy(bonus = value.text, bonusPreview = activeBonus.isEmpty(), pending = details.pending || value.pending)
            } else details)
        }
    }

    fun contents(card: PlayerCardData, bank: Int): Map<Int,StorageItem> {
        require(bank in 0..4 && card.readable)
        val limit = if (bank == 0) 58 else 40
        val raw = card.offline?.items.orEmpty().filter { it.bank == bank && it.slot in 0 until limit }.associateBy { it.slot }
        val snapshot = card.snapshot?.optJSONArray("items")
        val live = mutableMapOf<Int,JSONObject>()
        if (snapshot != null) for (i in 0 until snapshot.length()) {
            val item = snapshot.optJSONObject(i) ?: continue
            val slot = item.optInt("slot",-1)
            if (item.optInt("bank",-1) == bank && slot in 0 until limit && item.optInt("stack") > 0) live[slot] = item
        }
        return (raw.keys + live.keys).associateWith { slot -> describe(card, slot, raw[slot], live[slot]) }
    }

    private fun describe(card: PlayerCardData, slot: Int, item: OfflineItem?, s: JSONObject?): StorageItem {
            val id = s?.optInt("id") ?: item?.id ?: 0
            val mod = item?.mod.orEmpty().ifEmpty { s?.optString("mod").orEmpty() }.take(128)
            val basic = mod.isBlank() || mod.equals("Terraria",true)
            val cached = item?.let { gameText?.get(it) }
            val liveName = s?.optString("name").orEmpty().ifBlank { cached?.name.orEmpty() }
            val liveTip = s?.optString("tip").orEmpty()
            val chinese = language.substringBefore('-').substringBefore('_').equals("zh", true)
            fun needsText(value: String) = value.isBlank() || (chinese && !PreviewItemText.hasChinese(value))
            val localized = if (!basic && item != null && (needsText(liveName) || needsText(liveTip)))
                outfit.modText(item, language) else null
            val localName = if (basic && needsText(liveName)) vanilla.name(id) else localized?.first.orEmpty()
            val localTip = if (basic && needsText(liveTip)) vanilla.tip(id) else localized?.second.orEmpty()
            val name = PreviewItemText.choose(liveName, localName, chinese)
                .ifBlank { item?.name.orEmpty() }.ifBlank { "#$id" }
            val resolved = PreviewItemText.detail(liveTip, cached?.tip.orEmpty(), localTip, vanilla::common)
            val tip = resolved.text.ifBlank {
                    if (basic && id in 71..74) {
                        val higher = maxOf(72, id)
                        "1 ${vanilla.name(higher)} = 100 ${vanilla.name(higher-1)}"
                    } else ""
                }
            val captured = image(card.folder,s?.optString("icon").orEmpty(),512)
            val icon = captured?.takeUnless { it.height > it.width * 6 } ?:
                (if (basic && id > 0) texture("Item_$id") else item?.let { outfit.modIcon(it) }) ?: captured
            val prefix = item?.prefixName?.ifBlank { null } ?: (s?.optInt("prefix") ?: item?.prefix ?: 0).takeIf { it > 0 }?.let { "#$it" }.orEmpty()
            return StorageItem(slot,name.take(256),s?.optInt("stack") ?: item?.stack ?: 1,if (basic) "" else mod,
                tip.take(4096),icon,prefix,id,item?.favorite == true,
                if (liveTip.isNotBlank() && tip == liveTip) 0 else s?.optInt("defense", cached?.defense ?: 0) ?: cached?.defense ?: 0,
                resolved.pending)
    }
}
