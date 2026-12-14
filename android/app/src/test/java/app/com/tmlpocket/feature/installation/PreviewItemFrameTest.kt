package app.com.tmlpocket.feature.installation

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewItemFrameTest {
    @Test fun vanillaFoodAndAnimationsMatchGameRegistration() {
        val counts = (0..5455).groupingBy { PreviewItemFrame.vanilla(it) }.eachCount()
        assertEquals(84, counts[3])
        assertEquals(14, counts[4])
        assertEquals(1, counts[8])
        fun check(id: Int, w: Int, h: Int, expected: Int) {
            assertEquals(expected, PreviewItemFrame.height(w, h, PreviewItemFrame.vanilla(id)) { error("registered") })
        }
        check(2268, 30, 90, 30) // Pho
        check(967, 12, 51, 17)
        check(2426, 34, 54, 18)
        check(4614, 14, 102, 34)
        check(75, 22, 208, 26)
        check(520, 22, 112, 28)
        check(4070, 24, 96, 24)
        for (id in listOf(-1, 0, 2269, 4038, 5276, 6000)) assertEquals(0, PreviewItemFrame.vanilla(id))
    }

    @Test fun unrelatedSilhouettesSeparatedByGapsDoNotNeedMaskOverlap() {
        for (h in listOf(90, 88)) {
            val pixels = IntArray(30 * h) {
                val y = it / 30
                val x = it % 30
                if (y in 2..22 && x in 2..25 || y in 54..57 && x in 4..20 || y in 70..74 && x in 12..15) -1 else 0
            }
            assertEquals(30, PreviewItemFrame.height(30, h, 0) { pixels })
            assertEquals(30, PreviewItemFrame.height(30, h, 3) { error("known count") })
        }
    }

    @Test fun continuousAndDisconnectedTallStillsAreKeptIntact() {
        val staff = IntArray(24 * 96) {
            val x = it % 24
            val y = it / 24
            if (y in 1..9 && x in 4..19 || y in 14..94 && x in 10..13) -1 else 0
        }
        assertEquals(96, PreviewItemFrame.height(24, 96, 0) { staff })
        assertEquals(96, PreviewItemFrame.height(24, 96, 0) { IntArray(24 * 96) { -1 } })
    }

    @Test fun calamityStripsDoNotRequireSquareFrames() {
        fun check(name: String, w: Int, h: Int, expected: Int) {
            val n = PreviewItemFrame.registered("CalamityMod", name)
            assertEquals(expected, PreviewItemFrame.height(w, h, n) { error("known pitch") })
        }
        check("AshesofCalamity", 30, 160, 32)
        check("ShadowspecBar", 38, 320, 40)
        check("UniverseSplitter", 54, 76 * 14, 76)
        assertEquals(0, PreviewItemFrame.registered("OtherMod", "ShadowspecBar"))
        assertEquals(32, PreviewItemFrame.height(30, 32, 5) { error("still") })
    }

    @Test fun repeatedMasksWithAndWithoutFinalPadding() {
        for (h in listOf(160, 158)) {
            assertEquals(32, PreviewItemFrame.height(30, h, 0) {
                IntArray(30 * h) { if ((it / 30) % 32 in 3..27 && (it % 30) in 2..25) -1 else 0 }
            })
        }
    }

    @Test fun tallStillAndEmptyImagesAreNotCut() {
        assertEquals(144, PreviewItemFrame.height(24, 144, 0) { IntArray(24 * 144) { if (it % 24 in 9..13) -1 else 0 } })
        assertEquals(160, PreviewItemFrame.height(30, 160, 0) { IntArray(30 * 160) })
    }

    @Test fun fallbackDoesNotReplaceLocalizedGameDetails() {
        assertEquals("中文名", PreviewItemText.choose("Item", "中文名", true))
        assertEquals("中文附加效果", PreviewItemText.choose("中文附加效果", "说明", true))
        assertEquals("Item", PreviewItemText.choose("Item", "中文名", false))
        assertEquals("full effect", PreviewItemText.choose("full effect", "base", true))
        assertEquals("说明", PreviewItemText.choose("", "说明", true))
    }
}
