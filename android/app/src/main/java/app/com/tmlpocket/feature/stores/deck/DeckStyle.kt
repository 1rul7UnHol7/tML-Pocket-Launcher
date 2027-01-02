package app.com.tmlpocket.feature.stores.deck

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import app.com.tmlpocket.core.ui.launcherColors
import app.com.tmlpocket.core.ui.LauncherFont
import app.com.tmlpocket.feature.settings.LauncherSettings
import app.com.tmlpocket.feature.settings.launcherThemeMode
import app.com.tmlpocket.feature.settings.launcherThemeStyle
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
internal fun Window.enterDeckFullscreen() {
    if (Build.VERSION.SDK_INT >= 30) {
        setDecorFitsSystemWindows(false)
        insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
    } else {
        decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }
}

/** Match the launcher without keeping a second composition alive beside Steam. */
internal class DeckStyle(private val context: Context) {
    private val prefs = LauncherSettings(context).read()
    val motion = prefs.optBoolean("motion", true)
    private val dark = when (prefs.launcherThemeMode) {
        "system" -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        "light" -> false
        else -> true
    }
    private val palette = launcherColors(prefs.launcherThemeStyle, dark)
    private val font = prefs.optString("launcherFont", "system")
    private val radius = dp(if (prefs.launcherThemeStyle == "tml") 10 else 16).toFloat()
    val background = palette.background.toArgb()
    val accent = palette.primary.toArgb()
    val ink = palette.onSurface.toArgb()
    val muted = palette.onSurfaceVariant.toArgb()
    val selected = palette.surfaceVariant.toArgb()
    val edge = palette.outline.toArgb()

    fun dp(value: Int) = (context.resources.displayMetrics.density * value).roundToInt()

    fun shape(fill: Int, corner: Float = radius) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = corner
    }

    fun panel() = shape(palette.surface.toArgb()).apply { setStroke(dp(1), edge) }

    fun label(size: Int, bold: Boolean = false) = TextView(context).apply {
        textSize = size.toFloat()
        typeface = LauncherFont.resolveTypeface(context, font, bold)
        setTextColor(ink)
    }

    fun showDialog(builder: AlertDialog.Builder): AlertDialog {
        val dialog = builder.show()
        dialog.window?.setBackgroundDrawable(panel())
        dialog.findViewById<TextView>(android.R.id.message)?.apply {
            typeface = LauncherFont.resolveTypeface(context, font, false)
            setTextColor(ink)
        }
        for (id in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_NEGATIVE)) {
            dialog.getButton(id)?.apply {
                isAllCaps = false
                setTextColor(accent)
                typeface = LauncherFont.resolveTypeface(context, font, true)
            }
        }
        return dialog
    }

    fun button(title: Int, primary: Boolean = false) = Button(context, null, android.R.attr.borderlessButtonStyle).apply {
        isAllCaps = false
        textSize = 14f
        typeface = LauncherFont.resolveTypeface(context, font, true)
        minHeight = dp(46)
        setPadding(dp(18), dp(8), dp(18), dp(8))
        stateListAnimator = null
        setText(title)
        setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(muted, if (primary) palette.onPrimary.toArgb() else accent)))
        background = RippleDrawable(ColorStateList.valueOf((ink and 0xffffff) or 0x24000000),
            shape(if (primary) accent else selected), null)
    }
}
