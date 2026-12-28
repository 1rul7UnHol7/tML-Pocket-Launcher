package app.com.tmlpocket.feature.stores.deck

import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.com.tmlpocket.BuildConfig
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.settings.LauncherSettings
import app.com.tmlpocket.feature.stores.deck.DeckMaintenance.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

class DeckManagerActivity : ComponentActivity() {
    private val style by lazy { DeckStyle(this) }
    private val maintenance by lazy { DeckMaintenance(applicationContext) }
    private val status by lazy { label(15).apply { setTextColor(style.accent) } }
    private val usage by lazy { label(15) }
    private val controls = mutableMapOf<Task, Button>()
    private lateinit var pauseButton: Button
    private lateinit var retryButton: Button
    private var retry: Task? = null
    private var meter = DeckProgress()
    private var job: Job? = null
    private var available: SteamManifest? = null
    private var lastResult: DeckMaintenance.Result? = null
    private val online by lazy { SteamOnlineInstall.supported(applicationInfo.nativeLibraryDir) }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(LauncherSettings(base).localizedContext())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!BuildConfig.DECK_POCKET) {
            finish()
            return
        }
        val wide = resources.configuration.screenWidthDp >= 620
        val root = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setBackgroundColor(style.background)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val summary = column()
        val tools = column()
        summary.addView(button(R.string.deck_back) { finish() })
        summary.addView(label(21).apply { setText(R.string.deck_storage) })
        summary.addView(usage)
        tools.addView(label(20).apply { setText(R.string.deck_maintenance) })
        tools.addView(status)
        pauseButton = button(R.string.deck_pause) {
            meter.pause(!meter.paused)
            pauseButton.setText(if (meter.paused) R.string.deck_resume else R.string.deck_pause)
            status.setText(if (meter.paused) R.string.deck_paused else R.string.deck_pending)
        }
        tools.addView(pauseButton)
        retryButton = button(R.string.deck_retry) { retry?.let(::run) }
        tools.addView(retryButton)
        controls[Task.UPDATE] = button(R.string.deck_update) { confirm(Task.UPDATE) }.also { it.visibility = View.GONE }
        tools.addView(controls.getValue(Task.UPDATE))
        for ((task, text) in listOf(
            Task.CHECK to R.string.deck_check, Task.REPAIR to R.string.deck_repair,
            Task.ROLLBACK to R.string.deck_rollback, Task.CACHE to R.string.deck_clear, Task.BACKUP to R.string.deck_forget,
            Task.RUNTIME to R.string.deck_remove_runtime, Task.INSPECT to R.string.deck_refresh,
        )) {
            val button = button(text) { if (task == Task.CHECK || task == Task.INSPECT) run(task) else confirm(task) }
            controls[task] = button
            tools.addView(button)
        }
        if (wide) {
            for (panel in listOf(summary, tools)) {
                root.addView(scroll(panel), LinearLayout.LayoutParams(0, -1, 1f).apply {
                    if (panel === tools) marginStart = dp(16)
                })
            }
            setContentView(root)
        } else {
            root.addView(summary)
            root.addView(tools)
            setContentView(scroll(root))
        }
        window.enterDeckFullscreen()
        run(Task.INSPECT)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.enterDeckFullscreen()
    }

    private fun confirm(task: Task) {
        val message = when (task) {
            Task.CACHE -> R.string.deck_clear_note
            Task.BACKUP -> R.string.deck_forget_note
            Task.RUNTIME -> R.string.deck_runtime_note
            Task.ROLLBACK -> R.string.deck_rollback_note
            else -> R.string.deck_repair_note
        }
        val builder = AlertDialog.Builder(this)
            .setCustomTitle(style.label(18, true).apply {
                setPadding(dp(24), dp(20), dp(24), 0)
                text = if (task == Task.UPDATE) getString(R.string.deck_available, available?.version)
                    else controls.getValue(task).text
            })
            .setMessage(getString(message) + "\n\n" + getString(R.string.deck_safe))
            .setPositiveButton(android.R.string.ok) { _, _ -> run(task) }
            .setNegativeButton(android.R.string.cancel, null)
        style.showDialog(builder)
    }

    private fun run(task: Task) {
        if (job?.isActive == true) return
        retryButton.visibility = View.GONE
        retry = null
        val progress = DeckProgress()
        meter = progress
        status.setText(R.string.deck_pending)
        controls.values.forEach { it.isEnabled = false }
        pauseButton.visibility = if (task == Task.UPDATE || task == Task.REPAIR) View.VISIBLE else View.GONE
        pauseButton.setText(R.string.deck_pause)
        status.post { status.requestRectangleOnScreen(android.graphics.Rect(0, 0, status.width, status.height), true) }
        val target = available
        job = lifecycleScope.launch {
            try {
                val result = runInterruptible(Dispatchers.IO) {
                    maintenance.run(task, target) { done, total ->
                        progress.sample(done, total)?.let { sample ->
                            runOnUiThread {
                                if (meter === progress && !progress.paused && !isDestroyed) status.text = deckProgress(sample)
                            }
                        }
                    }
                }
                lastResult = result
                available = result.update
                showUsage(result)
                status.text = when {
                    available != null -> getString(R.string.deck_available, available?.version)
                    task == Task.CHECK -> getString(R.string.deck_latest)
                    task == Task.INSPECT -> getString(R.string.deck_safe)
                    else -> getString(R.string.deck_complete)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                status.text = deckFailure(error)
                if (task.network) {
                    retry = task
                    retryButton.visibility = View.VISIBLE
                }
            } finally {
                pauseButton.visibility = View.GONE
                controls.values.forEach { it.isEnabled = true }
                controls.getValue(Task.UPDATE).visibility = if (available == null) View.GONE else View.VISIBLE
                val disk = lastResult?.usage
                controls.getValue(Task.ROLLBACK).isEnabled = disk?.previous != null
                controls.getValue(Task.BACKUP).isEnabled = (disk?.backup ?: 0) > 0
                controls.getValue(Task.CACHE).isEnabled = (disk?.cache ?: 0) > 0 || task.network
                controls.getValue(Task.RUNTIME).isEnabled = (disk?.runtime ?: 0) > 0
            }
        }
    }

    private fun showUsage(result: DeckMaintenance.Result) {
        val disk = result.usage
        val missing = getString(R.string.deck_absent)
        val onlineState = when {
            !online -> R.string.deck_no_sdk
            result.onlineInstalled -> R.string.deck_ready
            else -> R.string.deck_absent
        }
        usage.text = getString(R.string.deck_usage, disk.version ?: missing, disk.client shr 20,
            disk.runtime shr 20, disk.cache shr 20, disk.previous ?: missing, disk.backup shr 20,
            disk.free shr 20, getString(onlineState))
    }

    private fun dp(n: Int) = style.dp(n)
    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = style.panel()
        setPadding(dp(20), dp(14), dp(20), dp(20))
    }

    private fun scroll(child: View) = ScrollView(this).apply { addView(child) }
    private fun label(size: Int) = style.label(size, bold = size >= 20).apply {
        setPadding(0, dp(8), 0, dp(8))
    }

    private fun button(text: Int, click: () -> Unit) = style.button(text).apply {
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
        setOnClickListener { click() }
    }
}
