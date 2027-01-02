package app.com.tmlpocket.feature.installation.domain

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CancellationException
import org.json.JSONObject

internal class PackagePaths(val filesDir: File) {
    val gamesDir
        get() = File(filesDir, "games")

    val stateFile
        get() = File(filesDir, "installed-packages.json")

    val journalFile
        get() = File(filesDir, ".package-install-transaction.json")

    fun packageDirectory(kind: PackageKind, versionId: String? = null): File {
        versionId?.let(TmlVersionCatalog::checkId)
        return File(
            gamesDir,
            when {
                kind == PackageKind.TERRARIA -> "terraria"
                kind == PackageKind.TERRARIA_STEAM -> "terraria-steam"
                kind == PackageKind.TERRARIA_GOG -> "terraria-gog"
                kind == PackageKind.MOBILE_TERRARIA -> "terraria-android"
                versionId == null || versionId == TmlVersionCatalog.LEGACY_ID -> "tmodloader"
                else -> "tmodloader-$versionId"
            },
        )
    }
}

private const val MAX_JSON_BYTES = 16L * 1024 * 1024

internal fun readJson(file: File): JSONObject {
    if (file.length() > MAX_JSON_BYTES)
        throw IOException("Package JSON is too large: ${file.name}")
    return try {
        JSONObject(file.readText())
    } catch (failure: Exception) {
        throw IOException("Invalid package JSON: ${file.name}", failure)
    }
}

internal fun relative(base: File, file: File) =
    base.toPath().relativize(file.toPath()).toString().replace('\\', '/')

internal fun requireDirectory(file: File) {
    rejectLink(file)
    if (!file.isDirectory && !file.mkdirs())
        throw IOException("Cannot create package directory: $file")
}

internal fun rejectLink(file: File) {
    if (Files.isSymbolicLink(file.toPath()))
        throw IOException("Symbolic links are unsupported in package storage: $file")
}

internal fun checkCancelled(cancelled: () -> Boolean) {
    if (cancelled() || Thread.currentThread().isInterrupted)
        throw CancellationException("Package import cancelled")
}
