package app.com.tmlpocket.feature.launcher.protocol

import java.io.ByteArrayOutputStream
import org.json.JSONObject

/** Little-endian snapshot consumed by launcher-ui/src/state/protocol.rs. */
internal class LauncherStateWriter(initialCap: Int = 4096) {
    private val out = ByteArrayOutputStream(initialCap)
    fun u8(v: Int) = out.write(v and 0xFF)
    fun bool(v: Boolean) = out.write(if (v) 1 else 0)
    fun i32(v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }
    fun f32(v: Float) = i32(java.lang.Float.floatToRawIntBits(v))
    fun u64(v: Long) {
        for (shift in 0..56 step 8) out.write(((v ushr shift) and 0xFFL).toInt())
    }
    fun str(s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        i32(b.size)
        out.write(b)
    }
    fun toByteArray(): ByteArray = out.toByteArray()

    fun header(prefs: JSONObject, fontKey: Long, skinCode: Int, dark: Boolean, screenMode: Int, modalKind: Int) {
        u8(VERSION)
        u64(fontKey)
        u8(skinCode)
        bool(dark)
        bool(prefs.optBoolean("motion", true))
        bool(prefs.optString("liquidVariant", "clear") != "regular")
        i32(prefs.optInt("liquidBlur", 18).coerceIn(0, 32))
        i32(prefs.optInt("liquidTransparency", 48).coerceIn(0, 100))
        i32(prefs.optInt("liquidHighlight", 65).coerceIn(0, 100))
        i32(prefs.optInt("glassFlowSpeed", 100).coerceIn(0, 200))
        i32(prefs.optInt("glassFlowFade", 0).coerceIn(0, 100))
        for (i in 0 until 4) {
            val c = prefs.optString("glassFlowColor$i").removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16) ?: 0
            i32(c)
        }

        u8(screenMode)
        u8(modalKind)
    }

    fun download(status: String, subtitle: String, cancel: String) {
        str(status)
        str(subtitle)
        str(cancel)
    }

    private companion object {
        const val VERSION = 8
    }
}
