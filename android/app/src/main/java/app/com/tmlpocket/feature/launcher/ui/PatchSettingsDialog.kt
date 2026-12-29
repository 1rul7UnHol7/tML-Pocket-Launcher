package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.com.tmlpocket.R
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun PatchArtwork(mod: String, data: String?, preview: String?) {
    val placeholder: @Composable () -> Unit = {
        Icon(painterResource(R.drawable.launcher_mod), null, Modifier.size(36.dp))
    }
    Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
        if (mod.isEmpty()) Image(painterResource(R.drawable.launcher_tmodloader), null, Modifier.fillMaxSize())
        else if (data?.startsWith("data:image/") == true) LibraryThumbnail(data, placeholder)
        else if (preview != null) StoreImage(preview, null, Modifier.fillMaxSize(), placeholder)
        else placeholder()
    }
}

internal fun JSONObject.hasLocalizedPatchText(): Boolean =
    optBoolean("builtin") || optString("id").startsWith("code:pocket.bosseffects.")

@Composable
internal fun PatchSettingsDialog(ui: LauncherUi, patch: JSONObject, close: () -> Unit) {
    val id = patch.getString("id")
    val builtin = patch.optBoolean("builtin")
    val code = patch.optBoolean("codePatch")
    val localize = patch.hasLocalizedPatchText()
    val legacy = !builtin && !code
    val name = patch.getString("name").let { if (localize) ui.t(it) else it }
    val fields = patch.optJSONArray("settings").objects()
    val saved = patch.optJSONObject("values") ?: JSONObject()
    val defaults = JSONObject().apply { fields.forEach { put(it.getString("key"), it.get("default")) } }
    var draft by rememberSaveable { mutableStateOf(saved.toString()) }
    val values = JSONObject(draft)
    fun change(key: String, value: Any) { draft = JSONObject(draft).put(key, value).toString() }
    val initialArgs = patch.optJSONArray("launchArguments").libraryStrings().joinToString("\n")
    var arguments by rememberSaveable { mutableStateOf(initialArgs) }
    var saving by remember { mutableStateOf(false) }
    val ready = !ui.state.optBoolean("busy") && !saving
    val instance = ui.state.getString("activeInstance")
    val dirty = arguments != initialArgs || draft != saved.toString()
    val valid = fields.all { field ->
        field.getString("type") != "integer" ||
            values.optString(field.getString("key")).toIntOrNull()?.let { it in field.getInt("min")..field.getInt("max") } == true
    }
    LauncherAlertDialog(onDismissRequest = close, title = { Text(name) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (patch.optBoolean("required")) {
                Text(ui.t(if (patch.optString("targetMod").isEmpty()) "Required" else "Fit automatically"))
            } else if (code && !patch.optBoolean("enabled")) {
                LibraryConfirm(ui,"Enable",name,ui.t("This patch runs in the game process and can access game files and saves. Do you trust its source?"),ready) {
                    ui.action("patches.toggle",params("id" to id,"enabled" to true,"revision" to patch.getString("revision")))
                }
            } else if (id != "mobile-perf") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ui.t("Enable"), Modifier.weight(1f))
                    LauncherSwitch(patch.optBoolean("enabled"), enabled = ready, onCheckedChange = {
                        ui.action("patches.toggle", params("id" to id,"enabled" to it))
                    })
                }
            }
            when (id) {
                "mobile-framerate" -> {
                    val curCap = ui.preferences.optInt("gameFrameRateCap", 60)
                    val choices = linkedMapOf<String, String>()
                    for (preset in app.com.tmlpocket.feature.settings.LauncherSettings.FRAME_RATE_CAP_PRESETS) {
                        choices[preset.toString()] = if (preset == 0) "Unlimited" else "$preset FPS"
                    }
                    if (curCap.toString() !in choices && app.com.tmlpocket.feature.settings.LauncherSettings.isValidFrameRateCap(curCap)) {
                        choices[curCap.toString()] = "$curCap FPS"
                    }
                    Choice(ui, "Game frame rate cap", curCap.toString(), choices) { ui.save("gameFrameRateCap", it.toInt()) }
                }
                "mobile-perf" -> EngineEffectsSettings(ui)
                "mobile-touch" -> InputSettings(ui)
                else -> if (patch.optBoolean("required") && fields.isEmpty()) Text(ui.t("This patch applies automatically."))
            }
            for (field in fields) {
                val key = field.getString("key")
                val label = field.getString("label").let { if (localize) ui.t(it) else it }
                when (field.getString("type")) {
                    "boolean" -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f))
                        LauncherSwitch(values.getBoolean(key), enabled = ready, onCheckedChange = { change(key,it) })
                    }
                    "integer" -> OutlinedTextField(values.optString(key), { change(key,it) }, label = { Text(label) },
                        supportingText = { Text(field.getInt("min").toString() + " – " + field.getInt("max")) },
                        modifier = Modifier.fillMaxWidth(), enabled = ready, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                    "choice" -> LibraryChoice(label, values.getString(key), field.getJSONArray("choices").libraryStrings().map { it to it }) { change(key,it) }
                }
            }
            if (legacy) OutlinedTextField(arguments, { arguments = it }, label = { Text(ui.t("Launch arguments (one per line)")) },
                modifier = Modifier.fillMaxWidth(), enabled = ready, minLines = 2)
            if (fields.isNotEmpty() || legacy) TextButton(enabled = ready, onClick = {
                draft = defaults.toString()
                if (legacy) arguments = patch.optJSONArray("defaultArguments").libraryStrings().joinToString("\n")
            }) { Text(ui.t("Restore defaults")) }
            Text(ui.t("Changes take effect on the next launch."))
            if (!builtin) LibraryConfirm(ui,"Remove",name,ui.t(if (code) "Remove this patch feature from this instance?" else "Remove this patch’s launch arguments. Your game files and saves are kept."),ready) {
                ui.action("patches.delete",params("id" to id))
            }
        }
    }, confirmButton = {
        if (fields.isNotEmpty() || legacy) Button(enabled = ready && valid && dirty, onClick = {
            val payload = params("instance" to instance, "id" to id, "revision" to patch.optString("revision"))
            if (legacy) payload.put("arguments",JSONArray(if (arguments.isEmpty()) emptyList() else arguments.lines()))
            else {
                fields.filter { it.getString("type") == "integer" }.forEach {
                    val key = it.getString("key")
                    values.put(key, values.optString(key).toInt())
                }
                payload.put("values", values)
            }
            saving = true
            ui.run { try { ui.request("patches.configure", payload); close() } finally { saving = false } }
        }) { Text(ui.t("Save")) }
    }, dismissButton = { TextButton(onClick = close) { Text(ui.t("Close")) } })
}
