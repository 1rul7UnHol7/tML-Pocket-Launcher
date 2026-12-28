package app.com.tmlpocket.feature.stores.deck

import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import app.com.tmlpocket.feature.releases.TmlReleaseClient.DownloadException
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
