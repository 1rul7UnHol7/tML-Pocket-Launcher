package app.com.tmlpocket.feature.launcher.ui

import app.com.tmlpocket.feature.launcher.launcherThemeStyle
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.com.tmlpocket.feature.launcher.LoadingArtwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import kotlin.math.roundToInt

@Composable
internal fun LoadingAnimation(
    ui: LauncherUi,
    modifier: Modifier = Modifier,
    background: Boolean = false,
    cropFill: Boolean = false,
    animate: Boolean = true,
) {
    val theme = ui.preferences.launcherThemeStyle
    val motion = ui.preferences.optBoolean("motion", true) && animate
    val context = androidx.compose.ui.platform.LocalContext.current
    val version = if (background) ui.loadingBackgroundVersion else ui.loadingArtworkVersion
    val hasCustom = remember(version, background) { LoadingArtwork.custom(context, background).isFile }
    val glow = if (!background && theme == "liquid" && !hasCustom) Modifier.background(
        Brush.radialGradient(listOf(Color(0x44FF9AD5), Color(0x227C9CFF), Color.Transparent))
    ) else Modifier
    key(theme, motion, version, background, cropFill) {
        AndroidView(
            modifier = modifier.then(glow),
            factory = { LoadingArtwork.view(it, theme, motion, background, cropFill = cropFill) },
            onRelease = { view ->
                if (view is android.webkit.WebView) view.destroy()
                (view as? android.widget.ImageView)?.let { image ->
                    LoadingArtwork.releaseSpritesheetView(image)
                    (image.drawable as? android.graphics.drawable.AnimatedImageDrawable)?.stop()
                }
            },
        )
    }
}

@Composable
internal fun GameLoadingScreen(ui: LauncherUi) {
    BackHandler {
        if (!ui.handoff) ui.action("cancel", params("operation" to "launch.check"))
    }
    val description = ui.t(ui.launchDetail)

    // Combine real startup milestones with a gentle creep between updates.
    var creepPercent by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(ui.launching) {
        creepPercent = ui.launchProgressPercent.toFloat().coerceAtLeast(5f)
        while (ui.launching) {
            delay(180L)
            val floor = maxOf(
                ui.launchProgressPercent,
                when (ui.launchStage.coerceIn(0, 3)) {
                    0 -> 15
                    1 -> 28
                    2 -> 35
                    else -> 45
                }
            ).toFloat()
            val ceiling = (floor + 8f).coerceAtMost(97f)
            if (creepPercent < floor) {
                creepPercent = floor
            } else if (creepPercent < ceiling) {
                creepPercent = (creepPercent + ((ceiling - creepPercent) * 0.08f).coerceAtLeast(0.3f))
                    .coerceAtMost(ceiling)
            }
        }
    }

    val targetFraction = (maxOf(ui.launchProgressPercent.toFloat(), creepPercent) / 100f).coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "launchProgress",
    )
    val skin = ui.preferences.launcherThemeStyle
    val loadingAnimationEnabled = ui.preferences.optBoolean("loadingAnimationEnabled", true)
    val liquid = skin == "liquid"
    val colors = MaterialTheme.colorScheme
    val trackShape = RoundedCornerShape(if (skin == "tml") 2.dp else 999.dp)
    val displayPercent = (animatedFraction * 100f).roundToInt().coerceIn(0, 100)

    Box(
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        LoadingAnimation(ui, Modifier.fillMaxSize(), background = true)
        Spacer(Modifier.fillMaxSize().background(if (liquid) Color.Black.copy(alpha = .22f)
            else colors.background.copy(alpha = if (colors.background.luminance() > .5f) .78f else .28f)))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 32.dp),
        ) {
            if (loadingAnimationEnabled) {
                LoadingAnimation(ui, Modifier.size(width = 186.dp, height = 164.dp), cropFill = true)
            } else {
                Spacer(Modifier.size(width = 186.dp, height = 164.dp))
            }
            Spacer(Modifier.height(20.dp))
            Column(Modifier.width(320.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(11.dp)
                        .clip(trackShape)
                        .background(if (liquid) Color(0xFF232A42) else colors.surfaceVariant)
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(animatedFraction.coerceAtLeast(0.02f))
                            .clip(trackShape)
                            .background(
                                Brush.horizontalGradient(
                                    colors = if (liquid) listOf(
                                        Color(0xFFFF8EC7),
                                        Color(0xFFA78BFA),
                                        Color(0xFF60D5FF),
                                    ) else listOf(colors.outline, colors.primary)
                                )
                            )
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = description.ifBlank { "Preparing game..." },
                        color = if (liquid) Color(0xFFA6B2D1) else colors.onSurfaceVariant,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    Text(
                        text = "$displayPercent%",
                        color = if (liquid) Color(0xFFFFCBE5) else colors.primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
internal fun LaunchErrorDialog(ui: LauncherUi) {
    var logs by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }
    LaunchedEffect(logs) {
        if (logs) {
            logText = try {
                (ui.request("logs") as JSONObject).optString("text")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                failure.localizedMessage.orEmpty()
            }
        }
    }
    if (logs) {
        LauncherAlertDialog(onDismissRequest = { logs = false },
            title = { Text(ui.t("启动日志")) },
            text = { LogConsole((ui.launchHistory.map(ui::t) + logText).joinToString("\n")) },
            confirmButton = { TextButton(onClick = { logs = false }) { Text(ui.t("关闭")) } })
        return
    }
    val action = when {
        ui.missingPe -> "前往 Google Play"
        ui.launchError.contains("Steam") -> "前往 Steam"
        else -> "重新尝试"
    }
    LauncherAlertDialog(onDismissRequest = ui::finishLaunch,
        title = { Text(ui.t("暂时无法启动")) },
        text = {
            Column {
                Text(ui.t(ui.launchError), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { logs = true }) { Text(ui.t("查看日志")) }
            }
        },
        dismissButton = { TextButton(onClick = ui::finishLaunch) { Text(ui.t("返回启动器")) } },
        confirmButton = {
            LauncherButton(onClick = {
                when {
                    ui.missingPe -> ui.action("terraria.mobile.openStore")
                    ui.launchError.contains("Steam") -> {
                        ui.finishLaunch()
                        ui.navigate("steam")
                    }
                    else -> {
                        ui.finishLaunch()
                        ui.action("launch", ui.lastLaunch)
                    }
                }
            }) { Text(ui.t(action)) }
        })
}
