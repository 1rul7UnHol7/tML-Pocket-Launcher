package app.com.tmlpocket.feature.installation.domain

import java.io.File

enum class PackageKind {
    TERRARIA,
    TERRARIA_STEAM,
    TERRARIA_GOG,
    MOBILE_TERRARIA,
    TMODLOADER,
}

enum class TerrariaSource(val id: String) {
    STEAM("steam"),
    GOG("gog"),
    ANDROID("android"),

    ;

    companion object {
        fun fromId(id: String): TerrariaSource =
            entries.firstOrNull { it.id == id } ?: error("Unknown Terraria source.")
    }
}

data class InstalledTmlVersion(
    val id: String,
    val version: String,
    val active: Boolean,
    val content: File?,
) {
    val available: Boolean get() = content != null
}

data class InstalledGame(
    val tmlRoot: File,
    val terrariaRoot: File,
    val contentRoot: File,
    val version: String,
    val terrariaSource: TerrariaSource = TerrariaSource.STEAM,
    val requiresSteamVerification: Boolean = terrariaSource == TerrariaSource.STEAM,
    val legacySteamTransaction: String? = null,
    val mobileApk: String? = null,
)
