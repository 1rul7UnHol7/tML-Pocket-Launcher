package app.com.tmlpocket.feature.installation

import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Terraria 1.4.4.9 layout only. No cache: callers must invalidate on changes to either file. */
internal object PlayerDataReader {
    private const val HEADER_SIZE = 24
    private const val MAX_BYTES = 4 * 1024 * 1024
    private const val INVALID = "角色存档已损坏或格式不受支持。"
    private const val CHANGED = "存档已更改，请刷新后再试。"
    private val key = "h3y_gUyZ".toByteArray(Charsets.UTF_16LE)

    fun read(file: File): OfflinePlayer {
        val path = playerPath(file)
        val original = encryptedBytes(path)
        val player = decode(crypt(original, Cipher.DECRYPT_MODE))
        val sidecar = path.resolveSibling(file.nameWithoutExtension + ".tplr")
        if (Files.notExists(sidecar, NOFOLLOW_LINKS)) return player
        val result = try {
            PlayerTagReader.merge(player, sidecar)
        } catch (_: Exception) {
            // An unreadable sidecar must not leave a partially overlaid inventory.
            player.copy(modDataError = true)
        }
        check(original.contentEquals(encryptedBytes(path))) { CHANGED }
        return result
    }

    private fun playerPath(file: File): Path {
        val path = file.absoluteFile.toPath()
        require(file.extension.equals("plr", true) && file.nameWithoutExtension.isNotBlank() &&
            path == path.normalize() && Files.isDirectory(path.parent, NOFOLLOW_LINKS)) { INVALID }
        return path
    }

    private fun encryptedBytes(path: Path): ByteArray {
        val attr = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        require(attr.isRegularFile && attr.size() in 32L..MAX_BYTES.toLong() && attr.size() % 16L == 0L) { INVALID }
        val data = ByteArray(attr.size().toInt())
        DataInputStream(Files.newInputStream(path, NOFOLLOW_LINKS)).use {
            it.readFully(data)
            check(it.read() == -1) { CHANGED }
        }
        return data
    }

    private fun crypt(data: ByteArray, mode: Int): ByteArray = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
        init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(key))
        doFinal(data)
    }

    private fun ByteBuffer.u8() = get().toInt() and 255
    private fun ByteBuffer.flag() = u8().also { require(it in 0..1) { INVALID } } != 0
    private fun ByteBuffer.rgb() = (0xff shl 24) or (u8() shl 16) or (u8() shl 8) or u8()

    private fun ByteBuffer.name(): String {
        // .NET BinaryWriter prefixes the UTF-8 bytes with a 7-bit encoded byte count.
        val first = u8()
        val size = if (first < 128) first else (first and 127) or (u8().also { require(it in 1..8) } shl 7)
        require(size in 1..minOf(remaining(), 1024)) { INVALID }
        val bytes = ByteArray(size)
        get(bytes)
        return Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().also {
            require(it.isNotBlank() && it.none(Char::isISOControl)) { INVALID }
        }
    }

    private fun decode(data: ByteArray): OfflinePlayer {
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        require(b.int == 279) { "仅支持 Terraria 1.4.4.9（279）角色存档。" }
        require(ByteArray(7).also { b.get(it) }.contentEquals("relogic".toByteArray()) && b.u8() == 3) { INVALID }
        b.position(HEADER_SIZE) // Keep revision and file flags opaque.
        val name = b.name()
        val difficulty = b.u8().also { require(it in 0..3) { INVALID } }
        val ticks = b.long.also { require(it >= 0) { INVALID } }
        val hair = b.int.also { require(it in 0..65535) { INVALID } }
        val hairDye = b.u8()
        val hidden = b.u8() or (b.u8() shl 8)
        val hideMisc = b.u8()
        val variant = b.u8()
        val currentHp = b.int
        val hp = b.int
        val currentMp = b.int
        val mp = b.int
        require(hp > 0 && mp >= 0) { INVALID }
        // Extra slot, biome torches x2, artisan bread, shimmer upgrades x6, DD2.
        repeat(11) { b.flag() }
        b.position(b.position() + 12) // tax money, PvE/PvP deaths
        val hairColor = b.rgb()
        val skinColor = b.rgb()
        val eyeColor = b.rgb()
        val shirt = b.rgb()
        val underShirt = b.rgb()
        val pants = b.rgb()
        val shoe = b.rgb()
        val items = ArrayList<OfflineItem>()
        val equipment = ArrayList<OfflineItem>()
        fun equip(bank: Int, slot: Int) {
            val id = b.int
            val prefix = b.u8()
            if (id > 0) equipment.add(OfflineItem(bank, slot, id, 1, prefix))
        }
        fun inventory(bank: Int, count: Int, favorite: Boolean) {
            repeat(count) { slot ->
                val id = b.int
                val stack = b.int
                val prefix = b.u8()
                val fav = favorite && b.flag()
                if (id > 0 && stack > 0) items.add(OfflineItem(bank, slot, id, stack, prefix, favorite = fav))
            }
        }
        repeat(20) { equip(5, it) }
        repeat(10) { equip(6, it) }
        inventory(0, 58, true)
        repeat(5) { equip(7, it); equip(8, it) }
        inventory(1, 40, false)
        inventory(2, 40, false)
        inventory(4, 40, false) // player.bank3 = Defender's Forge
        inventory(3, 40, true)  // player.bank4 = Void Vault; favorites stored per slot
        val voidVaultInfo = b.u8()
        return OfflinePlayer(name, hp, mp, difficulty, ticks / 10_000_000L, items, equipment,
            hair, variant, hairDye, hidden, hairColor, skinColor, eyeColor, shirt, underShirt, pants, shoe,
            currentHp = currentHp, currentMp = currentMp, hideMisc = hideMisc, voidVaultInfo = voidVaultInfo)
    }

    /** Under SaveRepository's write lock. The path, matching .tplr and world maps do not move.
     * Verify both staged copies before a single atomic replacement. No truncate-in-place fallback.
     * The previous ciphertext is retained separately; game-managed .bak and .bak2 stay intact. */
    fun rename(file: File, newName: String, ready: () -> Unit) {
        require(newName.length in 1..20 && newName.isNotBlank() && newName == newName.trim() &&
            newName.none { it.isISOControl() || it in "/\\:<>\"|?*" } && newName != "." && newName != ".." &&
            Charsets.UTF_8.newEncoder().canEncode(newName)) { "角色名称须为 1–20 个字符，不能包含非法字符。" }
        val path = playerPath(file)
        ready()
        val before = encryptedBytes(path)
        val plain = crypt(before, Cipher.DECRYPT_MODE)
        val old = decode(plain)
        if (old.name == newName) return
        val source = ByteBuffer.wrap(plain)
        source.position(HEADER_SIZE)
        source.name()
        val nameBytes = newName.toByteArray(Charsets.UTF_8)
        check(nameBytes.size < 128)
        val rewritten = ByteBuffer.allocate(HEADER_SIZE + 1 + nameBytes.size + source.remaining())
            .put(plain, 0, HEADER_SIZE).put(nameBytes.size.toByte()).put(nameBytes).put(source).array()
        val after = crypt(rewritten, Cipher.ENCRYPT_MODE)
        check(decode(crypt(after, Cipher.DECRYPT_MODE)) == old.copy(name = newName)) { INVALID }
        val dir = path.parent
        val backup = path.resolveSibling(file.name + ".rename.bak")
        fun stage(bytes: ByteArray): Path {
            val tmp = Files.createTempFile(dir, ".rename-", ".tmp")
            try {
                FileChannel.open(tmp, WRITE, NOFOLLOW_LINKS).use { ch ->
                    val data = ByteBuffer.wrap(bytes)
                    while (data.hasRemaining()) check(ch.write(data) > 0)
                    ch.force(true)
                }
                check(encryptedBytes(tmp).contentEquals(bytes)) { "角色文件写入校验失败。" }
                return tmp
            } catch (failure: Throwable) {
                Files.deleteIfExists(tmp)
                throw failure
            }
        }
        val candidate = stage(after)
        try {
            val saved = stage(before)
            try {
                ready()
                check(Files.isDirectory(dir, NOFOLLOW_LINKS) && before.contentEquals(encryptedBytes(path))) { CHANGED }
                check(Files.notExists(backup, NOFOLLOW_LINKS) || Files.isRegularFile(backup, NOFOLLOW_LINKS)) { "改名备份路径无效。" }
                Files.move(saved, backup, ATOMIC_MOVE, REPLACE_EXISTING)
                ready()
                check(Files.isDirectory(dir, NOFOLLOW_LINKS) && before.contentEquals(encryptedBytes(path)) &&
                    after.contentEquals(encryptedBytes(candidate))) { CHANGED }
                Files.move(candidate, path, ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                // A moved temp no longer exists. No post-commit checks or writes to the live save.
                runCatching { Files.deleteIfExists(saved) }
            }
        } finally {
            runCatching { Files.deleteIfExists(candidate) }
        }
    }
}
