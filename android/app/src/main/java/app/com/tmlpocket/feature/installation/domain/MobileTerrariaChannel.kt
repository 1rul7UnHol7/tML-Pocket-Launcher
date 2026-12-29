package app.com.tmlpocket.feature.installation.domain

internal enum class MobileTerrariaChannel(
    val id: String,
    val packageName: String,
) {
    GOOGLE_PLAY(
        "google-play",
        "com.and.games505.TerrariaPaid",
    ),
    GOOGLE_PLAY_JAPAN(
        "google-play-jp",
        "jp.co.spikechunsoft.android.terrariajp",
    ),
}
