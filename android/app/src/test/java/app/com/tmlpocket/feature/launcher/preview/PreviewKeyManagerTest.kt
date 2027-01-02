package app.com.tmlpocket.feature.launcher.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewKeyManagerTest {
    private val validKey =
        "TMLP1.eyJrIjoiVE1MUC0wMDEiLCJsIjoiQEtodXJhaWUifQ.MEUCIQCcggiCG4X2Bb3xVow3dNk-7NBglIWN8aBk0UaiAc8QqQIgP6nItWkMcnAe7LkHnI-aUroNkDR93tEWd62AvRBLXQU"

    @Test
    fun acceptsValidMintedKey() {
        val result = PreviewKeyManager.verifyKey(validKey)
        assertTrue(result is PreviewKeyManager.VerifyResult.Valid)
        val key = (result as PreviewKeyManager.VerifyResult.Valid).key
        assertEquals("TMLP-001", key.keyId)
        assertEquals("@Khuraie", key.label)
        assertEquals(0L, key.expiresAtEpochSec)
    }

    @Test
    fun rejectsTamperedPayloadOrSignature() {
        val tamperedPayload = validKey.replace("VE1MUC0wMDE", "VE1MUC0wMDI")
        assertTrue(PreviewKeyManager.verifyKey(tamperedPayload) is PreviewKeyManager.VerifyResult.Invalid)
        val tamperedSig = validKey.dropLast(2) + "AA"
        assertTrue(PreviewKeyManager.verifyKey(tamperedSig) is PreviewKeyManager.VerifyResult.Invalid)
        assertTrue(PreviewKeyManager.verifyKey("TMLP-FAKE-KEY") is PreviewKeyManager.VerifyResult.Invalid)
    }

    @Test
    fun rejectsRevokedKeyId() {
        val result = PreviewKeyManager.verifyKey(validKey, revokedKeyIds = setOf("TMLP-001"))
        assertTrue(result is PreviewKeyManager.VerifyResult.Invalid)
        assertTrue((result as PreviewKeyManager.VerifyResult.Invalid).revoked)
    }
}
