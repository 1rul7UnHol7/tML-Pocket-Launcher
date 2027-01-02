package app.com.tmlpocket.feature.installation.domain

import java.io.IOException
import java.util.Locale
import java.util.UUID
import org.json.JSONObject

/** Metadata only: filesystem validation and all durable writes belong to the installer. */
internal class TmlVersionCatalog(private val state: JSONObject) {
    val records: MutableMap<String, JSONObject> =
        state.optJSONObject(VERSIONS)?.let { versions ->
            versions.keys().asSequence().sorted().associateWith { id ->
                checkId(id)
                JSONObject(versions.getJSONObject(id).toString())
            }.toMutableMap()
        }
            ?: mutableMapOf<String, JSONObject>().apply {
                state.optJSONObject(PackageKind.TMODLOADER.name)?.let {
                    put(LEGACY_ID, JSONObject(it.toString()))
                }
            }

    var activeId: String? =
        if (state.has(VERSIONS)) {
            state.optString(ACTIVE).takeIf { it.isNotEmpty() }?.also {
                checkId(it)
                if (!records.containsKey(it)) throw IOException("The current tML version record is missing.")
            }
        } else records.keys.singleOrNull()

    fun installId(version: String): String =
        records.entries.firstOrNull {
            !it.value.has(SteamGameLibrary.BUILD) && version != PackageVersionReader.UNKNOWN_TML &&
                normalizedVersion(it.value.getString("version")) == normalizedVersion(version)
        }?.key ?: if (records.isEmpty()) LEGACY_ID else UUID.randomUUID().toString()

    fun downloadedTag(id: String): String? {
        val record = records[id] ?: return null
        val tag = record.optString("version")
        // Earlier releases retained the v-prefixed download tag. Local imports use the detected number.
        if (record.has(SteamGameLibrary.BUILD) || !record.optBoolean("release", tag.startsWith("v"))) return null
        return tag.takeIf { PackageVersionReader.tmlVersion(it) != null }
    }

    fun requireRecord(id: String): JSONObject {
        checkId(id)
        return records[id] ?: throw IOException("The selected tML version is unavailable. Refresh the version list.")
    }

    fun persist() {
        state.put(VERSIONS, JSONObject(records))
        val selected = activeId?.let(::requireRecord)
        if (selected == null) {
            state.remove(ACTIVE)
            state.remove(PackageKind.TMODLOADER.name)
        } else {
            state.put(ACTIVE, activeId)
            // Preserve the previous snapshot/manifest field for older launch consumers.
            state.put(PackageKind.TMODLOADER.name, JSONObject(selected.toString()))
        }
    }

    companion object {
        const val LEGACY_ID = "legacy"
        const val VERSIONS = "_tmlVersions"
        const val ACTIVE = "_activeTmlVersion"

        fun checkId(id: String) {
            if (id == LEGACY_ID) return
            if (runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)) return
            throw IOException("Invalid tML version ID.")
        }

        fun normalizedVersion(version: String) =
            version.trim().lowercase(Locale.ROOT).removePrefix("v").split('.').joinToString(".") {
                it.toIntOrNull()?.toString() ?: it
            }
    }
}
