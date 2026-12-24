package app.com.tmlpocket.feature.stores

import java.net.URLDecoder

/** One login attempt. WebView can report the same redirect through several main-thread callbacks. */
internal class GogLoginCallback(
    initialQuery: String?,
    private val fail: () -> Unit,
    private val complete: (String) -> Unit,
) {
    private val expectedState = initialQuery.singleValue("state")
    private var delivered = false

    fun receive(query: String?) {
        if (delivered) return
        delivered = true
        if (expectedState == null || query.singleValue("state") != expectedState) return fail()
        val code = query.singleValue("code") ?: return fail()
        if (code.length > 8192) return fail()
        complete(code)
    }
}

// Split before decoding so escaped delimiters stay in the value. Decode names too,
// otherwise a second spelling such as st%61te would bypass the duplicate check.
private fun String?.singleValue(name: String): String? {
    if (this == null) return null
    var value: String? = null
    try {
        for (field in splitToSequence('&')) {
            if (URLDecoder.decode(field.substringBefore('='), "UTF-8") != name) continue
            if (value != null) return null
            value = URLDecoder.decode(field.substringAfter('=', ""), "UTF-8")
        }
    } catch (_: IllegalArgumentException) {
        return null
    }
    return value?.takeIf { it.isNotBlank() }
}
