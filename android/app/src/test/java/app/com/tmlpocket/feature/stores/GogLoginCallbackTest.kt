package app.com.tmlpocket.feature.stores

import org.junit.Assert.assertEquals
import org.junit.Test

class GogLoginCallbackTest {
    private fun results(initial: String?, vararg redirects: String?): List<String?> {
        val results = mutableListOf<String?>()
        val callback = GogLoginCallback(initial, { results.add(null) }, { results.add(it) })
        redirects.forEach(callback::receive)
        return results
    }

    @Test fun validCallbackDecodesValuesOnce() {
        val initial = "redirect_uri=https%3A%2F%2Fembed.gog.com%2Fon_login_success%3Forigin%3Dclient&state=a%2Bb"
        val query = "origin=client&code=c%2Bd%3D%26%2520&state=a%2Bb"
        assertEquals(listOf("c+d=&%20"), results(initial, query))
    }

    @Test fun requiresOneNonblankStateOnBothSides() {
        val valid = "state=attempt"
        for (bad in listOf(null, "", "other=x", "state", "state=", "state=++", "state=%09",
            "state=attempt&state=attempt", "state=attempt&state=other", "st%61te=other&state=attempt",
            "state=attempt&state", "state=attempt&st%61te=", "state=%ZZ")) {
            assertEquals(listOf(null), results(bad, "$valid&code=c"))
            assertEquals(listOf(null), results(valid, "code=c&$bad"))
            assertEquals(listOf(null), results(bad, "code=c&$bad"))
        }
        assertEquals(listOf(null), results(valid, null))
    }

    @Test fun mismatchedStateIsNeverTrimmedOrCaseFolded() {
        for (state in listOf("old", "Attempt", "attempt+", "%20attempt", "attempt%26code%3Dx")) {
            assertEquals(listOf(null), results("state=attempt", "code=c&state=$state"))
        }
    }

    @Test fun requiresOneUsableCodeWithinExistingLimit() {
        for (bad in listOf("", "code", "code=", "code=%20", "code=%", "code=a&code=b",
            "code=a&%63ode=b", "code=" + "c".repeat(8193))) {
            assertEquals(listOf(null), results("state=s", "state=s&$bad"))
        }
        val limit = "c".repeat(8192)
        assertEquals(listOf(limit), results("state=s", "state=s&code=$limit"))
    }

    @Test fun onlyFirstCallbackCanCompleteOrFailAnAttempt() {
        val good = "code=c&state=one"
        val bad = "code=other&state=two"
        assertEquals(listOf("c"), results("state=one", good, good, bad, good))
        assertEquals(listOf(null), results("state=one", bad, good))
        assertEquals(listOf(null), results("state=two", good))
        assertEquals(listOf("other"), results("state=two", bad))
    }

    @Test fun marksAttemptDeliveredBeforeCallingOut() {
        var count = 0
        lateinit var callback: GogLoginCallback
        callback = GogLoginCallback("state=s", { error("unexpected failure") }) {
            count++
            if (count == 1) callback.receive("state=s&code=other")
        }
        callback.receive("state=s&code=first")
        assertEquals(1, count)
    }
}
