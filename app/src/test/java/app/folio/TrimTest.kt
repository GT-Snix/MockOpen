package app.folio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TrimTest {
    private val white = 0xFFFFFFFF.toInt()
    private val ink = 0xFF202020.toInt()

    private fun page(w: Int, h: Int, fill: (Int, Int) -> Boolean) = IntArray(w * h) { i -> if (fill(i % w, i / w)) ink else white }

    @Test fun findsThePrintedBlockWithASmallMargin() {
        val px = page(200, 300) { x, y -> x in 40..159 && y in 60..239 }
        val r = Trim.printed(px, 200, 300, margin = 0f)!!
        assertEquals(0.2f, r.l, 1e-4f); assertEquals(0.2f, r.t, 1e-4f)
        assertEquals(0.8f, r.r, 1e-4f); assertEquals(0.8f, r.b, 1e-4f)
        val padded = Trim.printed(px, 200, 300)!!
        assertEquals(0.185f, padded.l, 1e-4f)
    }

    @Test fun aSpeckOfDustAndSeeThroughPaperDontCount() {
        val px = page(100, 100) { x, y -> x in 30..69 && y in 30..69 }
        px[5 * 100 + 5] = ink
        for (i in 0 until 100) px[90 * 100 + i] = 0x00000000
        val r = Trim.printed(px, 100, 100, margin = 0f)!!
        assertEquals(0.3f, r.l, 1e-4f); assertEquals(0.7f, r.b, 1e-4f)
    }

    @Test fun blankPageHasNothingToTrim() {
        assertNull(Trim.printed(page(50, 50) { _, _ -> false }, 50, 50))
        assertNotNull(Trim.printed(page(50, 50) { _, _ -> true }, 50, 50))
    }
}
