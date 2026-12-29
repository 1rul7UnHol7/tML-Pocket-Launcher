package app.com.tmlpocket.feature.stores.deck

import java.io.DataInputStream
import java.nio.file.FileSystemException
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeNoException
import org.junit.Test

class DeckGraphicsTest {
    @Test fun systemBridgeIsTheOnlyGuestDriver() {
        val env = mutableMapOf(
            "VK_DRIVER_FILES" to "old", "VK_ICD_FILENAMES" to "old",
            "GALLIUM_DRIVER" to "zink", "MESA_LOADER_DRIVER_OVERRIDE" to "zink", "LIBGL_KOPPER_DRI2" to "true",
        )
        DeckGraphics.configure(env)
        assertEquals("/run/ral/vulkan.json", env["VK_ICD_FILENAMES"])
        assertEquals(env["VK_ICD_FILENAMES"], env["VK_DRIVER_FILES"])
        assertEquals("/run/ral/vulkan.sock", env["VKBRIDGE_SOCKET"])
        assertNull(env["GALLIUM_DRIVER"])
        assertNull(env["MESA_LOADER_DRIVER_OVERRIDE"])
        assertNull(env["LIBGL_KOPPER_DRI2"])
        val driver = JSONObject(DeckGraphics.manifest).getJSONObject("ICD")
        assertEquals("/ral-code/libvulkan_droidbridge.so", driver.getString("library_path"))
    }

    @Test fun steamAndItsBrowserUseVulkan() {
        val args = DeckGraphics.clientArguments
        assertTrue("-vulkan" in args)
        assertTrue("-cef-force-gpu" in args)
        assertEquals(listOf("-cef-use-angle=vulkan"), args.filter { it.startsWith("-cef-use-angle=") })
        assertFalse("-cef-disable-gpu-compositing" in args)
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
            val loaderEntry = dri.resolve("libdril_dri.so").apply { createNewFile() }
            try {
                Files.createSymbolicLink(dri.resolve("probe").toPath(), loaderEntry.toPath().fileName)
            } catch (error: FileSystemException) {
                assumeNoException(error)
            }
            repeat(2) { DeckGraphics.prepareDrivers(root) }
            assertEquals(loaderEntry.canonicalFile, dri.resolve("swrast_dri.so").canonicalFile)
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

    @Test fun refusesAnUnrelatedGlxAlias() {
        val root = Files.createTempDirectory("deck-dri")
        try {
            val dri = Files.createDirectories(root.resolve("usr/lib/aarch64-linux-gnu/dri"))
            val alias = dri.resolve("swrast_dri.so")
            Files.createFile(dri.resolve("libdril_dri.so"))
            Files.createFile(alias)
            assertThrows(DeckGraphicsFailure::class.java) { DeckGraphics.prepareDrivers(root.toFile()) }
            assertTrue(Files.isRegularFile(alias))
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
