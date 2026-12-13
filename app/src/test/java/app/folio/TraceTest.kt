package app.folio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TraceTest {
    private fun grid(w: Int, h: Int, on: (Int, Int) -> Boolean) = BooleanArray(w * h) { on(it % w, it / w) }

    @Test fun aRingHasAnOuterAndAnInnerOutline() {
        val m = grid(20, 20) { x, y -> x in 4..15 && y in 4..15 && !(x in 8..11 && y in 8..11) }
        val loops = Trace.outlines(m, 20, 20)
        assertEquals(2, loops.size)
        // the outer edge runs round 12 by 12 pixels, the hole round 4 by 4
        assertEquals(setOf(48, 16), loops.map { it.size }.toSet())
    }

    @Test fun specksAreDroppedAndInkKept() {
        val m = grid(30, 10) { x, y -> (x in 2..20 && y in 3..5) || (x == 27 && y == 1) }
        val c = Trace.clean(m, 30, 10, minPixels = 4)
        assertTrue(c[4 * 30 + 10]); assertTrue(!c[1 * 30 + 27])
        assertEquals(listOf(2, 3, 21, 6), Trace.bounds(c, 30, 10)!!.toList())
    }

    @Test fun aSignatureFitsItsOwnBox() {
        val m = grid(100, 40) { x, y -> (y in 10..13 && x in 10..89) || (x in 50..53 && y in 5..30) }
        val sig = Trace.signature(m, 100, 40)!!
        assertEquals(26f / 80f, sig.aspect, 1e-4f)
        assertTrue(sig.fill)
        val all = sig.strokes.flatten()
        assertTrue(all.all { it.x in -0.01f..1.01f && it.y in -0.01f..1.01f })
        assertNull(Trace.signature(BooleanArray(100), 10, 10))
    }

    @Test fun simplifyKeepsCornersAndDropsStraightRuns() {
        val square = (0..10).map { it.toFloat() to 0f } + (1..10).map { 10f to it.toFloat() } +
            (9 downTo 0).map { it.toFloat() to 10f } + (9 downTo 1).map { 0f to it.toFloat() }
        assertEquals(4, Trace.simplify(square, 0.5f).size)
    }
}

class FieldFinderTest {
    private val w = 600; private val h = 400; private val ppp = 2f

    private fun page(draw: (BooleanArray) -> Unit) = BooleanArray(w * h).also(draw)
    private fun BooleanArray.rect(l: Int, t: Int, r: Int, b: Int) { for (y in t until b) for (x in l until r) this[y * w + x] = true }
    private fun BooleanArray.outline(l: Int, t: Int, r: Int, b: Int, th: Int = 2) {
        rect(l, t, r, t + th); rect(l, b - th, r, b); rect(l, t, l + th, b); rect(r - th, t, r, b)
    }

    @Test fun aLineToWriteOnBecomesAFieldAboveIt() {
        val found = FieldFinder.find(page { it.rect(100, 200, 400, 202) }, w, h, ppp)
        val f = found.single()
        assertEquals(FieldFinder.Kind.Text, f.kind)
        assertEquals(100f / w, f.rect.l, 1e-4f); assertEquals(400f / w, f.rect.r, 1e-4f)
        assertEquals(200f / h, f.rect.b, 1e-4f)
        // 18 points of room above it
        assertEquals((200f - 36f) / h, f.rect.t, 1e-4f)
    }

    @Test fun anEmptyBoxBecomesAFieldInsideIt() {
        val f = FieldFinder.find(page { it.outline(50, 50, 350, 110) }, w, h, ppp).single()
        assertEquals(FieldFinder.Kind.Text, f.kind)
        assertTrue(f.rect.l > 50f / w && f.rect.r < 350f / w && f.rect.t > 50f / h && f.rect.b < 110f / h)
    }

    @Test fun aSmallSquareIsACheckBox() {
        val f = FieldFinder.find(page { it.outline(300, 300, 324, 324) }, w, h, ppp).single()
        assertEquals(FieldFinder.Kind.Check, f.kind)
    }

    @Test fun solidShapesWordsAndCrowdedLinesAreNotFields() {
        val found = FieldFinder.find(page {
            it.rect(20, 20, 200, 80)                 // a solid block
            it.rect(300, 40, 310, 60); it.rect(315, 40, 325, 60) // letters
            it.rect(100, 300, 400, 302); it.rect(120, 290, 380, 299) // a line with text right on top of it
            it.outline(450, 150, 560, 200); it.rect(470, 165, 540, 185) // a box with something in it
        }, w, h, ppp)
        assertEquals(emptyList<FieldFinder.Found>(), found)
    }
}

class FieldLabelTest {
    /** A line of text: each character [cw] points wide starting at [x], on a line from [t] to [b] (points). */
    private fun line(s: String, x: Float, t: Float, b: Float, cw: Float = 6f, pw: Float = 600f, ph: Float = 800f) =
        s.mapIndexed { i, c -> if (c == ' ') null else NRect((x + i * cw) / pw, t / ph, (x + (i + 1) * cw) / pw, b / ph) }

    @Test fun aFieldIsNamedByTheWordsBeforeIt() {
        val s = "Date of birth: ______    Yes"
        val boxes = line(s, 60f, 100f, 112f)
        val text = PageText(s, boxes)
        val field = FieldFinder.Found(NRect(150f / 600, 94f / 800, 196f / 600, 110f / 800), FieldFinder.Kind.Text)
        assertEquals("Date of birth", FieldFinder.label(field, text, 600f, 800f))
        val check = FieldFinder.Found(NRect(192f / 600, 100f / 800, 204f / 600, 112f / 800), FieldFinder.Kind.Check)
        assertEquals("Yes", FieldFinder.label(check, text, 600f, 800f))
    }

    @Test fun aBoxIsNamedByItsHeading() {
        val s = "Address"
        val text = PageText(s, line(s, 60f, 300f, 312f))
        val box = FieldFinder.Found(NRect(60f / 600, 318f / 800, 400f / 600, 380f / 800), FieldFinder.Kind.Text)
        assertEquals("Address", FieldFinder.label(box, text, 600f, 800f))
        assertEquals(null, FieldFinder.label(box.copy(rect = NRect(60f / 600, 500f / 800, 400f / 600, 560f / 800)), text, 600f, 800f))
    }
}
