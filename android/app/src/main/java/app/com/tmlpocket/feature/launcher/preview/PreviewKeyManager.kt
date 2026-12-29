package app.com.tmlpocket.feature.launcher.preview

import android.content.Context
import android.provider.Settings
import app.com.tmlpocket.BuildConfig
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Online preview-key gate.
 *
 * Keys are opaque, high-entropy TMLP-PV tokens issued by the tML Discord bot to one accepted
 * tester. They are NOT signed certificates and there is no offline bypass: the Worker checks
 * the SHA-256 hash against D1 and reports whether the key is active or revoked. The first valid
 * online check binds the key to this device (a hashed, app-scoped Android ID); other devices
 * presenting the same copied key get device_mismatch and stay locked.
 *
 * The raw token is kept only in private SharedPreferences so the app can re-check it on later
 * launches. [VerifiedKey] in memory is set only after a successful online validation in this
 * process, so a revoked or unverified stored token never unlocks the launcher at startup.
 */
internal object PreviewKeyManager {
    private const val PREFS_NAME = "preview_channel_gate"
    private const val KEY_SAVED_ONLINE_TOKEN = "online_preview_key"
    // Retired offline ECDSA token from earlier preview builds; removed on sight.
    private const val LEGACY_OFFLINE_TOKEN = "signed_key_token"

    const val VALIDATE_URL = "https://tml-bot.giancedeic.workers.dev/api/preview/validate"
    const val STABLE_PACKAGE = "app.com.tmlpocket"
    const val PREVIEW_PACKAGE = "app.com.tmlpocket.preview"

    private const val CONNECT_TIMEOUT_MS = 7_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_RESPONSE_BYTES = 8 * 1024
    private val KEY_PATTERN = Regex("^TMLP-PV-[A-Za-z0-9_-]{32}$")
    private const val DEVICE_ID_PREFIX = "dv1-"
    private const val DEVICE_ID_CONTEXT = "tmlp-preview-device-v1:"

    @Volatile private var cachedDeviceId: String? = null

    data class VerifiedKey(
        val keyId: String,
        val label: String,
        val expiresAtEpochSec: Long = 0L,
    ) {
        val displayLabel: String get() = label.ifBlank { keyId }
    }

    sealed class VerifyResult {
        data class Valid(val key: VerifiedKey) : VerifyResult()

        /**
         * @param keepStoredKey true for temporary network/server failures: keep the saved token
         *   so a later retry can succeed. Revoked/invalid keys always clear the saved token.
         * @param revoked true when the Worker explicitly reported the key as revoked.
         */
        data class Invalid(
            val reason: String,
            val keepStoredKey: Boolean = false,
            val revoked: Boolean = false,
        ) : VerifyResult()
    }

    @Volatile private var sessionToken: String? = null
    @Volatile private var sessionVerified: VerifiedKey? = null

    fun normalizeKey(rawInput: String): String = rawInput.trim().replace(Regex("\\s+"), "")

    fun isWellFormedKey(normalizedKey: String): Boolean = KEY_PATTERN.matches(normalizedKey)

    /**
     * Stable opaque device identifier sent with online validation. Derived from Android's
     * app-signing-key-scoped ANDROID_ID; the raw ID is never sent or stored. Survives normal
     * updates/reinstalls with the same signing key, changes after factory reset (staff can revoke
     * and the tester can reapply).
     */
    internal fun deriveDeviceId(rawAndroidId: String): String? {
        val cleaned = rawAndroidId.trim()
        if (cleaned.isEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((DEVICE_ID_CONTEXT + cleaned).toByteArray(Charsets.UTF_8))
        return DEVICE_ID_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    internal fun deviceId(context: Context): String? {
        cachedDeviceId?.let { return it }
        val androidId = runCatching {
            Settings.Secure.getString(context.applicationContext.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull() ?: return null
        return deriveDeviceId(androidId)?.also { cachedDeviceId = it }
    }

    internal fun readBoundedUtf8(stream: java.io.InputStream?, maxBytes: Int = MAX_RESPONSE_BYTES): String {
        if (stream == null) return ""
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(1024)
        var total = 0
        stream.use { input ->
            while (total < maxBytes) {
                val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun storedToken(context: Context): String? {
        val p = prefs(context)
        if (p.contains(LEGACY_OFFLINE_TOKEN)) {
            // Old TMLP1 signed tokens are no longer accepted after switching to online keys.
            p.edit().remove(LEGACY_OFFLINE_TOKEN).apply()
        }
        return p.getString(KEY_SAVED_ONLINE_TOKEN, null)?.takeIf { it.isNotBlank() }
    }

    fun hasStoredKey(context: Context): Boolean = storedToken(context) != null

    /** Only returns a key that was validated online in this app process. */
    fun currentVerifiedKey(context: Context): VerifiedKey? {
        val token = storedToken(context) ?: return null
        return if (token == sessionToken) sessionVerified else null
    }

    fun isUnlocked(context: Context): Boolean = currentVerifiedKey(context) != null

    private fun markVerified(token: String, key: VerifiedKey) {
        sessionToken = token
        sessionVerified = key
    }

    private fun clearSession() {
        sessionToken = null
        sessionVerified = null
    }

    internal fun resetSessionForTests() = clearSession()

    fun lock(context: Context) {
        prefs(context).edit()
            .remove(KEY_SAVED_ONLINE_TOKEN)
            .remove(LEGACY_OFFLINE_TOKEN)
            .apply()
        clearSession()
    }

    /**
     * Validates a newly entered key online. The token is saved only after the server says it is
     * active for an unrevoked key. Errors are English localization keys translated via ui.t().
     */
    suspend fun unlock(context: Context, rawInput: String): VerifyResult {
        val cleaned = normalizeKey(rawInput)
        if (cleaned.isEmpty()) return VerifyResult.Invalid("Enter a tester key first")
        if (!isWellFormedKey(cleaned)) return VerifyResult.Invalid("Invalid tester key format")

        val result = validateRemote(context, cleaned)
        if (result is VerifyResult.Valid) {
            prefs(context).edit()
                .putString(KEY_SAVED_ONLINE_TOKEN, cleaned)
                .remove(LEGACY_OFFLINE_TOKEN)
                .apply()
            markVerified(cleaned, result.key)
        }
        return result
    }

    /**
     * Re-checks the saved key with the Worker. Call at preview startup and periodically/refresh.
     * A temporary network failure leaves the saved token intact but does not mark the session
     * unlocked; an explicit invalid/revoked/expired result locks and removes the saved token.
     */
    suspend fun validateStored(context: Context): VerifyResult {
        val token = storedToken(context)
            ?: return VerifyResult.Invalid("Enter a tester key first")
        val result = validateRemote(context, token)
        when (result) {
            is VerifyResult.Valid -> markVerified(token, result.key)
            is VerifyResult.Invalid -> {
                // Temporary failures keep the saved token (and any already-verified session)
                // for retry; only an explicit invalid/revoked/expired answer locks the gate.
                if (!result.keepStoredKey) lock(context)
            }
        }
        return result
    }

    private suspend fun validateRemote(context: Context, key: String): VerifyResult = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val url = URL(VALIDATE_URL)
            if (!url.protocol.equals("https", ignoreCase = true)) {
                return@withContext VerifyResult.Invalid("Could not reach the verification server. Check your connection and try again.", keepStoredKey = true)
            }
            connection = (url.openConnection() as? HttpURLConnection)
                ?: return@withContext VerifyResult.Invalid("Could not reach the verification server. Check your connection and try again.", keepStoredKey = true)
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.useCaches = false
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "tML-Pocket-Launcher/${BuildConfig.VERSION_NAME}")

            val deviceId = deviceId(context)
                ?: return@withContext VerifyResult.Invalid("Could not read device identifier. Check system settings and try again.", keepStoredKey = true)
            val payload = JSONObject()
                .put("key", key)
                .put("deviceId", deviceId)
                .put("appVersion", BuildConfig.VERSION_NAME)
                .toString()
                .toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = readBoundedUtf8(stream, MAX_RESPONSE_BYTES)
            if (code == HttpURLConnection.HTTP_OK) {
                return@withContext parseValidationResponse(text)
            }
            if (code == 400) {
                return@withContext parseValidationErrorStatus(text)
            }
            return@withContext VerifyResult.Invalid("Could not reach the verification server. Check your connection and try again.", keepStoredKey = true)
        } catch (_: Throwable) {
            VerifyResult.Invalid("Could not reach the verification server. Check your connection and try again.", keepStoredKey = true)
        } finally {
            connection?.disconnect()
        }
    }

    internal fun parseValidationErrorStatus(text: String): VerifyResult {
        val temporary = VerifyResult.Invalid("Could not reach the verification server. Check your connection and try again.", keepStoredKey = true)
        return try {
            val status = JSONObject(text).optString("status")
            if (status == "invalid") VerifyResult.Invalid("Invalid tester key format") else temporary
        } catch (_: Throwable) {
            temporary
        }
    }

    internal fun parseValidationResponse(text: String): VerifyResult {
        val unavailable = VerifyResult.Invalid("Could not reach the verification server. Check your connection and try again.", keepStoredKey = true)
        return try {
            val json = JSONObject(text)
            val status = json.optString("status")
            if (json.optBoolean("valid", false)) {
                val keyId = json.optString("keyId").trim()
                val label = json.optString("label").trim()
                if (status != "active" || keyId.isEmpty()) {
                    unavailable
                } else {
                    VerifyResult.Valid(VerifiedKey(keyId = keyId, label = label))
                }
            } else when (status) {
                "revoked" -> VerifyResult.Invalid("This tester key has been revoked", revoked = true)
                "expired" -> VerifyResult.Invalid("This tester key has expired")
                "invalid" -> VerifyResult.Invalid("Tester key is invalid or has been reset")
                "device_mismatch" -> VerifyResult.Invalid("This tester key is bound to another device. Contact staff to revoke it and reapply.")
                "device_required" -> VerifyResult.Invalid("This tester key requires device verification. Update the Preview build and try again.", keepStoredKey = true)
                "invalid_device" -> VerifyResult.Invalid("Invalid device identifier. Unable to verify the tester key.")
                else -> unavailable
            }
        } catch (_: Throwable) {
            unavailable
        }
    }
}
