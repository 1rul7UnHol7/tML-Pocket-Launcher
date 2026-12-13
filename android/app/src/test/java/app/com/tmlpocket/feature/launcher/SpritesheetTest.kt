package app.com.tmlpocket.feature.launcher

import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpritesheetTest {
    private fun makeAlphaSheet(
        width: Int,
        height: Int,
        paintCell: (x: Int, y: Int) -> Boolean,
    ): (Int, BooleanArray) -> Unit = { y, out ->
        for (x in 0 until width) out[x] = paintCell(x, y)
    }

    @Test
    fun detectsHorizontalCampfireStripAndCrispPixels() {
        val width = 512
        val height = 56
        val spec = SpritesheetAnalyzer.detect(
            width = width,
            height = height,
            readRowOpaque = makeAlphaSheet(width, height) { x, y ->
                val localX = x % 64
                localX in 4..60 && y in 5..51
            },
        )
        assertEquals(8, spec.columns)
        assertEquals(1, spec.rows)
        assertEquals(8, spec.frameCount)
        assertTrue(spec.crispPixels)
        assertTrue(spec.autoDetected)
        assertTrue(spec.isSpritesheet)
    }

    @Test
    fun detectsLaunchCampfirePngIfPresent() {
        val candidates = listOf(
            File("launch-campfire.png"),
            File("../launch-campfire.png"),
            File("../../launch-campfire.png"),
        )
        val file = candidates.firstOrNull(File::isFile) ?: return
        val img = ImageIO.read(file)
        val w = img.width
        val h = img.height
        val spec = SpritesheetAnalyzer.detect(
            width = w,
            height = h,
            readRowOpaque = { y, out ->
                for (x in 0 until w) {
                    val alpha = (img.getRGB(x, y) ushr 24) and 0xFF
                    out[x] = alpha >= 16
                }
            },
        )
        assertEquals(8, spec.columns)
        assertEquals(1, spec.rows)
        assertEquals(8, spec.frameCount)
        assertEquals(64, spec.frameWidth(w))
        assertEquals(56, spec.frameHeight(h))
        assertTrue(spec.crispPixels)
        assertTrue(spec.autoDetected)
    }

    @Test
    fun detectsVerticalTerrariaStyleStrip() {
        val width = 48
        val height = 384
        val spec = SpritesheetAnalyzer.detect(
            width = width,
            height = height,
            readRowOpaque = makeAlphaSheet(width, height) { x, y ->
                val localY = y % 48
                x in 6..41 && localY in 4..43
            },
        )
        assertEquals(1, spec.columns)
        assertEquals(8, spec.rows)
        assertEquals(8, spec.frameCount)
        assertTrue(spec.crispPixels)
    }

    @Test
    fun detects2dGridWithTrailingEmptyCells() {
        val width = 256
        val height = 128
        val spec = SpritesheetAnalyzer.detect(
            width = width,
            height = height,
            readRowOpaque = makeAlphaSheet(width, height) { x, y ->
                val col = x / 64
                val row = y / 64
                val index = row * 4 + col
                val localX = x % 64
                val localY = y % 64
                index < 6 && localX in 8..55 && localY in 8..55
            },
        )
        assertEquals(4, spec.columns)
        assertEquals(2, spec.rows)
        assertEquals(6, spec.frameCount)
        assertTrue(spec.crispPixels)
    }

    @Test
    fun detectsOpaqueSquareStripWithoutSplittingWallpaper() {
        val strip = SpritesheetAnalyzer.detect(
            width = 512,
            height = 64,
            readRowOpaque = { _, out -> out.fill(true) },
        )
        assertEquals(8, strip.columns)
        assertEquals(1, strip.rows)
        assertEquals(8, strip.frameCount)
        assertTrue(strip.crispPixels)

        val wallpaper = SpritesheetAnalyzer.detect(
            width = 1920,
            height = 1080,
            readRowOpaque = { _, out -> out.fill(true) },
            background = true,
        )
        assertFalse(wallpaper.isSpritesheet)
        assertEquals(1, wallpaper.columns)
        assertEquals(1, wallpaper.rows)
    }

    @Test
    fun avoidsSplittingTwoPartLogoOrBackgroundGrid() {
        val twoPartLogo = SpritesheetAnalyzer.detect(
            width = 400,
            height = 100,
            readRowOpaque = makeAlphaSheet(400, 100) { x, y ->
                (x in 10..180 || x in 220..390) && y in 15..85
            },
        )
        assertFalse(twoPartLogo.isSpritesheet)

        val bgTwoByTwo = SpritesheetAnalyzer.detect(
            width = 256,
            height = 256,
            readRowOpaque = makeAlphaSheet(256, 256) { x, y ->
                (x % 128) in 10..118 && (y % 128) in 10..118
            },
            background = true,
        )
        assertFalse(bgTwoByTwo.isSpritesheet)
    }

    @Test
    fun normalizesAndRoundTripsSpecJson() {
        val raw = SpritesheetSpec(columns = 0, rows = 99, frameCount = 5000, fps = 120, crispPixels = true, autoDetected = true)
        val normalized = raw.normalized()
        assertEquals(1, normalized.columns)
        assertEquals(64, normalized.rows)
        assertEquals(64, normalized.frameCount)
        assertEquals(60, normalized.fps)

        val decoded = SpritesheetSpec.fromJsonString(normalized.toJsonString())
        assertEquals(normalized, decoded)
    }

    @Test
    fun detectsAnimatedVsStaticGifAndWebp() {
        val staticGif = byteArrayOf(
            'G'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), '8'.code.toByte(), '9'.code.toByte(), 'a'.code.toByte(),
            1, 0, 1, 0, 0x00, 0, 0,
            0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0x00, 2, 2, 0x44, 0x01, 0,
            0x3B,
        )
        val animGif = byteArrayOf(
            'G'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), '8'.code.toByte(), '9'.code.toByte(), 'a'.code.toByte(),
            1, 0, 1, 0, 0x00, 0, 0,
            0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0x00, 2, 2, 0x44, 0x01, 0,
            0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0x00, 2, 2, 0x44, 0x01, 0,
            0x3B,
        )
        assertFalse(AnimatedContainerDetector.isAnimatedGif(ByteArrayInputStream(staticGif)))
        assertTrue(AnimatedContainerDetector.isAnimatedGif(ByteArrayInputStream(animGif)))

        val staticWebp = byteArrayOf(
            'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(), 24, 0, 0, 0,
            'W'.code.toByte(), 'E'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte(),
            'V'.code.toByte(), 'P'.code.toByte(), '8'.code.toByte(), 'X'.code.toByte(), 10, 0, 0, 0,
            0x10, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        )
        val animWebp = staticWebp.copyOf().apply { this[20] = 0x12 }
        assertFalse(AnimatedContainerDetector.isAnimatedWebp(ByteArrayInputStream(staticWebp)))
        assertTrue(AnimatedContainerDetector.isAnimatedWebp(ByteArrayInputStream(animWebp)))
    }

    @Test
    fun frameBoundsTileNonDivisibleImages() {
        // 3 columns on a 500px wide image: boundaries fall at 0, 166, 333, 500 with no gaps.
        assertArrayEquals(intArrayOf(0, 0, 166, 50), spritesheetFrameBounds(500, 100, 3, 2, 0))
        assertArrayEquals(intArrayOf(166, 0, 333, 50), spritesheetFrameBounds(500, 100, 3, 2, 1))
        assertArrayEquals(intArrayOf(333, 50, 500, 100), spritesheetFrameBounds(500, 100, 3, 2, 5))
        assertArrayEquals(intArrayOf(320, 0, 384, 56), spritesheetFrameBounds(512, 56, 8, 1, 5))
        assertArrayEquals(intArrayOf(448, 0, 512, 56), spritesheetFrameBounds(512, 56, 8, 1, 7))
    }

    @Test
    fun rasterSamplingCapsStaticPhotosWithoutShrinkingSpritesheetFrames() {
        val staticSpec = SpritesheetSpec()
        // A 2560px static photo used as the loading animation keeps a 1024px side, not 512px.
        assertEquals(4, LoadingArtwork.rasterSampleSize(2560, 1158, staticSpec, cover = false))
        // The same photo as a full-screen background keeps a 1600px side.
        assertEquals(2, LoadingArtwork.rasterSampleSize(2560, 1158, staticSpec, cover = true))
        // A small spritesheet frame is never sampled down on the animation surface.
        val sheet = SpritesheetSpec(columns = 8, rows = 1, frameCount = 8)
        assertEquals(1, LoadingArtwork.rasterSampleSize(512, 56, sheet, cover = false))
        // The 1024px animation cap still applies to very large static images.
        assertEquals(8, LoadingArtwork.rasterSampleSize(8000, 8000, staticSpec, cover = false))
    }
}
