package app.com.tmlpocket.feature.installation.domain

import app.com.tmlpocket.feature.installation.domain.SteamGameLibrary.Companion.TML_APP
import app.com.tmlpocket.feature.installation.domain.SteamGameLibrary.Companion.TML_DEPOT
import app.com.tmlpocket.feature.installation.domain.SteamGameLibrary.Companion.TML_FOLDER
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/** Called under the Deck lock, after client setup and before starting Steam. */
internal class SteamTmlInstall(storage: File) {
    private val base = File(storage, "steam-online")
    private val client = File(base, "Steam")
    private val apps = File(client, "steamapps")
    private val common = File(apps, "common")
    private val game = File(common, TML_FOLDER)
    private val manifest = File(apps, "appmanifest_$TML_APP.acf")
    private val staging = File(base, ".tml-install")
    private val payload = File(staging, TML_FOLDER)
    private val pending = File(staging, manifest.name)
    private val installed = File(base, ".tml-installed")

    private fun File.absent() = Files.notExists(toPath(), NOFOLLOW_LINKS)
    private fun File.directory() = Files.isDirectory(toPath(), NOFOLLOW_LINKS)

    private fun available(): Boolean {
        if (!base.directory() || !client.directory() || (!apps.absent() && !apps.directory()) ||
            (!common.absent() && !common.directory()) || !manifest.absent()) return false
        return listOf("downloading", "temp").all { name ->
            val dir = File(apps, name)
            dir.absent() || dir.directory() && File(dir, TML_APP).absent()
        }
    }

    private fun publish() {
        Files.move(pending.toPath(), manifest.toPath(), ATOMIC_MOVE)
        installed.createNewFile()
        deleteTree(staging)
    }

    fun install(packages: File, versionId: String?, cancelled: () -> Boolean) {
        checkCancelled(cancelled)
        if (!available()) return
        if (!game.absent()) {
            // A process death between the two renames leaves the complete tree and our private receipt.
            if (game.directory() && staging.directory() && payload.absent() &&
                Files.isRegularFile(pending.toPath(), NOFOLLOW_LINKS) && pending.length() in 1..4096 &&
                pending.readText() == describe(game, cancelled)) {
                publish()
            }
            return
        }
        // Respect a later uninstall in Steam.
        if (!installed.absent()) return
        deleteTree(staging)
        // The launcher process owns recovery. Only read a stable, committed package snapshot here.
        val paths = PackagePaths(packages)
        if (!packages.directory() || !paths.gamesDir.directory() || !paths.journalFile.absent() ||
            !Files.isRegularFile(paths.stateFile.toPath(), NOFOLLOW_LINKS)) return
        val state = readJson(paths.stateFile)
        val catalog = TmlVersionCatalog(state)
        val id = versionId ?: catalog.activeId ?: return
        val tag = catalog.downloadedTag(id) ?: return
        val layout = PackageInventory(paths).versionLayout(id, catalog.requireRecord(id)) ?: return
        requireDirectory(apps)
        requireDirectory(common)
        check(staging.mkdir())
        try {
            copyRelease(layout.root, cancelled)
            val acf = describe(payload, cancelled, tag) ?: return
            pending.writeText(acf)
            checkCancelled(cancelled)
            if (!available() || !game.absent() || !paths.journalFile.absent() ||
                readJson(paths.stateFile).optString("_transaction") != state.optString("_transaction")) return
            Files.move(payload.toPath(), game.toPath(), ATOMIC_MOVE)
            publish()
        } finally {
            if (!payload.absent() || game.absent() || !pending.isFile) deleteTree(staging)
        }
    }

    private fun copyRelease(root: File, cancelled: () -> Boolean) {
        val buffer = ByteArray(128 * 1024)
        var remaining = 4L shl 30
        val files = root.walkTopDown().onEnter {
            rejectLink(it)
            it != File(root, "tModLoader-Logs")
        }.onFail { _, error -> throw error }
        for ((index, file) in files.withIndex()) {
            checkCancelled(cancelled)
            check(index < 100_000)
            if (file == File(root, "dotnet-runtime.log")) continue
            val target = payload.resolve(file.relativeTo(root))
            if (file.directory()) {
                check(target.mkdir())
                continue
            }
            check(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
            val length = file.length()
            check(length in 0..remaining)
            remaining -= length
            Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).use { input ->
                target.outputStream().use { output ->
                    var left = length
                    while (left > 0) {
                        checkCancelled(cancelled)
                        val count = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                        check(count > 0)
                        output.write(buffer, 0, count)
                        left -= count
                    }
                    check(input.read() == -1)
                }
            }
            if (file.extension == "sh") check(target.setExecutable(true, true))
        }
    }

    private fun describe(root: File, cancelled: () -> Boolean, tag: String? = null): String? {
        var bytes = 0L
        val layout = validatePackage(PackageKind.TMODLOADER, root, cancelled = cancelled) { files ->
            for (file in files) if (file.isFile) bytes = Math.addExact(bytes, file.length())
        }
        val script = File(root, "start-tModLoader.sh")
        if (layout.root != root || !script.isFile || script.length() == 0L ||
            PackageVersionReader.tmlVersion(layout.version) == null) return null
        val version = TmlVersionCatalog.normalizedVersion(layout.version)
        if (tag != null && version != TmlVersionCatalog.normalizedVersion(tag)) return null
        return steamTmlManifest(version, bytes)
    }
}

// Linux and empty shared depot IDs from Steam's tModLoader app info. A release ZIP is
// never assigned a different build's manifest. Steam can reconcile other local versions.
private data class LinuxBuild(val id: Int, val manifest: String, val branch: String)

internal fun steamTmlManifest(version: String, bytes: Long): String {
    val build = when {
        version == "2026.10.3.1" && bytes == 173869792L ->
            LinuxBuild(27054496, "2162045964406730358", "public")
        version == "2026.9.3.1" && bytes == 173846785L ->
            LinuxBuild(26394429, "2721039140046070202", "1.4.4-previous-stable")
        else -> null
    }
    return buildString {
        appendLine("\"AppState\"")
        appendLine("{")
        fun field(name: String, value: Any) = appendLine("\t\"$name\"\t\t\"$value\"")
        field("appid", TML_APP)
        field("universe", 1)
        field("name", TML_FOLDER)
        field("StateFlags", 4)
        field("installdir", TML_FOLDER)
        field("SizeOnDisk", bytes)
        field("buildid", build?.id ?: 0)
        field("TargetBuildID", 0)
        field("AutoUpdateBehavior", 1)
        if (build != null) {
            appendLine("\t\"InstalledDepots\"")
            appendLine("\t{")
            fun depot(id: String, gid: String, size: Long) {
                appendLine("\t\t\"$id\"")
                appendLine("\t\t{")
                appendLine("\t\t\t\"manifest\"\t\t\"$gid\"")
                appendLine("\t\t\t\"size\"\t\t\"$size\"")
                appendLine("\t\t}")
            }
            depot(TML_DEPOT, build.manifest, bytes)
            depot("1281931", "1779141483676093144", 0)
            appendLine("\t}")
            for (section in listOf("UserConfig", "MountedConfig")) {
                appendLine("\t\"$section\"")
                appendLine("\t{")
                appendLine("\t\t\"BetaKey\"\t\t\"${build.branch}\"")
                appendLine("\t}")
            }
        }
        appendLine("}")
    }
}
