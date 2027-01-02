package app.com.tmlpocket.feature.stores.deck

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeckPlayMonitorTest {
    @get:Rule val folder = TemporaryFolder()
    private val start = "[2026-12-25 15:39:56] GameAction [AppID 1281930, ActionID 1] : " +
        "LaunchApp changed task to CheckShaderDepotManifest with \"\"\r\n"
    private val shaders = start.replace("CheckShaderDepotManifest", "ProcessingShaderCache")

    @Test
    fun onlyCompleteTmlLaunchesFromThisSessionCanTriggerPlay() {
        val file = folder.newFile().apply { writeText(start + shaders + start) }
        val events = SteamPlayEvents(file)
        assertFalse(events.readNewLines())
        file.appendText(shaders + (start + shaders).replace("1281930", "105600"))
        assertFalse(events.readNewLines())
        file.appendText(start.replace("LaunchApp", "UpdateApp") + start.take(42))
        assertFalse(events.readNewLines())
        file.appendText(start.drop(42))
        assertTrue(events.readNewLines())
        file.appendText(shaders)
        assertFalse(events.readNewLines())
    }

    @Test
    fun onlineLaunchWaitsUntilTheShaderStage() {
        val file = folder.newFile()
        val events = SteamPlayEvents(file, online = true)
        file.appendText(start + start.replace("CheckShaderDepotManifest", "SynchronizingCloud"))
        assertFalse(events.readNewLines())
        file.appendText(shaders.replace("1281930", "105600"))
        assertFalse(events.readNewLines())
        file.appendText(shaders)
        assertTrue(events.readNewLines())
        assertFalse(events.readNewLines())
    }

    @Test
    fun rotationDoesNotReplayOldLaunchesAndLargeWritesAreBounded() {
        val file = folder.newFile().apply { writeText("x".repeat(9000)) }
        val events = SteamPlayEvents(file)
        file.writeText(start + shaders)
        assertTrue(events.readNewLines())
        file.writeText(start)
        assertFalse(events.readNewLines(replaced = true))
        file.appendText(start + "x".repeat(10000) + "\n" + shaders)
        assertFalse(events.readNewLines())
        file.appendText(start + shaders)
        assertTrue(events.readNewLines())
    }
}
