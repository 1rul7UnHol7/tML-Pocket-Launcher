// Adapted from Deck Pocket (LGPL-3.0).
package app.com.tmlpocket.feature.stores.deck

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Build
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
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.settings.LauncherSettings
import com.droiddeck.launcher.wayland.WaylandCompositor as Wayland
import java.io.File

class DeckActivity : ComponentActivity(), SurfaceHolder.Callback, Choreographer.FrameCallback {
    companion object {
        internal const val REOPEN_AFTER_EXIT = RESULT_FIRST_USER
        private const val SHOW_SESSION = "app.com.tmlpocket.SHOW_STEAM_SESSION"

        internal fun fromGame(context: Context) = Intent(context, DeckActivity::class.java)
            .setAction(SHOW_SESSION).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    private val fromGame get() = intent.action == SHOW_SESSION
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
    private var motion = false
    private val meter = DeckProgress()

    override fun attachBaseContext(base: Context) = super.attachBaseContext(LauncherSettings(base).localizedContext())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!app.com.tmlpocket.BuildConfig.DECK_POCKET || savedInstanceState != null) {
            finish()
            return
        }
        if (fromGame && !DeckOnlineService.canDisplay()) {
            Toast.makeText(this, R.string.deck_online_failed, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        if (!fromGame && DeckOnlineService.running()) {
            session = DeckOnlineService.reclaim { it.resumeLibrary(::report, ::complete, ::playOnline) }
            if (session == null) {
                setResult(REOPEN_AFTER_EXIT, Intent().putExtra("deckPid", android.os.Process.myPid()))
                finish()
                return
            }
            stopService(Intent(this, DeckOnlineService::class.java))
            started = true
            frameReady = true
            state = DeckSetupState(DeckStep.OPEN)
        }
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
        container = FrameLayout(this)
        container.addView(display, FrameLayout.LayoutParams(-1, -1))
        if (fromGame) {
            // The service owns the live client and compositor. This activity only lends a surface.
            started = true
            frameReady = true
            val back = style.button(R.string.deck_return_game, primary = true).apply {
                setOnClickListener { finish() }
                textSize = 12f
                minHeight = style.dp(36)
                setPadding(style.dp(14), 0, style.dp(14), 0)
            }
            container.addView(back, FrameLayout.LayoutParams(-2, style.dp(38), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                .apply { topMargin = style.dp(4) })
        } else {
            addSetup(style)
        }
        setContentView(container)
        display.isFocusableInTouchMode = true
        display.requestFocus()
        display.holder.addCallback(this)
        onBackPressedDispatcher.addCallback(this) { goBack() }
        window.enterDeckFullscreen()
    }

    private fun addSetup(style: DeckStyle) {
        val online = SteamOnlineInstall.supported(applicationInfo.nativeLibraryDir)
        if (session == null) session = DeckSession(baseContext, runtime, meter, online, ::report, ::complete, ::playOnline)
        motion = style.motion
        setup = DeckSetupView(this, style, online, ::goBack, ::setupAction)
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
        if (!frameReady) container.addView(setup, FrameLayout.LayoutParams(-1, -1))
        container.addView(notice, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = style.dp(40)
        })
    }

    private fun report(update: DeckSetupState) = runOnUiThread {
        if (isDestroyed || isFinishing) return@runOnUiThread
        if (fromGame) {
            update.error?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
            finish()
            return@runOnUiThread
        }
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
                finishForGame(online = false)
            } else finish()
        }
    }

    private fun playOnline() = runOnUiThread {
        val current = session ?: return@runOnUiThread
        if (isFinishing || isDestroyed || !current.launchPending) return@runOnUiThread
        try {
            DeckOnlineService.retain(this, current)
            session = null
            finishForGame(online = true)
        } catch (_: IllegalStateException) {
            report(DeckSetupState(DeckStep.OPEN, notice = getString(R.string.deck_online_failed)))
            current.requestExit()
        }
    }

    @Suppress("DEPRECATION")
    private fun finishForGame(online: Boolean) {
        val exit = if (motion) R.anim.steam_exit else 0
        setResult(RESULT_OK, Intent().putExtra("deckPid", android.os.Process.myPid())
            .putExtra(SteamOnlineInstall.EXTRA, online))
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, exit)
        finish()
        if (Build.VERSION.SDK_INT < 34) overridePendingTransition(0, exit)
    }

    private fun goBack() {
        if (fromGame) finish() else session?.requestExit()
    }

    override fun onDestroy() {
        if (::notice.isInitialized) notice.removeCallbacks(hideNotice)
        session?.close()
        if (started && !fromGame) Wayland.setFirstFrameListener(null)
        super.onDestroy()
        // The native compositor has process lifetime and belongs only to :deck.
        if (!fromGame && isFinishing && !DeckOnlineService.running()) android.os.Process.killProcess(android.os.Process.myPid())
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
        if (width < 1 || height < 1 || isFinishing) return
        if (fromGame && !DeckOnlineService.canDisplay()) {
            finish()
            return
        }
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
        if (!attached) return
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
