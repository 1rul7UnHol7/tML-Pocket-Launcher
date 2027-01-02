package app.com.tmlpocket.feature.stores.deck

import android.content.Context
import android.content.res.ColorStateList
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import app.com.tmlpocket.R

/** The surface stays attached underneath until the compositor has presented a frame. */
internal class DeckSetupView(
    context: Context,
    private val style: DeckStyle,
    online: Boolean,
    onBack: () -> Unit,
    onAction: () -> Unit,
) : ScrollView(context) {
    private val stages = DeckStep.forBuild(online)
    private val steps = mutableListOf<Pair<TextView, TextView>>()
    private val elapsed = style.label(12).apply { setTextColor(style.muted) }
    private val title = style.label(21, true).apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }
    private val percent = style.label(22, true).apply { setTextColor(style.accent) }
    private val detail = style.label(14).apply { setTextColor(style.muted); minLines = 2 }
    private val action = style.button(R.string.deck_pause, primary = true).apply { setOnClickListener { onAction() } }
    private val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        progressTintList = ColorStateList.valueOf(style.accent)
        progressBackgroundTintList = ColorStateList.valueOf(style.selected)
        indeterminateTintList = progressTintList
        max = 1000
    }
    private var state = DeckSetupState()
    private var displayedStep: DeckStep? = null
    private var started = SystemClock.elapsedRealtime()
    private var stepStarted = started
    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val seconds = (now - started) / 1000
            elapsed.text = context.getString(R.string.deck_elapsed, "%02d:%02d".format(seconds / 60, seconds % 60))
            if (state.step == DeckStep.OPEN && now - stepStarted >= 45_000 && state.error == null) {
                detail.setText(R.string.deck_wait_long)
            }
            if (state.error == null && isAttachedToWindow && windowVisibility == VISIBLE) postDelayed(this, 1000)
        }
    }

    init {
        setBackgroundColor(style.background)
        isClickable = true
        isFillViewport = true
        val wide = resources.configuration.screenWidthDp >= 600
        val row = LinearLayout(context).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(16), dp(24), dp(16))
        }
        val wrap = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            addView(row, minOf(resources.displayMetrics.widthPixels, dp(940)), -2)
        }
        addView(wrap, FrameLayout.LayoutParams(-1, -2))
        if (wide) row.addView(sidebar(), LayoutParams(0, -2, 0.33f).apply { marginEnd = dp(16) })
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = style.panel()
            setPadding(dp(24), dp(20), dp(24), dp(20))
        }
        panel.addView(line().apply {
            addView(logo(), dp(26), dp(26))
            addView(style.label(15, true).apply { setText(R.string.deck_setup) },
                LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
            addView(elapsed)
        })
        panel.addView(line().apply {
            addView(title, LayoutParams(0, -2, 1f))
            addView(percent)
        }, spaced(26))
        panel.addView(bar, LayoutParams(-1, dp(16)).apply { topMargin = dp(8) })
        panel.addView(detail, spaced(6))
        panel.addView(line().apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(style.button(R.string.deck_back).apply { setOnClickListener { onBack() } })
            addView(action, LayoutParams(-2, -2).apply { marginStart = dp(12) })
        }, spaced(18))
        row.addView(panel, if (wide) LayoutParams(0, -2, 0.67f) else LayoutParams(-1, -2))
        render(DeckSetupState(), false)
    }

    private fun dp(value: Int) = style.dp(value)
    private fun spaced(top: Int) = LayoutParams(-1, -2).apply { topMargin = dp(top) }
    private fun line() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }

    private fun logo() = ImageView(context).apply {
        setImageResource(R.drawable.library_steam_brand)
        setColorFilter(style.accent)
    }

    private fun sidebar() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = style.panel()
        setPadding(dp(12), dp(16), dp(12), dp(16))
        for ((index, step) in stages.withIndex()) {
            val label = when (step) {
                DeckStep.RUNTIME -> R.string.deck_runtime
                DeckStep.EXTRACT -> R.string.deck_unpack
                DeckStep.ONLINE -> R.string.deck_online
                DeckStep.CLIENT -> R.string.deck_client
                DeckStep.OPEN -> R.string.deck_open
            }
            val number = style.label(13, true).apply { gravity = Gravity.CENTER }
            val caption = style.label(14, true).apply { setText(label) }
            steps.add(number to caption)
            addView(line().apply {
                minimumHeight = dp(51)
                setPadding(dp(12), dp(6), dp(10), dp(6))
                addView(number, dp(27), dp(27))
                addView(caption, LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
            })
        }
    }

    fun render(next: DeckSetupState, pause: Boolean) {
        if (next.step != state.step) stepStarted = SystemClock.elapsedRealtime()
        if (state.error != null && next.error == null) {
            started = SystemClock.elapsedRealtime()
            stepStarted = started
            removeCallbacks(tick)
            post(tick)
        }
        state = next
        val paused = pause && next.downloading
        if (displayedStep != next.step) showStep(next.step)
        title.setText(when {
            next.error != null -> R.string.deck_failed
            paused -> R.string.deck_paused
            next.step == DeckStep.ONLINE -> if (next.downloading) R.string.deck_online_download else R.string.deck_online
            next.packageCount > 0 -> R.string.deck_download
            next.downloading -> if (next.step == DeckStep.RUNTIME) R.string.deck_runtime_download else R.string.deck_client_download
            next.step == DeckStep.RUNTIME -> if (next.sample == null) R.string.deck_checking else R.string.deck_verify
            next.step == DeckStep.EXTRACT -> R.string.deck_unpacking
            next.step == DeckStep.CLIENT -> if (next.sample == null) R.string.deck_checking else R.string.deck_download
            else -> R.string.deck_start
        })
        renderProgress(next, paused)
    }

    private fun showStep(step: DeckStep) {
        displayedStep = step
        val position = stages.indexOf(step)
        steps.forEachIndexed { index, (number, caption) ->
            val current = index == position
            val past = index < position
            number.text = if (past) "✓" else (index + 1).toString()
            number.background = style.shape(if (current) style.accent else style.selected, dp(14).toFloat())
            number.setTextColor(if (current) style.background else if (past) style.accent else style.muted)
            caption.setTextColor(if (current) style.ink else style.muted)
            (caption.parent as View).background = if (current) style.shape(style.selected) else null
        }
    }

    private fun renderProgress(next: DeckSetupState, paused: Boolean) {
        val sample = next.sample
        percent.text = next.percent?.let { "$it%" }.orEmpty()
        bar.visibility = if (next.error == null) VISIBLE else INVISIBLE
        bar.isIndeterminate = next.percent == null && next.error == null
        if (next.downloading && sample != null) bar.progress = (sample.done * bar.max / sample.total).toInt()
        detail.text = when {
            next.error != null -> next.error
            next.notice != null -> next.notice
            next.packageCount > 0 -> context.getString(R.string.deck_package, next.packageIndex, next.packageCount)
            next.downloading && sample != null -> buildString {
                append(context.getString(R.string.deck_transfer, sample.done / 1048576.0, sample.total / 1048576.0))
                if (!paused && sample.bytesPerSecond > 0) {
                    appendLine()
                    append(context.getString(R.string.deck_rate, sample.bytesPerSecond / 1048576.0, sample.secondsLeft))
                }
            }
            next.step == DeckStep.EXTRACT -> context.getString(R.string.deck_extract, next.extractedMiB)
            next.step == DeckStep.OPEN -> context.getString(R.string.deck_wait_frame)
            else -> context.getString(R.string.deck_first_run)
        }
        action.visibility = if (next.downloading || next.retry) VISIBLE else GONE
        action.setText(when {
            next.retry -> R.string.deck_retry
            paused -> R.string.deck_resume
            else -> R.string.deck_pause
        })
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        removeCallbacks(tick)
        if (visibility == VISIBLE) post(tick)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }
}
