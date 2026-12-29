package app.com.tmlpocket.feature.launcher

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateApkCacheTest {
    @Test fun listsCachedUpdateApksAndIgnoresOtherCacheSubdirectories() {
        val cacheDir = Files.createTempDirectory("tml-cache-test-").toFile()
        try {
            val launcherUpdates = File(cacheDir, "launcher-updates").apply { mkdirs() }
            val apkUpdates = File(cacheDir, "apk-updates").apply { mkdirs() }
            val unrelated = File(cacheDir, "steam-details").apply { mkdirs() }

            val a = File(launcherUpdates, "update-a.apk").apply { writeBytes(ByteArray(128)) }
            val b = File(apkUpdates, "update-b.apk").apply { writeBytes(ByteArray(256)) }
            File(unrelated, "details.json").writeText("{}")

            val found = LauncherController.updateApkCacheFiles(cacheDir).map { it.name }.sorted()
            assertEquals(listOf(a.name, b.name), found)
            assertEquals(384L, LauncherController.updateApkCacheFiles(cacheDir).sumOf { it.length() })
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
