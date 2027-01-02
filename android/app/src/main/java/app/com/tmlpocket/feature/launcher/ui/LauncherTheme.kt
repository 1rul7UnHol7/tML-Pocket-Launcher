package app.com.tmlpocket.feature.launcher.ui

import app.com.tmlpocket.core.ui.launcherColors
import app.com.tmlpocket.core.ui.launcherTypography
import app.com.tmlpocket.core.ui.TmlShape
import app.com.tmlpocket.core.ui.LauncherFont
import app.com.tmlpocket.feature.settings.launcherThemeMode
import app.com.tmlpocket.feature.settings.launcherThemeStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LauncherTheme(preferences: JSONObject, fontVersion: Int = 0, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = when (preferences.launcherThemeMode) { "system" -> isSystemInDarkTheme(); "light" -> false; else -> true }
    val skin = preferences.launcherThemeStyle
    val colors = launcherColors(skin, dark)
    val fontStyle = preferences.optString("launcherFont", "system")
    val fontFamily = remember(fontStyle, fontVersion) { LauncherFont.resolve(context, fontStyle) }
    val shape = when (skin) {
        "tml" -> TmlShape
        "aero" -> RoundedCornerShape(6.dp)
        "abyss" -> RoundedCornerShape(12.dp)
        else -> RoundedCornerShape(16.dp)
    }
    // Use a transparent zero-alpha RippleConfiguration instead of null when disabling ripples in
    // Liquid Glass: toggling LocalRippleConfiguration between non-null and null triggers Compose
    // Material3's DelegatingThemeAwareRippleNode.removeRipple() undelegate crash on repeated swaps.
    val ripple = if (skin == "liquid") {
        RippleConfiguration(color = Color.Transparent, rippleAlpha = RippleAlpha(0f, 0f, 0f, 0f))
    } else {
        LocalRippleConfiguration.current
    }
    CompositionLocalProvider(
        LocalMinimumInteractiveComponentSize provides 0.dp,
        LocalLauncherMotion provides preferences.optBoolean("motion", true),
        LocalLauncherSkin provides skin,
        LocalRippleConfiguration provides ripple,
    ) {
        MaterialTheme(colors, Shapes(
            small = if (skin == "liquid") glassSquircleCornerShape(16.dp) else shape,
            medium = if (skin == "liquid") glassSquircleCornerShape(DefaultSquircleRadius) else shape,
            large = if (skin == "liquid") glassSquircleCornerShape(16.dp) else shape,
            extraLarge = if (skin == "liquid") glassSquircleCornerShape(16.dp) else shape,
        ), launcherTypography(fontFamily)) {
            CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
                LauncherGlassHost(preferences) { LauncherPopupHost(preferences) { content() } }
            }
        }
    }
}
