package dev.tmod.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun Modifier.pinchFont(tab: Tab, font: () -> Int, preview: (Int) -> Unit, finish: () -> Unit) =
    pointerInput(tab) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // Observe single-finger input without claiming the editor's scrolling or text selection.
            var event = awaitPointerEvent(PointerEventPass.Initial)
            while (event.changes.count { it.pressed } == 1)
                event = awaitPointerEvent(PointerEventPass.Initial)
            val pair = event.changes.filter { it.pressed }
            if (pair.size != 2) return@awaitEachGesture
            val first = pair[0].id
            val second = pair[1].id
            val initialSpan = (pair[0].position - pair[1].position).getDistance().coerceAtLeast(1f)
            val initialSize = font()
            var scaled = false
            // Consume both pointers including their lift, so a pinch cannot become a tap.
            do {
                val a = event.changes.find { it.id == first && it.pressed }
                val b = event.changes.find { it.id == second && it.pressed }
                if (a != null && b != null) {
                    val span = (a.position - b.position).getDistance()
                    if (abs(span - initialSpan) > viewConfiguration.touchSlop) scaled = true
                    if (scaled) preview((initialSize * span / initialSpan).roundToInt().coerceIn(10, 24))
                }
                event.changes.forEach { it.consume() }
                if (event.changes.none { it.pressed }) break
                event = awaitPointerEvent(PointerEventPass.Initial)
            } while (true)
            if (scaled) finish()
        }
    }

internal val alternateSymbols = mapOf("{" to "}", "(" to ")", "[" to "]", ";" to ":", "." to ",",
    "=" to "=>", "<" to "<=", ">" to ">=", "\"" to "'")

@Composable
internal fun SymbolKey(label: String, enabled: Boolean, press: () -> Unit, alternate: (String) -> Unit) {
    val labelText = LocalStudioText.current
    val other = alternateSymbols[label]
    val onAlternate by rememberUpdatedState(alternate)
    var armed by remember { mutableStateOf(false) }
    val flick = if (other == null || !enabled) Modifier else Modifier
        .semantics { customActions = listOf(CustomAccessibilityAction(labelText("Enter {symbol}").replace("{symbol}", other)) { onAlternate(other); true }) }
        .pointerInput(other) {
            try {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var claimed = false
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        val delta = change.position - down.position
                        if (!claimed && abs(delta.x) > viewConfiguration.touchSlop && abs(delta.x) >= abs(delta.y)) break
                        if (!claimed && -delta.y > maxOf(12.dp.toPx(), viewConfiguration.touchSlop) && -delta.y > abs(delta.x)) claimed = true
                        if (claimed) {
                            armed = -delta.y > 8.dp.toPx()
                            change.consume()
                        }
                        if (!change.pressed) {
                            if (armed) onAlternate(other)
                            break
                        }
                    } while (true)
                    armed = false
                }
            } finally { armed = false }
        }
    Box(Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp)
        .background(if (armed || label == "Complete") MaterialTheme.colorScheme.secondaryContainer else panel, MaterialTheme.shapes.extraSmall)
        .then(flick).clickable(enabled = enabled, onClick = press), contentAlignment = Alignment.Center) {
        Text(if (armed) other.orEmpty() else labelText(label), fontSize = 14.sp, color = if (armed || label == "Complete") accent else ink)
        if (other != null && !armed) Text(other, Modifier.align(Alignment.TopEnd).padding(end = 3.dp), fontSize = 9.sp, color = muted)
    }
}


@Composable
internal fun CursorPad(tab: Tab, enabled: Boolean, layout: TextLayoutResult?) {
    val labelText = LocalStudioText.current
    var help by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    val currentLayout by rememberUpdatedState(layout)
    val drag = if (!enabled) Modifier else Modifier.pointerInput(tab) {
        var point = Offset.Zero
        try {
            detectDragGestures(
                onDragStart = {
                    val textLayout = currentLayout
                    dragging = textLayout != null && textLayout.layoutInput.text.text == tab.value.text
                    if (dragging) point = textLayout!!.getCursorRect(tab.value.selection.end).center
                },
                onDragEnd = { dragging = false }, onDragCancel = { dragging = false }
            ) { change, delta ->
                val textLayout = currentLayout
                if (dragging && textLayout != null && textLayout.layoutInput.text.text == tab.value.text) {
                    change.consume()
                    point += delta
                    val offset = textLayout.getOffsetForPosition(point)
                    if (tab.value.selection != TextRange(offset))
                        tab.edit(tab.value.copy(selection = TextRange(offset), composition = null))
                }
            }
        } finally { dragging = false }
    }
    Box(Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp).then(drag)
        .clickable(enabled = enabled, onClickLabel = labelText("View editing gestures")) { help = true }, contentAlignment = Alignment.Center) {
        Text(labelText("Cursor"), fontSize = 12.sp, color = if (dragging) typeColor else accent)
    }
    if (help) AlertDialog(onDismissRequest = { help = false }, title = { Text(labelText("Editing gestures")) }, text = {
        Text(labelText("Drag the cursor key in any direction to move between characters and lines.\n\nSwipe up on a symbol key and release to enter its alternate symbol.\n\nPinch in the editor to change the font size."))
    }, confirmButton = { TextButton(onClick = { help = false }) { Text(labelText("Got it")) } })
}
