package app.com.tmlpocket.core.runtime

import app.com.tmlpocket.core.localization.localeFixture
import app.com.tmlpocket.core.config.DotnetRuntime
import app.com.tmlpocket.feature.settings.resolveLauncherThemeStyle
import app.com.tmlpocket.feature.settings.resolveLauncherThemeMode
import java.io.BufferedInputStream
import java.io.File
import java.security.MessageDigest
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tukaani.xz.XZInputStream

class AssetArchiveTest {
    private fun appDir(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        return if (File(cwd, "src/main/assets").isDirectory) cwd else File(cwd, "app")
    }

    @Test
    fun arm64TurnipXzDecodesValidElfHeader() {
        val turnipXz = File(appDir(), "src/arm64/assets/turnip/libvulkan_freedreno.so.xz")
        assertTrue("Missing compressed Turnip asset: $turnipXz", turnipXz.isFile)
        val header = ByteArray(4)
        XZInputStream(BufferedInputStream(turnipXz.inputStream())).use { stream ->
            var offset = 0
            while (offset < header.size) {
                val read = stream.read(header, offset, header.size - offset)
                assertTrue("Unexpected EOF reading Turnip ELF header", read > 0)
                offset += read
            }
        }
        assertEquals(0x7f.toByte(), header[0])
        assertEquals('E'.code.toByte(), header[1])
        assertEquals('L'.code.toByte(), header[2])
        assertEquals('F'.code.toByte(), header[3])
    }

    @Test
    fun arm64DotnetRuntimeMetadataAndCryptoAreValid() {
        val net10Dir = File(appDir(), "src/main/assets/runtime")
        val net11Dir = File(appDir(), "src/main/assets/runtime-arm64-net11")
        assertFalse("Downloadable .NET 10 archive must not be bundled in APK", File(net10Dir, "dotnet.tar.xz").exists())
        assertFalse("Downloadable .NET 11 archive must not be bundled in APK", File(net11Dir, "dotnet.tar.xz").exists())

        val net10Manifest = File(net10Dir, "file-sha256.json")
        val net11Manifest = File(net11Dir, "file-sha256.json")
        assertTrue("Missing .NET 10 manifest: $net10Manifest", net10Manifest.isFile)
        assertTrue("Missing .NET 11 manifest: $net11Manifest", net11Manifest.isFile)
        val entryPattern = Regex("\"([^\"]+)\"\\s*:\\s*\"([0-9a-f]{64})\"")
        assertTrue(entryPattern.findAll(net10Manifest.readText(Charsets.UTF_8)).count() >= 180)
        assertTrue(entryPattern.findAll(net11Manifest.readText(Charsets.UTF_8)).count() >= 180)

        val crypto = File(net10Dir, "libSystem.Security.Cryptography.Native.Android.so")
        assertTrue("Missing patched .NET 10 Android crypto library: $crypto", crypto.isFile)
        val bytes = crypto.readBytes()
        assertTrue(bytes.size > 100_000)
        assertEquals(0x7f.toByte(), bytes[0])
        assertEquals('E'.code.toByte(), bytes[1])
        assertEquals('L'.code.toByte(), bytes[2])
        assertEquals('F'.code.toByte(), bytes[3])
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        assertEquals("45b960f5d77a30837960afca3151f57a71eb2462d01910c1a600cbc7c09c861a", digest)
    }

    @Test
    fun componentRuntimeFollowsGameUnlessPinned() {
        val arm64 = listOf(DotnetRuntime.NET10, DotnetRuntime.NET11_ARM64)
        val follow = DotnetRuntime.FOLLOW_GAME
        assertEquals(DotnetRuntime.NET11_ARM64, DotnetRuntime.resolveComponent(follow, "11", arm64) { true })
        assertEquals(DotnetRuntime.NET10, DotnetRuntime.resolveComponent(follow, "11", arm64) { it == DotnetRuntime.NET10 })
        assertEquals(DotnetRuntime.NET11_ARM64, DotnetRuntime.resolveComponent("11", "10", arm64) { true })
        assertEquals(DotnetRuntime.NET10, DotnetRuntime.resolveComponent("10", "11", arm64) { true })
        assertNull(DotnetRuntime.resolveComponent("11", "10", arm64) { it == DotnetRuntime.NET10 })
        assertNull(DotnetRuntime.resolveComponent("10", "11", arm64) { it == DotnetRuntime.NET11_ARM64 })
        val arm32 = listOf(DotnetRuntime.NET11_ARM32)
        assertEquals(DotnetRuntime.NET11_ARM32, DotnetRuntime.resolveComponent("10", "10", arm32) { true })
    }

    @Test
    fun switchHintOnlyAppliesToNet10InitializationFailure() {
        assertTrue(DotnetRuntime.NET10.needsNet11(-2147450743))
        assertFalse(DotnetRuntime.NET10.needsNet11(-2))
        assertFalse(DotnetRuntime.NET10.needsNet11(0))
        assertFalse(DotnetRuntime.NET11_ARM64.needsNet11(-2147450743))
        assertFalse(DotnetRuntime.NET11_ARM32.needsNet11(-2147450743))
    }

    @Test
    fun dotnetRuntimeResolutionFallbacksWork() {
        val arm64 = listOf(DotnetRuntime.NET10, DotnetRuntime.NET11_ARM64)
        val arm32 = listOf(DotnetRuntime.NET11_ARM32)

        assertNull(DotnetRuntime.resolveInstalled("10", arm64) { false })
        assertNull(DotnetRuntime.resolveInstalled("11", arm64) { false })

        assertEquals(DotnetRuntime.NET10, DotnetRuntime.resolveInstalled("10", arm64) { it == DotnetRuntime.NET10 })
        assertEquals(DotnetRuntime.NET10, DotnetRuntime.resolveInstalled("11", arm64) { it == DotnetRuntime.NET10 })

        assertEquals(DotnetRuntime.NET11_ARM64, DotnetRuntime.resolveInstalled("11", arm64) { it == DotnetRuntime.NET11_ARM64 })
        assertEquals(DotnetRuntime.NET11_ARM64, DotnetRuntime.resolveInstalled("10", arm64) { it == DotnetRuntime.NET11_ARM64 })

        assertEquals(DotnetRuntime.NET10, DotnetRuntime.resolveInstalled("10", arm64) { true })
        assertEquals(DotnetRuntime.NET11_ARM64, DotnetRuntime.resolveInstalled("11", arm64) { true })
        assertEquals(DotnetRuntime.NET11_ARM32, DotnetRuntime.resolveInstalled("10", arm32) { true })
    }

    @Test
    fun defaultLauncherThemeModeIsDark() {
        for (mode in listOf(null, "", "unknown", "tml", "dark")) {
            assertEquals("dark", resolveLauncherThemeMode(mode))
        }
        assertEquals("light", resolveLauncherThemeMode("light"))
        assertEquals("system", resolveLauncherThemeMode("system"))
    }

    @Test
    fun defaultLauncherThemeStyleIsTml() {
        assertEquals("tml", resolveLauncherThemeStyle(null))
        assertEquals("tml", resolveLauncherThemeStyle(""))
        assertEquals("tml", resolveLauncherThemeStyle("unknown"))
        assertEquals("liquid", resolveLauncherThemeStyle("liquid"))
        assertEquals("tml", resolveLauncherThemeStyle("tml"))
        assertEquals("default", resolveLauncherThemeStyle("default"))
    }

    @Test
    fun launcherStringsXzDecodesAllLocales() {
        val stringsXz = File(appDir(), "src/main/assets/launcher-strings.xz")
        assertTrue("Missing launcher-strings.xz", stringsXz.isFile)
        val text = XZInputStream(BufferedInputStream(stringsXz.inputStream())).bufferedReader(Charsets.UTF_8).use {
            it.readText()
        }
        assertTrue(text.startsWith("{\"k\":["))
        assertTrue(text.contains("\"en\":["))
        assertTrue(text.contains("\"zh\":["))
        assertTrue(text.contains("\"ru\":["))
        assertTrue(text.contains("\"es\":["))
        assertTrue(text.contains("\"pt\":["))
        assertTrue(text.contains(localeFixture("settings")))
        assertTrue(text.contains("\"Settings\""))
        assertTrue(text.contains("PerformanceFixes"))
        assertTrue(text.contains("Download .NET Runtime"))
        assertTrue(text.contains("Download .NET {version}"))
        assertTrue(text.contains("Remove animation"))
        assertTrue(text.contains("Restored original loading animation"))
    }

    @Test
    fun tmlApiXzDecodesJsonObject() {
        val apiXz = File(appDir(), "src/main/assets/tml-api.json.xz")
        assertTrue("Missing tml-api.json.xz", apiXz.isFile)
        val text = XZInputStream(BufferedInputStream(apiXz.inputStream())).bufferedReader(Charsets.UTF_8).use {
            it.readText()
        }
        assertTrue(text.startsWith("{") && text.endsWith("}") && text.length > 10_000)
    }

    @Test
    fun launcherPayloadTarXzMatchesManifestSha256() {
        val launcherDir = File(appDir(), "src/main/assets/launcher")
        val manifestText = File(launcherDir, "manifest.json").readText(Charsets.UTF_8)
        val filesBlock = manifestText.substringAfter("\"files\":{").substringBefore("}}")
        val entryPattern = Regex("\"([^\"]+)\"\\s*:\\s*\"([0-9a-f]{64})\"")
        val expected = entryPattern.findAll(filesBlock).associate { it.groupValues[1] to it.groupValues[2] }
        assertTrue("Expected > 20 launcher payload entries", expected.size > 20)

        val payload = File(launcherDir, "payload.tar.xz")
        assertTrue("Missing launcher payload.tar.xz", payload.isFile)
        val actual = HashMap<String, String>()
        val buffer = ByteArray(8192)
        val digest = MessageDigest.getInstance("SHA-256")
        TarArchiveInputStream(XZInputStream(BufferedInputStream(payload.inputStream()))).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                if (entry.isDirectory) continue
                digest.reset()
                while (true) {
                    val count = tar.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
                actual[entry.name] = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            }
        }
        assertEquals(expected.size, actual.size)
        for ((rel, sha) in expected) {
            assertEquals("SHA-256 mismatch for $rel", sha, actual[rel])
        }
    }
}
