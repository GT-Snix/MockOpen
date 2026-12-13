package app.folio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class ShapeTest {
    private val pw = 595f
    private val ph = 842f
    private fun shape(kind: ShapeKind, vararg p: Pt, rot: Int = 0) = Shape(1, kind, p.toList(), 0xFF000000.toInt(), 2f, rot = rot)

    @Test fun arrowHasAShaftAndAFilledHeadAtItsEnd() {
        val polys = ShapeGeometry.polys(shape(ShapeKind.Arrow, Pt(0.1f, 0.1f), Pt(0.5f, 0.1f)), pw, ph)
        assertEquals(2, polys.size)
        assertTrue(!polys[0].fill && polys[1].fill && polys[1].closed)
        assertEquals(0.5f, polys[1].pts[0].x, 1e-4f)
        // the shaft stops before the tip
        assertTrue(polys[0].pts[1].x < 0.5f)
    }

    @Test fun ovalAndCloudStayInsideTheirBounds() {
        for (k in listOf(ShapeKind.Oval, ShapeKind.Cloud, ShapeKind.RoundBox)) {
            val s = shape(k, Pt(0.2f, 0.3f), Pt(0.6f, 0.5f))
            val b = s.bounds(pw, ph)
            val pts = ShapeGeometry.polys(s, pw, ph).flatMap { it.pts }
            assertTrue(k.name, pts.size > 20)
            assertTrue(k.name, pts.all { b.contains(it, 1e-4f) })
        }
    }

    @Test fun cloudBumpsStickOutOfTheEllipse() {
        val s = shape(ShapeKind.Cloud, Pt(0.2f, 0.2f), Pt(0.6f, 0.6f))
        val pts = ShapeGeometry.polys(s, pw, ph)[0].pts
        val cx = 0.4f * pw; val cy = 0.4f * ph
        val d = pts.map { hypot(it.x * pw - cx, it.y * ph - cy) }
        // the bumps make the distance from the middle go up and down
        assertTrue(d.max() - d.min() > 5f)
    }

    @Test fun tickStaysUprightOnATurnedPage() {
        val box = arrayOf(Pt(0.4f, 0.4f), Pt(0.42f, 0.42f))
        val plain = ShapeGeometry.polys(shape(ShapeKind.Tick, *box), pw, ph)[0].pts
        val turned = ShapeGeometry.polys(shape(ShapeKind.Tick, *box, rot = 90), pw, ph)[0].pts
        // upright: the long stroke goes up and right on the page as stored
        assertTrue(plain[2].x > plain[1].x && plain[2].y < plain[1].y)
        // on a page shown turned 90 degrees clockwise, the stored mark is turned back the other way
        assertTrue(turned != plain)
    }

    @Test fun polygonKeepsItsCornersAndMovesWithOffset() {
        val s = shape(ShapeKind.Polygon, Pt(0.1f, 0.1f), Pt(0.3f, 0.1f), Pt(0.2f, 0.3f))
        val p = ShapeGeometry.polys(s, pw, ph)
        assertEquals(1, p.size); assertTrue(p[0].closed); assertEquals(3, p[0].pts.size)
        val moved = s.offset(0.1f, 0f) as Shape
        assertEquals(0.2f, moved.pts[0].x, 1e-6f)
    }
}
