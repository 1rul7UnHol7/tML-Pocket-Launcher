package app.com.tmlpocket.feature.launcher.preview

import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewCrashUploaderTest {
    @Test
    fun buildsDefaultReleaseTagWithoutDoubleSuffix() {
        assertEquals("0.2.2-beta.1", PreviewCrashUploader.defaultReleaseTag("0.2.2-beta.1"))
        assertEquals("0.2.2-beta.2", PreviewCrashUploader.defaultReleaseTag(" 0.2.2-beta.2 "))
        assertEquals("0.2.1.55-preview", PreviewCrashUploader.defaultReleaseTag("0.2.1.55"))
        assertEquals("0.2.1.55-preview", PreviewCrashUploader.defaultReleaseTag("0.2.1.55-preview"))
    }

    @Test
    fun sanitizesFilenamesSafely() {
        assertEquals("tML-crash-abc_1.zip", PreviewCrashUploader.sanitizeFilename("tML-crash-abc 1.zip"))
        assertEquals(".._.._etc_passwd", PreviewCrashUploader.sanitizeFilename("../../etc/passwd"))
        assertEquals("tML-crash.zip", PreviewCrashUploader.sanitizeFilename(""))
    }

    @Test
    fun buildsValidMultipartPayloadWithFieldsAndFileBytes() {
        val tmp = File.createTempFile("tml-upload-test-", ".zip")
        try {
            tmp.writeText("PK\u0003\u0004dummy-zip-payload")
            val out = ByteArrayOutputStream()
            PreviewCrashUploader.writeMultipartBody(
                out = out,
                boundary = "TestBoundary123",
                fields = linkedMapOf(
                    "key" to "TMLP-PV-" + "A".repeat(32),
                    "deviceId" to "dv1-" + "B".repeat(43),
                    "note" to "Crashed entering world",
                    "empty" to "",
                ),
                fileFieldName = "file",
                fileName = "tML-crash-test.zip",
                fileContentType = "application/zip",
                file = tmp,
            )
            val text = out.toString(Charsets.UTF_8.name())
            assertTrue(text.contains("--TestBoundary123\r\nContent-Disposition: form-data; name=\"key\""))
            assertTrue(text.contains("Crashed entering world"))
            assertTrue(!text.contains("name=\"empty\""))
            assertTrue(text.contains("filename=\"tML-crash-test.zip\""))
            assertTrue(text.contains("dummy-zip-payload"))
            assertTrue(text.endsWith("--TestBoundary123--\r\n"))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun parsesWorkerSuccessAndErrorResponses() {
        val ok = PreviewCrashUploader.parseUploadResponse(
            200,
            """{"ok":true,"reportNo":7,"caseCode":"LV-AB12CD","verdict":"Out of Memory","suggestion":"Enable ASTC","vaultUrl":"https://tml-bot.giancedeic.workers.dev/vault#LV-AB12CD"}""",
        )
        assertTrue(ok is PreviewCrashUploader.UploadResult.Success)
        val s = ok as PreviewCrashUploader.UploadResult.Success
        assertEquals(7, s.reportNo)
        assertEquals("LV-AB12CD", s.caseCode)
        assertEquals("Out of Memory", s.verdict)
        assertEquals("Enable ASTC", s.suggestion)

        val tooBig = PreviewCrashUploader.parseUploadResponse(413, "")
        assertTrue(tooBig is PreviewCrashUploader.UploadResult.Failure)
        assertTrue((tooBig as PreviewCrashUploader.UploadResult.Failure).reason.contains("12 MB"))

        val rateLimited = PreviewCrashUploader.parseUploadResponse(429, """{"ok":false,"error":"Please wait 15s"}""")
        assertTrue(rateLimited is PreviewCrashUploader.UploadResult.Failure)
        assertEquals("Please wait 15s", (rateLimited as PreviewCrashUploader.UploadResult.Failure).reason)

        val unauthorized = PreviewCrashUploader.parseUploadResponse(403, """{"ok":false,"error":"Device mismatch"}""")
        assertTrue(unauthorized is PreviewCrashUploader.UploadResult.Failure)
        assertEquals("Device mismatch", (unauthorized as PreviewCrashUploader.UploadResult.Failure).reason)
    }
}
