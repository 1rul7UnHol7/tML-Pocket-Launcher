// Adapted from Deck Pocket (LGPL-3.0). See THIRD_PARTY_NOTICES.md.
package app.com.tmlpocket.feature.stores.deck

import android.content.Context
import android.system.Os
import java.io.File

internal object NativeGuest {
    private const val hook = "usr/lib/libddnatv-hook.so"

    // Called under GamescopeRuntime's cross-process installation lock.
    fun install(context: Context, root: File) {
        for ((asset, path) in listOf("libddnatv-hook.so" to hook,
            "libdeck_sysv.so" to "usr/lib/libdeck_sysv.so",
            "steam-lsof" to "usr/local/lib/deck-pocket/steam-lsof")) {
            val bytes = context.assets.open("steam/$asset").use { it.readBytes() }
            val target = File(root, path)
            if (target.isFile && target.length() == bytes.size.toLong() && target.readBytes().contentEquals(bytes)) continue
            target.parentFile!!.mkdirs()
            val stage = File.createTempFile(".native-", ".tmp", target.parentFile)
            try {
                stage.writeBytes(bytes)
                Os.chmod(stage.path, 493)
                Os.rename(stage.path, target.path)
            } finally {
                stage.delete()
            }
        }
        for (name in listOf("ld-linux-aarch64.so.1", "libc.so.6"))
            ElfSeccompPatch.patchFile(File(root, "usr/lib/aarch64-linux-gnu/$name"))
    }

    fun process(context: Context, root: File, program: File, args: List<String>,
                binds: List<String>, cwd: File, session: Boolean = false): ProcessBuilder {
        val exec = File(context.applicationInfo.nativeLibraryDir, "libddexec.so")
        val loader = File(context.applicationInfo.nativeLibraryDir, "libdeck_glibc_loader.so")
        val libraries = listOf("usr/lib/aarch64-linux-gnu", "usr/lib", "usr/local/lib",
            "usr/lib/aarch64-linux-gnu/pulseaudio").joinToString(":") { File(root, it).path }
        val cmd = mutableListOf<String>()
        if (session) cmd += "/system/bin/setsid"
        cmd += listOf(loader.path, "--library-path", libraries,
            "--preload", File(root, hook).path, "--argv0", program.name, program.path)
        cmd += args
        return ProcessBuilder(cmd).directory(cwd).apply {
            environment().apply {
                remove("LD_LIBRARY_PATH")
                remove("LD_PRELOAD")
                put("DDNATV_EXEC", exec.path)
                put("DECK_GLIBC_LOADER", loader.path)
                put("DDNATV_ROOT", root.path)
                put("DDNATV_REAL_EXE", program.path)
                put("DDNATV_PRELOAD", "/usr/lib/libdeck_sysv.so")
                put("DDNATV_USER", "app")
                put("DDNATV_BINDS", binds.joinToString("|"))
            }
        }
    }
}
