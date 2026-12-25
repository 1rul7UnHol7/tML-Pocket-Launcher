package app.com.tmlpocket.feature.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTransferTest {
    private val sampleDevice = SettingsTransfer.DeviceCapabilities(
        is64Bit = true,
        safeMaxHeapLimitMiB = 6144,
        availableCpuIds = setOf(0, 1, 2, 3, 4, 5, 6, 7),
        kgslAvailable = true,
        availableRenderers = setOf("native", "vulkan"),
        customVulkanSupported = true,
        installedVulkanDrivers = setOf("turnip-custom-1"),
        supportedDotnetRuntimes = setOf("10", "11"),
        installedDotnetRuntimes = setOf("10"),
        downloadableDotnetRuntimes = setOf("10", "11"),
        recommendedEngineTier = "mid",
    )

    private fun samplePreferences(): JSONObject = JSONObject()
        .put("performanceProfile", "high")
        .put("dotnetRuntime", "11")
        .put("componentRuntime", "11")
        .put("gameCores", "4,5,6,7")
        .put("steadyCores", true)
        .put("adpfEnabled", false)
        .put("gpuHighClock", true)
        .put("managedMemoryMode", "balanced")
        .put("managedHeapLimitMiB", 4096)
        .put("swappyEnabled", true)
        .put("modLoadFastPath", true)
        .put("backgroundModLoading", false)
        .put("customResolutionEnabled", true)
        .put("customResolutionWidth", 1600)
        .put("customResolutionHeight", 720)
        .put("keepAspectRatio", true)
        .put("worldUpscaleFilter", "smooth")
        .put("gameFrameRateCap", 120)
        .put("highRefreshRate", true)
        .put("rendererPlugin", "dev.tml.renderer.angle:angle")
        .put("fna3dVersion", "current")
        .put("vulkanDriver", "system")
        .put("textureMemorySaving", true)
        .put("textureOriginalsOnDisk", true)
        .put("shaderLowPrecision", true)
        .put("glesDiscardTargets", true)

    @Test
    fun ultraEffectsRoundTripWithSeparateWorldScaleAndIndependentCpuSettings() {
        val prefs = samplePreferences()
            .put("performanceProfile", "custom")
            .put("perfCustomCpu", "ultra")
            .put("perfCustomAdpf", "off")
            .put("perfCustomThermal", "balanced")
            .put("perfCustomGc", "high")
            .put("decoupledWorldScale", true)
            .put("dynamicResolutionScale", true)
            .put("uiResolutionPercent", 75)
        val effects = EngineEffectsConfig.preset("ultra")
        val exported = SettingsTransfer.exportPreset(prefs, effects, mobilePerfEnabled = true)
        val plan = SettingsTransfer.parseImport(exported.json, sampleDevice)
        assertEquals("ultra", plan.tier)
        for (key in listOf("performanceProfile", "perfCustomCpu", "perfCustomAdpf", "perfCustomThermal",
            "perfCustomGc", "decoupledWorldScale", "dynamicResolutionScale", "uiResolutionPercent")) {
            assertEquals(key, prefs.get(key), plan.preferencesPatch.get(key))
        }
        assertFalse(plan.cpuUsageApplied)
        val modified = JSONObject(exported.json)
        modified.getJSONObject("performance").put("perfCustomCpu", "invalid")
        modified.getJSONObject("rendering").put("uiResolutionPercent", 125)
        val imported = SettingsTransfer.parseImport(modified.toString(), sampleDevice).preferencesPatch
        assertFalse(imported.has("perfCustomCpu"))
        assertEquals(100, imported.getInt("uiResolutionPercent"))
        modified.getJSONObject("rendering").put("uiResolutionPercent", 25)
        val floored = SettingsTransfer.parseImport(modified.toString(), sampleDevice).preferencesPatch
        assertEquals(30, floored.getInt("uiResolutionPercent"))
    }

    @Test
    fun nonAdrenoCustomVulkanAllowsImportedDriverButFallsBackTurnipToSystem() {
        val maliDevice = sampleDevice.copy(
            customVulkanSupported = true,
            bundledTurnipSupported = false,
            installedVulkanDrivers = setOf("panvk-custom-1"),
        )
        val effects = EngineEffectsConfig.preset("mid").put("tier", "mid")
        val turnipExport = SettingsTransfer.exportPreset(
            samplePreferences().put("vulkanDriver", "turnip"), effects, mobilePerfEnabled = true,
        )
        val turnipPlan = SettingsTransfer.parseImport(turnipExport.json, maliDevice)
        assertEquals("system", turnipPlan.preferencesPatch.optString("vulkanDriver"))
        assertTrue("vulkan-driver-fallback" in turnipPlan.notes)

        val panvkExport = SettingsTransfer.exportPreset(
            samplePreferences().put("vulkanDriver", "panvk-custom-1"), effects, mobilePerfEnabled = true,
        )
        val panvkPlan = SettingsTransfer.parseImport(panvkExport.json, maliDevice)
        assertEquals("panvk-custom-1", panvkPlan.preferencesPatch.optString("vulkanDriver"))
        assertFalse("vulkan-driver-fallback" in panvkPlan.notes)
    }

    @Test
    fun recreatedExportUsesOriginalPresetOnce() {
        val effects = EngineEffectsConfig.preset("high").put("tier", "high")
        val preset = SettingsTransfer.exportPreset(samplePreferences(), effects, mobilePerfEnabled = true)
        val original = SettingsTransfer.PendingExport().apply { json = preset.json }
        val restored = SettingsTransfer.PendingExport().apply { json = original.forSavedState() }

        assertEquals(preset.json, restored.consume { error("Should keep the original snapshot") })
        assertNull(restored.forSavedState())
        assertEquals("new preset", restored.consume { "new preset" })
    }

    @Test
    fun largePresetStaysIntactInMemoryAndRegeneratesAfterRecreation() {
        val large = "x".repeat(16_384)
        val original = SettingsTransfer.PendingExport().apply { json = large }
        val restored = SettingsTransfer.PendingExport().apply { json = original.forSavedState() }
        assertNull(restored.json)
        assertEquals(large, original.consume { error("Should keep the in-memory snapshot") })
        assertEquals(large, restored.consume { large })
    }

    @Test(expected = IllegalStateException::class)
    fun missingSnapshotPropagatesRegenerationFailureToTheWriter() {
        SettingsTransfer.PendingExport().consume { error("Settings unavailable") }
    }

    @Test
    fun builtInTiersSavePerformanceProfileAndDeferMissingAngleAndDotnetWithoutTouchingCpuCores() {
        for (tier in EngineEffectsConfig.TIERS) {
            val effects = EngineEffectsConfig.preset(tier).put("tier", tier)
            val exported = SettingsTransfer.exportPreset(samplePreferences(), effects, mobilePerfEnabled = true)
            assertEquals(tier, exported.tier)

            val json = JSONObject(exported.json)
            val perf = json.getJSONObject("performance")
            assertEquals("high", perf.optString("performanceProfile"))
            assertEquals("11", perf.optString("dotnetRuntime"))
            assertEquals("11", perf.optString("componentRuntime"))
            for (cpuKey in SettingsTransfer.CPU_USAGE_FIELDS) {
                assertFalse("Tier $tier should not export $cpuKey", perf.has(cpuKey))
            }

            // Even if CPU core fields are manually injected into a Low/Mid/High JSON, import ignores them.
            perf.put("gameCores", "6,7")
            perf.put("steadyCores", true)

            val plan = SettingsTransfer.parseImport(json.toString(), sampleDevice)
            assertEquals(tier, plan.tier)
            assertFalse("Tier $tier must not apply CPU cores", plan.cpuUsageApplied)
            assertFalse(plan.preferencesPatch.has("gameCores"))
            assertFalse(plan.preferencesPatch.has("steadyCores"))

            assertEquals("high", plan.preferencesPatch.optString("performanceProfile"))
            assertEquals(false, plan.preferencesPatch.optBoolean("adpfEnabled"))
            assertEquals(true, plan.preferencesPatch.optBoolean("swappyEnabled"))
            assertEquals(true, plan.preferencesPatch.optBoolean("gpuHighClock"))
            assertEquals(120, plan.preferencesPatch.optInt("gameFrameRateCap"))
            assertEquals(1600, plan.preferencesPatch.optInt("customResolutionWidth"))
            assertEquals(true, plan.preferencesPatch.optBoolean("keepAspectRatio"))

            // Missing ANGLE and .NET 11 are deferred until auto-download succeeds.
            assertEquals("dev.tml.renderer.angle:angle", plan.pendingRendererPlugin)
            assertFalse(plan.preferencesPatch.has("rendererPlugin"))
            assertEquals("11", plan.pendingDotnetRuntime)
            assertEquals("11", plan.pendingComponentRuntime)
            assertFalse(plan.preferencesPatch.has("dotnetRuntime"))
            assertFalse(plan.preferencesPatch.has("componentRuntime"))
            assertEquals(listOf("11"), plan.missingDotnetRuntimes)
        }
    }

    @Test
    fun defaultPreferencesAreExplicitlyExportedSoImportsResetReceiverOverrides() {
        val effects = EngineEffectsConfig.preset("mid").put("tier", "mid")
        val exported = SettingsTransfer.exportPreset(JSONObject(), effects, mobilePerfEnabled = true)
        val json = JSONObject(exported.json)
        val perf = json.getJSONObject("performance")
        val rend = json.getJSONObject("rendering")

        assertEquals("balanced", perf.getString("performanceProfile"))
        assertEquals(0, perf.getInt("managedHeapLimitMiB"))
        assertEquals(true, perf.getBoolean("adpfEnabled"))
        assertEquals(true, perf.getBoolean("swappyEnabled"))
        assertEquals(false, perf.getBoolean("gpuHighClock"))
        assertEquals("native", rend.getString("rendererPlugin"))
        assertEquals(false, rend.getBoolean("keepAspectRatio"))
        assertEquals("smooth", rend.getString("worldUpscaleFilter"))
        assertEquals(60, rend.getInt("gameFrameRateCap"))
        assertEquals(true, rend.getBoolean("highRefreshRate"))
        assertFalse("Unset textureMemorySaving must be omitted so receiver auto-ASTC stays intact", rend.has("textureMemorySaving"))
        assertEquals("fast", rend.getString("glesMode"))
        assertEquals("fast", rend.getString("vulkanMode"))
        assertEquals(true, rend.getBoolean("textureOriginalsOnDisk"))
        assertEquals(false, rend.getBoolean("shaderLowPrecision"))
        assertEquals(true, rend.getBoolean("glesDiscardTargets"))
    }

    @Test
    fun missingCustomVulkanDriverFallsBackToSystemEvenWhenBundledTurnipSupported() {
        val effects = EngineEffectsConfig.preset("mid").put("tier", "mid")
        val exported = SettingsTransfer.exportPreset(
            samplePreferences().put("vulkanDriver", "custom-missing-driver-hash"),
            effects,
            mobilePerfEnabled = true,
        )
        val plan = SettingsTransfer.parseImport(exported.json, sampleDevice)
        assertEquals("system", plan.preferencesPatch.optString("vulkanDriver"))
        assertTrue("vulkan-driver-fallback" in plan.notes)
    }

    @Test
    fun glesModeAndVulkanModeRoundTripAndIgnoreInvalidValues() {
        val effects = EngineEffectsConfig.preset("mid").put("tier", "mid")
        val exported = SettingsTransfer.exportPreset(
            samplePreferences().put("glesMode", "compatible").put("vulkanMode", "compatible"),
            effects,
            mobilePerfEnabled = true,
        )
        val plan = SettingsTransfer.parseImport(exported.json, sampleDevice)
        assertEquals("compatible", plan.preferencesPatch.getString("glesMode"))
        assertEquals("compatible", plan.preferencesPatch.getString("vulkanMode"))

        val mutated = JSONObject(exported.json)
        mutated.getJSONObject("rendering")
            .put("glesMode", "bogus")
            .put("vulkanMode", "bogus")
        val badPlan = SettingsTransfer.parseImport(mutated.toString(), sampleDevice)
        assertFalse(badPlan.preferencesPatch.has("glesMode"))
        assertFalse(badPlan.preferencesPatch.has("vulkanMode"))
    }

    @Test
    fun customTierExportsAndAppliesCpuCoresAndHandlesUtf8BomAndBadTypes() {
        val customEffects = EngineEffectsConfig.preset("mid")
            .put("MaxActiveDustBudget", 950)
            .put("RenderTargetCadence", 4)
            .put("LazyTextures", false)
        val exported = SettingsTransfer.exportPreset(samplePreferences(), customEffects, mobilePerfEnabled = true)
        assertEquals("custom", exported.tier)

        val mutated = JSONObject(exported.json)
        mutated.getJSONObject("engineEffects").getJSONObject("config")
            .put("TileBatching", "not-a-bool")
            .put("LightingUpdateBudget", JSONObject.NULL)

        val installedDevice = sampleDevice.copy(
            availableRenderers = setOf("native", "vulkan", "dev.tml.renderer.angle:angle"),
            installedDotnetRuntimes = setOf("10", "11"),
        )
        val plan = SettingsTransfer.parseImport("\uFEFF" + mutated.toString(), installedDevice)
        assertEquals("custom", plan.tier)
        assertTrue(plan.cpuUsageApplied)
        assertEquals("4,5,6,7", plan.preferencesPatch.optString("gameCores"))
        assertEquals(true, plan.preferencesPatch.optBoolean("steadyCores"))
        assertEquals("dev.tml.renderer.angle:angle", plan.preferencesPatch.optString("rendererPlugin"))
        assertEquals("11", plan.preferencesPatch.optString("dotnetRuntime"))
        assertEquals("11", plan.preferencesPatch.optString("componentRuntime"))
        assertNull(plan.pendingRendererPlugin)
        assertNull(plan.pendingDotnetRuntime)
        assertNull(plan.pendingComponentRuntime)
        assertTrue(plan.missingDotnetRuntimes.isEmpty())
        assertNotNull(plan.engineEffectsPatch)
        assertEquals(950, plan.engineEffectsPatch?.optInt("MaxActiveDustBudget"))
        assertEquals(4, plan.engineEffectsPatch?.optInt("RenderTargetCadence"))
        assertEquals(false, plan.engineEffectsPatch?.optBoolean("LazyTextures"))
        assertFalse(plan.engineEffectsPatch!!.has("TileBatching"))
        assertFalse(plan.engineEffectsPatch.has("LightingUpdateBudget"))
    }

    @Test
    fun crossDeviceImportSanitizesUnsupportedCoresHeapKgslAnd32BitDotnet() {
        val customEffects = EngineEffectsConfig.preset("low").put("MaxActiveDustBudget", 777)
        val prefs = samplePreferences()
            .put("dotnetRuntime", "10")
            .put("vulkanDriver", "missing-driver-id")
            .put("managedHeapLimitMiB", 10240)
            .put("gameCores", "6,7,8,9")
        val exported = SettingsTransfer.exportPreset(prefs, customEffects, mobilePerfEnabled = true)

        val constrainedDevice = sampleDevice.copy(
            is64Bit = false,
            safeMaxHeapLimitMiB = 2048,
            availableCpuIds = setOf(0, 1, 2, 3),
            kgslAvailable = false,
            customVulkanSupported = false,
            installedVulkanDrivers = emptySet(),
            supportedDotnetRuntimes = setOf("11"),
            installedDotnetRuntimes = setOf("11"),
            downloadableDotnetRuntimes = emptySet(),
        )
        val plan = SettingsTransfer.parseImport(exported.json, constrainedDevice)
        assertEquals("system", plan.preferencesPatch.optString("vulkanDriver"))
        assertFalse(plan.preferencesPatch.has("managedHeapLimitMiB"))
        assertEquals("profile", plan.preferencesPatch.optString("gameCores"))
        assertFalse(plan.preferencesPatch.has("gpuHighClock"))
        assertFalse(plan.preferencesPatch.has("dotnetRuntime"))
        assertNull(plan.pendingDotnetRuntime)
        assertTrue(plan.missingDotnetRuntimes.isEmpty())
        assertTrue(plan.notes.isNotEmpty())
    }
}
