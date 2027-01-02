package app.com.tmlpocket.feature.stores.deck

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

internal class SteamVersionUnavailable : IOException("No matching Steam manifest")

/** Called under the Deck lock. Only shipped program trees and our metadata participate.
 * A pending switch rolls back on restart. Renaming to committed is the commit point. */
internal class SteamClientTransaction(private val client: File) {
    private val base = requireNotNull(client.parentFile)
    private val incoming = File(base, "unpacked")
    private val pending = File(base, "switching")
    private val publishing = File(pending, ".publishing")
    private val committed = File(base, "committed")
    val previous = File(base, "previous")

    private val programs = setOf(
        "bin", "clientui", "controller_base", "friends", "graphics", "public", "resource", "steam", "steamrtarm64",
        "ThirdPartyLegalNotices-Chromium.html", "ThirdPartyLegalNotices.css",
        "ThirdPartyLegalNotices.doc", "ThirdPartyLegalNotices.html",
        "steamrtarm32", "steamui", "tenfoot", "linuxarm64", "ubuntu12_32", "ubuntu12_64", "steam.sh",
    )
    private val compact = "deck-compact-${SteamClientLayout.VERSION}"
    private val metadata = setOf("beta", "deck-pocket-version", "deck.manifest", compact, "$compact.pending")
    private val paths = programs + metadata.map { "package/$it" }

    private fun File.present() = Files.exists(toPath(), NOFOLLOW_LINKS)
    private fun File.directory() = Files.isDirectory(toPath(), NOFOLLOW_LINKS)

    fun version(root: File = client): String? {
        if (!root.directory() || !root.resolve("package").directory()) return null
        val file = root.resolve("package/deck-pocket-version")
        if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || file.length() !in 1..19) return null
        return file.readText().takeIf { (it.toLongOrNull() ?: 0) > 0 }
    }

    fun receipt(): SteamManifest? {
        val version = version() ?: return null
        val file = client.resolve("package/deck.manifest")
        if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || file.length() !in 1..2_000_000) return null
        val beta = client.resolve("package/beta")
        val channel = if (Files.isRegularFile(beta.toPath(), NOFOLLOW_LINKS) && beta.length() in 1..40)
            beta.readText().trim() else "steamdeck_publicbeta"
        if (channel !in setOf("steamdeck_publicbeta", "steamdeck_stable")) return null
        return SteamManifest.parse(channel, file.readText()).takeIf { it.hasArmClient() && it.version == version }
    }

    fun pending() = pending.present()

    private fun movePrograms(from: File, to: File) {
        check(from.directory() && to.directory())
        for (dir in listOf(from, to)) {
            val pkg = dir.resolve("package")
            check(pkg.directory() || pkg.mkdir())
        }
        for (path in paths) {
            val source = from.resolve(path)
            if (!source.present()) continue
            val target = to.resolve(path)
            check(!target.present())
            Files.move(source.toPath(), target.toPath(), ATOMIC_MOVE)
        }
    }

    fun recover() {
        if (!base.present()) return
        check(base.directory() && (!client.present() || client.directory()))
        if (pending.present()) {
            check(pending.directory())
            if (publishing.present()) {
                val source = if (pending.resolve(".rollback").present()) previous else incoming
                movePrograms(client, source)
                Files.delete(publishing.toPath())
            }
            movePrograms(pending, client)
            discardDeckTree(pending)
        }
        if (committed.present()) {
            check(committed.directory())
            Files.deleteIfExists(committed.resolve(".publishing").toPath())
            Files.deleteIfExists(committed.resolve(".rollback").toPath())
            discardDeckTree(previous)
            Files.move(committed.toPath(), previous.toPath(), ATOMIC_MOVE)
        }
    }

    fun rollback() {
        recover()
        check(version(previous) != null)
        publish(previous)
    }

    fun publish(stage: File) {
        check(stage == incoming || stage == previous)
        check(base.directory() && stage.directory() && !pending() && !committed.present())
        check(version(stage) != null && stage.resolve("steamrtarm64").directory())
        for (name in listOf("steam", "steamwebhelper")) {
            val file = stage.resolve("steamrtarm64/$name")
            check(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() > 0)
        }
        check(requireNotNull(stage.list()).all { it in programs || it == "package" })
        check(requireNotNull(stage.resolve("package").list()).all { it in metadata })
        if (!client.present()) {
            Files.move(stage.toPath(), client.toPath(), ATOMIC_MOVE)
            return
        }
        check(client.directory() && pending.mkdir())
        try {
            if (stage == previous) check(pending.resolve(".rollback").createNewFile())
            movePrograms(client, pending)
            check(publishing.createNewFile())
            movePrograms(stage, client)
            Files.move(pending.toPath(), committed.toPath(), ATOMIC_MOVE)
        } finally {
            recover()
        }
    }
}
