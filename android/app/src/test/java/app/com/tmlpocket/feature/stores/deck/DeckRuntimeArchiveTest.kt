package app.com.tmlpocket.feature.stores.deck

import app.com.tmlpocket.feature.releases.TmlReleaseClient
import app.com.tmlpocket.feature.releases.TmlReleaseSource
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeckRuntimeArchiveTest {
    @get:Rule val temp = TemporaryFolder()
    private val body = "runtime".toByteArray()
    private val hash = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
    private val cache get() = temp.root.resolve("download")
    private var requests = 0

    private fun archive(
        bytes: ByteArray,
        offset: Int = 0,
        source: TmlReleaseSource = TmlReleaseSource.GITHUB,
    ) = DeckRuntimeArchive(cache, body.size.toLong(), hash) {
        TmlReleaseClient(source) { url ->
            requests++
            object : HttpURLConnection(url) {
                override fun getResponseCode() = if (offset == 0) 200 else 206
                override fun getInputStream() = bytes.inputStream()
                override fun getHeaderField(key: String) = when (key) {
                    "ETag" -> "\"same\""
                    "Content-Range" -> if (offset == 0) null else "bytes $offset-6/7"
                    else -> null
                }
                override fun connect() = Unit
                override fun usingProxy() = false
                override fun disconnect() {
                    assertEquals(if (offset > 0) "bytes=$offset-" else null, getRequestProperty("Range"))
                }
            }
        }
    }

    @Test fun resolveThePinnedAddressAtDownloadTimeUsingTheTmlRegionRule() {
        var network: String? = null
        var region = ""
        val urls = mutableListOf<String>()
        val archive = DeckRuntimeArchive(cache) {
            TmlReleaseClient(TmlReleaseSource.forCountry(network, region)) { url ->
                urls.add(url.toString())
                throw IOException("Stop after recording the requested address")
            }
        }
        val path = "SteamARM64/releases/download/runtime-v1/gamescope-7b177bb52f5d44c2.tar.xz"
        val domestic = "https://gitee.com/daohei/$path"
        val international = "https://github.com/FireworkSky/$path"
        fun attempt(country: String?, system: String, expected: String) {
            network = country
            region = system
            urls.clear()
            assertThrows(IOException::class.java) {
                archive.open { _, total -> assertEquals(48_275_944L, total) }
            }
            assertEquals(listOf(expected), urls)
        }
        attempt("cn", "US", domestic)
        attempt("US", "CN", international)
        attempt("HK", "CN", international)
        attempt(null, "CN", domestic)
        attempt("", "JP", international)
        attempt(null, "", international)
    }

    @Test fun partialDownloadsStayWithTheirMirrorButVerifiedFilesAreShared() {
        val domestic = TmlReleaseSource.GITEE
        assertThrows(IOException::class.java) { archive(body.copyOf(3), source = domestic).open { _, _ -> } }
        assertThrows(IOException::class.java) { archive(body.copyOf(4)).open { _, _ -> } }
        val resumed = archive(body.copyOfRange(3, 7), 3, domestic)
        assertArrayEquals(body, resumed.open { _, _ -> }.use { it.readBytes() })
        val cached = DeckRuntimeArchive(cache, body.size.toLong(), hash) { error("Cached files need no region lookup") }
        assertArrayEquals(body, cached.open { _, _ -> }.use { it.readBytes() })
        assertEquals(3, requests)
        cached.clear()
        assertFalse(cache.exists())
    }

    @Test fun resumeAndRecheckHandoffBeforeExtraction() {
        assertThrows(IOException::class.java) { archive(body.copyOf(3)).open { _, _ -> } }
        val download = archive(body.copyOfRange(3, 7), 3)
        repeat(2) {
            assertArrayEquals(body, download.open { _, _ -> }.use { it.readBytes() })
        }
        assertEquals(2, requests)
        cache.listFiles()!!.single().writeText("damaged")
        assertArrayEquals(body, archive(body).open { _, _ -> }.use { it.readBytes() })
        assertEquals(3, requests)
        download.clear()
        assertFalse(cache.exists())
    }

    @Test fun failBeforeExtractionAndPreservePreviousRoot() {
        val previous = temp.newFile("previous").apply { writeText("keep") }
        for (invalid in listOf("damaged", "oversize")) {
            assertThrows(IOException::class.java) {
                GamescopeRuntime.install(temp.root, hash, {}) {
                    archive(invalid.toByteArray()).open { _, _ -> }
                }
            }
            assertEquals("keep", previous.readText())
            assertFalse(temp.root.resolve("root.partial").exists())
            assertFalse(temp.root.resolve(hash.take(16)).exists())
            assertTrue(cache.listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun cancellationDoesNotStartNetworkRequest() {
        try {
            Thread.currentThread().interrupt()
            assertThrows(InterruptedIOException::class.java) { archive(body).open { _, _ -> } }
            assertEquals(0, requests)
        } finally {
            Thread.interrupted()
        }
    }
}
