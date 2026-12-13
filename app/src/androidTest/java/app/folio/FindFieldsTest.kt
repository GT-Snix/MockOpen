package app.folio

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Find fields on a flat form: blanks found in the page's picture become real fields that fill and save. */
@RunWith(AndroidJUnit4::class)
class FindFieldsTest {
    companion object {
        private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
        private lateinit var dir: File

        @BeforeClass @JvmStatic fun setUp() {
            PdfOps.init(ctx)
            dir = File(ctx.cacheDir, "find-fields").apply { deleteRecursively(); mkdirs() }
        }
    }

    /** A flat form: "Name: ____" in underscores, a drawn line, an address box, two check boxes, and prose. */
    private fun flatForm(): File {
        val f = File(dir, "flat.pdf")
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4); doc.addPage(page)
            PDPageContentStream(doc, page).use { cs ->
                cs.beginText(); cs.setFont(PDType1Font.HELVETICA, 12f); cs.newLineAtOffset(60f, 760f)
                cs.showText("Name: ______________________________"); cs.endText()
                cs.beginText(); cs.setFont(PDType1Font.HELVETICA, 12f); cs.newLineAtOffset(60f, 700f)
                cs.showText("Date of birth:"); cs.endText()
                cs.setLineWidth(1f); cs.moveTo(150f, 698f); cs.lineTo(400f, 698f); cs.stroke()
                cs.addRect(60f, 560f, 400f, 80f); cs.stroke()                 // address box
                cs.addRect(60f, 500f, 12f, 12f); cs.stroke()                  // check boxes
                cs.addRect(160f, 500f, 12f, 12f); cs.stroke()
                cs.beginText(); cs.setFont(PDType1Font.HELVETICA, 11f); cs.newLineAtOffset(60f, 420f)
                cs.showText("Please read the terms below carefully before you sign this form."); cs.endText()
            }
            doc.save(f)
        }
        return f
    }

    @Test fun blanksBecomeFieldsThatFillAndSave() = runBlocking {
        val src = flatForm()
        val cache = BitmapCache()
        val d = Document.open(PageSources { id, f, name -> PdfSource(id, f, name, cache) }, File(dir, "src"), "flat.pdf", null, false) { f -> src.copyTo(f, true) }
        try {
            d.readForms(PdfExtras::readForm)
            val p = d.pages[0]
            val bmp = d.source(p.sourceId)!!.render(p.index, (p.w * 2).toInt())!!
            val found = FieldFinder.inPicture(bmp, p.w)
            val texts = found.filter { it.kind == FieldFinder.Kind.Text }
            val checks = found.filter { it.kind == FieldFinder.Kind.Check }
            assertEquals("found $found", 3, texts.size)
            assertEquals(2, checks.size)
            // the Name field sits on its underscores, to the right of the label
            val name = texts.minBy { it.rect.t }
            assertTrue("name $name", name.rect.l > 90f / 595f && name.rect.b * 842f in 80f..88f)

            val text = d.textFor(p)!!
            val named = found.map { it.copy(label = FieldFinder.label(it, text, p.w, p.h)) }
            assertEquals(5, d.addFields(mapOf(p.key to named)))
            d.readForms(PdfExtras::readForm)
            val fields = d.fieldsOn(d.pages[0])
            assertEquals(5, fields.size)
            // named after their labels; the box has no words near it
            assertEquals(setOf("Name", "Date of birth", "Field 1", "Box 1", "Box 2"), fields.map { it.spec.name }.toSet())
            val nameField = fields.minBy { it.widget.rect.t }
            d.setField(nameField.ref, "Asha Rao")
            val box = fields.first { it.spec.kind == FieldKind.Check }
            d.setField(box.ref, box.widget.onValue!!)
            val out = File(dir, "filled.pdf")
            d.writeTo(out)
            PDDocument.load(out).use { doc ->
                val form = doc.documentCatalog.acroForm
                assertEquals("Asha Rao", form.getField(nameField.spec.name).valueAsString)
                assertEquals("Yes", form.getField(box.spec.name).valueAsString)
            }
            // two fields were filled after the fields were added: three undos take the fields away
            repeat(3) { d.undo() }
            assertEquals(0, d.fieldsOn(d.pages[0]).size)
        } finally { d.close() }
    }
}
