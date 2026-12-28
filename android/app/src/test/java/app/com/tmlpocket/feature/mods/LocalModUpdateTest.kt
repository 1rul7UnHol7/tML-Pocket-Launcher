package app.com.tmlpocket.feature.mods

import app.com.tmlpocket.feature.launcher.ui.modUpdateTarget
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalModUpdateTest {
    @get:Rule val temp = TemporaryFolder()
    private val instance by lazy { temp.newFolder("instance") }
    private val sources by lazy { temp.newFolder("sources") }
    private val mods by lazy { ModRepository(instance, workshopSources = sources) }
    private val installer by lazy {
        WorkshopContentInstaller(instance, { mods }) { _, _, _, _ -> error("Unexpected world import") }
    }
    private val installed get() = File(instance, "Mods/Example.tmod")

    // A minimal valid TMOD, including the Info entry and the hash verified by the real installer.
    private fun file(version: String, name: String = "Example", loader: String = "2025.12.2"): File {
        fun DataOutputStream.text(s: String) { writeByte(s.length); writeBytes(s) }
        fun DataOutputStream.le(n: Int) = writeInt(Integer.reverseBytes(n))
        val data = ByteArrayOutputStream()
        DataOutputStream(data).use {
            it.text(name)
            it.text(version)
            it.le(1)
            it.text("Info")
            it.le(1)
            it.le(1)
            it.writeByte(0)
        }
        val body = data.toByteArray()
        return temp.newFile().also { out ->
            DataOutputStream(out.outputStream()).use {
                it.writeBytes("TMOD")
                it.text(loader)
                it.write(MessageDigest.getInstance("SHA-1").digest(body))
                it.write(ByteArray(256))
                it.le(body.size)
                it.write(body)
            }
        }
    }

    private fun row() = mods.list().getJSONObject(0)
    private fun checkResult(local: JSONObject, version: String = "2.0"): JSONObject {
        val result = JSONObject().put("status", "checked").put("update", true)
            .put("id", "123456789").put("version", version).put("bound", local.has("workshopId"))
        if (!local.has("workshopId")) result.put("localRevision", JSONObject()
            .put("version", local.getString("version")).put("size", local.getLong("size"))
            .put("changed", local.getLong("changed")))
        return result
    }

    private fun target(version: String = "2.0"): JSONObject {
        val local = row()
        return requireNotNull(modUpdateTarget(local, checkResult(local, version), "Example"))
    }

    private fun applyUpdate(request: JSONObject, payload: File) = installer.install(
        request.getInt("appId"), request.getString("id"), "Example", payload, "2026.6.0",
        request.getString("expectedMod"), request.getString("expectedVersion"),
        localRevision = request.optJSONObject("localRevision"),
    )

    @Test fun disablingDeletingAndReinstallingKeepModSettings() {
        mods.importFile(file("1.0"))
        mods.setEnabled(setOf("Example"), true)
        val config = instance.resolve("ModConfigs/Example_Client.json")
        config.parentFile!!.mkdirs()
        val settings = """{"volume":0.25}"""
        config.writeText(settings)
        mods.setEnabled(setOf("Example"), false)
        assertFalse(row().getBoolean("enabled"))
        assertEquals(settings, config.readText())
        mods.delete("Example")
        assertFalse(installed.exists())
        assertEquals(settings, config.readText())
        mods.importFile(file("2.0"))
        mods.setEnabled(setOf("Example"), true)
        assertTrue(row().getBoolean("enabled"))
        assertEquals(settings, config.readText())
    }

    @Test fun firstUpdateAdoptsWorkshopSourceAndKeepsEnabledState() {
        mods.importFile(file("1.0"))
        mods.setEnabled(setOf("Example"), true)
        val first = JSONObject(target().toString()) // download queue round trip
        assertTrue(first.has("localRevision"))
        val archive = temp.newFile()
        ZipOutputStream(archive.outputStream()).use { zip ->
            for (version in listOf("1.0", "2.0")) {
                zip.putNextEntry(ZipEntry("$version/Example.tmod"))
                zip.write(file(version).readBytes())
                zip.closeEntry()
            }
        }
        assertEquals("Example", applyUpdate(first, archive))
        assertEquals("2.0", row().getString("version"))
        assertEquals("123456789", row().getString("workshopId"))
        assertTrue(row().getBoolean("enabled"))
        val second = target("2.1")
        assertFalse(second.has("localRevision"))
        assertThrows(IllegalArgumentException::class.java) { applyUpdate(first, file("2.0")) }
        assertThrows(IllegalArgumentException::class.java) { applyUpdate(JSONObject(second.toString()).put("id", "999"), file("2.1")) }
        applyUpdate(second, file("2.1"))
        assertEquals("2.1", row().getString("version"))
        assertTrue(row().getBoolean("enabled"))
    }

    @Test fun onlyUniqueCompatibleMatchesCanOfferAnUpdate() {
        mods.importFile(file("1.0"))
        val local = row()
        for (status in listOf("failed", "incompatible", "unmatched")) {
            assertNull(modUpdateTarget(local, checkResult(local).put("status", status), "Example"))
        }
        for ((field, value) in listOf("id" to "0", "update" to false, "bound" to true)) {
            assertNull(modUpdateTarget(local, checkResult(local).put(field, value), "Example"))
        }
        assertNull(modUpdateTarget(local, checkResult(local).also { it.remove("localRevision") }, "Example"))
        val match = checkResult(local)
        assertNull(modUpdateTarget(JSONObject(local.toString()).put("builtin", true), match, "Example"))
        assertNull(modUpdateTarget(JSONObject(local.toString()).put("changed", 0), match, "Example"))
        assertNull(modUpdateTarget(JSONObject(local.toString()).put("size", 0), match, "Example"))
        assertNull(modUpdateTarget(local.put("version", "2.0"), match, "Example"))
    }

    @Test fun changedDuplicateOrMissingFilesCannotBeReplaced() {
        mods.importFile(file("1.0"))
        val request = target()
        val duplicate = installed.copyTo(File(instance, "Mods/extra.tmod"))
        assertThrows(IllegalArgumentException::class.java) { applyUpdate(request, file("2.0")) }
        assertTrue(duplicate.delete())
        assertTrue(installed.setLastModified(installed.lastModified() - 10000))
        assertThrows(IllegalArgumentException::class.java) { applyUpdate(request, file("2.0")) }
        assertEquals("1.0", row().getString("version"))
        assertTrue(installed.delete())
        assertThrows(IllegalArgumentException::class.java) { applyUpdate(request, file("2.0")) }
        assertFalse(installed.exists())
    }

    @Test fun wrongPackagesAndOrdinaryDownloadsLeaveTheLocalFileAlone() {
        mods.importFile(file("1.9"))
        val request = target()
        val original = installed.readBytes()
        for (payload in listOf(file("2.0", "Other"), file("2.1"), file("2.0", loader = "2027.1"))) {
            assertThrows(IllegalArgumentException::class.java) { applyUpdate(request, payload) }
        }
        assertThrows(IllegalArgumentException::class.java) { applyUpdate(target("1.8"), file("1.8")) }
        assertThrows(IllegalArgumentException::class.java) { installer.install(1281930, "123456789", "Example", file("2.0")) }
        assertArrayEquals(original, installed.readBytes())
        assertFalse(row().has("workshopId"))
        applyUpdate(target("1.10"), file("1.10"))
        assertEquals("1.10", row().getString("version"))
        assertFalse(row().getBoolean("enabled"))
    }
}
