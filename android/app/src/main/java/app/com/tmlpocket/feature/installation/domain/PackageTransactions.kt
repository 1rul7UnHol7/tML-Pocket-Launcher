package app.com.tmlpocket.feature.installation.domain

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * The caller holds the process-wide install lock. The manifest rename marks the commit.
 * Until that point recovery restores the previous package from its journaled backup.
 */
internal class PackageTransactions(
    private val paths: PackagePaths,
    private val inventory: PackageInventory,
) {
    fun newTransaction(
        transaction: String,
        kind: PackageKind,
        versionId: String?,
        oldState: JSONObject,
        state: JSONObject,
        removing: Boolean = false,
    ): JSONObject =
        JSONObject()
            .put("format", if (versionId == null) 1 else 2)
            .put("id", transaction)
            .put("kind", kind.name)
            .put("versionId", versionId)
            .put("operation", if (removing) "uninstall" else "install")
            .put("phase", "prepared")
            .put("hadDestination", paths.packageDirectory(kind, versionId).exists())
            .put("hadStateFile", paths.stateFile.exists())
            .put("oldState", oldState)
            .put("newState", state)

    fun commitTransaction(pending: JSONObject, cancelled: () -> Boolean) {
        val transaction = parseTransaction(pending)
        verifyTransactionDirectories(transaction)
        val destination = paths.packageDirectory(transaction.kind, transaction.versionId)
        val backup = File(paths.gamesDir, ".backup-${transaction.id}")
        val staging = File(paths.gamesDir, ".import-${transaction.id}")
        // The durable journal precedes the first rename of an installed package.
        writeJsonAtomic(paths.journalFile, pending)
        checkCancelled(cancelled)
        if (destination.exists()) Files.move(destination.toPath(), backup.toPath())
        checkCancelled(cancelled)
        if (!transaction.removing) Files.move(staging.toPath(), destination.toPath())
        checkCancelled(cancelled)
        writeState(transaction.newState)
    }

    fun readState(): JSONObject {
        recoverTransaction()
        return readStateWithoutRecovery()
    }

    private fun readStateWithoutRecovery(): JSONObject {
        rejectLink(paths.stateFile)
        return if (paths.stateFile.exists()) readJson(paths.stateFile) else JSONObject()
    }

    private data class InstallTransaction(
        val json: JSONObject,
        val id: String,
        val kind: PackageKind,
        val versionId: String?,
        val removing: Boolean,
        val phase: String,
        val hadDestination: Boolean,
        val hadStateFile: Boolean,
        val oldState: JSONObject,
        val newState: JSONObject,
    )

    private fun parseTransaction(json: JSONObject): InstallTransaction {
        val id = json.getString("id")
        // Paths are derived from a canonical UUID and enum, never supplied by the journal.
        val format = json.getInt("format")
        if (format !in 1..2 || UUID.fromString(id).toString() != id) {
            throw IOException("Invalid package transaction identifier")
        }
        val kind = PackageKind.valueOf(json.getString("kind"))
        val versionId =
            if (format == 2) json.getString("versionId").also(TmlVersionCatalog::checkId)
            else null
        val operation = json.optString("operation", "install")
        val removing = operation == "uninstall"
        if (
            operation !in setOf("install", "uninstall") ||
                (format == 2 && kind != PackageKind.TMODLOADER) ||
                (format == 1 && kind == PackageKind.TMODLOADER && removing)
        )
            throw IOException("Invalid version transaction operation")
        val phase = json.getString("phase")
        if (phase != "prepared" && phase != "rolling-back")
            throw IOException("Invalid package transaction phase")
        val hadDestination =
            json.get("hadDestination") as? Boolean
                ?: throw IOException("Invalid package transaction destination flag")
        val hadStateFile =
            json.get("hadStateFile") as? Boolean
                ?: throw IOException("Invalid package transaction manifest flag")
        val oldState = json.getJSONObject("oldState")
        val newState = json.getJSONObject("newState")
        if (
            newState.getString("_transaction") != id ||
                (format == 1 && if (removing) {
                    oldState.optJSONObject(kind.name) == null || newState.has(kind.name)
                } else newState.optJSONObject(kind.name) == null)
        ) {
            throw IOException("Invalid package transaction metadata")
        }
        if (versionId != null) {
            val before = TmlVersionCatalog(oldState)
            val after = TmlVersionCatalog(newState)
            val previousOthers = JSONObject(before.records.filterKeys { it != versionId })
            val nextOthers = JSONObject(after.records.filterKeys { it != versionId })
            if (!sameJson(previousOthers, nextOthers) || !newState.has(TmlVersionCatalog.VERSIONS))
                throw IOException("Version transaction changes unrelated versions")
            if (removing) {
                before.requireRecord(versionId)
                if (
                    after.records.containsKey(versionId) ||
                        (before.activeId != versionId && before.activeId != after.activeId)
                )
                    throw IOException("Invalid version uninstall metadata")
            } else {
                after.requireRecord(versionId)
                if (after.activeId != versionId)
                    throw IOException("Installed version must be selected")
            }
            val selected = after.activeId?.let(after::requireRecord)
            if (!sameJsonValue(selected, newState.optJSONObject(PackageKind.TMODLOADER.name)))
                throw IOException("Selected version metadata is inconsistent")
        }
        if (kind == PackageKind.MOBILE_TERRARIA && newState.has("_mobilePackageName")) {
            val packageName = newState.getString("_mobilePackageName")
            check(!removing && packageName == mobileRecord(newState)?.getString("packageName") &&
                MobileTerrariaChannel.entries.any { it.packageName == packageName }) {
                "Invalid Android edition selection in package transaction"
            }
        }
        val previousOtherPackages =
            JSONObject(oldState.toString()).apply {
                remove(kind.name)
                remove("_transaction")
                if (kind != PackageKind.TMODLOADER) remove("_terrariaSource")
                if (kind == PackageKind.MOBILE_TERRARIA) remove("_mobilePackageName")
                if (versionId != null) {
                    remove(TmlVersionCatalog.VERSIONS)
                    remove(TmlVersionCatalog.ACTIVE)
                }
            }
        val nextOtherPackages =
            JSONObject(newState.toString()).apply {
                remove(kind.name)
                remove("_transaction")
                if (kind != PackageKind.TMODLOADER) remove("_terrariaSource")
                if (kind == PackageKind.MOBILE_TERRARIA) remove("_mobilePackageName")
                if (versionId != null) {
                    remove(TmlVersionCatalog.VERSIONS)
                    remove(TmlVersionCatalog.ACTIVE)
                }
            }
        if (!sameJson(previousOtherPackages, nextOtherPackages))
            throw IOException("Package transaction changes unrelated metadata")
        if (!hadStateFile && oldState.length() != 0)
            throw IOException("Package transaction has inconsistent old metadata")
        return InstallTransaction(
            json,
            id,
            kind,
            versionId,
            removing,
            phase,
            hadDestination,
            hadStateFile,
            oldState,
            newState,
        )
    }

    private fun sameJson(left: JSONObject, right: JSONObject): Boolean {
        val keys = left.keys().asSequence().toSet()
        if (keys != right.keys().asSequence().toSet()) return false
        return keys.all { key -> sameJsonValue(left.get(key), right.get(key)) }
    }

    private fun sameJsonValue(left: Any?, right: Any?): Boolean =
        when {
            left is JSONObject && right is JSONObject -> sameJson(left, right)
            left is JSONArray && right is JSONArray ->
                left.length() == right.length() &&
                    (0 until left.length()).all { sameJsonValue(left.get(it), right.get(it)) }
            else -> left == right
        }

    /** Called under installLock before any status read or subsequent import. */
    fun recoverTransaction() {
        rejectLink(paths.journalFile)
        if (!paths.journalFile.exists()) return
        val transaction = parseTransaction(readJson(paths.journalFile))
        verifyTransactionDirectories(transaction)
        val state = readStateWithoutRecovery()
        if (transaction.phase == "prepared" && state.optString("_transaction") == transaction.id) {
            val verified =
                when {
                    transaction.removing ->
                        !paths.packageDirectory(transaction.kind, transaction.versionId).exists()
                    transaction.versionId != null ->
                        inventory.versionLayout(
                            transaction.versionId,
                            TmlVersionCatalog(state).requireRecord(transaction.versionId),
                        ) != null
                    else -> inventory.installedLayout(transaction.kind, state) != null
                }
            if (!sameJson(state, transaction.newState) || !verified) {
                throw IOException(
                    "Committed package transaction cannot be verified; recovery files retained"
                )
            }
            // A crash after the manifest rename commits the new package. Keep it and
            // finish cleanup, even if a previous cleanup removed part of the backup.
            deleteTree(File(paths.gamesDir, ".backup-${transaction.id}"))
            deleteTree(File(paths.gamesDir, ".import-${transaction.id}"))
            Files.delete(paths.journalFile.toPath())
            return
        }
        if (
            !sameJson(state, transaction.oldState) || paths.stateFile.exists() != transaction.hadStateFile
        ) {
            throw IOException("Package manifest changed during recovery; recovery files retained")
        }
        rollbackTransaction(transaction.json)
    }

    private fun verifyTransactionDirectories(transaction: InstallTransaction) {
        rejectLink(paths.filesDir)
        rejectLink(paths.gamesDir)
        if (!paths.gamesDir.isDirectory) throw IOException("Package transaction storage is missing")
        for (file in
            listOf(
                paths.packageDirectory(transaction.kind, transaction.versionId),
                File(paths.gamesDir, ".import-${transaction.id}"),
                File(paths.gamesDir, ".backup-${transaction.id}"),
            )) {
            rejectLink(file)
            if (file.exists() && !file.isDirectory)
                throw IOException("Package transaction path is not a directory: $file")
        }
    }

    fun rollbackTransaction(json: JSONObject) {
        val transaction = parseTransaction(json)
        verifyTransactionDirectories(transaction)
        val destination = paths.packageDirectory(transaction.kind, transaction.versionId)
        val staging = File(paths.gamesDir, ".import-${transaction.id}")
        val backup = File(paths.gamesDir, ".backup-${transaction.id}")
        // Validate the entire recovery decision before changing any file. Without an
        // old backup, a prepared replacement must still have its original staging dir.
        if (transaction.hadDestination) {
            if (
                !backup.exists() &&
                    (!destination.exists() ||
                        (transaction.phase == "prepared" && !staging.exists()))
            ) {
                throw IOException("Previous package backup is missing; recovery files retained")
            }
        } else if (backup.exists()) {
            throw IOException("Unexpected package backup; recovery files retained")
        }
        // Persist rollback intent before deleting/renaming. If recovery is interrupted
        // after backup restoration, absent backup + existing destination is then safe.
        if (transaction.phase != "rolling-back") {
            json.put("phase", "rolling-back")
            writeJsonAtomic(paths.journalFile, json)
        }
        if (transaction.hadDestination) {
            if (backup.exists()) {
                deleteTree(destination)
                Files.move(backup.toPath(), destination.toPath())
            }
        } else {
            deleteTree(destination)
        }
        if (transaction.hadStateFile) {
            writeState(transaction.oldState)
        } else {
            rejectLink(paths.stateFile)
            if (paths.stateFile.exists()) {
                if (!paths.stateFile.isFile) throw IOException("Cannot restore package manifest")
                Files.delete(paths.stateFile.toPath())
            }
        }
        deleteTree(staging)
        Files.delete(paths.journalFile.toPath())
    }

    fun writeState(state: JSONObject) {
        writeJsonAtomic(paths.stateFile, state)
    }

    private fun writeJsonAtomic(destination: File, state: JSONObject) {
        rejectLink(destination)
        val temporary = File(paths.filesDir, ".package-json-${UUID.randomUUID()}.tmp")
        try {
            temporary.outputStream().use { output ->
                output.write(state.toString(2).toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            Files.move(
                temporary.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            temporary.delete()
        }
    }
}
