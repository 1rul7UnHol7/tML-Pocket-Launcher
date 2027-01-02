package app.com.tmlpocket.feature.game

import app.com.tmlpocket.feature.settings.LauncherSettings
import org.json.JSONObject

internal object GameSurfacePolicy {
    // Retaining a child surface keeps SDL alive in the background, but some
    // system FPS monitors only track frames submitted to the SurfaceView holder.
    @JvmStatic
    fun retainForLoading(api: Int, enabled: Boolean): Boolean = api >= 29 && enabled

    /**
     * Returns the explicit landscape resolution whose aspect ratio the game surface should match,
     * or null when aspect fitting is off or the backbuffer already tracks the native display ratio.
     */
    fun resolveAspectTarget(preferences: JSONObject): Pair<Int, Int>? {
        if (!preferences.optBoolean("keepAspectRatio", false)) return null
        if (preferences.optBoolean("decoupledWorldScale", false)) return null
        val customW = preferences.optInt("customResolutionWidth", 0)
        val customH = preferences.optInt("customResolutionHeight", 0)
        val useCustom = preferences.optBoolean("customResolutionEnabled", false) &&
            customW in LauncherSettings.MIN_CUSTOM_RESOLUTION_WIDTH..LauncherSettings.MAX_CUSTOM_RESOLUTION_WIDTH &&
            customH in LauncherSettings.MIN_CUSTOM_RESOLUTION_HEIGHT..LauncherSettings.MAX_CUSTOM_RESOLUTION_HEIGHT &&
            customW >= customH
        if (useCustom) return customW to customH
        if (preferences.optBoolean("fixed1080p", false)) return 2400 to 1080
        return null
    }

    /**
     * Fits [targetWidth]x[targetHeight] inside [containerWidth]x[containerHeight] with integer
     * cross-multiplication so pillarbox/letterbox surfaces stay exact without stretching.
     */
    fun computeFittedSurfaceSize(
        containerWidth: Int,
        containerHeight: Int,
        targetWidth: Int,
        targetHeight: Int,
    ): Pair<Int, Int> {
        if (containerWidth <= 0 || containerHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) {
            return containerWidth.coerceAtLeast(0) to containerHeight.coerceAtLeast(0)
        }
        val lhs = targetWidth.toLong() * containerHeight.toLong()
        val rhs = containerWidth.toLong() * targetHeight.toLong()
        val fittedW: Int
        val fittedH: Int
        when {
            lhs < rhs -> {
                fittedH = containerHeight
                fittedW = ((containerHeight.toLong() * targetWidth.toLong() + targetHeight / 2L) / targetHeight.toLong())
                    .toInt().coerceIn(1, containerWidth)
            }
            lhs > rhs -> {
                fittedW = containerWidth
                fittedH = ((containerWidth.toLong() * targetHeight.toLong() + targetWidth / 2L) / targetWidth.toLong())
                    .toInt().coerceIn(1, containerHeight)
            }
            else -> {
                fittedW = containerWidth
                fittedH = containerHeight
            }
        }
        // Snap near-matches (e.g. rounded 1066x480 on 1600x720) to full container to avoid 1-2px slivers.
        if (containerWidth - fittedW <= 2 && containerHeight - fittedH <= 2) {
            return containerWidth to containerHeight
        }
        val alignedW = if (fittedW < containerWidth && fittedW > 2) fittedW and 1.inv() else fittedW
        val alignedH = if (fittedH < containerHeight && fittedH > 2) fittedH and 1.inv() else fittedH
        return alignedW to alignedH
    }
}
