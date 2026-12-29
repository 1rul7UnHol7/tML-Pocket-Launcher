package app.com.tmlpocket.feature.game

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import app.com.tmlpocket.core.localization.LauncherStrings
import app.com.tmlpocket.feature.settings.LauncherSettings
import app.com.tmlpocket.feature.launcher.ui.*
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class ControlPropertiesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val token = intent.getStringExtra("session")?.takeIf { it.matches(Regex("[0-9a-f]{32}")) } ?: return finish()
        val file = File(cacheDir, "control-$token.json")
        val snapshot = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return finish()
        val launcher = LauncherSettings(this)
        val preferences = launcher.read()
        val language = launcher.localizedContext().resources.configuration.locales[0].language
        val strings = LauncherStrings(resources)
        val ui = object : ControlUi {
            override fun t(source: String) = strings.translate(language, source)
            override fun run(block: suspend () -> Unit) {
                lifecycleScope.launch {
                    try {
                        block()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Toast.makeText(this@ControlPropertiesActivity, t(e.localizedMessage.orEmpty()), Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        val metrics = resources.displayMetrics
        window.setLayout(minOf((440 * metrics.density).toInt(), metrics.widthPixels * 9 / 10), metrics.heightPixels * 4 / 5)
        setContent {
            var control by remember { mutableStateOf(snapshot.getJSONObject("control")) }
            val initialHotbar = snapshot.optJSONObject("hotbar")
            var hotbar by remember { mutableStateOf(initialHotbar) }
            val aspect = snapshot.getDouble("aspect").toFloat()
            val controlScale = snapshot.num("controlScale", 1.8f)
            val uiScale = snapshot.num("uiScale", 1f)
            val bounds = controlBounds(control, aspect, controlScale, uiScale, custom = true)
            LauncherTheme(preferences) {
                Surface {
                    Column(Modifier.fillMaxSize().padding(14.dp)) {
                        Text(ui.t("More properties"), style = MaterialTheme.typography.titleMedium)
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ControlProperties(ui, control, bounds, aspect, customSizeRatio(control, controlScale, uiScale) * minOf(1f, aspect * 9f / 16f), grouped = hotbar != null, modKeys = snapshot.optJSONArray("modKeys").storeStrings()) { control = it }
                            hotbar?.let { placement ->
                                HorizontalDivider()
                                Text(ui.t("Hotbar"))
                                val maximum = snapshot.num("maximumScale", 2f)
                                if (maximum > .5f) ControlRange(ui.t("Zoom"), placement.num("Scale", 1f), .5f..maximum) {
                                    hotbar = placement.merged("Scale" to it)
                                }
                                ControlRange(ui.t("Horizontal position"), placement.num("CenterX", .5f), 0f..1f) {
                                    hotbar = placement.merged("CenterX" to it)
                                }
                                ControlRange(ui.t("Vertical position"), placement.num("CenterY", .5f), 0f..1f) {
                                    hotbar = placement.merged("CenterY" to it)
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { finish() }) { Text(ui.t("Cancel")) }
                            TextButton(onClick = {
                                ui.run {
                                    if (control !== snapshot.getJSONObject("control") || hotbar !== initialHotbar) {
                                        val result = if (hotbar !== initialHotbar)
                                            JSONObject().put("control", control).put("hotbar", hotbar)
                                        else control
                                        withContext(Dispatchers.IO) { file.writeText(result.toString()) }
                                        setResult(RESULT_OK, Intent().putExtra("session", token))
                                    }
                                    finish()
                                }
                            }) { Text(ui.t("OK")) }
                        }
                    }
                }
            }
        }
    }
}
