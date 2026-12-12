package app.folio

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class TextFilesTest {

    // ---------------------------------------------------------------- reading and writing text

    @Test fun utf8RoundTripsExactly() {
        val src = "naïve café — 日本語 🙂\n"
        val bytes = src.toByteArray()
        val (text, f) = TextCodec.decode(bytes)
        assertEquals(src, text)
        assertEquals("UTF-8", f.label)
        assertArrayEquals(bytes, f.encode(text))
    }

    @Test fun windowsLineEndingsComeBackOnSave() {
        val bytes = "one\r\ntwo\r\n".toByteArray()
        val (text, f) = TextCodec.decode(bytes)
        assertEquals("one\ntwo\n", text)
        assertTrue(f.crlf)
        assertArrayEquals(bytes, f.encode(text))
    }

    @Test fun byteOrderMarkIsKept() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "a,b".toByteArray()
        val (text, f) = TextCodec.decode(bytes)
        assertEquals("a,b", text)
        assertArrayEquals(bytes, f.encode(text))
    }

    @Test fun utf16WithMarkIsRead() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "hi".toByteArray(Charsets.UTF_16LE)
        val (text, f) = TextCodec.decode(bytes)
        assertEquals("hi", text)
        assertEquals("UTF-16", f.label)
        assertArrayEquals(bytes, f.encode(text))
    }

    @Test fun oldWindowsTextFallsBackTo1252() {
        val cp = Charset.forName("windows-1252")
        val bytes = "café €5".toByteArray(cp)
        val (text, f) = TextCodec.decode(bytes)
        assertEquals("café €5", text)
        assertArrayEquals(bytes, f.encode(text))
    }

    @Test(expected = TextCodec.NotText::class) fun binaryIsNotText() {
        TextCodec.decode(byteArrayOf(0x50, 0x4B, 3, 4, 0, 0, 0, 8))
    }

    // ---------------------------------------------------------------- undo steps

    @Test fun undoTakesBackAWordAtATime() {
        var v = TextFieldValue("")
        val h = TextHistory(v)
        var t = 0L
        for (ch in "hello world") { v = TextFieldValue(v.text + ch, TextRange(v.text.length + 1)); h.record(v, t); t += 100 }
        assertEquals("hello", h.undo()!!.text)
        assertEquals("", h.undo()!!.text)
        assertNull(h.undo())
        assertEquals("hello", h.redo()!!.text)
    }

    @Test fun aPauseStartsANewStep() {
        var v = TextFieldValue("")
        val h = TextHistory(v)
        v = TextFieldValue("ab", TextRange(2)); h.record(v, 0)
        v = TextFieldValue("abcd", TextRange(4)); h.record(v, 5000)
        assertEquals("ab", h.undo()!!.text)
    }

    @Test fun typingAfterUndoClearsRedo() {
        val h = TextHistory(TextFieldValue(""))
        h.record(TextFieldValue("a", TextRange(1)), 0)
        h.undo()
        h.record(TextFieldValue("b", TextRange(1)), 9000)
        assertFalse(h.canRedo)
    }

    // ---------------------------------------------------------------- CSV

    @Test fun csvQuotedCellsKeepCommasQuotesAndLineBreaks() {
        val src = "name,note\n\"Smith, J\",\"said \"\"hi\"\"\"\nA,\"two\nlines\"\n"
        val rows = Csv.parse(src, ',')
        assertEquals(listOf(listOf("name", "note"), listOf("Smith, J", "said \"hi\""), listOf("A", "two\nlines")), rows)
        assertEquals(src, Csv.write(rows, ','))
    }

    @Test fun csvSeparatorIsGuessed() {
        assertEquals(';', Csv.separator("a;b;c\n1;2;3", "x.csv"))
        assertEquals(',', Csv.separator("\"a;b\",c\n1,2", "x.csv"))
        assertEquals('\t', Csv.separator("a,b", "x.tsv"))
    }

    @Test fun csvCrlfAndMissingLastNewline() {
        assertEquals(listOf(listOf("a", "b"), listOf("1", "2")), Csv.parse("a,b\r\n1,2", ','))
    }

    @Test fun columnNames() {
        assertEquals("A", Csv.column(0)); assertEquals("Z", Csv.column(25)); assertEquals("AA", Csv.column(26)); assertEquals("BA", Csv.column(52))
    }

    @Test fun sortKeepsTheHeaderAndSortsNumbersByValue() {
        val g = GridDoc(null, "x.csv", listOf(listOf("Item", "Cost"), listOf("b", "1,200"), listOf("a", "95"), listOf("c", "")), ',', TextFormat.NEW)
        assertTrue(g.hasHeader)
        g.sort(1, ascending = true, header = true)
        assertEquals(listOf("Item", "a", "b", "c"), g.rows.map { it[0] })
        g.undo()
        assertEquals(listOf("Item", "b", "a", "c"), g.rows.map { it[0] })
    }

    @Test fun editingACellPastTheEndGrowsTheRow() {
        val g = GridDoc(null, "x.csv", listOf(listOf("a")), ',', TextFormat.NEW)
        g.set(0, 2, "c")
        assertEquals(listOf("a", "", "c"), g.rows[0])
        assertTrue(g.dirty)
        g.undo()
        assertFalse(g.dirty)
    }

    // ---------------------------------------------------------------- Markdown

    @Test fun markdownBlocks() {
        val b = Markdown.parse(
            """
            # Title
            Some *text* here
            and more.

            - one
            - [x] done
            - [ ] todo
            1. first

            > quoted

            ```sh
            npm install
            ```

            | Method | Endpoint |
            |---|---|
            | GET | /a |
            ---
            """.trimIndent(),
        )
        assertEquals(Markdown.Heading(1, "Title"), b[0])
        assertEquals(Markdown.Para("Some *text* here and more."), b[1])
        assertEquals(Markdown.Item("one", null, null, 0), b[2])
        assertEquals(Markdown.Item("done", null, true, 0), b[3])
        assertEquals(Markdown.Item("todo", null, false, 0), b[4])
        assertEquals(Markdown.Item("first", 1, null, 0), b[5])
        assertEquals(Markdown.Quote("quoted"), b[6])
        assertEquals(Markdown.Code("npm install", "sh"), b[7])
        assertEquals(Markdown.Table(listOf("Method", "Endpoint"), listOf(listOf("GET", "/a"))), b[8])
        assertEquals(Markdown.Rule, b[9])
    }

    @Test fun markdownInline() {
        val s = Markdown.spans("a **b** *c* `d` [e](http://x.y) ~~f~~ snake_case_name")
        assertEquals(
            listOf(
                Markdown.Plain("a "), Markdown.Styled("b", bold = true), Markdown.Plain(" "), Markdown.Styled("c", italic = true),
                Markdown.Plain(" "), Markdown.Styled("d", code = true), Markdown.Plain(" "), Markdown.Link("e", "http://x.y"),
                Markdown.Plain(" "), Markdown.Styled("f", strike = true), Markdown.Plain(" snake_case_name"),
            ),
            s,
        )
    }

    // ---------------------------------------------------------------- copy names keep their type

    @Test fun copyNamesKeepKnownExtensions() {
        assertEquals("notes.md", CopyNames.copyName("notes.md"))
        assertEquals("data.csv", CopyNames.copyName("data.CSV"))
        assertEquals("script.py", CopyNames.copyName("script.py"))
        assertEquals("weird.xyz.pdf", CopyNames.copyName("weird.xyz"))
        assertEquals("a (1).md", CopyNames.unique("a.md", setOf("a.md")))
    }
}
