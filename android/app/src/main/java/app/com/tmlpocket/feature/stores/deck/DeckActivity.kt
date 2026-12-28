// Adapted from Deck Pocket (LGPL-3.0).
package app.com.tmlpocket.feature.stores.deck

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.system.Os
import android.view.Choreographer
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.settings.LauncherSettings
import com.droiddeck.launcher.wayland.WaylandCompositor as Wayland
import java.io.File

class DeckActivity : ComponentActivity(), SurfaceHolder.Callback, Choreographer.FrameCallback {
    private lateinit var display: SurfaceView
    private lateinit var container: FrameLayout
    private lateinit var setup: DeckSetupView
    private lateinit var notice: TextView
    private var state = DeckSetupState()
    private val hideNotice = Runnable { notice.visibility = View.GONE }
    private val runtime by lazy { File(noBackupFilesDir, "deck-display") }
    private var started = false
    private var attached = false
    private var session: DeckSession? = null
    private var frameReady = false
    private val meter = DeckProgress()

    override fun attachBaseContext(base: Context) = super.attachBaseContext(LauncherSettings(base).localizedContext())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!app.com.tmlpocket.BuildConfig.DECK_POCKET || savedInstanceState != null) {
            finish()
            return
        }
        if (DeckOnlineService.running()) {
            android.widget.Toast.makeText(this, R.string.deck_wait, android.widget.Toast.LENGTH_LONG).show()
            finish()
            return
        }
        session = DeckSession(baseContext, runtime, meter, ::report, ::complete, ::playOnline)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        display = object : SurfaceView(this) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                forwardKey(event) || super.dispatchKeyEvent(event)

            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (!sendTouch(event)) return super.onTouchEvent(event)
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                return true
            }

            override fun performClick(): Boolean = super.performClick()
        }
        val style = DeckStyle(this)
        setup = DeckSetupView(this, style, ::goBack, ::setupAction)
        notice = TextView(this).apply {
            textSize = 14f
            setTextColor(0xffdcdedf.toInt())
            gravity = Gravity.CENTER
            setPadding(style.dp(20), style.dp(12), style.dp(20), style.dp(12))
            background = GradientDrawable().apply {
                setColor(0xff171d25.toInt())
                cornerRadius = style.dp(3).toFloat()
            }
            elevation = style.dp(8).toFloat()
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
            setOnClickListener { hideNotice.run() }
        }
        container = FrameLayout(this).apply {
            addView(this@DeckActivity.display, FrameLayout.LayoutParams(-1, -1))
            addView(setup, FrameLayout.LayoutParams(-1, -1))
            addView(notice, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = style.dp(40)
            })
        }
        setContentView(container)
        display.isFocusableInTouchMode = true
        display.requestFocus()
        display.holder.addCallback(this)
        onBackPressedDispatcher.addCallback(this) { goBack() }
        window.enterDeckFullscreen()
    }

    private fun report(update: DeckSetupState) = runOnUiThread {
        if (isDestroyed || isFinishing) return@runOnUiThread
        if (frameReady && update.error == null) {
            update.notice?.let {
                notice.text = it
                notice.visibility = View.VISIBLE
                notice.removeCallbacks(hideNotice)
                notice.postDelayed(hideNotice, 4500)
            }
            return@runOnUiThread
        }
        if (frameReady) {
            frameReady = false
            hideNotice.run()
            container.addView(setup, FrameLayout.LayoutParams(-1, -1))
        }
        state = if (update.error != null) update.copy(step = state.step) else update
        if (!state.downloading) meter.pause(false)
        setup.render(state, meter.paused)
    }

    private fun setupAction() {
        if (state.retry && session?.canRetry == true && attached) {
            report(DeckSetupState())
            session?.start(display.width, display.height)
        } else if (state.downloading) {
            meter.pause(!meter.paused)
            setup.render(state, meter.paused)
        }
    }

    private fun complete(play: Boolean) = runOnUiThread {
        if (!isFinishing && !isDestroyed) {
            if (play && session?.launchPending == true) {
                setResult(RESULT_OK, Intent().putExtra("deckPid", android.os.Process.myPid()))
            }
            finish()
        }
    }

    private fun playOnline() = runOnUiThread {
        val current = session ?: return@runOnUiThread
        if (isFinishing || isDestroyed || !current.launchPending) return@runOnUiThread
        try {
            DeckOnlineService.retain(this, current)
            session = null
            setResult(RESULT_OK, Intent().putExtra("deckPid", android.os.Process.myPid())
                .putExtra(SteamOnlineInstall.EXTRA, true))
            finish()
        } catch (_: IllegalStateException) {
            report(DeckSetupState(DeckStep.OPEN, notice = getString(R.string.deck_online_failed)))
            current.requestExit()
        }
    }

    private fun goBack() {
        session?.requestExit()
    }

    override fun onDestroy() {
        if (::notice.isInitialized) notice.removeCallbacks(hideNotice)
        session?.close()
        if (started) Wayland.setFirstFrameListener(null)
        super.onDestroy()
        // The native compositor has process lifetime and belongs only to :deck.
        if (isFinishing && !DeckOnlineService.running()) android.os.Process.killProcess(android.os.Process.myPid())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.enterDeckFullscreen()
    }

    private fun forwardKey(event: KeyEvent): Boolean {
        if (attached && frameReady && !event.isSystem && event.scanCode > 0 &&
            event.action in setOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            Wayland.nativeSendKey(event.scanCode, if (event.action == KeyEvent.ACTION_DOWN) 1 else 0)
            return true
        }
        return false
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (width < 1 || height < 1) return
        try {
            if (!started) {
                runtime.mkdirs()
                Os.chmod(runtime.path, 448)
                assets.open("wayland/keymap.xkb").use { input ->
                    File(runtime, "keymap.xkb").outputStream().use { input.copyTo(it) }
                }
                Wayland.setFirstFrameListener {
                    Wayland.setFirstFrameListener(null)
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed && state.error == null) {
                            android.util.Log.i("DeckSession", "First compositor frame")
                            meter.pause(false)
                            frameReady = true
                            container.removeView(setup)
                        }
                    }
                }
                Wayland.nativeSetOutputSize(width, height)
                val libDir = applicationInfo.nativeLibraryDir
                Wayland.nativeSetOutputRefreshRate(display.display.refreshRate)
                Wayland.nativeSetRenderOnCommit(true)
                Wayland.nativeStartWithSurface(holder.surface, runtime.path,
                    null, null, libDir, false)
                started = true
                session?.start(width, height)
            } else {
                Wayland.nativeSetSurface(holder.surface)
            }
            if (!attached) Choreographer.getInstance().postFrameCallback(this)
            attached = true
        } catch (e: LinkageError) {
            android.util.Log.w("DeckSession", "Compositor unavailable: ${e.javaClass.simpleName}")
            report(DeckSetupState(error = getString(R.string.deck_error)))
        } catch (e: Exception) {
            report(DeckSetupState(error = deckFailure(e)))
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        attached = false
        Choreographer.getInstance().removeFrameCallback(this)
        if (started) Wayland.nativeSetSurface(null)
    }

    override fun doFrame(nanos: Long) {
        if (!attached) return
        Wayland.nativeVsync(nanos)
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun sendTouch(event: MotionEvent): Boolean {
        if (!attached || !frameReady) return false
        fun send(action: Int, index: Int) {
            // The compositor accepts a normalized 1920x1080 input space at every output size.
            val x = (event.getX(index) * 1920 / display.width).toInt().coerceIn(0, 1919)
            val y = (event.getY(index) * 1080 / display.height).toInt().coerceIn(0, 1079)
            if (event.isFromSource(InputDevice.SOURCE_MOUSE)) {
                if (index == 0) Wayland.nativeSendPointer(action, x, y)
                return
            }
            Wayland.nativeSendTouch(action, event.getPointerId(index), x, y)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> send(0, event.actionIndex)
            MotionEvent.ACTION_MOVE -> for (index in 0 until event.pointerCount) send(1, index)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> send(2, event.actionIndex)
            MotionEvent.ACTION_CANCEL -> if (event.isFromSource(InputDevice.SOURCE_MOUSE)) send(2, 0)
                else Wayland.nativeSendTouch(3, -1, 0, 0)
            else -> return false
        }
        return true
    }
}
