package app.com.tmlpocket.feature.game

import android.content.Context
import android.os.Build
import android.widget.FrameLayout
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import app.com.tmlpocket.R
import app.com.tmlpocket.core.platform.AndroidBridge
import app.com.tmlpocket.core.platform.NativeCoreClr
import kotlin.math.roundToInt

/** Only the tools button and the open panel receive touches. The surrounding game stays interactive. */
internal class GameToolsOverlay(
    private val activity: GameHostActivity,
    private val strings: Context,
    font: String,
    private val motion: Boolean,
    private val alwaysShow: Boolean = false,
) : FrameLayout(activity) {
    private val preferences = activity.gameToolsPreferences
    private var horizontal = preferences.getFloat("x", 1f).coerceIn(0f, 1f).let {
        if (alwaysShow) (if (it < 0.5f) 0f else 1f) else it
    }
    private var vertical = preferences.getFloat("y", .25f).coerceIn(0f, 1f)
    private var tucked = alwaysShow
    private var dragging = false
    private var tuckedBeforeDrag = alwaysShow
    private var sharing = false
    private var expanded by mutableStateOf(false)
    private var controlsHidden by mutableStateOf(false)
    private var virtualMouse by mutableStateOf(NativeCoreClr.nativeVirtualMouseState())
    var steamAction by mutableStateOf<(() -> Unit)?>(null)
    private val panel = GameToolsView(activity, font) {
        GameToolsPanel(
            strings,
            motion,
            { closeMenu() },
            ::runAction,
            steamAction,
            controlsHidden,
            virtualMouse,
            ::updateVirtualMouse,
            alwaysShow,
            { tuckToEdge() },
        )
    }
    private val control = GameToolsView(activity, font) {
        GameToolsHandle(
            strings.getString(R.string.game_tools_button), expanded, motion,
            Modifier.pointerInput(Unit) { dragControl() },
        ) {
            if (!closeMenu()) {
                controlsHidden = NativeCoreClr.nativeTemporaryControlsHidden(toggle = false)
                if (alwaysShow && tucked) {
                    tucked = false
                    applyTuckVisual(animate = true)
                }
                virtualMouse = NativeCoreClr.nativeVirtualMouseState()
                expanded = true
                panel.visibility = VISIBLE
                if (motion) {
                    panel.alpha = 0f
                    panel.animate().alpha(1f).setDuration(140L).start()
                }
            }
        }
    }
    private val openPanel get() = panel.takeIf { expanded }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    init {
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        visibility = GONE
        control.visibility = VISIBLE
        panel.visibility = GONE
        addView(control, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(panel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        if (alwaysShow) applyTuckVisual(animate = false)
    }

    private fun updateVirtualMouse(enabled: Boolean) {
        virtualMouse = NativeCoreClr.nativeSetVirtualMouse(enabled)
    }

    private fun tuckToEdge() {
        closeMenu()
        horizontal = if (horizontal < 0.5f) 0f else 1f
        tucked = true
        preferences.edit().putFloat("x", horizontal).putFloat("y", vertical).apply()
        requestLayout()
        applyTuckVisual(animate = true)
    }

    private fun applyTuckVisual(animate: Boolean) {
        val targetX = if (alwaysShow && tucked) {
            val offset = dp(24).toFloat()
            if (horizontal < 0.5f) -offset else offset
        } else {
            0f
        }
        val targetAlpha = if (alwaysShow && tucked) 0.55f else 1f
        if (animate) {
            control.animate().translationX(targetX).alpha(targetAlpha).setDuration(180L).start()
        } else {
            control.animate().cancel()
            control.translationX = targetX
            control.alpha = targetAlpha
        }
    }

    fun toggleVisibility() {
        if (alwaysShow) return
        closeMenu()
        setToolsVisible(control.visibility != VISIBLE)
    }

    private fun setToolsVisible(showing: Boolean) {
        control.visibility = if (showing) VISIBLE else GONE
        val hint = if (showing) R.string.game_tools_hide_hint else R.string.game_tools_show_hint
        activity.showGameNotice(strings.getString(hint), 0, -1, 0, 0)
    }

    fun closeMenu(): Boolean {
        if (openPanel == null) return false
        panel.animate().cancel()
        panel.visibility = GONE
        expanded = false
        return true
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) closeMenu()
    }

    private suspend fun PointerInputScope.dragControl() {
        detectDragGestures(
            onDragStart = {
                closeMenu()
                dragging = true
                tuckedBeforeDrag = tucked
                if (alwaysShow && tucked) {
                    tucked = false
                    applyTuckVisual(animate = false)
                }
            },
            onDragEnd = {
                dragging = false
                if (alwaysShow) {
                    horizontal = if (horizontal < 0.5f) 0f else 1f
                    tucked = true
                    requestLayout()
                    applyTuckVisual(animate = true)
                }
                preferences.edit().putFloat("x", horizontal).putFloat("y", vertical).apply()
            },
            onDragCancel = {
                dragging = false
                val savedX = preferences.getFloat("x", 1f).coerceIn(0f, 1f)
                horizontal = if (alwaysShow) (if (savedX < 0.5f) 0f else 1f) else savedX
                vertical = preferences.getFloat("y", .25f)
                if (alwaysShow) {
                    tucked = tuckedBeforeDrag
                    applyTuckVisual(animate = false)
                }
                requestLayout()
            },
        ) { _, delta ->
            horizontal = (horizontal + delta.x / travelX.coerceAtLeast(1)).coerceIn(0f, 1f)
            vertical = (vertical + delta.y / travelY.coerceAtLeast(1)).coerceIn(0f, 1f)
            requestLayout()
        }
    }

    private val cutout
        get() = if (Build.VERSION.SDK_INT >= 28) rootWindowInsets?.displayCutout else null
    private val leftLimit get() = dp(6) + (cutout?.safeInsetLeft ?: 0)
    private val topLimit get() = dp(6) + (cutout?.safeInsetTop ?: 0)
    private val rightInset get() = dp(6) + (cutout?.safeInsetRight ?: 0)
    private val bottomInset get() = dp(6) + (cutout?.safeInsetBottom ?: 0)
    private val travelX get() = (width - rightInset - leftLimit - control.measuredWidth).coerceAtLeast(0)
    private val travelY get() = (height - bottomInset - topLimit - control.measuredHeight).coerceAtLeast(0)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val panel = openPanel ?: return
        val availableWidth = (measuredWidth - leftLimit - rightInset).coerceAtLeast(1)
        val availableHeight = (measuredHeight - topLimit - bottomInset).coerceAtLeast(1)
        panel.measure(
            MeasureSpec.makeMeasureSpec(availableWidth, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(availableHeight, MeasureSpec.AT_MOST),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        if (control.visibility != VISIBLE) return
        val x = leftLimit + (travelX * horizontal).roundToInt()
        val y = topLimit + (travelY * vertical).roundToInt()
        control.layout(x, y, x + control.measuredWidth, y + control.measuredHeight)
        val panel = openPanel ?: return
        val w = panel.measuredWidth
        val h = panel.measuredHeight
        val gap = dp(6)
        val rightLimit = width - rightInset
        val bottomLimit = height - bottomInset
        val roomLeft = x - leftLimit
        val roomRight = rightLimit - control.right
        val beside = maxOf(roomLeft, roomRight) >= w + gap
        val panelX = when {
            !beside -> x + (control.width - w) / 2
            roomLeft >= roomRight -> x - gap - w
            else -> control.right + gap
        }.coerceIn(leftLimit, (rightLimit - w).coerceAtLeast(leftLimit))
        val panelY = when {
            beside -> y
            bottomLimit - control.bottom >= y - topLimit -> control.bottom + gap
            else -> y - gap - h
        }.coerceIn(topLimit, (bottomLimit - h).coerceAtLeast(topLimit))
        panel.layout(panelX, panelY, panelX + w, panelY + h)
    }

    private fun runAction(action: GameTool) {
        closeMenu()
        when (action) {
            GameTool.CONTROLS -> editLayout(GameLayoutEditor.CONTROLS)
            GameTool.INVENTORY -> editLayout(GameLayoutEditor.INVENTORY)
            GameTool.HUD -> editLayout(GameLayoutEditor.HUD)
            GameTool.TITLE -> editLayout(GameLayoutEditor.TITLE)
            GameTool.HIDE_TOOLS -> setToolsVisible(false)
            GameTool.TOGGLE_CONTROLS -> controlsHidden = NativeCoreClr.nativeTemporaryControlsHidden(toggle = true)
            GameTool.KEYBOARD -> AndroidBridge.postKeyboardRequest()
            GameTool.SHARE -> shareDiagnostics()
        }
    }

    private fun editLayout(editor: GameLayoutEditor) {
        if (!NativeCoreClr.nativeRequestControlEditor(editor.code, false)) {
            activity.showNotice(
                strings.getString(
                    if (editor == GameLayoutEditor.TITLE) R.string.game_tools_edit_title_unavailable
                    else R.string.game_tools_edit_controls_unavailable
                ),
                false,
            )
        }
    }

    private fun shareDiagnostics() {
        if (sharing) return
        sharing = true
        activity.showNotice(strings.getString(R.string.game_tools_preparing), false)
        kotlin.concurrent.thread(name = "game-diagnostics") {
            val archive = runCatching { GameCrashReports.shareRun(activity.applicationContext) }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                sharing = false
                archive
                    .mapCatching {
                        activity.startActivity(
                            GameCrashReports.shareIntent(it, strings.getString(R.string.share))
                        )
                    }
                    .onFailure {
                        android.util.Log.e("tMLPocketLauncher", "Game diagnostics export failed", it)
                        activity.showNotice(strings.getString(R.string.game_tools_share_failed), true)
                    }
            }
        }
    }
}
