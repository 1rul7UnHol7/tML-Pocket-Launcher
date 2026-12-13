package app.com.tmlpocket.feature.installation

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlayerDataReaderTest {
    @get:Rule val tmp = TemporaryFolder()
    private val file get() = File(tmp.root, "Hero.plr")
    private val tags get() = File(tmp.root, "Hero.tplr")
    private val backup get() = File(tmp.root, "Hero.plr.rename.bak")
    private fun crypt(data: ByteArray, mode: Int = Cipher.ENCRYPT_MODE): ByteArray {
        val key = "h3y_gUyZ".toByteArray(Charsets.UTF_16LE)
        return Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(key)); doFinal(data)
        }
    }
    private fun save(name: String = "小明", equipped: Int = 493, version: Int = 279) {
        val bytes = name.toByteArray()
        val data = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(version); put("relogic".toByteArray()); put(3); putInt(91); putLong(1)
            if (bytes.size >= 128) put((bytes.size or 128).toByte())
            put((if (bytes.size >= 128) bytes.size ushr 7 else bytes.size).toByte()); put(bytes)
            put(2); putLong(1_302_620_123_456L); putInt(22); put(6); put(8); put(2); put(3); put(7)
            putInt(432); putInt(600); putInt(121); putInt(320)
            repeat(11) { put((it % 2).toByte()) }
            putInt(12000); putInt(6); putInt(8)
            repeat(21) { put((it + 1).toByte()) }
            assertEquals(102 + bytes.size + (if (bytes.size >= 128) 2 else 1), position())
            repeat(20) { putInt(if (it == 5) equipped else 0); put(8) }
            repeat(10) { putInt(if (it == 2) 1007 else 0); put(0) }
            repeat(58) {
                putInt(when (it) { 0 -> 1; 50 -> 73; 57 -> 40; else -> 0 })
                putInt(when (it) { 0 -> 1; 50 -> 127; 57 -> 9999; else -> 0 })
                put(3); put(if (it == 0) 1.toByte() else 0.toByte())
            }
            repeat(5) { putInt(800 + it); put(0); putInt(900 + it); put(0) }
            for (bank in 1..4) repeat(40) { slot ->
                putInt(if (slot == 39) bank * 100 else 0); putInt(if (slot == 39) 17 else 0); put(4)
                if (bank == 4) put(if (slot == 39) 1.toByte() else 0.toByte())
            }
            put(5) // voidVaultInfo immediately follows the last favorited bit.
            put(ByteArray(1200) { (it * 31).toByte() }) // opaque suffix must survive a rename
        }
        file.writeBytes(crypt(data.array().copyOf(data.position())))
    }

    @Test fun layoutIncludesVoidFavoritesAndInterleavedMiscPairs() {
        save()
        val p = PlayerDataReader.read(file)
        assertEquals("小明", p.name); assertEquals(130262L, p.playTime)
        assertEquals(listOf(600, 320, 432, 121, 2), listOf(p.hp, p.mp, p.currentHp, p.currentMp, p.difficulty))
        assertEquals(listOf(22, 6, 520, 3, 7), listOf(p.hair, p.hairDye, p.hidden, p.hideMisc, p.variant))
        assertEquals(0xff010203.toInt(), p.hairColor); assertEquals(0xff131415.toInt(), p.shoeColor)
        assertEquals(listOf(0, 50, 57), p.items.filter { it.bank == 0 }.map { it.slot })
        assertTrue(p.items.first().favorite); assertEquals(9999, p.items.single { it.slot == 57 }.stack)
        assertEquals(listOf(100, 200, 400, 300), (1..4).map { n -> p.items.single { it.bank == n && it.slot == 39 }.id })
        assertTrue(p.items.single { it.bank == 3 }.favorite); assertEquals(5, p.voidVaultInfo)
        assertEquals(493, p.equipment.single { it.bank == 5 }.id)
        assertEquals(1007, p.equipment.single { it.bank == 6 }.id)
        assertEquals(804, p.equipment.single { it.bank == 7 && it.slot == 4 }.id)
        assertEquals(904, p.equipment.single { it.bank == 8 && it.slot == 4 }.id)
        save(equipped = 772)
        assertEquals(772, PlayerDataReader.read(file).equipment.single { it.bank == 5 }.id)
    }

    private fun DataOutputStream.text(s: String) { val a = s.toByteArray(); writeShort(a.size); write(a) }
    private fun DataOutputStream.key(type: Int, name: String) { writeByte(type); text(name) }
    private fun DataOutputStream.str(k: String, v: String) { key(8, k); text(v) }
    private fun DataOutputStream.list(k: String, n: Int = 1) { key(9, k); writeByte(10); writeInt(n) }
    private fun DataOutputStream.item(slot: Int, mod: String, name: String, count: Int = 1) {
        if (slot >= 0) { key(2, "slot"); writeShort(slot) }
        str("mod", mod); str("name", name)
        if (count > 1) { key(3, "stack"); writeInt(count) }
        key(1, "fav"); writeByte(1); str("modPrefixMod", "ExampleMod"); str("modPrefixName", "ExamplePrefix")
        writeByte(0)
    }
    private fun sidecar(block: DataOutputStream.() -> Unit) {
        val output = ByteArrayOutputStream()
        DataOutputStream(GZIPOutputStream(output)).use { it.key(10, ""); it.block(); it.writeByte(0) }
        tags.writeBytes(output.toByteArray())
    }
    @Test fun mergesOnlyMatchingModSlotsAndRefreshesCompanionIndependently() {
        save()
        sidecar {
            list("inventory"); item(0, "ExampleMod", "MagicApple", 145)
            list("bank"); item(3, "ExampleMod", "Pig")
            list("bank2"); item(4, "ExampleMod", "Safe")
            list("bank3"); item(39, "ExampleMod", "Forge")
            list("bank4"); item(39, "ExampleMod", "Void")
            list("armor"); item(5, "ExampleMod", "ModdedWings")
            list("dye"); item(4, "ExampleMod", "Dye")
            list("miscEquips"); key(2, "slot"); writeShort(2); str("mod", "Terraria"); key(3, "id"); writeInt(912); writeByte(0)
            str("hair", "ExampleMod/Style"); str("hairDye", "ExampleMod/Color")
            key(10, "loadouts"); list("armor"); item(5, "Wrong", "Ignored"); writeByte(0)
            key(11, "numbers"); writeInt(2); writeInt(1); writeInt(2)
            list("modData"); str("mod", "ModLoader"); str("name", "ModAccessorySlotPlayer"); key(10, "data")
            list("items", 2); item(-1, "ExampleMod", "Wing"); item(-1, "ExampleMod", "Vanity")
            list("dyes"); item(-1, "ExampleMod", "Red")
            key(9, "visible"); writeByte(1); writeInt(1); writeByte(1); writeByte(0); writeByte(0)
        }
        val p = PlayerDataReader.read(file)
        assertFalse(p.modDataError)
        val first = p.items.single { it.bank == 0 && it.slot == 0 }
        assertEquals("MagicApple", first.name); assertEquals(145, first.stack); assertTrue(first.favorite)
        assertEquals("ExamplePrefix", first.prefixName); assertEquals("ExampleMod/Style", p.modHair)
        assertEquals(listOf("Pig", "Safe", "Void", "Forge"), (1..4).map { b -> p.items.single { it.bank == b && it.mod.isNotEmpty() }.name })
        assertEquals("ModdedWings", p.equipment.single { it.bank == 5 }.name)
        assertTrue(p.equipment.single { it.bank == 9 }.hidden)
        assertEquals("Vanity", p.equipment.single { it.bank == 10 }.name)
        assertEquals("Red", p.equipment.single { it.bank == 11 }.name)
        assertEquals(912, p.equipment.single { it.bank == 7 && it.slot == 2 }.id)
        sidecar { list("bank4"); item(2, "ExampleMod", "MagicApple", 5) }
        val changed = PlayerDataReader.read(file)
        assertEquals(1, changed.items.single { it.slot == 0 && it.bank == 0 }.id)
        assertEquals(5, changed.items.single { it.slot == 2 && it.bank == 3 }.stack)
    }

    @Test fun importsWithSameFilenameDoNotShareEquipmentOrModSlots() {
        save("Hero", 493)
        sidecar { list("bank4"); item(2, "DemoMod", "Orb", 22) }
        val otherFolder = tmp.newFolder("OtherInstance")
        val other = file.copyTo(File(otherFolder, file.name))
        tags.copyTo(File(otherFolder, tags.name))
        save("Hero", 492)
        sidecar { list("bank2"); item(3, "DemoMod", "Gem", 7) }
        for ((path, wings, bank) in listOf(Triple(file,492,2),Triple(other,493,3),Triple(file,492,2))) {
            val p = PlayerDataReader.read(path)
            assertEquals(wings, p.equipment.single { it.bank == 5 }.id)
            val stack = p.items.single { it.mod == "DemoMod" }
            assertEquals(bank,stack.bank)
            assertEquals(if(bank==2) 7 else 22,stack.stack)
        }
    }

    @Test fun ignoresMalformedOrTruncatedSidecarAsAUnit() {
        save()
        val base = PlayerDataReader.read(file).copy(modDataError = true)
        sidecar { list("inventory"); item(0, "A", "Example"); list("bank", Int.MAX_VALUE) }
        assertEquals(base, PlayerDataReader.read(file))
        sidecar { list("inventory"); item(59, "A", "OutOfBounds") }
        assertEquals(base, PlayerDataReader.read(file))
        sidecar { list("inventory"); item(3, "A", "Example") }
        tags.writeBytes(tags.readBytes().dropLast(5).toByteArray())
        assertEquals(base, PlayerDataReader.read(file))
        sidecar { repeat(65) { key(10, "nested") }; repeat(65) { writeByte(0) } }
        assertEquals(base, PlayerDataReader.read(file))
    }

    @Test fun renamePreservesEveryOtherByteAndNeverOverwritesGameBackup() {
        val oldName = "翼".repeat(44)
        save(oldName)
        val vanillaBackup = File(tmp.root, "Hero.plr.bak").apply { writeText("original game backup") }
        sidecar { list("inventory"); item(6, "Example", "Apple", 99) }
        val companion = tags.readBytes()
        val original = file.readBytes()
        val prev = PlayerDataReader.read(file)
        val newName = "墨 ✨"
        PlayerDataReader.rename(file, newName) {}
        assertEquals(prev.copy(name = newName), PlayerDataReader.read(file))
        assertArrayEquals(original, backup.readBytes()); assertArrayEquals(companion, tags.readBytes())
        assertEquals("original game backup", vanillaBackup.readText())
        val old = crypt(original, Cipher.DECRYPT_MODE); val fresh = crypt(file.readBytes(), Cipher.DECRYPT_MODE)
        assertArrayEquals(old.copyOf(24), fresh.copyOf(24))
        assertArrayEquals(old.copyOfRange(26 + oldName.toByteArray().size, old.size), fresh.copyOfRange(25 + newName.toByteArray().size, fresh.size))
    }

    @Test fun abortedRenameRejectsBadNamesChangedFilesLinksUnsupportedVersionsAndTruncation() {
        save()
        val original = file.readBytes()
        fun fails(name: String = "ok", ready: () -> Unit = {}) = assertTrue(runCatching { PlayerDataReader.rename(file, name, ready) }.isFailure)
        for (s in listOf("", " ", "\u0000", "..", "../abc", "\ud800", "a".repeat(21))) fails(s)
        var n = 0
        fails { check(++n != 3) }
        assertArrayEquals(original, file.readBytes()); assertTrue(tmp.root.list()!!.none { it.endsWith(".tmp") })
        n = 0
        fails { if (++n == 2) save("Other") }
        assertEquals("Other", PlayerDataReader.read(file).name)
        save(version = 280); fails()
        file.writeBytes(crypt(ByteArray(40))); fails()
        file.writeBytes(original)
        val target = tmp.newFile("target").apply { writeBytes(original) }
        Files.delete(file.toPath()); Files.createSymbolicLink(file.toPath(), target.toPath()); fails()
        assertArrayEquals(original, target.readBytes())
    }
}
