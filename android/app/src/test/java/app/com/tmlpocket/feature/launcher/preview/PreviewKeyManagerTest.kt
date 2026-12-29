package app.com.tmlpocket.feature.launcher.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewKeyManagerTest {
    private val shapeExample = "TMLP-PV-" + "A".repeat(32)

    @Test
    fun cleansWhitespaceFromPastedOnlineKeys() {
        val wrapped = "  TMLP-PV-ABCDEFGHIJKLMN\nOPQRSTUVWXYZabcdef \t "
        assertEquals("TMLP-PV-ABCDEFGHIJKLMNOPQRSTUVWXYZabcdef", PreviewKeyManager.normalizeKey(wrapped))
    }

    @Test
    fun acceptsOnlyOpaqueOnlineKeyShapeAndRejectsLegacySignedTokens() {
        val normalized = PreviewKeyManager.normalizeKey(shapeExample)
        assertTrue(PreviewKeyManager.isWellFormedKey(normalized))

        // The old offline ECDSA token and arbitrary text must never reach the Worker as a key.
        assertFalse(PreviewKeyManager.isWellFormedKey("TMLP1.eyJrIjoiVE1MUC0wMDEifQ.signature"))
        assertFalse(PreviewKeyManager.isWellFormedKey("TMLP-PV-too-short"))
        assertFalse(PreviewKeyManager.isWellFormedKey("TMLP-PV-" + "A".repeat(31)))
        assertFalse(PreviewKeyManager.isWellFormedKey("TMLP-PV-" + "A".repeat(33)))
        assertFalse(PreviewKeyManager.isWellFormedKey("tmlp-pv-" + "A".repeat(32)))
        assertFalse(PreviewKeyManager.isWellFormedKey("TMLP-PV-" + "A".repeat(31) + "!"))
    }

    @Test
    fun verifiedKeyDisplaysServerLabelAndFallsBackToKeyId() {
        val labeled = PreviewKeyManager.VerifiedKey(keyId = "PV-0123456789AB", label = "Alex Tester")
        assertEquals("Alex Tester", labeled.displayLabel)
        val unlabeled = PreviewKeyManager.VerifiedKey(keyId = "PV-0123456789AB", label = "")
        assertEquals("PV-0123456789AB", unlabeled.displayLabel)
    }

    @Test
    fun invalidResultsDistinguishRevocationFromTemporaryNetworkFailure() {
        val revoked = PreviewKeyManager.VerifyResult.Invalid("revoked", revoked = true)
        assertTrue(revoked.revoked)
        assertFalse(revoked.keepStoredKey)

        val offline = PreviewKeyManager.VerifyResult.Invalid("offline", keepStoredKey = true)
        assertFalse(offline.revoked)
        assertTrue(offline.keepStoredKey)
    }

    @Test
    fun derivesStableOpaqueDeviceIdThatMatchesServerContract() {
        val derived = PreviewKeyManager.deriveDeviceId("a1b2c3d4e5f60708")
        assertTrue(derived != null)
        assertTrue(Regex("^dv1-[A-Za-z0-9_-]{43}$").matches(derived!!))

        // Stable across validation calls/whitespace, including same value after reinstall on the
        // same signing key. Raw Android ID never appears in the derived identifier.
        assertEquals(derived, PreviewKeyManager.deriveDeviceId("a1b2c3d4e5f60708"))
        assertEquals(derived, PreviewKeyManager.deriveDeviceId("  a1b2c3d4e5f60708  "))
        assertFalse(derived.contains("a1b2c3d4e5f60708"))
        assertNotEquals(derived, PreviewKeyManager.deriveDeviceId("a1b2c3d4e5f60709"))
        assertNull(PreviewKeyManager.deriveDeviceId(""))
        assertNull(PreviewKeyManager.deriveDeviceId("   "))
    }

    @Test
    fun treatsNonJsonHttp400AsTemporaryAndBoundsResponseReads() {
        val htmlErr = PreviewKeyManager.parseValidationErrorStatus("<html>Bad Request</html>")
        assertTrue(htmlErr is PreviewKeyManager.VerifyResult.Invalid)
        assertTrue((htmlErr as PreviewKeyManager.VerifyResult.Invalid).keepStoredKey)

        val jsonInvalid = PreviewKeyManager.parseValidationErrorStatus("""{"valid":false,"status":"invalid"}""")
        assertTrue(jsonInvalid is PreviewKeyManager.VerifyResult.Invalid)
        assertFalse((jsonInvalid as PreviewKeyManager.VerifyResult.Invalid).keepStoredKey)

        val oversized = "x".repeat(20_000).byteInputStream()
        assertEquals(64, PreviewKeyManager.readBoundedUtf8(oversized, 64).length)
    }
}
