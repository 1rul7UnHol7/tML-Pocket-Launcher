// Adapted from Deck Pocket (LGPL-3.0). See THIRD_PARTY_NOTICES.md.
package app.com.tmlpocket.feature.stores.deck

import android.content.Context
import java.io.File

internal class DeckGuest(private val context: Context) {

    fun prepare(
        root: File, runtime: File, client: File, width: Int, height: Int, channel: String,
        lookup: SteamPeerLookup, sessionPid: File,
    ): DeckProcesses {
        val data = File(context.noBackupFilesDir, "steam-home").apply { mkdirs() }
        // Fontconfig scans XDG's user font directory. Reuse Android's installed
        // fonts so Chromium can fall back to CJK glyphs inside the guest.
        val fonts = File(data, ".local/share/fonts").apply { mkdirs() }
        val systemFonts = File(fonts, "deck-pocket-android")
        if (!java.nio.file.Files.exists(systemFonts.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
            android.system.Os.symlink("/system/fonts", systemFonts.path)
        for (alias in listOf(File(data, "Steam"), File(root, "home/user/Steam"))) {
            val path = alias.toPath()
            if (java.nio.file.Files.isSymbolicLink(path)) continue
            if (java.nio.file.Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                try {
                    java.nio.file.Files.delete(path) // Earlier versions created an empty mount point.
                } catch (_: java.nio.file.DirectoryNotEmptyException) {
                    continue
                }
            }
            if (!java.nio.file.Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                alias.parentFile!!.mkdirs()
                android.system.Os.symlink(client.absolutePath, alias.path)
            }
        }
        val steamConfig = File(data, ".steam").apply { mkdirs() }
        // Use guest-relative targets: Steam is mapped separately under /home/user.
        for ((name, target) in mapOf(
            "root" to "../Steam", "steam" to "../Steam",
            "bin32" to "../Steam/steamrt32",
            "bin64" to "../Steam/steamrtarm64", "binarm64" to "../Steam/steamrtarm64",
            "sdk32" to "../Steam/linux32", "sdk64" to "../Steam/linux64",
            "sdkarm64" to "../Steam/linuxarm64"
        )) {
            val alias = File(steamConfig, name).toPath()
            if (!java.nio.file.Files.exists(alias, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                android.system.Os.symlink(target, alias.toString())
            }
        }
        val code = File(context.applicationInfo.nativeLibraryDir)
        val shm = File(context.cacheDir, "steam-shm").apply { mkdirs() }
        val binds = mutableListOf<String>()
        val args = mutableListOf<String>()
        fun bind(source: File, target: String) { binds += "${source.path}:$target" }
        for (path in listOf("/proc", "/sys", "/dev", "/system", "/apex", "/vendor", "/linkerconfig")) {
            if (File(path).exists()) bind(File(path), path)
        }
        val uid = android.os.Process.myUid()
        for ((name, account) in listOf("passwd" to "user:x:$uid:$uid:Deck Pocket:/home/user:/bin/bash", "group" to "user:x:$uid:")) {
            val entries = File(root, "etc/$name").readLines().filterNot {
                val fields = it.split(':')
                fields.firstOrNull() == "user" || fields.getOrNull(2) == uid.toString()
            }
            val file = File(runtime, name)
            file.writeText((entries + account).joinToString("\n", postfix = "\n"))
            bind(file, "/etc/$name")
        }
        // LinuxRuntime in DroidDeck supplies an empty PCI inventory when libpci cannot enumerate it.
        if (!File("/proc/bus/pci/devices").canRead()) {
            bind(File(runtime, "pci-devices").apply { createNewFile() }, "/proc/bus/pci/devices")
        }
        val devices = File("/sys/bus/pci/devices").listFiles()
        if (devices == null || devices.any { !File(it, "vendor").canRead() || !File(it, "config").canRead() }) {
            bind(File(runtime, "empty-pci").apply { mkdirs() }, "/sys/bus/pci/devices")
        }
        bind(shm, "/dev/shm")
        bind(runtime, "/run/ral")
        bind(data, "/home/user")
        bind(client, "/home/user/Steam")
        val helperBin = File(runtime, "steam-bin").apply { mkdirs() }
        val taskset = File(helperBin, "taskset")
        context.assets.open("steam/taskset").use { input ->
            taskset.outputStream().use { input.copyTo(it) }
        }
        android.system.Os.chmod(taskset.path, 448)
        bind(File(root, "usr/bin/lsof"), "/run/ral/lsof-original")
        bind(File(root, "usr/local/lib/deck-pocket/steam-lsof"), "/usr/bin/lsof")
        bind(code, "/ral-code")
        // Valve's helper locates itself with dirname. The distro's multicall
        // binary sees /usr/bin/coreutils as its executable.
        bind(File(root, "usr/bin/gnudirname"), "/usr/local/bin/dirname")
        args += listOf("-c", "echo \$\$ > \"\$1\" && shift && exec \"\$@\"", "steam-session",
            "/run/ral/${sessionPid.name}")
        args += listOf("/usr/bin/gnuenv", "-u", "LD_PRELOAD", "-u", "WAYLAND_DISPLAY")
        args += "DD_STEAM_WEBHELPER=/home/user/Steam/steamrtarm64/steamwebhelper"
        args += "PATH=/run/ral/steam-bin:/usr/local/bin:/usr/games:/usr/bin:/bin"
        args += "LD_LIBRARY_PATH=/home/user/Steam/steamrtarm64:/home/user/Steam/steamrtarm64/panorama:/usr/lib/aarch64-linux-gnu/pulseaudio"
        args += listOf("/home/user/Steam/steamrtarm64/steam", "-clientbeta", channel)
        args += SteamClientPolicy.arguments
        args += "-gamepadui"
        args += listOf("-cef-force-gpu", "-cef-ozone-platform=x11", "-cef-use-gl=angle", "-cef-use-angle=gl", "-cef-disable-software-rasterizer")
        val locale = context.resources.configuration.locales[0]
        if (locale.language == "zh") {
            val traditional = locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")
            args += listOf("-language", if (traditional) "tchinese" else "schinese")
        } else {
            val language = when (locale.language) {
                "es" -> "spanish"
                "ru" -> "russian"
                "pt" -> if (locale.country == "BR") "brazilian" else "portuguese"
                else -> "english"
            }
            args += listOf("-language", language)
        }
        val sockets = File(root, "tmp/.X11-unix")
        check(sockets.mkdirs() || java.nio.file.Files.isDirectory(sockets.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
        val xwayland = NativeGuest.process(context, root, File(root, "usr/bin/Xwayland"),
            DeckGraphics.displayArguments(width, height), binds, root).apply {
            DeckGraphics.configure(environment())
            environment().putAll(mapOf(
                "HOME" to "/home/user", "XDG_RUNTIME_DIR" to "/run/ral", "WAYLAND_DISPLAY" to "wayland-0",
                "TMPDIR" to "/tmp", "XKB_CONFIG_ROOT" to "/usr/share/X11/xkb", "PATH" to "/usr/bin:/bin",
            ))
        }
        val steam = NativeGuest.process(context, root, File(root, "usr/bin/bash"), args, binds, client, session = true).apply {
            environment().apply {
                put("DECK_PEER_SOCKET", lookup.start())
                put("HOME", "/home/user")
                put("SHELL", "/bin/bash")
                put("PATH", "/usr/local/bin:/usr/games:/usr/bin:/bin")
                put("TMPDIR", "/tmp")
                put("LANG", "C.UTF-8")
                put("USER", "user")
                put("RAL_STEAM_MODULE_DIR", "/home/user/Steam/steamrtarm64")
                put("XDG_RUNTIME_DIR", "/run/ral")
                DeckGraphics.configure(this)
                put("XDG_SESSION_TYPE", "x11")
                put("SDL_VIDEODRIVER", "x11")
                put("XKB_CONFIG_ROOT", "/usr/share/X11/xkb")
            }
            redirectErrorStream(true)
        }
        return DeckProcesses(xwayland, steam)
    }
}
