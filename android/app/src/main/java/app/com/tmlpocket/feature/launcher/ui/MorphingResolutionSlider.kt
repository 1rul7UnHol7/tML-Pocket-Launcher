package app.com.tmlpocket.feature.launcher.ui

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

private data class ResolutionStage(
    val stage: Int,
    val percent: Int,
)

private val RESOLUTION_STAGES = listOf(
    ResolutionStage(1, 30),
    ResolutionStage(2, 45),
    ResolutionStage(3, 60),
    ResolutionStage(4, 75),
    ResolutionStage(5, 90),
    ResolutionStage(6, 100),
)

internal val RESOLUTION_STAGE_PERCENTS = RESOLUTION_STAGES.map { it.percent }

internal fun nearestResolutionStageIndex(percent: Int): Int {
    var bestIdx = RESOLUTION_STAGES.lastIndex
    var bestDiff = Int.MAX_VALUE
    RESOLUTION_STAGES.forEachIndexed { i, stage ->
        val d = kotlin.math.abs(stage.percent - percent)
        if (d < bestDiff) {
            bestDiff = d
            bestIdx = i
        }
    }
    return bestIdx
}

internal fun computeEffectiveResolution(
    deviceW: Int,
    deviceH: Int,
    percent: Int,
    fixed1080p: Boolean,
    customEnabled: Boolean,
    customW: Int,
    customH: Int,
): Pair<Int, Int> {
    if (customEnabled && customW > 0 && customH > 0) return customW to customH
    if (fixed1080p) return 2400 to 1080
    val normW = max(deviceW, deviceH).coerceAtLeast(800)
    val normH = min(deviceW, deviceH).coerceAtLeast(480)
    if (percent >= 100) return normW to normH
    val floorW = 480.0
    val floorH = 270.0
    val minScale = max(floorW / normW, floorH / normH)
    val scale = min(1.0, max(percent / 100.0, minScale))
    return min(normW, ceil(normW * scale).toInt()) to min(normH, ceil(normH * scale).toInt())
}
