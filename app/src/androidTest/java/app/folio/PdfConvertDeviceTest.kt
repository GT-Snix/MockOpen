package app.folio

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PdfConvertDeviceTest {
    @Test fun readsParagraphsStylesAndEmptyPages() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        PdfOps.init(ctx)
        val f = File(ctx.cacheDir, "convert-test.pdf")
        PDDocument().use { d ->
            val page = PDPage(PDRectangle.LETTER); d.addPage(page)
            PDPageContentStream(d, page).use { cs ->
                fun line(font: PDType1Font, size: Float, x: Float, y: Float, s: String) {
                    cs.beginText(); cs.setFont(font, size); cs.newLineAtOffset(x, y); cs.showText(s); cs.endText()
                }
                line(PDType1Font.HELVETICA_BOLD, 24f, 72f, 700f, "Annual report")
                line(PDType1Font.HELVETICA, 11f, 72f, 660f, "Sales went up by a lot this year, and costs")
                line(PDType1Font.HELVETICA, 11f, 72f, 646f, "went down at the same time.")
                line(PDType1Font.HELVETICA, 11f, 72f, 610f, "A second paragraph with ")
                line(PDType1Font.HELVETICA_OBLIQUE, 11f, 72f, 596f, "slanted words.")
            }
            d.addPage(PDPage(PDRectangle.LETTER))
            d.save(f)
        }
        val pages = PdfConvert.read(f)
        assertEquals(2, pages.size)
        assertEquals(612f, pages[0].width, 0.5f)
        assertTrue("page 2 empty", pages[1].paras.isEmpty())
        val texts = pages[0].paras.map { PdfConvert.joined(it).joinToString("") { r -> r.text } }
        assertEquals("Annual report", texts[0])
        assertTrue(texts.toString(), texts.contains("Sales went up by a lot this year, and costs went down at the same time."))
        val title = pages[0].paras[0].lines[0][0]
        assertTrue("title bold", title.bold)
        assertEquals(24f, title.size, 0.5f)
        assertTrue("oblique is italic", pages[0].paras.flatMap { it.lines.flatten() }.any { it.italic && "slanted" in it.text })
        assertEquals(PdfConvert.Kind.Title, PdfConvert.kind(pages[0].paras[0], PdfConvert.bodySize(pages), true))
        val docx = PdfConvert.docx(pages) { i -> PdfConvert.pagePicture(f, i, pages[i]) }
        val out = File(ctx.cacheDir, "convert-test.docx").apply { writeBytes(docx) }
        val blocks = DocxReader.read(DocxPackage(out)).blocks
        assertTrue(blocks.isNotEmpty())
    }
}
