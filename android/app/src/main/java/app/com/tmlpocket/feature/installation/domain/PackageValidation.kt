package app.com.tmlpocket.feature.installation.domain

import java.io.File
import java.io.IOException

internal data class PackageLayout(
    val root: File, val content: File, val version: String, val fromSteamLibrary: Boolean = false,
)

internal fun validatePackage(
    kind: PackageKind, directory: File, inputs: PackageStatusCache.Inputs? = null,
    cancelled: () -> Boolean = { false }, validateFiles: ((List<File>) -> Unit)? = null,
): PackageLayout {
    if (!directory.isDirectory) throw IOException("Package directory is missing")
    // Metadata and archive contents cannot nominate paths outside the package.
    val files =
        directory
            .walkTopDown()
            .onEnter {
                rejectLink(it)
                inputs?.watch(it)
                true
            }
            .onFail { _, error -> throw error }
            .asSequence()
            .onEachIndexed { index, _ ->
                if (index % 128 == 0) checkCancelled(cancelled)
                if (validateFiles != null && index >= 100_000) throw IOException("Oversized installation")
            }
            .toList()
    files.forEach { rejectLink(it) }
    validateFiles?.invoke(files)
    inputs?.watchPackageFiles(files)
    if (kind != PackageKind.TMODLOADER) {
        val contents =
            files.filter { it.isDirectory && it.name == "Content" && validContent(it, inputs) }
        val content =
            when {
                contents.size == 1 -> contents.single()
                contents.isEmpty() && validContent(directory, inputs) -> directory
                else ->
                    throw IOException(
                        "Terraria ZIP must contain one Content directory with Images resources"
                    )
            }
        val root = if (content == directory) directory else requireNotNull(content.parentFile)
        if (kind == PackageKind.MOBILE_TERRARIA) {
            val report = readJson(requiredFile(root, "conversion-report.json"))
            check(report.optBoolean("complete") && report.getJSONArray("missing").length() == 0 &&
                report.getInt("required_files") == files.count { it.isFile && it.toPath().startsWith(content.toPath()) }) {
                "Terraria PE asset conversion is incomplete."
            }
            for (name in listOf("Wave Bank.xwb", "Sound Bank.xsb", "TerrariaMusic.xgs")) requiredFile(content, name)
        }
        return PackageLayout(root, content, PackageVersionReader.terraria(root, files))
    }

    val assemblies =
        files.filter { it.isFile && it.name == "tModLoader.dll" && it.length() > 0 }
    if (assemblies.size != 1)
        throw IOException("ZIP must contain one modern tModLoader.dll installation")
    val root = requireNotNull(assemblies.single().parentFile)
    val deps = readJson(requiredFile(root, "tModLoader.deps.json"))
    val runtime =
        readJson(requiredFile(root, "tModLoader.runtimeconfig.json"))
            .getJSONObject("runtimeOptions")
    val frameworks = buildList {
        runtime.optJSONObject("framework")?.let { add(it) }
        runtime.optJSONArray("frameworks")?.let { array ->
            for (index in 0 until array.length()) add(array.getJSONObject(index))
        }
    }
    if (
        frameworks.none {
            it.optString("name") == "Microsoft.NETCore.App" &&
                (it.optString("version").substringBefore('.').toIntOrNull() ?: 0) >= 6
        }
    )
        throw IOException(
            "tModLoader requires a modern Microsoft.NETCore.App runtime configuration"
        )

    val targetName = deps.getJSONObject("runtimeTarget").getString("name")
    val target = deps.getJSONObject("targets").getJSONObject(targetName)
    val libraries = deps.getJSONObject("libraries")
    val libraryFiles =
        files
            .filter {
                it.isFile &&
                    it.length() > 0 &&
                    it.toPath().startsWith(File(root, "Libraries").toPath())
            }
            .groupBy { it.name }
    var foundFna = false
    var detectedVersion = "Imported tModLoader"
    for (library in target.keys()) {
        if (library.startsWith("tModLoader/", ignoreCase = true)) {
            detectedVersion = library.substringAfter('/')
        }
        val entry = target.getJSONObject(library)
        val assets = entry.optJSONObject("runtime") ?: continue
        for (asset in assets.keys()) {
            if (!asset.endsWith(".dll", ignoreCase = true)) continue
            val libraryPath = libraries.optJSONObject(library)?.optString("path").orEmpty()
            val candidates =
                listOf(
                    asset,
                    "Libraries/$asset",
                    "$libraryPath/$asset",
                    "Libraries/$libraryPath/$asset",
                    "Libraries/$library/$asset",
                )
            val resolved =
                candidates
                    .asSequence()
                    .mapNotNull { safeAsset(root, it) }
                    .firstOrNull { it.isFile && it.length() > 0 }
                    // tML relocates flat project/reference assets into Libraries/Name/Version.
                    // FNA.Reference and FNA may both describe the same shipped FNA.dll.
                    ?: (if (
                        !asset.contains('/') && !asset.contains('\\') && !asset.contains(':')
                    )
                        libraryFiles[asset]?.singleOrNull()
                    else null)
                    ?: throw IOException("tModLoader managed dependency is missing: $asset")
            if (resolved.name.equals("FNA.dll", ignoreCase = true)) foundFna = true
        }
    }
    // Some releases ship FNA outside the runtime asset list.
    if (!foundFna)
        foundFna =
            files.any {
                it.isFile &&
                    it.name == "FNA.dll" &&
                    it.length() > 0 &&
                    (it.parentFile == root ||
                        it.toPath().startsWith(File(root, "Libraries/FNA").toPath()))
            }
    if (!foundFna) throw IOException("tModLoader managed FNA.dll is missing")
    val content = File(root, "Content")
    val resource = content.walkTopDown().firstOrNull { it.isFile && it.length() > 0 }
    if (!content.isDirectory || resource == null) {
        throw IOException("tModLoader Content resources are missing")
    }
    inputs?.watch(resource)
    return PackageLayout(root, content, PackageVersionReader.tml(assemblies.single(), detectedVersion))
}

private fun validContent(directory: File, inputs: PackageStatusCache.Inputs?) =
    File(directory, "Images").let { images ->
        images.isDirectory &&
            images.walkTopDown().any {
                if (!it.isFile || !it.extension.equals("xnb", true)) return@any false
                inputs?.watch(it)
                it.length() > 0
            }
    }

private fun safeAsset(root: File, path: String): File? {
    if (path.isBlank() || path.startsWith('/') || path.contains('\\') || path.contains(':'))
        return null
    if (path.split('/').any { it == ".." }) return null
    return File(root, path).takeIf {
        it.canonicalFile.toPath().startsWith(root.canonicalFile.toPath())
    }
}

private fun requiredFile(root: File, name: String) =
    File(root, name).also {
        if (!it.isFile || it.length() == 0L)
            throw IOException("tModLoader package is missing $name")
    }
