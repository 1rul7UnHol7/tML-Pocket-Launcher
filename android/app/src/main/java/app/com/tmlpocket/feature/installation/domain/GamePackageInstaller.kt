package app.com.tmlpocket.feature.installation.domain

import java.io.EOFException
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipException
import org.json.JSONObject

/** Serializes changes to installed versions and their shared package manifest. */
internal class GamePackageInstaller(
    filesDir: File, private val zipReader: PackageZipReader, private val steam: SteamGameLibrary? = null,
) {
    private val paths = PackagePaths(filesDir)
    private val inventory = PackageInventory(paths, steam)
    private val transactions = PackageTransactions(paths, inventory)

    fun discoverSteamGames(cancelled: () -> Boolean) = synchronized(installLock) {
        val library = steam ?: return@synchronized
        checkCancelled(cancelled)
        val state = transactions.readState()
        if (library.discover(state, cancelled)) {
            checkCancelled(cancelled)
            requireDirectory(paths.filesDir)
            state.put("_transaction", UUID.randomUUID().toString())
            transactions.writeState(state)
        }
    }

    fun importPackage(
        kind: PackageKind,
        archive: File,
        version: String? = null,
        cancelled: () -> Boolean = { false },
        progress: (String, Int) -> Unit = { _, _ -> },
        source: TerrariaSource = TerrariaSource.STEAM,
        verifiedSteamDownload: Boolean = false,
    ) = installPackage(kind, version, cancelled, progress, source, verifiedSteamDownload = verifiedSteamDownload) { staging ->
        require(kind != PackageKind.MOBILE_TERRARIA)
        progress("Extracting package", 0)
        try {
            zipReader.extract(archive, staging, cancelled, progress)
        } catch (failure: IOException) {
            val archiveFailure =
                generateSequence<Throwable>(failure) { it.cause }.firstOrNull {
                    it is EOFException || it is ZipException
                } ?: throw failure
            val detail = archiveFailure.message?.takeIf { it.isNotBlank() }
                ?: "The ZIP archive is incomplete or invalid."
            throw IOException(
                "The ZIP is corrupt or incomplete. Download it again before importing.\n" +
                    "Details: ${archiveFailure.javaClass.simpleName}: $detail",
                failure,
            )
        }
    }

    internal fun installMobileTerraria(
        version: String,
        fingerprint: String,
        targetTml: String,
        packageName: String,
        cancelled: () -> Boolean,
        progress: (String, Int) -> Unit,
        convert: (File) -> Unit,
    ) = installPackage(
        PackageKind.MOBILE_TERRARIA, version, cancelled, progress, TerrariaSource.ANDROID,
        JSONObject().put("apk", fingerprint).put("targetTml", targetTml).put("packageName", packageName), populate = convert,
    )

    private fun installPackage(
        requestedKind: PackageKind,
        version: String?,
        cancelled: () -> Boolean,
        progress: (String, Int) -> Unit,
        source: TerrariaSource,
        mobile: JSONObject? = null,
        verifiedSteamDownload: Boolean = false,
        populate: (File) -> Unit,
    ) =
        synchronized(installLock) {
            checkCancelled(cancelled)
            requireDirectory(paths.filesDir)
            requireDirectory(paths.gamesDir)
            val state = transactions.readState()
            // Continue using the old slot for its existing edition. Other editions
            // get their own slot so installing one cannot replace another.
            val kind = if (requestedKind == PackageKind.TERRARIA) {
                require(source != TerrariaSource.ANDROID)
                terrariaPackage(state, source) ?: when (source) {
                    TerrariaSource.STEAM -> PackageKind.TERRARIA_STEAM
                    TerrariaSource.GOG -> PackageKind.TERRARIA_GOG
                    TerrariaSource.ANDROID -> error("Convert the Android assets to install them.")
                }
            } else requestedKind
            val oldState = JSONObject(state.toString())
            val transaction = UUID.randomUUID().toString()
            val staging = File(paths.gamesDir, ".import-$transaction")
            if (mobile == null) requireDirectory(staging)
            var journal: JSONObject? = null
            try {
                populate(staging)
                checkCancelled(cancelled)
                progress("Validating package", 90)
                val layout = validatePackage(kind, staging)
                val resolvedVersion =
                    version
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { PackageVersionReader.installed(kind, it, layout.version) }
                        ?: layout.version
                val record =
                    JSONObject()
                        .put("root", relative(staging, layout.root))
                        .put("content", relative(staging, layout.content))
                        .put("version", resolvedVersion)
                val versionId =
                    if (kind == PackageKind.TMODLOADER) {
                        val catalog = TmlVersionCatalog(state)
                        catalog.installId(resolvedVersion).also { id ->
                            catalog.records[id] = record
                            catalog.activeId = id
                            catalog.persist()
                        }
                    } else {
                        record.put("source", source.id)
                        if (source == TerrariaSource.STEAM) record.put("steamAcquisition", if (verifiedSteamDownload) "download" else "import")
                        if (mobile != null) {
                            record.put("mobile", mobile)
                            state.put("_mobilePackageName", mobile.getString("packageName"))
                        }
                        state.put(kind.name, record)
                        state.put("_terrariaSource", source.id)
                        null
                    }
                val destination = paths.packageDirectory(kind, versionId)
                rejectLink(destination)
                state.put("_transaction", transaction)
                progress("Installing package", 95)
                val pending =
                    transactions.newTransaction(transaction, kind, versionId, oldState, state)
                journal = pending
                transactions.commitTransaction(pending, cancelled)
            } catch (failure: Exception) {
                try {
                    // A failed atomic metadata write has not committed. Roll back even if
                    // the failing filesystem no longer permits reading the old manifest.
                    journal?.let { transactions.rollbackTransaction(it) } ?: deleteTree(staging)
                } catch (rollbackFailure: Exception) {
                    // Keep journal and backup for the next startup if storage itself failed.
                    failure.addSuppressed(rollbackFailure)
                }
                throw failure
            }
            // Metadata is now the commit marker. Cleanup can be resumed after process death.
            runCatching { transactions.recoverTransaction() }
            // A UI callback failure after commit must not report an unsuccessful import.
            runCatching { progress("Package installed", 100) }
            Unit
        }

    fun installedVersions(): List<InstalledTmlVersion> =
        synchronized(installLock) { inventory.installedVersions(TmlVersionCatalog(transactions.readState())) }

    internal fun launcherStatus(versionId: String?, mobilePackages: List<MobilePackage>, useCache: Boolean = false): JSONObject =
        synchronized(installLock) { inventory.launcherStatus(transactions.readState(), versionId, mobilePackages, useCache) }

    fun selectVersion(id: String) =
        synchronized(installLock) {
            val state = transactions.readState()
            val catalog = TmlVersionCatalog(state)
            val record = catalog.requireRecord(id)
            val available = runCatching { inventory.versionLayout(id, record) != null }
            if (!available.getOrDefault(false)) {
                throw IOException("Files for the selected tML version are missing or damaged. Reinstall that version.", available.exceptionOrNull())
            }
            catalog.activeId = id
            catalog.persist()
            transactions.writeState(state)
        }

    fun uninstallVersion(
        id: String,
        cancelled: () -> Boolean = { false },
        progress: (String, Int) -> Unit = { _, _ -> },
    ) =
        synchronized(installLock) {
            checkCancelled(cancelled)
            val state = transactions.readState()
            val oldState = JSONObject(state.toString())
            val catalog = TmlVersionCatalog(state)
            catalog.requireRecord(id)
            catalog.records.remove(id)
            if (catalog.activeId == id) {
                catalog.activeId =
                    catalog.records.entries.firstOrNull { (otherId, record) ->
                        runCatching { inventory.versionLayout(otherId, record) != null }.getOrDefault(false)
                    }?.key
            }
            catalog.persist()
            removePackage(PackageKind.TMODLOADER, id, oldState, state, cancelled, progress)
        }

    internal fun uninstallTerraria(source: TerrariaSource, cancelled: () -> Boolean, progress: (String, Int) -> Unit) =
        synchronized(installLock) {
            checkCancelled(cancelled)
            val state = transactions.readState()
            val kind = terrariaPackage(state, source) ?: error("These Terraria assets are not installed.")
            val oldState = JSONObject(state.toString())
            val active = sourceFrom(state)
            state.remove(kind.name)
            if (source == TerrariaSource.ANDROID) state.remove("_mobilePackageName")
            if (active == source) {
                val next = inventory.installedTerraria(state).keys.firstOrNull()
                state.put("_terrariaSource", next?.id ?: "")
            }
            removePackage(kind, null, oldState, state, cancelled, progress)
        }

    private fun removePackage(
        kind: PackageKind,
        versionId: String?,
        oldState: JSONObject,
        state: JSONObject,
        cancelled: () -> Boolean,
        progress: (String, Int) -> Unit,
    ) {
        val detached = if (versionId == null) oldState.optJSONObject(kind.name)
            else TmlVersionCatalog(oldState).requireRecord(versionId)
        if (detached?.has(SteamGameLibrary.BUILD) == true) {
            // Only Steam owns the files. A later scan can discover the depot again.
            checkCancelled(cancelled)
            state.put("_transaction", UUID.randomUUID().toString())
            transactions.writeState(state)
            return
        }
        val transaction = UUID.randomUUID().toString()
        state.put("_transaction", transaction)
        val staging = File(paths.gamesDir, ".import-$transaction")
        requireDirectory(staging)
        var journal: JSONObject? = null
        try {
            progress("Removing the selected game assets…", 95)
            val pending =
                transactions.newTransaction(
                    transaction,
                    kind,
                    versionId,
                    oldState,
                    state,
                    removing = true,
                )
            journal = pending
            transactions.commitTransaction(pending, cancelled)
        } catch (failure: Exception) {
            try {
                journal?.let(transactions::rollbackTransaction) ?: deleteTree(staging)
            } catch (rollbackFailure: Exception) {
                failure.addSuppressed(rollbackFailure)
            }
            throw failure
        }
        runCatching { transactions.recoverTransaction() }
        runCatching { progress("Selected game assets removed.", 100) }
    }

    internal fun desktopContentForSteamDownload(): File? = synchronized(installLock) {
        val layouts = inventory.installedTerraria(transactions.readState())
        (layouts[TerrariaSource.STEAM] ?: layouts[TerrariaSource.GOG])?.content
    }

    fun compilerRoot(versionId: String?): File? = synchronized(installLock) {
        val state = transactions.readState()
        if (versionId == null) inventory.installedLayout(PackageKind.TMODLOADER, state)?.root
        else inventory.versionLayout(versionId, TmlVersionCatalog(state).requireRecord(versionId))?.root
    }

    fun installation(versionId: String? = null): InstalledGame? =
        synchronized(installLock) {
            runCatching {
                    val state = transactions.readState()
                    val tml =
                        (if (versionId == null) inventory.installedLayout(PackageKind.TMODLOADER, state)
                        else inventory.versionLayout(versionId, TmlVersionCatalog(state).requireRecord(versionId)))
                            ?: return@synchronized null
                    val source = sourceFrom(state)
                    val kind = terrariaPackage(state, source) ?: return@synchronized null
                    val terraria = inventory.installedLayout(kind, state) ?: return@synchronized null
                    val record = state.getJSONObject(kind.name)
                    if (!supportsTerrariaContent(source, terraria.root, tml.content)) return@synchronized null
                    InstalledGame(
                        tml.root,
                        terraria.root,
                        terraria.content,
                        tml.version,
                        source,
                        requiresSteamVerification = source == TerrariaSource.STEAM && !terraria.fromSteamLibrary &&
                            record.optString("steamAcquisition") !in setOf("download", "legacyVerified"),
                        legacySteamTransaction = if (source == TerrariaSource.STEAM &&
                            !terraria.fromSteamLibrary && !record.has("steamAcquisition"))
                            state.optString("_transaction") else null,
                        mobileApk = record.optJSONObject("mobile")?.optString("apk")?.takeIf { it.isNotBlank() },
                    )
                }
                .getOrNull()
        }

    internal fun rememberLegacySteamVerification(transaction: String) = synchronized(installLock) {
        val state = transactions.readState()
        check(state.optString("_transaction") == transaction && sourceFrom(state) == TerrariaSource.STEAM) {
            "Game assets changed during verification. Restart the game."
        }
        val kind = requireNotNull(terrariaPackage(state, TerrariaSource.STEAM))
        val record = state.getJSONObject(kind.name)
        if (!record.has("steamAcquisition")) {
            record.put("steamAcquisition", "legacyVerified")
            transactions.writeState(state)
        }
    }

    /** Null indicates missing, damaged, or unvalidated package data. */
    fun packageStatus(kind: PackageKind, versionId: String? = null): String? =
        synchronized(installLock) {
            runCatching {
                val state = transactions.readState()
                if (kind == PackageKind.TMODLOADER && versionId != null)
                    inventory.versionLayout(versionId, TmlVersionCatalog(state).requireRecord(versionId))?.version
                else inventory.installedLayout(kind, state)?.version
            }.getOrNull()
        }

    fun terrariaSource(): TerrariaSource? =
        synchronized(installLock) {
            runCatching {
                    val state = transactions.readState()
                    val source = sourceFrom(state)
                    val kind = terrariaPackage(state, source) ?: return@synchronized null
                    source.takeIf { inventory.installedLayout(kind, state) != null }
                }
                .getOrNull()
        }

    internal fun mobileTerrariaIsCurrent(fingerprint: String, targetTml: String, validateProfile: (File) -> Boolean): Boolean =
        synchronized(installLock) {
            val state = transactions.readState()
            val mobile = mobileRecord(state)
            mobile?.optString("apk") == fingerprint && mobile.optString("targetTml") == targetTml &&
                runCatching {
                    val root = inventory.installedLayout(PackageKind.MOBILE_TERRARIA, state)?.root
                    root != null && validateProfile(root)
                }.getOrDefault(false)
        }

    internal fun layoutControlArt(source: String): File? {
        if (source != "pe") return null
        return synchronized(installLock) {
            inventory.installedLayout(PackageKind.MOBILE_TERRARIA, transactions.readState())?.root?.let(MobileContent::convertedControlArt)
        }
    }

    internal fun mobileTerrariaPackageName(): String? = synchronized(installLock) {
        mobileRecord(transactions.readState())?.optString("packageName")?.takeIf { it.isNotBlank() }
    }

    internal fun selectMobilePackage(packageName: String) = synchronized(installLock) {
        requireDirectory(paths.filesDir)
        val state = transactions.readState()
        state.put("_terrariaSource", TerrariaSource.ANDROID.id)
        state.put("_mobilePackageName", packageName)
        transactions.writeState(state)
    }

    internal fun selectTerraria(source: TerrariaSource) = synchronized(installLock) {
        val state = transactions.readState()
        val kind = terrariaPackage(state, source) ?: error("The selected Terraria assets are unavailable.")
        check(inventory.installedLayout(kind, state) != null) { "The selected Terraria assets are unavailable." }
        state.put("_terrariaSource", source.id)
        transactions.writeState(state)
    }

    internal fun recoverBeforeRelocation() = synchronized(installLock) { transactions.recoverTransaction() }

    companion object {
        private val installLock = Any()
    }
}
