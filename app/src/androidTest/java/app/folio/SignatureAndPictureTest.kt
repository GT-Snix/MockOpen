package app.folio

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Typed signatures (letter outlines filled into the PDF) and pages rendered for the clipboard. */
@RunWith(AndroidJUnit4::class)
class SignatureAndPictureTest {
    companion object {
        private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
        private lateinit var dir: File

        @BeforeClass @JvmStatic fun setUp() {
            PdfOps.init(ctx)
            dir = File(ctx.cacheDir, "sig").apply { deleteRecursively(); mkdirs() }
        }
    }

    private class FileSource(override val id: Int, override val file: File) : PageSource {
        override val sizes = listOf(595f to 842f)
        override suspend fun render(index: Int, widthPx: Int): Bitmap? = null
        override fun close() {}
    }

    @Test fun everyFontGivesOutlinesInsideTheirBox() {
        for (f in SignatureFont.entries) {
            val s = TypedSignature.make("Ann Lee", f)!!
            assertTrue(s.fill)
            assertTrue("${f.label}: ${s.strokes.size} outlines", s.strokes.size >= 8)
            assertTrue("${f.label} is wider than tall", s.aspect in 0.05f..0.6f)
            assertTrue(s.strokes.flatten().all { it.x in -0.01f..1.01f && it.y in -0.01f..1.01f })
        }
        assertNull(TypedSignature.make("   ", SignatureFont.Script))
    }

    /** The signature is placed in the middle third of an A4 page, saved, and drawn again from the file. */
    @Test fun aTypedSignatureIsFilledInTheSavedPdf() {
        val blank = File(dir, "blank.pdf"); PdfOps.blankPdf(blank)
        val sig = TypedSignature.make("Zoe", SignatureFont.Plain)!!
        val w = 0.4f; val h = w * sig.aspect * 595f / 842f
        val ink = Ink(1, sig.strokes.map { c -> c.map { Pt(0.3f + it.x * w, 0.45f + it.y * h) } }, 0xFF000000.toInt(), 1f, fill = true)
        val out = File(dir, "signed.pdf")
        PdfOps.export(mapOf(1 to FileSource(1, blank)), listOf(PageRef(1, 1, 0, 595f, 842f, annots = listOf(ink))), out)
        val bmp = Pictures.render(out, 0, 1190)
        var dark = 0
        val x0 = (0.3f * bmp.width).toInt(); val x1 = (0.7f * bmp.width).toInt()
        val y0 = (0.45f * bmp.height).toInt(); val y1 = ((0.45f + h) * bmp.height).toInt()
        for (y in y0 until y1) for (x in x0 until x1) if ((bmp.getPixel(x, y) and 0xFF) < 100) dark++
        val area = (x1 - x0) * (y1 - y0)
        // filled letters cover a good part of their box; outlines alone would be a few percent
        assertTrue("dark $dark of $area", dark > area * 0.12)
        var outside = 0
        for (y in 0 until y0 - 4) for (x in 0 until bmp.width) if ((bmp.getPixel(x, y) and 0xFF) < 100) outside++
        assertEquals(0, outside)
    }

    /** A see-through red oval and a solid blue arrow are drawn into the saved page, the oval blended with white. */
    @Test fun shapesAndOpacityAreDrawnIntoTheSavedPdf() {
        val blank = File(dir, "shapes.pdf"); PdfOps.blankPdf(blank)
        val oval = Shape(1, ShapeKind.Oval, listOf(Pt(0.2f, 0.2f), Pt(0.6f, 0.4f)), 0xFFFF0000.toInt(), 6f, alpha = 0.3f)
        val arrow = Shape(2, ShapeKind.Arrow, listOf(Pt(0.1f, 0.7f), Pt(0.9f, 0.7f)), 0xFF0000FF.toInt(), 3f)
        val dot = Shape(3, ShapeKind.Dot, listOf(Pt(0.48f, 0.88f), Pt(0.52f, 0.9f)), 0xFF000000.toInt(), 1f)
        val out = File(dir, "shapes-out.pdf")
        PdfOps.export(mapOf(1 to FileSource(1, blank)), listOf(PageRef(1, 1, 0, 595f, 842f, annots = listOf(oval, arrow, dot))), out)
        val bmp = Pictures.render(out, 0, 1190)
        fun px(x: Float, y: Float) = bmp.getPixel((x * bmp.width).toInt(), (y * bmp.height).toInt())
        // left edge of the oval: light red, not solid red
        val o = (0 until 12).map { px(0.2f + it * 0.001f, 0.3f) }.minBy { android.graphics.Color.green(it) }
        assertTrue("oval ${Integer.toHexString(o)}", android.graphics.Color.red(o) > 240 && android.graphics.Color.green(o) in 120..230)
        val a = px(0.5f, 0.7f)
        assertTrue("arrow ${Integer.toHexString(a)}", android.graphics.Color.blue(a) > 200 && android.graphics.Color.red(a) < 60)
        val d = px(0.5f, 0.89f)
        assertTrue("dot ${Integer.toHexString(d)}", android.graphics.Color.red(d) < 60)
        assertEquals(android.graphics.Color.WHITE, px(0.5f, 0.55f))
    }

    /** A highlight tints its words' box yellow; an underline is a line near the box's bottom, not through the middle. */
    @Test fun textMarksAreDrawnIntoTheSavedPdf() {
        val blank = File(dir, "marks.pdf"); PdfOps.blankPdf(blank)
        val hl = TextMark(1, MarkupKind.Highlight, listOf(NRect(0.2f, 0.2f, 0.6f, 0.23f)), 0xFFFFE14D.toInt())
        val ul = TextMark(2, MarkupKind.Underline, listOf(NRect(0.2f, 0.5f, 0.6f, 0.53f)), 0xFFC62828.toInt())
        val out = File(dir, "marks-out.pdf")
        PdfOps.export(mapOf(1 to FileSource(1, blank)), listOf(PageRef(1, 1, 0, 595f, 842f, annots = listOf(hl, ul))), out)
        val bmp = Pictures.render(out, 0, 1190)
        fun px(x: Float, y: Float) = bmp.getPixel((x * bmp.width).toInt(), (y * bmp.height).toInt())
        val h = px(0.4f, 0.215f)
        assertTrue("highlight ${Integer.toHexString(h)}", android.graphics.Color.red(h) > 240 && android.graphics.Color.blue(h) in 120..220)
        assertEquals(android.graphics.Color.WHITE, px(0.4f, 0.515f))
        val lineRow = (0..40).map { px(0.4f, 0.5f + it * 0.00075f) }.indexOfFirst { android.graphics.Color.green(it) < 120 }
        assertTrue("underline row $lineRow", lineRow > 28)
    }

    /** Cropping keeps only the chosen part: a box at the middle of the old page fills the middle of the new one. */
    @Test fun aCroppedPageShowsOnlyItsRectangle() {
        val blank = File(dir, "crop-src.pdf"); PdfOps.blankPdf(blank)
        val box = Box(1, NRect(0.4f, 0.4f, 0.6f, 0.6f), 0xFF000000.toInt(), 1f, true)
        val marked = File(dir, "crop-marked.pdf")
        PdfOps.export(mapOf(1 to FileSource(1, blank)), listOf(PageRef(1, 1, 0, 595f, 842f, annots = listOf(box))), marked)
        val out = File(dir, "cropped.pdf")
        PdfOps.cropPages(mapOf(1 to FileSource(1, marked)), listOf(PageRef(1, 1, 0, 595f, 842f) to NRect(0.3f, 0.3f, 0.7f, 0.7f)), out)
        val bmp = Pictures.render(out, 0, 1000)
        // 0.4 by 0.4 of an A4 page keeps A4's shape
        assertEquals(595f / 842f, bmp.width.toFloat() / bmp.height, 0.01f)
        fun dark(x: Float, y: Float) = (bmp.getPixel((x * bmp.width).toInt(), (y * bmp.height).toInt()) and 0xFF) < 100
        assertTrue(dark(0.5f, 0.5f) && dark(0.3f, 0.3f) && dark(0.7f, 0.7f))
        assertTrue(!dark(0.2f, 0.5f) && !dark(0.5f, 0.8f))
    }

    /** Bold text covers more of its line than regular; centred text sits in the middle of its box. */
    @Test fun richTextIsDrawnIntoTheSavedPdf() {
        val blank = File(dir, "text.pdf"); PdfOps.blankPdf(blank)
        val black = 0xFF000000.toInt()
        val plain = TextNote(1, Pt(0.1f, 0.1f), "Hello there", 24f, black)
        val bold = TextNote(2, Pt(0.1f, 0.3f), "Hello there", 24f, black, bold = true)
        val centred = TextNote(3, Pt(0.1f, 0.5f), "Wide line here\nab", 24f, black, font = TextFont.Serif, align = TextAlign.Center)
        val out = File(dir, "text-out.pdf")
        PdfOps.export(mapOf(1 to FileSource(1, blank)), listOf(PageRef(1, 1, 0, 595f, 842f, annots = listOf(plain, bold, centred))), out)
        val bmp = Pictures.render(out, 0, 1190)
        fun darkIn(t: Float, b: Float, l: Float = 0f, r: Float = 1f): Int {
            var n = 0
            for (y in (t * bmp.height).toInt() until (b * bmp.height).toInt()) for (x in (l * bmp.width).toInt() until (r * bmp.width).toInt())
                if ((bmp.getPixel(x, y) and 0xFF) < 128) n++
            return n
        }
        val p = darkIn(0.1f, 0.14f); val bo = darkIn(0.3f, 0.34f)
        assertTrue("plain $p bold $bo", p > 200 && bo > p * 1.15)
        // the short second line "ab" is centred under the wide one
        val w = centred.width / 595f
        val mid = 0.1f + w / 2
        val left = darkIn(0.5f + 0.042f, 0.5f + 0.08f, 0.1f, mid); val right = darkIn(0.5f + 0.042f, 0.5f + 0.08f, mid, 0.1f + w)
        assertTrue("left $left right $right", left > 20 && right > 20)
        assertEquals(0, darkIn(0.5f + 0.042f, 0.5f + 0.08f, 0.1f, 0.1f + w * 0.3f))
    }

    @Test fun aPagePictureKeepsTheShapeOfThePage() {
        val blank = File(dir, "a4.pdf"); PdfOps.blankPdf(blank)
        val bmp = Pictures.render(blank, 0, 2000)
        assertEquals(2000, bmp.height)
        assertEquals(1413f, bmp.width.toFloat(), 2f)
    }
}
