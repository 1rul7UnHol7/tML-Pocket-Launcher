package app.com.tmlpocket.feature.installation.domain

import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MobileContentTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun selectedEditionControlsTheVersionAndInitializationState() {
        val installer = GamePackageInstaller(temporary.root, PackageZipReader.COMMONS)
        val editions = MobileTerrariaChannel.entries.mapIndexed { index, channel ->
            MobilePackage(channel.packageName, "1.4.4.$index", "source:$index:12")
        }
        installer.selectMobilePackage(editions.last().packageName)
        val status = installer.launcherStatus(null, editions)
        assertEquals(editions.last().packageName, status.getString("androidPackage"))
        assertEquals(editions.last().version, status.getString("terraria"))
        assertTrue(status.getBoolean("androidNeedsInitialization"))
        assertFalse(status.getBoolean("ready"))
        assertTrue(installer.launcherStatus(null, emptyList()).isNull("terraria"))
    }

    @Test fun profileRequiresSourceSchemaAndDigest() {
        val report = JSONObject().put("source_apk", "apk").put("texture_cache_schema", MobileContent.CACHE_SCHEMA)
            .put("texture_profile", "digest")
        assertTrue(MobileContent.matchesProfile(report, "apk") { "digest" })
        assertFalse(MobileContent.matchesProfile(report, "apk") { "changed" })
        assertFalse(MobileContent.matchesProfile(report, "other") { error("wrong source") })
        report.remove("texture_cache_schema")
        assertFalse(MobileContent.matchesProfile(report, "apk") { error("missing schema") })
    }

    @Test fun peCompatibilityRequiresShadersAndEveryDeclaredTexture() {
        val root = temporary.newFolder("pe")
        val content = temporary.newFolder("tml")
        val report = File(root, "conversion-report.json")
        report.writeText("""{"tml_textures":["Images/test.xnb"]}""")
        for (name in listOf("PixelShader.xnb", "ScreenShader.xnb", "TileShader.xnb")) {
            File(content, name).writeBytes(ByteArray(11))
        }
        fun compatible() = supportsTerrariaContent(TerrariaSource.ANDROID, root, content)
        assertFalse(compatible())
        File(content, "Images").mkdir()
        File(content, "Images/test.xnb").writeBytes(ByteArray(11))
        assertTrue(compatible())
        report.writeText("""{"tml_textures":["Images/../PixelShader.xnb"]}""")
        assertFalse(compatible())
        report.writeText("{}")
        assertTrue(compatible())
        File(content, "TileShader.xnb").delete()
        assertFalse(compatible())
        assertTrue(supportsTerrariaContent(TerrariaSource.GOG, root, content))
    }
}
