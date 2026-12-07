package app.folio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CornerDragTest {
    private val sq = floatArrayOf(100f, 100f, 300f, 100f, 300f, 400f, 100f, 400f) // TL TR BR BL

    @Test fun eightHandlesFourCornersThenFourMidpoints() {
        assertArrayEquals(floatArrayOf(100f, 100f, 300f, 100f, 300f, 400f, 100f, 400f, 200f, 100f, 300f, 250f, 200f, 400f, 100f, 250f), CornerDrag.handles(sq), 0f)
    }

    @Test fun nearestPicksTheClosestHandleWithinTheRadius() {
        assertEquals(1, CornerDrag.nearest(sq, 290f, 110f, 48f))
        assertEquals(5, CornerDrag.nearest(sq, 310f, 255f, 48f))
        assertEquals(-1, CornerDrag.nearest(sq, 200f, 250f, 48f))
    }

    @Test fun draggingACornerMovesOnlyThatCorner() {
        assertArrayEquals(floatArrayOf(100f, 100f, 300f, 100f, 330f, 420f, 100f, 400f), CornerDrag.drag(sq, 2, 30f, 20f, 1000, 1000), 0f)
    }

    @Test fun draggingAMidpointMovesItsWholeSide() {
        // the right side (handle 5) moves right by 40: TR and BR both move
        assertArrayEquals(floatArrayOf(100f, 100f, 340f, 100f, 340f, 400f, 100f, 400f), CornerDrag.drag(sq, 5, 40f, 0f, 1000, 1000), 0f)
        // the left side (handle 7, BL-TL) moves TL and BL
        assertArrayEquals(floatArrayOf(80f, 100f, 300f, 100f, 300f, 400f, 80f, 400f), CornerDrag.drag(sq, 7, -20f, 0f, 1000, 1000), 0f)
    }

    @Test fun cornersStayInsideThePhoto() {
        val out = CornerDrag.drag(sq, 0, -500f, -500f, 1000, 1000)
        assertEquals(0f, out[0]); assertEquals(0f, out[1])
        val r = CornerDrag.drag(sq, 6, 0f, 900f, 1000, 800) // bottom side down past the bottom edge
        assertEquals(800f, r[5]); assertEquals(800f, r[7])
    }

    @Test fun aDragThatWouldCrossTheOutlineIsRefused() {
        assertArrayEquals(sq, CornerDrag.drag(sq, 0, 300f, 400f, 1000, 1000), 0f) // TL past BR
    }

    @Test fun defaultIsTheInsetPhotoAndConvex() {
        val d = CornerDrag.default(1000, 2000)
        assertArrayEquals(floatArrayOf(100f, 200f, 900f, 200f, 900f, 1800f, 100f, 1800f), d, 0f)
        assertTrue(CornerDrag.convex(d))
        assertFalse(CornerDrag.convex(floatArrayOf(0f, 0f, 10f, 10f, 10f, 0f, 0f, 10f)))
    }
}
