package app.com.tmlpocket.feature.stores.deck

import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import app.com.tmlpocket.feature.releases.TmlReleaseClient.DownloadException
import app.com.tmlpocket.feature.releases.TmlReleaseSource
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamTransfersTest {
    @get:Rule val tmp = TemporaryFolder()
    private val body = "package".toByteArray()
    private val hash = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
    private val part = SteamPackage("bins", "bins.zip", body.size.toLong(), hash)

    private fun response(address: String, bytes: ByteArray, start: Int = 0, request: (String?) -> Unit = {}) =
        object : HttpURLConnection(URL(address)) {
            override fun connect() = Unit
            override fun usingProxy() = false
            override fun disconnect() = Unit
            override fun getInputStream() = bytes.inputStream()
            override fun getResponseCode(): Int {
                request(getRequestProperty("Range"))
                return if (start == 0) 200 else 206
            }
            override fun getHeaderField(name: String) = when (name) {
                "ETag" -> "\"same\""
                "Content-Range" -> if (start == 0) null else "bytes $start-6/7"
                else -> null
            }
        }

    @Test fun interruptedPackageResumesAcrossMirrorsAndReusesVerifiedFile() {
        var requests = 0
        val transfers = SteamTransfers { url ->
            if (++requests == 1) response(url, body.copyOf(3)) { assertNull(it) }
            else response(url, body.copyOfRange(3, 7), 3) { assertEquals("bytes=3-", it) }
        }
        repeat(2) {
            val file = transfers.fetch(tmp.root, part) { _, _ -> }
            assertArrayEquals(body, file.readBytes())
        }
        assertEquals(2, requests)
    }

    @Test fun packageRoutesFollowTheLinuxRuntimeRegionAndKeepTheOriginalFallbacks() {
        val global = listOf("https://client-update.steamstatic.com/", "https://client-update.akamai.steamstatic.com/",
            "https://client-update.fastly.steamstatic.com/")
        val mainland = listOf("https://client-update.queniuqe.com/", "https://media.st.dl.eccdnx.com/client/") + global
        fun checkRoute(network: String?, system: String, expected: List<String>) {
            val requested = mutableListOf<String>()
            val transfers = SteamTransfers(TmlReleaseSource.forCountry(network, system)) { url ->
                requested.add(url)
                throw IOException("Unavailable mirror")
            }
            assertThrows(IOException::class.java) { transfers.fetch(tmp.root, part) { _, _ -> } }
            assertEquals(expected.map { it + part.file }, requested)
            requested.clear()
            assertThrows(IOException::class.java) { transfers.manifest("steamdeck_publicbeta") }
            assertEquals(global.map { it + "steam_client_steamdeck_publicbeta_linuxarm64" }, requested)
        }
        checkRoute("cn", "US", mainland)
        checkRoute(null, "CN", mainland)
        checkRoute("US", "CN", global)
        checkRoute("HK", "CN", global)
        checkRoute("", "", global)
    }

    @Test fun switchRegionsWithoutLosingVerifiedRangesOrDownloadingTwice() {
        val global = SteamTransfers(TmlReleaseSource.GITHUB) { url ->
            response(url, body.copyOf(3))
        }
        assertThrows(IOException::class.java) { global.fetch(tmp.root, part) { _, _ -> } }
        var attempts = 0
        val local = SteamTransfers(TmlReleaseSource.GITEE) { url ->
            if (++attempts == 1) throw IOException("First mirror unavailable")
            assertEquals("https://media.st.dl.eccdnx.com/client/bins.zip", url)
            response(url, body.copyOfRange(3, 7), 3) { assertEquals("bytes=3-", it) }
        }
        val file = local.fetch(tmp.root, part) { _, _ -> }
        assertArrayEquals(body, file.readBytes())
        assertEquals(2, attempts)
        assertEquals(file, global.fetch(tmp.root, part) { _, _ -> fail("Already cached") })
    }

    @Test fun rejectBadRegionalBytesBeforeFallingBackToTheOrigin() {
        val requested = mutableListOf<String>()
        val transfers = SteamTransfers(TmlReleaseSource.GITEE) { url ->
            requested.add(url)
            response(url, if (requested.size == 3) body else "invalid".toByteArray())
        }
        assertArrayEquals(body, transfers.fetch(tmp.root, part) { _, _ -> }.readBytes())
        assertEquals("https://client-update.steamstatic.com/bins.zip", requested.last())
    }

    @Test fun corruptedPackagesNeverReachTheCache() {
        val transfers = SteamTransfers { url -> response(url, "invalid".toByteArray()) }
        assertThrows(DownloadException::class.java) { transfers.fetch(tmp.root, part) { _, _ -> } }
        assertFalse(tmp.root.resolve(hash).exists())
    }

    @Test fun shippedRepairManifestMatchesReviewedArchives() {
        val text = requireNotNull(javaClass.getResourceAsStream("/steam/1793740892.manifest")).bufferedReader().use { it.readText() }
        val manifest = SteamManifest.parse("steamdeck_publicbeta", text)
        assertEquals(17, manifest.parts.size)
        val pinned = SteamClientLayout.pinned
        assertTrue(pinned.matches(manifest))
        val changed = pinned.parts.first()
        val parts = manifest.parts.map { if (it == changed) it.copy(hash = "0".repeat(64)) else it }
        val newer = SteamManifest("1793740893", "steamdeck_publicbeta", parts)
        val subset = requireNotNull(pinned.forManifest(newer))
        assertEquals(pinned.parts - changed, subset.parts)
        assertNull(pinned.forManifest(SteamManifest("2", "test", listOf(part))))
    }
}
