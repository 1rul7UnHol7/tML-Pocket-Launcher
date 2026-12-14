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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
    playAudio: Boolean = false,
) {
    val theme = ui.preferences.launcherThemeStyle
    val motion = ui.preferences.optBoolean("motion", true) && animate
    val version = if (background) ui.loadingBackgroundVersion else ui.loadingArtworkVersion
    val audioEnabled = background && playAudio && ui.preferences.optBoolean("loadingBackgroundVideoAudio", false)
    val audioVolume = ui.preferences.optInt("loadingMusicVolume", 75).coerceIn(0, 100) / 100f
    key(theme, motion, version, background, cropFill, audioEnabled) {
        AndroidView(
            modifier = modifier,
            factory = {
                LoadingArtwork.view(
                    it,
                    theme,
                    motion,
                    background,
                    cropFill = cropFill,
                    playAudio = audioEnabled,
                    volume = audioVolume,
                )
            },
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
    val context = androidx.compose.ui.platform.LocalContext.current
    val description = ui.t(ui.launchDetail)
    val modLoad = ui.modLoad
    val isModLoading = modLoad?.active == true
    val motion = ui.preferences.optBoolean("motion", true)
    val skin = ui.preferences.launcherThemeStyle
    val liquid = skin == "liquid"
    val colors = MaterialTheme.colorScheme
    val config = remember(ui.preferences) { LoadingUiConfig.fromPreferences(ui.preferences) }

    // Combine real startup milestones with a gentle creep only before live mod progress arrives.
    var creepPercent by remember { mutableFloatStateOf(0f) }
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(ui.launching) {
        elapsedSeconds = 0
        creepPercent = ui.launchProgressPercent.toFloat().coerceAtLeast(5f)
        var ticks = 0
        while (ui.launching) {
            delay(180L)
            ticks++
            if (ticks % 5 == 0) elapsedSeconds++
            if (ui.modLoad?.active == true) {
                creepPercent = ui.launchProgressPercent.toFloat()
                continue
            }
            val floor = maxOf(
                ui.launchProgressPercent,
                when (ui.launchStage.coerceIn(0, 3)) {
                    0 -> 10
                    1 -> 18
                    2 -> 24
                    else -> 32
                }
            ).toFloat()
            val ceiling = (floor + 6f).coerceAtMost(44f)
            if (creepPercent < floor) {
                creepPercent = floor
            } else if (creepPercent < ceiling) {
                creepPercent = (creepPercent + ((ceiling - creepPercent) * 0.08f).coerceAtLeast(0.25f))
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
    val displayPercent = (animatedFraction * 100f).roundToInt().coerceIn(0, 100)

    val hasCustomArtwork = remember(ui.loadingArtworkVersion) {
        LoadingArtwork.custom(context, background = false).isFile
    }
    val aspectRatio = remember(ui.loadingArtworkVersion) {
        LoadingArtwork.aspectRatio(context, background = false)
    }
    val modsDir = ui.launchModsDir
    val seenModIds = remember(ui.launching) { mutableStateListOf<String>() }
    LaunchedEffect(modLoad?.modId) {
        val id = modLoad?.modId.orEmpty()
        if (id.isNotBlank() && seenModIds.none { it.equals(id, ignoreCase = true) }) {
            seenModIds.add(id)
        }
    }
    val iconIndex = rememberModIconIndex(modsDir, modLoad?.modId.orEmpty())
    val orbitItems = remember(iconIndex, modLoad?.modId, seenModIds.size, config.orbitIcons) {
        ModLoadIconLoader.buildOrbitWindow(iconIndex, modLoad?.modId.orEmpty(), seenModIds, config.orbitIcons)
    }

    val titleText = if (isModLoading) modLoad.displayTitle() else "TML Pocket Loading..."
    val counterText = if (isModLoading && modLoad.index > 0 && modLoad.total > 0) {
        "${modLoad.index}/${modLoad.total}"
    } else ""
    val subDetailText = if (isModLoading) {
        listOf(modLoad.stageLabel, modLoad.sub).filter { it.isNotBlank() }.joinToString(" · ")
            .ifBlank { description }
    } else description
    val accentColor = config.customBarStart ?: if (isModLoading && modLoad.modId.isNotBlank()) {
        Color(0xFF60D5FF)
    } else if (liquid) Color(0xFFFF8EC7) else colors.primary

    Box(
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        LoadingAnimation(ui, Modifier.fillMaxSize(), background = true, playAudio = true)
        Spacer(Modifier.fillMaxSize().background(if (liquid) Color.Black.copy(alpha = .28f)
            else colors.background.copy(alpha = if (colors.background.luminance() > .5f) .78f else .34f)))

        // Subtle elapsed timer top-left (optional)
        if (config.showTimer) {
            val mm = elapsedSeconds / 60
            val ss = (elapsedSeconds % 60).toString().padStart(2, '0')
            Text(
                text = "$mm:$ss",
                color = (if (liquid) Color.White else colors.onSurface).copy(alpha = 0.58f),
                fontSize = 12.sp,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(horizontal = 18.dp, vertical = 14.dp),
            )
        }

        val showOrbitStage = config.showAnimation || (config.orbitStyle != "off" && isModLoading && orbitItems.isNotEmpty())
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 28.dp),
        ) {
            if (showOrbitStage) {
                AdaptiveOrbitStage(
                    aspectRatio = aspectRatio,
                    hasCustomArtwork = hasCustomArtwork,
                    orbitActive = isModLoading,
                    orbitItems = orbitItems,
                    motion = motion,
                    liquid = liquid,
                    accentColor = accentColor,
                    config = config,
                ) {
                    LoadingAnimation(ui, Modifier.fillMaxSize(), cropFill = true)
                }
                Spacer(Modifier.height(10.dp))
            }
            SegmentedModProgressBlock(
                title = titleText,
                counterText = counterText,
                subDetail = subDetailText,
                percent = displayPercent,
                fraction = animatedFraction,
                modLoad = modLoad,
                skin = skin,
                showStages = config.showStages,
                config = config,
            )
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
