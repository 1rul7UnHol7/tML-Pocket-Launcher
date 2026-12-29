package app.com.tmlpocket.feature.game

import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.settings.LauncherSettings
import app.com.tmlpocket.feature.launcher.ui.LauncherTheme

/** Modal UI is attached on demand. SDL retains its own surface, focus and rendering loop. */
internal class GameOverlay(
    private val activity: GameHostActivity,
    private val version: String,
    initialHistory: List<String>,
) : AbstractComposeView(activity) {
    private val preferences = LauncherSettings(activity)
    private val strings = preferences.localizedContext()
    private val appearance = preferences.read()
    private val history = mutableStateListOf<String>()
    private var failureMessage by mutableStateOf<String?>(null)
    private var logsVisible by mutableStateOf(false)
    private var returnAction: (() -> Unit)? = null
    private var disposed = false
    private var keyboardInset by mutableIntStateOf(0)

    private class Prompt(
        val title: String,
        val message: String,
        val choices: List<String>,
        val enter: Int,
        val escape: Int,
        val password: Boolean? = null,
        val colors: List<Color>? = null,
        val complete: (Int, String?) -> Unit,
    ) {
        var input by mutableStateOf(TextFieldValue())
    }

    private val prompts = mutableStateListOf<Prompt>()
    private val current
        get() = prompts.firstOrNull()

    val showingTextPrompt
        get() = current?.password != null

    val interactive
        get() = failureMessage != null || current != null

    init {
        initialHistory.forEach(::recordDetail)
        visibility = GONE
    }

    fun updateKeyboardInset(bottom: Int) {
        keyboardInset = bottom
    }

    fun recordDetail(detail: String) {
        if (history.lastOrNull() != detail) {
            history.add(detail.take(8000))
            if (history.size > 30) history.removeAt(0)
        }
    }

    fun failed(message: String, returned: () -> Unit) {
        failureMessage = message.take(1000)
        history.add(message.take(16000))
        returnAction = returned
        syncVisibility()
    }

    fun askForText(title: String, password: Boolean, result: (String?) -> Unit) {
        val choices =
            listOf(
                strings.getString(android.R.string.cancel),
                strings.getString(android.R.string.ok),
            )
        enqueue(
            Prompt(title, "", choices, enter = 1, escape = 0, password = password) { index, text ->
                result(if (index == 1) text.orEmpty() else null)
            }
        )
    }

    fun choose(
        title: String,
        message: String,
        choices: Array<String>,
        flags: IntArray,
        colors: IntArray?,
        result: (Int) -> Unit,
    ) {
        enqueue(
            Prompt(
                title,
                message,
                choices.toList(),
                flags.indexOfLast { it and 1 != 0 },
                flags.indexOfLast { it and 2 != 0 },
                colors = colors?.takeIf { it.size == 5 }?.map { Color(it or (0xff shl 24)) },
            ) { index, _ ->
                result(index)
            }
        )
    }

    private fun enqueue(prompt: Prompt) {
        if (disposed || activity.isFinishing || activity.isDestroyed) {
            prompt.complete(-1, null)
            return
        }
        prompts.add(prompt)
        syncVisibility()
    }

    private fun finishPrompt(prompt: Prompt, index: Int) {
        if (prompt !== current || index !in prompt.choices.indices) return
        if (prompt.password != null) {
            activity
                .getSystemService(InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(windowToken, 0)
        }
        prompts.removeAt(0)
        syncVisibility()
        prompt.complete(index, prompt.input.text)
        if (!interactive && !disposed) post { activity.releaseOverlayIfIdle() }
    }

    fun handleBack(): Boolean {
        current?.let {
            finishPrompt(it, it.escape)
            return true
        }
        if (logsVisible) {
            logsVisible = false
            return true
        }
        if (failureMessage == null) return false
        returnToLauncher()
        return true
    }

    private fun returnToLauncher() {
        val action = returnAction
        returnAction = null
        action?.invoke()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) handleBack()
            return true
        }
        val prompt = current
        if (
            prompt != null &&
                prompt.password == null &&
                prompt.enter >= 0 &&
                event.keyCode in listOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
        ) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled)
                finishPrompt(prompt, prompt.enter)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun syncVisibility() {
        val active = interactive
        val restore = !active && hasFocus()
        activity.updateGameWindowVisibility()
        visibility = if (active) VISIBLE else GONE
        if (active && !hasFocus()) requestFocus()
        if (restore) activity.restoreGameFocus()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!interactive) return false
        super.dispatchTouchEvent(event)
        return true
    }

    @Composable
    override fun Content() {
        LauncherTheme(appearance) {
            val prompt = current
            if (prompt != null) key(prompt) { PromptPanel(prompt) }
            else failureMessage?.let { FailurePanel(it) }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun PromptPanel(prompt: Prompt) {
        val palette = MaterialTheme.colorScheme
        val colors = prompt.colors
        val textColor = colors?.get(1) ?: palette.onSurface
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .52f))) {
            Box(
                Modifier.matchParentSize().clickable(interactionSource = null, indication = null) {
                    if (prompt.password != null) finishPrompt(prompt, prompt.escape)
                }
            )
            // Some SDL windows resize for the IME and others report only an inset.
            val imeHeight = with(LocalDensity.current) { keyboardInset.toDp() }
            val windowHeight = with(LocalDensity.current) { rootView.height.toDp() }
            val bottom = (imeHeight - (windowHeight - maxHeight)).coerceIn(0.dp, maxHeight)
            Box(
                Modifier.fillMaxSize()
                    .padding(bottom = if (prompt.password != null) bottom else 0.dp)
                    .displayCutoutPadding()
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = colors?.get(0) ?: palette.surface,
                    contentColor = textColor,
                ) {
                    Column(
                        Modifier.verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(prompt.title, style = MaterialTheme.typography.titleLarge)
                        if (prompt.message.isNotEmpty()) Text(prompt.message)
                        val requester = remember { FocusRequester() }
                        val keyboard = LocalSoftwareKeyboardController.current
                        if (prompt.password != null) {
                            OutlinedTextField(
                                prompt.input,
                                { prompt.input = it },
                                modifier =
                                    Modifier.fillMaxWidth().focusRequester(requester).semantics {
                                        contentDescription = prompt.title
                                    },
                                singleLine = true,
                                visualTransformation =
                                    if (prompt.password) PasswordVisualTransformation()
                                    else VisualTransformation.None,
                                keyboardOptions =
                                    KeyboardOptions(
                                        keyboardType =
                                            if (prompt.password) KeyboardType.Password
                                            else KeyboardType.Text,
                                        imeAction = ImeAction.Done,
                                    ),
                                keyboardActions =
                                    KeyboardActions(onDone = { finishPrompt(prompt, prompt.enter) }),
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            prompt.choices.forEachIndexed { index, label ->
                                val initial =
                                    prompt.password == null &&
                                        index == prompt.enter.coerceAtLeast(0)
                                var focused by remember { mutableStateOf(false) }
                                val modifier =
                                    if (initial) Modifier.focusRequester(requester) else Modifier
                                val fill =
                                    if (focused && colors != null) colors[4] else colors?.get(3)
                                Button(
                                    onClick = { finishPrompt(prompt, index) },
                                    modifier = modifier.onFocusChanged { focused = it.isFocused },
                                    colors =
                                        ButtonDefaults.buttonColors(
                                            containerColor =
                                                fill
                                                    ?: if (index == prompt.enter) palette.primary
                                                    else palette.surfaceVariant,
                                            contentColor =
                                                colors?.get(1)
                                                    ?: if (index == prompt.enter) palette.onPrimary
                                                    else palette.onSurfaceVariant,
                                        ),
                                    border = colors?.let { BorderStroke(1.dp, it[2]) },
                                ) {
                                    Text(label)
                                }
                            }
                        }
                        LaunchedEffect(prompt) {
                            requester.requestFocus()
                            if (prompt.password != null) keyboard?.show()
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun FailurePanel(detail: String) {
        val surface =
            Brush.linearGradient(listOf(Color(0xff131c23), Color(0xff0c1419), Color(0xff121c1b)))
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .background(surface)
                .displayCutoutPadding()
                .padding(horizontal = 22.dp, vertical = 8.dp)
        ) {
            val availableHeight = maxHeight
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("tModLoader", color = Color(0xffaab5be), fontSize = 12.sp)
                    Text(
                        "Mobile",
                        Modifier.weight(1f).padding(start = 5.dp),
                        color = Color(0xff64757c),
                        fontSize = 10.sp,
                    )
                    Text(
                        version,
                        Modifier.border(1.dp, Color(0x20c8dfd0), RoundedCornerShape(20.dp))
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                        color = Color(0xff8fa09e),
                        fontSize = 10.sp,
                    )
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        strings.getString(R.string.launch_failed),
                        Modifier.padding(top = 6.dp),
                        color = Color(0xffe6ecdf),
                        fontSize = 20.sp,
                    )
                }
                Text(
                    detail,
                    Modifier.widthIn(max = 620.dp)
                        .heightIn(max = availableHeight * .22f)
                        .verticalScroll(rememberScrollState()),
                    color = Color(0xffb9c6c0),
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    textAlign = TextAlign.Center,
                )
                Text(
                    strings.getString(R.string.launch_check_logs),
                    color = Color(0xff829999),
                    fontSize = 11.sp,
                )
                Button(
                    onClick = ::returnToLauncher,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = Color(0xffb9d7a4),
                            contentColor = Color(0xff213627),
                        ),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                ) {
                    Text(strings.getString(R.string.launch_return))
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        strings.getString(R.string.launch_local),
                        Modifier.weight(1f),
                        color = Color(0xff829999),
                        fontSize = 11.sp,
                    )
                    TextButton(onClick = { logsVisible = true }) {
                        Text(
                            strings.getString(R.string.launch_view_logs),
                            color = Color(0xff91a6a5),
                            fontSize = 11.sp,
                        )
                    }
                }
            }
            if (logsVisible)
                Surface(
                    Modifier.align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .heightIn(max = availableHeight * .75f),
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xff162225),
                    border = BorderStroke(1.dp, Color(0x40bcd9c3)),
                ) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                strings.getString(R.string.launch_logs),
                                Modifier.weight(1f),
                                fontSize = 13.sp,
                                color = Color.White,
                            )
                            TextButton(onClick = { logsVisible = false }) {
                                Text(
                                    strings.getString(R.string.launch_close_logs),
                                    color = Color(0xff91a6a5),
                                    fontSize = 12.sp,
                                )
                            }
                        }
                        SelectionContainer(
                            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        ) {
                            Text(
                                history.joinToString("\n\n"),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 19.sp,
                                color = Color(0xffa9bdb4),
                            )
                        }
                    }
                }
        }
    }

    fun release() {
        if (disposed) return
        disposed = true
        val pending = prompts.toList()
        prompts.clear()
        pending.forEach { it.complete(-1, null) }
        (parent as? ViewGroup)?.removeView(this)
        disposeComposition()
    }
}
