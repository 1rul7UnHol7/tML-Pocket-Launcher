package app.com.tmlpocket.feature.launcher.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.util.Base64
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal data class SharedPack(val name: String, val mods: List<String>)
private val modId = Regex("[A-Za-z0-9_]+")
private const val shareFlags = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING

private fun normalized(name: String, ids: List<String>): SharedPack {
    val mods = ids.map(String::trim).filter(String::isNotEmpty).distinct()
    require(name.isNotBlank() && mods.size in 1..200 && mods.all(modId::matches)) { "Invalid mod pack name or list" }
    return SharedPack(name.trim().take(80), mods)
}

private fun encode(pack: SharedPack): String {
    val valid = normalized(pack.name, pack.mods)
    val json = params("n" to valid.name, "m" to JSONArray(valid.mods)).toString()
    return "TMLP1:" + Base64.encodeToString(json.toByteArray(), shareFlags)
}

private fun decode(raw: String): SharedPack {
    val input = raw.trim()
    val token = when {
        input.startsWith("TMLP1:") -> try {
            Base64.decode(input.substring(6), shareFlags).toString(Charsets.UTF_8)
        } catch (_: IllegalArgumentException) { error("Invalid or corrupted share code") }
        input.startsWith("{") || input.startsWith("[") -> input
        else -> error("Share code must start with TMLP1: or be a JSON mod list")
    }
    val data = try { JSONTokener(token).nextValue() }
        catch (_: org.json.JSONException) { error("Invalid or corrupted share code") }
    val obj = data as? JSONObject
    val mods = data as? JSONArray ?: obj?.optJSONArray("m") ?: obj?.optJSONArray("mods") ?: error("Share code is missing its mod list")
    val name = ((obj?.opt("n") as? String) ?: (obj?.opt("name") as? String)).orEmpty().ifBlank { "Shared Modpack" }
    return normalized(name, (0 until mods.length()).mapNotNull { mods.opt(it) as? String })
}

private fun shareQr(code: String): ImageBitmap? {
    if (code.length > 230) return null
    val matrix = Encoder.encode(code, ErrorCorrectionLevel.L, mapOf(EncodeHintType.QR_MASK_PATTERN to 0)).matrix
    val side = matrix.width + 8
    val pixels = IntArray(side * side) { android.graphics.Color.WHITE }
    for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
        if (matrix.get(x, y).toInt() == 1) pixels[(y + 4) * side + x + 4] = 0xff111111.toInt()
    }
    return android.graphics.Bitmap.createBitmap(pixels, side, side, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

@Composable
internal fun SharePackDialog(ui: LauncherUi, pack: SharedPack, close: () -> Unit) {
    val code = remember(pack) { runCatching { encode(pack) }.getOrNull() }
    if (code == null) {
        LauncherAlertDialog(close, { LibraryButton(ui.t("Close"), onClick = close) }, title = { Text(ui.t("Could not generate share code")) },
            text = { Text(ui.t("Invalid mod pack name or list")) })
        return
    }
    val bitmap = remember(code) { shareQr(code) }
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    LauncherAlertDialog(close, title = { Text(ui.t("Share mod pack · {name}").replace("{name}", pack.name)) }, text = {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(ui.t("Friends can paste this code or scan the QR to auto-download and enable the exact same mod list."))
            if (bitmap != null) Image(bitmap, ui.t("Mod pack share QR code"), Modifier.size(196.dp)
                .background(Color.White, RoundedCornerShape(10.dp)).padding(6.dp), filterQuality = FilterQuality.None)
            else Text(ui.t("Too many mods for a compact QR code — copy the share code below and send it to your friends."), fontSize = 12.sp)
            SelectionContainer {
                Text(code, Modifier.fillMaxWidth().heightIn(max = 96.dp).background(Color.Gray.copy(alpha = .14f), RoundedCornerShape(8.dp))
                    .verticalScroll(rememberScrollState()).padding(8.dp), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    }, dismissButton = { LibraryButton(ui.t("Close"), onClick = close) }, confirmButton = {
        LauncherButton({
            clipboard.setPrimaryClip(ClipData.newPlainText(pack.name, code))
            ui.notify("Mod pack share code copied")
        }, highlighted = true) { Text(ui.t("Copy share code")) }
    })
}

@Composable
internal fun ImportShareCodeDialog(ui: LauncherUi, installed: Set<String>, close: () -> Unit) {
    val queue = LocalStoreDownloads.current
    var raw by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val result = remember(raw) { if (raw.isBlank()) null else runCatching { decode(raw) } }
    val pack = result?.getOrNull()
    val missing = pack?.mods.orEmpty().filterNot { it.lowercase() in installed }
    LauncherAlertDialog({ if (!busy) close() }, fullScreenImport = true, title = { Text(ui.t("Import multiplayer mod pack code")) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(ui.t("Paste a TMLP1: share code from a friend to save the preset and auto-download any missing Workshop mods."))
            OutlinedTextField(raw, { raw = it }, Modifier.fillMaxWidth(), singleLine = true, enabled = !busy,
                label = { Text(ui.t("Share code or JSON")) }, placeholder = { Text(ui.t("Paste TMLP1:... share code")) })
            result?.exceptionOrNull()?.let { Text(ui.t(it.message.orEmpty()), color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            if (pack != null) {
                Text(pack.name + " · " + ui.t("{count} mods").replace("{count}", pack.mods.size.toString()))
                Text(if (missing.isEmpty()) ui.t("All mods are already installed — importing will enable this multiplayer list immediately.")
                    else ui.t("{count} missing mod(s) will be queued from Workshop automatically: ").replace("{count}", missing.size.toString()) +
                        missing.take(8).joinToString(", ") + (if (missing.size > 8) " (+%d)".format(missing.size - 8) else ""), fontSize = 12.sp)
            }
        }
    }, dismissButton = { LibraryButton(ui.t("Cancel"), !busy, close) }, confirmButton = {
        LauncherButton({
            if (pack != null) {
                busy = true
                ui.run {
                    try {
                        ui.request("packs.save", params("name" to pack.name, "mods" to JSONArray(pack.mods)))
                        if (missing.isEmpty()) {
                            ui.request("packs.apply", params("name" to pack.name))
                            ui.notify(ui.t("Imported and enabled mod pack {name}").replace("{name}", pack.name))
                        } else {
                            missing.forEach { id -> queue.enqueue("workshop.download", params("appId" to 1281930, "expectedMod" to id, "title" to id), id, ui.t("tModLoader Workshop")) }
                            ui.notify(ui.t("Saved {name} and queued {count} missing mod(s). Tap Apply once downloads finish.")
                                .replace("{name}", pack.name).replace("{count}", missing.size.toString()))
                        }
                        close()
                    } finally { busy = false }
                }
            }
        }, enabled = pack != null && !busy, highlighted = true) {
            Text(ui.t(if (missing.isEmpty()) "Import & enable now" else "Save & download missing"))
        }
    })
}
