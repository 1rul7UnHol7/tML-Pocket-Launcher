package app.com.tmlpocket.feature.releases

import android.content.Context
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

internal object PreviewKeyManager {
    private const val PREFS_NAME = "preview_channel_gate"
    private const val KEY_RAW_TOKEN = "signed_key_token"
    private const val KEY_REVOKED_IDS = "revoked_key_ids"
    private const val PREFIX = "TMLP1"

    // Public ECDSA P-256 SPKI DER key ONLY (private signing key stays strictly outside git).
    private const val PUBLIC_KEY_SPKI_B64 =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEkCqzna47UvZ/h/ziU3k17lNHuyYalSD/VqCgB8Iq9Jxz+GnZ559fppxg7wD4b8HDy2v0ZihlcIF8wvfHg7U0mg=="

    const val STABLE_PACKAGE = "app.com.tmlpocket"
    const val PREVIEW_PACKAGE = "app.com.tmlpocket.preview"

    data class VerifiedKey(
        val keyId: String,
        val label: String,
        val expiresAtEpochSec: Long,
    ) {
        val displayLabel: String get() = label.ifBlank { keyId }
    }

    sealed class VerifyResult {
        data class Valid(val key: VerifiedKey) : VerifyResult()
        data class Invalid(val reason: String) : VerifyResult()
    }

    private val publicKey: PublicKey by lazy {
        val der = Base64.getDecoder().decode(PUBLIC_KEY_SPKI_B64)
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der))
    }

    private val keyIdRegex = Regex("\"k\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
    private val labelRegex = Regex("\"l\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
    private val expRegex = Regex("\"e\"\\s*:\\s*([0-9]+)")

    fun verifyKey(
        rawInput: String,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
        revokedKeyIds: Set<String> = emptySet(),
    ): VerifyResult {
        val cleaned = rawInput.trim().replace(Regex("\\s+"), "")
        if (cleaned.isEmpty()) return VerifyResult.Invalid("请输入测试密钥")
        val parts = cleaned.split('.')
        if (parts.size != 3 || parts[0] != PREFIX) {
            return VerifyResult.Invalid("测试密钥格式无效")
        }
        val payloadBytes = runCatching { Base64.getUrlDecoder().decode(parts[1]) }.getOrNull()
            ?: return VerifyResult.Invalid("测试密钥数据损坏")
        val sigBytes = runCatching { Base64.getUrlDecoder().decode(parts[2]) }.getOrNull()
            ?: return VerifyResult.Invalid("测试密钥签名损坏")

        val validSig = runCatching {
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(publicKey)
            verifier.update(payloadBytes)
            verifier.verify(sigBytes)
        }.getOrDefault(false)
        if (!validSig) return VerifyResult.Invalid("测试密钥签名校验失败")

        val payloadText = String(payloadBytes, StandardCharsets.UTF_8)
        val keyId = keyIdRegex.find(payloadText)?.groupValues?.get(1)?.let(::unescapeJson).orEmpty()
        if (keyId.isBlank()) return VerifyResult.Invalid("测试密钥缺少编号")
        val label = labelRegex.find(payloadText)?.groupValues?.get(1)?.let(::unescapeJson).orEmpty()
        val exp = expRegex.find(payloadText)?.groupValues?.get(1)?.toLongOrNull() ?: 0L

        if (exp > 0L && nowEpochSec > exp) {
            return VerifyResult.Invalid("此测试密钥已过期")
        }
        if (keyId in revokedKeyIds) {
            return VerifyResult.Invalid("此测试密钥已被吊销")
        }
        return VerifyResult.Valid(VerifiedKey(keyId = keyId, label = label, expiresAtEpochSec = exp))
    }

    private fun unescapeJson(s: String): String =
        s.replace("\\\"", "\"").replace("\\\\", "\\")

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun storedRevokedIds(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_REVOKED_IDS, emptySet()).orEmpty()

    fun currentVerifiedKey(context: Context): VerifiedKey? {
        val token = prefs(context).getString(KEY_RAW_TOKEN, null) ?: return null
        val result = verifyKey(token, revokedKeyIds = storedRevokedIds(context))
        return (result as? VerifyResult.Valid)?.key
    }

    fun isUnlocked(context: Context): Boolean = currentVerifiedKey(context) != null

    fun unlock(context: Context, rawInput: String): VerifyResult {
        val cleaned = rawInput.trim().replace(Regex("\\s+"), "")
        val result = verifyKey(cleaned, revokedKeyIds = storedRevokedIds(context))
        if (result is VerifyResult.Valid) {
            prefs(context).edit().putString(KEY_RAW_TOKEN, cleaned).apply()
        }
        return result
    }

    fun lock(context: Context) {
        prefs(context).edit().remove(KEY_RAW_TOKEN).apply()
    }

    /**
     * Merges remote revoked key IDs from GitHub releases and re-locks if the active key is revoked.
     * Returns true if an active key was revoked and locked.
     */
    fun applyRevocations(context: Context, remoteRevoked: Set<String>): Boolean {
        if (remoteRevoked.isEmpty()) return false
        val p = prefs(context)
        val merged = (p.getStringSet(KEY_REVOKED_IDS, emptySet()).orEmpty() + remoteRevoked)
        p.edit().putStringSet(KEY_REVOKED_IDS, merged).apply()
        val token = p.getString(KEY_RAW_TOKEN, null) ?: return false
        val verified = verifyKey(token, revokedKeyIds = emptySet()) as? VerifyResult.Valid ?: return false
        if (verified.key.keyId in merged) {
            p.edit().remove(KEY_RAW_TOKEN).apply()
            return true
        }
        return false
    }
}
