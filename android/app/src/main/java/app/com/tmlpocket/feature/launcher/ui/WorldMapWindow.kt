package app.com.tmlpocket.feature.launcher.ui

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.com.tmlpocket.feature.installation.*
import kotlinx.coroutines.*
import kotlin.math.roundToInt

private data class MapTile(val x: Int, val y: Int, val image: ImageBitmap)
private class MapScene(val header: WorldHeader, val tiles: List<MapTile>, val status: String)

private fun gameScene(entry: SaveEntry, check: () -> Unit): MapScene? {
    val tiles = ArrayList<MapTile>()
    val header = WorldPreviews.readGameMap(entry.file, check) { x, y, w, h, colors ->
        val bitmap = Bitmap.createBitmap(colors, w, h, Bitmap.Config.ARGB_8888)
        bitmap.setHasMipMap(true)
        tiles.add(MapTile(x, y, bitmap.asImageBitmap()))
    } ?: return null
    return MapScene(header, tiles, "游戏全图配色")
}

// Never upload an 8400-wide texture. Keep one texel per world block at any zoom level.
private fun WorldAtlas.scene(check: () -> Unit): MapScene {
    val tiles = ArrayList<MapTile>()
    val block = 512
    val buffer = IntArray(block * block)
    for (left in 0 until header.width step block) for (top in 0 until header.height step block) {
        check()
        val w = minOf(block, header.width - left)
        val h = minOf(block, header.height - top)
        for (x in 0 until w) {
            var pos = (left+x) * header.height + top
            for (y in 0 until h) buffer[y*w+x] = colors[pixels[pos++].toInt() and 255]
        }
        val bitmap = Bitmap.createBitmap(buffer, w, h, Bitmap.Config.RGB_565)
        bitmap.setHasMipMap(true)
        tiles.add(MapTile(left, top, bitmap.asImageBitmap()))
    }
    return MapScene(header, tiles, when {
        incomplete -> "模组数据不完整"
        else -> "离线估色 · 进入世界并保存退出后同步游戏配色"
    })
}

private class MapCamera(val h: WorldHeader) {
    var view by mutableStateOf(IntSize.Zero)
    var zoom by mutableFloatStateOf(1f)
    var shift by mutableStateOf(Offset.Zero)
    val center get() = Offset(view.width/2f, view.height/2f)
    val scale get() = zoom * minOf(view.width.toFloat()/h.width, view.height.toFloat()/h.height)
    private fun limit(value: Offset): Offset {
        val dx = ((h.width*scale-view.width)/2).coerceAtLeast(0f)
        val dy = ((h.height*scale-view.height)/2).coerceAtLeast(0f)
        return Offset(value.x.coerceIn(-dx,dx), value.y.coerceIn(-dy,dy))
    }
    fun transform(factor: Float, focus: Offset = center, pan: Offset = Offset.Zero) {
        val old = zoom
        zoom = (zoom*factor).coerceIn(1f,128f)
        shift = limit(shift + pan + (focus-center-shift)*(1f-zoom/old))
    }
    fun reset() { zoom = 1f; shift = Offset.Zero }
    fun spawn() {
        zoom = 16f
        shift = limit(Offset(h.width/2f-h.spawnX,h.height/2f-h.spawnY)*scale)
    }
}

@Composable
internal fun WorldMapWindow(ui: LauncherUi, entry: SaveEntry, close: () -> Unit) {
    LauncherPopup(close, LauncherPopupKind.FullScreen) {
        val context = LocalContext.current.applicationContext
        var scene by remember(entry) { mutableStateOf<MapScene?>(null) }
        var failed by remember(entry) { mutableStateOf(false) }
        LaunchedEffect(entry) {
            try {
                scene = withContext(Dispatchers.IO) {
                    val job = coroutineContext.job
                    gameScene(entry) { job.ensureActive() }
                        ?: WorldPreviews.load(context.cacheDir, entry.file) { job.ensureActive() }.scene { job.ensureActive() }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            catch (_: OutOfMemoryError) { failed = true }
        }
        val map = scene
        val camera = remember(map) { map?.let { MapCamera(it.header) } }
        val tint = Color(0xffb8c8e2)
        Column(Modifier.fillMaxSize().background(Color(0xff101724))) {
            // Keep controls clear of the camera without shrinking the map viewport.
            Row(Modifier.fillMaxWidth().background(Color(0xff192438)).displayCutoutPadding()
                .padding(horizontal = 6.dp).heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(close, Modifier.size(40.dp).semantics { contentDescription = ui.t("返回") }) { Text("←", fontSize = 23.sp, color = Color.White) }
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(map?.header?.name ?: entry.name, Modifier.weight(1f, fill = false), color = Color.White, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
                    if (map != null && camera != null && camera.view.width > camera.view.height) {
                        Text("   ${map.header.width} × ${map.header.height}", fontSize = 11.sp, color = tint, maxLines = 1)
                    }
                }
                if (camera != null) {
                    Text("${camera.zoom.roundToInt()}×", fontSize = 12.sp, color = tint)
                    MapControl("−") { camera.transform(.5f) }
                    MapControl("+") { camera.transform(2f) }
                    MapControl(ui.t("全图")) { camera.reset() }
                    MapControl(ui.t("出生点")) { camera.spawn() }
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f).clipToBounds(), contentAlignment = Alignment.Center) {
                if (map == null || camera == null) {
                    if (failed) Text(ui.t("无法读取地图，请检查存档。"), color = Color.White)
                    else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(color = tint)
                        Text(ui.t("正在读取地图…"), color = tint)
                    }
                } else {
                    Canvas(Modifier.fillMaxSize().onSizeChanged { camera.view = it; camera.reset() }
                        .pointerInput(camera) { detectTransformGestures { centroid, pan, zoom, _ -> camera.transform(zoom, centroid, pan) } }
                        .pointerInput(camera) { detectTapGestures(onDoubleTap = { camera.transform(if (camera.zoom >= 64f) .5f else 2.5f, it) }) }) {
                        val scale = camera.scale
                        val origin = camera.center + camera.shift - Offset(map.header.width/2f,map.header.height/2f)*scale
                        for (tile in map.tiles) {
                            val left = (origin.x + tile.x*scale).roundToInt()
                            val top = (origin.y + tile.y*scale).roundToInt()
                            val right = (origin.x + (tile.x+tile.image.width)*scale).roundToInt()
                            val bottom = (origin.y + (tile.y+tile.image.height)*scale).roundToInt()
                            if (right <= 0 || bottom <= 0 || left >= size.width || top >= size.height || right <= left || bottom <= top) continue
                            drawImage(tile.image, dstOffset = IntOffset(left,top), dstSize = IntSize(right-left,bottom-top),
                                filterQuality = if (scale >= 1) FilterQuality.None else FilterQuality.Medium)
                        }
                    }
                    if (map.status.isNotEmpty() && (camera.zoom == 1f || map.status == "模组数据不完整")) {
                        Text(ui.t(map.status), Modifier.align(Alignment.TopCenter).padding(4.dp)
                            .background(Color(0xcc101724), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                            color = if (map.status == "模组数据不完整") Color(0xffffc379) else Color(0xff8de3ce), fontSize = 11.sp)
                    }
                    if (camera.zoom == 1f && camera.view.height - map.header.height * camera.scale > 64.dp.toPxInComposition()) {
                        Text(ui.t("单指拖动 · 双指缩放 · 双击放大"), Modifier.align(Alignment.BottomCenter).padding(6.dp), color = tint, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun Dp.toPxInComposition() = with(androidx.compose.ui.platform.LocalDensity.current) { toPx() }

@Composable
private fun MapControl(label: String, click: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(9.dp)).background(Color(0xff2b3d58)).clickable(role = Role.Button, onClick = click)
        .sizeIn(minWidth = 35.dp, minHeight = 34.dp).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
        Text(label, color = Color(0xffe2edff), fontSize = if (label.length == 1) 17.sp else 11.sp, maxLines = 1)
    }
}
