package app.com.tmlpocket.feature.launcher.ui

import org.junit.Assert.*
import org.junit.Test

class FlowingGlassBackdropTest {
    @Test fun flowMovesContinuouslyAndLoopsWithoutACut() {
        for (i in 0..3) {
            val start = flowCenter(i, 0)
            assertEquals(start, flowCenter(i, GlassFlowPeriodNanos))
            assertTrue((flowCenter(i, GlassFlowPeriodNanos - 16_666_667L) - start).getDistance() < .006f)
            assertTrue((flowCenter(i, GlassFlowPeriodNanos / 4) - start).getDistance() > .2f)
            for (step in 0..120) {
                val center = flowCenter(i, GlassFlowPeriodNanos * step / 120)
                assertTrue(center.x in 0f..1f && center.y in 0f..1f)
            }
        }
    }
}
