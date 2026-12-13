package app.com.tmlpocket.feature.installation

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.concurrent.CancellationException

/** Column-major, one byte per tile. Background indices below 64 may receive a mod wall. */
internal class WorldAtlas private constructor(val header: WorldHeader) {
    val pixels = ByteArray(header.width * header.height)
    val colors = IntArray(256) { 0xff000000.toInt() }
    var incomplete = false
        private set
    var modBlocks = 0
        private set
    private val materials = HashMap<String, Byte>()
    private val walls = HashMap<String, Byte>()

    init {
        fun palette(start: Int, vararg values: Int) {
            values.forEachIndexed { i, rgb -> colors[start + i] = rgb or 0xff000000.toInt() }
        }
        // Cavities, natural walls and constructed walls.
        palette(0, 0x1b1923,0x312536,0x2b2430,0x491d28,0x55392e,0x41404e,0x634234,0x473660,
            0x873849,0x425579,0x405733,0x846039,0x794127,0x45345b,0x344d67,0x644558)
        palette(16,0x233b51,0x425b70,0x303648,0x61473b,0x5e2332,0x174259,0x3a245d,0x4f5c36,
            0x253645,0x11202e,0x743930,0x7e5e23,0x342c50,0x4b4459,0x326057,0x344a5b)
        for (i in 0..31) {
            val f = i / 31f
            colors[32+i] = rgb((23+118*f).toInt(),(37+173*f).toInt(),(86+159*f).toInt())
        }
        // Terrain, plants, structures, ores and liquids.
        palette(64,0x98654a,0x797781,0x65c744,0x4ea14a,0x794634,0x74549c,0x9c97d2,0xdb4255,
            0x883442,0x458e42,0x709047,0x2bbb61,0x97b253,0xe3c277,0xab8050,0xd99749,
            0xddeef8,0x86c9e9,0x9fc5ff,0xa7c8d4,0x9d81bf,0x20bbae,0x7c4459,0x443942,
            0x9c8582,0x4b3744,0xad3844,0x6fcbff,0xf1a046,0xffdf74,0x779ee2,0xf7dbf1)
        palette(96,0xbc8350,0xf0bf74,0xcceaf2,0x9f6a42,0xfae5ae,0xf8cf40,0xc35342,0x76849b,
            0x886eab,0x4a82ae,0x63a788,0xd47588,0xb5502f,0xeb954e,0x7e5837,0xba8f76,
            0x3b83e5,0xff6328,0xeaa733,0xe198ff,0xe09056,0xe9e6cd,0xebc753,0x64c5c8,
            0x657798,0xeba6c7,0x9ab963,0x944fc3,0xe39439,0x50e9cf,0x5374dc,0x87c185)
        palette(128,0xc5e0ed,0x91a7ba,0x628d9c,0xffd85b,0xfa9e4e,0x5df8f8,0xee6388,0xa67652,
            0x18556e,0x26acc1,0x69ddd1,0x364959,0x1e2b40,0x90b04a,0xc6cc65,0x725eae,
            0xefa750,0xab3744,0x722335,0xf48854,0x9c5260,0xb05a9d,0xa579ec,0x4f9781)
        palette(152,0xd8a4e5,0x62c1ad,0xe2be63,0xe09d76,0xb989bb,0x91aacd,0x93c663,0x8b72d1)
        palette(160,0xd44d50,0xf29139,0xf9d64a,0xadce45,0x5cbc57,0x4fd493,0x56d5db,0x4188df,
            0x5e60d3,0x9a58d1,0xc05ed5,0xe7588c,0x2a2932,0xf9f5ef,0x9b99a5,0x9d6441)
    }

    private fun rgb(r: Int, g: Int, b: Int) = (255 shl 24) or (r shl 16) or (g shl 8) or b

    private fun tile(id: Int): Int = when (id) {
        0 -> 64; 1 -> 65; 2,477 -> 66; 3,24,61,71,73,74,82,83,84,110,113,201,205 -> 67
        5,72,323,583,584,585,586,587,588,589 -> 68
        23,25,32,112,398,400 -> 69; 26,31,117,116,163,402,403 -> 70
        199,203,234,352,399,401 -> 71; 200,204 -> 72
        59 -> 74; 60,70,661 -> 75; 52,62,69,115,382 -> 76
        53,123 -> 77; 396,397,404 -> 78; 225,229 -> 79
        147,189,460 -> 80; 161,162,224 -> 81; 164 -> 82; 196 -> 83
        109 -> 84; 211 -> 85; 37,58 -> 86; 56,57 -> 87; 368 -> 88; 75,76 -> 89
        51 -> 98; 4,33,34,42,49,93,95,100,149,215 -> 100; 21,467 -> 101
        10,11,14,15,16,17,18,19,30,124,158,191,192,213,214,321 -> 96
        6,7,166 -> 116; 8,167,168 -> 117; 9,169 -> 118; 22,107,221 -> 120
        12,108 -> 121; 111,222 -> 122; 63,64,65,66,67,68,178 -> 123
        48,232 -> 126; 54 -> 98; 41 -> 109; 43 -> 103; 44 -> 116; 45 -> 102
        39,156,157 -> 103; 38 -> 99; 40 -> 97; 118,119,120,121,122 -> 105
        176,177 -> 110; 190 -> 104; 226 -> 108; 383 -> 127
        else -> 96 + ((id * 37) and 15)
    }

    private fun wall(id: Int): Int = when (id) {
        1 -> 5; 2,16,59,64,65,66,67,68 -> 4; 4,27,86,87 -> 6
        3,69,81 -> 7; 83,151 -> 8; 40,71,100 -> 9; 15,54,60,61,62,63 -> 10
        187,216,304 -> 11; 88,90 -> 12; 7,8,9,94,95,96,97,98,99 -> 13
        else -> 5 + (id % 11)
    }

    private fun modColor(name: String, wall: Boolean): Byte {
        val n = name.substringAfter('/').lowercase()
        val index = if (wall) when {
            "beam" in n || "pillar" in n -> 17
            "laboratory" in n || "plate" in n -> 16
            "rust" in n -> 19; "brim" in n -> 20; "navy" in n || "eutroph" in n -> 21
            "astral" in n -> 22; "sulphur" in n -> 23; "abyss" in n -> 24; "void" in n -> 25
            "hazard" in n -> 27; else -> 28 + (n.hashCode() and 3)
        } else when {
            "chest" in n || "hazard" in n -> 131
            "light" in n || "screen" in n || "terminal" in n || "lumen" in n -> 133
            "turret" in n || "factory" in n || "station" in n || "console" in n -> 134
            "rust" in n || "aged" in n -> 135; "pipe" in n || "door" in n -> 130
            "plating" in n || "panel" in n -> 128; "lab" in n || "plate" in n -> 129
            "navystone" in n -> 138; "eutroph" in n -> 137; "abyss" in n -> 139; "void" in n -> 140
            "sulphur" in n -> if ("sand" in n) 142 else 141; "kelp" in n -> 151
            "astral" in n -> if ("grass" in n || "ore" in n) 144 else 143
            "brimstone" in n -> 145; "scorch" in n || "crag" in n -> 146; "pyre" in n -> 147
            else -> 152 + (n.hashCode() and 7)
        }
        return index.toByte()
    }

    private fun overlay(x: Int, y: Int, name: String, wall: Boolean) {
        val slot = x * header.height + y
        if (wall && (pixels[slot].toInt() and 255) >= 64) return
        val dict = if (wall) walls else materials
        pixels[slot] = dict.getOrPut(name) { modColor(name, wall) }
        modBlocks++
    }

    private class Tiles(val stream: InputStream, var remaining: Int) {
        private val bytes = ByteArray(65536)
        var pos = 0
        var end = 0
        fun u8(): Int {
            if (pos == end) {
                end = stream.read(bytes, 0, minOf(remaining, bytes.size))
                require(end > 0)
                remaining -= end
                pos = 0
            }
            return bytes[pos++].toInt() and 255
        }
        fun u16() = u8() or (u8() shl 8)
    }

    // Header chain, frame coordinates, paints, liquid, high wall byte, vertical repeat count.
    private fun decode(input: Tiles, check: () -> Unit) {
        val h = header.height
        val surface = header.surface.toInt().coerceIn(1, h)
        val background = ByteArray(h) { y -> when {
            y < surface -> 32 + 31 * y / surface
            y > h - 200 -> 3
            y < header.rock -> 1
            else -> 0
        }.toByte() }
        val palette = IntArray(header.important.size, ::tile)
        for (x in 0 until header.width) {
            if (x % 32 == 0) check()
            var y = 0
            while (y < h) {
                val a = input.u8()
                val b = if (a and 1 != 0) input.u8() else 0
                val c = if (b and 1 != 0) input.u8() else 0
                if (c and 1 != 0) input.u8()
                var block = -1
                if (a and 2 != 0) {
                    val id = if (a and 32 == 0) input.u8() else input.u16()
                    require(id < palette.size)
                    if (header.important[id]) { input.u16(); input.u16() }
                    block = palette[id]
                    if (c and 8 != 0) {
                        val paint = input.u8()
                        if (paint in 1..28) block = 160 + if (paint <= 24) (paint-1)%12 else paint-13
                    }
                }
                var wall = 0
                if (a and 4 != 0) {
                    wall = input.u8()
                    if (c and 16 != 0) input.u8()
                }
                val liquid = (a ushr 3) and 3
                if (liquid != 0 && input.u8() > 0 && block < 0) block = if (c and 128 != 0) 115 else 111 + liquid
                if (c and 64 != 0) wall = wall or (input.u8() shl 8)
                if (block < 0 && wall > 0) block = wall(wall)
                val run = 1 + when (a ushr 6) { 0 -> 0; 1 -> input.u8(); else -> input.u16() }
                require(run <= h - y)
                val at = x*h + y
                if (block < 0) background.copyInto(pixels, at, y, y+run)
                else if (run == 1) pixels[at] = block.toByte() else pixels.fill(block.toByte(), at, at+run)
                y += run
            }
        }
        require(input.remaining == 0 && input.pos == input.end)
    }

    companion object {
        fun restore(header: WorldHeader, input: java.io.DataInputStream): WorldAtlas {
            require(header.width.toLong() * header.height <= 40_000_000)
            return WorldAtlas(header).apply {
                modBlocks = input.readInt().also { require(it >= 0) }
                input.readFully(pixels)
                require(input.read() == -1)
            }
        }

        fun load(file: File, mod: File?, check: () -> Unit = {}): WorldAtlas {
            val h = WorldFile.read(file)
            require(h.width.toLong() * h.height <= 40_000_000)
            val atlas = WorldAtlas(h)
            Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).use { raw ->
                var n = h.tilesStart.toLong()
                while (n > 0) n -= raw.skip(n).also { require(it > 0) }
                atlas.decode(Tiles(raw, h.tilesEnd - h.tilesStart), check)
            }
            if (mod != null) try {
                WorldMods.overlay(mod, h.width, h.height, check, atlas::overlay)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { atlas.incomplete = true }
            check()
            return atlas
        }
    }
}
