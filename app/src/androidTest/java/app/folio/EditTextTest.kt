package app.folio

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Editing a PDF's own text: lines found, their glyphs taken out without moving anything else, new words put in. */
@RunWith(AndroidJUnit4::class)
class EditTextTest {
    companion object {
        private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
        private lateinit var dir: File
        @BeforeClass @JvmStatic fun setUp() {
            PdfOps.init(ctx)
            dir = File(ctx.cacheDir, "edit-text").apply { deleteRecursively(); mkdirs() }
        }
        const val W = 612f
        const val H = 792f
    }

    private fun page(): File {
        val f = File(dir, "letter.pdf")
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.LETTER); doc.addPage(page)
            val form = PDFormXObject(doc).apply { bBox = PDRectangle(W, H); resources = PDResources() }
            form.resources.put(com.tom_roush.pdfbox.cos.COSName.getPDFName("F1"), PDType1Font.HELVETICA)
            form.contentStream.createOutputStream().use { it.write("BT /F1 10 Tf 72 400 Td (Inside a drawing) Tj ET".toByteArray()) }
            PDPageContentStream(doc, page).use { cs ->
                cs.beginText(); cs.setFont(PDType1Font.HELVETICA, 12f); cs.newLineAtOffset(72f, 700f); cs.showText("Dear Sir,"); cs.endText()
                cs.beginText(); cs.setFont(PDType1Font.TIMES_BOLD, 14f); cs.newLineAtOffset(72f, 650f)
                cs.showTextWithPositioning(arrayOf<Any>("Inv", 50f, "oice total: 120"))
                cs.newLineAtOffset(0f, -30f); cs.showText("Next line stays"); cs.endText()
                // two columns in one text object: the second has no move of its own, only the first one's width
                cs.beginText(); cs.setFont(PDType1Font.HELVETICA, 12f); cs.newLineAtOffset(72f, 550f)
                cs.showText("Col A"); cs.showTextWithPositioning(arrayOf<Any>(-9000f)); cs.showText("Col B"); cs.endText()
                cs.drawForm(form)
            }
            doc.save(f)
        }
        return f
    }

    private fun at(x: Float, yFromBottom: Float) = Pt(x / W, 1f - yFromBottom / H)
    private fun texts(f: File) = PdfTextEdit.glyphs(f, 0).filter { it.visible }.joinToString("") { it.unicode }

    @Test fun linesAreFoundWithTheirLook() {
        val g = PdfTextEdit.glyphs(page(), 0)
        val dear = PdfTextEdit.lineAt(g, at(80f, 703f), W, H)!!
        assertEquals("Dear Sir,", dear.text)
        assertEquals(TextFont.Sans, dear.font)
        assertEquals(12f, dear.size, 0.01f)
        assertTrue(dear.removable)
        val inv = PdfTextEdit.lineAt(g, at(100f, 653f), W, H)!!
        assertEquals("Invoice total: 120", inv.text)
        assertEquals(TextFont.Serif, inv.font)
        assertTrue(inv.bold)
        // a column gap ends the line
        assertEquals("Col A", PdfTextEdit.lineAt(g, at(80f, 553f), W, H)!!.text)
        assertFalse(PdfTextEdit.lineAt(g, at(90f, 403f), W, H)!!.removable)
        assertEquals(null, PdfTextEdit.lineAt(g, at(300f, 300f), W, H))
    }

    @Test fun takingALineOutMovesNothingElse() {
        val src = page()
        val g = PdfTextEdit.glyphs(src, 0)
        fun xs(gl: List<PdfTextEdit.Glyph>, s: String) = gl.filter { it.visible }.let { all ->
            val joined = all.joinToString("") { it.unicode }; val i = joined.indexOf(s)
            all.subList(i, i + s.length).map { it.x0 }
        }
        for ((pt, gone) in listOf(at(80f, 553f) to "Col A", at(100f, 653f) to "Invoice total: 120")) {
            val line = PdfTextEdit.lineAt(g, pt, W, H)!!
            val out = File(dir, "out.pdf")
            PdfTextEdit.remove(src, 0, line.glyphs, out)
            val after = PdfTextEdit.glyphs(out, 0)
            val t = texts(out)
            assertFalse(t, gone.replace(" ", "") in t.replace(" ", ""))
            for (stay in listOf("Col B", "Next line stays", "Dear Sir,", "Inside a drawing").filter { it != gone }) {
                val before = xs(g, stay); val now = xs(after, stay)
                assertEquals(stay, before.size, now.size)
                before.zip(now).forEach { (a, b) -> assertEquals(stay, a, b, 0.0005f) }
            }
        }
    }

    @Test fun editingALineSavesTheNewWords() = runBlocking {
        val src = page()
        val cache = BitmapCache()
        val d = Document.open(PageSources { id, f, name -> PdfSource(id, f, name, cache) }, File(dir, "src"), "letter.pdf", null, false) { f -> src.copyTo(f, true) }
        try {
            val p = d.pages[0]
            val line = PdfTextEdit.lineAt(PdfTextEdit.glyphs(d.source(p.sourceId)!!.file, 0), at(100f, 653f), p.w, p.h)!!
            val note = TextNote(Ids.next(), Pt(line.rect.l, line.baseline - line.size * TextMeasure.BASELINE / p.h), "Invoice total: 150", line.size, line.color, font = line.font, bold = line.bold)
            d.editLine(p.key, line, note) { Ids.next() }
            val out = File(dir, "edited.pdf")
            d.writeTo(out)
            val t = texts(out).replace(" ", "")
            assertTrue(t, "Invoicetotal:150" in t)
            assertFalse(t, "120" in t)
            assertTrue(t, "Nextlinestays" in t)
            // the new words sit on the old baseline
            val g = PdfTextEdit.glyphs(out, 0).filter { it.unicode == "1" }
            assertEquals(line.baseline, g.single().baseline, 1.5f / H)
            d.undo()
            d.writeTo(out)
            assertTrue("120" in texts(out))

            // a line inside a drawing is covered, not taken out
            val inner = PdfTextEdit.lineAt(PdfTextEdit.glyphs(d.source(d.pages[0].sourceId)!!.file, 0), at(90f, 403f), p.w, p.h)!!
            val keys = d.pages[0].sourceId
            d.editLine(p.key, inner, null) { Ids.next() }
            assertEquals(keys, d.pages[0].sourceId)
            assertTrue(d.pages[0].annots.single() is Box)
        } finally { d.close() }
    }
}
