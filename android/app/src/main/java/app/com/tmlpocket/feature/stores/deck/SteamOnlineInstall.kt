package app.com.tmlpocket.feature.stores.deck

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/** Bionic client libraries from the same Valve build as the Linux desktop client. */
internal object SteamOnlineInstall {
    const val EXTRA = "deckSteamOnline"
    private const val version = "1793740892"
    private val archive = SteamPackage("bins_androidarm64_linuxarm64",
        "bins_androidarm64_linuxarm64.zip.166e7981a2b0e576d7fcc9186330038035b84a4a", 18071643,
        "b4c6bab961d73cd3f2e76cfb603943aa587c9074c763bf8b3737500b1e305925")
    private val compressed = SteamPackage(archive.name,
        "bins_androidarm64_linuxarm64.zip.vz.dcc8e522f30cc7febcee2ccf149db71ea440d1c9_9027973", 9027973,
        "00aa4501e91d80f28d53bf4da8c5c85878e073d50d2d7651a0fc1640161dcc8b")
    private val libraries = mapOf(
        "libsteamclient.so" to "4eef0b3b81feec88333d85387046b465ab6235ed11ea53340ab56dfa2be60092",
        "libsteamnetworkingsockets.so" to "37545c9c21470b45c15c4d68e0d411f06c686b5183989439350bfeefe9b20de9",
        "libtier0_s.so" to "b54693394e92c0659fa9c0720b51a9c8e866f2a35e2d7b98fa4debba81e7cead",
        "libvstdlib_s.so" to "47547409e57cfc1b7da8dcd3fb17dcdb2e141d3c3fa4372aa3ad8d34e9c8f56b",
    )

    fun directory(storage: File) = File(storage, "steam-bionic-$version")
    fun supported(nativeDir: String) = File(nativeDir, "libsteam_api.so").isFile
    fun includes(path: String) = path.startsWith("androidarm64/") && path.substringAfter('/') in libraries

    fun ready(dir: File) = Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS) &&
        libraries.all { (name, hash) ->
            val file = File(dir, name)
            Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.matchesSteamHash(hash)
        }

    fun ensure(storage: File, download: DeckDownload) {
        val dir = directory(storage)
        if (ready(dir)) return
        val stage = Files.createTempDirectory(storage.toPath(), "steam-bionic-").toFile()
        try {
            val transfers = if (Runtime.getRuntime().maxMemory() >= (160L shl 20))
                mapOf(archive to compressed) else emptyMap()
            val cache = File(storage, "deck-addons/online")
            download.unpack(listOf(archive), stage, transfers, cache) { _, name -> includes(name) }
            discardDeckTree(cache)
            val source = File(stage, "androidarm64")
            check(ready(source)) { "Invalid Steam Android libraries" }
            if (Files.exists(dir.toPath(), NOFOLLOW_LINKS))
                Files.move(dir.toPath(), File(stage, "previous").toPath(), ATOMIC_MOVE)
            Files.move(source.toPath(), dir.toPath(), ATOMIC_MOVE)
        } finally {
            discardDeckTree(stage)
        }
    }
}
