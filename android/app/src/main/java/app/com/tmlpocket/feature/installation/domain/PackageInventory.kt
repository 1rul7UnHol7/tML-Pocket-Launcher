package app.com.tmlpocket.feature.installation.domain

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal class PackageInventory(private val paths: PackagePaths, private val steam: SteamGameLibrary? = null) {
    private val statusCache = PackageStatusCache<PackageLayout>()

    fun installedVersions(catalog: TmlVersionCatalog, cache: PackageStatusCache<PackageLayout>? = null): List<InstalledTmlVersion> =
        catalog.records
            .map { (id, record) ->
                val layout = runCatching { versionLayout(id, record, cache) }.getOrNull()
                InstalledTmlVersion(
                    id,
                    layout?.version ?: record.optString("version", "unknown version"),
                    catalog.activeId == id,
                    layout?.content,
                )
            }
            .sortedWith(
                compareByDescending<InstalledTmlVersion> { it.active }
                    .thenByDescending { it.version }
            )

    /** Only launcher snapshots may reuse validation results. Launch and recovery always validate in full. */
    fun launcherStatus(state: JSONObject, versionId: String?, mobilePackages: List<MobilePackage>, useCache: Boolean = false): JSONObject {
        val cache = if (useCache) statusCache.apply { begin(state.optString("_transaction")) } else null
        val catalog = TmlVersionCatalog(state)
        val versions = installedVersions(catalog, cache)
        val selectedId = versionId ?: catalog.activeId
        val tml = versions.firstOrNull { it.id == selectedId && it.available }
        val source = sourceFrom(state)
        val editions = installedTerraria(state, cache)
        val terraria = editions[source]
        val useMobile = source == TerrariaSource.ANDROID || TerrariaSource.entries.none { terrariaPackage(state, it) != null }
        val mobileRecord = mobileRecord(state)
        val preferred = state.optString("_mobilePackageName").ifBlank { mobileRecord?.optString("packageName").orEmpty() }
        val mobile = if (useMobile) mobilePackages.find { it.packageName == preferred } ?: mobilePackages.firstOrNull() else null
        val fingerprint = mobile?.fingerprint
        val needsInitialization = mobile != null && (terraria == null ||
            mobileRecord?.optString("apk")?.substringBeforeLast(':') != fingerprint?.substringBeforeLast(':'))
        val hasSource = if (useMobile) mobile != null else terraria != null
        val compatible = hasSource && tml?.content != null && (needsInitialization ||
            terraria != null && supportsTerrariaContent(source, terraria.root, tml.content))
        val effectiveSource = if (useMobile) TerrariaSource.ANDROID else source
        val version = if (useMobile) mobile?.version else terraria?.version
        return JSONObject()
            .put("packageRevision", paths.stateFile.lastModified())
            .put("androidPackage", mobile?.packageName)
            .put("androidNeedsInitialization", needsInitialization)
            .put("terraria", version ?: JSONObject.NULL)
            .put("terrariaSource", if (hasSource) effectiveSource.id else JSONObject.NULL)
            .put("installedTerraria", JSONArray(editions.map { (edition, layout) ->
                JSONObject().put("source", edition.id).put("version", layout.version)
                    .put("active", edition == effectiveSource && hasSource && !needsInitialization)
                    .put("hasPeTextures", edition == TerrariaSource.ANDROID &&
                        MobileContent.convertedControlArt(layout.root) != null)
            }))
            .put("tml", tml?.version ?: JSONObject.NULL)
            .put("peContentMismatch", useMobile && hasSource && tml != null && !compatible)
            .put("installedVersions", JSONArray(versions.map {
                JSONObject().put("id", it.id).put("version", it.version)
                    .put("active", it.id == selectedId).put("available", it.available)
            }))
            .put("ready", compatible)
    }

    fun installedTerraria(state: JSONObject, cache: PackageStatusCache<PackageLayout>? = null): Map<TerrariaSource, PackageLayout> =
        TerrariaSource.entries.mapNotNull { source ->
            val kind = terrariaPackage(state, source) ?: return@mapNotNull null
            runCatching { installedLayout(kind, state, cache) }.getOrNull()?.let { source to it }
        }.toMap()

    fun installedLayout(kind: PackageKind, state: JSONObject, cache: PackageStatusCache<PackageLayout>? = null): PackageLayout? {
        if (kind == PackageKind.TMODLOADER) {
            val catalog = TmlVersionCatalog(state)
            val id = catalog.activeId ?: return null
            return versionLayout(id, catalog.requireRecord(id), cache)
        }
        val record = state.optJSONObject(kind.name) ?: return null
        return recordedLayout(kind, paths.packageDirectory(kind), record, cache)
    }

    fun versionLayout(id: String, record: JSONObject, cache: PackageStatusCache<PackageLayout>? = null) =
        recordedLayout(PackageKind.TMODLOADER, paths.packageDirectory(PackageKind.TMODLOADER, id), record, cache)

    private fun recordedLayout(kind: PackageKind, directory: File, record: JSONObject, cache: PackageStatusCache<PackageLayout>?): PackageLayout? {
        if (record.has(SteamGameLibrary.BUILD)) return steam?.resolve(kind, record, cache)
        rejectLink(paths.filesDir)
        rejectLink(paths.gamesDir)
        rejectLink(directory)
        val layout = try {
            cache?.get(directory) { validatePackage(kind, directory, it) } ?: validatePackage(kind, directory)
        } catch (failure: Exception) {
            statusCache.invalidate(directory)
            throw failure
        }
        if (
            relative(directory, layout.root) != record.getString("root") ||
                relative(directory, layout.content) != record.getString("content")
        )
            return null
        return layout.copy(
            version =
                PackageVersionReader.installed(kind, record.getString("version"), layout.version)
        )
    }
}

// Older installations and unrecognized metadata never imply a DRM-free source.
internal fun sourceFrom(state: JSONObject): TerrariaSource =
    TerrariaSource.entries.firstOrNull { it.id == state.optString("_terrariaSource") }
        ?: if (state.optBoolean("_useMobileTerraria") && !state.has("_terrariaSource")) TerrariaSource.ANDROID
        else legacyDesktopSource(state)

// Unrecognized legacy metadata never implies a DRM-free source.
private fun legacyDesktopSource(state: JSONObject): TerrariaSource =
    if (state.optJSONObject(PackageKind.TERRARIA.name)?.optString("source") == "gog") TerrariaSource.GOG
    else TerrariaSource.STEAM

internal fun terrariaPackage(state: JSONObject, source: TerrariaSource): PackageKind? {
    val kind = when (source) {
        TerrariaSource.ANDROID -> PackageKind.MOBILE_TERRARIA
        TerrariaSource.STEAM -> PackageKind.TERRARIA_STEAM
        TerrariaSource.GOG -> PackageKind.TERRARIA_GOG
    }
    return when {
        state.has(kind.name) -> kind
        source != TerrariaSource.ANDROID && state.has(PackageKind.TERRARIA.name)
            && source == legacyDesktopSource(state) -> PackageKind.TERRARIA
        else -> null
    }
}

internal fun supportsTerrariaContent(source: TerrariaSource, terrariaRoot: File, tmlContent: File): Boolean =
    source != TerrariaSource.ANDROID ||
        runCatching { MobileContent.hasTmlTextures(terrariaRoot, tmlContent) }.getOrDefault(false)

internal fun mobileRecord(state: JSONObject) =
    state.optJSONObject(PackageKind.MOBILE_TERRARIA.name)?.optJSONObject("mobile")
