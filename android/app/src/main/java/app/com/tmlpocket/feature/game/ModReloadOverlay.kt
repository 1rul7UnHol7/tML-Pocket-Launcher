package app.com.tmlpocket.feature.game

import android.view.ViewGroup
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.com.tmlpocket.feature.settings.LauncherSettings
import app.com.tmlpocket.feature.launcher.LoadingArtwork
import app.com.tmlpocket.feature.launcher.LoadingMusicPlayer
import app.com.tmlpocket.feature.settings.launcherThemeStyle
import app.com.tmlpocket.feature.launcher.ui.AdaptiveOrbitStage
import app.com.tmlpocket.feature.launcher.ui.LauncherTheme
import app.com.tmlpocket.core.localization.LauncherStrings
import app.com.tmlpocket.feature.launcher.ui.localized
import app.com.tmlpocket.feature.launcher.ui.LoadingUiConfig
import app.com.tmlpocket.feature.launcher.ui.ModLoadIconLoader
import app.com.tmlpocket.feature.launcher.ui.ModLoadSnapshot
import app.com.tmlpocket.feature.launcher.ui.SegmentedModProgressBlock
import app.com.tmlpocket.feature.launcher.ui.rememberModIconIndex
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Lightweight Compose host inside GameHostActivity with three compact roles:
 * 1) Cold-boot Cancel pill (clickable on every OEM while MainActivity renders the orbit underneath).
 * 2) In-game "Reload Mods" adaptive orbit overlay over Terraria's live parallax sky.
 * 3) Smooth 380ms scale + fade reveal transition into tModLoader's Main Menu with zero hard pop.
 */
internal class ModReloadOverlay(
    private val activity: GameHostActivity,
    private val modsDir: String,
    private val onCancel: () -> Unit,
    private val onFinished: () -> Unit,
) : AbstractComposeView(activity) {

    private enum class Mode { IDLE, COLD_BOOT, BOOT_CANCEL_ONLY, RELOAD, REVEAL_EXIT }

    private val settings = LauncherSettings(activity)
    private val preferences = settings.read()
    private val language = settings.localizedContext(preferences).resources.configuration.locales[0].language
    private val strings = LauncherStrings(activity.resources)
    private fun t(source: String) = strings.translate(language, source)
    internal fun localizedDetail(snapshot: ModLoadSnapshot) = snapshot.localized(::t).readableDetail()
    private val skin = preferences.launcherThemeStyle
    private val motion = preferences.optBoolean("motion", true)
    private val config = LoadingUiConfig.fromPreferences(preferences)
    private var reloadMusicPlayer: LoadingMusicPlayer? = null
    private var fadingMusicPlayer: LoadingMusicPlayer? = null

    fun pauseMusic() {
        reloadMusicPlayer?.pause()
    }

    fun resumeMusic() {
        reloadMusicPlayer?.resume()
    }

    private var mode by mutableStateOf(Mode.IDLE)
    private var snapshot by mutableStateOf(ModLoadSnapshot())
    private var lastDisplayPercent by mutableIntStateOf(0)
    private var coldBootDetail by mutableStateOf("")
    private var coldBootBgVideoAudio by mutableStateOf(false)
    private var coldBootBgVideoVol by mutableStateOf(0f)
    private var coldBootCancelVisible by mutableStateOf(false)
    private var coldBootActive by mutableStateOf(false)
    private var cancellingLocal by mutableStateOf(false)
    private var bootSkippable by mutableStateOf(false)
    private var exitFast by mutableStateOf(false)
    private var exitIsColdBoot by mutableStateOf(false)
    private var exitNonce by mutableIntStateOf(0)
    private var disposed = false

    val isReloadActive: Boolean
        get() = mode == Mode.RELOAD

    fun startColdBoot(detail: String, percent: Int, bgVideoAudio: Boolean, bgVideoVol: Float) {
        if (disposed) return
        coldBootDetail = detail
        coldBootBgVideoAudio = bgVideoAudio
        coldBootBgVideoVol = bgVideoVol
        coldBootCancelVisible = false
        coldBootActive = true
        snapshot = ModLoadSnapshot()
        lastDisplayPercent = percent.coerceIn(0, 100)
        cancellingLocal = false
        bootSkippable = false
        mode = Mode.COLD_BOOT
        visibility = VISIBLE
    }

    fun updateColdBootStatus(detail: String, percent: Int) {
        if (disposed || mode != Mode.COLD_BOOT) return
        if (detail.isNotBlank()) coldBootDetail = detail
        if (percent in 0..100) {
            lastDisplayPercent = maxOf(lastDisplayPercent, percent)
        }
    }

    fun updateColdBootModLoad(next: ModLoadSnapshot, cancelling: Boolean) {
        if (disposed) return
        if (mode != Mode.COLD_BOOT) {
            coldBootActive = true
            mode = Mode.COLD_BOOT
        } else if (!snapshot.isShaderStage && next.isShaderStage && !cancelling) {
            cancellingLocal = false
        }
        snapshot = next
        if (next.percent in 0..100) {
            lastDisplayPercent = maxOf(lastDisplayPercent, next.percent)
        }
        coldBootCancelVisible = true
        bootSkippable = next.isShaderStage
        if (cancelling) cancellingLocal = true
        visibility = VISIBLE
    }

    fun clearColdBootCancel() {
        if (disposed) return
        cancellingLocal = false
        bootSkippable = false
        coldBootCancelVisible = false
    }

    fun showBootCancel(cancelling: Boolean, skippable: Boolean = false) {
        if (disposed) return
        if (mode != Mode.BOOT_CANCEL_ONLY || bootSkippable != skippable) {
            cancellingLocal = cancelling
        } else if (cancelling) {
            cancellingLocal = true
        }
        bootSkippable = skippable
        mode = Mode.BOOT_CANCEL_ONLY
        visibility = VISIBLE
    }

    fun markCancelling() {
        if (disposed) return
        cancellingLocal = true
    }

    fun hideBootCancel() {
        if (disposed) return
        cancellingLocal = false
        bootSkippable = false
        if (mode == Mode.BOOT_CANCEL_ONLY) {
            mode = Mode.IDLE
            visibility = GONE
        }
    }

    fun updateReload(next: ModLoadSnapshot) {
        if (disposed) return
        if (mode != Mode.RELOAD) {
            fadingMusicPlayer?.releaseNow()
            fadingMusicPlayer = null
            lastDisplayPercent = 0
            cancellingLocal = false
            if (reloadMusicPlayer == null && config.musicVolume > 0.001f) {
                reloadMusicPlayer = LoadingMusicPlayer(activity, config.musicVolume)
            }
        } else if (!snapshot.isShaderStage && next.isShaderStage && !next.cancelling) {
            cancellingLocal = false
        }
        snapshot = next
        if (next.percent in 0..100) {
            lastDisplayPercent = maxOf(lastDisplayPercent, next.percent)
        }
        if (next.cancelling) cancellingLocal = true
        mode = Mode.RELOAD
        visibility = VISIBLE
    }

    fun startReloadExit(fast: Boolean) {
        if (disposed) return
        fadingMusicPlayer?.releaseNow()
        fadingMusicPlayer = reloadMusicPlayer
        reloadMusicPlayer = null
        fadingMusicPlayer?.fadeOutAndRelease(if (fast) 140L else 360L)
        if (mode != Mode.RELOAD) {
            onFinished()
            return
        }
        if (!fast) lastDisplayPercent = 100
        exitFast = fast
        exitIsColdBoot = false
        exitNonce++
        mode = Mode.REVEAL_EXIT
        visibility = VISIBLE
    }

    fun startColdBootReveal(fast: Boolean) {
        if (disposed) return
        if (mode == Mode.COLD_BOOT) {
            if (!fast) lastDisplayPercent = 100
            coldBootCancelVisible = false
            exitFast = fast
            exitIsColdBoot = false
            exitNonce++
            mode = Mode.REVEAL_EXIT
            visibility = VISIBLE
            return
        }
        exitFast = fast
        exitIsColdBoot = true
        exitNonce++
        mode = Mode.REVEAL_EXIT
        visibility = VISIBLE
    }

    fun release() {
        disposed = true
        reloadMusicPlayer?.releaseNow()
        reloadMusicPlayer = null
        fadingMusicPlayer?.releaseNow()
        fadingMusicPlayer = null
        disposeComposition()
        (parent as? ViewGroup)?.removeView(this)
    }

    @Composable
    override fun Content() {
        LauncherTheme(preferences) {
            when {
                mode == Mode.IDLE -> Unit
                mode == Mode.BOOT_CANCEL_ONLY -> BootCancelPill(
                    t = ::t,
                    cancelling = cancellingLocal,
                    skippable = bootSkippable,
                    skin = skin,
                    onClick = {
                        if (!cancellingLocal) {
                            cancellingLocal = true
                            onCancel()
                        }
                    },
                )
                mode == Mode.REVEAL_EXIT && exitIsColdBoot -> ColdBootRevealVeil(
                    skin = skin,
                    motion = motion,
                    fast = exitFast,
                    nonce = exitNonce,
                    onDone = {
                        mode = Mode.IDLE
                        visibility = GONE
                        onFinished()
                    },
                )
                else -> ReloadOverlayContent(
                    snap = snapshot.localized(::t),
                    percent = lastDisplayPercent,
                    cancelling = cancellingLocal || snapshot.cancelling,
                    exiting = mode == Mode.REVEAL_EXIT,
                    exitFast = exitFast,
                    exitNonce = exitNonce,
                    isColdBoot = coldBootActive,
                    bootDetail = coldBootDetail,
                    showCancel = if (coldBootActive) coldBootCancelVisible else true,
                    bgVideoAudio = coldBootBgVideoAudio,
                    bgVideoVol = coldBootBgVideoVol,
                    onExitDone = {
                        coldBootActive = false
                        mode = Mode.IDLE
                        visibility = GONE
                        onFinished()
                    },
                )
            }
        }
    }

    @Composable
    private fun ReloadOverlayContent(
        snap: ModLoadSnapshot,
        percent: Int,
        cancelling: Boolean,
        exiting: Boolean,
        exitFast: Boolean,
        exitNonce: Int,
        isColdBoot: Boolean,
        bootDetail: String,
        showCancel: Boolean,
        bgVideoAudio: Boolean,
        bgVideoVol: Float,
        onExitDone: () -> Unit,
    ) {
        val liquid = skin == "liquid"
        val colors = MaterialTheme.colorScheme
        val alphaAnim = remember { Animatable(if (isColdBoot) 1f else 0f) }
        val scaleAnim = remember { Animatable(if (isColdBoot) 1f else 0.98f) }

        LaunchedEffect(exiting, exitNonce) {
            if (!exiting) {
                alphaAnim.animateTo(1f, tween(durationMillis = if (motion) 220 else 60, easing = FastOutSlowInEasing))
                scaleAnim.animateTo(1f, tween(durationMillis = if (motion) 220 else 60, easing = FastOutSlowInEasing))
            } else {
                val dur = when {
                    !motion -> 90
                    exitFast -> 140
                    else -> 360
                }
                scaleAnim.snapTo(1f)
                alphaAnim.animateTo(0f, tween(durationMillis = dur, easing = FastOutSlowInEasing))
                onExitDone()
            }
        }
        val exitScale by animateFloatAsState(
            targetValue = if (exiting && motion && !exitFast) 1.06f else scaleAnim.value,
            animationSpec = tween(durationMillis = if (exitFast) 140 else 360, easing = FastOutSlowInEasing),
            label = "reloadExitScale",
        )

        var elapsedSeconds by remember { mutableIntStateOf(0) }
        LaunchedEffect(exiting) {
            if (!exiting) {
                while (true) {
                    delay(1000L)
                    elapsedSeconds++
                }
            }
        }

        val seenModIds = remember { mutableStateListOf<String>() }
        LaunchedEffect(snap.modId) {
            if (snap.modId.isNotBlank() && seenModIds.none { it.equals(snap.modId, ignoreCase = true) }) {
                seenModIds.add(snap.modId)
            }
        }
        val iconIndex = rememberModIconIndex(modsDir, snap.modId)
        val orbitItems = remember(iconIndex, snap.modId, seenModIds.size, config.orbitIcons) {
            ModLoadIconLoader.buildOrbitWindow(iconIndex, snap.modId, seenModIds, config.orbitIcons)
        }

        val hasCustomArtwork = remember { LoadingArtwork.custom(activity, background = false).isFile }
        val aspectRatio = remember { LoadingArtwork.aspectRatio(activity, background = false) }
        val animatedFraction by animateFloatAsState(
            targetValue = (percent / 100f).coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "reloadProgress",
        )
        val displayPercent = (animatedFraction * 100f).roundToInt().coerceIn(0, 100)
        val counterText = if (snap.active && snap.index > 0 && snap.total > 0) "${snap.index}/${snap.total}" else ""
        val titleText = if (snap.active) snap.displayTitle() else bootDetail.ifBlank { t("Starting game") }
        val subDetailText = if (snap.active) {
            listOf(snap.stageLabel, snap.sub).filter { it.isNotBlank() }.joinToString(" · ")
                .ifBlank { if (isColdBoot) t("Loading mods…") else t("Reloading mods…") }
        } else {
            ""
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .alpha(alphaAnim.value)
                .background(if (isColdBoot) Color(0xFF080C1A) else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            if (isColdBoot) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = {
                        LoadingArtwork.view(
                            it,
                            skin,
                            motion,
                            background = true,
                            playAudio = bgVideoAudio,
                            volume = bgVideoVol,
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
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0xA6080C1A),
                                Color(0x73080C1A),
                                Color(0xA6080C1A),
                            )
                        )
                    ),
                contentAlignment = Alignment.Center,
            ) {
            // Subtle elapsed timer top-left (optional)
            if (config.showTimer) {
                val mm = elapsedSeconds / 60
                val ss = (elapsedSeconds % 60).toString().padStart(2, '0')
                Text(
                    text = "$mm:$ss",
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                )
            }

            val showOrbitStage = config.showAnimation || (config.orbitStyle != "off" && orbitItems.isNotEmpty())
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .scale(exitScale)
                    .padding(horizontal = 28.dp),
            ) {
                if (showOrbitStage) {
                    AdaptiveOrbitStage(
                        aspectRatio = aspectRatio,
                        hasCustomArtwork = hasCustomArtwork,
                        orbitActive = true,
                        orbitItems = orbitItems,
                        motion = motion,
                        liquid = liquid,
                        accentColor = config.customBarStart ?: if (liquid) Color(0xFF60D5FF) else colors.primary,
                        config = config,
                    ) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { LoadingArtwork.view(it, skin, motion, background = false, cropFill = true) },
                            onRelease = { view ->
                                if (view is android.webkit.WebView) view.destroy()
                                (view as? android.widget.ImageView)?.let { image ->
                                    LoadingArtwork.releaseSpritesheetView(image)
                                    (image.drawable as? android.graphics.drawable.AnimatedImageDrawable)?.stop()
                                }
                            },
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }
                SegmentedModProgressBlock(
                    t = ::t,
                    title = titleText,
                    counterText = counterText,
                    subDetail = subDetailText,
                    percent = displayPercent,
                    fraction = animatedFraction,
                    modLoad = if (snap.active) snap.copy(active = true) else null,
                    skin = skin,
                    showStages = config.showStages && snap.active,
                    config = config,
                )
            }

            if (!exiting && showCancel) {
                BootCancelPill(
                    t = ::t,
                    cancelling = cancelling,
                    skippable = snap.isShaderStage,
                    skin = skin,
                    onClick = {
                        if (!cancelling) {
                            cancellingLocal = true
                            onCancel()
                        }
                    },
                )
            }
            }
        }
    }
}

@Composable
private fun ColdBootRevealVeil(
    skin: String,
    motion: Boolean,
    fast: Boolean,
    nonce: Int,
    onDone: () -> Unit,
) {
    val liquid = skin == "liquid"
    val colors = MaterialTheme.colorScheme
    val alpha = remember(nonce) { Animatable(1f) }
    val scale = remember(nonce) { Animatable(1f) }

    LaunchedEffect(nonce) {
        val dur = when {
            !motion -> 100
            fast -> 140
            else -> 380
        }
        // Let the newly unhidden SDL surface settle 1 frame underneath before revealing.
        delay(24L)
        alpha.animateTo(0f, tween(durationMillis = dur, easing = FastOutSlowInEasing))
        onDone()
    }
    LaunchedEffect(nonce) {
        if (motion && !fast) {
            delay(24L)
            scale.animateTo(1.06f, tween(durationMillis = 380, easing = FastOutSlowInEasing))
        }
    }

    val baseBg = when (skin) {
        "tml" -> Color(0xFF131B37)
        "liquid" -> Color(0xFF0A0E1B)
        else -> colors.background
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .alpha(alpha.value)
            .scale(scale.value)
            .background(
                Brush.radialGradient(
                    colors = if (liquid) listOf(
                        Color(0xFF161D36),
                        baseBg,
                        Color(0xFF070A12),
                    ) else listOf(baseBg, baseBg)
                )
            ),
    )
}

@Composable
private fun BootCancelPill(
    t: (String) -> String,
    cancelling: Boolean,
    skippable: Boolean = false,
    skin: String,
    onClick: () -> Unit,
) {
    val liquid = skin == "liquid"
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (skin == "tml") 6.dp else 999.dp)
    val bg = when (skin) {
        "tml" -> Color(0xE6212B4F)
        "liquid" -> Color(0xBA181C2A)
        else -> colors.surface.copy(alpha = 0.88f)
    }
    val border = when (skin) {
        "tml" -> Color(0xFF465889)
        "liquid" -> Color.White.copy(alpha = 0.18f)
        else -> colors.outline
    }
    val textColor = if (liquid) Color(0xFFF3F5FB) else colors.onSurface

    Box(Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(horizontal = 18.dp, vertical = 14.dp)
                .clip(shape)
                .background(bg)
                .border(1.dp, border, shape)
                .clickable(enabled = !cancelling, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = t(when {
                    skippable && cancelling -> "Skipping…"
                    skippable -> "Skip"
                    cancelling -> "Canceling…"
                    else -> "Cancel"
                }),
                color = textColor.copy(alpha = if (cancelling) 0.65f else 1f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}
