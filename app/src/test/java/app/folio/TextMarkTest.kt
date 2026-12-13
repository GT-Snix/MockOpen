package app.folio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextMarkTest {
    // Two lines of 10-point-wide letters on a 600 by 800 point page: "hello world" and "next line".
    private fun line(s: String, top: Float): List<Pair<Char, NRect?>> = s.mapIndexed { i, c ->
        c to if (c == ' ') null else NRect((50f + i * 10f) / 600f, top / 800f, (60f + i * 10f) / 600f, (top + 14f) / 800f)
    }
    private val chars = line("hello world", 100f) + listOf('\n' to null) + line("next line", 120f)
    private val page = PageText(chars.map { it.first }.joinToString(""), chars.map { it.second })
    private fun pt(x: Float, y: Float) = Pt(x / 600f, y / 800f)

    @Test fun nearestCharacterPrefersTheLineTheFingerIsOn() {
        assertEquals(0, page.indexAt(pt(52f, 105f), 600f, 800f))
        // just below the first line's bottom, in the gap nearer the second line
        assertEquals(12, page.indexAt(pt(55f, 119f), 600f, 800f))
        assertNull(page.indexAt(pt(500f, 700f), 600f, 800f))
    }

    @Test fun dragAcrossTwoLinesGivesARectanglePerLine() {
        val rects = page.span(pt(115f, 105f), pt(85f, 125f), 600f, 800f)
        assertEquals(2, rects.size)
        assertEquals(110f / 600f, rects[0].l, 1e-5f)
        assertEquals(160f / 600f, rects[0].r, 1e-5f)
        assertEquals(50f / 600f, rects[1].l, 1e-5f)
        assertEquals("world\nnext", page.textOf(pt(115f, 105f), pt(85f, 125f), 600f, 800f))
    }

    @Test fun draggingBackwardsMarksTheSameText() {
        assertEquals(page.span(pt(52f, 105f), pt(95f, 105f), 600f, 800f), page.span(pt(95f, 105f), pt(52f, 105f), 600f, 800f))
    }

    @Test fun underlineSitsLowAndStrikeThroughTheMiddle() {
        val r = NRect(0f, 0.1f, 0.2f, 0.12f)
        val u = TextMark(1, MarkupKind.Underline, listOf(r), 0).lineAt(r, 800f)
        val s = TextMark(1, MarkupKind.Strike, listOf(r), 0).lineAt(r, 800f)
        assertTrue(u.first > s.first && u.first < r.b && s.first > r.t)
        assertTrue(u.second in 0.6f..2.5f)
    }
}
