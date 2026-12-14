package app.com.tmlpocket.feature.installation

/** Extracts tML Items.<name>.DisplayName / Tooltip from common HJSON layouts.
 * No expression evaluation, string interpolation or runtime mod invocation. */
internal class OutfitItemStrings {
    val values = HashMap<String, Pair<String, String>>()
    var cost = 512
        private set

    private val overrides = HashMap<String, MutableMap<String, Pair<String, String>>>()

    fun overrideFor(mod: String, item: String) = overrides[mod.lowercase()]?.get(item.lowercase())

    // The namespace may be split anywhere between the locale path, dotted keys and objects.
    // Keep underscores in mod and item IDs intact (including names following the locale).
    private fun prefix(path: String): String {
        val parts = path.replace('\\', '/').substringBeforeLast('.').split('/')
        val locale = parts.indexOfFirst { LOCALE.matches(it) }
        val suffix = if (locale < 0) parts else {
            val head = LOCALE.matchEntire(parts[locale])!!.groupValues[1]
            listOf(head) + parts.drop(locale + 1)
        }
        return suffix.filter { it.isNotEmpty() }.joinToString(".")
    }

    // For a package's own strings an unqualified Items namespace belongs to that package.
    // A translation from another package must explicitly name an enabled target.
    fun parse(path: String, source: String, owner: String? = null, targets: Set<String>? = null) {
        val parents = arrayListOf(prefix(path).lowercase())
        val sourceMod = owner?.lowercase()
        val s = source.removePrefix("\uFEFF")
        var at = 0
        fun skip() {
            while (at < s.length) {
                when {
                    s[at].isWhitespace() || s[at] == ',' -> at++
                    s[at] == '#' || s.startsWith("//", at) -> at = s.indexOf('\n', at).let { if (it < 0) s.length else it + 1 }
                    s.startsWith("/*", at) -> at = s.indexOf("*/", at + 2).let { if (it < 0) s.length else it + 2 }
                    else -> return
                }
            }
        }
        fun quoted(): String {
            val quote = s[at++]
            val value = StringBuilder()
            while (at < s.length) {
                val ch = s[at++]
                if (ch == quote) return value.toString()
                if (value.length >= 4096) { at = s.length; break }
                if (ch != '\\') value.append(ch) else {
                    if (at >= s.length) break
                    value.append(when (val escape = s[at++]) {
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        'u' -> {
                            if (at + 4 > s.length) return ""
                            val code = s.substring(at, at + 4).toIntOrNull(16) ?: return ""
                            at += 4
                            code.toChar()
                        }
                        else -> escape
                    })
                }
            }
            return ""
        }
        fun line(): String {
            val begin = at
            while (at < s.length && s[at] != '\n' && s[at] != '\r') at++
            return s.substring(begin, minOf(at, begin + 4096)).trim().removeSuffix(",")
        }
        var tokens = 0
        while (at < s.length && ++tokens <= 150_000 && cost < 4 * 1024 * 1024) {
            skip()
            if (at >= s.length) break
            when (s[at]) {
                '{' -> { at++; continue }
                '}' -> {
                    if (parents.size > 1) parents.removeAt(parents.lastIndex)
                    at++
                    continue
                }
            }
            val key = if (s[at] == '"' || s[at] == '\'') quoted() else {
                val begin = at
                while (at < s.length && s[at] != ':' && s[at] != '\n') at++
                if (at - begin > 512) { line(); continue }
                s.substring(begin, at).trim()
            }
            while (at < s.length && (s[at] == ' ' || s[at] == '\t')) at++
            if (at >= s.length || s[at] != ':') { line(); continue }
            at++
            skip()
            if (at >= s.length) break
            if (s[at] == '{' && !s.startsWith("{${'$'}", at) && s.getOrNull(at + 1)?.isDigit() != true) {
                if (parents.size >= 24 || key.length > 512 || parents.last().length + key.length > 1024) return
                parents.add(parents.last() + "." + key.lowercase())
                at++
                continue
            }
            val value = when {
                s.startsWith("'''", at) -> {
                    val start = at + 3
                    val end = s.indexOf("'''", start)
                    if (end < 0) return
                    at = end + 3
                    s.substring(start, minOf(end, start + 4096)).trimIndent().trim()
                }
                s[at] == '"' || s[at] == '\'' -> quoted()
                else -> line()
            }
            if (value.isBlank() || key.length > 512) continue
            val field = key.substringAfterLast('.').lowercase()
            if (field != "displayname" && field != "tooltip" && field != "setbonus") continue
            val parts = (parents.last() + "." + key.lowercase()).split('.')
            val item = parts[parts.lastIndex - 1]
            if (item.length !in 1..128 || !item.all { it.isLetterOrDigit() || it == '_' }) continue
            // A category folder/file may sit between Items and the actual item key.
            val namespace = parts.dropLast(2)
            val mods = namespace.lastIndexOf("mods")
            val target = if (mods >= 0) {
                if (namespace.getOrNull(mods + 2) != "items") continue
                namespace[mods + 1]
            } else {
                if ("items" !in namespace) continue
                null
            }
            if (namespace.any { it == "npcs" || it == "projectiles" || it == "buffs" }) continue
            val output = if (targets != null) {
                if (target == null || target == sourceMod || target !in targets) continue
                overrides.getOrPut(target) { HashMap() }
            } else {
                if (sourceMod != null && target != null && target != sourceMod) continue
                values
            }
            val lookup = if (field == "setbonus") "$item.setbonus" else item
            val old = output[lookup]
            val label = if (field == "displayname") value.take(150) else old?.first.orEmpty()
            val tip = if (field != "displayname") value.take(4096) else old?.second.orEmpty()
            if (old == null) cost += 256 + 2 * item.length
            cost += 2 * (label.length + tip.length - old?.first.orEmpty().length - old?.second.orEmpty().length)
            output[lookup] = label to tip
        }
    }

    companion object {
        private val LOCALE = Regex("[a-z]{2}(?:[-_](?:[a-z]{2}|hans|hant))?(?:[_.](.*))?", RegexOption.IGNORE_CASE)

        fun merge(preferred: Pair<String, String>?, fallback: Pair<String, String>?): Pair<String, String>? {
            if (preferred == null) return fallback
            if (fallback == null) return preferred
            return preferred.first.ifBlank { fallback.first } to preferred.second.ifBlank { fallback.second }
        }
    }
}
