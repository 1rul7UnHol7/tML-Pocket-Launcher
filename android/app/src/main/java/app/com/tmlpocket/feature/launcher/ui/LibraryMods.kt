package app.com.tmlpocket.feature.launcher.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun rememberDecodedIcon(data: String): ImageBitmap? {
    val image by produceState<ImageBitmap?>(null, data) {
        if (!data.startsWith("data:image/")) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            runCatching {
                val bytes = Base64.decode(data.substringAfter(','), Base64.DEFAULT)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 256) sample *= 2
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
            }.getOrNull()
        }
    }
    return image
}

@Composable
internal fun LibraryThumbnail(data: String, placeholder: @Composable () -> Unit = {}) {
    if (!data.startsWith("data:image/")) return
    val image = rememberDecodedIcon(data)
    val liquid = LocalLauncherSkin.current == "liquid"
    if (image == null) placeholder()
    image?.let {
        Image(
            it,
            null,
            Modifier.size(44.dp).then(if (liquid) Modifier.clip(GlassSquircleShape(12.dp)) else Modifier),
            contentScale = ContentScale.Crop,
        )
    }
}

/** Crisp 38x22dp pill toggle used in ModConfigEditorUi. */
@Composable
internal fun CompactModToggle(
    checked: Boolean,
    enabled: Boolean = true,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val skin = LocalLauncherSkin.current
    val aero = skin == "aero"
    val abyss = skin == "abyss"
    val dark = colors.background.isDarkSurface()
    val track = when {
        aero -> if (checked) Color(0xFF28B33C)
            else if (dark) Color(0xFF0B2546) else Color(0xFFC4DDF5)
        abyss -> if (checked) Color(0xFF7078EA)
            else if (dark) Color(0xFF0D1030) else Color(0xFFCAD0F5)
        checked -> colors.primary
        else -> Color(0xB30F172A)
    }
    val edge = when {
        aero -> if (checked) Color(0xFF88FF9C).copy(alpha = 0.8f)
            else if (dark) Color(0xFF52C4FF).copy(alpha = 0.6f)
            else Color(0xFF2870C4).copy(alpha = 0.72f)
        abyss -> if (checked) Color(0xFFC2C8FF).copy(alpha = 0.8f)
            else if (dark) Color(0xFF7882DC).copy(alpha = 0.56f)
            else Color(0xFF636BC8).copy(alpha = 0.68f)
        checked -> colors.primary
        else -> Color.White.copy(alpha = 0.28f)
    }
    val knobOffset by animateDpAsState(if (checked) 16.dp else 0.dp, tween(140), label = "toggle")
    Box(
        Modifier
            .size(width = 38.dp, height = 22.dp)
            .clip(CircleShape)
            .background(track)
            .border(1.dp, edge, CircleShape)
            .clickable(enabled = enabled, onClick = onToggle)
            .padding(3.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .offset(x = knobOffset)
                .size(16.dp)
                .clip(CircleShape)
                .background(if (checked) colors.onPrimary else Color(0xFF94A3B8)),
        )
    }
}

@Composable
internal fun LibraryDependency(ui: LauncherUi, dependency: JSONObject) {
    val name = dependency.getString("name")
    val title = stripTerrariaAndBbCode(dependency.optString("title", name)).ifBlank { name }
    val required = dependency.libraryString("requiredVersion")
    val status = dependency.optString("status")
    val installed = dependency.libraryString("installedVersion")
    val statusLabel = when (status) {
        "missing" -> "Missing"
        "outdated" -> "Outdated"
        "enabled" -> "Enabled"
        else -> "Not enabled"
    }
    Text(
        listOf(
            title,
            ui.t(if (dependency.optBoolean("optional")) "Optional" else "Required"),
            ui.t(statusLabel),
            if (required.isEmpty()) "" else ui.t("Requires {version} or later").replace("{version}", required),
            if (installed.isEmpty()) "" else ui.t("Installed {version}").replace("{version}", installed),
        ).filter(String::isNotBlank).joinToString(" · "),
    )
    if (status == "missing" || status == "outdated") {
        val target = params("appId" to 1281930, "expectedMod" to name)
        if (required.isNotEmpty()) target.put("minimumVersion", required)
        StoreWorkshopDownload(ui, target, title)
    }
}
