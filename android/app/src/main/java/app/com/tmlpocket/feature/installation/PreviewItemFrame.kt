package app.com.tmlpocket.feature.installation

/** Fallback for offline saves only. A runtime snapshot already contains the game's selected frame. */
internal object PreviewItemFrame {
    // Terraria 1.4.4.9 Main.InitializeItemAnimations + ItemID.Sets.IsFood. The three food
    // poses differ substantially, so neither alpha similarity nor animation speed identifies them.
    fun vanilla(id: Int): Int = when (id) {
        75 -> 8
        520, 521, in 547..549, 575, in 3453..3455, 3580, 3581, in 4068..4070 -> 4
        353, 357, 967, 969, 1787, 1911, 1912, 1919, 1920, in 2266..2268, in 2425..2427,
        3195, 3532, in 4009..4037, in 4282..4297, 4403, 4411, in 4614..4625, 5009,
        5041, 5042, 5092, 5093, 5275, 5277, 5278 -> 3
        else -> 0
    }

    fun registered(mod: String, name: String): Int = if (!mod.equals("CalamityMod", true)) 0 else when (name.lowercase()) {
        "universesplitter" -> 14
        "ashesofcalamity", "calamitydust" -> 5
        "shadowspecbar" -> 8
        "shatteredcommunity" -> 5
        "thecommunity" -> 10
        else -> 0
    }

    fun height(w: Int, h: Int, count: Int, pixels: () -> IntArray): Int {
        if (w <= 0 || h <= 0) return h
        if (count >= 2) {
            // Some exporters omit the final two transparent rows. Avoid cutting a resource
            // pack's replacement still when it no longer fits the registered frame layout.
            for (total in intArrayOf(h, h + 2)) {
                if (total % count == 0 && total / count in maxOf(6, w / 4)..w * 4) return total / count
            }
            return h
        }
        if (h < 14 || h * 2 < w * 3) return h
        val data = pixels()
        if (data.size != w * h) return h
        val rows = IntArray(h)
        for (i in data.indices) if (data[i] ushr 24 >= 16) rows[i / w]++
        // Continuous staffs, blades and other long stills can have near-perfect overlap
        // at many offsets. Only consider cuts at real transparent separators.
        var bands = 0
        for (y in rows.indices) if (rows[y] != 0 && (y == 0 || rows[y - 1] == 0)) bands++
        if (bands < 2) return h
        var best = h
        var bestScore = 0.0
        for (frames in minOf(128, bands, (h + 2) / 8) downTo 2) {
            for (total in intArrayOf(h, h + 2)) {
                if (total % frames != 0) continue
                val pitch = total / frames
                if (pitch !in maxOf(8, w / 4)..w * 4) continue
                val score = confidence(data, rows, w, pitch, frames, bands)
                // Prefer the shortest supported period over a stack of several cycles.
                if (score > bestScore + 0.06) {
                    bestScore = score
                    best = pitch
                }
            }
        }
        return best
    }

    private fun confidence(data: IntArray, rows: IntArray, w: Int, pitch: Int, frames: Int, bands: Int): Double {
        var gaps = 0
        var substantial = true
        for (f in 0 until frames) {
            val start = f * pitch
            if (f > 0 && (rows[start - 1] == 0 || rows[start] == 0)) gaps++
            var occupied = 0
            var widest = 0
            for (y in start until minOf(rows.size, start + pitch)) {
                if (rows[y] > 0) occupied++
                widest = maxOf(widest, rows[y])
            }
            if (occupied == 0) return 0.0
            if (occupied < 2 || widest < 2) substantial = false
        }
        if (gaps * 4 < (frames - 1) * 3) return 0.0
        // Three or more distinct sprites can share no pixels at all (food, rotating or
        // shrinking items). Demand one whole sprite per cell, and no cuts through ink.
        if (frames >= 3 && bands == frames && gaps == frames - 1 && substantial && pitch <= w * 2) return 1.0
        var shared = 0
        var union = 0
        val offset = pitch * w
        for (i in offset until data.size) {
            val a = data[i] ushr 24 >= 16
            val b = data[i - offset] ushr 24 >= 16
            if (a || b) union++
            if (a && b) shared++
        }
        val overlap = shared.toDouble() / maxOf(1, union)
        return if (overlap >= (if (frames == 2) 0.72 else 0.42)) overlap else 0.0
    }
}

internal object PreviewItemText {
    fun hasChinese(value: String) = value.any { it in '\u3400'..'\u9fff' }

    private val commonKey = Regex("""\{\${'$'}CommonItemTooltip\.([\w]+)(?:@\d+)?\}""")
    private val token = Regex("""\{(?:\d+(?:[,\:][^{}\r\n]*)?|\${'$'}[^{}\r\n]+)\}|\[[A-Z][A-Z0-9_]{2,}\]""")
    private val color = Regex("""\[c/[0-9A-Fa-f]{6}:([^\[\]\n]*)\]""")
    data class Detail(val text: String, val pending: Boolean)

    // A formatted tooltip always wins over an untranslated template with missing values.
    fun detail(snapshot: String, catalog: String, local: String, common: (String) -> String): Detail {
        val source = listOf(snapshot, catalog, local).filter { it.isNotBlank() }
        val best = source.firstOrNull { !token.containsMatchIn(it) } ?: source.firstOrNull().orEmpty()
        val expanded = commonKey.replace(best.take(4096)) { match ->
            common(match.groupValues[1]).take(256).ifBlank { match.value }
        }.take(4096)
        val pending = token.containsMatchIn(expanded)
        val visible = token.replace(expanded, "…").lineSequence().map { line ->
            color.replace(line) { it.groupValues[1] }.trim()
        }.filterNot { it == "…" }.joinToString("\n").trim()
        return Detail(visible, pending)
    }

    // Prefer the full dynamic tooltip (prefixes, effects, etc.) whenever it is already localized.
    fun choose(snapshot: String, offline: String, chinese: Boolean): String = when {
        snapshot.isBlank() -> offline
        chinese && !hasChinese(snapshot) && hasChinese(offline) -> offline
        else -> snapshot
    }
}
