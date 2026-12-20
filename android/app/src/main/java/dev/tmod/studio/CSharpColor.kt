package dev.tmod.studio

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import java.util.regex.Pattern

internal val keywords = "abstract as async await base bool break byte case catch char class const continue decimal default delegate do double else enum event explicit extern false finally float for foreach get global if implicit in init int interface internal is long namespace new null object operator out override params partial private protected public readonly record ref required return sealed set short static string struct switch this throw true try typeof uint ulong unchecked unsafe using var virtual void while with yield".split(' ').toSet()

// Possessive repetitions keep long quoted strings off the regex engine's recursion stack.
private val tokens = Pattern.compile("""\n|//[^\n]*|/\*[\s\S]*?(?:\*/|$)|"(?:\\.|[^"\\\n])*+"?|'(?:\\.|[^'\\\n])*+'?|\b\d[\d._a-zA-Z]*|\b[A-Za-z_]\w*""")

private typealias Highlight = AnnotatedString.Range<SpanStyle>

internal class CSharpColor(
    private val types: Set<String>,
    keyword: Color,
    type: Color,
    comment: Color,
    dark: Boolean,
) : VisualTransformation {
    private val keywordStyle = SpanStyle(color = keyword)
    private val typeStyle = SpanStyle(color = type)
    private val commentStyle = SpanStyle(color = comment)
    private val literalStyle = SpanStyle(color = if (dark) Color(0xffdda887) else Color(0xff914823))
    private val numberStyle = SpanStyle(color = if (dark) Color(0xffbec79a) else Color(0xff546527))
    private val nameStyle = SpanStyle(color = if (dark) Color(0xffd5c396) else Color(0xff795a16))

    private var previous: AnnotatedString? = null
    private var highlighted: TransformedText? = null
    private var spans: List<Highlight> = emptyList()

    override fun filter(text: AnnotatedString): TransformedText {
        if (text.length > 140_000) return TransformedText(text, OffsetMapping.Identity)
        if (text == previous) highlighted?.let { return it }

        val source = text.text
        val old = previous?.text.orEmpty()
        val updated = if (source == old) spans else highlight(old, source)
        val result = if (text == AnnotatedString(source)) {
            AnnotatedString(source, updated)
        } else buildAnnotatedString {
            // Preserve input annotations without treating them as C# tokens on the next edit.
            append(text)
            for (span in updated) addStyle(span.item, span.start, span.end)
        }
        previous = text
        spans = updated
        return TransformedText(result, OffsetMapping.Identity).also { highlighted = it }
    }

    private fun highlight(old: String, source: String): List<Highlight> {
        val delta = source.length - old.length
        var prefix = 0
        while (prefix < minOf(old.length, source.length) && source[prefix] == old[prefix]) prefix++
        var suffix = source.length
        while (suffix > prefix && suffix - delta > prefix && source[suffix - 1] == old[suffix - delta - 1]) suffix--

        // Restart at a line boundary, or at the opener of a block comment that spans it.
        // At EOF an unterminated block can end just before the final newline (the $ anchor).
        val line = source.lastIndexOf('\n', minOf(prefix, old.lastIndex) - 1) + 1
        val result = ArrayList<Highlight>(spans.size)
        var index = 0
        while (index < spans.size && spans[index].end < line) result.add(spans[index++])
        val start = minOf(line, spans.getOrNull(index)?.start ?: line)
        val matcher = tokens.matcher(source).region(start, source.length)
        while (matcher.find()) {
            val from = matcher.start()
            val end = matcher.end()
            val first = source[from]
            if (from >= suffix) {
                // Rejoin at a matching token or a newline outside a block comment in both
                // versions. The newline also bounds work on lines without colored tokens.
                while (index < spans.size && spans[index].end + delta <= from) index++
                val prior = spans.getOrNull(index)
                val aligned = if (first == '\n') prior == null || prior.start + delta > from
                    else prior != null && prior.start + delta == from && prior.end + delta == end
                if (aligned) {
                    while (index < spans.size) {
                        val span = spans[index++]
                        result.add(if (delta == 0) span else Highlight(span.item, span.start + delta, span.end + delta))
                    }
                    break
                }
            }
            val style = when {
                first == '\n' -> continue
                first == '/' -> commentStyle
                first == '"' || first == '\'' -> literalStyle
                first.isDigit() -> numberStyle
                else -> {
                    val word = matcher.group()
                    when {
                        word in keywords -> keywordStyle
                        word in types -> typeStyle
                        first.isUpperCase() -> nameStyle
                        else -> continue
                    }
                }
            }
            result.add(Highlight(style, from, end))
        }
        return result
    }
}
