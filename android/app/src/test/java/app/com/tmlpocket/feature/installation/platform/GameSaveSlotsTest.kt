package app.com.tmlpocket.feature.installation.platform

import app.com.tmlpocket.core.localization.localeFixture
import app.com.tmlpocket.feature.installation.domain.SaveBackupRepository
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Test

class GameSaveSlotsTest {
    @Test
    fun migratesSlotsAndRestoresArchivesTransactionally() {
        val root = Files.createTempDirectory("game-save-slots-test-").toRealPath().toFile()
        try {
            val data = File(root, "userdata")
            val slotsRoot = File(root, "slots")
            val legacy = SaveBackupRepository(data, File(root, "legacy")) { check(Files.isDirectory(it)) }
            fun slots() = GameSaveSlots(SaveBackupRepository(data, slotsRoot) { check(Files.isDirectory(it)) })
            fun entries(): Map<String, JSONObject> {
                val array = slots().list().getJSONArray("slots")
                return (0 until array.length()).map { array.getJSONObject(it) }.associateBy { it.getString("slot") }
            }
            fun id(slot: String) = entries().getValue(slot).getString("id")
            fun zipCount() = slotsRoot.walkTopDown().count { it.isFile && it.extension == "zip" }
            fun fails(action: () -> Unit) = check(runCatching(action).isFailure)

            check(entries().isEmpty())
            slots().saveAutomatic("exit")
            check(entries().isEmpty())
            val player = File(data, "Players/nested/Player.tplr")
            val world = File(data, "Worlds/World.twld")
            player.parentFile!!.mkdirs()
            world.parentFile!!.mkdirs()
            player.writeText("player A")
            world.writeText("world A")
            val legacyId = legacy.create().getString("id")
            // An upgraded installation can restore both old automatic slots, even if automatic
            // backups were enabled in its v1 index. Manual operations must preserve those slots.
            val oldRoot = File(data, ".game-save-slots").also { check(it.mkdir()) }
            val oldSlots = org.json.JSONArray()
            for ((slot, reason) in listOf("auto1" to "enter", "auto2" to "exit", "manual1" to "manual")) {
                val id = UUID.randomUUID().toString()
                legacy.archive(legacyId).copyTo(File(oldRoot, "slot-$id.zip"))
                oldSlots.put(JSONObject().put("id", id).put("created", 1L).put("slot", slot).put("reason", reason))
            }
            File(oldRoot, "slots.json").writeText(JSONObject().put("version", 1).put("enabled", true)
                .put("nextAuto", "auto2").put("slots", oldSlots).toString())
            check(entries().keys == setOf("auto1", "auto2", "manual1"))
            check(slotsRoot.listFiles()!!.filter { it.isDirectory }.map { it.name }.toSet() ==
                setOf("auto1", "auto2", "manual1", "manual2"))
            val migratedManual = id("manual1")
            slots().delete("manual1", migratedManual)
            check("manual1" !in entries() && File(oldRoot, "slot-$migratedManual.zip").isFile)
            // DEL is a real filename on Windows too. A colon would open an NTFS stream.
            val bad = File(data, "Players/invalid\u007fname")
            slots().create("manual1", "")
            val manual = id("manual1")
            bad.writeText("invalid")
            fails { slots().create("manual1", manual) }
            check(zipCount() == 3 && id("manual1") == manual)
            check(bad.delete())
            val start = CountDownLatch(1)
            val pool = Executors.newFixedThreadPool(2)
            try {
                val tasks = (1..2).map {
                    pool.submit(Callable {
                        start.await()
                        runCatching { slots().create("manual1", manual) }.isSuccess
                    })
                }
                start.countDown()
                check(tasks.count { it.get() } == 1)
            } finally {
                pool.shutdownNow()
            }
            fails { slots().delete("manual1", manual) }
            fails { slots().restore("manual1", manual) }
            slots().create("manual2", "")
            check(entries().size == 4 && zipCount() == 4)
            check(legacy.archive(legacyId).isFile && legacy.list().length() == 1)

            val payload = "external player data".toByteArray()
            val validZip = ByteArrayOutputStream().also { buffer ->
                ZipOutputStream(buffer).use { zip ->
                    zip.putNextEntry(ZipEntry("Players/imported.tplr").apply {
                        method = ZipEntry.STORED
                        size = payload.size.toLong()
                        compressedSize = size
                        crc = CRC32().apply { update(payload) }.value
                    })
                    zip.write(payload)
                    zip.closeEntry()
                }
            }.toByteArray()
            val oldManual = id("manual2")
            slots().importArchive("manual2", oldManual, validZip.inputStream())
            val imported = id("manual2")
            check(imported != oldManual && entries().getValue("manual2").getString("reason") == "import")
            val autoOne = id("auto1")
            val autoTwo = id("auto2")
            for ((slot, expected) in listOf("manual2" to oldManual, "auto1" to autoOne)) {
                val untouched = validZip.inputStream()
                fails { slots().importArchive(slot, expected, untouched) }
                check(untouched.available() == validZip.size)
            }
            // Change just the STORED payload, keeping the ZIP directory and its declared CRC intact.
            val payloadOffset = (0..validZip.size - payload.size).first { start ->
                payload.indices.all { validZip[start + it] == payload[it] }
            }
            val brokenZip = validZip.clone().also { it[payloadOffset] = (it[payloadOffset] + 1).toByte() }
            fails { slots().importArchive("manual2", imported, brokenZip.inputStream()) }
            check(id("manual2") == imported && zipCount() == 4 && slotsRoot.listFiles()!!.none { it.extension == "tmp" })
            slots().restore("manual2", imported)
            check(File(data, "Players/imported.tplr").readBytes().contentEquals(payload))
            check(!player.exists() && !world.exists())
            check(id("auto1") == autoOne && id("auto2") == autoTwo)
            slots().restore("auto2", autoTwo)

            // Simulate death after ZIP publication but before the atomic index switch.
            val orphan = File(slotsRoot, "manual1/slot-${UUID.randomUUID()}.zip")
            val storedId = id("manual1")
            val stored = File(slotsRoot, "manual1/slot-$storedId.zip")
            stored.copyTo(orphan)
            File(slotsRoot, "slots.json.tmp").writeText("partial")
            check(id("manual1") == storedId && zipCount() == 4 && !orphan.exists())

            player.writeText("live player")
            world.writeText("live world")
            stored.writeText("broken archive")
            fails { slots().restore("manual1", storedId) }
            check(player.readText() == "live player" && world.readText() == "live world")
            check(id("manual1") == storedId && zipCount() == 4)
            check(!File(data, ".save-backup-restore").exists())
            // Old cursor, failed attempt and deletion all preserve the next-successful slot.
            fails { slots().saveAutomatic("enter") }
            slots().saveAutomatic("exit")
            check(id("auto2") != autoTwo && id("auto1") == autoOne)
            slots().delete("auto2", id("auto2"))
            bad.writeText("invalid")
            fails { slots().saveAutomatic("exit") }
            check(bad.delete())
            slots().saveAutomatic("exit")
            check(id("auto1") != autoOne && "auto2" !in entries())
            slots().saveAutomatic("exit")
            check(entries().keys == setOf("auto1", "auto2", "manual1", "manual2"))

            val outside = File(data, "Mods/existing").apply { parentFile!!.mkdirs(); writeText("safe") }
            val exported = ByteArrayOutputStream().also { legacy.exportCurrent(it) }.toByteArray()
            val names = java.util.zip.ZipInputStream(exported.inputStream()).use { zip ->
                generateSequence { zip.nextEntry?.name }.toList()
            }
            check("Players/nested/Player.tplr" in names && "Worlds/World.twld" in names)
            check(names.all { it.startsWith("Players/") || it.startsWith("Worlds/") })
            fun packed(vararg entries: Pair<String, String>) = ByteArrayOutputStream().also { buf ->
                ZipOutputStream(buf).use { zip ->
                    for ((path, text) in entries) {
                        zip.putNextEntry(ZipEntry(path)); zip.write(text.toByteArray()); zip.closeEntry()
                    }
                }
            }.toByteArray()
            val wrapped = packed("Game data/slot/Players/nested/Player.tplr" to "updated", "Game data/slot/Players/new.map" to "new",
                "Game data/slot/Mods/existing" to "unsafe", "Game data/slot/Mods/x/Players/leak.plr" to "ignore",
                "__MACOSX/Players/resource" to "ignore", "README" to "not a save")
            check(legacy.importCurrent(wrapped.inputStream()) == 2)
            check(player.readText() == "updated" && File(data, "Players/new.map").readText() == "new")
            check(world.readText() == "live world" && outside.readText() == "safe" && !File(data, "README").exists())
            for (invalid in listOf(packed("Mods/file" to "no saves"), brokenZip,
                packed("A/Players/item" to "1", "B/Players/item" to "2"),
                packed("Players/bad:name" to "bad"), packed("Players/../escaped" to "bad"), packed("Players/NESTED/file" to "bad"),
                packed("Worlds/World.twld/nested" to "file/folder collision"))) {
                fails { legacy.importCurrent(invalid.inputStream()) }
                check(player.readText() == "updated" && world.readText() == "live world" && outside.readText() == "safe")
            }
            // Cancel immediately after the first live tree was renamed. Both old trees must return.
            val cancelled = runCatching { legacy.importCurrent(exported.inputStream()) {
                File(data, ".save-backup-restore/previous/Players").isDirectory
            } }.exceptionOrNull()
            check(cancelled is java.util.concurrent.CancellationException)
            check(player.readText() == "updated" && world.readText() == "live world" && File(data, "Players/new.map").exists())
            check(!File(data, ".save-backup-restore").exists())
            checkFileSelection(File(root, "selection"), wrapped, validZip, brokenZip)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun checkFileSelection(root: File, wrapped: ByteArray, validZip: ByteArray, brokenZip: ByteArray) {
        val data = File(root, "live")
        val repository = SaveBackupRepository(data, File(root, "private")) { check(Files.isDirectory(it)) }
        fun text(base: File, path: String, value: String) = File(base, path).apply {
            parentFile!!.mkdirs()
            writeText(value)
        }
        val old = text(data, "Players/nested/Player.tplr", "old player")
        val retained = text(data, "Worlds/keep.wld", "retained")
        val inputs = File(root, "inputs").apply { mkdirs() }
        val unnamed = File(inputs, localeFixture("backupName")).apply { writeBytes(wrapped) }
        val another = File(inputs, "arbitrary.ZIP").apply { writeBytes(validZip) }
        val player = text(inputs, "one/Players/maps/x.map", "map")
        val world = text(inputs, "two/Worlds/world.twld", "world")
        val folder = text(inputs, "three/Players/from-folder.plr", "folder")
        val ignored = text(inputs, "three/Mods/Players/excluded.plr", "excluded")
        val loose = text(inputs, "notes.txt", "notes")
        val trees = listOf(File(inputs, "one/Players"), File(inputs, "two/Worlds"), File(inputs, "three"))
        check(repository.importSelection(listOf(unnamed, another, loose) + trees) == 6)
        check(old.readText() == "updated" && retained.readText() == "retained")
        check(File(data, "Players/maps/x.map").readText() == player.readText())
        check(File(data, "Worlds/world.twld").readText() == world.readText())
        check(File(data, "Players/from-folder.plr").readText() == folder.readText())
        check(File(data, "Players/imported.tplr").readText() == "external player data")
        check(!File(data, "Players/excluded.plr").exists() && !File(data, "Mods").exists() && !File(data, "notes.txt").exists())
        check(unnamed.readBytes().contentEquals(wrapped) && another.readBytes().contentEquals(validZip) && ignored.isFile)

        val initial = text(data, "Players/nested/Player.tplr", "live before failed batch")
        val damaged = File(inputs, "bad.zip").apply { writeBytes(brokenZip) }
        val collision = text(inputs, "four/Players/new.map", "different")
        val alias = text(inputs, "five/Players/New.map", "alias")
        val typeConflict = text(inputs, "six/Players/new.map/nested", "conflict")
        val unsafe = text(inputs, "seven/Players/bad\u007fname", "invalid")
        fun rejected(vararg files: File) {
            check(runCatching { repository.importSelection(files.toList()) }.isFailure)
            check(initial.readText() == "live before failed batch" && retained.readText() == "retained")
            check(!File(data, ".save-backup-restore").exists())
        }
        rejected(unnamed, damaged)
        rejected(unnamed, unnamed)
        rejected(unnamed, collision.parentFile!!)
        rejected(unnamed, alias.parentFile!!)
        rejected(unnamed, typeConflict.parentFile!!.parentFile!!)
        rejected(unnamed, unsafe.parentFile!!)
        val oversize = File(inputs, "eight/Worlds/huge.wld")
        check(oversize.parentFile!!.mkdirs())
        java.nio.channels.FileChannel.open(
            oversize.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW,
            java.nio.file.StandardOpenOption.SPARSE, java.nio.file.StandardOpenOption.WRITE,
        ).use { it.write(java.nio.ByteBuffer.wrap(byteArrayOf(0)), 16L * 1024 * 1024 * 1024) }
        rejected(unnamed, oversize.parentFile!!)
        rejected(loose)
        check(another.readBytes().contentEquals(validZip) && damaged.readBytes().contentEquals(brokenZip))
        check(collision.readText() == "different" && loose.readText() == "notes")

        val interrupted = runCatching { repository.importSelection(listOf(unnamed, another)) {
            File(data, ".save-backup-restore/previous/Players").isDirectory
        } }.exceptionOrNull()
        check(interrupted is java.util.concurrent.CancellationException)
        check(initial.readText() == "live before failed batch" && retained.readText() == "retained")
        check(!File(data, ".save-backup-restore").exists())

        val output = File(root, "exports").apply { mkdirs() }
        val existing = text(output, "keep.zip", "original bytes")
        val first = repository.exportToDirectory(output)
        val firstBytes = first.readBytes()
        initial.writeText("second snapshot")
        val second = repository.exportToDirectory(output)
        check(first != second && first.readBytes().contentEquals(firstBytes) && existing.readText() == "original bytes")
        val restored = File(root, "restored")
        check(SaveBackupRepository(restored, File(root, "other-private")) { check(Files.isDirectory(it)) }.importSelection(listOf(second)) == 7)
        check(File(restored, "Players/nested/Player.tplr").readText() == "second snapshot")
        check(runCatching { repository.exportToDirectory(File(data, "Players/nested")) }.isFailure)
        check(runCatching { repository.exportToDirectory(output) { output.listFiles()!!.any { it.extension == "tmp" } } }
            .exceptionOrNull() is java.util.concurrent.CancellationException)
        check(output.listFiles()!!.toSet() == setOf(first, second, existing))
    }
}
