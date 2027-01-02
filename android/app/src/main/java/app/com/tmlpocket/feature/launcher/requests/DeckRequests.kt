package app.com.tmlpocket.feature.launcher.requests

import app.com.tmlpocket.feature.installation.domain.InstalledGame
import org.json.JSONObject

internal sealed interface DeckLaunchCheck {
    data class Ready(val version: String) : DeckLaunchCheck
    enum class Blocked : DeckLaunchCheck { INSTANCE, TML, TERRARIA, VERIFICATION, RUNTIME }
}

/** Steam Play is a request to launch the selected Android instance, never proof of installation. */
internal fun checkDeckLaunch(
    sameInstance: Boolean,
    installation: () -> InstalledGame?,
    packages: () -> JSONObject,
    hasRuntime: () -> Boolean,
): DeckLaunchCheck {
    if (!sameInstance) return DeckLaunchCheck.Blocked.INSTANCE
    val game = installation()
    if (game?.requiresSteamVerification == true) return DeckLaunchCheck.Blocked.VERIFICATION
    val version = game?.version ?: run {
        val status = packages()
        if (status.isNull("tml")) return DeckLaunchCheck.Blocked.TML
        // The normal launch worker converts an installed Android edition after Steam exits.
        if (!status.optBoolean("androidNeedsInitialization") || !status.optBoolean("ready"))
            return DeckLaunchCheck.Blocked.TERRARIA
        status.getString("tml")
    }
    return if (hasRuntime()) DeckLaunchCheck.Ready(version) else DeckLaunchCheck.Blocked.RUNTIME
}
