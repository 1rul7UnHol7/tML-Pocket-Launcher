package app.com.tmlpocket.feature.mods

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModRepositoryTest {
    @get:Rule val temp = TemporaryFolder()

    private fun buildTmod(
        target: File,
        name: String = "Example",
        version: String = "1.0",
        loader: String = "2025.12.2",
        withIcon: Boolean = true,
    ): File {
        fun DataOutputStream.text(s: String) { writeByte(s.length); writeBytes(s) }
        fun DataOutputStream.le(n: Int) = writeInt(Integer.reverseBytes(n))
        val pngStub = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val data = ByteArrayOutputStream()
        DataOutputStream(data).use {
            it.text(name)
            it.text(version)
            it.le(if (withIcon) 2 else 1)
            it.text("Info")
            it.le(1)
            it.le(1)
            if (withIcon) {
                it.text("icon.png")
                it.le(pngStub.size)
                it.le(pngStub.size)
            }
            it.writeByte(0)
            if (withIcon) it.write(pngStub)
        }
        val body = data.toByteArray()
        target.parentFile?.mkdirs()
        DataOutputStream(target.outputStream()).use {
            it.writeBytes("TMOD")
            it.text(loader)
            it.write(MessageDigest.getInstance("SHA-1").digest(body))
            it.write(ByteArray(256))
            it.le(body.size)
            it.write(body)
        }
        return target
    }

    @Test fun deleteInvalidatesCachedMetadataIconAndPersistedIndex() {
        val instance = temp.newFolder("instance")
        val indexFile = File(temp.root, "mods-index.json")
        val mods = ModRepository(instance, indexFile = indexFile)
        val staged = buildTmod(temp.newFile("Example.tmod"), name = "Example", version = "1.0")
        mods.importFile(staged)

        assertEquals(1, mods.list().length())
        assertNotNull(mods.findModFile("Example"))
        assertTrue(mods.icons(listOf("Example")).has("Example"))
        assertTrue(JSONObject(indexFile.readText()).getJSONObject("mods").has("Example.tmod"))

        mods.delete("Example")

        assertNull(mods.findModFile("Example"))
        assertFalse(mods.icons(listOf("Example")).has("Example"))
        assertEquals(0, mods.list().length())
        assertFalse(JSONObject(indexFile.readText()).getJSONObject("mods").has("Example.tmod"))
    }

    @Test fun scansImportsOverwritesAndDeletesCaseInsensitiveTmodExtensions() {
        val instance = temp.newFolder("instance-case")
        val modsDir = File(instance, "Mods").apply { mkdirs() }
        val upperFile = buildTmod(File(modsDir, "Example.TMOD"), name = "Example", version = "1.0")
        val mods = ModRepository(instance)

        val listed = mods.list()
        assertEquals(1, listed.length())
        assertEquals("Example", listed.getJSONObject(0).getString("id"))
        assertEquals("1.0", listed.getJSONObject(0).getString("version"))
        assertEquals(upperFile, mods.findModFile("Example"))
        assertTrue(mods.icons(listOf("Example")).has("Example"))

        // Importing a newer version should replace the existing .TMOD file rather than creating a duplicate.
        val update = buildTmod(temp.newFile("Example-update.tmod"), name = "Example", version = "2.0")
        mods.importFile(update)
        assertEquals(1, mods.list().length())
        assertEquals("2.0", mods.list().getJSONObject(0).getString("version"))

        mods.delete("Example")
        assertFalse(upperFile.exists())
        assertEquals(0, mods.list().length())
        assertNull(mods.findModFile("Example"))
    }
}
