package app.com.tmlpocket.feature.game

internal object GameSurfacePolicy {
    // Retaining a child surface keeps SDL alive in the background, but some
    // system FPS monitors only track frames submitted to the SurfaceView holder.
    @JvmStatic
    fun retainForLoading(api: Int, enabled: Boolean): Boolean = api >= 29 && enabled
}
