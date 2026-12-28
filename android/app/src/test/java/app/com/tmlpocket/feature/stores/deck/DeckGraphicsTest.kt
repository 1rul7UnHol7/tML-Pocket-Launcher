package app.com.tmlpocket.feature.stores.deck

import java.io.DataInputStream
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeckGraphicsTest {
    @Test fun systemBridgeIsTheOnlyGuestDriver() {
        val env = mutableMapOf("VK_DRIVER_FILES" to "old", "VK_ICD_FILENAMES" to "old")
        DeckGraphics.configure(env)
        assertEquals("/run/ral/vulkan.json", env["VK_ICD_FILENAMES"])
        assertEquals(env["VK_ICD_FILENAMES"], env["VK_DRIVER_FILES"])
        assertEquals("/run/ral/vulkan.sock", env["VKBRIDGE_SOCKET"])
        assertEquals("zink", env["GALLIUM_DRIVER"])
        assertEquals("zink", env["MESA_LOADER_DRIVER_OVERRIDE"])
        assertEquals("true", env["LIBGL_KOPPER_DRI2"])
        val driver = JSONObject(DeckGraphics.manifest).getJSONObject("ICD")
        assertEquals("/ral-code/libvulkan_droidbridge.so", driver.getString("library_path"))
    }

    @Test fun displayNeedsACompleteNumberAndSharedMemory() {
        val args = DeckGraphics.displayArguments(1280, 720)
        assertTrue(args.containsAll(listOf("-shm", "-fullscreen", "1280x720", "-nolisten", "tcp", "-auth")))
        assertEquals(":23", DeckGraphics.readDisplay("23\n"))
        for (input in listOf("2", "", "-1\n", "error\n", "1:2\n")) assertNull(DeckGraphics.readDisplay(input))
    }

    @Test fun oldDownloadsKeepTheLoaderAndUseFreshDisplayCookies() {
        val root = Files.createTempDirectory("deck-graphics").toFile()
        try {
            val library = root.resolve("usr/lib/aarch64-linux-gnu").apply { mkdirs() }
            val driver = library.resolve("libvulkan_freedreno.so").apply { createNewFile() }
            val loader = library.resolve("libvulkan.so.1").apply { createNewFile() }
            val manifest = root.resolve("usr/share/vulkan/icd.d/freedreno_icd.json")
            manifest.parentFile!!.mkdirs()
            manifest.createNewFile()
            val dri = library.resolve("dri").apply { mkdirs() }
            val dril = dri.resolve("libdril_dri.so").apply { createNewFile() }
            repeat(2) { DeckGraphics.prepareDrivers(root) }
            assertEquals(dril.canonicalFile, dri.resolve("swrast_dri.so").canonicalFile)
            assertTrue(loader.isFile)
            assertFalse(driver.exists() || manifest.exists())
            val file = root.resolve("Xauthority")
            fun cookie(): ByteArray {
                DeckGraphics.writeAuthority(file)
                return DataInputStream(file.inputStream()).use {
                    assertEquals(65535, it.readUnsignedShort())
                    assertEquals(0, it.readInt())
                    assertEquals("MIT-MAGIC-COOKIE-1", it.readUTF())
                    assertEquals(16, it.readUnsignedShort())
                    ByteArray(16).apply { it.readFully(this) }
                }
            }
            assertFalse(cookie().contentEquals(cookie()))
        } finally {
            root.deleteRecursively()
        }
    }
}
