package app.com.tmlpocket.feature.stores.deck

internal enum class DeckStep {
    RUNTIME, EXTRACT, ONLINE, CLIENT, OPEN;

    companion object {
        fun forBuild(online: Boolean) = entries.filter { online || it != ONLINE }
    }
}

internal data class DeckSetupState(
    val step: DeckStep = DeckStep.RUNTIME,
    val sample: DeckProgress.Sample? = null,
    val extractedMiB: Long = 0,
    val packageIndex: Int = 0,
    val packageCount: Int = 0,
    val error: String? = null,
    val retry: Boolean = false,
    val notice: String? = null,
) {
    val downloading get() = sample != null && sample.done < sample.total && error == null
    val percent get() = sample?.takeIf { downloading && it.total > 0 }?.let {
        (it.done * 100 / it.total).toInt().coerceIn(0, 99)
    }
}
