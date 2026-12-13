package app.com.tmlpocket.feature.launcher.ui

import app.com.tmlpocket.feature.launcher.launcherThemeStyle
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun color(value: String, fallback: Color) =
    runCatching { Color(android.graphics.Color.parseColor(value)) }.getOrDefault(fallback)

@Composable
internal fun WallpaperSettings(ui: LauncherUi) {
    val context = LocalContext.current
    val files = remember {
        context.getSharedPreferences("launcher-wallpaper", Context.MODE_PRIVATE)
    }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null)
                ui.run {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                    val previous = files.getString("image", null)
                    files.edit().putString("image", uri.toString()).apply()
                    ui.wallpaperVersion++
                    ui.save("background", "custom")
                    if (previous != null && previous != uri.toString())
                        runCatching {
                            context.contentResolver.releasePersistableUriPermission(
                                Uri.parse(previous),
                                Intent.FLAG_GRANT_READ_URI_PERMISSION,
                            )
                        }
                }
        }
    val background = ui.preferences.optString("background", "none")
    var tintOpen by remember { mutableStateOf(false) }
    var videoBusy by remember { mutableStateOf(false) }
    fun changeVideo(remove: Boolean) {
        videoBusy = true
        ui.run {
            try {
                if (remove || ui.request("wallpaper.pickVideo") == true) {
                    if (remove) ui.request("wallpaper.removeVideo")
                    ui.wallpaperVersion++
                    ui.save("background", if (remove) "none" else "video")
                }
            } finally { videoBusy = false }
        }
    }
    val liquid = LocalLauncherSkin.current == "liquid"
    SettingsHeading(ui.t("自定义背景"))
    SettingsRow(ui, "背景样式", if (liquid) "纯色、本地图片或视频。" else "纯色、自定义色调、本地图片或视频。", minHeight = if (LocalConfiguration.current.screenWidthDp <= 480) 72.dp else 88.dp) {
        when (background) {
            "custom" -> TextButton(onClick = {
                ui.run {
                    ui.request("settings.save", params("preferences" to params("background" to "none")))
                    val previous = files.getString("image", null)
                    files.edit().remove("image").apply()
                    if (previous != null) runCatching {
                        context.contentResolver.releasePersistableUriPermission(Uri.parse(previous), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    File(context.noBackupFilesDir, "legacy-wallpaper-image").delete()
                    ui.wallpaperVersion++
                }
            }) { Text(ui.t("移除图片")) }
            "video" -> TextButton(onClick = { changeVideo(true) }, enabled = !videoBusy) { Text(ui.t("移除视频")) }
            else -> SettingsBadge(ui.t("可选设置"))
        }
    }
    WallpaperCards(ui, background, videoBusy) { id ->
        when (id) {
            "diy" -> tintOpen = true
            "custom" -> picker.launch(arrayOf("image/*"))
            "video" -> changeVideo(false)
            else -> ui.save("background", id)
        }
    }
    if (background == "video") {
        SettingsRow(ui, "播放背景视频音频") {
            LauncherSwitch(
                checked = ui.preferences.optBoolean("wallpaperVideoAudio", false),
                onCheckedChange = { ui.save("wallpaperVideoAudio", it) },
            )
        }
    }
    AppearanceCaption(ui, "可选像素场景、游戏截图或本地图片。背景仅用于启动器界面。")
    if (tintOpen) TintDialog(ui, glass = false) { tintOpen = false }
}

@Composable
internal fun wallpaperBitmap(version: Int, maxSide: Int): Bitmap? {
    val ctx = LocalContext.current
    return produceState<Bitmap?>(null, version, maxSide) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                    val uri =
                        ctx.getSharedPreferences(
                                "launcher-wallpaper",
                                Context.MODE_PRIVATE,
                            )
                            .getString("image", null)
                            ?.let(Uri::parse)
                    fun openImage() =
                        if (uri != null)
                            ctx.contentResolver.openInputStream(uri)
                        else
                            File(ctx.noBackupFilesDir, "legacy-wallpaper-image")
                                .takeIf { it.isFile }
                                ?.inputStream()
                    val options =
                        BitmapFactory.Options().apply {
                            inJustDecodeBounds = true
                        }
                    openImage()?.use {
                        BitmapFactory.decodeStream(it, null, options)
                    }
                    options.inJustDecodeBounds = false
                    while (
                        maxOf(options.outWidth, options.outHeight) /
                            options.inSampleSize.coerceAtLeast(1) > maxSide
                    ) options.inSampleSize =
                        options.inSampleSize.coerceAtLeast(1) * 2
                    openImage()?.use {
                        BitmapFactory.decodeStream(it, null, options)
                    }
                }
                .getOrNull()
        }
    }.value
}

@Composable
internal fun LauncherBackground(ui: LauncherUi) {
    val ctx = LocalContext.current
    val p = ui.preferences
    val surface = MaterialTheme.colorScheme.surface
    val background = p.optString("background")
    val version = ui.wallpaperVersion
    val glass = p.launcherThemeStyle == "liquid"
    val scene = LocalGlassScene.current
    val dark = surface.luminance() < .4f
    val view = LocalView.current
    val viewport =
        Modifier.fillMaxSize().onGloballyPositioned {
            if (scene != null && it.isAttached) scene.viewport = it.glassBox(view)
        }
    val effects =
        remember(scene) {
            if (scene != null && Build.VERSION.SDK_INT >= 33)
                runCatching { VideoGlassEffect() }.getOrNull()
            else null
        }
    val density = LocalDensity.current.density
    val frame = if (scene != null && glass && Build.VERSION.SDK_INT >= 33) scene.frame(p, dark) else null
    val optical =
        if (
            scene != null &&
                frame != null &&
                effects != null &&
                Build.VERSION.SDK_INT >= 33 &&
                background != "video"
        ) {
            val area = scene.viewport
            val effect =
                remember(frame, area, density) {
                    if (area.width < 1 || area.height < 1 || frame.regions.isEmpty()) null
                    else
                        runCatching {
                                effects
                                    .configure(
                                        frame,
                                        area.width.toInt(),
                                        area.height.toInt(),
                                        density,
                                        staticScene = true,
                                    )
                                    .asComposeRenderEffect()
                            }
                            .getOrNull()
                }
            Modifier.graphicsLayer { renderEffect = effect }
        } else Modifier
    val base = MaterialTheme.colorScheme.background
    Box(viewport.then(optical).background(base)) {
        when (background) {
            "diy" -> if (glass) {
                LiquidBackdrop(dark)
            } else {
                val hue = color(p.optString("backgroundTint"), Color(0xffa8bea6))
                Spacer(
                    Modifier.fillMaxSize()
                        .background(Brush.linearGradient(listOf(lerp(hue, Color.White, .55f), hue)))
                )
            }
            "custom" -> {
                val bitmap = wallpaperBitmap(version, 2560)
                bitmap?.let {
                    Image(
                        it.asImageBitmap(),
                        null,
                        Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
                val blur = p.optInt("liquidBlur", 18)
                LaunchedEffect(bitmap, scene, blur) {
                    val source = bitmap
                    if (scene != null && Build.VERSION.SDK_INT < 33 && source != null)
                        scene.fallback =
                            withContext(Dispatchers.Default) {
                                val scale = 1f / (1f + blur * .8f)
                                Bitmap.createScaledBitmap(
                                        source,
                                        maxOf(1, (source.width * scale).toInt()),
                                        maxOf(1, (source.height * scale).toInt()),
                                        true,
                                    )
                                    .asImageBitmap()
                            }
                }
                DisposableEffect(scene) { onDispose { scene?.fallback = null } }
            }
            "video" -> {
                val source = remember(version) { WallpaperVideo(ctx).currentFile() }
                if (source != null)
                    key(source) {
                        val videoAudio = p.optBoolean("wallpaperVideoAudio", false)
                        val player = remember {
                            WallpaperSurface(ctx, source, {}, { _, _ -> ui.notify("视频播放失败") }).apply {
                                setAudioEnabled(videoAudio)
                            }
                        }
                        AndroidView({ player }, Modifier.fillMaxSize())
                        LaunchedEffect(player, videoAudio) { player.setAudioEnabled(videoAudio) }
                        LaunchedEffect(player, frame) { player.applyMaterial(frame) }
                        DisposableEffect(player, scene, p.optInt("liquidBlur", 18)) {
                            if (scene != null && Build.VERSION.SDK_INT < 33) {
                                player.fallbackBlur = p.optInt("liquidBlur", 18)
                                player.onFallbackFrame = { bitmap ->
                                    scene.fallback = bitmap.asImageBitmap()
                                }
                            }
                            onDispose {
                                player.onFallbackFrame = null
                                scene?.fallback = null
                            }
                        }
                        val activity =
                            androidx.activity.compose.LocalActivity.current as ComponentActivity
                        DisposableEffect(player, activity) {
                            val observer = LifecycleEventObserver { _, event ->
                                when (event) {
                                    Lifecycle.Event.ON_RESUME -> player.start()
                                    Lifecycle.Event.ON_PAUSE -> player.pause()
                                    Lifecycle.Event.ON_STOP -> player.stopPlayback()
                                    else -> Unit
                                }
                            }
                            activity.lifecycle.addObserver(observer)
                            onDispose {
                                activity.lifecycle.removeObserver(observer)
                                player.stopPlayback()
                            }
                        }
                    }
            }
            else -> if (glass) LiquidBackdrop(dark) else if (p.launcherThemeStyle == "tml") TmlBackdrop(dark)
        }
        val clearGlass = glass && p.optString("liquidVariant", "clear") != "regular"
        if (background == "custom" || (background == "diy" && !glass) || (background == "video" && clearGlass))
            Spacer(
                Modifier.fillMaxSize()
                    .background(
                        when {
                            // GlassStyle.Clear requires content behind it to be dimmed/calm (dimmingLayer = 0.35).
                            clearGlass -> if (dark) Color(0x59060912) else Color(0x45F4F6FC)
                            glass -> if (dark) Color(0x57060912) else Color(0x29F4F6FC)
                            else -> if (dark) Color(0x73151C19) else Color(0x59F5F6F3)
                        }
                    )
            )
    }
}

@Composable
internal fun TmlBackdrop(dark: Boolean) {
    // Keep the static star field in its own display list while the foreground animates.
    Canvas(Modifier.fillMaxSize().graphicsLayer { }) {
        val shades =
            if (dark) listOf(Color(0xff151c38), Color(0xff131b37), Color(0xff202a4e))
            else listOf(Color(0xfff3f7fe), Color(0xffe4ecf8), Color(0xffd8e4f7))
        drawRect(
            Brush.linearGradient(
                0f to shades[0],
                .45f to shades[1],
                1f to shades[2],
                end = Offset(size.width * .48f, size.height),
            )
        )
        val stars = if (dark) Color(0x42b1beef) else Color(0x387d90b8)
        var top = 0f
        while (top < size.height) {
            var left = 0f
            while (left < size.width) {
                for ((x, y) in
                    listOf(17 to 31, 85 to 104, 163 to 49, 132 to 12, 42 to 79, 170 to 115)) {
                    val side = if (x in listOf(17, 85, 163)) 2.dp.toPx() else 1.dp.toPx()
                    drawRect(stars, Offset(left + x.dp.toPx(), top + y.dp.toPx()), Size(side, side))
                }
                left += 188.dp.toPx()
            }
            top += 132.dp.toPx()
        }
    }
}

@Composable
internal fun LiquidBackdrop(dark: Boolean) {
    val scene = LocalGlassScene.current
    // This background contains only smooth gradients. Render it once, including for all lens samples.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        if (width == 0 || height == 0) return@BoxWithConstraints
        val bitmap = remember(width, height, dark) {
            val scale = (512f / maxOf(width, height)).coerceAtMost(1f)
            val w = (width * scale).roundToInt().coerceAtLeast(1)
            val h = (height * scale).roundToInt().coerceAtLeast(1)
            val image = ImageBitmap(w, h)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(image),
                Size(w.toFloat(), h.toFloat())) { drawLiquidBackdrop(dark) }
            image
        }
        DisposableEffect(scene, bitmap) {
            scene?.ambientBackdrop = bitmap
            onDispose { scene?.ambientBackdrop = null }
        }
        Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
    }
}

internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLiquidBackdrop(dark: Boolean) {
        val stops = if (dark) listOf(Color(0xff090d1a), Color(0xff101324), Color(0xff0c1420))
            else listOf(Color(0xffe7ecf8), Color(0xfff3eff7), Color(0xfff4ede8))
        drawRect(Brush.linearGradient(stops, end = Offset(size.width * .45f, size.height)))
        fun field(x: Float, y: Float, width: Float, height: Float, tint: Color) {
            val center = Offset(size.width * x, size.height * y)
            val radius = size.width * width
            drawContext.transform.scale(1f, size.height * height / radius, center)
            drawCircle(Brush.radialGradient(listOf(tint, tint.copy(alpha = 0f)), center, radius), radius, center)
            drawContext.transform.scale(1f, radius / (size.height * height), center)
        }
        if (dark) {
            field(.12f, .16f, .56f, .52f, Color(0x572c76e8))
            field(.86f, .18f, .54f, .50f, Color(0x528444d6))
            field(.62f, .94f, .57f, .52f, Color(0x3d1e98a6))
            field(.24f, .84f, .42f, .42f, Color(0x38c45682))
        } else {
            field(.52f, .92f, .57f, .53f, Color(0x7affd6b0))
            field(.88f, .22f, .54f, .52f, Color(0x7aebc0f5))
            field(.15f, .15f, .63f, .55f, Color(0x85a4c6ff))
        }
 }
