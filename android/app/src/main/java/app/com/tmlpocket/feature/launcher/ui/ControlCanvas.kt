package app.com.tmlpocket.feature.launcher.ui

import android.graphics.BitmapFactory
import android.util.Base64
import app.com.tmlpocket.feature.launcher.activeInterfaceLayout
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import app.com.tmlpocket.R
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal val hudRegions =
    listOf(
        "Hotbar" to ControlBounds(.13f, .22f, .19f, .30f),
        "Life" to ControlBounds(.79f, .12f, .16f, .06f),
        "Mana" to ControlBounds(.91f, .27f, .08f, .16f),
        "Buffs" to ControlBounds(.25f, .12f, .16f, .06f),
        "Minimap" to ControlBounds(.85f, .42f, .19f, .19f),
        "Chat" to ControlBounds(.31f, .65f, .22f, .08f),
        "Emotes" to ControlBounds(.52f, .32f, .09f, .08f),
        "InfoDisplays" to ControlBounds(.81f, .64f, .16f, .11f),
        "PerformanceHud" to ControlBounds(.53f, .08f, .16f, .08f),
    )
internal val hudLabels = listOf("Hotbar", "Health", "Mana", "Buff", "Minimap", "Chat", "Emotes", "Info display", "Performance display")

@Composable
internal fun ControlCanvas(
    ui: ControlUi,
    profile: JSONObject,
    textures: JSONObject?,
    background: Boolean,
    modifier: Modifier = Modifier,
    selected: String = "",
    grid: Boolean = false,
    snap: Boolean = false,
    hud: Boolean = false,
    onSelect: ((String) -> Unit)? = null,
    onMove: ((String, Float, Float, Float) -> Unit)? = null,
    thumbnail: Boolean = false,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        BoxWithConstraints(
            (if (thumbnail) Modifier.aspectRatio(16f / 9) else Modifier.fillMaxSize()).clipToBounds().background(Color(0xff07090c))
        ) {
            val width = maxWidth
            val height = maxHeight
            val pxWidth = constraints.maxWidth.toFloat()
            val pxHeight = constraints.maxHeight.toFloat()
            if (background)
                Image(
                    painterResource(R.drawable.controls_world_preview),
                    null,
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            if (thumbnail && background) Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0x40162134),Color(0x60142131)))))
            if (grid)
                Canvas(Modifier.fillMaxSize()) {
                    for (line in 1 until 10) {
                        val x = size.width * line / 10
                        val y = size.height * line / 10
                        drawLine(
                            Color.White.copy(alpha = .07f),
                            Offset(x, 0f),
                            Offset(x, size.height),
                        )
                        drawLine(
                            Color.White.copy(alpha = .07f),
                            Offset(0f, y),
                            Offset(size.width, y),
                        )
                    }
                }
            val aspect = pxWidth.coerceAtLeast(1f) / pxHeight.coerceAtLeast(1f)
            val uiScale = profile.previewHudRatio
            val controls = remember(profile, aspect, uiScale) { visibleControls(profile, aspect, uiScale) }
            val nodes =
                if (hud)
                    hudRegions.mapIndexed { index, (id, bounds) ->
                        val region =
                            profile
                                .activeInterfaceLayout()
                                ?.optJSONObject("Regions")
                                ?.optJSONObject(id)
                        val scale = region?.num("Scale", 1f) ?: 1f
                        CanvasControl(
                            id,
                            ui.t(hudLabels[index]),
                            ControlBounds(
                                region?.num("CenterX", bounds.x) ?: bounds.x,
                                region?.num("CenterY", bounds.y) ?: bounds.y,
                                bounds.width * scale,
                                bounds.height * scale,
                            ),
                            scale,
                            null,
                        )
                    }
                else
                    controls.map {
                        CanvasControl(
                            it.optString("Id"),
                            it.controlName(ui),
                            controlBounds(it, profile, aspect, uiScale),
                            it.num("Size", 1f),
                            it,
                        )
                    }
            val visibleNodes =
                if (onSelect == null && !hud)
                    nodes.filter { node ->
                        !profile.optBoolean("HideGameControls") &&
                            node.entry?.launcherData?.optBoolean("isVisible", true) != false
                    }
                else nodes
            visibleNodes.forEach { node ->
                key(node.id) {
                    var pan by remember { mutableStateOf(Offset.Zero) }
                    var zoom by remember { mutableFloatStateOf(1f) }
                    val bounds = node.bounds
                    val selectedCallback by rememberUpdatedState(onSelect)
                    val moveCallback by rememberUpdatedState(onMove)
                    val gesture =
                        if (onSelect == null) Modifier
                        else
                            Modifier.semantics {
                                    contentDescription = node.label
                                    onClick {
                                        selectedCallback?.invoke(node.id)
                                        true
                                    }
                                }
                                .pointerInput(node.id, profile, pxWidth, pxHeight, snap) {
                                    awaitEachGesture {
                                        awaitFirstDown().consume()
                                        var moved = false
                                        try {
                                            do {
                                                val event = awaitPointerEvent()
                                                if (event.changes.any { it.isConsumed }) break
                                                pan += event.calculatePan()
                                                zoom =
                                                    (zoom * event.calculateZoom()).coerceIn(.2f, 4f)
                                                moved =
                                                    moved ||
                                                        pan.getDistance() >
                                                            viewConfiguration.touchSlop ||
                                                        kotlin.math.abs(zoom - 1f) > .05f
                                                event.changes.forEach { it.consume() }
                                            } while (event.changes.any { it.pressed })
                                            selectedCallback?.invoke(node.id)
                                            if (moved) {
                                                fun position(v: Float) =
                                                    (if (snap) round(v * 20) / 20 else v).coerceIn(
                                                        0f,
                                                        1f,
                                                    )
                                                val x = node.entry?.num("X", bounds.x) ?: bounds.x
                                                val y = node.entry?.num("Y", bounds.y) ?: bounds.y
                                                moveCallback?.invoke(
                                                    node.id,
                                                    position(x + pan.x / pxWidth),
                                                    position(y + pan.y / pxHeight),
                                                    (node.scale * zoom).coerceIn(
                                                        if (hud) .5f else .35f,
                                                        if (hud) 2f else 3.5f,
                                                    ),
                                                )
                                            }
                                        } finally {
                                            pan = Offset.Zero
                                            zoom = 1f
                                        }
                                    }
                                }
                    val w = width * (bounds.width * zoom)
                    val h = height * (bounds.height * zoom)
                    val highlight =
                        if (selected == node.id) Modifier.border(2.dp, Color.Yellow) else Modifier
                    Box(
                        Modifier.absoluteOffset {
                                IntOffset(
                                    ((bounds.x - bounds.width * zoom / 2) * pxWidth + pan.x)
                                        .roundToInt(),
                                    ((bounds.y - bounds.height * zoom / 2) * pxHeight + pan.y)
                                        .roundToInt(),
                                )
                            }
                            .size(w, h)
                            .then(gesture)
                            .then(highlight),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (node.entry == null) {
                            Box(
                                Modifier.fillMaxSize()
                                    .background(Color(0xa7334355))
                                    .border(1.dp, Color.LightGray),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    node.label,
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                )
                            }
                        } else
                            ControlFace(
                                node.entry,
                                node.label,
                                textures,
                                if (background) profile.num("Opacity", .78f) else 1f,
                            )
                    }
                }
            }
        }
    }
}

private data class CanvasControl(
    val id: String,
    val label: String,
    val bounds: ControlBounds,
    val scale: Float,
    val entry: JSONObject?,
)

private val wheelSurfaceNames = setOf("ItemButtonFrame", "PhoneEditorSlot", "PhoneGrapplePad", "PhoneGreenCircle",
    "PhonePressedCircle", "PhonePurpleCircle", "PhoneTealCircle", "PhoneYellowCircle")

private val glyphs =
    listOf(
        "PhoneJumpGlyph",
        "PhoneEmptyGrappleGlyph",
        "Items/Item_28",
        "Items/Item_110",
        "Items/Item_2349",
        "PhoneMountGlyph",
        "PhoneSmartInteractGlyph",
        "PhoneSmartCursorOnGlyph",
        "PhoneAimModeGlyph",
        "PhoneTargetGlyph",
        "PhoneInteractGlyph",
        "PhoneUseGlyph",
        "BackpackIcon",
        "HudMap",
        "HudMinimapSelected",
        "Settings",
        "HudChat",
        "ZoomIn",
        "ZoomOut",
        "QuickPotions",
        "ZoomPair",
        "DirectionalArrowsOriginal",
        "PhoneUnboundGlyph",
        "PhoneSwapGlyph",
    )

internal data class ControlArtwork(
    val source: String?,
    val base: String,
    val wheelGlyph: String?,
    val glyph: String,
    val modButton: Boolean,
    val pixelArt: Boolean,
    val shaped: Boolean,
    val inset: Float,
    val pad: String? = null,
    val faceScale: Float = 1f,
    val glyphOpacity: Float = 1f,
    val compact: JSONObject? = null,
)

internal const val GRAPPLE_PAD_TINT = 0xff1c252b.toInt()

// The 20px glyph fits the 30px button with a five-pixel inset on every side.
internal fun JSONObject?.pixelControls() = this?.optString("theme") == "drawn" || ornateControls()

internal fun JSONObject?.ornateControls() = when (this?.optString("theme")) {
    "calamity", "fargo" -> true
    else -> false
}

// Keep the editor and the Rust layout picker on the same texture lookup rules.
internal fun controlArtwork(c: JSONObject, textures: JSONObject?): ControlArtwork {
    val data = c.paint
    val stick = c.kind == 0
    val action = c.index("Action", gameActions)
    val toolbar = c.kind == 1 && action in listOf(13, 14, 16, 37, 48)
    val custom =
        c.optString("CustomTexture").takeIf {
            !c.isNull("CustomTexture") && data?.optBoolean("paintOverTexture") != true && it.isNotBlank()
        }
    c.compactPaint(textures?.optString("theme"))?.let { compact ->
        val glyph = when (c.buttonBinding()) {
            "Grapple" -> "PhoneEmptyGrappleGlyph"
            "Interact" -> "PhoneInteractGlyph"
            "QuickPotions" -> "ControlInsets/QuickPotions"
            else -> ""
        }
        return ControlArtwork(null, "", null, glyph, modButton = false, pixelArt = false, shaped = false, inset = .675f, compact = compact)
    }
    // Saved launcher pads can carry the generic ItemButtonFrame in TextureName.
    // Only an explicit launcher texture or a custom PNG overrides the pad artwork.
    if (data?.optString("type") == "touchpad") {
        val rules = ControlLayoutRules.pad
        val native = data.optString("nativeTexture")
        return ControlArtwork(custom, "", null, native.ifEmpty { rules.getString("glyph") },
            modButton = false, pixelArt = true, shaped = false,
            inset = if (native.isEmpty()) rules.number("glyphSize") else 1f,
            glyphOpacity = if (native.isEmpty()) rules.number("glyphOpacity") * data.touchpadInk() else 1f)
    }
    val modButton = c.modButtonName() != null || (c.kind == 1 && gameActions[action] == "ModKeybind")
    val wheelGlyph = if (c.kind != 1) null else when (c.launcherData?.optString("keycode") ?: gameActions[action]) {
        "PreviousHotbarSlot", "ACTION_PreviousHotbarSlot", "MOUSE_WHEEL_UP", "TRIGGER_HotbarMinus" -> "MouseWheelUpGlyph"
        "NextHotbarSlot", "ACTION_NextHotbarSlot", "MOUSE_WHEEL_DOWN", "TRIGGER_HotbarPlus" -> "MouseWheelDownGlyph"
        else -> null
    }
    val gameArtwork = data == null || data.optBoolean("gameArtwork")
    val gameSurface = gameArtwork && data?.optBoolean("customShape") != true
    val texture = when {
        wheelGlyph == null || gameArtwork -> c.optString("TextureName").ifBlank { data?.optString("nativeTexture").orEmpty() }
        c.launcherData != null -> data.optString("nativeTexture")
        else -> ""
    }
    val selectedImage = textures?.optString(texture)?.takeIf(String::isNotBlank)
        ?.takeUnless { (action == 48 || action == 49) && texture == "PhoneTealCircle" && gameSurface }
    val surface = texture.startsWith("mobile.surface.") || texture in wheelSurfaceNames
    val wheelSurface = wheelGlyph != null && surface
    val role = c.index("JoystickRole", stickRoles)
    if (gameSurface && custom == null && textures != null) {
        val icon = when (c.buttonBinding()) {
            "Inventory" -> "BackpackIcon".takeIf { texture in listOf("", it, "mobile.action.backpack-icon") }
            "Settings" -> "Settings".takeIf { texture in listOf("", it, "mobile.action.settings") }
            else -> null
        }
        if (icon != null && textures.optString(icon).isNotBlank())
            return ControlArtwork(textures.optString(icon), "", null, "", modButton = false,
                pixelArt = true, shaped = false, inset = 1f, faceScale = ControlLayoutRules.hotbarFace)
    }
    if (gameSurface && c.launcherData == null && custom == null &&
        ((c.buttonBinding() == "Grapple" && texture in listOf("", "GrappleHook", "mobile.action.grapple-hook")) ||
            (stick && role == 2 && texture in listOf("", "AttackAimUse", "GrappleHook")))) {
        val faceScale = ControlLayoutRules.grappleFace
        return ControlArtwork(null, "PhoneGreenCircle", null, "PhoneEmptyGrappleGlyph", modButton = false,
            pixelArt = true, shaped = false, inset = faceScale * .6f, pad = "PhoneGrapplePad", faceScale = faceScale)
    }
    // A stock knob or toolbar glyph is one layer, even if the pack supplies a complete image for that name.
    val stockStick = stick && texture in listOf("", "JoystickKnob", "AttackAimUse", "AttackAimOnly")
    val stockToolbar = toolbar && texture in listOf("", "Chat", "ChatBubble", "Map", "MapStyle", "PhoneTealCircle")
    val nativeLayers = gameSurface && (stockStick || stockToolbar)
    val pixelArt = (textures.pixelControls() || nativeLayers && textures?.optString("theme") == "pe") &&
        gameArtwork && custom == null
    val shaped = pixelArt && !gameSurface && c.kind == 1
    val insetGlyph = if (!shaped) null else when (texture) {
        "Jump" -> "PhoneJumpGlyph"
        "GrappleHook", "GrappleHookIdle" -> "PhoneEmptyGrappleGlyph"
        "Mount" -> "PhoneMountGlyph"
        "BackpackIcon" -> "PhoneInventoryGlyph"
        "Settings" -> "PhoneMenuGlyph"
        "Chat", "ChatBubble" -> "HudChat"
        "Map" -> "HudMap"
        "MapStyle" -> "HudMinimap"
        "TargetLockOn" -> if (action == 9) "PhoneTargetGlyph" else "PhoneTargetLockedGlyph"
        "TargetLockOff" -> "PhoneTargetGlyph"
        "SmartCursor" -> "PhoneSmartCursorOnGlyph"
        "SmartCursorOff" -> "PhoneSmartCursorGlyph"
        "AimOnlyMode" -> "PhoneAimCross"
        "AimUseMode" -> "PhoneAimModeGlyph"
        "ZoomIn", "ZoomOut" -> "Phone" + texture + "Glyph"
        "ZoomPair", "QuickPotions" -> "ControlInsets/$texture"
        else -> texture.takeIf { !surface && selectedImage != null }
    }
    val layered = nativeLayers || pixelArt && (shaped || surface)
    val radialHub = if (pixelArt && gameSurface && c.kind == 2 &&
        (texture.isBlank() || texture == "DirectionalArrowsOriginal" || texture == "mobile.joystick.directional-arrows-original"))
        textures?.optString("Radial/Hub")?.takeIf(String::isNotBlank) else null
    val source = custom ?: radialHub ?: selectedImage?.takeUnless { wheelSurface || layered }
    val base =
        when {
            (wheelSurface || pixelArt && surface && !toolbar) && selectedImage != null -> texture
            wheelGlyph != null && gameArtwork -> "PhoneTealCircle"
            source != null || data != null && !pixelArt -> ""
            stick -> "JoystickPad"
            toolbar && !shaped -> "HudToolbar"
            toolbar -> "PhoneTealCircle"
            pixelArt && action in listOf(12, 15, 17, 18) -> "PhoneTealCircle"
            action in listOf(0, 7, 8, 9, 19, 38, 39, 40, 41, 42, 46, 47, 49) -> "PhoneTealCircle"
            action in listOf(1, 5, 25) -> "PhoneGreenCircle"
            else -> "PhonePurpleCircle"
        }
    val glyph =
        when {
            insetGlyph != null -> insetGlyph
            stick -> if (role == 0) "JoystickKnob" else "AttackAimOnly"
            pixelArt && c.kind == 2 -> "PhoneRadialGlyph"
            pixelArt && action == 12 -> "PhoneInventoryGlyph"
            pixelArt && action == 15 -> "PhoneMenuGlyph"
            pixelArt && action == 17 -> "PhoneZoomInGlyph"
            pixelArt && action == 18 -> "PhoneZoomOutGlyph"
            pixelArt && action == 19 -> "ControlInsets/QuickPotions"
            pixelArt && action == 20 -> "ControlInsets/ZoomPair"
            pixelArt && action == 25 -> "PhoneMountGlyph"
            pixelArt && action == 26 -> "PhoneAutoSelectGlyph"
            pixelArt && action in 27..30 -> "PhoneLoadoutGlyph"
            pixelArt && action == 34 -> "PhoneMenuGlyph"
            pixelArt && action == 45 -> "DashGlyph"
            action == 37 -> "PerformanceGlyph"
            action == 48 -> "EditCurrentPageGlyph"
            action == 49 -> "TrackpadGlyph"
            action == 38 || action == 46 -> "KeyboardGlyph"
            action == 41 || action == 47 -> "MouseMiddleGlyph"
            action == 42 -> "MouseLeftAndRightGlyph"
            else -> glyphs.getOrNull(action).orEmpty()
        }
    val inset = when {
        shaped && data.optString("shape") == "POLYGON" -> .47f
        wheelGlyph != null -> .675f
        stick -> data?.num("stickKnobSize", .5f)?.coerceIn(.05f, 1f) ?: .5f
        pixelArt -> 2f / 3f
        else -> .72f
    }
    return ControlArtwork(source, base, wheelGlyph, glyph, modButton, pixelArt, shaped, inset)
}

@Composable
private fun ControlFace(c: JSONObject, label: String, textures: JSONObject?, opacity: Float) {
    val data = c.paint
    val stick = c.kind == 0
    val action = c.index("Action", gameActions)
    val toolbar = c.kind == 1 && action in listOf(13, 14, 16, 37, 48)
    val defaultShape = if (c.kind == 4 || toolbar) "RECTANGLE" else "CIRCLE"
    val art = controlArtwork(c, textures)
    if (art.compact != null) {
        val icon = textures?.optString(art.glyph).orEmpty()
        Box(Modifier.fillMaxSize().alpha(opacity.coerceIn(0f, 1f)), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                drawIntoCanvas { drawCompactFace(it.nativeCanvas, size.width, size.height, art.compact, if (icon.isBlank()) label else "") }
            }
            if (icon.isNotBlank()) ControlImage(icon, Modifier.fillMaxSize(art.inset))
        }
        return
    }
    if (data?.optString("type") == "touchpad") {
        Box(Modifier.fillMaxSize().alpha(opacity.coerceIn(0f, 1f)).rotate(data.num("rotation", 0f)),
            contentAlignment = Alignment.Center) {
            if (art.source != null) {
                ControlImage(art.source, Modifier.fillMaxSize().alpha(data.num("textureOpacity", 1f).coerceIn(0f, 1f)))
            } else {
                Canvas(Modifier.fillMaxSize()) {
                    drawIntoCanvas { drawTouchpadSurface(it.nativeCanvas, size.width, size.height, data) }
                }
                ControlImage(textures?.optString(art.glyph), Modifier.fillMaxSize(art.inset).alpha(art.glyphOpacity))
            }
        }
        return
    }
    val themed = art.pixelArt
    val style = data?.optString("shape", defaultShape) ?: defaultShape
    val shape =
        when (style) {
            "RECTANGLE" ->
                if (toolbar && data == null) RectangleShape else {
                    val radius = (data?.num("cornerRadius", 8f) ?: 8f).coerceIn(0f, 80f).dp
                    val side = data?.optString("cornerSide", "ALL")
                    fun corner(horizontal: String, vertical: String) =
                        if (side == null || side == "ALL" || side == horizontal || side == vertical) radius else 0.dp
                    androidx.compose.foundation.shape.AbsoluteRoundedCornerShape(
                        topLeft = corner("LEFT", "TOP"), topRight = corner("RIGHT", "TOP"),
                        bottomLeft = corner("LEFT", "BOTTOM"), bottomRight = corner("RIGHT", "BOTTOM"))
                }
            "POLYGON" -> GenericControlPolygon(data?.optJSONArray("polygonPoints").objects())
            else -> CircleShape
        }
    val (source, base, wheelGlyph, glyph, modButton) = art
    val fill =
        Color(data?.optLong("bgColor", 0xff263d4c) ?: 0xff263d4c)
            .copy(alpha = (data?.num("opacity", .8f) ?: .8f).coerceIn(0f, 1f))
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .alpha(opacity.coerceIn(0f, 1f))
            .rotate(data?.num("rotation", 0f) ?: 0f)
            .clip(if (themed || source != null) RectangleShape else shape)
            .background(if (themed || source != null) Color.Transparent else fill),
        contentAlignment = Alignment.Center,
    ) {
        if (source != null) ControlImage(source, Modifier.fillMaxSize(art.faceScale))
        else {
            art.pad?.let { ControlImage(textures?.optString(it), Modifier.fillMaxSize(),
                filter = ColorFilter.tint(Color(GRAPPLE_PAD_TINT), BlendMode.Modulate)) }
            ControlImage(textures?.optString(base), Modifier.fillMaxSize(art.faceScale), if (art.shaped) data else null,
                textures.ornateControls())
            if (wheelGlyph != null && !textures?.optString(wheelGlyph).isNullOrBlank())
                ControlImage(textures.optString(wheelGlyph), Modifier.fillMaxSize(art.inset))
            else if ((data == null || themed) && !textures?.optString(glyph).isNullOrBlank())
                ControlImage(
                    textures.optString(glyph),
                    Modifier.fillMaxSize(art.inset),
                )
            else if (stick)
                Box(
                    Modifier.fillMaxSize(
                            (data?.num("stickKnobSize", .40f) ?: .40f).coerceIn(.05f, 1f)
                        )
                        .background(
                            Color.LightGray.copy(
                                alpha = (data?.num("stickOpacity", .75f) ?: .75f).coerceIn(0f, 1f)
                            ),
                            CircleShape,
                        )
                )
            else if (!modButton)
                Text(
                    when (wheelGlyph) {
                        "MouseWheelUpGlyph" -> "↑"
                        "MouseWheelDownGlyph" -> "↓"
                        else -> label
                    },
                    fontSize = (maxHeight.value / 3).coerceIn(5f, 16f).sp,
                    maxLines = 1,
                    color =
                        Color(data?.optLong("textColor", 0xffffffff) ?: 0xffffffff)
                            .copy(alpha = (data?.num("textOpacity", .9f) ?: .9f).coerceIn(0f, 1f)),
                )
        }
        if (modButton && !c.optBoolean("HideModKeybindLabel"))
            Text(label, color = Color.White, fontSize = (maxHeight.value / 3).coerceIn(5f, 16f).sp, maxLines = 2)
        if (data != null && !themed && source == null)
            Box(
                Modifier.fillMaxSize()
                    .border(
                        data.num("strokeWidth", 1.5f).coerceIn(0f, 12f).dp,
                        Color(data.optLong("strokeColor", 0xffaaaaaa))
                            .copy(alpha = data.num("borderOpacity", .5f).coerceIn(0f, 1f)),
                        shape,
                    )
            )
    }
}

private class GenericControlPolygon(private val points: List<JSONObject>) : Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        if (points.size < 3)
            return Outline.Rectangle(androidx.compose.ui.geometry.Rect(Offset.Zero, size))
        return Outline.Generic(
            Path().apply {
                points.forEachIndexed { index, p ->
                    val x = p.num("x", .5f) * size.width
                    val y = p.num("y", .5f) * size.height
                    if (index == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
        )
    }
}

@Composable
private fun ControlImage(data: String?, modifier: Modifier, plate: JSONObject? = null, gilt: Boolean = false,
    filter: ColorFilter? = null) {
    if (data.isNullOrBlank()) return
    val image by
        produceState<ImageBitmap?>(null, data) {
            value =
                withContext(Dispatchers.Default) {
                    runCatching {
                            val bytes = Base64.decode(data.substringAfter(','), Base64.DEFAULT)
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                        }
                        .getOrNull()
                }
        }
    image?.let { bitmap ->
        if (plate == null) Image(bitmap, null, modifier, contentScale = ContentScale.Fit, colorFilter = filter)
        else androidx.compose.foundation.Canvas(modifier) {
            drawIntoCanvas { drawPreviewPlate(it.nativeCanvas, size.width, size.height, bitmap.asAndroidBitmap(), plate, gilt) }
        }
    }
}
