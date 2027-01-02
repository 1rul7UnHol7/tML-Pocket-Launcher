package app.com.tmlpocket.feature.stores.deck

import java.io.Closeable
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

internal class DeckGraphicsFailure(cause: Throwable? = null) : IOException("Steam graphics unavailable", cause)
internal class DeckProcesses(val display: ProcessBuilder, val steam: ProcessBuilder)

/** The Linux Vulkan loader connects to the Android driver through a session-owned server. */
internal class DeckGraphics(private val libraries: String, private val runtime: File, cache: File) : Closeable {
    private val socket = File(runtime, "vulkan.sock")
    private val displayNumber = File(runtime, "display-number")
    private val authority = File(runtime, "Xauthority")
    private val pipelines = File(cache, "deck-vulkan")
    private var server: Process? = null
    private var display: Process? = null
    val running get() = display?.isAlive == true && server?.isAlive == true

    fun start(processes: DeckProcesses) {
        try {
            if (socket.path.toByteArray().size >= 108) throw DeckGraphicsFailure()
            Files.deleteIfExists(socket.toPath())
            Files.deleteIfExists(displayNumber.toPath())
            File(runtime, "vulkan.json").writeText(manifest)
            writeAuthority(authority)
            if (!pipelines.mkdirs() && !pipelines.isDirectory) throw DeckGraphicsFailure()
            val bridge = ProcessBuilder(File(libraries, "libvkbridge_server.so").path,
                "--socket", socket.path, "--vulkan", "libvulkan.so", "--cache-dir", pipelines.path)
            bridge.environment()["VKBRIDGE_MODE"] = "safe"
            server = bridge.redirectErrorStream(true).redirectOutput(File(runtime, "vulkan.log")).start()
            awaitReady { socket.exists() }
            display = processes.display.redirectError(File(runtime, "xwayland.log"))
                .redirectOutput(displayNumber).start()
            awaitReady { readDisplay(displayNumber.readText()) != null }
            processes.steam.environment()["DISPLAY"] = readDisplay(displayNumber.readText())
                ?: throw DeckGraphicsFailure()
        } catch (error: IOException) {
            if (error is DeckGraphicsFailure) throw error
            throw DeckGraphicsFailure(error)
        }
    }

    private fun awaitReady(ready: () -> Boolean) {
        repeat(600) {
            if (server?.isAlive == false || display?.isAlive == false) throw DeckGraphicsFailure()
            if (ready()) return
            Thread.sleep(50)
        }
        throw DeckGraphicsFailure()
    }

    fun stopDisplay() {
        terminate(display)
        display = null
    }

    override fun close() {
        stopDisplay()
        terminate(server)
        server = null
        for (file in listOf(socket, authority, displayNumber)) file.delete()
    }

    private fun terminate(child: Process?) {
        if (child == null || !child.isAlive) return
        child.destroy()
        try {
            if (!child.waitFor(1, TimeUnit.SECONDS)) child.destroyForcibly()
        } catch (_: InterruptedException) {
            child.destroyForcibly()
            Thread.currentThread().interrupt()
        }
    }

    companion object {
        const val manifest = """{"file_format_version":"1.0.0","ICD":{"library_path":"/ral-code/libvulkan_droidbridge.so","api_version":"1.4.341"}}"""

        fun configure(env: MutableMap<String, String>) {
            env["VK_DRIVER_FILES"] = "/run/ral/vulkan.json"
            env["VK_ICD_FILENAMES"] = "/run/ral/vulkan.json"
            env["VKBRIDGE_SOCKET"] = "/run/ral/vulkan.sock"
            env["VKBRIDGE_MODE"] = "safe"
            env.remove("MESA_LOADER_DRIVER_OVERRIDE")
            env.remove("GALLIUM_DRIVER")
            env.remove("LIBGL_KOPPER_DRI2")
            env["XAUTHORITY"] = "/run/ral/Xauthority"
        }

        // The Linux client submits Vulkan work through the Android bridge.
        val clientArguments = listOf(
            "-vulkan", "-cef-force-gpu", "-cef-ozone-platform=x11", "-cef-use-gl=angle",
            "-cef-use-angle=vulkan", "-cef-disable-software-rasterizer",
        )

        // Steam probes GLX at startup. Xwayland sends completed frames to Wayland via wl_shm.
        fun displayArguments(width: Int, height: Int) = listOf(
            "-displayfd", "1", "-nolisten", "tcp", "-auth", "/run/ral/Xauthority", "-noreset",
            "-shm", "-fullscreen", "-geometry", "${width}x$height",
        )

        fun readDisplay(text: String): String? =
            text.substringBefore('\n', "").takeIf { it.matches(Regex("[0-9]{1,5}")) }?.let { ":$it" }

        // FamilyWild and an empty display match the number allocated by -displayfd.
        fun writeAuthority(file: File) {
            val cookie = ByteArray(16).also { SecureRandom().nextBytes(it) }
            DataOutputStream(file.outputStream()).use {
                it.writeShort(65535)
                it.writeShort(0)
                it.writeShort(0)
                it.writeUTF("MIT-MAGIC-COOKIE-1")
                it.writeShort(cookie.size)
                it.write(cookie)
            }
        }

        // Older verified downloads include the standalone ICD. Remove it under the install lock.
        fun prepareDrivers(root: File) {
            for (name in listOf("usr/share/vulkan/icd.d/freedreno_icd.json",
                "usr/lib/aarch64-linux-gnu/libvulkan_freedreno.so")) {
                val file = File(root, name)
                check(file.parentFile!!.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()))
                Files.deleteIfExists(file.toPath())
            }
            // Xwayland needs this DRI entry to advertise GLX on shm displays. Steam exits
            // before launching its Vulkan WebHelper if the GLX probe cannot find it.
            val dri = File(root, "usr/lib/aarch64-linux-gnu/dri")
            check(dri.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()))
            val loader = File(dri, "libdril_dri.so")
            if (!loader.isFile) throw DeckGraphicsFailure()
            val alias = File(dri, "swrast_dri.so")
            if (!Files.exists(alias.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                Files.createSymbolicLink(alias.toPath(), File(loader.name).toPath())
            }
            if (alias.canonicalFile != loader.canonicalFile) throw DeckGraphicsFailure()
        }
    }
}
