package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.runtime.*
import app.com.tmlpocket.feature.launcher.activeInterfaceLayout
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.max
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONObject

internal val gameActions =
    """Jump Grapple Heal Mana Buff Mount SmartInteract SmartCursor AimModeToggle TargetLockToggle Interact UseItem Inventory Map MapStyle Settings Chat ZoomIn ZoomOut QuickPotions Zoom RadialMenu Unbound SwapUseInteract CycleUseProfile QuickMount AutoSelect Loadout1 Loadout2 Loadout3 SwitchLoadout ModKeybind LauncherControl KeyboardKey ToggleGameControls MapAlphaCycle TogglePointerMode PerformanceDisplay ShowKeyboard PreviousHotbarSlot NextHotbarSlot MouseMiddle MouseLeftAndRight MapAlphaDown MapAlphaUp Dash KeyboardPanel MousePanel EditCurrentPage"""
        .split(" ")
internal val actionLabels =
    "跳跃|钩爪|治疗|魔力|增益|坐骑|智能互动|智能光标|瞄准模式|锁定|互动|使用物品|背包|地图|地图样式|设置|聊天|放大|缩小|药水|缩放|轮盘|无绑定|使用／互动|切换使用模式|快速坐骑|自动选择|装备配置 1|装备配置 2|装备配置 3|切换装备配置|模组按键|扩展控件|键盘按键|隐藏／显示游戏控制|循环地图透明度|切换触屏和鼠标|性能显示|弹出输入法|鼠标滚轮向上|鼠标滚轮向下|鼠标中键|鼠标左右键同按|降低地图透明度|提高地图透明度|冲刺|键盘面板|鼠标面板|编辑当前页面"
        .split('|')
private val controlKinds = mapOf("Joystick" to 0, "Button" to 1, "RadialMenu" to 2, "Touchpad" to 4)
internal val stickRoles = listOf("Move", "Aim", "Grapple", "Unbound")

internal fun JSONObject.index(key: String, names: List<String>, fallback: Int = 0): Int =
    optString(key).let { it.toIntOrNull() ?: names.indexOf(it) }.takeIf { it in names.indices }
        ?: fallback

internal val JSONObject.horizontalHotbar: Boolean
    get() = index("HotbarOrientation", listOf("Vertical", "Horizontal")) == 1

internal fun JSONObject.num(key: String, default: Float) =
    optDouble(key, default.toDouble()).toFloat().takeIf { it.isFinite() } ?: default

internal fun JSONObject.merged(vararg entries: Pair<String, Any?>): JSONObject =
    JSONObject().also { out ->
        keys().forEach { out.put(it, get(it)) }
        entries.forEach { (key, value) -> out.put(key, value) }
    }

internal val JSONObject.launcherData
    get() = optJSONObject("Launcher")?.optJSONObject("Data")
internal val JSONObject.paint
    get() = launcherData ?: optJSONObject("Appearance")?.optJSONObject("Data")
internal val JSONObject.kind
    get() = optString("Kind").let { controlKinds[it] ?: it.toIntOrNull()?.takeIf(controlKinds.values::contains) ?: 1 }

internal fun JSONObject.modButtonName(): String? {
    if (kind != 1) return null
    val code = launcherData?.optString("keycode").orEmpty()
    val key = when {
        code.startsWith("TRIGGER_") && '/' in code -> code.removePrefix("TRIGGER_")
        gameActions[index("Action", gameActions)] == "ModKeybind" -> optString("ModKeybind")
        else -> return null
    }
    return (if (isNull("Name")) "" else getString("Name")).trim().ifBlank { key.substringAfter('/').ifBlank { key } }.takeIf(String::isNotBlank)
}

internal fun JSONObject.controlName(ui: ControlUi): String =
    modButtonName() ?: launcherData?.optString("name")?.takeIf(String::isNotBlank)
        ?: optString("Name").takeUnless { isNull("Name") || it.isBlank() }
        ?: ui.t(
            when (kind) {
                0 -> listOf("移动", "瞄准", "钩爪摇杆", "未绑定摇杆")[index("JoystickRole", stickRoles)]
                2 -> "轮盘"
                4 -> "触控板"
                else -> actionLabels[index("Action", gameActions)]
            }
        )

internal data class ControlBounds(val x: Float, val y: Float, val width: Float, val height: Float)

private val toolbarActions = setOf("PerformanceDisplay", "Chat", "MapStyle", "Map", "EditCurrentPage")
private val hudActions = toolbarActions + setOf("Inventory", "Settings")

private fun JSONObject.buttonBinding(): String? {
    if (kind != 1) return null
    val data = launcherData ?: return gameActions[index("Action", gameActions)]
    val key = data.optString("keycode")
    return when {
        key == "KEYBOARD_ESCAPE" -> "Settings"
        key.startsWith("ACTION_") -> key.removePrefix("ACTION_")
        else -> null
    }
}

internal fun customSizeRatio(control: JSONObject, controlScale: Float, uiScale: Float): Float =
    if (control.buttonBinding() in hudActions) uiScale.coerceIn(.5f, 2f) else controlScale / 1.8f

internal fun controlBounds(control: JSONObject, profile: JSONObject, aspect: Float, uiScale: Float = 1f): ControlBounds {
    val mode = profile.index("ControlLayout", listOf("Simple", "Advanced", "Custom"), 1)
    val custom = profile.activeControls(mode)?.optBoolean("UseMobileLayoutPositions") == false
    return controlBounds(control, aspect, profile.num("ControlScale", 1.8f).coerceIn(.6f, 2.5f), uiScale, custom)
}

internal fun controlBounds(control: JSONObject, aspect: Float, controlScale: Float, uiScale: Float, custom: Boolean): ControlBounds {
    val data = control.launcherData
    val resolution = min(1f, aspect * 9f / 16f)
    val ratio = customSizeRatio(control, controlScale, uiScale)
    val baseScale = 1.8f * resolution / 1080f
    val size = control.num("Size", 1f)
    val diameter = (if (control.kind == 0) 132 else 48) * baseScale
    val builtInFit = if (!custom && control.buttonBinding() !in hudActions)
        min(1f, aspect * 1080f / (784f * controlScale * resolution)) else 1f
    var w = (data?.let { it.num("width", .2f) * resolution } ?: diameter) * size * ratio * builtInFit / aspect
    var h = (data?.let { it.num("height", .2f) * resolution } ?: diameter) * size * ratio * builtInFit
    val x = control.num("X", .5f)
    val y = control.num("Y", .5f)
    if (control.has("previewHotbarSize")) {
        val side = control.num("previewHotbarSize", 1f) * 48 * baseScale * uiScale.coerceIn(.5f, 2f)
        val factor = side / max(w * aspect, h)
        return ControlBounds(x, y, w * factor, h * factor)
    }
    if (custom && data == null && control.buttonBinding() == "Inventory" && size < 1f) {
        w = diameter * ratio / aspect
        h = diameter * ratio
    }
    val angle = Math.toRadians((data?.num("rotation", 0f) ?: 0f).toDouble())
    val cos = abs(cos(angle)).toFloat()
    val sin = abs(sin(angle)).toFloat()
    val spanX = w * cos + h * sin / aspect
    val spanY = h * cos + w * sin * aspect
    val fit = if (data == null) 1f else 1f / max(1f, max(spanX, spanY))
    w *= fit
    h *= fit
    val halfX = min(.5f, spanX * fit / 2)
    val halfY = min(.5f, spanY * fit / 2)
    return ControlBounds(
        (if (data == null) x else x + w / 2).coerceIn(halfX, 1f - halfX),
        (if (data == null) y else y + h / 2).coerceIn(halfY, 1f - halfY), w, h,
    )
}

internal fun customPreviewControls(saved: List<JSONObject>, builtIn: List<JSONObject>): List<JSONObject> {
    val result = saved.toMutableList()
    for (action in listOf("Inventory", "Settings")) {
        val candidates = saved.filter { it.buttonBinding() == action && it.launcherData?.optBoolean("isVisible", true) != false }
        val grouped = candidates.firstOrNull { it.optString("Id") == "button-$action" } ?: candidates.firstOrNull() ?: continue
        val slot = builtIn.first { it.optString("Id") == "button-$action" }
        result[saved.indexOf(grouped)] = grouped.merged("X" to slot.getDouble("X"), "Y" to slot.getDouble("Y"),
            "previewHotbarSize" to slot.getDouble("Size"))
    }
    if (saved.none { it.buttonBinding() == "PerformanceDisplay" && it.launcherData?.optBoolean("isVisible", true) != false })
        result += builtIn.first { it.buttonBinding() == "PerformanceDisplay" }
    return result
}

private fun JSONObject.activeControls(mode: Int) = when (mode) {
    0 -> optJSONObject("EditedSimple")
    1 -> optJSONObject("EditedAdvanced")
    else -> optJSONArray("CustomPresets")?.optJSONObject(optInt("ActiveCustomPresetIndex"))
}

internal fun visibleControls(profile: JSONObject, aspect: Float = 16f / 9, uiScale: Float = 1f): List<JSONObject> {
    val mode = profile.index("ControlLayout", listOf("Simple", "Advanced", "Custom"), 1)
    val preset = profile.activeControls(mode)
    val saved = preset?.optJSONArray("Controls")
    val width = 1080f * aspect
    val height = 1080f
    val resolution = min(width / 1920f, 1f)
    val scale = min(profile.num("ControlScale", 1.8f).coerceIn(.6f, 2.5f) * resolution, width / 784f)
    val edge = profile.num("EdgePadding", 18f) * scale / 2
    val y = height - 104 * scale - edge
    val mx = min(width * .25f, 196f * scale)
    val my = min(height * .5f, 120f * scale)
    fun offset(key: String) = profile.num(key, 0f) * resolution
    val left = (max(width * .19f, 166 * scale + edge) + offset("LeftStickOffsetX")).coerceIn(mx, width / 2 - mx)
    val right = (width - max(width * .145f, 166 * scale + edge) + offset("RightStickOffsetX")).coerceIn(width / 2 + mx, width - mx)
    val ly = (y + offset("LeftStickOffsetY")).coerceIn(my, height - my)
    val ry = (y + offset("RightStickOffsetY")).coerceIn(my, height - my)
    val controls = mutableListOf<JSONObject>()
    fun add(id: String, kind: Int, binding: Int, x: Float, y: Float, size: Float = 1f) {
        controls +=
            params(
                "Id" to id,
                "Kind" to kind,
                (if (kind == 0) "JoystickRole" else "Action") to binding,
                "X" to x / width,
                "Y" to y / height,
                "Size" to size,
            )
    }
    fun near(action: Int, leftSide: Boolean, x: Int, y: Int, radius: Int = 24) {
        add(
            "button-" + gameActions[action],
            1,
            action,
            (if (leftSide) left else right) + x * scale,
            (if (leftSide) ly else ry) + y * scale,
            radius / 24f,
        )
    }
    add("joystick-move", 0, 0, left, ly)
    add("joystick-aim", 0, 1, right, ry)
    near(1, false, -106, -84, 32)
    near(0, false, 122, -84, 32)
    near(5, false, 126, 7)
    near(9, false, -104, 80)
    near(7, false, 104, 80)
    near(10, true, -106, -84, 32)
    near(8, true, -96, 80)
    near(11, false, -126, 7, 25)
    val hudScale = 1.8f * min(width / 1920f, 1f) * uiScale
    val horizontal = profile.horizontalHotbar
    val barUnit = min(hudScale, if (horizontal) min(width / 590f, height / 110f) else width / 166f)
    val top = max(4f, (6 * barUnit).toInt().toFloat())
    val slot = max(16f, (50 * barUnit).toInt().toFloat())
    val side = max(1f, (slot * 38f / 50f).toInt().toFloat())
    val gap = max(2f, (3 * barUnit).toInt().toFloat())
    val settingsY = top + if (horizontal) slot + gap else 5 * slot + 4 * gap - side
    val barWidth = side + (if (horizontal) 10 else 2) * (slot + gap)
    val barHeight = if (horizontal) settingsY - top + side else 5 * slot + 4 * gap
    val savedBar =
        profile.activeInterfaceLayout()?.optJSONObject("Regions")?.optJSONObject("Hotbar")
    val barScale = savedBar?.num("Scale", 1f)?.coerceIn(.5f, 2f) ?: 1f
    val bx =
        savedBar?.let { it.num("CenterX", .1f) * width - barWidth * barScale / 2 }
            ?: max(max(4f, profile.num("EdgePadding", 18f) * barUnit / 2), width * .047f)
    val by = savedBar?.let { it.num("CenterY", .2f) * height - barHeight * barScale / 2 } ?: top
    for ((action, offset) in listOf(12 to 0f, 15 to settingsY - top)) {
        add(
            "button-" + gameActions[action],
            1,
            action,
            bx + side * barScale / 2,
            by + (offset + side / 2) * barScale,
            side * barScale / (48 * hudScale),
        )
    }
    if (mode != 0) {
        near(19, true, 110, -84, 32)
        near(20, true, 104, 80)
    } else {
        near(2, true, 110, -84, 32)
        near(3, true, 128, 7)
        near(4, true, 106, 80)
        near(18, true, 176, 80, 16)
        near(17, false, -176, 80, 16)
    }
    val size = max(1, (40 * hudScale).toInt())
    val toolbarEdge = max(4f, (profile.num("EdgePadding", 18f) * hudScale * .3f).toInt().toFloat())
    // The launcher previews the two-row fancy life meter shown in the game HUD.
    val toolbarY = max(size * .5f, 38f * 1.188f * min(height, width * 9 / 16) / 738f * uiScale)
    listOf(37, 16, 14, 13).forEachIndexed { i, action ->
        if (i == 0 || profile.optBoolean("ShowTopButtons", true))
            add(
                "button-" + gameActions[action],
                1,
                action,
                width - toolbarEdge - size * (4 - i) + size * .5f,
                toolbarY,
                size / (48 * hudScale),
            )
    }
    if (saved == null) return controls
    if (!preset.optBoolean("UseMobileLayoutPositions"))
        return customPreviewControls(saved.objects(), controls)
    val skins = saved.objects().associateBy { it.optString("Id") }
    return controls.map { c ->
        skins[c.optString("Id")]?.let { skin ->
            c.merged(
                "Name" to skin.opt("Name"),
                "Appearance" to skin.opt("Appearance"),
                "CustomTexture" to skin.opt("CustomTexture"),
                "HideModKeybindLabel" to skin.opt("HideModKeybindLabel"),
                "ShowInInventory" to skin.opt("ShowInInventory"),
            )
        } ?: c
    }
}
