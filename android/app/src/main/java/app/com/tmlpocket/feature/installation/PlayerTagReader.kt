package app.com.tmlpocket.feature.installation

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.GZIPInputStream

/** PlayerIO.SaveData uses a gzip-compressed TagIO stream (big-endian, standard UTF-8).
 * Ignore arbitrary mod payloads rather than interpreting them as player inventory entries. */
internal object PlayerTagReader {
    private val keys = listOf("inventory", "bank", "bank2", "bank4", "bank3", "armor", "dye", "miscEquips", "miscDyes")
    private val capacities = intArrayOf(58, 40, 40, 40, 40, 20, 10, 5, 5)
    private const val MAX_PACKED = 16L * 1024 * 1024
    private const val MAX_UNPACKED = 32 * 1024 * 1024
    private const val MAX_EXTRA = 256
    private val itemKeys = setOf("slot", "mod", "name", "id", "stack", "prefix", "fav", "modPrefixMod", "modPrefixName")

    fun merge(player: OfflinePlayer, file: Path): OfflinePlayer {
        val attr = Files.readAttributes(file, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        require(attr.isRegularFile && attr.size() in 1..MAX_PACKED)
        val root = Files.newInputStream(file, NOFOLLOW_LINKS).use { raw ->
            val input = BufferedInputStream(Bounded(raw, attr.size()))
            input.mark(2)
            val gzip = input.read() == 31 && input.read() == 139
            input.reset()
            val payload = if (gzip) GZIPInputStream(input, 8192) else input
            DataInputStream(BufferedInputStream(Bounded(payload, MAX_UNPACKED.toLong()))).use { stream ->
                Parser(stream).read().also { require(stream.read() == -1) } // consume gzip CRC
            }
        }
        val end = Files.readAttributes(file, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        require(end.isRegularFile && attr.size() == end.size() && attr.lastModifiedTime() == end.lastModifiedTime() && attr.fileKey() == end.fileKey())
        val slots = (player.items + player.equipment).associateByTo(linkedMapOf()) { it.bank to it.slot }
        for ((bank, key) in keys.withIndex()) {
            val seen = mutableSetOf<Int>()
            for (part in root.list(key)) {
                val entry = part as Tag
                val slot = entry.int("slot", -1)
                if (bank == 0 && slot == 58) continue // mouse item, not a persisted backpack slot
                require(slot in 0 until capacities[bank] && seen.add(slot))
                val item = entry.item(bank, slot)
                if (item == null) slots.remove(bank to slot) else slots[bank to slot] = item
            }
        }
        for (part in root.list("modData")) {
            val entry = part as Tag
            if (entry.text("mod") != "ModLoader" || entry.text("name") != "ModAccessorySlotPlayer") continue
            val data = entry.data["data"] as? Tag ?: continue
            val accessories = data.list("items")
            val dyes = data.list("dyes")
            val hidden = data.list("visible")
            val count = accessories.size / 2
            require(count <= MAX_EXTRA && accessories.size == count * 2 && dyes.size <= count && hidden.size <= count)
            repeat(count) { slot ->
                val hide = (hidden.getOrNull(slot) as? Int) == 1
                (accessories[slot] as Tag).item(9, slot)?.let { slots[9 to slot] = it.copy(hidden = hide) }
                (accessories[slot + count] as Tag).item(10, slot)?.let { slots[10 to slot] = it }
                (dyes.getOrNull(slot) as? Tag)?.item(11, slot)?.let { slots[11 to slot] = it }
            }
        }
        val sorted = slots.values.sortedWith(compareBy(OfflineItem::bank, OfflineItem::slot))
        return player.copy(items = sorted.filter { it.bank <= 4 }, equipment = sorted.filter { it.bank >= 5 },
            modHair = root.text("hair"), modHairDye = root.text("hairDye"))
    }

    private class Tag {
        val data = HashMap<String, Any>()
        fun list(key: String): List<*> = data[key] as? List<*> ?: emptyList<Any>()
        fun int(key: String, fallback: Int = 0): Int = data[key] as? Int ?: fallback
        fun text(key: String): String = (data[key] as? String).orEmpty()
        fun item(bank: Int, slot: Int): OfflineItem? {
            var original = this
            // UnloadedItem wraps the saved tag in "data"; the outer stack remains authoritative.
            while (original.text("mod") == "ModLoader" && original.text("name") in listOf("UnloadedItem", "MysteryItem")) {
                original = original.data["data"] as? Tag ?: break
            }
            val mod = original.text("mod").takeUnless { it == "Terraria" }.orEmpty()
            val id = if (mod.isEmpty()) original.int("id") else 0
            val name = original.text("name")
            val stack = int("stack", 1)
            if (stack <= 0 || (mod.isEmpty() && id <= 0)) return null
            require(mod.isEmpty() || (name.isNotBlank() && name.length <= 512 && mod.length <= 256))
            return OfflineItem(bank, slot, id, stack, int("prefix", original.int("prefix")), mod, name,
                int("fav") != 0, text("modPrefixMod").ifEmpty { original.text("modPrefixMod") },
                text("modPrefixName").ifEmpty { original.text("modPrefixName") })
        }
    }

    private enum class Want { ROOT, ITEM, MOD_PLAYER, EXTRA, FIELD, SKIP }
    private class Parser(private val input: DataInputStream) {
        private var nodes = 500_000
        private var kept = 30_000
        private val scratch = ByteArray(8192)
        fun read(): Tag {
            require(input.readUnsignedByte() == 10)
            string(false)
            return value(10, Want.ROOT, 0) as Tag
        }

        private fun skip(length: Int) {
            require(length in 0..MAX_UNPACKED)
            var n = length
            while (n > 0) {
                val count = minOf(scratch.size, n)
                input.readFully(scratch, 0, count)
                n -= count
            }
        }
        private fun string(keep: Boolean): String {
            val n = input.readShort().toInt()
            require(n >= 0)
            if (!keep || n > 2048) { skip(n); return "" }
            input.readFully(scratch, 0, n)
            return Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(scratch, 0, n)).toString()
        }
        private fun child(parent: Want, name: String, tag: Tag?): Want = when (parent) {
            Want.ROOT -> when (name) {
                in keys -> Want.ITEM
                "modData" -> Want.MOD_PLAYER
                "hair", "hairDye" -> Want.FIELD
                else -> Want.SKIP
            }
            Want.MOD_PLAYER -> when (name) {
                "mod", "name" -> Want.FIELD
                "data" -> if (tag?.text("name").orEmpty() in listOf("", "ModAccessorySlotPlayer")) Want.EXTRA else Want.SKIP
                else -> Want.SKIP
            }
            Want.EXTRA -> when (name) {
                "items", "dyes" -> Want.ITEM
                "visible" -> Want.FIELD
                else -> Want.SKIP
            }
            Want.ITEM -> when {
                name in itemKeys -> Want.FIELD
                name == "data" && tag?.text("name") in listOf("UnloadedItem", "MysteryItem", "") -> Want.ITEM
                else -> Want.SKIP
            }
            else -> Want.SKIP
        }
        private fun value(type: Int, want: Want, depth: Int): Any? {
            require(depth <= 48 && --nodes >= 0)
            val keep = want != Want.SKIP
            if (keep) require(--kept >= 0)
            when (type) {
                1 -> return input.readUnsignedByte()
                2 -> return input.readShort().toInt()
                3 -> return input.readInt()
                4, 6 -> skip(8)
                5 -> skip(4)
                7 -> skip(input.readInt())
                8 -> return string(keep)
                9 -> {
                    val element = input.readUnsignedByte()
                    val size = input.readInt()
                    require(size in 0..nodes && (element in 1..11 || element == 0 && size == 0))
                    if (!keep && element in 1..6) {
                        nodes -= size
                        skip(size * intArrayOf(0, 1, 2, 4, 8, 4, 8)[element])
                        return null
                    }
                    if (keep) require(size <= 4096)
                    val list = if (keep) ArrayList<Any>(size) else null
                    repeat(size) {
                        val v = value(element, want, depth + 1)
                        if (list != null) list.add(requireNotNull(v))
                    }
                    return list
                }
                10 -> {
                    val tag = if (keep) Tag() else null
                    while (true) {
                        val next = input.readUnsignedByte()
                        if (next == 0) return tag
                        val name = string(keep)
                        val selection = child(want, name, tag)
                        val v = value(next, selection, depth + 1)
                        if (selection != Want.SKIP && v != null) tag?.data?.put(name, v)
                    }
                }
                11 -> skip(input.readInt().also { require(it in 0..MAX_UNPACKED / 4) } * 4)
                else -> error("无效的 TagIO 类型。")
            }
            return null
        }
    }

    private class Bounded(input: InputStream, private var left: Long) : FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it != -1) require(--left >= 0) }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, minOf(len.toLong(), left + 1).toInt())
            if (n > 0) { left -= n; require(left >= 0) }
            return n
        }
    }
}
