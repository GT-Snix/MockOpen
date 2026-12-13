package app.folio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class PdfConvertTest {
    private fun r(t: String, size: Float = 11f, bold: Boolean = false, italic: Boolean = false) = PdfConvert.Run(t, size, bold, italic)
    private fun p(vararg lines: List<PdfConvert.Run>) = PdfConvert.Para(lines.toList())

    private val pages = listOf(
        PdfConvert.Page(
            listOf(
                p(listOf(r("Annual report", 26f, bold = true))),
                p(listOf(r("Results", 16f, bold = true))),
                p(listOf(r("Sales went up by a lot this year, and costs went")), listOf(r("down. The new")), listOf(r("office", italic = true), r(" opened in May."))),
                p(listOf(r("Next steps", bold = true))),
                p(listOf(r("Hiring is Q3-")), listOf(r("planned & <ready>."))),
            ),
            612f, 792f,
        ),
        PdfConvert.Page(emptyList(), 612f, 792f),
        PdfConvert.Page(listOf(p(listOf(r("Last page.")))), 612f, 792f),
    )

    @Test fun headingsComeFromSizeAndBold() {
        val body = PdfConvert.bodySize(pages)
        assertEquals(11f, body, 0.01f)
        val kinds = pages[0].paras.mapIndexed { i, para -> PdfConvert.kind(para, body, i == 0) }
        assertEquals(listOf(PdfConvert.Kind.Title, PdfConvert.Kind.Heading1, PdfConvert.Kind.Normal, PdfConvert.Kind.Heading3, PdfConvert.Kind.Normal), kinds)
    }

    @Test fun linesJoinWithSpacesButNotAfterHyphens() {
        assertEquals("Sales went up by a lot this year, and costs went down. The new office opened in May.", PdfConvert.joined(pages[0].paras[2]).joinToString("") { it.text })
        assertEquals("Hiring is Q3-planned & <ready>.", PdfConvert.joined(pages[0].paras[4]).joinToString("") { it.text })
    }

    @Test fun brokenWordsJoinAndBigHeadingLinesMerge() {
        val para = p(listOf(r("Computer systems need infor-")), listOf(r("mation and self-")), listOf(r("Service.")))
        assertEquals("Computer systems need information and self-Service.", PdfConvert.joined(para).joinToString("") { it.text })
        val lines = listOf(p(listOf(r("Many discarded drives hold", 16f))), p(listOf(r("data that can be read again.", 16f))), p(listOf(r("A body paragraph."))))
        val m = PdfConvert.mergeHeadings(lines, 11f)
        assertEquals(2, m.size)
        assertEquals(2, m[0].lines.size)
    }

    @Test fun textKeepsLinesAndSeparatesPages() {
        val t = PdfConvert.text(pages)
        assertTrue(t.startsWith("Annual report\n\nResults\n\nSales went up by a lot this year, and costs went\ndown. The new\noffice opened in May."))
        assertEquals(2, t.count { it == '\u000C' })
        assertTrue(t.endsWith("Last page.\n"))
    }

    @Test fun wordFileOpensWithHeadingsPicturesAndPageBreaks() {
        val bytes = PdfConvert.docx(pages) { i -> if (i == 1) byteArrayOf(-1, -40, -1, -39) else null }
        val f = File.createTempFile("conv", ".docx").apply { writeBytes(bytes) }
        val xml = ZipFile(f).use { z -> String(z.getInputStream(z.getEntry("word/document.xml")).readBytes()) }
        assertTrue(xml.contains("<w:pgSz w:w=\"12240\" w:h=\"15840\"/>"))
        assertEquals(2, Regex("pageBreakBefore").findAll(xml).count())
        assertTrue(xml.contains("r:embed=\"rIdM1\""))
        assertTrue(ZipFile(f).use { it.getEntry("word/media/page2.jpeg") != null })
        val doc = DocxReader.read(DocxPackage(f))
        val paras = doc.blocks.filterIsInstance<Para>()
        assertEquals("Title", paras[0].style.styleId)
        assertEquals("Annual report", paras[0].text)
        assertEquals("Heading1", paras[1].style.styleId)
        assertTrue(paras.any { it.text == "Hiring is Q3-planned & <ready>." })
        assertTrue(paras.any { it.text == "Last page." })
    }
}
