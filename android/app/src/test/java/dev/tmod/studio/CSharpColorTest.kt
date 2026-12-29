package dev.tmod.studio

import app.com.tmlpocket.core.localization.localeFixture
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class CSharpColorTest {
    private fun editor(dark: Boolean = true) =
        CSharpColor(setOf("Player", "class"), Color.Blue, Color.Green, Color.Gray, dark)

    @Test fun tokenColorsAndOffsetsArePreserved() {
        val source = AnnotatedString("class Player : Example { int x = 10; var s = \"//\"; } // end")
        val result = editor().filter(source)
        assertEquals(source.text, result.text.text)
        assertSame(OffsetMapping.Identity, result.offsetMapping)
        val spans = result.text.spanStyles
        assertEquals(listOf("class", "Player", "Example", "int", "10", "var", "\"//\"", "// end"),
            spans.map { source.text.substring(it.start, it.end) })
        assertEquals(listOf(Color.Blue, Color.Green, Color(0xffd5c396), Color.Blue,
            Color(0xffbec79a), Color.Blue, Color(0xffdda887), Color.Gray), spans.map { it.item.color })
        assertEquals(Color(0xff914823), editor(false).filter(source).text.spanStyles[6].item.color)
    }

    @Test fun unchangedRangesAreReusedWithoutMutatingPriorResults() {
        val editor = editor()
        val source = AnnotatedString("class A\nint x = 1;\n// note\nPlayer p;")
        val first = editor.filter(source)
        assertSame(first, editor.filter(source))
        val second = editor.filter(AnnotatedString(source.text.replace("1", "2")))
        assertSame(first.text.spanStyles.first(), second.text.spanStyles.first())
        assertSame(first.text.spanStyles.last(), second.text.spanStyles.last())
        val third = editor.filter(AnnotatedString("/* text */ " + source.text))
        assertEquals(first.text.spanStyles.last().start + 11, third.text.spanStyles.last().start)
        assertEquals(source.text, first.text.text)
    }

    @Test fun blockCommentsStayInSyncAcrossNewlinesAndEndOfFile() {
        val editor = editor()
        for (code in listOf("/* note\n\n", "/* note\n *\n", "/* note\n *\nPlayer x;",
            "/* note\n */\nPlayer x;", "/* note\n */\nPlayer x;\n/* second\nend */\nreturn;",
            "/* note\n *\nPlayer x;\n/* second\nend */\nreturn;", "note\r\n// */\r\nPlayer x;",
            "note\r\n\"/*\"\nPlayer x;", "/*\r\n", "/*\r\nPlayer", "", "class C")) {
            val source = AnnotatedString(code)
            assertEquals(code, editor().filter(source).text, editor.filter(source).text)
        }
    }

    @Test fun inputAnnotationsArePreservedAndNeverReusedAsSyntax() {
        val editor = editor()
        val styled = buildAnnotatedString {
            append("int value")
            addStringAnnotation("tag", "original", 0, 3)
            addStyle(SpanStyle(color = Color.Red), 4, 9)
        }
        val text = editor.filter(styled).text
        assertEquals("original", text.getStringAnnotations("tag", 0, 3).single().item)
        assertEquals(listOf(Color.Red, Color.Blue), text.spanStyles.map { it.item.color })
        val plain = editor.filter(AnnotatedString(styled.text)).text
        assertEquals(Color.Blue, plain.spanStyles.single().item.color)
        assertEquals(emptyList<Any>(), plain.getStringAnnotations("tag", 0, 3))
    }

    @Test fun longLiteralsRespectTheExistingCutoff() {
        val editor = editor()
        for (quote in listOf("\"", "'")) {
            val source = AnnotatedString(quote + "a".repeat(139_998) + quote)
            val highlighted = editor.filter(source)
            assertEquals(140_000, highlighted.text.spanStyles.single().end)
            val tooLong = AnnotatedString(source.text + "x")
            assertSame(tooLong, editor.filter(tooLong).text)
            assertEquals(highlighted.text, editor.filter(source).text)
        }
    }

    @Test fun mixedTypingDeletesAndPastesMatchFreshHighlighting() {
        val random = Random(173)
        val editor = editor()
        val chunks = listOf("Player", "class ", "x", "123", "\n", "\r\n", "/*", "*/",
            "//", "/", "*", "\"", "\\\"", "'", "\\", localeFixture("colorSample"), "🌱", " ", "\nreturn;\n")
        var code = "class Example {\n    Player p;\n}"
        repeat(1500) {
            val at = random.nextInt(code.length + 1)
            val length = random.nextInt(1 + minOf(code.length - at, 5))
            code = code.replaceRange(at, at + length, if (it % 5 == 0) "" else chunks.random(random))
            val source = AnnotatedString(code)
            assertEquals("Edit $it", editor().filter(source).text, editor.filter(source).text)
        }
    }
}
