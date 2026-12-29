package app.com.tmlpocket.core.runtime

import app.com.tmlpocket.core.config.DotnetRuntime
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RuntimeCryptoTest {
    @get:Rule val temp = TemporaryFolder()
    private val net10 = DotnetRuntime.NET10
    private val net11 = DotnetRuntime.NET11_ARM64
    private val arm64 = listOf(net10, net11)
    private val original = "original".toByteArray()
    private val patched = "modified".toByteArray()
    private val expected = MessageDigest.getInstance("SHA-256").digest(original).joinToString("") { "%02x".format(it) }

    private fun root(runtime: DotnetRuntime) = File(temp.root, runtime.assets)

    private fun install(runtime: DotnetRuntime, bytes: ByteArray) {
        val file = File(root(runtime), runtime.cryptoLibrary)
        file.parentFile!!.mkdirs()
        file.writeBytes(bytes)
    }

    private fun packagedDigest(runtime: DotnetRuntime) = AssetBootstrap.packagedCryptoDigest(runtime) { path ->
        if (path != "runtime/libSystem.Security.Cryptography.Native.Android.so") throw FileNotFoundException(path)
        patched.inputStream()
    }

    private fun installed(runtime: DotnetRuntime) = AssetBootstrap.runtimeFileMatches(
        root(runtime), runtime.cryptoLibrary, expected, packagedDigest(runtime),
    )

    @Test
    fun originalDownloadIsVerifiedThenPatchedRuntimeSurvivesRediscovery() {
        install(net10, original)
        assertTrue(AssetBootstrap.runtimeFileMatches(root(net10), net10.cryptoLibrary, expected))
        install(net10, patched)
        assertFalse(AssetBootstrap.runtimeFileMatches(root(net10), net10.cryptoLibrary, expected))

        assertTrue("Patched .NET 10 must be discoverable with only the flat APK asset", installed(net10))
        assertEquals(net10, DotnetRuntime.resolveInstalled("10", arm64, ::installed))
        assertEquals(net10, DotnetRuntime.resolveComponent("10", "11", arm64, ::installed))

        install(net11, original)
        assertEquals(net10, DotnetRuntime.resolveInstalled("10", arm64, ::installed))
        assertEquals(net11, DotnetRuntime.resolveInstalled("11", arm64, ::installed))
        assertEquals(net10, DotnetRuntime.resolveComponent("10", "11", arm64, ::installed))
    }

    @Test
    fun stampMaySkipInstallationOnlyWhenThePackagedPatchIsPresent() {
        val digest = requireNotNull(packagedDigest(net10))
        fun readyToSkip() = AssetBootstrap.runtimeFileMatches(
            root(net10), net10.cryptoLibrary, expected, digest, requirePatchedCrypto = true,
        )

        install(net10, original)
        assertTrue(installed(net10))
        assertFalse(readyToSkip())
        install(net10, patched)
        assertTrue(readyToSkip())
        install(net10, patched.clone().also { it[0]++ })
        assertFalse(readyToSkip())
    }

    @Test
    fun sameSizeCorruptionAllowsGameFallbackButNotAnExplicitComponentPin() {
        install(net10, patched.clone().also { it[0]++ })
        install(net11, original)
        assertFalse(installed(net10))
        assertEquals(net11, DotnetRuntime.resolveInstalled("10", arm64, ::installed))
        assertNull(DotnetRuntime.resolveComponent("10", "11", arm64, ::installed))
    }

    @Test
    fun onlyTheExactNet10PathAcceptsTheApkDigest() {
        val other = "other/${net10.cryptoLibrary.substringAfterLast('/')}"
        File(root(net10), other).apply { parentFile!!.mkdirs() }.writeBytes(patched)
        assertFalse(AssetBootstrap.runtimeFileMatches(root(net10), other, expected, packagedDigest(net10)))
        for (runtime in listOf(net11, DotnetRuntime.NET11_ARM32)) {
            var reads = 0
            assertNull(AssetBootstrap.packagedCryptoDigest(runtime) {
                reads++
                patched.inputStream()
            })
            assertEquals(0, reads)
            install(runtime, patched)
            assertFalse(installed(runtime))
            install(runtime, original)
            assertTrue(installed(runtime))
        }
    }

    @Test
    fun missingAssetLeavesOnlyTheManifestDigestValid() {
        val missing = AssetBootstrap.packagedCryptoDigest(net10) { throw FileNotFoundException(it) }
        assertNull(missing)
        install(net10, original)
        assertTrue(AssetBootstrap.runtimeFileMatches(root(net10), net10.cryptoLibrary, expected, missing))
        install(net10, patched)
        assertFalse(AssetBootstrap.runtimeFileMatches(root(net10), net10.cryptoLibrary, expected, missing))
    }
}
