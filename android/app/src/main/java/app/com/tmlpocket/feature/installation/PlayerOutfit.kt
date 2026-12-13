package app.com.tmlpocket.feature.installation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LightingColorFilter
import android.graphics.Paint
import android.graphics.Rect
import java.io.File

/** Offline, read-only standing pose. Inputs are the active instance and its installed textures. */
internal class PlayerOutfit(val data: File, val content: File?, val cache: File?, private val catalog: PreviewCatalog?) {
    data class Appearance(val image: Bitmap?, val wing: OfflineItem?)

    private fun asset(item: OfflineItem, path: String): Bitmap? {
        if (path.startsWith("Terraria/Images/")) {
            val key = path.removePrefix("Terraria/Images/")
            return if (key.matches(Regex("(?:Wings|Item)_[0-9]{1,5}"))) texture(key) else null
        }
        return mods.asset(item, path)
    }

    fun isWing(item: OfflineItem): Boolean = if (item.mod.isEmpty()) item.id in VanillaEquipSlots.wings
        else !catalog?.get(item)?.wing.isNullOrBlank() || mods.hasWing(item)
    private val textures = SavePreviewReader.Textures(content, cache)
    private val mods = OutfitModTextures(data)

    fun modText(item: OfflineItem, language: String): Pair<String, String>? = mods.text(item, language)
    fun bonusText(item: OfflineItem, language: String) = mods.text(item, language, bonus = true)?.second.orEmpty()

    fun modIcon(item: OfflineItem): Bitmap? {
        if (item.mod.isEmpty()) return null
        val rule = catalog?.get(item)
        val sheet = asset(item, rule?.icon.orEmpty()) ?: mods.load(item) ?: return null
        return try {
            val count = rule?.frames?.takeIf { it > 1 } ?: PreviewItemFrame.registered(item.mod, item.name)
            val height = PreviewItemFrame.height(sheet.width, sheet.height, count) {
                IntArray(sheet.width * sheet.height).also { sheet.getPixels(it, 0, sheet.width, 0, 0, sheet.width, sheet.height) }
            }
            val row = IntArray(sheet.width)
            val first = (0 until sheet.height).firstOrNull { y ->
                sheet.getPixels(row, 0, row.size, 0, y, row.size, 1)
                row.any { it ushr 24 != 0 }
            } ?: run { sheet.recycle(); return null }
            val top = first / height * height
            val icon = Bitmap.createBitmap(sheet, 0, top, sheet.width, minOf(height, sheet.height - top))
            if (icon !== sheet) sheet.recycle()
            if (maxOf(icon.width, icon.height) <= 192) icon else {
                val ratio = 192f / maxOf(icon.width, icon.height)
                Bitmap.createScaledBitmap(icon, maxOf(1, (icon.width * ratio).toInt()), maxOf(1, (icon.height * ratio).toInt()), false)
                    .also { if (it !== icon) icon.recycle() }
            }
        } catch (_: Exception) { sheet.recycle(); null }
    }

    fun render(player: OfflinePlayer, includeHiddenWings: Boolean = false): Appearance? {
        val pose = Pose()
        var drawnWing: OfflineItem? = null
        return try {
            val armor = player.equipment.filter { it.bank == 5 && it.stack > 0 }.associateBy { it.slot }
            fun visible(slot: Int): OfflineItem? = armor[slot + 10] ?: armor[slot]
            val accessories = OutfitFrames.accessories(player)
            val variant = player.variant.takeIf { it in 0..15 } ?: 0
            val female = variant in 4..7 || variant == 9 || variant == 11
            fun skin(id: Int, color: Int, composite: Boolean = false) {
                val layer = texture("Player_${variant}_$id") ?: if (variant != 0) texture("Player_0_$id") else null
                if (composite) pose.torso(layer, color, female) else pose.standing(layer, color)
            }

            // Include the complete wing frame even when it extends far beyond the 40x56 body.
            for (item in OutfitFrames.wingCandidates(player, includeHiddenWings)) {
                val path = catalog?.get(item)?.wing.orEmpty()
                val slot = if (item.mod.isEmpty()) VanillaEquipSlots.wings[item.id] ?: continue
                    else path.removePrefix("Terraria/Images/Wings_").toIntOrNull()?.takeIf { it in 1..46 }
                val drawn = if (slot != null) texture("Wings_$slot")?.let { pose.wings(it, slot, item) } == true
                    else mods.wings(item, path).any { pose.wings(it, null, item) }
                if (drawn) { drawnWing = item; break }
            }
            val custom = accessories.asReversed().filter { it.mod.isNotEmpty() }.take(12)
            fun accessory(suffix: String) {
                for (item in custom) {
                    val sheet = mods.load(item, "_$suffix") ?: continue
                    pose.standing(sheet)
                    break
                }
            }
            accessory("Back")
            val legs = worn(visible(2), "Legs", VanillaEquipSlots.legs, "Armor_Legs")
            if (legs == null) {
                skin(10, player.skinColor)
                skin(11, player.pantsColor)
                skin(12, player.shoeColor)
            } else pose.standing(legs)
            accessory("Shoes")

            val chest = visible(1)
            val body = worn(chest, "Body", VanillaEquipSlots.body, "Armor/Armor")
                ?: if (chest != null && chest.mod.isEmpty()) {
                    VanillaEquipSlots.body[chest.id]?.let { slot ->
                        (if (female) texture("Female_Body_$slot") else null) ?: texture("Armor_Body_$slot")
                    }
                } else null
            skin(3, player.skinColor, true)
            if (body == null) {
                skin(4, player.underShirtColor, true)
                skin(5, player.skinColor, true)
                skin(6, player.shirtColor, true)
                skin(7, player.skinColor, true)
                skin(8, player.underShirtColor, true)
                skin(9, player.skinColor, true)
                skin(13, player.shirtColor, true)
            } else {
                skin(5, player.skinColor, true)
                skin(7, player.skinColor, true)
                skin(9, player.skinColor, true)
                val legacy = body.width == 40
                pose.torso(body, -1, female)
                if (legacy && chest != null) {
                    val arms = if (chest.mod.isNotEmpty()) mods.load(chest, "_Arms") else
                        VanillaEquipSlots.body[chest.id]?.let { texture("Armor_Arm_$it") }
                    pose.standing(arms)
                }
            }
            accessory("Waist")
            accessory("Neck")
            skin(0, player.skinColor)
            skin(1, -1)
            skin(2, player.eyeColor)
            val head = worn(visible(0), "Head", VanillaEquipSlots.head, "Armor_Head")
            if (head == null) {
                val customHair = if ('/' in player.modHair) {
                    val hair = OfflineItem(5, 0, 0, 1, 0, player.modHair.substringBefore('/'), player.modHair.substringAfterLast('/'))
                    mods.load(hair)
                } else null
                val hair = customHair ?: if (player.hair in 0..1023) texture("Player_Hair_${player.hair + 1}") else null
                pose.standing(hair, player.hairColor)
            } else pose.standing(head)
            accessory("Face")
            accessory("Shield")
            accessory("Front")
            Appearance(pose.compose(), drawnWing)
        } catch (_: Exception) { null }
        finally { pose.clear() }
    }

    private fun texture(path: String) = textures.load("Images/$path", 1024, 2048)

    private fun worn(item: OfflineItem?, suffix: String, slots: Map<Int, Int>, path: String): Bitmap? {
        if (item == null) return null
        if (item.mod.isNotEmpty()) return mods.load(item, "_$suffix")
        val slot = slots[item.id] ?: return null
        return texture("${path}_$slot")
    }

    // Each layer owns only the portion of the sheet required to draw a single standing frame.
    private class Pose {
        private data class Layer(val image: Bitmap, val x: Int, val y: Int, val tint: Int)
        private val layers = ArrayList<Layer>()
        private var area = 0
        private val paint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }

        private fun add(bitmap: Bitmap, x: Int, y: Int, tint: Int) {
            area += bitmap.width * bitmap.height
            if (area > 1024 * 1024) bitmap.recycle() else layers += Layer(bitmap, x, y, tint)
        }

        fun standing(sheet: Bitmap?, tint: Int = -1) {
            if (sheet == null) return
            val h = OutfitFrames.standingHeight(sheet.height) ?: run { sheet.recycle(); return }
            val frame = Bitmap.createBitmap(sheet, 0, 0, sheet.width, h)
            if (frame !== sheet) sheet.recycle()
            add(frame, 20 - frame.width / 2, 56 - h, tint)
        }

        fun wings(sheet: Bitmap, slot: Int?, item: OfflineItem): Boolean {
            val height = OutfitFrames.wingPitch(sheet.width, sheet.height, slot, item) {
                IntArray(sheet.width * sheet.height).also { sheet.getPixels(it, 0, sheet.width, 0, 0, sheet.width, sheet.height) }
            } ?: run { sheet.recycle(); return false }
            // A custom sheet can leave the idle cell blank. Use the first visible pose,
            // or keep looking for another equipped wing if every cell is transparent.
            val row = IntArray(sheet.width)
            val first = (0 until sheet.height).firstOrNull { y ->
                sheet.getPixels(row, 0, row.size, 0, y, row.size, 1)
                row.any { it ushr 24 != 0 }
            } ?: run { sheet.recycle(); return false }
            val top = first / height * height
            val frame = Bitmap.createBitmap(sheet, 0, top, sheet.width, minOf(height, sheet.height - top))
            if (frame !== sheet) sheet.recycle()
            val rebirth = item.mod.equals("CalamityMod", true) && item.name.equals("WingsofRebirth", true)
            val x = if (rebirth) 18 else when (slot) { 28, 45 -> 20; 5, 27 -> 15; 43 -> 6; else -> 11 }
            val y = if (rebirth) 26 else when (slot) { 22 -> 51; 28 -> 44; 45 -> 47; 5 -> 23; 43 -> 20; else -> 27 }
            add(frame, x - frame.width / 2, y - frame.height / 2, -1)
            return true
        }

        fun torso(sheet: Bitmap?, tint: Int, female: Boolean) {
            if (sheet == null) return
            if (sheet.width != 360 || sheet.height != 224) {
                standing(sheet, tint)
                return
            }
            // tML composite equipment uses a 9 x 4 atlas of 40 x 56 cells. The two
            // torso variants and idle arm/shoulder cells all share the same origin.
            val merged = Bitmap.createBitmap(40, 56, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(merged)
            val target = Rect(0, 0, 40, 56)
            fun cell(x: Int, y: Int) {
                canvas.drawBitmap(sheet, Rect(x * 40, y * 56, (x + 1) * 40, (y + 1) * 56), target, paint)
            }
            cell(8, 2)
            cell(8, 3)
            cell(if (female) 1 else 0, 0)
            cell(2, 0)
            cell(0, 1)
            sheet.recycle()
            add(merged, 0, 0, tint)
        }

        fun compose(): Bitmap? {
            if (layers.isEmpty()) return null
            val left = layers.minOf { it.x }
            val top = layers.minOf { it.y }
            val width = layers.maxOf { it.x + it.image.width } - left
            val height = layers.maxOf { it.y + it.image.height } - top
            if (width * height > 1024 * 1024) return null
            val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(result)
            for ((sprite, x, y, tint) in layers) {
                paint.colorFilter = if (tint == -1) null else LightingColorFilter(tint or 0xff000000.toInt(), 0)
                canvas.drawBitmap(sprite, null, Rect(x - left, y - top, x - left + sprite.width, y - top + sprite.height), paint)
            }
            val row = IntArray(width)
            val bounds = Rect(width, height, 0, 0)
            for (y in 0 until height) {
                result.getPixels(row, 0, width, 0, y, width, 1)
                val start = row.indexOfFirst { it ushr 24 != 0 }
                if (start < 0) continue
                bounds.left = minOf(bounds.left, start)
                bounds.right = maxOf(bounds.right, 1 + row.indexOfLast { it ushr 24 != 0 })
                bounds.top = minOf(bounds.top, y)
                bounds.bottom = y + 1
            }
            if (bounds.isEmpty) { result.recycle(); return null }
            return Bitmap.createBitmap(result, bounds.left, bounds.top, bounds.width(), bounds.height()).also {
                if (it !== result) result.recycle()
            }
        }

        fun clear() { layers.forEach { it.image.recycle() }; layers.clear() }
    }
}
