package app.com.tmlpocket.feature.installation.platform

import android.util.Log
import app.com.tmlpocket.feature.installation.domain.SaveBackupRepository
import app.com.tmlpocket.feature.installation.domain.checkBackup
import java.io.File
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONObject

/** Four global slots under the configured launcher backups directory, applied to the pinned game. */
internal class GameSaveSlots(private val repository: SaveBackupRepository) {
    constructor(userData: File, backupRoot: File) : this(androidSaveBackups(userData, backupRoot))

    fun list(): JSONObject = access { state -> state.list() }

    fun create(slot: String, expectedId: String) = writeManual(slot, expectedId, "manual") { create(slot) }

    /** Called only after a successful save-and-exit. Deletes and failed saves never advance the cursor. */
    fun saveAutomatic(reason: String): Unit = access { state ->
        checkBackup(reason == "exit") { "Automatic backups require Save and Exit." }
        if (hasSaves()) {
            val slot = state.nextAuto
            update(state) {
                entries[slot] = entry(slot, reason, create(slot))
                nextAuto = if (slot == "auto1") "auto2" else "auto1"
            }
        }
    }

    /** The caller owns input. Stale slot selections are rejected before reading it. */
    fun importArchive(slot: String, expectedId: String, input: InputStream) =
        writeManual(slot, expectedId, "import") { importStream(slot, input) }

    private fun writeManual(
        slot: String, expectedId: String, reason: String, archive: SaveBackupRepository.SlotStorage.() -> JSONObject
    ): Unit = access { state ->
        checkBackup(slot in MANUAL) { "Select a manual save slot." }
        state.match(slot, expectedId)
        update(state) { entries[slot] = entry(slot, reason, archive()) }
    }

    fun restore(slot: String, expectedId: String) = access { state ->
        state.matchOccupied(slot, expectedId)
        this.restore(slot, expectedId)
    }

    fun delete(slot: String, expectedId: String) = access { state ->
        state.matchOccupied(slot, expectedId)
        update(state) { entries.remove(slot) }
    }

    private fun <T> access(action: SaveBackupRepository.SlotStorage.(State) -> T): T = repository.withSlots {
        discardIncompleteIndex()
        val current = readIndex()
        val state = State(current)
        val flat = current?.getInt("version") == 1
        val old = if (legacyKey in state.migrated) null else legacyIndex()?.let(::State)
        if (flat || old != null) {
            // Copy immutable generations before switching the index. Leave original v1 data intact.
            if (flat) state.ids().forEach { (slot, id) -> migrateEntry(slot, id, sameRoot = true) }
            if (old != null) {
                if (current == null) state.nextAuto = old.nextAuto
                old.entries.forEach { (slot, record) ->
                    if (slot !in state.entries) {
                        migrateEntry(slot, record.getString("id"), sameRoot = false)
                        state.entries[slot] = record
                    }
                }
                state.migrated.add(legacyKey)
            }
            commit(state.index())
        }
        collect(state.ids())
        action(state)
    }

    private fun entry(slot: String, reason: String, metadata: JSONObject): JSONObject {
        return JSONObject().put("slot", slot).put("id", metadata.getString("id"))
            .put("created", metadata.getLong("created")).put("reason", reason)
    }

    private fun SaveBackupRepository.SlotStorage.update(state: State, mutate: State.() -> Unit) {
        try {
            state.mutate()
            commit(state.index())
        } catch (failure: Throwable) {
            try {
                collect(State(readIndex()).ids())
            } catch (cleanup: Throwable) {
                failure.addSuppressed(cleanup)
            }
            throw failure
        }
        // The index has already switched. An interrupted or failed cleanup is retried
        // before any subsequent operation and must not turn a committed edit into a failure.
        try {
            collect(state.ids())
        } catch (cleanup: Exception) {
            Log.w("GameSaveSlots", "Cleanup will resume next time you open the slots.", cleanup)
        }
    }

    private class State(index: JSONObject?) {
        val entries = mutableMapOf<String, JSONObject>()
        var nextAuto = "auto1"
        val migrated = mutableSetOf<String>()

        init {
            if (index != null) {
                val version = index.getInt("version")
                checkBackup(version in 1..2) { "Invalid save slot index." }
                nextAuto = index.optString("nextAuto", "auto1")
                checkBackup(nextAuto in AUTO) { "Invalid automatic backup rotation." }
                if (version == 2) {
                    val keys = index.getJSONArray("migrated")
                    for (i in 0 until keys.length()) migrated.add(keys.getString(i))
                }
                val slots = index.getJSONArray("slots")
                checkBackup(slots.length() <= ORDER.size) { "Invalid save slot count." }
                for (i in 0 until slots.length()) {
                    val entry = slots.getJSONObject(i)
                    val slot = entry.getString("slot")
                    val reason = entry.getString("reason")
                    checkBackup(slot in ORDER && slot !in entries && entry.getLong("created") >= 0 &&
                        (if (slot in AUTO) reason in AUTO_REASONS else reason == "manual" || reason == "import")) { "Invalid save slot record." }
                    entries[slot] = JSONObject().put("slot", slot).put("reason", reason)
                        .put("created", entry.getLong("created")).put("id", entry.getString("id"))
                }
                checkBackup(ids().values.toSet().size == entries.size) { "Duplicate save slot ID." }
            }
        }

        fun ids(): Map<String, String> = entries.mapValues { it.value.getString("id") }

        fun list(): JSONObject = JSONObject().put("slots", JSONArray(ORDER.mapNotNull(entries::get)))

        fun index(): JSONObject = list().put("version", 2).put("nextAuto", nextAuto).put("migrated", JSONArray(migrated.toList()))

        fun match(slot: String, expectedId: String) {
            checkBackup(slot in ORDER && entries[slot]?.getString("id").orEmpty() == expectedId) { "Save slot changed. Refresh and try again." }
        }

        fun matchOccupied(slot: String, expectedId: String) {
            match(slot, expectedId)
            checkBackup(expectedId.isNotEmpty()) { "Save slot is empty." }
        }
    }

    private companion object {
        val AUTO = listOf("auto1", "auto2")
        val MANUAL = listOf("manual1", "manual2")
        val ORDER = AUTO + MANUAL
        val AUTO_REASONS = setOf("enter", "exit")
    }
}
