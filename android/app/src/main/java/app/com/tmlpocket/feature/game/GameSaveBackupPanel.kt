package app.com.tmlpocket.feature.game

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.launcher.LauncherStrings
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.CancellationException
import kotlin.math.roundToInt
import org.json.JSONObject

internal class GameSaveBackupPanel(
    context: Context,
    private val onBack: () -> Unit,
    private val onClose: () -> Unit,
    private val request: (String, JSONObject, (Result<JSONObject>) -> Unit) -> Unit,
) : LinearLayout(context) {
    private companion object {
        val textColor = 0xfff3f7fa.toInt()
        val hintColor = 0xffc1d1da.toInt()
        val mint = 0xffa4ddcf.toInt()
        val warning = 0xffffc4bd.toInt()
        val manualSlots = listOf("manual1", "manual2")
        val autoSlots = listOf("auto1", "auto2")
    }

    private data class Entry(val id: String, val created: Long, val reason: String)
    private data class Snapshot(val available: Boolean, val autoEnabled: Boolean, val contextId: String, val entries: Map<String, Entry>)
    private data class Operation(val action: String, val params: JSONObject, val title: String, val confirmation: String)

    private val body = LinearLayout(context).apply { orientation = VERTICAL }
    private val scroll = ScrollView(context).apply { addView(body) }
    private val footer = row()
    private val status = label("", 10f, hintColor).apply {
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val refreshButton = button(s(R.string.game_backup_refresh)) { refresh() }
    private val strings = LauncherStrings(resources)
    private var state: Snapshot? = null
    private var confirmation: Operation? = null
    var choosingDocument = false
        private set
    private var busy = false
    private var feedback = ""
    private var failed = false

    init {
        orientation = VERTICAL
        isClickable = true
        setPadding(dp(9), 0, dp(9), dp(4))
        background = shape(0xff192735.toInt(), 12, 0xff8496a3.toInt())
        val header = row()
        header.addView(navButton(R.drawable.launcher_arrow, R.string.game_backup_back, ::back).apply { rotation = 180f }, LayoutParams(dp(34), MATCH_PARENT))
        header.addView(label(s(R.string.game_tools_backups), 15f), LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(navButton(R.drawable.launcher_close, R.string.close, onClose), LayoutParams(dp(36), MATCH_PARENT))
        addView(header, LayoutParams(MATCH_PARENT, dp(35)))
        addView(scroll, LayoutParams(MATCH_PARENT, 0, 1f))
        footer.setPadding(dp(2), dp(3), 0, 0)
        footer.addView(label(s(R.string.game_backup_scope), 9f, hintColor), LayoutParams(0, WRAP_CONTENT, 1f))
        footer.addView(status, LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(4) })
        footer.addView(refreshButton, gap())
        addView(footer, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    fun open() {
        visibility = VISIBLE
        confirmation = null
        scroll.scrollTo(0, 0)
        if (busy) render() else refresh()
    }

    fun hide() {
        visibility = GONE
        confirmation = null
    }

    fun back() {
        if (confirmation == null) onBack() else {
            confirmation = null
            render()
        }
    }

    private fun refresh(message: String = "", error: Boolean = false) {
        if (busy) return
        feedback = message
        failed = error
        runRequest("list", JSONObject()) { result ->
            result.mapCatching { raw ->
                val entries = mutableMapOf<String, Entry>()
                val list = raw.getJSONArray("slots")
                for (i in 0 until list.length()) {
                    val entry = list.getJSONObject(i)
                    val slot = entry.getString("slot")
                    val id = entry.getString("id")
                    require((slot in manualSlots || slot in autoSlots) && id.isNotBlank() && slot !in entries)
                    entries[slot] = Entry(id, entry.getLong("created"), entry.optString("reason"))
                }
                Snapshot(raw.getBoolean("available"), raw.getBoolean("enabled"), raw.getString("context"), entries)
            }.onSuccess { state = it }.onFailure {
                state = null
                feedback = listOf(message, errorMessage(it)).filter(String::isNotBlank).joinToString("\n")
                failed = true
            }
            render()
        }
    }

    private fun runRequest(action: String, params: JSONObject, finished: (Result<JSONObject>) -> Unit) {
        busy = true
        render()
        request(action, params) { result ->
            busy = false
            finished(result)
        }
    }

    private fun confirm(operation: Operation) {
        confirmation = operation
        render()
        scroll.scrollTo(0, 0)
    }

    private fun applyAction(action: String, params: JSONObject) {
        if (busy) return
        confirmation = null
        feedback = ""
        failed = false
        choosingDocument = action == "import" || action == "export"
        runRequest(action, params) { result ->
            choosingDocument = false
            val error = result.exceptionOrNull()
            val cancelled = error is CancellationException
            val message = when {
                cancelled -> s(R.string.game_backup_cancelled)
                error != null -> errorMessage(error)
                else -> when (action) {
                    "import" -> s(R.string.game_backup_imported)
                    "export" -> result.getOrNull()?.optString("name")?.takeIf { it.isNotBlank() }?.let {
                        context.getString(R.string.game_backup_exported_file, it)
                    } ?: s(R.string.game_backup_exported)
                    "create" -> s(R.string.game_backup_saved)
                    "restore" -> s(R.string.game_backup_restored)
                    "delete" -> s(R.string.game_backup_deleted)
                    "setAuto" -> s(if (params.getBoolean("enabled")) R.string.game_backup_auto_on else R.string.game_backup_auto_off)
                    else -> ""
                }
            }
            refresh(message, error != null && !cancelled)
        }
    }

    private fun errorMessage(error: Throwable): String {
        val message = error.localizedMessage?.takeIf { it.isNotBlank() } ?: return s(R.string.game_backup_error)
        val language = resources.configuration.locales[0].language
        val translated = strings.translate(language, message)
        if (language != "zh" && translated.any { it in '\u3400'..'\u9fff' }) return s(R.string.game_backup_error)
        return translated.trimEnd().trimEnd('.', '。')
    }

    private fun render() {
        if (visibility != VISIBLE) return
        body.removeAllViews()
        val pending = confirmation
        footer.visibility = if (pending == null) VISIBLE else GONE
        if (pending != null) {
            body.addView(label(pending.confirmation, 13f).apply { setPadding(dp(4), dp(12), dp(4), dp(12)) })
            val choices = row().apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
            choices.addView(button(s(android.R.string.cancel)) { back() })
            choices.addView(button(pending.title, if (pending.action == "delete") warning else mint) {
                applyAction(pending.action, pending.params)
            }, gap())
            body.addView(choices)
            return
        }
        val snapshot = state
        if (snapshot != null) {
            val transfer = row()
            transfer.addView(button(s(R.string.game_backup_export), mint, snapshot.available) {
                applyAction("export", JSONObject().put("context", snapshot.contextId))
            }, LayoutParams(0, WRAP_CONTENT, 1f))
            transfer.addView(button(s(R.string.game_backup_import), mint, snapshot.available) {
                confirm(Operation("import", JSONObject().put("context", snapshot.contextId),
                    s(R.string.game_backup_choose_zip), s(R.string.game_backup_confirm_import)))
            }, LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(4) })
            body.addView(transfer)
            addGroup(snapshot, manualSlots, R.string.game_backup_manual_group, true)
            addGroup(snapshot, autoSlots, R.string.game_backup_auto_group, false)
        }
        status.text = when {
            feedback.isNotBlank() -> feedback
            busy -> s(if (snapshot == null) R.string.game_backup_loading else R.string.game_backup_working)
            snapshot?.available == false -> s(R.string.game_backup_unavailable)
            else -> ""
        }
        status.visibility = if (status.text.isEmpty()) GONE else VISIBLE
        status.setTextColor(if (failed) warning else if (feedback.isNotBlank()) mint else hintColor)
        refreshButton.isEnabled = !busy
        refreshButton.alpha = if (busy) .55f else 1f
    }

    private fun addGroup(snapshot: Snapshot, slots: List<String>, title: Int, manual: Boolean) {
        val header = row().apply { setPadding(dp(2), dp(3), 0, 0) }
        header.addView(label(s(title), 12f, mint))
        if (!manual) {
            header.addView(Switch(context).apply {
                contentDescription = s(R.string.game_backup_auto_switch)
                isChecked = snapshot.autoEnabled
                isEnabled = !busy
                minimumHeight = dp(25)
                setOnCheckedChangeListener { _, checked ->
                    applyAction("setAuto", JSONObject().put("context", snapshot.contextId).put("enabled", checked))
                }
            }, gap())
        }
        body.addView(header)
        slots.forEachIndexed { index, slot -> addSlot(snapshot, slot, index + 1, manual) }
    }

    private fun addSlot(snapshot: Snapshot, slot: String, number: Int, manual: Boolean) {
        val name = context.getString(if (manual) R.string.game_backup_manual_slot else R.string.game_backup_auto_slot, number)
        val entry = snapshot.entries[slot]
        val details = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(label(name, 12f))
            addView(label(entry?.let(::description) ?: s(R.string.game_backup_empty), 10f, hintColor))
        }
        val actions = row().apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        fun action(verb: String, title: Int, question: Int?, color: Int, enabled: Boolean = true) {
            val caption = s(title)
            val view = button(caption, color, enabled) {
                val params = JSONObject().put("slot", slot).put("expectedId", entry?.id.orEmpty()).put("context", snapshot.contextId)
                if (question == null) applyAction(verb, params)
                else confirm(Operation(verb, params, caption, context.getString(question, name)))
            }
            view.contentDescription = "$name · $caption"
            actions.addView(view, gap())
        }
        if (manual) {
            if (entry == null) action("create", R.string.game_backup_create, null, mint, snapshot.available)
            else action("create", R.string.game_backup_overwrite, R.string.game_backup_confirm_overwrite, mint, snapshot.available)
        }
        if (entry != null) {
            action("restore", R.string.game_backup_restore, R.string.game_backup_confirm_restore, textColor, snapshot.available)
            action("delete", R.string.game_backup_delete, R.string.game_backup_confirm_delete, warning)
        }
        val stacked = measuredWidth < dp(345) || resources.configuration.fontScale > 1.2f
        val card = row().apply {
            orientation = if (stacked) VERTICAL else HORIZONTAL
            setPadding(dp(7), dp(3), dp(5), dp(3))
            background = shape(0xff293b4b.toInt(), 6, 0xff435a6b.toInt())
            addView(details, if (stacked) LayoutParams(MATCH_PARENT, WRAP_CONTENT) else LayoutParams(0, WRAP_CONTENT, 1f))
            if (actions.childCount > 0) addView(actions, LayoutParams(if (stacked) MATCH_PARENT else WRAP_CONTENT, WRAP_CONTENT))
        }
        body.addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(2) })
    }

    private fun description(entry: Entry): String {
        val locale = resources.configuration.locales[0]
        val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale).format(Date(entry.created))
        val reason = when (entry.reason) {
            "enter" -> R.string.game_backup_enter
            "exit" -> R.string.game_backup_exit
            "manual" -> R.string.game_backup_manual
            else -> return time
        }
        return "$time · ${s(reason)}"
    }

    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false }
    private fun label(value: String, size: Float, color: Int = textColor) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        includeFontPadding = false
    }
    private fun navButton(icon: Int, title: Int, click: () -> Unit) = ImageButton(context).apply {
        setImageResource(icon)
        contentDescription = s(title)
        setColorFilter(textColor)
        setPadding(dp(8), dp(8), dp(8), dp(8))
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        background = RippleDrawable(ColorStateList.valueOf(0x4487d8bd), shape(0x00192735, 12), null)
        setOnClickListener { click() }
    }
    private fun button(title: String, tone: Int = textColor, enabled: Boolean = true, click: () -> Unit) = Button(context).apply {
        setAllCaps(false)
        text = title
        textSize = 11f
        includeFontPadding = false
        setTextColor(tone)
        setMinWidth(0)
        minimumWidth = 0
        setMinHeight(0)
        minimumHeight = dp(27)
        setPadding(dp(7), dp(3), dp(7), dp(3))
        stateListAnimator = null
        val fill = when (tone) { mint -> 0xff29484a.toInt(); warning -> 0xff393e4a.toInt(); else -> 0xff334b5b.toInt() }
        backgroundTintList = null
        background = RippleDrawable(ColorStateList.valueOf(0x4487d8bd), shape(fill, 5, 0xff536775.toInt()), null)
        isEnabled = enabled && !busy
        alpha = if (isEnabled) 1f else .55f
        setOnClickListener { click() }
    }
    private fun shape(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }
    private fun gap() = LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(4) }
    private fun s(id: Int) = context.getString(id)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if ((w < dp(345)) != (oldw < dp(345))) post { render() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = View.resolveSize(dp(404), widthMeasureSpec)
        val height = View.resolveSize(dp(298), heightMeasureSpec)
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
    }
}
