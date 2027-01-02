package dev.tmod.studio

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

internal enum class LineEdit(val title: String) {
    COMMENT("Toggle comment"), DUPLICATE("Duplicate line below"), UP("Move line up"), DOWN("Move line down"),
    INDENT("Increase indent"), OUTDENT("Decrease indent")
}

internal fun Tab.editLines(action: LineEdit) {
    val text = value.text
    val sel = value.selection
    val start = text.lastIndexOf('\n', sel.min - 1) + 1
    val last = if (!sel.collapsed && text[sel.max - 1] == '\n') sel.max - 1 else sel.max
    val end = text.indexOf('\n', last).let { if (it < 0) text.length else it }
    val block = text.substring(start, end)
    val lines = block.split('\n')
    fun replace(first: Int, limit: Int, content: String, selection: TextRange) {
        edit(TextFieldValue(text.replaceRange(first, limit, content), selection))
    }
    fun shifted(delta: Int, newLength: Int) = TextRange((sel.start + delta).coerceIn(0,newLength), (sel.end + delta).coerceIn(0,newLength))
    when (action) {
        LineEdit.DUPLICATE -> replace(end, end, "\n$block", shifted(block.length + 1, text.length + block.length + 1))
        LineEdit.UP -> {
            if (start == 0) return
            val prev = text.lastIndexOf('\n', start - 2) + 1
            replace(prev, end, block + "\n" + text.substring(prev, start - 1), shifted(prev - start, text.length))
        }
        LineEdit.DOWN -> {
            if (end == text.length) return
            val next = text.indexOf('\n', end + 1).let { if (it < 0) text.length else it }
            replace(start, next, text.substring(end + 1, next) + "\n" + block, shifted(next - end, text.length))
        }
        else -> {
            val uncomment = lines.filter { it.isNotBlank() }.all { it.trimStart().startsWith("//") }
            val updated = lines.joinToString("\n") { line ->
                val spaces = line.takeWhile { it == ' ' || it == '\t' }
                when (action) {
                    LineEdit.INDENT -> "    $line"
                    LineEdit.OUTDENT -> line.drop(if (line.startsWith('\t')) 1 else line.take(4).takeWhile { it == ' ' }.length)
                    else -> when {
                        line.isBlank() -> line
                        uncomment -> spaces + line.drop(spaces.length + 2).removePrefix(" ")
                        else -> spaces + "// " + line.drop(spaces.length)
                    }
                }
            }
            val range = if (sel.collapsed) TextRange((sel.start + updated.length - block.length).coerceIn(start, start + updated.length))
                else TextRange(start, start + updated.length)
            replace(start, end, updated, range)
        }
    }
}

internal fun Tab.symbol(key: String) {
    val selection = value.selection
    val closing = mapOf("(" to ")", "[" to "]", "{" to "}", "\"" to "\"")[key]
    if (selection.collapsed && key in listOf(")", "]", "}", "\"") && value.text.startsWith(key, selection.end)) {
        edit(value.copy(selection = TextRange(selection.end + 1), composition = null))
    } else if (closing != null) {
        val from = selection.min
        val to = selection.max
        val inner = value.text.substring(from, to)
        edit(TextFieldValue(value.text.replaceRange(from, to, key + inner + closing), TextRange(from + 1, to + 1)))
    } else insert(key)
}

internal fun Tab.moveCursor(right: Boolean) {
    val selection = value.selection
    val at = if (right) selection.max else selection.min
    val dest = when {
        !selection.collapsed -> at
        right && at < value.text.length -> Character.offsetByCodePoints(value.text, at, 1)
        !right && at > 0 -> Character.offsetByCodePoints(value.text, at, -1)
        else -> at
    }
    edit(value.copy(selection = TextRange(dest), composition = null))
}

internal fun Tab.gotoLine(line: Int): Boolean {
    if (line < 1) return false
    var offset = 0
    repeat(line - 1) {
        offset = value.text.indexOf('\n', offset) + 1
        if (offset == 0) return false
    }
    edit(value.copy(selection = TextRange(offset), composition = null))
    return true
}
