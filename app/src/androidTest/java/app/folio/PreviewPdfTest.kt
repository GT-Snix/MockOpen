package app.folio

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Quick Preview draws every kind of file as PDF pages. */
@RunWith(AndroidJUnit4::class)
class PreviewPdfTest {
    companion object {
        private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
        private lateinit var dir: File
        @BeforeClass @JvmStatic fun setUp() {
            PdfOps.init(ctx)
            dir = File(ctx.cacheDir, "preview-test").apply { deleteRecursively(); mkdirs() }
        }
    }

    private fun preview(name: String, write: (File) -> Unit): Pair<String, PreviewPdf.Made> {
        val src = File(dir, name).also(write)
        val out = File(dir, "$name.pdf")
        val made = PreviewPdf.make(FileKind.of(name), src, name, out)
        val text = PdfOps.extractText(out).joinToString("\n") { it.text }
        return text to made
    }

    @Test fun everyKindBecomesPages() {
        assertTrue(preview("notes.txt") { it.writeText("Buy milk\nCall Asha") }.first.contains("Call Asha"))
        assertTrue(preview("main.kt") { it.writeText("fun main() = println(\"hi\")") }.first.contains("println"))
        assertTrue(preview("readme.md") { it.writeText("# Title here\n\nSome **bold** words") }.first.contains("Title here"))
        assertTrue(preview("data.csv") { it.writeText("Name,Amount\nAsha,1250") }.first.contains("1250"))
        val (doc, _) = preview("letter.docx") { it.writeBytes(DocxPackage.build("<w:p><w:r><w:t>Dear Ravi</w:t></w:r></w:p>")) }
        assertTrue(doc, doc.contains("Dear Ravi"))
        val (sheet, sheetNote) = preview("book.xlsx") { it.writeBytes(XlsxReader.fromRows(listOf(listOf("Item", "Cost"), listOf("Tea", "40")))) }
        assertTrue(sheet, sheet.contains("Tea"))
        assertEquals(null, sheetNote.note)
        val (slides, _) = preview("deck.pptx") { f -> InstrumentationRegistry.getInstrumentation().context.assets.open("Q4_Review.pptx").use { i -> f.outputStream().use { i.copyTo(it) } } }
        assertTrue(slides, slides.isNotBlank())
    }

    @Test fun longTextShowsItsStart() {
        val (text, made) = preview("big.log") { f -> f.writeText((1..20_000).joinToString("\n") { "line $it of the log" }) }
        assertTrue(text.contains("line 1 of the log"))
        assertTrue(!text.contains("line 20000 of"))
        assertEquals("Showing the first part of a long file.", made.note)
    }

    @Test(expected = PreviewPdf.CantShow::class) fun kindsNotReadYetSaySo() {
        preview("old.ods") { it.writeBytes(ByteArray(10)) }
    }
}
