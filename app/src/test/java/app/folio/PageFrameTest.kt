package app.folio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PageFrameTest {
    private val eps = 1e-6
    private val rotations = listOf(0, 90, 180, 270)

    private fun near(expected: XY, actual: XY, what: String, tol: Double = eps) {
        assertEquals("$what x", expected.x, actual.x, tol)
        assertEquals("$what y", expected.y, actual.y, tol)
    }

    /** 11 x 11 = 121 points across the page, corners and edges included. */
    private val grid = (0..10).flatMap { i -> (0..10).map { j -> XY(i / 10.0, j / 10.0) } }

    // ------------------------------------------------ the rule

    @Test fun pageFrameImportsNothingFromAndroidOrPdfbox() {
        val src = File("src/main/java/app/folio/PageFrame.kt")
        assertTrue("run from the app module: ${src.absolutePath}", src.exists())
        val bad = src.readLines().filter { it.trim().startsWith("import ") }
            .filter { it.contains("android.") || it.contains("org.apache.") || it.contains("com.tom_roush.") }
        assertEquals(emptyList<String>(), bad)
    }

    // ------------------------------------------------ normalising

    @Test fun normalizeHandlesNegativeAndLargeAngles() {
        assertEquals(270, PageFrame.normalize(-90))
        assertEquals(90, PageFrame.normalize(450))
        assertEquals(0, PageFrame.normalize(360))
        assertEquals(180, PageFrame.normalize(-180))
        assertEquals(90, PageFrame.normalize(-630))
    }

    @Test fun combineAddsAndNormalises() {
        assertEquals(180, PageFrame.combine(90, 90))
        assertEquals(0, PageFrame.combine(270, 90))
        assertEquals(270, PageFrame.combine(0, -90))
        assertEquals(90, PageFrame.combine(450, 0))
        assertEquals(0, PageFrame.combine(-90, 450))
        for (a in rotations) for (b in rotations) assertEquals(PageFrame(1.0, 1.0, a + b).builtIn, PageFrame.combine(a, b))
    }

    @Test fun framesNormaliseBothRotations() {
        val f = PageFrame(612.0, 792.0, builtIn = -90, applied = 450)
        assertEquals(270, f.builtIn)
        assertEquals(90, f.applied)
    }

    @Test fun minus90BehavesLike270And450Like90() {
        for ((odd, same) in listOf(-90 to 270, 450 to 90)) {
            val a = PageFrame.forUserBox(612.0, 792.0, odd, odd)
            val b = PageFrame.forUserBox(612.0, 792.0, same, same)
            for (p in grid) {
                near(b.markToUser(p.x, p.y), a.markToUser(p.x, p.y), "user $odd")
                near(b.markToScreen(p.x, p.y, 400.0), a.markToScreen(p.x, p.y, 400.0), "screen $odd")
            }
        }
    }

    // ------------------------------------------------ all 16 combinations against today's formulas

    /** PageView.norm as of the tag pre-refactor (applied rotation only). */
    private fun legacyNorm(ox: Double, oy: Double, w: Double, h: Double, rot: Int, dw: Double): XY {
        val odd = rot % 180 != 0
        val dh = if (odd) dw * w / h else dw * h / w
        val cw = if (odd) dh else dw
        val ch = if (odd) dw else dh
        val x = ox - dw / 2; val y = oy - dh / 2
        val (rx, ry) = when (rot) { 90 -> y to -x; 180 -> -x to -y; 270 -> -y to x; else -> x to y }
        return XY((rx + cw / 2) / cw, (ry + ch / 2) / ch)
    }

    /** PdfOps.drawAnnots' map() as of the tag pre-refactor (box = CropBox, rot = built-in). */
    private fun legacyMap(u: Double, v: Double, x0: Double, y0: Double, w: Double, h: Double, rot: Int): XY = when (rot) {
        90 -> XY(x0 + v * w, y0 + u * h)
        180 -> XY(x0 + (1 - u) * w, y0 + v * h)
        270 -> XY(x0 + (1 - v) * w, y0 + (1 - u) * h)
        else -> XY(x0 + u * w, y0 + (1 - v) * h)
    }

    @Test fun all16CombinationsMatchTodaysScreenAndExportMaths() {
        val box = XY(512.0, 672.0); val origin = XY(40.0, 60.0) // the cropbox fixture
        for (b in rotations) for (a in rotations) {
            val f = PageFrame.forUserBox(box.x, box.y, b, a)
            val sw = 777.0
            for (p in grid) {
                // screen: today's code works from the displayed size and the applied rotation
                val s = f.markToScreen(p.x, p.y, sw)
                near(legacyNorm(s.x, s.y, f.width, f.height, a, sw), f.screenToMark(s.x, s.y, sw), "b$b a$a screen")
                // export: today's code works from the CropBox and the built-in rotation
                near(legacyMap(p.x, p.y, origin.x, origin.y, box.x, box.y, b), f.markToUser(p.x, p.y, origin), "b$b a$a user")
            }
        }
    }

    @Test fun all16CombinationsRoundTripScreenMarkUserMarkScreen() {
        for (b in rotations) for (a in rotations) {
            val f = PageFrame.forUserBox(595.276, 841.89, b, a)
            val sw = 1080.0
            for (p in grid) {
                val s = f.markToScreen(p.x, p.y, sw)
                val m = f.screenToMark(s.x, s.y, sw)
                val u = f.markToUser(m.x, m.y, XY(12.5, 30.25))
                val m2 = f.userToMark(u.x, u.y, XY(12.5, 30.25))
                val s2 = f.markToScreen(m2.x, m2.y, sw)
                near(p, m, "b$b a$a mark")
                near(p, m2, "b$b a$a mark via user")
                near(s, s2, "b$b a$a screen", tol = 1e-6 * sw)
            }
        }
    }

    @Test fun screenRoundTripAlsoWorksFromScreenSide() {
        for (b in rotations) for (a in rotations) {
            val f = PageFrame(612.0, 792.0, b, a)
            val sw = 500.0; val sh = f.screenHeight(sw)
            for (i in 0..10) for (j in 0..10) {
                val s = XY(sw * i / 10, sh * j / 10)
                val m = f.screenToMark(s.x, s.y, sw)
                near(s, f.markToScreen(m.x, m.y, sw), "b$b a$a", tol = 1e-9 * sw)
            }
        }
    }

    // ------------------------------------------------ corners: what a person would check by eye

    @Test fun markTopLeftIsWhereTheFileShowsItsTopLeft() {
        // unrotated user box 0..612 x 0..792. Mark (0,0) is the top-left of the page as displayed.
        val expected = mapOf(0 to XY(0.0, 792.0), 90 to XY(0.0, 0.0), 180 to XY(612.0, 0.0), 270 to XY(612.0, 792.0))
        for ((b, user) in expected) near(user, PageFrame.forUserBox(612.0, 792.0, b).markToUser(0.0, 0.0), "built-in $b")
    }

    @Test fun appliedRotationMovesTheTopLeftCornerOnScreen() {
        val f0 = PageFrame(600.0, 800.0)
        val sw = 300.0
        near(XY(0.0, 0.0), f0.markToScreen(0.0, 0.0, sw), "0")
        val f90 = PageFrame(600.0, 800.0, applied = 90) // turned clockwise: top-left goes to top-right
        near(XY(sw, 0.0), f90.markToScreen(0.0, 0.0, sw), "90")
        val f180 = PageFrame(600.0, 800.0, applied = 180)
        near(XY(sw, f180.screenHeight(sw)), f180.markToScreen(0.0, 0.0, sw), "180")
        val f270 = PageFrame(600.0, 800.0, applied = 270)
        near(XY(0.0, f270.screenHeight(sw)), f270.markToScreen(0.0, 0.0, sw), "270")
    }

    // ------------------------------------------------ boxes (sizes and origins from spike D)

    @Test fun cropBoxOriginNotAtZeroAndSmallerThanMediaBox() {
        // crop-inset [40 60 552 732] inside MediaBox [0 0 612 792]
        for (b in rotations) {
            val f = PageFrame.forUserBox(512.0, 672.0, b)
            assertEquals(if (b % 180 == 0) 512.0 else 672.0, f.width, 0.0)
            val corners = listOf(XY(0.0, 0.0), XY(1.0, 0.0), XY(0.0, 1.0), XY(1.0, 1.0)).map { f.markToUser(it.x, it.y, XY(40.0, 60.0)) }
            assertEquals(40.0, corners.minOf { it.x }, eps); assertEquals(552.0, corners.maxOf { it.x }, eps)
            assertEquals(60.0, corners.minOf { it.y }, eps); assertEquals(732.0, corners.maxOf { it.y }, eps)
        }
    }

    @Test fun cropBoxStickingOutOfTheMediaBoxUsesTheClippedBox() {
        // CropBox [-50 100 500 900] in MediaBox [0 0 612 792]: visible area [0 100 500 792], 500 x 692
        for (b in rotations) {
            val f = PageFrame.forUserBox(500.0, 692.0, b)
            assertEquals(if (b % 180 == 0) 500.0 else 692.0, f.width, 0.0)
            assertEquals(if (b % 180 == 0) 692.0 else 500.0, f.height, 0.0)
            for (p in grid) {
                val u = f.markToUser(p.x, p.y, XY(0.0, 100.0))
                assertTrue(u.x in -eps..500 + eps && u.y in 100 - eps..792 + eps)
            }
        }
    }

    @Test fun mediaBoxNotAtZero() {
        // MediaBox [100 100 712 892], no CropBox: origin (100, 100), 612 x 792
        for (b in rotations) {
            val f = PageFrame.forUserBox(612.0, 792.0, b)
            for (p in grid) {
                val u = f.markToUser(p.x, p.y, XY(100.0, 100.0))
                assertTrue(u.x in 100 - eps..712 + eps && u.y in 100 - eps..892 + eps)
                near(p, f.userToMark(u.x, u.y, XY(100.0, 100.0)), "b$b")
            }
        }
    }

    @Test fun a4WithExactNonIntegerSize() {
        for (b in rotations) {
            val exact = PageFrame.forUserBox(595.276, 841.89, b)
            val rounded = PageFrame.forUserBox(595.0, 842.0, b)
            // the far corner lands exactly on the exact box, not the rounded one
            val far = listOf(XY(0.0, 0.0), XY(1.0, 1.0), XY(1.0, 0.0), XY(0.0, 1.0)).map { exact.markToUser(it.x, it.y) }
            assertEquals(595.276, far.maxOf { it.x }, eps)
            assertEquals(841.89, far.maxOf { it.y }, eps)
            // a mark's fraction is the same either way, so the viewer (whole points) and save (exact) agree on screen
            for (p in grid) near(rounded.markToScreen(p.x, p.y, 1000.0).let { rounded.screenToMark(it.x, it.y, 1000.0) },
                exact.markToScreen(p.x, p.y, 1000.0).let { exact.screenToMark(it.x, it.y, 1000.0) }, "b$b")
        }
    }

    // ------------------------------------------------ applied rotation never touches stored marks

    @Test fun changingAppliedRotationNeverChangesAMarksFractionOrWhereItIsSaved() {
        for (b in rotations) {
            val base = PageFrame.forUserBox(612.0, 792.0, b, 0)
            for (p in grid) {
                val saved = base.markToUser(p.x, p.y, XY(3.0, 4.0))
                for (a in listOf(90, 180, 270, -90, 450)) {
                    val f = base.turnedBy(a)
                    // the same stored fraction is where the user's finger is on the turned page...
                    val s = f.markToScreen(p.x, p.y, 640.0)
                    near(p, f.screenToMark(s.x, s.y, 640.0), "b$b a$a mark")
                    // ...and it is saved to the same place whatever the applied rotation
                    near(saved, f.markToUser(p.x, p.y, XY(3.0, 4.0)), "b$b a$a user")
                }
            }
        }
    }

    // ------------------------------------------------ sizes

    @Test fun shownSizeSwapsOnlyForQuarterTurnsOfAppliedRotation() {
        val f = PageFrame(612.0, 792.0)
        assertEquals(612.0, f.shownWidth, 0.0)
        assertEquals(792.0, f.turnedBy(90).shownWidth, 0.0)
        assertEquals(612.0, f.turnedBy(180).shownWidth, 0.0)
        assertEquals(612.0, f.turnedBy(270).shownHeight, 0.0)
        // built-in rotation is already part of mark space
        assertEquals(612.0, PageFrame(612.0, 792.0, builtIn = 90).shownWidth, 0.0)
    }

    @Test fun screenHeightAndScaleMatchTodaysPageView() {
        for (a in rotations) {
            val f = PageFrame(612.0, 792.0, applied = a)
            val dw = 1000.0
            val odd = a % 180 != 0
            val dh = if (odd) dw * 612 / 792 else dw * 792 / 612
            assertEquals(dh, f.screenHeight(dw), eps)
            val cw = if (odd) dh else dw
            assertEquals(cw / 612, f.pixelsPerPoint(dw), eps)
        }
    }

    // ------------------------------------------------ text boxes (search highlights)

    /** PdfOps.Collector's box as of the tag pre-refactor, which is right on unrotated pages only. */
    private fun legacyTextBox(x: Double, yBase: Double, width: Double, hgt: Double, pw: Double, ph: Double): Pair<XY, XY> {
        val y = ph - yBase // pdfbox's y, from the top
        return XY(x / pw, (y - hgt) / ph) to XY((x + width) / pw, (y + hgt * 0.2) / ph)
    }

    @Test fun unrotatedTextBoxIsTheSameAsBefore() {
        val f = PageFrame.forUserBox(512.0, 672.0, 0)
        for ((x, y) in listOf(0.0 to 0.0, 178.0 to 198.0, 300.5 to 640.25)) for (w in listOf(0.0, 3.3, 97.3)) {
            val (tl, br) = f.userTextBoxToMark(XY(x, y), XY(x + w, y), XY(0.0, 12.0), 8.4, 8.4 * 0.2)
            val (otl, obr) = legacyTextBox(x, y, w, 8.4, 512.0, 672.0)
            near(otl, tl, "top-left $x,$y,$w"); near(obr, br, "bottom-right $x,$y,$w")
        }
    }

    @Test fun textBoxCoversTheTextOnEveryBuiltInRotation() {
        // "quick brown fox" on spike D: user space baseline (178, 198) to (275.3, 198), 12 pt text, upright in
        // the file. Whatever the built-in rotation, mapping the mark box back to user space gives the
        // rectangle around the glyphs: x 178..275.3, y 198 - descent .. 198 + ascent.
        val asc = 8.4; val desc = 8.4 * 0.2
        for (b in listOf(0, 90, 180, 270, -90, 450)) {
            val f = PageFrame.forUserBox(612.0, 792.0, b)
            val (tl, br) = f.userTextBoxToMark(XY(178.0, 198.0), XY(275.3, 198.0), XY(0.0, 12.0), asc, desc)
            assertTrue("b$b has area", br.x - tl.x > 0.01 && br.y - tl.y > 0.01)
            val back = listOf(XY(tl.x, tl.y), XY(br.x, br.y)).map { f.markToUser(it.x, it.y) }
            assertEquals("b$b x min", 178.0, back.minOf { it.x }, eps); assertEquals("b$b x max", 275.3, back.maxOf { it.x }, eps)
            assertEquals("b$b y min", 198 - desc, back.minOf { it.y }, eps); assertEquals("b$b y max", 198 + asc, back.maxOf { it.y }, eps)
        }
    }

    @Test fun textBoxOnQuarterTurnPageIsTallAndNarrowAsShown() {
        // built-in 90: text that runs across the file runs down the screen
        val f = PageFrame.forUserBox(612.0, 792.0, 90)
        val (tl, br) = f.userTextBoxToMark(XY(178.0, 198.0), XY(275.3, 198.0), XY(0.0, 1.0), 8.4, 1.68)
        val wPt = (br.x - tl.x) * f.width; val hPt = (br.y - tl.y) * f.height
        assertEquals(10.08, wPt, eps)  // ascent + descent across
        assertEquals(97.3, hPt, eps)   // the run of text down
    }

    @Test fun textRunningUpThePageGetsATallBox() {
        // text turned 90 in the file itself (up points left) on an unrotated page
        val f = PageFrame.forUserBox(612.0, 792.0, 0)
        val (tl, br) = f.userTextBoxToMark(XY(100.0, 100.0), XY(100.0, 200.0), XY(-12.0, 0.0), 10.0, 2.0)
        assertEquals(12.0, (br.x - tl.x) * f.width, eps)
        assertEquals(100.0, (br.y - tl.y) * f.height, eps)
        assertEquals(90.0 / 612, tl.x, eps) // ascent goes left of the baseline
    }

    @Test fun textBoxHonoursTheCropBoxOrigin() {
        val f = PageFrame.forUserBox(512.0, 672.0, 180)
        val a = f.userTextBoxToMark(XY(138.0, 138.0), XY(235.3, 138.0), XY(0.0, 1.0), 8.4, 1.68)
        val b = f.userTextBoxToMark(XY(178.0, 198.0), XY(275.3, 198.0), XY(0.0, 1.0), 8.4, 1.68, origin = XY(40.0, 60.0))
        near(a.first, b.first, "tl"); near(a.second, b.second, "br")
    }

    // ------------------------------------------------ upright text

    /** TextNote.turn as of the tag pre-refactor. */
    private fun legacyTurn(x: Double, y: Double, rot: Int): XY = when (rot) {
        90 -> XY(y, -x); 180 -> XY(-x, -y); 270 -> XY(-y, x); else -> XY(x, y)
    }

    @Test fun uprightMatchesTodaysTextNoteTurn() {
        for (r in rotations) for (p in grid) near(legacyTurn(p.x * 50, p.y * 30, r), PageFrame.upright(p.x * 50, p.y * 30, r), "rot $r")
    }

    @Test fun uprightUndoesTheAppliedRotationOnScreen() {
        // text placed while the page is turned by `a` must read left to right on screen
        for (a in rotations) {
            val f = PageFrame(600.0, 800.0, applied = a)
            val sw = 600.0; val ppp = f.pixelsPerPoint(sw)
            val at = XY(0.5, 0.5)
            val d = PageFrame.upright(100.0, 0.0, a) // 100 pt along the line
            val s0 = f.markToScreen(at.x, at.y, sw)
            val s1 = f.markToScreen(at.x + d.x / f.width, at.y + d.y / f.height, sw)
            near(XY(100 * ppp, 0.0), XY(s1.x - s0.x, s1.y - s0.y), "applied $a", tol = 1e-6)
        }
    }

    @Test fun textAngleAddsBuiltInAndPlacementRotation() {
        assertEquals(0, PageFrame(1.0, 1.0, builtIn = 0).userTextAngle(0))
        assertEquals(180, PageFrame(1.0, 1.0, builtIn = 90).userTextAngle(90))
        assertEquals(0, PageFrame(1.0, 1.0, builtIn = 270).userTextAngle(90))
        assertEquals(270, PageFrame(1.0, 1.0, builtIn = -90).userTextAngle(0))
    }
}
