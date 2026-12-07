package app.folio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ZoomTest {

    @Test fun pinchStaysWithinLimits() {
        assertEquals(Zoom.MAX, Zoom.pinch(4f, 3f))
        assertEquals(Zoom.MIN, Zoom.pinch(1.5f, 0.2f))
        assertEquals(2f, Zoom.pinch(1f, 2f))
        assertEquals(Zoom.MAX, Zoom.pinch(Zoom.MAX, 1.01f))
        assertEquals(Zoom.MIN, Zoom.pinch(Zoom.MIN, 0.99f))
    }

    @Test fun doubleTapTogglesBetweenFitAndTwoAndAHalf() {
        assertEquals(2.5f, Zoom.doubleTap(1f))
        assertEquals(2.5f, Zoom.doubleTap(1.2f))
        assertEquals(1f, Zoom.doubleTap(1.21f))
        assertEquals(1f, Zoom.doubleTap(5f))
    }

    /** Content x under a viewport point: scroll plus point, divided by zoom. */
    private fun contentX(scroll: Int, at: Float, zoom: Float) = (scroll + at) / zoom

    @Test fun theFocalPointStaysUnderTheFingers() {
        val cases = listOf(
            floatArrayOf(1f, 2f, 300f, 900f), floatArrayOf(2f, 3.7f, 10f, 50f),
            floatArrayOf(4f, 1.5f, 1000f, 2000f), floatArrayOf(2.5f, 1f, 540f, 1200f),
        )
        for ((from, to, ax, ay) in cases.map { it.toList() }) for (scrollX in listOf(0, 137, 2048)) for (offset in listOf(0, 80, 640)) {
            val s = Zoom.keepUnder(from, to, ax, ay, scrollX, offset)
            // horizontally: the same content x is under the finger (to within the 1 px of rounding to Int)
            val before = contentX(scrollX, ax, from)
            val after = contentX(s.x, ax, to)
            assertTrue("x $from->$to at $ax: $before vs $after", abs(before - after) * to <= 1f)
            // vertically: the distance from the first item's top to the finger scales by the zoom ratio
            assertEquals((offset + ay) * (to / from), offset + s.yBy + ay, 1e-3f)
        }
    }

    @Test fun doubleTapEqualsPinchForTheSameScale() {
        for (scrollX in listOf(0, 250)) for (offset in listOf(0, 400)) {
            val tap = Zoom.doubleTap(1f)
            val pinch = Zoom.pinch(1f, 2.5f)
            assertEquals(tap, pinch)
            assertEquals(Zoom.keepUnder(1f, tap, 300f, 700f, scrollX, offset), Zoom.keepUnder(1f, pinch, 300f, 700f, scrollX, offset))
            // and back out
            val tapOut = Zoom.doubleTap(2.5f)
            val pinchOut = Zoom.pinch(2.5f, 1 / 2.5f)
            assertEquals(tapOut, pinchOut, 1e-6f)
            assertEquals(Zoom.keepUnder(2.5f, tapOut, 300f, 700f, scrollX, offset), Zoom.keepUnder(2.5f, pinchOut, 300f, 700f, scrollX, offset))
        }
    }

    @Test fun zoomingToTheSameLevelDoesNotScroll() {
        assertEquals(Zoom.Scroll(137, 0f), Zoom.keepUnder(2f, 2f, 300f, 700f, 137, 80))
    }
}
